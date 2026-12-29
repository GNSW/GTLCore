// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.concurrent.atomic.AtomicLong;

/** Shared logical workspace cap. Work counters and retained caches use separate accounts. */
public final class PlanningMemory {
    private final AtomicLong used = new AtomicLong();
    private volatile long limit;

    public PlanningMemory(long limit) { limit(limit); }

    public void limit(long bytes) {
        if (bytes <= 0) throw new IllegalArgumentException("Nonpositive global planning memory limit");
        limit = bytes;
    }

    public long used() { return used.get(); }
    public long available() { return Math.max(0, limit - used.get()); }

    Account account() { return new Account(); }

    final class Account {
        private long held;
        private int participants;
        private boolean closing;

        // A server-side snapshot can be running outside the scheduler's
        // fork barrier. A cancelled future does not join that operation.
        // The FULL and ACYCLIC budgets must both pin the same account.
        synchronized void enter() {
            if (closing) throw new java.util.concurrent.CancellationException("Planning memory retired");
            participants++;
        }

        synchronized void leave() {
            if (participants <= 0) throw new IllegalStateException("Unbalanced planning scope");
            if (--participants == 0 && closing) releaseRemainder();
        }

        synchronized boolean reserve(long bytes) {
            if (closing) return false;
            long previous;
            do {
                previous = used.get();
                if (bytes > limit - previous) return false;
            } while (!used.compareAndSet(previous, previous + bytes));
            held += bytes;
            return true;
        }

        synchronized void release(long bytes) {
            if (closing && participants == 0) return; // Remainder already released.
            if (bytes > held) throw new IllegalStateException("Unbalanced global planning memory");
            held -= bytes;
            used.addAndGet(-bytes);
        }

        synchronized long available() { return closing ? 0 : PlanningMemory.this.available(); }

        // A live limit reduction may put the pool over its new limit.
        // Clamping available() to zero loses that part of the shortfall.
        synchronized long shortage(long bytes) {
            long cap = limit;
            if (closing || bytes > cap) return Long.MAX_VALUE;
            return Math.max(0, used.get() - (cap - bytes));
        }

        synchronized void close() {
            if (closing) return;
            closing = true;
            if (participants == 0) releaseRemainder();
        }

        private void releaseRemainder() {
            used.addAndGet(-held);
            held = 0;
        }
    }
}
