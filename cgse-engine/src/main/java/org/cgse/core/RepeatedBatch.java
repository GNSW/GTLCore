// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;

/**
 * A constant-size view of a contiguous run split across long opcodes.
 * These shapes are common in PlanStep.batch for large counts. Only the
 * arithmetic folds use this view. The executable word stays unchanged.
 */
final class RepeatedBatch {
    private RepeatedBatch() {}

    static PlanStep.Batch first(PlanStep step) {
        if (step instanceof PlanStep.Sequence span && span.children().size() == 2 &&
                span.children().get(0) instanceof PlanStep.Repeat head &&
                head.body() instanceof PlanStep.Batch first &&
                span.children().get(1) instanceof PlanStep.Batch tail &&
                first.recipe().equals(tail.recipe())) step = head;
        return step instanceof PlanStep.Repeat repeat && repeat.times() > 0 &&
                repeat.body() instanceof PlanStep.Batch first && first.runs() > 0 ? first : null;
    }

    /** Called only with the head returned by first(step). */
    static BigInteger runs(PlanStep step, PlanStep.Batch first) {
        long tail = 0;
        if (step instanceof PlanStep.Sequence span) {
            step = span.children().get(0);
            tail = ((PlanStep.Batch) span.children().get(1)).runs();
        }
        BigInteger total = BigInteger.valueOf(first.runs());
        long copies = ((PlanStep.Repeat) step).times();
        if (copies != 1) total = total.multiply(BigInteger.valueOf(copies));
        return tail == 0 ? total : total.add(BigInteger.valueOf(tail));
    }
}
