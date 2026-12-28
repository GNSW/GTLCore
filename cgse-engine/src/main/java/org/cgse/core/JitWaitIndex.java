// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.HashMap;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.function.ToLongFunction;

/**
 * Owner-thread material and space subscriptions. A key can be waiting for
 * either or both events. Reuse the channel for subsequent lots of the same
 * material. Only live channels participate in the shared round-robin probe.
 */
final class JitWaitIndex<K> {
    static final class Channel<K> {
        final K key;
        final boolean capacity;
        Channel<K> previous, next;
        JitFlowQueue queue;
        boolean delivery;
        private boolean unrestricted, sharedMachine, depleted, observed;
        private long unit;
        // Minimum one-batch debit among subscribers. While a wave is
        // draining, new subscriptions also form a separate suffix.
        private long minimum = Long.MAX_VALUE, suffixMinimum;
        private int eligible;

        private Channel(K key, boolean capacity) {
            this.key = key;
            this.capacity = capacity;
        }

        // Untouched until the first observed shortage. With identical units
        // the longest remaining queue sets the tail. With unequal units use
        // the planned demand so partial payments do not continually demote
        // the larger consumers when small deliveries fragment across them.
        long pressure(long left, long planned) {
            if (sharedMachine || !depleted) return 0;
            return unit < 0 ? planned : left;
        }

        boolean mixed() { return unit < 0; }

        private void releasePrefix() {
            eligible = queue.size();
            suffixMinimum = Long.MAX_VALUE;
        }

        int poll(boolean intelligent) {
            if (eligible == 0) return delivery && intelligent ? queue.pollProvider() : queue.poll(intelligent);
            // New subscriptions come after the released prefix. Picking by
            // score could offer them a receipt that preceded their arrival.
            if (!intelligent || queue.size() != eligible) return queue.poll(false);
            return unrestricted ? queue.poll(true) : queue.pollProvider();
        }
    }

    private final Map<K, Channel<K>> needs = new HashMap<>(), room = new HashMap<>();
    private Channel<K> oldest, newest;
    private int needsCount, roomCount;

    boolean isEmpty() { return oldest == null; }
    boolean hasNeeds() { return needsCount != 0; }
    boolean hasCapacityWaiters() { return roomCount != 0; }

    boolean needs(K key) {
        var c = needs.get(key);
        return c != null && linked(c);
    }

    private boolean linked(Channel<K> c) { return c == oldest || c.previous != null; }

    private Channel<K> channel(K key, boolean capacity) {
        var table = capacity ? room : needs;
        var c = table.get(key);
        if (c == null) {
            c = new Channel<>(key, capacity);
            table.put(key, c);
        }
        return c;
    }

    // If several bindings share a physical slot their provider alarm
    // already arbitrates. Don't also throttle them at the material queue.
    void sharedMachine(K key) {
        var c = channel(key, false);
        c.sharedMachine = c.unrestricted = true;
    }

    // A missing key alone suffices to rule out a batch even if other
    // inputs happen to be ready. A zero unit means no such bound is known.
    Channel<K> subscribe(K key, boolean capacity, long unit) {
        var c = channel(key, capacity);
        if (unit == 0) c.unrestricted = true;
        else {
            c.minimum = Math.min(c.minimum, unit);
            if (c.eligible > 0) c.suffixMinimum = Math.min(c.suffixMinimum, unit);
            if (c.unit == 0) c.unit = unit;
            else if (c.unit != unit) c.unit = -1;
        }
        if (c.queue == null) c.queue = new JitFlowQueue();
        if (c.queue.isEmpty()) c.delivery = false;
        if (c.eligible == 0 && !linked(c)) append(c);
        return c;
    }

    // The idle path checks the oldest node directly, after restoring
    // the rest of its channel. A busy poll must score it while detached.
    int probe(IntConsumer resume) {
        var c = oldest;
        detach(c);
        // As on a real wake, this key is not a pending consumer during scoring.
        int node = c.queue.poll(false);
        if (resume != null) resume.accept(node);
        if (!c.queue.isEmpty()) append(c);
        return node;
    }

    Channel<K> release(K key, boolean capacity) {
        var c = (capacity ? room : needs).get(key);
        if (c == null || c.queue == null || c.queue.isEmpty()) return null;
        if (c.eligible > 0) {
            // The next receipt extends the same wave, no duplicate entry.
            c.releasePrefix();
            return null;
        }
        detach(c);
        if (!c.queue.fanOut()) return c;
        if (c.unrestricted) {
            var separate = new Channel<K>(key, capacity);
            // A finite return wave sharing a provider can use the
            // same bounded priority bypass as a released machine.
            separate.delivery = c.delivery;
            separate.queue = c.queue;
            c.queue = null;
            return separate;
        }
        c.releasePrefix();
        return c;
    }

    boolean advance(Channel<K> c, ToLongFunction<K> available) {
        if (c.eligible == 0) return !c.queue.isEmpty();
        // Observe the first delivery normally. A recheck can move a
        // subscriber to a different key. Later, even a nonempty balance
        // may be too small for *any* of the remaining subscribers.
        long held = c.unrestricted || available == null ? Long.MAX_VALUE : available.applyAsLong(c.key);
        if (held == 0 || c.observed && held < c.minimum) {
            c.depleted |= held == 0;
            c.eligible = 0;
        } else {
            if (--c.eligible > 0) return true;
            // Only the new suffix is left. On early suspension the old
            // bound must survive since the prefix has not been drained.
            c.minimum = c.suffixMinimum;
        }
        c.observed = true;
        if (!c.queue.isEmpty()) append(c);
        return false;
    }

    private void append(Channel<K> c) {
        if (c.capacity) roomCount++;
        else needsCount++;
        c.previous = newest;
        if (newest == null) oldest = c;
        else newest.next = c;
        newest = c;
    }

    private void detach(Channel<K> c) {
        if (c.capacity) roomCount--;
        else needsCount--;
        if (c.previous == null) oldest = c.next;
        else c.previous.next = c.next;
        if (c.next == null) newest = c.previous;
        else c.next.previous = c.previous;
        c.next = c.previous = null;
    }
}
