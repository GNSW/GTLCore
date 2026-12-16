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
import java.util.Set;

/** Select a recipe's zero-based run in the original word, including untracked runs in its offset. */
final class JitRunPositions {
    private final Map<String, Row> rows;

    // Each entry starts at a recipe-local rank and a word-wide offset. A shared
    // child contributes its row once, with a stride across all copies of the child.
    private record Entry(BigInteger rank, BigInteger offset, Row child, BigInteger stride) {}

    private static final class Row {
        final List<Entry> entries = new ArrayList<>(1);
        BigInteger count = BigInteger.ZERO;

        void append(BigInteger offset, BigInteger amount, Row child, BigInteger stride) {
            entries.add(new Entry(count, offset, child, stride));
            count = count.add(amount);
        }

        Entry select(BigInteger index) {
            int lo = 0, hi = entries.size();
            while (hi - lo > 1) {
                int mid = (lo + hi) >>> 1;
                if (entries.get(mid).rank.compareTo(index) <= 0) lo = mid;
                else hi = mid;
            }
            return entries.get(lo);
        }
    }

    BigInteger position(String recipe, BigInteger index) {
        Row row = rows.get(recipe);
        if (row == null || index.signum() < 0 || index.compareTo(row.count) >= 0)
            throw new IndexOutOfBoundsException(recipe + " run " + index);
        BigInteger base = BigInteger.ZERO;
        while (true) {
            Entry entry = row.select(index);
            index = index.subtract(entry.rank);
            base = base.add(entry.offset);
            row = entry.child;
            if (row == null) return base.add(index);
            if (index.compareTo(row.count) >= 0) {
                var qr = index.divideAndRemainder(row.count);
                base = base.add(entry.stride.multiply(qr[0]));
                index = qr[1];
            }
        }
    }

    // Only shared or repeated sequences need separate rows. Inline ordinary
    // nesting to avoid copying a growing recipe map at each level of a long chain.
    private record Part(Node node, BigInteger copies) {}
    private static final Part EMPTY = new Part(null, BigInteger.ZERO);

    private static final class Node {
        final PlanStep.Batch batch;
        final List<Part> parts;
        boolean used, shared;
        Map<String, Row> rows;
        BigInteger width;

        Node(PlanStep.Batch batch, List<Part> parts) {
            this.batch = batch;
            this.parts = parts;
            for (Part part : parts) {
                part.node.shared |= part.node.used || !part.copies.equals(BigInteger.ONE);
                part.node.used = true;
            }
        }

        void build(Set<String> tracked) {
            rows = new HashMap<>();
            width = BigInteger.ZERO;
            var stack = new ArrayDeque<Part>();
            push(stack);
            while (!stack.isEmpty()) {
                var part = stack.pop();
                var node = part.node;
                if (node.batch != null) {
                    var runs = part.copies.multiply(BigInteger.valueOf(node.batch.runs()));
                    if (tracked.contains(node.batch.recipe()))
                        rows.computeIfAbsent(node.batch.recipe(), k -> new Row()).append(width, runs, null, null);
                    width = width.add(runs);
                } else if (!node.shared) {
                    node.push(stack);
                } else {
                    node.rows.forEach((id, child) -> rows.computeIfAbsent(id, k -> new Row())
                            .append(width, part.copies.multiply(child.count), child, node.width));
                    width = width.add(part.copies.multiply(node.width));
                }
            }
        }

        void push(ArrayDeque<Part> stack) {
            for (int i = parts.size() - 1; i >= 0; i--) stack.push(parts.get(i));
        }
    }

    private static final class Frame {
        final PlanStep step;
        int child;
        Frame(PlanStep step) { this.step = step; }
    }

    JitRunPositions(PlanStep root, Set<String> tracked) {
        if (tracked.isEmpty()) {
            rows = Map.of();
            return;
        }
        var done = new IdentityHashMap<PlanStep, Part>();
        var order = new ArrayList<Node>();
        var stack = new ArrayDeque<Frame>();
        stack.push(new Frame(root));
        while (!stack.isEmpty()) {
            var frame = stack.peek();
            var step = frame.step;
            PlanStep child = null;
            if (step instanceof PlanStep.Sequence s && frame.child < s.children().size())
                child = s.children().get(frame.child++);
            else if (step instanceof PlanStep.Repeat r && r.times() > 0 && frame.child++ == 0) child = r.body();
            if (child != null) {
                if (!done.containsKey(child)) stack.push(new Frame(child));
                continue;
            }
            stack.pop();
            Part part;
            if (step instanceof PlanStep.Batch batch) {
                part = batch.runs() == 0 ? EMPTY : new Part(new Node(batch, List.of()), BigInteger.ONE);
            } else if (step instanceof PlanStep.Repeat r) {
                var body = r.times() == 0 ? EMPTY : done.get(r.body());
                part = body == EMPTY ? EMPTY : new Part(body.node, body.copies.multiply(BigInteger.valueOf(r.times())));
            } else {
                var parts = new ArrayList<Part>();
                for (var item : ((PlanStep.Sequence) step).children()) {
                    var next = done.get(item);
                    if (next == EMPTY) continue;
                    int last = parts.size() - 1;
                    if (last >= 0 && parts.get(last).node == next.node)
                        parts.set(last, new Part(next.node, parts.get(last).copies.add(next.copies)));
                    else parts.add(next);
                }
                if (parts.size() <= 1) part = parts.isEmpty() ? EMPTY : parts.get(0);
                else {
                    var node = new Node(null, parts);
                    order.add(node);
                    part = new Part(node, BigInteger.ONE);
                }
            }
            done.put(step, part);
        }
        Part word = done.get(root);
        var top = new Node(null, word == EMPTY ? List.of() : List.of(word));
        for (var node : order) if (node.shared) node.build(tracked);
        top.build(tracked);
        rows = top.rows;
    }
}
