// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import org.cgse.core.ExactLinearProgram.Constraint;

/**
 * Restrict unary constraints to a propagated box, remove fixed coordinates,
 * then lift a table point. CountModelViews must recheck the original
 * coordinates, including all suppressed unary constraints. Nothing negative propagates through this view.
 */
final class CountCarrierProjection implements CountContinuation {
    private final PlanningBudget budget;
    private List<Constraint> rows;
    private List<Constraint> reduced;
    private BigInteger[] low, high, left, right, point;
    private int[] column;
    private byte[] signs;
    private BitSet mirror;
    private int width, cursor;
    private enum Stage { SIGNS, DOMAIN, BUILD, COMPLETE, TABLE, DONE }
    private Stage stage = Stage.SIGNS;
    private boolean closed, paused;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private long held, until;
    private CountCarrierTable table;

    static CountCarrierProjection create(List<Constraint> rows, BigInteger[] low, BigInteger[] high,
                                         PlanningBudget budget, long quantum) {
        return create(rows,low,high,budget,quantum,null);
    }

    static CountCarrierProjection create(List<Constraint> rows, BigInteger[] low, BigInteger[] high,
                                         PlanningBudget budget, long quantum, BitSet mirror) {
        if (low.length != high.length || low.length < 2 || rows.size() < 2 || quantum <= 0) return null;
        long bytes = 1536L + 96L * low.length + 32L * rows.size();
        if (mirror != null) bytes += 64L + (low.length+7L)/8;
        if (!budget.tryReserve(bytes)) return null;
        try {
            var arm = new CountCarrierProjection(rows, low, high, budget, bytes, quantum);
            if (mirror != null) {
                try (var ignored = arm.service.enter(budget)) {
                    budget.wordOperations(0,1 + (low.length >>> 6));
                    arm.mirror = mirror.get(0,low.length);
                }
            }
            return arm;
        } catch (RuntimeException | Error failure) {
            budget.release(bytes);
            throw failure;
        }
    }

    private CountCarrierProjection(List<Constraint> rows, BigInteger[] low, BigInteger[] high,
                                   PlanningBudget budget, long bytes, long quantum) {
        long setup = budget.threadSearchTicks();
        held = bytes;
        this.budget = budget;
        budget.wordOperations(0, Math.addExact(rows.size(), Math.multiplyExact(6, low.length)));
        this.rows = List.copyOf(rows);
        this.low = low.clone();
        this.high = high.clone();
        column = new int[low.length];
        signs = new byte[low.length];
        left = new BigInteger[low.length];
        right = new BigInteger[low.length];
        reduced = new ArrayList<>(rows.size());
        until = CountContinuation.deadline(0, quantum, budget);
        service.includeSearchTicks(budget.threadSearchTicks() - setup);
    }

    public boolean matches(List<Constraint> source, BigInteger[] lower, BigInteger[] upper) {
        return !closed && rows.equals(source) && Arrays.equals(low, lower) && Arrays.equals(high, upper);
    }

    public boolean step() {
        if (closed || paused || stage == Stage.DONE) return true;
        try (var ignored = service.enter(budget)) {
            budget.checkpoint();
            switch (stage) {
                case SIGNS -> orient();
                case DOMAIN -> domain();
                case BUILD -> build();
                case COMPLETE -> complete();
                case TABLE -> seek();
                case DONE -> throw new IllegalStateException();
            }
        } catch (ArithmeticException overflow) {
            decline();
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
        if (stage == Stage.DONE) return true;
        paused = work() >= until;
        return paused;
    }

    private void decline() {
        stage = Stage.DONE;
        point = null;
    }

    // Keep fixed coordinates if they distinguish a disjoint cover from
    // another, even if their own bounds already determine their value.
    private void orient() {
        var row = rows.get(cursor++);
        budget.operation(PlanningBudget.Operation.SCAN, 0);
        if (row.terms().size() > 1) {
            for (var item : row.terms().entrySet()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                signs[item.getKey()] |= item.getValue().signum() < 0 ? 1 : 2;
            }
        }
        if (cursor == rows.size()) {
            cursor = 0;
            stage = Stage.DOMAIN;
        }
    }

    private void domain() {
        budget.check();
        int j = cursor++;
        if (low[j] == null || high[j] == null || low[j].compareTo(high[j]) > 0) {
            decline();
            return;
        }
        if (signs[j] != 3 && low[j].equals(high[j])) column[j] = -1;
        else {
            column[j] = width;
            if (mirror != null && mirror.get(j)) {
                budget.wordOperations(2,0);
                left[width] = high[j].negate();
                right[width++] = low[j].negate();
            } else {
                left[width] = low[j];
                right[width++] = high[j];
            }
        }
        if (cursor == low.length) {
            cursor = 0;
            stage = width < 2 ? Stage.DONE : Stage.BUILD;
            budget.wordOperations(0, signs.length);
            Arrays.fill(signs, (byte)0);
        }
    }

    private void build() {
        if (cursor == rows.size()) {
            cursor = 0;
            stage = Stage.COMPLETE;
            return;
        }
        budget.operation(PlanningBudget.Operation.SCAN, 0);
        var source = rows.get(cursor++);
        if (source.terms().size() <= 1) {
            // Omitted rows must hold throughout this box. Never send an
            // unchecked point to an equivalent view if propagation was partial.
            if (source.terms().isEmpty()) {
                if (source.upper().signum() < 0) decline();
            } else {
                var term = source.terms().entrySet().iterator().next();
                var a = term.getValue();
                int j = term.getKey();
                var endpoint = a.signum() < 0 ? low[j] : high[j];
                budget.operations(PlanningBudget.Operation.INTEGER,
                        Math.addExact(endpoint.bitLength(), a.bitLength()), 1);
                if (a.multiply(endpoint).compareTo(source.upper()) > 0) decline();
            }
            return;
        }
        long bytes = 352L + source.terms().size() * 152L + (source.upper().bitLength() + 7L) / 8;
        if (!budget.tryReserve(bytes)) {
            decline();
            return;
        }
        held += bytes;
        var rhs = source.upper();
        Map<Integer, BigInteger> terms = new LinkedHashMap<>();
        for (var item : source.terms().entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            int j = item.getKey();
            var a = item.getValue();
            if (column[j] < 0) {
                int bits = Math.addExact(a.bitLength(), low[j].bitLength());
                budget.operations(PlanningBudget.Operation.INTEGER, Math.max(bits, rhs.bitLength()), 2);
                rhs = rhs.subtract(a.multiply(low[j]));
            } else {
                if (mirror != null && mirror.get(j)) {
                    budget.wordOperations(1,0);
                    a = a.negate();
                }
                terms.put(column[j], a);
            }
        }
        if (terms.isEmpty()) {
            if (rhs.signum() < 0) decline();
        } else {
            byte side = 0;
            BigInteger max = BigInteger.ZERO;
            for (var entry : terms.entrySet()) {
                int j = entry.getKey();
                var a = entry.getValue();
                side |= a.signum() < 0 ? 1 : 2;
                var bound = a.signum() < 0 ? left[j] : right[j];
                budget.operations(PlanningBudget.Operation.INTEGER,
                        Math.max(Math.addExact(a.bitLength(), bound.bitLength()), max.bitLength()), 2);
                max = CountBounds.addProduct(max, a, bound);
            }
            budget.wordOperations(terms.size(), terms.size());
            // A row with strictly positive slack throughout this box can
            // never carry a positive price in a tight support. Retain
            // equality at the far endpoint, even for a fixed variable.
            if (max.compareTo(rhs) < 0) return;
            if (side != 3) for (int j : terms.keySet()) signs[j] |= side;
            reduced.add(new Constraint(terms, rhs));
        }
    }

    // A non-priced variable needs no dummy recipe. A missing negative
    // incidence can be supplied by its declared lower bound. The price
    // checker still has to establish exact tightness across all rows.
    private void complete() {
        if (cursor == width) {
            if (reduced.size() < 2) {
                decline();
                return;
            }
            budget.wordOperations(0, 2 * width);
            table = CountCarrierTable.create(reduced, Arrays.copyOf(left, width), Arrays.copyOf(right, width),
                    budget, Long.MAX_VALUE, null);
            if (table == null) decline();
            else stage = Stage.TABLE;
            return;
        }
        budget.check();
        int j = cursor++;
        if (signs[j] == 3) return;
        if (signs[j] == 0 || !budget.tryReserve(640L)) {
            decline();
            return;
        }
        held += 640L;
        boolean upper = signs[j] == 1;
        reduced.add(new Constraint(Map.of(j, upper ? BigInteger.ONE : BigInteger.ONE.negate()),
                upper ? right[j] : left[j].negate()));
    }

    private void seek() {
        if (!table.step()) return;
        if (table.paused()) {
            table.resume(Long.MAX_VALUE);
            return;
        }
        var local = table.counts();
        if (local == null) {
            decline();
            return;
        }
        budget.wordOperations(0, Math.multiplyExact(3, column.length));
        point = low.clone();
        for (int j = 0; j < column.length; j++) if (column[j] >= 0) {
            var v = local[column[j]];
            if (mirror != null && mirror.get(j)) {
                budget.wordOperations(1,0);
                v = v.negate();
            }
            if (v.compareTo(low[j]) < 0 || v.compareTo(high[j]) > 0) {
                decline();
                return;
            }
            point[j] = v;
        }
        stage = Stage.DONE;
    }

    public long work() { return service.search(); }
    public boolean paused() { return paused; }
    boolean buildingBlocks() { return table != null && table.buildingBlocks(); }
    public long progress() { return table == null ? 0 : table.progress(); }
    public BigInteger[] counts() { return stage != Stage.DONE || point == null ? null : point.clone(); }

    public void resume(long quantum) {
        if (!paused || closed || stage == Stage.DONE) throw new IllegalStateException();
        try {
            until = CountContinuation.deadline(work(), quantum, budget);
            paused = false;
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    public void close() {
        if (closed) return;
        closed = true;
        if (table != null) table.close();
        table = null;
        rows = reduced = null;
        low = high = left = right = null;
        if (stage != Stage.DONE) point = null;
        mirror = null;
        column = null;
        signs = null;
        budget.release(held);
        held = 0;
    }
}
