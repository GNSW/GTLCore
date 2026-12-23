package org.gtlcore.gtlcore.integration.ae2.storagegraph;

import appeng.api.storage.MEStorage;

/**
 * Canonical identity of an external inventory behind a storage bus. Only inventories whose physical
 * container can be proven (currently the block adjacent to a storage bus) are registered here; an
 * unregistered wrapper keeps its OPAQUE fallback.
 */
public final class ExternalInventoryIdentity {

    private static final WeakIdentityMap<MEStorage, Long> IDENTITIES = new WeakIdentityMap<>();
    private static final WeakIdentityMap<MEStorage, Boolean> INFINITE = new WeakIdentityMap<>();

    private ExternalInventoryIdentity() {}

    public static void put(MEStorage storage, long identity) {
        if (storage != null && identity != 0L) {
            IDENTITIES.put(storage, identity);
            StorageGraphManager.invalidateView(storage);
        }
    }

    public static void putInfinite(MEStorage storage, long identity) {
        put(storage, identity);
        if (storage != null) {
            INFINITE.put(storage, Boolean.TRUE);
            StorageGraphManager.invalidateView(storage);
        }
    }

    public static boolean isInfinite(MEStorage storage) {
        return storage != null && INFINITE.containsKey(storage);
    }

    public static long get(MEStorage storage) {
        if (storage == null) {
            return 0L;
        }
        // A removed or unloaded half cannot prove the old double-chest identity.
        return VanillaChestIdentity.registered(storage) ? VanillaChestIdentity.currentIdentity(storage) :
                IDENTITIES.getOrDefault(storage, 0L);
    }
}
