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

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import org.geysermc.geyser.level.chunk.bitarray.BitArray;
import org.geysermc.geyser.level.chunk.bitarray.BitArrayVersion;
import org.geysermc.geyser.level.chunk.bitarray.SingletonBitArray;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.BitStorage;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.BitSet;

/**
 * Converts sections with a local palette from Java's layout to Bedrock's, for both blocks and biomes.
 * Java packs its palette indices into longs in YZX order, Bedrock packs them into ints in XZY order.
 *
 * <p>This holds 13 KB of arrays to work with, so use the same one for many sections: {@link #read(BitStorage)} replaces
 * the previous section. Not thread-safe.</p>
 */
public final class PaletteTranscoder {
    /**
     * Java switches to the global palette when an index needs more than 8 bits.
     */
    private static final int MAX_LOCAL_PALETTE_SIZE = 256;
    private static final long EVEN_BYTES = 0x00FF_00FF_00FF_00FFL;
    private static final long EVEN_SHORTS = 0x0000_FFFF_0000_FFFFL;
    private static final long EVEN_INTS = 0x0000_0000_FFFF_FFFFL;
    private static final VarHandle EIGHT_INDICES = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);

    // One palette index per byte, in YZX order. The Java ones are written as whole longs, which can go 23 bytes past the last index
    private final byte[] javaIndices = new byte[BlockStorage.SIZE + 3 * Long.BYTES];
    private final byte[] bedrockIndices = new byte[BlockStorage.SIZE];
    private final int[] bedrockBytes = new int[BlockStorage.SIZE / Integer.BYTES + 1];
    private final short[] javaToBedrock = new short[MAX_LOCAL_PALETTE_SIZE];
    private final Int2IntOpenHashMap indexByBedrockId = new Int2IntOpenHashMap();

    public PaletteTranscoder() {
        indexByBedrockId.defaultReturnValue(-1);
    }

    /**
     * Unpacks the Java palette indices of a section.
     */
    public void read(BitStorage storage) {
        int bits = storage.getBitsPerEntry();
        if (bits > Byte.SIZE || storage.getSize() != BlockStorage.SIZE) {
            throw new IllegalArgumentException("Not a section with a local palette: " + storage.getSize() + " entries of " + bits + " bits");
        }
        long[] data = storage.getData();
        int perLong = Long.SIZE / bits;

        // Eight packed indices are spread over the bytes of a long in three steps. Each step moves the upper half of a
        // group into place: first for all eight, then for both groups of four, then for the four pairs
        int gap = Byte.SIZE - bits;
        long fours = (1L << 4 * bits) - 1;
        long pairs = ((1L << 2 * bits) - 1) * 0x0000_0001_0000_0001L;
        long singles = ((1L << bits) - 1) * 0x0001_0001_0001_0001L;

        // If a long doesn't hold a multiple of eight indices, its last group runs into the first group of the next long.
        // First groups are written last to overwrite that
        for (int group = (perLong - 1) / 8 * 8; group >= 0; group -= 8) {
            for (int i = 0, start = group; i < data.length; i++, start += perLong) {
                long spread = data[i] >>> group * bits;
                spread = spread & fours | spread << 4 * gap & fours << 32;
                spread = spread & pairs | spread << 2 * gap & pairs << 16;
                spread = spread & singles | spread << gap & singles << 8;
                EIGHT_INDICES.set(javaIndices, start, spread);
            }
        }
    }

    /**
     * @param yzx the position in Java's order
     * @return the index into the Java palette
     */
    public int get(int yzx) {
        return javaIndices[yzx] & 0xFF;
    }

    /**
     * @return true if the whole section uses the same entry of the Java palette
     */
    public boolean isUniform() {
        return Arrays.equals(javaIndices, 0, BlockStorage.SIZE - 1, javaIndices, 1, BlockStorage.SIZE);
    }

    /**
     * Packs the section for Bedrock. Many Java states have the same Bedrock state, such as leaves at different distances
     * from a log. Those share a palette entry, which makes the chunk compress better.
     *
     * @param bedrockIds the Bedrock ID of each entry in the Java palette
     */
    public BlockStorage write(int[] bedrockIds) {
        IntList palette = new IntArrayList(bedrockIds.length);
        Arrays.fill(javaToBedrock, (short) -1);
        indexByBedrockId.clear();
        for (int i = 0; i < bedrockIds.length; i++) {
            int index = indexByBedrockId.putIfAbsent(bedrockIds[i], palette.size());
            if (index == -1) {
                index = palette.size();
                palette.add(bedrockIds[i]);
            }
            javaToBedrock[i] = (short) index;
        }

        int bits = Integer.SIZE - Integer.numberOfLeadingZeros(palette.size() - 1);
        if (bits == 0) {
            return new BlockStorage(SingletonBitArray.INSTANCE, palette);
        } else if (bits == 3) {
            // Larger, but with two blocks in every byte the same blocks also give the same bytes.
            // A forest chunk takes a quarter less after compression because of this
            bits = 4;
        }

        // Without shared entries the indices stay the same, but they still have to be checked
        boolean sameIndices = palette.size() == bedrockIds.length && allBelow(bedrockIds.length);
        byte[] indices = sameIndices ? javaIndices : toBedrockIndices();
        return new BlockStorage(pack(indices, BitArrayVersion.forBitsCeil(bits)), palette);
    }

    /**
     * Packs a layer with only two Bedrock IDs.
     *
     * @param present the entries of the Java palette that get {@code presentId}, all others get {@code absentId}
     */
    public BlockStorage write(BitSet present, int absentId, int presentId) {
        Arrays.fill(javaToBedrock, (short) 0);
        for (int i = present.nextSetBit(0); i != -1; i = present.nextSetBit(i + 1)) {
            javaToBedrock[i] = 1;
        }
        return new BlockStorage(pack(toBedrockIndices(), BitArrayVersion.V1), IntList.of(absentId, presentId));
    }

    /**
     * Checks eight indices at once whether they are in a palette of this size. Always false for more than 128 entries.
     */
    private boolean allBelow(int paletteSize) {
        if (paletteSize > 0x80) {
            return false;
        }
        // The highest bit of each byte is set by indices from 128, and otherwise by adding this to indices from the palette size
        long toHighestBit = (0x80 - paletteSize) * 0x0101_0101_0101_0101L;
        long combined = 0;
        for (int i = 0; i < BlockStorage.SIZE; i += Long.BYTES) {
            long indices = (long) EIGHT_INDICES.get(javaIndices, i);
            combined |= indices | (indices & 0x7F7F_7F7F_7F7F_7F7FL) + toHighestBit;
        }
        return (combined & 0x8080_8080_8080_8080L) == 0;
    }

    private byte[] toBedrockIndices() {
        short[] javaToBedrock = this.javaToBedrock;
        byte[] javaIndices = this.javaIndices;
        byte[] bedrockIndices = this.bedrockIndices;
        int combined = 0;
        for (int i = 0; i < BlockStorage.SIZE; i++) {
            short index = javaToBedrock[javaIndices[i] & 0xFF];
            combined |= index;
            bedrockIndices[i] = (byte) index;
        }
        if (combined < 0) {
            throw new IllegalArgumentException("Section uses an index outside of its palette");
        }
        return bedrockIndices;
    }

    private BitArray pack(byte[] indices, BitArrayVersion version) {
        BitArray packed = version.createArray(BlockStorage.SIZE);
        int bits = version.getId();
        if (Integer.SIZE % bits == 0) {
            packFullWords(indices, bits, packed.getWords());
        } else {
            packFullWords(indices, Byte.SIZE, bedrockBytes);
            packPaddedWords(bedrockBytes, bits, packed.getWords());
        }
        return packed;
    }

    /**
     * Packs indices of 1, 2, 4 or 8 bits, which fill all bits of a word. This works on eight blocks next to each other
     * at once, with each of them in its own byte of a long.
     */
    private static void packFullWords(byte[] indices, int bits, int[] words) {
        int wordsPerX = 256 * bits / Integer.SIZE;
        int blocksPerByte = Byte.SIZE / bits;
        for (int x = 0; x < 16; x += 8) {
            for (int word = 0; word < wordsPerX; word++) {
                // Each of these has one of the four bytes of a word, for all eight blocks
                int zy = word * Integer.BYTES * blocksPerByte;
                long first = packBytes(indices, x, zy, bits);
                long second = packBytes(indices, x, zy + blocksPerByte, bits);
                long third = packBytes(indices, x, zy + 2 * blocksPerByte, bits);
                long fourth = packBytes(indices, x, zy + 3 * blocksPerByte, bits);

                // Interleave the bytes, and then those pairs of bytes, to get the word of each block
                long lowEven = first & EVEN_BYTES | (second & EVEN_BYTES) << 8;
                long lowOdd = first >>> 8 & EVEN_BYTES | second & ~EVEN_BYTES;
                long highEven = third & EVEN_BYTES | (fourth & EVEN_BYTES) << 8;
                long highOdd = third >>> 8 & EVEN_BYTES | fourth & ~EVEN_BYTES;
                long words04 = lowEven & EVEN_SHORTS | (highEven & EVEN_SHORTS) << 16;
                long words15 = lowOdd & EVEN_SHORTS | (highOdd & EVEN_SHORTS) << 16;
                long words26 = lowEven >>> 16 & EVEN_SHORTS | highEven & ~EVEN_SHORTS;
                long words37 = lowOdd >>> 16 & EVEN_SHORTS | highOdd & ~EVEN_SHORTS;

                int start = x * wordsPerX + word;
                words[start] = (int) words04;
                words[start + wordsPerX] = (int) words15;
                words[start + 2 * wordsPerX] = (int) words26;
                words[start + 3 * wordsPerX] = (int) words37;
                words[start + 4 * wordsPerX] = (int) (words04 >>> 32);
                words[start + 5 * wordsPerX] = (int) (words15 >>> 32);
                words[start + 6 * wordsPerX] = (int) (words26 >>> 32);
                words[start + 7 * wordsPerX] = (int) (words37 >>> 32);
            }
        }
    }

    /**
     * @param zy the position in Bedrock's order, without the X coordinate
     * @return for eight blocks along the X axis, the byte that starts at this position
     */
    private static long packBytes(byte[] indices, int x, int zy, int bits) {
        long packed = 0;
        for (int shift = 0; shift < Byte.SIZE; shift += bits) {
            packed |= (long) EIGHT_INDICES.get(indices, (zy & 0x0F) << 8 | zy & 0xF0 | x) << shift;
            zy++;
        }
        return packed;
    }

    /**
     * Packs indices of 5 or 6 bits. A word only has whole indices, which leaves its upper two bits unused.
     *
     * @param bytes the indices in Bedrock's order, one per byte and with one more word at the end
     */
    private static void packPaddedWords(int[] bytes, int bits, int[] words) {
        int indicesPerWord = Integer.SIZE / bits;
        int usedBits = (1 << indicesPerWord * bits) - 1;
        int gap = Byte.SIZE - bits;
        for (int word = 0, start = 0; word < words.length; word++, start += indicesPerWord) {
            // Take eight indices from where this word starts, and close the gaps between them in the reverse way of read()
            int i = start >> 2;
            long indices = (bytes[i] & EVEN_INTS | (long) bytes[i + 1] << 32) >>> (start & 3) * Byte.SIZE;
            indices = indices & EVEN_BYTES | (indices & ~EVEN_BYTES) >>> gap;
            indices = indices & EVEN_SHORTS | (indices & ~EVEN_SHORTS) >>> 2 * gap;
            indices = indices & EVEN_INTS | (indices & ~EVEN_INTS) >>> 4 * gap;
            words[word] = (int) indices & usedBits;
        }
    }
}
