// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

/** Local allowance for one resumable scan. A yield neither consumes
 * this allowance nor resets it. Nested scans charge every active parent. */
abstract class RefillWordScan implements AutoCloseable {
    final PlanningBudget budget;
    private final long allowance;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();

    RefillWordScan(PlanningBudget budget, long allowance) {
        this.budget = budget;
        this.allowance = allowance;
    }

    final long remaining() { return Math.max(0, allowance - service.work()); }

    final boolean step() {
        budget.checkpoint();
        try (var visit = service.enter(budget)) {
            return scan();
        }
    }

    abstract boolean scan();
    @Override public abstract void close();
}
