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
    private Iterator<Map.Entry<K, Long>> seeds, reserveCheck;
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
    private int deficits, coveredOpening, coveredMissing, coveredReserve;
    private GraphRecipe<K> indexed;
    private RefillProducerOrder<K> bindings;
    private GraphPlan<K> subject, reference;
    private boolean importing;
    private ReceiptAmounts<K, BigInteger> repricedGaps;
    private long pricingBytes;
    private boolean increasedOpening, increasedReserve, costlier;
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

    // Both hints are positive evidence for one exact compiler and recipe
    // identity. Exclusions, full replay and every unknown binding still run.
    void borrow(RefillProducerOrder<K> order) { bindings = order; }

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
        if (reference == paid) return;
        if (subject != null) throw new IllegalStateException("Replay already started");
        reference = paid;
    }

    /** The same order as the archive sweep, computed by the paid replay.
     * Count the reference keys covered by the candidate. Any omitted key
     * is a strict saving, even when it never occurred in the left iterator.
     * Extra positive coordinates are increases. Neither hash nor order matters. */
    RefillFrontier.Relation relation(GraphPlan<K> paid) {
        return relation(paid, subject);
    }

    RefillFrontier.Relation relation(GraphPlan<K> paid, GraphPlan<K> offered) {
        if (!accepted() || !PlanRetention.sameWitness(reference, paid)) return null;
        boolean saves = coveredMissing < paid.missingExact().size();
        boolean less = saves || coveredOpening < paid.initialExact().size();
        boolean more = costlier || increasedOpening;
        return RefillFrontier.Relation.of(offered, paid, saves, costlier,
                less || coveredReserve < paid.seeds().size(), more || increasedReserve, Boolean.compare(less, more));
    }

    boolean reducesBill(GraphPlan<K> paid) {
        var price = relation(paid);
        return price != null && price.improvesMissing();
    }

    boolean reprice(GraphPlan<K> plan) {
        return step(plan, false, true);
    }

    // A supplied archive is evidence of possible words, not of the current
    // gaps. Validate bindings, seeds and delivery in the very same pass.
    // An ordinary in-search proposal still has to quote the exact bill.
    boolean importWord(GraphPlan<K> plan) {
        importing = true;
        return reprice(plan);
    }

    GraphPlan<K> priced() {
        if (!accepted()) throw new IllegalStateException("Unverified invoice");
        if (!importing) return subject;
        var gaps = repricedGaps == null ? subject.missingExact() : repricedGaps;
        // A changed inventory does not inherit optimality, source
        // annotations or a proof that purchases are necessary.
        return GraphPlan.ownedRefill(subject, subject.steps(), subject.recipes(), subject.initialExact(),
                gaps, gaps.isEmpty() ? GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL :
                GraphPlan.Result.INCOMPLETE_MODEL, budget.nodes());
    }

    private boolean rebuildPrice() {
        if (!importing) return false;
        budget.reserve(320);
        pricingBytes = 320;
        repricedGaps = new ReceiptAmounts<>();
        initial = subject.initialExact().entrySet().iterator();
        costlier = false;
        deficits = coveredOpening = coveredMissing = 0;
        increasedOpening = false;
        return true;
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
            if (reference != null) {
                if (plan.seeds() == reference.seeds()) coveredReserve = plan.seeds().size();
                else reserveCheck = plan.seeds().entrySet().iterator();
            }
            recipes = plan.recipes().entrySet().iterator();
            if (plan.feasible() != plan.missingExact().isEmpty() || !PlanRetention.usable(plan)) return true;
        }
        for (boolean first = true; replay == null && (first || budget.continueTurn()); first = false) {
            budget.check();
            if (seeds.hasNext()) {
                var entry = seeds.next();
                if (plan.seeds().getOrDefault(entry.getKey(), 0L) < entry.getValue()) return true;
            } else if (initial.hasNext()) {
                var entry = initial.next();
                K key = entry.getKey();
                if (reference != null) {
                    var prior = reference.initialExact().get(key);
                    int relation = prior == null ? 1 : entry.getValue().compareTo(prior);
                    if (prior != null && relation >= 0) coveredOpening++;
                    increasedOpening |= relation > 0;
                }
                var gap = external.contains(key) ? BigInteger.ZERO :
                        entry.getValue().subtract(PlanningInventory.exactAmount(stock, key)).max(BigInteger.ZERO);
                if (repricedGaps == null && !gap.equals(plan.missingExact().getOrDefault(key, BigInteger.ZERO)))
                    return !rebuildPrice();
                if (gap.signum() > 0) {
                    if (repricedGaps != null) {
                        long bytes = 192L + (gap.bitLength() + 7L) / 8;
                        budget.reserve(bytes);
                        pricingBytes += bytes;
                        repricedGaps.put(key, gap);
                    }
                    if (reference != null) {
                        var prior = reference.missingExact().get(key);
                        int relation = prior == null ? 1 : gap.compareTo(prior);
                        if (prior != null && relation >= 0) coveredMissing++;
                        costlier |= relation > 0;
                    }
                    if (terminalOnly && !compiler.producers(key).isEmpty()) return true;
                    deficits++;
                }
            } else if (repricedGaps == null && deficits != plan.missingExact().size()) return !rebuildPrice();
            else if (reserveCheck != null && reserveCheck.hasNext()) {
                var entry = reserveCheck.next();
                var prior = reference.seeds().get(entry.getKey());
                if (prior != null && entry.getValue() >= prior) coveredReserve++;
                increasedReserve |= prior == null || entry.getValue() > prior;
            } else if (sources != null) {
                if (!sources.hasNext()) return true;
                // The concrete recipe owns the exact resolved slots and return
                // contract. Reusing an id from another projection is insufficient.
                if (sources.next() == recipe) sources = null;
            } else if (recipes.hasNext()) {
                var entry = recipes.next();
                recipe = entry.getValue();
                if (excluded.contains(entry.getKey()) || !recipe.id().equals(entry.getKey())) return true;
                if (recipe != indexed && (bindings == null || !bindings.contains(compiler, recipe)))
                    sources = compiler.producers(recipe.executionOutputs().keySet().iterator().next()).iterator();
            } else {
                // A prior paid word survives repricing, never a change to
                // the inventory check, obligations or physical recipe bindings.
                if (repriced && !needsStartup(plan) && plan.netPrefixVerified() && foldBytes == 0) {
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
                if (!budget.continueTurn()) return false;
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

    void reset() {
        budget.release(pricingBytes);
        pricingBytes = 0;
        repricedGaps = null;
        importing = false;
        if (startup != null) { startup.close(); startup = null; }
        if (proof != null) proof.close();
        if (replay != null) replay.close();
        budget.release(foldBytes);
        foldBytes = 0;
        fold = null;
        assembled = null;
        proof = null;
        replay = null;
        seeds = reserveCheck = null;
        initial = null;
        recipes = null;
        sources = null;
        recipe = indexed = null;
        deficits = coveredOpening = coveredMissing = coveredReserve = 0;
        reference = subject = null;
        increasedOpening = increasedReserve = costlier = false;
        done = retired = accepted = false;
    }
}
