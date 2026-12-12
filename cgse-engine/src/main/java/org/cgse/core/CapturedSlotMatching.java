// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.Function;

/**
 * Request-local separation of ordinary unit slots from a positive count proposal.
 * Every capacity is the residual of the same resource row used by the count
 * model. A failed matching explains a subset of slots in this projection only.
 * No row or allocation survives a change of captured sources.
 */
final class CapturedSlotMatching<K> implements AutoCloseable {
    private static final int MAX_SLOTS = 256;
    private static final int MAX_MATRIX = 16384;

    private static final class Slot<K> {
        final Map<Integer, BigInteger> demand = new LinkedHashMap<>();
        final Set<K> choices = new LinkedHashSet<>();
        final Map<K, BigInteger> picks = new LinkedHashMap<>();
        BigInteger left;
        int parent;

        Slot(int parent) { this.parent = parent; }
    }

    private final Map<K, Map<Integer, BigInteger>> resources;
    private final Function<K, BigInteger> available;
    private final List<ExactLinearProgram.Constraint> rows;
    private final PlanningBudget budget;
    private final List<Slot<K>> slots = new ArrayList<>();
    private final Map<Set<K>, Integer> equivalent = new HashMap<>();
    private final Map<K, BigInteger> refill = new LinkedHashMap<>();
    private final Map<K, Integer> owners = new LinkedHashMap<>();
    private final Map<Integer, List<K>> keys = new HashMap<>();
    private final Map<Integer, List<Integer>> groups = new LinkedHashMap<>();
    private Iterator<List<Integer>> pending;
    private StateEntityMatching<K> matching;
    private BigInteger[] counts;
    private long memory;
    private int cuts, rounds, before;
    private boolean declined, terminalPreview, exactKeysOnly;
    private List<Integer> matchingIds;
    private int occurrences;
    private long adjacency;

    CapturedSlotMatching(Map<K, Map<Integer, BigInteger>> resources, Function<K, BigInteger> available,
                         List<ExactLinearProgram.Constraint> rows, PlanningBudget budget) {
        this.resources = resources;
        this.available = available;
        this.rows = rows;
        this.budget = budget;
    }

    static <K> boolean ordinary(CapturedRecipe.Input<K> input, Set<K> external, PlanningBudget budget) {
        return ordinary(input, false, external, budget);
    }

    static <K> boolean ordinary(CapturedRecipe.Input<K> input, boolean mixed, Set<K> external, PlanningBudget budget) {
        if (!unitChoices(input, mixed, external, budget)) return false;
        K first = input.candidates().get(0).stack().what();
        for (var item : input.candidates()) {
            budget.compilationCheck();
            if (!budget.sameUnit(first, item.stack().what())) return false;
        }
        return true;
    }

    // Matching a fixed number of explicitly captured choices spends each
    // exact key separately (including its tag). Combining different resource
    // rows into a producer cut additionally requires the host unit contract.
    static <K> boolean unitChoices(CapturedRecipe.Input<K> input, boolean mixed, Set<K> external, PlanningBudget budget) {
        if ((!mixed && input.multiplier() != 1) || input.multiplier() < 1 ||
                input.candidates().size() < 2 || input.candidates().size() > MAX_MATRIX) return false;
        for (var item : input.candidates()) {
            budget.compilationCheck();
            K key = item.stack().what();
            if (item.stack().amount() != 1 || item.family() != null || item.remaining() != null ||
                    item.configuration() || item.reusable() || external.contains(key)) return false;
        }
        return true;
    }

    boolean full() { return slots.size() >= MAX_SLOTS; }

    private int root(int i) {
        while (slots.get(i).parent != i) {
            budget.compilationCheck();
            var slot = slots.get(i);
            slot.parent = slots.get(slot.parent).parent;
            i = slot.parent;
        }
        return i;
    }

    int add(int variable, CapturedRecipe.Input<K> input, java.util.function.Consumer<K> discover) {
        long scratch = 768L + 256L * input.candidates().size();
        if (!reserve(scratch + 256L)) return -1;
        int id = slots.size();
        var slot = new Slot<K>(id);
        K first = input.candidates().get(0).stack().what();
        for (var choice : input.candidates()) {
            budget.compilationCheck();
            slot.choices.add(choice.stack().what());
            if (!exactKeysOnly && !budget.sameUnit(first, choice.stack().what())) exactKeysOnly = true;
        }
        // Only unit consumption without returns enters this view. Keys are
        // interchangeable here, but candidate ordinals still belong to each
        // original occurrence. Count occurrences even within one pattern.
        occurrences++;
        var copies = BigInteger.valueOf(input.multiplier());
        // A singleton consumes an exact amount, possibly many units at once.
        // It cannot split across keys, so its original binding stays fixed.
        if (input.candidates().size() == 1)
            copies = copies.multiply(BigInteger.valueOf(input.candidates().get(0).stack().amount()));
        var prior = equivalent.putIfAbsent(slot.choices, id);
        if (prior != null) {
            slots.get(prior).demand.merge(variable, copies, BigInteger::add);
            budget.release(scratch); memory -= scratch;
            return prior;
        }
        slot.demand.put(variable, copies);
        adjacency += slot.choices.size();
        slots.add(slot);
        for (K key : slot.choices) {
            budget.compilationCheck();
            var other = owners.putIfAbsent(key, id);
            if (other == null) discover.accept(key);
            else {
                int a = root(other), b = root(id);
                if (a != b) slots.get(Math.max(a, b)).parent = Math.min(a, b);
            }
        }
        return id;
    }

    boolean prepare(boolean terminalPreview) {
        this.terminalPreview = terminalPreview;
        if (!terminalPreview && exactKeysOnly) return false;
        for (int i = 0; i < slots.size(); i++) {
            budget.compilationCheck();
            groups.computeIfAbsent(root(i), k -> new ArrayList<>()).add(i);
        }
        for (var entry : owners.entrySet()) {
            budget.compilationCheck();
            keys.computeIfAbsent(root(entry.getValue()), k -> new ArrayList<>()).add(entry.getKey());
        }
        pending = groups.values().iterator();
        return !declined;
    }

    // Building and emitting a dense terminal matching each touch its cells.
    // Only grow with the captured edges, never the product of slot widths.
    long matchingWork() { return terminalPreview ? 16L * adjacency : 0L; }

    /** Add the whole-component necessary balance before requesting any counts. */
    boolean prepareStep() {
        if (!pending.hasNext()) return true;
        var ids = pending.next();
        // For mandatory terminal demand, stock cannot affect any producer
        // choice. Allocate the available units first and bill the exact residual.
        if (!terminalPreview) addBalance(ids, keys.get(ids.get(0)));
        return false;
    }

    private Set<K> neighbors(List<Integer> ids) {
        var keys = new LinkedHashSet<K>();
        for (int id : ids) {
            for (K key : slots.get(id).choices) {
                budget.compilationCheck();
                keys.add(key);
            }
        }
        return keys;
    }

    // Sum the original supply expressions of ALL candidate keys, including
    // keys with zero supply at the rejected point. A count change may fund them.
    private void addBalance(List<Integer> ids, Collection<K> adjacent) {
        var terms = new LinkedHashMap<Integer, BigInteger>();
        for (int id : ids) {
            budget.compilationCheck();
            slots.get(id).demand.forEach((v, n) -> { budget.compilationCheck(); terms.merge(v, n, BigInteger::add); });
        }
        BigInteger bound = BigInteger.ZERO;
        for (K key : adjacent) {
            budget.compilationCheck();
            bound = bound.add(available.apply(key));
            for (var term : resources.getOrDefault(key, Map.of()).entrySet()) {
                budget.compilationCheck();
                terms.merge(term.getKey(), term.getValue(), BigInteger::add);
            }
        }
        if (counts != null && residual(bound, terms).signum() >= 0) { declined = true; return; }
        if (reserve(256L + 144L * terms.size())) rows.add(new ExactLinearProgram.Constraint(terms, bound));
    }

    private BigInteger residual(BigInteger value, Map<Integer, BigInteger> terms) {
        for (var term : terms.entrySet()) {
            budget.check();
            value = value.subtract(term.getValue().multiply(counts[term.getKey()]));
        }
        return value;
    }

    void begin(BigInteger[] point) {
        counts = point;
        refill.clear();
        before = cuts;
        rounds++;
        pending = groups.values().iterator();
    }

    /** Evaluate all independent components before rebuilding the count search. */
    boolean step() {
        if (declined) return true;
        if (matching != null) {
            if (!matching.step()) return false;
            if (matching.feasible() || terminalPreview) {
                for (var pick : terminalPreview ? matching.availablePicks() : matching.result()) {
                    budget.check();
                    var owner = slots.get(pick.slot());
                    assign(owner, pick.state(), BigInteger.valueOf(pick.amount()));
                }
                if (terminalPreview) chargeMissing(matchingIds);
            } else {
                var deficit = matching.deficit(MAX_SLOTS);
                if (deficit == null || cuts >= 128) declined = true;
                else {
                    addBalance(deficit.slots(), neighbors(deficit.slots()));
                    cuts++;
                }
            }
            matching.close();
            matching = null;
            return false;
        }
        if (!pending.hasNext()) {
            budget.note("candidate_slots", "slots=" + occurrences + "; distinct=" + slots.size() + "; groups=" + groups.size() +
                    "; round=" + rounds + "; cuts=" + cuts);
            counts = null;
            return true;
        }
        var ids = pending.next();
        var demands = new ArrayList<StateEntityAllocation.Demand>();
        for (var id : ids) {
            budget.check();
            var slot = slots.get(id);
            slot.picks.clear();
            slot.left = residual(BigInteger.ZERO, slot.demand).negate();
            var amount = slot.left;
            if (amount.signum() == 0) continue;
            if (ids.size() == 1) {
                // No adjacency matrix or long-sized aggregate needed.
                for (K key : slot.choices) {
                    budget.check();
                    var count = residual(available.apply(key), resources.getOrDefault(key, Map.of()));
                    if (count.signum() < 0) { declined = true; return true; }
                    if (count.signum() > 0) assign(slot, key, count.min(slot.left));
                    if (slot.left.signum() == 0) return false;
                }
                if (terminalPreview) chargeMissing(ids);
                else declined = true;
                return false;
            }
            if (amount.bitLength() > 63) { declined = true; return true; }
            demands.add(new StateEntityAllocation.Demand(id, amount.longValueExact(), true));
        }
        if (demands.isEmpty()) return false;
        var supplies = new ArrayList<StateEntityAllocation.Supply<K>>();
        for (K key : keys.get(ids.get(0))) {
            budget.check();
            var count = residual(available.apply(key), resources.getOrDefault(key, Map.of()));
            if (count.signum() < 0) { declined = true; return true; }
            if (count.signum() > 0) supplies.add(new StateEntityAllocation.Supply<>(key, count, 1));
        }
        long cells = (long) supplies.size() * demands.size();
        if (cells > MAX_MATRIX && (!terminalPreview || cells > 4L * adjacency ||
                cells > budget.availableBytes() / 64 || cells > budget.remainingWork() / 16)) {
            declined = true;
            return true;
        }
        matchingIds = ids;
        matching = StateEntityMatching.create(demands, supplies,
                (d, key) -> slots.get(d.slot()).choices.contains(key), budget);
        if (matching == null) declined = true;
        else if (terminalPreview) matching.maximizeAvailable();
        return false;
    }

    private void assign(Slot<K> slot, K key, BigInteger quantity) {
        slot.left = slot.left.subtract(quantity);
        slot.picks.merge(key, quantity, BigInteger::add);
    }

    private void chargeMissing(List<Integer> ids) {
        for (int id : ids) {
            budget.check();
            var slot = slots.get(id);
            if (slot.left.signum() == 0) continue;
            K key = slot.choices.iterator().next();
            refill.merge(key, slot.left, BigInteger::add);
            assign(slot, key, slot.left);
        }
    }

    Map<K, BigInteger> refill() { return refill; }

    boolean declined() { return declined || rounds >= 8 && retry(); }
    boolean retry() { return cuts > before; }

    boolean take(int id, CapturedRecipe.Input<K> input, BigInteger need, Map<Integer, BigInteger> result) {
        var picks = slots.get(id).picks;
        for (int i = 0; i < input.candidates().size(); i++) {
            budget.compilationCheck();
            K key = input.candidates().get(i).stack().what();
            var left = picks.get(key);
            if (left == null) continue;
            var use = left.min(need);
            if (use.equals(left)) picks.remove(key);
            else picks.put(key, left.subtract(use));
            result.put(i, use);
            need = need.subtract(use);
            if (need.signum() == 0) return true;
        }
        return false;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) { declined = true; return false; }
        memory += bytes;
        return true;
    }

    @Override public void close() {
        if (matching != null) matching.close();
        matching = null; pending = null; counts = null; matchingIds = null;
        equivalent.clear(); refill.clear();
        owners.clear(); slots.clear(); groups.clear(); keys.clear();
        budget.release(memory);
        memory = 0;
    }
}
