// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

/**
 * A resumable proposal. A changed program is not a receipt. Its owner
 * assembles, pays for and checks it under the original order separately.
 */
abstract class PlanTransform implements AutoCloseable {
    final PlanStep original;
    final PlanningBudget budget;
    private long memory, retained;
    private PlanStep result;

    PlanTransform(PlanStep original, PlanningBudget budget) {
        this.original = original;
        this.budget = budget;
    }

    final boolean step() {
        if (result != null) return true;
        var previous = budget.failureDetail();
        try {
            budget.checkpoint();
            do {
                result = advance();
                if (result != null) return true;
            } while (budget.continueTurn());
            return false;
        } catch (PlanningBudget.Exhausted stop) {
            if (stop.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw stop;
            budget.failureDetail(previous);
            result = original;
            return true;
        }
    }

    abstract PlanStep advance();

    private void spare(long bytes) {
        if (!budget.tryReserveSpare(bytes))
            throw new PlanningBudget.Exhausted(PlanningBudget.Limit.MEMORY_LIMIT);
    }

    final PlanStep result() {
        if (result == null) throw new IllegalStateException("Pending program");
        return result;
    }

    final void reserve(long bytes) {
        spare(bytes);
        memory += bytes;
    }

    final void release(long bytes) {
        budget.release(bytes);
        memory -= bytes;
    }

    final void output(long bytes) {
        spare(bytes);
        retained += bytes;
    }

    final long takeCharge() {
        long bytes = retained;
        retained = 0;
        return bytes;
    }

    @Override public void close() {
        budget.release(memory + retained);
        memory = retained = 0;
    }

    abstract static class Nodes extends PlanTransform implements PlanRewrite.Cursor.Rule {
        private PlanRewrite.Cursor cursor;

        Nodes(PlanStep original, PlanningBudget budget) { super(original, budget); }

        @Override PlanStep advance() {
            if (cursor == null) cursor = new PlanRewrite.Cursor(original, budget, this);
            if (!cursor.step()) return null;
            return cursor.take(this::adopt);
        }

        @Override public void close() {
            if (cursor != null) cursor.close();
            super.close();
        }
    }

    final void adopt(long bytes) { retained += bytes; }
}
