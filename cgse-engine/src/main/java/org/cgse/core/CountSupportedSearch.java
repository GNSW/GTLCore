// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Bounded private LCG search with exact short-equality supports. No proof export. */
final class CountSupportedSearch implements CountContinuation {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    static final long MIN_WORK = 16384;

    static long workspaceBytes(int n, int rows, long terms, boolean domains) {
        return CountEqualitySupport.workspaceBytes(n, rows, terms) + CountLcg.workspaceBytes(n, rows, terms) +
                (domains ? CountLcg.domainBytes(n) : 0);
    }

    private static final long LIMIT = 1_048_576, EXPAND_AFTER = LIMIT / 4;
    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private CountEqualitySupport support;
    private CountLcg search;
    private BigInteger[] counts;
    private long work, allowance;
    private boolean complete, paused, expandPending;

    private CountSupportedSearch(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                                 PlanningBudget budget) {
        this.rows = rows; this.lower = lower; this.upper = upper; this.budget = budget;
    }

    static CountSupportedSearch create(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                                       PlanningBudget budget, long quantum) {
        return create(rows, lower, upper, budget, quantum, false);
    }

    static CountSupportedSearch create(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                                       PlanningBudget budget, long quantum, boolean domains) {
        return create(rows, lower, upper, budget, quantum, domains, null);
    }

    static CountSupportedSearch create(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                                       PlanningBudget budget, long quantum, boolean domains, Runnable blocked) {
        // Its private discrete explanations do not have an exported proof
        // format. Proof tasks retain the existing independently checked arms.
        if (budget.proofJournal() != null || quantum < 1024 || budget.remainingWork() < MIN_WORK) return null;
        var result = new CountSupportedSearch(rows, lower, upper, budget);
        long before = budget.threadTicks();
        try {
            result.support = CountEqualitySupport.create(rows, lower, upper, budget, blocked);
            if (result.support == null) return null;
            result.search = new CountLcg(rows, lower, upper, budget, quantum);
            if (!result.search.indexed()) {
                if (blocked != null && result.search.admissionMemoryLimited()) blocked.run();
                result.close();
                return null;
            }
            result.search.supportEqualities(result.support);
            if (domains && !result.search.supportDomains()) {
                if (blocked != null) blocked.run();
                result.close();
                return null;
            }
            result.expandPending = domains;
            result.paused = true;
            return result;
        } catch (RuntimeException | Error failure) {
            result.close();
            throw failure;
        } finally {
            // Setup is charged before the portfolio selects its first turn.
            result.allowance = result.work = result.charges.add(budget, before);
        }
    }

    @Override public boolean step() {
        if (complete || paused) return true;
        budget.checkpoint();
        if (work >= LIMIT) { complete = true; close(); return true; }
        if (work >= allowance) return paused = true;
        long before = budget.threadTicks();
        try {
            // The child shares this turn. Its remaining room is not a new grant.
            if (!search.stepWithin(allowance - work)) return false;
            if (search.paused()) return paused = true;
            counts = search.counts();
            complete = true;
            close();
            return true;
        } finally { work += charges.add(budget, before); }
    }

    @Override public boolean paused() { return paused; }
    @Override public void resume(long quantum) {
        if (!paused || complete) throw new IllegalStateException("Support search is not paused");
        // Strengthen only at a handoff, after this frontier's initial owned
        // work. Keep phase checks out of the common atomic step. Capping the
        // first grant also makes one large grant observe the same transition.
        if (quantum <= 0) throw new IllegalArgumentException("Nonpositive continuation quantum");
        budget.checkpoint();
        long cap = expandPending && work < EXPAND_AFTER ? EXPAND_AFTER : LIMIT;
        allowance = Math.min(cap, CountPortfolioPolicy.extendTurn(allowance, work, quantum, budget.requireSearchRoom()));
        if (expandPending && work >= EXPAND_AFTER && allowance > work) {
            long before = budget.threadTicks();
            try {
                expandPending = false;
                search.expandEqualityDomains();
            } finally { work += charges.add(budget, before); }
        }
        paused = false;
    }
    @Override public BigInteger[] counts() { return counts == null ? null : counts.clone(); }
    @Override public boolean matches(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high) {
        return this.rows == rows && Arrays.equals(lower, low) && Arrays.equals(upper, high);
    }
    @Override public long work() { return work; }
    @Override public long progress() { return search == null ? 0 : search.progress(); }
    @Override public void close() {
        complete = true;
        paused = false;
        if (search != null) search.close();
        if (support != null) support.close();
        search = null; support = null;
    }
}
