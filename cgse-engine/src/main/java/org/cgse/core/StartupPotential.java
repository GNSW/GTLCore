// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Several sources of a missing ingredient may all draw from the same
 * opening stock. Give the ingredient unit value and propagate a price
 * through each conversion. This pass is a proposal only. It can miss
 * prices (e.g. a shared input valued too late or a fractional rate).
 */
final class StartupPotential<K> implements AutoCloseable {
    private static final long BYTES = 1280;
    private final GraphCompiler<K> compiler;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final K target;
    private final long need;
    private final PlanningBudget budget;
    private final Map<K, Long> price = new HashMap<>();
    private final ArrayDeque<K> queue = new ArrayDeque<>();
    private K product, payer;
    private long credit, best, cost, memory = BYTES;
    private Iterator<GraphRecipe<K>> sources;
    private GraphRecipe<K> row;
    private Iterator<Map.Entry<K, Long>> inputs;
    private Replay<K> replay;
    private boolean done;

    static <K> StartupPotential<K> begin(GraphCompiler<K> compiler, K target, Map<K, Long> stock,
                                         Set<K> external, K key, long need, PlanningBudget budget) {
        if (!budget.tryReserveSpare(BYTES)) return null;
        try {
            return new StartupPotential<>(compiler, target, stock, external, key, need, budget);
        } catch (RuntimeException | Error fault) {
            budget.release(BYTES);
            throw fault;
        }
    }

    private StartupPotential(GraphCompiler<K> compiler, K target, Map<K, Long> stock, Set<K> external,
                             K key, long need, PlanningBudget budget) {
        this.compiler = compiler;
        this.target = target;
        this.stock = stock;
        this.external = external;
        this.need = need;
        this.budget = budget;
        price.put(key, 1L);
        queue.add(key);
    }

    boolean step() {
        if (done) return true;
        try {
            return done = advance();
        } catch (RuntimeException | Error fault) {
            done = true;
            throw fault;
        }
    }

    private boolean advance() {
        if (replay != null) return replay.step();
        for (int i = 0; i < 32; i++) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            if (inputs != null) {
                if (inputs.hasNext()) {
                    var entry = inputs.next();
                    K key = entry.getKey();
                    if (external.contains(key)) continue;
                    long debit = entry.getValue() - row.configurationInputs().getOrDefault(key, 0L)
                            - row.executionOutputs().getOrDefault(key, 0L);
                    if (debit <= 0) continue;
                    long rate = 1 + (credit - 1) / debit;
                    long opening = stock.getOrDefault(key, 0L);
                    if (opening > (need - 1) / rate) continue;
                    long value = rate * opening;
                    if (payer == null || value < cost || (value == cost && rate < best)) {
                        payer = key;
                        best = rate;
                        cost = value;
                    }
                    continue;
                }
                inputs = null;
                if (payer == null) return true;
                Long prior = price.get(payer);
                if (prior == null) {
                    if (!budget.tryReserveSpare(192)) return true;
                    memory += 192;
                    queue.add(payer);
                }
                if (prior == null || best > prior) price.put(payer, best);
            } else if (sources != null && sources.hasNext()) {
                row = sources.next();
                if (row.inputs().containsKey(target)) continue;
                long gain = row.executionOutputs().getOrDefault(product, 0L) - (row.inputs().getOrDefault(product, 0L)
                        - row.configurationInputs().getOrDefault(product, 0L));
                if (gain <= 0) continue;
                long rate = price.get(product);
                if (gain > Long.MAX_VALUE / rate) return true;
                credit = rate * gain;
                payer = null;
                inputs = row.inputs().entrySet().iterator();
            } else if (!queue.isEmpty()) {
                product = queue.remove();
                sources = compiler.producers(product).iterator();
            } else {
                replay = new Replay<>(compiler.catalog(), target, stock, external, price, budget);
                return false;
            }
        }
        return false;
    }

    boolean blocked() { return replay != null && replay.rejectedOriginal(); }

    public void close() {
        done = true;
        budget.release(memory);
        memory = 0;
    }

    /**
     * No producer index, chosen route, threshold or shortage is trusted.
     * Before the first target batch the total nonnegative value can never
     * exceed the initial value. Every first target batch must spend more.
     * Ignore all fixed debits (paid only once per push), charge all physical
     * outputs, and reject the cut on overflow or any uncovered production.
     */
    static final class Replay<K> {
        private final Iterator<GraphRecipe<K>> rows;
        private final Map<K, Long> stock, price;
        private final Set<K> external;
        private final K target;
        private final PlanningBudget budget;
        private Iterator<Map.Entry<K, Long>> prices, debits, credits;
        private GraphRecipe<K> row;
        private long opening, required, produced;
        private boolean first, done, blocked;

        Replay(List<GraphRecipe<K>> catalog, K target, Map<K, Long> stock, Set<K> external,
               Map<K, Long> price, PlanningBudget budget) {
            rows = catalog.iterator();
            this.target = target;
            this.stock = stock;
            this.external = external;
            this.price = price;
            this.budget = budget;
            prices = price.entrySet().iterator();
            done = external.contains(target) || stock.getOrDefault(target, 0L) != 0 || price.isEmpty();
        }

        boolean step() {
            if (done) return true;
            // An interrupted scan cannot be resumed as if it were complete.
            done = true;
            for (int i = 0; i < 32; i++) {
                budget.operation(PlanningBudget.Operation.SCAN, 1);
                if (prices.hasNext()) {
                    var item = prices.next();
                    long rate = item.getValue();
                    if (rate <= 0 || external.contains(item.getKey()) || target.equals(item.getKey())) return true;
                    long count = stock.getOrDefault(item.getKey(), 0L);
                    // A saturated stock entry may represent a much wider exact quantity.
                    if (count == Long.MAX_VALUE || count > (Long.MAX_VALUE - opening) / rate) return true;
                    opening += count * rate;
                } else if (credits != null && credits.hasNext()) {
                    var entry = credits.next();
                    long rate = price.getOrDefault(entry.getKey(), 0L);
                    if (rate > (Long.MAX_VALUE - produced) / entry.getValue()) return true;
                    produced += rate * entry.getValue();
                } else if (row != null) {
                    if (first || produced > 0) {
                        if (debits == null) debits = row.inputs().entrySet().iterator();
                        if (debits.hasNext()) {
                            var entry = debits.next();
                            K key = entry.getKey();
                            long count = entry.getValue() - row.configurationInputs().getOrDefault(key, 0L);
                            long rate = price.getOrDefault(key, 0L);
                            if (rate > 0 && count > (Long.MAX_VALUE - required) / rate) return true;
                            required += count * rate;
                            continue;
                        }
                        if (first ? required <= opening : required < produced) return true;
                    }
                    row = null;
                } else if (rows.hasNext()) {
                    var next = rows.next();
                    if (next.configurationInputs().containsKey(target)) return true;
                    if (next.inputs().containsKey(target)) continue;
                    row = next;
                    first = row.executionOutputs().containsKey(target);
                    credits = first ? null : row.executionOutputs().entrySet().iterator();
                    debits = null;
                    required = produced = 0;
                } else {
                    blocked = true;
                    return true;
                }
            }
            done = false;
            return false;
        }

        boolean rejectedOriginal() { return blocked; }
    }
}
