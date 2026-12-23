package org.gtlcore.gtlcore.integration.ae2.storagegraph;

import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.config.StorageGraphMode;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.me.storage.NetworkStorage;
import it.unimi.dsi.fastutil.objects.Reference2ObjectLinkedOpenHashMap;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class StorageGraphManager {

    // Bound actual adjacency, never the number of legal paths through a network.
    public static final int MAX_NODES = 16384;
    public static final int MAX_EDGES = 65536;
    private static final int MAX_CACHE_WEIGHT = 65536;
    private static int cacheWeight;
    private static int collections;
    // Keys use reference equality. A hit moves the root to the tail without allocation.
    private static final Reference2ObjectLinkedOpenHashMap<MEStorage, StorageGraphSnapshot> CACHE = new Reference2ObjectLinkedOpenHashMap<>();
    private static final IdentityHashMap<MEStorage, Set<MEStorage>> DEPENDENTS = new IdentityHashMap<>();
    private static final ThreadLocal<IdentityHashMap<MEStorage, Boolean>> CUSTOM_READS = new ThreadLocal<>();
    private static final ThreadLocal<Integer> SHADOW_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final long SHADOW_COMPARE_INTERVAL_NANOS = 1_000_000_000L;
    private static volatile long topologyEpoch;
    private static volatile long policyEpoch;

    private StorageGraphManager() {}

    public static StorageGraphMode mode() {
        ConfigHolder config = ConfigHolder.INSTANCE;
        if (config == null || !config.ae.ae2StorageGraphEnabled) {
            return StorageGraphMode.OFF;
        }
        return config.diagnostics.ae2StorageGraphShadow ? StorageGraphMode.SHADOW : StorageGraphMode.ON;
    }

    public static void onTopologyChanged() {
        long epoch;
        synchronized (StorageGraphManager.class) {
            topologyEpoch++;
            clearCache();
            epoch = topologyEpoch;
        }
        StorageGraphDiagnostics.logTopologyChange(epoch);
    }

    public static void onTopologyChanged(MEStorage changed) {
        if (changed == null) {
            onTopologyChanged();
            return;
        }
        long epoch;
        synchronized (StorageGraphManager.class) {
            topologyEpoch++;
            Set<MEStorage> roots = DEPENDENTS.get(changed);
            if (roots != null && roots.size() == 1) unlink(roots.iterator().next());
            else if (roots != null) for (MEStorage root : List.copyOf(roots)) unlink(root);
            epoch = topologyEpoch;
        }
        StorageGraphDiagnostics.logTopologyChange(epoch);
    }

    /** A removed network may still receive calls until AE2 drains its pending grid changes. */
    public static void setNetworkDetached(MEStorage network, boolean detached) {
        if (!(network instanceof StorageReadGuard guard) || guard.gtlcore$isDetached() == detached) return;
        guard.gtlcore$setDetached(detached);
        if (detached) onTopologyChanged(network);
    }

    public static void onPolicyChanged() {
        long epoch;
        synchronized (StorageGraphManager.class) {
            policyEpoch++;
            clearCache();
            epoch = policyEpoch;
        }
        StorageGraphDiagnostics.logPolicyChange(epoch);
    }

    public static void reset() {
        synchronized (StorageGraphManager.class) {
            topologyEpoch++;
            policyEpoch++;
            clearCache();
        }
        SourceRegistry.reset();
        StorageGraphDiagnostics.resetThrottle();
    }

    public static void enterNested() {
        SHADOW_DEPTH.set(SHADOW_DEPTH.get() + 1);
    }

    public static void exitNested() {
        SHADOW_DEPTH.set(SHADOW_DEPTH.get() - 1);
    }

    public static long topologyEpoch() {
        return topologyEpoch;
    }

    private static void clearCache() {
        CACHE.clear();
        DEPENDENTS.clear();
        cacheWeight = 0;
    }

    private static int weight(StorageGraphSnapshot graph) {
        return graph.nodes().size() + graph.edges().size();
    }

    private static void link(MEStorage root, StorageGraphSnapshot graph) {
        CACHE.put(root, graph);
        cacheWeight += weight(graph);
        // Most nodes belong to one graph. Share one immutable owner across them and
        // allocate an identity set only where distinct roots actually meet.
        Set<MEStorage> owner = Set.of(root);
        for (MEStorage node : graph.nodes()) {
            Set<MEStorage> roots = DEPENDENTS.putIfAbsent(node, owner);
            if (roots == null) continue;
            if (roots.size() == 1) {
                Set<MEStorage> shared = Collections.newSetFromMap(new IdentityHashMap<>(2));
                shared.add(roots.iterator().next());
                DEPENDENTS.put(node, shared);
                roots = shared;
            }
            roots.add(root);
        }
    }

    private static void unlink(MEStorage root) {
        StorageGraphSnapshot old = CACHE.remove(root);
        if (old == null) return;
        cacheWeight -= weight(old);
        for (MEStorage node : old.nodes()) {
            Set<MEStorage> roots = DEPENDENTS.get(node);
            if (roots.size() == 1) DEPENDENTS.remove(node);
            else roots.remove(root);
        }
    }

    static void invalidateView(MEStorage node) {
        synchronized (StorageGraphManager.class) {
            if (!DEPENDENTS.containsKey(node)) return;
        }
        onTopologyChanged(node);
    }

    private enum ShadowSample {

        AVAILABLE,
        INSERT,
        EXTRACT;

        private long lastNanos;

        StorageGraphSnapshot take(MEStorage root) {
            if (SHADOW_DEPTH.get() != 0) return null;
            long now = System.nanoTime();
            if (now - lastNanos < SHADOW_COMPARE_INTERVAL_NANOS) return null;
            lastNanos = now;
            return collect(root);
        }
    }

    public static StorageGraphSnapshot shadowSnapshot(MEStorage root) {
        return ShadowSample.AVAILABLE.take(root);
    }

    public static StorageGraphSnapshot snapshot(MEStorage root) {
        if (root == null || mode() == StorageGraphMode.OFF) return null;
        StorageGraphSnapshot cached;
        synchronized (StorageGraphManager.class) {
            cached = CACHE.getAndMoveToLast(root);
        }
        if (cached != null) {
            if (cached.topology().identitiesCurrent()) return cached;
            onTopologyChanged(root);
        }
        // Adapters may call into the world. Never hold the cache lock across collection.
        StorageGraphSnapshot graph = collect(root);
        // The caller may still use a transient snapshot, but neither the root nor any
        // parent reaching a detached child may keep that grid alive through this cache.
        boolean detached = false;
        for (StorageReadGuard network : graph.topology().networks()) {
            if (network.gtlcore$isDetached()) {
                detached = true;
                break;
            }
        }
        boolean cleanup;
        synchronized (StorageGraphManager.class) {
            if (graph.topologyEpoch() != topologyEpoch || graph.policyEpoch() != policyEpoch) return null;
            if (detached || !graph.complete() || weight(graph) > MAX_CACHE_WEIGHT) return graph;
            cached = CACHE.getAndMoveToLast(root);
            if (cached != null) return cached;
            while (cacheWeight + weight(graph) > MAX_CACHE_WEIGHT) unlink(CACHE.firstKey());
            link(root, graph);
            cleanup = (++collections & 63) == 0;
        }
        if (cleanup) {
            ExternalIdentityKeyRegistry.cleanup();
            SourceRegistry.cleanup();
        }
        return graph;
    }

    private static StorageGraphSnapshot collect(MEStorage root) {
        return StorageTopology.collect(root, topologyEpoch, policyEpoch);
    }

    public static void uniqueAvailableStacks(MEStorage root, KeyCounter out) {
        if (root != null && out != null && mode() != StorageGraphMode.OFF) read(root, out, null, false);
    }

    public static boolean fillUniqueIfExact(MEStorage root, KeyCounter out) {
        return fillUniqueIfExact(root, out, null);
    }

    public static boolean fillUniqueIfExact(MEStorage root, KeyCounter out, Set<AEKey> wanted) {
        if (root == null || out == null || mode() != StorageGraphMode.ON) return false;
        return read(root, out, wanted, true);
    }

    /**
     * Add the visible lower bound once, including on incomplete graphs. Only the keys flagged
     * by the result require a physical check. Never add a second native listing on top.
     * Returns null without touching out when graph mode is disabled or shadowing.
     */
    public static StorageReadCheck fillVisible(MEStorage root, KeyCounter out, Set<AEKey> wanted) {
        if (root == null || out == null || mode() != StorageGraphMode.ON) return null;
        return StorageReadCheck.capture(out, () -> read(root, out, wanted, false));
    }

    private static boolean read(MEStorage root, KeyCounter out, Set<AEKey> wanted, boolean exact) {
        StorageReadGuard guard = root.getClass() == NetworkStorage.class ? (StorageReadGuard) root : null;
        if (guard != null) {
            if (!guard.gtlcore$beginRead()) return false;
        } else {
            // The public keyed-read API also accepts non-network roots.
            var reads = CUSTOM_READS.get();
            if (reads == null) CUSTOM_READS.set(reads = new IdentityHashMap<>());
            if (reads.put(root, Boolean.TRUE) != null) return false;
        }
        try {
            StorageGraphSnapshot graph = snapshot(root);
            if (graph == null && !exact) graph = collect(root);
            if (graph == null) return false;
            if (!graph.complete()) {
                StorageGraphDiagnostics.logIncomplete(graph);
                if (exact) return false;
            }
            return new StorageGraphRead(graph).fill(root, out, wanted, exact);
        } finally {
            if (guard != null) {
                guard.gtlcore$endRead();
            } else {
                var reads = CUSTOM_READS.get();
                reads.remove(root);
                if (reads.isEmpty()) CUSTOM_READS.remove();
            }
        }
    }

    public record InsertProbe(long unique, int finite, int sources) {}

    public static InsertProbe probeInsertUnique(MEStorage root, AEKey what, long amount, IActionSource source) {
        if (root == null || what == null || mode() != StorageGraphMode.SHADOW) {
            return null;
        }
        StorageGraphSnapshot sample = ShadowSample.INSERT.take(root);
        if (sample == null) return null;
        enterNested();
        try {
            return probeUnique(sample, what, amount, source, true);
        } finally {
            exitNested();
        }
    }

    private static InsertProbe probeUnique(StorageGraphSnapshot snapshot, AEKey what, long amount,
                                           IActionSource source, boolean insert) {
        var visibility = snapshot.topology().new Visibility();
        long unique = 0L;
        int finite = 0;
        for (Source graphSource : snapshot.sources()) {
            if (unique >= amount) break;
            if (graphSource.kind() != SourceKind.FINITE || graphSource.physical() == null) continue;
            long remaining = amount - unique;
            long best = 0L;
            for (MEStorage leaf : graphSource.views()) {
                if (!visibility.reachable(leaf, what, insert)) continue;
                long got = insert ? leaf.insert(what, remaining, Actionable.SIMULATE, source) :
                        leaf.extract(what, remaining, Actionable.SIMULATE, source);
                best = Math.max(best, Math.min(remaining, got));
                if (best == remaining) break;
            }
            if (best > 0L) {
                unique += best;
                finite++;
            }
        }
        return new InsertProbe(unique, finite, snapshot.sources().size());
    }

    public static void logInsert(long legacy, InsertProbe probe, AEKey what, long amount) {
        if (probe == null) {
            return;
        }
        StorageGraphDiagnostics.logSimulateInsert(legacy, probe.unique(), probe.sources(), probe.finite(),
                String.valueOf(what), amount);
    }

    public static void shadowInsert(MEStorage root, AEKey what, long amount, Actionable mode,
                                    IActionSource source, long legacy) {
        if (mode != Actionable.SIMULATE) {
            return;
        }
        logInsert(legacy, probeInsertUnique(root, what, amount, source), what, amount);
    }

    public static void shadowAvailableStacks(StorageGraphSnapshot snapshot, KeyCounter legacyOut, KeyCounter unique,
                                             long legacyBefore) {
        StorageGraphRead read = new StorageGraphRead(snapshot);
        var slotted = VanillaFurnaceSlotViews.prepare(snapshot, read.visibility::visible);
        if (slotted == null) return;
        StringBuilder perSource = new StringBuilder();
        perSource.append("snap=").append(snapshot.topologyEpoch()).append('/')
                .append(snapshot.sources().size()).append("; ");
        int shown = 0;
        for (Source source : snapshot.sources()) {
            MEStorage physical = source.physical();
            if (physical == null) continue;
            KeyCounter one = new KeyCounter();
            Map<AEKey, Long> amounts = slotted.get(source.id());
            if (amounts == null) read.forEachAmount(source, null, one::add);
            else amounts.forEach(one::add);
            unique.addAll(one);
            if (shown < 8) {
                perSource.append(source.kind()).append(':')
                        .append(physical.getClass().getName()).append('@')
                        .append(Integer.toHexString((int) source.identityHash()))
                        .append('=').append(one.size()).append('/').append(keyCounterTotal(one)).append("; ");
                shown++;
            }
        }
        int mismatched = 0;
        for (AEKey key : unique.keySet()) {
            if (legacyOut.get(key) != unique.get(key)) mismatched++;
        }
        for (AEKey key : legacyOut.keySet()) {
            if (legacyOut.get(key) != 0L && unique.get(key) == 0L) mismatched++;
        }
        long legacyTotal = keyCounterTotal(legacyOut);
        StorageGraphDiagnostics.logAvailableStacks(legacyOut.size(), unique.size(), legacyTotal, keyCounterTotal(unique),
                mismatched, legacyBefore, legacyTotal, perSource.toString());
    }

    public static void shadowSimulate(MEStorage root, AEKey what, long amount, IActionSource source, long legacy) {
        if (root == null || what == null || mode() != StorageGraphMode.SHADOW) return;
        StorageGraphSnapshot sample = ShadowSample.EXTRACT.take(root);
        if (sample == null) return;
        enterNested();
        try {
            InsertProbe probe = probeUnique(sample, what, amount, source, false);
            StorageGraphDiagnostics.logSimulate(legacy, probe.unique(), probe.sources(), probe.finite(),
                    String.valueOf(what), amount);
        } finally {
            exitNested();
        }
    }

    static long saturatingAdd(long a, long b) {
        long sum = a + b;
        return sum < 0 ? Long.MAX_VALUE : sum;
    }

    public static void logMounts(Map<Integer, List<MEStorage>> priorityInventory) {
        if (priorityInventory == null || mode() != StorageGraphMode.SHADOW) {
            return;
        }
        StringBuilder mounts = new StringBuilder();
        int shown = 0;
        for (var entry : priorityInventory.entrySet()) {
            for (MEStorage mount : entry.getValue()) {
                if (shown >= 12) {
                    break;
                }
                mounts.append(entry.getKey()).append(':').append(mount.getClass().getName())
                        .append('@').append(Integer.toHexString(System.identityHashCode(mount))).append("; ");
                shown++;
            }
        }
        StorageGraphDiagnostics.logMounts(mounts.toString());
    }

    public static long keyCounterTotal(KeyCounter counter) {
        long total = 0L;
        for (var entry : counter) {
            total = saturatingAdd(total, entry.getLongValue());
            if (total == Long.MAX_VALUE) break;
        }
        return total;
    }

    static int countAliasGroups(Iterable<Integer> parentCounts) {
        int aliasGroups = 0;
        for (Integer count : parentCounts) {
            if (count != null && count > 1) {
                aliasGroups++;
            }
        }
        return aliasGroups;
    }

    public static String dump(MEStorage root) {
        if (root == null) {
            return "root=null";
        }
        StorageGraphSnapshot snapshot = collect(root);
        StringBuilder out = new StringBuilder();
        out.append("epoch=").append(snapshot.topologyEpoch())
                .append(" raw=").append(snapshot.rawMountCount())
                .append(" unique=").append(snapshot.uniqueSourceCount())
                .append(" alias=").append(snapshot.aliasGroupCount())
                .append(" opaque=").append(snapshot.opaqueSourceCount())
                .append(" unverified=").append(snapshot.unverifiedAliasCount())
                .append(" nodes=").append(snapshot.nodes().size())
                .append(" edges=").append(snapshot.edges().size())
                .append(" cycles=").append(cycleCount(snapshot))
                .append(" status=").append(snapshot.status())
                .append('\n');
        for (Source source : snapshot.sources()) {
            out.append("source ").append(Long.toHexString(snapshot.topology().nodeId(source.physical())))
                    .append(" id=").append(source.id().runtimeId())
                    .append(' ').append(source.kind())
                    .append(' ').append(source.physical() == null ? "null" : source.physical().getClass().getName())
                    .append('\n');
        }
        for (Edge edge : snapshot.edges()) {
            out.append("edge ").append(Long.toHexString(edge.fromNode()))
                    .append(" -> ").append(Long.toHexString(edge.toNode()))
                    .append(' ').append(edge.kind())
                    .append('\n');
        }
        return out.toString();
    }

    private static int cycleCount(StorageGraphSnapshot snapshot) {
        // Count back edges iteratively. A deep but acyclic network must be safe to dump.
        int n = snapshot.nodes().size();
        byte[] state = new byte[n];
        int[] stack = new int[n];
        int[] cursor = new int[n];
        int cycles = 0;
        for (int i = 0; i < n; i++) {
            if (state[i] != 0) continue;
            int top = 0;
            stack[top] = i;
            while (top >= 0) {
                int node = stack[top];
                state[node] = 1;
                if (cursor[node] == snapshot.topology().parentCount(node)) {
                    state[node] = 2;
                    top--;
                    continue;
                }
                int parent = snapshot.topology().parent(node, cursor[node]++);
                if (state[parent] == 1) cycles++;
                if (state[parent] == 0) stack[++top] = parent;
            }
        }
        return cycles;
    }
}
