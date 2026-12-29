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

import com.google.common.collect.Multimap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.kyori.adventure.key.Key;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.geysermc.geyser.api.item.custom.v2.CustomItemDefinition;
import org.geysermc.geyser.api.predicate.MinecraftPredicate;
import org.geysermc.geyser.api.predicate.PredicateStrategy;
import org.geysermc.geyser.api.predicate.context.item.ItemPredicateContext;
import org.geysermc.geyser.item.GeyserCustomMappingData;
import org.geysermc.geyser.item.custom.impl.predicates.GeyserRangeDispatchPredicate;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds the custom item to use for a Java item model. Everything that doesn't depend on the item stack is worked out
 * when the items are registered, as this is looked up for every item that is sent to a player.
 */
public final class CustomItemMatcher {
    private static final byte UNTESTED = 0;
    private static final byte PASSED = 1;
    private static final byte FAILED = 2;

    private final List<Candidate> candidates;
    /**
     * For each candidate, the end of the range it starts: a match in a range means that everything after it in that range matches as well.
     */
    private final int[] rangeEnds;
    /**
     * All different predicates of the candidates. This only works for common predicates that are backed using record classes,
     * since they work with .equals(). JSON mappings use only these common predicates, extensions may not.
     */
    private final List<MinecraftPredicate<? super ItemPredicateContext>> predicates;

    /**
     * @param items the custom items for one Java item model, in the order they should be checked in
     */
    public CustomItemMatcher(Collection<GeyserCustomMappingData> items) {
        List<Candidate> candidates = new ArrayList<>(items.size());
        List<MinecraftPredicate<? super ItemPredicateContext>> predicates = new ArrayList<>();
        Object2IntMap<MinecraftPredicate<? super ItemPredicateContext>> ids = new Object2IntOpenHashMap<>();
        for (GeyserCustomMappingData item : items) {
            CustomItemDefinition definition = item.definition();
            int[] predicateIds = new int[definition.predicates().size()];
            for (int i = 0; i < predicateIds.length; i++) {
                MinecraftPredicate<? super ItemPredicateContext> predicate = definition.predicates().get(i);
                if (!ids.containsKey(predicate)) {
                    ids.put(predicate, predicates.size());
                    predicates.add(predicate);
                }
                predicateIds[i] = ids.getInt(predicate);
            }
            // Without any predicates the item always matches, whatever the strategy is
            boolean needsOnlyOneMatch = definition.predicateStrategy() == PredicateStrategy.OR && predicateIds.length > 0;
            candidates.add(new Candidate(item.itemDefinition(), predicateIds, needsOnlyOneMatch));
        }
        this.candidates = List.copyOf(candidates);
        this.predicates = List.copyOf(predicates);

        this.rangeEnds = new int[candidates.size()];
        for (int i = rangeEnds.length - 1; i >= 0; i--) {
            boolean continues = i + 1 < rangeEnds.length && isRange(candidates.get(i), candidates.get(i + 1));
            rangeEnds[i] = continues ? rangeEnds[i + 1] : i + 1;
        }
    }

    /**
     * Custom model data and damage usually select from many items with one threshold each, sorted by that threshold.
     *
     * @return true if the second candidate always matches when the first one does, because only their thresholds differ
     */
    private boolean isRange(Candidate first, Candidate second) {
        if (first.predicateIds().length != 1 || second.predicateIds().length != 1
                || !(predicates.get(first.predicateIds()[0]) instanceof GeyserRangeDispatchPredicate a)
                || !(predicates.get(second.predicateIds()[0]) instanceof GeyserRangeDispatchPredicate b)) {
            return false;
        }
        return a.rangeProperty() == b.rangeProperty() && a.index() == b.index()
                && a.normalized() == b.normalized() && a.negated() == b.negated()
                && (a.negated() ? a.threshold() <= b.threshold() : a.threshold() >= b.threshold());
    }

    /**
     * @param items the custom items by Java item model, in the order they should be checked in
     */
    public static Map<Key, CustomItemMatcher> byModel(Multimap<Key, GeyserCustomMappingData> items) {
        Map<Key, CustomItemMatcher> matchers = new HashMap<>();
        items.asMap().forEach((model, itemsForModel) -> matchers.put(model, new CustomItemMatcher(itemsForModel)));
        return matchers;
    }

    /**
     * @return the first custom item whose predicates match, or null if there is none
     */
    public @Nullable ItemDefinition match(ItemPredicateContext context) {
        // Predicates are only tested when needed, and only once even if multiple items use them
        byte[] results = new byte[predicates.size()];
        for (int start = 0; start < rangeEnds.length; start = rangeEnds[start]) {
            // Binary search for the first match in this range, which is often just a single candidate
            int first = start;
            int end = rangeEnds[start];
            while (first < end) {
                int middle = (first + end) >>> 1;
                if (matches(candidates.get(middle), context, results)) {
                    end = middle;
                } else {
                    first = middle + 1;
                }
            }
            if (first < rangeEnds[start]) {
                return candidates.get(first).item();
            }
        }
        return null;
    }

    private boolean matches(Candidate candidate, ItemPredicateContext context, byte[] results) {
        for (int id : candidate.predicateIds()) {
            if (results[id] == UNTESTED) {
                results[id] = predicates.get(id).test(context) ? PASSED : FAILED;
            }
            if ((results[id] == PASSED) == candidate.needsOnlyOneMatch()) {
                // Either the one match that was needed, or a mismatch where everything has to match
                return candidate.needsOnlyOneMatch();
            }
        }
        return !candidate.needsOnlyOneMatch();
    }

    private record Candidate(ItemDefinition item, int[] predicateIds, boolean needsOnlyOneMatch) {
    }
}
