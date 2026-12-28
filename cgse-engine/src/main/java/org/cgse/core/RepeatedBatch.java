// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.IdentityHashMap;

/**
 * Arithmetic views of contiguous runs split across long opcodes.
 * These shapes are common in PlanStep.batch for large counts. Only the
 * arithmetic folds use this view. The executable word stays unchanged.
 */
final class RepeatedBatch {
    private RepeatedBatch() {}

    static PlanStep.Batch first(PlanStep step) {
        PlanStep.Batch tail = null;
        if (step instanceof PlanStep.Sequence span && span.children().size() == 2 &&
                span.children().get(1) instanceof PlanStep.Batch last) {
            // PlanStep.batch also emits [Batch, Batch] when the quotient is one.
            step = span.children().get(0);
            tail = last;
        }
        if (step instanceof PlanStep.Repeat repeat && repeat.times() > 0) step = repeat.body();
        else if (tail == null) return null;
        return step instanceof PlanStep.Batch first && first.runs() > 0 &&
                (tail == null || first.recipe().equals(tail.recipe())) ? first : null;
    }

    /** Called only with the head returned by first(step). */
    static BigInteger runs(PlanStep step, PlanStep.Batch first) {
        long tail = 0;
        if (step instanceof PlanStep.Sequence span) {
            step = span.children().get(0);
            tail = ((PlanStep.Batch) span.children().get(1)).runs();
        }
        BigInteger total = BigInteger.valueOf(first.runs());
        long copies = step instanceof PlanStep.Repeat r ? r.times() : 1;
        if (copies != 1) total = total.multiply(BigInteger.valueOf(copies));
        return tail == 0 ? total : total.add(BigInteger.valueOf(tail));
    }

    // Avoid materializing a growing BigInteger for every wrapper of
    // a nested word. Reuse an already indexed DAG suffix when possible.
    static PlanStep body(PlanStep.Repeat step, IdentityHashMap<PlanStep, ?> indexed) {
        PlanStep child = step.body();
        while (child instanceof PlanStep.Repeat r && r.times() != 0 && !indexed.containsKey(child))
            child = r.body();
        return child;
    }

    // A level i holds a product of 2^i factors. Merge equal-sized
    // blocks while carrying, never rescan an unbounded repeat chain.
    static final class Product {
        private final BigInteger[] levels = new BigInteger[Integer.SIZE];
        private int size;

        void add(BigInteger x) {
            int i = 0;
            while (levels[i] != null) {
                x = levels[i].multiply(x);
                levels[i++] = null;
            }
            levels[i] = x;
            size++;
        }

        BigInteger finish(BigInteger x) {
            while (size != 0) {
                int i = Integer.numberOfTrailingZeros(size);
                x = levels[i].multiply(x);
                levels[i] = null;
                size &= size - 1;
            }
            return x;
        }
    }

    static BigInteger factor(PlanStep step, PlanStep body, boolean neutral) {
        Product product = null;
        while (step != body) {
            var repeat = (PlanStep.Repeat) step;
            if (repeat.times() == 0) return BigInteger.ZERO;
            int power = 1;
            step = repeat.body();
            while (step != body && ((PlanStep.Repeat) step).times() == repeat.times()) {
                step = ((PlanStep.Repeat) step).body();
                power++;
            }
            // Positive repetitions of a stock-neutral word have the same
            // prefix extrema. Its execution count still needs the full factor.
            if (!neutral && repeat.times() != 1) {
                var factor = BigInteger.valueOf(repeat.times());
                if (power > 1) factor = factor.pow(power);
                if (step == body) return product == null ? factor : product.finish(factor);
                if (product == null) product = new Product();
                product.add(factor);
            }
        }
        return product == null ? BigInteger.ONE : product.finish(BigInteger.ONE);
    }
}
