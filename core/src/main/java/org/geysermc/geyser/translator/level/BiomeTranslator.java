/*
 * Copyright (c) 2019-2022 GeyserMC. http://geysermc.org
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 *
 * @author GeyserMC
 * @link https://github.com/GeyserMC/Geyser
 */

package org.geysermc.geyser.translator.level;

import it.unimi.dsi.fastutil.ints.IntLists;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.nbt.NbtMap;
import org.geysermc.geyser.biome.custom.GeyserCustomBiomeAppearance;
import org.geysermc.geyser.level.BedrockDimension;
import org.geysermc.geyser.level.JavaBiome;
import org.geysermc.geyser.level.JavaDimension;
import org.geysermc.geyser.level.chunk.BlockStorage;
import org.geysermc.geyser.level.chunk.PaletteTranscoder;
import org.geysermc.geyser.level.chunk.bitarray.SingletonBitArray;
import org.geysermc.geyser.registry.Registries;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.registry.java.JavaRegistries;
import org.geysermc.geyser.registry.java.JavaRegistryLookup;
import org.geysermc.geyser.registry.java.reader.RegistryEntryContext;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.DataPalette;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.GlobalPalette;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.Palette;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.SingletonPalette;

import java.util.Optional;

// Array index formula by https://wiki.vg/Chunk_Format
public class BiomeTranslator {

    /**
     * Marks a Java biome with no vanilla Bedrock equivalent. A custom biome mapped for the
     * session takes precedence; otherwise a dimension-appropriate fallback is selected in
     * {@link #bedrockBiomeId(GeyserSession, JavaRegistryLookup, int)}.
     */
    public static final int UNKNOWN_BIOME = -1;

    public static JavaBiome loadServerBiome(RegistryEntryContext entry) {
        NbtMap data = entry.dataAsMap();
        int bedrockId = Registries.BIOME_IDENTIFIERS.get().getOrDefault(entry.id().asString(), UNKNOWN_BIOME);
        return new JavaBiome(bedrockId, data.getFloat("temperature"), data.getFloat("downfall"), data.getBoolean("has_precipitation"),
            bedrockId == UNKNOWN_BIOME ? GeyserCustomBiomeAppearance.fromJavaBiome(data) : null);
    }

    /**
     * Resolves a Java biome network ID to a Bedrock biome ID, never returning an invalid ID.
     * Biomes that could not be mapped, along with out-of-range network IDs, resolve to a
     * vanilla biome fitting the session's current dimension so that sky, fog and weather
     * render sensibly instead of always defaulting to ocean.
     */
    private static int bedrockBiomeId(GeyserSession session, JavaRegistryLookup<JavaBiome> biomeTranslations, int javaId) {
        Optional<JavaBiome> biome = javaId < 0 ? Optional.empty() : biomeTranslations.get(javaId);
        if (biome.isEmpty()) {
            return fallbackBiomeId(session.getDimensionType());
        }
        int customId = session.getCustomBiomeCache().bedrockId(javaId);
        if (customId != UNKNOWN_BIOME) {
            return customId;
        }
        if (biome.get().bedrockId() == UNKNOWN_BIOME) {
            return fallbackBiomeId(session.getDimensionType());
        }
        return biome.get().bedrockId();
    }

    private static int fallbackBiomeId(@Nullable JavaDimension dimension) {
        String identifier;
        if (dimension == null) {
            identifier = "minecraft:ocean";
        } else if (dimension.isNetherLike()) {
            // Checked before the Bedrock dimension ID, as the Nether-roof workaround maps
            // Nether-like dimensions to the End's dimension ID
            identifier = "minecraft:nether_wastes";
        } else if (dimension.bedrockId() == BedrockDimension.END_ID) {
            identifier = "minecraft:the_end";
        } else {
            identifier = "minecraft:ocean";
        }
        return Registries.BIOME_IDENTIFIERS.get().getOrDefault(identifier, 0);
    }

    public static BlockStorage toNewBedrockBiome(GeyserSession session, DataPalette biomeData, PaletteTranscoder transcoder) {
        JavaRegistryLookup<JavaBiome> biomeTranslations = session.javaRegistries().registry(JavaRegistries.BIOME);
        // As of 1.17.10: the client expects the same format as a chunk but filled with biomes
        // As of 1.18 this is the same as Java Edition

        Palette palette = biomeData.getPalette();
        if (palette instanceof SingletonPalette) {
            int biomeId = bedrockBiomeId(session, biomeTranslations, palette.idToState(0));
            return new BlockStorage(SingletonBitArray.INSTANCE, IntLists.singleton(biomeId));
        } else {
            BlockStorage storage;
            if (!(palette instanceof GlobalPalette)) {
                transcoder.read(biomeData.getStorage());

                if (transcoder.isUniform()) {
                    int biomeId = bedrockBiomeId(session, biomeTranslations, palette.idToState(transcoder.get(0)));
                    storage = new BlockStorage(SingletonBitArray.INSTANCE, IntLists.singleton(biomeId));
                } else {
                    int[] bedrockIds = new int[palette.size()];
                    for (int i = 0; i < bedrockIds.length; i++) {
                        bedrockIds[i] = bedrockBiomeId(session, biomeTranslations, palette.idToState(i));
                    }
                    storage = transcoder.write(bedrockIds);
                }
            } else {
                storage = new BlockStorage(0);

                // Each section of biome corresponding to a chunk section
                for (int i = 0; i < 4096; i++) {
                    int javaId = palette.idToState(biomeData.getStorage().get(i));
                    // Get the Bedrock biome ID override
                    int biomeId = bedrockBiomeId(session, biomeTranslations, javaId);
                    int idx = storage.idFor(biomeId);
                    // Convert Java biome coordinates into bedrock coordinates (YZX to XZY)
                    // Implementation note: storage.getBitArray() must be called and not stored - if the palette
                    // grows, then the instance can change
                    storage.getBitArray().set(bedrockIndex(i), idx);
                }
            }
            return storage;
        }
    }

    /**
     * Converts a Java biome index (YZX order) into the Bedrock storage index (XZY order).
     */
    private static int bedrockIndex(int javaIndex) {
        int x = javaIndex & 15;
        int z = (javaIndex >> 4) & 15;
        int y = (javaIndex >> 8) & 15;
        return (x << 8) | (z << 4) | y;
    }
}
