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
        final boolean splitDispatch;

        Retry(long due, int node, long ticket, Provider pool, boolean splitDispatch) {
            this.due = due;
            this.node = node;
            this.ticket = ticket;
            this.pool = pool;
            this.splitDispatch = splitDispatch;
        }

        @Override boolean ahead(Retry other) {
            if (due != other.due) return due < other.due;
            return (pool == null ? node : pool.sequence) < (other.pool == null ? other.node : other.pool.sequence);
        }
    }

    private static final class Provider extends JitIndexedHeap.Node<Provider> {
        final Object token;
        final long sequence;
        final JitFlowQueue waiters = new JitFlowQueue();
        Retry alarm;
        boolean delivery, receiving, reclaim;
        long probeAt, denials;
        long receipts, granted, candidates;

        @Override boolean ahead(Provider other) {
            return granted != other.granted ? granted > other.granted : sequence < other.sequence;
        }

        Provider(Object token, long sequence) {
            this.token = token;
            this.sequence = sequence;
        }

        long renew(long now, long due, int quantum) {
            // Rotating callers can skip every phase change of their own
            // clocks. Preserve ordinary service while it still varies. One
            // unchanged retry grid per waiter gives the shared alarm its
            // own clock until payment. Count probes, never paused time.
            int stride = GraphJobRuntime.PROVIDER_RETRY_TICKS;
            long grid = (long) stride * stride * waiters.size();
            if (denials < grid && (due != now + stride || now - alarm.due >= quantum)) denials = 0;
            else if (++denials >= grid) return GraphJobRuntime.providerDeadline(now, denials, quantum);
            return due;
        }
    }

    // Removing a returning ticket must not scan unrelated sleeping nodes.
    private final JitIndexedHeap<Retry> timers = new JitIndexedHeap<>();
    private final Map<Long, Retry> watching = new HashMap<>();
    private final Map<Object, Provider> pools = new IdentityHashMap<>();
    private long sequence = Integer.MAX_VALUE;
    // Preserve the issuing pool through one selection. Both individual
    // tickets and shared releases still require a fresh capacity check.
    // One alarm can wake several nodes on independent physical returns.
    // A borrowed turn belongs only to its participants, never the alarm.
    private record Probe(Retry alarm, boolean borrowed) {}
    private final Map<Integer, Probe> promoted = new HashMap<>();

    private Retry alarmFor(int node) {
        var probe = promoted.get(node);
        return probe == null ? null : probe.alarm;
    }
    private Retry dueAlarm, deferred;
    private int dueNode = -1;
    private final Map<Integer, Cooldown> cooldowns = new HashMap<>();
    private long early, misses;
    private long firstDue = Long.MAX_VALUE;
    private long inlineAt;
    private Retry inlineRetry;

    private static final class Cooldown {
        long until;
        int intervals = 1;

        void miss(long due) {
            until = due + (long) intervals * GraphJobRuntime.PROVIDER_RETRY_TICKS;
            intervals = Math.min(16, intervals * 2);
        }
    }

    void schedule(int node, long now, long due, long ticket) {
        schedule(node, now, due, ticket, false, false);
    }

    void schedule(int node, long now, long due, long ticket, boolean split, boolean inline) {
        schedule(node, now, due, ticket, null, 0, false, split, inline, 0);
    }

    void schedule(int node, long now, long due, long ticket, Object pool, long score) {
        schedule(node, now, due, ticket, pool, score, false);
    }

    void schedule(int node, long now, long due, long ticket, Object pool, long score, boolean delivery) {
        schedule(node, now, due, ticket, pool, score, delivery, false, false, 0);
    }

    void schedulePool(int node, long now, long due, Object pool, long score, boolean delivery, boolean inline) {
        schedulePool(node, now, due, pool, score, delivery, inline, 0);
    }

    void schedulePool(int node, long now, long due, Object pool, long score, boolean delivery, boolean inline, int quantum) {
        schedule(node, now, due, 0, pool, score, delivery, false, inline, quantum);
    }

    private Retry schedule(int node, long now, long due, long ticket, Object pool, long score, boolean delivery,
                           boolean split, boolean inline, int quantum) {
        if (pool != null) {
            var blocked = pools.get(pool);
            if (blocked != null && blocked.candidates != 0) {
                // The failed task may be sent to cooldown below and bypass
                // the normal pool registration (including its spare removal).
                blocked.candidates = 0;
                if (blocked.receipts == 0) spare.remove(blocked);
            }
        }
        var probe = promoted.isEmpty() ? null : promoted.remove(node);
        Retry original = probe == null ? null : probe.alarm;
        boolean follow = false;
        if (original != null && now < original.due) {
            inline = false;
            misses++;
            due = Math.min(original.due, due);
            // An explicit busy probe after an actual release may have lost
            // the slot to another ready task. Rejoin the same pool for its
            // next completion. Speculative or paired probes keep their own
            // deadline and cooldown, as do vetoes and changed bindings.
            if (pool == null || original.pool == null || pool != original.pool.token || probe.borrowed) {
                cooldowns.computeIfAbsent(node, ignored -> new Cooldown()).miss(original.due);
                // Parts from overlapping batches can complete the FIFO head while
                // every machine is busy. The final owner can request one fresh
                // capacity check. Keep the deadline and cooldown even if it fails.
                follow = original.splitDispatch && ticket > original.ticket && now < due - 1;
                if (!follow) ticket = 0;
                pool = null;
            }
        }
        if (ticket != 0) {
            var cooldown = cooldowns.isEmpty() ? null : cooldowns.get(node);
            if ((!follow && cooldown != null && now < cooldown.until) || watching.containsKey(ticket)) ticket = 0;
        }
        if ((pool != null || inline) && !cooldowns.isEmpty()) {
            var cooldown = cooldowns.get(node);
            if (cooldown != null && now < cooldown.until) {
                pool = null;
                inline = false;
            }
        }
        if (pool == null) {
            var retry = new Retry(due, node, ticket, null, split && ticket != 0 && !follow);
            timers.add(retry);
            if (ticket != 0) watching.put(ticket, retry);
            if (inline) arm(retry, now);
            firstDue = timers.first().due;
            return retry;
        } else {
            // A fresh explicit busy check covers all bindings on this resource.
            // Keep one alarm for the queue. Only the owner can renew it, by
            // probing again. A changed binding naturally leaves its old queue.
            var group = pools.computeIfAbsent(pool, token -> new Provider(token, ++sequence));
            // A fresh busy observation supersedes a grant in this turn.
            // Do not erase outstanding returns on an unrelated timer renewal.
            spare.remove(group);
            group.delivery |= delivery;
            // A competing owner can take a slot before this exact early
            // wake gets to pay. Use the service order on the next probe
            // of the same alarm. Neither borrow a slot nor change its due.
            if (original != null && original == group.alarm && now < original.due && !probe.borrowed
                    && group.receiving && !group.delivery && group.receipts > 0) group.reclaim = true;
            boolean periodic = node == dueNode && group.probeAt == now;
            group.waiters.add(node, score, periodic);
            if (periodic && quantum > 0 && group.alarm != null && now >= group.alarm.due)
                due = group.renew(now, due, quantum);
            if (group.alarm == null || group.alarm.due < due) {
                group.reclaim = false;
                if (group.alarm != null) timers.remove(group.alarm);
                if (inlineRetry == group.alarm) inlineRetry = null;
                group.alarm = new Retry(due, -1, 0, group, false);
                timers.add(group.alarm);
            }
            if (inline) arm(group.alarm, now);
        }
        firstDue = timers.first().due;
        return null;
    }

    // Match the exact shared alarm. A renewed deadline on the same
    // provider is a different decision and must not inherit the old rank.
    boolean releasedOnDuePool(int node) {
        return dueAlarm != null && alarmFor(node) == dueAlarm;
    }

    // Retain the original alarm. At most one speculative check across the
    // job may move ahead on the next tick, after timers already due.
    private void arm(Retry retry, long now) {
        if (inlineRetry == null && now < retry.due - 1) {
            inlineRetry = retry;
            inlineAt = now + 1;
        }
    }

    // One quote per job, one read-only check per later owner tick.
    // Losing a nomination leaves the real timer in the indexed heap.
    // A positive hint borrows the same lane as an inline completion,
    // behind all elapsed deadlines. It never grants an operation.
    private Retry powerWait;
    private double demand;
    private long inspected;

    boolean needsPower() { return powerWait != null; }

    void waitPower(int node, long now, long due, double amount) {
        // A real receipt woke this provider. A subsequent energy denial
        // does not contradict that release. Keep its original deadline,
        // but let the power service signal independently. Tentative,
        // inline and energy probes still take the normal cooldown.
        var wake = promoted.isEmpty() ? null : promoted.get(node);
        if (wake != null && !wake.borrowed && (wake.alarm.pool != null || wake.alarm.ticket != 0)) {
            promoted.remove(node);
            due = Math.min(due, wake.alarm.due);
        }
        var retry = schedule(node, now, due, 0, null, 0, false, false, false, 0);
        if (now >= retry.due - 1 || powerWait != null && amount >= demand) return;
        var cooldown = cooldowns.get(node);
        if (cooldown != null && now < cooldown.until) return;
        demand = amount;
        powerWait = retry;
        inspected = now;
    }

    double retryPower(long tick) {
        if (powerWait == null || tick >= powerWait.due || inspected >= tick || inlineRetry != null) return 0;
        inspected = tick;
        return demand;
    }

    void powerAvailable(long tick) {
        if (powerWait != null && inlineRetry == null && inspected == tick) {
            inlineRetry = powerWait;
            powerWait = null;
            inlineAt = tick;
        }
    }

    int due(long tick) {
        return due(tick, false);
    }

    int due(long tick, boolean ready) {
        dueAlarm = null;
        // A wake won the previous poll. Give the queued deadline probe
        // one poll to run before nominating another from that same alarm.
        // Never park a timer, skip an empty ready queue or cross a tick.
        if (deferred != null) {
            boolean pending = ready && deferred == timers.first() && deferred.pool.probeAt == tick;
            deferred = null;
            if (pending) return -1;
        }
        if (inlineRetry != null && tick >= inlineAt && tick < firstDue) {
            var signal = inlineRetry;
            inlineRetry = null;
            if (tick < signal.due) {
                if (signal.pool == null) return promote(signal);
                if (signal.pool.alarm == signal && pools.get(signal.pool.token) == signal.pool) {
                    return promote(signal.pool, new Probe(signal, true));
                }
            }
        }
        if (tick < firstDue || timers.isEmpty()) return -1;
        var retry = timers.pollFirst();
        if (powerWait == retry) powerWait = null;
        if (inlineRetry == retry) inlineRetry = null;
        if (retry.pool != null) dueAlarm = retry;
        if (retry.pool != null) retry.pool.probeAt = tick;
        int node = retry.pool == null ? retry.node : take(retry.pool, true);
        firstDue = timers.isEmpty() ? Long.MAX_VALUE : timers.first().due;
        if (retry.ticket != 0) watching.remove(retry.ticket);
        dueNode = node;
        return node;
    }

    boolean watching() { return !watching.isEmpty(); }

    boolean probing(int node) { return !promoted.isEmpty() && promoted.containsKey(node); }

    boolean watchingPools() { return !pools.isEmpty(); }

    long nextDue() { return inlineRetry == null ? firstDue : Math.min(firstDue, inlineAt); }

    int returned(long ticket) {
        return promote(watching.remove(ticket));
    }

    int poolReturned(long owner, Object pool) {
        return poolReturned(owner, pool, false);
    }

    int poolReturned(long owner, Object pool, boolean tentative) {
        // A second binding may have joined after the first registered an
        // individual retry. That exact ticket still has first call.
        if (watching.containsKey(owner)) return -1;
        var group = pools.get(pool);
        if (group == null) return -1;
        // Several simultaneous outputs from a contested key permit
        // only one speculative capacity probe. Subsequent probes need
        // actual grants. This never pays a material or renews a timer.
        if (tentative) {
            if (group.candidates > group.waiters.size()) return -1;
            if (++group.candidates != 1 || group.receipts != 0) return -1;
            return promote(group, new Probe(group.alarm, true));
        }
        group.receipts++;
        return promote(group, new Probe(group.alarm, false));
    }

    // Only inspect the next binding of this release. No other pool or
    // waiter is scanned, and the original candidate keeps its own turn.
    int nextOnReleasedPool(int node) {
        if (promoted.isEmpty()) return -1;
        var release = alarmFor(node);
        if (release == null || release.pool == null || release.pool.alarm != release) return -1;
        return release.pool.waiters.peek(true);
    }

    // No capacity check has taken place. Transfer this exact release,
    // never an inline, borrowed, spent or superseded speculation.
    int passRelease(int node, int next) {
        if (next < 0 || nextOnReleasedPool(node) != next) return -1;
        var probe = promoted.get(node);
        var pool = probe.alarm.pool;
        if (probe.borrowed || pool.receipts == 0 || pools.get(pool.token) != pool) return -1;
        promoted.remove(node);
        spare.remove(pool);
        return promote(pool, probe);
    }

    // The other candidate actually used the shared release. Reuse its
    // original alarm, including time already spent waiting. On refusal or
    // a renewed alarm the first candidate keeps its immediate probe.
    boolean resumeAlarm(int node) {
        var alarm = alarmFor(node);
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
        var borrowed = new Probe(alarmFor(node), true);
        promoted.put(node, borrowed);
        return promote(borrowed.alarm.pool, borrowed);
    }

    private int promote(Provider group, Probe probe) {
        int node = take(group, false);
        promoted.put(node, probe);
        return node;
    }

    // Require an unspent return on this exact pool. A new deadline,
    // changed binding, tentative return or inline hint cannot qualify.
    boolean pendingRelease(int node, Object token) {
        var probe = promoted.get(node);
        if (probe == null || probe.borrowed) return false;
        var group = probe.alarm.pool;
        return group != null && group.token == token && group.receipts > 0
                && group.alarm == probe.alarm && pools.get(token) == group;
    }

    private int take(Provider group, boolean probe) {
        if (group.alarm == inlineRetry) inlineRetry = null;
        // Preserve delivery-fork rotation. Once a physical return has
        // paid for a grant, rotate deadline checks independently of the
        // service order so that busy probes cannot spend FIFO turns.
        int node = probe && group.delivery ? group.waiters.poll(false)
                : probe && group.receiving ? group.waiters.probe(group.reclaim) : group.waiters.pollProvider();
        group.reclaim = false;
        if (group.waiters.isEmpty()) {
            spare.remove(group);
            pools.remove(group.token);
            timers.remove(group.alarm);
        } else timers.add(group.alarm);
        firstDue = timers.isEmpty() ? Long.MAX_VALUE : timers.first().due;
        return node;
    }

    private int promote(Retry retry) {
        if (retry == null || !timers.remove(retry)) return -1;
        if (retry.due == firstDue) firstDue = timers.isEmpty() ? Long.MAX_VALUE : timers.first().due;
        promoted.put(retry.node, new Probe(retry, false));
        return retry.node;
    }

    void selected(int node, long now) {
        if (dueAlarm != null && node != dueNode && dueAlarm.pool.receiving && !dueAlarm.pool.delivery)
            deferred = dueAlarm;
        dueAlarm = null;
        if (promoted.isEmpty()) return;
        var retry = alarmFor(node);
        if (retry == null) return;
        if (now >= retry.due) promoted.remove(node);
        else early++;
    }

    // FIFO receipt order can differ from physical slot order. Count hints
    // only while this exact pool has waiters. All grants spend them,
    // including ordinary ready work that won a slot before a woken node.
    private final JitIndexedHeap<Provider> spare = new JitIndexedHeap<>();

    void accepted(Object pool, long now) {
        if (pool == null || pools.isEmpty()) return;
        var group = pools.get(pool);
        if (group == null) return;
        group.denials = 0;
        group.reclaim = false;
        if (group.receipts != 0) {
            group.receiving = true;
            group.receipts--;
        }
        else if (group.candidates != 0) group.candidates--;
        else return;
        spare.remove(group);
        if ((group.receipts > 0 || group.candidates > 0) && now < group.alarm.due) {
            group.granted = now;
            spare.add(group);
        }
    }

    // Only after normal work drains. One real grant permits at most
    // one additional check, in this turn. It must pass capacity again.
    int afterGrant(long now) {
        var group = spare.first();
        if (group == null || group.granted != now) return -1;
        spare.remove(group);
        return promote(group, new Probe(group.alarm, group.receipts == 0));
    }

    void clear(int node, boolean accepted) {
        if (node == dueNode) dueNode = -1;
        if (!promoted.isEmpty() && promoted.remove(node) != null && accepted) cooldowns.remove(node);
    }

    GraphJobRuntime.JitRetryMetrics metrics() {
        return new GraphJobRuntime.JitRetryMetrics(early, misses);
    }
}
