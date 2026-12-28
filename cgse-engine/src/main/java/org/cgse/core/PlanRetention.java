// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.concurrent.CancellationException;

/**
 * Arbitration at publication boundaries. Inputs must have passed the owner's
 * checks (including production, startup and original-stock normalization).
 * Never use this class to approve a proposal or promote a domain-local proof.
 */
final class PlanRetention {
    private PlanRetention() {}

    static boolean unitBill(GraphPlan<?> plan) {
        return plan.missingExact().size() == 1 && plan.missingExact().containsValue(java.math.BigInteger.ONE);
    }

    static boolean preview(GraphPlan<?> plan) {
        return plan != null && !plan.missingExact().isEmpty() && switch (plan.result()) {
            case MISSING_INPUT, MISSING_SEED, INCOMPLETE_MODEL -> true;
            default -> false;
        };
    }

    /** The same immutable physical word, binding identity, stock and shortage.
     *  A metadata copy can retain a paid replay. Equal recipe IDs are insufficient. */
    static boolean sameWitness(GraphPlan<?> approved, GraphPlan<?> candidate) {
        return approved != null && candidate != null && (approved == candidate ||
                approved.steps() == candidate.steps() && approved.recipes() == candidate.recipes() &&
                java.util.Objects.equals(approved.target(), candidate.target()) && approved.amount() == candidate.amount() &&
                approved.preserveSeeds() == candidate.preserveSeeds() && approved.seeds() == candidate.seeds() &&
                approved.initialExact() == candidate.initialExact() && approved.missingExact() == candidate.missingExact());
    }

    static boolean sameArchive(GraphPlan<?> approved, GraphPlan<?> candidate) {
        return sameWitness(approved, candidate) && approved.alternatives() == candidate.alternatives();
    }

    // Options are already admitted by this owner, in this recipe and
    // inventory domain. Reordering or annotating them does not require
    // paying again. Never inherit a primary's approval for a new option.
    static <K> boolean coversOptions(java.util.List<GraphPlan<K>> checked, GraphPlan<K> plan) {
        if (checked == plan.alternatives()) return true;
        if (plan.alternatives().size() > checked.size() ||
                checked.size() > 2 * (1 + RefillFrontier.MAX_OPTIONS)) return false;
        for (var option : plan.alternatives()) {
            if (!option.alternatives().isEmpty()) return false;
            boolean found = false;
            for (var paid : checked) if (paid.result() == option.result() && sameWitness(paid, option)) {
                found = true;
                break;
            }
            if (!found) return false;
        }
        return true;
    }

    static boolean usable(GraphPlan<?> plan) {
        return plan != null && (plan.feasible() || preview(plan));
    }

    /** Preserve completed certificates and the witness itself. Interrupting
     * the owner before it completed its objective does not prove optimality.
     * Domain restriction is a separate check, even for completed results. */
    static GraphPlan.Result interruptedStatus(GraphPlan<?> answer) {
        if (answer.result() != GraphPlan.Result.FEASIBLE) return answer.result();
        var proof = answer.seedOptimality();
        return proof != null && proof.cardinalityProven() && proof.quantitiesParetoProven()
                ? answer.result() : GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL;
    }

    /** A cut during a secondary probe cannot improve the order by lowering its funded amount. */
    static <K> GraphPlan<K> interrupted(GraphPlan<K> saved, GraphPlan<K> probe) {
        if (!usable(saved)) return probe;
        if (probe != null && probe.feasible() && (!saved.feasible() || probe.amount() > saved.amount()))
            return probe;
        return saved;
    }

    /** Join independent evidence for one immutable physical word in the
     * recipient's domain. Neither an alternative nor a different funding
     * assumption can contribute a bound for this objective. */
    static <K> GraphPlan<K> join(GraphPlan<K> primary, GraphPlan<K> other) {
        if (primary == other || !sameWitness(primary, other)) return primary;
        var a = primary.seedOptimality();
        var b = other.seedOptimality();
        if (b != null && !b.equals(a)) {
            if (a == null) primary = primary.withSeedOptimality(b);
            else if (a.types() == b.types() && a.fundedPreview() == b.fundedPreview() &&
                    a.baseMaterialTradeoff() == b.baseMaterialTradeoff()) {
                var both = new GraphPlan.SeedOptimality(Math.max(a.lowerTypeBound(), b.lowerTypeBound()),
                        a.types(), a.cardinalityProven() || b.cardinalityProven(),
                        a.quantitiesParetoProven() || b.quantitiesParetoProven(),
                        a.fundedPreview(), a.baseMaterialTradeoff());
                if (!a.equals(both)) primary = primary.withSeedOptimality(both);
            }
        }
        return primary.withRefillOptimality(other.refillOptimality());
    }

    /** Compare certificates, never transplant them to a different word.
     * An early goal-only refill can have the same physical cost but no
     * automatic seed annotations. An empty annotation is not a cheaper proof. */
    static boolean strongerSeedEvidence(GraphPlan<?> left, GraphPlan<?> right) {
        var next = left.seedOptimality();
        if (next == null || !next.cardinalityProven()) return false;
        var old = right.seedOptimality();
        return old == null || !old.cardinalityProven() ||
                next.quantitiesParetoProven() && !old.quantitiesParetoProven();
    }

    /** Two approved primaries, but the comparison itself did not finish.
     * No replay, map traversal, or new search is permitted after the cut. */
    static <K> GraphPlan<K> interruptedRefill(GraphPlan<K> saved, GraphPlan<K> current, PlanningBudget budget) {
        if (!preview(current)) return saved;
        if (saved == current || saved.feasible()) return saved;
        // A rechecked copy can carry only a prefix of the previous
        // publication. Keep the complete archive until the merge commits.
        if (sameWitness(saved, current) && saved.result() == current.result() &&
                saved.alternatives().size() < current.alternatives().size() &&
                !strongerSeedEvidence(saved, current)) return current;
        if (saved.missingExact().size() == 1 && current.missingExact().size() == 1) {
            var entry = saved.missingExact().entrySet().iterator().next();
            var other = current.missingExact().entrySet().iterator().next();
            boolean same;
            try {
                same = java.util.Objects.equals(entry.getKey(), other.getKey());
            } catch (RuntimeException fault) {
                secondaryFailure(budget, "refill_tie", fault);
                return saved;
            }
            if (same) {
                int cmp = other.getValue().compareTo(entry.getValue());
                if (cmp != 0) return cmp < 0 ? current : saved;
                if (strongerSeedEvidence(current, saved)) return current;
                if (strongerSeedEvidence(saved, current)) return saved;
            }
        }
        return saved.conditionalPreview() && !current.conditionalPreview() ? current : saved;
    }

    /** An arbitrary Work returning a graph-shaped object has no verified publication contract. */
    static boolean published(PlanningScheduler.Work<?> owner, Object value) {
        if (value instanceof CapturedCatalog.Result<?> captured) value = captured.plan();
        if (!(value instanceof GraphPlan<?> plan)) return false;
        // Only a channel owned by this exact continuation can authorize
        // retention across cleanup. A foreign Work must not substitute
        // another request's snapshot, even if it exposes the same API.
        PlanningSnapshot<?> snapshot;
        if (owner instanceof GraphPlanningWork<?> graph) snapshot = graph.latest();
        else if (owner instanceof RequestPlanningWork<?> request) snapshot = request.latest();
        else if (owner instanceof CatalystPlanningWork<?> seeds) snapshot = seeds.latest();
        else if (owner instanceof CapturedCatalog<?>.Work capture) snapshot = capture.latest();
        else return false;
        return snapshot.plan() == plan ||
                plan.result() == GraphPlan.Result.INFEASIBLE && snapshot.originalInfeasible();
    }

    static boolean conclusive(GraphPlan<?> plan) {
        return usable(plan) || plan != null && plan.result() == GraphPlan.Result.INFEASIBLE;
    }

    /** Never use for deadlines. Only a report timestamp is optional. */
    /** Direct callers drive exactly the resumable operation used by the scheduler. */
    static <T> T solve(PlanningScheduler.Work<T> work, PlanningBudget budget) {
        T value = null;
        Throwable failed = null;
        try {
            try {
                while (!work.advance(null)) { /* No external slice. */ }
                value = work.result();
            } catch (PlanningBudget.Exhausted limit) {
                value = work.limited(limit);
                // Native direct callers historically receive the exception
                // when admission failed without any publishable evidence.
                if (work instanceof GraphPlanningWork<?> && !published(work, value)) throw limit;
            }
        } catch (RuntimeException | Error failure) {
            failed = failure;
        }
        var terminal = retire(work, budget, value, failed);
        if (terminal instanceof Error error) throw error;
        if (terminal != null) throw (RuntimeException) terminal;
        budget.checkCancellation();
        return value;
    }

    /** Cleanup never pays for a result. Only an engine-owned receipt can survive it. */
    static Throwable retire(PlanningScheduler.Work<?> work, PlanningBudget budget, Object value, Throwable failure) {
        try {
            work.close();
        } catch (Throwable cleanup) {
            return cleanupFailure(work, budget, value, failure, cleanup);
        }
        return failure;
    }

    static Throwable cleanupFailure(PlanningScheduler.Work<?> work, PlanningBudget budget, Object value,
                                    Throwable failure, Throwable cleanup) {
        Throwable closing = cause(cleanup);
        Throwable primary = cause(failure);
        if (primary == null) {
            if (closing instanceof RuntimeException fault && severity(closing) == 0 && published(work, value))
                secondaryFailure(budget, "cleanup", fault);
            else return cleanup;
        } else if (primary != closing) {
            // Ordinary cleanup faults remain secondary even on queue refusal.
            if (severity(closing) > severity(primary) &&
                    (!(closing instanceof CancellationException) || primary instanceof PlanningBudget.Exhausted)) {
                closing.addSuppressed(primary);
                return cleanup;
            }
            primary.addSuppressed(closing);
        }
        return failure;
    }

    // Call on an unwrapped cause. These signals outrank ordinary failures
    // and resource stops, even when another child has delivered a plan.
    static int severity(Throwable root) {
        if (root instanceof Error) return 3;
        if (root instanceof PlanChannel.Conflict) return 2;
        return root instanceof CancellationException ? 1 : 0;
    }

    static long reportedElapsed(PlanningBudget account, PlanningBudget budget) {
        try {
            return account.elapsedNanos();
        } catch (RuntimeException fault) {
            secondaryFailure(budget, "report_clock", fault);
            return 0;
        }
    }

    static Throwable cause(Throwable failure) {
        if (failure == null || failure.getCause() == null) return failure;
        var seen = new java.util.IdentityHashMap<Throwable, Boolean>();
        Throwable signal = null;
        for (var cursor = failure; cursor != null && seen.put(cursor, true) == null; cursor = cursor.getCause()) {
            if (cursor instanceof Error) return cursor;
            if (severity(cursor) > severity(signal)) signal = cursor;
            if (cursor == failure && (cursor instanceof java.util.concurrent.CompletionException ||
                    cursor instanceof java.util.concurrent.ExecutionException) && cursor.getCause() != null)
                failure = cursor.getCause();
        }
        return signal != null ? signal : failure;
    }

    // A settled join may still be installed when join() threw. Its
    // workers have drained, and the owner can retire a saved result.
    // Keep the handle so re-entry cannot skip an unmerged batch.
    static boolean inFlight(java.util.concurrent.CompletableFuture<?> join) {
        if (join == null) return false;
        if (!join.isDone()) return true;
        if (join.isCompletedExceptionally()) {
            try { join.join(); }
            catch (RuntimeException failure) { checkSignal(failure); }
        }
        return false;
    }

    static PlanningBudget.Exhausted exhaustion(RuntimeException failure) {
        return cause(failure) instanceof PlanningBudget.Exhausted limit ? limit : null;
    }

    static void checkSignal(Throwable failure) {
        Throwable cause = cause(failure);
        if (cause instanceof CancellationException cancel) throw cancel;
        if (cause instanceof Error error) throw error;
        if (cause instanceof PlanChannel.Conflict conflict) throw conflict;
    }

    /** Only for bookkeeping after an independent result has been verified.
     * Never wrap validation, admission, cancellation or resource release. */
    static void optional(PlanningBudget budget, String stage, Runnable action) {
        try { action.run(); }
        catch (RuntimeException failure) { secondaryFailure(budget, stage, failure); }
    }

    static void secondaryFailure(PlanningBudget budget, String stage, RuntimeException failure) {
        checkSignal(failure);
        budget.note(stage, "retained_result; failure=" + failure.getClass().getName());
    }
}
