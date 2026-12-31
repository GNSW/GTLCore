// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Bounded private LCG search with exact short-equality supports. No proof export. */
final class CountSupportedSearch implements CountContinuation {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    static long workspaceBytes(int n, int rows, long terms, boolean domains) {
        return CountEqualitySupport.workspaceBytes(n, rows, terms) + CountLcg.workspaceBytes(n, rows, terms) +
                (domains ? CountLcg.domainBytes(n) : 0);
    }

    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private CountEqualitySupport support;
    private CountLcg search;
    private BigInteger[] counts;
    private long work;
    private boolean complete, expandPending;

    private CountSupportedSearch(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                                 PlanningBudget budget) {
        this.rows = rows; this.lower = lower; this.upper = upper; this.budget = budget;
    }

    static CountSupportedSearch create(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                                       PlanningBudget budget, boolean domains, Runnable blocked) {
        // Its private discrete explanations do not have an exported proof
        // format. Proof tasks retain the existing independently checked arms.
        if (budget.proofJournal() != null) return null;
        var result = new CountSupportedSearch(rows, lower, upper, budget);
        long before = budget.threadTicks();
        try {
            result.support = CountEqualitySupport.create(rows, lower, upper, budget, blocked);
            if (result.support == null) return null;
            result.search = new CountLcg(rows, lower, upper, budget);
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
            return result;
        } catch (RuntimeException | Error failure) {
            result.close();
            throw failure;
        } finally {
            // Setup is charged before the portfolio selects its first turn.
            result.work = result.charges.add(budget, before);
        }
    }

    @Override public boolean step() {
        if (complete) return true;
        budget.checkpoint();
        long before = budget.threadTicks();
        try {
            if (expandPending && search.exploredBox()) {
                expandPending = false;
                search.expandEqualityDomains();
            }
            if (!search.step()) return false;
            counts = search.counts();
            complete = true;
            close();
            return true;
        } finally { work += charges.add(budget, before); }
    }

    @Override public BigInteger[] counts() { return counts == null ? null : counts.clone(); }
    @Override public boolean matches(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high) {
        return this.rows == rows && Arrays.equals(lower, low) && Arrays.equals(upper, high);
    }
    @Override public long work() { return work; }
    @Override public long progress() { return search == null ? 0 : search.progress(); }
    @Override public void close() {
        complete = true;
        if (search != null) search.close();
        if (support != null) support.close();
        search = null; support = null;
    }
}
