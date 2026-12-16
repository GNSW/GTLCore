// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.TreeSet;

/**
 * Owner-thread retry deadlines. An exact output ticket can move one node
 * to the ready queue early. It grants no capacity and has no saved state.
 */
final class JitRetryQueue {
    private record Retry(long due, int node, long ticket, Provider pool) {}
    private static final class Provider {
        final Object token;
        final long sequence;
        final JitFlowQueue waiters = new JitFlowQueue();
        Retry alarm;

        Provider(Object token, long sequence) {
            this.token = token;
            this.sequence = sequence;
        }
    }

    // Removing a returning ticket must not scan unrelated sleeping nodes.
    private final TreeSet<Retry> timers = new TreeSet<>(
            Comparator.comparingLong(Retry::due).thenComparingLong(r -> r.pool == null ? r.node : r.pool.sequence));
    private final Map<Long, Retry> watching = new HashMap<>();
    private final Map<Object, Provider> pools = new IdentityHashMap<>();
    private long sequence = Integer.MAX_VALUE;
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
        schedule(node, now, due, ticket, null, 0);
    }

    void schedule(int node, long now, long due, long ticket, Object pool, long score) {
        Long original = promoted.isEmpty() ? null : promoted.remove(node);
        if (original != null && now < original) {
            // A return can precede real provider readiness. Honor the old
            // timer, and throttle only further speculative probes.
            misses++;
            cooldowns.computeIfAbsent(node, ignored -> new Cooldown()).miss(original);
            due = Math.min(original, due);
            ticket = 0;
            pool = null;
        }
        if (ticket != 0) {
            var cooldown = cooldowns.isEmpty() ? null : cooldowns.get(node);
            if (cooldown != null && now < cooldown.until || watching.containsKey(ticket)) ticket = 0;
        }
        if (pool != null && !cooldowns.isEmpty()) {
            var cooldown = cooldowns.get(node);
            if (cooldown != null && now < cooldown.until) pool = null;
        }
        if (pool == null) {
            var retry = new Retry(due, node, ticket, null);
            timers.add(retry);
            if (ticket != 0) watching.put(ticket, retry);
        } else {
            // A fresh explicit busy check covers all bindings on this resource.
            // Keep one alarm for the queue. Only the owner can renew it, by
            // probing again. A changed binding naturally leaves its old queue.
            var group = pools.computeIfAbsent(pool, token -> new Provider(token, ++sequence));
            group.waiters.add(node, score);
            if (group.alarm == null || group.alarm.due < due) {
                if (group.alarm != null) timers.remove(group.alarm);
                group.alarm = new Retry(due, -1, 0, group);
                timers.add(group.alarm);
            }
        }
        firstDue = timers.first().due;
    }

    int due(long tick) {
        if (tick < firstDue || timers.isEmpty()) return -1;
        var retry = timers.pollFirst();
        int node = retry.pool == null ? retry.node : take(retry.pool);
        firstDue = timers.isEmpty() ? Long.MAX_VALUE : timers.first().due;
        if (retry.ticket != 0) watching.remove(retry.ticket);
        return node;
    }

    boolean watching() { return !watching.isEmpty(); }

    boolean watchingPools() { return !pools.isEmpty(); }

    long nextDue() { return firstDue; }

    int returned(long ticket) {
        return promote(watching.remove(ticket));
    }

    int poolReturned(long owner, Object pool) {
        // A second binding may have joined after the first registered an
        // individual retry. That exact ticket still has first call.
        if (watching.containsKey(owner)) return -1;
        var group = pools.get(pool);
        if (group == null) return -1;
        int node = take(group);
        promoted.put(node, group.alarm.due);
        return node;
    }

    private int take(Provider group) {
        int node = group.waiters.pollProvider();
        if (group.waiters.isEmpty()) {
            pools.remove(group.token);
            timers.remove(group.alarm);
        } else timers.add(group.alarm);
        firstDue = timers.isEmpty() ? Long.MAX_VALUE : timers.first().due;
        return node;
    }

    private int promote(Retry retry) {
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
