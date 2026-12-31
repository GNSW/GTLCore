// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Reachability in the support of a physically blocked vector. A cut needs the original arcs. */
final class CountSupportSearch<K> implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    enum Result {
        WITNESS,
        CLOSED,
        UNKNOWN
    }

    private record Node(List<BigInteger> marking, Node parent, int recipe, BigInteger gap, int depth) {}

    private final RecipeCountModel<K> model;
    private final PlanningBudget budget;
    private final BitSet support = new BitSet();
    private Map<List<BigInteger>, Node> reached = new LinkedHashMap<>();
    private Queue<Node> pending;
    private final BitSet exits = new BitSet();
    private boolean repairing;
    private List<K> productionKeys;
    private BigInteger[] goals;
    private BigInteger[] gains;
    private List<BigInteger> initial;
    private Node active;
    private int cursor;
    private Iterator<Node> validating, projecting;
    private Map<List<BigInteger>, Node> projected;
    private long memory, work;
    private Result result;
    private PlanStep witness;
    private BigInteger[] counts;
    private ExactLinearProgram.Constraint cut;
    private int certifiedStates;
    private Node tracing;
    private BigInteger repetitions;
    private ArrayList<PlanStep> path;
    private int checkedRows;

    CountSupportSearch(RecipeCountModel<K> model, BigInteger[] candidate, PlanningBudget budget) {
        this(model, candidate, budget, false);
    }

    static <K> CountSupportSearch<K> allSources(RecipeCountModel<K> model, PlanningBudget budget) {
        return new CountSupportSearch<>(model, null, budget, true);
    }

    boolean allSources() {
        return support.cardinality() == model.recipes.size();
    }

    private boolean retain(long bytes) {
        // This auxiliary visit must not evict another search to grow its marking cache.
        if (!budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        return true;
    }

    private CountSupportSearch(RecipeCountModel<K> model, BigInteger[] candidate, PlanningBudget budget, boolean full) {
        this.model = model;
        this.budget = budget;
        int recipes = model.recipes.size();
        if (!full && candidate.length != recipes) throw new IllegalArgumentException("Incomplete support");
        long size = (long) model.keys.size() + model.productionGoals.size();
        // One initial state, a transient successor, goal vectors, support and exit bits.
        // All other retained states are acquired as discovered, never as a hypothetical graph.
        if (size > Integer.MAX_VALUE - 8 || !retain(1536 + 256 * size + 48L * recipes)) {
            result = Result.UNKNOWN;
            return;
        }
        long preparationStarted = budget.threadTicks();
        try {
            for (int i = 0; i < recipes; ++i) {
                budget.check();
                // Unit firings cannot certify closure when configurations are consumed per push.
                if (model.recipes.get(i).batchSensitiveInputs()) {
                    close();
                    result = Result.UNKNOWN;
                    return;
                }
                if (full || candidate[i].signum() > 0) support.set(i);
            }
            // Production progress must be tracked separately from initial target credit.
            productionKeys = List.copyOf(model.productionGoals.keySet());
            goals = new BigInteger[(int) size];
            var stock = new ArrayList<BigInteger>((int) size);
            for (int k = 0; k < model.keys.size(); k++) {
                budget.check();
                K key = model.keys.get(k);
                boolean supplied = model.external.contains(key);
                stock.add(supplied ? BigInteger.ZERO : PlanningInventory.exactAmount(model.stock, key));
                goals[k] = supplied ? BigInteger.ZERO : model.goal(key);
            }
            for (K key : productionKeys) {
                int k = stock.size();
                budget.check();
                goals[k] = model.productionGoals.get(key);
                stock.add(BigInteger.ZERO);
            }
            initial = List.copyOf(stock);
            repairing = allSources();
            pending = repairing ? new PriorityQueue<>(Comparator.<Node, BigInteger>comparing(Node::gap)
                    .thenComparingInt(Node::depth)) : new ArrayDeque<>();
            if (repairing) indexGains();
            Node root = new Node(initial, null, -1, BigInteger.ZERO, 0);
            reached.put(initial, root);
            pending.add(root);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        } finally {
            work += charges.add(budget, preparationStarted);
        }
    }

    boolean step() {
        if (result != null) return true;
        long before = budget.threadTicks();
        try {
            budget.check();
            if (tracing != null) return trace();
            if (projecting != null) return projectMaterial();
            if (active == null) {
                if (validating != null) {
                    active = validating.next();
                    cursor = -1;
                } else {
                    if (pending.isEmpty()) {
                        // Capped production progress is not a material arc.
                        // Only project it away when the resulting material set
                        // still excludes every goal; then independently check
                        // closure using the original recipe inputs/outputs.
                        if (!productionKeys.isEmpty()) {
                            projected = new LinkedHashMap<>();
                            projecting = reached.values().iterator();
                        } else startValidation();
                        return false;
                    }
                    active = pending.remove();
                    cursor = support.nextSetBit(0);
                    if (active.parent() == null && goal(initial)) return beginPath(active, BigInteger.ONE);
                }
            }
            if (validating != null) return validateArc();
            if (cursor < 0) {
                active = null;
                return false;
            }
            List<BigInteger> next = successor(active.marking(), cursor);
            if (next != null && !reached.containsKey(next)) {
                var recipe = model.recipes.get(cursor);
                long ports = (long) recipe.inputs().size() + recipe.outputs().size() + productionKeys.size();
                // Each immutable coordinate vector stores one reference per key;
                // no other copy survives this step. Reserve numeric storage only
                // for touched coordinates and retain the map and witness links.
                long bytes = 384L + 8L * next.size() + 96L * Math.min(next.size(), ports);
                if (active.depth() == Integer.MAX_VALUE || reached.size() == Integer.MAX_VALUE ||
                        !retain(bytes)) return finish(Result.UNKNOWN);
                var node = new Node(next, active, cursor, repairing ? distance(next) : BigInteger.ZERO,
                        active.depth() + 1);
                if (goal(next)) return beginPath(node, BigInteger.ONE);
                BigInteger repetitions = repeatCount(next);
                if (repetitions != null) return beginPath(node, repetitions);
                reached.put(next, node);
                pending.add(node);
            }
            cursor = support.nextSetBit(cursor + 1);
            return false;
        } finally {
            work += charges.add(budget, before);
        }
    }

    private void startValidation() {
        if (!reached.containsKey(initial)) throw new IllegalStateException("Invalid support certificate initial");
        validating = reached.values().iterator();
    }

    // A path that leaves every initial stock nondecreasing can be fired again.
    // Capped production progress underestimates actual returns. Only a proposal:
    // assembly and replay still validate the original recipe and inventory.
    private BigInteger repeatCount(List<BigInteger> next) {
        BigInteger copies = BigInteger.ONE;
        for (int k = 0; k < goals.length; ++k) {
            budget.check();
            BigInteger delta = next.get(k).subtract(initial.get(k));
            if (delta.signum() < 0) return null;
            BigInteger gap = goals[k].subtract(initial.get(k));
            if (gap.signum() <= 0) continue;
            if (delta.signum() == 0) return null;
            copies = copies.max(CheckedAmounts.ceilDiv(gap, delta));
        }
        return copies;
    }

    private boolean beginPath(Node terminal, BigInteger copies) {
        budget.charge(model.recipes.size());
        tracing = terminal;
        repetitions = copies;
        path = new ArrayList<>(terminal.depth());
        counts = new BigInteger[model.recipes.size()];
        Arrays.fill(counts, BigInteger.ZERO);
        return false;
    }

    private boolean trace() {
        if (tracing.parent() != null) {
            int recipe = tracing.recipe();
            path.add(new PlanStep.Batch(model.recipes.get(recipe).id(), 1));
            counts[recipe] = counts[recipe].add(repetitions);
            tracing = tracing.parent();
            return false;
        }
        // A forced target can require positive net gain in addition to
        // production. Recheck all original rows, without any child guard.
        if (checkedRows < model.constraints.size()) {
            if (!CountBounds.holds(model.constraints.get(checkedRows), counts, budget))
                return finish(Result.UNKNOWN);
            checkedRows++;
            return false;
        }
        Collections.reverse(path);
        // Keep the sequence even for a single firing, so repeated reuse of one
        // input token cannot turn into a batch needing every copy up front.
        var sequence = new PlanStep.Sequence(path);
        witness = repetitions.equals(BigInteger.ONE) ? sequence : PlanStep.repeat(sequence, repetitions);
        return finish(Result.WITNESS);
    }

    private boolean validateArc() {
        if (cursor < 0) {
            if (materialGoal(active.marking())) throw new IllegalStateException("Invalid support certificate goal");
            cursor = 0;
        }
        if (cursor < model.recipes.size()) {
            var next = checkedSuccessor(active.marking(), cursor);
            if (next != null && !reached.containsKey(next)) {
                if (support.get(cursor)) throw new IllegalStateException("Invalid support certificate boundary");
                exits.set(cursor);
            }
            // Advance only after the original-arc check has been paid.
            if (++cursor < model.recipes.size()) return false;
        }
        active = null;
        if (validating.hasNext()) return false;
        // Seal on the last checked arc. An exit is a local cut only.
        Map<Integer, BigInteger> outside = new LinkedHashMap<>();
        for (int i = exits.nextSetBit(0); i >= 0; i = exits.nextSetBit(i + 1)) outside.put(i, BigInteger.ONE.negate());
        cut = new ExactLinearProgram.Constraint(outside, BigInteger.ONE.negate());
        certifiedStates = reached.size();
        return finish(Result.CLOSED);
    }

    private List<BigInteger> successor(List<BigInteger> marking, int recipe) {
        var arc = model.recipes.get(recipe);
        for (var input : arc.inputs().entrySet()) {
            budget.check();
            if (!model.external.contains(input.getKey()) &&
                    marking.get(model.ids.get(input.getKey())).compareTo(BigInteger.valueOf(input.getValue())) < 0)
                return null;
        }
        // Use the model's net change for discovery. The certificate validator
        // independently debits inputs before adding all original outputs.
        budget.charge(marking.size());
        var next = new ArrayList<>(marking);
        for (K key : arc.inputs().keySet()) apply(arc, key, next);
        for (K key : arc.outputs().keySet()) if (!arc.inputs().containsKey(key)) apply(arc, key, next);
        for (int p = 0; p < productionKeys.size(); ++p) {
            int k = model.keys.size() + p;
            long gain = arc.executionOutputs().getOrDefault(productionKeys.get(p), 0L);
            if (gain != 0) next.set(k, marking.get(k).add(BigInteger.valueOf(gain)).min(goals[k]));
        }
        return List.copyOf(next);
    }

    private void apply(GraphRecipe<K> recipe, K key, List<BigInteger> next) {
        budget.check();
        Integer index = model.ids.get(key);
        if (index == null || model.external.contains(key)) return;
        next.set(index, next.get(index).add(RecipeCountModel.delta(recipe, key)));
    }

    private List<BigInteger> checkedSuccessor(List<BigInteger> marking, int recipeId) {
        // Verify with original recipe arcs, independently of the cached delta
        // arrays used by exploration. Every successful execution must leave the
        // checked set on one of these exact boundary transitions. Recipes that
        // are never enabled here cannot repair its missing startup sequence.
        var recipe = model.recipes.get(recipeId);
        for (var input : recipe.inputs().entrySet()) if (!model.external.contains(input.getKey())) {
            budget.check();
            if (marking.get(model.ids.get(input.getKey())).compareTo(BigInteger.valueOf(input.getValue())) < 0) return null;
        }
        budget.charge(marking.size());
        var next = new ArrayList<>(marking);
        for (var input : recipe.inputs().entrySet()) if (!model.external.contains(input.getKey())) {
            budget.check();
            int key = model.ids.get(input.getKey());
            next.set(key, next.get(key).subtract(BigInteger.valueOf(input.getValue())));
        }
        for (var output : recipe.outputs().entrySet()) if (!model.external.contains(output.getKey())) {
            budget.check();
            Integer key = model.ids.get(output.getKey());
            if (key != null) next.set(key, next.get(key).add(BigInteger.valueOf(output.getValue())));
        }
        return List.copyOf(next);
    }

    private void indexGains() {
        gains = new BigInteger[goals.length];
        Arrays.fill(gains, BigInteger.ONE);
        for (var recipe : model.recipes) {
            for (K key : recipe.outputs().keySet()) {
                budget.check();
                Integer id = model.ids.get(key);
                if (id != null && !model.external.contains(key))
                    gains[id] = gains[id].max(RecipeCountModel.delta(recipe, key));
            }
            for (int p = 0; p < productionKeys.size(); ++p) {
                budget.check();
                int k = model.keys.size() + p;
                long amount = recipe.executionOutputs().getOrDefault(productionKeys.get(p), 0L);
                gains[k] = gains[k].max(BigInteger.valueOf(amount));
            }
        }
    }

    // Ranking only. No inability to make progress or coordinate estimate is a proof.
    private BigInteger distance(List<BigInteger> marking) {
        BigInteger result = BigInteger.ZERO;
        for (int k = 0; k < goals.length; k++) {
            budget.check();
            BigInteger gap = goals[k].subtract(marking.get(k));
            if (gap.signum() > 0) result = result.max(CheckedAmounts.ceilDiv(gap, gains[k]));
        }
        return result;
    }

    private boolean goal(List<BigInteger> marking) {
        for (int k = 0; k < goals.length; k++) {
            budget.check();
            if (marking.get(k).compareTo(goals[k]) < 0) return false;
        }
        return true;
    }

    private boolean materialGoal(List<BigInteger> marking) {
        for (int k = 0; k < model.keys.size(); k++) {
            budget.check();
            if (marking.get(k).compareTo(goals[k]) < 0) return false;
        }
        return true;
    }

    private boolean projectMaterial() {
        var node = projecting.next();
        if (materialGoal(node.marking())) return finish(Result.UNKNOWN);
        budget.charge(1 + model.keys.size());
        // The discovery snapshots are immutable. A projected key can share
        // its backing vector and numeric entries until validation completes.
        var marking = node.marking().subList(0, model.keys.size());
        if (!projected.containsKey(marking)) {
            if (!retain(192L)) return finish(Result.UNKNOWN);
            projected.put(marking, new Node(marking, null, -1, BigInteger.ZERO, 0));
        }
        if (!projecting.hasNext()) {
            projecting = null;
            reached = projected;
            projected = null;
            initial = initial.subList(0, model.keys.size());
            startValidation();
        }
        return false;
    }

    private boolean finish(Result value) {
        result = value;
        if (value == Result.CLOSED) budget.exportProof(journal -> {
            long cells = (long) model.keys.size() * (2L * model.recipes.size() + 2 + reached.size());
            if (cells > Long.MAX_VALUE / 96 ||
                    !journal.prepare(cells + model.recipes.size() + reached.size(), 96L * cells)) return;
            List<List<BigInteger>> originalInputs = new ArrayList<>(), originalOutputs = new ArrayList<>();
            for (var recipe : model.recipes) {
                originalInputs.add(model.keys.stream().map(key -> model.external.contains(key) ? BigInteger.ZERO : BigInteger.valueOf(recipe.inputs().getOrDefault(key, 0L))).toList());
                originalOutputs.add(model.keys.stream().map(key -> model.external.contains(key) ? BigInteger.ZERO : BigInteger.valueOf(recipe.outputs().getOrDefault(key, 0L))).toList());
            }
            journal.add(new ExecutionProof.Certificate("execution_support:requires_boundary_recipe", ExecutionProof.Kind.FORWARD_BOUNDARY,
                    initial, List.of(Arrays.copyOf(goals, model.keys.size())), originalInputs, originalOutputs, reached.keySet().stream().toList(), exits.stream().boxed().collect(java.util.stream.Collectors.toSet())));
        });
        budget.note("count_support", "result=" + value + "; recipes=" + support.cardinality() + "; states=" + reached.size() +
                "; certified_states=" + certifiedStates + "; exits=" + exits.cardinality() + "; repair=" + repairing + "; work=" + work);
        close();
        return true;
    }

    Result result() {
        return result;
    }

    PlanStep witness() {
        return witness;
    }

    BigInteger[] counts() {
        return result == Result.WITNESS ? counts : null;
    }

    ExactLinearProgram.Constraint cut() {
        return cut;
    }

    @Override
    public void close() {
        pending = null;
        reached = null;
        active = tracing = null;
        if (result != Result.WITNESS) counts = null;
        path = null;
        validating = projecting = null;
        projected = null;
        gains = goals = null;
        initial = null;
        productionKeys = null;
        budget.release(memory);
        memory = 0;
    }
}
