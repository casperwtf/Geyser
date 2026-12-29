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

package org.geysermc.geyser.level.particle;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.cloudburstmc.math.vector.Vector3d;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.SpawnParticleEffectPacket;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.mcprotocollib.protocol.data.game.level.particle.ColorParticleData;
import org.geysermc.mcprotocollib.protocol.data.game.level.particle.GeyserParticleData;
import org.geysermc.mcprotocollib.protocol.data.game.level.particle.ParticleData;
import org.geysermc.mcprotocollib.protocol.data.game.level.particle.ParticleType;
import org.geysermc.mcprotocollib.protocol.data.game.level.particle.SpellParticleData;
import org.geysermc.mcprotocollib.protocol.data.game.level.particle.TrailParticleData;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

/**
 * Compares the variables of particles with the same JSON created by Gson.
 */
class ParticleVariablesTest {
    private static final int COLOR = 0xFC7812;

    private final GeyserSession session = mock(GeyserSession.class);

    @Test
    void trailPointsFromEachParticleToTheTarget() {
        Vector3d target = Vector3d.from(10.5, 70.25, -3.75);
        Function<ParticleRandomization, BedrockPacket> particles = map(ParticleType.TRAIL, new TrailParticleData(target, COLOR, 24));
        Random random = new Random(1);
        for (int i = 0; i < 100; i++) {
            Vector3f position = i == 0 ? target.toFloat() : Vector3f.from(random.nextFloat() * 32 - 16, random.nextFloat() * 300, random.nextFloat() / 1e4F);
            Vector3f path = target.toFloat().sub(position);
            float distance = path.length();
            Vector3f direction = distance > 0 ? path.div(distance) : Vector3f.ZERO;
            checkParticle(particles, position, "minecraft:creaking_heart_trail", array(
                    variable("variable.direction", "member_array", array(
                            number(".x", direction.getX()), number(".y", direction.getY()), number(".z", direction.getZ()))),
                    color("variable.color", COLOR),
                    number("variable.max_lifetime", 1.2F),
                    number("variable.particle_initial_speed", distance / 1.2F)));
        }
    }

    @Test
    void variablesAreTheSameForEveryParticle() {
        JsonArray color = array(color("variable.color", COLOR));
        checkParticles(map(ParticleType.EFFECT, new SpellParticleData(COLOR, 1F)), "minecraft:mobspell_emitter", color);
        checkParticles(map(ParticleType.TINTED_LEAVES, new ColorParticleData(COLOR)), "minecraft:biome_tinted_leaves_particle", color);
        checkParticles(map(ParticleType.GEYSER, new GeyserParticleData(3)), "minecraft:geyser_plume", array(
                number("variable.plume_height", 15F), number("variable.active_time", 0.75F)));
        checkParticles(ParticleMapping.ofIdentifier("minecraft:note_particle", Optional.of(new ParticleColor.Constant("variable.note_color", COLOR)))
                .mapParticle(session, null), "minecraft:note_particle", array(color("variable.note_color", COLOR)));
    }

    @Test
    void writesNumbersLikeGson() {
        for (float value : new float[]{0F, -0F, 1F, 0.1F, -12.75F, 1e-7F, 3.4e10F, Float.MIN_VALUE, Float.MAX_VALUE, Float.NaN, Float.NEGATIVE_INFINITY}) {
            assertEquals(array(number("variable.test", value)).toString(),
                    ParticleHelper.serializeVariable("variable.test", ParticleHelper.FLOAT, value));
        }
        assertEquals("[]", ParticleHelper.serializeVariables(List.of()));
    }

    private Function<ParticleRandomization, BedrockPacket> map(ParticleType type, ParticleData data) {
        return ParticleMapping.builtIn(type).mapParticle(session, data);
    }

    private static void checkParticles(Function<ParticleRandomization, BedrockPacket> particles, String identifier, JsonArray variables) {
        checkParticle(particles, Vector3f.from(1, 2, 3), identifier, variables);
        checkParticle(particles, Vector3f.from(-4, 5.5, 6), identifier, variables);
    }

    private static void checkParticle(Function<ParticleRandomization, BedrockPacket> particles, Vector3f position, String identifier, JsonArray variables) {
        SpawnParticleEffectPacket packet = (SpawnParticleEffectPacket) particles.apply(ParticleRandomization.ofStatic(position));
        assertEquals(identifier, packet.getIdentifier());
        assertEquals(position, packet.getPosition());
        assertEquals(variables.toString(), packet.getMolangVariablesJson().orElseThrow());
    }

    private static JsonObject color(String name, int rgb) {
        return variable(name, "member_array", array(
                number(".r", (rgb >> 16 & 0xFF) / 255F), number(".g", (rgb >> 8 & 0xFF) / 255F), number(".b", (rgb & 0xFF) / 255F), number(".a", 1F)));
    }

    private static JsonObject number(String name, float value) {
        return variable(name, "float", new JsonPrimitive(value));
    }

    private static JsonObject variable(String name, String type, JsonElement value) {
        JsonObject typed = new JsonObject();
        typed.addProperty("type", type);
        typed.add("value", value);
        JsonObject variable = new JsonObject();
        variable.addProperty("name", name);
        variable.add("value", typed);
        return variable;
    }

    private static JsonArray array(JsonObject... elements) {
        JsonArray array = new JsonArray();
        for (JsonObject element : elements) {
            array.add(element);
        }
        return array;
    }
}
