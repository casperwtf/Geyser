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
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import it.unimi.dsi.fastutil.ints.IntList;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.ZlibCompression;
import org.cloudburstmc.protocol.common.util.Zlib;
import org.geysermc.geyser.level.chunk.BlockStorage;
import org.geysermc.geyser.level.chunk.GeyserChunkSection;
import org.geysermc.geyser.level.chunk.bitarray.BitArray;
import org.geysermc.geyser.level.chunk.bitarray.BitArrayVersion;
import org.geysermc.geyser.network.bedrock.nethernet.codec.NetherNetFrameCodec;
import org.geysermc.geyser.translator.text.MessageTranslator;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.BitStorage;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;

import org.openjdk.jmh.infra.Blackhole;

import java.util.BitSet;
import java.util.Random;
import java.util.concurrent.TimeUnit;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
public class ProfileBenchmark {
    @State(Scope.Thread)
    public static class Blocks {
        @Param({"15", "16", "55", "180"})
        public int entries;
        @Param({"false", "true"})
        public boolean wet;
        private final BitSet water = new BitSet();
        private BitStorage data;
        private BitArrayVersion version;

        @Setup
        public void setup() {
            data = new BitStorage(Math.max(4, Integer.SIZE - Integer.numberOfLeadingZeros(entries - 1)), BlockStorage.SIZE);
            version = BitArrayVersion.forBitsCeil(Integer.SIZE - Integer.numberOfLeadingZeros(entries));
            Random random = new Random(42);
            for (int i = 0; i < BlockStorage.SIZE; i++) {
                data.set(i, random.nextInt(entries));
            }
            if (wet) {
                water.set(1);
            }
        }
    }

    @Benchmark
    public BitArray localBlocks(Blocks blocks, Blackhole sink) {
        int[] water = blocks.water.isEmpty() ? null : new int[BlockStorage.SIZE >> 5];
        BitArray result = JavaLevelChunkWithLightTranslator.convertBlocks(blocks.data, blocks.version, blocks.water, water);
        sink.consume(water);
        return result;
    }

    @State(Scope.Thread)
    public static class Biomes {
        @Param({"1", "2", "3"})
        public int bits;
        private BitStorage data;
        private BitArrayVersion version;

        @Setup
        public void setup() {
            data = new BitStorage(bits, BlockStorage.SIZE);
            version = BitArrayVersion.forBitsCeil(bits);
            for (int i = 0; i < BlockStorage.SIZE; i++) {
                data.set(i, (i * 5 + i / 8) % (1 << bits));
            }
        }
    }

    @Benchmark
    public BitArray localBiomes(Biomes biomes) {
        return JavaLevelChunkWithLightTranslator.convertBlocks(biomes.data, biomes.version, null, null);
    }

    @State(Scope.Thread)
    public static class Chunk {
        private final GeyserChunkSection[] sections = new GeyserChunkSection[16];
        private final BlockStorage[] biomes = new BlockStorage[24];

        @Setup
        public void setup() {
            for (int i = 0; i < sections.length; i++) {
                BlockStorage blocks = new BlockStorage(BitArrayVersion.V4.createArray(BlockStorage.SIZE), IntList.of(0, 200, 300));
                sections[i] = new GeyserChunkSection(new BlockStorage[]{blocks}, i - 4);
            }
            for (int i = 0; i < biomes.length; i++) {
                biomes[i] = new BlockStorage(BitArrayVersion.V2.createArray(BlockStorage.SIZE), IntList.of(0, 4, 8));
            }
        }
    }

    @Benchmark
    public void chunkPayload(Chunk chunk, Blackhole sink) {
        int size = JavaLevelChunkWithLightTranslator.estimateSize(chunk.sections, chunk.sections.length, chunk.biomes);
        ByteBuf buffer = Unpooled.buffer(size + 1);
        try {
            for (GeyserChunkSection section : chunk.sections) {
                section.writeToNetwork(buffer);
            }
            for (BlockStorage biome : chunk.biomes) {
                biome.writeToNetwork(buffer);
            }
            buffer.writeByte(0);
            sink.consume(buffer.array());
        } finally {
            buffer.release();
        }
    }

    @State(Scope.Thread)
    public static class Network {
        @Param({"256", "65536"})
        public int bytes;
        private final ZlibCompression compression = new ZlibCompression(Zlib.RAW);
        private EmbeddedChannel channel;
        private ChannelHandlerContext context;
        private ByteBuf input;

        @Setup
        public void setup() {
            channel = new EmbeddedChannel(new ChannelInboundHandlerAdapter(), NetherNetFrameCodec.INSTANCE);
            context = channel.pipeline().firstContext();
            compression.setLevel(6);
            input = channel.alloc().ioBuffer(bytes);
            Random random = new Random(1234);
            for (int i = 0; i < bytes; i++) {
                input.writeByte(random.nextInt(16));
            }
        }

        @TearDown
        public void close() {
            input.release();
            channel.finishAndReleaseAll();
        }
    }

    @Benchmark
    public int compressBatch(Network network) throws Exception {
        network.input.readerIndex(0);
        ByteBuf encoded = network.compression.encode(network.context, network.input);
        try {
            return encoded.readableBytes();
        } finally {
            encoded.release();
        }
    }

    @Benchmark
    public int netherNetFrame(Network network) {
        ByteBuf batch = network.channel.alloc().ioBuffer(network.bytes).writeBytes(network.input, 0, network.bytes);
        network.channel.writeOutbound(BedrockBatchWrapper.newInstance(batch, null));
        ByteBuf frame = network.channel.readOutbound();
        try {
            return frame.readableBytes();
        } finally {
            frame.release();
        }
    }

    private final Style lore = Style.style(NamedTextColor.DARK_PURPLE, TextDecoration.ITALIC);
    private final Component line = Component.text("Sharpness V", TextColor.color(0x84a1df), TextDecoration.ITALIC);
    private final Component title = Component.text("Raid progress 75%");
    private final Component team = Component.text("[Blue] ", NamedTextColor.BLUE);

    @Benchmark
    public String itemLore() {
        return MessageTranslator.convertMessageAfterClientStyle(line, "en_us", lore);
    }

    @Benchmark
    public String bossBarTitle() {
        return MessageTranslator.convertMessage(title, "en_us");
    }

    @Benchmark
    public String teamPrefix() {
        return MessageTranslator.convertMessageRaw(team, "en_us");
    }
}
