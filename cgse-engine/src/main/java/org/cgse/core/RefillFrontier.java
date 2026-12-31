// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** The metered comparison cursor for one proposal. Display order can promote
 * an incomparable proposal, but cannot evict another incomparable word.
 * Changes are private until every surviving option has been compared. */
final class RefillFrontier<K> {
    private final PlanningBudget budget;
    private GraphPlan<K> primary, published, candidate;
    private ReceiptOptions<K> options, kept;
    private Comparison<K> comparison;
    private long primaryBytes, offerBytes;
    private int at, start;
    private boolean promote, replace, preferTrade, preferSeed;

    RefillFrontier(GraphPlan<K> current, PlanningBudget budget) {
        this.budget = budget;
        primary = flat(current);
        options = ReceiptOptions.copy(current.alternatives());
        published = current;
    }

    static <K> GraphPlan<K> flat(GraphPlan<K> plan) {
        return plan.alternatives().isEmpty() ? plan : plan.withAlternatives(List.of());
    }

    static <K> RefillFrontier<K> trade(GraphPlan<K> current, GraphPlan<K> proposal, PlanningBudget budget) {
        return trade(current, proposal, false, budget);
    }

    static <K> RefillFrontier<K> trade(GraphPlan<K> current, GraphPlan<K> proposal, boolean prefer, PlanningBudget budget) {
        var trial = new RefillFrontier<>(current, budget);
        trial.offer(proposal, prefer, null);
        return trial;
    }

    static <K> RefillFrontier<K> seed(GraphPlan<K> current, GraphPlan<K> proposal, PlanningBudget budget) {
        var trial = trade(current, proposal, budget);
        trial.preferSeed = true;
        return trial;
    }

    // Offer payloads are live until the dominance sweep commits. Only
    // then can the caller release funding for the removed witnesses.
    void account(long leader, long offer) {
        primaryBytes = leader;
        offerBytes = offer;
    }

    long primaryBytes() { return primaryBytes; }
    long retainedBytes() { return primaryBytes + options.payload(); }
    void preferProposal() { preferTrade = true; }

    void offer(GraphPlan<K> plan) { offer(plan, false, null); }

    void offer(GraphPlan<K> plan, boolean preferTrade, GraphCompiler<K> sources) {
        if (candidate != null || !plan.alternatives().isEmpty()) throw new IllegalArgumentException("Pending or nested receipt");
        offerBytes = 0;
        this.preferTrade = preferTrade;
        candidate = plan;
        at = -1;
        start = 0;
        kept = ReceiptOptions.empty();
        promote = replace = preferSeed = false;
        comparison = new Comparison<>(candidate, primary, budget);
        if (primary.conditionalPreview() && !candidate.conditionalPreview()) comparison.sources = sources;
    }

    boolean step() {
        if (candidate == null) return true;
        if (comparison != null) {
            if (!comparison.step()) return false;
            if (discard()) return complete();
            comparison = null;
            at++;
        }
        if (at < options.size()) {
            int end = options.skipTrades(at, candidate, budget);
            if (end == at) comparison = new Comparison<>(candidate, options.get(at), budget);
            at = end;
            if (at < options.size()) return false;
        }
        return insert();
    }

    // A relation only describes this pair of approved sparse vectors. It
    // has no authority over the rest of the archive or a different problem.
    record Relation(boolean missingLess, boolean missingMore, boolean leftBetter, boolean rightBetter, int openingOrder) {
        // openingOrder records strict opening savings before evidence is
        // compared. Opposing seed costs remove this display preference.
        static Relation of(GraphPlan<?> left, GraphPlan<?> right, boolean saves, boolean costs,
                           boolean less, boolean more, int openingOrder) {
            if (saves || costs || less && more) return new Relation(saves, costs, less, more, 0);
            // Same invoice. A smaller opening is preferable for execution,
            // but cannot transfer or erase a certificate on a different word.
            return new Relation(false, false, less || provesMore(left, right),
                    more || provesMore(right, left), openingOrder);
        }

        boolean prefer(boolean ranked) { return openingOrder > 0 || openingOrder == 0 && ranked; }
        boolean improvesMissing() { return missingLess && !missingMore; }
        boolean dominated() { return rightBetter && !leftBetter; }

        <T> GraphPlan<T> provisional(GraphPlan<T> paid, GraphPlan<T> candidate, boolean ranked, PlanningBudget budget) {
            if (!leftBetter) return rightBetter ? paid : PlanRetention.join(paid, candidate);
            if (!rightBetter) {
                // The improved primary may dominate further siblings. Keep
                // those reachable until the metered sweep reaches them.
                var next = paid.alternatives().isEmpty() ? candidate : candidate.withAlternatives(paid.alternatives());
                return paid.alternativesLimited() ? next.withLimitedAlternatives() : next;
            }
            return prefer(ranked) && !(missingMore && !missingLess) || improvesMissing()
                    ? RefillPublication.combine(candidate, paid, budget)
                    : RefillPublication.combine(paid, candidate, budget);
        }
    }

    void priced(Relation price) {
        if (price == null || comparison.sources != null || comparison.left.feasible() != comparison.right.feasible()) return;
        comparison.price = price;
    }

    private boolean discard() {
        // Equal vectors are one family. Retain its proof-bearing representative.
        boolean equivalent = comparison.leftDominates() && comparison.rightDominates();
        boolean stronger = comparison.right.conditionalPreview() && !candidate.conditionalPreview();
        boolean equalScope = comparison.right.conditionalPreview() == candidate.conditionalPreview();
        if (comparison.rightDominates() && !(equivalent &&
                (stronger || equalScope && (at < 0 ? preferTrade || preferSeed : promote)))) return true;

        if (at < 0) {
            replace = comparison.leftDominates();
            promote = replace || comparison.improvesMissing() || candidate.feasible() && !primary.feasible() ||
                    comparison.price.prefer(preferSeed ||
                            (preferTrade || comparison.replacesIntermediateBill()) && !comparison.worsensMissing());
        } else if (comparison.leftDominates()) {
            // Share surviving runs rather than allocate a mark for every word.
            kept = kept.concat(options.range(start, at));
            start = at + 1;
        }
        return false;
    }

    private boolean insert() {
        options = kept.concat(options.range(start, options.size()));
        if (promote) {
            if (!replace) options = options.append(primary, primaryBytes);
            primaryBytes = offerBytes;
            primary = candidate;
        } else options = options.append(candidate, offerBytes);
        var next = options.isEmpty() ? primary : published.alternativesCompared()
                ? primary.comparedAlternatives(options) : primary.withAlternatives(options);
        if (candidate.alternativesLimited() || published.alternativesLimited()) next = next.withLimitedAlternatives();
        published = next;
        return complete();
    }

    private boolean complete() {
        candidate = null;
        comparison = null;
        kept = null;
        return true;
    }

    GraphPlan<K> primary() { return primary; }
    GraphPlan<K> result() { return published; }

    static boolean provesMore(GraphPlan<?> a, GraphPlan<?> b) {
        if (PlanRetention.strongerSeedEvidence(a, b)) return true;
        var x = a.refillOptimality();
        var y = b.refillOptimality();
        return x != null && (x.cardinalityProven() && (y == null || !y.cardinalityProven()) ||
                x.quantitiesParetoProven() && (y == null || !y.quantitiesParetoProven()));
    }

    /** Same per-key initial/missing/seed order as SeedPortfolio.dominates,
     * with resumable union traversal and a separate missing-only objective. */
    static final class Comparison<K> extends RefillComparison<K> {
        private final GraphPlan<K> left, right;
        private int dimension;
        private GraphCompiler<K> sources;
        private boolean leftIntermediate, rightIntermediate;
        private boolean leftBetter, rightBetter, missingLess, missingMore;
        private int openingOrder;
        private Relation price;
        Comparison(GraphPlan<K> left, GraphPlan<K> right, PlanningBudget budget) {
            super(left, right, budget);
            this.left = left; this.right = right;
            leftBetter = left.feasible() && !right.feasible(); rightBetter = right.feasible() && !left.feasible();
        }

        boolean step() {
            if (price == null && advance())
                price = Relation.of(left, right, missingLess, missingMore, leftBetter, rightBetter, openingOrder);
            return price != null;
        }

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

        @Override boolean omitReverse(Map<K, ? extends Number> other, int unseen) {
            if (unseen == 0) return true;
            if (dimension == 0 && sources != null && !leftIntermediate) return false;
            if (!(other instanceof ReceiptAmounts<?, ?> indexed) || indexed.positiveTotal() == null) return false;
            leftBetter = true;
            if (dimension == 0) missingLess = true;
            return true;
        }

        @Override boolean nextDimension() {
            ++dimension;
            if (leftBetter && rightBetter) return false;
            if (dimension == 3) return false;
            if (dimension == 1) compare(left.initialExact(), right.initialExact());
            else {
                openingOrder = Boolean.compare(leftBetter, rightBetter);
                compare(left.seeds(), right.seeds());
            }
            return true;
        }

        boolean leftDominates() { return !price.rightBetter(); }
        boolean rightDominates() { return !price.leftBetter(); }
        boolean improvesMissing() { return price.improvesMissing(); }
        boolean replacesIntermediateBill() { return rightIntermediate && !leftIntermediate; }
        boolean worsensMissing() { return price.missingMore() && !price.missingLess(); }
    }
}
