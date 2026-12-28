// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToLongFunction;

/**
 * The selected physical bindings of a verified plan, independent of its serial encoding.
 * Each material is one vertex, even when many recipes both produce and use it.
 * Never build the Cartesian product of its producers and consumers.
 */
final class JitExecutionGraph<K> {
    /** Distinct recipe ports. Ordered means every written key is written
     * once before any consumption. In a path every operation also has a
     * single output and only its successor consumes it. See SummaryComputation. */
    record Shape(long ports, long writes, boolean ordered, boolean path) {}

    record Stage(String recipe, int region, int depth, int ordinal, long priority) {}
    record Ring<K>(PlanStep.Repeat word, List<Stage> stages, List<K> inputs) {}
    record Projection<K>(List<Stage> stages, PlanStep residual, Map<String, BigInteger> residualCounts,
                         List<Ring<K>> rings,
                         JitShadowPlanner.Network network) {}

    private final List<Stage> stages;
    // Largest occupancy that still leaves room for every planned output.
    // A negative value means even an empty buffer cannot cover the peak.
    private record Material(int region, boolean unique, boolean shared, long headroom) {}
    private static final Material SINK = new Material(-1, true, false, 0);
    private final Map<K, Material> materials;
    private final boolean forks;
    private final List<Ring<K>> rings;
    final JitShadowPlanner.Network network;
    private final int selected;

    private JitExecutionGraph(List<Stage> stages, Map<K, Port> ports, List<Ring<K>> rings, int selected,
                              JitShadowPlanner.Network network) {
        // Transfer the private builders. Rehashing all keys into compact
        // open-addressed tables can be quadratic for strided material ids.
        this.stages = Collections.unmodifiableList(stages);
        // Keep only queried metadata. Never retain ports, their consumer
        // arrays or the temporary recipe incidence in a published graph.
        materials = new HashMap<>(Math.min(selected, ports.size()));
        boolean shared = false;
        for (var e : ports.entrySet()) {
            Port p = e.getValue();
            if (p.region >= 0) {
                long room = p.produced.bitLength() > 63 ? -1L : Long.MAX_VALUE - p.produced.longValue();
                materials.put(e.getKey(), new Material(p.region, p.sources == 1, p.users > 1, room));
                shared |= p.users > 1;
            } else if (p.sources == 1) materials.put(e.getKey(), SINK);
        }
        forks = shared;
        this.rings = Collections.unmodifiableList(rings);
        this.selected = selected;
        this.network = network;
    }

    /** On a certified chain the first-use order is the unique topological
     * order. No incidence table or channel network is required. */
    private JitExecutionGraph(Map<String, BigInteger> counts, Map<String, GraphRecipe<K>> recipes,
                              PlanningBudget budget) {
        selected = counts.size();
        int n = selected;
        var regions = new Regions(n);
        var ids = new ArrayList<String>(n);
        materials = new HashMap<>((int) Math.min(1L << 30, n * 4L / 3 + 1));
        forks = false;
        rings = List.of();
        network = null;
        boolean repeated = false;
        int i = 0;
        for (String id : counts.keySet()) {
            if (budget != null && (i & 127) == 0) budget.checkpoint();
            if (i > 0) regions.join(i, i - 1);
            ids.add(id);
            if (!repeated && counts.get(id).compareTo(BigInteger.ONE) > 0) repeated = true;
            i++;
        }
        int region = regions.find(0);
        long peak = 0;
        var order = new ArrayList<Stage>(n);
        for (i = n - 1; i >= 0; i--) {
            if (budget != null && (i & 127) == 0) budget.checkpoint();
            String id = ids.get(i);
            var count = counts.get(id);
            peak = Math.max(peak, ExactAmounts.capped(count));
            order.add(new Stage(id, region, n - i, repeated ? order.size() : -1,
                    JitShadowPlanner.plus(n - i - 1L, peak)));
            var output = recipes.get(id).executionOutputs().entrySet().iterator().next();
            var material = SINK;
            if (i + 1 < n) {
                var produced = count;
                if (output.getValue() != 1L) produced = produced.multiply(BigInteger.valueOf(output.getValue()));
                long room = produced.bitLength() > 63 ? -1 : Long.MAX_VALUE - produced.longValue();
                material = new Material(region, true, false, room);
            }
            materials.put(output.getKey(), material);
        }
        Collections.reverse(order);
        stages = Collections.unmodifiableList(order);
    }

    boolean singleSource(K key) {
        var material = materials.get(key);
        return material != null && material.unique;
    }

    boolean sharedFeed(K key) {
        var material = materials.get(key);
        return material != null && material.shared;
    }

    private boolean buffered(K key) {
        var material = materials.get(key);
        return material != null && material.region >= 0;
    }

    boolean hasForks() { return forks; }

    private static final class Port {
        // Chain ports have a single consumer. Allocate a spill array only
        // at a fork, retaining encounter order for stable topological ties.
        int users, first;
        int[] other;

        void addUser(int user) {
            if (users == 0) first = user;
            else {
                if (other == null) other = new int[3];
                else if (other.length == users - 1) other = java.util.Arrays.copyOf(other, users * 2 - 1);
                other[users - 1] = user;
            }
            users++;
        }

        int writer = -1, writers, sources, depth;
        int channel = -1, region = -1;
        long peak;
        boolean conserved = true, reads, feedsJoin;
        BigInteger produced = BigInteger.ZERO;
    }

    /** Reuse one visitor over the immutable, aggregated port maps. */
    private static final class Incidence<K> implements java.util.function.BiConsumer<K, Long> {
        private final Map<K, Port> ports;
        private GraphRecipe<K> recipe;
        private int index, at;
        private Port[] links;
        private BigInteger count;
        private boolean input;
        private final boolean ordered;

        Incidence(Map<K, Port> ports, Shape shape) {
            this.ports = ports;
            ordered = shape != null && shape.ordered;
        }

        int bind(int i, GraphRecipe<K> rule, BigInteger runs, Port[] target) {
            recipe = rule;
            count = runs;
            index = i;
            links = target;
            at = 0;
            input = true;
            recipe.inputs().forEach(this);
            int split = at;
            input = false;
            recipe.executionOutputs().forEach(this);
            return split;
        }

        @Override public void accept(K key, Long amount) {
            // In a first-writer word, a missing input port has no selected
            // producer. Raw stock never contributes an incidence edge.
            Port p = input && ordered ? ports.get(key) : ports.computeIfAbsent(key, ignored -> new Port());
            if (p == null) return;
            links[at++] = p;
            // Even a non-conserved port can have read arcs on other
            // recipes. The per-recipe flag rules out only this binding.
            if (!recipe.hasInputReturns()) p.conserved = false;
            if (input) {
                p.addUser(index);
                if (!recipe.hasInputReturns()) return;
                long read = recipe.reusableInputs().getOrDefault(key, 0L);
                p.reads |= read != 0;
                // Only a pure read or an exact physical return is a conserved tool.
                p.conserved &= read == amount && !recipe.executionOutputs().containsKey(key) ||
                        !recipe.configurationInputs().containsKey(key) && amount.equals(recipe.executionOutputs().get(key));
            } else {
                if (p.conserved) p.conserved = amount.equals(recipe.inputs().get(key));
                p.produced = p.produced.add(amount == 1 ? count : count.multiply(BigInteger.valueOf(amount)));
                p.writers++;
                p.sources++;
                p.writer = index;
            }
        }
    }

    private static final class Regions {
        final int[] roots;
        Regions(int n) {
            roots = new int[n];
            java.util.Arrays.fill(roots, -1);
        }
        int find(int i) {
            int r = i;
            while (roots[r] >= 0) r = roots[r];
            while (i != r) {
                int next = roots[i];
                roots[i] = r;
                i = next;
            }
            return r;
        }
        void join(int a, int b) {
            a = find(a);
            b = find(b);
            if (a == b) return;
            if (roots[a] > roots[b]) { int tmp = a; a = b; b = tmp; }
            roots[a] += roots[b];
            roots[b] = a;
        }
    }

    static <K> JitExecutionGraph<K> compile(GraphPlan<K> plan, PlanningBudget budget) {
        var counts = plan.patternTimesExact();
        long reserved = 0;
        try {
            var shape = plan.executionShape();
            boolean sized = shape != null && shape.ports <= Integer.MAX_VALUE - counts.size();
            boolean pipeline = sized && shape.path && !counts.isEmpty();
            if (budget != null) {
                // The physical fold already counted all distinct recipe ports.
                long bytes = 352L * counts.size();
                // For first-writer order only writes create Port objects.
                // Keep space for input references even for external supplies.
                if (sized && !pipeline) bytes += shape.ordered
                        ? 336L * shape.writes + 64L * (shape.ports - shape.writes) : 336L * shape.ports;
                int reads = counts.size() + (sized ? (int) shape.ports : 0);
                if (!budget.tryCacheScan(reads) || !budget.tryReserve(bytes)) return null;
                reserved = bytes;
            }
            if (pipeline) return new JitExecutionGraph<>(counts, plan.recipes(), budget);
            var ids = new ArrayList<>(counts.keySet());
            var ports = new HashMap<K, Port>(ids.size());
            var binder = new Incidence<K>(ports, shape);
            var regions = new Regions(ids.size());
            // Bind the ordered ports once. Region discovery, Kahn's queue
            // and reverse critical-path propagation use the same incidence.
            var incidence = new Port[ids.size()][];
            var inputCount = new int[ids.size()];
            var repetitions = new long[ids.size()];
            boolean repeated = false;
            Port[] buffer = null;
            for (int i = 0; i < ids.size(); i++) {
                if (sized && budget != null && (i & 63) == 0) budget.checkpoint();
                var recipe = plan.recipes().get(ids.get(i));
                BigInteger count = counts.get(ids.get(i));
                repeated |= count.compareTo(BigInteger.ONE) > 0;
                repetitions[i] = ExactAmounts.capped(count);
                int size = Math.addExact(recipe.inputs().size(), recipe.executionOutputs().size());
                if (budget != null && !sized) {
                    long bytes = 336L * size;
                    if (!budget.tryCacheScan(size) || !budget.tryReserve(bytes)) return null;
                    reserved += bytes;
                }
                if (buffer == null || size > buffer.length) buffer = new Port[size];
                inputCount[i] = binder.bind(i, recipe, count, buffer);
                if (binder.at == buffer.length) {
                    incidence[i] = buffer;
                    buffer = null;
                } else incidence[i] = java.util.Arrays.copyOf(buffer, binder.at);
            }

            // Join all writers, including those encountered before the first reader.
            // One-way shared feeds and sinks need no barrier. A prefix cannot steal
            // the bill of a later consumer because all uses are already funded.
            int[] incoming = new int[ids.size()];
            for (int i = 0; i < ids.size(); i++) {
                if (budget != null && (i & 127) == 0) budget.checkpoint();
                var links = incidence[i];
                for (int j = inputCount[i]; j < links.length; j++) {
                    var p = links[j];
                    if (p.sources > 1 && !p.conserved && p.users != 0) regions.join(i, p.writer);
                }
                for (int j = 0; j < inputCount[i]; j++) {
                    var p = links[j];
                    if (p.conserved) continue;
                    if (p.writers != 0) {
                        incoming[i]++;
                        regions.join(i, p.writer);
                    }
                    // Mixed read/consume arcs can reserve a token for a later use.
                    if (p.reads) incoming[i]++;
                }
            }
            var order = new int[ids.size()];
            int ordered = 0;
            for (int i = 0; i < ids.size(); i++) if (incoming[i] == 0) order[ordered++] = i;
            boolean singlePath = true;
            for (int pos = 0; pos < ordered; pos++) {
                if (pos + 1 < ordered) singlePath = false;
                if (budget != null && (pos & 127) == 0) budget.checkpoint();
                int i = order[pos];
                var links = incidence[i];
                for (int k = inputCount[i]; k < links.length; k++) {
                    var p = links[k];
                    if (p.conserved || --p.writers != 0) continue;
                    for (int j = 0; j < p.users; j++) {
                        int user = j == 0 ? p.first : p.other[j - 1];
                        if (--incoming[user] == 0) order[ordered++] = user;
                    }
                }
            }
            boolean[] coupled = new boolean[ids.size()];
            for (int i = 0; i < ids.size(); i++) if (incoming[i] != 0) coupled[regions.find(i)] = true;
            var stages = new ArrayList<Stage>(ordered);
            // A unique Kahn order has an edge from each vertex to the
            // next one. No competing route, so don't build a shadow network
            // that the longest-path test below would immediately discard.
            boolean hasOrdinals = repeated;
            if (singlePath && ordered == ids.size()) repeated = false;
            var routes = new ArrayList<JitShadowPlanner.Route>(repeated ? ordered : 0);
            int channels = 0, longest = 0, rootDepth = 0;
            long commonRuns = 0;
            boolean uniform = true;
            for (int pos = ordered - 1; pos >= 0; pos--) {
                if (budget != null && (pos & 127) == 0) budget.checkpoint();
                int i = order[pos], region = regions.find(i);
                if (coupled[region]) continue;
                var links = incidence[i];
                int split = inputCount[i];
                int depth = 1, written = 0, read = 0;
                boolean feedsJoin = false;
                long runs = repetitions[i];
                long peak = runs;
                if (commonRuns == 0) commonRuns = runs;
                uniform &= commonRuns == runs;
                int[] outputs = repeated ? new int[links.length - split] : null;
                for (int k = split; k < links.length; k++) {
                    var p = links[k];
                    if (p.conserved || p.users == 0) continue;
                    p.region = region;
                    feedsJoin |= p.feedsJoin;
                    depth = Math.max(depth, p.depth + 1);
                    peak = Math.max(peak, p.peak);
                    if (repeated) outputs[written++] = p.channel;
                    uniform &= p.users == 1 && p.sources == 1;
                }
                int[] inputs = repeated ? new int[split] : null;
                for (int k = 0; k < split; k++) {
                    var p = links[k];
                    if (p.conserved || p.sources == 0) continue;
                    if (repeated) {
                        if (p.channel == -1) p.channel = channels++;
                        inputs[read++] = p.channel;
                    }
                    p.depth = Math.max(p.depth, depth);
                    p.peak = Math.max(p.peak, peak);
                }
                if (read == 0 && rootDepth == 0) rootDepth = depth;
                uniform &= read <= 1 && written <= 1 && (read != 0 || depth == rootDepth);
                // Unit service estimate for the first wave plus the busiest
                // stage's remaining waves. This affects priority only.
                stages.add(new Stage(ids.get(i), region, depth, hasOrdinals ? stages.size() : -1,
                        JitShadowPlanner.plus(depth - 1L, peak)));
                if (repeated) {
                    feedsJoin |= read > 1;
                    if (feedsJoin) for (int k = 0; k < split; k++) links[k].feedsJoin = true;
                    routes.add(new JitShadowPlanner.Route(inputs, read, outputs, written, runs, feedsJoin));
                }
                longest = Math.max(longest, depth);
            }
            Collections.reverse(stages);
            var rings = new ArrayList<Ring<K>>();
            if (stages.size() < ids.size()) {
                var roots = plan.steps() instanceof PlanStep.Sequence seq ? seq.children() : List.of(plan.steps());
                if (budget != null && !budget.tryCacheScan(roots.size())) return null;
                int pos = 0;
                for (var root : roots) {
                    if (budget != null && (pos++ & 127) == 0) budget.checkpoint();
                    if (root instanceof PlanStep.Repeat loop && loop.body() instanceof PlanStep.Sequence body) {
                        if (budget != null && !budget.tryCacheScan(body.children().size())) return null;
                        var ring = ring(plan, ports, loop, body, budget);
                        if (ring != null) rings.add(ring);
                    }
                }
            }
            // A single chain or a single wave supplies no competing future
            // routes on which to use measured service times.
            JitShadowPlanner.Network network = null;
            if (repeated && longest < routes.size() && channels > 0) {
                // Every channel belongs to one union-find component. Link
                // reverse-topological chains once, before publishing the plan.
                int[] heads = new int[ids.size()], next = new int[stages.size()];
                java.util.Arrays.fill(heads, -1);
                int components = 0;
                for (var stage : stages) {
                    if (budget != null && (stage.ordinal & 127) == 0) budget.checkpoint();
                    if (heads[stage.region] < 0) components++;
                    next[stage.ordinal] = heads[stage.region];
                    heads[stage.region] = stage.ordinal;
                }
                int[] starts = new int[components];
                int cursor = 0;
                for (int first : heads) if (first >= 0) starts[cursor++] = first;
                network = new JitShadowPlanner.Network(routes.toArray(JitShadowPlanner.Route[]::new), channels,
                        uniform, starts, next);
            }
            return new JitExecutionGraph<>(stages, ports, rings, ids.size(), network);
        } finally {
            if (reserved != 0) budget.release(reserved);
        }
    }

    /**
     * Safe regions are closed under all non-conserved two-way material dependencies.
     * Their topological residual stays executable even after partial grants. Recheck
     * headroom against live ownership on reload and after replacing a suffix.
     */
    Projection<K> project(PlanStep pending, Map<String, BigInteger> remaining,
                       Map<String, GraphRecipe<K>> recipes, ToLongFunction<K> forecast, boolean fresh) {
        if (stages.isEmpty() && rings.isEmpty()) return new Projection<>(List.of(), pending, remaining, List.of(), null);
        var coupled = new HashSet<Integer>();
        if (fresh) {
            for (var e : materials.entrySet()) {
                var p = e.getValue();
                if (p.region < 0) continue;
                long occupied = forecast.applyAsLong(e.getKey());
                if (occupied < 0 || occupied > p.headroom) coupled.add(p.region);
            }
        } else {
            var outputs = new HashMap<K, BigInteger>();
            for (Stage stage : stages) {
                var count = remaining.get(stage.recipe);
                if (count == null || count.signum() == 0) continue;
                for (var e : recipes.get(stage.recipe).executionOutputs().entrySet())
                    if (buffered(e.getKey()))
                        outputs.merge(e.getKey(), count.multiply(BigInteger.valueOf(e.getValue())), BigInteger::add);
            }
            for (var entry : outputs.entrySet()) {
                if (entry.getValue().compareTo(BigInteger.valueOf(Long.MAX_VALUE - forecast.applyAsLong(entry.getKey()))) > 0)
                    coupled.add(materials.get(entry.getKey()).region);
            }
        }
        if (fresh && coupled.isEmpty() && stages.size() == selected) return new Projection<>(stages, null, Map.of(), List.of(), network);
        var lifted = new HashSet<String>();
        var pipelines = new ArrayList<Ring<K>>();
        for (var ring : rings) {
            if (!funded(ring, remaining, recipes, forecast)) continue;
            pipelines.add(ring);
            if (!fresh) for (var stage : ring.stages) lifted.add(stage.recipe);
        }
        var safe = new ArrayList<Stage>();
        for (Stage stage : stages) if (!coupled.contains(stage.region) &&
                remaining.getOrDefault(stage.recipe, BigInteger.ZERO).signum() > 0) {
            lifted.add(stage.recipe);
            safe.add(stage);
        }
        if (lifted.isEmpty()) return new Projection<>(List.of(), pending, remaining, pipelines, null);
        var projected = fresh && safe.size() == stages.size() ? network : rankRemaining(safe, remaining, recipes);
        if (lifted.containsAll(remaining.keySet()))
            return new Projection<>(safe, null, Map.of(), pipelines, projected);
        // Projection drops whole bindings. Filter the already verified
        // counts in the same first-occurrence order as the pending word.
        var counts = new java.util.LinkedHashMap<String, BigInteger>();
        remaining.forEach((id, n) -> {
            if (!lifted.contains(id)) counts.put(id, n);
        });
        return new Projection<>(safe, without(pending, lifted), counts, pipelines, projected);
    }

    private static final class Rank {
        int depth;
        long peak;
    }

    /** Reuse the published topological order. A restored job has no timing samples,
     * and both its initial queue and its first worker pass must price only unpaid runs. */
    private JitShadowPlanner.Network rankRemaining(List<Stage> live, Map<String, BigInteger> remaining,
                                                   Map<String, GraphRecipe<K>> recipes) {
        if (live.isEmpty()) return null;
        if (network == null) {
            // Single waves, isolated bindings and unbranched chains have no worker index.
            var downstream = new HashMap<K, Rank>();
            for (int i = live.size() - 1; i >= 0; i--) {
                var stage = live.get(i);
                var recipe = recipes.get(stage.recipe);
                int depth = 1;
                long peak = ExactAmounts.capped(remaining.get(stage.recipe));
                for (K key : recipe.executionOutputs().keySet()) {
                    var next = downstream.get(key);
                    if (next == null) continue;
                    depth = Math.max(depth, next.depth + 1);
                    peak = Math.max(peak, next.peak);
                }
                live.set(i, new Stage(stage.recipe, stage.region, depth, -1, JitShadowPlanner.plus(depth - 1L, peak)));
                for (K key : recipe.inputs().keySet()) if (buffered(key)) {
                    var rank = downstream.computeIfAbsent(key, ignored -> new Rank());
                    rank.depth = Math.max(rank.depth, depth);
                    rank.peak = Math.max(rank.peak, peak);
                }
            }
            return null;
        }

        // A producer may remain after its consumer has finished from initial stock,
        // or a consumer may still be spending the last producer's return. Drop both
        // dangling ends so no obsolete channel participates in a maximum or a join.
        int[] channel = new int[network.channels()];
        for (var stage : live) {
            var route = network.routes()[stage.ordinal];
            for (int i = 0; i < route.read(); i++) channel[route.inputs()[i]] |= 1;
            for (int i = 0; i < route.written(); i++) channel[route.outputs()[i]] |= 2;
        }
        int channels = 0;
        for (int i = 0; i < channel.length; i++) channel[i] = channel[i] == 3 ? channels++ : -1;
        int[] depths = new int[channels];
        long[] peaks = new long[channels];
        boolean[] joins = new boolean[channels];
        var routes = new JitShadowPlanner.Route[live.size()];
        int[] ordinal = new int[network.routes().length];
        java.util.Arrays.fill(ordinal, -1);
        boolean uniform = true, repeated = false;
        long common = 0, reads = 0, writes = 0;
        int longest = 0, rootDepth = 0;
        for (int i = live.size() - 1; i >= 0; i--) {
            var stage = live.get(i);
            var route = network.routes()[stage.ordinal];
            int index = routes.length - i - 1;
            ordinal[stage.ordinal] = index;
            var inputs = channels(route.inputs(), route.read(), channel);
            var outputs = channels(route.outputs(), route.written(), channel);
            long runs = ExactAmounts.capped(remaining.get(stage.recipe)), peak = runs;
            int depth = 1;
            boolean join = inputs.length > 1;
            for (int key : outputs) {
                depth = Math.max(depth, depths[key] + 1);
                peak = Math.max(peak, peaks[key]);
                join |= joins[key];
            }
            for (int key : inputs) {
                depths[key] = Math.max(depths[key], depth);
                peaks[key] = Math.max(peaks[key], peak);
                joins[key] |= join;
            }
            if (inputs.length == 0 && rootDepth == 0) rootDepth = depth;
            if (common == 0) common = runs;
            reads += inputs.length;
            writes += outputs.length;
            uniform &= common == runs && inputs.length <= 1 && outputs.length <= 1 &&
                    (inputs.length != 0 || rootDepth == depth);
            repeated |= runs > 1;
            longest = Math.max(longest, depth);
            live.set(i, new Stage(stage.recipe, stage.region, depth, index, JitShadowPlanner.plus(depth - 1L, peak)));
            routes[index] = inputs == route.inputs() && outputs == route.outputs() && runs == route.runs() &&
                    join == route.feedsJoin() ? route :
                    new JitShadowPlanner.Route(inputs, inputs.length, outputs, outputs.length, runs, join);
        }
        if (!repeated || channels == 0 || longest == routes.length) return null;
        // Each retained channel has at least one reader and writer. Any excess
        // indicates a fork or merge, even when every route has just one port.
        uniform &= reads == channels && writes == channels;
        if (live.size() == stages.size())
            return new JitShadowPlanner.Network(routes, channels, uniform, network.starts(), network.next());

        // Compact the original disjoint component chains in their original order.
        int[] starts = new int[network.starts().length], next = new int[routes.length];
        int n = 0;
        for (int head : network.starts()) {
            int previous = -1;
            for (int i = head; i >= 0; i = network.next()[i]) {
                if (ordinal[i] < 0) continue;
                if (previous < 0) starts[n++] = ordinal[i];
                else next[previous] = ordinal[i];
                previous = ordinal[i];
            }
            if (previous >= 0) next[previous] = -1;
        }
        return new JitShadowPlanner.Network(routes, channels, uniform, java.util.Arrays.copyOf(starts, n), next);
    }

    private static int[] channels(int[] keys, int count, int[] mapping) {
        int kept = 0;
        boolean unchanged = count == keys.length;
        for (int i = 0; i < count; i++) {
            int mapped = mapping[keys[i]];
            unchanged &= mapped == keys[i];
            if (mapped >= 0) kept++;
        }
        if (unchanged) return keys;
        int[] result = new int[kept];
        int index = 0;
        for (int i = 0; i < count; i++) {
            int mapped = mapping[keys[i]];
            if (mapped >= 0) result[index++] = mapped;
        }
        return result;
    }

    // A closed marked graph has a private token between adjacent stages.
    // Other ports must be globally one-way or conserved. No competing use,
    // configuration charge on a feedback arc, or hidden source is admissible.
    private static <K> Ring<K> ring(GraphPlan<K> plan, Map<K, Port> ports, PlanStep.Repeat word,
                                    PlanStep.Sequence body, PlanningBudget budget) {
        int n = body.children().size();
        if (n < 2 || word.times() <= 1 || n > plan.patternTimesExact().size()) return null;
        var stages = new ArrayList<Stage>();
        var inputs = new ArrayList<K>();
        var seen = new HashSet<String>();
        for (int i = 0; i < n; i++) {
            if (budget != null && (i & 127) == 0) budget.checkpoint();
            if (!(body.children().get(i) instanceof PlanStep.Batch b) || b.runs() != 1 ||
                    !BigInteger.valueOf(word.times()).equals(plan.patternTimesExact().get(b.recipe())) ||
                    !seen.add(b.recipe())) return null;
            var r = plan.recipes().get(b.recipe());
            K token = null;
            for (K key : r.inputs().keySet()) {
                var p = ports.get(key);
                if (p.conserved) continue;
                if (p.reads) return null;
                if (p.writer < 0) continue;
                if (token != null || p.users != 1 || p.sources != 1 ||
                        r.configurationInputs().containsKey(key)) return null;
                token = key;
            }
            if (token == null) return null;
            inputs.add(token);
            stages.add(new Stage(b.recipe(), -1, n - i, -1, n - i));
        }
        for (int i = 0; i < n; i++) {
            var r = plan.recipes().get(stages.get(i).recipe);
            int next = (i + 1) % n;
            K key = inputs.get(next);
            if (!plan.recipes().get(stages.get(next).recipe).inputs().get(key).equals(r.executionOutputs().get(key)))
                return null;
            for (K output : r.executionOutputs().keySet()) {
                var p = ports.get(output);
                if (!p.conserved && p.users != 0 && !output.equals(key)) return null;
            }
        }
        return new Ring<>(word, List.copyOf(stages), List.copyOf(inputs));
    }

    private static <K> boolean funded(Ring<K> ring, Map<String, BigInteger> remaining,
                                      Map<String, GraphRecipe<K>> recipes, ToLongFunction<K> forecast) {
        // Each directed arc carries the same number of token units with
        // possibly different physical amounts. Bound the worst concentration.
        long previous = 0, tokens = 0, capacity = Long.MAX_VALUE;
        long first = remaining.getOrDefault(ring.stages.get(0).recipe, BigInteger.ZERO).longValueExact();
        for (int i = 0; i < ring.stages.size(); i++) {
            var id = ring.stages.get(i).recipe;
            var key = ring.inputs.get(i);
            long unit = recipes.get(id).inputs().get(key);
            long stock = forecast.applyAsLong(key);
            long count = remaining.getOrDefault(id, BigInteger.ZERO).longValueExact();
            if (i > 0 && (count < previous || stock / unit != count - previous)) return false;
            previous = count;
            capacity = Math.min(capacity, (Long.MAX_VALUE - stock % unit) / unit);
            if (stock / unit > capacity - tokens) return false;
            tokens += stock / unit;
        }
        return previous > 0 && (first == 0 || tokens > 0);
    }

    // Copy each structural node at most once. Preserve shared subprograms and
    // repeat counts even for a mixture of opaque feedback and independent DAGs.
    private static PlanStep without(PlanStep root, Set<String> removed) {
        var done = new IdentityHashMap<PlanStep, PlanStep>();
        var stack = new ArrayDeque<PlanStep>();
        stack.push(root);
        while (!stack.isEmpty()) {
            var step = stack.peek();
            if (done.containsKey(step)) { stack.pop(); continue; }
            if (step instanceof PlanStep.Batch b) {
                done.put(step, removed.contains(b.recipe()) ? null : b);
            } else if (step instanceof PlanStep.Repeat r) {
                if (!done.containsKey(r.body())) { stack.push(r.body()); continue; }
                var next = done.get(r.body());
                done.put(step, next == null ? null : next == r.body() ? r : new PlanStep.Repeat(next, r.times()));
            } else {
                var children = ((PlanStep.Sequence) step).children();
                for (var child : children) if (!done.containsKey(child)) stack.push(child);
                if (stack.peek() != step) continue;
                var parts = new ArrayList<PlanStep>();
                boolean changed = false;
                for (var child : children) {
                    var next = done.get(child);
                    if (next != null) parts.add(next);
                    changed |= next != child;
                }
                done.put(step, !changed ? step : parts.isEmpty() ? null :
                        parts.size() == 1 ? parts.get(0) : new PlanStep.Sequence(parts));
            }
            stack.pop();
        }
        return done.get(root);
    }
}
