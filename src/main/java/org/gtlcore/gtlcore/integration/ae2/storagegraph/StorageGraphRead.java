package org.gtlcore.gtlcore.integration.ae2.storagegraph;

import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.integration.ae2.storage.FastInfinityCellInventory;
import org.gtlcore.gtlcore.integration.ae2.storage.IndexedStorageCell;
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
    private KeyCounter scratch;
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
        // Shared filtered fan-out benefits from one reachability pass per requested key.
        // On indexed cells, intersect with the smaller key set first and filter only hits.
        if (!allVisible && wanted != null && snapshot.sources().size() > 1 && snapshot.opaqueSourceCount() == 0 &&
                slotted.isEmpty() && (wanted.size() == 1 || snapshot.sources().stream().noneMatch(s -> indexedCell(s) != null))) {
            if (!exact) StorageReadCheck.record(out, incomplete, null);
            boolean tracked = TerminalDisplayRead.tracks(out);
            for (AEKey key : wanted) {
                visibility.select(key);
                for (Source source : snapshot.sources()) {
                    if (!supported(source.kind())) continue;
                    long best = 0;
                    for (MEStorage view : source.views()) best = Math.max(best, lookup(source, view, key));
                    if (best == 0) continue;
                    PreciseStorageAmount precise = tracked ? preciseOf(source) : null;
                    if (precise == null) addSaturated(out, key, best);
                    else addPrecise(out, precise, key, best);
                }
            }
            return true;
        }
        StoragePoll poll = !exact && wanted == null ? StorageReadCheck.pollFor(out) : null;
        if (poll != null && !poll.matches(snapshot)) poll = null;
        boolean polling = poll != null && poll.known == out;
        var sources = snapshot.sources();
        int first = polling ? poll.indexed.nextClearBit(0) : 0;
        KeyCounter uncertain = null;
        if (snapshot.opaqueSourceCount() > 0) {
            if (compatFallback() || exact) {
                KeyCounter amounts = new KeyCounter();
                for (int i = first; i < sources.size(); i = polling ? poll.indexed.nextClearBit(i + 1) : i + 1) {
                    Source source = sources.get(i);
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
                incomplete = true;
                StorageGraphDiagnostics.logCompatStrictIgnored(snapshot.uniqueSourceCount(), snapshot.opaqueSourceCount());
            }
        }
        if (!exact) StorageReadCheck.record(out, incomplete, uncertain);
        // Opaque views can alias any known source. Merge by lower bound per key, never replay the entire network.
        // Keep a separate accumulator only when this call must preserve pre-existing contributions.
        KeyCounter known = uncertain == null || out.isEmpty() ? out : new KeyCounter();
        boolean tracksPrecise = TerminalDisplayRead.tracks(known);
        for (int i = first; i < sources.size(); i = polling ? poll.indexed.nextClearBit(i + 1) : i + 1) {
            Source source = sources.get(i);
            if (!supported(source.kind())) continue;
            KeyCounter target = poll != null && !poll.indexed.get(i) ? poll.known : known;
            var slots = slotted.get(source.id());
            if (slots != null) {
                slots.forEach((key, value) -> {
                    if (wanted == null || wanted.contains(key)) addSaturated(target, key, value);
                });
                continue;
            }
            if (wanted == null && source.physical() instanceof DriveWatcher watcher &&
                    (source.views().size() == 1 || allVisible) &&
                    appendDrive(target, watcher, tracksPrecise))
                continue;
            PreciseStorageAmount precise = tracksPrecise ? preciseOf(source) : null;
            if (precise == null) forEachAmount(source, wanted, (key, value) -> addSaturated(target, key, value));
            else forEachAmount(source, wanted, (key, value) -> addPrecise(target, precise, key, value));
        }
        if (poll != null) {
            poll.opaque = uncertain;
            poll.observed = !visibility.hasExcluded() && snapshot.complete();
            if (polling) return true;
            for (var entry : poll.known) addSaturated(known, entry.getKey(), entry.getLongValue());
        }
        if (uncertain != null) {
            for (var entry : uncertain) {
                long difference = entry.getLongValue() - known.get(entry.getKey());
                if (difference > 0) addSaturated(known, entry.getKey(), difference);
            }
            if (known != out) {
                for (var entry : known) addSaturated(out, entry.getKey(), entry.getLongValue());
            }
        }
        return true;
    }

    private static IndexedStorageCell indexedCell(Source source) {
        if (!supported(source.kind())) return null;
        MEStorage leaf = source.physical();
        var cell = leaf.getClass() == DriveWatcher.class ? ((DriveWatcher) leaf).getCell() : leaf;
        return cell instanceof IndexedStorageCell indexed ? indexed : null;
    }

    private boolean anyVisible(Source source, AEKey key) {
        for (MEStorage view : source.views()) {
            if (visibility.visible(view, key) &&
                    (view.getClass() != DriveWatcher.class || ((MEInventoryPolicyView) view).gtlcore$isAvailable(key)))
                return true;
        }
        return false;
    }

    void forEachAmount(Source source, Set<AEKey> wanted, ObjLongConsumer<AEKey> sink) {
        if (wanted != null && wanted.size() > 1) {
            IndexedStorageCell cell = indexedCell(source);
            if (cell != null && cell.gtlcore$forEachRequested(wanted, allVisible ? sink : (key, value) -> {
                if (anyVisible(source, key)) sink.accept(key, value);
            })) return;
        }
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
        if (wanted == null || allVisible && wanted.size() > 1 && !(leaf instanceof StorageKeyAmount) &&
                !(leaf instanceof DriveWatcher drive && drive.getCell() instanceof StorageKeyAmount)) {
            KeyCounter view = new KeyCounter();
            leaf.getAvailableStacks(view);
            if (wanted != null && wanted.size() <= view.size()) {
                for (AEKey key : wanted) {
                    long value = view.get(key);
                    if (value > 0) sink.accept(key, viewValue(source.kind(), value));
                }
                return;
            }
            for (var entry : view) {
                AEKey key = entry.getKey();
                if (entry.getLongValue() > 0 && (wanted == null || wanted.contains(key)) &&
                        (allVisible || visibility.visible(leaf, key))) {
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
        KeyCounter target;
        if (TerminalDisplayRead.tracks(out) || TerminalDisplayRead.dense(out) != null) {
            target = out;
        } else {
            if (scratch == null) scratch = new KeyCounter();
            else scratch.clear();
            target = scratch;
        }
        if (allVisible || visibility.unfiltered(watcher)) {
            if (tracksPrecise && !(watcher.getCell() instanceof InfinityCellInventory) &&
                    !(watcher.getCell() instanceof FastInfinityCellInventory))
                return false;
            watcher.getAvailableStacks(target);
        } else {
            // Filter at the cell's index only for a native drive without its own display filter.
            if (watcher.getClass() != DriveWatcher.class ||
                    ((MEInventoryHandlerDisplayAccessor) watcher).gtlcore$filtersDisplayContents())
                return false;
            if (watcher.getCell() instanceof FastInfinityCellInventory cell) {
                cell.getAvailableStacks(target, key -> visibility.visible(watcher, key));
            } else if (watcher.getCell() instanceof InfinityCellInventory cell) {
                cell.getAvailableStacks(target, key -> visibility.visible(watcher, key));
            } else return false;
        }
        if (target != out) {
            for (var entry : target) addSaturated(out, entry.getKey(), entry.getLongValue());
        }
        return true;
    }

    private static boolean supported(SourceKind kind) {
        return kind == SourceKind.FINITE || kind == SourceKind.INFINITE || kind == SourceKind.INFINITE_EXACT;
    }

    private static void addSaturated(KeyCounter out, AEKey key, long value) {
        if (value <= 0) return;
        if (TerminalDisplayRead.tracks(out) || TerminalDisplayRead.dense(out) != null) {
            out.add(key, value);
            return;
        }
        long previous = out.get(key);
        if (previous > Long.MAX_VALUE - value) out.set(key, Long.MAX_VALUE);
        else out.add(key, value);
    }

    private static void addPrecise(KeyCounter out, PreciseStorageAmount precise, AEKey key, long value) {
        if (value == Long.MAX_VALUE) {
            BigInteger exact = precise.getExactStoredAmount(key);
            if (exact.signum() > 0 && TerminalDisplayRead.tracks(out)) {
                TerminalDisplayRead.addExact(out, key, exact);
                return;
            }
        }
        addSaturated(out, key, value);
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
