// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.IntUnaryOperator;

/** Sparse readiness notifications for the optional component-ordered scan. */
final class CountScheduleReady<K> implements AutoCloseable {
    private final List<SequenceSummary<K>> actions;
    private final Set<K> external;
    private final PlanningBudget budget;
    private final Map<K, Integer> waiting = new HashMap<>();
    // A woken entry has already been scanned. Give such entries
    // precedence over the unread suffix of this component.
    private final PriorityQueue<Integer> ready;
    private int unread = -1;
    private int[] head, next, blocked;
    private int current, live;
    private int previous = -1, unfinished, unchanged;
    private boolean multi, preferComplete, complete, deferred;
    private CountLotProjection.Quota[] quotas;
    private Lot[] lots;
    private int epoch;
    private BigInteger available, period;
    private int sampled = -1;
    private K lastDebit;
    private BigInteger firstOutstanding;
    // During a partial pass, already dispatched rows have left the
    // wait index. Link just these slots in dispatch order. A negative
    // link encodes ~next for a row sharing a material with a peer.
    private int start, tail, unseen = -1, replay;
    private BitSet singleResource;

    private static final class Lot {
        final List<Integer> members = new ArrayList<>();
        int last = -1;
        BigInteger turn;
    }
    private BigInteger divisor = BigInteger.ONE;
    private long memory;

    CountScheduleReady(List<SequenceSummary<K>> actions, int[] component, Set<K> external,
                       BigInteger[] remaining, PlanningBudget budget) {
        this(actions, i -> component[i], maximum(component, budget), external, remaining, budget);
    }

    CountScheduleReady(List<SequenceSummary<K>> actions, CountScheduleTopology<K> topology,
                       Set<K> external, BigInteger[] remaining, PlanningBudget budget) {
        this(actions, topology::position, topology.recipeGroups(), external, remaining, budget);
        var groups = topology.singleResource();
        if (groups == null || !available()) return;
        long bytes = 256L + 48L * topology.largestGroup() + (head.length + 7L) / 8;
        try {
            // Cancellation here must release the base index built above.
            if (!budget.tryReserve(bytes)) return;
            memory += bytes;
            singleResource = new BitSet(head.length);
            var order = new ArrayList<Integer>(topology.largestGroup());
            for (int k = groups.nextSetBit(0); k >= 0; k = groups.nextSetBit(k + 1)) {
                int group = topology.recipeGroups() + 1 - k;
                int first = head[group];
                if (first < 0 || next[first] < 0) continue;
                K key = topology.resource(first);
                for (int j = first; j >= 0; j = next[j]) {
                    budget.check();
                    order.add(j);
                }
                order.sort((i, j) -> compare(i, j, key));
                int previous = -1;
                for (int j : order) {
                    budget.check();
                    if (previous < 0) head[group] = j;
                    else next[previous] = j;
                    previous = j;
                }
                next[previous] = -1;
                singleResource.set(group);
                order.clear();
            }
        } catch (RuntimeException | Error failure) { close(); throw failure; }
    }

    // All other inputs come from earlier components. Swapping a gain
    // ahead of a debit never raises the required stock. Among two gains
    // pay the smaller gross input first. Among two losses restore the
    // larger amount first (apply the gain rule to the reversed trace).
    private int compare(int i, int j, K key) {
        budget.check();
        var a = actions.get(i);
        var b = actions.get(j);
        boolean gain = a.delta(key).signum() >= 0;
        if (gain != (b.delta(key).signum() >= 0)) return gain ? -1 : 1;
        if (gain) return a.required(key).compareTo(b.required(key));
        return b.required(key).add(b.delta(key)).compareTo(a.required(key).add(a.delta(key)));
    }

    private static int maximum(int[] component, PlanningBudget budget) {
        int maximum = 0;
        for (int group : component) {
            budget.check();
            maximum = Math.max(maximum, group);
        }
        return maximum;
    }

    private CountScheduleReady(List<SequenceSummary<K>> actions, IntUnaryOperator component, int maximum,
                               Set<K> external, BigInteger[] remaining, PlanningBudget budget) {
        this.actions = actions;
        this.external = external;
        this.budget = budget;
        ready = new PriorityQueue<>((a, b) -> {
            budget.check();
            return Integer.compare(a, b);
        });
        long bytes = 1024L + 192L * actions.size() + 4L * (maximum + 1L);
        if (maximum == Integer.MAX_VALUE || !budget.tryReserve(bytes)) return;
        memory = bytes;
        try {
            head = new int[maximum + 1];
            next = new int[actions.size()];
            blocked = new int[actions.size()];
            Arrays.fill(head, -1);
            for (int i = actions.size() - 1; i >= 0; i--) {
                budget.check();
                if (remaining[i].signum() == 0) continue;
                int group = component.applyAsInt(i);
                next[i] = head[group];
                head[group] = i;
            }
            reset();
        } catch (RuntimeException | Error failure) { close(); throw failure; }
    }

    boolean available() { return memory != 0; }

    boolean orderedLot() { return singleResource != null && current >= 0 && singleResource.get(current); }
    boolean soleConsumer() { return live == 1; }
    boolean groupCompleted() { return live == 0; }

    void preferCompleteBatches() { preferComplete = true; }

    void lots(List<GraphRecipe<K>> recipes, Map<String, CountLotProjection.Quota> quantities) {
        if (quantities == null) return;
        long bytes = 512L + recipes.size() * 24L + quantities.size() * 320L;
        if (!budget.tryReserve(bytes)) return;
        memory += bytes;
        var byLot = new HashMap<Integer, Lot>();
        quotas = new CountLotProjection.Quota[recipes.size()];
        lots = new Lot[recipes.size()];
        for (int i = 0; i < recipes.size(); i++) {
            budget.check();
            var q = quantities.get(recipes.get(i).id());
            if (q == null) continue;
            quotas[i] = q;
            var lot = byLot.computeIfAbsent(q.lot(), k -> new Lot());
            lot.members.add(i);
            lots[i] = lot;
        }
    }

    void reset() {
        epoch++;
        ready.clear();
        unread = -1;
        waiting.clear();
        unseen = -1;
        replay = 0;
        current = -1;
        live = 0;
        previous = sampled = -1;
        unchanged = 0;
    }

    boolean nextPass() {
        // Remaining counts can only fall within an attempt. Reload the
        // unfinished component, but never rescan the exhausted prefix.
        int completed = live == 0 ? current : current - 1;
        // Two successive transitions without a component change or a
        // completed action distinguish a stall from the first repeat.
        if (current == previous && live == unfinished) unchanged++;
        else unchanged = 0;
        previous = current;
        unfinished = live;
        epoch++;
        ready.clear();
        unread = -1;
        waiting.clear();
        live = 0;
        current = completed;
        return unfinished > 1 && unchanged >= 2;
    }

    /** Valid between a successful choose and the first inventory change. */
    BigInteger availableRuns() { return available; }

    int choose(Map<K, BigInteger> held, BigInteger[] remaining, BitSet visited) {
        // Later components cannot run yet. Avoid inserting, sorting and
        // waking their entire fan-out on every pass through a short cycle.
        while (live == 0) {
            if (current + 1 >= head.length) return -1;
            budget.check();
            lastDebit = null;
            firstOutstanding = null;
            boolean covered = unseen == 0;
            unseen = -1;
            replay = 0;
            divisor = BigInteger.ZERO;
            period = null;
            int first = head[++current];
            if (first < 0) continue;
            complete = deferred = false;
            unread = first;
            if (next[first] < 0) {
                if (remaining[first].signum() > 0) {
                    live = 1;
                    multi = false;
                    divisor = BigInteger.ONE;
                }
                continue;
            }
            boolean retry = current == previous && current != sampled;
            BigInteger smallest = null;
            for (int i = first; i >= 0; i = next[i]) {
                budget.check();
                if (remaining[i].signum() > 0) {
                    live++;
                    if (retry && (smallest == null || smallest.compareTo(remaining[i]) > 0))
                        smallest = remaining[i];
                    if (!divisor.equals(BigInteger.ONE)) divisor = divisor.gcd(remaining[i]);
                }
            }
            multi = live > 1;
            complete = preferComplete && multi;
            if (multi && retry && smallest.compareTo(BigInteger.ONE) > 0) {
                sampled = current;
                period = smallest;
            }
            if (!multi || orderedLot()) { divisor = BigInteger.ONE; period = null; }
            else if (preferComplete && period != null) {
                divisor = BigInteger.ONE;
                if (covered && exactConsumers(remaining)) {
                    // residualLot already clips whole actions here. Recheck
                    // the observed order before spending a starter's returns.
                    complete = false;
                    divisor = period;
                    unread = start;
                    replay = live;
                }
            } else if (preferComplete && current != previous && !divisor.equals(BigInteger.ONE)) unseen = live;
        }
        scan: while (unread >= 0 || !ready.isEmpty() || deferred) {
            // Scattered initial stock can enable a partial lot everywhere.
            // Prefer draining whole actions and waking their successors.
            // If only partial lots remain, release the preference once for
            // this pass so a small seed can still start a real cycle.
            if (unread < 0 && ready.isEmpty()) {
                complete = deferred = false;
                waiting.clear();
                unread = head[current];
                if (unread < 0) break;
            }
            budget.check();
            int id;
            if (!ready.isEmpty()) id = ready.remove();
            else {
                id = unread;
                if (replay == 0) unread = next[id];
                else {
                    int link = blocked[id];
                    unread = --replay == 0 ? -1 : (link < 0 ? ~link : link);
                }
            }
            if (remaining[id].signum() == 0 || visited.get(id)) continue;
            available = remaining[id];
            for (var port : actions.get(id).required().entrySet()) {
                budget.check();
                K key = port.getKey();
                if (external.contains(key)) continue;
                var stock = held.getOrDefault(key, BigInteger.ZERO);
                var limit = stock.compareTo(port.getValue()) < 0 ? BigInteger.ZERO :
                        SequenceSummary.batchLimit(available, stock, port.getValue(), actions.get(id).delta(key));
                if (limit.signum() == 0 || complete && limit.compareTo(available) < 0) {
                    // Only the first unpaid port can unblock this action.
                    // Recheck every port when that material arrives.
                    if (limit.signum() > 0) deferred = true;
                    var previous = waiting.put(key, id);
                    blocked[id] = previous == null ? -1 : previous;
                    continue scan;
                }
                available = limit;
            }
            // A whole action could spend several lots. Keep ordinary
            // sharing throughout that pass even if partial actions follow.
            if (complete) {
                divisor = BigInteger.ONE;
                unseen = -1;
            } else if (unseen > 0) {
                // The caller visits each selected action once per pass.
                // Its wait link is free until the next scan reads it.
                if (unseen == live) start = id;
                else blocked[tail] = blocked[tail] < 0 ? ~id : id;
                tail = id;
                blocked[tail] = 0;
                unseen--;
            }
            return id;
        }
        return -1;
    }

    /**
     * After the first discharge of a component the remaining counts often
     * have the form (k*m + r, m, ..., m). Even a one-unit tail can make
     * their gcd one. Sample the nearest integral ratios for one pass only.
     * The ordinary prefix and count checks decide how many copies can run.
     */
    BigInteger residualLot(BigInteger runs, BigInteger left) {
        return period == null ? runs : runs.min(left.add(period.shiftRight(1)).divide(period));
    }

    /**
     * Pay one integral period per pass, leaving the matching proportions
     * for the next turn. CountSchedule only compresses additional passes
     * after checking the entire prefix and every remaining multiplicity.
     */
    BigInteger periodLimit(BigInteger runs, int recipe, BigInteger[] remaining, BigInteger[] original) {
        var left = remaining[recipe];
        if (!multi || quotas == null || quotas[recipe] == null) {
            if (period != null) return residualLot(runs, left);
            return divisor.equals(BigInteger.ONE) ? runs : runs.min(left.divide(divisor));
        }
        // One converter can become ready near the end of a scan, after
        // its peer has already fired. Keep their prepaid and recurring
        // shares together even if this splits one lot across two scans.
        var lot = lots[recipe];
        var q = quotas[recipe];
        if (lot.members.size() > 1) {
            if (lot.last != epoch) {
                lot.turn = null;
                lot.last = epoch;
                for (int i : lot.members) {
                    budget.check();
                    if (remaining[i].signum() == 0) continue;
                    var turn = quotas[i].turn(original[i], remaining[i]);
                    lot.turn = lot.turn == null ? turn : lot.turn.min(turn);
                }
            }
            if (q.turn(original[recipe], left).compareTo(lot.turn) > 0) return BigInteger.ZERO;
        }
        return q.limit(runs, original[recipe], left);
    }

    // No active action was omitted or completed. Complemented links
    // mark the rows where roundLimit applied. One starter's tail can
    // break the global gcd while all competing rows still divide exactly.
    private boolean exactConsumers(BigInteger[] remaining) {
        boolean marked = false;
        int id = start;
        for (int i = 0; i < live; i++) {
            budget.check();
            int link = blocked[id];
            if (link < 0) {
                var left = remaining[id];
                budget.operation(PlanningBudget.Operation.INTEGER, left.bitLength());
                if (left.remainder(period).signum() != 0) return false;
                marked = true;
            }
            id = link < 0 ? ~link : link;
        }
        return marked;
    }

    // Only the balanced, partial scan shares a freshly made output by
    // integral rounds. A prepaid key can shift credit across rounds.
    BigInteger roundLimit(K key, BigInteger maximum, BigInteger share, BigInteger left,
                          BigInteger stock, BigInteger outstanding, BigInteger delta) {
        if (!preferComplete || divisor.equals(BigInteger.ONE)) return maximum.min(share);
        budget.operations(PlanningBudget.Operation.INTEGER, outstanding.bitLength(), 2);
        if (outstanding.equals(delta.negate().multiply(left))) return maximum.min(share); // no local peer
        if (unseen >= 0) blocked[tail] = -1;
        // C decreases during this scan. Its earlier value for the same
        // key gives a stronger bound even if sampled partway through.
        if (!key.equals(lastDebit)) { lastDebit = key; firstOutstanding = outstanding; }
        var lot = maximum.min(left.divide(divisor));
        if (lot.compareTo(share) <= 0) return lot;

        // All consumers of this key start with d lots and draw at most
        // one this pass. If S is one round's net debit, C still due includes
        // d-1 intact rounds and S >= ceil(C/d). Only waive the second
        // proportional cut on a strict surplus. Gross input checks still apply.
        budget.operations(PlanningBudget.Operation.INTEGER, firstOutstanding.bitLength(), 4);
        var later = divisor.subtract(BigInteger.ONE);
        var least = firstOutstanding.add(later).divide(divisor);
        return stock.compareTo(outstanding.subtract(least.multiply(later))) > 0 ? lot : share;
    }

    void changed(K key) {
        var first = waiting.remove(key);
        if (first == null) return;
        for (int i = first; i >= 0; i = blocked[i]) {
            budget.check();
            ready.add(i);
        }
    }

    void consumed(BigInteger left) {
        if (left.signum() == 0) { live--; unseen = -1; }
    }

    @Override public void close() { budget.release(memory); memory = 0; }
}
