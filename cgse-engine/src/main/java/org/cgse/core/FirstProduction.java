// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A one-sided first-firing test. The forward relaxation can turn the
 * output of a single funded batch into unlimited credit. Follow a deficient
 * chain requiring repeated supply or a startup input supplied only by
 * recipes consuming or producing the target. Ask the independent reverse check
 * whether even ONE target-producing batch can start. Never bound later
 * production, which may use the target as a new resource.
 */
final class FirstProduction<K> implements AutoCloseable {
    private static final long BYTES = 320;
    private final GraphCompiler<K> compiler;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final PlanningBudget budget;
    private final K target;
    private GraphRecipe<K> row, anchor;
    private Iterator<GraphRecipe<K>> roots;
    private Iterator<Map.Entry<K, Long>> inputs, starter;
    private K immediate, upstream;
    private Iterator<GraphRecipe<K>> suppliers;
    private boolean feedsBack;
    private long batches = 1;
    private Replay<K> replay;
    private StartupPotential<K> potential;
    private K shared;
    private long requiredFirst;
    private boolean checking, closed;

    static <K> FirstProduction<K> begin(GraphCompiler<K> compiler, K target, Map<K, Long> stock,
                                        Set<K> external, Set<String> excluded, PlanningBudget budget) {
        if (compiler.mode() != GraphMode.FULL || !excluded.isEmpty() ||
                compiler.catalog() != compiler.verificationCatalog() ||
                stock.getOrDefault(target, 0L) != 0 || external.contains(target)) return null;
        var roots = compiler.producers(target);
        if (roots.isEmpty() || !budget.tryReserveSpare(BYTES)) return null;
        try {
            return new FirstProduction<>(compiler, target, stock, external, budget, roots.iterator());
        } catch (RuntimeException | Error fault) {
            budget.release(BYTES);
            throw fault;
        }
    }

    private FirstProduction(GraphCompiler<K> compiler, K target, Map<K, Long> stock, Set<K> external,
                            PlanningBudget budget, Iterator<GraphRecipe<K>> roots) {
        this.compiler = compiler;
        this.target = target;
        this.stock = stock;
        this.external = external;
        this.budget = budget;
        this.roots = roots;
    }

    boolean step() {
        if (closed) throw new IllegalStateException("Closed first-production bound");
        if (potential != null) return potential.step();
        if (checking) return replay.step();
        for (int i = 0; i < 32; i++) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            if (roots != null) {
                if (roots.hasNext()) {
                    var candidate = roots.next();
                    if (candidate.inputs().containsKey(target)) continue;
                    if (row != null) return true;
                    row = candidate;
                    continue;
                }
                roots = null;
                if (row == null) return true;
                anchor = row;
                inputs = row.inputs().entrySet().iterator();
            }
            if (suppliers != null) {
                // The producer index contains partial returns as well as
                // net sources. A return alone cannot start a missing lot.
                if (suppliers.hasNext()) {
                    var source = suppliers.next();
                    if (source.outputs().getOrDefault(upstream, 0L) <= source.inputs().getOrDefault(upstream, 0L))
                        continue;
                    if (outsidePrefix(source)) feedsBack = true;
                    else suppliers = null;
                    continue;
                }
                suppliers = null;
                if (!feedsBack) continue;
                replay = new Replay<>(compiler.catalog(), target, stock, external, budget);
                if (!replay.append(target) || !replay.append(immediate) || !replay.append(upstream)) return true;
                checking = true;
                return false;
            }
            if (starter != null) {
                if (!starter.hasNext()) { starter = null; continue; }
                var port = starter.next();
                K key = port.getKey();
                if (external.contains(key) || stock.getOrDefault(key, 0L) >= port.getValue()) continue;
                upstream = key;
                suppliers = compiler.producers(key).iterator();
                feedsBack = false;
                continue;
            }
            if (!inputs.hasNext()) {
                // Keep the unique-chain test first. A shared source may
                // hide a tight opening even when each path alone seems
                // productive. Its certificate is independent of the chain.
                if (shared == null || replay != null) return true;
                potential = StartupPotential.begin(compiler, target, stock, external, shared, requiredFirst, budget);
                return potential == null;
            }
            var port = inputs.next();
            K key = port.getKey();
            long first = port.getValue(), debit = first - row.outputs().getOrDefault(key, 0L);
            if (external.contains(key) || debit <= 0 || (batches - 1) > (Long.MAX_VALUE - first) / debit) continue;
            long required = first + (batches - 1) * debit;
            long shortage = required - stock.getOrDefault(key, 0L);
            if (shortage <= 0) continue;
            var options = compiler.producers(key);
            // Debit is strictly positive. A partial return from this consumer
            // cannot supply its own opening lot or fund an extra firing.
            GraphRecipe<K> source;
            if (options.size() == 1) source = options.get(0);
            else if (options.size() == 2 && options.get(0) == row) source = options.get(1);
            else if (options.size() == 2 && options.get(1) == row) source = options.get(0);
            else {
                if (replay == null && options.size() > 1 && shared == null) {
                    shared = key;
                    requiredFirst = first;
                }
                continue;
            }
            if (outsidePrefix(source)) {
                if (replay == null) continue;
                if (!replay.append(key)) return true;
                checking = true;
                return false;
            }
            long gain = source.outputs().getOrDefault(key, 0L) - source.inputs().getOrDefault(key, 0L);
            if (gain <= 0) continue;
            // One lot is sufficient, but it can require an intermediate
            // which itself cannot be supplied before the first target.
            if (replay == null && shortage <= gain) {
                immediate = key;
                starter = source.inputs().entrySet().iterator();
                continue;
            }
            if (replay == null) {
                replay = new Replay<>(compiler.catalog(), target, stock, external, budget);
                if (!replay.append(target)) return true;
            }
            if (!replay.append(key)) return true;
            batches = 1 + (shortage - 1) / gain;
            row = source;
            inputs = row.inputs().entrySet().iterator();
        }
        return false;
    }

    private boolean outsidePrefix(GraphRecipe<K> source) {
        return source.inputs().containsKey(target) || source.executionOutputs().containsKey(target);
    }

    GraphRecipe<K> anchor() { return anchor; }

    boolean blocked() {
        return potential != null ? potential.blocked() : checking && replay.rejectedOriginal();
    }

    public void close() {
        if (closed) return;
        closed = true;
        if (potential != null) potential.close();
        if (replay != null) replay.close();
        budget.release(BYTES);
    }

    /**
     * Accepts only a proposed chain of keys, never supplier IDs, batch counts
     * or completeness flags. Rebuild every positive source from the physical
     * catalog. An absent terminal source and unique sources along the chain
     * suffice to propagate an upper bound back to the first target batch.
     */
    static final class Replay<K> implements AutoCloseable {
        private static final class Link<K> {
            final K key;
            final Link<K> parent;
            GraphRecipe<K> source;
            Link(K key, Link<K> parent) { this.key = key; this.parent = parent; }
        }

        private final Iterator<GraphRecipe<K>> rows;
        private final Map<K, Long> stock;
        private final Set<K> external;
        private final K target;
        private final PlanningBudget budget;
        private final Map<K, Link<K>> keys = new HashMap<>();
        private Link<K> tip;
        private GraphRecipe<K> row;
        private Iterator<K> outputs;
        private long memory, cap;
        private boolean started, invalid, backward, blocked, done;

        Replay(List<GraphRecipe<K>> catalog, K target, Map<K, Long> stock, Set<K> external, PlanningBudget budget) {
            rows = catalog.iterator();
            this.target = target;
            this.stock = stock;
            this.external = external;
            this.budget = budget;
        }

        boolean append(K key) {
            if (started) throw new IllegalStateException("Closed activation path");
            long bytes = tip == null ? 768 : 160;
            if (invalid || external.contains(key) || keys.containsKey(key) ||
                    (tip == null && (!target.equals(key) || stock.getOrDefault(key, 0L) != 0)) ||
                    !budget.tryReserveSpare(bytes)) {
                invalid = true;
                return false;
            }
            memory += bytes;
            tip = new Link<>(key, tip);
            keys.put(key, tip);
            return true;
        }

        boolean step() {
            if (done) return true;
            started = true;
            if (invalid || tip == null || keys.size() < 2) return done = true;
            try {
                return done = advance();
            } catch (RuntimeException | Error fault) {
                invalid = true;
                throw fault;
            }
        }

        private boolean advance() {
            for (int i = 0; i < 32; i++) {
                budget.operation(PlanningBudget.Operation.SCAN, 1);
                if (backward) {
                    if (tip.parent == null) {
                        blocked = cap == 0;
                        return true;
                    }
                    var source = tip.parent.source;
                    if (source == null || cap == Long.MAX_VALUE) return true;
                    long first = source.inputs().getOrDefault(tip.key, 0L);
                    long debit = first - source.outputs().getOrDefault(tip.key, 0L);
                    if (debit <= 0 || source.configurationInputs().containsKey(tip.key)) return true;
                    // The j-th firing must afford first + (j - 1) * debit.
                    // All other spending is optimistically ignored.
                    long bound = cap < first ? 0 : 1 + (cap - first) / debit;
                    tip = tip.parent;
                    long opening = stock.getOrDefault(tip.key, 0L);
                    long gain = source.outputs().get(tip.key) - source.inputs().getOrDefault(tip.key, 0L);
                    if (bound > (Long.MAX_VALUE - opening) / gain) return true;
                    cap = opening + bound * gain;
                } else if (outputs != null && outputs.hasNext()) {
                    K key = outputs.next();
                    var link = keys.get(key);
                    if (link == null) continue;
                    // Still check every physical target source for uniqueness. Its co-products
                    // arrive after the inputs of the first target batch have been withdrawn.
                    if (!target.equals(key) && row.executionOutputs().containsKey(target)) continue;
                    if (row.configurationInputs().containsKey(key)) return true;
                    if (row.outputs().get(key) <= row.inputs().getOrDefault(key, 0L)) continue;
                    if (link.source != null || link == tip) return true;
                    link.source = row;
                } else if (rows.hasNext()) {
                    row = rows.next();
                    // A prefix cannot use a resource it has yet to produce.
                    if (row.configurationInputs().containsKey(target)) return true;
                    outputs = row.inputs().containsKey(target) ? null : row.outputs().keySet().iterator();
                } else {
                    cap = stock.getOrDefault(tip.key, 0L);
                    backward = true;
                }
            }
            return false;
        }

        boolean rejectedOriginal() { return blocked; }
        public void close() { started = done = true; budget.release(memory); memory = 0; }
    }
}
