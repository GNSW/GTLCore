// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.AbstractList;
import java.util.List;
import java.util.RandomAccess;

/**
 * Immutable children of a repeat that needed several long opcodes. Keep
 * the source factor for arithmetic folds. Iteration, equality and storage
 * still see the actual split instructions. Decoded plans need no annotation.
 */
final class WideRepeat extends AbstractList<PlanStep> implements RandomAccess {
    final PlanStep body;
    final BigInteger count;
    private final List<PlanStep> code;

    private WideRepeat(PlanStep body, BigInteger count, PlanStep.Sequence word) {
        this.body = body;
        this.count = count;
        this.code = word.children();
    }

    @Override public int size() { return code.size(); }
    @Override public PlanStep get(int index) { return code.get(index); }

    static WideRepeat of(PlanStep step) {
        return step instanceof PlanStep.Sequence s && s.children() instanceof WideRepeat w ? w : null;
    }

    static PlanStep encode(PlanStep body, BigInteger count) {
        var word = expand(body, count);
        // Keep only the outer factor, not all intermediate quotients.
        return word instanceof PlanStep.Sequence sequence ?
                new PlanStep.Sequence(new WideRepeat(body, count, sequence)) : word;
    }

    private static PlanStep expand(PlanStep body, BigInteger count) {
        if (count.bitLength() <= 63) return PlanStep.repeat(body, count);
        // Balance the radix expansion. A linear quotient chain retains
        // growing exact counters when re-indexing a partially paid word.
        int limbs = Math.max(1, (count.bitLength() - 1) / (2 * (Long.SIZE - 1)));
        BigInteger[] division = count.divideAndRemainder(ExactAmounts.LONG_MAX.pow(limbs));
        if (limbs == 1) {
            PlanStep full = expand(new PlanStep.Repeat(body, Long.MAX_VALUE), division[0]);
            return division[1].signum() == 0 ? full :
                    new PlanStep.Sequence(List.of(full, new PlanStep.Repeat(body, division[1].longValueExact())));
        }
        PlanStep full = expand(body, division[0]);
        for (int i = 0; i < limbs; i++) full = new PlanStep.Repeat(full, Long.MAX_VALUE);
        return division[1].signum() == 0 ? full : new PlanStep.Sequence(List.of(full, expand(body, division[1])));
    }
}
