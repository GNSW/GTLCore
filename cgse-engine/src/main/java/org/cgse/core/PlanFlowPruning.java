// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Suggest lower counts by tracing obligations backwards through a contiguous
 * block of batches. A block may replace its parent only when it needs no more
 * opening stock and delivers at least the same net output on every port.
 * A full plan still has to pass the normal funding and execution checks.
 */
final class PlanFlowPruning<K> extends PlanTransform.Nodes {
    private final Map<String, GraphRecipe<K>> recipes;
    private List<PlanStep> members;
    private ArrayList<PlanStep> result;
    private Run current;
    private int at, end;
    private boolean changed;

    PlanFlowPruning(PlanStep original, Map<String, GraphRecipe<K>> recipes, PlanningBudget budget) {
        super(original, budget);
        this.recipes = recipes;
    }

    @Override public PlanStep rewrite(PlanStep node) {
        if (!(node instanceof PlanStep.Sequence sequence) || sequence.children().size() < 2) return node;
        if (members == null) {
            members = sequence.children();
            output(96L + 8L * members.size());
            result = new ArrayList<>(members.size());
            at = end = 0;
            changed = false;
        }
        if (current != null) {
            if (current.step()) {
                changed |= current.accepted;
                current.close();
                current = null;
                at = end;
            }
            return null;
        }
        if (end < members.size() && members.get(end) instanceof PlanStep.Batch batch &&
                !recipes.get(batch.recipe()).batchSensitiveInputs()) {
            end++;
            return null;
        }
        if (end > at) {
            if (end == at + 1) result.add(members.get(at++));
            else current = new Run(members.subList(at, end));
            return null;
        }
        if (end < members.size()) {
            // A consumed configuration is a physical batch boundary.
            result.add(members.get(end++));
            at = end;
            return null;
        }
        members = null;
        var replacement = changed ? FrozenPlanSteps.owned(result) : node;
        result = null;
        return replacement;
    }

    private enum Phase { SUMMARY, DEMAND, BATCH, OUTPUTS, DEBIT, CREDIT, REVERSE, REPLAY, CHECK, COPY }

    private final class Run implements AutoCloseable {
        final List<PlanStep> original;
        final List<PlanStep> kept;
        final Map<K, BigInteger> demand = new HashMap<>();
        SummaryComputation<K> fold;
        SequenceSummary<K> before, after;
        Iterator<K> keys;
        Iterator<Map.Entry<K, Long>> ports;
        Phase phase = Phase.SUMMARY;
        int index;
        PlanStep.Batch batch;
        GraphRecipe<K> recipe;
        BigInteger needed;
        boolean shorter, accepted;
        long bytes;

        Run(List<PlanStep> run) {
            original = run;
            index = run.size();
            bytes = 512L + 64L * run.size();
            reserve(bytes);
            kept = new ArrayList<>(index);
            fold = summary(run);
        }

        private SummaryComputation<K> summary(List<PlanStep> run) {
            return SummaryComputation.borrowed(FrozenPlanSteps.owned(run), recipes, budget);
        }

        boolean step() {
            switch (phase) {
                case SUMMARY -> {
                    if (!fold.step()) return false;
                    before = fold.result();
                    long entries = 512L * before.delta().size();
                    reserve(entries);
                    bytes += entries;
                    keys = before.delta().keySet().iterator();
                    phase = Phase.DEMAND;
                }
                case DEMAND -> {
                    if (keys.hasNext()) {
                        K key = keys.next();
                        demand.put(key, before.delta(key).max(BigInteger.ZERO));
                    } else phase = Phase.BATCH;
                }
                case BATCH -> {
                    if (index == 0) {
                        if (shorter) {
                            fold.close();
                            phase = Phase.REVERSE;
                        } else phase = Phase.COPY;
                        return false;
                    }
                    batch = (PlanStep.Batch) original.get(--index);
                    recipe = recipes.get(batch.recipe());
                    ports = recipe.outputs().entrySet().iterator();
                    needed = BigInteger.ZERO;
                    phase = Phase.OUTPUTS;
                }
                case OUTPUTS -> {
                    if (ports.hasNext()) {
                        var port = ports.next();
                        var key = port.getKey();
                        long gain = port.getValue() - recipe.inputs().getOrDefault(key, 0L);
                        if (gain > 0) needed = needed.max(CheckedAmounts.ceilDiv(
                                demand.getOrDefault(key, BigInteger.ZERO), BigInteger.valueOf(gain)));
                    } else {
                        needed = needed.min(BigInteger.valueOf(batch.runs()));
                        long runs = needed.longValueExact();
                        shorter |= runs != batch.runs();
                        if (runs == 0) phase = Phase.BATCH;
                        else {
                            if (runs != batch.runs()) output(48);
                            kept.add(runs == batch.runs() ? batch : new PlanStep.Batch(batch.recipe(), runs));
                            ports = recipe.inputs().entrySet().iterator();
                            phase = Phase.DEBIT;
                        }
                    }
                }
                case DEBIT, CREDIT -> {
                    if (ports.hasNext()) {
                        var port = ports.next();
                        var value = needed.multiply(BigInteger.valueOf(port.getValue()));
                        if (phase == Phase.DEBIT) demand.merge(port.getKey(), value, BigInteger::add);
                        else demand.compute(port.getKey(), (key, count) ->
                                (count == null ? BigInteger.ZERO : count.subtract(value)).max(BigInteger.ZERO));
                    } else if (phase == Phase.DEBIT) {
                        ports = recipe.outputs().entrySet().iterator();
                        phase = Phase.CREDIT;
                    } else phase = Phase.BATCH;
                }
                case REVERSE -> {
                    if (index < kept.size() / 2) {
                        Collections.swap(kept, index, kept.size() - 1 - index);
                        index++;
                    } else {
                        index = 0;
                        fold = summary(kept);
                        phase = Phase.REPLAY;
                    }
                }
                case REPLAY -> {
                    if (!fold.step()) return false;
                    after = fold.result();
                    keys = before.delta().keySet().iterator();
                    phase = Phase.CHECK;
                }
                case CHECK -> {
                    if (keys.hasNext()) {
                        K key = keys.next();
                        if (after.required(key).compareTo(before.required(key)) > 0 ||
                                after.delta(key).compareTo(before.delta(key)) < 0) phase = Phase.COPY;
                    } else {
                        accepted = true;
                        phase = Phase.COPY;
                    }
                }
                case COPY -> {
                    var from = accepted ? kept : original;
                    if (index == from.size()) return true;
                    result.add(from.get(index++));
                }
            }
            return false;
        }

        @Override public void close() {
            fold.close();
            release(bytes);
        }
    }

    @Override public void close() {
        if (current != null) { current.close(); current = null; }
        super.close();
    }
}
