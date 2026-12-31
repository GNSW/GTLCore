// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Exact, bounded weighted hitting sets for soft cores; costs never pass through floating point. */
final class CountHittingSet implements AutoCloseable {

    private record Node(long chosen, long excluded, BigInteger cost, BigInteger bound) {}

    private static final class Component {

        final List<Long> cores;
        final Deque<Node> open = new ArrayDeque<>();
        long best;
        BigInteger cost, lower = BigInteger.ZERO;
        boolean seeded;

        Component(List<Long> cores, long best, BigInteger cost) {
            this.cores = cores;
            this.best = best;
            this.cost = cost;
            open.push(new Node(0, 0, BigInteger.ZERO, BigInteger.ZERO));
        }
    }

    private final PlanningBudget budget;
    private final BigInteger[] weights;
    private final List<Component> components = new ArrayList<>();
    private long memory, work, branches, bounds;
    private int current;
    private boolean ready, complete, infeasible, optimal;
    private int[] representative;
    private int originalWidth;

    /**
     * A positive unit-cost cover only needs one selector per distinct, nonempty
     * incidence column. Every original cover maps to a no-more-expensive cover
     * of these rows, and each compact cover lifts with exactly the same cost.
     * Equivalence is local to this set of clauses, never to the seed choices.
     */
    static CountHittingSet unitCosts(List<BitSet> input, int width, PlanningBudget budget) {
        if (width <= 64) return units(input, width, budget);
        int rows = input.size();
        int end = 0;
        long words = 0;
        for (var bits : input) {
            budget.check();
            if (bits.length() > width) throw new IllegalArgumentException("Hitting-set element outside domain");
            end = Math.max(end, bits.length());
            words += (bits.length() + 63L) / 64;
        }
        long span = (end + 63L) / 64;
        // Refine blocks of selectors with word operations on whole supports.
        // Every pair left in a block after row r has identical membership
        // in rows 0..r. Never charge or store a dense choices-by-cuts matrix.
        long retained = 384L + 8L * width;
        long bytes = retained + 8192L + 128L * rows + 8L * 65 * span;
        if (!budget.tryReserveSpare(bytes)) return null;
        try {
            budget.charge(words + 2 * span);
            var active = new BitSet(end);
            for (var row : input) active.or(row);
            int n = active.cardinality();
            int[] ids;
            if (n <= 64) {
                long cost = (rows + 1L) * n + span;
                budget.charge(cost);
                ids = new int[n];
                for (int i = 0, id = -1; i < n; i++) ids[i] = id = active.nextSetBit(id + 1);
            } else {
                var blocks = new ArrayList<BitSet>(64);
                blocks.add(active);
                var match = new BitSet(end);
                for (var row : input) {
                    int before = blocks.size();
                    long cost = (5 * span + 1) * before;
                    budget.charge(cost);
                    for (int i = 0; i < before; i++) {
                        var part = blocks.get(i);
                        if (!part.intersects(row)) continue;
                        match.clear();
                        match.or(part);
                        match.and(row);
                        if (part.equals(match)) continue;
                        if (blocks.size() == 64) return null;
                        part.andNot(row);
                        blocks.add(match);
                        match = new BitSet(end);
                    }
                }
                n = blocks.size();
                long cost = n * (rows + span);
                budget.charge(cost);
                ids = new int[n];
                for (int i = 0; i < n; i++) ids[i] = blocks.get(i).nextSetBit(0);
            }
            var reduced = new ArrayList<BitSet>(rows);
            for (var row : input) {
                var bits = new BitSet(n);
                for (int j = 0; j < n; j++) if (row.get(ids[j])) bits.set(j);
                reduced.add(bits);
            }
            budget.note("count_hitting_set_projection", "columns=" + width + "->" + n + "; rows=" + rows);
            var result = units(reduced, n, budget);
            result.representative = ids;
            result.originalWidth = width;
            result.memory += retained;
            bytes -= retained;
            return result;
        } finally {
            budget.release(bytes);
        }
    }

    private static CountHittingSet units(List<BitSet> input, int width, PlanningBudget budget) {
        var weights = new BigInteger[width];
        Arrays.fill(weights, BigInteger.ONE);
        return new CountHittingSet(input, weights, budget);
    }

    CountHittingSet(List<BitSet> input, BigInteger[] weights, PlanningBudget budget) {
        this.weights = weights.clone();
        this.budget = budget;
        // One long represents the selectors of a row. Rows themselves
        // are independent entries and do not consume bits in that word.
        if (weights.length > Long.SIZE) {
            complete = true;
            return;
        }
        for (var w : weights) if (w == null || w.signum() <= 0) throw new IllegalArgumentException("Nonpositive hitting-set weight");
        long bytes = 4096L + 2048L * weights.length + 256L * input.size();
        if (!budget.tryReserveSpare(bytes)) {
            complete = true;
            return;
        }
        memory = bytes;
        try {
            var levels = new TreeMap<Integer, Set<Long>>();
            for (var bits : input) {
                charge();
                if (bits.length() > weights.length) throw new IllegalArgumentException("Hitting-set element outside domain");
                if (bits.isEmpty()) {
                    infeasible = true;
                    complete = true;
                    return;
                }
                long core = bits.toLongArray()[0];
                levels.computeIfAbsent(Long.bitCount(core), ignored -> new LinkedHashSet<>()).add(core);
            }
            var cores = new ArrayList<Long>();
            var anchored = new HashMap<Integer, List<Long>>();
            for (var level : levels.values()) {
                // Strict subsets are shorter and contain some selector in
                // this candidate. Index them by one such selector. Equal
                // cardinalities only need the duplicate check above.
                int start = cores.size();
                candidates:
                for (long core : level) {
                    if (start != 0) for (long bits = core; bits != 0; bits &= bits - 1) {
                        budget.operation(PlanningBudget.Operation.SCAN, 0);
                        var smaller = anchored.get(Long.numberOfTrailingZeros(bits));
                        if (smaller == null) continue;
                        for (long old : smaller) {
                            budget.operation(PlanningBudget.Operation.SCAN, 0);
                            if ((old & core) == old) continue candidates;
                        }
                    }
                    cores.add(core);
                }
                // Preserve reverse registration order among equally narrow
                // supports, as in the previous component traversal.
                budget.operations(PlanningBudget.Operation.SCAN, 0, cores.size() - start);
                Collections.reverse(cores.subList(start, cores.size()));
                for (int i = start; i < cores.size(); i++) {
                    long core = cores.get(i);
                    anchored.computeIfAbsent(Long.numberOfTrailingZeros(core), ignored -> new ArrayList<>()).add(core);
                }
            }
            // Components share selectors, independent of recipe SCCs.
            var parent = IndexForest.singletons(weights.length);
            for (long core : cores) {
                int root = IndexForest.root(parent, Long.numberOfTrailingZeros(core));
                for (long rest = core & (core - 1); rest != 0; rest &= rest - 1) {
                    budget.operation(PlanningBudget.Operation.SCAN, 0);
                    parent[IndexForest.root(parent, Long.numberOfTrailingZeros(rest))] = root;
                }
            }
            var groups = new LinkedHashMap<Integer, List<Long>>();
            for (long core : cores) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                int root = IndexForest.root(parent, Long.numberOfTrailingZeros(core));
                groups.computeIfAbsent(root, ignored -> new ArrayList<>()).add(core);
            }
            for (var group : groups.values()) {
                long union = 0;
                for (long core : group) union |= core;
                components.add(new Component(List.copyOf(group), union, cost(union)));
            }
            ready = true;
            if (components.isEmpty()) optimal = complete = true;
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    boolean step() {
        if (complete) return true;
        charge();
        Component part = components.get(current);
        if (!part.seeded) {
            long greedy = 0;
            while (true) {
                int next = choose(part, greedy, 0, -1L);
                if (next < 0) break;
                greedy |= 1L << next;
            }
            improve(part, greedy, cost(greedy));
            part.seeded = true;
        }
        Node node = part.open.peek();
        long chosen = node.chosen, excluded = node.excluded;
        BigInteger cost = node.cost;
        boolean dead = false;
        for (long core : part.cores) {
            charge();
            if ((core & chosen) != 0) continue;
            long rest = core & ~excluded;
            if (rest == 0) {
                dead = true;
                break;
            }
            if (Long.bitCount(rest) == 1) {
                chosen |= rest;
                cost = cost.add(weights[Long.numberOfTrailingZeros(rest)]);
            }
        }
        long branch = 0;
        if (!dead && cost.compareTo(part.cost) < 0) {
            for (long core : part.cores) {
                charge();
                if ((core & chosen) != 0) continue;
                long rest = core & ~excluded;
                if (branch == 0 || Long.bitCount(rest) < Long.bitCount(branch)) branch = rest;
            }
            if (branch == 0) improve(part, chosen, cost);
        }
        BigInteger bound = node.bound;
        int id = -1;
        if (!dead && branch != 0 && cost.compareTo(part.cost) < 0) {
            bound = bound.max(cost.add(packing(part, chosen, excluded)));
            if (bound.compareTo(part.cost) < 0) {
                id = choose(part, chosen, excluded, branch);
                if (id < 0) throw new IllegalStateException("No uncovered hitting-set element");
            }
        }
        // Keep the current node on the frontier until all metered work is
        // done, so interruption cannot accidentally certify a closed tree.
        part.open.pop();
        if (id >= 0) {
            long bit = 1L << id;
            part.open.push(new Node(chosen, excluded | bit, cost, bound));
            part.open.push(new Node(chosen | bit, excluded, cost.add(weights[id]), bound));
            branches++;
        }
        part.lower = part.cost;
        for (Node pending : part.open) part.lower = part.lower.min(pending.bound);
        // The lower bound is the minimum over the remaining tree,
        // capped by the verified incumbent. Equality closes this
        // component, including when the tree has just become empty.
        if (part.lower.equals(part.cost) && ++current == components.size()) {
            optimal = true;
            return finish("optimal");
        }
        return false;
    }

    /** A feasible dual packing, with independently recomputed capacity checks. */
    private BigInteger packing(Component part, long chosen, long excluded) {
        var remaining = weights.clone();
        var amounts = new ArrayList<BigInteger>();
        var sets = new ArrayList<Long>();
        for (long core : part.cores) {
            charge();
            if ((core & chosen) != 0) continue;
            long rest = core & ~excluded;
            BigInteger amount = null;
            for (long bits = rest; bits != 0; bits &= bits - 1) {
                charge();
                var value = remaining[Long.numberOfTrailingZeros(bits)];
                amount = amount == null ? value : amount.min(value);
                if (amount.signum() == 0) break;
            }
            if (amount == null) throw new IllegalStateException("Empty uncovered core");
            // An exhausted selector leaves no dual capacity to price or replay.
            if (amount.signum() == 0) continue;
            for (long bits = rest; bits != 0; bits &= bits - 1) {
                charge();
                int id = Long.numberOfTrailingZeros(bits);
                remaining[id] = remaining[id].subtract(amount);
            }
            sets.add(rest);
            amounts.add(amount);
        }
        BigInteger total = BigInteger.ZERO;
        var used = new BigInteger[weights.length];
        Arrays.fill(used, BigInteger.ZERO);
        for (int j = 0; j < sets.size(); j++) {
            BigInteger amount = amounts.get(j);
            if (amount.signum() < 0) throw new IllegalStateException("Negative core packing");
            total = total.add(amount);
            for (long bits = sets.get(j); bits != 0; bits &= bits - 1) {
                charge();
                int id = Long.numberOfTrailingZeros(bits);
                used[id] = used[id].add(amount);
                if (used[id].compareTo(weights[id]) > 0) throw new IllegalStateException("Core packing exceeds objective capacity");
            }
        }
        bounds++;
        return total;
    }

    private int choose(Component part, long chosen, long excluded, long allowed) {
        int[] cover = new int[weights.length];
        for (long core : part.cores) {
            charge();
            if ((core & chosen) != 0) continue;
            for (long bits = core & ~excluded & allowed; bits != 0; bits &= bits - 1) {
                charge();
                cover[Long.numberOfTrailingZeros(bits)]++;
            }
        }
        int best = -1;
        for (int i = 0; i < cover.length; i++) if (cover[i] > 0 && (best < 0 ||
                weights[i].multiply(BigInteger.valueOf(cover[best])).compareTo(weights[best].multiply(BigInteger.valueOf(cover[i]))) < 0))
            best = i;
        return best;
    }

    private boolean uncovered(Component part, long chosen) {
        for (long core : part.cores) {
            charge();
            if ((core & chosen) == 0) return true;
        }
        return false;
    }

    private BigInteger cost(long chosen) {
        BigInteger result = BigInteger.ZERO;
        for (long bits = chosen; bits != 0; bits &= bits - 1) {
            charge();
            result = result.add(weights[Long.numberOfTrailingZeros(bits)]);
        }
        return result;
    }

    private void improve(Component part, long chosen, BigInteger cost) {
        if (cost.compareTo(part.cost) < 0) {
            if (uncovered(part, chosen)) throw new IllegalStateException("Invalid hitting-set incumbent");
            part.best = chosen;
            part.cost = cost;
        }
    }

    private void charge() {
        budget.check();
        work++;
    }

    private boolean finish(String detail) {
        complete = true;
        budget.note("count_hitting_set", detail + "; components=" + components.size() + "; branches=" + branches +
                "; packing_bounds=" + bounds + "; lower=" + lowerBound() + "; cost=" + cost() + "; work=" + work);
        return true;
    }

    BigInteger[] counts() {
        if (!ready || infeasible) return null;
        long chosen = 0;
        for (var part : components) chosen |= part.best;
        if (representative != null) {
            var result = new BigInteger[originalWidth];
            Arrays.fill(result, BigInteger.ZERO);
            for (long rest = chosen; rest != 0; rest &= rest - 1)
                result[representative[Long.numberOfTrailingZeros(rest)]] = BigInteger.ONE;
            return result;
        }
        var result = new BigInteger[weights.length];
        for (int i = 0; i < result.length; i++) result[i] = (chosen & 1L << i) == 0 ? BigInteger.ZERO : BigInteger.ONE;
        return result;
    }

    BigInteger cost() {
        if (!ready || infeasible) return null;
        return components.stream().map(c -> c.cost).reduce(BigInteger.ZERO, BigInteger::add);
    }

    BigInteger lowerBound() {
        return ready ? components.stream().map(c -> c.lower).reduce(BigInteger.ZERO, BigInteger::add) : BigInteger.ZERO;
    }

    boolean optimal() {
        return optimal;
    }

    boolean infeasible() {
        return infeasible;
    }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
    }
}
