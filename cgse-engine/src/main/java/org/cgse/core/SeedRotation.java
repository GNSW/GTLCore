// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Two proposed witnesses, never exclusions. Drop unnecessary tail
 * replenishment under the current bill, then try financing the first
 * turnover from the target itself. A suffix can only ask its predecessor
 * for the largest replenishment count among its co-products.
 *
 * The proposals share the ordinary physical replay and production
 * checks. No prefix balance used here is a claim about another order.
 */
final class SeedRotation<K> {
    record Trials(PlanStep reduced, PlanStep shifted, long retainedBytes) {}

    private final GraphPlan<K> plan;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final K target;
    private final PlanningBudget budget;

    SeedRotation(GraphPlan<K> plan, Map<K, Long> stock, Set<K> external, PlanningBudget budget) {
        this.plan = plan;
        this.stock = stock;
        this.external = external;
        target = plan.target();
        this.budget = budget;
    }

    Trials propose(SequenceSummary<K> summary, SeedFunding<K> funding, Map<K, Long> mandatory, long keys) {
        var root = plan.steps();
        long times = root instanceof PlanStep.Repeat loop ? loop.times() : 1;
        PlanStep body = root instanceof PlanStep.Repeat loop ? loop.body() : root;
        if (!(body instanceof PlanStep.Sequence seq)) return null;
        var rows = seq.children();
        int count = rows.size();
        if (count < 2) return null;
        int cut = 0;
        var capacity = BigInteger.ZERO;
        for (int i = 0; i < count; i++) {
            budget.check();
            if (!(rows.get(i) instanceof PlanStep.Batch step)) return null;
            var row = row(step);
            long gain = row.outputs().getOrDefault(target, 0L) - row.inputs().getOrDefault(target, 0L);
            if (gain > 0) {
                if (cut == 0) cut = i + 1;
                capacity = capacity.add(BigInteger.valueOf(step.runs()).multiply(BigInteger.valueOf(gain)));
            }
        }
        if (cut == 0 || cut == count) return null;
        // Both words can be retained across slices, the sparse marking
        // and working lists only live during this call.
        long retained = 640L + 112L * count;
        long scratch = 1024L + 80L * count + 512L * keys;
        if (!budget.tryReserveSpare(retained + scratch)) return null;
        Trials result = null;
        try {
            boolean onlyTail = plan.feasible() && !funding.hasTargetInput();
            PlanStep reduced = onlyTail || !plan.feasible() ? reduce(seq, times, capacity, summary, funding, mandatory) : null;
            PlanStep shifted = onlyTail ? null : rotate(rows, cut, times);
            if (reduced == null && shifted == null) return null;
            result = new Trials(reduced, shifted, retained);
            return result;
        } finally {
            budget.release(result == null ? scratch + retained : scratch);
        }
    }

    private GraphRecipe<K> row(PlanStep step) {
        return plan.recipes().get(((PlanStep.Batch) step).recipe());
    }

    private long refund(PlanStep step) {
        return row(step).outputs().getOrDefault(target, 0L);
    }

    // In the final period the order can stop repaying intermediate
    // stocks that may be spent. Preserve mandatory balances and every
    // prepaid unit which has to come back.
    private PlanStep reduce(PlanStep.Sequence seq, long times, BigInteger capacity,
                            SequenceSummary<K> summary, SeedFunding<K> funding, Map<K, Long> mandatory) {
        var amount = BigInteger.valueOf(plan.amount());
        var total = BigInteger.valueOf(times);
        var periods = BigInteger.ONE;
        if (amount.compareTo(capacity) > 0) {
            // Earlier unmodified periods yield exactly their net gain.
            // The last cannot yield more than all its positive outputs.
            var gain = summary.delta(target).divide(total);
            periods = CheckedAmounts.ceilDiv(amount.subtract(capacity), gain).add(BigInteger.ONE).min(total);
        }
        var before = new HashMap<K, BigInteger>();
        var debt = new HashMap<K, BigInteger>();
        for (var entry : summary.delta().entrySet()) {
            budget.check();
            before.put(entry.getKey(), entry.getValue().divide(total).multiply(periods));
        }
        for (var entry : plan.initialExact().entrySet()) {
            budget.check();
            K key = entry.getKey();
            before.merge(key, entry.getValue(), BigInteger::add);
            debt.put(key, funding.unfundedPrefix(key, entry.getValue()));
        }
        for (var entry : mandatory.entrySet()) {
            budget.check();
            debt.merge(entry.getKey(), BigInteger.valueOf(entry.getValue()), BigInteger::max);
        }
        debt.merge(target, amount, BigInteger::add);
        var tail = trim(seq.children(), before, debt);
        if (tail == null || periods.equals(BigInteger.ONE)) return tail;
        return new PlanStep.Sequence(List.of(new PlanStep.Repeat(seq, periods.longValueExact() - 1), tail));
    }

    private PlanStep rotate(List<PlanStep> rows, int cut, long times) {
        var prefix = new ArrayList<PlanStep>(rows.size());
        var rest = new ArrayList<PlanStep>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            budget.check();
            var step = rows.get(cut);
            if (++cut == rows.size()) cut = 0;
            var in = row(step).inputs();
            if (in.size() == 1 && in.getOrDefault(target, 0L) > refund(step)) prefix.add(step);
            else rest.add(step);
        }
        // Pairwise exchange: doing the net loss with the larger
        // refund first never raises the opening credit for the pair.
        prefix.sort((a, b) -> {
            budget.check();
            return Long.compare(refund(b), refund(a));
        });
        prefix.addAll(rest);
        var steady = FrozenPlanSteps.owned(prefix);
        var last = (PlanStep.Batch) prefix.get(prefix.size() - 1);
        var first = last.runs() == 1 ? trim(prefix, null, new HashMap<>()) : null;
        if (first == null) return times == 1 ? steady : new PlanStep.Repeat(steady, times);
        if (times == 1) return first;
        return new PlanStep.Sequence(List.of(first, new PlanStep.Repeat(steady, times - 1)));
    }

    // Walk right to left. For a tail, 'before' tracks exact prefixes
    // of the old word. For a rotated launch each position optimistically
    // sees the initial stock. Replay rejects competing claims to it.
    private PlanStep trim(List<PlanStep> rows, Map<K, BigInteger> before, Map<K, BigInteger> debt) {
        var kept = new ArrayDeque<PlanStep>();
        boolean changed = false;
        for (int i = rows.size() - 1; i >= 0; --i) {
            budget.check();
            var step = (PlanStep.Batch) rows.get(i);
            var r = row(step);
            var runs = BigInteger.valueOf(step.runs());
            if (before != null) {
                add(before, r.outputs(), runs.negate());
                add(before, r.inputs(), runs);
            }
            boolean launch = before == null && i == rows.size() - 1;
            var keep = launch ? runs : BigInteger.ZERO;
            for (var credit : r.outputs().entrySet()) {
                budget.check();
                K key = credit.getKey();
                if (external.contains(key)) continue;
                long gain = credit.getValue() - r.inputs().getOrDefault(key, 0L);
                if (gain <= 0) continue;
                if (before == null && !launch && target.equals(key)) return null;
                var have = before == null ? PlanningInventory.exactAmount(stock, key) :
                        before.getOrDefault(key, BigInteger.ZERO);
                var due = debt.getOrDefault(key, BigInteger.ZERO).subtract(have);
                if (due.signum() > 0) keep = keep.max(CheckedAmounts.ceilDiv(due, BigInteger.valueOf(gain)));
            }
            keep = keep.min(runs);
            if (keep.compareTo(runs) < 0) changed = true;
            if (keep.signum() == 0) continue;
            kept.addFirst(keep.equals(runs) ? step : new PlanStep.Batch(step.recipe(), keep.longValueExact()));
            add(debt, r.outputs(), keep.negate());
            add(debt, r.inputs(), keep);
            for (var input : r.inputs().entrySet()) {
                budget.check();
                K key = input.getKey();
                // Even an empty suffix requires a legal first batch.
                var loss = input.getValue() - r.outputs().getOrDefault(key, 0L);
                var need = BigInteger.valueOf(input.getValue());
                if (loss > 0) need = need.add(keep.subtract(BigInteger.ONE).multiply(BigInteger.valueOf(loss)));
                debt.merge(key, need, BigInteger::max);
            }
        }
        return changed && !kept.isEmpty() ? FrozenPlanSteps.owned(new ArrayList<>(kept)) : null;
    }

    private void add(Map<K, BigInteger> to, Map<K, Long> row, BigInteger scale) {
        for (var entry : row.entrySet()) {
            budget.check();
            to.merge(entry.getKey(), scale.multiply(BigInteger.valueOf(entry.getValue())), BigInteger::add);
        }
    }
}
