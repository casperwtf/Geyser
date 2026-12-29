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

package org.geysermc.geyser.item.custom;

import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.definitions.SimpleItemDefinition;
import org.geysermc.geyser.api.item.custom.v2.CustomItemDefinition;
import org.geysermc.geyser.api.predicate.MinecraftPredicate;
import org.geysermc.geyser.api.predicate.PredicateStrategy;
import org.geysermc.geyser.api.predicate.context.item.ItemPredicateContext;
import org.geysermc.geyser.item.GeyserCustomMappingData;
import org.geysermc.geyser.item.custom.impl.predicates.GeyserRangeDispatchPredicate;
import org.geysermc.geyser.item.custom.impl.predicates.GeyserRangeDispatchPredicate.GeyserRangeDispatchProperty;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class CustomItemMatcherTest {

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8})
    void matchesLikeCheckingOneByOne(int seed) {
        Random random = new Random(seed);
        List<String> tested = new ArrayList<>();
        for (int round = 0; round < 200; round++) {
            List<GeyserCustomMappingData> items = new ArrayList<>();
            while (items.size() < 30) {
                if (random.nextInt(4) == 0) {
                    addRange(items, random);
                } else {
                    List<MinecraftPredicate<? super ItemPredicateContext>> predicates = new ArrayList<>();
                    int count = random.nextInt(20) == 0 ? 0 : 1 + random.nextInt(3);
                    for (int i = 0; i < count; i++) {
                        predicates.add(randomPredicate(random, tested));
                    }
                    items.add(item(items.size(), random.nextBoolean() ? PredicateStrategy.AND : PredicateStrategy.OR, predicates));
                }
            }

            CustomItemMatcher matcher = new CustomItemMatcher(items);
            for (int stack = 0; stack < 10; stack++) {
                ItemPredicateContext context = context(random.nextInt(12) - 1, random.nextInt(12), random.nextInt(5) == 0 ? Float.NaN : random.nextInt(24) / 2F);
                tested.clear();
                ItemDefinition expected = matchOneByOne(items, context);
                List<String> expectedTests = List.copyOf(tested);
                tested.clear();
                assertSame(expected, matcher.match(context));
                assertEquals(expectedTests, tested);
            }
        }
    }

    @Test
    void onlyTestsAFewThresholdsOfARange() {
        List<GeyserCustomMappingData> items = new ArrayList<>();
        for (int threshold = 1000; threshold > 0; threshold--) {
            items.add(item(threshold, PredicateStrategy.AND, List.of(range(GeyserRangeDispatchProperty.CUSTOM_MODEL_DATA, threshold, false))));
        }
        CustomItemMatcher matcher = new CustomItemMatcher(items);

        int[] reads = new int[1];
        ItemPredicateContext context = mock(ItemPredicateContext.class);
        for (int value : new int[]{0, 1, 2, 499, 500, 999, 1000, 5000}) {
            reads[0] = 0;
            when(context.customModelDataFloat(0)).thenAnswer(invocation -> {
                reads[0]++;
                return (float) value;
            });
            ItemDefinition match = matcher.match(context);
            if (value == 0) {
                assertNull(match);
            } else {
                assertEquals(Math.min(value, 1000), match.getRuntimeId());
            }
            assertTrue(reads[0] <= 11, "Read the custom model data " + reads[0] + " times");
        }
    }

    /**
     * Adds items with only a threshold, mostly in order but now and then with one that's out of order or used before.
     */
    private static void addRange(List<GeyserCustomMappingData> items, Random random) {
        GeyserRangeDispatchProperty property = randomProperty(random);
        boolean negated = random.nextBoolean();
        int threshold = random.nextInt(12);
        for (int i = random.nextInt(8); i >= 0; i--) {
            items.add(item(items.size(), random.nextBoolean() ? PredicateStrategy.AND : PredicateStrategy.OR, List.of(range(property, threshold, negated))));
            int step = random.nextInt(6) == 0 ? -1 : random.nextInt(3);
            threshold += negated ? step : -step;
        }
    }

    private static MinecraftPredicate<? super ItemPredicateContext> randomPredicate(Random random, List<String> tested) {
        if (random.nextBoolean()) {
            return range(randomProperty(random), random.nextInt(12), random.nextBoolean());
        }
        // Like predicates from extensions, for which it matters how often and in which order they are tested
        return new CountPredicate("count is a multiple of " + (1 + random.nextInt(6)), tested);
    }

    private static GeyserRangeDispatchProperty randomProperty(Random random) {
        return random.nextBoolean() ? GeyserRangeDispatchProperty.CUSTOM_MODEL_DATA : GeyserRangeDispatchProperty.DAMAGE;
    }

    private static GeyserRangeDispatchPredicate range(GeyserRangeDispatchProperty property, double threshold, boolean negated) {
        return new GeyserRangeDispatchPredicate(property, threshold, 0, false, negated);
    }

    private static GeyserCustomMappingData item(int id, PredicateStrategy strategy, List<MinecraftPredicate<? super ItemPredicateContext>> predicates) {
        CustomItemDefinition definition = mock(CustomItemDefinition.class, withSettings().stubOnly());
        when(definition.predicateStrategy()).thenReturn(strategy);
        when(definition.predicates()).thenReturn(predicates);
        return new GeyserCustomMappingData(definition, new SimpleItemDefinition("test:item_" + id, id, true), id);
    }

    private static ItemPredicateContext context(int damage, int count, float customModelData) {
        ItemPredicateContext context = mock(ItemPredicateContext.class, withSettings().stubOnly());
        when(context.damage()).thenReturn(damage);
        when(context.count()).thenReturn(count);
        when(context.customModelDataFloat(0)).thenReturn(customModelData);
        return context;
    }

    /**
     * How custom items are defined to match, see {@link CustomItemDefinition}.
     */
    private static ItemDefinition matchOneByOne(List<GeyserCustomMappingData> items, ItemPredicateContext context) {
        Map<MinecraftPredicate<? super ItemPredicateContext>, Boolean> results = new HashMap<>();
        for (GeyserCustomMappingData item : items) {
            boolean needsOnlyOneMatch = item.definition().predicateStrategy() == PredicateStrategy.OR;
            boolean allMatch = true;
            for (MinecraftPredicate<? super ItemPredicateContext> predicate : item.definition().predicates()) {
                if (results.computeIfAbsent(predicate, key -> key.test(context))) {
                    if (needsOnlyOneMatch) {
                        return item.itemDefinition();
                    }
                } else {
                    allMatch = false;
                    if (!needsOnlyOneMatch) {
                        break;
                    }
                }
            }
            if (allMatch) {
                return item.itemDefinition();
            }
        }
        return null;
    }

    private record CountPredicate(String name, List<String> tested) implements MinecraftPredicate<ItemPredicateContext> {
        @Override
        public boolean test(ItemPredicateContext context) {
            tested.add(name);
            return context.count() % (name.charAt(name.length() - 1) - '0') == 0;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof CountPredicate predicate && predicate.name.equals(name);
        }

        @Override
        public int hashCode() {
            return name.hashCode();
        }
    }
}
