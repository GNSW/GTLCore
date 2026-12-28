// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Rechecks one proposed physical program against the current immutable request. */
final class RefillWitnessCheck<K> {
    private final GraphCompiler<K> compiler;
    private final Map<K, Long> stock, mandatory;
    private final Set<K> external;
    private final Set<String> excluded;
    private final boolean force;
    private final PlanningBudget budget;
    private Iterator<Map.Entry<K, Long>> seeds;
    private Iterator<Map.Entry<K, BigInteger>> initial;
    private Iterator<Map.Entry<String, GraphRecipe<K>>> recipes;
    private Iterator<GraphRecipe<K>> sources;
    private GraphRecipe<K> recipe;
    private PlanVerification<K> replay;
    private ForceCraftProof<K> proof;
    private SeedStartupGuard<K> startup;
    private GraphPlan<K> assembled;
    private SequenceSummary<K> fold;
    private long foldBytes;
    private int deficits;
    private GraphRecipe<K> indexed;
    private GraphPlan<K> subject, reference;
    private boolean differentOpening;
    private boolean terminal, repriced, done, retired, accepted;

    RefillWitnessCheck(GraphCompiler<K> compiler, Map<K, Long> stock, Set<K> external,
                       Map<K, Long> mandatory, Set<String> excluded, boolean force, PlanningBudget budget) {
        this.compiler = compiler;
        this.stock = stock;
        this.external = external;
        this.mandatory = mandatory;
        this.excluded = excluded;
        this.force = force;
        this.budget = budget;
    }

    // Remember one exact compiler binding. All other recipes still pay
    // the ordinary source membership check, including equal-looking copies.
    void indexed(K key, int ordinal) {
        indexed = compiler.producers(key).get(ordinal);
    }

    boolean checkOpening(GraphPlan<K> plan) { return step(plan, true, true); }

    void fromAssembly(GraphPlan<K> plan, PlanVerification.Fold<K> paid) {
        if (subject != null || fold != null || paid.word() != plan.steps() || paid.bindings() != plan.recipes())
            throw new IllegalArgumentException("Different physical assembly");
        assembled = plan;
        fold = paid.summary();
        foldBytes = paid.bytes();
    }

    // This owner has already folded the immutable physical program. Reuse
    // just that arithmetic, not the inventory, source, seed or goal checks.
    void fromAssembly(AllocationSearch.Candidate<K> source) {
        if (source == null || source.plan == null || source.plan != source.proposed ||
                source.witness != source.plan.steps() || source.summary == null) return;
        var summary = source.summary;
        long bytes = PlanVerification.Fold.bytesOf(summary);
        if (fold == null && budget.tryReserve(bytes))
            fromAssembly(source.plan, new PlanVerification.Fold<>(source.witness, source.plan.recipes(), summary, bytes));
    }

    boolean step(GraphPlan<K> plan) {
        return step(plan, false);
    }

    boolean step(GraphPlan<K> plan, boolean terminalOnly) {
        return step(plan, terminalOnly, false);
    }

    // Piggyback on the complete, charged stock check. A difference can
    // occur arbitrarily late after a shared prefix of material entries.
    void compareOpening(GraphPlan<K> paid) {
        if (subject != null) throw new IllegalStateException("Replay already started");
        reference = paid;
    }

    boolean differentOpening(GraphPlan<K> paid) {
        return accepted() && reference == paid && paid != null &&
                (differentOpening || subject.initialExact().size() != paid.initialExact().size());
    }

    boolean reprice(GraphPlan<K> plan) {
        return step(plan, false, true);
    }

    private boolean step(GraphPlan<K> plan, boolean terminalOnly, boolean reprice) {
        if (subject == null) {
            subject = Objects.requireNonNull(plan);
            terminal = terminalOnly;
            repriced = reprice;
        } else if (subject != plan || terminalOnly != terminal || repriced != reprice || retired) {
            throw new IllegalStateException("Reset witness check before changing its subject or scope");
        }
        if (done) { budget.checkCancellation(); return true; }
        try {
            return done = advance(plan, terminalOnly);
        } catch (RuntimeException | Error failure) {
            // Inputs and bindings are checked through consuming iterators.
            // An exception cannot be treated as acceptance of the last entry.
            retired = true;
            throw failure;
        }
    }

    private boolean advance(GraphPlan<K> plan, boolean terminalOnly) {
        if (startup != null) return checkStartup();
        if (seeds == null) {
            seeds = mandatory.entrySet().iterator();
            initial = plan.initialExact().entrySet().iterator();
            recipes = plan.recipes().entrySet().iterator();
            if (plan.feasible() != plan.missingExact().isEmpty() || !PlanRetention.usable(plan)) return true;
        }
        for (int i = 0; i < 32 && replay == null; i++) {
            budget.check();
            if (seeds.hasNext()) {
                var entry = seeds.next();
                if (plan.seeds().getOrDefault(entry.getKey(), 0L) < entry.getValue()) return true;
            } else if (initial.hasNext()) {
                var entry = initial.next();
                K key = entry.getKey();
                if (reference != null && !differentOpening)
                    differentOpening = !entry.getValue().equals(reference.initialExact().get(key));
                var gap = external.contains(key) ? BigInteger.ZERO :
                        entry.getValue().subtract(PlanningInventory.exactAmount(stock, key)).max(BigInteger.ZERO);
                if (!gap.equals(plan.missingExact().getOrDefault(key, BigInteger.ZERO))) return true;
                if (gap.signum() > 0) {
                    if (terminalOnly && !compiler.producers(key).isEmpty()) return true;
                    deficits++;
                }
            } else if (deficits != plan.missingExact().size()) return true;
            else if (sources != null) {
                if (!sources.hasNext()) return true;
                // The concrete recipe owns the exact resolved slots and return
                // contract. Reusing an id from another projection is insufficient.
                if (sources.next() == recipe) sources = null;
            } else if (recipes.hasNext()) {
                var entry = recipes.next();
                recipe = entry.getValue();
                if (excluded.contains(entry.getKey()) || !recipe.id().equals(entry.getKey())) return true;
                if (recipe != indexed) sources = compiler.producers(recipe.executionOutputs().keySet().iterator().next()).iterator();
            } else {
                // A prior paid word survives repricing, never a change to
                // the inventory check, obligations or physical recipe bindings.
                if (repriced && !needsStartup(plan) && plan.netPrefixVerified() && assembled == null) {
                    accepted = true;
                    return true;
                }
                var funded = GraphPlan.ownedRefill(plan, plan.steps(), plan.recipes(), plan.initialExact(), Map.of(),
                        GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL, plan.searchNodes());
                if (assembled != plan) replay = PlanVerification.delivery(funded, budget, force);
                else if (!force ||
                        fold.delta(plan.target()).compareTo(BigInteger.valueOf(plan.amount())) >= 0)
                    replay = PlanVerification.refillFolded(funded, budget, plan.steps(), fold);
                else replay = PlanVerification.folded(funded, budget, plan.steps(), fold);
            }
        }
        if (replay == null) return false;
        try {
            if (proof == null) {
                if (!replay.step()) return false;
                if (!force ||
                        replay.verifiedDelta(plan.target()).compareTo(BigInteger.valueOf(plan.amount())) >= 0) {
                    plan.retainNetPrefix(replay);
                    return confirm(plan);
                }
                proof = new ForceCraftProof<>(plan, replay, mandatory, budget);
            }
            if (!proof.step()) return false;
            return !proof.proved() || confirm(plan);
        } catch (IllegalArgumentException invalid) {
            return true;
        }
    }

    // A replay certificate only concerns the fixed word. A different stock
    // or excluded producer may leave a previously renewable seed stranded.
    private boolean needsStartup(GraphPlan<K> plan) {
        return repriced && plan.preserveSeeds() && compiler.mode() == GraphMode.FULL;
    }

    private boolean confirm(GraphPlan<K> plan) {
        if (needsStartup(plan)) {
            startup = new SeedStartupGuard<>(compiler.verificationCatalog(), excluded, replay.summary(),
                    stock, plan.seeds(), external, plan.target(), plan.amount(), budget);
            return false;
        }
        accepted = true;
        return true;
    }

    private boolean checkStartup() {
        if (!startup.step()) return false;
        accepted = startup.lost().isEmpty();
        return true;
    }

    boolean accepted() { return done && accepted; }

    boolean netProduction(GraphPlan<K> plan) {
        return plan == subject && accepted() && plan.netPrefixVerified();
    }

    /** Transfer the arithmetic and its existing charge together. A different
     * binding of the same step ids never qualifies for reuse. */
    PlanVerification.Fold<K> takeFold() {
        if (!accepted() || fold == null || foldBytes == 0 || replay.checkedFold(assembled) != fold) return null;
        var retained = new PlanVerification.Fold<>(assembled.steps(), assembled.recipes(), fold, foldBytes);
        foldBytes = 0;
        return retained;
    }

    RefillDirectCover<K> directCover(GraphPlan<K> retained) {
        if (retained.feasible() || retained.missingExact().size() != 1 ||
                external.contains(retained.target())) return null;
        int sources = compiler.producers(retained.target()).size();
        // Scan, rank and group the sources before building a new word.
        long preparation = 3L * sources + 2L * retained.seeds().size() + retained.recipes().size();
        if (sources < 3 || preparation > budget.remainingWork() / 8) return null;
        return new RefillDirectCover<>(compiler, retained, stock, external, excluded, force, budget).require(mandatory);
    }

    void reset() {
        if (startup != null) { startup.close(); startup = null; }
        if (proof != null) proof.close();
        if (replay != null) replay.close();
        budget.release(foldBytes);
        foldBytes = 0;
        fold = null;
        assembled = null;
        proof = null;
        replay = null;
        seeds = null;
        initial = null;
        recipes = null;
        sources = null;
        recipe = indexed = null;
        deficits = 0;
        reference = subject = null;
        differentOpening = false;
        done = retired = accepted = false;
    }
}
