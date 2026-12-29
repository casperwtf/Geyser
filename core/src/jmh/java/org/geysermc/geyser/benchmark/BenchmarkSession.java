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

import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.geysermc.geyser.entity.type.ItemFrameEntity;
import org.geysermc.geyser.erosion.AbstractGeyserboundPacketHandler;
import org.geysermc.geyser.erosion.GeyserboundHandshakePacketHandler;
import org.geysermc.geyser.level.BedrockDimension;
import org.geysermc.geyser.registry.java.JavaRegistryProvider;
import org.geysermc.geyser.registry.type.BlockMappings;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.cache.ChunkCache;
import org.geysermc.geyser.session.cache.CustomBiomeCache;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.Map;

/**
 * A session without a connection or a running Geyser, for benchmarking whole translators.
 * No constructor runs, so apart from what is overridden here every field is null or zero.
 */
public final class BenchmarkSession extends GeyserSession {
    private ChunkCache overworld;
    private CustomBiomeCache customBiomes;
    private AbstractGeyserboundPacketHandler erosion;
    private JavaRegistryProvider registries;
    private BlockMappings mappings;
    private BedrockPacket lastPacket;

    private BenchmarkSession() {
        super(null, null, null);
    }

    public static BenchmarkSession create() {
        return create(null, null);
    }

    public static BenchmarkSession create(@Nullable BlockMappings mappings, @Nullable JavaRegistryProvider registries) {
        BenchmarkSession session = allocate(BenchmarkSession.class);
        session.mappings = mappings;
        session.registries = registries;
        // Not caching the chunks keeps the cache's memory out of the measurements
        session.overworld = allocate(ChunkCache.class);
        session.overworld.setMinY(BedrockDimension.OVERWORLD.minY());
        session.overworld.setHeightY(BedrockDimension.OVERWORLD.height());
        session.customBiomes = new CustomBiomeCache(session);
        session.erosion = new GeyserboundHandshakePacketHandler(session);
        return session;
    }

    private static <T> T allocate(Class<T> type) {
        try {
            Field field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            return type.cast(((Unsafe) field.get(null)).allocateInstance(type));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    public BedrockPacket lastPacket() {
        return lastPacket;
    }

    @Override
    public void sendUpstreamPacket(BedrockPacket packet) {
        lastPacket = packet;
    }

    @Override
    public ChunkCache getChunkCache() {
        return overworld;
    }

    @Override
    public CustomBiomeCache getCustomBiomeCache() {
        return customBiomes;
    }

    @Override
    public AbstractGeyserboundPacketHandler getErosionHandler() {
        return erosion;
    }

    @Override
    public JavaRegistryProvider javaRegistries() {
        return registries;
    }

    @Override
    public BlockMappings getBlockMappings() {
        return mappings;
    }

    @Override
    public BedrockDimension getBedrockDimension() {
        return BedrockDimension.OVERWORLD;
    }

    @Override
    public Map<Vector3i, ItemFrameEntity> getItemFrameCache() {
        return Map.of();
    }
}
