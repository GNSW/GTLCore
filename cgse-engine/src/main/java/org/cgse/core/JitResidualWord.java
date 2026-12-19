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

/** Remove a prefix of each recipe's occurrences while retaining the serial order of all other runs. */
final class JitResidualWord {
    private JitResidualWord() {}

    static PlanStep remove(PlanStep witness, Map<String, BigInteger> accepted) {
        // A cut is the exclusive end of the last removed run in the ORIGINAL word.
        var cuts = new HashMap<String, BigInteger>();
        accepted.forEach((id, n) -> {
            if (n.signum() < 0) throw new IllegalArgumentException("Negative accepted count for " + id);
            if (n.signum() > 0) cuts.put(id, n);
        });
        if (!cuts.isEmpty()) {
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
