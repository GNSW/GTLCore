// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Owner-thread retry deadlines. An exact output ticket can move one node
 * to the ready queue early. It grants no capacity and has no saved state.
 */
final class JitRetryQueue {
    private static final class Retry extends JitIndexedHeap.Node<Retry> {
        final long due, ticket;
        final int node;
        final Provider pool;

        Retry(long due, int node, long ticket, Provider pool) {
            this.due = due;
            this.node = node;
            this.ticket = ticket;
            this.pool = pool;
        }

        @Override boolean ahead(Retry other) {
            if (due != other.due) return due < other.due;
            return (pool == null ? node : pool.sequence) < (other.pool == null ? other.node : other.pool.sequence);
        }
    }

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
    private final JitIndexedHeap<Retry> timers = new JitIndexedHeap<>();
    private final Map<Long, Retry> watching = new HashMap<>();
    private final Map<Object, Provider> pools = new IdentityHashMap<>();
    private long sequence = Integer.MAX_VALUE;
    // Preserve the issuing pool through one selection. Both individual
    // tickets and shared releases still require a fresh capacity check.
    private final Map<Integer, Retry> promoted = new HashMap<>();
    private Retry dueAlarm;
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
        Retry original = promoted.isEmpty() ? null : promoted.remove(node);
        if (original != null && now < original.due) {
            // A return can precede real provider readiness. Honor the old
            // timer, and throttle only further speculative probes.
            misses++;
            cooldowns.computeIfAbsent(node, ignored -> new Cooldown()).miss(original.due);
            due = Math.min(original.due, due);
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

    // Match the exact shared alarm. A renewed deadline on the same
    // provider is a different decision and must not inherit the old rank.
    boolean releasedOnDuePool(int node) {
        return dueAlarm != null && promoted.get(node) == dueAlarm;
    }

    int due(long tick) {
        dueAlarm = null;
        if (tick < firstDue || timers.isEmpty()) return -1;
        var retry = timers.pollFirst();
        if (retry.pool != null) dueAlarm = retry;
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
        return group == null ? -1 : promote(group);
    }

    // Only inspect the next binding of this release. No other pool or
    // waiter is scanned, and the original candidate keeps its own turn.
    int nextOnReleasedPool(int node) {
        if (promoted.isEmpty()) return -1;
        var release = promoted.get(node);
        if (release == null || release.pool == null || release.pool.alarm != release) return -1;
        return release.pool.waiters.peek(true);
    }

    // The other candidate actually used the shared release. Reuse its
    // original alarm, including time already spent waiting. On refusal or
    // a renewed alarm the first candidate keeps its immediate probe.
    boolean resumeAlarm(int node) {
        var alarm = promoted.get(node);
        if (alarm == null || alarm.pool == null) return false;
        var group = alarm.pool;
        if (group.alarm != alarm) return false;
        var registered = pools.putIfAbsent(group.token, group);
        if (registered != null && registered != group) return false;
        promoted.remove(node);
        group.waiters.add(node, 0);
        timers.add(alarm);
        firstDue = Math.min(firstDue, alarm.due);
        return true;
    }

    int promoteNext(int node) {
        return promote(promoted.get(node).pool);
    }

    private int promote(Provider group) {
        int node = take(group);
        promoted.put(node, group.alarm);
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
        promoted.put(retry.node, retry);
        return retry.node;
    }

    void selected(int node, long now) {
        dueAlarm = null;
        if (promoted.isEmpty()) return;
        var retry = promoted.get(node);
        if (retry == null) return;
        if (now >= retry.due) promoted.remove(node);
        else early++;
    }

    void clear(int node, boolean accepted) {
        if (!promoted.isEmpty() && promoted.remove(node) != null && accepted) cooldowns.remove(node);
    }

    GraphJobRuntime.JitRetryMetrics metrics() {
        return new GraphJobRuntime.JitRetryMetrics(early, misses);
    }
}
