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

package org.geysermc.geyser.network.bedrock;

import io.netty.buffer.ByteBuf;
import io.netty.channel.embedded.EmbeddedChannel;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import org.geysermc.geyser.network.bedrock.nethernet.codec.NetherNetFrameCodec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchEncodingTest {
    @Test
    void netherNetPreservesReadableRangeAndOwnership() {
        EmbeddedChannel channel = new EmbeddedChannel(NetherNetFrameCodec.INSTANCE);
        try {
            for (int offset = 0; offset <= 1; offset++) {
                for (int shared = 0; shared < 3; shared++) {
                    ByteBuf input = channel.alloc().ioBuffer().writeZero(offset).writeInt(0x12345678).readerIndex(offset);
                    BedrockBatchWrapper batch = BedrockBatchWrapper.newInstance(input, null);
                    if (shared == 1) {
                        input.retain();
                    } else if (shared == 2) {
                        batch.retain();
                    }
                    try {
                        assertTrue(channel.writeOutbound(batch));
                        ByteBuf frame = channel.readOutbound();
                        try {
                            assertEquals(0, frame.readerIndex());
                            assertEquals(4, frame.readableBytes());
                            assertEquals(0x12345678, frame.readInt());
                            if (shared != 0) {
                                assertEquals(offset, input.readerIndex());
                            }
                        } finally {
                            frame.release();
                        }
                    } finally {
                        if (shared == 1) {
                            input.release();
                        } else if (shared == 2) {
                            batch.release();
                        }
                    }
                    assertEquals(0, input.refCnt());
                }
            }
        } finally {
            channel.finishAndReleaseAll();
        }
    }
}
