// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.LongConsumer;

/** Replace leaves once per shared node, preserving order and unchanged program identities. */
final class PlanRewrite {

    private PlanRewrite() {}

    private static final class Frame {

        final PlanStep step;
        int next, copied;
        ArrayList<PlanStep> children;
        PlanStep mapped;

        Frame(PlanStep step) {
            this.step = step;
        }

        PlanStep child() {
            if (step instanceof PlanStep.Repeat repeat) return next++ == 0 ? repeat.body() : null;
            if (step instanceof PlanStep.Sequence sequence && next < sequence.children().size()) return sequence.children().get(next++);
            return null;
        }
    }

    /** Replacement bodies are already compiled; only the original program is traversed. */
    static PlanStep batches(PlanStep root, Function<PlanStep.Batch, PlanStep> replace, PlanningBudget budget) {
        return batches(root, replace, budget, ignored -> {});
    }

    /** Transfer successful result reservations to the owning strategy's lifetime. */
    static PlanStep batches(PlanStep root, Function<PlanStep.Batch, PlanStep> replace, PlanningBudget budget, LongConsumer retain) {
        return batches(root, replace, budget, retain, false);
    }

    // Non-leaf identity is essential: hashing a shared sequence by value
    // could visit an exponential number of occurrences. For a pure expansion
    // each equal leaf can instead use one row of the same rewrite workspace.
    private static final class Memo {
        final IdentityHashMap<PlanStep, PlanStep> nodes = new IdentityHashMap<>();
        final HashMap<PlanStep.Batch, PlanStep> leaves;

        Memo(boolean share) { leaves = share ? new HashMap<>() : null; }

        PlanStep get(PlanStep step) {
            if (leaves == null || !(step instanceof PlanStep.Batch batch)) return nodes.get(step);
            var mapped = leaves.get(batch);
            // The parent's copy-on-change check needs the original reference.
            return batch.equals(mapped) ? batch : mapped;
        }

        void put(PlanStep key, PlanStep value) {
            if (leaves != null && key instanceof PlanStep.Batch batch) leaves.put(batch, value);
            else nodes.put(key, value);
        }
    }

    /** Opt in only when a replacement depends exclusively on the recipe id and exact batch count. */
    static PlanStep batches(PlanStep root, Function<PlanStep.Batch, PlanStep> replace, PlanningBudget budget,
                            LongConsumer retain, boolean share) {
        try (var cursor = new Cursor(root, replace, budget, share)) {
            while (!cursor.step()) { /* deterministic macro expansion */ }
            return cursor.take(retain);
        }
    }

    /** At most one DAG edge, node replacement or child copy per visit. */
    static final class Cursor implements AutoCloseable {
        /** Receives a node after its children. Null retains this node and
         * resumes the same rule on the next charged visit. */
        interface Rule { PlanStep rewrite(PlanStep step); }
        private final PlanStep root;
        private final Function<PlanStep.Batch, PlanStep> replace;
        private final Rule rule;
        private final PlanningBudget budget;
        private final Memo memo;
        private final ArrayDeque<Frame> stack = new ArrayDeque<>();
        private long workspace, retained;

        Cursor(PlanStep root, Function<PlanStep.Batch, PlanStep> replace, PlanningBudget budget, boolean share) {
            this(root, replace, budget, share, null);
        }

        Cursor(PlanStep root, PlanningBudget budget, Rule rule) {
            this(root, batch -> batch, budget, false, rule);
        }

        private Cursor(PlanStep root, Function<PlanStep.Batch, PlanStep> replace,
                       PlanningBudget budget, boolean share, Rule rule) {
            this.root = root;
            this.replace = replace;
            this.rule = rule;
            this.budget = budget;
            memo = new Memo(share);
            push(root);
        }

        private void push(PlanStep node) {
            reserve(128);
            workspace += 128;
            stack.push(new Frame(node));
        }

        private void reserve(long bytes) {
            if (rule == null) budget.reserve(bytes);
            else if (!budget.tryReserveSpare(bytes))
                throw new PlanningBudget.Exhausted(PlanningBudget.Limit.MEMORY_LIMIT);
        }

        boolean step() {
            if (stack.isEmpty()) return true;
            budget.check();
            Frame frame = stack.peek();
            if (frame.mapped == null) frame.mapped = map(frame);
            if (frame.mapped == null) return false;
            var result = rule == null ? frame.mapped : rule.rewrite(frame.mapped);
            if (result == null) return false;
            memo.put(frame.step, result);
            stack.pop();
            return stack.isEmpty();
        }

        private PlanStep map(Frame frame) {
            PlanStep child = frame.child();
            if (child != null) {
                if (memo.get(child) == null) push(child);
                return null;
            }
            PlanStep result = frame.step;
            if (frame.step instanceof PlanStep.Batch batch) result = Objects.requireNonNull(replace.apply(batch));
            else if (frame.step instanceof PlanStep.Repeat repeat) {
                PlanStep body = memo.get(repeat.body());
                if (body != repeat.body()) {
                    reserve(64);
                    retained += 64;
                    result = new PlanStep.Repeat(body, repeat.times());
                }
            } else if (frame.step instanceof PlanStep.Sequence sequence) {
                if (frame.copied < sequence.children().size()) {
                    int i = frame.copied++;
                    PlanStep original = sequence.children().get(i), replacement = memo.get(original);
                    if (frame.children == null && original != replacement) {
                        long bytes = 64L + 8L * sequence.children().size();
                        reserve(bytes);
                        retained += bytes;
                        frame.children = new ArrayList<>(sequence.children().size());
                        // Revisit the immutable prefix incrementally, including
                        // when only the last member of a wide sequence changed.
                        frame.copied = 0;
                        return null;
                    }
                    if (frame.children != null) frame.children.add(replacement);
                    return null;
                }
                if (frame.children != null) result = FrozenPlanSteps.owned(frame.children);
            }
            return result;
        }

        PlanStep take(LongConsumer retain) {
            if (!stack.isEmpty()) throw new IllegalStateException("Rewrite incomplete");
            retain.accept(retained);
            retained = 0;
            return memo.get(root);
        }

        @Override public void close() {
            budget.release(workspace + retained);
            workspace = retained = 0;
        }
    }
}
