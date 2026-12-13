// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;

/**
 * Single-owner execution of an already verified witness. Forecast includes guaranteed returns
 * only. The runtime separately authorizes physical payment, provider capacity and return space.
 * Polling, waiting and preflight never remove work from the persisted witness.
 */
final class JitGraphScheduler<K> {
    private static final BigInteger MAX = BigInteger.valueOf(Long.MAX_VALUE);
    private static final BigInteger ZERO = BigInteger.ZERO;
    private final Map<String, GraphRecipe<K>> recipes;
    private final List<PlanStep.Batch> leaves = new ArrayList<>();
    private final Map<K, Row> rows = new HashMap<>();
    private ArrayDeque<Integer> ready = new ArrayDeque<>();
    private record Window(int start, ArrayDeque<Integer> queue) {}
    private final ArrayDeque<Window> windows = new ArrayDeque<>();
    private final Map<Integer, JitOrderedRegion<K>> ordered = new HashMap<>();
    private final JitOptimizer<K> optimizer;
    private long stockCeiling = Long.MAX_VALUE;
    private boolean hasCeiling;
    private record Wait<K>(K key, boolean capacity) {}
    private final Map<Wait<K>, ArrayDeque<Integer>> waiting = new LinkedHashMap<>();
    private long lastPoll, lastProbe;
    private final ArrayDeque<ArrayDeque<Integer>> waking = new ArrayDeque<>();
    private final JitRetryQueue retries = new JitRetryQueue();
    private int head, active = -1;
    private PlanStep.Batch offered;

    private final Map<Integer, Group> groups = new LinkedHashMap<>();
    final JitPoolTiming<K> timing = new JitPoolTiming<>();
    private boolean fifoTurn, advancing, usingProgram;
    private PlanStep.Sequence regroup;
    private String periodReason;
    private int initialGroups, firstWidth;
    private long firstPeriods, dispatches;

    GraphJobRuntime.JitPeriodMetrics periodMetrics() {
        return new GraphJobRuntime.JitPeriodMetrics(periodReason, initialGroups, firstWidth, firstPeriods, dispatches);
    }

    GraphJobRuntime.JitTemplateMetrics metrics() { return optimizer.metrics(); }
    GraphJobRuntime.JitOptimizationMetrics diagnostics() { return optimizer.diagnostics(); }

    // Gross uncommitted outputs plus current ownership bound all later peaks.
    // Called in the runtime's existing pending-output pass, never on installation.
    boolean hasWideRegions() { return optimizer.wideCount > 0; }

    void funding(Map<K, JitWideAnalysis.Funding> bounds) { optimizer.funding = bounds; }

    void includeOutputCeiling(BigInteger upper) {
        long bound = ExactAmounts.capped(upper);
        stockCeiling = hasCeiling ? Math.max(stockCeiling, bound) : bound;
        hasCeiling = true;
    }

    /**
     * Reuse the runtime's exact uncommitted bill of materials. A short region
     * can run beside an opaque one if all its bidirectional balances are private
     * and all shared feeds and sinks are funded end to end. No walk of the
     * opaque region, enumeration of recipes or speculative borrowing.
     */
    void seedWindows(Map<K, BigInteger> inputs, Map<K, BigInteger> outputs,
                     Map<K, Long> pendingReturns, ToLongFunction<K> owned) {
        if (windows.isEmpty() || groups.isEmpty()) return;
        var queue = ready;
        boolean independent = independent(queue, inputs, outputs, pendingReturns, owned);
        int left = windows.size();
        while (left-- > 0) {
            var next = windows.removeFirst();
            boolean free = independent(next.queue, inputs, outputs, pendingReturns, owned);
            if (independent || free) {
                queue.addAll(next.queue);
                independent &= free;
            } else {
                windows.addLast(next);
                queue = next.queue;
                independent = free;
            }
        }
    }

    private boolean independent(ArrayDeque<Integer> window, Map<K, BigInteger> inputs, Map<K, BigInteger> outputs,
                                Map<K, Long> returns, ToLongFunction<K> owned) {
        for (int index : window) {
            var group = groups.get(index);
            if (group == null || group.unpaid != null) return false;
            var used = new HashMap<K, BigInteger>();
            for (var step : group.body.children()) {
                var batch = (PlanStep.Batch) step;
                var count = BigInteger.valueOf(batch.runs()).multiply(BigInteger.valueOf(group.periods));
                recipes.get(batch.recipe()).inputs().forEach((key, amount) ->
                        used.merge(key, count.multiply(BigInteger.valueOf(amount)), BigInteger::add));
            }
            for (K key : group.keys) {
                if (returns.containsKey(key)) return false;
                var take = inputs.getOrDefault(key, ZERO);
                var make = outputs.getOrDefault(key, ZERO);
                if (take.signum() == 0) {
                    if (make.compareTo(BigInteger.valueOf(Long.MAX_VALUE - owned.applyAsLong(key))) > 0) return false;
                } else if (make.signum() == 0) {
                    if (take.compareTo(BigInteger.valueOf(owned.applyAsLong(key))) > 0) return false;
                } else if (!take.equals(used.get(key)) || !make.equals(take.add(group.remaining.delta(key)))) return false;
            }
        }
        return true;
    }

    boolean requestTemplate(java.util.concurrent.Executor executor) {
        return offered == null && optimizer.request(executor, lastPoll, true, true, null);
    }

    boolean requestTemplate(java.util.concurrent.Executor executor, boolean advanced,
                            java.util.function.Predicate<Runnable> continuation) {
        return offered == null && optimizer.request(executor, lastPoll, advanced, false, continuation);
    }

    void invalidateTemplate() { optimizer.invalidate(); }

    void disableTemplates() { optimizer.invalidate(); }

    JitGraphScheduler(GraphPlan<K> plan, PlanStep pending) {
        this(plan, pending, false);
    }

    JitGraphScheduler(GraphPlan<K> plan, PlanStep pending, boolean serialOnly) {
        recipes = plan.recipes();
        optimizer = new JitOptimizer<>(recipes);
        PlanStep root = pending == null ? plan.steps() : pending;
        var extractor = new JitPeriodExtractor();
        if (serialOnly) ordered(root, "SERIAL_ONLY", false);
        else flatten(root, extractor);
        if (periodReason == null) periodReason = extractor.reason;
        initialGroups = groups.size();
        if (!groups.isEmpty()) {
            var first = groups.values().iterator().next();
            firstWidth = first.body.children().size();
            firstPeriods = first.periods;
            periodReason = ordered.isEmpty() ? "SELECTED" : "MIXED";
        }

        // A cursor owns only its original subtree. Adjacent ordinary leaves
        // keep a sparse ready graph; unopened windows never queue callbacks.
        var queue = ready;
        boolean barrier = false;
        for (int i = 0; i < leaves.size(); i++) {
            boolean local = ordered.containsKey(i);
            if (i > 0 && (barrier || local)) {
                queue = new ArrayDeque<>();
                windows.addLast(new Window(i, queue));
            }
            barrier = local;
            queue.addLast(i);
            if (local) continue;
            var group = groups.get(i);
            if (group != null) {
                for (K key : group.keys) rows.computeIfAbsent(key, ignored -> new Row()).add(i);
                continue;
            }
            var recipe = recipes.get(leaves.get(i).recipe());
            for (K key : recipe.inputs().keySet()) rows.computeIfAbsent(key, ignored -> new Row()).add(i);
            for (K key : recipe.outputs().keySet()) if (!recipe.inputs().containsKey(key))
                rows.computeIfAbsent(key, ignored -> new Row()).add(i);
        }
        optimizer.conservative = ordered.size();
        optimizer.regions = ordered.size() + groups.size();
        rows.values().removeIf(row -> row.indices.size() == 1);
        rows.forEach((key, row) -> row.build(key));
    }

    private void ordered(PlanStep step, String reason, boolean allowAnalysis) {
        optimizer.reasons.merge(reason, 1, Integer::sum);
        if (periodReason == null) periodReason = reason;
        var region = new JitOrderedRegion<>(step, optimizer, allowAnalysis);
        var first = region.current();
        if (first == null) { region.close(); return; }
        ordered.put(leaves.size(), region);
        leaves.add(first);
    }

    private void flatten(PlanStep root, JitPeriodExtractor extractor) {
        // A shared subprogram may have exponentially many logical occurrences.
        var seen = Collections.newSetFromMap(new IdentityHashMap<PlanStep, Boolean>());
        var stack = new ArrayDeque<PlanStep>();
        stack.push(root instanceof PlanStep.Sequence s ? extractor.normalize(s, false) : root);
        visit: while (!stack.isEmpty()) {
            var step = stack.pop();
            if (step instanceof PlanStep.Repeat repeat) {
                long n = repeat.times();
                var body = repeat.body();
                while (n > 0) {
                    if (body instanceof PlanStep.Sequence s) body = extractor.normalize(s, n > 1);
                    if (!(body instanceof PlanStep.Repeat nested)) break;
                    if (nested.times() > Long.MAX_VALUE / n) {
                        ordered(step, extractor.reason.equals("SHARED_SEQUENCE") ? extractor.reason : "COUNT_OVERFLOW", true);
                        continue visit;
                    }
                    n *= nested.times();
                    body = nested.body();
                }
                if (n == 0) continue;
                if (n == 1) { stack.push(body); continue; }
                if (body instanceof PlanStep.Batch batch && batch.runs() <= Long.MAX_VALUE / n)
                    step = new PlanStep.Batch(batch.recipe(), batch.runs() * n);
                else if (body instanceof PlanStep.Sequence sequence && JitPeriodTemplate.supports(sequence, recipes)) {
                    if (separateIndependent(sequence, n, stack)) continue;
                    Group previous = groups.get(leaves.size() - 1);
                    if (previous != null && previous.periods <= Long.MAX_VALUE - n &&
                            previous.body.equals(sequence)) {
                        // A restored partial turn still precedes BOTH fragments.
                        // Append only the new complete turns to its existing proof.
                        previous.periods += n;
                        previous.remaining = previous.remaining.then(previous.original.repeat(n));
                        leaves.set(leaves.size() - 1, previous.current());
                        continue;
                    }
                    var group = new Group(sequence, n);
                    // Reattach an exact two-block tail debt after a mid-flight snapshot.
                    int last = leaves.size() - 1;
                    if (group.unitTail != null && last >= 0 && previous == null && !ordered.containsKey(last) &&
                            leaves.get(last).recipe().equals(
                            ((PlanStep.Batch) sequence.children().get(1)).recipe())) {
                        var debt = leaves.remove(last);
                        group.unpaid = new PlanCursor(debt);
                        group.remaining = group.unitTail.repeat(debt.runs()).then(group.remaining);
                    }
                    groups.put(leaves.size(), group);
                    leaves.add(group.current());
                    continue;
                } else {
                    boolean config = false;
                    if (body instanceof PlanStep.Sequence seq) {
                        var parts = seq.children();
                        for (int i = 0; i < Math.min(JitPeriodTemplate.MAX_BLOCKS, parts.size()); i++) {
                            if (parts.get(i) instanceof PlanStep.Batch b && !recipes.get(b.recipe()).configurationInputs().isEmpty()) {
                                config = true;
                                break;
                            }
                        }
                    }
                    String reason = config ? "CONFIGURATION" : body instanceof PlanStep.Batch ? "COUNT_OVERFLOW" :
                            extractor.reason.equals("NO_PERIOD") ? "UNSUPPORTED_PERIOD" : extractor.reason;
                    ordered(new PlanStep.Repeat(body, n), reason, !config);
                    continue;
                }
            }
            if (step instanceof PlanStep.Batch batch) {
                if (batch.runs() == 0) continue;
                int last = leaves.size() - 1;
                if (!recipes.get(batch.recipe()).configurationInputs().isEmpty()) {
                    ordered(batch, "CONFIGURATION", false);
                    continue;
                }
                if (last >= 0 && !groups.containsKey(last) && !ordered.containsKey(last)) {
                    var previous = leaves.get(last);
                    if (previous.recipe().equals(batch.recipe()) && previous.runs() <= Long.MAX_VALUE - batch.runs()) {
                        leaves.set(last, new PlanStep.Batch(batch.recipe(), previous.runs() + batch.runs()));
                        continue;
                    }
                }
                leaves.add(batch);
            } else if (step instanceof PlanStep.Sequence sequence && seen.add(step)) {
                var shared = extractor.repeatedChild(sequence);
                if (shared != sequence) {
                    stack.push(shared);
                    continue;
                }
                var children = sequence.children();
                for (int i = children.size() - 1; i >= 0; i--) stack.push(children.get(i));
            } else ordered(step, "SHARED_SEQUENCE", false);
        }
    }

    /** Split components only across monotone shared resources. A key with both
     * directions links all its ports, including read/return arcs. Thus the only
     * shared balances move in one direction and their endpoints are unchanged. */
    private boolean separateIndependent(PlanStep.Sequence body, long n, ArrayDeque<PlanStep> stack) {
        var producers = new HashMap<K, Long>();
        var consumers = new HashMap<K, Long>();
        var parts = body.children();
        long[] components = new long[parts.size()];
        for (int i = 0; i < parts.size(); i++) {
            var recipe = recipes.get(((PlanStep.Batch) parts.get(i)).recipe());
            long bit = 1L << i;
            components[i] = bit;
            for (K k : recipe.inputs().keySet()) consumers.merge(k, bit, (a, b) -> a | b);
            for (K k : recipe.outputs().keySet()) producers.merge(k, bit, (a, b) -> a | b);
        }
        for (var entry : producers.entrySet()) {
            Long users = consumers.get(entry.getKey());
            if (users == null) continue;
            long ports = users | entry.getValue();
            long merged = 0;
            for (long bits = ports; bits != 0; bits &= bits - 1)
                merged |= components[Long.numberOfTrailingZeros(bits)];
            for (long bits = merged; bits != 0; bits &= bits - 1)
                components[Long.numberOfTrailingZeros(bits)] = merged;
        }
        if (Long.bitCount(components[0]) == parts.size()) return false;
        for (int i = parts.size() - 1; i >= 0; i--) {
            if (Long.numberOfTrailingZeros(components[i]) != i) continue;
            var chunk = new ArrayList<PlanStep>();
            for (long bits = components[i]; bits != 0; bits &= bits - 1)
                chunk.add(parts.get(Long.numberOfTrailingZeros(bits)));
            stack.push(new PlanStep.Repeat(chunk.size() == 1 ? chunk.get(0) : new PlanStep.Sequence(chunk), n));
        }
        return true;
    }

    PlanStep.Batch poll(long tick) { return poll(tick, null, null); }

    PlanStep.Batch poll(long tick, ToLongFunction<K> available, ToLongFunction<K> forecast) {
        if (offered != null) return offered;
        optimizer.onPoll();
        lastPoll = tick;
        // Missed callbacks must not strand the serial head. Probe a single waiter
        // periodically, rotating keys rather than rescanning their entire fan-out.
        if (!waiting.isEmpty() && tick - lastProbe >= 20) {
            lastProbe = tick;
            var key = waiting.keySet().iterator().next();
            var group = waiting.remove(key);
            ready.addLast(group.removeFirst());
            if (!group.isEmpty()) waiting.put(key, group);
        }
        // Drain a bounded share of each event source per poll, even with a busy ready queue.
        int due = retries.due(tick);
        if (due >= 0) ready.addLast(due);
        if (!waking.isEmpty()) {
            var group = waking.removeFirst();
            ready.addLast(group.removeFirst());
            if (!group.isEmpty()) waking.addLast(group);
        }
        if (ready.isEmpty()) return null;
        // Never let a timing hint displace FIFO twice in a row. Both choices still
        // go through the same prefix proof and the same one-shot host preflight.
        boolean preferLast = !fifoTurn && ready.size() > 1 &&
                timing.score(recipes.get(leaves.get(ready.getLast()).recipe())) >
                timing.score(recipes.get(leaves.get(ready.getFirst()).recipe()));
        fifoTurn = preferLast;
        active = preferLast ? ready.removeLast() : ready.removeFirst();
        retries.selected(active, tick);
        Group selected = groups.get(active);
        if (selected != null && selected.unpaid == null && selected.template == null &&
                selected.slot.program == null) {
            // Never wait for a worker. The ordinary certificate can be used
            // now and a later optimization can still serve subsequent periods.
            // One bounded coefficient pass (<= 64 blocks, 512 ports), once per group.
            // No permutation search, structural discovery or live stock access here.
            selected.template = JitPeriodTemplate.compile(selected.body, recipes);
        }
        var local = ordered.get(active);
        offered = local == null ? leaves.get(active) : local.current();
        if (selected != null && selected.unpaid == null && selected.slot.program != null) {
            for (var option : selected.slot.program.alternatives()) {
                var merged = (PlanStep.Batch) option.body().children().get(0);
                long n = Math.min(selected.periods, Long.MAX_VALUE / merged.runs());
                if (n * merged.runs() > offered.runs()) offered = new PlanStep.Batch(merged.recipe(), n * merged.runs());
            }
        }
        if (selected != null && atHead() && available != null && selected.canAdvance(available, forecast)) {
            offered = new PlanStep.Batch(selected.first.recipe(), selected.periods);
            advancing = true;
        }
        return offered;
    }

    boolean atHead() { return active == head; }

    long limit(long requested, ToLongFunction<K> forecast) {
        if (offered == null || requested <= 0) return 0;
        long runs = Math.min(requested, offered.runs());
        var local = ordered.get(active);
        if (local != null) return local.limit(runs, forecast, stockCeiling);
        Group group = groups.get(active);
        if (group != null) runs = group.limit(runs, forecast);
        if (atHead()) return runs;
        var recipe = recipes.get(offered.recipe());
        for (K key : recipe.inputs().keySet()) runs = constrain(key, recipe, runs, forecast);
        for (K key : recipe.outputs().keySet()) if (!recipe.inputs().containsKey(key))
            runs = constrain(key, recipe, runs, forecast);
        return runs;
    }

    private long constrain(K key, GraphRecipe<K> recipe, long runs, ToLongFunction<K> forecast) {
        long delta = recipe.outputs().getOrDefault(key, 0L) - recipe.inputs().getOrDefault(key, 0L);
        Row row = rows.get(key);
        if (delta == 0 || row == null || runs == 0) return runs;
        var before = row.prefix(active);
        var stock = BigInteger.valueOf(forecast.applyAsLong(key));
        return delta < 0 ? bound(runs, stock.subtract(before.need), BigInteger.valueOf(-delta)) :
                bound(runs, MAX.subtract(stock).subtract(before.peak), BigInteger.valueOf(delta));
    }

    private static long bound(long runs, BigInteger room, BigInteger rate) {
        if (rate.signum() <= 0) return runs;
        return room.signum() <= 0 ? 0 : room.divide(rate).min(BigInteger.valueOf(runs)).longValueExact();
    }

    /** A compressed loop occupies one row position, even when it is embedded in a longer witness. */
    private final class Group {
        final PlanStep.Sequence body;
        final PlanStep.Batch first;
        final SequenceSummary<K> original;
        final SequenceSummary<K> unitHead, unitTail;
        final java.util.Set<K> keys;
        SequenceSummary<K> remaining;
        JitPeriodTemplate<K> template;
        final JitOptimizer.Slot<K> slot;
        long periods;
        PlanCursor unpaid;
        boolean preferTail;

        Group(PlanStep.Sequence body, long times) {
            this.body = body;
            slot = optimizer.register(body, 0);
            this.first = (PlanStep.Batch) body.children().get(0);
            original = SequenceSummary.of(body, recipes);
            var second = (PlanStep.Batch) body.children().get(1);
            if (body.children().size() == 2 && first.runs() == 1 && second.runs() == 1) {
                unitHead = SequenceSummary.recipe(recipes.get(first.recipe()));
                unitTail = SequenceSummary.recipe(recipes.get(second.recipe()));
            } else unitHead = unitTail = null;
            keys = original.keys();
            periods = times;
            remaining = original.repeat(times);
            // Short periods are compiled eagerly. Wider certificates may be prepared ahead
            // of demand on a worker, but correctness and throughput cannot require that worker.
            if (body.children().size() <= 16) template = JitPeriodTemplate.compile(body, recipes);
        }

        PlanStep.Batch current() {
            if (unpaid != null) return unpaid.current();
            long n = Math.min(periods, Long.MAX_VALUE / first.runs());
            return new PlanStep.Batch(first.recipe(), n * first.runs());
        }

        boolean canAdvance(ToLongFunction<K> available, ToLongFunction<K> forecast) {
            if (unitTail == null || unpaid == null || periods == 0 || preferTail) return false;
            for (var e : recipes.get(first.recipe()).inputs().entrySet())
                if (available.applyAsLong(e.getKey()) < e.getValue()) return false;
            return advanceLimit(1, forecast) == 1;
        }

        // T^d (R T)^p -> R^b T^(d+b) (R T)^(p-b). The old T^d prefix is funded.
        // For a negative T delta, need(T^(d+b)) = need(T^d) + b*loss, and
        // symmetrically for peak. All remaining balances agree after d+b tails.
        private long advanceLimit(long requested, ToLongFunction<K> forecast) {
            long debt = unpaid.current().runs();
            long n = Math.min(requested, Long.MAX_VALUE - debt);
            var preceding = BigInteger.valueOf(debt - 1);
            for (K key : keys) {
                var stock = BigInteger.valueOf(forecast.applyAsLong(key));
                var d = unitHead.delta(key);
                var loss = unitTail.delta(key).negate().max(ZERO);
                var gain = unitTail.delta(key).max(ZERO);
                n = bound(n, stock.subtract(unitTail.required(key)).subtract(loss.multiply(preceding)), loss.subtract(d));
                n = bound(n, MAX.subtract(stock).subtract(unitTail.peak(key)).subtract(gain.multiply(preceding)), gain.add(d));
                if (n == 0) break;
            }
            return n;
        }

        long limit(long requested, ToLongFunction<K> forecast) {
            regroup = null;
            usingProgram = false;
            if (advancing) return advanceLimit(requested, forecast);
            if (unpaid != null || requested <= first.runs()) return requested;
            // Transform the group where it originally occurs, after the unpaid
            // prefix. The outer row test then proves that just the actual first
            // payment can be moved to the front. The remainder stays in place.
            ToLongFunction<K> start = forecast;
            if (!atHead()) {
                for (K key : keys) {
                    var row = rows.get(key);
                    if (row == null) continue;
                    var balance = BigInteger.valueOf(forecast.applyAsLong(key)).add(row.prefix(active).delta);
                    if (balance.signum() < 0 || balance.compareTo(MAX) > 0) return first.runs();
                }
                start = key -> {
                    var row = rows.get(key);
                    long stock = forecast.applyAsLong(key);
                    return row == null ? stock : stock + row.prefix(active).delta.longValueExact();
                };
            }
            long n = Math.min(periods, 1 + (requested - 1) / first.runs());
            var program = slot.program;
            if (program == null) return Math.min(requested, template.limit(n, start) * first.runs());
            usingProgram = true;
            long ordinary = Math.max(1, program.original().limit(n, start));
            long runs = Math.min(requested, ordinary * first.runs());
            int cost = body.children().size();
            for (var option : program.alternatives()) {
                var merged = (PlanStep.Batch) option.body().children().get(0);
                long bound = Math.min(periods, 1 + (requested - 1) / merged.runs());
                long count = option.guard().limit(bound, start);
                long alternative = Math.min(requested, count * merged.runs());
                int size = option.body().children().size();
                if (alternative > runs || alternative == runs && size < cost) {
                    regroup = option.body();
                    runs = alternative;
                    cost = size;
                }
            }
            return runs;
        }

        void commit(long runs) {
            preferTail = false;
            if (advancing) {
                var previous = unpaid.current();
                unpaid = new PlanCursor(new PlanStep.Batch(previous.recipe(), Math.addExact(previous.runs(), runs)));
                periods -= runs;
            } else if (unpaid != null) unpaid.dispatched(runs);
            else {
                var chosen = regroup == null ? body : regroup;
                long width = ((PlanStep.Batch) chosen.children().get(0)).runs();
                long n = 1 + (runs - 1) / width;
                var rest = new ArrayList<PlanStep>();
                long debt = n * width - runs;
                if (debt > 0) rest.add(new PlanStep.Batch(first.recipe(), debt));
                for (int i = 1; i < chosen.children().size(); i++) {
                    var part = (PlanStep.Batch) chosen.children().get(i);
                    rest.add(new PlanStep.Batch(part.recipe(), Math.multiplyExact(part.runs(), n)));
                }
                unpaid = new PlanCursor(new PlanStep.Sequence(rest));
                periods -= n;
            }
            if (unpaid.current() == null) unpaid = null;
            if (rows.isEmpty()) return;
            remaining = original.repeat(periods);
            if (unpaid != null) remaining = SequenceSummary.of(unpaid.remainingSteps(), recipes).then(remaining);
        }

        PlanStep snapshot() {
            if (periods == 0) return unpaid.remainingSteps();
            var loop = new PlanStep.Repeat(body, periods);
            return unpaid == null ? loop : new PlanStep.Sequence(List.of(unpaid.remainingSteps(), loop));
        }
    }

    void accepted(long runs) {
        if (offered == null || runs <= 0 || runs > offered.runs()) throw new IllegalArgumentException("Invalid dispatch");
        dispatches++;
        for (K key : recipes.get(offered.recipe()).inputs().keySet()) wake(key, true);
        var local = ordered.get(active);
        if (local != null) {
            local.accepted(runs);
            var next = local.current();
            if (next != null) {
                leaves.set(active, next);
                ready.addLast(active);
            } else {
                local.close();
                ordered.remove(active);
                leaves.set(active, new PlanStep.Batch(offered.recipe(), 0));
            }
        } else {
            var group = groups.get(active);
            if (group != null) {
                if (group.unpaid == null && runs > group.first.runs()) optimizer.batchedDispatches++;
                group.commit(runs);
                if (usingProgram) optimizer.applied++;
                if (regroup != null) optimizer.regrouped++;
                if (group.periods == 0) optimizer.retire(group.slot);
                if (group.periods == 0 && group.unpaid == null) {
                    leaves.set(active, new PlanStep.Batch(offered.recipe(), 0));
                    groups.remove(active);
                } else leaves.set(active, group.current());
                for (K key : group.keys) update(key);
            } else {
                leaves.set(active, new PlanStep.Batch(offered.recipe(), offered.runs() - runs));
                var recipe = recipes.get(offered.recipe());
                for (K key : recipe.inputs().keySet()) update(key);
                for (K key : recipe.outputs().keySet()) if (!recipe.inputs().containsKey(key)) update(key);
            }
            if (leaves.get(active).runs() > 0) ready.addLast(active);
        }
        while (head < leaves.size() && leaves.get(head).runs() == 0) head++;
        if (!windows.isEmpty() && windows.getFirst().start == head) ready = windows.removeFirst().queue;
        clear(true);
    }

    private void update(K key) {
        Row row = rows.get(key);
        if (row != null) row.update(key, active);
    }

    private void clear() { clear(false); }

    private void clear(boolean accepted) {
        retries.clear(active, accepted);
        active = -1;
        advancing = false;
        regroup = null;
        usingProgram = false;
        offered = null;
    }

    /** An unavailable early provider must not park the still legal original tail. */
    private boolean declineAdvance() {
        if (!advancing) return false;
        groups.get(active).preferTail = true;
        ready.addLast(active);
        clear();
        return true;
    }

    void retry(long tick) { retry(tick, 0); }

    void retry(long tick, long ticket) {
        if (active < 0 || declineAdvance()) return;
        retries.schedule(active, lastPoll, tick, ticket);
        clear();
    }

    boolean watchingProvider() { return retries.watching(); }

    void providerReturned(long ticket) {
        int node = retries.returned(ticket);
        if (node >= 0) ready.addLast(node);
    }

    GraphJobRuntime.JitRetryMetrics retryMetrics() { return retries.metrics(); }

    void blocked(K missing) { waitFor(missing, false); }
    void capacityBlocked(K full) { waitFor(full, true); }

    private void waitFor(K missing, boolean capacity) {
        if (active < 0) return;
        if (declineAdvance()) return;
        if (waiting.isEmpty()) lastProbe = lastPoll;
        waiting.computeIfAbsent(new Wait<>(missing, capacity), ignored -> new ArrayDeque<>()).addLast(active);
        clear();
    }

    void resourceChanged(K key) { wake(key, false); }

    private void wake(K key, boolean capacity) {
        if (waiting.isEmpty()) return;
        var group = waiting.remove(new Wait<>(key, capacity));
        if (group != null) waking.addLast(group);
    }

    boolean finished() {
        return head == leaves.size();
    }

    PlanStep snapshot() {
        var result = new ArrayList<PlanStep>();
        for (int i = head; i < leaves.size(); i++) if (leaves.get(i).runs() > 0) {
            Group group = groups.get(i);
            var local = ordered.get(i);
            result.add(local != null ? local.snapshot() : group == null ? leaves.get(i) : group.snapshot());
        }
        return result.size() == 1 ? result.get(0) : new PlanStep.Sequence(result);
    }

    private record Summary(BigInteger need, BigInteger delta, BigInteger peak) {
        static final Summary EMPTY = new Summary(ZERO, ZERO, ZERO);

        Summary then(Summary next) {
            return new Summary(need.max(next.need.subtract(delta)), delta.add(next.delta), peak.max(delta.add(next.peak)));
        }
    }

    /** One sparse, ordered tree per shared key. A point update or exclusive prefix costs O(log m). */
    private final class Row {
        final List<Integer> indices = new ArrayList<>();
        Summary[] tree;
        int base;

        void add(int index) { indices.add(index); }

        void build(K key) {
            base = Integer.highestOneBit(indices.size() - 1) << 1;
            tree = new Summary[Math.multiplyExact(2, base)];
            for (int i = 0; i < base; i++) tree[base + i] =
                    i < indices.size() ? summarize(key, indices.get(i)) : Summary.EMPTY;
            for (int i = base - 1; i > 0; i--) tree[i] = tree[2 * i].then(tree[2 * i + 1]);
        }

        Summary summarize(K key, int index) {
            var batch = leaves.get(index);
            if (batch.runs() == 0) return Summary.EMPTY;
            var group = groups.get(index);
            if (group != null) return new Summary(group.remaining.required(key),
                    group.remaining.delta(key), group.remaining.peak(key));
            var recipe = recipes.get(batch.recipe());
            long input = recipe.inputs().getOrDefault(key, 0L);
            var d = BigInteger.valueOf(recipe.outputs().getOrDefault(key, 0L) - input);
            var total = d.multiply(BigInteger.valueOf(batch.runs()));
            var need = BigInteger.valueOf(input).subtract(total.subtract(d).min(ZERO));
            return new Summary(need, total, total.max(ZERO));
        }

        void update(K key, int index) {
            int i = base + Collections.binarySearch(indices, index);
            tree[i] = summarize(key, index);
            while ((i >>= 1) != 0) tree[i] = tree[2 * i].then(tree[2 * i + 1]);
        }

        Summary prefix(int index) {
            Summary result = Summary.EMPTY;
            for (int i = base + Collections.binarySearch(indices, index); i > 1; i >>= 1)
                if ((i & 1) != 0) result = tree[i - 1].then(result);
            return result;
        }
    }
}
