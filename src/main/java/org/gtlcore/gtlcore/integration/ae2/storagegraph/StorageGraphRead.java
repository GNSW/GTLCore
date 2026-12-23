package org.gtlcore.gtlcore.integration.ae2.storagegraph;

import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.integration.ae2.storage.FastInfinityCellInventory;
import org.gtlcore.gtlcore.integration.ae2.storage.InfinityCellInventory;
import org.gtlcore.gtlcore.integration.ae2.storage.PreciseStorageAmount;
import org.gtlcore.gtlcore.integration.ae2.storage.TerminalDisplayRead;
import org.gtlcore.gtlcore.mixin.ae2.storage.MEInventoryHandlerDisplayAccessor;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.me.storage.DriveWatcher;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;

import java.math.BigInteger;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ObjLongConsumer;

/** A single read owns its filter state, native mount guards and temporary amounts. */
final class StorageGraphRead {

    private final StorageGraphSnapshot snapshot;
    final StorageTopology.Visibility visibility;
    private IdentityHashMap<MEStorage, KeyCounter> tables;
    private boolean allVisible;

    StorageGraphRead(StorageGraphSnapshot snapshot) {
        this.snapshot = snapshot;
        visibility = snapshot.topology().new Visibility();
    }

    boolean fill(MEStorage root, KeyCounter out, Set<AEKey> wanted, boolean exact) {
        List<StorageReadGuard> guards = snapshot.topology().networks();
        int entered = 0;
        try {
            for (StorageReadGuard guard : guards) {
                if (guard != root && !guard.gtlcore$beginRead()) {
                    visibility.exclude((MEStorage) guard);
                }
                entered++;
            }
            return (!exact || !visibility.hasExcluded()) && read(out, wanted, exact);
        } finally {
            RuntimeException failure = null;
            while (entered > 0) {
                StorageReadGuard guard = guards.get(--entered);
                if (guard == root || visibility.excluded((MEStorage) guard)) continue;
                try {
                    guard.gtlcore$endRead();
                } catch (RuntimeException ex) {
                    if (failure == null) failure = ex;
                    else failure.addSuppressed(ex);
                }
            }
            if (failure != null) throw failure;
        }
    }

    private boolean read(KeyCounter out, Set<AEKey> wanted, boolean exact) {
        var slotted = VanillaFurnaceSlotViews.prepare(snapshot, visibility::visible);
        boolean incomplete = !snapshot.complete() || visibility.hasExcluded() || slotted == null;
        if (slotted == null) {
            if (exact) return false;
            // A changed slot mapping loses the union proof. Count each identity by its largest visible view.
            slotted = Map.of();
        }
        // In a shared, unfiltered network the graph is already a proof of visibility for every
        // key. Check live handler flags once, before walking large cell tables.
        allVisible = !incomplete && !snapshot.requiresPhysicalCheck() && !snapshot.topology().hasDisplayFilter();
        if (!allVisible && wanted != null && snapshot.sources().size() > 1 && snapshot.opaqueSourceCount() == 0 && slotted.isEmpty()) {
            boolean tracked = TerminalDisplayRead.tracks(out);
            for (AEKey key : wanted) {
                visibility.select(key);
                for (Source source : snapshot.sources()) {
                    if (!supported(source.kind())) continue;
                    long best = 0;
                    for (MEStorage view : source.views()) best = Math.max(best, lookup(source, view, key));
                    if (best == 0) continue;
                    PreciseStorageAmount precise = tracked ? preciseOf(source) : null;
                    if (precise == null) out.add(key, best);
                    else addPrecise(out, precise, key, best);
                }
            }
            return true;
        }
        KeyCounter uncertain = null;
        if (snapshot.opaqueSourceCount() > 0) {
            if (compatFallback() || exact) {
                KeyCounter amounts = new KeyCounter();
                for (Source source : snapshot.sources()) {
                    if (source.kind() != SourceKind.OPAQUE) continue;
                    forEachAmount(source, wanted, (key, value) -> {
                        long previous = amounts.get(key);
                        if (value > previous) amounts.add(key, value - previous);
                    });
                    if (exact && !amounts.isEmpty()) return false;
                }
                if (!amounts.isEmpty()) {
                    StorageGraphDiagnostics.logCompatFallback(snapshot.uniqueSourceCount(), snapshot.opaqueSourceCount());
                    uncertain = amounts;
                }
            } else {
                StorageGraphDiagnostics.logCompatStrictIgnored(snapshot.uniqueSourceCount(), snapshot.opaqueSourceCount());
            }
        }
        if (!exact && snapshot.requiresPhysicalCheck()) StorageReadCheck.record(out, incomplete, uncertain);
        // Opaque views can alias any known source. Merge by lower bound per key, never replay the entire network.
        // Keep a separate accumulator only when this call must preserve pre-existing contributions.
        KeyCounter known = uncertain == null || out.isEmpty() ? out : new KeyCounter();
        boolean tracksPrecise = TerminalDisplayRead.tracks(known);
        for (Source source : snapshot.sources()) {
            if (!supported(source.kind())) continue;
            var slots = slotted.get(source.id());
            if (slots != null) {
                slots.forEach((key, value) -> {
                    if (wanted == null || wanted.contains(key)) known.add(key, value);
                });
                continue;
            }
            if (wanted == null && source.physical() instanceof DriveWatcher watcher &&
                    (source.views().size() == 1 || allVisible) &&
                    appendDrive(known, watcher, tracksPrecise)) continue;
            PreciseStorageAmount precise = tracksPrecise ? preciseOf(source) : null;
            if (precise == null) forEachAmount(source, wanted, known::add);
            else forEachAmount(source, wanted, (key, value) -> addPrecise(known, precise, key, value));
        }
        if (uncertain != null) {
            for (var entry : uncertain) {
                long difference = entry.getLongValue() - known.get(entry.getKey());
                if (difference > 0) known.add(entry.getKey(), difference);
            }
            if (known != out) out.addAll(known);
        }
        return true;
    }

    void forEachAmount(Source source, Set<AEKey> wanted, ObjLongConsumer<AEKey> sink) {
        if (source.views().size() == 1) {
            readView(source, source.physical(), wanted, sink);
            return;
        }
        Object2LongOpenHashMap<AEKey> best = new Object2LongOpenHashMap<>();
        for (MEStorage view : source.views()) {
            readView(source, view, wanted, (key, value) -> {
                if (value > best.getLong(key)) best.put(key, value);
            });
        }
        for (var it = best.object2LongEntrySet().fastIterator(); it.hasNext();) {
            var entry = it.next();
            sink.accept(entry.getKey(), entry.getLongValue());
        }
    }

    private void readView(Source source, MEStorage leaf, Set<AEKey> wanted, ObjLongConsumer<AEKey> sink) {
        if (wanted == null) {
            KeyCounter view = new KeyCounter();
            leaf.getAvailableStacks(view);
            for (var entry : view) {
                AEKey key = entry.getKey();
                if (entry.getLongValue() > 0 && (allVisible || visibility.visible(leaf, key))) {
                    sink.accept(key, viewValue(source.kind(), entry.getLongValue()));
                }
            }
            return;
        }
        for (AEKey key : wanted) {
            long value = lookup(source, leaf, key);
            if (value > 0) sink.accept(key, value);
        }
    }

    private long lookup(Source source, MEStorage leaf, AEKey key) {
        if (!allVisible && !visibility.visible(leaf, key)) return 0;
        long value = -1;
        if (leaf.getClass() == DriveWatcher.class) {
            if (!((MEInventoryPolicyView) leaf).gtlcore$isAvailable(key)) return 0;
            if (((DriveWatcher) leaf).getCell() instanceof StorageKeyAmount cell) value = cell.gtlcore$amountOf(key);
            else if (leaf instanceof StorageKeyAmount amounts) value = amounts.gtlcore$amountOf(key);
        } else if (source.kind() != SourceKind.OPAQUE && leaf instanceof StorageKeyAmount amounts) {
            value = amounts.gtlcore$amountOf(key);
        }
        if (value < 0) {
            // Negative means unavailable, not zero. Materialize each fallback view at most once.
            if (tables == null) tables = new IdentityHashMap<>();
            KeyCounter view = tables.get(leaf);
            if (view == null) {
                view = new KeyCounter();
                leaf.getAvailableStacks(view);
                tables.put(leaf, view);
            }
            value = view.get(key);
        }
        return value > 0 ? viewValue(source.kind(), value) : 0;
    }

    private static long viewValue(SourceKind kind, long amount) {
        return kind == SourceKind.INFINITE ? Integer.MAX_VALUE : amount;
    }

    private boolean appendDrive(KeyCounter out, DriveWatcher watcher, boolean tracksPrecise) {
        if (allVisible || visibility.unfiltered(watcher)) {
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
            cell.getAvailableStacks(out, key -> visibility.visible(watcher, key));
        } else if (watcher.getCell() instanceof InfinityCellInventory cell) {
            cell.getAvailableStacks(out, key -> visibility.visible(watcher, key));
        } else return false;
        return true;
    }

    private static boolean supported(SourceKind kind) {
        return kind == SourceKind.FINITE || kind == SourceKind.INFINITE || kind == SourceKind.INFINITE_EXACT;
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
        for (MEStorage view : source.views()) {
            PreciseStorageAmount found = precise(view);
            if (found != null) return found;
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
}
