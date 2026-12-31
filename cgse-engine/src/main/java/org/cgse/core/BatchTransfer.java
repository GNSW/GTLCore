// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongPredicate;

import static java.math.BigInteger.*;

/**
 * Physical ordering of two fixed runs of programs joined by a material.
 * Supply and debit are net rates. Credit only chooses the phase. No funding,
 * seed policy or feasibility decision is made here. Both counts survive
 * unchanged even for an unbalanced horizon or an unaffordable opening.
 */
final class BatchTransfer {
    final BigInteger sources, sinks;
    private final BigInteger scale;

    BatchTransfer(BigInteger supply, BigInteger debit) {
        if (supply.signum() <= 0 || debit.signum() <= 0) throw new IllegalArgumentException("Nonpositive transfer");
        scale = supply.gcd(debit);
        sources = debit.divide(scale);
        sinks = supply.divide(scale);
    }

    PlanStep balanced(PlanStep source, PlanStep sink, PlanningBudget budget, LongPredicate space) {
        var order = arrange(source, sources, sink, sinks, ZERO, budget, space);
        // The caller already owns space for a pair. An optional interleaving
        // can be declined without dropping that exact aggregate.
        return order != null ? order : new PlanStep.Sequence(List.of(copies(source, sources), copies(sink, sinks)));
    }

    // Before consumer j, place ceil((j*debit - credit)/supply) producer
    // calls, clipped to the available multiset. A short whole-horizon
    // balance requires at least that deficit at entry in either ordering.
    PlanStep arrange(PlanStep source, BigInteger available, PlanStep sink, BigInteger demand,
                     BigInteger credit, PlanningBudget budget, LongPredicate space) {
        if (available.signum() < 0 || demand.signum() < 0 || credit.signum() < 0)
            throw new IllegalArgumentException("Negative multiplicity or credit");
        var stock = credit.divide(scale).max(demand.multiply(sources).subtract(available.multiply(sinks)));
        var out = new ArrayList<PlanStep>();
        var prepaid = stock.divide(sources).min(demand);
        append(out, sink, prepaid);
        stock = stock.subtract(prepaid.multiply(sources));
        demand = demand.subtract(prepaid);
        if (demand.signum() > 0 && stock.compareTo(sinks) >= 0) {
            // Consume the incomplete opening once. The remaining stock is
            // then a residue modulo the production lot.
            var first = CheckedAmounts.ceilDiv(sources.subtract(stock), sinks);
            append(out, source, first);
            out.add(sink);
            available = available.subtract(first);
            demand = demand.subtract(ONE);
            stock = stock.add(first.multiply(sinks)).subtract(sources);
        }
        if (demand.signum() > 0) {
            var turns = demand.divideAndRemainder(sinks);
            var offset = sinks.subtract(ONE).subtract(stock);
            for (int i = 0; i < 2; i++) {
                if (turns[i].signum() == 0) continue;
                var length = i == 0 ? sinks : turns[i];
                var body = pace(source, sink, length, offset, budget, space);
                if (body == null) return null;
                append(out, body, i == 0 ? turns[0] : ONE);
            }
            available = available.subtract(demand.multiply(sources).add(offset).divide(sinks));
        }
        append(out, source, available);
        return join(out);
    }

    // The increments of floor((j*a + offset)/b) have just two values.
    // High increments occur at j_h = ceil((h*b-offset)/r), r = a mod b.
    // The gaps between them have the same form with (b,r). Compress them
    // by Euclidean descent, sharing immutable subwords instead of visiting
    // a number of firings proportional to either rate.
    private PlanStep pace(PlanStep source, PlanStep sink, BigInteger length, BigInteger offset,
                          PlanningBudget budget, LongPredicate space) {
        if (sinks.equals(ONE)) return pair(source, sources, sink);
        if (sources.equals(ONE) && offset.equals(sinks.subtract(ONE)))
            return new PlanStep.Sequence(List.of(source, copies(sink, length)));
        var ratio = sources.divideAndRemainder(sinks);
        var low = pair(source, ratio[0], sink);
        var high = pair(source, ratio[0].add(ONE), sink);
        BigInteger m = sinks, r = ratio[1];
        var prefix = new ArrayList<PlanStep>();
        var suffix = new ArrayDeque<PlanStep>();
        for (;;) {
            budget.check();
            if (!space.test(640)) return null;
            var hits = length.multiply(r).add(offset).divide(m);
            if (hits.signum() == 0 || hits.equals(length)) {
                append(prefix, hits.signum() == 0 ? low : high, length);
                break;
            }
            var first = CheckedAmounts.ceilDiv(m.subtract(offset), r);
            var last = CheckedAmounts.ceilDiv(hits.multiply(m).subtract(offset), r);
            append(prefix, low, first.subtract(ONE));
            prefix.add(high);
            if (last.compareTo(length) < 0) suffix.addFirst(copies(low, length.subtract(last)));
            if (hits.equals(ONE)) break;
            length = hits.subtract(ONE);
            offset = m.subtract(offset).subtract(ONE).mod(r);
            var gap = m.divideAndRemainder(r);
            var shortGap = pair(low, gap[0].subtract(ONE), high);
            high = pair(low, gap[0], high);
            low = shortGap;
            m = r;
            r = gap[1];
        }
        prefix.addAll(suffix);
        return join(prefix);
    }

    private static PlanStep pair(PlanStep first, BigInteger times, PlanStep second) {
        return times.signum() == 0 ? second : new PlanStep.Sequence(List.of(copies(first, times), second));
    }

    private static PlanStep copies(PlanStep body, BigInteger times) {
        return times.equals(ONE) ? body : PlanStep.repeat(body, times);
    }

    private static void append(List<PlanStep> word, PlanStep program, BigInteger count) {
        if (count.signum() != 0) word.add(copies(program, count));
    }

    private static PlanStep join(List<PlanStep> steps) {
        return steps.size() == 1 ? steps.get(0) : FrozenPlanSteps.owned(steps);
    }
}
