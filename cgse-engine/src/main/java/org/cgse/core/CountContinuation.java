// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.List;

/** An owned specialist frontier. Pausing does not finish the finite search or prove anything. */
interface CountContinuation extends AutoCloseable {
    /** A completed contradiction for the exact rows and intervals passed to this search. */
    interface WithProof extends CountContinuation {
        boolean infeasible();
    }

    boolean step();
    boolean paused();
    void resume(long quantum);
    BigInteger[] counts();
    boolean matches(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper);
    long work();
    default long progress() { return 0; }
    @Override void close();

    /**
     * The request's remaining share must support setup. The first time
     * slice need not do so on its own. A retained worker may take several
     * grants to finish setup; one-shot workers still obey the caller's cap.
     */
    static long firstGrant(long requestShare, long grant, long setup) {
        return requestShare < setup ? 0 : Math.min(requestShare, grant);
    }

    /** Never replenish the request budget, and never overflow a cumulative local deadline. */
    static long deadline(long work, long quantum, PlanningBudget budget) {
        if (quantum <= 0) throw new IllegalArgumentException("Nonpositive continuation quantum");
        budget.checkpoint();
        long next = Math.min(quantum, budget.requireSearchRoom());
        return next > Long.MAX_VALUE - work ? Long.MAX_VALUE : work + next;
    }
}
