// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.Function;
import java.util.function.IntFunction;
/** Strong diamonds for sequential programs, including enabledness and inventory peaks. */
final class PartialOrder<K> implements AutoCloseable, PlanningBudget.Reclaimable {

    private final int size;
    private final IntFunction<SequenceSummary<K>> actions;
    private final PlanningBudget budget;
    // Only queried pairs occupy rows. One 2-bit value suffices for both
    // orientations (unknown / dependent / independent). A missing entry
    // always runs the same exact check.
    private record Row(int index, long[] bits, Row prior) {
        long bytes() { return 48L + 8L * bits.length; }
    }
    private Row[] rows;
    private Row last;

    PartialOrder(List<SequenceSummary<K>> actions, PlanningBudget budget) {
        this(actions.size(), actions::get, budget);
    }

    PartialOrder(int size, IntFunction<SequenceSummary<K>> actions, PlanningBudget budget) {
        this.actions = actions;
        this.size = size;
        this.budget = budget;
    }

    private long indexBytes() { return 16L + 8L * size; }

    boolean independent(int a, int b) {
        if (a == b) return false;
        int i = Math.min(a, b), j = Math.max(a, b) - i - 1;
        Row row = rows == null ? null : rows[i];
        int word = j >>> 5, shift = 2 * (j & 31);
        if (row != null) {
            long seen = row.bits[word] >>> shift & 3;
            if (seen != 0) return seen == 2;
        }
        boolean safe = commute(actions.apply(a), actions.apply(b), budget);
        if (row == null) {
            int words = ((size - i - 2) >>> 5) + 1;
            if (!budget.tryReserveSpare(48L + 8L * words + (rows == null ? indexBytes() : 0))) return safe;
            if (rows == null) rows = new Row[size];
            row = rows[i] = last = new Row(i, new long[words], last);
        }
        row.bits[word] |= (safe ? 2L : 1L) << shift;
        return safe;
    }

    @Override public void trim(long request, PlanningBudget.Pressure level) {
        if (level != PlanningBudget.Pressure.CACHE) return;
        while (last != null && budget.shortage(request) > 0) {
            budget.release(last.bytes());
            rows[last.index] = null;
            last = last.prior;
        }
        if (last == null) close();
    }

    @Override public void close() {
        if (rows == null) return;
        long bytes = indexBytes();
        while (last != null) {
            bytes += last.bytes();
            last = last.prior;
        }
        rows = null;
        budget.release(bytes);
    }

    BitSet after(BitSet sleeping, int action) {
        BitSet result = new BitSet();
        for (int i = sleeping.nextSetBit(0); i >= 0; i = sleeping.nextSetBit(i + 1)) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (independent(i, action)) result.set(i);
        }
        return result;
    }

    /** A stubborn closure may span turns. The caller owns the marking
     * until the intersection with enabled actions is complete. In a
     * nondecreasing model it must also check visibility and the cycle proviso. */
    final class Closure {
        private final BitSet selected = new BitSet(), pending = new BitSet(), omitted, enabled;
        private final Function<K, BigInteger> stock;
        private final Set<K> external;
        private int left, action = -1, other;
        private Iterator<Map.Entry<K, BigInteger>> needs;
        private K missing;

        Closure(BitSet remaining, BitSet enabled, Function<K, BigInteger> stock, Set<K> external) {
            this.enabled = enabled;
            this.stock = stock;
            this.external = external;
            omitted = (BitSet) remaining.clone();
            left = enabled.cardinality();
            if (left > 0) include(enabled.nextSetBit(0));
        }

        private void include(int i) {
            selected.set(i);
            omitted.clear(i);
            pending.set(i);
            if (enabled.get(i)) left--;
        }

        BitSet step() {
            // Once all enabled actions are included no further inspection
            // can change the returned set.
            while (left > 0) {
                if (action < 0) {
                    action = pending.nextSetBit(0);
                    if (action < 0) break;
                    pending.clear(action);
                    other = omitted.nextSetBit(0);
                    missing = null;
                    if (!enabled.get(action)) needs = actions.apply(action).required().entrySet().iterator();
                }
                while (needs != null && needs.hasNext()) {
                    budget.check();
                    var port = needs.next();
                    if (!external.contains(port.getKey()) && stock.apply(port.getKey()).compareTo(port.getValue()) < 0) {
                        missing = port.getKey();
                        needs = null;
                    }
                    if (budget.yieldRequested()) return null;
                }
                needs = null;
                while (other >= 0 && left > 0) {
                    budget.check();
                    // An omitted action must commute with enabled members.
                    // For a disabled member include ALL ways to pay one missing port.
                    if (enabled.get(action) ? !independent(action, other) :
                            missing == null || actions.apply(other).delta(missing).signum() > 0) include(other);
                    other = omitted.nextSetBit(other + 1);
                    if (budget.yieldRequested()) return null;
                }
                action = -1;
            }
            selected.and(enabled);
            return selected;
        }
    }

    static boolean subset(BitSet left, BitSet right) {
        for (int i = left.nextSetBit(0); i >= 0; i = left.nextSetBit(i + 1)) if (!right.get(i)) return false;
        return true;
    }

    static <K> boolean commute(SequenceSummary<K> a, SequenceSummary<K> b, PlanningBudget budget) {
        // Only a nonzero change can affect another action's payment or
        // capacity. Returned catalysts with zero net effect remain covered
        // when the other action changes the same key.
        return preserves(a, b, false, budget) && preserves(b, a, true, budget);
    }

    private static <K> boolean preserves(SequenceSummary<K> a, SequenceSummary<K> b, boolean skipShared, PlanningBudget budget) {
        for (var port : a.delta().entrySet()) {
            budget.check();
            K key = port.getKey();
            if (port.getValue().signum() == 0 || skipShared && b.delta(key).signum() != 0) continue;
            BigInteger need = a.required(key).max(b.required(key));
            // Equal net effects alone are insufficient: either action must
            // remain enabled when the other one fires first.
            if (!a.required(key).max(b.required(key).subtract(a.delta(key))).equals(need) ||
                    !b.required(key).max(a.required(key).subtract(b.delta(key))).equals(need))
                return false;
            BigInteger peak = a.peak(key).max(b.peak(key));
            // Also preserve arbitrary per-resource capacity constraints. Two
            // producers sharing a finite buffer are deliberately dependent.
            if (!a.peak(key).max(a.delta(key).add(b.peak(key))).equals(peak) ||
                    !b.peak(key).max(b.delta(key).add(a.peak(key))).equals(peak))
                return false;
        }
        return true;
    }
}
