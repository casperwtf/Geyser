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
import io.netty.channel.embedded.EmbeddedChannel;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.PacketDirection;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.data.ClientPlayMode;
import org.cloudburstmc.protocol.bedrock.data.InputInteractionModel;
import org.cloudburstmc.protocol.bedrock.data.InputMode;
import org.cloudburstmc.protocol.bedrock.data.PacketRecipient;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper;
import org.cloudburstmc.protocol.bedrock.netty.codec.packet.BedrockPacketCodec_v3;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import org.geysermc.geyser.network.bedrock.GameProtocol;
import org.geysermc.mcprotocollib.network.netty.PacketCodec;
import org.geysermc.mcprotocollib.network.packet.Packet;
import org.geysermc.mcprotocollib.network.packet.PacketRegistry;
import org.geysermc.mcprotocollib.network.session.ClientNetworkSession;
import org.geysermc.mcprotocollib.protocol.MinecraftProtocol;
import org.geysermc.mcprotocollib.protocol.data.ProtocolState;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.ClientboundMoveEntityPosRotPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.player.ServerboundMovePlayerPosRotPacket;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;

import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class PacketBenchmark {
    private final ByteBuf javaFrame = Unpooled.buffer();
    private final ByteBuf bedrockFrame = Unpooled.buffer();
    private final ByteBuf output = Unpooled.buffer();
    private ByteBuf javaPayload;
    private ByteBuf bedrockPayload;
    private int javaId;
    private int bedrockId;
    private PacketRegistry javaRegistry;
    private BedrockCodec bedrockCodec;
    private BedrockCodecHelper helper;
    private EmbeddedChannel javaChannel;
    private EmbeddedChannel bedrockChannel;
    private ServerboundMovePlayerPosRotPacket javaMove;
    private MovePlayerPacket bedrockMove;

    @Setup
    public void setup() {
        setupJava();
        setupBedrock();
    }

    private void setupJava() {
        MinecraftProtocol protocol = new MinecraftProtocol();
        protocol.setInboundState(ProtocolState.GAME);
        protocol.setOutboundState(ProtocolState.GAME);
        ClientNetworkSession session = new ClientNetworkSession(new InetSocketAddress(0), protocol, Runnable::run, null, null);
        javaChannel = new EmbeddedChannel(new PacketCodec(session, true));
        javaRegistry = protocol.getInboundPacketRegistry();
        javaMove = new ServerboundMovePlayerPosRotPacket(true, false, 12.5, 64, -3.25, 45, 0);

        ClientboundMoveEntityPosRotPacket entityMove = new ClientboundMoveEntityPosRotPacket(
                1024, true, 0, false, null, 0.125, 0, -0.25, 45, 0);
        javaId = javaRegistry.getClientboundId(entityMove);
        protocol.getPacketHeader().writePacketId(javaFrame, javaId);
        int javaHeader = javaFrame.writerIndex();
        entityMove.serialize(javaFrame);
        javaPayload = javaFrame.slice(javaHeader, javaFrame.writerIndex() - javaHeader);
        if (!entityMove.equals(decodeJava()) || javaPayload.isReadable() || !entityMove.equals(receiveJava())) {
            throw new IllegalStateException("Invalid Java movement input");
        }

        javaChannel.writeOutbound(javaMove);
        ByteBuf frame = javaChannel.readOutbound();
        try {
            if (protocol.getPacketHeader().readPacketId(frame) != protocol.getOutboundPacketRegistry().getServerboundId(javaMove)
                    || !frame.equals(encodeJava())) {
                throw new IllegalStateException("Invalid Java movement output");
            }
        } finally {
            frame.release();
        }
    }

    private void setupBedrock() {
        bedrockCodec = GameProtocol.getBedrockCodec(GameProtocol.DEFAULT_BEDROCK_PROTOCOL);
        BedrockPacketCodec_v3 codec = new BedrockPacketCodec_v3();
        codec.setCodec(bedrockCodec);
        helper = codec.getHelper();
        bedrockChannel = new EmbeddedChannel();
        bedrockChannel.attr(PacketDirection.ATTRIBUTE).set(PacketDirection.CLIENT_BOUND);
        bedrockChannel.pipeline().addLast(codec);
        bedrockMove = new MovePlayerPacket();
        bedrockMove.setRuntimeEntityId(1024);
        bedrockMove.setMode(MovePlayerPacket.Mode.NORMAL);
        bedrockMove.setPosition(Vector3f.from(12.5f, 65.62f, -3.25f));
        bedrockMove.setRotation(Vector3f.from(0, 45, 45));
        bedrockMove.setOnGround(true);
        bedrockMove.setTick(12345);

        PlayerAuthInputPacket input = playerInput();
        bedrockId = codec.getPacketId(input);
        BedrockPacketWrapper header = BedrockPacketWrapper.create(bedrockId, 0, 0, input, null);
        try {
            codec.encodeHeader(bedrockFrame, header);
        } finally {
            header.release();
        }
        int bedrockHeader = bedrockFrame.writerIndex();
        bedrockCodec.tryEncode(helper, bedrockFrame, input);
        bedrockPayload = bedrockFrame.slice(bedrockHeader, bedrockFrame.writerIndex() - bedrockHeader);

        if (!input.equals(decodeBedrock()) || bedrockPayload.isReadable() || !input.equals(receiveBedrock())) {
            throw new IllegalStateException("Invalid Bedrock movement input");
        }

        BedrockPacketWrapper frame = writeBedrock();
        try {
            codec.decodeHeader(frame.getPacketBuffer(), frame);
            if (frame.getPacketId() != codec.getPacketId(bedrockMove) || !frame.getPacketBuffer().equals(encodeBedrock())) {
                throw new IllegalStateException("Invalid Bedrock movement output");
            }
        } finally {
            frame.release();
        }
    }

    private PlayerAuthInputPacket playerInput() {
        PlayerAuthInputPacket input = new PlayerAuthInputPacket();
        input.setPosition(bedrockMove.getPosition());
        input.setRotation(bedrockMove.getRotation());
        input.setTick(bedrockMove.getTick());
        input.setMotion(Vector2f.from(0, 1));
        input.setInputMode(InputMode.MOUSE);
        input.setPlayMode(ClientPlayMode.NORMAL);
        input.setInputInteractionModel(InputInteractionModel.CROSSHAIR);
        input.getInputData().add(PlayerAuthInputData.UP);
        input.getInputData().add(PlayerAuthInputData.SPRINTING);
        input.setInteractRotation(Vector2f.from(0, 45));
        input.setDelta(Vector3f.from(-0.2f, 0, 0.2f));
        input.setCameraOrientation(Vector3f.from(-0.707f, 0, 0.707f));
        input.setAnalogMoveVector(input.getMotion());
        input.setRawMoveVector(input.getMotion());
        return input;
    }

    @Benchmark
    public ByteBuf encodeJava() {
        javaMove.serialize(output.clear());
        return output;
    }

    @Benchmark
    public Packet decodeJava() {
        return javaRegistry.createClientboundPacket(javaId, javaPayload.readerIndex(0));
    }

    @Benchmark
    public ByteBuf encodeBedrock() {
        bedrockCodec.tryEncode(helper, output.clear(), bedrockMove);
        return output;
    }

    @Benchmark
    public BedrockPacket decodeBedrock() {
        return bedrockCodec.tryDecode(helper, bedrockPayload.readerIndex(0), bedrockId, PacketRecipient.SERVER);
    }

    @Benchmark
    public int sendJava() {
        javaChannel.writeOutbound(javaMove);
        ByteBuf frame = javaChannel.readOutbound();
        try {
            return frame.readableBytes();
        } finally {
            frame.release();
        }
    }

    @Benchmark
    public Packet receiveJava() {
        javaChannel.writeInbound(javaFrame.retainedDuplicate());
        return javaChannel.readInbound();
    }

    private BedrockPacketWrapper writeBedrock() {
        bedrockChannel.writeOutbound(BedrockPacketWrapper.create(0, 0, 0, bedrockMove, null));
        return bedrockChannel.readOutbound();
    }

    @Benchmark
    public int sendBedrock() {
        BedrockPacketWrapper frame = writeBedrock();
        try {
            return frame.getPacketBuffer().readableBytes();
        } finally {
            frame.release();
        }
    }

    @Benchmark
    public BedrockPacket receiveBedrock() {
        bedrockChannel.writeInbound(bedrockFrame.retainedDuplicate());
        BedrockPacketWrapper frame = bedrockChannel.readInbound();
        try {
            return frame.getPacket();
        } finally {
            frame.release();
        }
    }

    @TearDown
    public void tearDown() {
        javaChannel.finishAndReleaseAll();
        bedrockChannel.finishAndReleaseAll();
        boolean javaReleased = javaFrame.release();
        boolean bedrockReleased = bedrockFrame.release();
        output.release();
        if (!javaReleased || !bedrockReleased) {
            throw new IllegalStateException("Channel retained an inbound packet");
        }
    }
}
