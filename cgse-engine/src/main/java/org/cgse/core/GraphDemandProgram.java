// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Immutable ordinary-region instructions. Counts, remainders and stock remain request-local. */
final class GraphDemandProgram<K> {
    /** Inputs precede outputs. Arrays and lists are private to the builder until publication. */
    record Ports<K>(List<K> keys, BigInteger[] amounts, int inputs) {}

    static final long MAX_BYTES = 4L << 20;
    final List<GraphCompiler.Region<K>> topology;
    final long weight, bytes;
    private final List<Ports<K>> regions;

    private GraphDemandProgram(Preparation<K> prepared) {
        topology = prepared.topology;
        regions = prepared.ports;
        weight = prepared.weight;
        bytes = prepared.bytes;
    }

    Ports<K> region(int id) { return regions.get(id); }

    /**
     * A compiler leases the cursor to one request at a time. Only immutable recipe
     * data crosses orders. A quota refusal keeps the next unread port, including
     * inside a single large region. No request budget, stock or demand is stored.
     */
    static final class Preparation<K> {
        private final List<GraphCompiler.Region<K>> topology;
        private final List<Ports<K>> ports;
        private Iterator<Map.Entry<K, Long>> cursor;
        private Ports<K> active;
        private boolean outputs;
        private int ordinary;
        long weight, bytes;
        boolean unsupported;

        Preparation(List<GraphCompiler.Region<K>> topology) {
            this.topology = topology;
            ports = new ArrayList<>(topology.size());
            weight = topology.size();
            bytes = 256L + 32L * weight;
        }

        GraphDemandProgram<K> resume(PlanningBudget budget) {
            while (ports.size() < topology.size()) {
                var region = topology.get(ports.size());
                if (active == null) {
                    if (!budget.tryCacheScan(1)) return null;
                    if (region.cyclic() || region.recipes().size() != 1 || region.recipes().get(0).hasInputReturns()) {
                        ports.add(null);
                        continue;
                    }
                    var recipe = region.recipes().get(0);
                    int inputs = recipe.inputs().size(), produced = recipe.outputs().size();
                    long entries = inputs + (long) produced;
                    long needed = 128L + 192L * entries;
                    if (needed > MAX_BYTES - bytes || weight + entries > 32768) {
                        unsupported = true;
                        return null;
                    }
                    bytes += needed;
                    weight += entries;
                    active = new Ports<>(new ArrayList<>((int) entries), new BigInteger[(int) entries], inputs);
                    cursor = recipe.inputs().entrySet().iterator();
                    outputs = false;
                }
                var keys = active.keys();
                var amounts = active.amounts();
                while (cursor.hasNext()) {
                    // Charge the key and the exact amount before advancing the cursor.
                    if (!budget.tryCacheScan(2)) return null;
                    var entry = cursor.next();
                    // Reserve the full per-recipe workspace before starting it.
                    // A canonical unit needs neither an integer nor its magnitude
                    // retained against the cache after that port is written.
                    if (entry.getValue() == 1L) {
                        amounts[keys.size()] = BigInteger.ONE;
                        bytes -= 64L;
                    } else amounts[keys.size()] = BigInteger.valueOf(entry.getValue());
                    keys.add(entry.getKey());
                }
                if (!outputs) {
                    outputs = true;
                    cursor = region.recipes().get(0).outputs().entrySet().iterator();
                } else {
                    ordinary++;
                    ports.add(active);
                    active = null;
                    cursor = null;
                }
            }
            budget.checkpoint();
            unsupported = ordinary == 0;
            return unsupported ? null : new GraphDemandProgram<>(this);
        }
    }
}
