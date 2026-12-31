// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** One bounded finite-domain relaxation supplies a preferred branch direction, never an integer fact. */
final class CountLpHint {

    /** The point remains owned until copied by a caller or this result is closed. */
    static final class Result implements AutoCloseable {

        final double[] point;
        private final PlanningBudget budget;
        private long memory;

        Result(double[] point, PlanningBudget budget, long memory) {
            this.point = point;
            this.budget = budget;
            this.memory = memory;
        }

        @Override
        public void close() {
            budget.release(memory);
            memory = 0;
        }
    }

    /** A frozen branch direction. Later branch bounds may change while this
     * LP progresses. Its coordinates only guide ordering in the new box. */
    static final class Session implements AutoCloseable {
        private CountNumericRelaxation.Projection numerical;
        private PlanningBudget budget;
        private CountLpProjection projection;
        private BigInteger[] offsets;
        private CountNumericRelaxation.Result ready;
        private long memory;

        boolean pending() { return projection != null; }

        Result start(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high,
                     PlanningBudget budget) {
            if (pending()) throw new IllegalStateException("Hint already started");
            budget.checkpoint();
            if (low.length < 2 || high.length != low.length) return null;
            long bytes = CountLpProjection.bytes(rows, low.length, null, budget);
            if (bytes == Long.MAX_VALUE || !budget.tryReserveAfterCache(bytes)) return null;
            this.budget = budget;
            memory = bytes;
            try {
                projection = CountLpProjection.create(rows, low, high, true, null, budget);
                if (projection == null) { close(); return null; }
                offsets = low.clone();
                numerical = new CountNumericRelaxation.Projection(budget, false);
                return budget.yieldRequested() ? null : resume();
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        Result resume() {
            if (!pending()) throw new IllegalStateException("No pending hint");
            try {
                budget.checkpoint();
                if (ready == null) {
                    ready = numerical.solve(projection.reduced(), projection.cost(), projection.entries());
                    if (ready == null) {
                        if (!numerical.pending()) close();
                        return null;
                    }
                    if (ready.point() == null) { close(); return null; }
                    if (budget.yieldRequested()) return null;
                }
                double[] point = new double[offsets.length];
                for (int i = 0; i < point.length; i++) {
                    budget.check();
                    int id = projection.map()[i];
                    point[i] = offsets[i].doubleValue() + (id < 0 ? 0 : ready.point()[id]);
                }
                var result = new Result(point, budget, memory);
                memory = 0;
                close();
                return result;
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        @Override public void close() {
            if (numerical != null) numerical.close();
            numerical = null;
            projection = null;
            offsets = null;
            ready = null;
            if (budget != null) budget.release(memory);
            memory = 0;
            budget = null;
        }
    }
}
