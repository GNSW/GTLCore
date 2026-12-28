// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** A positive-only count proposal with original-coordinate startup refinement.
 * A necessary implication has two alternatives: omit its recipe, or fund the
 * implication. Neither a failed projection nor a rejected execution proves that
 * either alternative is empty. The ordinary owner retains its original domain. */
final class CountRefinedProjection<K> implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private record Path(List<ExactLinearProgram.Constraint> extra, long bytes) {}

    private static final int MAX_BRANCHES = 64;
    private static final int PROJECTION_START = 1024;
    private final RecipeCountModel<K> model;
    private final PlanningBudget budget;
    private final long allowance;
    private final int expressionLimit;
    private final boolean wide;
    private boolean reuseStockChoices, keepCorner;

    void keepCorner() { keepCorner = true; }

    boolean compareFloor() {
        if (!keepCorner || result == null || projection == null || work >= allowance ||
                !projection.compareFloor()) return false;
        keepCorner = false;
        result = null;
        done = false;
        return true;
    }
    private final List<ExactLinearProgram.Constraint> original;
    private final ArrayDeque<Path> pending = new ArrayDeque<>();
    private Path path;
    private List<ExactLinearProgram.Constraint> rows;
    private CountDemandProjection projection;
    private CountExecution<K> execution;
    private BigInteger[] checking, result;
    private long memory, rowMemory, pointMemory, work;
    private int branches;
    private boolean done, rejected, refinePools, refined, validateInitial, evidenceEnabled, bare;

    CountRefinedProjection(RecipeCountModel<K> model, PlanningBudget budget, long allowance,
                           int expressionLimit, boolean wide) {
        this(model, budget, allowance, expressionLimit, wide, null);
    }

    CountRefinedProjection(RecipeCountModel<K> model, PlanningBudget budget, long allowance,
                           int expressionLimit, boolean wide, BigInteger[] initialCounts) {
        this.model = model; this.budget = budget; this.allowance = Math.max(0, allowance);
        this.expressionLimit = expressionLimit; this.wide = wide;
        long bytes = 512L + 16L * model.constraints.size() + 256L * model.recipes.size();
        if (allowance <= 0) {
            original = List.of(); done = true; result = initialCounts; bare = true; return;
        }
        if (!budget.tryReserve(bytes)) {
            // Refinement is optional. Its bookkeeping cannot deny the old
            // projection or a previously completed original count candidate.
            original = model.constraints; checking = initialCounts; bare = true; return;
        }
        memory = bytes;
        original = List.copyOf(model.constraints);
        path = new Path(List.of(), 0);
        checking = initialCounts == null ? null : initialCounts.clone();
        validateInitial = initialCounts != null;
    }

    private int omittedColumn = -1;

    CountRefinedProjection<K> omit(int column) {
        omittedColumn = column;
        return this;
    }

    static long projectedBytes(ExactLinearProgram.Constraint source) {
        return 256L + 128L * source.terms().size();
    }

    // The input is immutable. Only the owner of the temporary copy pays
    // for it, whether this is a terminal row or a new local startup guard.
    static ExactLinearProgram.Constraint atZero(ExactLinearProgram.Constraint source, int column, PlanningBudget budget) {
        var row = new ExactLinearProgram.RowBuilder();
        for (var entry : source.terms().entrySet()) {
            budget.check();
            if (entry.getKey() != column) row.add(entry.getKey(), entry.getValue());
        }
        return row.build(source.upper());
    }

    CountRefinedProjection<K> reuseStockChoices() {
        reuseStockChoices = true;
        return this;
    }

    boolean step() {
        if (done) return true;
        long before = budget.threadTicks();
        try {
            budget.checkpoint();
            if (work >= allowance) return finish();
            if (bare) return stepBare();
            if (checking != null) {
                if (validateInitial) {
                    validateInitial = false;
                    if (!valid(checking)) return finish();
                }
                // Preserve the original executable fast path. A count vector
                // is only a proposal: the caller tries its ordinary physical
                // orders before requesting this more expensive separation.
                if (!evidenceEnabled) {
                    result = checking; checking = null;
                    return done = true;
                }
                if (execution == null) execution = new CountExecution<>(model, budget);
                if (refinePools) { execution.refine(model); refinePools = false; }
                CountGuard guard = condition(checking);
                if (guard != null) {
                    refined = true;
                    branch(guard);
                    checking = null; rejected = false;
                    return false;
                }
                if (rejected) {
                    // An ordering/assembly failure alone is not an execution
                    // conflict. Only already retained alternatives may follow.
                    checking = null; rejected = false;
                    releasePath();
                    return nextPath();
                }
                result = checking; checking = null;
                return done = true;
            }
            if (projection != null) {
                if (!projection.step()) return false;
                checking = projection.result();
                if (keepCorner && checking != null) {
                    result = checking;
                    checking = null;
                    return done = true;
                }
                projection.close(); projection = null;
                releaseRows();
                if (checking != null) return false;
                releasePath();
                return nextPath();
            }
            if (path == null && nextPath()) return true;
            long remaining = allowance - work;
            if (remaining < PROJECTION_START) return finish();
            long bytes = 128L + 16L * (original.size() + path.extra().size());
            if (!budget.tryReserve(bytes)) return finish();
            rowMemory = bytes;
            rows = new ArrayList<>(original);
            rows.addAll(path.extra());
            projection = new CountDemandProjection(model.recipes.size(), rows, budget,
                    remaining, expressionLimit, wide);
            if (reuseStockChoices) projection.reuseStockChoices();
            return false;
        } finally { work += charges.add(budget, before); }
    }

    private boolean stepBare() {
        if (checking != null) {
            result = checking; checking = null;
            return done = true;
        }
        if (projection == null) {
            projection = new CountDemandProjection(model.recipes.size(), original, budget,
                    allowance - work, expressionLimit, wide);
            if (reuseStockChoices) projection.reuseStockChoices();
            return false;
        }
        if (!projection.step()) return false;
        result = projection.result(); projection.close(); projection = null;
        return done = true;
    }

    private CountGuard condition(BigInteger[] counts) {
        long bytes = 128L + 80L * counts.length;
        // Lack of optional evidence workspace means "no guard obtained",
        // never executable. The caller still owes full physical validation.
        if (!budget.tryReserve(bytes)) return null;
        pointMemory = bytes;
        try {
            var point = new ExactRational[counts.length];
            for (int i = 0; i < counts.length; i++) {
                budget.check(); point[i] = ExactRational.of(counts[i]);
            }
            CountGuard condition = execution.violated(point);
            if (condition != null) return condition;
            var startup = CountStartup.separate(model, counts, budget);
            return startup == null ? null : startup.guard();
        } finally { budget.release(pointMemory); pointMemory = 0; }
    }

    private boolean valid(BigInteger[] counts) {
        if (counts.length != model.recipes.size()) return false;
        for (var count : counts) {
            budget.check();
            if (count == null || count.signum() < 0) return false;
        }
        for (var row : original) {
            BigInteger total = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.check(); total = total.add(term.getValue().multiply(counts[term.getKey()]));
            }
            if (total.compareTo(row.upper()) > 0) return false;
        }
        return true;
    }

    private void branch(CountGuard guard) {
        if (branches >= MAX_BRANCHES) { releasePath(); finish(); return; }
        // Preserve the entire disjunction. The active alternative must not be
        // silently turned into an unconditional stock or seed requirement.
        var absent = new ExactLinearProgram.Constraint(Map.of(guard.recipe(), BigInteger.ONE), BigInteger.ZERO);
        var present = new ExactLinearProgram.Constraint(Map.of(guard.recipe(), BigInteger.ONE.negate()), BigInteger.ONE.negate());
        List<ExactLinearProgram.Constraint> prefix = path.extra();
        Path without = extend(prefix, List.of(absent));
        if (without != null) pending.addFirst(without);
        Path funded = funded(prefix, present, guard);
        if (funded != null) pending.addFirst(funded);
        releasePath();
        branches++;
        budget.note("count_refinement", "necessary_startup; recipe=" + guard.recipe() +
                "; branch=" + branches + "; alternatives=" + pending.size());
        nextPath();
    }

    // Project new guards as well. A disabled conversion cannot fund a
    // startup deficit. This projection has no bearing on the proof model.
    private Path funded(List<ExactLinearProgram.Constraint> prefix, ExactLinearProgram.Constraint present, CountGuard guard) {
        if (guard.recipe() == omittedColumn) return null;
        var required = guard.required();
        if (omittedColumn < 0 || !required.terms().containsKey(omittedColumn))
            return extend(prefix, List.of(present, required));
        long bytes = projectedBytes(required);
        if (!budget.tryReserveSpare(bytes)) return null;
        try {
            return extend(prefix, List.of(present, atZero(required, omittedColumn, budget)));
        } finally { budget.release(bytes); }
    }

    private Path extend(List<ExactLinearProgram.Constraint> prefix, List<ExactLinearProgram.Constraint> extra) {
        long bytes = 192L + 16L * (prefix.size() + extra.size());
        // Each retained path owns its accounting even when immutable row
        // objects are shared with a parent that has already been released.
        for (var part : List.of(prefix, extra)) {
            for (var row : part) {
                budget.check(); bytes += 192L + 80L * row.terms().size();
                bytes += (row.upper().bitLength() + 7L) / 8;
                for (var coefficient : row.terms().values()) {
                    budget.check(); bytes += (coefficient.bitLength() + 7L) / 8;
                }
            }
        }
        if (!budget.tryReserve(bytes)) return null;
        var rows = new ArrayList<>(prefix);
        rows.addAll(extra);
        return new Path(List.copyOf(rows), bytes);
    }

    private boolean nextPath() {
        path = pending.pollFirst();
        return path == null && finish();
    }

    /** Continue only after the caller has tried its executable orders. A
     * timeout/failed order is not published as a count exclusion or a proof. */
    boolean reject() {
        if (bare || result == null || work >= allowance) return false;
        if (keepCorner && projection != null) {
            projection.close();
            projection = null;
            releaseRows();
        }
        keepCorner = false;
        checking = result; result = null;
        rejected = true; refinePools = true; evidenceEnabled = true; done = false;
        return true;
    }

    // Try this before spending the projection's remaining work on an
    // impossible firing order. Both the point and its trimmed copy must
    // fail the same implication. Omitted coordinates need their own lift.
    boolean refineClosed(CountScheduleTopology<K> topology, BigInteger[] scheduled) {
        if (bare || result == null || path == null || projection != null ||
                branches != 0 || omittedColumn >= 0 || model.graphMode != GraphMode.FULL ||
                allowance - work < PROJECTION_START + (long) model.rowKeys.size()) return false;
        long before = budget.threadTicks();
        try {
            return CountLastOutput.separate(model, topology, result, scheduled, budget, guard -> {
                refined = true;
                result = null;
                done = false;
                branch(guard);
            });
        } finally {
            work += charges.add(budget, before);
        }
    }

    boolean refined() { return refined; }
    BigInteger[] result() { return result; }

    private boolean finish() { done = true; result = null; return true; }

    private void releaseRows() {
        rows = null; budget.release(rowMemory); rowMemory = 0;
    }

    private void releasePath() {
        if (path != null) budget.release(path.bytes());
        path = null;
    }

    @Override public void close() {
        if (projection != null) projection.close(); projection = null;
        if (execution != null) execution.close(); execution = null;
        releasePath();
        for (var queued : pending) budget.release(queued.bytes());
        pending.clear();
        releaseRows();
        budget.release(memory + pointMemory); memory = pointMemory = 0;
        checking = result = null; done = true;
    }
}
