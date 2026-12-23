package org.gtlcore.gtlcore.integration.ae2.storage;

import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageGraphManager;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageOperationContext;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.adapters.DriveWatcherAdapter;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.adapters.OpaqueStorageAdapter;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.adapters.StorageBusAdapter;
import org.gtlcore.gtlcore.mixin.ae2.storage.MEInventoryHandlerDisplayAccessor;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.me.storage.CompositeStorage;
import appeng.me.storage.DelegatingMEInventory;
import appeng.me.storage.DriveWatcher;
import appeng.me.storage.ExternalStorageFacade;
import appeng.me.storage.MEInventoryHandler;
import appeng.me.storage.NetworkStorage;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.function.LongUnaryOperator;

/** Virtual depletion shared by all network branches of one simulated extraction. */
public final class NetworkExtractionSimulation {

    private static final ThreadLocal<Context> ACTIVE = new ThreadLocal<>();

    private NetworkExtractionSimulation() {}

    public static long network(Object storage, Object key, LongSupplier extraction) {
        return network(() -> {
            long result = extraction.getAsLong();
            if (result > 0) {
                Context context = ACTIVE.get();
                // Most requests carry one key through many networks. Allocate one identity
                // table for that key, even when a wrapper supplies a different, equal AEKey.
                if (context.networksByKey == null) context.networksByKey = new HashMap<>();
                var networks = context.networksByKey.computeIfAbsent(key, ignored -> new IdentityHashMap<>());
                long previous = networks.getOrDefault(storage, 0L);
                networks.put(storage, result > Long.MAX_VALUE - previous ? Long.MAX_VALUE : result + previous);
            }
            return result;
        });
    }

    /** Already simulated through this network, for its own crafting-reservation limit. */
    public static long extractedFromNetwork(Object storage, Object key) {
        Context context = ACTIVE.get();
        if (context == null || context.networksByKey == null) return 0;
        var networks = context.networksByKey.get(key);
        return networks == null ? 0 : networks.getOrDefault(storage, 0L);
    }

    public static boolean isActive() {
        return ACTIVE.get() != null;
    }

    public static long network(LongSupplier extraction) {
        Context context = ACTIVE.get();
        boolean root = context == null;
        if (root) {
            context = new Context();
            ACTIVE.set(context);
        }
        context.networkVisits++;
        try {
            return extraction.getAsLong();
        } finally {
            if (root) {
                ACTIVE.set(null);
            }
        }
    }

    /**
     * Keep ae2's native access/filter checks. Only terminal mounts consume the virtual
     * budget: a mount delegating to another network is accounted at that network's
     * mounts, otherwise a diamond-shaped graph would subtract the same IO twice.
     * Keys use value equality; inventories must use identity, not equals().
     */
    public static long mounted(Object storage, Object key, long requested, LongUnaryOperator extraction) {
        return mounted(storage, key, requested, extraction, false);
    }

    public static long mountedInsert(Object storage, Object key, long requested, LongUnaryOperator insertion) {
        return mounted(storage, key, requested, insertion, true);
    }

    private static long mounted(Object storage, Object key, long requested,
                                LongUnaryOperator extraction, boolean insert) {
        Context context = ACTIVE.get();
        if (context == null || requested <= 0) {
            return extraction.applyAsLong(requested);
        }
        StorageOperationContext ledger = StorageOperationContext.current();
        if (!context.unsafe && ledger != null && ledger.mode() == Actionable.SIMULATE) {
            if (insert || !stable(storage) || (context.key != null && !context.key.equals(key))) {
                context.unsafe = true;
            } else if (storage.getClass() == NetworkStorage.class) {
                // A strict shortfall exhausts every reachable input only after all visited operations
                // proved monotone. A successful request may have stopped at the very first disk.
                if (context.key == null) {
                    context.key = key;
                    context.epoch = StorageGraphManager.topologyEpoch();
                }
                if (context.epoch != StorageGraphManager.topologyEpoch()) context.unsafe = true;
                if (!context.unsafe && context.exhausted != null && context.exhausted.containsKey(storage)) return 0;
                long result = extraction.applyAsLong(requested);
                if (!context.unsafe && result >= 0 && result < requested) {
                    if (context.exhausted == null) context.exhausted = new IdentityHashMap<>();
                    context.exhausted.put(storage, Boolean.TRUE);
                }
                return result;
            }
        }
        if (instrumented(storage, insert, ledger != null)) {
            return extraction.applyAsLong(requested);
        }
        long terminalVisits = insert ? context.insertTerminalVisits : context.extractTerminalVisits;
        long canonicalVisits = ledger == null ? 0L : ledger.canonicalVisits(insert);
        Map<Object, Map<Object, Long>> terminals = insert ? context.inserted : context.extracted;
        Map<Object, Long> amounts = terminals == null ? null : terminals.get(storage);
        long used = amounts == null ? 0 : amounts.getOrDefault(key, 0L);
        long probe = requested > Long.MAX_VALUE - used ? Long.MAX_VALUE : requested + used;
        long visits = context.networkVisits;
        long available = extraction.applyAsLong(probe);
        if (context.networkVisits != visits ||
                (insert ? context.insertTerminalVisits : context.extractTerminalVisits) != terminalVisits ||
                (ledger != null && ledger.canonicalVisits(insert) != canonicalVisits)) {
            return available;
        }
        if (insert) {
            context.insertTerminalVisits++;
        } else {
            context.extractTerminalVisits++;
        }
        long extracted = available <= used ? 0 : Math.min(requested, available - used);
        if (extracted > 0) {
            if (terminals == null) {
                terminals = new IdentityHashMap<>();
                if (insert) context.inserted = terminals;
                else context.extracted = terminals;
            }
            if (amounts == null) {
                amounts = new HashMap<>();
                terminals.put(storage, amounts);
            }
            amounts.put(key, used + extracted);
        }
        return extracted;
    }

    /** A reservation availability probe must neither consume nor inherit the caller's budget. */
    public static long isolated(LongSupplier query) {
        Context previous = ACTIVE.get();
        ACTIVE.set(null);
        try {
            return query.getAsLong();
        } finally {
            ACTIVE.set(previous);
        }
    }

    private record Dispatch(int extract, int insert) {}

    private static final ClassValue<Dispatch> DISPATCH = new ClassValue<>() {

        @Override
        protected Dispatch computeValue(Class<?> type) {
            return new Dispatch(dispatch(type, "extract"), dispatch(type, "insert"));
        }
    };

    private static int dispatch(Class<?> type, String method) {
        try {
            Class<?> declaring = type.getMethod(method, AEKey.class, long.class,
                    Actionable.class, IActionSource.class).getDeclaringClass();
            if (declaring == DelegatingMEInventory.class || declaring == MEInventoryHandler.class ||
                    declaring == CompositeStorage.class || declaring == NetworkStorage.class || declaring == DriveWatcher.class) {
                return 1;
            }
            if (declaring == ExternalStorageFacade.class) {
                return 2;
            }
        } catch (ReflectiveOperationException | SecurityException ignored) {}
        return 0;
    }

    /**
     * Forwarders pass the request through unchanged. In particular DriveWatcher goes through
     * DelegatingMEInventory, so a raw cell and every watcher share the same terminal entry after
     * policy checks. External facades own a separate physical slot ledger when graph mode is active.
     */
    private static boolean instrumented(Object storage, boolean insert, boolean hasLedger) {
        if (storage == null) {
            return false;
        }
        Dispatch dispatch = DISPATCH.get(storage.getClass());
        int kind = insert ? dispatch.insert() : dispatch.extract();
        return kind == 1 || (kind == 2 && hasLedger);
    }

    /** A cycle, reservation or arbitrary callback breaks the depletion proof for this request. */
    public static void invalidateExhaustion() {
        Context context = ACTIVE.get();
        if (context != null) context.unsafe = true;
    }

    private static boolean stable(Object storage) {
        if (storage == null) return false;
        Class<?> type = storage.getClass();
        if (type == NetworkStorage.class || type == DelegatingMEInventory.class || type == CompositeStorage.class) return true;
        if (type == DriveWatcher.class) {
            if (((MEInventoryHandlerDisplayAccessor) storage).gtlcore$filtersDisplayExtraction()) return false;
            return DriveWatcherAdapter.finiteCell(((DriveWatcher) storage).getCell().getClass());
        }
        if (StorageBusAdapter.nativeHandler(type)) {
            return !((MEInventoryHandlerDisplayAccessor) storage).gtlcore$filtersDisplayExtraction();
        }
        return DriveWatcherAdapter.finiteCell(type) || OpaqueStorageAdapter.craftingSink(type);
    }

    private static final class Context {

        private boolean unsafe;
        private Object key;
        private long epoch;
        private IdentityHashMap<Object, Boolean> exhausted;

        private Map<Object, Map<Object, Long>> extracted;
        private Map<Object, Map<Object, Long>> inserted;
        private Map<Object, IdentityHashMap<Object, Long>> networksByKey;
        private long networkVisits;
        private long extractTerminalVisits;
        private long insertTerminalVisits;
    }
}
