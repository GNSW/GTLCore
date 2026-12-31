// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Exact multiple-choice packing relaxation with interchangeable-bin state dominance. */
final class CountBinPackingSearch implements AutoCloseable {

    private record Node(int depth, int[] room, long profit, Node parent, int bin) {}

    private record State(int depth, List<Integer> room) {}

    private record Item(int weight, long profit, int[] variables) {}

    private final List<ExactLinearProgram.Constraint> original;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final Deque<Node> open = new ArrayDeque<>();
    private final Map<State, Long> reached = new LinkedHashMap<>();
    private Item[] items;
    private long goal, work, memory, nodes, dominated;
    private boolean complete, infeasible;
    private BigInteger[] counts;

    CountBinPackingSearch(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                          BigInteger[] upper, PlanningBudget budget) {
        original = rows;
        this.lower = lower;
        this.upper = upper;
        this.budget = budget;
        // Inspect the variable domains using just the mask. Charging a
        // matrix here can evict an unrelated paused search on rejection.
        long mask = 64L + 8L * ((lower.length + 63L) >>> 6);
        if (!budget.tryReserve(mask)) {
            complete = true;
            return;
        }
        memory = mask;
        try {
            prepare(rows);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private void prepare(List<ExactLinearProgram.Constraint> source) {
        BitSet free = new BitSet(lower.length);
        for (int i = 0; i < lower.length; i++) {
            charge();
            if (upper[i] == null || upper[i].compareTo(lower[i]) < 0 ||
                    !upper[i].equals(lower[i]) && (!lower[i].equals(BigInteger.ZERO) || !upper[i].equals(BigInteger.ONE))) {
                finish(false, "unsupported_domain");
                return;
            }
            if (!upper[i].equals(lower[i])) free.set(i);
        }
        long entries = 0;
        for (var row : source) {
            charge();
            entries += row.terms().size();
            if (entries > (Long.MAX_VALUE - 8192L - 1024L * lower.length - 256L * source.size()) / 384) {
                complete = true;
                return;
            }
        }
        long bytes = 8192L + 1024L * lower.length + 256L * source.size() + 384L * entries;
        if (!budget.tryReserve(bytes - memory)) {
            complete = true;
            return;
        }
        memory = bytes;
        List<ExactLinearProgram.Constraint> rows = new ArrayList<>();
        for (var row : source) {
            BigInteger bound = row.upper();
            Map<Integer, BigInteger> terms = new TreeMap<>();
            for (var term : row.terms().entrySet()) {
                charge();
                if (free.get(term.getKey())) {
                    if (term.getValue().signum() != 0) terms.put(term.getKey(), term.getValue());
                } else bound = bound.subtract(term.getValue().multiply(lower[term.getKey()]));
            }
            if (terms.isEmpty()) {
                if (bound.signum() < 0) {
                    finish(true, "constant_conflict");
                    return;
                }
            } else rows.add(CountReduction.normalize(new ExactLinearProgram.Constraint(terms, bound)));
        }
        // Disjoint at-most-one rows describe complete item choices. A singleton
        // fallback would be sound, but declines here to keep this strategy small.
        int[] owner = new int[lower.length];
        Arrays.fill(owner, -1);
        List<List<Integer>> groups = new ArrayList<>();
        for (var row : rows) {
            charge();
            if (!row.upper().equals(BigInteger.ONE) || row.terms().size() < 2 ||
                    row.terms().values().stream().anyMatch(v -> !v.equals(BigInteger.ONE)) ||
                    row.terms().keySet().stream().anyMatch(id -> owner[id] >= 0))
                continue;
            int id = groups.size();
            List<Integer> members = new ArrayList<>(row.terms().keySet());
            groups.add(members);
            members.forEach(j -> owner[j] = id);
        }
        if (groups.size() < 2) {
            finish(false, "unsupported_groups");
            return;
        }
        for (int id = free.nextSetBit(0); id >= 0; id = free.nextSetBit(id + 1))
            if (owner[id] < 0) {
                finish(false, "ungrouped_column");
                return;
            }
        int[] bin = new int[lower.length], weight = new int[lower.length];
        Arrays.fill(bin, -1);
        List<Integer> capacities = new ArrayList<>();
        for (var row : rows) {
            charge();
            if (row.upper().signum() < 0 || row.upper().bitLength() > 31 ||
                    row.terms().values().stream().anyMatch(v -> v.signum() <= 0 || v.bitLength() > 31))
                continue;
            BitSet covered = new BitSet();
            boolean eligible = true;
            for (int id : row.terms().keySet()) {
                charge();
                if (bin[id] >= 0 || covered.get(owner[id])) {
                    eligible = false;
                    break;
                }
                covered.set(owner[id]);
            }
            if (!eligible || covered.cardinality() != groups.size()) continue;
            int next = capacities.size();
            capacities.add(row.upper().intValueExact());
            for (var term : row.terms().entrySet()) {
                charge();
                bin[term.getKey()] = next;
                weight[term.getKey()] = term.getValue().intValueExact();
            }
        }
        if (capacities.size() < 2) {
            finish(false, "unsupported_bins");
            return;
        }
        ExactLinearProgram.Constraint objective = null;
        for (var row : rows) {
            charge();
            if (row.upper().signum() >= 0 || row.terms().size() != free.cardinality() ||
                    row.terms().values().stream().anyMatch(v -> v.signum() >= 0 || v.bitLength() > 31))
                continue;
            objective = row;
            break;
        }
        if (objective == null || objective.upper().negate().bitLength() > 63) {
            finish(false, "unsupported_goal");
            return;
        }
        goal = objective.upper().negate().longValueExact();
        List<Item> ordered = new ArrayList<>();
        for (var group : groups) {
            charge();
            if (group.size() != capacities.size()) {
                finish(false, "incomplete_choices");
                return;
            }
            int[] ids = new int[capacities.size()];
            Arrays.fill(ids, -1);
            int w = weight[group.get(0)];
            long p = objective.terms().get(group.get(0)).negate().longValueExact();
            for (int id : group) {
                charge();
                if (bin[id] < 0 || ids[bin[id]] >= 0 || weight[id] != w ||
                        !objective.terms().get(id).negate().equals(BigInteger.valueOf(p))) {
                    finish(false, "asymmetric_item");
                    return;
                }
                ids[bin[id]] = id;
            }
            ordered.add(new Item(w, p, ids));
        }
        ordered.sort((a, b) -> {
            // Admission bounds imply both cross products fit in a signed long.
            int c = Long.compare(b.profit * a.weight, a.profit * b.weight);
            if (c == 0) c = Integer.compare(b.weight, a.weight);
            return c;
        });
        items = ordered.toArray(Item[]::new);
        // Each DFS level can retain one child per bin plus the skip child.
        long level = 256L * (items.length + 1L);
        long choices = capacities.size() + 1L;
        if (level > Long.MAX_VALUE / choices / choices) {
            finish(false, "stack_overflow");
            return;
        }
        long stackBytes = level * choices * choices;
        if (!budget.tryReserve(stackBytes)) {
            finish(false, "memory_limit");
            return;
        }
        memory += stackBytes;
        open.push(new Node(0, capacities.stream().mapToInt(Integer::intValue).toArray(), 0, null, -1));
    }

    boolean step() {
        if (complete) return true;
        charge();
        Node node = open.peek();
        nodes++;
        if (node.profit >= goal) return witness(node);
        if (node.depth == items.length) {
            return prune();
        }
        int[] sorted = node.room.clone();
        for (int ignored : sorted) charge();
        Arrays.sort(sorted);
        List<Integer> canonical = new ArrayList<>(sorted.length);
        long room = 0;
        for (int value : sorted) {
            canonical.add(value);
            room += value;
        }
        State state = new State(node.depth, canonical);
        Long previous = reached.get(state);
        if (previous != null && previous >= node.profit) {
            dominated++;
            return prune();
        }
        long maximum = node.profit;
        for (int i = node.depth; i < items.length; i++) {
            charge();
            Item item = items[i];
            if (room >= item.weight) {
                room -= item.weight;
                maximum += item.profit;
            } else {
                maximum += item.profit * room / item.weight;
                break;
            }
        }
        if (maximum < goal) {
            return prune();
        }
        // Dominance entries only skip revisited subtrees. Losing them
        // cannot invalidate the active DFS stack or the upper bound.
        if (previous != null) {
            reached.put(state, node.profit);
        } else if (budget.tryReserveSpare(entryBytes())) {
            memory += entryBytes();
            reached.put(state, node.profit);
        }
        Item item = items[node.depth];
        List<Node> children = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (int b = 0; b < node.room.length; b++) {
            charge();
            if (node.room[b] < item.weight || !seen.add(node.room[b])) continue;
            int[] next = node.room.clone();
            next[b] -= item.weight;
            children.add(new Node(node.depth + 1, next, node.profit + item.profit, node, b));
        }
        open.pop();
        open.push(new Node(node.depth + 1, node.room, node.profit, node, -1));
        for (int i = children.size() - 1; i >= 0; i--) open.push(children.get(i));
        return false;
    }

    private long entryBytes() {
        return 256L + 32L * items[0].variables.length;
    }

    void trim(long request, PlanningBudget.Pressure level) {
        if (level != PlanningBudget.Pressure.CACHE || reached.isEmpty()) return;
        var it = reached.keySet().iterator();
        long bytes = entryBytes();
        while (it.hasNext() && budget.shortage(request) > 0) {
            it.next();
            it.remove();
            memory -= bytes;
            budget.release(bytes);
        }
    }

    private boolean prune() {
        open.pop();
        return open.isEmpty() && finish(true, "exhausted");
    }

    private boolean witness(Node node) {
        BigInteger[] result = lower.clone();
        for (Node next = node; next.parent != null; next = next.parent)
            if (next.bin >= 0) result[items[next.depth - 1].variables[next.bin]] = BigInteger.ONE;
        for (var row : original) {
            BigInteger total = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                charge();
                total = total.add(term.getValue().multiply(result[term.getKey()]));
            }
            if (total.compareTo(row.upper()) > 0) return finish(false, "relaxed_witness");
        }
        counts = result;
        return finish(false, "witness");
    }

    private void charge() {
        budget.check();
        work++;
    }

    private boolean finish(boolean impossible, String reason) {
        complete = true;
        infeasible = impossible;
        budget.note("count_bin_packing", reason + "; nodes=" + nodes + "; dominated=" + dominated + "; work=" + work);
        return true;
    }

    BigInteger[] counts() {
        return counts;
    }

    boolean infeasible() {
        return infeasible;
    }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
        reached.clear();
        open.clear();
    }
}
