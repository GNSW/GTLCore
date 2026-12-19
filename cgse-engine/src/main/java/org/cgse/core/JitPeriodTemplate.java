// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.ToLongFunction;

/** Structure-only certificate for (A^a B^b ...)^n -> A^(an) B^(bn) ...
 * Guard coefficients depend on the binding, never on a particular job's inventory. */
final class JitPeriodTemplate<K> {
    static final int MAX_BLOCKS = 64;
    private static final BigInteger MAX = BigInteger.valueOf(Long.MAX_VALUE);
    private static final BigInteger ZERO = BigInteger.ZERO;
    private final List<Guard<K>> guards;
    private final long maxPeriods;

    private record Guard<K>(K key, BigInteger loss, BigInteger need, BigInteger gain, BigInteger peak) {}

    private JitPeriodTemplate(List<Guard<K>> guards, long maxPeriods) {
        this.guards = List.copyOf(guards);
        this.maxPeriods = maxPeriods;
    }

    /** Also bounds optional worker input and the size of a rewritten suffix. */
    static <K> boolean supports(PlanStep.Sequence body, Map<String, GraphRecipe<K>> recipes) {
        if (body.children().size() < 2 || body.children().size() > MAX_BLOCKS) return false;
        int ports = 512;
        for (var step : body.children()) {
            if (!(step instanceof PlanStep.Batch batch) || batch.runs() == 0) return false;
            var recipe = recipes.get(batch.recipe());
            if (!recipe.configurationInputs().isEmpty()) return false;
            ports -= recipe.inputs().size();
            if (ports < 0) return false;
            ports -= recipe.outputs().size();
            if (ports < 0) return false;
        }
        return true;
    }

    static <K> JitPeriodTemplate<K> compile(PlanStep.Sequence body, Map<String, GraphRecipe<K>> recipes) {
        var guards = new ArrayList<Guard<K>>();
        var prefix = new HashMap<K, BigInteger>();
        long max = Long.MAX_VALUE;
        for (var step : body.children()) {
            var batch = (PlanStep.Batch) step;
            max = Math.min(max, Long.MAX_VALUE / batch.runs());
            var block = SequenceSummary.recipe(recipes.get(batch.recipe())).repeat(batch.runs());
            for (var key : block.keys()) {
                var before = prefix.getOrDefault(key, ZERO);
                var change = block.delta(key);
                var loss = change.negate().max(ZERO);
                var gain = change.max(ZERO);
                // X + n*before must cover need + (n-1)*loss, with the dual ceiling for peak.
                guards.add(new Guard<>(key, loss.subtract(before), block.required(key).subtract(loss),
                        gain.add(before), block.peak(key).subtract(gain)));
                prefix.put(key, before.add(change));
            }
        }
        return new JitPeriodTemplate<>(guards, max);
    }

    long limit(long periods, ToLongFunction<K> forecast) {
        long n = Math.min(periods, maxPeriods);
        for (var guard : guards) {
            var stock = BigInteger.valueOf(forecast.applyAsLong(guard.key));
            n = bound(n, stock.subtract(guard.need), guard.loss);
            n = bound(n, MAX.subtract(stock).subtract(guard.peak), guard.gain);
            if (n <= 1) break;
        }
        // Non-positive coefficients stay valid by the original one-period certificate.
        return Math.max(1, n);
    }

    private static long bound(long n, BigInteger room, BigInteger slope) {
        if (slope.signum() <= 0) return n;
        return room.signum() <= 0 ? 0 : room.divide(slope).min(BigInteger.valueOf(n)).longValueExact();
    }

    /** Worker-only compilation. Each resource is read just once when applying
     * the certificate. A regrouped order must prove even the first period,
     * since a provider may shrink an entire window to a single operation. */
    Compact<K> compact() {
        var grouped = new LinkedHashMap<K, List<Guard<K>>>();
        for (var guard : guards) grouped.computeIfAbsent(guard.key, ignored -> new ArrayList<>()).add(guard);
        var limits = new ArrayList<Resource<K>>(grouped.size());
        grouped.forEach((key, list) -> limits.add(new Resource<>(key,
                Envelope.compile(list, false), Envelope.compile(list, true))));
        return new Compact<>(List.copyOf(limits), maxPeriods);
    }

    private record Line(BigInteger slope, BigInteger intercept) {}

    private record Envelope(BigInteger first, List<Line> lines) {
        static Envelope compile(List<? extends Guard<?>> guards, boolean space) {
            var slopes = new TreeMap<BigInteger, BigInteger>();
            BigInteger first = ZERO;
            for (var guard : guards) {
                var rate = space ? guard.gain : guard.loss;
                var offset = space ? guard.peak : guard.need;
                first = first.max(rate.add(offset));
                if (rate.signum() > 0) slopes.merge(rate, offset, BigInteger::max);
            }
            // For n >= 1 a steeper line already as high at n=1 dominates forever.
            var lines = new ArrayList<Line>();
            BigInteger high = null;
            for (var entry : slopes.descendingMap().entrySet()) {
                var atOne = entry.getKey().add(entry.getValue());
                if (high != null && high.compareTo(atOne) >= 0) continue;
                high = atOne;
                lines.add(new Line(entry.getKey(), entry.getValue()));
            }
            return new Envelope(first, List.copyOf(lines));
        }

        long limit(long n, BigInteger room) {
            if (room.compareTo(first) < 0) return 0;
            for (var line : lines) {
                n = bound(n, room.subtract(line.intercept), line.slope);
                if (n <= 1) break;
            }
            return n;
        }
    }

    private record Resource<K>(K key, Envelope inputs, Envelope space) {}

    record Compact<K>(List<Resource<K>> resources, long maxPeriods) {
        long limit(long periods, ToLongFunction<K> forecast) {
            long n = Math.min(periods, maxPeriods);
            for (var resource : resources) {
                var stock = BigInteger.valueOf(forecast.applyAsLong(resource.key));
                n = resource.inputs.limit(n, stock);
                if (n == 0) return 0;
                n = resource.space.limit(n, MAX.subtract(stock));
                if (n == 0) return 0;
            }
            return n;
        }
    }
}
