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
import java.util.Set;
import java.util.function.Function;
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
    private final JitWaitIndex<K> waiting = new JitWaitIndex<>();
    private long lastPoll, lastProbe;
    private final JitFlowQueue waking;
    private final boolean rankWakes;
    private boolean drained;
    // One release may fund an entire fork. Give those branches a turn
    // between individual returns so the last arm can start its first batch.
    private final ArrayDeque<JitWaitIndex.Channel<K>> forks = new ArrayDeque<>();
    private boolean preferFork = true;
    private final JitFlowQueue flow = new JitFlowQueue();
    private final JitShadowPlanner shadow;
    private boolean preferShadow;
    private final JitExecutionGraph<K> graph;
    private final Map<K, K> releasing = new HashMap<>();
    private int acceptedNode = -1, secondSlot = -1;
    private long splitTick;
    private String splitRecipe;
    private long inlineTick;
    private String inlineRecipe;
    private Object inlinePool, parallelPool;
    private boolean inlineReady;
    private final List<JitExecutionGraph.Stage> stages = new ArrayList<>();
    private JitMaterialFrontier<K> material;
    private final Map<String, Integer> materialNodes = new HashMap<>();
    private int materialStart = Integer.MAX_VALUE, materialEnd;
    private final Map<PlanStep, JitExecutionGraph.Ring<K>> candidates = new IdentityHashMap<>();
    private final Map<Integer, Standby> standby = new LinkedHashMap<>();
    private ToLongFunction<K> ringInventory;
    private final Map<Integer, JitExecutionGraph.Ring<K>> pipelines = new LinkedHashMap<>();
    private final Map<Integer, Integer> dormantNext = new HashMap<>();
    private final int ringStart, mounted;
    private final Map<Integer, BigInteger> large = new HashMap<>();
    private final int flowStart;
    private boolean preferWake = true, preferFlow = true;
    private final JitRetryQueue retries = new JitRetryQueue();
    private int head, active = -1;
    private int deferredSink = -1;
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

    GraphJobRuntime.JitTemplateMetrics metrics() {
        var m = optimizer.metrics();
        if (shadow == null) return m;
        return new GraphJobRuntime.JitTemplateMetrics(m.submitted() + shadow.submitted,
                m.installed() + shadow.installed, m.applied() + shadow.applied, m.regrouped(),
                m.discarded() + shadow.discarded, m.rejected() + shadow.rejected, m.failed() + shadow.failures);
    }

    GraphJobRuntime.JitOptimizationMetrics diagnostics() {
        var m = optimizer.diagnostics();
        if (shadow == null) return m;
        return new GraphJobRuntime.JitOptimizationMetrics(m.generation(), m.regions(), m.conservative(), m.wide(),
                m.slices() + shadow.pieces, m.queuedNanos() + shadow.queued, m.computeNanos() + shadow.nanos,
                m.firstResultNanos() == 0 ? shadow.firstResult : m.firstResultNanos(), m.installNanos() + shadow.installNanos,
                m.residentBytes() + shadow.residentBytes(), m.guardMisses(),
                m.sequentialDispatches(), m.batchedDispatches(), Math.max(m.peakTaskBytes(), shadow.bytes),
                m.memoryBackoffs() + shadow.backoffs, m.cacheHits(), m.regionReasons());
    }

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
        seedWindows(key -> inputs.getOrDefault(key, ZERO), key -> outputs.getOrDefault(key, ZERO),
                pendingReturns, owned);
    }

    void seedWindows(Function<K, BigInteger> inputs, Function<K, BigInteger> outputs,
                     Map<K, Long> pendingReturns, ToLongFunction<K> owned) {
        if (!standby.isEmpty()) ringInventory = owned;
        // Subscribe before the first receipt, including when restoring in-flight work.
        for (int i = flowStart; i < mounted; i++) activate(i, owned);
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

    private boolean independent(ArrayDeque<Integer> window, Function<K, BigInteger> inputs, Function<K, BigInteger> outputs,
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
                var take = inputs.apply(key);
                var make = outputs.apply(key);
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
        return request(executor, true, true, null);
    }

    boolean requestTemplate(java.util.concurrent.Executor executor, boolean advanced,
                            java.util.function.Predicate<Runnable> continuation) {
        return request(executor, advanced, false, continuation);
    }

    private boolean request(java.util.concurrent.Executor executor, boolean advanced, boolean legacy,
                            java.util.function.Predicate<Runnable> continuation) {
        if (offered != null) return false;
        long generation = shadow == null ? 0 : shadow.generation();
        // A long stream of new templates must not starve feedback from
        // live machines. Alternate only when the feedback pass has work.
        boolean feedback = preferShadow && shadow != null && advanced && timing.enabled() && !shadow.idle();
        if (feedback) {
            preferShadow = false;
            long rejected = shadow.rejected;
            if (shadow.pump(executor, continuation, lastPoll, true)) return true;
            if (shadow.generation() != generation || shadow.rejected != rejected) return false;
        }
        boolean submitted = optimizer.request(executor, lastPoll, advanced, legacy, continuation);
        // Submission may synchronously pause or retire this owner.
        if (shadow == null || shadow.generation() != generation) return submitted;
        if (!advanced || !timing.enabled()) disableShadow();
        else {
            preferShadow = submitted;
            if (!feedback && shadow.pump(executor, continuation, lastPoll, !submitted)) return true;
        }
        return submitted;
    }

    void disableTiming() {
        timing.tick(lastPoll, false);
        disableShadow();
    }

    void disableShadow() {
        preferShadow = false;
        if (shadow != null) shadow.disable();
    }

    void invalidateTemplate() { optimizer.invalidate(); disableShadow(); }

    void disableTemplates() { invalidateTemplate(); }

    JitGraphScheduler(GraphPlan<K> plan, PlanStep pending) {
        this(plan, pending, null, null);
    }

    JitGraphScheduler(GraphPlan<K> plan, PlanStep pending,
                      Map<String, BigInteger> remaining, ToLongFunction<K> forecast) {
        recipes = plan.recipes();
        optimizer = new JitOptimizer<>(recipes);
        graph = remaining == null ? null : plan.executionGraph();
        // Independent lines keep the chronological order of their receipts.
        // Reordering those waves bunches retries without releasing more work.
        rankWakes = graph != null && graph.hasForks();
        waking = new JitFlowQueue();
        PlanStep root = pending == null ? plan.steps() : pending;
        JitShadowPlanner.Network network = null;
        var extractor = new JitPeriodExtractor();
        List<JitExecutionGraph.Ring<K>> restored = List.of();
        if (remaining == null) flatten(root, extractor);
        else {
            boolean fresh = remaining == plan.patternTimesExact();
            var projection = graph.project(root, remaining, recipes, forecast, fresh);
            network = projection.network();
            if (fresh) for (var ring : projection.rings()) candidates.put(ring.word(), ring);
            else restored = projection.rings();
            for (var stage : projection.stages()) if (remaining.containsKey(stage.recipe())) stages.add(stage);
            var residual = projection.residual();
            if (residual != null) {
                // A certified token ring has a compact, batchable cursor and an
                // event-driven pipeline. All other shapes enter the material
                // index directly, even if no periodic structure can be found.
                var roots = residual instanceof PlanStep.Sequence seq ? seq.children() : List.of(residual);
                if (!candidates.isEmpty() && roots.stream().allMatch(candidates::containsKey)) {
                    for (var part : roots) flatten(part, extractor);
                } else {
                    var counts = projection.residualCounts();
                    if (!counts.isEmpty()) {
                        // A restore can be halfway through a turn. Use the original
                        // lot only for timing hints; authorize from live balances.
                        material = new JitMaterialFrontier<>(residual, counts, recipes, forecast, optimizer,
                                plan.initialExact());
                        material.trackDeliveries(timing);
                        materialStart = stages.size();
                        for (var id : counts.keySet()) {
                            materialNodes.put(id, stages.size());
                            stages.add(new JitExecutionGraph.Stage(id, -2, 1, -1, 1));
                        }
                        materialEnd = stages.size();
                        periodReason = "MATERIAL_FLOW";
                    }
                }
            }
            candidates.clear();
        }
        shadow = network == null ? null : new JitShadowPlanner(network);
        timing.shadow(shadow);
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
            if (graph == null && i > 0 && (barrier || local)) {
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
        optimizer.regions = ordered.size() + groups.size() + (material == null ? 0 : 1);
        rows.values().removeIf(row -> row.indices.size() == 1);
        rows.forEach((key, row) -> row.build(key));
        flowStart = leaves.size();
        // A serial snapshot places disjoint stages after the residual witness,
        // in topological order. Runtime readiness is independent of this order.
        for (var stage : stages) {
            var count = remaining.get(stage.recipe());
            if (count.compareTo(MAX) > 0) large.put(leaves.size(), count);
            leaves.add(new PlanStep.Batch(stage.recipe(), ExactAmounts.capped(count)));
        }
        ringStart = leaves.size();
        for (var ring : restored) {
            pipelines.put(leaves.size(), ring);
            for (var stage : ring.stages()) {
                stages.add(stage);
                long count = remaining.getOrDefault(stage.recipe(), ZERO).longValueExact();
                leaves.add(new PlanStep.Batch(stage.recipe(), count));
            }
        }
        mounted = leaves.size();
        for (var cold : standby.values()) cold.mount();
        advanceHead();
    }

    /** Mirror a certified ring's aggregate cursor until a delayed or blocked handoff.
     * The first delayed stage may be anywhere in the word. A dormant machine
     * subscribes on its predecessor's first payment, never by a scan in push(). */
    private final class Standby {
        final JitExecutionGraph.Ring<K> ring;
        final Map<String, Integer> positions = new HashMap<>();
        final java.util.Set<Integer> fronts = new java.util.LinkedHashSet<>();
        int base;

        Standby(JitExecutionGraph.Ring<K> ring) { this.ring = ring; }

        void mount() {
            base = leaves.size();
            fronts.add(base);
            for (var stage : ring.stages()) {
                int index = leaves.size();
                positions.put(stage.recipe(), index);
                dormantNext.put(index, index + 1);
                stages.add(stage);
                leaves.add(new PlanStep.Batch(stage.recipe(), ring.word().times()));
            }
            dormantNext.put(leaves.size() - 1, base);
        }

        boolean paid(long runs, ToLongFunction<K> owned, java.util.function.Predicate<K> inFlight) {
            int i = positions.get(offered.recipe());
            int next = i + 1 == base + ring.stages().size() ? base : i + 1;
            var batch = leaves.get(i);
            long left = batch.runs() - runs;
            leaves.set(i, new PlanStep.Batch(batch.recipe(), left));
            K input = ring.inputs().get(i - base);
            if (left == 0 || owned.applyAsLong(input) < recipes.get(batch.recipe()).inputs().get(input))
                fronts.remove(i);
            if (leaves.get(next).runs() != 0) fronts.add(next);
            if (!inFlight.test(ring.inputs().get(next - base))) return false;
            open(owned, -1);
            return true;
        }

        void open(ToLongFunction<K> owned, int blocked) {
            pipelines.put(base, ring);
            for (int at : fronts) {
                dormantNext.remove(at == base ? base + ring.stages().size() - 1 : at - 1);
                if (at != blocked) activate(at, owned);
            }
        }
    }

    private void retireCursor() {
        var local = ordered.remove(active);
        if (local != null) local.close();
        var group = groups.remove(active);
        leaves.set(active, new PlanStep.Batch(offered.recipe(), 0));
        if (group != null) {
            optimizer.retire(group.slot);
            for (K key : group.keys) update(key);
        }
        standby.remove(active);
        if (standby.isEmpty()) ringInventory = null;
    }

    // Synchronous returns can build up tokens ahead of a busy provider.
    // Transfer the wait to just that machine, leaving other fronts runnable.
    private void splitBlockedRing() {
        if (standby.isEmpty()) return;
        var cold = standby.get(active);
        if (cold == null || cold.fronts.size() < 2) return;
        int blocked = cold.positions.get(offered.recipe());
        cold.open(ringInventory, blocked);
        retireCursor();
        advanceHead();
        retries.clear(active, false);
        active = blocked;
    }

    private void activate(int index, ToLongFunction<K> owned) {
        activate(index, owned, false);
    }

    private void activate(int index, ToLongFunction<K> owned, boolean funded) {
        if (leaves.get(index).runs() == 0) return;
        var recipe = recipes.get(leaves.get(index).recipe());
        if (index >= materialStart && index < materialEnd && !material.ready(recipe.id())) return;
        K blocked = funded ? null : missing(recipe, owned);
        if (blocked == null) enqueue(index);
        else subscribe(index, blocked, false);
    }

    private K missing(GraphRecipe<K> recipe, ToLongFunction<K> owned) {
        var inputs = recipe.dispatch().inputs();
        for (int i = 0; i < inputs.size(); i++) {
            var input = inputs.get(i);
            if (owned.applyAsLong(input.key()) < input.amount()) return input.key();
        }
        return null;
    }

    private void enqueue(int index) {
        if (index < flowStart) {
            ready.addLast(index);
            return;
        }
        long tail = delivery(index);
        flow.add(index, tail > 0 ? tail : priority(index));
    }

    // For simultaneous jobs on one machine, longest delivery tail
    // first minimizes max(completion + tail) for fixed private tails.
    // Use the observed delay as a hint; never hold an available slot.
    private long delivery(int index) {
        if (!timing.hasDeliveries() || index < materialStart || index >= materialEnd) return 0;
        return timing.delivery(recipes.get(leaves.get(index).recipe()));
    }

    private long priority(int index) {
        if (index < flowStart) return 0;
        var stage = stages.get(index - flowStart);
        var recipe = recipes.get(stage.recipe());
        // One turn per alternative writer starts independent pipelines.
        // Ready and provider queues retain their FIFO service guarantees.
        if (timing.enabled() && index >= materialStart && index < materialEnd && material.unstartedWriter(stage.recipe()))
            return Long.MAX_VALUE;
        // The forecast already includes this stage's observed service time.
        long priority = shadow != null && shadow.ranked(stage) ? shadow.priority(stage) :
                JitShadowPlanner.plus(stage.priority(), timing.score(recipe));
        return waiting.hasNeeds() && feedsWaiter(recipe) ? JitShadowPlanner.plus(priority, stage.depth()) : priority;
    }

    private boolean feedsWaiter(GraphRecipe<K> recipe) {
        var outputs = recipe.dispatch().outputs();
        for (int i = 0; i < outputs.size(); i++)
            if (waiting.needs(outputs.get(i).key())) return true;
        return false;
    }

    // A fully synchronous batch has no future receipt to wake a busy provider.
    // The next explicit busy check in this turn may spend one hint.
    private boolean sameProvider(String recipe, Object pool) {
        // A direct provider can omit its token until a second binding
        // is observed. Without one only this very recipe can recheck.
        return inlineRecipe != null && (pool == null ? inlineRecipe.equals(recipe) : pool == inlinePool);
    }

    boolean takeInline(String recipe, Object pool) {
        if (inlineRecipe != null && inlineTick != lastPoll) {
            inlineRecipe = null;
            inlinePool = null;
        }
        if (!sameProvider(recipe, pool) || !inlineReady) return false;
        inlineReady = false;
        return true;
    }

    private void inlineReceipt(GraphRecipe<K> recipe, Map<K, Long> expected, Object pool) {
        // Several grants to one shared pool in a turn indicate parallel
        // slots. Remember only the latest such token. For repeated
        // tokenless grants require a completely drained ledger.
        if (pool != null) {
            if (sameProvider(recipe.id(), pool)) parallelPool = pool;
            if (pool == parallelPool) return;
        } else if (sameProvider(recipe.id(), null) && !expected.isEmpty()) return;
        for (var output : recipe.dispatch().outputs())
            if (expected.containsKey(output.key()) || !graph.singleSource(output.key())) return;
        inlineTick = lastPoll;
        inlineRecipe = recipe.id();
        inlinePool = pool;
        inlineReady = true;
    }

    void confirmed(GraphRecipe<K> recipe, Map<K, Long> expected, long runs, boolean receivedHere, Object pool) {
        if (!timing.enabled()) return;
        var outputs = recipe.dispatch().outputs();
        retries.accepted(pool, lastPoll);
        // A second physical release can supply a waiting consumer.
        // Nominate its waiter only against an immediate repeat grant.
        if (pool != null && !preferWake && !waking.isEmpty() && forks.isEmpty() && waiting.hasNeeds()
                && ready.isEmpty() && flow.size() == 1 && flow.peek(true) == acceptedNode) {
            int next = waking.peek(true);
            if (next >= flowStart && next < ringStart && retries.pendingRelease(next, pool)
                    && !feedsWaiter(recipe) && feedsWaiter(recipes.get(leaves.get(next).recipe())))
                secondSlot = next;
        }
        if (receivedHere) inlineReceipt(recipe, expected, pool);
        if (outputs.size() > 1) {
            // Permit a second release signal only for a wait registered
            // in this dispatch tick. A later timer poll gets normal backoff.
            splitRecipe = recipe.id();
            splitTick = lastPoll;
        }
        if (acceptedNode >= flowStart && outputs.size() == 1) {
            K output = outputs.get(0).key();
            if (graph.singleSource(output)) {
                var stage = stages.get(acceptedNode - flowStart);
                long left = leaves.get(acceptedNode).runs();
                if (left == 0 && expected.containsKey(output)) {
                    K feed = sharedFeed(recipe);
                    if (feed != null) releasing.put(feed, output);
                }
                timing.confirmedKey(output, expected, stage.ordinal(), runs, left);
                return;
            }
        }
        for (int i = 0; i < outputs.size(); i++)
            timing.confirmedKey(outputs.get(i).key(), expected, -1, 0, 0);
    }

    private K sharedFeed(GraphRecipe<K> recipe) {
        if (recipe.inputs().size() != 1 || !recipe.configurationInputs().isEmpty()) return null;
        K feed = recipe.dispatch().inputs().get(0).key();
        return graph.sharedFeed(feed) ? feed : null;
    }

    // A last push has no further retry of its own. A blocked sibling
    // from this fork can use that ticket for a single speculative probe.
    // Distinct providers can share a feed, so keep the host veto, normal
    // deadline and false-hint cooldown just as for same-recipe probes.
    K peerReturn(GraphRecipe<K> recipe) {
        if (active < flowStart || releasing.isEmpty()) return null;
        K feed = sharedFeed(recipe);
        return feed == null ? null : releasing.get(feed);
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
                var ring = candidates.get(repeat);
                if (ring != null) standby.put(leaves.size(), new Standby(ring));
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

    // Read-only diagnostic. A newly returned key can already have
    // made work runnable between the last poll and the next owner tick.
    boolean waitingOnlyForInput() {
        return drained && waiting.hasNeeds() && !waiting.hasCapacityWaiters()
                && !retries.needsPower() && retries.nextDue() == Long.MAX_VALUE && active < 0
                && ready.isEmpty() && flow.isEmpty() && waking.isEmpty() && forks.isEmpty();
    }

    long skipIdleTicks(long tick, long limit) {
        if (active >= 0 || !ready.isEmpty() || !flow.isEmpty() || !waking.isEmpty() || !forks.isEmpty() || !optimizer.idle() ||
                shadow != null && !shadow.idle()) return 0;
        if (retries.needsPower()) return 0;
        long due = retries.nextDue();
        if (due <= tick) return 0;
        limit = Math.min(limit, due - tick - 1);
        if (!waiting.isEmpty()) limit = Math.min(limit, 19 - (tick - lastProbe));
        if (limit <= 0) return 0;
        drained = true;
        lastPoll = tick + limit;
        timing.advanceIdle(lastPoll, limit);
        return limit;
    }

    PlanStep.Batch poll(long tick, ToLongFunction<K> available, ToLongFunction<K> forecast) {
        if (offered != null) return offered;
        optimizer.onPoll();
        drained = false;
        int second = lastPoll == tick ? secondSlot : -1;
        secondSlot = -1;
        lastPoll = tick;
        // Missed callbacks must not strand the serial head. Probe a single waiter
        // periodically, rotating keys rather than rescanning their entire fan-out.
        if (!waiting.isEmpty() && tick - lastProbe >= 20) {
            lastProbe = tick;
            if (available != null && ready.isEmpty() && flow.isEmpty() && forks.isEmpty() && waking.isEmpty()
                    && tick < retries.nextDue()) {
                // No other candidate can run this turn. Recheck a fixed
                // flow's inputs here before sending it through
                // a ready queue and the physical dispatch path. Preserve
                // the normal round-robin turn and its new subscription.
                int index = waiting.probe(null);
                if (index >= flowStart && index < ringStart) {
                    var blocked = missing(recipes.get(leaves.get(index).recipe()), available);
                    if (blocked != null) {
                        preferFlow = false;
                        preferWake = true;
                        subscribe(index, blocked, false);
                        drained = true;
                        return null;
                    }
                }
                enqueue(index);
            } else waiting.probe(this::enqueue);
        }
        // Drain a bounded share of each event source per poll, even with a busy ready queue.
        boolean idle = ready.isEmpty() && flow.isEmpty();
        int due = retries.due(tick, !idle);
        boolean fork = !forks.isEmpty() && (preferFork || waking.isEmpty());
        int producer = idle && !fork && !waking.isEmpty() && timing.enabled() && available != null
                ? pollProducer(due, available) : -1;
        if (due >= 0) enqueue(due);
        else if (second >= 0 && forks.isEmpty() && ready.isEmpty() && flow.size() == 1
                && flow.peek(true) == acceptedNode && waking.peek(true) == second)
            preferWake = true;
        boolean wake = producer >= 0 || (fork || !waking.isEmpty()) && (preferWake || (idle && due < 0));
        if (wake) {
            if (fork) {
                var group = forks.removeFirst();
                active = group.poll(timing.enabled());
                if (waiting.isEmpty()) lastProbe = lastPoll;
                if (waiting.advance(group, available)) forks.addLast(group);
            } else active = producer >= 0 ? producer : waking.poll(timing.enabled());
            preferFork = !fork;
        } else if (!flow.isEmpty() && (preferFlow || ready.isEmpty())) {
            active = flow.poll(timing.enabled());
            preferFlow = false;
        } else if (ready.isEmpty()) {
            active = retries.afterGrant(tick);
            if (active < 0) {
                drained = true;
                return null;
            }
        } else {
            boolean preferLast = !fifoTurn && ready.size() > 1 &&
                    timing.score(recipes.get(leaves.get(ready.getLast()).recipe())) >
                    timing.score(recipes.get(leaves.get(ready.getFirst()).recipe()));
            fifoTurn = preferLast;
            active = preferLast ? ready.removeLast() : ready.removeFirst();
            preferFlow = true;
        }
        preferWake = !wake;
        if (active >= materialStart && active < materialEnd && available != null && timing.enabled()
                && retries.watchingPools()) {
            int peer = retries.nextOnReleasedPool(active);
            if (peer >= materialStart && peer < materialEnd) {
                var next = leaves.get(peer);
                if (material.yieldToProducer(leaves.get(active).recipe(), recipes.get(next.recipe()),
                        next.runs(), available)) {
                    deferredSink = active;
                    active = retries.promoteNext(active);
                }
            }
        }
        retries.selected(active, tick);
        // Graph leaves already identify their exact batch. Only the residual
        // prefix can have a periodic or ordered cursor to consult.
        if (active >= flowStart) return offered = leaves.get(active);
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

    // Only arbitrate an otherwise empty ready queue. A producer wins
    // a preflight, never a grant. The join stays runnable even on refusal.
    private int pollProducer(int due, ToLongFunction<K> available) {
        if (due >= 0) {
            // A return selected a producer, but the same alarm just put
            // its consumer on the ordinary queue ahead of it.
            if (preferWake || due < flowStart) return -1;
            int producer = waking.peek(true);
            if (retries.releasedOnDuePool(producer) && feedsJoin(due, producer, available, false))
                return waking.poll(true);
        } else if (retries.watchingPools()) {
            // A return selected the join first. Let the next binding finish
            // its private feed if this can save a split of a known final lot.
            int join = waking.peek(true);
            if (join < flowStart) return -1;
            int producer = retries.nextOnReleasedPool(join);
            if (feedsJoin(join, producer, available, true)) return retries.promoteNext(join);
        }
        return -1;
    }

    private boolean feedsJoin(int consumer, int producer, ToLongFunction<K> available, boolean finish) {
        if (producer < flowStart) return false;
        var target = stages.get(consumer - flowStart);
        if (target.ordinal() < 0 || target.depth() != 1 || stages.get(producer - flowStart).ordinal() < 0) return false;
        var pending = leaves.get(consumer);
        if (pending.runs() < 2) return false;
        var join = recipes.get(pending.recipe());
        var next = leaves.get(producer);
        var source = recipes.get(next.recipe());
        if (join.inputs().size() < 2 || !join.configurationInputs().isEmpty() ||
                !source.configurationInputs().isEmpty() || source.executionOutputs().size() != 1) return false;
        K feed = source.executionOutputs().keySet().iterator().next();
        if (!join.inputs().containsKey(feed) || !graph.singleSource(feed) || graph.sharedFeed(feed)) return false;
        if (finish && (next.runs() != 1 || join.executionOutputs().size() != 1 ||
                !timing.completedLot(join.executionOutputs().keySet().iterator().next(), target.ordinal(), pending.runs())))
            return false;
        return growsJoin(source, next.runs(), join, pending.runs(), feed, available, finish);
    }

    // A single producer run must fit and increase the payable lot.
    static <K> boolean growsJoin(GraphRecipe<K> source, long left, GraphRecipe<K> join, long remaining,
                                 K feed, ToLongFunction<K> available, boolean finish) {
        long unit = join.inputs().get(feed);
        long held = available.applyAsLong(feed);
        long funded = held / unit;
        if (funded <= 0 || funded >= remaining) return false;
        long goal = finish ? remaining : funded + 1;
        long produced = source.executionOutputs().get(feed);
        if (held > Long.MAX_VALUE - produced || (held + produced) / unit < goal) return false;
        // Moving a partial payment upstream can split the producer's own lot.
        for (var input : source.inputs().entrySet()) {
            if (available.applyAsLong(input.getKey()) / input.getValue() < left) return false;
        }
        // Even after paying the producer, every other input must cover the
        // larger lot. The division above ensures each product fits in a long.
        for (var input : join.inputs().entrySet()) {
            K key = input.getKey();
            if (key.equals(feed)) continue;
            long stock = available.applyAsLong(key) - source.inputs().getOrDefault(key, 0L) * left;
            if (stock / input.getValue() < goal) return false;
        }
        return true;
    }

    // A private leg can wait briefly for a join. For a terminal stage,
    // require a single private feed with the entire balance already en route.
    boolean gather(GraphRecipe<K> recipe, long batch, ToLongFunction<K> forecast) {
        if (!timing.enabled() || active < flowStart || recipe.executionOutputs().size() != 1) return false;
        int index = active - flowStart;
        var stage = stages.get(index);
        var ports = recipe.dispatch();
        boolean terminal = active < ringStart && stage.depth() == 1 && ports.inputs().size() == 1 &&
                (index < materialStart || index >= materialEnd);
        if (!terminal) {
            if (shadow == null || stage.ordinal() < 0) return false;
            var route = shadow.route(stage.ordinal());
            if (route.read() != 1 || !route.feedsJoin() || route.written() != 1) return false;
        }
        K output = ports.outputs().get(0).key();
        if (!graph.singleSource(output) || graph.sharedFeed(output)) return false;
        for (int i = 0; i < ports.inputs().size(); i++) {
            var input = ports.inputs().get(i);
            K key = input.key();
            if (input.fixed() == 0 && graph.singleSource(key) && !graph.sharedFeed(key)
                    && timing.gather(output, key, batch, offered.runs(), input.amount(), forecast, terminal)) return true;
        }
        return false;
    }

    boolean atHead() { return active == head; }

    // A flow leaf admitted the entire prefix [1, requested]. A partial
    // grant is in the same prefix until a callback changes the job version.
    // Periodic and ordered cursors may have to rebind the granted count.
    boolean needsGrantCheck() { return active < flowStart; }

    long limit(long requested, ToLongFunction<K> forecast) {
        if (offered == null || requested <= 0) return 0;
        long runs = Math.min(requested, offered.runs());
        if (active >= materialStart && active < materialEnd)
            return material.limit(offered.recipe(), runs, forecast, stockCeiling);
        if (active >= flowStart) return runs;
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

    void accepted(long runs) { accepted(runs, null); }

    void accepted(long runs, ToLongFunction<K> owned) {
        accepted(runs, owned, key -> false);
    }

    void accepted(long runs, ToLongFunction<K> owned, java.util.function.Predicate<K> inFlight) {
        accepted(runs, owned, inFlight, false);
    }

    void accepted(long runs, ToLongFunction<K> owned, java.util.function.Predicate<K> inFlight, boolean funded) {
        if (offered == null || runs <= 0 || runs > offered.runs()) throw new IllegalArgumentException("Invalid dispatch");
        acceptedNode = active;
        dispatches++;
        if (waiting.hasCapacityWaiters()) for (K key : recipes.get(offered.recipe()).inputs().keySet()) wake(key, true);
        var local = active < flowStart ? ordered.get(active) : null;
        var cold = active < flowStart ? standby.get(active) : null;
        if (cold != null && cold.paid(runs, owned, inFlight)) {
            retireCursor();
        } else if (active >= flowStart) {
            long left = offered.runs() - runs;
            BigInteger count = large.isEmpty() ? null : large.get(active);
            if (count != null) {
                count = count.subtract(BigInteger.valueOf(runs));
                if (count.compareTo(MAX) > 0) large.put(active, count);
                else large.remove(active);
                left = ExactAmounts.capped(count);
            }
            if (left > 0 && rankWakes && active < ringStart && timing.enabled()) {
                int route = active - flowStart;
                if (timing.tracking(route) || sharedFeed(recipes.get(offered.recipe())) != null)
                    timing.served(route, ringStart - flowStart);
            }
            leaves.set(active, new PlanStep.Batch(offered.recipe(), left));
            if (active >= materialStart && active < materialEnd)
                material.accepted(offered.recipe(), runs, left == 0, id -> activate(materialNodes.get(id), owned));
            // Runtime preflight covered one more run of this exact flow
            // recipe. Without fixed debits, paying a smaller grant leaves
            // at least that run. The next dispatch still checks every key.
            if (left > 0) activate(active, owned, funded);
            if (active >= mounted) {
                Integer next = dormantNext.remove(active);
                if (next != null) activate(next, owned);
            }
        } else if (local != null) {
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
        advanceHead();
        clear(true);
    }

    private void advanceHead() {
        while (head < leaves.size() && leaves.get(head).runs() == 0) head++;
        if (!windows.isEmpty() && windows.getFirst().start == head) ready = windows.removeFirst().queue;
    }

    private void update(K key) {
        Row row = rows.get(key);
        if (row != null) row.update(key, active);
    }

    private void clear() { clear(false); }

    private void clear(boolean accepted) {
        retries.clear(active, accepted);
        if (deferredSink >= 0) {
            if (!accepted || !retries.resumeAlarm(deferredSink)) wakeOne(deferredSink);
            deferredSink = -1;
        }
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

    double retryPower(long tick) { return retries.retryPower(tick); }

    void powerAvailable(long tick) { retries.powerAvailable(tick); }

    void waitPower(long tick, double power) {
        retry(tick, 0, false, power);
    }

    void providerBlocked(long tick, long ticket, boolean inline) {
        if (active >= flowStart && active < ringStart) timing.busy(active - flowStart);
        retry(tick, ticket, inline, 0);
    }

    void defer(long tick) {
        // A prefix reservation or a batch decision can postpone an early
        // wake before a probe. Only a refusal is a provider prediction miss.
        retries.clear(active, false);
        retry(tick);
    }

    void retry(long tick) { retry(tick, 0, false, 0); }

    private void retry(long tick, long ticket, boolean inline, double power) {
        if (active < 0 || declineAdvance()) return;
        splitBlockedRing();
        boolean split = ticket != 0 && splitTick == lastPoll && offered.recipe().equals(splitRecipe);
        if (power > 0) retries.waitPower(active, lastPoll, tick, power);
        else retries.schedule(active, lastPoll, tick, ticket, split, inline);
        clear();
    }

    boolean watchingProvider() { return retries.watching(); }

    boolean probingProvider() { return retries.probing(active); }

    void providerQueue(GraphRecipe.Dispatch<K> ports, Object token, boolean busy) {
        if (timing.hasDeliveries() && active >= materialStart && active < materialEnd)
            timing.bound(ports, token, busy);
        // A shared binding alone is not evidence of competition. A thin
        // input stream can keep even a single shared machine mostly idle.
        // Preserve the material bound until a binding actually has to wait.
        if (!busy || !rankWakes || active < flowStart || active >= ringStart) return;
        if (ports.inputs().size() == 1) sharedMachine(ports.inputs().get(0).key());
        for (int i = 0; i < ports.outputs().size(); i++) sharedMachine(ports.outputs().get(i).key());
    }

    private void sharedMachine(K key) {
        if (graph.sharedFeed(key)) waiting.sharedMachine(key);
    }

    void retryPool(long due, Object pool, long requested) {
        retryPool(due, pool, requested, false, 0);
    }

    void retryPool(long due, Object pool, long requested, boolean inline, int quantum) {
        if (active < 0 || declineAdvance()) return;
        splitBlockedRing();
        // At a shared slot favor work that unlocks a long route, adjusted
        // by service time and how much can be paid now. Logarithmic lots
        // keep bulk quantities comparable to a small upstream batch.
        // A measured branch delay describes the physical line even when
        // the provider just split its batch. Only the speculative size
        // estimate needs the original-lot guard.
        long tail = delivery(active);
        long score = tail;
        if (tail == 0 && active >= flowStart && (active < materialStart || active >= materialEnd ||
                material.priorityLot(offered.recipe(), requested, offered.runs()))) {
            var stage = stages.get(active - flowStart);
            // A terminal machine on a single feed can revisit the same
            // provider as its upstream. Dispatching its accumulated stock
            // releases no dependent work. Keep its service score alone.
            boolean terminal = stage.depth() == 1 && shadow != null && stage.ordinal() >= 0 &&
                    shadow.route(stage.ordinal()).read() == 1;
            long weight = terminal ? 1 : (long) stage.depth() * (64 - Long.numberOfLeadingZeros(requested));
            score = JitShadowPlanner.times(weight, priority(active));
        }
        retries.schedulePool(active, lastPoll, due, pool, score, tail > 0, inline, quantum);
        clear();
    }

    boolean watchingPools() { return retries.watchingPools(); }

    void poolReturned(long owner, Object pool) {
        poolReturned(owner, pool, false);
    }

    void poolReturned(long owner, Object pool, boolean tentative) {
        int node = retries.poolReturned(owner, pool, tentative);
        if (node >= 0) wakeOne(node);
    }

    void providerReturned(long ticket) {
        int node = retries.returned(ticket);
        if (node < 0) return;
        // A split releases its own slot after notifying its subscribers.
        // With spare dispatch capacity, restart the source before draining
        // those receipts. Under sustained load preserve chronological order.
        // Only an actual ticket is eligible, never a speculative pool wake.
        if (drained && timing.enabled() && shadow != null && node >= flowStart && node < ringStart) {
            int ordinal = stages.get(node - flowStart).ordinal();
            if (ordinal >= 0 && shadow.route(ordinal).written() > 1) {
                waking.add(node, Long.MAX_VALUE);
                return;
            }
        }
        wakeOne(node);
    }

    GraphJobRuntime.JitRetryMetrics retryMetrics() { return retries.metrics(); }

    void blocked(K missing) { waitFor(missing, false); }
    void capacityBlocked(K full) { waitFor(full, true); }

    boolean waitingForSpace() { return material != null && material.waitingForSpace(); }

    void freeSpace(Set<K> spent, java.util.function.Predicate<K> fits, ToLongFunction<K> owned) {
        for (K key : spent) material.freeSpace(key, fits, id -> activate(materialNodes.get(id), owned));
    }

    void roomReleased(K key, java.util.function.Predicate<K> fits, ToLongFunction<K> owned) {
        if (waiting.hasCapacityWaiters()) wake(key, true);
        if (waitingForSpace()) material.freeSpace(key, fits, id -> activate(materialNodes.get(id), owned));
    }

    private void waitFor(K missing, boolean capacity) {
        if (active < 0) return;
        if (declineAdvance()) return;
        splitBlockedRing();
        subscribe(active, missing, capacity);
        // The binding could not use its machine turn. If the next waiter
        // supplies this same input, let it try without waiting for the timer.
        // It must still pass the ordinary inventory and provider checks.
        if (!capacity && active >= flowStart && active < ringStart) {
            int next = retries.nextOnReleasedPool(active);
            if (next >= flowStart && next < ringStart &&
                    recipes.get(leaves.get(next).recipe()).executionOutputs().containsKey(missing)) {
                int peer = retries.passRelease(active, next);
                if (peer >= 0) wakeOne(peer);
            }
        }
        clear();
    }

    private void subscribe(int index, K missing, boolean capacity) {
        if (waiting.isEmpty()) lastProbe = lastPoll;
        long unit = 0;
        boolean single = false;
        if (rankWakes && index >= flowStart && index < ringStart) {
            timing.unfunded(index - flowStart);
            if (!capacity && graph.sharedFeed(missing)) {
                var inputs = recipes.get(leaves.get(index).recipe()).inputs();
                unit = inputs.getOrDefault(missing, 0L);
                single = inputs.size() == 1;
            }
        }
        var group = waiting.subscribe(missing, capacity, unit);
        long tail = capacity ? 0 : delivery(index);
        if (tail > 0) {
            group.delivery = true;
            group.queue.add(index, tail);
            return;
        }
        long weight = rankWakes ? priority(index) : 0;
        // Other inputs can be the true bottleneck. Pressure on this
        // feed is meaningful only for a single-input consumer.
        if (single && unit > 0) {
            long left = leaves.get(index).runs();
            int ordinal = stages.get(index - flowStart).ordinal();
            long planned = shadow != null && ordinal >= 0 ? shadow.route(ordinal).runs() : left;
            long pressure = group.pressure(left, planned);
            if (group.mixed()) pressure = timing.servicePressure(index - flowStart, pressure);
            weight = JitShadowPlanner.plus(weight, pressure);
        }
        group.queue.add(index, weight);
    }

    void resourceChanged(K key) { wake(key, false); }

    private void wake(K key, boolean capacity) {
        if (waiting.isEmpty() && forks.isEmpty()) return;
        var group = waiting.release(key, capacity);
        if (group == null) return;
        if (group.queue.fanOut()) forks.addLast(group);
        else wakeOne(group.poll(false));
    }

    private void wakeOne(int node) {
        // Recheck the newest projection without walking any fan-out or
        // touching the provider. A subscriber may have slept for many ticks.
        long weight = delivery(node);
        if (weight == 0 && rankWakes && node >= flowStart) {
            var stage = stages.get(node - flowStart);
            weight = shadow == null ? stage.priority() : shadow.priority(stage);
        }
        waking.add(node, weight);
    }

    boolean finished() {
        return head == leaves.size();
    }

    PlanStep snapshot() {
        var result = new ArrayList<PlanStep>();
        if (material != null) result.add(material.snapshot());
        List<List<PlanStep>> powers = new ArrayList<>();
        for (int i = head; i < Math.min(ringStart, materialStart); i++) if (leaves.get(i).runs() > 0) {
            if (large.containsKey(i)) {
                // Over-long stages cannot have an intermediate buffer edge:
                // its gross production would have failed the headroom proof.
                // Factor the shared powers once across all independent stages.
                BigInteger count = large.get(i);
                for (int power = 0; count.signum() > 0; power++) {
                    if (powers.size() == power) powers.add(new ArrayList<>());
                    long runs;
                    if (count.compareTo(MAX) <= 0) {
                        runs = count.longValueExact();
                        count = ZERO;
                    } else {
                        var digits = count.divideAndRemainder(MAX);
                        count = digits[0];
                        runs = digits[1].longValueExact();
                    }
                    if (runs != 0) powers.get(power).add(new PlanStep.Batch(leaves.get(i).recipe(), runs));
                }
                continue;
            }
            Group group = groups.get(i);
            var local = ordered.get(i);
            result.add(local != null ? local.snapshot() : group == null ? leaves.get(i) : group.snapshot());
        }
        PlanStep high = null;
        for (int power = powers.size() - 1; power >= 0; power--) {
            var parts = powers.get(power);
            if (high != null) parts.add(new PlanStep.Repeat(high, Long.MAX_VALUE));
            high = parts.size() == 1 ? parts.get(0) : new PlanStep.Sequence(parts);
        }
        if (high != null) result.add(high);
        // At stage i>0, tokens held or in flight equal remaining[i] -
        // remaining[i-1]. Discharge that debt in order, then serialize the
        // common complete turns without expanding a single iteration.
        pipelines.forEach((base, ring) -> {
            long turns = leaves.get(base).runs();
            for (int i = 1; i < ring.stages().size(); i++) {
                var batch = leaves.get(base + i);
                long extra = batch.runs() - turns;
                if (extra > 0) result.add(new PlanStep.Batch(batch.recipe(), extra));
            }
            if (turns > 0) result.add(new PlanStep.Repeat(ring.word().body(), turns));
        });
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
