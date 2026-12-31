// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;

/**
 * Generate purchasable-key domains for the shared physical count search.
 * An open key is a pricing variable, not free inventory in the resulting word.
 * Failure in any projected domain carries no negative evidence.
 */
final class CountOpenings<K> implements AutoCloseable {
    private final RefillProducerOrder<K> order;
    private final PlanningBudget budget;
    private final Set<K> external;
    private final Set<K> raw = new LinkedHashSet<>();
    private final Map<Integer, List<K>> components = new LinkedHashMap<>();
    private final List<K> cyclic = new ArrayList<>();
    private final Iterator<K> gaps;
    private Iterator<RefillProducerOrder<K>.Node> materials;
    private Iterator<List<K>> groups;
    private Iterator<K> add;
    private Set<K> open;
    private int alternatives, at;
    private K key;
    private long memory, transientBytes;
    private boolean produced, available;

    CountOpenings(RefillProducerOrder<K> order, GraphPlan<K> paid, Set<K> external, PlanningBudget budget) {
        this.order = order;
        this.external = external;
        this.budget = budget;
        gaps = paid.missingExact().keySet().iterator();
    }

    boolean allInCycles(GraphPlan<K> paid) {
        return !cyclic.isEmpty() && cyclic.size() == paid.missingExact().size();
    }

    boolean hasCycles() { return !cyclic.isEmpty(); }

    // The order contains the transitive support of the request. Its nodes
    // already classify raw materials, exclusions and positive-gain producers.
    boolean index() {
        do {
            budget.check();
            if (gaps.hasNext()) {
                K k = gaps.next();
                if (!order.produces(k)) continue;
                produced = true;
                var node = order.get(k);
                if (node.cycle) {
                    reserve(128);
                    cyclic.add(k);
                    var list = components.computeIfAbsent(node.componentId, c -> new ArrayList<>());
                    list.add(k);
                    alternatives = Math.max(alternatives, list.size());
                }
            } else if (!produced) return true;
            else if (materials == null) materials = order.materials();
            else if (materials.hasNext()) {
                var n = materials.next();
                if (n.sources.isEmpty() && !external.contains(n.key)) {
                    reserve(96);
                    raw.add(n.key);
                }
            } else return true;
        } while (budget.continueTurn());
        return false;
    }

    boolean produced() { return produced; }
    boolean ready() { return available; }
    K coordinate() { return key; }
    Set<K> domain() { return open; }

    // One coordinate can be repaired against the actual other gaps. Across
    // components, rotate the open boundary instead of multiplying choices.
    boolean next(GraphPlan<K> paid) {
        do {
            budget.check();
            if (open == null) {
                if (at > cyclic.size() + alternatives || !produced) return true;
                if (paid.missingExact().size() <= 1) at = Math.max(at, cyclic.size());
                key = at < cyclic.size() ? cyclic.get(at) : null;
                if (key != null && !paid.missingExact().containsKey(key)) { at++; continue; }
                if (at == cyclic.size()) {
                    open = raw;
                    if (raw.isEmpty()) { release(); continue; }
                    available = true;
                    return true;
                }
                long bytes = 128L + 96L * raw.size();
                budget.reserve(bytes);
                transientBytes = bytes;
                open = new LinkedHashSet<>();
                add = raw.iterator();
                if (key == null) groups = components.values().iterator();
            } else if (add != null && add.hasNext()) {
                K value = add.next();
                if (!value.equals(key) && !value.equals(paid.target()) && !open.contains(value)) {
                    if (open.size() >= raw.size()) { budget.reserve(96); transientBytes += 96; }
                    open.add(value);
                }
            } else if (key != null && groups == null) {
                add = paid.missingExact().keySet().iterator();
                groups = Collections.emptyIterator();
            } else if (groups != null && groups.hasNext()) {
                var group = groups.next();
                budget.reserve(96);
                transientBytes += 96;
                open.add(group.get((at - cyclic.size() - 1) % group.size()));
            } else if (open.isEmpty()) release();
            else {
                available = true;
                return true;
            }
        } while (budget.continueTurn());
        return false;
    }

    void release() {
        budget.release(transientBytes);
        transientBytes = 0;
        open = null; groups = null; add = null; key = null;
        available = false;
        at++;
    }

    private void reserve(long bytes) { budget.reserve(bytes); memory += bytes; }

    @Override public void close() {
        budget.release(memory + transientBytes);
        memory = transientBytes = 0;
    }
}
