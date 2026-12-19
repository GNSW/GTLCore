package org.gtlcore.gtlcore.integration.ae2.storage;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.utils.StorageManager;

import net.minecraft.Util;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import com.google.common.collect.MapMaker;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/** One writer per world. Only mounted cells and unfinished writes retain their contents. */
public final class FastCellStore implements AutoCloseable {

    private static final int KEYS_PER_BATCH = 4096;
    private final Path directory;
    private final StorageManager legacy;
    private final Thread owner = Thread.currentThread();

    private final AtomicBoolean warnedWrite = new AtomicBoolean();
    private volatile boolean closed;
    private final Map<UUID, Disk> mounted = new MapMaker().weakValues().makeMap();
    private final Set<UUID> unreadable = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final FastCellCheckpoint checkpoint;
    private final CompletableFuture<Void> initialized;
    private final Set<Disk> staged = new HashSet<>();
    private boolean publishing;
    // Only the first player may publish the batch. Keep later logout saves in order,
    // coalescing newer snapshots without retaining player instances or Mixin callbacks.
    private final Map<Path, PlayerSave> deferredPlayers = new LinkedHashMap<>();
    private PlayerSave publishedPlayer;
    private volatile boolean transfersPaused;
    private boolean savingPlayer;
    private final Set<Disk> pending = new HashSet<>();
    private final ConcurrentLinkedQueue<Disk> completedReads = new ConcurrentLinkedQueue<>();
    private final ExecutorService reader = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "GTLCore fast cell reads");
        thread.setDaemon(true);
        return thread;
    });
    final FastCellMounts mounts = new FastCellMounts();
    private final ExecutorService writer = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "GTLCore fast cell IO");
        thread.setDaemon(true);
        return thread;
    });

    public FastCellStore(Path world, StorageManager legacy) {
        this.directory = world.resolve("data/gtlcore/fast_infinity_cells");
        this.legacy = legacy;
        checkpoint = new FastCellCheckpoint(directory);
        initialized = CompletableFuture.runAsync(() -> {
            try {
                checkpoint.open(false);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }, writer);
        initialized.whenComplete((ignored, error) -> {
            if (error != null) GTLCore.LOGGER.error("Cannot recover fast cell checkpoint in {}. Refusing all fast cell access.", directory, error);
        });
    }

    static FastCellStore current() {
        FastCellStore store = session();
        return store != null && store.isOwner() ? store : null;
    }

    static FastCellStore session() {
        FastCellStore store = GTLCore.STORAGE_INSTANCE.fastCells();
        return store != null && !store.closed ? store : null;
    }

    boolean isOwner() {
        return Thread.currentThread() == owner;
    }

    boolean isCurrent() {
        return !closed && GTLCore.STORAGE_INSTANCE.fastCells() == this;
    }

    boolean transfersPaused() {
        // Never pair an earlier player snapshot with transfers made after its save failed.
        return transfersPaused;
    }

    void warnWorker() {
        if (warnedWrite.compareAndSet(false, true)) {
            GTLCore.LOGGER.warn("Refusing fast cell mutation on thread {}. Modify cells on the server thread.",
                    Thread.currentThread().getName(), new IllegalStateException("Fast cell caller"));
        }
    }

    // Coalesce duplicate wrappers before starting any IO. Never hold this lock while
    // waiting for the reader, running a third-party codec or performing a save.
    synchronized Disk prefetch(UUID id) {
        if (closed || unreadable.contains(id)) return null;
        Disk disk = mounted.get(id);
        if (disk == null) {
            disk = new Disk(id);
            Disk loading = disk;
            disk.reading = initialized.thenApplyAsync(ignored -> loading.read(), reader);
            mounted.put(id, disk);
            disk.reading.whenComplete((result, error) -> completedReads.add(loading));
        }
        return disk;
    }

    Disk open(UUID id) {
        Disk disk = prefetch(id);
        return disk == null ? null : disk.awaitReady();
    }

    Disk create() {
        try {
            initialized.join();
        } catch (RuntimeException error) {
            return null;
        }
        UUID id;
        do {
            id = UUID.randomUUID();
        } while (mounted.containsKey(id) || unreadable.contains(id) || legacy.fastDisk(id) != null || checkpoint.retired(id));
        Disk disk = new Disk(id);
        disk.ready = true;
        mounted.put(disk.id, disk);
        return disk;
    }

    final class Disk {

        private volatile CompletableFuture<List<FastCellFile.Change>> reading;
        private final CompletableFuture<Void> decoded = new CompletableFuture<>();
        private volatile boolean ready;
        private boolean decoding;
        private int decodedKeys;

        final UUID id;
        final IntArrayTag idTag;
        final FastCellContents contents = new FastCellContents();
        final FastCellFile file;
        private CompletableFuture<Void> writing;
        private volatile FastInfinityCellInventory active;
        private final Set<FastInfinityCellInventory> holders = new LinkedHashSet<>();
        volatile boolean retired;
        volatile boolean failed;
        boolean transferring;

        Disk(UUID id) {
            this.id = id;
            this.idTag = NbtUtils.createUUID(id);
            this.file = new FastCellFile(directory.resolve(id + ".gfc"));
        }

        // Only AE2's built-in item/fluid codecs run here. Addon codecs and the legacy
        // manager stay on the owner thread. No partially decoded inventory is visible.
        private List<FastCellFile.Change> read() {
            try {
                if (checkpoint.retired(id)) {
                    retired = true;
                } else {
                    var records = file.read().values();
                    var items = AEKeyType.items().getId().toString();
                    var fluids = AEKeyType.fluids().getId().toString();
                    List<FastCellFile.Change> custom = null;
                    for (var record : records) {
                        String channel = record.key().getString("#c");
                        if (channel.equals(items)) contents.restore(record.id(), AEItemKey.fromTag(record.key()), record.amount());
                        else if (channel.equals(fluids)) contents.restore(record.id(), AEFluidKey.fromTag(record.key()), record.amount());
                        else {
                            if (custom == null) custom = new ArrayList<>();
                            custom.add(record);
                        }
                    }
                    if (custom != null) return custom;
                    retired = contents.size() == 0;
                }
                ready = true;
                return List.of();
            } catch (NoSuchFileException missing) {
                return null;
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }

        private void finishRead(long deadline) {
            if (reading == null || decoding) return;
            decoding = true;
            try {
                var custom = reading.join();
                var old = legacy.fastDisk(id);
                if (custom == null) {
                    if (old == null) throw new NoSuchFileException(id + ".gfc");
                    contents.migrate(old, AEKey::fromTagGeneric);
                } else {
                    while (decodedKeys < custom.size()) {
                        var record = custom.get(decodedKeys++);
                        contents.restore(record.id(), AEKey.fromTagGeneric(record.key()), record.amount());
                        if (deadline != 0 && (decodedKeys & 31) == 0 && System.nanoTime() >= deadline) {
                            completedReads.add(this);
                            return;
                        }
                    }
                    if (old != null) legacy.removeDisk(id);
                }
                if (contents.size() == 0) retire();
                if (contents.changed()) dirty();
                ready = true;
            } catch (IOException | RuntimeException error) {
                unreadable.add(id);
                GTLCore.LOGGER.error("Cannot read fast cell {}. Refusing to overwrite it.", id, error);
            } finally {
                decoding = false;
            }
            reading = null;
            decoded.complete(null);
        }

        private void cancelRead() {
            var task = reading;
            if (task != null) {
                task.cancel(false);
                decoded.cancel(false);
            }
        }

        Disk awaitReady() {
            if (isOwner()) {
                if (reading != null) finishRead(0);
            } else if (!ready) {
                var task = reading;
                if (task != null) {
                    // Built-in keys only depend on the independent reader. Never wait
                    // indefinitely on an owner that could itself be joining a worker.
                    try {
                        task.get(30, TimeUnit.SECONDS);
                        if (!ready) decoded.get(5, TimeUnit.SECONDS);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new CancellationException("Fast cell read interrupted");
                    } catch (TimeoutException timeout) {
                        throw new CancellationException("Fast cell load pending. Retry the calculation.");
                    } catch (ExecutionException failure) {
                        return null;
                    }
                }
            }
            return ready && isCurrent() ? this : null;
        }

        boolean loading() {
            return !ready && reading != null;
        }

        void dirty() {
            pending.add(this);
        }

        // Distinct wrappers (even on different grids) must not expose two copies of one UUID.
        boolean access(FastInfinityCellInventory inventory) {
            if (!ready || retired || !isCurrent()) return false;
            var holder = active;
            return holder == null || holder == inventory;
        }

        void claim(FastInfinityCellInventory inventory) {
            if (retired) return;
            holders.add(inventory);
            if (active == null) active = inventory;
        }

        void release(FastInfinityCellInventory inventory) {
            holders.remove(inventory);
            if (active == inventory) active = holders.isEmpty() ? null : holders.iterator().next();
        }

        void retire() {
            retired = true;
            active = null;
            holders.clear();
        }

        boolean blank() {
            return retired && !failed && isCurrent();
        }

        private void finish() {
            if (writing == null) return;
            try {
                writing.join();
                failed = false;
                staged.add(this);
            } catch (RuntimeException error) {
                failed(error);
            } finally {
                writing = null;
            }
        }

        private void failed(RuntimeException error) {
            if (!failed) GTLCore.LOGGER.error("Cannot save fast cell {}. Retaining changes for retry.", id, error);
            failed = true;
            contents.retrySnapshot();
        }

        private void submit(int limit) {
            try {
                boolean snapshot = contents.needsSnapshot();
                var changes = contents.drain(limit);
                // A partial batch has no authoritative live count until the last batch commits.
                int size = contents.changed() ? -1 : contents.size();
                if (changes.isEmpty() && size != 0) return;
                writing = CompletableFuture.runAsync(() -> {
                    try {
                        file.stage(id, changes, size, snapshot);
                    } catch (IOException error) {
                        throw new UncheckedIOException(error);
                    }
                }, writer);
            } catch (RuntimeException error) {
                failed(error);
            }
        }
    }

    /** One outstanding batch per disk. Repeated updates coalesce while a slow write is pending. */
    public void tick(int tick) {
        long deadline = System.nanoTime() + 1_000_000L;
        for (int i = 0; i < 64 && System.nanoTime() < deadline; i++) {
            Disk disk = completedReads.poll();
            if (disk == null) break;
            disk.finishRead(deadline);
        }
        if (publishing || transfersPaused) {
            if (tick % 200 == 0) retryPlayerSave();
            return;
        }
        if (tick % 5 != 0 || pending.isEmpty()) return;
        submitReady(KEYS_PER_BATCH, tick % 200 == 0);
    }

    public void prepareSave() {
        if (!publishing && !transfersPaused) submitReady(KEYS_PER_BATCH, true);
    }

    private void submitReady(int limit, boolean retry) {
        for (var it = pending.iterator(); it.hasNext();) {
            Disk disk = it.next();
            if (disk.writing != null && !disk.writing.isDone()) continue;
            disk.finish();
            if (!disk.contents.changed()) it.remove();
            else if (!disk.failed || retry) disk.submit(limit);
        }
    }

    public void chunkSaving(CompoundTag chunk) {
        if (!isOwner() || pending.isEmpty() && staged.isEmpty()) return;
        // AEBaseInvBlockEntity saves slots as inv.itemN, vanilla containers use Items.
        // Never turn unrelated chunk generation into synchronous fast cell writes.
        if (!(chunk.get("block_entities") instanceof ListTag blocks)) return;
        for (var tag : blocks) {
            if (!(tag instanceof CompoundTag block)) continue;
            if (block.get("inv") instanceof CompoundTag slots) {
                for (var name : slots.getAllKeys()) {
                    if (slots.get(name) instanceof CompoundTag slot && needsCheckpoint(slot)) {
                        flush();
                        return;
                    }
                }
            }
            if (block.get("Items") instanceof ListTag items) {
                for (var item : items) {
                    if (item instanceof CompoundTag slot && needsCheckpoint(slot)) {
                        flush();
                        return;
                    }
                }
            }
        }
    }

    private boolean needsCheckpoint(CompoundTag slot) {
        if (!"gtlcore:fast_infinity_cell".equals(slot.getString("id"))) return false;
        if (!(slot.get("tag") instanceof CompoundTag data) || !data.hasUUID("diskuuid")) {
            // A drained cell no longer carries its old UUID.
            return pending.stream().anyMatch(disk -> disk.retired) || staged.stream().anyMatch(disk -> disk.retired);
        }
        Disk disk = mounted.get(data.getUUID("diskuuid"));
        return disk != null && (pending.contains(disk) || staged.contains(disk));
    }

    public void flush() {
        if (savingPlayer) return;
        // An existing manifest can be replayed safely. Only the original player
        // may authorize a new manifest if the replacement never took place.
        if (publishing && !commit()) return;
        if (!transfersPaused && stageAll()) commit();
    }

    // A caller without a vanilla backup path owns its own temp file and retries.
    private record PlayerSave(Path target, Path temp, Path backup) {

        void replace() {
            Util.safeReplaceFile(target.toFile(), temp.toFile(), backup.toFile());
        }

        void discardTemp() {
            if (backup == null) return;
            try {
                Files.deleteIfExists(temp);
            } catch (IOException error) {
                GTLCore.LOGGER.warn("Could not remove obsolete player temp file {}", temp, error);
            }
        }
    }

    private void completed(PlayerSave save) {
        // A newer logout snapshot may have arrived during a failed replay.
        if (deferredPlayers.get(save.target) == save) deferredPlayers.remove(save.target);
        transfersPaused = !deferredPlayers.isEmpty();
    }

    private void retryPlayerSave() {
        if (publishing) {
            commit();
            if (publishing) return;
        }
        while (!deferredPlayers.isEmpty()) {
            var save = deferredPlayers.values().iterator().next();
            if (save.backup == null || !Files.isRegularFile(save.temp)) return;
            try {
                if (!savePlayer(save, save::replace)) return;
            } catch (RuntimeException error) {
                GTLCore.LOGGER.error("Cannot retry fast cell checkpoint for {}", save.target, error);
                return;
            }
        }
    }

    private boolean canAccessPlayerFiles() {
        if (initialized.isDone() && !initialized.isCompletedExceptionally()) return true;
        try {
            initialized.join();
            return true;
        } catch (RuntimeException error) {
            return !checkpoint.hasPendingPlayer();
        }
    }

    // Serialization and temp-file creation can fail before safeReplaceFile is
    // reached. A world save must then wait for a complete player snapshot too.
    public void playerSerializationFailed(UUID id) {
        if (!isOwner() || !isCurrent() || savingPlayer || pending.isEmpty() && staged.isEmpty()) return;
        Path player = checkpoint.playerPath(id);
        if (deferredPlayers.putIfAbsent(player, new PlayerSave(player, null, null)) == null) {
            transfersPaused = true;
            GTLCore.LOGGER.error("Fast cells need a new player save for {} before the batch can commit.", id);
        }
    }

    // A logout save can fail too. Do not load an old inventory into a session
    // whose cells already reflect this player's uncommitted transfers.
    public void beforePlayerLoad(UUID id) {
        if (!canAccessPlayerFiles()) throw new IllegalStateException("Unresolved fast cell player manifest");
        if (!transfersPaused) return;
        if (!isOwner()) throw new IllegalStateException("Cannot resolve fast cell saves off the server thread");
        Path player = checkpoint.playerPath(id);
        if (!deferredPlayers.containsKey(player)) return;
        if (!savingPlayer) retryPlayerSave();
        if (deferredPlayers.containsKey(player)) throw new IllegalStateException("Unresolved fast cell save for " + id);
    }

    public boolean savePlayer(Path player, Path replacement, Runnable replace) {
        return savePlayer(player, replacement, null, replace);
    }

    /**
     * Bind the batch to vanilla's serialized file. A supplied backup path transfers
     * ownership of the temporary file so an interrupted logout can also be retried.
     * Return false to abort vanilla's save event when the pair did not commit.
     */
    public boolean savePlayer(Path player, Path replacement, Path backup, Runnable replace) {
        if (!isCurrent()) {
            replace.run();
            return true;
        }
        if (!isOwner() || savingPlayer || !canAccessPlayerFiles()) {
            if (!isOwner()) warnWorker();
            new PlayerSave(player, replacement, backup).discardTemp();
            return false;
        }
        if (publishing) commit();
        if (!transfersPaused && pending.isEmpty() && staged.isEmpty()) {
            replace.run();
            return true;
        }
        var save = new PlayerSave(player.toAbsolutePath().normalize(), replacement, backup);
        if (backup == null && (publishing || transfersPaused && !deferredPlayers.values().iterator().next().target.equals(save.target))) return false;
        var previous = deferredPlayers.put(save.target, save);
        transfersPaused = true;
        if (previous != null && !save.temp.equals(previous.temp)) previous.discardTemp();
        if (publishing || deferredPlayers.values().iterator().next() != save) return false;
        boolean applied = savePlayer(save, replace);
        if (applied && transfersPaused) retryPlayerSave();
        return applied;
    }

    private boolean savePlayer(PlayerSave save, Runnable replace) {
        savingPlayer = true;
        try {
            if (!stageAll()) return false;
            if (staged.isEmpty()) {
                // Later players can now complete their own saves. Vanilla may
                // return without moving the file, so keep a failed one queued.
                replace.run();
                if (save.backup != null && (!Files.notExists(save.temp) || !Files.isRegularFile(save.target))) return false;
                completed(save);
                return true;
            }
            try {
                prepareCommit(save);
            } catch (RuntimeException error) {
                commitFailed(error);
                return false;
            }
            boolean applied;
            try {
                replace.run();
            } finally {
                // Vanilla may silently restore the old file, or throw after the move.
                applied = commit();
            }
            return applied;
        } finally {
            savingPlayer = false;
            if (deferredPlayers.get(save.target) == save)
                GTLCore.LOGGER.error("Fast cell transfers are suspended until the checkpoint for {} succeeds.", save.target);
        }
    }

    private boolean stageAll() {
        if (pending.isEmpty()) return true;
        // Only batches already in flight on entry can have newer changes behind them.
        // Never spin on a failed write or serialize a failing snapshot twice per save.
        var inFlight = new ArrayList<Disk>();
        for (Disk disk : pending) {
            if (disk.writing != null) inFlight.add(disk);
            else if (disk.contents.changed()) disk.submit(Integer.MAX_VALUE);
        }
        for (Disk disk : inFlight) {
            disk.finish();
            if (disk.contents.changed()) disk.submit(Integer.MAX_VALUE);
        }
        pending.removeIf(disk -> {
            disk.finish();
            return !disk.contents.changed();
        });
        if (!pending.isEmpty()) {
            GTLCore.LOGGER.error("{} fast cell(s) could not be saved to {}. Deferring the whole checkpoint.", pending.size(), directory);
            return false;
        }
        return true;
    }

    private void prepareCommit(PlayerSave save) {
        var entries = staged.stream().map(disk -> disk.file.staged()).toList();
        CompletableFuture.runAsync(() -> {
            try {
                if (save == null) checkpoint.prepare(entries);
                else checkpoint.prepare(entries, save.target, save.temp);
                publishedPlayer = save;
                publishing = true;
                if (save != null) checkpoint.forceDirectory();
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }, writer).join();
    }

    private void commitFailed(RuntimeException error) {
        for (Disk disk : staged) {
            disk.failed = true;
            if (!publishing) {
                disk.contents.retrySnapshot();
                disk.dirty();
            }
        }
        GTLCore.LOGGER.error("Cannot publish fast cell save in {}. Retaining the batch for retry.", directory, error);
    }

    private boolean commit() {
        if (staged.isEmpty()) return true;
        try {
            if (!publishing) prepareCommit(null);
            boolean applied = CompletableFuture.supplyAsync(() -> {
                try {
                    return checkpoint.recover();
                } catch (IOException error) {
                    throw new UncheckedIOException(error);
                }
            }, writer).join();
            if (!applied) {
                publishing = false;
                publishedPlayer = null;
                GTLCore.LOGGER.warn("Player file was not replaced. Fast cell changes will be retried on the next save.");
                return false;
            }
        } catch (RuntimeException error) {
            commitFailed(error);
            return false;
        }
        for (Disk disk : staged) {
            disk.file.committed();
            disk.failed = false;
            if (legacy.fastDisk(disk.id) != null) legacy.removeDisk(disk.id);
        }
        staged.clear();
        publishing = false;
        if (publishedPlayer != null) {
            completed(publishedPlayer);
            publishedPlayer = null;
        }
        return true;
    }

    @Override
    public void close() {
        if (closed) return;
        if (transfersPaused) retryPlayerSave();
        closed = true;
        flush();
        for (var save : deferredPlayers.values()) {
            GTLCore.LOGGER.error("Closing with an incomplete fast cell checkpoint for {}. Only published changes can be recovered.", save.target);
            if (!publishing) save.discardTemp();
        }
        deferredPlayers.clear();
        for (Disk disk : mounted.values()) disk.cancelRead();
        reader.shutdownNow();
        completedReads.clear();
        mounts.clear();
        mounted.clear();
        writer.shutdown();
        initialized.handle((ignored, failure) -> null).join();
    }
}
