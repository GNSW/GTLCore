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
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private static final class Stop extends RuntimeException {

        Stop() {
            super(null, null, false, false);
        }
    }

    private static final class Bucket {

        final int variable;
        final int[] separator;
        final List<ExactLinearProgram.Constraint> rows = new ArrayList<>();
        final List<Bucket> children = new ArrayList<>();
        final int[] support;
        int cursor;

        Bucket(int variable, int[] separator, int states) {
            this.variable = variable;
            this.separator = separator;
            support = new int[states];
            Arrays.fill(support, -1);
        }
    }

    private final List<ExactLinearProgram.Constraint> original;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final List<Bucket> buckets = new ArrayList<>();
    private boolean recordingLost;
    private int proofClauses, proofFixes, failedPrefix;
    private int[] domains, assignment;
    private BigInteger[] counts;
    private long memory, work, states, completedTuples;
    private long allowance;
    private int cursor, maxSeparator;
    private boolean prepared, complete, infeasible;
    private CountInterfaceSearch interfaceSearch;

    CountSeparator(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget) {
        this(rows, lower, upper, budget, 262144);
    }

    CountSeparator(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget, long maxWork) {
        this.original = rows;
        this.lower = lower.clone();
        this.upper = upper.clone();
        this.budget = budget;
        allowance = Math.min(maxWork, budget.remainingWork() / 16);
        long terms = rows.stream().mapToLong(row -> row.terms().size()).sum();
        long bytes = 2048 + 384L * lower.length + 192L * terms + 128L * rows.size() + 8L * lower.length * lower.length;
        if (lower.length > 256 || rows.size() > 2048 || allowance < 1024 || !budget.tryReserve(bytes)) complete = true;
        else memory = bytes;
    }

    public boolean step() {
        if (complete || paused) return true;
        budget.checkpoint();
        if (retaining && work >= allowance) return paused = true;
        try {
            if (interfaceSearch != null) {
                // The child pays its operations, including all cutset scans.
                if (work >= allowance) throw new Stop();
                budget.dispatch();
                long before = budget.threadSearchTicks();
                boolean done;
                try { done = interfaceSearch.step(); }
                finally { work += charges.addSearch(budget, before); }
                if (!done) return false;
                if (interfaceSearch.paused()) return paused = true;
                counts = interfaceSearch.counts();
                boolean closed = interfaceSearch.infeasible();
                // The block proofs use projected coordinates. They do not
                // constitute a portable separator proof in the parent rows.
                if (closed) recordingLost = true;
                interfaceSearch.close();
                interfaceSearch = null;
                return finish(closed, closed ? "interface_infeasible" :
                        counts == null ? "interface_declined" : "interface_witness");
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
                    int value = bucket.support[key(bucket)];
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
            for (int id : bucket.separator) {
                assignment[id] = code % domains[id];
                code /= domains[id];
            }
            for (int value = 0; value < domains[bucket.variable]; value++) {
                charge();
                assignment[bucket.variable] = value;
                boolean legal = true;
                for (var child : bucket.children) if (child.support[key(child)] < 0) {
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
                    bucket.support[bucket.cursor] = value;
                    break;
                }
                failedPrefix++;
                proofClauses++;
                proofFixes += bucket.separator.length + 1;
            }
            if (bucket.support[bucket.cursor] < 0 && bucket.separator.length > 0) {
                proofClauses++;
                proofFixes += bucket.separator.length;
            }
            failedPrefix = 0;
            bucket.cursor++;
            completedTuples++;
            if (bucket.cursor == bucket.support.length) {
                if (bucket.separator.length == 0 && bucket.support[0] < 0) return finish(true, "exhaustive_infeasible");
                cursor++;
            }
            return false;
        } catch (Stop stopped) {
            counts = null;
            return finish(false, "work_limit");
        }
    }

    private int preparing, preparationCursor;
    private BitSet live;
    private BitSet[] graph;
    private int[] rank;
    private final List<ExactLinearProgram.Constraint> shifted = new ArrayList<>();

    private void prepare() {
        if (preparing == 0) {
            boolean wide = false;
            for (int i = 0; i < lower.length; i++) {
                charge();
                if (upper[i] != null && upper[i].compareTo(lower[i]) < 0) {
                    finish(true, "empty_domain");
                    return;
                }
                wide |= upper[i] == null || upper[i].subtract(lower[i]).compareTo(BigInteger.valueOf(31)) > 0;
            }
            if (wide) {
                interfaceSearch = new CountInterfaceSearch(original, lower, upper, budget,
                        retaining ? Math.max(4096, allowance - work) : allowance - work);
                if (retaining) interfaceSearch.retained();
                prepared = true;
                return;
            }
            domains = new int[lower.length];
            assignment = new int[lower.length];
            live = new BitSet();
            graph = new BitSet[lower.length];
            for (int i = 0; i < lower.length; i++) {
                charge();
                graph[i] = new BitSet();
                if (upper[i] == null) {
                    finish(false, "unbounded_domain");
                    return;
                }
                BigInteger width = upper[i].subtract(lower[i]);
                if (width.signum() < 0) {
                    finish(true, "empty_domain");
                    return;
                }
                if (width.compareTo(BigInteger.valueOf(31)) > 0) {
                    finish(false, "wide_domain");
                    return;
                }
                domains[i] = width.intValueExact() + 1;
                if (domains[i] > 1) live.set(i);
            }
            rank = new int[lower.length];
            Arrays.fill(rank, -1);
            preparing = 1;
            return;
        }
        if (preparing == 1) {
            if (preparationCursor == original.size()) {
                preparing = 2;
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
            for (int a : terms.keySet()) for (int b : terms.keySet()) {
                charge();
                if (a != b) graph[a].set(b);
            }
            shifted.add(new ExactLinearProgram.Constraint(terms, bound));
            return;
        }
        if (!live.isEmpty()) {
            int best = -1;
            long least = Long.MAX_VALUE;
            for (int id = live.nextSetBit(0); id >= 0; id = live.nextSetBit(id + 1)) {
                charge();
                long size = domains[id];
                for (int next = graph[id].nextSetBit(0); next >= 0 && size <= 65536; next = graph[id].nextSetBit(next + 1)) {
                    charge();
                    size *= domains[next];
                }
                if (size < least) {
                    least = size;
                    best = id;
                }
            }
            if (least > 65536 || states + least > 131072) {
                finish(false, "separator_cost_limit");
                return;
            }
            states += least;
            int[] separator = graph[best].stream().toArray();
            if (separator.length > 6) {
                finish(false, "separator_width_limit");
                return;
            }
            maxSeparator = Math.max(maxSeparator, separator.length);
            long bytes = 256L + 4L * (least / domains[best]) + 32L * separator.length;
            if (!budget.tryReserve(bytes)) {
                finish(false, "table_memory_limit");
                return;
            }
            memory += bytes;
            rank[best] = buckets.size();
            buckets.add(new Bucket(best, separator, (int) (least / domains[best])));
            live.clear(best);
            for (int a : separator) {
                graph[a].clear(best);
                for (int b : separator) {
                    charge();
                    if (a != b) graph[a].set(b);
                }
            }
            return;
        }
        for (var row : shifted) {
            int first = row.terms().keySet().stream().mapToInt(id -> rank[id]).min().orElseThrow();
            buckets.get(first).rows.add(row);
        }
        for (var bucket : buckets) if (bucket.separator.length > 0) {
            int first = Arrays.stream(bucket.separator).map(id -> rank[id]).min().orElseThrow();
            buckets.get(first).children.add(bucket);
        }
        long predictedWork = work;
        for (var bucket : buckets) {
            long perTuple = 4L + bucket.rows.stream().mapToLong(row -> row.terms().size()).sum() +
                    bucket.children.stream().mapToLong(child -> child.separator.length + 1L).sum();
            predictedWork += (long) bucket.support.length * domains[bucket.variable] * perTuple;
        }
        if (!retaining && predictedWork > allowance) {
            finish(false, "separator_work_estimate");
            return;
        }
        prepared = true;
        live = null;
        graph = null;
        rank = null;
        shifted.clear();
        budget.note("count_separator", "admitted; variables=" + buckets.size() + "; width=" + maxSeparator + "; projected_states=" + states);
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
        budget.note("count_separator", reason + "; width=" + maxSeparator + "; projected_states=" + states + "; work=" + work);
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
                int first = bucket.support[code];
                // Values were tried in order. -1 denotes a fully rejected
                // tuple only before cursor. Untouched slots also contain -1.
                if (first != 0 && !append(clauses, fixed, bucket, code,
                        first < 0 ? domains[bucket.variable] : first, first < 0)) return;
            }
            if (failedPrefix != 0) {
                // A local work stop can interrupt an unfinished tuple. Keep
                // only completed failures and never project this prefix.
                var bucket = buckets.get(cursor);
                if (!append(clauses, fixed, bucket, bucket.cursor, failedPrefix, false)) return;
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
        private final CountProof.Row[][] values = new CountProof.Row[lower.length][];
        private final CountProof.Export sink;
        private long bytes;

        FixedRows(CountProof.Export sink, long bytes) {
            this.sink = sink;
            this.bytes = bytes;
        }

        boolean add(List<CountProof.Row> rows, int id, int offset) {
            var cache = values[id];
            if (cache == null) values[id] = cache = new CountProof.Row[2 * domains[id]];
            int index = 2 * offset;
            if (cache[index] == null) {
                // Narrow domains can have enormous offsets. Bound newly
                // materialized magnitudes before allocating the pair.
                int words = lower[id].bitLength() / 32;
                if (words != 0 && !sink.prepare(0, bytes += 8L * words)) return false;
                var value = lower[id].add(BigInteger.valueOf(offset));
                cache[index] = new CountProof.Row(Map.of(id, BigInteger.ONE), value);
                cache[index + 1] = new CountProof.Row(Map.of(id, BigInteger.ONE.negate()), value.negate());
            }
            rows.add(cache[index]);
            rows.add(cache[index + 1]);
            return true;
        }
    }

    private void charge() {
        budget.check();
        if (++work > allowance && !retaining) throw new Stop();
    }

    public BigInteger[] counts() {
        return counts == null ? null : counts.clone();
    }

    @Override
    public boolean infeasible() {
        return infeasible;
    }

    private boolean retaining, paused;

    CountSeparator retained() { retaining = true; return this; }
    public boolean paused() { return paused; }
    public long work() { return work; }
    public long progress() { return completedTuples; }
    public boolean matches(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high) {
        return original.equals(rows) && Arrays.equals(lower, low) && Arrays.equals(upper, high);
    }
    public void resume(long quantum) {
        if (!paused || complete) throw new IllegalStateException("CountSeparator is not paused");
        allowance = CountContinuation.deadline(work, quantum, budget);
        if (interfaceSearch != null) interfaceSearch.inheritTurn(allowance - work);
        paused = false;
    }

    @Override
    public void close() {
        complete = true;
        paused = false;
        if (interfaceSearch != null) interfaceSearch.close();
        interfaceSearch = null;
        budget.release(memory);
        memory = 0;
    }
}
