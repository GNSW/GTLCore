// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Recover one physical order of a fixed count vector. Only the selected
 * components are regrouped. Adjacent suppliers and downstream packaging
 * retain their own lot sizes. This pass does not price, accept or prune.
 */
final class CountPeriodOrder<K> implements AutoCloseable {
    private static final long BLOCK_BYTES = 256L;
    private final RefillProducerOrder<K> order;
    private final PlanStep program;
    private final Map<String, GraphRecipe<K>> bindings;
    private final K target;
    private final Map<K, Long> stock;
    private final PlanningBudget budget;
    private final Iterator<K> gaps;
    private final Map<Integer, Block> blocks = new LinkedHashMap<>();
    private final List<PlanStep> word = new ArrayList<>();
    private long bytes;
    private PlanCountComputation counting;
    private Map<String, BigInteger> counts;
    private Iterator<Map.Entry<String, BigInteger>> runs;
    private Iterator<Map.Entry<K, Long>> outputs;
    private GraphRecipe<K> current;
    private Block member;
    private boolean exports, stocked;
    private Iterator<Block> packing;
    private PlanStep result;

    CountPeriodOrder(RefillProducerOrder<K> order, PlanStep program, Map<String, GraphRecipe<K>> bindings,
                     Map<String, BigInteger> counts, K target, Map<K, Long> stock, Set<K> affected, PlanningBudget budget) {
        this.order = order;
        this.program = program;
        this.bindings = bindings;
        this.counts = counts;
        this.target = target;
        this.stock = stock;
        this.budget = budget;
        gaps = affected.iterator();
    }

    PlanStep result() { return result; }

    private final class Block {
        private final int component;
        private final List<String> ids = new ArrayList<>();
        private final List<PlanStep> body = new ArrayList<>();
        private BigInteger factor = BigInteger.ZERO;
        private GraphRecipe<K> export;
        private int priority;
        private int position, cursor;
        private Iterator<Map.Entry<K, Long>> inputs;
        private K transfer;
        private BigInteger supply = BigInteger.ZERO;

        Block(int component) { this.component = component; }

        void add(GraphRecipe<K> recipe, boolean leaves, boolean stocked) {
            if (ids.isEmpty()) {
                position = word.size();
                word.add(null);
            }
            ids.add(recipe.id());
            // Cut at a replenishment of a form already in stock. Without
            // such a phase, finish a turn at the delivery boundary.
            int rank = (stocked ? 4 : 0) + (leaves ? 2 : 0) + (recipe.outputs().containsKey(target) ? 1 : 0);
            if (rank > priority) {
                export = recipe;
                priority = rank;
            }
        }

        // One upstream packet may contain several different recipes. Keep
        // their primitive ratio; the exit need not divide any of the counts.
        boolean emit() {
            if (export == null || ids.size() < 2) return false;
            if (cursor < ids.size()) {
                var id = ids.get(cursor++);
                if (!id.equals(export.id())) factor = factor.gcd(counts.get(id));
                return true;
            }
            if (inputs == null) inputs = export.inputs().entrySet().iterator();
            if (transfer == null && inputs.hasNext()) {
                var port = inputs.next();
                var node = order.get(port.getKey());
                if (node != null && node.componentId == component &&
                        port.getValue() > export.outputs().getOrDefault(port.getKey(), 0L)) transfer = port.getKey();
                return true;
            }
            if (cursor - ids.size() < ids.size()) {
                var id = ids.get(cursor++ - ids.size());
                if (id.equals(export.id())) return true;
                var times = counts.get(id).divide(factor);
                body.add(PlanStep.batch(id, times));
                if (transfer != null) {
                    var recipe = bindings.get(id);
                    long net = recipe.outputs().getOrDefault(transfer, 0L) - recipe.inputs().getOrDefault(transfer, 0L);
                    supply = supply.add(BigInteger.valueOf(net).multiply(times));
                }
                return true;
            }
            var upstream = body.size() == 1 ? body.get(0) : FrozenPlanSteps.owned(body);
            var downstream = new PlanStep.Batch(export.id(), 1);
            var demand = counts.get(export.id());
            PlanStep plan;
            if (supply.signum() > 0) {
                long refund = export.outputs().getOrDefault(transfer, 0L);
                long debit = export.inputs().get(transfer) - refund;
                var credit = PlanningInventory.exactAmount(stock, transfer).subtract(BigInteger.valueOf(refund)).max(BigInteger.ZERO);
                var rate = new BatchTransfer(supply, BigInteger.valueOf(debit));
                plan = rate.arrange(upstream, factor, downstream, demand, credit, budget, CountPeriodOrder.this::grow);
                if (plan == null) return false;
            } else {
                // No single port describes the interface. A common divisor
                // still gives an exact word, including when it is one.
                var divisor = factor.gcd(demand);
                plan = PlanStep.repeat(new PlanStep.Sequence(List.of(PlanStep.repeat(upstream, factor.divide(divisor)),
                        PlanStep.batch(export.id(), demand.divide(divisor)))), divisor);
            }
            word.set(position, plan);
            member = null;
            return true;
        }
    }

    boolean step() {
        while (gaps.hasNext()) {
            budget.check();
            var node = order.get(gaps.next());
            if (node != null && node.cycle && !blocks.containsKey(node.componentId)) {
                if (!reserve(bytes + BLOCK_BYTES)) return true;
                blocks.put(node.componentId, new Block(node.componentId));
            }
            if (!budget.continueTurn()) return false;
        }
        if (blocks.isEmpty()) return true;
        if (runs == null) {
            long blockBytes = BLOCK_BYTES * blocks.size();
            if (counts == null) {
                if (counting == null) counting = new PlanCountComputation(program);
                if (!reserve(blockBytes + counting.nextIndexBytes())) return true;
                if (!counting.step(budget)) return false;
                counts = counting.result();
                counting = null;
            }
            long retained = blockBytes + 384L * counts.size();
            if (counts.size() < 2 || !reserve(retained)) return true;
            // The run table replaces the counting index. Only blocks overlap.
            budget.release(bytes - retained);
            bytes = retained;
            runs = counts.entrySet().iterator();
            if (budget.yieldRequested()) return false;
        }
        do {
            budget.check();
            if (packing != null) {
                if (member != null) {
                    if (!member.emit()) return true;
                } else if (packing.hasNext()) member = packing.next();
                else {
                    result = word.size() == 1 ? word.get(0) : FrozenPlanSteps.owned(word);
                    return true;
                }
            } else if (outputs == null) {
                if (!runs.hasNext()) { packing = blocks.values().iterator(); continue; }
                current = bindings.get(runs.next().getKey());
                outputs = current.outputs().entrySet().iterator();
                exports = stocked = false;
            } else if (outputs.hasNext()) {
                var port = outputs.next();
                if (port.getValue() <= current.inputs().getOrDefault(port.getKey(), 0L)) continue;
                var node = order.get(port.getKey());
                var block = node == null ? null : blocks.get(node.componentId);
                if (block == null) exports = true;
                else {
                    if (member != null && member != block) return true; // coupled components
                    member = block;
                    stocked |= stock.getOrDefault(port.getKey(), 0L) > 0;
                }
            } else {
                if (member == null) word.add(PlanStep.batch(current.id(), counts.get(current.id())));
                else member.add(current, exports, stocked);
                member = null;
                outputs = null;
            }
        } while (budget.continueTurn());
        return false;
    }

    private boolean reserve(long needed) {
        if (bytes >= needed) return true;
        if (!budget.tryReserveSpare(needed - bytes)) return false;
        bytes = needed;
        return true;
    }

    private boolean grow(long amount) {
        if (!reserve(bytes + amount)) return false;
        return true;
    }

    @Override public void close() {
        budget.release(bytes);
        bytes = 0;
    }
}
