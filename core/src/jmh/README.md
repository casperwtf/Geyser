# Core microbenchmarks

Run from the repository root. On Windows use `.\gradlew.bat` in place of `./gradlew`.
The `:core:jmh` task runs JMH in the core project directory and accepts JMH CLI options via `--args`.
No Minecraft client, server or listening socket is required.

```sh
# Discover benchmarks
./gradlew :core:jmh --args="-l"

# Quick correctness check across every case
./gradlew :core:jmh --args="-f 1 -wi 1 -w 100ms -i 1 -r 100ms -foe true"

# Measure time and allocation per operation, saving results to core/build/jmh.json
./gradlew :core:jmh --args="-prof gc -foe true -rf json -rff build/jmh.json"

# Focus on one group or one chunk layout
./gradlew :core:jmh --args="PacketBenchmark.*Bedrock -prof gc"
./gradlew :core:jmh --args="ChunkBenchmark -p layout=GLOBAL -prof gc"
```

The defaults are two forks, three one-second warmups and five one-second measurements per fork.
Use the same JDK, JVM options and machine for comparisons. The quick check is too short for performance comparisons.

## Packets

Each operation handles one movement packet from Geyser's perspective. Bedrock uses
Geyser's default processed codec. Java uses MCProtocolLib in the game state.

| Direction | Packet | Payload only | Netty embedded channel |
| --- | --- | --- | --- |
| From Bedrock | PlayerAuthInput | decodeBedrock | receiveBedrock |
| To Java | ServerboundMovePlayerPosRot | encodeJava | sendJava |
| From Java | ClientboundMoveEntityPosRot | decodeJava | receiveJava |
| To Bedrock | MovePlayer | encodeBedrock | sendBedrock |

Payload benchmarks reuse per-thread buffers. Channel benchmarks include packet headers,
Netty pipeline traversal, inbound buffer duplication or outbound buffer allocation, and
release. They stop at the packet codec. Translation, batching, compression, encryption,
thread handoffs and network transport are outside the measurement.

## Chunks

One operation processes 24 synthetic sections with one biome per section. `serializeJava`
and `deserializeJava` use MCProtocolLib's section format. `serializeBedrock` writes
Geyser subchunks, biomes and the empty border marker. Geyser reads Java chunks and
writes Bedrock chunks. The suite excludes block mapping, block entities and outer packets.

| Layout | States per section | Coverage |
| --- | ---: | --- |
| SINGLETON | 1 | All air |
| LOCAL | 16 | Small local palette |
| WATERLOGGED | 64 | Larger local palette and a second Bedrock layer |
| GLOBAL | 512 | Global Java palette and 16-bit Bedrock storage |

Fixture generation, input encoding and validation run during trial setup. Serialization
reuses a grown output buffer. Deserialization includes the decoded section array and its contents.

## Profile hotspots

Run the 25 profile cases with the same timing and allocation settings used for the comparison.

```sh
./gradlew :core:jmh --args="ProfileBenchmark -f 1 -wi 3 -w 1s -i 5 -r 1s -prof gc -foe true -rf json -rff build/profile.json"
```

| Case | Work per operation |
| --- | --- |
| `translateChunk` | Run the whole Java chunk translator on a serialized chunk, up to the finished Bedrock packet. `RANDOM` covers every palette width, `FOREST` has generated caves, ores and trees, and `BORDER` is the same forest with mixed biomes. Setup prints the payload size before and after compression. Block entities and the chunk cache are excluded. |
| `localBlocks` | Convert one section with a local palette, including its Bedrock palette and optionally the water layer. The 15 and 16 entry inputs exercise the width boundary. |
| `localBiomes` | Convert one biome section with a local palette of 1, 2 or 3 bits. |
| `customItem` | Find the custom item for a stack among 64 definitions that each have a custom model data threshold. |
| `particleBurst` | Map a packet with 20 particles. The variables of `TRAIL` depend on each position, those of `EFFECT` are the same for the whole packet. |
| `chunkPayload` | Estimate, allocate and write 16 subchunks, 24 mixed-palette biome sections and a border marker into a fresh heap buffer. |
| `compressBatch` | Compress 256 or 65,536 bytes of repeatable low-entropy data at raw DEFLATE level 6. Input generation and batching are excluded. |
| `netherNetFrame` | Allocate and copy one batch, send it through the outbound frame codec in an embedded channel and release the output. Native WebRTC is excluded. |
| `itemLore`, `bossBarTitle`, `teamPrefix` | Convert a repeated RGB lore line, plain title or named-color prefix. These isolate Geyser text conversion. |

The GC profiler reports JVM heap allocations. Native and pooled direct memory require separate checks.
Inputs are deterministic fixtures. The CPU and allocation profiles contain call stacks without packet data.
