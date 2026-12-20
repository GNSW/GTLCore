// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/** Exact prefix requirements, including inputs returned by the very same operation. */
public record SequenceSummary<K>(Map<K, BigInteger> required, Map<K, BigInteger> delta,
                                 Map<K, BigInteger> peak) {

    public SequenceSummary {
        required = freeze(required);
        delta = freeze(delta);
        peak = freeze(peak);
    }

    private static <K> Map<K, BigInteger> freeze(Map<K, BigInteger> source) {
        if (source.isEmpty()) return Map.of();
        if (source instanceof FrozenValues<?>) return source;
        return new FrozenValues<>(new LinkedHashMap<>(source));
    }

    /** Transfer freshly built maps; the caller must never mutate them again. */
    static <K> SequenceSummary<K> owned(Map<K, BigInteger> required, Map<K, BigInteger> delta, Map<K, BigInteger> peak) {
        return new SequenceSummary<>(new FrozenValues<>(required), new FrozenValues<>(delta), new FrozenValues<>(peak));
    }

    private static final class FrozenValues<K> extends AbstractMap<K, BigInteger> {
        private final Map<K, BigInteger> values;

        FrozenValues(Map<K, BigInteger> owned) { values = Collections.unmodifiableMap(owned); }
        @Override public Set<Entry<K, BigInteger>> entrySet() { return values.entrySet(); }
        @Override public Set<K> keySet() { return values.keySet(); }
        @Override public Collection<BigInteger> values() { return values.values(); }
        @Override public void forEach(BiConsumer<? super K, ? super BigInteger> action) { values.forEach(action); }
        @Override public int size() { return values.size(); }
        @Override public int hashCode() { return values.hashCode(); }
        @Override public BigInteger get(Object key) { return values.get(key); }
        @Override public BigInteger getOrDefault(Object key, BigInteger fallback) { return values.getOrDefault(key, fallback); }
        @Override public boolean containsKey(Object key) { return values.containsKey(key); }
    }

    public static <K> SequenceSummary<K> empty() {
        return new SequenceSummary<>(Map.of(), Map.of(), Map.of());
    }

    public static <K> SequenceSummary<K> recipe(GraphRecipe<K> recipe) {
        Map<K, BigInteger> required = new LinkedHashMap<>(), delta = new LinkedHashMap<>();
        recipe.inputs().forEach((key, value) -> {
            required.put(key, BigInteger.valueOf(value));
            delta.put(key, BigInteger.valueOf(value).negate());
        });
        recipe.outputs().forEach((key, value) -> delta.merge(key, BigInteger.valueOf(value), BigInteger::add));
        Map<K, BigInteger> peak = new LinkedHashMap<>();
        delta.forEach((key, value) -> peak.put(key, value.max(BigInteger.ZERO)));
        return owned(required, delta, peak);
    }

    public SequenceSummary<K> then(SequenceSummary<K> next) {
        Map<K, BigInteger> need = new LinkedHashMap<>(), change = new LinkedHashMap<>(), maximum = new LinkedHashMap<>();
        Set<K> keys = keys();
        keys.addAll(next.keys());
        for (K key : keys) {
            need.put(key, required(key).max(next.required(key).subtract(delta(key))));
            change.put(key, delta(key).add(next.delta(key)));
            maximum.put(key, peak(key).max(delta(key).add(next.peak(key))));
        }
        return owned(need, change, maximum);
    }

    public SequenceSummary<K> repeat(long count) {
        CheckedAmounts.nonNegative(count);
        if (count == 0) return empty();
        BigInteger n = BigInteger.valueOf(count);
        BigInteger preceding = BigInteger.valueOf(count - 1);
        Map<K, BigInteger> need = new LinkedHashMap<>(), change = new LinkedHashMap<>(), maximum = new LinkedHashMap<>();
        for (K key : keys()) {
            BigInteger delta = delta(key);
            need.put(key, delta.signum() < 0 ? required(key).subtract(delta.multiply(preceding)) : required(key));
            change.put(key, delta.multiply(n));
            maximum.put(key, delta.signum() > 0 ? peak(key).add(delta.multiply(preceding)) : peak(key));
        }
        return owned(need, change, maximum);
    }

    public BigInteger required(K key) {
        return required.getOrDefault(key, BigInteger.ZERO);
    }

    public BigInteger delta(K key) {
        return delta.getOrDefault(key, BigInteger.ZERO);
    }

    public BigInteger peak(K key) {
        return peak.getOrDefault(key, BigInteger.ZERO);
    }

    public Set<K> keys() {
        Set<K> keys = new LinkedHashSet<>(required.keySet());
        keys.addAll(delta.keySet());
        return keys;
    }

    public static <K> SequenceSummary<K> of(PlanStep step, Map<String, GraphRecipe<K>> recipes) {
        Map<PlanStep, SequenceSummary<K>> shared = new IdentityHashMap<>();
        var pending = new ArrayList<SummaryFrame>();
        pending.add(new SummaryFrame(step));
        while (!pending.isEmpty()) {
            SummaryFrame frame = pending.get(pending.size() - 1);
            PlanStep child = null;
            if (frame.step instanceof PlanStep.Sequence sequence && frame.child < sequence.children().size())
                child = sequence.children().get(frame.child++);
            else if (frame.step instanceof PlanStep.Repeat repeat && frame.child++ == 0) child = repeat.body();
            if (child == null) {
                shared.put(frame.step, calculate(frame.step, recipes, shared));
                pending.remove(pending.size() - 1);
            } else if (!(child instanceof PlanStep.Batch && frame.step instanceof PlanStep.Sequence)
                    && !shared.containsKey(child)) pending.add(new SummaryFrame(child));
        }
        return shared.get(step);
    }

    private static <K> SequenceSummary<K> calculate(PlanStep step, Map<String, GraphRecipe<K>> recipes,
                                                    Map<PlanStep, SequenceSummary<K>> shared) {
        if (step instanceof PlanStep.Repeat repeat) return shared.get(repeat.body()).repeat(repeat.times());
        Map<K, BigInteger> need = new LinkedHashMap<>(), change = new LinkedHashMap<>(), maximum = new LinkedHashMap<>();
        if (step instanceof PlanStep.Batch batch) {
            append(batch, recipes, need, change, maximum);
            return owned(need, change, maximum);
        }
        for (PlanStep child : ((PlanStep.Sequence) step).children()) {
            if (child instanceof PlanStep.Batch batch) {
                append(batch, recipes, need, change, maximum);
                continue;
            }
            SequenceSummary<K> next = shared.get(child);
            // Only visit the new child's resources. Copying the accumulated prefix
            // at every aisle/step would turn an ordinary chain into quadratic work.
            for (K key : next.delta.keySet()) {
                BigInteger previous = change.getOrDefault(key, BigInteger.ZERO);
                need.put(key, need.getOrDefault(key, BigInteger.ZERO).max(next.required(key).subtract(previous)));
                maximum.put(key, maximum.getOrDefault(key, BigInteger.ZERO).max(previous.add(next.peak(key))));
                change.put(key, previous.add(next.delta(key)));
            }
        }
        return owned(need, change, maximum);
    }

    // Fold a leaf directly into its parent. All three maps built by of()
    // include every touched key, even if its net change is zero.
    private static <K> void append(PlanStep.Batch batch, Map<String, GraphRecipe<K>> recipes,
                                   Map<K, BigInteger> need, Map<K, BigInteger> change, Map<K, BigInteger> maximum) {
        var recipe = recipes.get(batch.recipe());
        if (recipe == null) throw new IllegalArgumentException("Unknown recipe " + batch.recipe());
        if (batch.runs() == 0) return;
        BigInteger runs = BigInteger.valueOf(batch.runs());
        for (var input : recipe.inputs().entrySet()) {
            K key = input.getKey();
            appendPort(key, input.getValue(), recipe.outputs().getOrDefault(key, 0L), runs, need, change, maximum);
        }
        for (var output : recipe.outputs().entrySet()) {
            if (!recipe.inputs().containsKey(output.getKey()))
                appendPort(output.getKey(), 0, output.getValue(), runs, need, change, maximum);
        }
    }

    private static <K> void appendPort(K key, long in, long out, BigInteger runs, Map<K, BigInteger> need,
                                       Map<K, BigInteger> change, Map<K, BigInteger> maximum) {
        var before = change.getOrDefault(key, BigInteger.ZERO);
        // Per-run amounts are nonnegative longs. Only their difference fits
        // unconditionally; the accumulated flow may exceed a machine word.
        var net = BigInteger.valueOf(out - in);
        var after = before.add(runs.equals(BigInteger.ONE) ? net : net.multiply(runs));
        // A growing batch needs its first debit, a shrinking batch its last.
        // Immediately after that last debit and credit we must still own out.
        var floor = out >= in ? BigInteger.valueOf(in).subtract(before) : BigInteger.valueOf(out).subtract(after);
        need.put(key, need.getOrDefault(key, BigInteger.ZERO).max(floor));
        maximum.put(key, maximum.getOrDefault(key, BigInteger.ZERO).max(after));
        change.put(key, after);
    }

    private static final class SummaryFrame {

        final PlanStep step;
        int child;

        SummaryFrame(PlanStep step) {
            this.step = step;
        }
    }
}
