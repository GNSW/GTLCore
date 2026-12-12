// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;

/**
 * Positive-only proposal for a single-output region. Fixed candidates keep
 * their original multiplicities. Only region selection can infer new counts.
 * Boundary inputs remain visible to upstream planning in the forward fold.
 */
final class UniqueRegionPeriod<K> implements AutoCloseable {
    private enum Phase { INDEX, PROPAGATE, GCD, END_STOCK, UNDO, REPLAY, SEEDS, CHECK, DONE }
    private Phase phase = Phase.INDEX;
    private final List<GraphRecipe<K>> recipes;
    private final Map<String, GraphRecipe<K>> bindings;
    private final Map<K, Long> stock;
    private SequenceSummary<K> prefix;
    private final Map<K, BigInteger> demand;
    private final Set<K> external;
    private final K target;
    private final long amount;
    private final boolean preserve, force;
    private final PlanningBudget budget;
    private final Map<K, Integer> producer = new HashMap<>();
    private final Map<K, Long> seeds = new LinkedHashMap<>();
    private final ArrayDeque<Integer> ready = new ArrayDeque<>();
    private final List<PlanStep> reverse = new ArrayList<>();
    private final long allowance;
    private long work, memory;
    private BigInteger[] remaining, deficit, held, outputSize;
    private boolean fixed;
    private boolean[] queued;
    private BigInteger repeats = ZERO;
    private int cursor, updates, unfinished;
    private SummaryComputation<K> replay;
    private PlanStep body;
    private RegionSelection.Choice<K> choice;

    UniqueRegionPeriod(List<GraphRecipe<K>> recipes, Map<String, GraphRecipe<K>> bindings,
                       Map<K, BigInteger> demand, Map<K, Long> stock, Set<K> external,
                       K target, long amount, boolean preserve, boolean force, PlanningBudget budget) {
        this.recipes = recipes;
        this.bindings = bindings;
        this.demand = demand;
        this.stock = stock;
        this.external = external;
        this.target = target;
        this.amount = amount;
        this.preserve = preserve;
        this.force = force;
        this.budget = budget;
        int n = recipes.size();
        allowance = Math.min(1L << 20, budget.remainingWork() / 8);
        if (!budget.nextEnabled() || n < 2 || n > 1024 || allowance < 4096 || !reserve(4096L + 2048L * n)) {
            phase = Phase.DONE;
            return;
        }
        queued = new boolean[n];
        remaining = new BigInteger[n];
        deficit = new BigInteger[n];
        held = new BigInteger[n];
        outputSize = new BigInteger[n];
    }

    static <K> UniqueRegionPeriod<K> fixed(RecipeCountModel<K> model, int[] members,
                                          BigInteger[] counts, SequenceSummary<K> prefix, PlanningBudget budget) {
        var recipes = new ArrayList<GraphRecipe<K>>(members.length);
        var bindings = new LinkedHashMap<String, GraphRecipe<K>>();
        for (int member : members) {
            budget.check();
            var recipe = model.recipes.get(member);
            recipes.add(recipe);
            bindings.put(recipe.id(), recipe);
        }
        var trial = new UniqueRegionPeriod<>(recipes, bindings, Map.of(), model.stock, model.external,
                null, 0, false, false, budget);
        trial.fixed = true;
        trial.prefix = prefix;
        if (trial.remaining != null)
            for (int i = 0; i < members.length; i++) trial.remaining[i] = counts[members[i]];
        return trial;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }

    private K output(int i) {
        return recipes.get(i).outputs().keySet().iterator().next();
    }

    private BigInteger opening(K key) {
        var available = PlanningInventory.exactAmount(stock, key);
        return prefix == null ? available : available.add(prefix.delta(key));
    }

    private void enqueue(int i) {
        if (!queued[i]) {
            queued[i] = true;
            ready.addLast(i);
        }
    }

    boolean step() {
        if (phase == Phase.DONE) return true;
        long start = budget.threadWork();
        try {
            for (int i = 0; i < 16 && phase != Phase.DONE; i++) {
                if (work + (budget.threadWork() - start) >= allowance || budget.remainingWork() < 1024) {
                    finish("quota");
                    break;
                }
                budget.check();
                advance();
                if (phase == Phase.REPLAY) break;
            }
            return phase == Phase.DONE;
        } finally {
            work += budget.threadWork() - start;
        }
    }

    private void advance() {
        switch (phase) {
            case INDEX -> {
                if (cursor < recipes.size()) index(cursor++);
                else {
                    cursor = 0;
                    phase = Phase.PROPAGATE;
                }
            }
            case PROPAGATE -> {
                if (!ready.isEmpty()) propagate(ready.removeFirst());
                else phase = Phase.GCD;
            }
            case GCD -> {
                if (cursor < recipes.size()) repeats = repeats.gcd(remaining[cursor++]);
                else if (repeats.signum() == 0) finish("empty");
                else {
                    phase = Phase.END_STOCK;
                    cursor = 0;
                }
            }
            case END_STOCK -> {
                if (cursor < recipes.size()) {
                    int i = cursor++;
                    remaining[i] = remaining[i].divide(repeats);
                    if (remaining[i].signum() > 0) {
                        unfinished++;
                        enqueue(i);
                        change(i, remaining[i]);
                    }
                } else phase = Phase.UNDO;
            }
            case UNDO -> {
                if (!ready.isEmpty()) undo(ready.removeFirst());
                else if (unfinished != 0) finish("blocked");
                else {
                    budget.operations(PlanningBudget.Operation.SCAN, 0, reverse.size());
                    Collections.reverse(reverse);
                    body = new PlanStep.Sequence(reverse);
                    replay = new SummaryComputation<>(body, bindings, budget);
                    phase = Phase.REPLAY;
                }
            }
            case REPLAY -> {
                if (replay.step()) {
                    cursor = 0;
                    phase = preserve ? Phase.SEEDS : Phase.CHECK;
                }
            }
            case SEEDS -> {
                if (cursor < recipes.size()) reserveSeed(output(cursor++));
                else {
                    cursor = 0;
                    phase = Phase.CHECK;
                }
            }
            case CHECK -> {
                if (cursor < recipes.size()) check(output(cursor++));
                else {
                    choice = new RegionSelection.Choice<>(body, replay.result(), repeats, Map.copyOf(seeds));
                    finish("proposed");
                }
            }
            case DONE -> throw new IllegalStateException();
        }
    }

    private void index(int i) {
        var recipe = recipes.get(i);
        if (recipe.outputs().size() != 1 || recipe.inputs().size() > 32 || !recipe.configurationInputs().isEmpty()) {
            finish("ports");
            return;
        }
        K key = output(i);
        if (external.contains(key) || recipe.inputs().containsKey(key) || producer.putIfAbsent(key, i) != null) {
            finish("coupled");
            return;
        }
        outputSize[i] = valueOf(recipe.outputs().get(key));
        held[i] = opening(key);
        if (!fixed) remaining[i] = ZERO;
        deficit[i] = demand.getOrDefault(key, ZERO).subtract(held[i]);
        if (force && key.equals(target)) deficit[i] = deficit[i].max(valueOf(amount));
        if (remaining[i].signum() < 0 || remaining[i].bitLength() > 256 ||
                deficit[i].bitLength() > 256 || held[i].bitLength() > 256) finish("range");
        else if (!fixed && deficit[i].signum() > 0) enqueue(i);
    }

    private void propagate(int i) {
        queued[i] = false;
        var more = CheckedAmounts.ceilDiv(deficit[i], outputSize[i]);
        remaining[i] = remaining[i].add(more);
        if (remaining[i].bitLength() > 256 || ++updates > 128 * recipes.size() + 1024) {
            finish("propagation_limit");
            return;
        }
        deficit[i] = deficit[i].subtract(more.multiply(outputSize[i]));
        for (var port : recipes.get(i).inputs().entrySet()) {
            budget.check();
            Integer j = producer.get(port.getKey());
            if (j == null) continue;
            deficit[j] = deficit[j].add(more.multiply(valueOf(port.getValue())));
            if (deficit[j].signum() > 0) enqueue(j);
        }
    }

    private void change(int i, BigInteger runs) {
        held[i] = held[i].add(outputSize[i].multiply(runs));
        for (var port : recipes.get(i).inputs().entrySet()) {
            budget.check();
            Integer j = producer.get(port.getKey());
            if (j == null) continue;
            held[j] = held[j].subtract(runs.multiply(valueOf(port.getValue())));
            if (runs.signum() < 0 && remaining[j].signum() > 0 && held[j].compareTo(outputSize[j]) >= 0) enqueue(j);
        }
    }

    private void undo(int i) {
        queued[i] = false;
        if (held[i].compareTo(outputSize[i]) < 0) return;
        if (memory >= (8L << 20) || !reserve(512)) {
            finish("memory");
            return;
        }
        var runs = held[i].divide(outputSize[i]).min(remaining[i]);
        remaining[i] = remaining[i].subtract(runs);
        if (remaining[i].signum() == 0) unfinished--;
        reverse.add(PlanStep.batch(recipes.get(i).id(), runs));
        change(i, runs.negate());
    }

    private void reserveSeed(K key) {
        var summary = replay.result();
        var seed = summary.required(key);
        var gain = summary.delta(key);
        if (gain.signum() < 0 || seed.signum() <= 0) return;
        if (seed.bitLength() > 63) {
            finish("seed_range");
            return;
        }
        seeds.put(key, seed.longValueExact());
        var gap = demand.getOrDefault(key, ZERO).add(seed).subtract(PlanningInventory.exactAmount(stock, key));
        if (gain.signum() > 0 && gap.signum() > 0) repeats = repeats.max(CheckedAmounts.ceilDiv(gap, gain));
    }

    private void check(K key) {
        var summary = replay.result();
        var stockAtStart = opening(key);
        var gain = summary.delta(key);
        // With a negative delta the last repetition is the most expensive prefix.
        var required = summary.required(key).add(gain.min(ZERO).multiply(ONE.subtract(repeats)));
        var total = gain.multiply(repeats);
        var goal = demand.getOrDefault(key, ZERO).add(valueOf(seeds.getOrDefault(key, 0L)));
        if (stockAtStart.compareTo(required) < 0 || stockAtStart.add(total).compareTo(goal) < 0 ||
                force && key.equals(target) && total.compareTo(valueOf(amount)) < 0) finish("unfunded");
    }

    private void finish(String reason) {
        phase = Phase.DONE;
        budget.note("unique_region", reason + "; members=" + recipes.size() + "; blocks=" + reverse.size() +
                "; updates=" + updates + "; repeats=" + repeats);
    }

    RegionSelection.Choice<K> result() { return choice; }

    @Override public void close() {
        if (replay != null) replay.close();
        replay = null;
        budget.release(memory);
        memory = 0;
        phase = Phase.DONE;
    }
}
