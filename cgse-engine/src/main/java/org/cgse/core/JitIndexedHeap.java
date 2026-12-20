// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Arrays;

/**
 * Owner-thread heap shared by ready ranks and retry deadlines. An entry is its
 * own removal handle. FIFO turns and machine returns can both remove an entry
 * from the middle without searching or leaving stale work in the heap.
 */
final class JitIndexedHeap<E extends JitIndexedHeap.Node<E>> {
    abstract static class Node<E> {
        int index = -1;
        abstract boolean ahead(E other);
    }

    // Only add(E) writes new elements. The backing array never escapes.
    @SuppressWarnings("unchecked")
    private E[] heap = (E[]) new Node<?>[4];
    private int size;

    boolean isEmpty() { return size == 0; }
    E first() { return heap[0]; }

    private void put(int index, E entry) {
        heap[index] = entry;
        entry.index = index;
    }

    void add(E entry) {
        // A shared provider can be signalled repeatedly for the same alarm.
        if (entry.index >= 0) return;
        if (size == heap.length) heap = Arrays.copyOf(heap, Math.multiplyExact(size, 2));
        up(size++, entry);
    }

    private void up(int i, E entry) {
        while (i > 0) {
            int parent = (i - 1) >>> 1;
            if (!entry.ahead(heap[parent])) break;
            put(i, heap[parent]);
            i = parent;
        }
        put(i, entry);
    }

    E pollFirst() {
        E next = first();
        if (next != null) remove(next);
        return next;
    }

    boolean remove(E entry) {
        int i = entry.index;
        if (i < 0 || i >= size || heap[i] != entry) return false;
        entry.index = -1;
        E last = heap[--size];
        heap[size] = null;
        if (i == size) return true;
        if (i > 0 && last.ahead(heap[(i - 1) >>> 1])) up(i, last);
        else {
            while (i < (size >>> 1)) {
                int child = 2 * i + 1;
                if (child + 1 < size && heap[child + 1].ahead(heap[child])) child++;
                if (!heap[child].ahead(last)) break;
                put(i, heap[child]);
                i = child;
            }
            put(i, last);
        }
        return true;
    }
}
