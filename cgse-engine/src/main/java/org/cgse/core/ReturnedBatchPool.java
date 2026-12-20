// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.ZERO;
import static java.math.BigInteger.valueOf;

/**
 * A private input returned through a single lossless change of units.
 * Each mandatory job pays p and can recover b <= p after a firing. The
 * secondary output is divisible into whole exchanges, so recovering it
 * immediately never makes a later job less affordable.
 *
 * With n copies and a suffix needing x the opening is n(p-b)+max(b,x).
 * Of two adjacent jobs, putting the larger b first minimizes their joint
 * opening for every suffix (expand the two maxima). Thus all copies of
 * a job can stay together in compressed form. An extra job has nonnegative
 * net cost and cannot reduce any opening, even one outside the demand DAG.
 */
final class ReturnedBatchPool<K> {
    private record Job<K>(GraphRecipe<K> recipe, BigInteger copies, long exchanges, long credit) {}

    private final K input, returnKey;
    private final GraphRecipe<K> exchange;
    private final long lot, yield;
    private final PriorityQueue<Job<K>> jobs = new PriorityQueue<>(Comparator
            .<Job<K>>comparingLong(Job::credit).thenComparing(job -> job.recipe().id()));
    private BigInteger required = ZERO;

    private ReturnedBatchPool(K input, K returnKey, GraphRecipe<K> exchange) {
        this.input = input;
        this.returnKey = returnKey;
        this.exchange = exchange;
        this.lot = exchange.inputs().get(returnKey);
        this.yield = exchange.outputs().get(input);
    }

    // The same material must not be demanded elsewhere (including as a
    // final reserve), nor may a separate supplier subsidize the pool.
    static <K> ReturnedBatchPool<K> open(GraphCompiler<K> compiler, K input, Set<K> external) {
        var sources = compiler.producers(input);
        if (sources.size() != 1 || external.contains(input)) return null;
        var r = sources.get(0);
        if (!r.configurationInputs().isEmpty() || r.inputs().size() != 1 || r.outputs().size() != 1) return null;
        var returned = r.inputs().keySet().iterator().next();
        if (returned.equals(input) || external.contains(returned)) return null;
        return new ReturnedBatchPool<>(input, returned, r);
    }

    K key() { return returnKey; }

    boolean accepts(GraphRecipe<K> r) {
        if (!r.configurationInputs().isEmpty() || r.inputs().size() != 1) return false;
        long returned = r.outputs().getOrDefault(returnKey, 0L);
        long cost = r.inputs().getOrDefault(input, 0L);
        return returned > 0 && returned % lot == 0 && returned / lot <= cost / yield;
    }

    boolean privateToPool(Map<K, ?> ordinary) {
        return !ordinary.containsKey(input) && !ordinary.containsKey(returnKey);
    }

    void add(GraphRecipe<K> recipe, BigInteger copies, PlanningBudget budget) {
        long exchanges = recipe.outputs().get(returnKey) / lot;
        budget.charge(Integer.SIZE - Integer.numberOfLeadingZeros(jobs.size() + 1));
        jobs.add(new Job<>(recipe, copies, exchanges, exchanges * yield));
    }

    // The parent builds the whole word backwards. Emit a single sorted job
    // at a time, with a final step for any opening stock of the return key.
    boolean emit(Map<K, Long> stock, List<PlanStep> reverse, Map<String, GraphRecipe<K>> used,
                 Map<K, BigInteger> gaps, PlanningBudget budget) {
        if (!jobs.isEmpty()) {
            budget.charge(2L * (Integer.SIZE - Integer.numberOfLeadingZeros(jobs.size())));
            var job = jobs.remove();
            var r = job.recipe();
            long net = r.inputs().get(input) - job.credit();
            required = required.max(valueOf(job.credit())).add(valueOf(net).multiply(job.copies()));
            used.put(r.id(), r);
            used.put(exchange.id(), exchange);
            var unit = new PlanStep.Sequence(List.of(new PlanStep.Batch(r.id(), 1),
                    new PlanStep.Batch(exchange.id(), job.exchanges())));
            reverse.add(PlanStep.repeat(unit, job.copies()));
            return false;
        }
        BigInteger need = required.subtract(PlanningInventory.exactAmount(stock, input));
        if (need.signum() <= 0) return true;
        var opening = PlanningInventory.exactAmount(stock, returnKey).divide(valueOf(lot))
                .min(CheckedAmounts.ceilDiv(need, valueOf(yield)));
        if (opening.signum() > 0) {
            reverse.add(PlanStep.batch(exchange.id(), opening));
            need = need.subtract(opening.multiply(valueOf(yield)));
        }
        if (need.signum() > 0) gaps.put(input, need);
        return true;
    }
}
