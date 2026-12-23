package org.gtlcore.gtlcore.integration.ae2.storagegraph;

import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.config.StorageGraphMode;
import org.gtlcore.gtlcore.integration.ae2.storage.FastInfinityCellInventory;
import org.gtlcore.gtlcore.integration.ae2.storage.InfinityCellInventory;
import org.gtlcore.gtlcore.integration.ae2.storage.PreciseStorageAmount;
import org.gtlcore.gtlcore.integration.ae2.storage.TerminalDisplayRead;
import org.gtlcore.gtlcore.mixin.ae2.storage.MEInventoryHandlerDisplayAccessor;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.me.storage.DriveWatcher;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ObjLongConsumer;

public final class StorageGraphManager {

    public static final int MAX_NODES = 4096;
    public static final int MAX_DEPTH = 32;
    public static final int MAX_ROUTES = 1024;
    private static final int MAX_CACHE_ENTRIES = 64;

    private static final IdentityHashMap<MEStorage, StorageGraphSnapshot> CACHE = new IdentityHashMap<>();
    private static final IdentityHashMap<MEStorage, java.util.Set<MEStorage>> DEPENDENTS = new IdentityHashMap<>();
    private static final ThreadLocal<Integer> SHADOW_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Boolean> IN_NATIVE_FALLBACK = new ThreadLocal<>();
    private static final long SHADOW_COMPARE_INTERVAL_NANOS = 1_000_000_000L;
    private static long topologyEpoch;
    private static long policyEpoch;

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
            CACHE.clear();
            DEPENDENTS.clear();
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
            CACHE.remove(changed);
            java.util.Set<MEStorage> roots = DEPENDENTS.remove(changed);
            if (roots != null) {
                for (MEStorage root : roots) {
                    CACHE.remove(root);
                    DEPENDENTS.values().removeIf(set -> {
                        set.remove(root);
                        return set.isEmpty();
                    });
                }
            }
            DEPENDENTS.values().removeIf(set -> {
                set.remove(changed);
                return set.isEmpty();
            });
            epoch = topologyEpoch;
        }
        StorageGraphDiagnostics.logTopologyChange(epoch);
    }

    public static void onPolicyChanged() {
        long epoch;
        synchronized (StorageGraphManager.class) {
            policyEpoch++;
            CACHE.clear();
            DEPENDENTS.clear();
            epoch = policyEpoch;
        }
        StorageGraphDiagnostics.logPolicyChange(epoch);
    }

    public static void reset() {
        synchronized (StorageGraphManager.class) {
            topologyEpoch++;
            policyEpoch++;
            CACHE.clear();
            DEPENDENTS.clear();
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

    /** Whether an outer read has handed the request to the native network and nested reads must follow it. */
    public static boolean isInNativeFallback() {
        return Boolean.TRUE.equals(IN_NATIVE_FALLBACK.get());
    }

    public static void enterNativeFallback() {
        IN_NATIVE_FALLBACK.set(Boolean.TRUE);
    }

    public static void exitNativeFallback() {
        IN_NATIVE_FALLBACK.remove();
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
        if (root == null || mode() == StorageGraphMode.OFF) {
            return null;
        }
        synchronized (StorageGraphManager.class) {
            StorageGraphSnapshot cached = CACHE.get(root);
            if (cached != null) {
                return cached;
            }
            if (CACHE.size() >= MAX_CACHE_ENTRIES) {
                CACHE.clear();
                DEPENDENTS.clear();
            }
            StorageGraphSnapshot snapshot = collect(root);
            if ((topologyEpoch & 63L) == 0L) {
                ExternalIdentityKeyRegistry.cleanup();
                SourceRegistry.cleanup();
            }
            CACHE.put(root, snapshot);
            DEPENDENTS.values().removeIf(set -> {
                set.remove(root);
                return set.isEmpty();
            });
            for (MEStorage node : snapshot.nodes()) {
                DEPENDENTS.computeIfAbsent(node,
                        ignored -> java.util.Collections.newSetFromMap(new IdentityHashMap<>())).add(root);
            }
            return snapshot;
        }
    }

    public static void uniqueAvailableStacks(MEStorage root, KeyCounter out) {
        if (root == null || out == null) {
            return;
        }
        StorageGraphSnapshot snapshot = snapshot(root);
        if (snapshot == null) {
            return;
        }
        Map<SourceId, Map<AEKey, Long>> slotted = VanillaFurnaceSlotViews.prepare(snapshot,
                StorageGraphManager::isVisibleOnRoute);
        if (slotted == null) {
            return;
        }
        for (Source source : snapshot.sources()) {
            if (source.physical() == null) {
                continue;
            }
            Map<AEKey, Long> slottedAmounts = slotted.get(source.id());
            if (slottedAmounts == null) {
                forEachAmount(source, null, out::add);
            } else {
                slottedAmounts.forEach(out::add);
            }
        }
    }

    /** A plain infinity cell is reported at AE2's own cap; INFINITE_EXACT keeps whatever the source said. */
    private static long viewValue(SourceKind kind, long amount) {
        return kind == SourceKind.INFINITE ? Integer.MAX_VALUE : amount;
    }

    private static void forEachAmount(Source source, Set<AEKey> wanted, ObjLongConsumer<AEKey> sink) {
        if (source.routes().size() == 1) {
            readRoute(source, source.routes().get(0), wanted, null, sink);
            return;
        }

        // Facades can construct different, equal keys for the same item. Only the storage views use identity.
        Object2LongOpenHashMap<AEKey> best = new Object2LongOpenHashMap<>();
        Reference2ObjectOpenHashMap<MEStorage, KeyCounter> cache = new Reference2ObjectOpenHashMap<>();
        ObjLongConsumer<AEKey> merge = (key, value) -> {
            if (value > best.getLong(key) || !best.containsKey(key)) best.put(key, value);
        };
        for (SourceRoute route : source.routes()) {
            readRoute(source, route, wanted, cache, merge);
        }
        for (var it = best.object2LongEntrySet().fastIterator(); it.hasNext();) {
            var entry = it.next();
            sink.accept(entry.getKey(), entry.getLongValue());
        }
    }

    private static void readRoute(Source source, SourceRoute route, Set<AEKey> wanted,
                                  Reference2ObjectOpenHashMap<MEStorage, KeyCounter> cache,
                                  ObjLongConsumer<AEKey> sink) {
        MEStorage leaf = route.leafView() != null ? route.leafView() : source.physical();
        KeyCounter view = cache == null ? null : cache.get(leaf);
        if (wanted != null && leaf instanceof StorageKeyAmount amounts) {
            for (AEKey key : wanted) {
                if (!isVisibleOnRoute(route, key)) continue;
                long amount = amounts.gtlcore$amountOf(key);
                if (amount < 0L) {
                    // A negative result means this key cannot be looked up directly.
                    if (view == null) view = readView(leaf, cache);
                    amount = view.get(key);
                }
                if (amount > 0L) sink.accept(key, viewValue(source.kind(), amount));
            }
            return;
        }
        if (view == null) view = readView(leaf, cache);
        for (var entry : view) {
            AEKey key = entry.getKey();
            if ((wanted == null || wanted.contains(key)) && isVisibleOnRoute(route, key)) {
                sink.accept(key, viewValue(source.kind(), entry.getLongValue()));
            }
        }
    }

    private static KeyCounter readView(MEStorage leaf, Reference2ObjectOpenHashMap<MEStorage, KeyCounter> cache) {
        KeyCounter view = new KeyCounter();
        leaf.getAvailableStacks(view);
        if (cache != null) cache.put(leaf, view);
        return view;
    }

    private static boolean isVisibleOnRoute(SourceRoute route, AEKey key) {
        List<MEStorage> path = route.path();
        for (int i = 0; i < path.size(); i++) {
            MEStorage wrapper = path.get(i);
            if (wrapper instanceof MEInventoryPolicyView view && !view.gtlcore$isAvailable(key)) {
                return false;
            }
        }
        return true;
    }

    public static boolean fillUniqueIfExact(MEStorage root, KeyCounter out) {
        return fillUniqueIfExact(root, out, null);
    }

    public static boolean fillUniqueIfExact(MEStorage root, KeyCounter out, Set<AEKey> wanted) {
        if (root == null || out == null || mode() != StorageGraphMode.ON) {
            return false;
        }
        StorageGraphSnapshot snapshot = snapshot(root);
        if (snapshot == null) {
            return false;
        }
        if (!snapshot.complete()) {
            StorageGraphDiagnostics.logIncomplete(snapshot);
            return false;
        }
        Map<SourceId, Map<AEKey, Long>> slotted = VanillaFurnaceSlotViews.prepare(snapshot,
                StorageGraphManager::isVisibleOnRoute);
        if (slotted == null) {
            return false;
        }
        // A native retry must see the original output. Resolve every fallback before adding any known source.
        if (snapshot.opaqueSourceCount() != 0 && hasVisibleOpaque(snapshot, wanted)) {
            if (compatFallback()) {
                StorageGraphDiagnostics.logCompatFallback(snapshot.uniqueSourceCount(), snapshot.opaqueSourceCount());
                return false;
            }
            StorageGraphDiagnostics.logCompatStrictIgnored(snapshot.uniqueSourceCount(), snapshot.opaqueSourceCount());
        }

        boolean tracksPrecise = TerminalDisplayRead.tracks(out);
        for (Source source : snapshot.sources()) {
            if (source.physical() == null || !supported(source.kind())) continue;
            Map<AEKey, Long> slottedAmounts = slotted.get(source.id());
            if (slottedAmounts != null) {
                slottedAmounts.forEach((key, value) -> {
                    if (wanted == null || wanted.contains(key)) out.add(key, value);
                });
                continue;
            }
            if (wanted == null && source.physical() instanceof DriveWatcher watcher &&
                    source.routes().size() == 1 && appendDrive(out, watcher, source.routes().get(0), tracksPrecise)) {
                continue;
            }
            PreciseStorageAmount precise = tracksPrecise ? preciseOf(source) : null;
            if (precise == null) {
                forEachAmount(source, wanted, out::add);
            } else {
                forEachAmount(source, wanted, (key, value) -> addPrecise(out, precise, key, value));
            }
        }
        return true;
    }

    private static boolean appendDrive(KeyCounter out, DriveWatcher watcher, SourceRoute route, boolean tracksPrecise) {
        if (route.path().isEmpty()) {
            if (tracksPrecise && !(watcher.getCell() instanceof InfinityCellInventory) &&
                    !(watcher.getCell() instanceof FastInfinityCellInventory))
                return false;
            watcher.getAvailableStacks(out);
            return true;
        }
        // Filter at the cell's index only for a native drive without its own display filter.
        if (watcher.getClass() != DriveWatcher.class ||
                ((MEInventoryHandlerDisplayAccessor) watcher).gtlcore$filtersDisplayContents())
            return false;
        if (watcher.getCell() instanceof FastInfinityCellInventory cell) {
            cell.getAvailableStacks(out, key -> isVisibleOnRoute(route, key));
        } else if (watcher.getCell() instanceof InfinityCellInventory cell) {
            cell.getAvailableStacks(out, key -> isVisibleOnRoute(route, key));
        } else return false;
        return true;
    }

    private static boolean supported(SourceKind kind) {
        return kind == SourceKind.FINITE || kind == SourceKind.INFINITE || kind == SourceKind.INFINITE_EXACT;
    }

    private static boolean hasVisibleOpaque(StorageGraphSnapshot snapshot, Set<AEKey> wanted) {
        KeyCounter visible = new KeyCounter();
        for (Source source : snapshot.sources()) {
            if (source.physical() == null || source.kind() != SourceKind.OPAQUE) continue;
            forEachAmount(source, wanted, (key, amount) -> {
                if (amount > 0L) visible.add(key, amount);
            });
            if (!visible.isEmpty()) return true;
        }
        return false;
    }

    private static void addPrecise(KeyCounter out, PreciseStorageAmount precise, AEKey key, long value) {
        if (value == Long.MAX_VALUE) {
            BigInteger exact = precise.getExactStoredAmount(key);
            if (exact.signum() > 0) {
                TerminalDisplayRead.addExact(out, key, exact);
                return;
            }
        }
        out.add(key, value);
    }

    private static PreciseStorageAmount preciseOf(Source source) {
        PreciseStorageAmount direct = precise(source.physical());
        if (direct != null) {
            return direct;
        }
        for (SourceRoute route : source.routes()) {
            PreciseStorageAmount leaf = precise(route.leafView());
            if (leaf != null) {
                return leaf;
            }
            for (MEStorage view : route.path()) {
                PreciseStorageAmount found = precise(view);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static PreciseStorageAmount precise(MEStorage storage) {
        if (storage instanceof PreciseStorageAmount precise) {
            return precise;
        }
        if (storage instanceof DriveWatcher watcher && watcher.getCell() instanceof PreciseStorageAmount precise) {
            return precise;
        }
        return null;
    }

    private static boolean compatFallback() {
        ConfigHolder config = ConfigHolder.INSTANCE;
        return config == null || config.ae.ae2StorageGraphCompatFallback;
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
        long unique = 0L;
        int finite = 0;
        for (Source graphSource : snapshot.sources()) {
            if (unique >= amount) break;
            if (graphSource.kind() != SourceKind.FINITE || graphSource.physical() == null) continue;
            long remaining = amount - unique;
            long best = 0L;
            for (SourceRoute route : graphSource.routes()) {
                if (!allowsOperation(route, what, insert)) continue;
                MEStorage leaf = route.leafView() != null ? route.leafView() : graphSource.physical();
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

    private static boolean allowsOperation(SourceRoute route, AEKey key, boolean insert) {
        for (MEStorage wrapper : route.path()) {
            if (wrapper instanceof MEInventoryPolicyView view &&
                    !(insert ? view.gtlcore$allowsInsert(key) : view.gtlcore$allowsExtract(key)))
                return false;
        }
        return true;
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
        Map<SourceId, Map<AEKey, Long>> slotted = VanillaFurnaceSlotViews.prepare(snapshot,
                StorageGraphManager::isVisibleOnRoute);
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
            if (amounts == null) forEachAmount(source, null, one::add);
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
                .append(" nodes=").append(snapshot.sources().size())
                .append(" edges=").append(snapshot.edges().size())
                .append(" cycles=").append(cycleCount(snapshot))
                .append(" status=").append(snapshot.status())
                .append('\n');
        for (Source source : snapshot.sources()) {
            out.append("source ").append(Long.toHexString(source.identityHash()))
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
        Map<Long, List<Long>> outgoing = new java.util.HashMap<>();
        for (Edge edge : snapshot.edges()) {
            outgoing.computeIfAbsent(edge.fromNode(), ignored -> new ArrayList<>()).add(edge.toNode());
        }
        java.util.Set<Long> visiting = new java.util.HashSet<>();
        java.util.Set<Long> done = new java.util.HashSet<>();
        int[] cycles = { 0 };
        for (Long node : outgoing.keySet()) {
            countCyclesFrom(node, outgoing, visiting, done, cycles);
        }
        return cycles[0];
    }

    private static void countCyclesFrom(Long node, Map<Long, List<Long>> outgoing,
                                        java.util.Set<Long> visiting, java.util.Set<Long> done, int[] cycles) {
        if (done.contains(node)) {
            return;
        }
        if (!visiting.add(node)) {
            cycles[0]++;
            return;
        }
        for (Long next : outgoing.getOrDefault(node, List.of())) {
            countCyclesFrom(next, outgoing, visiting, done, cycles);
        }
        visiting.remove(node);
        done.add(node);
    }

    private static List<SourceRoute> dedupeRoutes(List<SourceRoute> routes) {
        Map<RouteKey, SourceRoute> unique = new java.util.LinkedHashMap<>();
        for (SourceRoute route : routes) {
            RouteKey key = new RouteKey(route.leafView(), route.path(), route.priorities());
            SourceRoute existing = unique.get(key);
            if (existing == null || route.priority() > existing.priority()) {
                unique.put(key, route);
            }
        }
        return new ArrayList<>(unique.values());
    }

    private record RouteKey(MEStorage leafView, List<MEStorage> path, List<Integer> priorities) {

        RouteKey {
            path = List.copyOf(path);
            priorities = List.copyOf(priorities);
        }
    }

    private static IdentityHashMap<MEStorage, List<SourceRoute>> resolveRoutes(MEStorage root,
                                                                               IdentityHashMap<MEStorage, List<StorageGraphAdapter.ChildEdge>> childrenMap,
                                                                               boolean[] limited) {
        IdentityHashMap<MEStorage, List<SourceRoute>> routes = new IdentityHashMap<>();
        java.util.Set<MEStorage> onPath = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        gtlcore$walkRoutes(root, List.of(), childrenMap, routes, onPath, 0, List.of(), new int[] { 0 }, limited);
        return routes;
    }

    private static void gtlcore$walkRoutes(MEStorage node, List<MEStorage> path,
                                           IdentityHashMap<MEStorage, List<StorageGraphAdapter.ChildEdge>> childrenMap,
                                           IdentityHashMap<MEStorage, List<SourceRoute>> routes,
                                           java.util.Set<MEStorage> onPath, int depth, List<Integer> parentPriorities,
                                           int[] routeCount, boolean[] limited) {
        if (depth > MAX_DEPTH) {
            limited[0] = true;
            return;
        }
        if (!onPath.add(node)) {
            return;
        }
        try {
            List<StorageGraphAdapter.ChildEdge> children = childrenMap.get(node);
            if (children == null || children.isEmpty()) {
                return;
            }
            boolean wrapper = StorageGraphAdapterRegistry.find(node).recognize(node) ==
                    StorageGraphAdapter.Recognition.FILTER_WRAPPER;
            for (StorageGraphAdapter.ChildEdge child : children) {
                if (routeCount[0] >= MAX_ROUTES) {
                    limited[0] = true;
                    return;
                }
                List<MEStorage> childPath = path;
                if (wrapper) {
                    childPath = new ArrayList<>(path);
                    childPath.add(node);
                }
                int edgePriority = child.policy() == null ? 0 : child.policy().priority();
                List<Integer> childPriorities = new ArrayList<>(parentPriorities);
                childPriorities.add(edgePriority);
                routes.computeIfAbsent(child.child(), key -> new ArrayList<>())
                        .add(new SourceRoute(child.child(), childPath, childPriorities, child.nativeOrder()));
                routeCount[0]++;
                gtlcore$walkRoutes(child.child(), childPath, childrenMap, routes, onPath, depth + 1, childPriorities,
                        routeCount, limited);
            }
        } finally {
            onPath.remove(node);
        }
    }

    private static StorageGraphSnapshot collect(MEStorage root) {
        long epoch = topologyEpoch;
        IdentityHashMap<MEStorage, Boolean> visited = new IdentityHashMap<>();
        IdentityHashMap<MEStorage, Integer> parentCount = new IdentityHashMap<>();
        IdentityHashMap<MEStorage, Long> externalKeys = new IdentityHashMap<>();
        IdentityHashMap<MEStorage, List<SourceRoute>> routes = new IdentityHashMap<>();
        IdentityHashMap<MEStorage, Integer> priorities = new IdentityHashMap<>();
        IdentityHashMap<MEStorage, List<StorageGraphAdapter.ChildEdge>> childrenMap = new IdentityHashMap<>();
        ArrayDeque<MEStorage> queue = new ArrayDeque<>();
        List<Edge> edges = new ArrayList<>();
        long edgeId = 0L;
        int depth = 0;
        visited.put(root, Boolean.TRUE);
        queue.add(root);
        boolean nodeLimitReached = false;
        boolean depthLimitReached = false;
        while (!queue.isEmpty() && visited.size() <= MAX_NODES && depth <= MAX_DEPTH) {
            int levelSize = queue.size();
            depth++;
            for (int i = 0; i < levelSize; i++) {
                MEStorage node = queue.poll();
                StorageGraphAdapter adapter = StorageGraphAdapterRegistry.find(node);
                List<StorageGraphAdapter.ChildEdge> nodeChildren = adapter.children(node);
                childrenMap.put(node, nodeChildren);
                for (StorageGraphAdapter.ChildEdge child : nodeChildren) {
                    if (visited.size() >= MAX_NODES && !visited.containsKey(child.child())) {
                        nodeLimitReached = true;
                        break;
                    }
                    edges.add(new Edge(edgeId++, System.identityHashCode(node), System.identityHashCode(child.child()),
                            child.kind(), child.policy(), child.nativeOrder()));
                    int edgePriority = child.policy() == null ? 0 : child.policy().priority();
                    if (edgePriority == 0) {
                        edgePriority = priorities.getOrDefault(node, 0);
                    }
                    priorities.merge(child.child(), edgePriority, Math::max);
                    parentCount.merge(child.child(), 1, Integer::sum);
                    if (child.externalKey() != 0L) {
                        externalKeys.put(child.child(), child.externalKey());
                    } else {
                        Long inherited = externalKeys.get(node);
                        if (inherited != null) {
                            externalKeys.put(child.child(), inherited);
                        }
                    }
                    if (visited.putIfAbsent(child.child(), Boolean.TRUE) == null) {
                        queue.add(child.child());
                    }
                }
                if (nodeLimitReached) {
                    break;
                }
            }
            if (nodeLimitReached) {
                break;
            }
        }
        if (!queue.isEmpty()) {
            if (nodeLimitReached || visited.size() > MAX_NODES) {
                nodeLimitReached = true;
            } else {
                depthLimitReached = true;
            }
        }
        boolean[] routeLimitReached = new boolean[1];
        routes.putAll(resolveRoutes(root, childrenMap, routeLimitReached));
        GraphStatus status = nodeLimitReached ? GraphStatus.INCOMPLETE_NODE_LIMIT : depthLimitReached ? GraphStatus.INCOMPLETE_DEPTH_LIMIT : routeLimitReached[0] ? GraphStatus.INCOMPLETE_ROUTE_LIMIT : GraphStatus.COMPLETE;

        Map<SourceId, Source> sourceMap = new java.util.LinkedHashMap<>();
        for (MEStorage node : visited.keySet()) {
            StorageGraphAdapter adapter = StorageGraphAdapterRegistry.find(node);
            if (!adapter.isPhysicalSource(node) || !childrenMap.getOrDefault(node, List.of()).isEmpty()) {
                continue;
            }
            long externalKey = externalKeys.getOrDefault(node, 0L);
            if (externalKey == 0L) {
                externalKey = ExternalInventoryIdentity.get(node);
            }
            SourceKind kind = adapter.sourceKind(node);
            SourceId id = SourceRegistry.idFor(node, externalKey);
            List<SourceRoute> sourceRoutes = routes.get(node);
            if (sourceRoutes == null || sourceRoutes.isEmpty()) {
                continue;
            }
            sourceRoutes = dedupeRoutes(sourceRoutes);
            Source existing = sourceMap.get(id);
            List<MEStorage> views = new ArrayList<>();
            views.add(node);
            if (existing != null) {
                List<SourceRoute> merged = new ArrayList<>(existing.routes());
                merged.addAll(sourceRoutes);
                sourceRoutes = dedupeRoutes(merged);
                views.addAll(existing.views());
                node = existing.physical();
            }
            List<MEStorage> uniqueViews = new ArrayList<>();
            java.util.Set<MEStorage> seenViews = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
            for (MEStorage view : views) {
                if (seenViews.add(view)) {
                    uniqueViews.add(view);
                }
            }
            int priority = 0;
            for (SourceRoute route : sourceRoutes) {
                priority = Math.max(priority, route.priority());
            }
            sourceMap.put(id, new Source(id, kind, node, uniqueViews, sourceRoutes,
                    System.identityHashCode(node), epoch, priority));
        }
        List<Source> sources = new ArrayList<>(sourceMap.values());
        int opaqueSources = 0;
        for (Source source : sources) {
            if (source.kind() == SourceKind.OPAQUE) {
                opaqueSources++;
            }
        }

        int aliasGroups = countAliasGroups(parentCount.values());
        int unverifiedAliases = 0;
        for (var entry : parentCount.entrySet()) {
            if (entry.getValue() > 1 && !externalKeys.containsKey(entry.getKey())) {
                unverifiedAliases++;
            }
        }
        int uniqueSources = sources.size() - opaqueSources;
        StorageGraphSnapshot snapshot = new StorageGraphSnapshot(epoch, policyEpoch, edges.size(), uniqueSources,
                aliasGroups, opaqueSources, unverifiedAliases, edges, sources,
                new ArrayList<>(visited.keySet()), status);
        StorageGraphDiagnostics.logSnapshot(snapshot);
        StorageGraphDiagnostics.logSources(sources);
        return snapshot;
    }
}
