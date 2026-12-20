// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

/**
 * One entry per runnable stage, with the score frozen on insertion. The queue
 * is owner-thread only. Detaching a stage unlinks the same entry from the
 * arrival list, the membership index and (for positive scores) the heap.
 */
final class JitFlowQueue {
    private static final class Entry extends JitIndexedHeap.Node<Entry> {
        int node;
        long priority, sequence;
        Entry previous, next, chain;

        @Override boolean ahead(Entry other) {
            return priority > other.priority || priority == other.priority && sequence < other.sequence;
        }
    }

    // Most material events have a single subscriber. Keep that case inline.
    private int single = -1;
    private long priority;
    private Index index;

    boolean isEmpty() { return single < 0 && (index == null || index.size == 0); }

    boolean fanOut() { return index != null && index.size > 1; }

    int size() { return single >= 0 ? 1 : index == null ? 0 : index.size; }

    void add(int node, long priority) {
        if (isEmpty()) {
            single = node;
            this.priority = priority;
            return;
        }
        if (single >= 0) {
            if (single == node) return;
            if (index == null) index = new Index();
            index.insert(single, this.priority);
            single = -1;
        }
        index.insert(node, priority);
    }

    int peek(boolean intelligent) {
        if (single >= 0 || isEmpty()) return single;
        return index.select(intelligent).node;
    }

    int poll(boolean intelligent) {
        return poll(intelligent, false);
    }

    int pollProvider() {
        return poll(true, true);
    }

    private int poll(boolean intelligent, boolean sharedSlot) {
        if (single < 0) return index.poll(intelligent, sharedSlot);
        int node = single;
        single = -1;
        return node;
    }

    private static final class Index {
        private long sequence;
        private Entry head, tail, spare;
        private Entry[] table = new Entry[4];
        private JitIndexedHeap<Entry> ranked;
        private int size;
        private boolean preferFifo;
        private int bypasses;

        private int bucket(int node) {
            // Subscriber ids often belong to equally long, parallel chains.
            int hash = node * 0x9e3779b9;
            return (hash ^ (hash >>> 16)) & (table.length - 1);
        }

        private void insert(int node, long priority) {
            int slot = bucket(node);
            for (Entry e = table[slot]; e != null; e = e.chain) if (node == e.node) return;
            if (size == table.length) {
                table = new Entry[Math.multiplyExact(size, 2)];
                for (Entry e = head; e != null; e = e.next) {
                    int key = bucket(e.node);
                    e.chain = table[key];
                    table[key] = e;
                }
                slot = bucket(node);
            }

            Entry entry = spare;
            if (entry == null) entry = new Entry();
            else spare = entry.next;
            entry.node = node;
            entry.priority = priority;
            entry.sequence = sequence++;
            entry.chain = table[slot];
            table[slot] = entry;
            entry.previous = tail;
            entry.next = null;
            if (tail == null) head = entry;
            else tail.next = entry;
            tail = entry;
            size++;
            if (priority > 0) {
                if (ranked == null) ranked = new JitIndexedHeap<>();
                ranked.add(entry);
            }
        }

        private Entry select(boolean intelligent) {
            return intelligent && !preferFifo && ranked != null && !ranked.isEmpty() ? ranked.first() : head;
        }

        private int poll(boolean intelligent, boolean sharedSlot) {
            Entry selected = select(intelligent);
            // Ordinary queues alternate. A shared provider must serve its oldest
            // subscriber after at most ceil(sqrt(n)) consecutive bypasses.
            if (selected == head) {
                preferFifo = false;
                bypasses = 0;
                head = selected.next;
            } else {
                bypasses++;
                preferFifo = !sharedSlot || (long) bypasses * bypasses >= size;
                selected.previous.next = selected.next;
            }
            if (selected == tail) tail = selected.previous;
            else selected.next.previous = selected.previous;
            if (selected.priority > 0) ranked.remove(selected);
            int slot = bucket(selected.node);
            Entry first = table[slot];
            if (selected == first) table[slot] = selected.chain;
            else {
                while (first.chain != selected) first = first.chain;
                first.chain = selected.chain;
            }
            size--;
            selected.chain = selected.previous = null;
            selected.next = spare;
            spare = selected;
            return selected.node;
        }
    }
}
