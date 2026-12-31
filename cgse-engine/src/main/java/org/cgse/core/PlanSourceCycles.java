// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Try an upstream period for the parent's exact physical counts. This
 * strategy owns no firing semantics: CountSchedule constructs the period,
 * including repeats and partial tails. The suffix is only coalesced when
 * it is a DAG and the physical stock contract still holds.
 */
final class PlanSourceCycles<K> extends PlanTransform {
    private final Map<String, GraphRecipe<K>> recipes;
    private final K target;
    private final long amount;
    private final Map<K, Long> seeds;
    private final boolean preserve;
    private final long sizeToBeat;
    private final List<GraphRecipe<K>> used = new ArrayList<>(), sources = new ArrayList<>();
    private final Set<String> lifted = new HashSet<>();
    private final Map<K, Long> initial = new LinkedHashMap<>(), maximum = new HashMap<>();
    private final Map<K, Integer> first = new HashMap<>();
    private final BitSet cyclic = new BitSet(), blocked = new BitSet();
    private final List<PlanStep> suffix = new ArrayList<>();
    private BigInteger[] vector;
    private int[] ordered;
    private Map<String, BigInteger> counts;
    private PlanCountComputation count;
    private long indexBytes;
    private CountScheduleTopology<K> topology;
    private CountSchedule<K> schedule;
    private SummaryComputation<K> summary;
    private SequenceSummary<K> before, after;
    private Iterator<String> ids;
    private Iterator<K> keys;
    private PlanRewrite.Cursor filter;
    private PlanStep prefix, candidate;
    private int cursor;
    private boolean compact = true;
    private enum Stage { COUNT, INDEX, COMPONENTS, PROVIDERS, EDGES, SELECT, STOCK, PERIOD, DAG, RESIDUAL, CHECK }
    private Stage stage = Stage.COUNT;

    PlanSourceCycles(PlanStep word, Map<String, GraphRecipe<K>> recipes, PlanningBudget budget,
                     K target, long amount, Map<K, Long> seeds, boolean preserve,
                     Map<String, BigInteger> counts, long sizeToBeat) {
        super(word, budget);
        this.recipes = recipes;
        this.target = target;
        this.amount = amount;
        this.seeds = seeds;
        this.preserve = preserve;
        this.counts = counts;
        this.sizeToBeat = sizeToBeat;
    }

    @Override PlanStep advance() {
        budget.check();
        switch (stage) {
            case COUNT -> {
                if (counts == null) {
                    if (count == null) count = new PlanCountComputation(original);
                    if (!count.step(budget)) {
                        long bytes = count.indexBytes();
                        if (bytes > indexBytes) reserve(bytes - indexBytes);
                        indexBytes = Math.max(bytes, indexBytes);
                        return null;
                    }
                    counts = count.result();
                    count = null;
                }
                if (counts.isEmpty()) return original;
                reserve(640L + 224L * counts.size());
                ids = counts.keySet().iterator();
                vector = new BigInteger[counts.size()];
                stage = Stage.INDEX;
            }
            case INDEX -> {
                if (ids.hasNext()) {
                    String id = ids.next();
                    var recipe = Objects.requireNonNull(recipes.get(id));
                    reserve(320L * (recipe.inputs().size() + (long) recipe.outputs().size()));
                    vector[used.size()] = counts.get(id);
                    used.add(recipe);
                } else {
                    var graph = new CountScheduleInput<>(used, List.of(), Map.of(), Set.of(), budget, Map.of());
                    topology = CountScheduleTopology.batchOrder(graph, vector, budget);
                    stage = Stage.COMPONENTS;
                }
            }
            case COMPONENTS -> {
                if (!topology.step()) return null;
                if (!topology.available()) return original;
                topology.seal();
                ordered = new int[topology.recipeGroups() + 1];
                stage = Stage.PROVIDERS;
            }
            case PROVIDERS -> {
                int group = topology.position(cursor);
                var recipe = used.get(cursor);
                if (ordered[group] != 0) cyclic.set(group);
                ordered[group] = cursor + 1;
                for (K key : recipe.executionOutputs().keySet()) {
                    budget.check();
                    first.merge(key, group, Math::min);
                }
                if (++cursor == used.size()) {
                    cursor = 0;
                    stage = Stage.EDGES;
                }
            }
            case EDGES -> {
                int group = topology.position(cursor);
                var recipe = used.get(cursor);
                if (recipe.batchSensitiveInputs()) blocked.set(group);
                for (var input : recipe.inputs().entrySet()) {
                    budget.check();
                    K key = input.getKey();
                    maximum.merge(key, input.getValue(), Math::max);
                    if (input.getValue() <= recipe.reusableInputs().getOrDefault(key, 0L)) continue;
                    if (first.getOrDefault(key, group) < group) blocked.set(group);
                    if (recipe.executionOutputs().containsKey(key)) cyclic.set(group);
                    // Consumed configuration produced within the plan can
                    // change the number of pushes and its ownership lifetime.
                    if (first.containsKey(key) && recipe.configurationInputs().getOrDefault(key, 0L)
                            > recipe.reusableInputs().getOrDefault(key, 0L)) compact = false;
                }
                if (++cursor == used.size()) {
                    cursor = 0;
                    stage = Stage.SELECT;
                }
            }
            case SELECT -> {
                int group = topology.position(cursor);
                if (cyclic.get(group)) {
                    if (blocked.get(group)) compact = false;
                    else {
                        var recipe = used.get(cursor);
                        sources.add(recipe);
                        lifted.add(recipe.id());
                        vector[sources.size() - 1] = counts.get(recipe.id());
                    }
                }
                if (++cursor == used.size()) {
                    topology.close();
                    topology = null;
                    if (sources.isEmpty()) return original;
                    summary = SummaryComputation.borrowed(original, recipes, budget);
                    stage = Stage.STOCK;
                }
            }
            case STOCK -> {
                if (summary != null) {
                    if (!summary.step()) return null;
                    before = summary.result();
                    summary.close();
                    summary = null;
                    keys = before.required().keySet().iterator();
                }
                if (keys.hasNext()) {
                    K key = keys.next();
                    BigInteger required = before.required(key);
                    if (required.bitLength() > 63) return original;
                    initial.put(key, required.longValue());
                } else {
                    var input = new CountScheduleInput<>(sources, List.of(), initial, Set.of(), budget, Map.of());
                    schedule = CountSchedule.unitRound(input, Arrays.copyOf(vector, sources.size()), budget);
                    stage = Stage.PERIOD;
                }
            }
            case PERIOD -> {
                // Repeats only append to this attempt. Once the prefix
                // cannot beat a funded program, retire this optional
                // reorder, including its retries. This is not a bound on
                // other orders, counts or the cost of a refill.
                if (schedule.emittedParts() >= sizeToBeat) return original;
                if (!schedule.step()) return null;
                prefix = schedule.witness();
                if (prefix == null) return original;
                adopt(schedule.takeProgram());
                schedule.close();
                schedule = null;
                cursor = 1;
                stage = compact ? Stage.DAG : Stage.RESIDUAL;
            }
            case DAG -> {
                if (cursor < ordered.length) {
                    var id = used.get(ordered[cursor++] - 1).id();
                    if (!lifted.contains(id)) {
                        BigInteger n = counts.get(id);
                        output(96L + 160L * (n.bitLength() / 63));
                        suffix.add(PlanStep.batch(id, n));
                    }
                } else check(suffix.isEmpty() ? prefix : join(FrozenPlanSteps.owned(suffix)));
            }
            case RESIDUAL -> {
                if (filter == null) filter = new PlanRewrite.Cursor(original, budget, new Strip());
                if (filter.step()) {
                    check(join(filter.take(this::adopt)));
                    filter.close();
                    filter = null;
                }
            }
            case CHECK -> {
                if (summary != null) {
                    if (!summary.step()) return null;
                    after = summary.result();
                    summary.close();
                    summary = null;
                    keys = before.delta().keySet().iterator();
                }
                if (!keys.hasNext()) return candidate;
                if (!fits(keys.next())) {
                    if (!compact || suffix.isEmpty()) return original;
                    compact = false;
                    stage = Stage.RESIDUAL;
                }
            }
        }
        return null;
    }

    private PlanStep join(PlanStep tail) {
        output(144);
        return new PlanStep.Sequence(List.of(prefix, tail));
    }

    private void check(PlanStep word) {
        candidate = word;
        summary = SummaryComputation.borrowed(word, recipes, budget);
        stage = Stage.CHECK;
    }

    private boolean fits(K key) {
        BigInteger goal = BigInteger.valueOf(seeds.getOrDefault(key, 0L));
        if (preserve && first.containsKey(key) && before.required(key).signum() > 0)
            goal = goal.max(before.required(key)).max(BigInteger.valueOf(maximum.getOrDefault(key, 0L)));
        if (Objects.equals(key, target)) goal = goal.add(BigInteger.valueOf(amount));
        var held = before.required(key).max(goal.subtract(before.delta(key)));
        return after.required(key).compareTo(before.required(key)) <= 0 && after.delta(key).equals(before.delta(key))
                && held.add(after.peak(key)).compareTo(ExactAmounts.LONG_MAX) <= 0;
    }

    /** Remove only the selected firings. Keep the exact order, batch
     * boundaries and sharing of the non-source word. */
    private final class Strip implements PlanRewrite.Cursor.Rule {
        private final PlanStep empty = new PlanStep.Sequence(List.of());
        private ArrayList<PlanStep> kept;
        private int i;
        @Override public PlanStep rewrite(PlanStep step) {
            if (step instanceof PlanStep.Batch b) return lifted.contains(b.recipe()) ? empty : b;
            if (step instanceof PlanStep.Repeat repeat) return repeat.body() == empty ? empty : repeat;
            var children = ((PlanStep.Sequence) step).children();
            if (kept == null) {
                output(64L + 8L * children.size());
                kept = new ArrayList<>(children.size());
            }
            if (i < children.size()) {
                var value = children.get(i++);
                if (value != empty) kept.add(value);
                return null;
            }
            PlanStep result = kept.isEmpty() ? empty : kept.size() == 1 ? kept.get(0) : FrozenPlanSteps.owned(kept);
            kept = null;
            i = 0;
            return result;
        }
    }

    @Override public void close() {
        if (topology != null) topology.close();
        if (schedule != null) schedule.close();
        if (summary != null) summary.close();
        if (filter != null) filter.close();
        super.close();
    }
}
