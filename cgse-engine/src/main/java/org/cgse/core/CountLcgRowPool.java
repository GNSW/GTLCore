// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.function.IntConsumer;

/** Activity is optional; row identities and proof premises are never removed. */
final class CountLcgRowPool implements AutoCloseable {

    private final PlanningBudget budget;
    private final Runnable charge;
    private final int original, desired;
    // Metadata exists only for derived rows. If memory runs short, omit
    // ageing for the suffix. Its rows remain active and usable as reasons.
    private static final class Entry {
        boolean active = true;
        int pins, lastUseful, lastWake, visits, gains;
        long costs;
    }
    private final java.util.ArrayList<Entry> derived = new java.util.ArrayList<>();
    private long memory, slept, woke, skipped, pinChecks;
    private int size, activeDerived, epoch = -1, cursor;

    CountLcgRowPool(int original, int variables, PlanningBudget budget, Runnable charge) {
        this.size = this.original = original;
        this.budget = budget;
        this.charge = charge;
        desired = Math.max(32, 2 * variables);
    }

    void added(int id, int decision) {
        if (id != size) return;
        charge.run();
        // Entry, list reference and amortized backing array.
        long bytes = derived.isEmpty() ? 192 : 64;
        if (!budget.tryReserveSpare(bytes)) return;
        memory += bytes;
        Entry row = new Entry();
        row.lastUseful = row.lastWake = decision;
        derived.add(row);
        size++;
        activeDerived++;
    }

    boolean active(int id) {
        if (id < original || id >= size || derived.get(id - original).active) return true;
        skipped++;
        return false;
    }

    void pin(int id) {
        if (id < original || id >= size) return;
        charge.run();
        if (!derived.get(id - original).active) throw new IllegalStateException("Sleeping propagation reason");
        derived.get(id - original).pins++;
        pinChecks++;
    }

    void unpin(int id) {
        if (id < original || id >= size) return;
        charge.run();
        if (--derived.get(id - original).pins < 0) throw new IllegalStateException("Unbalanced row pin");
    }

    void observed(int id, int gain, long work, int decision) {
        if (id < original || id >= size) return;
        charge.run();
        if (derived.get(id - original).visits < Integer.MAX_VALUE) derived.get(id - original).visits++;
        long cost = Math.max(1, work);
        derived.get(id - original).costs = derived.get(id - original).costs > Long.MAX_VALUE - cost ? Long.MAX_VALUE : derived.get(id - original).costs + cost;
        derived.get(id - original).gains = (int) Math.min(Integer.MAX_VALUE, derived.get(id - original).gains + (long) gain);
        if (gain > 0) derived.get(id - original).lastUseful = decision;
    }

    /** Bounded ageing, then round-robin reconsideration of every sleeping row. */
    void maintain(int decision, IntConsumer deactivate, IntConsumer activate) {
        if (size == original || decision / 32 == epoch) return;
        epoch = decision / 32;
        if (activeDerived > desired) {
            double totalYield = 0;
            int candidates = 0;
            for (int id = original; id < size; id++) {
                charge.run();
                if (derived.get(id - original).active && derived.get(id - original).pins == 0) {
                    totalYield += productivity(id);
                    candidates++;
                }
            }
            double mean = candidates == 0 ? 0 : totalYield / candidates;
            for (int id = original; id < size && activeDerived > desired; id++) {
                charge.run();
                if (!derived.get(id - original).active || derived.get(id - original).pins != 0 || derived.get(id - original).visits < 4 || decision - derived.get(id - original).lastUseful < 64 || decision - derived.get(id - original).lastWake < 64) continue;
                if (productivity(id) > mean) continue;
                derived.get(id - original).active = false;
                activeDerived--;
                slept++;
                deactivate.accept(id);
            }
        }
        int quota = Math.max(1, desired / 32), inspected = 0;
        while (quota > 0 && inspected < size - original) {
            if (cursor < original || cursor >= size) cursor = original;
            int id = cursor++;
            inspected++;
            charge.run();
            if (derived.get(id - original).active || decision - derived.get(id - original).lastWake < 64) continue;
            derived.get(id - original).active = true;
            activeDerived++;
            derived.get(id - original).lastWake = decision;
            woke++;
            activate.accept(id);
            quota--;
        }
    }

    void restart(int decision, IntConsumer activate) {
        for (int id = original; id < size; id++) {
            charge.run();
            if (derived.get(id - original).active) continue;
            derived.get(id - original).active = true;
            activeDerived++;
            derived.get(id - original).lastWake = decision;
            woke++;
            activate.accept(id);
        }
    }

    private double productivity(int id) {
        return (double) derived.get(id - original).gains / Math.max(1, derived.get(id - original).costs);
    }

    String diagnostic() {
        return "slept=" + slept + "; woke=" + woke + "; skipped=" + skipped + "; pins=" + pinChecks + "; active=" + activeDerived;
    }

    @Override
    public void close() {
        derived.clear();
        budget.release(memory);
        memory = 0;
    }
}
