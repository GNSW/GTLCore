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
    private boolean comparing;
    private boolean distinctBill, directDone;
    private RefillDirectCover<K> direct;
    private GraphPlan<K> preferred;
    private GraphCompiler<K> terminalSources;

    RefillPublication(GraphPlan<K> retained, GraphPlan<K> proposed, PlanningBudget budget) {
        this.budget = budget;
        this.retained = retained;
        frontier = new RefillFrontier<>(flat(retained), budget);
        if (proposed != retained) pending.add(flat(proposed));
        addOptions(retained);
        if (proposed != retained) addOptions(proposed);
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

    boolean step() {
        if (direct != null && !directDone) {
            if (!direct.step()) return false;
            directDone = true;
            // The new word must pass the same binding, inventory and
            // manufacturing checks as every other competing publication.
            if (direct.result() == null) return true;
            pending.add(direct.result());
            return false;
        }
        if (comparing) {
            if (!frontier.step()) return false;
            comparing = false;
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
            if (!check.step(next)) return false;
            boolean accepted = check.accepted();
            check.reset();
            if (!accepted) {
                budget.note("refill_publication", "discarded invalid option");
                pending.removeFirst();
                return false;
            }
            if (retained.missingExact().size() == 1 && !next.feasible() &&
                    !next.missingExact().containsKey(retained.missingExact().keySet().iterator().next()))
                distinctBill = true;
        }
        frontier.offer(pending.removeFirst(), next == preferred, terminalSources);
        terminalSources = null;
        comparing = true;
        return false;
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

    GraphPlan<K> result() { return frontier.result(); }

    @Override public void close() {
        if (direct != null) { direct.close(); direct = null; }
        if (check != null) check.reset();
        pending.clear();
        frontier = null;
    }
}
