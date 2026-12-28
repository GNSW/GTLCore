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
            if (witness instanceof PlanStep.Sequence seq && flat(seq.children()))
                return remainder(seq.children(), cuts);
            if (witness instanceof PlanStep.Repeat loop && flatBody(loop))
                return remainder(List.of(loop), cuts);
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

    private static boolean flatBody(PlanStep.Repeat loop) {
        return loop.body() instanceof PlanStep.Batch ||
                loop.body() instanceof PlanStep.Sequence seq && batches(seq);
    }

    // A sequence of plain batches and disjoint periods can be paid left to
    // right, without rank/select or a second copy of the whole plan tree.
    // A shared body could make this traversal quadratic. Leave DAGs and
    // nested periods to the indexed path.
    private static boolean flat(List<PlanStep> pieces) {
        IdentityHashMap<PlanStep, Boolean> seen = null;
        for (var piece : pieces) {
            if (piece instanceof PlanStep.Batch) continue;
            if (!(piece instanceof PlanStep.Repeat loop)) return false;
            if (loop.times() == 0) continue;
            if (seen == null) seen = new IdentityHashMap<>();
            if (seen.put(loop.body(), Boolean.TRUE) != null || !flatBody(loop)) return false;
        }
        return true;
    }

    private static PlanStep remainder(List<PlanStep> pieces, Map<String, BigInteger> cuts) {
        var kept = new ArrayList<PlanStep>();
        for (var child : pieces) {
            if (child instanceof PlanStep.Repeat loop) {
                if (loop.times() > 0) repeated(loop, cuts, kept);
                continue;
            }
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

        // Remaining credit belongs to the next occurrence of this
        // binding. Only the final unspent credit is an overpayment.
        void take(String id, long times, Map<String, BigInteger> cuts) {
            var runs = cuts.remove(id);
            if (runs == null) return;
            var total = per.multiply(BigInteger.valueOf(times));
            if (runs.compareTo(total) >= 0) {
                turns = times;
                if (!runs.equals(total)) cuts.put(id, runs.subtract(total));
                return;
            }
            if (per.bitLength() <= 63 && runs.bitLength() <= 63) {
                turns = runs.longValue() / per.longValue();
                pending = BigInteger.valueOf(runs.longValue() % per.longValue());
            } else {
                var qr = runs.divideAndRemainder(per);
                turns = qr[0].longValueExact();
                pending = qr[1];
            }
        }
    }

    // One row per distinct binding. Each batch passes through at most
    // three states: removed, partially paid, and fully retained. Group
    // adjacent turns with identical remainders, sharing every unchanged
    // part between consecutive states.
    private static void repeated(PlanStep.Repeat loop, Map<String, BigInteger> cuts, List<PlanStep> parts) {
        var body = loop.body();
        var steps = body instanceof PlanStep.Sequence seq ? seq.children() : List.of(body);
        var times = loop.times();
        var rows = new HashMap<String, Progress>();
        for (var step : steps) {
            var b = (PlanStep.Batch) step;
            if (b.runs() == 0) continue;
            var row = rows.computeIfAbsent(b.recipe(), k -> new Progress());
            row.per = row.per.add(BigInteger.valueOf(b.runs()));
        }
        if (rows.isEmpty()) return;
        long lo = times, hi = 0;
        for (var entry : rows.entrySet()) {
            var row = entry.getValue();
            row.take(entry.getKey(), times, cuts);
            lo = Math.min(lo, row.turns);
            hi = Math.max(hi, row.pending.signum() == 0 ? row.turns : row.turns + 1);
        }
        if (hi > lo) {
            var tree = new TurnTree(steps, 0, steps.size(), rows);
            while (lo < hi) {
                tree.advance(lo);
                // A row at the minimum quotient still has at least one
                // unpaid run in this turn. Visibility only increases.
                long end = Math.min(hi, tree.next);
                parts.add(end == lo + 1 ? tree.visible : new PlanStep.Repeat(tree.visible, end - lo));
                lo = end;
            }
        }
        if (hi == 0) parts.add(loop);
        else if (times > hi) parts.add(times - hi == 1 ? body : new PlanStep.Repeat(body, times - hi));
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
        final BigInteger copies;
        final BigInteger length;
        BigInteger until; // null means indefinitely
        PlanStep result;

        Node(PlanStep.Batch batch, BigInteger cut) {
            source = batch;
            length = BigInteger.valueOf(batch.runs());
            first = second = null;
            copies = BigInteger.ZERO;
            until = cut;
            if (cut == null) result = batch;
        }

        Node(Node first, Node second, BigInteger copies) {
            this.first = first;
            this.second = second;
            this.copies = copies;
            length = second == null ? first.length.multiply(copies) : first.length.add(second.length);
            until = BigInteger.ZERO;
        }
    }

    private static final class Frame {
        final Node node;
        BigInteger start, until;
        BigInteger left;
        final List<PlanStep> parts = new ArrayList<>();

        Frame(Node node, BigInteger start) {
            this.node = node;
            this.start = start;
            left = node.copies;
        }

        Node next() {
            if (left.signum() == 0) return null;
            return node.second == null || left.equals(BigInteger.TWO) ? node.first : node.second;
        }

        void append(Node child) {
            if (child.until != null && (until == null || child.until.compareTo(until) < 0)) until = child.until;
            if (node.second != null) {
                if (child.result != null) parts.add(child.result);
                left = left.equals(BigInteger.TWO) ? BigInteger.ONE : BigInteger.ZERO;
                start = start.add(child.length);
                return;
            }
            // Emit a run of identical residual bodies up to the next cut.
            var n = left;
            if (child.until != null) {
                var stable = child.until.subtract(start).divide(child.length);
                n = stable.min(n).max(BigInteger.ONE);
            }
            if (child.result != null) {
                if (n.equals(BigInteger.ONE)) parts.add(child.result);
                else if (n.bitLength() <= 63) parts.add(new PlanStep.Repeat(child.result, n.longValue()));
                else parts.add(PlanStep.repeat(child.result, n));
            }
            left = left.subtract(n);
            start = start.add(child.length.multiply(n));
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
            var wide = WideRepeat.of(step);
            if (step instanceof PlanStep.Batch b) {
                done.put(step, b.runs() == 0 ? null : new Node(b, cuts.get(b.recipe())));
            } else if (wide != null || step instanceof PlanStep.Repeat) {
                PlanStep key;
                if (wide != null) key = wide.body;
                else {
                    var r = (PlanStep.Repeat) step;
                    key = r.times() == 0 ? null : RepeatedBatch.body(r, done);
                }
                if (key != null && !done.containsKey(key)) { stack.push(key); continue; }
                var body = done.get(key);
                if (body == null) done.put(step, null);
                else {
                    var n = wide == null ? RepeatedBatch.factor(step, key, false) : wide.count;
                    done.put(step, n.equals(BigInteger.ONE) ? body : new Node(body, null, n));
                }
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
        return left == null ? right : right == null ? left : new Node(left, right, BigInteger.TWO);
    }
}
