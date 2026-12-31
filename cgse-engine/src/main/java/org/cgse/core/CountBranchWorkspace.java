// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;

/** Estimates branch-owned storage. Propagation, elimination, LP, scheduling
 * and optional caches have their own reservations in the same ledger. */
final class CountBranchWorkspace {
    private CountBranchWorkspace() {}

    private static final long PREPROCESSING_LIMIT = 2L << 20;

    // A 16 KiB page avoids reserving for every edge and every new binding.
    private static long pages(long bytes) {
        return (bytes + 16_383L) & ~16_383L;
    }

    static long model(RecipeCountModel<?> model, int guards) {
        long n = model.recipes.size(), keys = model.keys.size();
        long rows = model.constraints.size() + (long) guards;
        // Allow half the fixed space for small words. The remainder covers
        // branch state, snapshots and scratch. Count vectors, material maps,
        // row references and physical ports scale with the original model.
        long bytes = (128L << 10) + 1536L * n + 768L * keys + 192L * rows +
                64L * (model.incidences + n + keys);
        return pages(bytes);
    }

    // Lifted words can outlive their source before the first worker turn.
    // Estimate unvisited storage from the already bound counts, allowing
    // one leaf and an interior node per firing up to the old workspace.
    // Never expand repeats. Tiny encodings fit in a single 16 KiB page,
    // even when their represented quantities are enormous.
    static long include(long estimate, BigInteger firings) {
        if (estimate >= PREPROCESSING_LIMIT || firings == null || firings.signum() <= 0) return estimate;
        return firings.bitLength() > 31 ? PREPROCESSING_LIMIT :
                Math.min(PREPROCESSING_LIMIT, estimate + 96L * firings.intValue());
    }

    static long opening(long estimate, PlanStep word, long paid) {
        return estimate > paid && remaining(word, 64) < 0 ? pages(estimate) - paid : 0;
    }

    private static int remaining(PlanStep word, int allowance) {
        if (--allowance < 0) return -1;
        if (word instanceof PlanStep.Repeat repeat) return remaining(repeat.body(), allowance);
        if (word instanceof PlanStep.Sequence seq) {
            if (seq.children().size() > allowance) return -1;
            for (var child : seq.children()) {
                allowance = remaining(child, allowance);
                if (allowance < 0) break;
            }
        }
        return allowance;
    }

    static long additional(RecipeCountModel<?> model, int seeds, long nodes, long edges,
                           long pending, int frames) {
        // An identity-shared child occupies a slot at each occurrence.
        // Include the pending deque and room for leaves not collected yet.
        long word = 192L * nodes + 16L * edges + 64L * pending;
        long bindings = 512L * model.recipes.size() + 1024L * (model.keys.size() + (long) seeds);
        // At most one new frame can be pushed by the next fold step. A
        // suspended parent can keep three material maps (need, delta, peak).
        // The active frame itself is covered by the material allowance above.
        long fold = frames * (768L + 512L * model.keys.size());
        long bytes = (16L << 10) + word + bindings + fold;
        return Math.max(0L, pages(bytes) - (64L << 10));
    }

    static long retained(AllocationSearch.Candidate<?> assembly, long edges) {
        // The candidate already counted distinct nodes and exact plan maps.
        // Include the preference, receipt and sequence slots in the handoff.
        return pages((16L << 10) + assembly.witnessBytes() + 16L * edges);
    }
}
