// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.IdentityHashMap;
import java.util.Map;

/** Storage and inverse coordinates shared by guarded conflicts and exact linear cuts. */
abstract class CountViewFacts implements AutoCloseable {
    static final long OWNER_BYTES = 1024;
    final PlanningBudget budget;
    final CountModelViews.View original;
    private final Map<CountModelViews.View, Coordinate[]> lifts = new IdentityHashMap<>();
    private long memory = OWNER_BYTES;

    CountViewFacts(PlanningBudget budget, CountModelViews.View original) {
        this.budget = budget;
        this.original = original;
    }

    /** A mapping's additional premises belong to its local branch. Neither
     * export route can discard them when translating a fact to the root. */
    final boolean exportable(CountModelViews.View view) {
        if (!view.semantics().transfersProof()) return false;
        var mapping = view.substitution();
        if (mapping == null ? view.inverse() != null : !mapping.unconditional()) return false;
        return original.lower().length ==
                (mapping == null ? view.lower().length : mapping.coordinates().size());
    }

    /** x[original] = scale * y + offset, with exact integer coefficients. */
    record Coordinate(int original, BigInteger scale, BigInteger offset) {}

    final Coordinate[] lift(CountModelViews.View view, CountFactCursor cursor) {
        Coordinate[] result = lifts.get(view);
        if (result != null) return result;
        long bytes = 256L + 96L * view.lower().length;
        if (!cursor.reserve(budget, bytes)) return null;
        try {
            result = new Coordinate[view.lower().length];
            var expressions = view.substitution().coordinates();
            for (int i = 0; i < expressions.size(); i++) {
                budget.check();
                var expression = expressions.get(i);
                if (expression.terms().size() != 1) continue;
                var term = expression.terms().entrySet().iterator().next();
                int id = term.getKey();
                var scale = term.getValue();
                if (id < 0 || id >= result.length || scale.signum() == 0) continue;
                if (result[id] == null || scale.abs().compareTo(result[id].scale.abs()) < 0)
                    result[id] = new Coordinate(i, scale, expression.constant());
            }
            lifts.put(view, result);
            memory += bytes;
            bytes = 0;
            return result;
        } finally { budget.release(bytes); }
    }

    /** One visit leases only its peak temporary storage. A failed admission
     * leaves the event pending, including scratch when calculating retry room. */
    final class Visit implements AutoCloseable {
        private final CountFactCursor cursor;
        private long scratch;

        Visit(CountFactCursor cursor) { this.cursor = cursor; }

        boolean workspace(long bytes) {
            if (bytes <= scratch) return true;
            if (!cursor.reserve(budget, bytes - scratch)) return false;
            scratch = bytes;
            return true;
        }

        boolean retain(long bytes) {
            if (!cursor.reserve(budget, bytes)) return false;
            memory += bytes;
            return true;
        }

        @Override public void close() {
            cursor.includeScratch(scratch);
            budget.release(scratch);
            scratch = 0;
        }
    }

    /** A mapped term can expand into several target coordinates. Charge the
     * actual source columns that participate, including integer storage. */
    final long mappedBytes(CountModelViews.View view, ExactLinearProgram.Constraint row) {
        var coordinates = view.substitution().coordinates();
        long bytes = 256L + words(row.upper());
        for (var term : row.terms().entrySet()) {
            budget.check();
            int id = term.getKey();
            if (id < 0 || id >= coordinates.size()) return -1;
            var expression = coordinates.get(id);
            bytes += words(expression.constant()) + words(term.getValue());
            for (var coefficient : expression.terms().values()) {
                budget.check();
                bytes += 512 + words(coefficient) + words(term.getValue());
            }
        }
        return bytes;
    }

    final long proofBytes(CountModelViews.View view) {
        long bytes = 1024L + 512L * view.rows().size() + 1024L * (view.shape().terms() + 2L * view.lower().length);
        if (view.substitution() != null) for (var expression : view.substitution().coordinates()) {
            budget.check();
            bytes += 1024L * (1L + expression.terms().size());
        }
        return bytes;
    }

    static long words(BigInteger value) { return 4L * ((value.bitLength() + 31L) / 32); }

    @Override public void close() {
        lifts.clear();
        budget.release(memory);
        memory = 0;
    }
}
