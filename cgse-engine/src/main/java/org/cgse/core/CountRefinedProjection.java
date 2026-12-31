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
    // Siblings retain the same immutable guard prefix, even while a
    // different proposal owns the active projection. Only that projection
    // needs a contiguous row index. Search and disposal are single-owner.
    private static final class Path {
        final Path parent;
        final List<ExactLinearProgram.Constraint> added;
        final int size;
        final long bytes;
        int owners = 1;

        Path(Path parent, List<ExactLinearProgram.Constraint> added, long bytes) {
            this.parent = parent; this.added = added; this.bytes = bytes;
            size = (parent == null ? 0 : parent.size) + added.size();
            if (parent != null) parent.owners++;
        }
    }

    private final RecipeCountModel<K> model;
    private final PlanningBudget budget;
    private final boolean wide;
    private boolean reuseStockChoices, keepCorner;

    void keepCorner() { keepCorner = true; }

    boolean compareFloor() {
        if (!keepCorner || result == null || projection == null ||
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
    private CountStartup<K> startup;
    private BigInteger[] checking, result;
    private long memory, rowMemory, pointMemory;
    private long branches;
    private boolean done, rejected, refinePools, refined, validateInitial, evidenceEnabled, bare;

    CountRefinedProjection(RecipeCountModel<K> model, PlanningBudget budget, boolean wide) {
        this(model, budget, wide, null);
    }

    CountRefinedProjection(RecipeCountModel<K> model, PlanningBudget budget, boolean wide, BigInteger[] initialCounts) {
        this.model = model; this.budget = budget;
        this.wide = wide;
        long bytes = 512L + 16L * model.constraints.size() + 256L * model.recipes.size();
        if (!budget.tryReserve(bytes)) {
            // Refinement is optional. Its bookkeeping cannot deny the old
            // projection or a previously completed original count candidate.
            original = model.constraints; checking = initialCounts; bare = true; return;
        }
        memory = bytes;
        original = List.copyOf(model.constraints);
        path = new Path(null, List.of(), 0);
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
        budget.checkpoint();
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

            CountGuard guard = null;
            if (startup == null) {
                guard = condition(checking);
                if (guard == null) startup = new CountStartup<>(model, checking, budget);
            }
            if (startup != null) {
                // Never wait for the entire place-set antichain. Give its
                // cursor turns alongside the startup check of this vector.
                if (refinePools) {
                    refinePools = false;
                    execution.refine(model);
                    return false;
                }
                if (!startup.step()) {
                    refinePools = rejected;
                    return false;
                }
                var cut = startup.cut();
                startup.close();
                startup = null;
                if (cut != null) guard = cut.guard();
                else if (rejected) guard = condition(checking);
            }
            if (guard != null) {
                refinePools = false;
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
        if (path.size == 0) rows = original;
        else {
            if (path.size > Integer.MAX_VALUE - 8 - original.size()) return finish();
            int n = original.size() + path.size;
            long bytes = 128L + 8L * n;
            if (!budget.tryReserve(bytes)) return finish();
            rowMemory = bytes;
            var index = new ExactLinearProgram.Constraint[n];
            budget.charge(original.size());
            original.toArray(index);
            for (Path p = path; p != null; p = p.parent) {
                int at = original.size() + p.size - p.added.size();
                for (var row : p.added) { budget.check(); index[at++] = row; }
            }
            rows = Arrays.asList(index);
        }
        projection = new CountDemandProjection(model.recipes.size(), rows, budget, wide);
        if (reuseStockChoices) projection.reuseStockChoices();
        return false;
    }

    private boolean stepBare() {
        if (checking != null) {
            if (valid(checking)) result = checking;
            checking = null;
            return done = true;
        }
        if (projection == null) {
            projection = new CountDemandProjection(model.recipes.size(), original, budget, wide);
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
            return execution.violated(point);
        } finally { budget.release(pointMemory); pointMemory = 0; }
    }

    private boolean valid(BigInteger[] counts) {
        if (counts.length != model.recipes.size()) return false;
        for (var count : counts) {
            budget.check();
            if (count == null || count.signum() < 0) return false;
        }
        for (var row : original) if (!CountBounds.holds(row, counts, budget)) return false;
        return true;
    }

    private void branch(CountGuard guard) {
        // Preserve the entire disjunction. The active alternative must not be
        // silently turned into an unconditional stock or seed requirement.
        var absent = new ExactLinearProgram.Constraint(Map.of(guard.recipe(), BigInteger.ONE), BigInteger.ZERO);
        var present = new ExactLinearProgram.Constraint(Map.of(guard.recipe(), BigInteger.ONE.negate()), BigInteger.ONE.negate());
        Path without = extend(List.of(absent));
        if (without != null) pending.addFirst(without);
        Path funded = funded(present, guard);
        if (funded != null) pending.addFirst(funded);
        releasePath();
        branches++;
        budget.note("count_refinement", "necessary_startup; recipe=" + guard.recipe() +
                "; branch=" + branches + "; alternatives=" + pending.size());
        nextPath();
    }

    // Project new guards as well. A disabled conversion cannot fund a
    // startup deficit. This projection has no bearing on the proof model.
    private Path funded(ExactLinearProgram.Constraint present, CountGuard guard) {
        if (guard.recipe() == omittedColumn) return null;
        var required = guard.required();
        if (omittedColumn < 0 || !required.terms().containsKey(omittedColumn))
            return extend(List.of(present, required));
        long bytes = projectedBytes(required);
        if (!budget.tryReserveSpare(bytes)) return null;
        try {
            return extend(List.of(present, atZero(required, omittedColumn, budget)));
        } finally { budget.release(bytes); }
    }

    private Path extend(List<ExactLinearProgram.Constraint> extra) {
        if ((long) original.size() + path.size + extra.size() > Integer.MAX_VALUE - 8) return null;
        long bytes = 192L + 16L * extra.size();
        for (var row : extra) {
            budget.check(); bytes += 192L + 80L * row.terms().size();
            bytes += (row.upper().bitLength() + 7L) / 8;
            for (var coefficient : row.terms().values()) {
                budget.check(); bytes += (coefficient.bitLength() + 7L) / 8;
            }
        }
        return budget.tryReserve(bytes) ? new Path(path, extra, bytes) : null;
    }

    private boolean nextPath() {
        path = pending.pollFirst();
        return path == null && finish();
    }

    /** Continue only after the caller has tried its executable orders. A
     * timeout/failed order is not published as a count exclusion or a proof. */
    boolean reject() {
        if (bare || result == null) return false;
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
                branches != 0 || omittedColumn >= 0 || model.graphMode != GraphMode.FULL) return false;
        return CountLastOutput.separate(model, topology, result, scheduled, budget, guard -> {
            refined = true;
            result = null;
            done = false;
            branch(guard);
        });
    }

    boolean refined() { return refined; }
    BigInteger[] result() { return result; }

    private boolean finish() { done = true; result = null; return true; }

    private void releaseRows() {
        rows = null; budget.release(rowMemory); rowMemory = 0;
    }

    private void releasePath() {
        release(path);
        path = null;
    }

    private void release(Path p) {
        while (p != null && --p.owners == 0) {
            if (p.bytes != 0) budget.release(p.bytes);
            p = p.parent;
        }
    }

    @Override public void close() {
        if (projection != null) projection.close(); projection = null;
        if (execution != null) execution.close(); execution = null;
        if (startup != null) startup.close(); startup = null;
        releasePath();
        for (var queued : pending) release(queued);
        pending.clear();
        releaseRows();
        budget.release(memory + pointMemory); memory = pointMemory = 0;
        checking = result = null; done = true;
    }
}
