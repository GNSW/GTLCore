// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Bounded archive. Display priority and removal have distinct partial orders. */
final class RefillFrontier<K> {
    static final int MAX_OPTIONS = 4;
    private final PlanningBudget budget;
    private GraphPlan<K> primary, published, candidate;
    private final List<GraphPlan<K>> options = new ArrayList<>();
    private static final int SEED_OPTIONS = 32;
    private enum Choice { RANK, REDUCE, SEED }
    private final Choice choice;
    private final boolean[] removed;
    private Comparison<K> comparison;
    private int at;
    private boolean promote, preferTrade;

    RefillFrontier(GraphPlan<K> primary, PlanningBudget budget) {
        this(primary, budget, Choice.RANK);
        if (!primary.alternatives().isEmpty()) throw new IllegalArgumentException("Existing frontier must be retained by its owner");
    }

    // Stage an update to a verified archive as part of proposal selection.
    // Its owner only publishes the staged result after physical replay.
    private RefillFrontier(GraphPlan<K> current, PlanningBudget budget, Choice choice) {
        this.budget = budget;
        this.choice = choice;
        removed = new boolean[1 + Math.max(current.alternatives().size(),
                choice == Choice.SEED ? SEED_OPTIONS : MAX_OPTIONS)];
        primary = current.alternatives().isEmpty() ? current : current.withAlternatives(List.of());
        options.addAll(current.alternatives());
        published = current;
    }

    static <K> RefillFrontier<K> reduction(GraphPlan<K> current, GraphPlan<K> proposal, PlanningBudget budget) {
        var trial = new RefillFrontier<>(current, budget, Choice.REDUCE);
        trial.offer(proposal);
        return trial;
    }

    static <K> RefillFrontier<K> trade(GraphPlan<K> current, GraphPlan<K> proposal, PlanningBudget budget) {
        var trial = new RefillFrontier<>(current, budget, Choice.RANK);
        trial.offer(proposal);
        return trial;
    }

    static <K> RefillFrontier<K> seed(GraphPlan<K> current, GraphPlan<K> proposal, PlanningBudget budget) {
        var trial = new RefillFrontier<>(current, budget, Choice.SEED);
        trial.offer(proposal);
        return trial;
    }

    void offer(GraphPlan<K> plan) { offer(plan, false, null); }

    void offer(GraphPlan<K> plan, boolean preferTrade, GraphCompiler<K> sources) {
        this.preferTrade = preferTrade;
        if (!plan.alternatives().isEmpty()) throw new IllegalArgumentException("Nested refill frontier");
        candidate = plan; at = -1; promote = false; Arrays.fill(removed, false);
        comparison = new Comparison<>(candidate, primary, budget);
        if (primary.conditionalPreview() && !candidate.conditionalPreview()) comparison.sources = sources;
    }
    boolean step() {
        if (candidate == null) return true;
        if (!comparison.step()) return false;
        // Equality collapses one archive entry. A preferred candidate
        // can be an exact match for a former secondary; keep its new rank
        // without duplicating the entry or weakening the certificate.
        boolean replaceEqual = comparison.leftDominates() &&
                (comparison.right.conditionalPreview() && !candidate.conditionalPreview() ||
                        at >= 0 && promote && comparison.right.conditionalPreview() == candidate.conditionalPreview());
        if (choice == Choice.REDUCE && at < 0 && !comparison.improvesMissing() ||
                choice != Choice.SEED && comparison.rightDominates() && !replaceEqual) {
            candidate = null;
            comparison = null;
            return true;
        }
        removed[at + 1] = comparison.leftDominates();
        if (at < 0) promote = choice == Choice.SEED || comparison.leftDominates() || comparison.improvesMissing() ||
                candidate.feasible() && !primary.feasible() ||
                (preferTrade || comparison.replacesIntermediateBill()) && !comparison.worsensMissing();
        if (++at < options.size()) { comparison = new Comparison<>(candidate, options.get(at), budget); return false; }
        // This is a bounded publication, after all
        // comparisons have completed. Interrupted comparisons cannot mutate it.
        for (int i = options.size() - 1; i >= 0; i--) if (removed[i + 1]) options.remove(i);
        if (promote) {
            if (!removed[0]) {
                if (options.size() == removed.length - 1) options.remove(options.size() - 1);
                options.add(0, primary);
            }
            primary = candidate;
        } else if (options.size() < removed.length - 1) options.add(candidate);
        published = options.isEmpty() ? primary : primary.withAlternatives(options);
        candidate = null; comparison = null;
        return true;
    }
    GraphPlan<K> primary() { return primary; }
    GraphPlan<K> result() { return published; }

    /** At most one comparison slice for an already verified handoff. This is
     * publication work, not search. Never call from limit/cleanup handlers. */
    static <K> boolean strictReduction(GraphPlan<K> next, GraphPlan<K> old, PlanningBudget budget) {
        if (budget.remainingWork() == 0) return false;
        try {
            var order = new Comparison<>(next, old, budget);
            return order.advance(true) && order.improvesMissing() && order.leftDominates();
        } catch (RuntimeException failure) {
            PlanRetention.secondaryFailure(budget, "refill_publication", failure);
            return false;
        }
    }

    /** Same per-key initial/missing/seed order as SeedPortfolio.dominates,
     * with resumable union traversal and a separate missing-only objective. */
    static final class Comparison<K> extends RefillComparison<K> {
        private final GraphPlan<K> left, right;
        private int dimension;
        private GraphCompiler<K> sources;
        private boolean leftIntermediate, rightIntermediate;
        private boolean leftBetter, rightBetter, missingLess, missingMore, done;
        Comparison(GraphPlan<K> left, GraphPlan<K> right, PlanningBudget budget) {
            super(left, right, budget);
            this.left = left; this.right = right;
            leftBetter = left.feasible() && !right.feasible(); rightBetter = right.feasible() && !left.feasible();
        }

        boolean step() { return done || (done = advance()); }

        @Override void observe(K key, BigInteger amount, boolean reverse, int sign) {
            // A shared intermediate already makes the left bill non-terminal.
            if (dimension == 0) {
                if (sources != null && (!reverse || sign != 0) && !sources.producers(key).isEmpty()) {
                    if (reverse) rightIntermediate = true;
                    else leftIntermediate = true;
                }
                missingLess |= sign < 0;
                missingMore |= sign > 0;
            }
            leftBetter |= sign < 0;
            rightBetter |= sign > 0;
        }

        @Override boolean nextDimension() {
            ++dimension;
            if (leftBetter && rightBetter) return false;
            // Optimality of a particular promise says nothing about a
            // different return vector. Compare all named obligations first.
            if (!leftBetter && !rightBetter && (dimension == 3 ||
                    dimension == 2 && left.seeds().isEmpty() != right.seeds().isEmpty())) {
                leftBetter = PlanRetention.strongerSeedEvidence(left, right);
                rightBetter = PlanRetention.strongerSeedEvidence(right, left);
                if (leftBetter || rightBetter) return false;
                // Same opening and price, and only one plan specifies
                // guaranteed returns. Keep its verified word as a whole.
                if (dimension == 2 && left.preserveSeeds() && right.preserveSeeds()) {
                    leftBetter = !left.seeds().isEmpty();
                    rightBetter = !right.seeds().isEmpty();
                    return false;
                }
            }
            if (dimension == 3) return false;
            if (dimension == 1) compare(left.initialExact(), right.initialExact());
            else compare(left.seeds(), right.seeds());
            return true;
        }

        boolean leftDominates() { return !rightBetter; }
        boolean rightDominates() { return !leftBetter; }
        boolean improvesMissing() { return missingLess && !missingMore; }
        boolean replacesIntermediateBill() { return rightIntermediate && !leftIntermediate; }
        boolean worsensMissing() { return missingMore && !missingLess; }
    }
}
