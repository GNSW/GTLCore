// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntUnaryOperator;

/**
 * Positive witness for a stalled flow whose inventory fits in a word. A state
 * is a physical inventory after a complete firing. Inside one firing, merge
 * equal remainders after each slot, before crediting any outputs. Thus even
 * mutually substitutable slots do not require a catalog of binding tuples.
 * An unrepresentable transition, an empty frontier or a declined reservation
 * simply returns control to the suspended integer search.
 */
final class CapturedStockFrontier<K> implements AutoCloseable {
    private record State(long stock, State parent, int entry, long ordinal) {}
    private record Lane(int shift, long unit, long required) {}

    private final List<CapturedCatalog.Entry<K>> entries;
    private final int size, targetShift;
    private final IntUnaryOperator entryAt;
    private final Map<K, Lane> lanes;
    private final Set<K> external;
    private final Map<K, Long> seeds;
    private final long goal, mask, started, allowance;
    private final PlanningBudget budget;
    private ArrayDeque<State> queue = new ArrayDeque<>();
    private Set<Long> visited = new HashSet<>();
    private final List<CapturedFlowAllocation.Variant> path = new ArrayList<>();
    private Map<Long, Long> current = new LinkedHashMap<>(), next = new LinkedHashMap<>();
    private Iterator<Map.Entry<Long, Long>> remaining;
    private Map.Entry<Long, Long> source;
    private State state, winning;
    private CapturedRecipe<K> recipe;
    private int rule, entry, slot, candidate, output, reversed;
    private long memory, balance;
    private int scratch;
    private boolean done;

    static <K> CapturedStockFrontier<K> begin(List<CapturedCatalog.Entry<K>> entries, int size,
            IntUnaryOperator entryAt, Set<K> keys, Map<K, Long> units, K target, long amount, Map<K, Long> stock,
            Set<K> external, Map<K, Long> seeds, boolean force, PlanningBudget budget, long left) {
        if (keys.size() < 2 || keys.size() > 63 || external.contains(target)) return null;
        int bits = 63 / keys.size();
        long mask = (1L << bits) - 1;
        if (amount / units.getOrDefault(target, 1L) > mask) return null;
        long allowance = Math.min(left, budget.remainingWork() / 8);
        if (allowance <= keys.size()) return null;
        long bytes = 2048L + 256L * keys.size();
        if (!budget.tryReserve(bytes)) return null;
        boolean accepted = false;
        try {
            var lanes = new HashMap<K, Lane>();
            long initial = 0;
            for (K key : keys) {
                budget.check();
                if (external.contains(key)) continue;
                int shift = bits * lanes.size();
                var unit = BigInteger.valueOf(units.getOrDefault(key, 1L));
                var have = PlanningInventory.exactAmount(stock, key);
                var need = BigInteger.valueOf(seeds.getOrDefault(key, 0L));
                if (key.equals(target)) {
                    if (force) need = need.max(have);
                    need = need.add(BigInteger.valueOf(amount));
                }
                // The remainder cannot change. Subtract it once from the
                // final requirement, then round the remaining demand up.
                var parts = have.divideAndRemainder(unit);
                var required = need.subtract(parts[1]).add(unit).subtract(BigInteger.ONE).divide(unit);
                if (have.signum() < 0 || parts[0].bitLength() > bits || required.bitLength() > bits) return null;
                lanes.put(key, new Lane(shift, unit.longValue(), required.longValue()));
                initial |= parts[0].longValue() << shift;
            }
            var deliver = lanes.get(target);
            if (deliver == null || ((initial >>> deliver.shift) & mask) >= deliver.required) return null;
            var result = new CapturedStockFrontier<>(entries, size, entryAt, lanes, external, seeds, deliver,
                    mask, initial, budget, allowance, bytes);
            accepted = true;
            return result;
        } finally {
            if (!accepted) budget.release(bytes);
        }
    }

    private CapturedStockFrontier(List<CapturedCatalog.Entry<K>> entries, int size, IntUnaryOperator entryAt,
            Map<K, Lane> lanes, Set<K> external, Map<K, Long> seeds, Lane deliver,
            long mask, long initial, PlanningBudget budget, long allowance, long bytes) {
        this.entries = entries;
        this.size = size;
        this.entryAt = entryAt;
        this.lanes = lanes;
        this.external = external;
        this.seeds = seeds;
        targetShift = deliver.shift;
        goal = deliver.required;
        this.mask = mask;
        this.budget = budget;
        this.allowance = allowance;
        memory = bytes;
        started = budget.searchWork();
        visited.add(initial);
        queue.add(new State(initial, null, -1, 0));
    }

    boolean step() {
        for (int i = 0; i < 32 && !done; i++) {
            if (winning == null && budget.searchWork() - started >= allowance) return finish("yield");
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (winning != null) {
                if (winning.parent != null) {
                    path.add(new CapturedFlowAllocation.Variant(winning.entry, BigInteger.valueOf(winning.ordinal), BigInteger.ONE));
                    winning = winning.parent;
                } else if (reversed < path.size() / 2) {
                    Collections.swap(path, reversed, path.size() - 1 - reversed);
                    reversed++;
                } else return finish("witness");
            } else if (state == null || rule == size && recipe == null) {
                state = queue.pollFirst();
                if (state == null) return finish("exhausted");
                rule = 0;
            } else if (recipe == null) {
                entry = entryAt.applyAsInt(rule++);
                recipe = entries.get(entry).recipe();
                current.clear();
                next.clear();
                current.put(state.stock, 0L);
                remaining = current.entrySet().iterator();
                source = null;
                slot = 0;
            } else if (source == null) {
                if (remaining.hasNext()) {
                    source = remaining.next();
                    balance = source.getKey();
                    candidate = output = 0;
                } else if (next.isEmpty()) recipe = null;
                else {
                    var old = current;
                    current = next;
                    next = old;
                    next.clear();
                    remaining = current.entrySet().iterator();
                    slot++;
                }
            } else if (slot < recipe.inputs().size()) debit();
            else if (output < recipe.outputs().size()) credit();
            else publish();
        }
        return done;
    }

    private void debit() {
        var input = recipe.inputs().get(slot);
        int radix = input.candidates().size();
        if (candidate == radix) { source = null; return; }
        int digit = candidate++;
        var option = input.candidates().get(digit);
        if (option.configuration() || option.reusable() || option.remaining() != null || option.family() != null ||
                input.multiplier() <= 0 || recipe.mixed(input) && input.multiplier() > 1 && radix > 1) return;
        var item = option.stack();
        long after = balance;
        if (!external.contains(item.what())) {
            var lane = lanes.get(item.what());
            if (lane == null || item.amount() <= 0 || item.amount() > Long.MAX_VALUE / input.multiplier()) return;
            long cost = item.amount() * input.multiplier();
            if (cost % lane.unit != 0 || cost / lane.unit > ((balance >>> lane.shift) & mask)) return;
            after -= (cost / lane.unit) << lane.shift;
        }
        if (source.getValue() > (Long.MAX_VALUE - digit) / radix || next.containsKey(after)) return;
        // Both tables retain their high-water capacity until close.
        if (next.size() == scratch) {
            if (!reserve(384)) return;
            scratch++;
        }
        next.put(after, source.getValue() * radix + digit);
    }

    private void credit() {
        var item = recipe.outputs().get(output++);
        if (external.contains(item.what())) return;
        var lane = lanes.get(item.what());
        if (lane == null || item.amount() <= 0 || item.amount() % lane.unit != 0 ||
                item.amount() / lane.unit > mask - ((balance >>> lane.shift) & mask)) {
            source = null;
            return;
        }
        balance += (item.amount() / lane.unit) << lane.shift;
    }

    private void publish() {
        if (!visited.contains(balance) && reserve(320)) {
            visited.add(balance);
            var child = new State(balance, state, entry, source.getValue());
            if (((balance >>> targetShift) & mask) >= goal && reservesMet()) winning = child;
            else queue.addLast(child);
        }
        source = null;
    }

    private boolean reservesMet() {
        for (var key : seeds.keySet()) {
            budget.check();
            if (external.contains(key)) continue;
            var lane = lanes.get(key);
            if (lane == null || ((balance >>> lane.shift) & mask) < lane.required) return false;
        }
        return true;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) {
            finish("memory");
            return false;
        }
        memory += bytes;
        return true;
    }

    private boolean finish(String reason) {
        budget.note("flow_frontier", reason + "; states=" + visited.size() + "; work=" + (budget.searchWork() - started));
        // Keep only the immutable steps through assembly and physical replay.
        // In particular, a successful walk must not pin every discarded state.
        queue = null;
        visited = null;
        state = winning = null;
        current = next = null;
        source = null;
        remaining = null;
        long keep = 2048L + 256L * lanes.size() + 160L * path.size();
        budget.release(memory - keep);
        memory = keep;
        done = true;
        return true;
    }

    long work() { return budget.searchWork() - started; }

    List<CapturedFlowAllocation.Variant> path() { return done ? Collections.unmodifiableList(path) : List.of(); }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
