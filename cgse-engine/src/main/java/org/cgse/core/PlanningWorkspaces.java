// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Request-local credits. A worker spends its own allowance first. Any
 * excess, including server-side capture, uses shared space and then idle
 * credits. A pending owner has priority over a new loan. A granted loan
 * never invalidates live state, even when its original owner returns.
 *
 * Credits are fungible, not handles to Java objects. A continuation may be
 * retired on a different thread. Return the releasing worker's debit first,
 * then unassigned/excess debits and finally any remaining private credits.
 * The sum stays exact across hand-offs and no pool space is preallocated.
 */
final class PlanningWorkspaces {
    private static final class Credit {
        long used;
        volatile long requested;
    }

    private final long shared, increment;
    private final int width;
    private final ConcurrentHashMap<Integer, Credit> workers = new ConcurrentHashMap<>();
    final long limit;
    private volatile long used;
    private long local, outside;

    PlanningWorkspaces(long shared, int width, long increment) {
        if (shared <= 0 || width <= 0 || increment <= 0)
            throw new IllegalArgumentException("Invalid workspace sizes");
        this.shared = shared;
        this.increment = increment;
        this.width = width;
        limit = Math.addExact(shared, Math.multiplyExact(width, increment));
    }

    long available() { return limit - used; }

    private Credit owner(int index) {
        if (index < 0 || index >= width) return null;
        var credit = workers.get(index);
        return credit != null ? credit : workers.computeIfAbsent(index, unused -> new Credit());
    }

    boolean acquire(int index, long bytes) {
        if (bytes < 0 || bytes > limit) return false;
        Credit credit = owner(index);
        if (credit != null) credit.requested = bytes;
        synchronized (this) {
            if (credit != null) credit.requested = 0;
            long free = limit - used;
            if (bytes > free) return false;
            long own = credit == null ? 0 : Math.min(bytes, Math.max(0, increment - credit.used));
            long excess = bytes - own;
            if (excess > Math.max(0, shared - (used - local))) {
                // Protect real, concurrent owner requests only. An idle
                // worker contributes its entire unused credit immediately.
                long spare = free - bytes;
                for (Credit other : workers.values()) {
                    long requested = other.requested;
                    if (other == credit || requested == 0 || requested > free || other.used >= increment) continue;
                    long claim = Math.min(increment - other.used, requested);
                    if (claim > spare) return false;
                    spare -= claim;
                }
            }
            if (credit == null) outside += bytes;
            else credit.used += bytes;
            local += own;
            used += bytes;
            return true;
        }
    }

    private long giveBack(Credit credit, long bytes) {
        long n = Math.min(bytes, credit.used);
        local -= Math.max(0, n - Math.max(0, credit.used - increment));
        credit.used -= n;
        return bytes - n;
    }

    synchronized void release(int index, long bytes) {
        if (bytes < 0 || bytes > used) throw new IllegalStateException("Unbalanced workspace reservation");
        var credit = owner(index);
        long left = credit == null ? bytes : giveBack(credit, bytes);
        long n = Math.min(outside, left);
        outside -= n;
        left -= n;
        if (left > 0) for (Credit other : workers.values()) {
            if (other.used > increment) left = giveBack(other, Math.min(left, other.used - increment));
            if (left == 0) break;
        }
        if (left > 0) for (Credit other : workers.values()) {
            left = giveBack(other, left);
            if (left == 0) break;
        }
        used -= bytes;
    }

    synchronized long borrowed() { return Math.max(0, used - local - shared); }
}
