// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;

/**
 * Owner-thread retry deadlines. An exact output ticket can move one node
 * to the ready queue early. It grants no capacity and has no saved state.
 */
final class JitRetryQueue {
    private record Retry(long due, int node, long ticket) {}

    // Removing a returning ticket must not scan unrelated sleeping nodes.
    private final TreeSet<Retry> timers = new TreeSet<>(
            Comparator.comparingLong(Retry::due).thenComparingInt(Retry::node));
    private final Map<Long, Retry> watching = new HashMap<>();
    private final Map<Integer, Long> promoted = new HashMap<>();
    private final Map<Integer, Cooldown> cooldowns = new HashMap<>();
    private long early, misses;
    private long firstDue = Long.MAX_VALUE;

    private static final class Cooldown {
        long until;
        int intervals = 1;

        void miss(long due) {
            until = due + (long) intervals * GraphJobRuntime.PROVIDER_RETRY_TICKS;
            intervals = Math.min(16, intervals * 2);
        }
    }

    void schedule(int node, long now, long due, long ticket) {
        Long original = promoted.isEmpty() ? null : promoted.remove(node);
        if (original != null && now < original) {
            // A return can precede real provider readiness. Honor the old
            // timer, and throttle only further speculative probes.
            misses++;
            cooldowns.computeIfAbsent(node, ignored -> new Cooldown()).miss(original);
            due = Math.min(original, due);
            ticket = 0;
        }
        if (ticket != 0) {
            var cooldown = cooldowns.isEmpty() ? null : cooldowns.get(node);
            if (cooldown != null && now < cooldown.until || watching.containsKey(ticket)) ticket = 0;
        }
        var retry = new Retry(due, node, ticket);
        timers.add(retry);
        firstDue = Math.min(firstDue, due);
        if (ticket != 0) watching.put(ticket, retry);
    }

    int due(long tick) {
        if (tick < firstDue || timers.isEmpty()) return -1;
        var retry = timers.pollFirst();
        firstDue = timers.isEmpty() ? Long.MAX_VALUE : timers.first().due;
        if (retry.ticket != 0) watching.remove(retry.ticket);
        return retry.node;
    }

    boolean watching() { return !watching.isEmpty(); }

    int returned(long ticket) {
        var retry = watching.remove(ticket);
        if (retry == null || !timers.remove(retry)) return -1;
        if (retry.due == firstDue) firstDue = timers.isEmpty() ? Long.MAX_VALUE : timers.first().due;
        promoted.put(retry.node, retry.due);
        return retry.node;
    }

    void selected(int node, long now) {
        if (promoted.isEmpty()) return;
        var due = promoted.get(node);
        if (due == null) return;
        if (now >= due) promoted.remove(node);
        else early++;
    }

    void clear(int node, boolean accepted) {
        if (!promoted.isEmpty() && promoted.remove(node) != null && accepted) cooldowns.remove(node);
    }

    GraphJobRuntime.JitRetryMetrics metrics() {
        return new GraphJobRuntime.JitRetryMetrics(early, misses);
    }
}
