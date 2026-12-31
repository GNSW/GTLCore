// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Exact quantity-only factorization; lifted counts still require global scheduling. */
final class CountComponents implements AutoCloseable {

    private record Component(int[] variables, List<ExactLinearProgram.Constraint> rows,
                             BigInteger[] lower, BigInteger[] upper) {}

    private final List<ExactLinearProgram.Constraint> original;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final List<List<Integer>> groups = new ArrayList<>();
    private final List<Component> components = new ArrayList<>();
    private BigInteger[] widths, totals, counts;
    private final BitSet resolved = new BitSet();
    private CountScale scaling;
    private BigInteger[] scaleOrigin;
    private long scalingMemory;
    private AnytimeQueue local;
    private AnytimeQueue.Ticket scaled;
    private CountQuickSolve polishing;
    private int cursor;
    private long memory;
    private boolean prepared, complete, infeasible, unresolved;
    private final CountMapping.Archive learned;

    CountComponents(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget) {
        original = rows;
        this.budget = budget;
        learned = new CountMapping.Archive(budget);
        long bytes = 2048 + 768L * lower.length + 256L * rows.size();
        for (var row : rows) {
            budget.wordOperations(0, 1);
            if ((Long.MAX_VALUE - bytes) / 384L < row.terms().size()) {
                bytes = Long.MAX_VALUE;
                break;
            }
            bytes += 384L * row.terms().size();
        }
        if (bytes == Long.MAX_VALUE || !budget.tryReserveSpare(bytes)) {
            this.lower = this.upper = null;
            complete = true;
            return;
        }
        memory = bytes;
        this.lower = lower.clone();
        this.upper = upper.clone();
    }

    boolean step() {
        if (complete) return true;
        try (var scope = budget.retained(learned)) { return advance(); }
    }

    private boolean advance() {
        budget.check();
        if (!prepared) {
            prepared = true;
            prepare();
            return complete;
        }
        if (local != null) {
            var ticket = local.select();
            if (ticket == null) {
                accept(null, false);
                return complete;
            }
            try (var turn = ticket.begin()) {
                if (ticket == scaled) {
                    if (!scaling.step()) return false;
                    var found = scaling.counts();
                    if (found != null) {
                        for (int i = 0; i < found.length; i++) found[i] = found[i].subtract(scaleOrigin[i]);
                        accept(found, false);
                    } else {
                        releaseScaling();
                        ticket.finish();
                    }
                } else {
                    if (!polishing.step()) return false;
                    var found = polishing.counts();
                    boolean impossible = polishing.infeasible();
                    if (found != null || impossible) accept(found, impossible);
                    else {
                        if (!learned.collect(polishing, polishing::learnedConflicts, this::pullback)) return false;
                        polishing.close();
                        polishing = null;
                        ticket.finish();
                    }
                }
            }
            return complete;
        }
        if (cursor < components.size()) {
            var component = components.get(cursor);
            if (component.variables.length == 1) {
                // Identical columns often leave a single interval. Its
                // exact intersection needs no second compilation.
                for (var row : component.rows) {
                    budget.check();
                    intersect(row, component.lower, component.upper);
                }
                if (component.upper[0] != null && component.lower[0].compareTo(component.upper[0]) > 0) fail();
                else accept(component.lower, false);
                return complete;
            }
            // One non-recursive search already owns reduction, equation,
            // binary choices, matching and interval reasoning for this block.
            local = new AnytimeQueue(budget);
            local.add(CountQuickSolve.class);
            polishing = new CountQuickSolve(component.rows, component.lower, component.upper, budget, false, false);
            if (Arrays.stream(component.upper).anyMatch(v -> v == null || v.compareTo(BigInteger.ONE) > 0))
                beginScaling(component);
            return false;
        }
        complete = true;
        if (unresolved) return true;
        // A sum of contiguous integer intervals has no holes. Distribute every
        // aggregate within its original domains, then check ALL original rows.
        var lifted = lower.clone();
        for (int group = 0; group < groups.size(); group++) {
            BigInteger left = totals[group];
            for (int id : groups.get(group)) {
                budget.check();
                BigInteger part = widths[id] == null ? left : left.min(widths[id]);
                lifted[id] = lifted[id].add(part);
                left = left.subtract(part);
            }
            if (left.signum() != 0) throw new IllegalStateException("Undistributable count aggregate");
        }
        if (!valid(lifted)) throw new IllegalStateException("Invalid lifted component counts");
        counts = lifted;
        budget.note("count_components", "witness; components=" + components.size() + "; lifted_variables=" + counts.length);
        return true;
    }

    private void beginScaling(Component component) {
        long bytes = 128L * component.variables.length + 64L * component.rows.size() +
                64L * component.rows.stream().mapToLong(row -> row.terms().size()).sum();
        if (!budget.tryReserveSpare(bytes)) return;
        scalingMemory = bytes;
        scaleOrigin = new BigInteger[component.variables.length];
        BigInteger[] high = new BigInteger[scaleOrigin.length];
        for (int i = 0; i < scaleOrigin.length; i++) {
            BigInteger origin = BigInteger.ZERO;
            for (int id : groups.get(component.variables[i])) {
                budget.check();
                origin = origin.add(lower[id]);
            }
            scaleOrigin[i] = origin;
            if (component.upper[i] != null) high[i] = component.upper[i].add(origin);
        }
        var rows = new ArrayList<ExactLinearProgram.Constraint>();
        for (var row : component.rows) {
            BigInteger bound = row.upper();
            for (var term : row.terms().entrySet()) {
                budget.check();
                bound = bound.add(term.getValue().multiply(scaleOrigin[term.getKey()]));
            }
            rows.add(new ExactLinearProgram.Constraint(row.terms(), bound));
        }
        // Work in actual aggregate counts: subtracting propagated, rounded
        // lower bounds can hide the module's common repetition factor.
        scaling = new CountScale(rows, scaleOrigin, high, budget, false);
        scaled = local.add(CountScale.class);
    }

    private void releaseScaling() {
        if (scaling != null) scaling.close();
        scaling = null;
        scaleOrigin = null;
        budget.release(scalingMemory);
        scalingMemory = 0;
    }

    private void releaseComponent() {
        releaseScaling();
        if (polishing != null) {
            learned.abandon(polishing);
            polishing.close();
        }
        polishing = null;
        local = null;
        scaled = null;
    }

    private static void intersect(ExactLinearProgram.Constraint row, BigInteger[] low, BigInteger[] high) {
        var term = row.terms().entrySet().iterator().next();
        int id = term.getKey();
        BigInteger a = term.getValue();
        if (a.signum() > 0) {
            BigInteger value = IntegerBounds.floor(row.upper(), a);
            high[id] = high[id] == null ? value : high[id].min(value);
        } else if (a.signum() < 0) low[id] = low[id].max(IntegerBounds.floor(row.upper(), a.negate()).negate());
    }

    private void prepare() {
        // Absorb unary rows before comparing columns: bounds are private to
        // each variable, whereas every other distinguishing row is retained.
        for (var row : original) if (row.terms().size() == 1) {
            budget.check();
            intersect(row, lower, upper);
        }
        widths = new BigInteger[lower.length];
        for (int i = 0; i < lower.length; i++) {
            budget.check();
            if (upper[i] != null) {
                widths[i] = upper[i].subtract(lower[i]);
                if (widths[i].signum() < 0) {
                    fail();
                    return;
                }
            }
        }
        List<ExactLinearProgram.Constraint> rows = new ArrayList<>();
        for (var row : original) {
            Map<Integer, BigInteger> terms = new LinkedHashMap<>();
            BigInteger bound = row.upper(), minimum = BigInteger.ZERO, maximum = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.check();
                int id = term.getKey();
                BigInteger coefficient = term.getValue();
                bound = bound.subtract(coefficient.multiply(lower[id]));
                if (BigInteger.ZERO.equals(widths[id]) || coefficient.signum() == 0) continue;
                terms.put(id, coefficient);
                if (coefficient.signum() > 0) maximum = maximum == null || widths[id] == null ? null : maximum.add(coefficient.multiply(widths[id]));
                else minimum = minimum == null || widths[id] == null ? null : minimum.add(coefficient.multiply(widths[id]));
            }
            if (minimum != null && minimum.compareTo(bound) > 0) {
                fail();
                return;
            }
            if (maximum != null && maximum.compareTo(bound) <= 0) continue;
            rows.add(new ExactLinearProgram.Constraint(terms, bound));
        }
        var columns = new ArrayList<Map<Integer, BigInteger>>();
        for (int i = 0; i < lower.length; i++) columns.add(new LinkedHashMap<>());
        for (int r = 0; r < rows.size(); r++) for (var term : rows.get(r).terms().entrySet()) {
            budget.check();
            columns.get(term.getKey()).put(r, term.getValue());
        }
        Map<ExactLinearProgram.RowKey, Integer> identical = new LinkedHashMap<>();
        int[] groupIds = new int[lower.length];
        Arrays.fill(groupIds, -1);
        int live = 0;
        for (int i = 0; i < lower.length; i++) {
            budget.check();
            if (columns.get(i).isEmpty()) continue;
            live++;
            var key = new ExactLinearProgram.RowKey(columns.get(i));
            Integer group = identical.get(key);
            if (group == null) {
                group = groups.size();
                identical.put(key, group);
                groups.add(new ArrayList<>());
            }
            groups.get(group).add(i);
            groupIds[i] = group;
        }
        BigInteger[] high = new BigInteger[groups.size()];
        for (int g = 0; g < groups.size(); g++) {
            high[g] = BigInteger.ZERO;
            for (int id : groups.get(g)) {
                budget.check();
                if (widths[id] == null) {
                    high[g] = null;
                    break;
                }
                high[g] = high[g].add(widths[id]);
            }
        }
        int[] parent = IndexForest.singletons(groups.size());
        var aggregated = new ArrayList<ExactLinearProgram.Constraint>();
        for (var row : rows) {
            Map<Integer, BigInteger> terms = new LinkedHashMap<>();
            int first = -1;
            for (var term : row.terms().entrySet()) {
                budget.check();
                int g = groupIds[term.getKey()];
                // Equal columns multiply their SUM, not sum * group size.
                terms.put(g, term.getValue());
                if (first < 0) first = g;
                else parent[IndexForest.root(parent, g)] = IndexForest.root(parent, first);
            }
            aggregated.add(new ExactLinearProgram.Constraint(terms, row.upper()));
        }
        Map<Integer, List<Integer>> parts = new LinkedHashMap<>();
        for (int i = 0; i < parent.length; i++) {
            budget.wordOperations(0, 1);
            parts.computeIfAbsent(IndexForest.root(parent, i), unused -> new ArrayList<>()).add(i);
        }
        if (parts.size() <= 1 && groups.size() == live) {
            complete = true;
            return;
        }
        // Index each row by its connected component once. A disconnected
        // graph must not rescan the entire model for every isolated block.
        var blocks = new HashMap<Integer, List<ExactLinearProgram.Constraint>>();
        int[] ids = new int[parent.length];
        for (var part : parts.values()) for (int i = 0; i < part.size(); i++) ids[part.get(i)] = i;
        for (var row : aggregated) {
            budget.check();
            int first = row.terms().keySet().iterator().next();
            var local = blocks.computeIfAbsent(IndexForest.root(parent, first), k -> new ArrayList<>());
            Map<Integer, BigInteger> terms = new LinkedHashMap<>();
            budget.wordOperations(0, row.terms().size());
            row.terms().forEach((id, value) -> terms.put(ids[id], value));
            local.add(new ExactLinearProgram.Constraint(terms, row.upper()));
        }
        for (var entry : parts.entrySet()) {
            var part = entry.getValue();
            var local = blocks.get(entry.getKey());
            BigInteger[] low = new BigInteger[part.size()], up = new BigInteger[part.size()];
            Arrays.fill(low, BigInteger.ZERO);
            for (int i = 0; i < up.length; i++) up[i] = high[part.get(i)];
            components.add(new Component(part.stream().mapToInt(i -> i).toArray(), local, low, up));
        }
        totals = new BigInteger[groups.size()];
        Arrays.fill(totals, BigInteger.ZERO);
        budget.note("count_components", "variables=" + live + "->" + groups.size() + "; components=" + parts.size());
    }

    private void accept(BigInteger[] found, boolean impossible) {
        releaseComponent();
        if (impossible) {
            fail();
            return;
        }
        if (found == null) unresolved = true;
        else {
            var component = components.get(cursor);
            for (int i = 0; i < found.length; i++) {
                totals[component.variables[i]] = found[i];
                resolved.set(component.variables[i]);
            }
        }
        cursor++;
    }

    private boolean valid(BigInteger[] values) {
        for (int i = 0; i < values.length; i++) if (values[i].compareTo(lower[i]) < 0 || upper[i] != null && values[i].compareTo(upper[i]) > 0) return false;
        for (var row : original) {
            BigInteger sum = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.check();
                sum = sum.add(term.getValue().multiply(values[term.getKey()]));
            }
            if (sum.compareTo(row.upper()) > 0) return false;
        }
        return true;
    }

    private void fail() {
        complete = infeasible = true;
        budget.note("count_components", "proven_infeasible; component=" + cursor);
    }

    BigInteger[] counts() {
        return counts;
    }

    boolean hasSolvedComponent() {
        return !resolved.isEmpty();
    }

    private CountMapping pullback() {
        var component = components.get(cursor);
        List<List<Integer>> localGroups = Arrays.stream(component.variables).mapToObj(groups::get).toList();
        return CountMapping.sums(localGroups, lower);
    }

    List<CountConflict> learnedConflicts() {
        return learned.snapshot();
    }

    boolean infeasible() {
        return infeasible;
    }

    /** Solved independent components can seed a later candidate, never a global no-good. */
    BigInteger[] partial() {
        if (resolved.isEmpty()) return null;
        BigInteger[] result = new BigInteger[lower.length];
        for (int group = resolved.nextSetBit(0); group >= 0; group = resolved.nextSetBit(group + 1)) {
            BigInteger left = totals[group];
            for (int id : groups.get(group)) {
                BigInteger part = widths[id] == null ? left : left.min(widths[id]);
                result[id] = lower[id].add(part);
                left = left.subtract(part);
            }
        }
        return result;
    }

    @Override
    public void close() {
        releaseComponent();
        learned.close();
        budget.release(memory);
        memory = 0;
    }
}
