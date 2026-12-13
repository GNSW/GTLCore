// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.ArrayList;
import java.util.function.BooleanSupplier;

/**
 * Worker-only exact word factorization. Keep the failure links in pages so
 * neither allocating scratch nor following a long mismatch chain monopolizes
 * a slice. Counts and selected recipe IDs are both part of a letter.
 */
final class JitWidePeriod {
    private final PlanStep.Sequence source;
    private final ArrayList<int[]> links = new ArrayList<>();
    private int position = 1, matched;
    private PlanStep.Sequence unit;

    JitWidePeriod(PlanStep.Sequence source) { this.source = source; }

    boolean advance(long deadline, BooleanSupplier cancelled) {
        var blocks = source.children();
        for (int work = 0; work < 2048; work++) {
            if ((work & 63) == 0 && cancelled.getAsBoolean()) return false;
            if (work > 0 && (work & 255) == 0 && System.nanoTime() - deadline >= 0) return false;
            if (position == blocks.size()) {
                int period = position - matched;
                unit = period > 1 && period < position && position % period == 0
                        ? FrozenPlanSteps.owned(blocks.subList(0, period)) : source;
                return true;
            }
            if (!(blocks.get(position) instanceof PlanStep.Batch next) ||
                    !(blocks.get(matched) instanceof PlanStep.Batch prev)) {
                unit = source;
                return true;
            }
            if (next.equals(prev)) matched++;
            else if (matched > 0) {
                matched = link(matched - 1);
                continue;
            }
            int page = position >>> 10;
            if (page == links.size()) links.add(new int[1024]);
            links.get(page)[position & 1023] = matched;
            position++;
        }
        return false;
    }

    private int link(int i) { return links.get(i >>> 10)[i & 1023]; }

    PlanStep.Sequence unit() { return unit; }
    long bytes() { return 128L + 4160L * links.size(); }
}
