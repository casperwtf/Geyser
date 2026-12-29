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
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.IntLists;
import org.geysermc.geyser.level.chunk.BlockStorage;
import org.geysermc.geyser.level.chunk.GeyserChunkSection;
import org.geysermc.geyser.level.chunk.bitarray.BitArrayVersion;
import org.geysermc.geyser.level.chunk.bitarray.SingletonBitArray;
import org.geysermc.mcprotocollib.protocol.codec.MinecraftTypes;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.ChunkSection;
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

import java.util.Arrays;
import java.util.concurrent.TimeUnit;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class ChunkBenchmark {
    private static final int SECTIONS = 24;
    private static final int BLOCK_REGISTRY_SIZE = 40_000;
    private static final int BIOME_REGISTRY_SIZE = 80;

    public enum Layout {
        SINGLETON(1),
        LOCAL(16),
        WATERLOGGED(64),
        GLOBAL(512);

        private final int states;

        Layout(int states) {
            this.states = states;
        }
    }

    @Param
    public Layout layout;

    private final ChunkSection[] javaSections = new ChunkSection[SECTIONS];
    private final GeyserChunkSection[] bedrockSections = new GeyserChunkSection[SECTIONS];
    private final BlockStorage[] bedrockBiomes = new BlockStorage[SECTIONS];
    private final ByteBuf input = Unpooled.buffer();
    private final ByteBuf output = Unpooled.buffer();

    @Setup
    public void setup() {
        for (int i = 0; i < SECTIONS; i++) {
            int biome = i % 4;
            ChunkSection section = new ChunkSection(0, BLOCK_REGISTRY_SIZE, biome, BIOME_REGISTRY_SIZE);
            javaSections[i] = section;
            bedrockBiomes[i] = singleton(biome);
            bedrockSections[i] = new GeyserChunkSection(createLayers(section, i), i - 4);
        }

        input.writeBytes(serializeJava());
        if (!Arrays.equals(javaSections, deserializeJava()) || input.isReadable()) {
            throw new IllegalStateException("Java chunk did not round-trip");
        }
        ByteBuf bedrock = serializeBedrock();
        if (bedrock.getUnsignedByte(1) != bedrockSections[0].getBlockStorageArray().length
                || bedrock.getByte(2) != -4 || bedrock.getByte(bedrock.writerIndex() - 1) != 0) {
            throw new IllegalStateException("Invalid Bedrock chunk header or border");
        }
    }

    private static BlockStorage singleton(int id) {
        return new BlockStorage(SingletonBitArray.INSTANCE, IntLists.singleton(id));
    }

    private BlockStorage[] createLayers(ChunkSection section, int sectionIndex) {
        if (layout == Layout.SINGLETON) {
            return new BlockStorage[] {singleton(0)};
        }

        BlockStorage blocks = new BlockStorage(0);
        BlockStorage water = layout == Layout.WATERLOGGED ? new BlockStorage(0, BitArrayVersion.V1) : null;
        for (int index = 0; index < BlockStorage.SIZE; index++) {
            int x = index & 15;
            int z = (index >> 4) & 15;
            int y = index >> 8;
            int state = (index + sectionIndex) % layout.states;
            int block = state == 0 ? 0 : 1000 + state;
            section.setBlock(x, y, z, block);
            int bedrockIndex = GeyserChunkSection.blockPosition(x, y, z);
            blocks.setFullBlock(bedrockIndex, block);
            if (water != null && state == 1) {
                water.setFullBlock(bedrockIndex, 9);
            }
        }
        return water == null ? new BlockStorage[] {blocks} : new BlockStorage[] {blocks, water};
    }

    @Benchmark
    public ByteBuf serializeJava() {
        output.clear();
        for (ChunkSection section : javaSections) {
            MinecraftTypes.writeChunkSection(output, section);
        }
        return output;
    }

    @Benchmark
    public ChunkSection[] deserializeJava() {
        input.readerIndex(0);
        ChunkSection[] sections = new ChunkSection[SECTIONS];
        for (int i = 0; i < SECTIONS; i++) {
            sections[i] = MinecraftTypes.readChunkSection(input, BLOCK_REGISTRY_SIZE, BIOME_REGISTRY_SIZE);
        }
        return sections;
    }

    @Benchmark
    public ByteBuf serializeBedrock() {
        output.clear();
        for (GeyserChunkSection section : bedrockSections) {
            section.writeToNetwork(output);
        }
        for (BlockStorage biome : bedrockBiomes) {
            biome.writeToNetwork(output);
        }
        output.writeByte(0);
        return output;
    }

    @TearDown
    public void tearDown() {
        input.release();
        output.release();
    }
}
