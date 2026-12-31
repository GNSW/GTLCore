// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Counts a shared program in topological order, without expanding call occurrences. */
public final class PlanCountComputation {

    private final Deque<Frame> stack = new ArrayDeque<>();
    private Map<PlanStep, BigInteger> weights = new IdentityHashMap<>();
    private List<PlanStep> order = new ArrayList<>();
    private final Map<String, BigInteger> counts = new LinkedHashMap<>();
    private final PlanStep root;
    private boolean indexed, complete;
    private int cursor, child;
    private RepeatedBatch.Product product;

    public PlanCountComputation(PlanStep step) {
        root = step;
        stack.push(new Frame(step));
        weights.put(step, BigInteger.ZERO);
    }

    /**
     * Stop at the index barrier when only active bindings are needed. Every
     * traversed edge has positive multiplicity, including a compact wide
     * repeat. Do not form large run products just to test positivity.
     */
    Set<String> stepSupport(PlanningBudget budget) {
        if (!indexed) advance(budget, true);
        return indexed ? Collections.unmodifiableSet(counts.keySet()) : null;
    }

    private static final long ENTRY_BYTES = 144L;

    /** Temporary index until the caller takes ownership of the result. */
    long indexBytes() {
        return weights == null ? 0 : 640L + ENTRY_BYTES * (counts.size() + (long) weights.size());
    }

    long nextIndexBytes() {
        return indexBytes() + (indexed ? 0 : ENTRY_BYTES);
    }

    public boolean step(PlanningBudget budget) {
        return advance(budget, false);
    }

    private boolean advance(PlanningBudget budget, boolean indexOnly) {
        if (complete) return true;
        do {
            if (budget != null) budget.check();
            if (!indexed) {
                if (stack.isEmpty()) {
                    indexed = true;
                    weights.put(root, BigInteger.ONE);
                    cursor = order.size() - 1;
                    if (indexOnly) return false;
                    continue;
                }
                Frame frame = stack.peek();
                PlanStep next = null;
                if (frame.step instanceof PlanStep.Repeat repeat && repeat.times() > 0 && frame.child++ == 0) next = repeat.body();
                else if (frame.step instanceof PlanStep.Sequence sequence) {
                    var children = sequence.children();
                    if (children instanceof WideRepeat wide) {
                        if (frame.child++ == 0) next = wide.body;
                    } else if (frame.child < children.size()) next = children.get(frame.child++);
                }
                if (next == null) {
                    if (frame.step instanceof PlanStep.Batch batch && batch.runs() > 0) counts.putIfAbsent(batch.recipe(), BigInteger.ZERO);
                    order.add(frame.step);
                    stack.pop();
                } else if (next instanceof PlanStep.Batch batch) {
                    // A leaf has no successors. Preserve first-encounter order,
                    // then credit it directly from each parent's total weight.
                    if (batch.runs() > 0) counts.putIfAbsent(batch.recipe(), BigInteger.ZERO);
                } else {
                    // A repeated leaf is still one recipe occurrence in the
                    // ordered index. Its multiplicity belongs to this edge.
                    var first = RepeatedBatch.first(next);
                    if (first != null) counts.putIfAbsent(first.recipe(), BigInteger.ZERO);
                    else if (!weights.containsKey(next)) {
                        weights.put(next, BigInteger.ZERO);
                        stack.push(new Frame(next));
                    }
                }
                // The index owner checks memory at each structural step.
                // One edge can introduce at most one recipe or one node.
                return false;
            }
            if (cursor < 0) {
                complete = true;
                // Drop completed scratch without synchronous array scans. Every
                // indexed edge has positive multiplicity (zero repeats are not
                // traversed), and only positive batches were inserted in counts.
                // Consequently no zero count can survive the propagation.
                order = null;
                weights = null;
                continue;
            }
            PlanStep node = order.get(cursor);
            // In reverse postorder every parent has finished contributing.
            // Do not retain increasingly wide counts along nested repeats.
            BigInteger copies = node instanceof PlanStep.Sequence ? weights.get(node) : weights.remove(node);
            if (node instanceof PlanStep.Batch) {
                credit(node, copies);
            } else if (node instanceof PlanStep.Repeat repeat) {
                if (repeat.times() > 0) creditRepeat(repeat, copies);
            } else {
                var children = ((PlanStep.Sequence) node).children();
                if (children instanceof WideRepeat wide) {
                    credit(wide.body, copies.equals(BigInteger.ONE) ? wide.count : wide.count.multiply(copies));
                } else if (child < children.size()) {
                    credit(children.get(child++), copies);
                    continue;
                }
                weights.remove(node);
            }
            cursor--;
            child = 0;
        } while (!complete && budget != null && budget.continueTurn());
        return complete;
    }

    private void creditRepeat(PlanStep.Repeat repeat, BigInteger copies) {
        // Only carry across adjacent nodes in reverse postorder. No
        // other edge can still reach that child. A nonzero weight means
        // another parent has already paid it, so flush before the merge.
        var factor = BigInteger.valueOf(repeat.times());
        if (repeat.body() instanceof PlanStep.Repeat inner && inner.times() > 0 &&
                cursor > 0 && order.get(cursor - 1) == inner && weights.get(inner).signum() == 0) {
            if (product == null) product = new RepeatedBatch.Product();
            product.add(factor);
            weights.put(inner, copies);
        } else {
            if (product != null) factor = product.finish(factor);
            credit(repeat.body(), copies.equals(BigInteger.ONE) ? factor : copies.multiply(factor));
        }
    }

    private void credit(PlanStep step, BigInteger copies) {
        if (step instanceof PlanStep.Batch batch) {
            if (batch.runs() == 0) return;
            BigInteger runs = batch.runs() == 1 ? copies : BigInteger.valueOf(batch.runs());
            if (batch.runs() != 1 && !copies.equals(BigInteger.ONE)) runs = runs.multiply(copies);
            counts.merge(batch.recipe(), runs, BigInteger::add);
        } else {
            var first = RepeatedBatch.first(step);
            if (first == null) weights.merge(step, copies, BigInteger::add);
            else {
                BigInteger runs = RepeatedBatch.runs(step, first);
                if (!copies.equals(BigInteger.ONE)) runs = runs.multiply(copies);
                counts.merge(first.recipe(), runs, BigInteger::add);
            }
        }
    }

    boolean counts(PlanStep word) { return complete && root == word; }

    public Map<String, BigInteger> result() {
        if (!complete) throw new IllegalStateException("Counts incomplete");
        return Collections.unmodifiableMap(counts);
    }

    // Tick-side admission is a bound on distinct program edges. Finishing
    // a frame or propagating its weight does not encounter another edge.
    static Map<String, BigInteger> bounded(PlanStep step, int edges) {
        var computation = new PlanCountComputation(step);
        while (!computation.stack.isEmpty()) {
            int nodes = computation.order.size();
            computation.advance(null, true);
            if (nodes == computation.order.size() && --edges < 0) return Map.of();
        }
        while (!computation.step(null)) { /* each indexed edge at most once */ }
        return computation.result();
    }

    public static Map<String, BigInteger> of(PlanStep step) {
        PlanCountComputation computation = new PlanCountComputation(step);
        while (!computation.step(null)) { /* bounded by program structure */ }
        return computation.result();
    }

    private static final class Frame {

        final PlanStep step;
        int child;

        Frame(PlanStep step) {
            this.step = step;
        }
    }
}
