package org.gtlcore.gtlcore.integration.ae2.storage;

import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageKeyAmount;

import appeng.api.stacks.AEKey;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.function.ObjLongConsumer;

/** Server-thread view of one physical cell. A reader owns its cursor, never the index. */
public interface IndexedStorageCell extends StorageKeyAmount {

    /** Recheck identity on each refresh. A null or replaced index invalidates previous cursors. */
    @Nullable
    TerminalSourceIndex gtlcore$sourceIndex();

    @Override
    default long gtlcore$amountOf(AEKey key) {
        TerminalSourceIndex index = gtlcore$sourceIndex();
        return index == null ? -1L : index.amountOf(key);
    }

    /** False leaves the sink untouched. A caller may then use the native view. */
    default boolean gtlcore$forEachRequested(Set<AEKey> wanted, ObjLongConsumer<AEKey> sink) {
        TerminalSourceIndex index = gtlcore$sourceIndex();
        if (index == null) return false;
        index.forEachRequested(wanted, sink);
        return true;
    }

    /** A negative value requests native IO. This check must never initiate loading or a save callback. */
    default long gtlcore$loadedAmountOf(AEKey key) {
        return -1L;
    }
}
