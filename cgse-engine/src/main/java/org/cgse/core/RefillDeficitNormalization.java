// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Imports a verified refill frontier into its caller's finite-stock convention. */
final class RefillDeficitNormalization<K> implements AutoCloseable {
    private final GraphPlan<K> original;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final boolean ignoreTargetStock;
    private final PlanningBudget budget;
    private final List<GraphPlan<K>> alternatives = new ArrayList<>();
    private GraphPlan<K> current, main, result, checking, prefix;
    private RefillWitnessCheck<K> replay;
    private Iterator<Map.Entry<K, BigInteger>> entries;
    private Map.Entry<K, BigInteger> pending;
    private Map<K, BigInteger> missing;
    private Map<K, GraphPlan.MissingSource> sources;
    private int option = -1;
    private long memory;

    RefillDeficitNormalization(GraphPlan<K> plan, Map<K, Long> stock, Set<K> external,
            boolean ignoreTargetStock, PlanningBudget budget) {
        original = current = plan; this.stock = stock; this.external = external;
        this.ignoreTargetStock = ignoreTargetStock; this.budget = budget;
    }

    RefillDeficitNormalization<K> recheckOptions(RefillWitnessCheck<K> scope) {
        replay = scope;
        return this;
    }

    boolean step() {
        if (result != null) return true;
        if (checking != null) {
            if (!replay.reprice(checking)) return false;
            if (replay.accepted()) {
                if (replay.netProduction(checking)) checking.markNetProductionVerified();
                if (checking.feasible() && !main.feasible()) result = checking;
                else alternatives.add(checking);
            }
            replay.reset();
            checking = null;
            return result != null || advanceOption();
        }
        budget.check();
        if (option == original.alternatives().size()) return finishArchive();
        if (entries == null) {
            reserve(640);
            missing = new LinkedHashMap<>();
            sources = new LinkedHashMap<>();
            entries = current.initialExact().entrySet().iterator();
        }
        if (pending == null && entries.hasNext()) pending = entries.next();
        if (pending != null) {
            // A denied reservation may be retried. Do not skip a physical
            // deficit or advance the cursor before committing this key.
            var entry = pending; K key = entry.getKey();
            if (!external.contains(key)) {
                BigInteger available = ignoreTargetStock && current.target().equals(key) ? BigInteger.ZERO :
                        PlanningInventory.exactAmount(stock, key);
                budget.operation(PlanningBudget.Operation.INTEGER, Math.max(entry.getValue().bitLength(), available.bitLength()));
                BigInteger gap = entry.getValue().subtract(available);
                if (gap.signum() > 0) {
                    reserve(192L + (gap.bitLength() + 7L) / 8); missing.put(key, gap);
                    var boundary = current.missingBoundary(key);
                    if (boundary != null) sources.put(key, boundary.source());
                }
            }
            pending = null;
            if (entries.hasNext()) return false;
        }
        var status = missing.isEmpty() ? GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL :
                current.feasible() ? GraphPlan.Result.MISSING_INPUT : current.result();
        var normalized = GraphPlan.ownedRefill(current, current.steps(), current.recipes(),
                current.initialExact(), missing, status, budget.nodes())
                .withMissingSources(GraphPlan.MissingSource.UNASSESSED, sources).withRefillCycles(current.refillCycles());
        if (option < 0) main = normalized;
        else if (replay != null) {
            // The incoming archive does not confer the owner's bindings or
            // obligations on any of its members, even when both bills are paid.
            if (!original.target().equals(normalized.target()) || original.amount() != normalized.amount()
                    || original.preserveSeeds() != normalized.preserveSeeds()) return advanceOption();
            reserve(32);
            checking = normalized;
            return false;
        } else { reserve(32); alternatives.add(normalized); }
        return advanceOption();
    }

    private boolean advanceOption() {
        if (++option < original.alternatives().size()) {
            current = original.alternatives().get(option); entries = null; missing = null; sources = null;
            return false;
        }
        return finishArchive();
    }

    private boolean finishArchive() {
        if (alternatives.isEmpty()) result = main;
        else {
            reserve(64L + 16L * alternatives.size());
            result = main.withAlternatives(alternatives);
        }
        return true;
    }

    // main is assigned only after the entire primary ledger was scanned.
    // An interrupted archive must never expose its partly imported entries.
    GraphPlan<K> result() {
        if (result != null || alternatives.isEmpty()) return result == null ? main : result;
        // Each accepted entry has already paid its reference. Snapshot
        // only on demand, including after a refused final copy.
        if (prefix == null || prefix.alternatives().size() != alternatives.size())
            prefix = main.withAlternatives(alternatives);
        return prefix;
    }
    long takeResultCharge() { long bytes = memory; memory = 0; return bytes; }
    private void reserve(long bytes) { budget.reserve(bytes); memory += bytes; }
    public void close() {
        if (replay != null) { replay.reset(); replay = null; checking = null; }
        budget.release(memory); memory = 0;
    }
}
