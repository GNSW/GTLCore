// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Condition a small cutset, then solve the independent, possibly unbounded
 * integer blocks with retained LCG and integer-kernel repair. A proof
 * excludes just one interface tuple. Only complete coverage can refute
 * this count model. No result here certifies an execution order.
 * Component memo entries belong to this exact model and their interface values.
 */
final class CountInterfaceSearch implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private static final class Block {
        final int[] variables;
        final List<ExactLinearProgram.Constraint> rows = new ArrayList<>();
        int[] interfaceVariables;
        long terms;
        final Map<List<BigInteger>, Local> answers = new HashMap<>();

        Block(int[] variables) { this.variables = variables; }
    }

    /** An unfinished local search is distinct from a proved local contradiction. */
    private static final class Local {
        CountConditionalSearch search;
        BigInteger[] values;
        boolean impossible, diverged;
        long projectionBytes;
    }

    private static final class Tuple {
        final BigInteger[] assignment;
        int cursor;
        Local solving;

        Tuple(BigInteger[] assignment) { this.assignment = assignment; }
    }

    private final List<ExactLinearProgram.Constraint> original;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final List<Block> blocks = new ArrayList<>();
    private final List<ExactLinearProgram.Constraint> interfaceRows = new ArrayList<>();
    private AnytimeQueue queue;
    private AnytimeQueue.Ticket producer;
    private BigInteger[] next, counts;
    private int[] cutset;
    private long memory, work, stepStarted, hits, calls, unknown, rejected, tupleBytes;
    private int open, running;
    private final Deque<AnytimeQueue.Ticket> waiting = new ArrayDeque<>();
    private boolean prepared, complete, infeasible;

    CountInterfaceSearch(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                         PlanningBudget budget) {
        original = rows;
        this.budget = budget;
        queue = new AnytimeQueue(budget);
        long terms = rows.stream().mapToLong(row -> row.terms().size()).sum();
        int n = lower.length;
        long bytes = 2048L + 448L * n + 192L * terms + 128L * rows.size() + ((n + 63L) / 64) * 16L * n;
        if (bytes < 0 || !budget.tryReserve(bytes)) complete = true;
        else memory = bytes;
        this.lower = complete ? null : lower.clone();
        this.upper = complete ? null : upper.clone();
    }

    boolean step() {
        if (complete) return true;
        budget.checkpoint();
        stepStarted = budget.threadSearchTicks();
        try {
            if (!prepared) {
                prepared = true;
                prepare();
                return complete;
            }
            var ticket = queue.select();
            if (ticket == null) return finish("incomplete");
            try (var turn = ticket.begin()) {
                if (ticket == producer) {
                    emit();
                } else {
                    var tuple = (Tuple) ticket.key();
                    if (advance(tuple, ticket)) {
                        ticket.finish();
                        release(tupleBytes);
                        open--;
                        if (producer != null) producer.ready(true);
                        if (counts != null) return finish("witness");
                        if (open == 0 && producer == null) {
                            infeasible = unknown == 0;
                            return finish(infeasible ? "interfaces_exhausted" : "interfaces_incomplete");
                        }
                    }
                }
                return complete;
            }
        } finally {
            work += charges.addSearch(budget, stepStarted);
        }
    }

    // Generate one assignment per visit. No Cartesian table or fixed product
    // bound is needed. If another tuple can release workspace, wait for it.
    private void emit() {
        charge();
        if (!budget.tryReserve(tupleBytes)) {
            if (open == 0) finish("tuple_memory");
            else producer.ready(false);
            return;
        }
        memory += tupleBytes;
        producer.ready(false);
        queue.add(new Tuple(next.clone()));
        open++;
        for (int id : cutset) {
            charge();
            if (next[id].compareTo(upper[id]) < 0) {
                next[id] = next[id].add(BigInteger.ONE);
                return;
            }
            next[id] = lower[id];
        }
        producer.finish();
        producer = null;
    }

    private boolean advance(Tuple tuple, AnytimeQueue.Ticket ticket) {
        if (tuple.solving == null) {
            charge();
            if (tuple.cursor == 0 && !valid(interfaceRows, tuple.assignment)) return reject();
            if (tuple.cursor == blocks.size()) {
                if (!valid(original, tuple.assignment)) throw new IllegalStateException("Invalid interface composition");
                counts = tuple.assignment;
                return true;
            }
            var block = blocks.get(tuple.cursor);
            var key = Arrays.stream(block.interfaceVariables).mapToObj(i -> tuple.assignment[i]).toList();
            var local = block.answers.get(key);
            if (local != null) hits++;
            else {
                local = begin(block, tuple.assignment, key);
                if (local == null) {
                    if (producer != null) producer.ready(false);
                    if (open > 1 && running > 0) {
                        ticket.ready(false);
                        waiting.addLast(ticket);
                        return false;
                    }
                    unknown++;
                    return true;
                }
            }
            tuple.solving = local;
        }
        var local = tuple.solving;
        if (local.search != null) {
            budget.dispatch();
            if (!local.search.step()) {
                if (producer != null && !local.diverged && local.search.offerAnotherTuple()) {
                    local.diverged = true;
                    producer.ready(true);
                }
                return false;
            }
            local.values = local.search.counts();
            local.impossible = local.search.infeasible();
            local.search.close();
            local.search = null;
            running--;
            release(local.projectionBytes);
            while (!waiting.isEmpty()) waiting.removeFirst().ready(true);
        }
        tuple.solving = null;
        if (local.impossible) return reject();
        if (local.values == null) {
            unknown++;
            return true;
        }
        apply(blocks.get(tuple.cursor++), local.values, tuple.assignment);
        return false;
    }

    private boolean reject() {
        rejected++;
        return true;
    }

    private void release(long bytes) {
        budget.release(bytes);
        memory -= bytes;
    }
    private void prepare() {
        BitSet live = new BitSet();
        BitSet[] graph = new BitSet[lower.length];
        for (int i = 0; i < lower.length; i++) {
            charge();
            graph[i] = new BitSet();
            if (upper[i] != null && upper[i].compareTo(lower[i]) < 0) {
                infeasible = true;
                finish("empty_domain");
                return;
            }
            if (!lower[i].equals(upper[i])) live.set(i);
        }
        for (var row : original) {
            var support = new BitSet();
            for (var term : row.terms().entrySet()) {
                charge();
                if (live.get(term.getKey()) && term.getValue().signum() != 0) support.set(term.getKey());
            }
            for (int id = support.nextSetBit(0); id >= 0; id = support.nextSetBit(id + 1)) {
                charge();
                graph[id].or(support);
                graph[id].clear(id);
            }
        }
        var removed = new ArrayList<Integer>();
        var parts = components(graph, live);
        while (live.cardinality() > 2) {
            var eligible = new BigInteger[lower.length];
            int candidates = 0;
            long edges = 0;
            for (int id = live.nextSetBit(0); id >= 0; id = live.nextSetBit(id + 1)) {
                charge();
                edges += graph[id].cardinality();
                if (upper[id] == null) continue;
                var width = upper[id].subtract(lower[id]);
                eligible[id] = width;
                candidates++;
            }
            if (candidates == 0) break;
            // Score all deletions with low links when that avoids repeated
            // traversals. For one eligible vertex or a dense graph, the old
            // bitset connectivity pass can be cheaper than visiting every edge.
            int size = live.cardinality();
            if (removed.isEmpty() && edges == (long) size * (size - 1)) { finish("clique"); return; }
            int[] largestParts = 2L * candidates * size > 3L * size + edges ?
                    CountCutset.largestParts(graph, live, this::charge) : null;
            int best = -1, bestLargest = Integer.MAX_VALUE, bestDegree = -1;
            BigInteger bestDomain = null;
            for (int id = live.nextSetBit(0); id >= 0; id = live.nextSetBit(id + 1)) {
                if (eligible[id] == null) continue;
                charge();
                int largest;
                if (largestParts == null) {
                    live.clear(id);
                    largest = largest(components(graph, live));
                    live.set(id);
                } else largest = largestParts[id];
                int degree = graph[id].cardinality();
                BigInteger domain = eligible[id];
                if (largest < bestLargest || largest == bestLargest && (degree > bestDegree ||
                        degree == bestDegree && domain.compareTo(bestDomain) < 0)) {
                    best = id;
                    bestLargest = largest;
                    bestDegree = degree;
                    bestDomain = domain;
                }
            }
            // Once the blocks separate, add another coordinate only if
            // its entire domain costs less than the gain in block width.
            // Every choice is still covered by the mixed-radix generator.
            if (best < 0 || parts.size() >= 2 && bestDomain.add(BigInteger.ONE)
                    .multiply(BigInteger.valueOf(bestLargest)).compareTo(BigInteger.valueOf(largest(parts))) >= 0)
                break;
            live.clear(best);
            removed.add(best);
            parts = components(graph, live);
        }
        if (parts.size() < 2) { finish("inseparable"); return; }
        cutset = removed.stream().mapToInt(i -> i).toArray();
        int[] owner = new int[lower.length];
        Arrays.fill(owner, -1);
        for (var part : parts) {
            for (int id : part) owner[id] = blocks.size();
            blocks.add(new Block(part));
        }
        for (var row : original) {
            int destination = -1;
            for (var term : row.terms().entrySet()) {
                charge();
                int next = owner[term.getKey()];
                if (term.getValue().signum() == 0 || next < 0) continue;
                if (destination >= 0 && destination != next) throw new IllegalStateException("Coupled interface blocks");
                destination = next;
            }
            if (destination < 0) interfaceRows.add(row);
            else {
                blocks.get(destination).rows.add(row);
                blocks.get(destination).terms += row.terms().size();
            }
        }
        for (var block : blocks) {
            BitSet touched = new BitSet();
            for (var row : block.rows) for (var term : row.terms().entrySet()) {
                charge();
                if (term.getValue().signum() != 0) touched.set(term.getKey());
            }
            block.interfaceVariables = Arrays.stream(cutset).filter(touched::get).toArray();
        }
        tupleBytes = 256L + 8L * lower.length + 64L * cutset.length;
        next = lower.clone();
        producer = queue.add(this);
        budget.note("count_interface", "admitted; interface=" + cutset.length +
                "; blocks=" + blocks.size() + "; largest=" + largest(parts));
    }
    private static int largest(List<int[]> parts) {
        return parts.stream().mapToInt(part -> part.length).max().orElse(0);
    }

    private List<int[]> components(BitSet[] graph, BitSet live) {
        var unseen = (BitSet) live.clone();
        var result = new ArrayList<int[]>();
        while (!unseen.isEmpty()) {
            BitSet part = new BitSet(), pending = new BitSet();
            pending.set(unseen.nextSetBit(0));
            while (!pending.isEmpty()) {
                charge();
                int id = pending.nextSetBit(0);
                pending.clear(id);
                if (!unseen.get(id)) continue;
                unseen.clear(id);
                part.set(id);
                pending.or(graph[id]);
                pending.and(unseen);
            }
            result.add(part.stream().toArray());
        }
        return result;
    }

    private Local begin(Block block, BigInteger[] assignment, List<BigInteger> key) {
        long projection = 512L + 16L * block.variables.length + 160L * block.rows.size() + 160L * block.terms;
        long bytes = projection + 224L + 64L * (key.size() + (long) block.variables.length);
        for (var value : key) bytes += (value.bitLength() + 7L) / 8;
        long matrix = CountLcg.workspaceBytes(block.variables.length, block.rows.size(), block.terms);
        if (budget.availableBytes() - bytes < matrix || !budget.tryReserve(bytes)) return null;
        memory += bytes;
        var local = new Local();
        local.projectionBytes = projection;
        block.answers.put(key, local);
        int[] ids = new int[lower.length];
        Arrays.fill(ids, -1);
        BigInteger[] low = new BigInteger[block.variables.length], high = new BigInteger[low.length];
        for (int i = 0; i < low.length; i++) {
            charge();
            int id = block.variables[i];
            ids[id] = i;
            low[i] = lower[id];
            high[i] = upper[id];
        }
        var rows = new ArrayList<ExactLinearProgram.Constraint>();
        for (var row : block.rows) {
            Map<Integer, BigInteger> terms = new LinkedHashMap<>();
            BigInteger bound = row.upper();
            for (var term : row.terms().entrySet()) {
                charge();
                int id = term.getKey();
                if (term.getValue().signum() == 0) continue;
                if (ids[id] >= 0) terms.put(ids[id], term.getValue());
                else {
                    integerCost(term.getValue(), assignment[id]);
                    bound = bound.subtract(term.getValue().multiply(assignment[id]));
                }
            }
            rows.add(new ExactLinearProgram.Constraint(terms, bound));
        }
        local.search = new CountConditionalSearch(rows, low, high, budget);
        calls++;
        running++;
        return local;
    }

    private void apply(Block block, BigInteger[] values, BigInteger[] assignment) {
        for (int i = 0; i < values.length; i++) {
            charge();
            int id = block.variables[i];
            if (values[i].compareTo(lower[id]) < 0 || upper[id] != null && values[i].compareTo(upper[id]) > 0)
                throw new IllegalStateException("Invalid interface domain");
            assignment[id] = values[i];
        }
    }

    private boolean valid(List<ExactLinearProgram.Constraint> rows, BigInteger[] values) {
        for (var row : rows) {
            BigInteger sum = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                charge();
                integerCost(term.getValue(), values[term.getKey()]);
                sum = sum.add(term.getValue().multiply(values[term.getKey()]));
            }
            if (sum.compareTo(row.upper()) > 0) return false;
        }
        return true;
    }

    private long used() { return work + charges.pendingSearch(budget, stepStarted); }

    private void charge() {
        budget.check();
    }
    private void integerCost(BigInteger a, BigInteger b) {
        budget.operation(PlanningBudget.Operation.INTEGER, Math.max(a.bitLength(), b.bitLength()));
    }
    private boolean finish(String reason) {
        complete = true;
        budget.note("count_interface", reason + "; calls=" + calls + "; hits=" + hits +
                "; rejected=" + rejected + "; unknown=" + unknown +
                "; work=" + used() + "; infeasible=" + infeasible);
        return true;
    }
    BigInteger[] counts() { return counts == null ? null : counts.clone(); }
    boolean infeasible() { return infeasible; }
    @Override public void close() {
        complete = true;
        for (var block : blocks) for (var local : block.answers.values()) if (local.search != null) local.search.close();
        queue = null;
        producer = null;
        next = null;
        waiting.clear();
        blocks.clear();
        interfaceRows.clear();
        budget.release(memory);
        memory = 0;
    }
}
