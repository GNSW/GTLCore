// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.util.*;

/**
 * Atomic merge of already completed bills in one request and one recipe view.
 * The previous publication remains usable while replay or comparison yields.
 * Only flat individual words enter the bounded frontier.
 */
final class RefillPublication<K> implements AutoCloseable {
    private final PlanningBudget budget;
    private final GraphPlan<K> retained;
    private final Deque<GraphPlan<K>> pending = new ArrayDeque<>();
    private RefillFrontier<K> frontier;
    private RefillWitnessCheck<K> check;
    private boolean comparing, priorFirst;
    private boolean terminalTrade;
    private boolean distinctBill, directDone;
    private RefillDirectCover<K> direct;
    private GraphPlan<K> preferred, committed;
    private GraphCompiler<K> terminalSources;

    RefillPublication(GraphPlan<K> retained, GraphPlan<K> proposed, PlanningBudget budget) {
        this.budget = budget;
        this.retained = retained;
        frontier = new RefillFrontier<>(flat(retained), budget);
        if (proposed != retained) pending.add(flat(proposed));
        addOptions(retained);
        if (proposed != retained) addOptions(proposed);
    }

    /** Both input bundles have been approved in the same inventory and
     * binding domain. The owner has selected a primary already. Keep its
     * predecessor's paid alternatives reachable while pruning the union.
     * Do not use this entry point to import another domain or reprice stock. */
    static <K> RefillPublication<K> merge(GraphPlan<K> previous, GraphPlan<K> offer,
                                          GraphPlan<K> winner, PlanningBudget budget) {
        if (winner != previous && winner != offer) throw new IllegalArgumentException("Unknown leader");
        var join = new RefillPublication<>(winner, winner == previous ? offer : previous, budget);
        join.committed = previous;
        try {
            var options = new ArrayList<GraphPlan<K>>(RefillFrontier.MAX_OPTIONS);
            for (var option : join.pending) {
                if (!addDistinct(options, winner, option)) return join;
                if (options.size() == RefillFrontier.MAX_OPTIONS) break;
            }
            join.committed = options.isEmpty() ? winner : winner.withAlternatives(options);
        } catch (RuntimeException fault) {
            PlanRetention.secondaryFailure(budget, "refill_union", fault);
        }
        return join;
    }

    // At an owner limit only checked entries may be supplied. Do not start
    // a new frontier, scan keys or change the preferred proof or its scope.
    static <K> GraphPlan<K> interrupted(GraphPlan<K> preferred, GraphPlan<K> other, PlanningBudget budget) {
        if (preferred.alternatives().size() >= RefillFrontier.MAX_OPTIONS ||
                PlanRetention.sameArchive(preferred, other)) return preferred;
        try {
            var options = new ArrayList<>(preferred.alternatives());
            addDistinct(options, preferred, other);
            for (var option : other.alternatives()) {
                if (options.size() == RefillFrontier.MAX_OPTIONS) break;
                addDistinct(options, preferred, option);
            }
            return options.size() == preferred.alternatives().size() ? preferred :
                    preferred.withAlternatives(options);
        } catch (RuntimeException fault) {
            PlanRetention.secondaryFailure(budget, "refill_union", fault);
            return preferred;
        }
    }

    // False means the caller needs a charged comparison. Exact witness
    // copies are duplicates even when they carry different annotations.
    private static <K> boolean addDistinct(List<GraphPlan<K>> options, GraphPlan<K> preferred, GraphPlan<K> other) {
        if (PlanRetention.sameWitness(preferred, other)) return true;
        if (mayCoincide(preferred, other)) return false;
        for (var old : options) {
            if (PlanRetention.sameWitness(old, other)) return true;
            if (mayCoincide(old, other)) return false;
        }
        options.add(flat(other));
        return true;
    }

    private static <K> boolean mayCoincide(GraphPlan<K> a, GraphPlan<K> b) {
        if (different(a.missingExact(), b.missingExact()) ||
                different(a.initialExact(), b.initialExact())) return false;
        // Unannotated early copies can name no seeds at all. Two actual
        // return obligations, however, can describe different choices.
        return a.seeds().isEmpty() || b.seeds().isEmpty() || !different(a.seeds(), b.seeds());
    }

    // A single mismatch is conclusive. A match is only a reason to defer
    // deduplication to the metered comparison. No post-limit map scans.
    private static <K> boolean different(Map<K, ?> a, Map<K, ?> b) {
        if (a == b) return false;
        if (a.size() != b.size()) return true;
        if (a.isEmpty()) return false;
        var first = a.entrySet().iterator().next();
        return !Objects.equals(first.getValue(), b.get(first.getKey()));
    }

    private static <K> GraphPlan<K> flat(GraphPlan<K> plan) {
        return plan.alternatives().isEmpty() ? plan : plan.withAlternatives(List.of());
    }

    private void addOptions(GraphPlan<K> plan) {
        for (var option : plan.alternatives()) pending.add(flat(option));
    }

    /** A tie between incomparable bills can use the caller's terminal-source policy. */
    RefillPublication<K> preferProposal() {
        preferred = pending.peekFirst();
        return this;
    }

    /** Let a complete raw-material expansion displace an early conditional
     * bill that stopped at a producible input. Keep both incomparable words. */
    RefillPublication<K> preferTerminal(GraphCompiler<K> compiler) {
        terminalSources = compiler;
        return this;
    }

    RefillPublication<K> recheck(RefillWitnessCheck<K> check) {
        this.check = check;
        return this;
    }

    // If the inventory domain has to be replayed, validate its old
    // alternatives before promoting a flat boundary proposal. The owner
    // keeps its previous publication until the new frontier is complete.
    void restorePrior() {
        if (check == null) throw new IllegalStateException("Missing archive check");
        if (!retained.alternatives().isEmpty() && !pending.isEmpty() && !pending.getFirst().feasible()) {
            pending.addLast(pending.removeFirst());
            priorFirst = true;
        }
    }

    /** The joint price is already tight. Replay only complete raw-material
     * alternatives, without launching another optimization. */
    RefillPublication<K> terminalTrade() {
        terminalTrade = true;
        return this;
    }

    boolean step() {
        if (direct != null && !directDone) {
            if (!direct.step()) return false;
            directDone = true;
            var improved = direct.result();
            if (improved == null) return true;
            // The restricted cover starts at an empty suffix with the same
            // inventory, exclusions and required returns. Only that child
            // can supply this receipt, after independent physical replay.
            if (improved.netPrefixVerified() && improved.netProductionVerified()) {
                if (improved.feasible()) {
                    publishFunded(improved);
                    return true;
                }
                committed = interrupted(improved, frontier.result(), budget);
                frontier.offer(improved);
                comparing = true;
            } else pending.add(improved);
            return false;
        }
        if (comparing) {
            if (!frontier.step()) return false;
            comparing = false;
            if (priorFirst && pending.isEmpty()) return false;
            return finishIfEmpty();
        }
        if (pending.isEmpty()) return finishIfEmpty();
        var next = pending.getFirst();
        if (!retained.target().equals(next.target()) || retained.amount() != next.amount()
                || retained.preserveSeeds() != next.preserveSeeds()
                || !next.feasible() && next.missingExact().isEmpty()) {
            pending.removeFirst();
            return false;
        }
        if (check != null) {
            if (!check.step(next, terminalTrade)) return false;
            if (!check.accepted()) {
                check.reset();
                budget.note("refill_publication", "discarded invalid option");
                pending.removeFirst();
                return false;
            }
        }
        // A fully checked funded word wins before cleanup or another slice.
        if (next.feasible() && !frontier.primary().feasible()) {
            publishFunded(next);
            if (check != null) check.reset();
            return true;
        }
        if (check != null) {
            check.reset();
            if (!terminalTrade && retained.missingExact().size() == 1 && !next.feasible() &&
                    !next.missingExact().containsKey(retained.missingExact().keySet().iterator().next()))
                distinctBill = true;
            if (terminalTrade) next = MissingMaterialExpansion.terminalResult(next);
        }
        pending.removeFirst();
        frontier.offer(next, next == preferred, terminalSources);
        terminalSources = null;
        comparing = true;
        return false;
    }

    private void publishFunded(GraphPlan<K> plan) {
        frontier = new RefillFrontier<>(plan, budget);
        pending.clear();
    }

    private boolean finishIfEmpty() {
        if (!pending.isEmpty()) return false;
        // A source search can optimize a different material from the retained
        // bill. Keep the existing priority, then try the winning key once.
        if (distinctBill && direct == null && frontier.primary().steps() == retained.steps()) {
            distinctBill = false;
            direct = check.directCover(frontier.primary());
            if (direct != null) return false;
        }
        return true;
    }

    GraphPlan<K> result() {
        var current = frontier.result();
        if (current.feasible() || committed == null || pending.isEmpty() && !comparing) return current;
        return committed;
    }

    @Override public void close() {
        if (direct != null) { direct.close(); direct = null; }
        if (check != null) check.reset();
        pending.clear();
        frontier = null;
    }
}
