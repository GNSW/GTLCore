// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;

/** Positive ranking labels. Missing labels mean unknown and never prune a source. */
final class GraphSourceRanking<K> implements AutoCloseable {
    private final GraphCompiler<K> compiler;
    private final PlanningBudget budget;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final K target;
    private final boolean force, local, quantitative;

    private record Label(int depth, double cost, boolean growing) {}
    private Map<K, Label> labels = new HashMap<>();
    private long memory, scratch;

    // A local view visits the backward cone up to stock. A global view can
    // borrow the compiler's existing (full or consumers-only) adjacency.
    private Deque<K> frontier = new ArrayDeque<>();
    private Set<K> visited = new HashSet<>();
    private Set<String> seen = new HashSet<>();
    private List<GraphRecipe<K>> recipes;
    private Iterator<GraphRecipe<K>> discovering;
    private GraphSourceIndex.Builder<K> building;
    private GraphSourceIndex<K> index;
    private GraphCatalogIndex<K> catalog;
    private int[] pending;
    private int head, tail;
    private int first;
    private int[] missing;
    private boolean indexed, repricing, done;

    private GraphSourceRanking(GraphCompiler<K> compiler, Map<K, Long> stock, Set<K> external, K target,
                               boolean force, PlanningBudget budget, boolean local, boolean quantitative) {
        this.compiler = compiler;
        this.stock = stock;
        this.external = external;
        this.target = target;
        this.force = force;
        this.budget = budget;
        this.local = local;
        this.quantitative = quantitative;
        if (local) {
            recipes = new ArrayList<>();
            frontier.add(target);
            visited.add(target);
        } else {
            recipes = compiler.catalog();
            catalog = compiler.catalogIndex();
            if (catalog == null) index = compiler.sourceIndex();
        }
    }

    static <K> GraphSourceRanking<K> create(GraphCompiler<K> compiler, Map<K, Long> stock,
                                            Set<K> external, K target, boolean force, PlanningBudget budget) {
        return create(compiler, stock, external, target, force, budget, false, false);
    }

    static <K> GraphSourceRanking<K> createQuantitative(GraphCompiler<K> compiler, Map<K, Long> stock,
                                                        Set<K> external, K target, boolean force, PlanningBudget budget) {
        return create(compiler, stock, external, target, force, budget, false, true);
    }

    static <K> GraphSourceRanking<K> createLocal(GraphCompiler<K> compiler, Map<K, Long> stock,
                                                 Set<K> external, K target, boolean force, PlanningBudget budget) {
        return create(compiler, stock, external, target, force, budget, true, false);
    }

    private static <K> GraphSourceRanking<K> create(GraphCompiler<K> compiler, Map<K, Long> stock,
                                                    Set<K> external, K target, boolean force, PlanningBudget budget,
                                                    boolean local, boolean quantitative) {
        var result = new GraphSourceRanking<>(compiler, stock, external, target, force, budget, local, quantitative);
        if (!budget.tryReserve(1024)) return null;
        result.memory = 1024;
        return result;
    }

    /** Each owner visits the shared cursor serially. All state needed on a
     * later worker belongs to the cursor, including incomplete adjacency. */
    boolean step() {
        if (done) return true;
        budget.checkpoint();
        if (!indexed) {
            if (discovering != null || !frontier.isEmpty()) return discover();
            if (index == null && catalog == null) {
                if (building == null) building = new GraphSourceIndex.Builder<>(recipes, budget);
                if (!building.step()) return false;
                index = building.result();
                building.close();
                building = null;
                if (index == null) return finish();
                if (!local) compiler.rememberSourceIndex(index);
            }
            indexed = true;
        }
        // Count initially unfunded input incidences before propagating.
        // A material can wake a consumer only once. In particular, a
        // self-amplifier cannot schedule another visit just by lowering
        // its own estimated unit price.
        if (missing == null) {
            // A recipe enters the worklist only on its unique transition
            // to zero missing inputs, including initially funded recipes.
            if (!temporary(512L + 8L * recipes.size() + (index == null ? 0 : index.bytes))) return finish();
            missing = new int[recipes.size()];
            pending = new int[recipes.size()];
        }
        if (first < recipes.size()) {
            int id = first++;
            if (repricing && missing[id] == 0) return propagate(id);
            scan();
            if (repricing) return false;
            for (var input : recipes.get(id).inputs().entrySet()) {
                scan();
                if (!funded(input.getKey(), input.getValue(), null)) missing[id]++;
            }
            if (missing[id] == 0) pending[tail++] = id;
            return false;
        }
        if (head < tail) return propagate(pending[head++]);
        if (repricing) return finish();

        // Once every reachable supplier is known, price its alternatives
        // against that same closure. Prices order trials only.
        repricing = true;
        first = 0;
        return false;
    }

    private boolean discover() {
        budget.check();
        if (discovering == null || !discovering.hasNext()) {
            discovering = null;
            if (!frontier.isEmpty()) {
                var key = frontier.removeFirst();
                if (!seeded(key) || force && target.equals(key)) discovering = compiler.producers(key).iterator();
            }
            return false;
        }
        var source = discovering.next();
        if (seen.contains(source.id())) return false;
        if (!temporary(128)) return finish();
        seen.add(source.id());
        recipes.add(source);
        for (K input : source.inputs().keySet()) {
            budget.check();
            if (visited.contains(input) || seeded(input)) continue;
            if (!temporary(128)) return finish();
            visited.add(input);
            frontier.addLast(input);
        }
        return false;
    }

    /** An improved label wakes only its consumers. A price path with more
     * firings in series than recipes necessarily repeats a recipe. Do not
     * chase an amplifying cycle toward a zero price forever. Reachability
     * and starter eligibility are independent of this heuristic price. */
    private boolean propagate(int id) {
        scan();
        var recipe = recipes.get(id);
        int depth = 0;
        double price = 0;
        for (var input : recipe.inputs().entrySet()) {
            scan();
            K key = input.getKey();
            var label = labels.get(key);
            if (!funded(key, input.getValue(), label)) return false;
            if (!seeded(key)) depth = Math.max(depth, label.depth());
            price += input.getValue() * cost(key, label);
        }
        for (var output : recipe.executionOutputs().entrySet()) {
            scan();
            K key = output.getKey();
            if (external.contains(key)) continue;
            Label old = labels.get(key);
            int nextDepth = seeded(key) ? 0 : depth + 1;
            if (old != null) nextDepth = Math.min(nextDepth, old.depth());
            long consumed = recipe.inputs().getOrDefault(key, 0L) - recipe.configurationInputs().getOrDefault(key, 0L)
                    + recipe.reusableInputs().getOrDefault(key, 0L);
            boolean growing = quantitative && (old != null && old.growing() || recipe.outputs().getOrDefault(key, 0L) > consumed);
            double previous = cost(key, old);
            double unit = price / output.getValue();
            boolean cheaper = unit < previous * (1 - 1e-9);
            if (!cheaper && (old != null ? old.depth() == nextDepth && growing == old.growing() : nextDepth == 0 && !growing))
                continue;
            if (old == null) {
                if (!budget.tryReserve(192)) return finish();
                memory += 192;
            }
            labels.put(key, new Label(nextDepth, cheaper ? unit : previous, growing));
            if (repricing) continue;
            if (quantitative ? !growing || old != null && old.growing() : seeded(key) || old != null) continue;
            var consumers = index == null ? catalog.consumers(key) : index.consumers.get(key);
            if (consumers == null) continue;
            for (int next : consumers) {
                scan();
                // Only a port counted above needs this wake-up. Stock can
                // satisfy a smaller port of the same key from the start.
                if (quantitative && funded(key, recipes.get(next).inputs().get(key), null)) continue;
                if (--missing[next] == 0) pending[tail++] = next;
            }
        }
        return false;
    }

    private boolean seeded(K key) {
        return external.contains(key) || !(local && force && target.equals(key)) && stock.getOrDefault(key, 0L) > 0;
    }

    private boolean funded(K key, long amount, Label label) {
        if (external.contains(key)) return true;
        if (quantitative) return stock.getOrDefault(key, 0L) >= amount || label != null && label.growing();
        return seeded(key) || label != null;
    }

    private double cost(K key, Label label) {
        if (external.contains(key)) return 0;
        if (label != null) return label.cost();
        return seeded(key) ? 1.0 / stock.get(key) : Double.POSITIVE_INFINITY;
    }

    private void scan() {
        budget.operation(PlanningBudget.Operation.SCAN, 1);
    }

    private boolean temporary(long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        scratch += bytes;
        return true;
    }

    private boolean finish() {
        done = true;
        if (building != null) building.close();
        building = null;
        missing = null;
        recipes = null;
        index = null;
        catalog = null;
        discovering = null;
        // Ranking labels may outlive the scan by many turns. Drop the
        // table storage as well as its entries before refunding scratch.
        frontier = null; seen = null; visited = null; pending = null;
        budget.release(scratch);
        scratch = 0;
        return true;
    }

    record Score(boolean productive, double cost, double depth) implements Comparable<Score> {
        @Override public int compareTo(Score other) {
            int viable = Boolean.compare(other.productive, productive);
            if (viable != 0) return viable;
            int price = Double.compare(cost, other.cost);
            return price != 0 ? price : Double.compare(depth, other.depth);
        }
    }

    Score score(K key, GraphRecipe<K> recipe, boolean byCost, long needed, boolean batches) {
        if (!done) throw new IllegalStateException("Unfinished ranking");
        long gain = recipe.executionOutputs().getOrDefault(key, 0L) - recipe.inputs().getOrDefault(key, 0L);
        long output = Math.max(1, gain);
        long runs = needed / output + (needed % output == 0 ? 0 : 1);
        double score = 0, depth = 0;
        for (var input : recipe.inputs().entrySet()) {
            budget.check();
            var k = input.getKey();
            var label = labels.get(k);
            if (!funded(k, input.getValue(), label)) {
                score = depth = Double.POSITIVE_INFINITY;
                break;
            }
            int d = seeded(k) ? 0 : label.depth();
            depth += d;
            score += batches ? runs * (double) input.getValue() * cost(k, label) :
                    byCost ? input.getValue() * cost(k, label) : d;
        }
        if (!batches && byCost) score /= local ? recipe.outputs().getOrDefault(key, 1L) : output;
        return new Score(batches ? gain > 0 : local || gain > 0, score, !batches && local ? 0 : depth);
    }

    long retainedBytes() { return memory + scratch; }

    @Override public void close() {
        if (!done) finish();
        labels = null;
        budget.release(memory);
        memory = 0;
    }
}
