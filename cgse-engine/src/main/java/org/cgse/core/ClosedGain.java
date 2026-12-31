// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.util.*;
import java.util.function.Function;

import static java.math.BigInteger.valueOf;

/**
 * A closed chain of single-output conversions feeding a growing recipe.
 * Measure the whole chain in units of the startup material. Before the
 * first growth operation no allowed recipe can increase that sum. Thus
 * credit below the input lot cannot restart even if all raw inputs are
 * supplied. Credit above it proves nothing about rounding or ordering.
 */
final class ClosedGain<K> implements AutoCloseable {
    private final K anchor;
    private K root;
    private Iterator<K> candidates;
    private GraphRecipe<K> joining;
    private boolean seeking, optional;
    private final Set<K> external;
    private final Function<K, List<GraphRecipe<K>>> sources;
    private final PlanningBudget budget;
    private Map<K, ExactRational> weights = new LinkedHashMap<>();
    private K key;
    private ExactRational weight = ExactRational.ONE, gain;
    private GraphRecipe<K> growth, opening;
    private Iterator<K> ports;
    private long lot, memory;

    ClosedGain(K root, Set<K> external, Function<K, List<GraphRecipe<K>>> sources, PlanningBudget budget) {
        anchor = this.root = this.key = root;
        this.external = external;
        this.sources = sources;
        this.budget = budget;
    }

    ClosedGain<K> optional() {
        optional = true;
        return this;
    }

    boolean step() {
        budget.check();
        if (seeking) {
            if (!candidates.hasNext()) return true;
            key = root = candidates.next();
            weight = ExactRational.ONE;
            seeking = false;
        }
        if (!inspect()) return false;
        if (growth != null || candidates == null) return true;
        weights = new LinkedHashMap<>();
        budget.release(memory);
        memory = 0;
        seeking = true;
        return false;
    }

    private boolean inspect() {
        if (ports != null) {
            K input = ports.next();
            if (!input.equals(root) && weights.containsKey(input)) {
                opening = null;
                gain = null;
                ports = null;
                return true;
            }
            if (ports.hasNext()) return false;
            growth = opening;
            ports = null;
            return true;
        }
        var producers = sources.apply(key);
        if (producers == null || producers.size() != 1 || external.contains(key) || weights.containsKey(key)) return true;
        var recipe = producers.get(0);
        if (recipe.outputs().size() != 1 || !recipe.configurationInputs().isEmpty() ||
                recipe.inputs().containsKey(key)) return true;
        int bytes = 224 + (weight.numerator().bitLength() + weight.denominator().bitLength()) / 8;
        if (optional) {
            if (!budget.tryReserve(bytes)) {
                candidates = null;
                return true;
            }
        } else budget.reserve(bytes);
        memory += bytes;
        weights.put(key, weight);
        if (recipe.inputs().size() > 1 && candidates == null && !recipe.inputs().containsKey(root)) {
            // A seed can be stored in *any* stage, including the gain
            // product. Find the one path back through this junction.
            joining = recipe;
            candidates = recipe.inputs().keySet().iterator();
            return true;
        }
        try {
            var gross = weight.multiply(ExactRational.of(valueOf(recipe.outputs().get(key))));
            if (recipe.inputs().containsKey(root)) {
                if (joining != null && (recipe != joining || !weights.containsKey(anchor))) return true;
                lot = recipe.inputs().get(root);
                var excess = gross.subtract(ExactRational.of(valueOf(lot)));
                if (excess.signum() > 0) {
                    // Besides the startup lot, no previously priced
                    // conversion can be spent by the growing action.
                    opening = recipe;
                    gain = excess;
                    ports = recipe.inputs().keySet().iterator();
                    return false;
                }
                return true;
            }
            if (recipe.inputs().size() != 1) return true;
            var edge = recipe.inputs().entrySet().iterator().next();
            weight = gross.divide(ExactRational.of(valueOf(edge.getValue())));
            key = edge.getKey();
            return false;
        } catch (ExactRational.PrecisionLimit tooWide) {
            return true;
        }
    }

    K anchor() { return anchor; }
    K root() { return root; }
    long lot() { return lot; }
    ExactRational gain() { return gain; }
    GraphRecipe<K> growth() { return growth; }
    Map<K, ExactRational> weights() { return weights; }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
