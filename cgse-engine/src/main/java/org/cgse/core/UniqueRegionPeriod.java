// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;

/**
 * Positive-only proposal for one internally consumed output per recipe.
 * Products that only leave the component can constrain counts, but cannot
 * enable an internal firing. Fixed candidates keep
 * their original multiplicities. Only region selection can infer new counts.
 * Boundary inputs remain visible to upstream planning in the forward fold.
 */
final class UniqueRegionPeriod<K> implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private enum Phase { INDEX, INPUTS, RETURNS, RATE, PROPAGATE, GCD, END_STOCK, UNDO, REPLAY, SEEDS, CHECK, DONE }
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
    private boolean cyclic, ratesOnly, stocked, multipleUnits;
    private RegionGainCycle<K> rate;
    private int parallelism = 1;
    private Map<K, Long> catalystStock;

    UniqueRegionPeriod<K> parallel(CatalystPolicy policy, Map<K, Long> available) {
        parallelism = (int) Math.min(policy.parallelism(), amount);
        catalystStock = available;
        return this;
    }

    // Only the real initial endowment can start a wider lap. A synthetic
    // top-up or a retained final demand cannot provide extra working copies.
    private BigInteger workingStock(int i) {
        K key = output(i);
        var free = held[i];
        if (preserve) {
            var retained = demand.getOrDefault(key, ZERO);
            if (force && key.equals(target)) retained = retained.subtract(valueOf(amount)).max(ZERO);
            free = free.subtract(retained);
        }
        return free.min(PlanningInventory.exactAmount(catalystStock, key)).min(ExactAmounts.LONG_MAX);
    }

    UniqueRegionPeriod<K> ratesOnly(boolean only) {
        ratesOnly = only;
        return this;
    }
    private Set<K> consumed, demandedTerminals, replenished;
    private List<K> internal;
    private BigInteger[] minimumRuns;
    private int inputCursor;
    private boolean fixed;
    private boolean[] queued;
    private BigInteger repeats = ZERO;
    private int cursor, updates, unfinished;
    private SummaryComputation<K> replay;
    private SharedReturnPeriod<K> shared;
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
        // A short repeated component often needs just one pass per stage.
        // Size admission by the actual width, keeping the same work share.
        if (n < 2 || n > 1024 || allowance < 4L * n || !reserve(4096L + 2048L * n)) {
            phase = Phase.DONE;
            return;
        }
        queued = new boolean[n];
        remaining = new BigInteger[n];
        deficit = new BigInteger[n];
        held = new BigInteger[n];
        outputSize = new BigInteger[n];
    }

    /** Only a known cyclic component can classify its outgoing products. */
    UniqueRegionPeriod<K> cyclicComponent() {
        cyclic = true;
        return this;
    }

    static <K> UniqueRegionPeriod<K> fixed(CountScheduleInput<K> model, int[] members,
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
        if (model.graphMode == GraphMode.FULL) trial.cyclicComponent();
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
        if (internal != null && internal.get(i) != null) return internal.get(i);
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
        long start = budget.threadTicks();
        try {
            for (int i = 0; i < 16 && phase != Phase.DONE; i++) {
                if (work + charges.pending(budget, start) >= allowance || budget.remainingWork() < 1024) {
                    finish("quota");
                    break;
                }
                budget.check();
                advance();
                if (phase == Phase.REPLAY) break;
            }
            return phase == Phase.DONE;
        } finally {
            work += charges.add(budget, start);
        }
    }

    private void advance() {
        switch (phase) {
            case INDEX -> {
                if (cursor < recipes.size()) {
                    var recipe = recipes.get(cursor);
                    if (cyclic && consumed == null && recipe.outputs().size() > 1) {
                        // Single-output regions need no additional index or scan.
                        if (!reserve(1024L + 128L * recipes.size())) { finish("memory"); return; }
                        consumed = new HashSet<>();
                        replenished = new HashSet<>();
                        demandedTerminals = new HashSet<>();
                        internal = new ArrayList<>(Collections.nCopies(recipes.size(), null));
                        minimumRuns = new BigInteger[recipes.size()];
                        phase = Phase.INPUTS;
                    } else index(cursor++);
                } else {
                    cursor = 0;
                    if (cyclic && !fixed && stocked && multipleUnits && (preserve || !ready.isEmpty())
                            && reserve(1024L + 1024L * recipes.size())) {
                        int width = parallelism > 1 && reserve(512L * recipes.size()) ? parallelism : 1;
                        rate = new RegionGainCycle<>(recipes, producer, held, outputSize,
                                minimumRuns, this::gap, budget, width, this::workingStock);
                        phase = Phase.RATE;
                    } else if (ratesOnly) finish("skip");
                    else phase = Phase.PROPAGATE;
                }
            }
            case INPUTS -> {
                if (inputCursor == recipes.size()) { phase = Phase.INDEX; return; }
                var recipe = recipes.get(inputCursor++);
                if (recipe.inputs().size() > 32 || recipe.outputs().size() > 32 ||
                        !recipe.configurationInputs().isEmpty()) { finish("ports"); return; }
                if (!reserve(128L * (recipe.inputs().size() + recipe.outputs().size()))) { finish("memory"); return; }
                for (K key : recipe.inputs().keySet()) {
                    budget.check();
                    consumed.add(key);
                }
                // A partial refund is a boundary cost, even if it joins every
                // recipe into the SCC. Only ignore that edge if *all* recipes
                // returning it are strictly lossy. Keep catalysts and competing
                // producers in the feedback graph.
                for (var entry : recipe.outputs().entrySet()) {
                    budget.check();
                    if (entry.getValue() >= recipe.inputs().getOrDefault(entry.getKey(), 0L))
                        replenished.add(entry.getKey());
                }
            }
            case RETURNS -> {
                if (!shared.step()) return;
                body = shared.result();
                if (body == null) { finish("coupled"); return; }
                repeats = ONE;
                replay = SummaryComputation.borrowed(body, bindings, budget);
                phase = Phase.REPLAY;
            }
            case RATE -> {
                if (!rate.step()) return;
                body = rate.result();
                rate = null;
                if (body != null) {
                    repeats = ONE;
                    replay = SummaryComputation.borrowed(body, bindings, budget);
                    phase = Phase.REPLAY;
                    budget.note("gain_cycle", "length=" + recipes.size());
                } else if (ratesOnly) finish("skip");
                else phase = Phase.PROPAGATE;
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
                    replay = SummaryComputation.borrowed(body, bindings, budget);
                    phase = Phase.REPLAY;
                }
            }
            case REPLAY -> {
                if (replay.step()) {
                    if (shared != null) {
                        // The common input is strictly depleted, and no
                        // returned item is borrowed in preserve mode.
                        choice = new RegionSelection.Choice<>(body, replay.result(), ONE, Map.of());
                        finish("shared_returns");
                        return;
                    }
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
                if (cursor < recipes.size()) {
                    int i = cursor++;
                    if (internal == null || internal.get(i) == null) check(output(i));
                    else for (K key : recipes.get(i).outputs().keySet()) {
                        budget.check();
                        check(key);
                        if (phase == Phase.DONE) return;
                    }
                } else {
                    choice = new RegionSelection.Choice<>(body, replay.result(), repeats, PlanningInventory.orderedCopy(seeds));
                    finish("proposed");
                }
            }
            case DONE -> throw new IllegalStateException();
        }
    }

    private void index(int i) {
        var recipe = recipes.get(i);
        // The rate calculation and its replay both yield between ports.
        // Ordinary propagation still visits one whole recipe at a time.
        if (cyclic && !fixed && recipe.inputs().size() > 32) ratesOnly = true;
        if ((!ratesOnly && recipe.inputs().size() > 32) || !recipe.configurationInputs().isEmpty()) {
            finish("ports");
            return;
        }
        if (recipe.outputs().size() > 1 && !classify(i)) return;
        K key = output(i);
        if (external.contains(key) || recipe.inputs().containsKey(key)) {
            finish("coupled");
            return;
        }
        if (producer.putIfAbsent(key, i) != null) {
            if (!fixed && !ratesOnly && consumed != null && consumed.contains(key) &&
                    (!preserve || opening(key).signum() == 0) && reserve(1536L * recipes.size())) {
                shared = new SharedReturnPeriod<>(recipes, demand, stock, key, target, amount,
                        force, consumed, external, budget);
                phase = Phase.RETURNS;
            } else finish("coupled");
            return;
        }
        outputSize[i] = valueOf(recipe.outputs().get(key));
        held[i] = opening(key);
        if (!fixed) remaining[i] = ZERO;
        stocked |= held[i].signum() > 0;
        multipleUnits |= outputSize[i].compareTo(ONE) > 0;
        deficit[i] = gap(i, ZERO);
        if (remaining[i].signum() < 0 || remaining[i].bitLength() > 256 ||
                deficit[i].bitLength() > 256 || held[i].bitLength() > 256) finish("range");
        else if (!fixed && (deficit[i].signum() > 0 || minimumRuns != null && minimumRuns[i] != null)) enqueue(i);
    }

    private BigInteger gap(int i, BigInteger seed) {
        var key = output(i);
        var needed = demand.getOrDefault(key, ZERO);
        if (preserve) needed = needed.add(seed);
        var shortage = needed.subtract(held[i]);
        return force && key.equals(target) ? shortage.max(valueOf(amount)) : shortage;
    }

    private boolean classify(int i) {
        if (consumed == null) { finish("ports"); return false; }
        for (var port : recipes.get(i).outputs().entrySet()) {
            budget.check();
            K key = port.getKey();
            if (external.contains(key)) { finish("coupled"); return false; }
            if (consumed.contains(key)) {
                if (!replenished.contains(key) && !key.equals(target)) continue;
                if (internal.get(i) != null) { finish("coupled"); return false; }
                internal.set(i, key);
            } else if (!fixed) {
                var gap = demand.getOrDefault(key, ZERO).subtract(opening(key));
                if (force && key.equals(target)) gap = gap.max(valueOf(amount));
                if (gap.signum() <= 0) continue;
                if (gap.bitLength() > 256) { finish("range"); return false; }
                // A shared output with unmet demand would need allocation
                // between its producers. Leave that to ordinary count search.
                if (!demandedTerminals.add(key)) { finish("coupled"); return false; }
                var runs = CheckedAmounts.ceilDiv(gap, valueOf(port.getValue()));
                minimumRuns[i] = minimumRuns[i] == null ? runs : minimumRuns[i].max(runs);
            }
        }
        if (internal.get(i) == null) { finish("ports"); return false; }
        return true;
    }

    private void propagate(int i) {
        queued[i] = false;
        var more = deficit[i].signum() > 0 ? CheckedAmounts.ceilDiv(deficit[i], outputSize[i]) : ZERO;
        // All products are made by the same runs. A terminal floor and
        // feedback demand overlap, and previous rounds already count.
        if (minimumRuns != null && minimumRuns[i] != null)
            more = more.max(minimumRuns[i].subtract(remaining[i]));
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
            // For a terminal product a balanced loop can satisfy the order
            // by borrowing its initial token. In PRESERVE mode propose the
            // complete loop, even when spending that token would save the
            // final return. Never discard surplus produced by earlier runs.
            if (preserve && demandedTerminals != null && !demandedTerminals.isEmpty() &&
                    remaining[j].signum() == 0) deficit[j] = deficit[j].max(ZERO);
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
        // Region selection sends the full prefix requirement and net debit
        // upstream. Fixed schedules instead have to be funded by their prefix.
        if (!fixed && replenished != null && !replenished.contains(key) && !key.equals(target)) return;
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
        rate = null;
        if (replay != null) replay.close();
        replay = null;
        budget.release(memory);
        memory = 0;
        phase = Phase.DONE;
    }
}
