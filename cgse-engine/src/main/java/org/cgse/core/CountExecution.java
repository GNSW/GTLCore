// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Inventory-scoped necessary conditions at the first/last firing of a recipe. */
final class CountExecution<K> implements AutoCloseable {

    record Proof<K>(int recipe, List<K> materials, boolean last, CountGuard guard) {}

    private record Use(int recipe, BigInteger delta, BigInteger residual) {}

    private record Pool<K>(List<K> materials, BigInteger stock, Map<Integer, BigInteger> gains, List<Use> uses) {}

    private final List<Pool<K>> pools = new ArrayList<>();
    private final PlanningBudget budget;
    private long memory;
    private final RecipeCountModel<K> model;
    private volatile List<Pool<K>> published = List.of();
    private volatile boolean refining;
    private boolean busy, closed, prepared;
    private final List<CountPlaceSets<K>> separators = new ArrayList<>();
    private AnytimeQueue portfolio;
    private int omitted;
    private long incidences;
    private boolean joint, complements, finished;

    CountExecution(RecipeCountModel<K> model, PlanningBudget budget) {
        this(model, budget, false);
    }

    private CountExecution(RecipeCountModel<K> model, PlanningBudget budget, boolean deferred) {
        this.budget = budget;
        this.model = model;
        if (!deferred) prepare();
    }

    // Shared by all branches. Only prepare the physical guards when a
    // proposal reaches separation. Readers never wait for a builder.
    static <K> CountExecution<K> deferred(RecipeCountModel<K> model, PlanningBudget budget) {
        return new CountExecution<>(model, budget, true);
    }

    private void prepare() {
        synchronized (this) {
            if (prepared || busy || closed) return;
            busy = prepared = true;
        }
        boolean success = false;
        try {
            build();
            success = true;
        } finally { releaseBuilder(success); }
    }

    private void build() {
        // Reusable tokens are exact read arcs. Consumed configuration inputs
        // depend on push grouping and cannot use a per-firing absence proof.
        for (var recipe : model.recipes) {
            budget.check();
            if (recipe.batchSensitiveInputs()) {
                finished = true;
                return;
            }
            incidences += (long) recipe.inputs().size() + recipe.outputs().size();
            if (recipe.inputs().size() > 1) joint = true;
        }
        // Scratch for the filtered key list and returned-key index. Compiled
        // pools retain only their original material ids and nonzero terms.
        long bytes = 512L + 112L * model.keys.size();
        if (!budget.tryReserve(bytes)) return;
        try {
            List<K> keys = model.keys.stream().filter(key -> !model.external.contains(key)).toList();
            Set<K> returned = new LinkedHashSet<>();
            for (var recipe : model.recipes) for (K key : recipe.inputs().keySet()) {
                budget.check();
                if (!model.external.contains(key) && recipe.outputs().containsKey(key)) returned.add(key);
            }
            if (!returned.isEmpty()) {
                partition(model, returned.stream().map(List::of).toList(), incidences);
            }
            // Overlapping complements can cost a full model scan each.
            // Nominate them lazily alongside the Boolean separators.
            complements = keys.size() > 2;
            compileFeedbackPools(model, keys, incidences);
        } finally { budget.release(bytes); }
    }

    private final class Builder {
        final List<K> keys;
        final BigInteger stock;
        final Map<Integer, BigInteger> gains = new LinkedHashMap<>();
        final List<Use> uses = new ArrayList<>();
        private BigInteger input = BigInteger.ZERO, output = BigInteger.ZERO;
        private int current = -1;

        Builder(RecipeCountModel<K> model, List<K> keys) {
            this.keys = keys;
            BigInteger sum = BigInteger.ZERO;
            for (K key : keys) {
                budget.check();
                sum = sum.add(PlanningInventory.exactAmount(model.stock, key));
            }
            stock = sum;
        }

        void accept(int id, long amount, boolean debit) {
            if (id != current) {
                flush();
                current = id;
            }
            if (debit) input = input.add(BigInteger.valueOf(amount));
            else output = output.add(BigInteger.valueOf(amount));
        }

        private void flush() {
            if (current < 0) return;
            BigInteger delta = output.subtract(input), residual = input.min(output);
            if (delta.signum() > 0) gains.put(current, delta);
            if (residual.signum() > 0 && (delta.signum() < 0 || stock.compareTo(residual) < 0))
                uses.add(new Use(current, delta, residual));
            input = output = BigInteger.ZERO;
        }

        // Match the normalized integer row even on a fractional relaxation.
        // Terms and uses were appended in recipe order. Prefix and suffix GCDs
        // exclude the current recipe's own gain. Raising the residual by
        // (stock - residual) mod unit rounds the right side down to a multiple
        // of the row GCD, just like CountReduction.normalize.
        private void roundThresholds() {
            var sources = new ArrayList<>(gains.entrySet());
            var suffix = new BigInteger[sources.size() + 1];
            suffix[sources.size()] = BigInteger.ZERO;
            for (int i = sources.size() - 1; i >= 0; i--) {
                budget.check();
                suffix[i] = CheckedAmounts.gcd(suffix[i + 1], sources.get(i).getValue());
            }
            var prefix = BigInteger.ZERO;
            int id = 0;
            for (int i = 0; i < uses.size(); i++) {
                budget.check();
                var use = uses.get(i);
                BigInteger unit;
                if (use.delta().signum() > 0) {
                    while (sources.get(id).getKey() < use.recipe()) {
                        budget.check();
                        prefix = CheckedAmounts.gcd(prefix, sources.get(id++).getValue());
                    }
                    unit = CheckedAmounts.gcd(prefix, suffix[id + 1]);
                } else unit = CheckedAmounts.gcd(suffix[0], use.delta().abs());
                if (unit.compareTo(BigInteger.ONE) <= 0) continue;
                var offset = stock.subtract(use.residual()).mod(unit);
                if (offset.signum() > 0)
                    uses.set(i, new Use(use.recipe(), use.delta(), use.residual().add(offset)));
            }
        }

        boolean publish() {
            flush();
            if (uses.isEmpty()) return true;
            long bytes = 256L + 16L * keys.size() + 128L * (gains.size() + (long) uses.size());
            if (!budget.tryReserve(bytes)) return false;
            memory += bytes;
            roundThresholds();
            pools.add(new Pool<>(List.copyOf(keys), stock, Map.copyOf(gains), List.copyOf(uses)));
            return true;
        }
    }

    /** Project disjoint material sums. With narrow groups direct lookups
     * cost less; otherwise all builders share one sparse incidence scan.
     * Every recipe, including optional replenishment, precedes publication. */
    private void partition(RecipeCountModel<K> model, Collection<List<K>> groups,
                           long incidences) {
        if (groups.isEmpty()) return;
        long width = 0;
        for (var group : groups) width += group.size();
        long bytes = 512L + 384L * width + 224L * incidences;
        long sparseCost = width * 2 + incidences + groups.size();
        if (width * (1L + model.recipes.size()) <= sparseCost) {
            for (var group : groups) if (!compile(model, group)) break;
            return;
        }
        if (!budget.tryReserve(bytes)) return;
        try {
            var index = new HashMap<K, Builder>();
            var builders = new ArrayList<Builder>();
            for (var group : groups) {
                var builder = new Builder(model, group);
                builders.add(builder);
                for (K key : group) {
                    budget.check();
                    if (index.put(key, builder) != null) throw new IllegalArgumentException("Overlapping material pools");
                }
            }
            for (int i = 0; i < model.recipes.size(); i++) {
                var rule = model.recipes.get(i);
                for (var term : rule.inputs().entrySet()) {
                    budget.check();
                    var builder = index.get(term.getKey());
                    if (builder != null) builder.accept(i, term.getValue(), true);
                }
                for (var term : rule.outputs().entrySet()) {
                    budget.check();
                    var builder = index.get(term.getKey());
                    if (builder != null) builder.accept(i, term.getValue(), false);
                }
            }
            for (var builder : builders) {
                budget.check();
                if (!builder.publish()) break;
            }
        } finally { budget.release(bytes); }
    }

    /** A component only nominates a material sum. All places have their
     * original physical edges here, even those fully covered by inventory. */
    private void compileFeedbackPools(RecipeCountModel<K> model, List<K> keys, long incidences) {
        if (keys.size() < 3 || model.graphMode != GraphMode.FULL) return;
        long started = budget.threadTicks();
        long bytes = 1024L + 256L * keys.size() + 8L * model.recipes.size();
        if (!budget.tryReserve(bytes)) return;
        try {
            var members = new LinkedHashMap<Integer, List<K>>();
            var all = new BigInteger[model.recipes.size()];
            Arrays.fill(all, BigInteger.ONE);
            try (var topology = new CountScheduleTopology<>(model, all, budget)) {
                while (!topology.step()) { /* one structural traversal over the physical arcs */ }
                if (!topology.available()) return;
                for (K key : keys) {
                    budget.check();
                    int group = topology.component(key);
                    if (group >= 0) members.computeIfAbsent(group, ignored -> new ArrayList<>()).add(key);
                }
            }
            members.values().removeIf(pool -> pool.size() < 2 || pool.size() == keys.size());
            int before = pools.size();
            partition(model, members.values(), incidences);
            int added = pools.size() - before;
            if (added > 0) budget.note("count_startup_pools", "sparse_feedback_pools=" + added +
                    "; all_sources_checked; work=" + (budget.workSince(started)));
        } finally { budget.release(bytes); }
    }

    private boolean compile(RecipeCountModel<K> model, List<K> keys) {
        long bytes = 512L + 256L * model.recipes.size();
        if (!budget.tryReserve(bytes)) return false;
        try {
            var builder = new Builder(model, keys);
            for (int i = 0; i < model.recipes.size(); i++) {
                var rule = model.recipes.get(i);
                for (K key : keys) {
                    budget.check();
                    Long input = rule.inputs().get(key), output = rule.outputs().get(key);
                    if (input != null) builder.accept(i, input, true);
                    if (output != null) builder.accept(i, output, false);
                }
            }
            return builder.publish();
        } finally { budget.release(bytes); }
    }

    private Proof<K> proof(Pool<K> pool, Use use) {
        budget.charge(pool.gains().size());
        var guard = firingGuard(use.recipe(), use.delta(), use.residual(), pool.stock(), pool.gains());
        return new Proof<>(use.recipe(), pool.materials(), use.delta().signum() < 0, guard);
    }

    /** All indices, including the gains, must belong to the same immutable count view. */
    static CountGuard firingGuard(int recipe, BigInteger delta, BigInteger residual,
                                  BigInteger stock, Map<Integer, BigInteger> gains) {
        Map<Integer, BigInteger> terms = new LinkedHashMap<>();
        gains.forEach((key, value) -> { if (key != recipe) terms.put(key, value.negate()); });
        if (delta.signum() < 0) terms.put(recipe, delta.negate());
        // Before the FIRST use, this recipe cannot fund its own input. Before
        // its LAST use, its earlier net losses must also be funded. All OTHER
        // net losses are ignored and all other gains granted at once.
        // x_i>0 => -sum(other positive delta*x)-min(delta_i,0)*x_i
        // <= stock-min(input_i,output_i).
        return new CountGuard(recipe, new ExactLinearProgram.Constraint(terms, stock.subtract(residual)));
    }

    // Explicit rows are available for independent inspection. Branches query
    // the shared separator instead of retaining a use-by-source expansion.
    List<Proof<K>> proofs() {
        prepare();
        var result = new ArrayList<Proof<K>>();
        for (var pool : published) for (var use : pool.uses()) result.add(proof(pool, use));
        return List.copyOf(result);
    }

    CountGuard refinedViolation(ExactRational[] point) {
        return refining ? violated(point) : null;
    }

    CountGuard violated(ExactRational[] point) {
        prepare();
        for (var pool : published) {
            ExactRational funded = ExactRational.of(pool.stock());
            for (var gain : pool.gains().entrySet()) {
                budget.check();
                var runs = point[gain.getKey()];
                if (runs.signum() != 0) funded = funded.add(runs.multiply(ExactRational.of(gain.getValue())));
            }
            for (var use : pool.uses()) {
                budget.check();
                if (point[use.recipe()].signum() == 0) continue;
                if (funded.subtract(point[use.recipe()].multiply(ExactRational.of(use.delta().abs())))
                        .compareTo(ExactRational.of(use.residual())) >= 0)
                    continue;
                Proof<K> proof = proof(pool, use);
                budget.note("count_execution", (proof.last() ? "last" : "first") + "_firing; recipe=" + proof.recipe() +
                        "; materials=" + proof.materials().size() + "; terms=" + proof.guard().required().terms().size());
                return proof.guard();
            }
        }
        return null;
    }

    /**
     * One caller leases the cursor for one operation. Other branches may
     * continue with the already published guards. A skipped turn says
     * nothing about whether any further necessary conditions exist.
     */
    boolean refine(RecipeCountModel<K> owner) {
        if (owner != model) throw new IllegalArgumentException("Foreign execution model");
        prepare();
        synchronized (this) {
            if (closed || busy || finished) return true;
            busy = refining = true;
        }
        boolean success = false;
        try {
            if (portfolio == null) {
                portfolio = new AnytimeQueue(budget);
                if (complements) portfolio.add((BooleanSupplier) this::omit);
                for (var kind : CountPlaceSets.Kind.values()) {
                    if (!joint && kind == CountPlaceSets.Kind.CONSERVATION) continue;
                    var sets = new CountPlaceSets<>(model, budget, kind);
                    separators.add(sets);
                    portfolio.add((BooleanSupplier) () -> separate(sets));
                }
            }
            var ticket = portfolio.select();
            if (ticket == null) finished = true;
            else try (var turn = ticket.begin()) {
                if (((BooleanSupplier) ticket.key()).getAsBoolean()) ticket.finish();
            }
            success = true;
            return finished;
        } finally { releaseBuilder(success); }
    }

    private boolean omit() {
        K skip = model.keys.get(omitted++);
        if (!model.external.contains(skip)) install(model.keys, skip);
        return omitted == model.keys.size();
    }

    private boolean separate(CountPlaceSets<K> sets) {
        var found = sets.result();
        int before = found.size();
        boolean done = sets.step();
        if (found.size() > before) install(found.get(before), null);
        if (done) {
            separators.remove(sets);
            sets.close();
        }
        return done;
    }

    private void install(List<K> source, K skip) {
        long bytes = 192L + 96L * source.size();
        if (!budget.tryReserve(bytes)) return;
        try {
            var keys = new LinkedHashSet<K>();
            for (K key : source) {
                budget.check();
                if (!key.equals(skip) && !model.external.contains(key)) keys.add(key);
            }
            for (var old : pools) {
                budget.check();
                if (old.materials().size() != keys.size()) continue;
                budget.charge(keys.size());
                if (keys.containsAll(old.materials())) return;
            }
            partition(model, List.of(List.copyOf(keys)), incidences);
        } finally { budget.release(bytes); }
    }

    private void releaseBuilder(boolean success) {
        List<Pool<K>> next = published;
        if (success && pools.size() != next.size()) next = List.copyOf(pools);
        synchronized (this) {
            busy = false;
            if (success && !closed) {
                published = next;
                return;
            }
            closed = true;
        }
        discard();
    }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
            if (busy) return;
        }
        discard();
    }

    private void discard() {
        for (var separator : separators) separator.close();
        separators.clear();
        portfolio = null;
        published = List.of();
        pools.clear();
        budget.release(memory);
        memory = 0;
    }
}
