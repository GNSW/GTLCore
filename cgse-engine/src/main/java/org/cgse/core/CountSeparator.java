// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Exact bucket elimination over bounded separators. Tables preserve every
 * extendible interface assignment, not just one local choice. Complexity is
 * admitted by induced domain product; large domains never expand per unit.
 */
final class CountSeparator implements CountContinuation.WithProof {
    private final PlanningBudget.Meter meter = new PlanningBudget.Meter();
    private static final class Bucket {

        final int variable;
        final int[] separator;
        final List<ExactLinearProgram.Constraint> rows = new ArrayList<>();
        final List<Bucket> children = new ArrayList<>();
        final int states, block;
        final int[][] pages;
        int cursor, failed, root;

        Bucket(int variable, int[] separator, int states, int block) {
            this.variable = variable;
            this.separator = separator;
            this.states = states;
            this.block = block;
            pages = states == 1 ? null : new int[1 + (states - 1) / block][];
        }

        int get(int code) { return pages == null ? root : pages[code / block][code % block]; }
        void put(int value) {
            if (pages == null) root = value;
            else pages[cursor / block][cursor % block] = value;
        }
    }

    private final List<ExactLinearProgram.Constraint> original;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final List<Bucket> buckets = new ArrayList<>();
    private boolean recordingLost;
    private int proofClauses;
    private long proofFixes;
    private int[] domains, assignment;
    private BigInteger[] counts;
    private long memory, states, completedTuples, structure, retainedValues;
    private boolean triedInterface, indexable = true;
    private int live;
    private int cursor, maxSeparator;
    private boolean prepared, complete, infeasible;
    private CountInterfaceSearch interfaceSearch;

    CountSeparator(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget) {
        this.original = rows;
        this.budget = budget;
        long bytes = baseBytes(lower.length);
        if (budget.tryReserveSpare(bytes)) memory = bytes;
        else complete = true;
        this.lower = complete ? null : lower.clone();
        this.upper = complete ? null : upper.clone();
    }

    private static long baseBytes(int columns) { return 1024L + 64L * columns; }

    public boolean step() {
        if (complete) return true;
        try (var ignored = meter.enter(budget)) {
            if (interfaceSearch != null) {
                // The delegated visit is a service event, not a second search.
                budget.dispatch();
                if (!interfaceSearch.step()) return false;
                counts = interfaceSearch.counts();
                boolean closed = interfaceSearch.infeasible();
                // Local projected certificates do not prove the parent rows.
                if (closed) recordingLost = true;
                interfaceSearch.close();
                interfaceSearch = null;
                if (closed || counts != null || !indexable)
                    return finish(closed, closed ? "interface_infeasible" :
                        counts == null ? "interface_declined" : "interface_witness");
                return false;
            }
            charge();
            if (!prepared) {
                prepare();
                return complete;
            }
            if (cursor == buckets.size()) {
                var candidate = lower.clone();
                for (int i = buckets.size() - 1; i >= 0; i--) {
                    var bucket = buckets.get(i);
                    int value = bucket.get(key(bucket));
                    if (value < 0) throw new IllegalStateException("Lost separator reconstruction");
                    assignment[bucket.variable] = value;
                    candidate[bucket.variable] = lower[bucket.variable].add(BigInteger.valueOf(value));
                }
                for (var row : original) {
                    BigInteger sum = BigInteger.ZERO;
                    for (var term : row.terms().entrySet()) {
                        charge();
                        sum = sum.add(term.getValue().multiply(candidate[term.getKey()]));
                    }
                    if (sum.compareTo(row.upper()) > 0) throw new IllegalStateException("Invalid separator witness");
                }
                counts = candidate;
                return finish(false, "verified_witness");
            }
            var bucket = buckets.get(cursor);
            int code = bucket.cursor;
            if (bucket.failed == 0 && bucket.pages != null) {
                int page = code / bucket.block;
                if (bucket.pages[page] == null) {
                    int size = Math.min(bucket.block, bucket.states - code);
                    long bytes = 24L + 4L * size;
                    if (!budget.tryReserveSpare(bytes)) return finish(false, "table_memory_limit");
                    memory += bytes;
                    budget.wordOperations(0, size);
                    bucket.pages[page] = new int[size];
                }
                for (int id : bucket.separator) {
                    assignment[id] = code % domains[id];
                    code /= domains[id];
                }
            }
            int accepted = -1;
            for (int value = bucket.failed; value < domains[bucket.variable]; value++) {
                charge();
                assignment[bucket.variable] = value;
                boolean legal = true;
                for (var child : bucket.children) if (child.get(key(child)) < 0) {
                    legal = false;
                    break;
                }
                if (legal) for (var row : bucket.rows) {
                    BigInteger total = BigInteger.ZERO;
                    for (var term : row.terms().entrySet()) {
                        charge();
                        total = total.add(term.getValue().multiply(BigInteger.valueOf(assignment[term.getKey()])));
                    }
                    if (total.compareTo(row.upper()) > 0) {
                        legal = false;
                        break;
                    }
                }
                if (legal) {
                    accepted = value;
                    break;
                }
                bucket.failed++;
                if (budget.yieldRequested() && bucket.failed < domains[bucket.variable]) return false;
            }
            if (!recordingLost) {
                long rejected = (long) bucket.failed + (accepted < 0 && bucket.separator.length > 0 ? 1 : 0);
                if (rejected > CountProof.MAX_PROOFS - proofClauses) recordingLost = true;
                else {
                    proofClauses += (int) rejected;
                    proofFixes += rejected * bucket.separator.length + bucket.failed;
                }
            }
            bucket.failed = 0;
            bucket.put(accepted);
            bucket.cursor++;
            completedTuples++;
            if (bucket.cursor == bucket.states) {
                if (bucket.separator.length == 0 && accepted < 0) return finish(true, "exhaustive_infeasible");
                cursor++;
            }
            return false;
        }
    }

    private int preparing, preparationCursor;
    private TreeSet<Integer> order;
    private long[] costs;
    private BitSet[] graph;
    private int[] rank;
    private final List<ExactLinearProgram.Constraint> shifted = new ArrayList<>();

    private void prepare() {
        if (preparing == 0) {
            domains = new int[lower.length];
            int largest = 0;
            for (int i = 0; i < lower.length; i++) {
                charge();
                if (upper[i] == null) { indexable = false; continue; }
                var width = upper[i].subtract(lower[i]);
                if (width.signum() < 0) {
                    finish(true, "empty_domain");
                    return;
                }
                if (width.compareTo(BigInteger.valueOf(Integer.MAX_VALUE)) >= 0) {
                    indexable = false;
                    continue;
                }
                domains[i] = width.intValue() + 1;
                if (domains[i] > 1) live++;
                largest = Math.max(largest, domains[i]);
            }
            preparing = 1;
            // Prefer cutsets if scanning one wide coordinate alone costs
            // more than visiting the graph. A decline leaves all finite
            // bucket decisions available. A clique has no useful cutset.
            if (!indexable || live > 2 && largest > (long) live + original.size() &&
                    !coversLive(live)) {
                startInterface();
                return;
            }
        }
        if (graph == null) {
            int n = domains.length;
            budget.wordOperations(0, original.size());
            long terms = original.stream().mapToLong(row -> row.terms().size()).sum();
            long bytes = 512L + 96L * n + 144L * original.size();
            long graphBytes = 8L * ((n + 63L) >>> 6) * live + 128L * live;
            if (terms > (Long.MAX_VALUE - graphBytes - bytes) / 192L) {
                unavailable();
                return;
            }
            bytes += 192L * terms + graphBytes;
            if (!budget.tryReserveSpare(bytes)) {
                unavailable();
                return;
            }
            structure = graphBytes;
            memory += bytes;
            assignment = new int[n];
            graph = new BitSet[n];
            for (int i = 0; i < n; i++) if (domains[i] > 1) graph[i] = new BitSet(n);
            costs = new long[n];
            rank = new int[n];
            order = new TreeSet<>(Comparator.<Integer>comparingLong(id -> costs[id]).thenComparingInt(id -> id));
            return;
        }
        if (preparing == 1) {
            if (preparationCursor == original.size()) {
                preparing = 2;
                preparationCursor = 0;
                return;
            }
            var row = original.get(preparationCursor++);
            Map<Integer, BigInteger> terms = new LinkedHashMap<>();
            BigInteger bound = row.upper();
            for (var term : row.terms().entrySet()) {
                charge();
                int id = term.getKey();
                bound = bound.subtract(term.getValue().multiply(lower[id]));
                if (domains[id] > 1 && term.getValue().signum() != 0) terms.put(id, term.getValue());
            }
            if (terms.isEmpty()) {
                if (bound.signum() < 0) {
                    finish(true, "fixed_infeasible");
                    return;
                }
                return;
            }
            var support = new BitSet();
            terms.keySet().forEach(support::set);
            for (int id : terms.keySet()) {
                budget.wordOperations(1, (support.length() + 63) >>> 6);
                graph[id].or(support);
                graph[id].clear(id);
            }
            shifted.add(new ExactLinearProgram.Constraint(terms, bound));
            return;
        }
        if (preparationCursor < domains.length) {
            int id = preparationCursor++;
            if (graph[id] != null) rank(id);
            return;
        }
        if (!order.isEmpty()) {
            int best = order.pollFirst();
            long least = costs[best];
            if (least == Long.MAX_VALUE) {
                unavailable();
                return;
            }
            int[] separator = graph[best].stream().toArray();
            int tuples = (int) (least / domains[best]);
            // Every non-root tuple must survive for reconstruction.
            // Reject only a table that cannot fit even in an empty request.
            if (tuples > 1 && (retainedValues += 4L * tuples) > budget.memoryLimitBytes()) {
                unavailable();
                return;
            }
            // Minimize the larger of directory length and partly paid tail.
            // Never materialize an entire speculative exponential table.
            int block = (int) Math.ceil(Math.sqrt(tuples));
            long bytes = 256L + 8L * (1 + (tuples - 1) / block) + 32L * separator.length;
            if (!budget.tryReserveSpare(bytes)) {
                unavailable();
                return;
            }
            memory += bytes;
            maxSeparator = Math.max(maxSeparator, separator.length);
            states += Math.min(least, Long.MAX_VALUE - states);
            rank[best] = buckets.size();
            buckets.add(new Bucket(best, separator, tuples, block));
            // Only neighbours of the eliminated column change cost.
            for (int id : separator) {
                order.remove(id);
                budget.wordOperations(1, (graph[best].length() + 63) >>> 6);
                graph[id].or(graph[best]);
                graph[id].clear(id);
                graph[id].clear(best);
                rank(id);
            }
            return;
        }
        for (var row : shifted) {
            budget.wordOperations(0, row.terms().size());
            int first = row.terms().keySet().stream().mapToInt(id -> rank[id]).min().orElseThrow();
            buckets.get(first).rows.add(row);
        }
        for (var bucket : buckets) if (bucket.separator.length > 0) {
            budget.wordOperations(0, bucket.separator.length);
            int first = Arrays.stream(bucket.separator).map(id -> rank[id]).min().orElseThrow();
            buckets.get(first).children.add(bucket);
        }
        prepared = true;
        releaseGraph();
        budget.note("count_separator", "admitted; variables=" + buckets.size() + "; width=" + maxSeparator + "; projected_states=" + states);
    }

    private boolean coversLive(int live) {
        for (var row : original) {
            charge();
            if (row.terms().size() < live) continue;
            int seen = 0;
            for (var term : row.terms().entrySet()) {
                charge();
                if (term.getValue().signum() != 0 && domains[term.getKey()] > 1) seen++;
            }
            if (seen == live) return true;
        }
        return false;
    }

    private void rank(int id) {
        int product = 1;
        for (int i = graph[id].nextSetBit(0); i >= 0; i = graph[id].nextSetBit(i + 1)) {
            charge();
            if (product > (Integer.MAX_VALUE - 8) / domains[i]) {
                product = 0;
                break;
            }
            product *= domains[i];
        }
        costs[id] = product == 0 ? Long.MAX_VALUE : (long) product * domains[id];
        budget.wordOperations(1, Integer.SIZE - Integer.numberOfLeadingZeros(order.size()));
        order.add(id);
    }

    private void releaseGraph() {
        graph = null;
        rank = null;
        order = null;
        costs = null;
        shifted.clear();
        budget.release(structure);
        memory -= structure;
        structure = 0;
    }

    private void unavailable() {
        if (triedInterface) { finish(false, "table_unavailable"); return; }
        releaseGraph();
        buckets.clear();
        long released = memory - baseBytes(lower.length);
        budget.release(released);
        memory -= released;
        indexable = false;
        startInterface();
    }

    private void startInterface() {
        triedInterface = true;
        interfaceSearch = new CountInterfaceSearch(original, lower, upper, budget);
    }

    private int key(Bucket bucket) {
        int code = 0, scale = 1;
        for (int id : bucket.separator) {
            charge();
            code += assignment[id] * scale;
            scale *= domains[id];
        }
        return code;
    }

    private boolean finish(boolean impossible, String reason) {
        complete = true;
        infeasible = impossible;
        // The checked result is already committed. Export only borrows tables
        // owned by this search and never competes for its remaining workspace.
        budget.exportProof(sink -> export(sink, reason));
        budget.note("count_separator", reason + "; width=" + maxSeparator + "; projected_states=" + states + "; work=" + work());
        return true;
    }

    private void export(CountProof.Export sink, String reason) {
        if (recordingLost) { sink.markIncomplete(); return; }
        int bounds = lower.length;
        for (int i = 0; i < lower.length; i++) {
            if (upper[i] != null) bounds++;
            if (lower[i].bitLength() >= 65536 * 8 || upper[i] != null && upper[i].bitLength() >= 65536 * 8) {
                sink.markIncomplete();
                return;
            }
        }
        int rows = original.size() + bounds;
        if (!sink.prepareCertificate(lower.length, rows, proofClauses, original.size() + 2L * lower.length)) return;
        long terms = bounds;
        for (var row : original) {
            if (row.terms().size() > 16384) { sink.markIncomplete(); return; }
            terms += row.terms().size();
        }
        // Match Export.copyRows' admission floor, including two one-term
        // bounds per fixed coordinate. Reject the whole transcript or none.
        long bytes = 192L + 352L * rows + 176L * terms + 96L * proofClauses + 1056L * proofFixes;
        long scans = rows + terms + proofClauses + 2L * proofFixes + (proofClauses == 0 ? 0 : completedTuples);
        if (!sink.prepare(scans, bytes)) return;
        var scope = new ArrayList<CountProof.Row>(rows);
        for (var row : original) {
            if ((scope.size() & 63) == 0) budget.checkpoint();
            scope.add(CountProof.row(row));
        }
        for (int i = 0; i < lower.length; i++) {
            scope.add(new CountProof.Row(Map.of(i, BigInteger.ONE.negate()), lower[i].negate()));
            if (upper[i] != null) scope.add(new CountProof.Row(Map.of(i, BigInteger.ONE), upper[i]));
        }
        var clauses = new ArrayList<List<CountProof.Row>>(proofClauses);
        if (proofClauses != 0) {
            var fixed = new FixedRows(sink, bytes);
            for (var bucket : buckets) for (int code = 0; code < bucket.cursor; code++) {
                if ((code & 63) == 0) budget.checkpoint();
                int first = bucket.get(code);
                // Values were tried in order. -1 denotes a fully rejected
                // tuple only before cursor. Later pages may not even exist.
                if (first != 0 && !append(clauses, fixed, bucket, code,
                        first < 0 ? domains[bucket.variable] : first, first < 0)) return;
            }
            if (clauses.size() != proofClauses) { sink.markIncomplete(); return; }
        }
        sink.add(new CountProof.Certificate("separator:" + reason, lower.length, scope, clauses, List.of(), infeasible));
    }

    private boolean append(List<List<CountProof.Row>> clauses, FixedRows fixed,
                           Bucket bucket, int code, int failures, boolean exhaustive) {
        var prefix = new ArrayList<CountProof.Row>(2 * bucket.separator.length);
        for (int id : bucket.separator) {
            if (!fixed.add(prefix, id, code % domains[id])) return false;
            code /= domains[id];
        }
        for (int value = 0; value < failures; value++) {
            var clause = new ArrayList<CountProof.Row>(prefix.size() + 2);
            clause.addAll(prefix);
            if (!fixed.add(clause, bucket.variable, value)) return false;
            clauses.add(List.copyOf(clause));
        }
        if (exhaustive && !prefix.isEmpty()) clauses.add(List.copyOf(prefix));
        return true;
    }

    private final class FixedRows {
        private final Map<Long, CountProof.Row[]> values = new HashMap<>();
        private final CountProof.Export sink;
        private long bytes;

        FixedRows(CountProof.Export sink, long bytes) {
            this.sink = sink;
            this.bytes = bytes;
        }

        boolean add(List<CountProof.Row> rows, int id, int offset) {
            long key = (long) id << 32 | offset;
            var cache = values.get(key);
            if (cache == null) {
                // Wide domains can have enormous offsets. Bound newly
                // materialized magnitudes before allocating the pair.
                int words = lower[id].bitLength() / 32;
                if (words != 0 && !sink.prepare(0, bytes += 8L * words)) return false;
                var value = lower[id].add(BigInteger.valueOf(offset));
                cache = new CountProof.Row[] {
                    new CountProof.Row(Map.of(id, BigInteger.ONE), value),
                    new CountProof.Row(Map.of(id, BigInteger.ONE.negate()), value.negate())
                };
                values.put(key, cache);
            }
            rows.add(cache[0]);
            rows.add(cache[1]);
            return true;
        }
    }

    private void charge() { budget.check(); }

    public BigInteger[] counts() {
        return counts == null ? null : counts.clone();
    }

    @Override
    public boolean infeasible() {
        return infeasible;
    }

    public long work() { return meter.search(); }
    public long progress() { return completedTuples; }
    public boolean matches(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high) {
        return original.equals(rows) && Arrays.equals(lower, low) && Arrays.equals(upper, high);
    }

    @Override
    public void close() {
        complete = true;
        if (interfaceSearch != null) interfaceSearch.close();
        interfaceSearch = null;
        budget.release(memory);
        memory = 0;
    }
}
