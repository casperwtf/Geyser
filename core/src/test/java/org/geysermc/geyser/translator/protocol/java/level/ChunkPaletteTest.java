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
import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NBTInputStream;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtUtils;
import org.cloudburstmc.protocol.bedrock.packet.LevelChunkPacket;
import org.cloudburstmc.protocol.common.util.VarInts;
import org.geysermc.geyser.erosion.GeyserboundHandshakePacketHandler;
import org.geysermc.geyser.level.BedrockDimension;
import org.geysermc.geyser.level.JavaBiome;
import org.geysermc.geyser.level.block.Blocks;
import org.geysermc.geyser.level.block.type.Block;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.level.block.type.PistonBlock;
import org.geysermc.geyser.level.chunk.BlockStorage;
import org.geysermc.geyser.level.chunk.GeyserChunkSection;
import org.geysermc.geyser.level.chunk.bitarray.BitArrayVersion;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.registry.java.JavaRegistries;
import org.geysermc.geyser.registry.java.JavaRegistryProvider;
import org.geysermc.geyser.registry.java.SimpleJavaRegistry;
import org.geysermc.geyser.registry.type.BlockMappings;
import org.geysermc.geyser.registry.type.GeyserBedrockBlock;
import org.geysermc.geyser.scoreboard.network.util.GeyserMockContext;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.cache.ChunkCache;
import org.geysermc.geyser.session.cache.CustomBiomeCache;
import org.geysermc.geyser.translator.level.block.entity.BedrockChunkWantsBlockEntityTag;
import org.geysermc.geyser.util.ChunkUtils;
import org.geysermc.geyser.util.MinecraftKey;
import org.geysermc.mcprotocollib.protocol.codec.MinecraftTypes;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.BitStorage;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.ChunkSection;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.DataPalette;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.GlobalPalette;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.ListPalette;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.MapPalette;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.Palette;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.PaletteType;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.SingletonPalette;
import org.geysermc.mcprotocollib.protocol.data.game.level.block.BlockEntityInfo;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.level.ClientboundLevelChunkWithLightPacket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.function.IntUnaryOperator;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Reads translated chunks like a Bedrock client does and compares them with the Java chunk they came from.
 */
class ChunkPaletteTest {
    private static final int SECTIONS = 24;
    private static final int BIOMES = 300; // Enough to need the global palette
    private static final int CHUNK_X = 3;
    private static final int CHUNK_Z = -7;

    private final BlockMappings mappings = createMappings();
    private BitSet waterlogged;

    @BeforeEach
    void markWaterlogged() {
        waterlogged = (BitSet) BlockRegistries.WATERLOGGED.get().clone();
        for (int i = 0; i < mappings.getJavaToBedrockBlocks().length; i += 11) {
            BlockRegistries.WATERLOGGED.get().set(i, i != Block.JAVA_AIR_ID);
        }
    }

    @AfterEach
    void restoreWaterlogged() {
        BlockRegistries.WATERLOGGED.get().clear();
        BlockRegistries.WATERLOGGED.get().or(waterlogged);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8})
    void clientSeesTheJavaChunk(int seed) {
        Random random = new Random(seed);
        ChunkSection[] sections = new ChunkSection[SECTIONS];
        for (int i = 0; i < SECTIONS; i++) {
            sections[i] = createSection(i, random, i == 0 ? null : sections[i - 1].getBiomeData());
        }
        GeyserMockContext.mockSession(context -> {
            mockChunkDependencies(context.session());
            byte[] data = serialize(sections);
            new JavaLevelChunkWithLightTranslator().translate(context.session(),
                    new ClientboundLevelChunkWithLightPacket(CHUNK_X, CHUNK_Z, data, Map.of(), new BlockEntityInfo[0], null));

            LevelChunkPacket packet = (LevelChunkPacket) context.nextPacket();
            try {
                checkChunk(sections, packet, context.session());
            } catch (IOException e) {
                throw new AssertionError(e);
            } finally {
                packet.release();
            }
        });
    }

    private static ChunkSection createSection(int index, Random random, DataPalette biomesBelow) {
        int states = BlockRegistries.BLOCK_STATES.get().size();
        // Repeats biomes now and then, both the simple and the mixed ones
        DataPalette biomes;
        if (biomesBelow != null && random.nextInt(3) == 0) {
            biomes = new DataPalette(biomesBelow);
        } else {
            int first = random.nextInt(10);
            int distinct = new int[]{1, 1, 2, 3, 5, 9, 40, 290}[random.nextInt(8)];
            biomes = createBiomes(yzx -> first + random.nextInt(distinct));
        }

        if (index == 0 || index == SECTIONS - 1) {
            return new ChunkSection(0, 0, DataPalette.createForBlockState(Block.JAVA_AIR_ID, states), biomes);
        } else if (index < 4) {
            // One dry block, one waterlogged block
            int state = 11 * random.nextInt(1000) + index % 2 * 11 + 1 - index % 2;
            return new ChunkSection(BlockStorage.SIZE, 0, DataPalette.createForBlockState(state, states), biomes);
        }

        int[] palette = new int[new int[]{2, 3, 4, 7, 8, 15, 16, 17, 32, 33, 64, 65, 128, 200, 256, 400}[random.nextInt(16)]];
        int firstState = random.nextInt(states - palette.length);
        // Block entities of pistons need registries that aren't loaded in tests
        Arrays.setAll(palette, i -> random.nextInt(8) == 0 || BlockState.of(firstState + i).block() instanceof PistonBlock
                ? Block.JAVA_AIR_ID : firstState + i);
        if (random.nextBoolean()) {
            palette[1] = Blocks.LIGHT_BLUE_BED.defaultBlockState().javaId();
        }
        ChunkSection section = new ChunkSection(0, 0, DataPalette.createForBlockState(Block.JAVA_AIR_ID, states), biomes);
        for (int i = 0; i < BlockStorage.SIZE; i++) {
            section.setBlock(i & 15, i >> 8, i >> 4 & 15, palette[random.nextInt(palette.length)]);
        }
        return section;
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
        Palette palette = bits == 1 ? new ListPalette(bits) : bits <= 8 ? new MapPalette(bits) : GlobalPalette.INSTANCE;
        BitStorage storage = new BitStorage(bits, BlockStorage.SIZE);
        for (int yzx = 0; yzx < BlockStorage.SIZE; yzx++) {
            storage.set(yzx, palette.stateToId(biomes[yzx]));
        }
        return DataPalette.create(palette, storage, PaletteType.BIOME, BIOMES);
    }

    private static byte[] serialize(ChunkSection[] sections) {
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

    private void checkChunk(ChunkSection[] sections, LevelChunkPacket packet, GeyserSession session) throws IOException {
        ByteBuf in = packet.getData();
        assertEquals(CHUNK_X, packet.getChunkX());
        assertEquals(CHUNK_Z, packet.getChunkZ());
        assertEquals(SECTIONS - 1, packet.getSubChunksLength()); // The last one is empty

        Map<Vector3i, NbtMap> blockEntities = new HashMap<>();
        for (int i = 0; i < packet.getSubChunksLength(); i++) {
            assertEquals(9, in.readByte());
            int layerCount = in.readByte();
            assertEquals(i - 4, in.readByte());
            int[][] layers = new int[2][];
            for (int layer = 0; layer < layerCount; layer++) {
                layers[layer] = readStorage(in, null);
            }
            for (int yzx = 0; yzx < BlockStorage.SIZE; yzx++) {
                int x = yzx & 15;
                int y = yzx >> 8;
                int z = yzx >> 4 & 15;
                int state = sections[i].getBlock(x, y, z);
                int position = GeyserChunkSection.blockPosition(x, y, z);
                assertEquals(mappings.getBedrockBlockId(state), layers[0] == null ? mappings.getBedrockAir().getRuntimeId() : layers[0][position]);
                assertEquals(BlockRegistries.WATERLOGGED.get().get(state) ? mappings.getBedrockWater().getRuntimeId() : mappings.getBedrockAir().getRuntimeId(),
                        layers[1] == null ? mappings.getBedrockAir().getRuntimeId() : layers[1][position]);
                // Sections with only one block don't get these block entities
                if (BlockState.of(state).block() instanceof BedrockChunkWantsBlockEntityTag block
                        && !(sections[i].getBlockData().getPalette() instanceof SingletonPalette)) {
                    Vector3i blockPosition = Vector3i.from((CHUNK_X << 4) + x, (i - 4 << 4) + y, (CHUNK_Z << 4) + z);
                    blockEntities.put(blockPosition, block.createTag(session, blockPosition, BlockState.of(state)));
                }
            }
        }

        int[] biomes = null;
        for (int i = 0; i < SECTIONS; i++) {
            biomes = readStorage(in, biomes);
            for (int yzx = 0; yzx < BlockStorage.SIZE; yzx++) {
                DataPalette javaBiomes = sections[i].getBiomeData();
                int javaBiome = javaBiomes.getPalette().idToState(javaBiomes.getStorage() == null ? 0 : javaBiomes.getStorage().get(yzx));
                assertEquals(bedrockBiome(javaBiome), biomes[ChunkUtils.indexYZXtoXZY(yzx)]);
            }
        }
        assertEquals(0, in.readByte());

        assertFalse(blockEntities.isEmpty());
        NBTInputStream tags = NbtUtils.createNetworkReader(new ByteBufInputStream(in));
        while (in.isReadable()) {
            NbtMap tag = (NbtMap) tags.readTag();
            assertEquals(blockEntities.remove(Vector3i.from(tag.getInt("x"), tag.getInt("y"), tag.getInt("z"))), tag);
        }
        assertTrue(blockEntities.isEmpty());
    }

    /**
     * @param below what the last storage contained, which is used again if this one says so
     */
    private static int[] readStorage(ByteBuf in, int[] below) {
        int header = in.readUnsignedByte();
        if (header == 0xFF) {
            assertTrue(below != null);
            return below;
        }
        assertEquals(1, header & 1);
        int bits = header >> 1;
        int[] storage = new int[BlockStorage.SIZE];
        int word = 0;
        for (int i = 0; i < storage.length && bits > 0; i++) {
            int inWord = i % (Integer.SIZE / bits);
            if (inWord == 0) {
                word = in.readIntLE();
            }
            storage[i] = word >>> inWord * bits & (1 << bits) - 1;
        }
        int[] palette = new int[bits == 0 ? 1 : VarInts.readInt(in)];
        Arrays.setAll(palette, i -> VarInts.readInt(in));
        for (int i = 0; i < storage.length; i++) {
            storage[i] = palette[storage[i]];
        }
        return storage;
    }

    // Some biomes and blocks have the same Bedrock counterpart
    private static int bedrockBiome(int javaBiome) {
        return javaBiome / 2 + 1;
    }

    private static BlockMappings createMappings() {
        GeyserBedrockBlock[] blocks = new GeyserBedrockBlock[BlockRegistries.BLOCK_STATES.get().size()];
        for (int i = 0; i < blocks.length; i++) {
            blocks[i] = i % 3 == 0 ? new GeyserBedrockBlock(i * 31 % 50021, NbtMap.EMPTY) : blocks[i - 1];
        }
        return BlockMappings.builder()
                .bedrockAir(blocks[Block.JAVA_AIR_ID])
                .bedrockWater(blocks[Blocks.WATER.defaultBlockState().javaId()])
                .javaToBedrockBlocks(blocks)
                .flowerPotBlocks(Map.of())
                .build();
    }

    private void mockChunkDependencies(GeyserSession session) {
        SimpleJavaRegistry<JavaBiome> biomes = new SimpleJavaRegistry<>(JavaRegistries.BIOME);
        for (int i = 0; i < BIOMES; i++) {
            biomes.register(MinecraftKey.key("test:biome_" + i), new JavaBiome(bedrockBiome(i), 0, 0, false, null));
        }
        biomes.freeze();
        JavaRegistryProvider registries = mock(JavaRegistryProvider.class);
        when(registries.registry(JavaRegistries.BIOME)).thenReturn(biomes);
        when(session.javaRegistries()).thenReturn(registries);

        ChunkCache chunkCache = mock(ChunkCache.class);
        when(chunkCache.getChunkMinY()).thenReturn(BedrockDimension.OVERWORLD.minY() >> 4);
        when(chunkCache.getChunkHeightY()).thenReturn(SECTIONS);
        when(session.getChunkCache()).thenReturn(chunkCache);
        when(session.getBedrockDimension()).thenReturn(BedrockDimension.OVERWORLD);
        when(session.getBlockMappings()).thenReturn(mappings);
        when(session.getCustomBiomeCache()).thenReturn(new CustomBiomeCache(session));
        when(session.getErosionHandler()).thenReturn(new GeyserboundHandshakePacketHandler(session));
        when(session.getItemFrameCache()).thenReturn(Map.of());
    }

    @Test
    void estimateFitsAllBiomes() {
        GeyserChunkSection[] sections = {new GeyserChunkSection(new BlockStorage[]{new BlockStorage(0)}, -4)};
        BlockStorage[] biomes = new BlockStorage[24];
        Arrays.setAll(biomes, i -> new BlockStorage(i, BitArrayVersion.V3));
        int size = JavaLevelChunkWithLightTranslator.estimateSize(sections, sections.length, biomes);
        ByteBuf buffer = Unpooled.buffer(size + 1, size + 1);
        try {
            sections[0].writeToNetwork(buffer);
            for (BlockStorage biome : biomes) {
                biome.writeToNetwork(buffer);
            }
            buffer.writeByte(0);
            assertFalse(buffer.writerIndex() > size + 1);
        } finally {
            buffer.release();
        }

        // Sections with the same biomes as the one below only take a single byte
        int first = biomes[0].estimateNetworkSize();
        Arrays.fill(biomes, 1, biomes.length, biomes[0]);
        assertEquals(sections[0].estimateNetworkSize() + first + biomes.length - 1,
                JavaLevelChunkWithLightTranslator.estimateSize(sections, sections.length, biomes));
    }
}
