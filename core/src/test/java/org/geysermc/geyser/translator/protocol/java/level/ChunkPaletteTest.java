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

package org.geysermc.geyser.translator.protocol.java.level;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import org.geysermc.geyser.level.chunk.BlockStorage;
import org.geysermc.geyser.level.chunk.GeyserChunkSection;
import org.geysermc.geyser.level.chunk.bitarray.BitArray;
import org.geysermc.geyser.level.chunk.bitarray.BitArrayVersion;
import org.geysermc.geyser.util.ChunkUtils;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.BitStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ChunkPaletteTest {
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 7, 8, 15, 16, 17, 31, 32, 33, 63, 64, 65, 127, 128, 129, 255, 256})
    void blockLayersMatchScalarEncoding(int entries) {
        int bits = Math.max(4, Integer.SIZE - Integer.numberOfLeadingZeros(entries - 1));
        BitStorage data = new BitStorage(bits, BlockStorage.SIZE);
        Arrays.fill(data.getData(), -1L); // Leave unused bits and unused slots set.
        Random random = new Random(entries);
        for (int i = 0; i < BlockStorage.SIZE; i++) {
            data.set(i, random.nextInt(entries));
        }
        IntList palette = new IntArrayList();
        for (int i = 0; i < entries; i++) {
            palette.add(random.nextInt(100000));
        }
        BitArrayVersion version = BitArrayVersion.forBitsCeil(Integer.SIZE - Integer.numberOfLeadingZeros(entries));
        BitSet water = new BitSet();
        for (int pass = 0; pass < 3; pass++) {
            if (pass == 1) {
                water.set(entries - 1);
            } else if (pass == 2) {
                water.set(0, entries);
            }
            BitArray reference = version.createArray(BlockStorage.SIZE);
            BitArray expectedWater = BitArrayVersion.V1.createArray(BlockStorage.SIZE);
            for (int i = 0; i < BlockStorage.SIZE; i++) {
                int xzy = ChunkUtils.indexYZXtoXZY(i);
                reference.set(xzy, data.get(i));
                expectedWater.set(xzy, water.get(data.get(i)) ? 1 : 0);
            }
            int[] layer = water.isEmpty() ? null : new int[BlockStorage.SIZE >> 5];
            BitArray actual = JavaLevelChunkWithLightTranslator.convertBlocks(data, version, water, layer);
            assertSameBytes(new BlockStorage(reference, palette), new BlockStorage(actual, palette));
            if (layer != null) {
                IntList waterPalette = IntList.of(0, 999);
                assertSameBytes(new BlockStorage(expectedWater, waterPalette),
                        new BlockStorage(BitArrayVersion.V1.createArray(BlockStorage.SIZE, layer), waterPalette));
            }
        }
    }

    @Test
    void rejectsOutOfRangePaletteIndex() {
        BitStorage source = new BitStorage(4, BlockStorage.SIZE);
        source.set(4095, 8);
        assertThrows(IllegalArgumentException.class, () ->
                JavaLevelChunkWithLightTranslator.convertBlocks(source, BitArrayVersion.V3, new BitSet(), null));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void biomesMatchScalarEncoding(int bits) {
        Random random = new Random(bits);
        BitArrayVersion version = BitArrayVersion.forBitsCeil(bits);
        IntList palette = new IntArrayList();
        for (int i = 0; i < (1 << bits); i++) {
            palette.add(i * 123);
        }
        for (int pass = 0; pass < 32; pass++) {
            BitStorage source = new BitStorage(bits, BlockStorage.SIZE);
            for (int i = 0; i < BlockStorage.SIZE; i++) {
                source.set(i, random.nextInt(palette.size()));
            }
            BitArray expected = version.createArray(BlockStorage.SIZE);
            for (int i = 0; i < BlockStorage.SIZE; i++) {
                expected.set(ChunkUtils.indexYZXtoXZY(i), source.get(i));
            }
            BitArray actual = JavaLevelChunkWithLightTranslator.convertBlocks(source, version, null, null);
            assertSameBytes(new BlockStorage(expected, palette), new BlockStorage(actual, palette));
        }
    }

    @Test
    void estimateIncludesAllMixedBiomes() {
        GeyserChunkSection[] sections = {new GeyserChunkSection(new BlockStorage[]{new BlockStorage(0)}, -4)};
        BlockStorage[] biomes = new BlockStorage[24];
        Arrays.setAll(biomes, i -> new BlockStorage(i, BitArrayVersion.V3));
        int size = JavaLevelChunkWithLightTranslator.estimateSize(sections, sections.length, biomes);
        int oldSize = sections[0].estimateNetworkSize() - 1 + biomes.length * ChunkUtils.EMPTY_BIOME_DATA.length;
        ByteBuf reference = Unpooled.buffer(oldSize + 1);
        ByteBuf buffer = Unpooled.buffer(size + 1, size + 1);
        try {
            sections[0].writeToNetwork(reference);
            sections[0].writeToNetwork(buffer);
            for (BlockStorage biome : biomes) {
                biome.writeToNetwork(reference);
                biome.writeToNetwork(buffer);
            }
            reference.writeByte(0);
            buffer.writeByte(0);
            assertEquals(reference, buffer);
        } finally {
            reference.release();
            buffer.release();
        }
    }

    private static void assertSameBytes(BlockStorage expected, BlockStorage actual) {
        ByteBuf reference = Unpooled.buffer();
        ByteBuf output = Unpooled.buffer();
        try {
            expected.writeToNetwork(reference);
            actual.writeToNetwork(output);
            assertEquals(reference, output);
        } finally {
            reference.release();
            output.release();
        }
    }
}
