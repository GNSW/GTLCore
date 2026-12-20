// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Remove a prefix of each recipe's occurrences while retaining the serial order of all other runs. */
final class JitResidualWord {
    private JitResidualWord() {}

    static PlanStep remove(PlanStep witness, Map<String, BigInteger> accepted) {
        return remove(witness, accepted, Function.identity());
    }

    static <T> PlanStep remove(PlanStep witness, Map<String, T> payments, Function<T, BigInteger> paid) {
        var cuts = new HashMap<String, BigInteger>();
        payments.forEach((id, entry) -> {
            var n = paid.apply(entry);
            if (n.signum() < 0) throw new IllegalArgumentException("Negative accepted count for " + id);
            if (n.signum() > 0) cuts.put(id, n);
        });
        if (!cuts.isEmpty()) {
            if (witness instanceof PlanStep.Sequence seq && batches(seq))
                return remainder(seq, cuts);
            if (witness instanceof PlanStep.Repeat loop && loop.body() instanceof PlanStep.Sequence body &&
                    batches(body)) return repeated(body, loop.times(), cuts);
            // For arbitrary nesting convert each paid count to the exclusive
            // end of its last removed run in the original word.
            var positions = new JitRunPositions(witness, cuts.keySet());
            cuts.replaceAll((id, n) -> {
                try {
                    return positions.position(id, n.subtract(BigInteger.ONE)).add(BigInteger.ONE);
                } catch (IndexOutOfBoundsException e) {
                    throw new IllegalArgumentException("Accepted count exceeds witness for " + id, e);
                }
            });
        }
        Node root = index(witness, cuts);
        if (root == null) return new PlanStep.Sequence(List.of());
        if (cuts.isEmpty()) return witness;
        var stack = new ArrayDeque<Frame>();
        stack.push(new Frame(root, BigInteger.ZERO));
        while (!stack.isEmpty()) {
            var frame = stack.peek();
            var child = frame.next();
            if (child == null) {
                frame.finish();
                stack.pop();
                if (!stack.isEmpty()) stack.peek().append(frame.node);
            } else if (child.until == null || frame.start.add(child.length).compareTo(child.until) <= 0) {
                frame.append(child);
            } else stack.push(new Frame(child, frame.start));
        }
        return root.result == null ? new PlanStep.Sequence(List.of()) : root.result;
    }

    private static boolean batches(PlanStep.Sequence sequence) {
        for (var child : sequence.children()) if (!(child instanceof PlanStep.Batch)) return false;
        return true;
    }

    // No repeated subtree. Delete the exact prefix of each binding in
    // encounter order without building rank and interval indexes.
    private static PlanStep remainder(PlanStep.Sequence sequence, Map<String, BigInteger> cuts) {
        var kept = new ArrayList<PlanStep>();
        for (var child : sequence.children()) {
            var batch = (PlanStep.Batch) child;
            if (batch.runs() == 0) continue;
            var n = cuts.get(batch.recipe());
            if (n == null) kept.add(batch);
            else if (n.bitLength() > 63 || n.longValue() > batch.runs())
                cuts.put(batch.recipe(), n.subtract(BigInteger.valueOf(batch.runs())));
            else {
                cuts.remove(batch.recipe());
                long left = batch.runs() - n.longValue();
                if (left > 0) kept.add(new PlanStep.Batch(batch.recipe(), left));
            }
        }
        if (!cuts.isEmpty())
            throw new IllegalArgumentException("Accepted count exceeds witness for " + cuts.keySet().iterator().next());
        return kept.size() == 1 ? kept.get(0) : FrozenPlanSteps.owned(kept);
    }

    private static final class Progress {
        BigInteger per = BigInteger.ZERO, pending = BigInteger.ZERO;
        long turns;

        void split(BigInteger runs, long limit) {
            if (per.bitLength() <= 63 && runs.bitLength() <= 63) {
                turns = runs.longValue() / per.longValue();
                pending = BigInteger.valueOf(runs.longValue() % per.longValue());
            } else {
                var qr = runs.divideAndRemainder(per);
                if (qr[0].bitLength() > 63) throw new IllegalArgumentException("Excess runs");
                turns = qr[0].longValue();
                pending = qr[1];
            }
            if (turns > limit || turns == limit && pending.signum() > 0)
                throw new IllegalArgumentException("Excess runs");
        }
    }

    // One row per distinct binding. Each batch passes through at most
    // three states: removed, partially paid, and fully retained. Group
    // adjacent turns with identical remainders, sharing every unchanged
    // part between consecutive states.
    private static PlanStep repeated(PlanStep.Sequence body, long times, Map<String, BigInteger> cuts) {
        var rows = new HashMap<String, Progress>();
        for (var step : body.children()) {
            var b = (PlanStep.Batch) step;
            if (b.runs() == 0) continue;
            var row = rows.computeIfAbsent(b.recipe(), k -> new Progress());
            row.per = row.per.add(BigInteger.valueOf(b.runs()));
        }
        for (var e : cuts.entrySet()) {
            var row = rows.get(e.getKey());
            if (row == null) throw new IllegalArgumentException("Unknown run " + e.getKey());
            row.split(e.getValue(), times);
        }
        long lo = times, hi = 0;
        for (var row : rows.values()) {
            lo = Math.min(lo, row.turns);
            hi = Math.max(hi, row.pending.signum() == 0 ? row.turns : row.turns + 1);
        }
        var parts = new ArrayList<PlanStep>();
        if (hi > lo) {
            var tree = new TurnTree(body.children(), 0, body.children().size(), rows);
            while (lo < hi) {
                tree.advance(lo);
                // A row at the minimum quotient still has at least one
                // unpaid run in this turn. Visibility only increases.
                long end = Math.min(hi, tree.next);
                parts.add(end == lo + 1 ? tree.visible : new PlanStep.Repeat(tree.visible, end - lo));
                lo = end;
            }
        }
        if (times > hi) parts.add(times == hi + 1 ? body : new PlanStep.Repeat(body, times - hi));
        return parts.size() == 1 ? parts.get(0) : FrozenPlanSteps.owned(parts);
    }

    // A batch becoming visible only invalidates the logarithmic path
    // from its slot to the root. Tree depth depends on list width only.
    private static final class TurnTree {
        final TurnTree left, right;
        final PlanStep.Batch batch;
        long next, partial;
        PlanStep visible;

        TurnTree(List<PlanStep> steps, int from, int to, Map<String, Progress> rows) {
            if (from + 1 == to) {
                left = right = null;
                batch = (PlanStep.Batch) steps.get(from);
                if (batch.runs() == 0) {
                    next = Long.MAX_VALUE;
                    return;
                }
                var row = rows.get(batch.recipe());
                next = row.turns;
                if (row.pending.signum() == 0) return;
                if (row.pending.bitLength() > 63 || row.pending.longValue() >= batch.runs()) {
                    row.pending = row.pending.subtract(BigInteger.valueOf(batch.runs()));
                    next++;
                } else {
                    partial = batch.runs() - row.pending.longValue();
                    row.pending = BigInteger.ZERO;
                }
            } else {
                batch = null;
                int mid = (from + to) >>> 1;
                left = new TurnTree(steps, from, mid, rows);
                right = new TurnTree(steps, mid, to, rows);
                next = Math.min(left.next, right.next);
            }
        }

        void advance(long turn) {
            if (next > turn) return;
            if (batch == null) {
                left.advance(turn);
                right.advance(turn);
                next = Math.min(left.next, right.next);
                visible = left.visible == null ? right.visible : right.visible == null ? left.visible :
                        new PlanStep.Sequence(List.of(left.visible, right.visible));
            } else if (partial > 0) {
                visible = new PlanStep.Batch(batch.recipe(), partial);
                partial = 0;
                next++;
            } else {
                visible = batch;
                next = Long.MAX_VALUE;
            }
        }
    }

    // One cached rendering per structural node. Visits are chronological, so a
    // retained leaf stays retained. A removed leaf is reusable only up to its cut.
    // Minima propagate to ancestors, including when the same child occurs twice.
    private static final class Node {
        PlanStep source; // null on intermediate nodes introduced by balancing
        final Node first, second;
        final long copies;
        final BigInteger length;
        BigInteger until; // null means indefinitely
        PlanStep result;

        Node(PlanStep.Batch batch, BigInteger cut) {
            source = batch;
            length = BigInteger.valueOf(batch.runs());
            first = second = null;
            copies = 0;
            until = cut;
            if (cut == null) result = batch;
        }

        Node(Node first, Node second, long copies) {
            this.first = first;
            this.second = second;
            this.copies = copies;
            length = second == null ? first.length.multiply(BigInteger.valueOf(copies)) : first.length.add(second.length);
            until = BigInteger.ZERO;
        }
    }

    private static final class Frame {
        final Node node;
        BigInteger start, until;
        long used;
        final List<PlanStep> parts = new ArrayList<>();

        Frame(Node node, BigInteger start) {
            this.node = node;
            this.start = start;
        }

        Node next() {
            if (used == node.copies) return null;
            return used == 0 || node.second == null ? node.first : node.second;
        }

        void append(Node child) {
            long n = 1;
            if (node.second == null) {
                // Jump over identical whole turns. A turn straddling a cut is used exactly once.
                n = node.copies - used;
                if (child.until != null) {
                    var stable = child.until.subtract(start).divide(child.length);
                    n = Math.max(1, stable.min(BigInteger.valueOf(n)).longValueExact());
                }
            }
            if (child.result != null) parts.add(n == 1 ? child.result : new PlanStep.Repeat(child.result, n));
            if (child.until != null && (until == null || child.until.compareTo(until) < 0)) until = child.until;
            used += n;
            start = start.add(child.length.multiply(BigInteger.valueOf(n)));
        }

        void finish() {
            if (node.source instanceof PlanStep.Batch batch) {
                if (node.until == null || node.until.compareTo(start) <= 0) {
                    node.result = batch;
                    node.until = null;
                } else if (node.until.compareTo(start.add(node.length)) < 0) {
                    long left = start.add(node.length).subtract(node.until).longValueExact();
                    node.result = new PlanStep.Batch(batch.recipe(), left);
                }
                return;
            }
            node.until = until;
            // With no pending cut all leaves are retained. Keep unchanged
            // sequence boundaries (in particular the body of a complete loop).
            if (until == null && node.source != null) node.result = node.source;
            else node.result = parts.isEmpty() ? null : parts.size() == 1 ? parts.get(0) : FrozenPlanSteps.owned(parts);
        }
    }

    private static Node index(PlanStep witness, Map<String, BigInteger> cuts) {
        var done = new IdentityHashMap<PlanStep, Node>();
        var stack = new ArrayDeque<PlanStep>();
        stack.push(witness);
        while (!stack.isEmpty()) {
            var step = stack.peek();
            if (done.containsKey(step)) { stack.pop(); continue; }
            if (step instanceof PlanStep.Batch b) {
                done.put(step, b.runs() == 0 ? null : new Node(b, cuts.get(b.recipe())));
            } else if (step instanceof PlanStep.Repeat r) {
                if (r.times() > 0 && !done.containsKey(r.body())) { stack.push(r.body()); continue; }
                var body = done.get(r.body());
                done.put(step, r.times() == 0 || body == null ? null :
                        r.times() == 1 ? body : new Node(body, null, r.times()));
            } else {
                var children = ((PlanStep.Sequence) step).children();
                for (var child : children) if (!done.containsKey(child)) stack.push(child);
                if (stack.peek() != step) continue;
                done.put(step, join(children, 0, children.size(), done));
            }
            var node = done.get(step);
            if (node != null && node.source == null) node.source = step;
            stack.pop();
        }
        return done.get(witness);
    }

    // Balance wide words so a single recipe changing between successive turns
    // rebuilds only a logarithmic path. Recursion here depends only on list width.
    private static Node join(List<PlanStep> children, int lo, int hi, IdentityHashMap<PlanStep, Node> done) {
        if (lo == hi) return null;
        if (hi - lo == 1) return done.get(children.get(lo));
        int mid = (lo + hi) >>> 1;
        var left = join(children, lo, mid, done);
        var right = join(children, mid, hi, done);
        return left == null ? right : right == null ? left : new Node(left, right, 2);
    }
}
