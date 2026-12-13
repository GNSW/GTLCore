// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.function.ToLongFunction;

/**
 * A witness boundary in the ready graph. Cursor owns the unopened suffix.
 * A paid wave owns exactly the intervening debt, even if optimization is later
 * disabled. No per-period arrays are built at publication, installation or push.
 */
final class JitOrderedRegion<K> {
    private static final BigInteger MAX = BigInteger.valueOf(Long.MAX_VALUE);
    private final PlanStep original;
    private PlanCursor cursor;
    private PlanStep.Sequence unit;
    private BigInteger turns;
    private final JitOptimizer<K> optimizer;
    private final JitOptimizer.Slot<K> slot;
    private boolean touched;
    private long width, remaining;
    private int block;

    JitOrderedRegion(PlanStep original, JitOptimizer<K> optimizer, boolean allowAnalysis) {
        this.original = original;
        this.optimizer = optimizer;
        cursor = new PlanCursor(original);
        slot = allowAnalysis && original instanceof PlanStep.Repeat repeat && repeat.times() > 1 &&
                repeat.body() instanceof PlanStep.Sequence body && body.children().size() > 1
                ? optimizer.register(body, repeat.times()) : null;
    }

    private PlanStep.Batch debt(int i, long runs) {
        return new PlanStep.Batch(((PlanStep.Batch) unit.children().get(i)).recipe(), runs);
    }

    private long count(int i) {
        return Math.multiplyExact(width, ((PlanStep.Batch) unit.children().get(i)).runs());
    }

    private BigInteger availableTurns() {
        if (turns != null) return turns;
        int factor = slot.body.children().size() / slot.unit.children().size();
        return BigInteger.valueOf(cursor.wholeTurns(slot.body)).multiply(BigInteger.valueOf(factor));
    }

    private long eligible() {
        return slot == null || slot.proof == null || width != 0 ? 0 : ExactAmounts.capped(availableTurns());
    }

    private PlanStep.Batch first() {
        if (turns == null) return cursor.current();
        return turns.signum() == 0 ? null : (PlanStep.Batch) unit.children().get(0);
    }

    PlanStep.Batch current() {
        if (width != 0) return debt(block, remaining);
        var first = first();
        long n = eligible();
        if (n < 2) return first;
        return new PlanStep.Batch(first.recipe(), Math.min(n, Long.MAX_VALUE / first.runs()) * first.runs());
    }

    long limit(long requested, ToLongFunction<K> forecast, long ceiling) {
        long n = eligible();
        if (n < 2) return requested;
        long first = first().runs();
        if (requested <= first) return requested;
        n = slot.proof.limit(Math.min(n, 1 + (requested - 1) / first), forecast, ceiling);
        if (n == 1) optimizer.guardMisses++;
        return Math.min(requested, n * first);
    }

    void accepted(long runs) {
        touched = true;
        if (width == 0) {
            long first = first().runs();
            if (turns == null && runs <= first) {
                optimizer.serialDispatches++;
                cursor.dispatched(runs);
                return;
            }
            // Reconstruct from the actual grant. A partial first block leaves
            // its own debt ahead of all the other columns in this wave.
            width = 1 + (runs - 1) / first;
            if (turns == null) {
                // Ownership transfers only on acceptance, at an aligned
                // boundary. The unit is an immutable exact factor of the body.
                turns = availableTurns();
                unit = slot.unit;
                cursor = null;
            }
            turns = turns.subtract(BigInteger.valueOf(width));
            block = 0;
            remaining = count(0);
            if (width > 1) optimizer.applied++;
        }
        if (width > 1) optimizer.batchedDispatches++;
        else optimizer.serialDispatches++;
        remaining -= runs;
        if (remaining == 0) {
            if (++block == unit.children().size()) width = 0;
            else remaining = count(block);
        }
    }

    void close() { optimizer.retire(slot); }

    PlanStep snapshot() {
        if (!touched) return original;
        // No optimizer state in the save. Reify the paid wave only when a
        // snapshot is requested, keeping the unopened turns compressed.
        if (turns == null) {
            if (slot != null && cursor.wholeTurns(slot.body) > 0)
                return new PlanStep.Repeat(slot.body, cursor.wholeTurns(slot.body));
            return cursor.remainingSteps();
        }
        var pending = new ArrayList<PlanStep>();
        if (width != 0) {
            pending.add(debt(block, remaining));
            for (int i = block + 1; i < unit.children().size(); i++) pending.add(debt(i, count(i)));
        }
        // The factor is at most the number of explicit children. Thus two
        // long Repeat levels suffice even when their product exceeds long.
        if (turns.signum() > 0) {
            var counts = turns.divideAndRemainder(MAX);
            if (counts[0].signum() > 0) pending.add(new PlanStep.Repeat(
                    new PlanStep.Repeat(unit, Long.MAX_VALUE), counts[0].longValueExact()));
            if (counts[1].signum() > 0) pending.add(new PlanStep.Repeat(unit, counts[1].longValueExact()));
        }
        if (pending.size() == 1) return pending.get(0);
        return FrozenPlanSteps.owned(pending);
    }
}
