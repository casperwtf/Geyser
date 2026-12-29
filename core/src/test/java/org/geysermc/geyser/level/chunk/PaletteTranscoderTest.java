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

package org.geysermc.geyser.level.chunk;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntList;
import org.geysermc.geyser.level.chunk.bitarray.BitArray;
import org.geysermc.geyser.level.chunk.bitarray.BitArrayVersion;
import org.geysermc.geyser.level.chunk.bitarray.SingletonBitArray;
import org.geysermc.geyser.util.ChunkUtils;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.BitStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PaletteTranscoderTest {
    // Shared by all sections, like it is for a chunk
    private final PaletteTranscoder transcoder = new PaletteTranscoder();

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8, 15, 16, 17, 31, 32, 33, 63, 64, 65, 127, 128, 129, 255, 256})
    void keepsEveryBlock(int entries) {
        Random random = new Random(entries);
        for (int bits = Math.max(1, bitsFor(entries)); bits <= 8; bits++) {
            for (int distinctIds : new int[]{entries, entries / 2 + 1, 1}) {
                int[] ids = random.ints(entries, 0, distinctIds).map(id -> id * 7919 + 13).toArray();
                BitStorage data = randomSection(bits, entries, random);

                transcoder.read(data);
                BlockStorage storage = transcoder.write(ids);

                IntList palette = new IntArrayList(new IntLinkedOpenHashSet(ids));
                assertEquals(palette, storage.getPalette());
                int bedrockBits = bitsFor(palette.size());
                BitArrayVersion version = BitArrayVersion.forBitsCeil(bedrockBits == 3 ? 4 : bedrockBits);
                BitArray expected = version == BitArrayVersion.V0 ? SingletonBitArray.INSTANCE : version.createArray(BlockStorage.SIZE);
                for (int yzx = 0; yzx < BlockStorage.SIZE; yzx++) {
                    int id = ids[data.get(yzx)];
                    int xzy = ChunkUtils.indexYZXtoXZY(yzx);
                    assertEquals(data.get(yzx), transcoder.get(yzx));
                    assertEquals(id, storage.getFullBlock(xzy));
                    expected.set(xzy, palette.indexOf(id));
                }
                assertEquals(expected.getVersion(), storage.getBitArray().getVersion());
                assertArrayEquals(expected.getWords(), storage.getBitArray().getWords());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 16, 20, 200, 256})
    void separatesTwoIds(int entries) {
        Random random = new Random(entries);
        BitStorage data = randomSection(8, entries, random);
        BitSet present = new BitSet();
        for (int i = 0; i < entries; i += 1 + random.nextInt(3)) {
            present.set(i);
        }

        transcoder.read(data);
        BlockStorage storage = transcoder.write(present, 5, 9);

        assertEquals(IntList.of(5, 9), storage.getPalette());
        for (int yzx = 0; yzx < BlockStorage.SIZE; yzx++) {
            assertEquals(present.get(data.get(yzx)) ? 9 : 5, storage.getFullBlock(ChunkUtils.indexYZXtoXZY(yzx)));
        }
    }

    // Custom skulls are placed in sections that were already converted
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 16, 17, 256})
    void canAddAnotherBlockAfterwards(int entries) {
        Random random = new Random(entries);
        BitStorage data = randomSection(8, entries, random);
        int[] ids = random.ints().distinct().limit(entries).toArray();
        transcoder.read(data);
        BlockStorage storage = transcoder.write(ids);

        storage.setFullBlock(ChunkUtils.indexYZXtoXZY(1234), 42);

        for (int yzx = 0; yzx < BlockStorage.SIZE; yzx++) {
            assertEquals(yzx == 1234 ? 42 : ids[data.get(yzx)], storage.getFullBlock(ChunkUtils.indexYZXtoXZY(yzx)));
        }
    }

    @Test
    void recognizesUniformSections() {
        for (int bits = 1; bits <= 8; bits++) {
            for (int different : new int[]{-1, 0, 1, 2047, 4095}) {
                BitStorage data = new BitStorage(bits, BlockStorage.SIZE);
                Arrays.fill(data.getData(), -1L);
                if (different != -1) {
                    data.set(different, 0);
                }
                transcoder.read(data);
                assertEquals(different == -1, transcoder.isUniform());
            }
        }
    }

    @Test
    void rejectsIndicesOutsideThePalette() {
        for (int position : new int[]{0, 1, 300, 4095}) {
            for (int entries : new int[]{2, 3, 8, 200}) {
                BitStorage data = new BitStorage(8, BlockStorage.SIZE);
                data.set(position, entries);
                transcoder.read(data);
                int[] ids = new Random(entries).ints().distinct().limit(entries).toArray();
                assertThrows(IllegalArgumentException.class, () -> transcoder.write(ids));
            }
        }
        assertThrows(IllegalArgumentException.class, () -> transcoder.read(new BitStorage(9, BlockStorage.SIZE)));
    }

    private static int bitsFor(int entries) {
        int bits = 0;
        while (1 << bits < entries) {
            bits++;
        }
        return bits;
    }

    private static BitStorage randomSection(int bits, int entries, Random random) {
        BitStorage data = new BitStorage(bits, BlockStorage.SIZE);
        Arrays.fill(data.getData(), -1L); // Leaves the unused bits set
        for (int i = 0; i < BlockStorage.SIZE; i++) {
            data.set(i, random.nextInt(entries));
        }
        return data;
    }
}
