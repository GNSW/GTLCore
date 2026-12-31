// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Arrays;

/** Price-ordered prefixes. The left table supplies the last coordinate exactly once. */
final class CountLpPriceQueue implements AutoCloseable {
    private record Prefix(int[] ids, long cost, long order) {}
    private static final Prefix EMPTY = new Prefix(new int[0], 0, 0);
    private final PlanningBudget budget;
    private final long[] prices;
    private final long capacity;
    private Prefix[] heap = new Prefix[0];
    private Prefix current = EMPTY;
    private int size, peak;
    private long memory, nextOrder;
    private boolean complete, limited;

    /** Prices are nonnegative and sorted in ascending order by the owner. */
    CountLpPriceQueue(long[] prices, long capacity, PlanningBudget budget) {
        this.prices = prices;
        this.capacity = capacity;
        this.budget = budget;
    }

    int length() { return current.ids.length; }
    int at(int index) { return current.ids[index]; }
    boolean complete() { return complete; }
    boolean limited() { return limited; }
    int peak() { return peak; }

    boolean permits(int extra) {
        charge();
        if (extra < 0) return length() == 0;
        return (length() == 0 || extra > at(length() - 1)) && prices[extra] <= capacity - current.cost;
    }

    /** The empty prefix handles no change and every singleton. Each increasing
     * nonempty prefix has exactly one parent, by undoing append or replace. */
    void advance() {
        if (complete) return;
        if (!limited) {
            if (length() == 0) offer(0, 1, 0);
            else {
                int last = at(length() - 1);
                offer(last + 1, length(), current.cost - prices[last]);
                if (!limited) offer(last + 1, length() + 1, current.cost);
            }
        }
        if (length() != 0) release(bytes(length()));
        current = EMPTY;
        // Refusing an extension cannot invalidate already paid prefixes.
        if (size == 0) { complete = true; return; }
        current = heap[0];
        var moved = heap[--size];
        heap[size] = null;
        int index = 0;
        while (index < size / 2) {
            int child = index * 2 + 1;
            if (child + 1 < size && less(heap[child + 1], heap[child])) child++;
            if (!less(heap[child], moved)) break;
            heap[index] = heap[child];
            index = child;
        }
        if (size > 0) heap[index] = moved;
    }

    private void offer(int next, int length, long base) {
        charge();
        // Every extension needs at least one more coordinate. Descendant
        // prices cannot decrease, so this also prunes the whole subtree.
        if (next >= prices.length - 1 || prices[next] > capacity - base) return;
        long cost = base + prices[next];
        if (prices[next + 1] > capacity - cost) return;
        if (!grow() || !reserve(bytes(length))) { limited = true; return; }
        budget.operations(PlanningBudget.Operation.SCAN, 0, length);
        var ids = Arrays.copyOf(current.ids, length);
        ids[length - 1] = next;
        var added = new Prefix(ids, cost, nextOrder++);
        int index = size++;
        peak = Math.max(peak, size);
        while (index > 0) {
            int parent = (index - 1) >>> 1;
            if (!less(added, heap[parent])) break;
            heap[index] = heap[parent];
            index = parent;
        }
        heap[index] = added;
    }

    private boolean grow() {
        if (size < heap.length) return true;
        int capacity = (int) Math.min(Integer.MAX_VALUE - 8L, 2L * size + 1);
        // Both backing arrays are live during the copy.
        if (capacity <= size || !reserve(24L + 8L * capacity)) return false;
        if (size > 0) budget.operations(PlanningBudget.Operation.SCAN, 0, size);
        heap = Arrays.copyOf(heap, capacity);
        if (size > 0) release(24L + 8L * size);
        return true;
    }

    private boolean less(Prefix a, Prefix b) {
        charge();
        if (a.cost != b.cost) return a.cost < b.cost;
        if (a.ids.length != b.ids.length) return a.ids.length < b.ids.length;
        // Equal-cost prefixes keep their deterministic generation order.
        return a.order < b.order;
    }

    private static long bytes(int length) { return 64L + 4L * length; }

    private boolean reserve(long bytes) {
        if (!budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        return true;
    }

    private void release(long bytes) {
        memory -= bytes;
        budget.release(bytes);
    }

    private void charge() { budget.operation(PlanningBudget.Operation.INTEGER, 63); }

    @Override public void close() {
        complete = true;
        heap = null;
        current = EMPTY;
        size = 0;
        release(memory);
    }
}
