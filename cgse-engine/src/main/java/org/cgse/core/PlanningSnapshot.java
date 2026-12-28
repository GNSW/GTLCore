// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

/**
 * Immutable evidence for one planning operation and its captured inputs.
 * Read with {@code latest()} without advancing, harvesting or stopping the search.
 * Revisions are local to the owner. Zero denotes no evidence yet.
 *
 * <p>A plan is a checked execution, possibly conditional on its displayed
 * shortfall. A reduced amount covers only that amount. The proof bit refers
 * exclusively to the original inventory and requested amount. It can coexist
 * with a refill or a smaller delivery. Neither a stop nor a bill proves it.
 * Optimality is described by the plan itself.
 *
 * <p>This is not a completion or a reservation. Cancellation, a stale snapshot
 * and submission checks still apply. A caller holding a snapshot also keeps
 * that plan alive. In a finite captured model, {@code receipt} retains
 * the immutable inputs needed to replay the word. {@code originalReceipt}
 * is available when an independently replayable shortage proof covers the
 * requested amount. With craft-less these can describe different quantities.
 * Both are optional. Neither holds a continuation or a budget.
 */
public record PlanningSnapshot<K>(long revision, long requestedAmount, GraphPlan<K> plan,
                                  boolean originalInfeasible, CapturedProof.Receipt<K> receipt,
                                  CapturedProof.Receipt<K> originalReceipt) {
    public PlanningSnapshot(long revision, long requestedAmount, GraphPlan<K> plan, boolean originalInfeasible) {
        this(revision, requestedAmount, plan, originalInfeasible, null, null);
    }

    /**
     * Read-only view shared by synchronous and scheduled operations. The
     * continuation still has one driver. Other threads may poll this view
     * and use revision changes to coalesce updates, including after close.
     */
    public sealed interface Source<K> permits PlanChannel {
        PlanningSnapshot<K> latest();
    }
}
