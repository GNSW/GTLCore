package org.gtlcore.gtlcore.integration.ae2.storagegraph;

import org.gtlcore.gtlcore.mixin.ae2.storage.MEInventoryHandlerDisplayAccessor;

import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Immutable adjacency. Node numbers are local to this snapshot and use reference identity. */
public final class StorageTopology {

    private final IdentityHashMap<MEStorage, Integer> ids = new IdentityHashMap<>();
    private final List<Source> slotted = new ArrayList<>();
    private final List<Chest> chests = new ArrayList<>();
    private final List<StorageReadGuard> networks = new ArrayList<>();
    private final List<MEInventoryPolicyView> policies = new ArrayList<>();
    private final List<MEStorage> nodes = new ArrayList<>();
    private final int[][] parents;
    private final int[] firstEdge;
    private final int[] targets;
    private final GraphStatus status;
    private final boolean[] direct;
    private final int aliases;

    private record Chest(MEStorage view, long identity) {}

    private StorageTopology(MEStorage root, List<Edge> edges, List<Source> sources) {
        Map<SourceId, List<MEStorage>> groups = new LinkedHashMap<>();
        List<Integer> degrees = new ArrayList<>();
        List<Boolean> unconditional = new ArrayList<>();
        intern(root, degrees, unconditional);
        unconditional.set(0, true);
        GraphStatus result = GraphStatus.COMPLETE;
        for (int i = 0; i < nodes.size(); i++) {
            MEStorage node = nodes.get(i);
            StorageGraphAdapter adapter = StorageGraphAdapterRegistry.find(node);
            if (node instanceof StorageReadGuard guard &&
                    adapter.recognize(node) == StorageGraphAdapter.Recognition.NETWORK_ROOT)
                networks.add(guard);
            if (node instanceof MEInventoryPolicyView policy) policies.add(policy);
            var children = adapter.children(node);
            for (var child : children) {
                if (edges.size() >= StorageGraphManager.MAX_EDGES) {
                    result = GraphStatus.INCOMPLETE_EDGE_LIMIT;
                    break;
                }
                if (nodes.size() >= StorageGraphManager.MAX_NODES && !ids.containsKey(child.child())) {
                    result = GraphStatus.INCOMPLETE_NODE_LIMIT;
                    break;
                }
                int target = intern(child.child(), degrees, unconditional);
                edges.add(new Edge(edges.size(), i, target, child.kind(), child.policy(), child.nativeOrder()));
                degrees.set(target, degrees.get(target) + 1);
                // A single unfiltered path proves visibility. False still requires a live policy query.
                if (unconditional.get(i) && !(node instanceof MEInventoryPolicyView)) {
                    unconditional.set(target, true);
                }
            }
            if (!children.isEmpty() || !adapter.isPhysicalSource(node)) continue;
            long external = ExternalInventoryIdentity.get(node);
            if (VanillaChestIdentity.registered(node)) chests.add(new Chest(node, external));
            SourceId id = SourceRegistry.idFor(node, external);
            groups.computeIfAbsent(id, ignored -> new ArrayList<>()).add(node);
        }
        status = result;
        aliases = StorageGraphManager.countAliasGroups(degrees);
        // Children of each node were appended contiguously in discovery order.
        firstEdge = new int[nodes.size() + 1];
        targets = new int[edges.size()];
        parents = new int[nodes.size()][];
        direct = new boolean[nodes.size()];
        for (int i = 0; i < nodes.size(); i++) {
            parents[i] = new int[degrees.get(i)];
            direct[i] = unconditional.get(i);
        }
        int offsetInGraph = 0;
        for (Edge edge : edges) {
            firstEdge[(int) edge.fromNode() + 1]++;
            targets[offsetInGraph++] = (int) edge.toNode();
            int child = (int) edge.toNode();
            int offset = degrees.get(child) - 1;
            degrees.set(child, offset);
            parents[child][offset] = (int) edge.fromNode();
        }
        for (int i = 1; i < firstEdge.length; i++) firstEdge[i] += firstEdge[i - 1];
        groups.forEach((id, views) -> {
            MEStorage first = views.get(0);
            SourceKind kind = StorageGraphAdapterRegistry.find(first).sourceKind(first);
            boolean slots = false;
            for (MEStorage view : views) {
                if (view != first && StorageGraphAdapterRegistry.find(view).sourceKind(view) != kind) {
                    kind = SourceKind.OPAQUE;
                }
                slots |= VanillaFurnaceSlotViews.viewOf(view) != null;
            }
            Source source = new Source(id, kind, first, views);
            sources.add(source);
            if (slots) slotted.add(source);
        });
    }

    private int intern(MEStorage node, List<Integer> degrees, List<Boolean> unconditional) {
        Integer id = ids.get(node);
        if (id != null) return id;
        int next = nodes.size();
        ids.put(node, next);
        nodes.add(node);
        degrees.add(0);
        unconditional.add(false);
        return next;
    }

    static StorageGraphSnapshot collect(MEStorage root, long epoch, long policyEpoch) {
        List<Edge> edges = new ArrayList<>();
        List<Source> sources = new ArrayList<>();
        StorageTopology graph = new StorageTopology(root, edges, sources);
        int opaque = 0;
        int unverified = 0;
        for (Source source : sources) {
            if (source.kind() == SourceKind.OPAQUE) {
                opaque++;
                if (source.views().size() > 1 || graph.parentCount(graph.nodeId(source.physical())) > 1) unverified++;
            }
        }
        StorageGraphSnapshot snapshot = new StorageGraphSnapshot(epoch, policyEpoch, edges.size(),
                sources.size() - opaque, graph.aliases, opaque, unverified, edges, sources, graph.nodes,
                graph.status, graph);
        StorageGraphDiagnostics.logSnapshot(snapshot);
        StorageGraphDiagnostics.logSources(sources);
        return snapshot;
    }

    boolean identitiesCurrent() {
        for (Chest chest : chests) {
            if (ExternalInventoryIdentity.get(chest.view()) != chest.identity()) return false;
        }
        return true;
    }

    /** The handler can change its display policy without replacing the delegate. */
    public boolean hasDisplayFilter() {
        for (var policy : policies) {
            if (filtered(policy)) return true;
        }
        return false;
    }

    /** Capture the enabled flags only. Filtered views are polled with their live rules every time. */
    public BitSet displayFilters() {
        BitSet filters = new BitSet();
        for (int i = 0; i < policies.size(); i++) {
            if (filtered(policies.get(i))) filters.set(i);
        }
        return filters;
    }

    private static boolean filtered(MEInventoryPolicyView policy) {
        return !(policy instanceof MEInventoryHandlerDisplayAccessor handler) || handler.gtlcore$filtersDisplayContents();
    }

    public boolean filtersMatch(BitSet captured) {
        for (int i = 0; i < policies.size(); i++) {
            if (captured.get(i) != filtered(policies.get(i))) return false;
        }
        return true;
    }

    /**
     * A single path with no display filter suffices to expose an entire physical cell.
     * Include filters on the drive itself, which are outside the edges of the graph.
     */
    public Set<MEStorage> unfilteredViews() {
        Set<MEStorage> open = Collections.newSetFromMap(new IdentityHashMap<>());
        int[] queue = new int[nodes.size()];
        int end = 1;
        open.add(root());
        for (int head = 0; head < end; head++) {
            int node = queue[head];
            for (int i = firstEdge[node]; i < firstEdge[node + 1]; i++) {
                MEStorage child = nodes.get(targets[i]);
                if (child instanceof MEInventoryPolicyView policy && filtered(policy)) continue;
                if (open.add(child)) queue[end++] = targets[i];
            }
        }
        return open;
    }

    List<Source> slotted() {
        return slotted;
    }

    List<StorageReadGuard> networks() {
        return networks;
    }

    MEStorage root() {
        return nodes.get(0);
    }

    int nodeId(MEStorage view) {
        return ids.get(view);
    }

    int parentCount(int node) {
        return parents[node].length;
    }

    int parent(int node, int index) {
        return parents[node][index];
    }

    /** Query-local marks for either direction of traversal. Never cache a live access policy across requests. */
    final class Visibility {

        private Set<MEStorage> busy;
        private int[] seen;
        private int[] queue;
        private int generation;
        private AEKey selected;

        void exclude(MEStorage node) {
            if (busy == null) busy = Collections.newSetFromMap(new IdentityHashMap<>());
            busy.add(node);
        }

        boolean hasExcluded() {
            return busy != null;
        }

        boolean excluded(MEStorage node) {
            return busy != null && busy.contains(node);
        }

        boolean unfiltered(MEStorage leaf) {
            return busy == null && direct[ids.get(leaf)];
        }

        boolean visible(MEStorage leaf, AEKey key) {
            if (selected != null && selected.equals(key)) return seen[ids.get(leaf)] == generation;
            return reachable(leaf, key, null);
        }

        private void reset() {
            if (queue == null) {
                seen = new int[nodes.size()];
                queue = new int[nodes.size()];
            }
            if (++generation == 0) {
                Arrays.fill(seen, 0);
                generation++;
            }
        }

        // For a requested key, share one forward pass among every view, including converging branches.
        void select(AEKey key) {
            reset();
            selected = key;
            seen[0] = generation;
            queue[0] = 0;
            int end = 1;
            for (int head = 0; head < end; head++) {
                int node = queue[head];
                if (firstEdge[node] == firstEdge[node + 1]) continue;
                if (nodes.get(node) instanceof MEInventoryPolicyView filter && !filter.gtlcore$isAvailable(key)) continue;
                for (int i = firstEdge[node]; i < firstEdge[node + 1]; i++) {
                    int child = targets[i];
                    if (seen[child] == generation || excluded(nodes.get(child))) continue;
                    seen[child] = generation;
                    queue[end++] = child;
                }
            }
        }

        // Full scans discover keys at the leaves. Walk back to the first open path.
        boolean reachable(MEStorage leaf, AEKey key, Boolean insert) {
            int start = ids.get(leaf);
            if (busy == null && direct[start]) return true;
            selected = null;
            reset();
            seen[start] = generation;
            queue[0] = start;
            int end = 1;
            for (int head = 0; head < end; head++) {
                for (int parent : parents[queue[head]]) {
                    if (seen[parent] == generation) continue;
                    seen[parent] = generation;
                    if (busy != null && busy.contains(nodes.get(parent))) continue;
                    if (nodes.get(parent) instanceof MEInventoryPolicyView view) {
                        boolean allowed = insert == null ? view.gtlcore$isAvailable(key) :
                                insert ? view.gtlcore$allowsInsert(key) : view.gtlcore$allowsExtract(key);
                        if (!allowed) continue;
                    }
                    if (parent == 0 || (busy == null && direct[parent])) return true;
                    queue[end++] = parent;
                }
            }
            return false;
        }
    }
}
