// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Resumable selected-graph construction and iterative SCC analysis. */
public final class GraphCompilation<K> implements PlanningScheduler.Work<GraphCompiler.Compiled<K>>, AutoCloseable {

    private static final int EDGE_BLOCK = 64;
    private static final long EDGE_BYTES = 24L;
    private static final int[][] NO_EXTRA_LANES = new int[0][];

    private final GraphCompiler<K> compiler;
    private final Map<K, Integer> choices;
    private final Set<String> excluded;
    private Set<String> active;

    /**
     * Optional re-batching uses only bindings from a verified plan. The
     * projection can be narrower than the source branch and must never
     * populate the branch cache or contribute a negative conclusion.
     */
    static <K> GraphCompilation<K> forWitness(GraphCompiler<K> compiler, K target, Set<String> active,
                                               PlanningBudget budget) {
        var view = compiler.begin(target, Map.of(), Set.of(), budget);
        view.active = active;
        return view;
    }
    private final java.util.function.Predicate<K> stockLeaf;
    private final PlanningBudget budget;
    private final Map<K, GraphRecipe<K>> selected = new LinkedHashMap<>();
    private final Map<String, GraphRecipe<K>> recipes = new LinkedHashMap<>();
    private final Set<K> seen = new HashSet<>();
    private final Deque<K> pending = new ArrayDeque<>();
    private final Map<String, Integer> ids = new HashMap<>();
    private final Map<K, List<Integer>> outputIds = new HashMap<>();
    private final Map<Integer, List<Integer>> resourceHubs = new HashMap<>();
    private final List<GraphRecipe<K>> nodes = new ArrayList<>();
    private final List<Ints> out = new ArrayList<>(), in = new ArrayList<>();
    private final List<GraphCompiler.Region<K>> regions = new ArrayList<>();
    private final Ints finish = new Ints();
    private Iterator<GraphRecipe<K>> candidates;
    private K currentKey;
    private int candidateIndex;
    private Iterator<GraphRecipe<K>> registering;
    private Iterator<Map.Entry<K, List<Integer>>> sharedOutputs;
    private Iterator<K> edgeInputs;
    private Iterator<Integer> edgeProducers;
    private int phase, cursor, depth, root, finishRoot;
    private int[] stack, nextEdge;
    private byte[] visited;
    private int[][] forward, reverse;
    private List<GraphRecipe<K>> members;
    private int componentSize;
    private CompletableFuture<?> parallelEdges;
    private PlanningScheduler.Slice edgeOwner;
    private int mergeEnd, mergeEdge;
    private int[][] extraLanes;
    private long edgeBound, laneBytes;
    private GraphCompiler.Compiled<K> result;
    private GraphTopology<K> topology;
    private List<GraphCompiler.Region<K>> sharedRegions;
    private boolean reboundTopology;
    private GraphTopology.Rebinding<K> rebinding;
    private long rebindingMemory;
    private GraphCatalogIndex<K> catalogIndex;
    private GraphCatalogIndex.Builder<K> indexing;
    private int packedInput, packedEdge;
    private long selectedIncidences, selectedOutputs;
    private long indexedMemory;
    private long memory;
    private volatile boolean closed;
    private final List<GraphCatalogIndex.Ports> ports = new ArrayList<>();
    private Ints[] packedOutputs;
    private int[] firstProducers;
    private int[][] packedTargets;
    private final Map<Integer, int[]> packedHubs = new HashMap<>();
    private int[] packedEdges;
    private static final int[] EMPTY = new int[0];

    GraphCompilation(GraphCompiler<K> compiler, K target, Set<K> additional, Map<K, Integer> choices,
                     Set<String> excluded, PlanningBudget budget) {
        this(compiler, target, additional, choices, excluded, key -> false, budget);
    }

    GraphCompilation(GraphCompiler<K> compiler, K target, Set<K> additional, Map<K, Integer> choices,
                     Set<String> excluded, Set<K> stockLeaves, PlanningBudget budget) {
        this(compiler, target, additional, choices, excluded, Set.copyOf(stockLeaves)::contains, budget);
    }

    /** The owner must freeze the leaf predicate until discovery finishes. */
    GraphCompilation(GraphCompiler<K> compiler, K target, Set<K> additional, Map<K, Integer> choices,
                     Set<String> excluded, java.util.function.Predicate<K> stockLeaf, PlanningBudget budget) {
        this.compiler = compiler;
        this.choices = Map.copyOf(choices);
        this.excluded = Set.copyOf(excluded);
        this.stockLeaf = stockLeaf;
        this.budget = budget;
        catalogIndex = compiler.catalogIndex();
        enqueue(target);
        for (K key : additional) enqueue(key);
    }

    PlanningBudget ownerBudget() { return budget; }

    @Override
    public boolean advance(PlanningScheduler.Slice slice) {
        while (slice.nextUncharged()) {
            if (step(slice)) return true;
            if (parallelEdges != null) return false;
        }
        return false;
    }

    /** One operation inside the coordinator's already admitted slice. */
    boolean step(PlanningScheduler.Slice slice) {
        try (var costs = budget.trace(PlanningCostTrace.Stage.PREPARE)) {
            return stepMeasured(slice);
        }
    }

    private boolean stepMeasured(PlanningScheduler.Slice slice) {
        if (!closed && parallelEdges == null && slice != null && phase == 2 && nodes.size() >= 512 &&
                slice.parallelism() > 1 && cursor < nodes.size() && cursor >= mergeEnd && edgeInputs == null &&
                edgeProducers == null && packedEdges == null && packedInput == 0) {
            forkEdges(slice);
            return false;
        }
        return step();
    }

    // close() must see the whole wave, including its scratch allowance and
    // drain barrier, before it can retire any worker-owned storage.
    private synchronized void forkEdges(PlanningScheduler.Slice slice) {
        if (closed) throw new IllegalStateException("Graph compilation retired");
        if (extraLanes == null) prepareLanes(slice.parallelism());
        List<Supplier<Boolean>> partitions = new ArrayList<>();
        int next = cursor;
        int width = Math.min(slice.parallelism(), extraLanes.length + 2);
        for (int i = 0; i < width && next < nodes.size(); i++) {
            int start = next, end = start + Math.min(nodes.size() - start, EDGE_BLOCK);
            int[] links = i == 0 ? stack : i == 1 ? nextEdge : extraLanes[i - 2];
            partitions.add(() -> collectEdges(start, end, links));
            next = end;
        }
        edgeOwner = slice;
        parallelEdges = slice.fork(partitions);
        mergeEnd = next;
    }

    @Override
    public CompletableFuture<?> waitingFor() {
        var join = parallelEdges;
        return join == null ? null : join.thenApply(ignored -> null);
    }

    @Override
    public GraphCompiler.Compiled<K> result() {
        if (result == null) throw new IllegalStateException("Graph is still being built");
        return result;
    }

    /** One bounded traversal operation, also used by the synchronous test/reference path. */
    public boolean step() {
        if (result != null) {
            budget.checkCancellation();
            return true;
        }
        if (closed) throw new IllegalStateException("Graph compilation retired");
        try {
            return traverse();
        } catch (RuntimeException | Error failure) {
            // Discovery may already have popped a key or selected a recipe.
            // A fresh traversal is required after an interrupted operation.
            close();
            throw failure;
        }
    }

    private boolean traverse() {
        // Workers own disjoint forward rows until this join. A different worker,
        // a narrower slice and a synchronous caller all owe the same barrier.
        if (parallelEdges != null) {
            if (!parallelEdges.isDone()) {
                budget.checkpoint();
                return false;
            }
            synchronized (this) {
                parallelEdges.join();
                parallelEdges = null;
                edgeOwner = null;
            }
        }
        // A reusable index is optional and may be declined. Finish
        // all mandatory graph work before allocating its scratch.
        if (indexing != null) {
            if (!indexing.prepare(compiler)) return false;
            indexing = null;
        }
        budget.compilationCheck();
        switch (phase) {
            case 0 -> discover();
            case 1 -> register();
            case 2 -> edges();
            case 3 -> freezeEdges();
            case 4 -> finishOrder();
            case 5 -> components();
            case 6 -> {
                var partition = sharedRegions == null ? List.copyOf(regions) : sharedRegions;
                result = new GraphCompiler.Compiled<>(Collections.unmodifiableMap(recipes),
                        Collections.unmodifiableMap(selected), partition);
                if (sharedRegions == null || reboundTopology) compiler.rememberTopology(topology, partition);
                phase = 7;
                close();
            }
            case 8 -> registerHubs();
            case 10 -> rebindTopology();
            default -> {
                return true;
            }
        }
        return result != null;
    }

    private void discover() {
        budget.phase(PlanningBudget.Phase.BUILD);
        if (candidates != null) {
            if (!candidates.hasNext()) {
                candidates = null;
                return;
            }
            GraphRecipe<K> recipe = candidates.next();
            if (active != null && !active.contains(recipe.id())) return;
            if (excluded.contains(recipe.id()) || candidateIndex-- > 0) return;
            selected.put(currentKey, recipe);
            if (recipes.putIfAbsent(recipe.id(), recipe) == null) {
                reserve(384);
                for (K key : recipe.inputs().keySet()) enqueue(key);
                if (catalogIndex != null) {
                    var packed = catalogIndex.ports(recipe);
                    if (packed == null) catalogIndex = null;
                    else {
                        selectedIncidences += packed.inputs().length + packed.physicalOutputs().length;
                        selectedOutputs += packed.physicalOutputs().length;
                    }
                }
            }
            candidates = null;
            return;
        }
        if (pending.isEmpty()) {
            // Equal selected recipe order has exactly the same edges and SCC
            // traversal. Material/source choices remain private to this graph;
            // stock boundaries can only reuse the immutable partition.
            if (recipes.size() >= 2 && recipes.size() <= 16384) {
                long bytes = 128L + 16L * recipes.size();
                if (budget.tryReserve(bytes)) {
                    memory += bytes;
                    topology = new GraphTopology<>(recipes, budget);
                    sharedRegions = compiler.topology(topology);
                    if (sharedRegions != null) {
                        budget.phase(PlanningBudget.Phase.ANALYSE);
                        budget.note("graph_topology", "reused; recipes=" + recipes.size() + "; regions=" + sharedRegions.size());
                        phase = 6;
                        return;
                    }
                    if (beginRebinding()) return;
                }
            }
            prepareRegistration();
            return;
        }
        currentKey = pending.removeFirst();
        reserve(64);
            if (stockLeaf.test(currentKey)) return;
        var sources = compiler.producers(currentKey);
        candidateIndex = choices.getOrDefault(currentKey, 0);
        if (excluded.isEmpty()) {
            // The normal branch changes one source ordinal. Indexed lookup
            // avoids rescanning all earlier alternatives on every compilation.
            candidates = sources.listIterator(Math.min(sources.size(), Math.max(0, candidateIndex)));
            candidateIndex = 0;
        } else candidates = sources.iterator();
    }

    private void enqueue(K key) {
        if (seen.add(key)) {
            pending.addLast(key);
        }
    }

    private boolean beginRebinding() {
        var donor = compiler.topologyDonor(topology);
        if (donor == null) return false;
        long bytes = 256L + 128L * recipes.size();
        if (bytes > budget.availableBytes() / 8 || !budget.tryReserve(bytes)) return false;
        memory += bytes;
        rebindingMemory = bytes;
        rebinding = topology.rebind(donor.topology(), donor.regions(), budget);
        phase = 10;
        return true;
    }

    private void rebindTopology() {
        if (!rebinding.step()) return;
        sharedRegions = rebinding.result();
        rebinding = null;
        reboundTopology = sharedRegions != null;
        compiler.topologyRebound(reboundTopology);
        if (reboundTopology) {
            budget.phase(PlanningBudget.Phase.ANALYSE);
            budget.note("graph_topology", "rebound_ports; recipes=" + recipes.size() + "; regions=" + sharedRegions.size());
            phase = 6;
        } else {
            budget.release(rebindingMemory);
            memory -= rebindingMemory;
            prepareRegistration();
        }
        rebindingMemory = 0;
    }

    private void prepareRegistration() {
        if (catalogIndex != null) {
            // A tiny closure should not scan a whole network's resource mask.
            if (catalogIndex.resourceCount() <= Math.max(256, 4 * selectedIncidences)) {
                // Most materials have one selected producer. Store it inline;
                // allocate a growable list only when a second producer appears.
                long bytes = 1024L + 72L * catalogIndex.resourceCount() + 16L * selectedOutputs;
                if (bytes <= budget.availableBytes() / 8 && budget.tryReserve(bytes)) {
                    indexedMemory = bytes;
                    packedOutputs = new Ints[catalogIndex.resourceCount()];
                    firstProducers = new int[catalogIndex.resourceCount()];
                    packedTargets = new int[catalogIndex.resourceCount()][];
                    budget.note("graph_catalog", "packed_selected_mask; recipes=" + recipes.size() + "; resources=" + catalogIndex.resourceCount());
                }
            }
        }
        registering = recipes.values().iterator();
        phase = 1;
    }

    private void register() {
        if (registering.hasNext()) {
            GraphRecipe<K> recipe = registering.next();
            edgeBound += recipe.inputs().size();
            ids.put(recipe.id(), nodes.size());
            nodes.add(recipe);
            out.add(new Ints());
            in.add(new Ints());
            if (packedTargets != null) {
                var packed = catalogIndex.ports(recipe);
                ports.add(packed);
                var physicalKeys = recipe.executionOutputs().keySet().iterator();
                for (int key : packed.physicalOutputs()) {
                    budget.compilationCheck();
                    if (firstProducers[key] == 0) firstProducers[key] = nodes.size();
                    else {
                        if (packedOutputs[key] == null) {
                            packedOutputs[key] = new Ints();
                            packedOutputs[key].add(firstProducers[key] - 1);
                        }
                        packedOutputs[key].add(nodes.size() - 1);
                    }
                    // Keep the cold traversal's material order without its
                    // boxed producer lists. Hub order can affect later plan
                    // heuristics even when the SCC partition is unchanged.
                    // Use the cold path's insertion operation as well: HashMap
                    // computeIfAbsent and putIfAbsent order colliding keys
                    // differently, which otherwise changes hub/SCC priority.
                    // Retain the original key object too: a canonical catalog
                    // key may have different identity tie-breaks in tree bins.
                    outputIds.computeIfAbsent(physicalKeys.next(), ignored -> List.of());
                }
                return;
            }
            for (K key : recipe.executionOutputs().keySet()) {
                budget.compilationCheck();
                reserve(48);
                outputIds.computeIfAbsent(key, ignored -> new ArrayList<>()).add(nodes.size() - 1);
            }
        } else {
            sharedOutputs = outputIds.entrySet().iterator();
            phase = 8;
        }
    }

    private void registerHubs() {
        if (packedTargets != null && sharedOutputs.hasNext()) {
            int resource = catalogIndex.resourceId(sharedOutputs.next().getKey());
            int[] targets = packedOutputs[resource] == null ? new int[] { firstProducers[resource] - 1 } : packedOutputs[resource].array();
            packedOutputs[resource] = null;
            if (targets.length > 1) {
                reserve(160);
                edgeBound += targets.length;
                int id = nodes.size();
                packedHubs.put(id, targets);
                nodes.add(null);
                ports.add(null);
                out.add(new Ints());
                in.add(new Ints());
                targets = new int[] { id };
            }
            packedTargets[resource] = targets;
            return;
        }
        if (sharedOutputs.hasNext()) {
            var output = sharedOutputs.next();
            if (output.getValue().size() > 1) {
                // Factor consumer -> producer cross products through one
                // material node instead of allocating a quadratic set of edges.
                reserve(160);
                edgeBound += output.getValue().size();
                int id = nodes.size();
                resourceHubs.put(id, output.getValue());
                output.setValue(List.of(id));
                nodes.add(null);
                out.add(new Ints());
                in.add(new Ints());
            }
        } else {
            stack = new int[nodes.size()];
            nextEdge = new int[nodes.size()];
            visited = new byte[nodes.size()];
            forward = new int[nodes.size()][];
            reverse = new int[nodes.size()][];
            phase = 2;
        }
    }

    private void edges() {
        if (cursor < mergeEnd) {
            // Reverse adjacency follows original consumer order even when
            // suppliers complete out of order. Forward rows are already frozen.
            int[] edges = forward[cursor];
            if (mergeEdge < edges.length) in.get(edges[mergeEdge++]).add(cursor);
            else {
                cursor++;
                mergeEdge = 0;
            }
            return;
        }
        if (extraLanes != null) releaseLanes();
        if (cursor >= nodes.size()) {
            cursor = 0;
            phase = 3;
            return;
        }
        if (packedTargets != null) {
            packedEdges();
            return;
        }
        if (nodes.get(cursor) == null && edgeProducers == null)
            edgeProducers = resourceHubs.get(cursor).iterator();
        if (edgeProducers != null) {
            if (edgeProducers.hasNext()) {
                int to = edgeProducers.next();
                addEdge(cursor, to);
                return;
            }
            edgeProducers = null;
            if (nodes.get(cursor) == null) {
                cursor++;
                return;
            }
        }
        if (edgeInputs == null) edgeInputs = nodes.get(cursor).inputs().keySet().iterator();
        if (!edgeInputs.hasNext()) {
            edgeInputs = null;
            cursor++;
            return;
        }
        // Selection chooses which recipes to include, not which of their
        // physical outputs exist. Shared catalyst returns from another selected
        // recipe must join the same SCC as every consumer of that catalyst.
        edgeProducers = outputIds.getOrDefault(edgeInputs.next(), List.of()).iterator();
    }

    private void packedEdges() {
        if (packedEdges != null) {
            if (packedEdge < packedEdges.length) {
                int to = packedEdges[packedEdge++];
                addEdge(cursor, to);
                return;
            }
            packedEdges = null;
            if (nodes.get(cursor) == null) {
                cursor++;
                return;
            }
        }
        if (nodes.get(cursor) == null) packedEdges = packedHubs.get(cursor);
        else {
            int[] inputs = ports.get(cursor).inputs();
            if (packedInput == inputs.length) {
                packedInput = 0;
                cursor++;
                return;
            }
            packedEdges = packedTargets(inputs[packedInput++]);
        }
        packedEdge = 0;
    }

    private void prepareLanes(int width) {
        // Before DFS the stack and cursor arrays are available as two
        // scratch lanes. Extra lanes are optional: leave room for every edge
        // even if no two inputs share a producer.
        extraLanes = NO_EXTRA_LANES;
        int extra = Math.min(width, 1 + (nodes.size() - cursor - 1) / EDGE_BLOCK) - 2;
        if (extra <= 0) return;
        long bytes = 24L + (24L + 4L * nodes.size()) * extra;
        if (edgeBound <= (budget.availableBytes() - bytes) / EDGE_BYTES && budget.tryReserveSpare(bytes)) {
            laneBytes = bytes;
            extraLanes = new int[extra][nodes.size()];
        }
    }

    private boolean collectEdges(int start, int end, int[] links) {
        var row = new EdgeRow(links);
        for (int index = start; index < end; index++) {
            if (closed) return false;
            if (nodes.get(index) == null) {
                if (packedTargets != null) {
                    for (int producer : packedHubs.get(index)) {
                        if (closed) return false;
                        row.add(producer);
                    }
                } else {
                    for (int producer : resourceHubs.get(index)) {
                        if (closed) return false;
                        row.add(producer);
                    }
                }
            } else if (packedTargets != null) {
                int[] inputs = ports.get(index).inputs();
                for (int i = 0; i < inputs.length; i++) {
                    if (!scanInput(i, inputs.length)) return false;
                    int[] targets = packedTargets[inputs[i]];
                    if (targets != null) row.add(targets[0]);
                }
            } else {
                var inputs = nodes.get(index).inputs().keySet();
                int i = 0;
                for (K input : inputs) {
                    if (!scanInput(i++, inputs.size())) return false;
                    var targets = outputIds.get(input);
                    // registerHubs redirects every shared output to one node.
                    if (targets != null) row.add(targets.get(0));
                }
            }
            if (row.size != 0 && !reserveEdges(row.size)) return false;
            forward[index] = row.finish();
        }
        return true;
    }

    private boolean scanInput(int offset, int length) {
        if (closed) return false;
        if (offset % EDGE_BLOCK == 0) budget.compilationCharge(Math.min(length - offset, EDGE_BLOCK));
        return true;
    }

    // Negative links distinguish this row from old positive serial stamps in
    // nextEdge when a synchronous continuation returns to the pool. Unwinding
    // the list in reverse preserves first occurrences and clears just the
    // touched entries, without a second traversal of the recipe or a growable
    // array of duplicate edges.
    private final class EdgeRow {
        final int[] links;
        int size, head;

        EdgeRow(int[] links) { this.links = links; }

        void add(int to) {
            budget.compilationCheck();
            if (links[to] < 0) return;
            links[to] = ~head;
            head = to;
            size++;
        }

        int[] finish() {
            if (size == 0) return EMPTY;
            int[] row = new int[size];
            while (size > 0) {
                if (size % EDGE_BLOCK == 0) {
                    if (closed) return EMPTY;
                    budget.checkpoint();
                }
                row[--size] = head;
                int previous = ~links[head];
                links[head] = 0;
                head = previous;
            }
            return row;
        }
    }

    private int[] packedTargets(int input) {
        int[] producers = packedTargets[input];
        return producers == null ? EMPTY : producers;
    }

    private void addEdge(int from, int to) {
        // Serial assembly uses nextEdge as a per-destination stamp. Keep
        // the first occurrence in each direction, preserving DFS order.
        if (nextEdge[to] == from + 1) return;
        reserve(EDGE_BYTES);
        nextEdge[to] = from + 1;
        out.get(from).add(to);
        in.get(to).add(from);
    }

    private void freezeEdges() {
        if (cursor == nodes.size()) {
            cursor = 0;
            phase = 4;
            budget.phase(PlanningBudget.Phase.ANALYSE);
            return;
        }
        if (forward[cursor] == null) forward[cursor] = out.get(cursor).array();
        reverse[cursor] = in.get(cursor).array();
        nextEdge[cursor] = 0;
        out.set(cursor, null);
        in.set(cursor, null);
        cursor++;
    }

    private void finishOrder() {
        if (depth == 0) {
            if (root == nodes.size()) {
                finishRoot = finish.size - 1;
                phase = 5;
                return;
            }
            int id = root++;
            if (visited[id] != 0) return;
            visited[id] = 1;
            stack[depth++] = id;
            return;
        }
        int id = stack[depth - 1];
        if (nextEdge[id] == forward[id].length) {
            finish.add(id);
            depth--;
            return;
        }
        int child = forward[id][nextEdge[id]++];
        if (visited[child] == 0) {
            visited[child] = 1;
            stack[depth++] = child;
        }
    }

    private void components() {
        if (depth == 0) {
            if (members != null) {
                if (members.isEmpty()) {
                    members = null;
                    return;
                }
                int member = ids.get(members.get(0).id());
                boolean self = false;
                for (int to : forward[member]) if (member == to) {
                    self = true;
                    break;
                }
                regions.add(new GraphCompiler.Region<>(List.copyOf(members), componentSize > 1 || self));
                members = null;
                return;
            }
            if (finishRoot < 0) {
                if (catalogIndex == null && compiler.reuseCatalogIndex())
                    indexing = new GraphCatalogIndex.Builder<>(compiler.catalog(), budget);
                phase = 6;
                return;
            }
            int id = finish.data[finishRoot--];
            if (visited[id] == 2) return;
            members = new ArrayList<>();
            componentSize = 0;
            visitReverse(id);
            return;
        }
        int id = stack[depth - 1];
        if (nextEdge[id] == reverse[id].length) {
            depth--;
            return;
        }
        int child = reverse[id][nextEdge[id]++];
        if (visited[child] != 2) visitReverse(child);
    }

    private void visitReverse(int id) {
        visited[id] = 2;
        nextEdge[id] = 0;
        stack[depth++] = id;
        componentSize++;
        if (nodes.get(id) != null) members.add(nodes.get(id));
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        if (parallelEdges != null) edgeOwner.releaseAfter(parallelEdges, this::release);
        else release();
    }

    private synchronized void release() {
        edgeOwner = null;
        if (indexing != null) indexing.close();
        indexing = null;
        rebinding = null;
        releaseLanes();
        budget.release(indexedMemory + memory);
        indexedMemory = 0;
        memory = 0;
    }

    private synchronized void releaseLanes() {
        extraLanes = null;
        if (laneBytes != 0) budget.release(laneBytes);
        laneBytes = 0;
    }

    private synchronized boolean reserveEdges(int count) {
        if (closed) return false;
        reserve(EDGE_BYTES * count);
        return true;
    }

    private synchronized void reserve(long bytes) {
        if (closed) throw new IllegalStateException("Graph compilation retired");
        budget.reserve(bytes);
        memory += bytes;
    }

    private static final class Ints {

        private int[] data = EMPTY;
        private int size;

        void add(int value) {
            if (size == data.length) data = Arrays.copyOf(data, size == 0 ? 4 : Math.multiplyExact(size, 2));
            data[size++] = value;
        }

        int[] array() {
            // All callers freeze a completed row and stop appending to it.
            return size == data.length ? data : Arrays.copyOf(data, size);
        }
    }
}
