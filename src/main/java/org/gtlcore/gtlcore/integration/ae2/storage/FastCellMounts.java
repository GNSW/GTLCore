package org.gtlcore.gtlcore.integration.ae2.storage;

import org.gtlcore.gtlcore.integration.ae2.throughput.ThroughputStorageView;

import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.me.storage.DriveWatcher;
import appeng.me.storage.NetworkStorage;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Server-thread ownership follows each physical mount, including changes to a live delegate. */
public final class FastCellMounts {

    private static final ThreadLocal<Listing> LISTING = new ThreadLocal<>();
    private final Map<MEStorage, Binding> roots = new IdentityHashMap<>();
    private final Map<MEStorage, Set<Binding>> observers = new IdentityHashMap<>();
    private Binding visiting;

    private static final class Listing {

        Map<KeyCounter, Set<FastCellStore.Disk>> seen;
        int depth;
    }

    public static void beginListing() {
        var listing = LISTING.get();
        if (listing == null) LISTING.set(listing = new Listing());
        listing.depth++;
    }

    public static void endListing() {
        if (--LISTING.get().depth == 0) LISTING.remove();
    }

    // Share visits across nested networks, but never suppress a separate filtered view.
    static boolean firstVisit(KeyCounter out, FastCellStore.Disk disk) {
        var listing = LISTING.get();
        if (listing == null) return true;
        if (listing.seen == null) listing.seen = new IdentityHashMap<>();
        return listing.seen.computeIfAbsent(out, ignored -> identities()).add(disk);
    }

    private static <T> Set<T> identities() {
        return Collections.newSetFromMap(new IdentityHashMap<>(2));
    }

    private final class Binding {

        final MEStorage root;
        final Map<MEStorage, Integer> grids = new IdentityHashMap<>(1);
        final Set<MEStorage> views = identities();
        final Set<FastInfinityCellInventory> cells = identities();

        Binding(MEStorage root) {
            this.root = root;
        }

        void attach(FastInfinityCellInventory cell) {
            if (cells.add(cell)) cell.mount();
        }

        void forgetViews() {
            for (var view : views) {
                var bindings = observers.get(view);
                bindings.remove(this);
                if (bindings.isEmpty()) observers.remove(view);
            }
            views.clear();
        }

        void detach() {
            for (var cell : cells) cell.unmount();
            cells.clear();
            forgetViews();
        }

        void scan() {
            // Updating an unrelated delegate must not temporarily hand the UUID to a copy.
            forgetViews();
            Set<FastInfinityCellInventory> removed = identities();
            removed.addAll(cells);
            var queue = new ArrayDeque<MEStorage>();
            queue.add(root);
            while (!queue.isEmpty()) {
                MEStorage node = queue.removeFirst();
                // A storage bus can point at another grid. Its drives have their own mounts.
                if (node instanceof NetworkStorage) continue;
                if (node instanceof FastInfinityCellInventory cell) {
                    removed.remove(cell);
                    attach(cell);
                } else if (views.add(node)) {
                    observers.computeIfAbsent(node, ignored -> identities()).add(this);
                    if (node instanceof DriveWatcher drive) {
                        queue.add(drive.getCell());
                        continue;
                    }
                    if (!(node instanceof ThroughputStorageView view)) continue;
                    var children = view.gtlcore$getChildStorages();
                    if (children != null) {
                        for (var child : children) if (child != null) queue.add(child);
                    }
                }
            }
            for (var cell : removed) {
                cells.remove(cell);
                cell.unmount();
            }
        }
    }

    public static void changed(MEStorage grid, MEStorage root, boolean mounted) {
        var store = FastCellStore.current();
        if (store == null || root == null || root instanceof NetworkStorage) return;
        // Native drive watchers have a fixed cell. Addon subclasses can still delegate dynamically.
        if (root.getClass() == DriveWatcher.class && !(((DriveWatcher) root).getCell() instanceof FastInfinityCellInventory)) return;
        FastCellMounts mounts = store.mounts;
        if (mounted) {
            Binding binding = mounts.roots.computeIfAbsent(root, mounts::newBinding);
            boolean first = binding.grids.isEmpty();
            binding.grids.merge(grid, 1, Integer::sum);
            if (first) binding.scan();
        } else {
            Binding binding = mounts.roots.get(root);
            if (binding == null) return;
            Integer count = binding.grids.remove(grid);
            if (count != null && count > 1) {
                int remaining = count - 1;
                // AE2 removes one occurrence from *each* priority bucket at once.
                if (grid instanceof ThroughputStorageView view && view.gtlcore$getPriorityStorages() != null) {
                    remaining = 0;
                    for (var bucket : view.gtlcore$getPriorityStorages().values()) {
                        for (var entry : bucket) if (entry == root) remaining++;
                    }
                }
                if (remaining > 0) binding.grids.put(grid, remaining);
            }
            if (binding.grids.isEmpty()) {
                mounts.roots.remove(root);
                binding.detach();
            }
        }
    }

    private Binding newBinding(MEStorage root) {
        return new Binding(root);
    }

    public static void childrenChanged(MEStorage view) {
        var store = FastCellStore.current();
        if (store == null) return;
        var bindings = store.mounts.observers.get(view);
        if (bindings == null) return;
        for (var binding : List.copyOf(bindings)) binding.scan();
    }

    // An addon may hide its delegate. Associate a cell on first actual network traversal,
    // without claiming standalone I/O-port or tooltip inventories as permanent owners.
    public static MEStorage enter(MEStorage root) {
        var store = FastCellStore.current();
        if (store == null) return null;
        var mounts = store.mounts;
        var previous = mounts.visiting;
        mounts.visiting = mounts.roots.get(root);
        if (mounts.visiting == null) {
            // The optimized storage graph calls the leaf directly, bypassing its parents.
            var parents = mounts.observers.get(root);
            if (parents != null) mounts.visiting = parents.iterator().next();
        }
        return previous == null ? null : previous.root;
    }

    public static void exit(MEStorage previous) {
        var store = FastCellStore.current();
        if (store != null) store.mounts.visiting = previous == null ? null : store.mounts.roots.get(previous);
    }

    void observed(FastInfinityCellInventory cell) {
        if (visiting != null) visiting.attach(cell);
    }

    void clear() {
        visiting = null;
        for (var binding : roots.values()) binding.detach();
        roots.clear();
        observers.clear();
    }
}
