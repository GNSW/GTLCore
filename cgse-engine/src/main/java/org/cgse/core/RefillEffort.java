// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

/**
 * Priority for further work on a checked bill. This is a search preference
 * only. It may retire an optional retry, never a receipt, verification,
 * original-stock search or proof obligation.
 */
enum RefillEffort {
    OPEN, IMPROVE, EXCHANGE;

    static RefillEffort assess(boolean stockClosed, boolean explore, GraphPlan<?> incumbent, GraphPlan<?> base) {
        if (!stockClosed || explore || !PlanRetention.preview(incumbent)) return OPEN;
        // Reprice the current solution. Keep direct carrier trades for
        // displaced plans and unit bills without relaunching full recovery.
        // A unit in one material says nothing about value in another unit.
        if (base != null && (PlanRetention.unitBill(base) || !PlanRetention.sameWitness(base, incumbent)))
            return EXCHANGE;
        return IMPROVE;
    }

    boolean stop(BalanceTrial<?> balance) {
        return this != OPEN && !balance.checking() && balance.needsExchange();
    }
}
