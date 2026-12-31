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

    /** Given a paid first run, later runs need only cover the net loss. */
    static BigInteger batchLimit(BigInteger maximum, BigInteger stock, BigInteger required, BigInteger change) {
        if (change.signum() >= 0 || maximum.compareTo(BigInteger.ONE) <= 0) return maximum;
        // Callers have checked stock >= required. A positive first debit
        // leaves room for the final +1, even at Long.MAX_VALUE.
        if (required.signum() > 0 && stock.bitLength() <= 63 && change.bitLength() <= 63) {
            long spent = -change.longValue();
            if (spent <= 0) return BigInteger.ONE; // abs(Long.MIN_VALUE) exceeds this stock
            long count = 1L + (stock.longValue() - required.longValue()) / spent;
            return maximum.bitLength() <= 63 && maximum.longValue() <= count ? maximum : BigInteger.valueOf(count);
        }
        return maximum.min(stock.subtract(required).divide(change.negate()).add(BigInteger.ONE));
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
        return repeat(BigInteger.valueOf(CheckedAmounts.nonNegative(count)));
    }

    SequenceSummary<K> repeat(BigInteger n) {
        if (n.signum() < 0) throw new IllegalArgumentException("Negative repeat");
        if (n.signum() == 0) return empty();
        // A leaf may omit zero requirements on pure outputs. Even the
        // identity repeat must expose the same ordered rows as a word fold.
        BigInteger preceding = n.subtract(BigInteger.ONE);
        Map<K, BigInteger> need = new LinkedHashMap<>(), change = new LinkedHashMap<>(), maximum = new LinkedHashMap<>();
        for (K key : keys()) {
            BigInteger delta = delta(key);
            need.put(key, delta.signum() < 0 ? required(key).subtract(delta.multiply(preceding)) : required(key));
            change.put(key, delta.multiply(n));
            maximum.put(key, delta.signum() > 0 ? peak(key).add(delta.multiply(preceding)) : peak(key));
        }
        return owned(need, change, maximum);
    }

    /** What can restart after delivery, including untouched stock. A
     * conditional program can borrow its prefix and its declared final
     * reserves. Overstating its withdrawal cannot create an extra starter. */
    BigInteger remaining(K key, K target, long amount, Map<K, Long> stock, Map<K, Long> retained) {
        var finalAmount = PlanningInventory.exactAmount(stock, key).max(required(key)).add(delta(key));
        if (key.equals(target)) finalAmount = finalAmount.subtract(BigInteger.valueOf(amount));
        return finalAmount.max(BigInteger.valueOf(retained.getOrDefault(key, 0L)));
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
        var need = new LinkedHashMap<K, BigInteger>();
        var change = new LinkedHashMap<K, BigInteger>();
        var peak = new LinkedHashMap<K, BigInteger>();
        summarize(step, recipes).forEach((key, row) -> {
            need.put(key, row.need());
            change.put(key, row.net());
            peak.put(key, row.peak());
        });
        return owned(need, change, peak);
    }

    /** Replay the same witness, omitting only the upper stock envelope. */
    static <K> void funding(PlanStep witness, Map<String, GraphRecipe<K>> recipes,
                            K target, long amount, Map<K, Long> seeds, BiConsumer<K, BigInteger> accept) {
        var rows = summarize(witness, recipes);
        rows.computeIfAbsent(target, ignored -> new Row());
        for (K key : seeds.keySet()) rows.computeIfAbsent(key, ignored -> new Row());
        rows.forEach((key, row) -> {
            BigInteger goal = PlanningInventory.exactAmount(seeds, key);
            if (key.equals(target)) goal = goal.add(BigInteger.valueOf(amount));
            // The debit prefix already covers a zero final inventory floor.
            var initial = goal.signum() == 0 ? row.need() : row.need().max(goal.subtract(row.net()));
            if (initial.signum() > 0) accept.accept(key, initial);
        });
    }

    // A single table per sequence keeps each key's three prefix quantities
    // together. Published child tables are read-only, including shared bodies.
    private static final class Row {
        private long left, right, top;
        private Wide wide;

        BigInteger need() { return wide == null ? BigInteger.valueOf(left) : wide.need; }
        BigInteger net() { return wide == null ? BigInteger.valueOf(right - left) : wide.net; }
        BigInteger peak() { return wide == null ? BigInteger.valueOf(top - left) : wide.peak; }
        boolean balanced() { return wide == null ? left == right : wide.net.signum() == 0; }

        private Wide promote() {
            if (wide == null) wide = new Wide(need(), net(), peak());
            return wide;
        }

        // Given the minimum opening stock (left), the word finishes at right
        // and peaks at top. The next word has the analogous triple (a,b,h).
        // Align the joining boundary by lifting the lower of right and a.
        // The peaks rise by the same amounts as the endpoints. Testing the two
        // shifted peaks suffices since both endpoints lie below their own peak.
        private boolean extend(long a, long b, long h, long copies) {
            if (copies > 1 && a != b) {
                long delta = Math.abs(a - b);
                if (delta > (Long.MAX_VALUE - h) / (copies - 1)) return false;
                long shift = delta * (copies - 1);
                if (a > b) a += shift;
                else b += shift;
                h += shift;
            }
            long lift = a - right;
            if (lift > 0) {
                if (top > Long.MAX_VALUE - lift) return false;
                left += lift;
                right = b;
                top = Math.max(top + lift, h);
            } else {
                if (h > Long.MAX_VALUE + lift) return false;
                right = b - lift;
                top = Math.max(top, h - lift);
            }
            return true;
        }

        void batch(long in, long out, long runs) {
            if (wide == null && extend(in, out, Math.max(in, out), runs)) return;
            promote().batch(in, out, runs);
        }

        void append(Row part, BigInteger copies) {
            if (wide == null && part.wide == null && copies.bitLength() <= 63 &&
                    extend(part.left, part.right, part.top, copies.longValue())) return;
            promote().append(part.need(), part.net(), part.peak(), copies);
        }
    }

    // Permanently promote only the overflowing key. Use the signed form
    // here so a huge net change does not also have to be stored in both
    // endpoints. Neither representation clips a pulse within the word.
    private static final class Wide {
        private BigInteger need, net, peak;

        Wide(BigInteger need, BigInteger net, BigInteger peak) {
            this.need = need;
            this.net = net;
            this.peak = peak;
        }

        void batch(long in, long out, long runs) {
            var after = ExactAmounts.addProduct(net, out - in, runs);
            // Consumption precedes production, including catalyst returns.
            var paid = out >= in ? net : after;
            long unit = out >= in ? in : out;
            if (paid.signum() < 0 || (paid.bitLength() <= 63 && paid.longValue() < unit))
                need = need.max(BigInteger.valueOf(unit).subtract(paid));
            peak = peak.max(after);
            net = after;
        }

        void append(BigInteger required, BigInteger delta, BigInteger maximum, BigInteger copies) {
            // Copy j starts at net + j*delta. Only the first and last
            // copy can set either extremum, even for nested wide repeats.
            var after = ExactAmounts.addProduct(net, delta, copies);
            var last = copies.equals(BigInteger.ONE) ? net : after.subtract(delta);
            need = need.max(required.subtract(net.min(last)));
            peak = peak.max(maximum.add(net.max(last)));
            net = after;
        }
    }

    private record Part<K>(Map<K, Row> rows, BigInteger copies) {
        void appendTo(Map<K, Row> parent) {
            if (copies.signum() == 0) return;
            rows.forEach((key, row) -> parent.computeIfAbsent(key, k -> new Row()).append(row, copies));
        }
    }

    private static <K> Map<K, Row> summarize(PlanStep step, Map<String, GraphRecipe<K>> recipes) {
        var shared = new IdentityHashMap<PlanStep, Part<K>>();
        var pending = new ArrayList<SummaryFrame>();
        pending.add(new SummaryFrame(step));
        while (!pending.isEmpty()) {
            SummaryFrame frame = pending.get(pending.size() - 1);
            PlanStep child = null;
            if (frame.step instanceof PlanStep.Sequence sequence && frame.child < sequence.children().size())
                child = sequence.children().get(frame.child++);
            else if (frame.step instanceof PlanStep.Repeat repeat && frame.child++ == 0) {
                child = RepeatedBatch.body(repeat, shared);
                frame.body = child;
            }
            if (child == null) {
                shared.put(frame.step, calculate(frame, recipes, shared));
                pending.remove(pending.size() - 1);
            } else if (!(child instanceof PlanStep.Batch && frame.step instanceof PlanStep.Sequence)
                    && !shared.containsKey(child)) pending.add(new SummaryFrame(child));
        }
        var root = shared.get(step);
        if (root.copies.equals(BigInteger.ONE)) return root.rows;
        var rows = new LinkedHashMap<K, Row>();
        root.appendTo(rows);
        return rows;
    }

    private static <K> Part<K> calculate(SummaryFrame frame, Map<String, GraphRecipe<K>> recipes,
                                         Map<PlanStep, Part<K>> shared) {
        var step = frame.step;
        if (step instanceof PlanStep.Repeat) {
            var body = shared.get(frame.body);
            if (body.rows.isEmpty()) return body;
            boolean balanced = true;
            for (var row : body.rows.values()) if (!row.balanced()) {
                balanced = false;
                break;
            }
            var factor = RepeatedBatch.factor(step, frame.body, balanced);
            if (factor.signum() == 0) return new Part<>(Map.of(), BigInteger.ZERO);
            if (factor.equals(BigInteger.ONE)) return body;
            return new Part<>(body.rows, body.copies.equals(BigInteger.ONE) ? factor : body.copies.multiply(factor));
        }
        var rows = new LinkedHashMap<K, Row>();
        if (step instanceof PlanStep.Batch batch) {
            append(batch, recipes, rows);
        } else {
            for (PlanStep child : ((PlanStep.Sequence) step).children()) {
                if (child instanceof PlanStep.Batch batch) append(batch, recipes, rows);
                else shared.get(child).appendTo(rows);
            }
        }
        return new Part<>(rows, BigInteger.ONE);
    }

    private static <K> void append(PlanStep.Batch batch, Map<String, GraphRecipe<K>> recipes,
                                   Map<K, Row> rows) {
        var recipe = recipes.get(batch.recipe());
        if (recipe == null) throw new IllegalArgumentException("Unknown recipe " + batch.recipe());
        if (batch.runs() == 0) return;
        long runs = batch.runs();
        for (var input : recipe.inputs().entrySet()) {
            K key = input.getKey();
            rows.computeIfAbsent(key, k -> new Row()).batch(input.getValue(), recipe.outputs().getOrDefault(key, 0L), runs);
        }
        for (var output : recipe.outputs().entrySet()) {
            if (!recipe.inputs().containsKey(output.getKey()))
                rows.computeIfAbsent(output.getKey(), k -> new Row()).batch(0, output.getValue(), runs);
        }
    }

    private static final class SummaryFrame {

        final PlanStep step;
        PlanStep body;
        int child;

        SummaryFrame(PlanStep step) {
            this.step = step;
        }
    }
}
