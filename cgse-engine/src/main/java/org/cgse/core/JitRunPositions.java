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

/**
 * Select a zero-based recipe run or the run consuming a zero-based unit of
 * material. Offsets include even the untracked runs of the original word.
 */
final class JitRunPositions {
    // Material columns have identity keys distinct from all recipe names.
    static final class Material {}
    record Debit(Material key, BigInteger amount) {}

    private final Map<Object, Row> rows;

    // Each entry starts at a recipe-local rank and a word-wide offset. A shared
    // child contributes its row once, with a stride across all copies of the child.
    // A leaf uses the stride field for the number of units consumed per run
    // (null for an ordinary run). Both indexes share the entire word traversal.
    private record Entry(BigInteger rank, BigInteger offset, Row child, BigInteger stride) {}

    private static final class Row {
        final List<Entry> entries = new ArrayList<>(1);
        BigInteger count = BigInteger.ZERO;

        void append(BigInteger offset, BigInteger amount, Row child, BigInteger stride) {
            entries.add(new Entry(count, offset, child, stride));
            count = count.add(amount);
        }

        // Paid recipe and material ranks usually advance along a row.
        // Shared children can jump back on a repeat. Only reuse a cursor
        // after comparing against the current rank and its successor.
        int lastRank, lastOffset;

        private boolean reaches(int pos, long index, boolean byOffset) {
            Entry e = entries.get(pos);
            var key = byOffset ? e.offset : e.rank;
            return key.bitLength() <= 63 && key.longValue() <= index;
        }

        int floor(long index, boolean byOffset) {
            int hi = entries.size();
            if (hi == 1) return 0;
            int lo = byOffset ? lastOffset : lastRank;
            if (lo > 0 && !reaches(lo, index, byOffset)) {
                hi = lo;
                lo = 0;
            } else {
                if (lo + 1 == hi || !reaches(lo + 1, index, byOffset)) return lo;
                lo++;
            }
            if (lo + 1 < hi && reaches(lo + 1, index, byOffset)) {
                lo++;
                while (hi - lo > 1) {
                    int mid = (lo + hi) >>> 1;
                    if (reaches(mid, index, byOffset)) lo = mid;
                    else hi = mid;
                }
            }
            if (byOffset) lastOffset = lo;
            else lastRank = lo;
            return lo;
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
        return select(row, index);
    }

    // One monotone counter per binding or charged material. Keep small
    // payments unboxed. On promotion the same row and rank semantics apply.
    static final class Cursor {
        private final Row row;
        private long index;
        private BigInteger wide;

        private Cursor(Row row) { this.row = row; }

        void credit(long runs, long unit) {
            if (runs <= 0 || unit <= 0) throw new IllegalArgumentException("Nonpositive rank credit");
            if (wide == null && runs <= (Long.MAX_VALUE - index) / unit) index += runs * unit;
            else wide = exact().add(BigInteger.valueOf(runs).multiply(BigInteger.valueOf(unit)));
        }

        BigInteger exact() { return wide == null ? BigInteger.valueOf(index) : wide; }

        BigInteger next() {
            if (row == null) return null;
            if (wide == null) {
                if (row.count.bitLength() <= 63 && index >= row.count.longValue()) return null;
                long at = selectSmall(row, index);
                if (at >= 0) return BigInteger.valueOf(at);
            }
            var count = exact();
            return count.compareTo(row.count) >= 0 ? null : selectWide(row, count);
        }

        long span(long stop) {
            if (wide != null) throw new IllegalStateException("Paid runs exceed the prefix");
            return beforeSmall(row, stop) - index;
        }
    }

    // Uncontested recipes still need a paid count for snapshots but
    // never select an occurrence. In that case the row is absent.
    Cursor cursor(Object key) { return new Cursor(rows.get(key)); }

    // Number of occurrences of one recipe strictly before a word offset.
    // A prefix intersects at most one incomplete child at each level.
    BigInteger before(String recipe, BigInteger stop) {
        Row row = rows.get(recipe);
        if (stop.signum() >= 0 && stop.bitLength() <= 63)
            return BigInteger.valueOf(beforeSmall(row, stop.longValue()));
        BigInteger base = BigInteger.ZERO;
        while (row != null) {
            var entries = row.entries;
            int lo = 0, hi = entries.size();
            if (stop.compareTo(entries.get(0).offset) <= 0) break;
            while (hi - lo > 1) {
                int mid = (lo + hi) >>> 1;
                if (entries.get(mid).offset.compareTo(stop) < 0) lo = mid;
                else hi = mid;
            }
            Entry entry = entries.get(lo);
            var end = hi == entries.size() ? row.count : entries.get(hi).rank;
            var span = stop.subtract(entry.offset);
            if (entry.child == null) return base.add(entry.rank.add(span).min(end));
            base = base.add(entry.rank);
            if (span.compareTo(entry.stride) >= 0) {
                var qr = span.divideAndRemainder(entry.stride);
                var full = qr[0].multiply(entry.child.count);
                var count = end.subtract(entry.rank);
                if (full.compareTo(count) >= 0) return base.add(count);
                base = base.add(full);
                span = qr[1];
            }
            stop = span;
            row = entry.child;
        }
        return base;
    }

    // Recipe ranks never exceed their word offsets. A whole child consumes
    // at least as much space as the number of its recipe runs. Thus every
    // partial rank and product below is bounded by the original stop.
    private static long beforeSmall(Row row, long stop) {
        long base = 0;
        while (row != null && stop > 0) {
            int i = row.floor(stop - 1, true);
            Entry e = row.entries.get(i);
            if (e.offset.bitLength() > 63 || e.offset.longValue() >= stop) break;
            long rank = e.rank.longValue();
            var end = i + 1 == row.entries.size() ? row.count : row.entries.get(i + 1).rank;
            long count = end.bitLength() > 63 ? Long.MAX_VALUE : end.longValue() - rank;
            long span = stop - e.offset.longValue();
            base += rank;
            if (e.child == null) return base + Math.min(span, count);
            if (e.stride.bitLength() <= 63 && span >= e.stride.longValue()) {
                long full = span / e.stride.longValue() * e.child.count.longValue();
                if (full >= count) return base + count;
                base += full;
                span %= e.stride.longValue();
            }
            stop = span;
            row = e.child;
        }
        return base;
    }

    /** Exclusive end of the covered prefix, or null if the entire bill is covered. */
    BigInteger firstUnpaid(Material key, BigInteger supplied) {
        Row row = rows.get(key);
        return row == null || supplied.compareTo(row.count) >= 0 ? null : select(row, supplied);
    }

    // A small index can still point into a long word. Ranks selected
    // below are <= index. Check both offsets and strides before narrowing,
    // and restart the pure lookup at full precision on any overflow.
    private static long selectSmall(Row row, long index) {
        long base = 0;
        while (true) {
            Entry entry = row.entries.get(row.floor(index, false));
            index -= entry.rank.longValue();
            if (entry.offset.bitLength() > 63) return -1;
            base += entry.offset.longValue();
            if (base < 0) return -1;
            row = entry.child;
            if (row == null) {
                if (entry.stride != null)
                    index = entry.stride.bitLength() > 63 ? 0 : index / entry.stride.longValue();
                return base + index;
            }
            if (row.count.bitLength() <= 63 && index >= row.count.longValue()) {
                long repeats = index / row.count.longValue();
                if (entry.stride.bitLength() > 63 || repeats > (Long.MAX_VALUE - base) / entry.stride.longValue()) return -1;
                base += entry.stride.longValue() * repeats;
                index %= row.count.longValue();
            }
        }
    }

    private static BigInteger select(Row row, BigInteger index) {
        if (index.bitLength() <= 63) {
            var result = selectSmall(row, index.longValue());
            if (result >= 0) return BigInteger.valueOf(result);
        }
        return selectWide(row, index);
    }

    private static BigInteger selectWide(Row row, BigInteger index) {
        BigInteger base = BigInteger.ZERO;
        while (true) {
            Entry entry = row.select(index);
            index = index.subtract(entry.rank);
            base = base.add(entry.offset);
            row = entry.child;
            if (row == null) {
                if (entry.stride != null && !entry.stride.equals(BigInteger.ONE)) index = index.divide(entry.stride);
                return base.add(index);
            }
            if (index.compareTo(row.count) >= 0) {
                var qr = index.divideAndRemainder(row.count);
                base = base.add(entry.stride.multiply(qr[0]));
                index = qr[1];
            }
        }
    }

    // Only shared or repeated sequences need separate rows. Inline ordinary
    // nesting to avoid copying a growing recipe map at each level of a long chain.
    // A leaf is already a run count. Only composite words need a
    // separate node, shared indexing and a repetition multiplier.
    private record Part(String recipe, Node node, BigInteger copies) {
        boolean sameBody(Part other) {
            return node != null ? node == other.node : recipe.equals(other.recipe);
        }

        Part withCopies(BigInteger count) { return new Part(recipe, node, count); }
    }

    private static final Part EMPTY = new Part(null, null, BigInteger.ZERO);

    private static BigInteger product(BigInteger a, BigInteger b) {
        return a.equals(BigInteger.ONE) ? b : b.equals(BigInteger.ONE) ? a : a.multiply(b);
    }

    private static final class Node {
        final List<Part> parts;
        boolean used, shared;
        Map<Object, Row> rows;
        BigInteger width;

        Node(List<Part> parts) {
            this.parts = parts;
            for (Part part : parts) if (part.node != null) {
                part.node.shared |= part.node.used || !part.copies.equals(BigInteger.ONE);
                part.node.used = true;
            }
        }

        void build(Set<String> tracked, Map<String, List<Debit>> charges) {
            rows = new HashMap<>();
            width = BigInteger.ZERO;
            var stack = new ArrayDeque<Part>();
            push(stack);
            while (!stack.isEmpty()) {
                var part = stack.pop();
                var node = part.node;
                if (node == null) {
                    var runs = part.copies;
                    if (tracked.contains(part.recipe))
                        rows.computeIfAbsent(part.recipe, k -> new Row()).append(width, runs, null, null);
                    var debits = charges.get(part.recipe);
                    if (debits != null) {
                        for (var debit : debits) {
                            var units = debit.amount.equals(BigInteger.ONE) ? runs : runs.multiply(debit.amount);
                            rows.computeIfAbsent(debit.key, k -> new Row()).append(width, units, null, debit.amount);
                        }
                    }
                    width = width.add(runs);
                } else if (!node.shared) {
                    node.push(stack);
                } else {
                    node.rows.forEach((id, child) -> rows.computeIfAbsent(id, k -> new Row())
                            .append(width, product(part.copies, child.count), child, node.width));
                    width = width.add(product(part.copies, node.width));
                }
            }
        }

        void push(ArrayDeque<Part> stack) {
            for (int i = parts.size() - 1; i >= 0; i--) stack.push(parts.get(i));
        }
    }

    private static Part partOf(PlanStep step, Map<PlanStep, Part> done) {
        if (step instanceof PlanStep.Batch batch)
            return batch.runs() == 0 ? EMPTY : new Part(batch.recipe(), null, BigInteger.valueOf(batch.runs()));
        return done.get(step);
    }

    private static final class Frame {
        final PlanStep step;
        PlanStep body;
        int child;
        Frame(PlanStep step) { this.step = step; }
    }

    JitRunPositions(PlanStep root, Set<String> tracked) {
        this(root, tracked, Map.of());
    }

    JitRunPositions(PlanStep root, Set<String> tracked, Map<String, List<Debit>> charges) {
        if (tracked.isEmpty() && charges.isEmpty()) {
            rows = Map.of();
            return;
        }
        var done = new IdentityHashMap<PlanStep, Part>();
        var order = new ArrayList<Node>();
        var stack = new ArrayDeque<Frame>();
        if (!(root instanceof PlanStep.Batch)) stack.push(new Frame(root));
        while (!stack.isEmpty()) {
            var frame = stack.peek();
            var step = frame.step;
            PlanStep child = null;
            var wide = WideRepeat.of(step);
            if (wide != null) {
                if (frame.child++ == 0) child = frame.body = wide.body;
            } else if (step instanceof PlanStep.Sequence s && frame.child < s.children().size())
                child = s.children().get(frame.child++);
            else if (step instanceof PlanStep.Repeat r && r.times() > 0 && frame.child++ == 0) {
                frame.body = RepeatedBatch.body(r, done);
                child = frame.body;
            }
            if (child != null) {
                if (!(child instanceof PlanStep.Batch) && !done.containsKey(child)) stack.push(new Frame(child));
                continue;
            }
            stack.pop();
            Part part;
            if (frame.body != null) {
                var body = partOf(frame.body, done);
                var copies = wide != null ? wide.count : RepeatedBatch.factor(step, frame.body, false);
                part = body == EMPTY ? EMPTY : body.withCopies(product(body.copies, copies));
            } else if (step instanceof PlanStep.Repeat) {
                part = EMPTY;
            } else {
                var parts = new ArrayList<Part>();
                for (var item : ((PlanStep.Sequence) step).children()) {
                    var next = partOf(item, done);
                    if (next == EMPTY) continue;
                    int last = parts.size() - 1;
                    if (last >= 0 && parts.get(last).sameBody(next))
                        parts.set(last, next.withCopies(parts.get(last).copies.add(next.copies)));
                    else parts.add(next);
                }
                if (parts.size() <= 1) part = parts.isEmpty() ? EMPTY : parts.get(0);
                else {
                    var node = new Node(parts);
                    order.add(node);
                    part = new Part(null, node, BigInteger.ONE);
                }
            }
            done.put(step, part);
        }
        Part word = partOf(root, done);
        var top = new Node(word == EMPTY ? List.of() : List.of(word));
        for (var node : order) if (node.shared) node.build(tracked, charges);
        top.build(tracked, charges);
        rows = top.rows;
    }
}
