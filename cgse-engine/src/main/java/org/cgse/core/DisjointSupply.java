// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * If each direct supplier consumes d exclusive keys and k batches
 * need all k*d keys, its physical choices form an
 * exact cover. Branch on the least supported free key and remove intersecting
 * recipes by word. Exhaustion requires complete physical suppliers
 * and unreplenishable inputs. Every partial view is positive-only.
 */
final class DisjointSupply<K> implements AutoCloseable {
    private final List<GraphRecipe<K>> sources;
    private final Map<K, Long> stock;
    private final K target;
    private final long output;
    private final PlanningBudget budget;
    private final int batches, arity, columns, words;
    private final int[] keys;
    private final long[] support;
    private final List<Lane> lanes = new ArrayList<>();
    private final List<Lane> idle = new ArrayList<>();
    private Map<K, Integer> ids = new HashMap<>();
    private Iterator<Map.Entry<K, Long>> inputs;
    private int loaded, entry;
    private long memory;
    private GraphCompiler<K> whole;
    private boolean rootAllocated, exhaustedStock;

    // Coverage is optional. A preferred ordering may omit physical rules.
    // Only borrow the actual full list of target producers for this claim.
    void checkScope(GraphCompiler<K> compiler) {
        if (loaded != 0 || entry != 0 || inputs != null || memory == 0)
            throw new IllegalStateException("Scope must precede the first row");
        if (compiler.mode() == GraphMode.FULL && !PlanningInventory.hasWideAmounts(stock) &&
                !stock.containsKey(target) && compiler.catalog() == compiler.verificationCatalog() &&
                compiler.catalog() instanceof GraphRecipeCatalog<K> indexed && indexed.producerIndexAvailable() &&
                indexed.producerIndex().get(target) == sources)
            whole = compiler;
    }

    // A retiring lane can be off-queue. Only a normal, fully drained
    // terminal return can commit its exhaustion.
    boolean exhaustedStock() { return exhaustedStock; }
    private CompletableFuture<?> wave;
    private PlanningScheduler.Slice owner;
    private final AtomicReference<int[]> witness = new AtomicReference<>();

    static <K> DisjointSupply<K> begin(List<GraphRecipe<K>> sources, K target, long amount,
                                        Map<K, Long> stock, PlanningBudget budget) {
        if (sources.size() < 2 || amount < 2) return null;
        var first = sources.get(0);
        int arity = first.inputs().size();
        long output = first.executionOutputs().getOrDefault(target, 0L);
        if (arity < 2 || output <= 0 || output >= amount || first.executionOutputs().size() != 1 ||
                first.hasInputReturns() || !first.configurationInputs().isEmpty()) return null;
        long batches = (amount - 1) / output + 1;
        if (batches > sources.size()) return null;
        long entries = (long) arity * sources.size(), columns = arity * batches;
        int words = ((sources.size() - 1) >>> 6) + 1;
        if (entries > Integer.MAX_VALUE || columns * words > Integer.MAX_VALUE) return null;
        long bytes = 1024 + entries * 4 + columns * (160 + 8L * words) + batches * 16;
        if (!budget.tryReserveSpare(bytes)) return null;
        return new DisjointSupply<>(sources, target, output, stock, budget, (int) batches, arity, words, bytes);
    }

    private DisjointSupply(List<GraphRecipe<K>> sources, K target, long output,
                           Map<K, Long> stock, PlanningBudget budget, int batches, int arity,
                           int words, long bytes) {
        this.sources = sources;
        this.target = target;
        this.output = output;
        this.stock = stock;
        this.budget = budget;
        this.batches = batches;
        this.arity = arity;
        this.words = words;
        memory = bytes;
        columns = batches * arity;
        keys = new int[sources.size() * arity];
        support = new long[columns * words];
    }

    private boolean load() {
        do {
            budget.check();
            if (inputs == null) {
                var recipe = sources.get(loaded);
                if (recipe.inputs().size() != arity || recipe.executionOutputs().size() != 1 ||
                        recipe.executionOutputs().getOrDefault(target, 0L) != output ||
                        recipe.hasInputReturns() || !recipe.configurationInputs().isEmpty()) return false;
                inputs = recipe.inputs().entrySet().iterator();
            } else {
                var input = inputs.next();
                if (whole != null) {
                    budget.operation(PlanningBudget.Operation.SCAN, 64);
                    if (whole.hasVerificationProducer(input.getKey())) whole = null;
                }
                long have = stock.getOrDefault(input.getKey(), 0L), cost = input.getValue();
                if (have < cost || have - cost >= cost) return false;
                int column = ids.computeIfAbsent(input.getKey(), ignored -> ids.size());
                if (column >= columns) return false;
                keys[entry++] = column;
                support[column * words + (loaded >>> 6)] |= 1L << loaded;
                if (!inputs.hasNext()) { loaded++; inputs = null; }
            }
        } while (loaded < sources.size() && budget.continueTurn());
        if (loaded == sources.size()) {
            if (ids.size() != columns) return false;
            ids = null;
            memory -= columns * 160L;
            budget.release(columns * 160L);
        }
        return true;
    }

    // Each worker owns its reversible stack until the whole wave drains.
    private final class Lane {
        final long[] rows = new long[(batches + 1) * words];
        final boolean[] used = new boolean[columns];
        final int[] choice = new int[batches], column = new int[batches], cursor = new int[batches];
        int depth, floor, frontier;
        int pivot, word, count, best = -1, minimum = Integer.MAX_VALUE;

        Lane() {
            Arrays.fill(rows, 0, words, -1L);
            column[0] = -1;
        }

        // Retain a partial root or child pivot across visits. Each
        // comparison pays for the inspected column and mask before use.
        boolean select() {
            do {
                if (word == 0) {
                    budget.operation(PlanningBudget.Operation.SCAN, 64);
                    if (used[pivot]) {
                        pivot++;
                        continue;
                    }
                }
                int end = Math.min(words, word + Long.SIZE);
                budget.operations(PlanningBudget.Operation.SCAN, 64, end - word);
                while (word < end) {
                    count += Long.bitCount(rows[depth * words + word] & support[pivot * words + word]);
                    word++;
                }
                if (word < words && count < minimum) return false;
                if (count < minimum) {
                    minimum = count;
                    best = pivot;
                    if (count <= 1) {
                        if (frontier == depth) frontier++;
                        break;
                    }
                }
                word = count = 0;
                pivot++;
            } while (pivot < columns && !budget.yieldRequested());
            if (pivot < columns && minimum > 1) return false;
            column[depth] = best;
            cursor[depth] = 0;
            pivot = word = count = 0;
            minimum = Integer.MAX_VALUE;
            best = -1;
            return true;
        }

        int next(int level, int key, int from) {
            for (int j = from >>> 6; j < words; j++) {
                budget.operation(PlanningBudget.Operation.SCAN, 64);
                long mask = rows[level * words + j] & support[key * words + j];
                if (j == (from >>> 6)) mask &= -1L << from;
                if (mask != 0) return (j << 6) + Long.numberOfTrailingZeros(mask);
            }
            return -1;
        }

        void visit() {
            if (column[depth] < 0 && !select()) return;
            int row = next(depth, column[depth], cursor[depth]);
            if (row < 0) {
                if (depth == floor) depth = -1;
                else {
                    depth--;
                    frontier = Math.min(frontier, depth);
                    budget.operations(PlanningBudget.Operation.SCAN, 64, arity);
                    int first = choice[depth] * arity;
                    for (int i = first; i < first + arity; i++) used[keys[i]] = false;
                }
                return;
            }
            cursor[depth] = row + 1;
            choice[depth] = row;
            if (depth + 1 == batches) {
                witness.compareAndSet(null, choice);
                return;
            }
            int dest = (depth + 1) * words;
            budget.operations(PlanningBudget.Operation.SCAN, 64, words);
            System.arraycopy(rows, dest - words, rows, dest, words);
            int first = row * arity;
            for (int i = first; i < first + arity; i++) {
                int key = keys[i];
                used[key] = true;
                budget.operations(PlanningBudget.Operation.SCAN, 64, words);
                for (int j = 0; j < words; j++) rows[dest + j] &= ~support[key * words + j];
            }
            column[++depth] = -1;
        }

        // A cursor partitions the pivot rows into a visited prefix and an
        // untouched suffix. The donor keeps its current subtree. A receiver
        // owns the entire suffix at this level, never the parent's siblings.
        void share() {
            while (frontier < depth) {
                int at = frontier;
                int row = next(at, column[at], cursor[at]);
                if (row < 0) {
                    frontier++;
                    continue;
                }
                var receiver = workspace();
                if (receiver == null) return;
                // A single row mask suffices. Recreate the prefix marking
                // from chosen rows instead of copying ancestor search frames.
                budget.operations(PlanningBudget.Operation.SCAN, 64, words);
                budget.operations(PlanningBudget.Operation.SCAN, 64, columns);
                budget.operations(PlanningBudget.Operation.SCAN, 64, at);
                budget.operations(PlanningBudget.Operation.SCAN, 64, at * arity);
                System.arraycopy(rows, at * words, receiver.rows, at * words, words);
                System.arraycopy(choice, 0, receiver.choice, 0, at);
                Arrays.fill(receiver.used, false);
                for (int i = 0; i < at; i++) {
                    int first = choice[i] * arity;
                    for (int j = first; j < first + arity; j++) receiver.used[keys[j]] = true;
                }
                receiver.depth = receiver.floor = receiver.frontier = at;
                receiver.column[at] = column[at];
                receiver.cursor[at] = row;
                cursor[at] = sources.size();
                frontier++;
                lanes.add(receiver);
                return;
            }
        }

        boolean run(PlanningScheduler.Slice slice, boolean canShare) {
            long start = budget.serviceTicks();
            do {
                if (witness.get() != null) return true;
                visit();
                // Give idle workers an early chance at a sibling.
                if (canShare && frontier < depth) break;
            } while (depth >= 0 && (slice == null ? budget.continueTurn() :
                    !budget.yieldRequested() && budget.serviceSince(start) < slice.workerQuantum()));
            return depth < 0;
        }
    }

    private Lane workspace() {
        if (!idle.isEmpty()) return idle.remove(idle.size() - 1);
        long bytes = 1024L + columns + batches * 12L + (batches + 1L) * words * 8;
        if (!budget.tryReserveSpare(bytes)) return null;
        memory += bytes;
        return new Lane();
    }

    private void rebalance(int width) {
        // Only a drained owner may touch a lane. If no receiver fits,
        // the original cursor retains all unvisited alternatives.
        for (int i = 0, donors = lanes.size(); i < donors && lanes.size() < width; i++) {
            var donor = lanes.get(i);
            if (donor.frontier >= donor.depth) continue;
            donor.share();
        }
    }

    boolean drain() {
        if (wave == null) return true;
        if (!wave.isDone()) return false;
        wave.join();
        wave = null;
        owner = null;
        for (int i = lanes.size() - 1; i >= 0; i--)
            if (lanes.get(i).depth < 0) idle.add(lanes.remove(i));
        return true;
    }

    boolean step(PlanningScheduler.Slice slice) {
        try {
            boolean done = advance(slice);
            if (done && whole != null && loaded == sources.size() && witness.get() == null && wave == null) {
                // Every key can occur at most once. Too few distinct keys
                // are sufficient by themselves. Otherwise require the root.
                exhaustedStock = ids != null ? ids.size() < columns : rootAllocated && lanes.isEmpty();
            }
            return done;
        } catch (RuntimeException | Error failure) {
            whole = null;
            throw failure;
        }
    }

    private boolean advance(PlanningScheduler.Slice slice) {
        if (ids != null) {
            if (!load()) return true;
            if (ids != null) return false;
            var first = workspace();
            if (first == null) return true;
            lanes.add(first);
            rootAllocated = true;
            return false;
        }
        if (!drain()) return false;
        if (lanes.isEmpty() || witness.get() != null) return true;
        int workers = slice == null ? 1 : slice.parallelism();
        // Even a serial request can alternate the root subtree with
        // its complement, drawing both from the same reversible stack.
        int width = Math.max(2, workers);
        rebalance(width);
        boolean canShare = lanes.size() < width;
        if (lanes.size() > 1 && lanes.size() <= workers) {
            var tasks = new ArrayList<Supplier<Boolean>>(lanes.size());
            for (var lane : lanes) tasks.add(() -> lane.run(slice, canShare));
            owner = slice;
            wave = slice.fork(PlanningBudget.Phase.SOLVE, tasks);
        } else {
            var lane = lanes.remove(0);
            if (!lane.run(slice, canShare)) lanes.add(lane);
        }
        return wave == null && (witness.get() != null || lanes.isEmpty());
    }

    CompletableFuture<?> waitingFor() {
        return wave == null ? null : wave.thenApply(ignored -> null);
    }

    List<GraphRecipe<K>> selection() {
        var solution = witness.get();
        if (solution == null) return List.of();
        var result = new ArrayList<GraphRecipe<K>>(batches);
        for (int row : solution) {
            budget.check();
            result.add(sources.get(row));
        }
        return result;
    }

    @Override public void close() {
        long bytes = memory;
        memory = 0;
        if (bytes != 0 && wave != null) owner.releaseAfter(wave, () -> budget.release(bytes));
        else budget.release(bytes);
    }
}
