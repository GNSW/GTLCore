package org.gtlcore.gtlcore.integration.ae2.storage;

import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageOperationContext;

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
                if (context.networks == null) context.networks = new IdentityHashMap<>();
                var amounts = context.networks.computeIfAbsent(storage, ignored -> new HashMap<>());
                long previous = amounts.getOrDefault(key, 0L);
                amounts.put(key, result > Long.MAX_VALUE - previous ? Long.MAX_VALUE : result + previous);
            }
            return result;
        });
    }

    /** Already simulated through this network, for its own crafting-reservation limit. */
    public static long extractedFromNetwork(Object storage, Object key) {
        Context context = ACTIVE.get();
        if (context == null || context.networks == null) {
            return 0;
        }
        var amounts = context.networks.get(storage);
        return amounts == null ? 0 : amounts.getOrDefault(key, 0L);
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
                    declaring == CompositeStorage.class || declaring == NetworkStorage.class) {
                return 1;
            }
            if (declaring == ExternalStorageFacade.class || declaring == DriveWatcher.class) {
                return 2;
            }
        } catch (ReflectiveOperationException | SecurityException ignored) {}
        return 0;
    }

    /**
     * Terminals whose own SIMULATE path already maintains a ledger. Their mounted call must pass the
     * original request through: widening the probe here would return more than the caller asked for
     * once the leaf records its own share.
     */
    private static boolean instrumented(Object storage, boolean insert, boolean hasLedger) {
        if (storage == null) {
            return false;
        }
        Dispatch dispatch = DISPATCH.get(storage.getClass());
        int kind = insert ? dispatch.insert() : dispatch.extract();
        return kind == 1 || (kind == 2 && hasLedger);
    }

    private static final class Context {

        private Map<Object, Map<Object, Long>> extracted;
        private Map<Object, Map<Object, Long>> inserted;
        private Map<Object, Map<Object, Long>> networks;
        private long networkVisits;
        private long extractTerminalVisits;
        private long insertTerminalVisits;
    }
}
