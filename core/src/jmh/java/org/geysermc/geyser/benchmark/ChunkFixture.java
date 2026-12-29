/*
 * Copyright (c) 2026 GeyserMC. http://geysermc.org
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

package org.geysermc.geyser.benchmark;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import org.cloudburstmc.nbt.NBTInputStream;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import org.cloudburstmc.nbt.NbtUtils;
import org.geysermc.geyser.GeyserResources;
import org.geysermc.geyser.level.block.Blocks;
import org.geysermc.geyser.level.block.property.Properties;
import org.geysermc.geyser.level.block.type.Block;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.level.chunk.BlockStorage;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.registry.type.BlockMappings;
import org.geysermc.geyser.registry.type.GeyserBedrockBlock;
import org.geysermc.geyser.translator.level.block.entity.BedrockChunkWantsBlockEntityTag;
import org.geysermc.mcprotocollib.protocol.codec.MinecraftTypes;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.BitStorage;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.ChunkSection;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.DataPalette;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.ListPalette;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.MapPalette;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.Palette;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.PaletteType;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.IntUnaryOperator;
import java.util.stream.IntStream;

/**
 * Generates overworld chunks as a Java server sends them, using the real block states and Bedrock mappings.
 */
public final class ChunkFixture {
    public static final int BIOMES = 16;
    private static final int SECTIONS = 24;
    private static final int MIN_Y = -64;

    public enum Terrain {
        /**
         * Random blocks and biomes at every palette width, where each Java state has its own Bedrock block.
         */
        RANDOM,
        /**
         * Caves and ores below a small forest, in a single biome.
         */
        FOREST,
        /**
         * The same forest where two biomes meet.
         */
        BORDER
    }

    private ChunkFixture() {
    }

    /**
     * Loads the mappings without a running Geyser. Java states with the same Bedrock state share a Bedrock block.
     */
    public static BlockMappings loadMappings() {
        Blocks.bootstrap();
        List<NbtMap> entries;
        try (InputStream stream = GeyserResources.DEFAULT.getResourceOrThrow("mappings/blocks.nbt");
             NBTInputStream reader = NbtUtils.createGZIPReader(stream)) {
            entries = ((NbtMap) reader.readTag()).getList("bedrock_mappings", NbtType.COMPOUND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }

        Map<NbtMap, GeyserBedrockBlock> bedrockBlocks = new HashMap<>();
        GeyserBedrockBlock[] javaToBedrock = new GeyserBedrockBlock[entries.size()];
        for (int i = 0; i < javaToBedrock.length; i++) {
            BlockState state = BlockState.of(i);
            NbtMap entry = entries.get(i);
            NbtMap bedrockState = NbtMap.builder()
                    .putString("name", entry.getString("bedrock_identifier", state.block().javaIdentifier().value()))
                    .putCompound("states", entry.getCompound("state"))
                    .build();
            int nextId = bedrockBlocks.size();
            javaToBedrock[i] = bedrockBlocks.computeIfAbsent(bedrockState, tag -> new GeyserBedrockBlock(nextId, tag));
            if (state.getValue(Properties.WATERLOGGED, false) || state.is(Blocks.SEAGRASS)) {
                BlockRegistries.WATERLOGGED.get().set(i);
            }
        }
        return BlockMappings.builder()
                .bedrockAir(javaToBedrock[Block.JAVA_AIR_ID])
                .bedrockWater(javaToBedrock[Blocks.WATER.defaultBlockState().javaId()])
                .javaToBedrockBlocks(javaToBedrock)
                .build();
    }

    public static byte[] generate(Terrain terrain, BlockMappings mappings) {
        ChunkSection[] sections = terrain == Terrain.RANDOM ? random(mappings) : forest(terrain == Terrain.BORDER);
        ByteBuf buffer = Unpooled.buffer();
        try {
            for (ChunkSection section : sections) {
                MinecraftTypes.writeChunkSection(buffer, section);
            }
            return ByteBufUtil.getBytes(buffer);
        } finally {
            buffer.release();
        }
    }

    private static ChunkSection createSection(DataPalette biomes) {
        return new ChunkSection(0, 0, DataPalette.createForBlockState(Block.JAVA_AIR_ID, BlockRegistries.BLOCK_STATES.get().size()), biomes);
    }

    private static ChunkSection[] random(BlockMappings mappings) {
        int[] paletteSizes = {2, 3, 5, 9, 12, 16, 20, 28, 40, 55, 70, 180};
        Random random = new Random(42);
        IntList dry = new IntArrayList();
        IntList wet = new IntArrayList();
        IntSet seen = new IntOpenHashSet();
        seen.add(mappings.getBedrockAir().getRuntimeId());
        for (BlockState state : BlockRegistries.BLOCK_STATES.get()) {
            if (!(state.block() instanceof BedrockChunkWantsBlockEntityTag) && seen.add(mappings.getBedrockBlockId(state.javaId()))) {
                (BlockRegistries.WATERLOGGED.get().get(state.javaId()) ? wet : dry).add(state.javaId());
            }
        }
        Collections.shuffle(dry, random);
        Collections.shuffle(wet, random);

        ChunkSection[] sections = new ChunkSection[SECTIONS];
        for (int i = 0; i < SECTIONS; i++) {
            int index = i;
            boolean mixedBiomes = i < paletteSizes.length && i % 2 == 0;
            ChunkSection section = sections[i] = createSection(createBiomes(yzx -> !mixedBiomes ? index % BIOMES
                    : ((yzx & 15) / 4 + (yzx >> 4 & 15) / 4 * 3 + (yzx >> 8) / 4 + index) % (index / 2 + 2)));
            if (i >= paletteSizes.length) {
                continue;
            }
            IntList palette = new IntArrayList();
            palette.add(Block.JAVA_AIR_ID);
            if (i % 6 == 5) {
                palette.add(wet.getInt(i));
            }
            while (palette.size() < paletteSizes[i]) {
                palette.add(dry.removeInt(dry.size() - 1));
            }
            for (int yzx = 0; yzx < BlockStorage.SIZE; yzx++) {
                int x = yzx & 15;
                int z = yzx >> 4 & 15;
                int y = yzx >> 8;
                section.setBlock(x, y, z, palette.getInt(random.nextInt(palette.size())));
            }
        }
        return sections;
    }

    private static ChunkSection[] forest(boolean border) {
        int[] states = new int[SECTIONS * BlockStorage.SIZE];
        for (int i = 0; i < states.length; i++) {
            int x = i & 15;
            int z = i >> 4 & 15;
            states[i] = terrain(x, (i >> 8) + MIN_Y, z, surface(x, z)).javaId();
        }
        growTree(states, Blocks.OAK_LOG, Blocks.OAK_LEAVES, 3, 4);
        growTree(states, Blocks.BIRCH_LOG, Blocks.BIRCH_LEAVES, 11, 3);
        growTree(states, Blocks.OAK_LOG, Blocks.OAK_LEAVES, 6, 11);
        growTree(states, Blocks.BIRCH_LOG, Blocks.BIRCH_LEAVES, 13, 12);

        ChunkSection[] sections = new ChunkSection[SECTIONS];
        for (int i = 0; i < SECTIONS; i++) {
            int bottom = i << 4;
            sections[i] = createSection(createBiomes(yzx -> border ? biome((yzx & 15) >> 2, bottom + (yzx >> 8) >> 2, (yzx >> 4 & 15) >> 2) : 1));
            for (int yzx = 0; yzx < BlockStorage.SIZE; yzx++) {
                sections[i].setBlock(yzx & 15, yzx >> 8, yzx >> 4 & 15, states[i << 12 | yzx]);
            }
        }
        return sections;
    }

    /**
     * Builds the palette directly, as {@link DataPalette#set(int, int, int, int)} mixes up the positions of biomes.
     */
    private static DataPalette createBiomes(IntUnaryOperator biomeAt) {
        int[] biomes = IntStream.range(0, BlockStorage.SIZE).map(biomeAt).toArray();
        int distinct = (int) IntStream.of(biomes).distinct().count();
        if (distinct == 1) {
            return DataPalette.createForBiome(biomes[0], BIOMES);
        }
        int bits = Integer.SIZE - Integer.numberOfLeadingZeros(distinct - 1);
        Palette palette = bits == 1 ? new ListPalette(bits) : new MapPalette(bits);
        BitStorage storage = new BitStorage(bits, BlockStorage.SIZE);
        for (int yzx = 0; yzx < BlockStorage.SIZE; yzx++) {
            storage.set(yzx, palette.stateToId(biomes[yzx]));
        }
        return DataPalette.create(palette, storage, PaletteType.BIOME, BIOMES);
    }

    private static int biome(int x, int y, int z) {
        // Biomes only change with depth where there are caves
        if (y < 12 && noise(x, y, z, 4, 7) > 0.6) {
            return 3;
        }
        return noise(x, 0, z, 3, 6) > 0.5 ? 1 : 2;
    }

    private static int surface(int x, int z) {
        return 65 + (int) (noise(x, 0, z, 8, 0) * 6);
    }

    private static BlockState terrain(int x, int y, int z, int surface) {
        if (y > surface) {
            boolean grass = y == surface + 1 && noise(x, y, z, 1, 8) > 0.8;
            return (grass ? Blocks.SHORT_GRASS : Blocks.AIR).defaultBlockState();
        }
        if (y == MIN_Y) {
            return Blocks.BEDROCK.defaultBlockState();
        }
        if (y < surface - 6 && noise(x, y, z, 8, 1) > 0.66) {
            // Carvers leave cave air and noise caves leave air
            return (y < -54 ? Blocks.LAVA : noise(x, y, z, 12, 2) > 0.5 ? Blocks.CAVE_AIR : Blocks.AIR).defaultBlockState();
        }
        if (y > surface - 4) {
            return (y == surface ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState();
        }
        boolean deep = y < 0;
        if (noise(x, y, z, 3, 3) > 0.82) {
            Block[] ores = deep
                    ? new Block[]{Blocks.DEEPSLATE_IRON_ORE, Blocks.DEEPSLATE_REDSTONE_ORE, Blocks.DEEPSLATE_DIAMOND_ORE, Blocks.DEEPSLATE_GOLD_ORE}
                    : new Block[]{Blocks.COAL_ORE, Blocks.IRON_ORE, Blocks.COPPER_ORE, Blocks.GRAVEL};
            return ores[(int) (noise(x >> 2, y >> 2, z >> 2, 1, 4) * ores.length)].defaultBlockState();
        }
        if (noise(x, y, z, 6, 5) > 0.7) {
            Block[] blobs = {Blocks.GRANITE, Blocks.DIORITE, Blocks.ANDESITE};
            return (deep ? Blocks.TUFF : blobs[(y >> 3) % blobs.length]).defaultBlockState();
        }
        return (deep ? Blocks.DEEPSLATE : Blocks.STONE).defaultBlockState();
    }

    private static void growTree(int[] states, Block log, Block leaves, int trunkX, int trunkZ) {
        int ground = surface(trunkX, trunkZ);
        int top = ground + 5;
        for (int y = top - 2; y <= top + 1; y++) {
            int radius = y < top ? 2 : 1;
            for (int x = Math.max(0, trunkX - radius); x <= Math.min(15, trunkX + radius); x++) {
                for (int z = Math.max(0, trunkZ - radius); z <= Math.min(15, trunkZ + radius); z++) {
                    int distance = Math.abs(x - trunkX) + Math.abs(z - trunkZ) + Math.max(0, y - top);
                    if (distance > 0) {
                        states[index(x, y, z)] = leaves(leaves, distance).javaId();
                    }
                }
            }
        }
        for (int y = ground + 1; y <= top; y++) {
            states[index(trunkX, y, trunkZ)] = log.defaultBlockState().javaId();
        }
    }

    private static int index(int x, int y, int z) {
        return y - MIN_Y << 8 | z << 4 | x;
    }

    private static BlockState leaves(Block block, int distance) {
        for (BlockState state : BlockRegistries.BLOCK_STATES.get()) {
            if (state.is(block) && state.getValue(Properties.DISTANCE) == distance
                    && !state.getValue(Properties.PERSISTENT) && !state.getValue(Properties.WATERLOGGED)) {
                return state;
            }
        }
        throw new IllegalArgumentException("No state of " + block + " at distance " + distance);
    }

    /**
     * Smooth noise from 0 to 1 that repeats for the same input.
     */
    private static double noise(int x, int y, int z, int scale, int seed) {
        double value = 0;
        for (int corner = 0; corner < 8; corner++) {
            double weight = weight(x, scale, corner & 1) * weight(y, scale, corner >> 1 & 1) * weight(z, scale, corner >> 2);
            long hash = Math.floorDiv(x, scale) + (corner & 1);
            hash = hash * 0x9E3779B97F4A7C15L + Math.floorDiv(y, scale) + (corner >> 1 & 1);
            hash = (hash ^ hash >>> 31) * 0xBF58476D1CE4E5B9L + Math.floorDiv(z, scale) + (corner >> 2);
            hash = (hash ^ hash >>> 29) * 0x94D049BB133111EBL + seed;
            hash = (hash ^ hash >>> 32) * 0x9E3779B97F4A7C15L;
            value += weight * (hash >>> 40) / (1 << 24);
        }
        return value;
    }

    private static double weight(int position, int scale, int upper) {
        double fraction = (double) Math.floorMod(position, scale) / scale;
        return upper == 1 ? fraction : 1 - fraction;
    }
}
