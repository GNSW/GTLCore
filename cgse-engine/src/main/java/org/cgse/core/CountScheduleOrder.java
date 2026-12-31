// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Order hints for a single greedy attempt. A stalled hint never rejects the multiset. */
final class CountScheduleOrder<K> implements AutoCloseable {
    static final int PENDING = -2;
    private record Need(int action, BigInteger threshold, boolean returns) {}

    private final CountScheduleInput<K> model;
    private final List<SequenceSummary<K>> actions;
    private final PlanningBudget budget;
    private final Map<K, List<Need>> consumers = new HashMap<>();
    private final BitSet cyclic = new BitSet();
    private final BitSet touched = new BitSet();
    private CountScheduleTopology<K> paths;
    private int[] blocked, change;
    private long memory;
    private int cursor, best, bestCyclic, bestUnlock, bestFunded;

    CountScheduleOrder(CountScheduleInput<K> model, List<SequenceSummary<K>> actions, PlanningBudget budget) {
        this.model = model;
        this.actions = actions;
        this.budget = budget;
        long bytes = 1024L + 32L * actions.size();
        for (var action : actions) {
            budget.check();
            bytes += 256L * action.required().size();
        }
        if (budget.tryReserve(bytes)) memory = bytes;
    }

    boolean available() { return memory != 0; }

    // For an actual debit k -> i, i can lead back to a net source of k
    // precisely when i and k are in the same SCC of the net supply graph.
    // No all-pairs reachability matrix or external source is needed.
    private boolean index(BigInteger[] remaining) {
        if (model.graphMode == GraphMode.FULL) {
            if (paths == null) paths = CountScheduleTopology.netSupply(model, remaining, budget);
            if (!paths.step()) return false;
        }
        blocked = new int[actions.size()];
        change = new int[actions.size()];
        for (int i = 0; i < actions.size(); i++) if (remaining[i].signum() > 0) {
            for (var need : actions.get(i).required().entrySet()) {
                budget.check();
                var k = need.getKey();
                if (model.external.contains(k)) continue;
                boolean returns = paths != null && paths.connected(i, k);
                if (returns) cyclic.set(i);
                consumers.computeIfAbsent(k, unused -> new ArrayList<>()).add(new Need(i, need.getValue(), returns));
            }
        }
        if (paths != null) { paths.close(); paths = null; }
        for (var list : consumers.values()) list.sort((a, b) -> {
            budget.check();
            return a.threshold.compareTo(b.threshold);
        });
        return true;
    }

    int choose(Map<K, BigInteger> held, BigInteger[] remaining, BitSet visited) {
        if (blocked == null && !index(remaining)) return PENDING;
        if (cursor == 0) {
            best = -1;
            Arrays.fill(blocked, 0);
            for (var entry : consumers.entrySet()) {
                var list = entry.getValue();
                int first = above(list, held.getOrDefault(entry.getKey(), BigInteger.ZERO));
                for (int i = first; i < list.size(); i++) {
                    budget.check();
                    blocked[list.get(i).action]++;
                }
            }
        }
        while (cursor < remaining.length) {
            int i = cursor++;
            budget.check();
            if (blocked[i] == 0 && remaining[i].signum() > 0 && (!visited.get(i) || cyclic.get(i)))
                score(i, held, remaining);
            if (budget.yieldRequested() && cursor < remaining.length) return PENDING;
        }
        cursor = 0;
        return best;
    }

    private int above(List<Need> list, BigInteger amount) {
        int lo = 0, hi = list.size();
        while (lo < hi) {
            budget.check();
            int mid = (lo + hi) >>> 1;
            if (list.get(mid).threshold.compareTo(amount) > 0) hi = mid;
            else lo = mid + 1;
        }
        return lo;
    }

    // Only consumers crossing an input threshold can change their funded
    // status. Combine simultaneous debits and credits before scoring.
    private void score(int i, Map<K, BigInteger> held, BigInteger[] remaining) {
        for (var delta : actions.get(i).delta().entrySet()) {
            budget.check();
            var list = consumers.get(delta.getKey());
            int sign = delta.getValue().signum();
            if (list == null || sign == 0) continue;
            var old = held.getOrDefault(delta.getKey(), BigInteger.ZERO);
            var next = old.add(delta.getValue());
            int start = above(list, old.min(next));
            var high = old.max(next);
            for (int p = start; p < list.size() && list.get(p).threshold.compareTo(high) <= 0; p++) {
                budget.check();
                int j = list.get(p).action;
                change[j] -= sign;
                touched.set(j);
            }
        }
        // Subtract the common pre-firing score. A final copy of i is
        // removed from the funded set, but does not count as a new block.
        boolean last = remaining[i].equals(BigInteger.ONE);
        int cycles = last && cyclic.get(i) ? -1 : 0, unlocked = 0;
        for (int j = touched.nextSetBit(0); j >= 0; j = touched.nextSetBit(j + 1)) {
            budget.check();
            if (remaining[j].signum() > 0 && (!last || j != i)) {
                int gain = (blocked[j] + change[j] == 0 ? 1 : 0) - (blocked[j] == 0 ? 1 : 0);
                unlocked += gain;
                if (cyclic.get(j)) cycles += gain;
            }
            change[j] = 0;
        }
        touched.clear();
        int funded = last ? unlocked - 1 : unlocked;
        if (best < 0 || cycles > bestCyclic || cycles == bestCyclic &&
                (unlocked > bestUnlock || unlocked == bestUnlock && funded > bestFunded)) {
            best = i;
            bestCyclic = cycles;
            bestUnlock = unlocked;
            bestFunded = funded;
        }
    }

    BigInteger batch(int action, BigInteger maximum, Map<K, BigInteger> held, BigInteger[] remaining) {
        for (var delta : actions.get(action).delta().entrySet()) {
            if (delta.getValue().signum() >= 0) continue;
            var list = consumers.get(delta.getKey());
            if (list == null) continue;
            for (int p = list.size() - 1; p >= 0; p--) {
                budget.check();
                var need = list.get(p);
                if (need.action == action || !need.returns || remaining[need.action].signum() == 0) continue;
                var spare = held.getOrDefault(delta.getKey(), BigInteger.ZERO).subtract(need.threshold);
                maximum = maximum.min(spare.divide(delta.getValue().negate()).max(BigInteger.ONE));
                break;
            }
        }
        return maximum;
    }

    @Override public void close() {
        if (paths != null) { paths.close(); paths = null; }
        consumers.clear();
        blocked = change = null;
        budget.release(memory);
        memory = 0;
    }
}
