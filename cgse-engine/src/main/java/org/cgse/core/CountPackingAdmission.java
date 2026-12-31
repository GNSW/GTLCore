// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

/** One immutable declared view. A work quote is advice, never a charge or a proof. */
final class CountPackingAdmission implements AutoCloseable {
    enum State { OFFERED, UNSUPPORTED, WORK, DEFERRED, MEMORY, PREPARED, UNSERVED, ACTIVE, PAUSED, ENDED }
    record Cost(long setup, long visit, long check, long bytes, long quote) {
        long first() { return setup + visit; }
        boolean fits(long remaining) { return first() + check <= remaining; }
    }
    record Report(State state, Cost cost, long setupWork, long serviceWork, long progress,
                  long remaining, long retryBytes, long reclaimableBytes) {}

    private State state = State.OFFERED;
    private Cost cost;
    private CountPackingStructure structure;
    private long preparationTicks, retryBytes;

    // Price the first irreversible scan using only existing shape information.
    // Sorting is an estimate. Dense rows and large integers still pay individually.
    static Cost cold(CountModelViews.View view) {
        long n = view.lower().length, r = view.rows().size(), e = view.shape().terms();
        int f = view.shape().unfixed(), m = (int) Math.min(32, Math.max(1, r - 1));
        long rankScans = (long) f * (m * (1L + log2(m)) + (1L + 2L * m) * log2(f));
        long setup = n + e + (rankScans + 3) / 4 + (long) f * (m + 1);
        long bytes = 1024 + 40 * n + 8 * r + 4096 + 96 * n;
        return new Cost(setup, table(f, m) + pivot(f, m), n + e, bytes, quote(f, m, e));
    }

    static Cost warm(CountPackingStructure s) {
        int n = s.columns.length, m = s.matrix.length;
        long bytes = s.span == null ?
                8192L + 128L * s.lower.length + 64L * (m + 3) * (n + m + 2) :
                4096L + 80L * n + 64L * m + 8L * m * (n + m);
        return new Cost(table(n, m), pivot(n, m), s.lower.length + s.entries, bytes, quote(n, m, s.entries));
    }

    // One flip per free variable and one basis exchange per capacity,
    // followed by sorting and exact verification of the price explanation.
    // This predicts yield, not a lower bound or a correctness precondition.
    static long quote(int f, int m, long terms) {
        long scan = (f + m + 3L) / 4;
        return table(f, m) + (long) f * (scan + m) + m * pivot(f, m)
                + (long) f * log2(f) / 4 + terms;
    }

    private static int log2(int n) { return 32 - Integer.numberOfLeadingZeros(Math.max(1, n) - 1); }
    static long table(int n, int m) { return (long) m * (n + m) / 4 + n + m; }
    static long pivot(int n, int m) { return (m + 2L) * ((n + m + 3L) / 4) + m; }

    boolean reserve(PlanningBudget budget, long bytes, long held) {
        if (budget.tryReserve(bytes)) return true;
        state = State.MEMORY;
        retryBytes = held + bytes; // temporary setup bytes are returned on unwind
        return false;
    }

    boolean ready(Cost next, long remaining, long grant, boolean competing) {
        cost = next;
        retryBytes = 0;
        if (!next.fits(remaining) || next.first() > grant) {
            state = State.WORK;
            return false;
        }
        // A competing arm needs a realistic chance to finish pricing before
        // displacing a paid exact frontier. A direct probe can try one pivot.
        if (competing && next.quote() > grant) {
            state = State.DEFERRED;
            return false;
        }
        state = structure == null ? State.OFFERED : State.PREPARED;
        return true;
    }

    CountPackingStructure resolve(CountModelViews.View view, CountModelViews.Domains domains, PlanningBudget budget) {
        if (structure != null) return structure;
        if (state == State.UNSUPPORTED || state == State.WORK || budget.availableBytes() < retryBytes) return null;
        if (!CountPackingStructure.supports(view)) {
            state = State.UNSUPPORTED;
            return null;
        }
        if (!ready(cold(view), budget.remainingWork(), Long.MAX_VALUE, false)) return null;
        long before = budget.threadSearchTicks();
        try {
            structure = CountPackingStructure.compile(view, domains, budget, this);
            if (structure != null) {
                state = State.PREPARED;
                budget.note("count_packing_analysis", "view=" + view.name() + "; variables=" + view.lower().length +
                        "; free=" + structure.columns.length + "; rows=" + view.rows().size() + "->" + structure.matrix.length + "; scope=declared_view");
            }
            else if (state == State.OFFERED) state = State.UNSUPPORTED;
            return structure;
        } finally { preparationTicks += budget.threadSearchTicks() - before; }
    }

    CountPackingCore start(PlanningBudget budget, long quantum) {
        if (structure == null || budget.availableBytes() < retryBytes) return null;
        return CountPackingCore.create(structure, budget, quantum, false, this);
    }

    long retryBytes() { return retryBytes; }

    Report report(CountPackingCore core) {
        return core == null ? new Report(state, cost, PlanningBudget.units(preparationTicks), 0, 0, 0, retryBytes, 0)
                : new Report(core.state(), cost, PlanningBudget.units(preparationTicks),
                        core.work(), core.progress(), core.remainingAllowance(), 0, core.unservedBytes());
    }

    @Override public void close() {
        if (structure != null) structure.close();
        structure = null;
    }
}
