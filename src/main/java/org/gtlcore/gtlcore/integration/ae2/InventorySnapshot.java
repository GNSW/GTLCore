package org.gtlcore.gtlcore.integration.ae2;

import org.gtlcore.gtlcore.integration.ae2.crafting.compiled.MaxFastFingerprint;

import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongConsumer;
import java.util.function.ObjLongConsumer;
import java.util.function.Predicate;

/** An immutable inventory version. Only workers build or wait for its fuzzy index. */
public final class InventorySnapshot {

    public static final InventorySnapshot EMPTY = new InventorySnapshot(new State(null, null, new KeyCounter()), 0);
    private static final ThreadPoolExecutor COMPACTOR = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(256), task -> {
                Thread thread = new Thread(task, "GTL inventory snapshots");
                thread.setDaemon(true);
                thread.setPriority(Thread.NORM_PRIORITY - 1);
                return thread;
            });

    private volatile State state;
    private final int depth;

    private InventorySnapshot(State state, int depth) {
        this.state = state;
        this.depth = depth;
    }

    public long get(AEKey key) {
        return index().get(key);
    }

    public List<AEKey> findFuzzy(AEKey key) {
        var entries = index().findFuzzy(key, FuzzyMode.IGNORE_ALL);
        var keys = new ArrayList<AEKey>(entries.size());
        for (var entry : entries) keys.add(entry.getKey());
        return keys;
    }

    public MaxFastFingerprint.Result fingerprint() {
        return MaxFastFingerprint.ofKeyCounter(index());
    }

    /** Never called by publication or request construction on the server thread. */
    public void prepare() {
        index();
    }

    /** Compatibility for storage services without incremental snapshot publication. */
    public static InventorySnapshot copyOf(KeyCounter source) {
        var copy = new KeyCounter();
        copy.addAll(source);
        return new InventorySnapshot(new State(null, null, copy), 0);
    }

    /**
     * A bounded cursor over immutable absolute updates, newest first. The first
     * occurrence of each key wins, including zero quantities (removals). This
     * does not build an index, acquire a worker's monitor, or traverse inventory
     * when constructed on the server thread.
     */
    public Cursor cursor() {
        return new Cursor(state);
    }

    /**
     * A negative result proves that all intervening changes were unrelated.
     * Compaction, a different history or a large delta requires ordinary revalidation.
     * Never build an index or wait for compaction on the server thread.
     */
    public boolean mayHaveChangesSince(InventorySnapshot previous, Predicate<AEKey> relevant) {
        int remaining = 512;
        for (InventorySnapshot version = this; version != previous;) {
            State current = version.state;
            Changes delta = current.changes;
            if (delta == null || delta.size > remaining) return true;
            for (int i = 0; i < delta.size; i++)
                if (relevant.test(delta.keys.get(i / Changes.CHUNK_SIZE)[i % Changes.CHUNK_SIZE])) return true;
            remaining -= delta.size;
            version = current.parent;
        }
        return false;
    }

    /** A request visits the published deltas once and only indexes base buckets for its own templates. */
    public Families families() {
        return families(family -> true);
    }

    /** Only use a filter when the full set of requested families is already known. */
    public Families families(Predicate<Object> include) {
        return new Families(state, include);
    }

    public static final class Families {

        private State base;
        private int remaining;
        private final Predicate<Object> include;
        private Map<Object, Map<AEKey, Long>> overlay = new HashMap<>();
        private long reserved;
        private Iterator<Map.Entry<AEKey, Long>> updates;
        private Iterator<? extends it.unimi.dsi.fastutil.objects.Object2LongMap.Entry<AEKey>> indexed;
        private Map<AEKey, Long> changed;

        private Families(State start, Predicate<Object> include) {
            this.include = include;
            move(start);
        }

        private void move(State state) {
            base = state;
            remaining = base.changes == null ? 0 : base.changes.size;
        }

        /** Newest update wins, including a removal. Never wait on an index built by a worker. */
        public boolean prepare(LongConsumer reserve) {
            if (base.index != null) return true;
            if (remaining == 0) {
                move(base.parent.state);
                return false;
            }
            int offset = --remaining;
            int chunk = offset / Changes.CHUNK_SIZE;
            int slot = offset % Changes.CHUNK_SIZE;
            AEKey key = base.changes.keys.get(chunk)[slot];
            Object family = key.getPrimaryKey();
            if (!include.test(family)) return false;
            var bucket = overlay.get(family);
            if (bucket == null) {
                charge(reserve, 144);
                overlay.put(family, bucket = new LinkedHashMap<>());
            }
            if (!bucket.containsKey(key)) {
                charge(reserve, 96);
                bucket.put(key, base.changes.amounts.get(chunk)[slot]);
            }
            return false;
        }

        public void begin(AEKey template) {
            if (base.index == null) throw new IllegalStateException("Unprepared inventory families");
            if (!include.test(template.getPrimaryKey())) throw new IllegalArgumentException("Excluded inventory family");
            changed = overlay.getOrDefault(template.getPrimaryKey(), Map.of());
            updates = changed.entrySet().iterator();
            indexed = base.index.findFuzzy(template, FuzzyMode.IGNORE_ALL).iterator();
        }

        /** Process one identity or tombstone. All iterators belong to this frozen view. */
        public boolean step(ObjLongConsumer<AEKey> visitor) {
            if (updates.hasNext()) {
                var entry = updates.next();
                if (entry.getValue() > 0) visitor.accept(entry.getKey(), entry.getValue());
                return false;
            }
            if (indexed.hasNext()) {
                var entry = indexed.next();
                if (entry.getLongValue() > 0 && !changed.containsKey(entry.getKey()))
                    visitor.accept(entry.getKey(), entry.getLongValue());
                return false;
            }
            return true;
        }

        private void charge(LongConsumer reserve, long bytes) {
            reserve.accept(bytes);
            reserved += bytes;
        }

        /** Drop the temporary overlay in constant time, including partially prepared buckets. */
        public void release(LongConsumer release) {
            if (reserved != 0) release.accept(reserved);
            reserved = 0;
            base = null;
            overlay = null;
            changed = null;
            updates = null;
            indexed = null;
        }
    }

    public static final class Cursor {

        private State current;
        private int remaining;
        private Iterator<? extends it.unimi.dsi.fastutil.objects.Object2LongMap.Entry<AEKey>> entries;

        private Cursor(State current) {
            moveTo(current);
        }

        private void moveTo(State state) {
            current = state;
            remaining = state.changes == null ? 0 : state.changes.size;
            entries = null;
        }

        /** Visits at most one update or version boundary; true means exhausted. */
        public boolean step(ObjLongConsumer<AEKey> visitor) {
            if (current == null) return true;
            if (current.index != null) {
                if (entries == null) entries = current.index.iterator();
                if (entries.hasNext()) {
                    var entry = entries.next();
                    visitor.accept(entry.getKey(), entry.getLongValue());
                    return false;
                }
                current = null;
                entries = null;
                return true;
            }
            if (remaining > 0) {
                int offset = --remaining;
                Changes changes = current.changes;
                visitor.accept(changes.keys.get(offset / Changes.CHUNK_SIZE)[offset % Changes.CHUNK_SIZE],
                        changes.amounts.get(offset / Changes.CHUNK_SIZE)[offset % Changes.CHUNK_SIZE]);
            } else {
                // A concurrent compaction may replace this parent's state, but
                // both representations describe exactly the same version.
                moveTo(current.parent.state);
            }
            return false;
        }
    }

    private KeyCounter index() {
        State ready = state;
        if (ready.index != null) return ready.index;
        synchronized (this) {
            ready = state;
            if (ready.index != null) return ready.index;
            var changes = new ArrayList<Changes>();
            State cursor = ready;
            while (cursor.index == null) {
                changes.add(cursor.changes);
                cursor = cursor.parent.state;
            }
            var result = new KeyCounter();
            result.addAll(cursor.index);
            for (int i = changes.size() - 1; i >= 0; i--) {
                changes.get(i).forEach((key, amount) -> {
                    if (amount > 0) result.set(key, amount);
                    else result.remove(key);
                });
            }
            // Publish the complete index and release the history in one write.
            // Readers already traversing that history own their local references.
            state = new State(null, null, result);
            return result;
        }
    }

    private record State(InventorySnapshot parent, Changes changes, KeyCounter index) {}

    /** Append-only while AE computes its existing delta; ownership transfers at publication. */
    public static final class Changes {

        private static final int CHUNK_SIZE = 64;
        private final List<AEKey[]> keys = new ArrayList<>();
        private final List<long[]> amounts = new ArrayList<>();
        private int size;
        private boolean sealed;

        public void add(AEKey key, long amount) {
            if (sealed) throw new IllegalStateException("Published inventory delta is immutable");
            int offset = size % CHUNK_SIZE;
            if (offset == 0) {
                keys.add(new AEKey[CHUNK_SIZE]);
                amounts.add(new long[CHUNK_SIZE]);
            }
            keys.get(size / CHUNK_SIZE)[offset] = key;
            amounts.get(size / CHUNK_SIZE)[offset] = amount;
            size++;
        }

        public void forEach(ObjLongConsumer<AEKey> action) {
            for (int chunk = 0, remaining = size; remaining > 0; chunk++, remaining -= CHUNK_SIZE) {
                AEKey[] chunkKeys = keys.get(chunk);
                long[] chunkAmounts = amounts.get(chunk);
                for (int i = 0, end = Math.min(remaining, CHUNK_SIZE); i < end; i++)
                    action.accept(chunkKeys[i], chunkAmounts[i]);
            }
        }
    }

    /** Server-owned publication; background compaction never locks the publisher. */
    public static final class Publisher {

        private volatile InventorySnapshot current = EMPTY;
        private final AtomicBoolean compacting = new AtomicBoolean();

        public InventorySnapshot current() {
            return current;
        }

        public void publish(Changes changes) {
            changes.sealed = true;
            if (changes.size != 0) {
                InventorySnapshot previous = current;
                int depth = previous.state.index == null ? previous.depth + 1 : 1;
                current = new InventorySnapshot(new State(previous, changes, null), depth);
            }
            scheduleCompaction();
        }

        private void scheduleCompaction() {
            if (!needsCompaction(current) || !compacting.compareAndSet(false, true)) return;
            try {
                COMPACTOR.execute(() -> {
                    boolean completed = false;
                    try {
                        current.prepare();
                        completed = true;
                    } finally {
                        compacting.set(false);
                        // Coalesce updates arriving while this version was built.
                        if (completed) scheduleCompaction();
                    }
                });
            } catch (RejectedExecutionException ignored) {
                // A saturated maintenance queue must never make the server copy
                // inventory or wait. The next publication retries; workers can
                // always materialize their own version independently.
                compacting.set(false);
            }
        }

        private static boolean needsCompaction(InventorySnapshot snapshot) {
            State state = snapshot.state;
            return state.index == null && (snapshot.depth >= 16 || state.changes.size >= 4096);
        }
    }
}
