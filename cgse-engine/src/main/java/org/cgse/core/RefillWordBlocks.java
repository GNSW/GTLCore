// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Exact adjacent copies in a reversed execution word. Equal first atoms
 * give candidate periods of any length. No digest ever proves a match. */
final class RefillWordBlocks implements AutoCloseable {
    private enum Phase { INDEX, FIND, MATCH, EXTEND, BODY, EMIT, OUTPUT, DONE }
    private final PlanningBudget budget;
    private final List<PlanStep> reverse;
    private Map<PlanStep.Batch, Integer> batches = new HashMap<>();
    private Map<PlanStep, Integer> composites = new IdentityHashMap<>();
    private int[] previous, following;
    private int indexed, minimum, outer;
    private List<PlanStep> groups = new ArrayList<>(), output = new ArrayList<>(), body;
    private PlanStep result;
    private Phase phase = Phase.INDEX;
    private int position, candidate = -1, period, offset, copies, next;
    private long memory, anchors, indexBytes;
    private boolean changed, spans;

    RefillWordBlocks(List<PlanStep> reverse, PlanningBudget budget, int minimum) {
        if (minimum < 2) throw new IllegalArgumentException("A block must contain at least two events");
        this.reverse = reverse;
        this.budget = budget;
        this.minimum = minimum;
    }

    boolean step() {
        if (phase == Phase.DONE) return true;
        int size = reverse.size();
        do {
            budget.check();
            switch (phase) {
                case INDEX -> {
                    if (previous == null) {
                        indexBytes = 288L + 8L * size;
                        reserve(indexBytes);
                        previous = new int[size];
                        following = new int[size];
                    }
                    if (indexed == size) {
                        batches = null; composites = null;
                        budget.release(anchors); memory -= anchors;
                        phase = Phase.FIND;
                    } else {
                        PlanStep atom = reverse.get(indexed);
                        int prior = atom instanceof PlanStep.Batch batch ?
                                index(batches, batch) : index(composites, atom);
                        previous[indexed] = prior; following[indexed] = size;
                        if (prior >= 0) {
                            following[prior] = indexed;
                            spans |= indexed - prior >= 2 && indexed + 1 < size &&
                                    same(reverse.get(prior + 1), reverse.get(indexed + 1));
                        }
                        indexed++;
                    }
                }
                case FIND -> {
                    if (position == size) {
                        if (!changed) { phase = Phase.DONE; return true; }
                        next = groups.size(); phase = Phase.OUTPUT;
                    } else {
                        candidate = following[candidate < 0 ? position : candidate];
                        period = candidate - position;
                        if (period > (size - position) / 2) {
                            reserve(32); groups.add(reverse.get(position++)); candidate = -1;
                        } else if (period >= minimum) {
                            offset = 1; phase = Phase.MATCH;
                        }
                    }
                }
                case MATCH -> {
                    if (!same(reverse.get(position + offset), reverse.get(candidate + offset))) phase = Phase.FIND;
                    else if (++offset == period) { copies = 2; offset = 0; phase = Phase.EXTEND; }
                }
                case EXTEND -> {
                    if (copies == (size - position) / period ||
                            !same(reverse.get(position + offset), reverse.get(position + copies * period + offset))) {
                        reserve(64); body = new ArrayList<>(); next = period; phase = Phase.BODY;
                    } else if (++offset == period) { copies++; offset = 0; }
                }
                case BODY -> {
                    if (next > 0) { reserve(32); body.add(reverse.get(position + --next)); }
                    else {
                        candidate = following[position + (copies - 1) * period];
                        phase = Phase.EMIT;
                    }
                }
                case EMIT -> {
                    // A surrounding period can remain hidden behind an indivisible
                    // inner run. Only revisit if the first atom actually recurs.
                    int end = position + copies * period;
                    if (candidate < end) { candidate = following[candidate]; break; }
                    int distance = candidate - position;
                    if (distance <= (size - position) / 2 && (outer == 0 || distance < outer)) outer = distance;
                    reserve(160);
                    groups.add(new PlanStep.Repeat(FrozenPlanSteps.owned(body), copies)); body = null;
                    position = end; candidate = -1; changed = true; phase = Phase.FIND;
                }
                case OUTPUT -> {
                    if (next > 0) { reserve(32); output.add(groups.get(--next)); }
                    else { reserve(64); result = FrozenPlanSteps.owned(output); phase = Phase.DONE; return true; }
                }
                default -> throw new IllegalStateException("Unexpected block phase " + phase);
            }
        } while (budget.continueTurn());
        return false;
    }

    private <T> int index(Map<T, Integer> positions, T key) {
        Integer last = positions.get(key);
        if (last == null) { reserve(128); anchors += 128; }
        positions.put(key, indexed);
        return last == null ? -1 : last;
    }

    /** The caller has discarded any previous grouped candidate. Reuse both
     * occurrence links when looking for an enclosing period or a gapped pair. */
    boolean widen() {
        if (phase != Phase.DONE) throw new IllegalStateException("Incomplete block search");
        result = null;
        groups = new ArrayList<>(); output = new ArrayList<>();
        budget.release(memory - indexBytes); memory = indexBytes;
        if (outer == 0) return false;
        minimum = outer; outer = 0;
        position = 0; candidate = -1; changed = false; phase = Phase.FIND;
        return true;
    }

    List<PlanStep> reverse() { return reverse; }
    int previous(int position) { return previous[position]; }
    boolean hasSpans() { return spans; }

    static boolean same(PlanStep a, PlanStep b) {
        // Composite equals/hashCode recurse through the entire execution DAG.
        return a == b || a instanceof PlanStep.Batch x && b instanceof PlanStep.Batch y &&
                x.runs() == y.runs() && x.recipe().equals(y.recipe());
    }
    PlanStep result() { return result; }
    private void reserve(long bytes) { budget.reserve(bytes); memory += bytes; }
    @Override public void close() {
        batches = null; composites = null; previous = null; following = null;
        groups = null; output = null; body = null;
        budget.release(memory); memory = 0;
    }
}
