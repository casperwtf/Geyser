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

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import org.cloudburstmc.protocol.common.util.VarInts;
import org.geysermc.geyser.level.chunk.bitarray.BitArray;
import org.geysermc.geyser.level.chunk.bitarray.BitArrayVersion;
import org.geysermc.geyser.level.chunk.bitarray.SingletonBitArray;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BlockStorageTest {
    @ParameterizedTest
    @EnumSource(BitArrayVersion.class)
    void preservesWireFormat(BitArrayVersion version) {
        BitArray bits = version == BitArrayVersion.V0 ? SingletonBitArray.INSTANCE : version.createArray(BlockStorage.SIZE);
        IntList palette = new IntArrayList();
        Random random = new Random(1234);
        int paletteSize = Math.min(version.getMaxEntryValue() + 1, BlockStorage.SIZE);
        for (int i = 0; i < paletteSize; i++) {
            palette.add(random.nextInt());
        }
        for (int i = 0; i < bits.size(); i++) {
            bits.set(i, random.nextInt(paletteSize));
        }

        BlockStorage storage = new BlockStorage(bits, palette);
        ByteBuf expected = Unpooled.buffer();
        try {
            expected.writeByte((version.getId() << 1) | 1);
            for (int word : bits.getWords()) {
                expected.writeIntLE(word);
            }
            if (version != BitArrayVersion.V0) {
                VarInts.writeInt(expected, paletteSize);
            }
            for (int i = 0; i < paletteSize; i++) {
                VarInts.writeInt(expected, palette.getInt(i));
            }

            int capacity = expected.readableBytes() + 4;
            checkWrite(storage, expected, Unpooled.buffer(capacity));
            checkWrite(storage, expected, Unpooled.buffer(capacity + 6).slice(3, capacity).clear());
            checkWrite(storage, expected, Unpooled.buffer(5));
            checkWrite(storage, expected, Unpooled.directBuffer(capacity));
            checkWrite(storage, expected, Unpooled.wrappedBuffer(new byte[capacity / 2], new byte[capacity - capacity / 2]).clear());
        } finally {
            expected.release();
        }
    }

    private static void checkWrite(BlockStorage storage, ByteBuf expected, ByteBuf buffer) {
        try {
            buffer.writeInt(0x12345678).readerIndex(2);
            storage.writeToNetwork(buffer);
            assertEquals(2, buffer.readerIndex());
            assertEquals(4 + expected.readableBytes(), buffer.writerIndex());
            assertEquals(0x12345678, buffer.getInt(0));
            assertEquals(expected, buffer.slice(4, expected.readableBytes()));
        } finally {
            buffer.release();
        }
    }

    @Test
    void fixedCapacityBufferStopsAtFirstWordThatDoesNotFit() {
        BlockStorage storage = new BlockStorage(0, BitArrayVersion.V1);
        ByteBuf buffer = Unpooled.buffer(8, 8);
        try {
            assertThrows(IndexOutOfBoundsException.class, () -> storage.writeToNetwork(buffer));
            assertEquals(5, buffer.writerIndex());
        } finally {
            buffer.release();
        }
    }
}
