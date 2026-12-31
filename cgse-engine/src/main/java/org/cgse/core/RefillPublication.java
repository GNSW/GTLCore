// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.util.*;

/**
 * Atomic merge of already completed bills in one request and one recipe view.
 * The previous publication remains usable while replay or comparison yields.
 * Only flat individual words enter the comparison.
 */
final class RefillPublication<K> implements AutoCloseable {
    private final PlanningBudget budget;
    private final GraphPlan<K> retained;
    private final GraphPlan<K> proposal;
    private boolean retainedVerified;
    private int oldStart, oldEnd;
    private GraphPlan<K> visible, visiblePrefix;
    private int visibleAt;
    private ReceiptOptions<K> pending;
    private int cursor;
    private GraphPlan<K> current;
    private RefillFrontier<K> frontier;
    private RefillWitnessCheck<K> check;
    private boolean comparing;
    private boolean terminalTrade;
    private GraphPlan<K> committed;
    private boolean prefer;
    private GraphCompiler<K> terminalSources;

    RefillPublication(GraphPlan<K> retained, GraphPlan<K> proposed, PlanningBudget budget) {
        this.budget = budget;
        this.retained = retained;
        this.proposal = proposed;
        frontier = new RefillFrontier<>(RefillFrontier.flat(retained), budget);
        pending = ReceiptOptions.empty();
        if (proposed != retained) pending = pending.append(RefillFrontier.flat(proposed));
        oldStart = pending.size();
        pending = pending.concat(ReceiptOptions.copy(retained.alternatives()));
        oldEnd = pending.size();
        if (proposed.alternatives() != retained.alternatives())
            pending = pending.concat(ReceiptOptions.copy(proposed.alternatives()));
    }

    /** Both input bundles have been approved in the same inventory and
     * binding domain. The owner has selected a primary already. Keep its
     * predecessor's paid alternatives reachable while pruning the union.
     * Do not use this entry point to import another domain or reprice stock. */
    static <K> RefillPublication<K> merge(GraphPlan<K> previous, GraphPlan<K> offer,
                                          GraphPlan<K> winner, PlanningBudget budget) {
        if (winner != previous && winner != offer) throw new IllegalArgumentException("Unknown leader");
        var other = winner == previous ? offer : previous;
        var join = new RefillPublication<>(winner, other, budget);
        join.acceptRetained();
        join.committed = combine(winner, other, budget);
        return join;
    }

    // A cut can preempt the ordinary relation before its first key.
    // Select from paid summaries only. The estimate cannot discard a
    // sibling or establish dominance.
    static <K> GraphPlan<K> interrupted(GraphPlan<K> saved, GraphPlan<K> next, PlanningBudget budget) {
        var winner = PlanRetention.interruptedRefill(saved, next, budget);
        return combine(winner, winner == saved ? next : saved, budget);
    }

    // The owner has already selected a representative. Keep both
    // archives reachable. A later sweep resolves any duplicates.
    static <K> GraphPlan<K> combine(GraphPlan<K> preferred, GraphPlan<K> other, PlanningBudget budget) {
        // A publication may add a proof or report memory pressure
        // without changing the paid archive. Preserve both facts.
        boolean shared = preferred.conditionalPreview() == other.conditionalPreview() &&
                PlanRetention.sameWitness(preferred, other);
        if (shared) preferred = PlanRetention.join(preferred, other);
        try {
            var original = ReceiptOptions.copy(preferred.alternatives());
            var options = original;
            if (!shared && !covers(preferred, other, budget) &&
                    indexOf(options, other, budget, retained -> covers(retained, other, budget)) < 0)
                options = options.append(RefillFrontier.flat(other));
            var incoming = ReceiptOptions.copy(other.alternatives());
            if (!incoming.isEmpty() && original != incoming) {
                var primary = preferred;
                int at = indexOf(incoming, primary, budget, sibling -> covers(primary, sibling, budget));
                if (at >= 0) incoming = incoming.range(0, at).concat(incoming.range(at + 1, incoming.size()));
                options = options.overlay(incoming, budget);
            }
            var next = options == original ? preferred : preferred.withAlternatives(options);
            return other.alternativesLimited() ? next.withLimitedAlternatives() : next;
        } catch (RuntimeException fault) {
            PlanRetention.secondaryFailure(budget, "refill_union", fault);
            return preferred.withLimitedAlternatives();
        }
    }

    private static int indexOf(ReceiptOptions<?> options, GraphPlan<?> plan, PlanningBudget budget,
                               java.util.function.Predicate<GraphPlan<?>> match) {
        int last = options.size() - 1;
        if (last < 0) return -1;
        if (match.test(options.get(last))) return last;
        if (last > 0 && match.test(options.get(0))) return 0;
        return last <= 1 ? -1 : options.matching(plan, budget,
                at -> at > 0 && at < last && match.test(options.get(at)));
    }

    // A conditional copy of the same vector carries no additional
    // shortage evidence. Never remove the firmer one for the conditional
    // one, or move an optimality certificate between different words.
    private static boolean covers(GraphPlan<?> a, GraphPlan<?> b, PlanningBudget budget) {
        // Pending unions cannot transfer proofs across representatives.
        if (RefillFrontier.provesMore(a, b) || RefillFrontier.provesMore(b, a) ||
                a.conditionalPreview() && !b.conditionalPreview()) return false;
        if (PlanRetention.sameWitness(a, b)) return true;
        if (a.feasible() != b.feasible()) return false;
        try {
            if (ReceiptAmounts.distinct(a.missingExact(), b.missingExact()) ||
                    ReceiptAmounts.distinct(a.initialExact(), b.initialExact()) ||
                    ReceiptAmounts.distinct(a.seeds(), b.seeds())) return false;
            // Only identical references and scalar pairs are known equal from
            // the indexes above. A hash match never certifies a duplicate.
            // Deduplication cannot delay a yield or discard a bill based on a checksum.
            // Leave an interrupted comparison for the regular archive cursor.
            return equal(a.missingExact(), b.missingExact(), budget)
                    && equal(a.initialExact(), b.initialExact(), budget) && equal(a.seeds(), b.seeds(), budget);
        } catch (PlanningBudget.Exhausted stopped) {
            return false;
        } catch (RuntimeException fault) {
            PlanRetention.secondaryFailure(budget, "refill_duplicate", fault);
            return false;
        }
    }

    private static boolean equal(Map<?, ?> a, Map<?, ?> b, PlanningBudget budget) {
        if (a == b || a.size() <= 1) return true; // distinct() already checked the scalar pair
        for (var entry : a.entrySet()) {
            if (budget.yieldRequested()) return false;
            budget.dispatch();
            if (!entry.getValue().equals(b.get(entry.getKey()))) return false;
        }
        return true;
    }

    /** A tie between incomparable bills can use the caller's terminal-source policy. */
    RefillPublication<K> preferProposal() {
        prefer = true;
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

    void review(RefillWitnessCheck<K> check, java.util.function.Predicate<GraphPlan<K>> approved) {
        recheck(check);
        if (approved.test(retained)) acceptRetained();
    }

    private void acceptRetained() {
        retainedVerified = true;
        if (!retained.alternativesCompared() || oldStart == oldEnd) return;
        // The same approved antichain is already the comparison base.
        // No re-import, no prefix smaller than the paid archive.
        frontier = new RefillFrontier<>(retained, budget);
        pending = pending.range(0, oldStart).concat(pending.range(oldEnd, pending.size()));
        oldEnd = oldStart;
    }

    /** A replayed prefix has already consumed the corresponding input rows.
     * On interruption only the unvisited, previously approved suffixes may
     * be joined to it. Rejoining both inputs duplicates receipts and can
     * even restore rejected rows. The split is persistent and logarithmic. */
    GraphPlan<K> reviewedPrefix(GraphPlan<K> approved) {
        if (cursor == 0 || check == null || !PlanRetention.sameWitness(proposal, approved)) return null;
        var prefix = result();
        if (prefix.feasible() || cursor == pending.size()) return prefix;
        var options = ReceiptOptions.copy(prefix.alternatives());
        int start = Math.max(cursor, oldEnd);
        if (start < pending.size() && PlanRetention.sameArchive(proposal, approved))
            options = options.concat(pending.range(start, pending.size()));
        return options == prefix.alternatives() ? prefix : prefix.withAlternatives(options);
    }

    /** The joint price is already tight. Replay only complete raw-material
     * alternatives, without launching another optimization. */
    RefillPublication<K> terminalTrade() {
        terminalTrade = true;
        return this;
    }

    boolean step() {
        if (comparing) {
            if (!frontier.step()) return false;
            comparing = false;
            if (check != null) committed = null;
            return cursor == pending.size();
        }
        if (cursor == pending.size()) return true;
        if (current == null) current = pending.get(cursor);
        var next = current;
        if (!retained.target().equals(next.target()) || retained.amount() != next.amount()
                || retained.preserveSeeds() != next.preserveSeeds()
                || !next.feasible() && next.missingExact().isEmpty()) {
            current = null; cursor++;
            return false;
        }
        boolean verify = check != null && !(retainedVerified && cursor >= oldStart && cursor < oldEnd);
        if (verify) {
            check.compareOpening(frontier.primary());
            if (!check.step(next, terminalTrade)) return false;
            if (!check.accepted()) {
                check.reset();
                budget.note("refill_publication", "discarded invalid option");
                current = null; cursor++;
                return false;
            }
        }
        // A fully checked funded word wins before cleanup or another slice.
        if (next.feasible() && !frontier.primary().feasible()) {
            publishFunded(next);
            if (verify) check.reset();
            return true;
        }
        RefillFrontier.Relation price = null;
        if (verify) {
            price = check.relation(frontier.primary());
            check.reset();
            if (terminalTrade) next = PlanRetention.terminalResult(next);
            var paid = frontier.result();
            committed = price == null ? interrupted(paid, next, budget) : price.provisional(paid, next, false, budget);
        }
        frontier.offer(next, prefer && cursor == 0, terminalSources);
        frontier.priced(price);
        current = null; cursor++;
        terminalSources = null;
        comparing = true;
        return false;
    }

    private void publishFunded(GraphPlan<K> plan) {
        frontier = new RefillFrontier<>(plan, budget);
        cursor = pending.size(); current = null;
    }

    GraphPlan<K> result() {
        var prefix = frontier.result();
        if (prefix.feasible() || cursor == pending.size() && !comparing) return prefix;
        if (committed != null) prefix = committed;
        if (!retainedVerified || oldStart == oldEnd || check == null) return prefix;
        // Submission advances the input cursor, but an already approved
        // receipt being compared still belongs to the unmerged suffix.
        int consumed = comparing && committed == null ? cursor - 1 : cursor;
        if (consumed >= oldEnd) return prefix;
        if (consumed <= 0) return retained;
        if (visibleAt != consumed || visiblePrefix != prefix) {
            var rest = pending.range(Math.max(oldStart, consumed), oldEnd);
            visible = prefix.withAlternatives(ReceiptOptions.copy(prefix.alternatives()).concat(rest));
            visiblePrefix = prefix;
            visibleAt = consumed;
        }
        return visible;
    }

    @Override public void close() {
        if (check != null) check.reset();
        pending = null; current = null; visible = visiblePrefix = committed = null;
        frontier = null;
    }
}
