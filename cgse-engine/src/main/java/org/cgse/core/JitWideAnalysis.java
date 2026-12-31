// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.function.BooleanSupplier;
import java.util.function.ToLongFunction;

/**
 * Worker-only certificate for (A^a B^b ...)^k -> A^(ak) B^(bk) ... .
 * Reads immutable bindings, never a live balance. The caller must establish a
 * verified original suffix at a whole-period boundary and exclude variable
 * state returns before applying this proof.
 */
final class JitWideAnalysis<K> {
    private static final int SLICE = 2048;
    private static final long MAX_GROWTH = 416L << 10;
    // Keep the least certain inequalities dynamic. The rest constrain the
    // certified width offline, regardless of how many ports a loop has.
    private static final int LIVE_LOOKUPS = 128;
    private static final long LINE_BYTES = 64;
    private static final BigInteger MAX = BigInteger.valueOf(Long.MAX_VALUE);

    /** Initial forecast minus all pending inputs, plus all pending outputs,
     * respectively. Null means that side has no reliable static bound. */
    record Funding(BigInteger floor, BigInteger ceiling) {}

    private final PlanStep.Sequence body;
    private final Map<String, GraphRecipe<K>> recipes;
    private final BigInteger turns;
    private final Map<K, Funding> funding;
    private final PriorityQueue<Guard<K>> dynamic;
    private final Map<K, Column> columns = new LinkedHashMap<>();
    private int block;
    private long runs, maxPeriods;
    private GraphRecipe<K> recipe;
    private Iterator<Map.Entry<K, Long>> inputs, outputs;
    private Iterator<Map.Entry<K, Column>> resources;
    private Map.Entry<K, Column> current;
    private Line extra;
    private long retained = 768;
    private long guards;
    private Guard<K> head;
    private boolean done;
    private Proof<K> result;

    private static final class Column {
        long delta, loss, peak, grossIn;
        BigInteger exactIn;
        Line extra;

        BigInteger circulation() {
            var in = exactIn == null ? BigInteger.valueOf(grossIn) : exactIn;
            return delta < 0 ? in.add(BigInteger.valueOf(delta)) : in;
        }
    }

    private record Line(long slope, long base, Line next) {}
    private record Guard<K>(K key, long slope, long base, boolean space, long safe, Guard<K> next) {}

    JitWideAnalysis(PlanStep.Sequence body, Map<String, GraphRecipe<K>> recipes) {
        this(body, recipes, Long.MAX_VALUE, null);
    }

    JitWideAnalysis(PlanStep.Sequence body, Map<String, GraphRecipe<K>> recipes,
                    long turns, Map<K, Funding> funding) {
        this.body = body;
        this.recipes = recipes;
        this.maxPeriods = turns;
        this.turns = BigInteger.valueOf(turns);
        this.funding = funding;
        this.dynamic = funding == null ? null : new PriorityQueue<>(LIVE_LOOKUPS,
                Comparator.<Guard<K>>comparingLong(Guard::safe).reversed());
        if (funding != null) retained += 2048;
    }

    // Charge shared plan references only. The per-key estimate includes the
    // column, map entry, table slack and temporary buckets during a resize.
    long bytes() { return retained; }
    Proof<K> result() { return result; }

    boolean advance(long deadlineNanos, BooleanSupplier cancelled) {
        return advance(deadlineNanos, cancelled, MAX_GROWTH);
    }

    boolean advance(long deadlineNanos, BooleanSupplier cancelled, long growth) {
        if (done) return true;
        growth = Math.min(growth, MAX_GROWTH);
        long start = retained;
        for (int work = 0; work < SLICE && retained - start < growth; work++) {
            if ((work & 31) == 0 && cancelled.getAsBoolean()) return reject();
            if (work != 0 && (work & 255) == 0 && System.nanoTime() - deadlineNanos >= 0) return false;
            if (inputs != null && inputs.hasNext()) {
                var input = inputs.next();
                if (!port(input.getKey(), input.getValue(), recipe.outputs().getOrDefault(input.getKey(), 0L)))
                    return reject();
            } else if (outputs != null && outputs.hasNext()) {
                var output = outputs.next();
                // A read/return was already accounted for at the input port.
                if (!recipe.inputs().containsKey(output.getKey()) && !port(output.getKey(), 0, output.getValue()))
                    return reject();
            } else if (block < body.children().size()) {
                if (!(body.children().get(block++) instanceof PlanStep.Batch batch) || batch.runs() == 0)
                    return reject();
                recipe = recipes.get(batch.recipe());
                if (recipe == null || !recipe.configurationInputs().isEmpty()) return reject();
                runs = batch.runs();
                maxPeriods = Math.min(maxPeriods, Long.MAX_VALUE / runs);
                inputs = recipe.inputs().entrySet().iterator();
                outputs = recipe.outputs().entrySet().iterator();
                // Every GraphRecipe has at least one output. Count work by
                // ports, including for a single recipe with a huge slot map.
                work--;
            } else {
                if (resources == null) resources = columns.entrySet().iterator();
                if (extra != null) {
                    if (extra.slope > -current.getValue().delta) guard(extra.slope, extra.base, false);
                    extra = extra.next;
                } else if (resources.hasNext()) {
                    current = resources.next();
                    var c = current.getValue();
                    // Original k turns already guarantee N1+(k-1)*max(0,-D)
                    // and P1+(k-1)*max(0,D). Drop all lines no steeper than
                    // those bounds. This removes even very large feed/sink maps.
                    if (c.peak > 0 && c.peak > c.delta) guard(c.peak, 0, true);
                    if (c.loss > 0 && c.loss > -c.delta) guard(c.loss, 0, false);
                    extra = c.extra;
                } else {
                    if (block == 0 || maxPeriods <= 0 || cancelled.getAsBoolean()) return reject();
                    // At most LIVE_LOOKUPS items. Publish only guards that can
                    // still bind, in increasing order of guaranteed width.
                    while (dynamic != null && !dynamic.isEmpty()) {
                        var g = dynamic.remove();
                        if (g.safe < maxPeriods) retain(g.key, g.slope, g.base, g.space, g.safe);
                    }
                    result = new Proof<>(maxPeriods, head, guards, funding != null);
                    done = true;
                    return true;
                }
            }
        }
        return false;
    }

    private boolean reject() {
        done = true;
        return true;
    }

    private void retain(K key, long slope, long base, boolean space, long safe) {
        guards++;
        head = new Guard<>(key, slope, base, space, safe, head);
        retained += LINE_BYTES;
    }

    private void guard(long slope, long base, boolean space) {
        K key = current.getKey();
        if (funding == null) {
            // Structural-only callers explicitly accept a full live scan.
            retain(key, slope, base, space, 1);
            return;
        }
        if (maxPeriods <= 1) return;
        long safe = guaranteed(funding.get(key), current.getValue(), slope, base, space);
        if (safe >= maxPeriods) return;
        if (dynamic.size() == LIVE_LOOKUPS) {
            if (safe >= dynamic.element().safe) {
                maxPeriods = safe;
                return;
            }
            maxPeriods = Math.min(maxPeriods, dynamic.remove().safe);
        } else retained += LINE_BYTES;
        dynamic.add(new Guard<>(key, slope, base, space, safe, null));
    }

    /**
     * At most T-k complete turns have run at this boundary. Even charging
     * every input outside the region, stock is at least
     * floor + T*in + min(0,(T-k)*D) = floor + T*min(in,out) + k*max(0,-D).
     * Dually free space is >= MAX-ceiling + T*min(in,out) + k*max(0,D).
     * Subtract the last term from the slope, which is strictly steeper by
     * construction. All smaller grants inherit the same proof.
     */
    private long guaranteed(Funding f, Column c, long slope, long base, boolean space) {
        if (f == null || (space ? f.ceiling : f.floor) == null) return 1;
        var initial = space ? MAX.subtract(f.ceiling) : f.floor;
        var room = initial.add(turns.multiply(c.circulation())).subtract(BigInteger.valueOf(base));
        if (room.signum() <= 0) return 1;
        long excess = slope - Math.max(0, space ? c.delta : -c.delta);
        return Math.max(1, room.divide(BigInteger.valueOf(excess)).min(MAX).longValueExact());
    }

    private boolean port(K key, long input, long output) {
        var c = columns.get(key);
        if (c == null) {
            c = new Column();
            columns.put(key, c);
            retained += 176;
        }
        long before = c.delta;
        long change = output - input;
        // A net change or prefix outside [-MAX, MAX] cannot connect two
        // physical long balances. Decline without truncating the witness.
        if (Math.abs(change) > Long.MAX_VALUE / runs) return false;
        long delta = runs * change;
        if (delta > 0 ? before > Long.MAX_VALUE - delta : before < -Long.MAX_VALUE - delta) return false;
        long after = before + delta;
        if (funding != null && input != 0) {
            // A same-key payment/return can have a tiny net change even
            // when gross turnover in just one period exceeds long.
            if (c.exactIn == null && input <= (Long.MAX_VALUE - c.grossIn) / runs) c.grossIn += input * runs;
            else {
                if (c.exactIn == null) {
                    c.exactIn = BigInteger.valueOf(c.grossIn);
                    retained += 96;
                }
                c.exactIn = c.exactIn.add(BigInteger.valueOf(input).multiply(BigInteger.valueOf(runs)));
            }
        }
        c.delta = after;
        c.peak = Math.max(c.peak, after);
        c.loss = Math.max(c.loss, -after);

        // In a block of runs*k operations, payment is due before each
        // return. The worst payment is first for nonnegative net change,
        // last otherwise: X >= min(in,out) - k*min(before,after).
        // Ordinary ports have zero intercept, covered by c.loss above.
        long base = Math.min(input, output);
        long slope = -Math.min(before, after);
        if (base > 0 && slope > 0) {
            if (slope > Long.MAX_VALUE - base) return false;
            var previous = c.extra;
            if (previous != null && previous.slope == slope) {
                if (previous.base < base) c.extra = new Line(slope, base, previous.next);
            } else {
                c.extra = new Line(slope, base, previous);
                retained += LINE_BYTES;
            }
        }
        return true;
    }

    static final class Proof<K> {
        private final long maxPeriods, bytes;
        private final boolean funded;
        private final Guard<K> head;

        private Proof(long maxPeriods, Guard<K> head, long guards, boolean funded) {
            this.maxPeriods = maxPeriods;
            this.funded = funded;
            this.head = head;
            this.bytes = 64 + LINE_BYTES * guards;
        }

        long bytes() { return bytes; }
        boolean funded() { return funded; }

        /** Every retained inequality is monotone in k. A pessimistic global
         * ceiling cannot block an unrelated key: check its own balance. */
        long limit(long remainingPeriods, ToLongFunction<K> forecast, long stockCeiling) {
            long n = Math.min(remainingPeriods, maxPeriods);
            for (var guard = head; guard != null && n > guard.safe; guard = guard.next) {
                if (guard.space && stockCeiling >= 0 && n <= (Long.MAX_VALUE - stockCeiling) / guard.slope)
                    continue;
                long stock = forecast.applyAsLong(guard.key);
                if (stock < 0) return 1;
                long room = guard.space ? Long.MAX_VALUE - stock : stock;
                if (room < guard.base) return 1;
                n = Math.min(n, (room - guard.base) / guard.slope);
            }
            return Math.max(1, n);
        }
    }
}
