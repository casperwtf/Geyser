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

import com.google.common.collect.MultimapBuilder;
import com.google.common.collect.SortedSetMultimap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import it.unimi.dsi.fastutil.ints.IntList;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.cloudburstmc.math.vector.Vector3d;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.definitions.SimpleItemDefinition;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.ZlibCompression;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.LevelChunkPacket;
import org.cloudburstmc.protocol.common.util.Zlib;
import org.geysermc.geyser.GeyserResources;
import org.geysermc.geyser.api.item.custom.v2.CustomItemBedrockOptions;
import org.geysermc.geyser.api.item.custom.v2.CustomItemDefinition;
import org.geysermc.geyser.api.item.custom.v2.component.ItemDataComponentMap;
import org.geysermc.geyser.api.predicate.MinecraftPredicate;
import org.geysermc.geyser.api.predicate.PredicateStrategy;
import org.geysermc.geyser.api.predicate.context.item.ItemPredicateContext;
import org.geysermc.geyser.api.util.Identifier;
import org.geysermc.geyser.benchmark.BenchmarkSession;
import org.geysermc.geyser.benchmark.ChunkFixture;
import org.geysermc.geyser.item.GeyserCustomMappingData;
import org.geysermc.geyser.item.Items;
import org.geysermc.geyser.item.custom.CustomItemMatcher;
import org.geysermc.geyser.item.custom.impl.predicates.GeyserRangeDispatchPredicate;
import org.geysermc.geyser.item.custom.impl.predicates.GeyserRangeDispatchPredicate.GeyserRangeDispatchProperty;
import org.geysermc.geyser.level.JavaBiome;
import org.geysermc.geyser.level.chunk.BlockStorage;
import org.geysermc.geyser.level.chunk.GeyserChunkSection;
import org.geysermc.geyser.level.chunk.PaletteTranscoder;
import org.geysermc.geyser.level.chunk.bitarray.BitArrayVersion;
import org.geysermc.geyser.level.particle.ParticleMapping;
import org.geysermc.geyser.level.particle.ParticleRandomization;
import org.geysermc.geyser.network.bedrock.nethernet.codec.NetherNetFrameCodec;
import org.geysermc.geyser.registry.java.JavaRegistries;
import org.geysermc.geyser.registry.java.JavaRegistry;
import org.geysermc.geyser.registry.java.JavaRegistryKey;
import org.geysermc.geyser.registry.java.JavaRegistryProvider;
import org.geysermc.geyser.registry.java.SimpleJavaRegistry;
import org.geysermc.geyser.registry.populator.DataComponentRegistryPopulator;
import org.geysermc.geyser.registry.type.BlockMappings;
import org.geysermc.geyser.registry.type.ItemMapping;
import org.geysermc.geyser.session.cache.tags.Tag;
import org.geysermc.geyser.translator.item.CustomItemTranslator;
import org.geysermc.geyser.translator.text.MessageTranslator;
import org.geysermc.geyser.util.MinecraftKey;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.BitStorage;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.CustomModelData;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponentTypes;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponents;
import org.geysermc.mcprotocollib.protocol.data.game.level.block.BlockEntityInfo;
import org.geysermc.mcprotocollib.protocol.data.game.level.particle.ParticleData;
import org.geysermc.mcprotocollib.protocol.data.game.level.particle.ParticleType;
import org.geysermc.mcprotocollib.protocol.data.game.level.particle.SpellParticleData;
import org.geysermc.mcprotocollib.protocol.data.game.level.particle.TrailParticleData;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.level.ClientboundLevelChunkWithLightPacket;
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

import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.IntStream;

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
        private final PaletteTranscoder transcoder = new PaletteTranscoder();
        private final BitSet water = new BitSet();
        private BitStorage data;
        private int[] bedrockIds;

        @Setup
        public void setup() {
            data = new BitStorage(Math.max(4, Integer.SIZE - Integer.numberOfLeadingZeros(entries - 1)), BlockStorage.SIZE);
            bedrockIds = IntStream.range(0, entries).toArray();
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
    public BlockStorage localBlocks(Blocks blocks, Blackhole sink) {
        blocks.transcoder.read(blocks.data);
        if (blocks.wet) {
            sink.consume(blocks.transcoder.write(blocks.water, 0, 1));
        }
        return blocks.transcoder.write(blocks.bedrockIds);
    }

    @State(Scope.Thread)
    public static class Biomes {
        @Param({"1", "2", "3"})
        public int bits;
        private final PaletteTranscoder transcoder = new PaletteTranscoder();
        private BitStorage data;
        private int[] bedrockIds;

        @Setup
        public void setup() {
            data = new BitStorage(bits, BlockStorage.SIZE);
            bedrockIds = IntStream.range(0, 1 << bits).toArray();
            for (int i = 0; i < BlockStorage.SIZE; i++) {
                data.set(i, (i * 5 + i / 8) % (1 << bits));
            }
        }
    }

    @Benchmark
    public BlockStorage localBiomes(Biomes biomes) {
        biomes.transcoder.read(biomes.data);
        return biomes.transcoder.write(biomes.bedrockIds);
    }

    @State(Scope.Thread)
    public static class JavaChunk {
        @Param
        public ChunkFixture.Terrain terrain;
        private final JavaLevelChunkWithLightTranslator translator = new JavaLevelChunkWithLightTranslator();
        private final ZlibCompression compression = new ZlibCompression(Zlib.RAW);
        private final EmbeddedChannel channel = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
        private BenchmarkSession session;
        private ClientboundLevelChunkWithLightPacket packet;

        @Setup
        public void setup() throws Exception {
            compression.setLevel(6);
            BlockMappings mappings = ChunkFixture.loadMappings();
            SimpleJavaRegistry<JavaBiome> biomes = new SimpleJavaRegistry<>(JavaRegistries.BIOME);
            for (int i = 0; i < ChunkFixture.BIOMES; i++) {
                biomes.register(MinecraftKey.key("benchmark:biome_" + i), new JavaBiome(i, 0.5F, 0.5F, true, null));
            }
            biomes.freeze();
            session = BenchmarkSession.create(mappings, new BiomeProvider(biomes));
            packet = new ClientboundLevelChunkWithLightPacket(3, -7, ChunkFixture.generate(terrain, mappings),
                    Map.of(), new BlockEntityInfo[0], null);
            System.out.printf("%s chunk: %d bytes from Java, %d bytes to Bedrock, %d bytes deflated%n",
                    terrain, packet.getChunkData().length, translate().readableBytes(), compress(translate()));
        }

        private ByteBuf translate() {
            translator.translate(session, packet);
            return ((LevelChunkPacket) session.lastPacket()).getData();
        }

        private int compress(ByteBuf payload) throws Exception {
            ByteBuf batch = channel.alloc().ioBuffer(payload.readableBytes()).writeBytes(payload);
            ByteBuf compressed = compression.encode(channel.pipeline().firstContext(), batch);
            try {
                return compressed.readableBytes();
            } finally {
                compressed.release();
                batch.release();
            }
        }

        @TearDown
        public void close() {
            channel.finishAndReleaseAll();
        }
    }

    private record BiomeProvider(JavaRegistry<JavaBiome> biomes) implements JavaRegistryProvider {
        @Override
        @SuppressWarnings("unchecked")
        public <T> JavaRegistry<T> registry(JavaRegistryKey<T> registryKey) {
            return (JavaRegistry<T>) biomes;
        }

        @Override
        public IntList rawTag(Tag<?> tag) {
            throw new UnsupportedOperationException();
        }
    }

    @Benchmark
    public ByteBuf translateChunk(JavaChunk chunk) {
        return chunk.translate();
    }

    @State(Scope.Thread)
    public static class CustomItems {
        private static final int DEFINITIONS = 64;
        private final BenchmarkSession session = BenchmarkSession.create();
        private final DataComponents components = new DataComponents(new HashMap<>());
        private ItemMapping mapping;

        @Setup
        public void setup() {
            DataComponentRegistryPopulator.load(GeyserResources.DEFAULT);
            Key model = MinecraftKey.key("benchmark:model");
            SortedSetMultimap<Key, GeyserCustomMappingData> definitions = MultimapBuilder.hashKeys()
                    .treeSetValues(Comparator.comparingInt(GeyserCustomMappingData::integerId).reversed()).build();
            for (int i = 1; i <= DEFINITIONS; i++) {
                definitions.put(model, new GeyserCustomMappingData(new RangeDefinition(i),
                        new SimpleItemDefinition("benchmark:item_" + i, i, true), i));
            }
            mapping = ItemMapping.builder().javaItem(Items.PAPER).customItems(CustomItemMatcher.byModel(definitions)).build();
            components.put(DataComponentTypes.ITEM_MODEL, model);
            components.put(DataComponentTypes.CUSTOM_MODEL_DATA, new CustomModelData(List.of(20F), List.of(), List.of(), List.of()));
            if (CustomItemTranslator.getCustomItem(session, 1, components, mapping).getRuntimeId() != 20) {
                throw new IllegalStateException("Matched the wrong custom item");
            }
        }
    }

    private record RangeDefinition(List<MinecraftPredicate<? super ItemPredicateContext>> predicates) implements CustomItemDefinition {
        private RangeDefinition(int threshold) {
            this(List.of(new GeyserRangeDispatchPredicate(GeyserRangeDispatchProperty.CUSTOM_MODEL_DATA, threshold)));
        }

        @Override
        public PredicateStrategy predicateStrategy() {
            return PredicateStrategy.AND;
        }

        @Override
        public int priority() {
            return 0;
        }

        @Override
        public Identifier bedrockIdentifier() {
            throw new UnsupportedOperationException();
        }

        @Override
        public String displayName() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Identifier model() {
            throw new UnsupportedOperationException();
        }

        @Override
        public String icon() {
            throw new UnsupportedOperationException();
        }

        @Override
        public CustomItemBedrockOptions bedrockOptions() {
            throw new UnsupportedOperationException();
        }

        @Override
        public ItemDataComponentMap components() {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<Identifier> removedComponents() {
            throw new UnsupportedOperationException();
        }
    }

    @Benchmark
    public ItemDefinition customItem(CustomItems items) {
        return CustomItemTranslator.getCustomItem(items.session, 1, items.components, items.mapping);
    }

    @State(Scope.Thread)
    public static class Particles {
        @Param({"TRAIL", "EFFECT"})
        public ParticleType type;
        private final BenchmarkSession session = BenchmarkSession.create();
        private final ParticleRandomization[] particles = new ParticleRandomization[20];
        private ParticleMapping mapping;
        private ParticleData data;

        @Setup
        public void setup() {
            mapping = ParticleMapping.builtIn(type);
            data = type == ParticleType.TRAIL
                    ? new TrailParticleData(Vector3d.from(10.5, 70.25, -3.75), 0xFC7812, 24)
                    : new SpellParticleData(0x3F76E4, 1F);
            Random random = new Random(42);
            Arrays.setAll(particles, i -> ParticleRandomization.ofStatic(
                    Vector3f.from(random.nextFloat() * 16, 64 + random.nextFloat() * 16, random.nextFloat() * 16)));
        }
    }

    @Benchmark
    public void particleBurst(Particles burst, Blackhole sink) {
        Function<ParticleRandomization, BedrockPacket> constructor = burst.mapping.mapParticle(burst.session, burst.data);
        for (ParticleRandomization particle : burst.particles) {
            sink.consume(constructor.apply(particle));
        }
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
