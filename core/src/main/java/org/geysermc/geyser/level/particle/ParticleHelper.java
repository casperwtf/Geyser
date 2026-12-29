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

import org.cloudburstmc.math.vector.Vector3f;

import java.util.Collection;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Writes Molang variables for particles as JSON. This happens for every single particle, so there is no JSON tree in between.
 */
public final class ParticleHelper {
    public static final ValueSerializer<Float> FLOAT = new ValueSerializer<>("float", (json, value) -> json.append(value.floatValue()));
    public static final ValueSerializer<Collection<Variable<?>>> MEMBER_ARRAY = new ValueSerializer<>("member_array", ParticleHelper::writeVariables);
    public static final ValueSerializer<Integer> RGB_COLOR = MEMBER_ARRAY.compose(rgb -> {
        float red = ((rgb >> 16) & 0xFF) / 255.0F;
        float green = ((rgb >> 8) & 0xFF) / 255.0F;
        float blue = (rgb & 0xFF) / 255.0F;

        return List.of(
            createVariable(".r", FLOAT, red),
            createVariable(".g", FLOAT, green),
            createVariable(".b", FLOAT, blue),
            createVariable(".a", FLOAT, 1.0F));
    });
    public static final ValueSerializer<Vector3f> VECTOR3F = MEMBER_ARRAY.compose(vector -> List.of(
        createVariable(".x", FLOAT, vector.getX()),
        createVariable(".y", FLOAT, vector.getY()),
        createVariable(".z", FLOAT, vector.getZ())
    ));

    public static final String DEFAULT_COLOR_VARIABLE = "variable.color";

    private ParticleHelper() {}

    /**
     * @param name the name of the Molang variable. This isn't escaped, so it can't have any characters that JSON would need that for
     */
    public static <T> Variable<T> createVariable(String name, ValueSerializer<T> serializer, T value) {
        return new Variable<>(name, serializer, value);
    }

    public static <T> String serializeVariable(String name, ValueSerializer<T> serializer, T value) {
        return serializeVariables(List.of(createVariable(name, serializer, value)));
    }

    public static String serializeVariables(Collection<Variable<?>> variables) {
        StringBuilder json = new StringBuilder(768); // Fits a trail, which has the most variables
        writeVariables(json, variables);
        return json.toString();
    }

    public static String serializeColor(int rgb) {
        return serializeVariable(DEFAULT_COLOR_VARIABLE, RGB_COLOR, rgb);
    }

    private static void writeVariables(StringBuilder json, Collection<Variable<?>> variables) {
        json.append('[');
        String separator = "";
        for (Variable<?> variable : variables) {
            json.append(separator);
            variable.write(json);
            separator = ",";
        }
        json.append(']');
    }

    public record ValueSerializer<T>(String type, BiConsumer<StringBuilder, T> writer) {

        <C> ValueSerializer<C> compose(Function<C, T> composer) {
            return new ValueSerializer<>(type, (json, value) -> writer.accept(json, composer.apply(value)));
        }
    }

    public record Variable<T>(String name, ValueSerializer<T> serializer, T value) {

        /**
         * @return the same variable with an already serialized value, for when multiple particles use it
         */
        public Variable<String> preSerialized() {
            StringBuilder json = new StringBuilder();
            serializer.writer().accept(json, value);
            return new Variable<>(name, new ValueSerializer<>(serializer.type(), StringBuilder::append), json.toString());
        }

        private void write(StringBuilder json) {
            json.append("{\"name\":\"").append(name).append("\",\"value\":{\"type\":\"").append(serializer.type()).append("\",\"value\":");
            serializer.writer().accept(json, value);
            json.append("}}");
        }
    }
}
