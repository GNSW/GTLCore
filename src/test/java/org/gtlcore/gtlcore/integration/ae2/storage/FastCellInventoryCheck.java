package org.gtlcore.gtlcore.integration.ae2.storage;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.integration.ae2.FastInfinityCell;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.SourceRegistry;
import org.gtlcore.gtlcore.integration.ae2.throughput.ThroughputStorageView;
import org.gtlcore.gtlcore.utils.StorageManager;

import net.minecraft.Util;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.*;

import appeng.api.stacks.*;
import appeng.api.storage.MEStorage;
import appeng.me.storage.DriveWatcher;

import java.math.BigInteger;
import java.nio.file.*;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static appeng.api.config.Actionable.*;
import static org.gtlcore.gtlcore.integration.ae2.storage.FastCellCheck.*;
import static org.gtlcore.gtlcore.integration.ae2.storage.FastInfinityCellInventory.*;

/** Run in a fresh JVM. Uses the real AE2 item and fluid codecs with an isolated test registry. */
public final class FastCellInventoryCheck {

    static FastCellStore start(Path root) throws Exception {
        var manager = new StorageManager();
        var store = new FastCellStore(root, manager);
        var field = StorageManager.class.getDeclaredField("fastCells");
        field.setAccessible(true);
        field.set(manager, store);
        GTLCore.STORAGE_INSTANCE = manager;
        return store;
    }

    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        ((ForgeRegistry<?>) ForgeRegistries.ITEMS).unfreeze();
        ((net.minecraft.core.MappedRegistry<?>) net.minecraft.core.registries.BuiltInRegistries.ITEM).unfreeze();
        var item = new FastInfinityCell();
        ForgeRegistries.ITEMS.register(new ResourceLocation("gtlcore", "fast_infinity_cell"), item);
        var stack = new ItemStack(item);
        var key = new Key(119);
        Path root = Files.createTempDirectory("gtl-fast-cell-inventory");
        try {
            var store = start(root);
            var a = createInventory(stack, null);
            var drive = new DriveWatcher(a, () -> {});
            onMountChanged(drive, true);
            eq(999L, a.insert(key, 999, SIMULATE, null));
            eq(null, a.getDiskUUID());
            eq(false, Files.exists(root.resolve("data")));
            eq(0L, a.insert(key, -1, MODULATE, null));
            eq(0L, a.extract(key, -1, MODULATE, null));
            eq(123L, drive.insert(key, 123, MODULATE, null));
            var id = a.getDiskUUID();
            var dup = stack.copy();
            var b = createInventory(dup, null);
            var drive2 = new DriveWatcher(b, () -> {});
            onMountChanged(drive2, true);
            eq(id, b.getDiskUUID());
            KeyCounter out = new KeyCounter();
            drive.getAvailableStacks(out);
            drive2.getAvailableStacks(out);
            eq(123L, out.get(key));
            eq(0L, drive2.extract(key, 123, MODULATE, null));
            eq(0L, b.insert(key, 5, MODULATE, null));
            eq(0L, b.extract(key, 123, SIMULATE, null));
            eq(23L, a.extract(key, 23, MODULATE, null));
            store.tick(5);
            onMountChanged(drive, false);
            eq(100L, drive2.extract(key, 101, SIMULATE, null));
            eq(0L, a.extract(key, 101, SIMULATE, null));
            eq(7L, drive2.extract(key, 7, MODULATE, null));
            var copy = creativeCopy(dup);
            var c = createInventory(copy, null);
            eq(false, c.getDiskUUID().equals(id));
            eq(93L, c.extract(key, Long.MAX_VALUE, MODULATE, null));
            eq(null, c.getDiskUUID());
            eq(BigInteger.valueOf(93), b.getExactStoredAmount(key));
            store.close();
            System.out.println("PASS duplicate UUID exclusion, single display count, owner transfer, creative copy, delayed writer");
            var builder = new RegistryBuilder<AEKeyType>().setName(new ResourceLocation("test", "type")).disableSaving().disableSync();
            var create = RegistryBuilder.class.getDeclaredMethod("create");
            create.setAccessible(true);
            var reg = (IForgeRegistry<AEKeyType>) create.invoke(builder);
            AEKeyTypesInternal.setRegistry(() -> reg);
            AEKeyTypesInternal.register(TYPE);
            store = start(root);
            a = createInventory(stack, null);
            b = createInventory(dup, null);
            onMountChanged(b, true);
            onMountChanged(a, true);
            eq(93L, b.extract(key, Long.MAX_VALUE, SIMULATE, null));
            eq(93L, b.extract(key, Long.MAX_VALUE, MODULATE, null));
            eq(0L, a.extract(key, Long.MAX_VALUE, MODULATE, null));
            eq(null, b.getDiskUUID());
            eq(12L, b.insert(key, 12, MODULATE, null));
            eq(false, id.equals(b.getDiskUUID()));
            eq(0L, a.extract(key, Long.MAX_VALUE, MODULATE, null));
            store.close();
            System.out.println("PASS duplicate UUID restart, drain, stale reference and fresh ID");
            store = start(root);
            var uuid = java.util.UUID.randomUUID();
            var old = new InfinityCellDataStorage(true);
            old.stackKeys.add(key.toTagGeneric());
            old.amounts.add(new net.minecraft.nbt.LongArrayTag(new long[] { 0, 98765 }));
            old.totalAmount = 98765;
            GTLCore.STORAGE_INSTANCE.updateDisk(uuid, old);
            var oldStack = new ItemStack(item);
            oldStack.getOrCreateTag().putUUID("diskuuid", uuid);
            oldStack.getOrCreateTag().putDouble("count", 98765);
            var migrated = createInventory(oldStack, null);
            eq(BigInteger.valueOf(98765), migrated.getExactStoredAmount(key));
            eq(old, GTLCore.STORAGE_INSTANCE.fastDisk(uuid));
            eq(999L, migrated.extract(key, 999, MODULATE, null));
            var saved = GTLCore.STORAGE_INSTANCE.save(new net.minecraft.nbt.CompoundTag());
            eq(old, GTLCore.STORAGE_INSTANCE.fastDisk(uuid));
            eq(1, saved.getList("disklist", 10).size());
            store.flush();
            eq(null, GTLCore.STORAGE_INSTANCE.fastDisk(uuid));
            eq(0, GTLCore.STORAGE_INSTANCE.save(new net.minecraft.nbt.CompoundTag()).getList("disklist", 10).size());
            store.close();
            store = start(root);
            GTLCore.STORAGE_INSTANCE.updateDisk(uuid, old);
            migrated = createInventory(oldStack, null);
            eq(BigInteger.valueOf(98765 - 999), migrated.getExactStoredAmount(key));
            eq(null, GTLCore.STORAGE_INSTANCE.fastDisk(uuid));
            store.close();
            System.out.println("PASS deferred migration commit, removal from disk_manager and no duplication from old + new file");
            AEKeyTypesInternal.register(AEKeyType.items());
            AEKeyTypesInternal.register(AEKeyType.fluids());
            store = start(root);
            var physical = new ItemStack(item);
            var real = createInventory(physical, null);
            var diamonds = AEItemKey.of(net.minecraft.world.item.Items.DIAMOND);
            var water = AEFluidKey.of(net.minecraft.world.level.material.Fluids.WATER);
            eq(900L, real.insert(diamonds, 900, MODULATE, null));
            eq(Long.MAX_VALUE, real.insert(water, Long.MAX_VALUE, MODULATE, null));
            eq(Long.MAX_VALUE, real.insert(water, Long.MAX_VALUE, MODULATE, null));
            eq(0L, real.insert(AEItemKey.of(physical), 1, MODULATE, null));
            var nested = AEItemKey.of(new ItemStack(item));
            eq(1L, real.insert(nested, 1, MODULATE, null));
            store.close();
            store = start(root);
            real = createInventory(physical, null);
            eq(BigInteger.valueOf(900), real.getExactStoredAmount(diamonds));
            eq(MAX.add(MAX), real.getExactStoredAmount(water));
            eq(1L, real.extract(nested, 10, MODULATE, null));
            store.close();
            System.out.println("PASS real AE2 item/fluid keys and nested cell rules");
            var legacyEmpty = new InfinityCellDataStorage(true);
            var blank = new ItemStack(item);
            var emptyId = java.util.UUID.randomUUID();
            blank.getOrCreateTag().putUUID("diskuuid", emptyId);
            store = start(root);
            GTLCore.STORAGE_INSTANCE.updateDisk(emptyId, legacyEmpty);
            var previous = createInventory(blank, null);
            eq(9L, previous.insert(diamonds, 9, SIMULATE, null));
            eq(emptyId, previous.getDiskUUID());
            store.close();
            eq(null, GTLCore.STORAGE_INSTANCE.fastDisk(emptyId));
            store = start(root);
            GTLCore.STORAGE_INSTANCE.updateDisk(emptyId, legacyEmpty);
            previous = createInventory(blank, null);
            eq(9L, previous.insert(diamonds, 9, MODULATE, null));
            store.close();
            eq(null, GTLCore.STORAGE_INSTANCE.fastDisk(emptyId));
            store = start(root);
            previous = createInventory(blank, null);
            eq(BigInteger.valueOf(9), previous.getExactStoredAmount(diamonds));
            System.out.println("PASS preassigned legacy blank disk survived simulation and reload");
            var notifications = new int[1];
            var delayed = new ItemStack(item);
            var delayedInv = createInventory(delayed, () -> notifications[0]++);
            int startWrites = writes;
            for (int k = 0; k < 4097; k++) delayedInv.insert(new Key(k), Long.MAX_VALUE, MODULATE, null);
            store.tick(5);
            eq(4096, writes - startWrites);
            for (int k = 0; k < 32; k++) delayedInv.insert(key, Long.MAX_VALUE, MODULATE, null);
            eq(1, notifications[0]);
            delayedInv.persist();
            delayedInv.insert(key, 1, MODULATE, null);
            eq(2, notifications[0]);
            delayedInv.persist();
            store.close();
            store = start(root);
            delayedInv = createInventory(delayed, null);
            var customCell = delayedInv;
            var customRead = CompletableFuture.supplyAsync(() -> customCell.getExactStoredAmount(new Key(4096)));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!customRead.isDone() && System.nanoTime() < deadline) {
                store.tick(1);
                Thread.sleep(1);
            }
            eq(MAX, customRead.get(1, TimeUnit.SECONDS));
            eq(MAX.multiply(BigInteger.valueOf(33)).add(ONE), delayedInv.getExactStoredAmount(key));
            store.close();
            System.out.println("PASS 4096/tick batch bound, deferred AE2 save, in-flight modifications and shutdown");
            var failureRoot = Files.createDirectory(root.resolve("io-failure"));
            store = start(failureRoot);
            GTLCore.STORAGE_INSTANCE.updateDisk(uuid, old);
            var retry = createInventory(oldStack, null);
            eq(BigInteger.valueOf(98765), retry.getExactStoredAmount(key));
            var blocker = failureRoot.resolve("data");
            Files.createFile(blocker);
            store.flush();
            eq(old, GTLCore.STORAGE_INSTANCE.fastDisk(uuid));
            eq(0L, retry.extract(key, 1, MODULATE, null));
            Files.delete(blocker);
            store.flush();
            eq(null, GTLCore.STORAGE_INSTANCE.fastDisk(uuid));
            eq(1L, retry.extract(key, 1, MODULATE, null));
            store.close();
            store = start(failureRoot);
            retry = createInventory(oldStack, null);
            eq(BigInteger.valueOf(98764), retry.getExactStoredAmount(key));
            store.close();
            System.out.println("PASS simulated disk failure, refusal, retry and reload");
            checkPlayerSave(Files.createDirectory(root.resolve("player-save")), item, diamonds);
            store = start(root);
            GTLCore.STORAGE_INSTANCE.updateDisk(uuid, old);
            var stale = oldStack.copy();
            var survivor = createInventory(stale.copy(), null);
            eq(97766L, survivor.extract(key, Long.MAX_VALUE, MODULATE, null));
            store.close();
            store = start(root);
            GTLCore.STORAGE_INSTANCE.updateDisk(uuid, old);
            var staleInv = createInventory(stale, null);
            eq(0L, staleInv.extract(key, Long.MAX_VALUE, MODULATE, null));
            eq(null, GTLCore.STORAGE_INSTANCE.fastDisk(uuid));
            eq(false, Files.exists(root.resolve("data/gtlcore/fast_infinity_cells/" + uuid + ".gfc")));
            store.close();
            System.out.println("PASS empty migration marker overrides stale manager after restart");
            checkWorkers(root, item, diamonds);
            checkMounts(root, item, diamonds);
            checkDrainedStack(root, item, diamonds);
        } finally {
            if (GTLCore.STORAGE_INSTANCE.fastCells() != null) GTLCore.STORAGE_INSTANCE.fastCells().close();
            try (var files = Files.walk(root)) {
                for (Path file : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }

    private static void checkPlayerSave(Path root, FastInfinityCell item, AEKey key) throws Exception {
        var stack = new ItemStack(item);
        var store = start(root);
        var cell = createInventory(stack, null);
        eq(100L, cell.insert(key, 100, MODULATE, null));
        store.flush();
        var dir = root.resolve("data/gtlcore/fast_infinity_cells");
        var disk = dir.resolve(cell.getDiskUUID() + ".gfc");
        var players = Files.createDirectory(root.resolve("playerdata"));
        var id = UUID.randomUUID();
        var player = Files.writeString(players.resolve(id + ".dat"), "0");
        var otherId = UUID.randomUUID();
        var other = Files.writeString(players.resolve(otherId + ".dat"), "old");
        var otherBackup = players.resolve("other.bak");
        var backup = Files.writeString(players.resolve(player.getFileName() + "_old"), "original");
        var temp = players.resolve("replacement.dat");
        Runnable forbidden = () -> { throw new AssertionError("replacement ran without a prepared batch"); };
        Runnable replace = () -> Util.safeReplaceFile(player.toFile(), temp.toFile(), backup.toFile());
        for (int amount : new int[] { 30, 0 }) {
            int before = 30 - amount;
            if (amount == 30) eq(30L, cell.extract(key, 30, MODULATE, null));
            else eq(30L, cell.insert(key, 30, MODULATE, null));
            var blocker = Files.createDirectory(amount == 30 ? FastCellCheckpoint.stage(disk) : dir.resolve("commit.tmp"));
            Files.writeString(temp, Integer.toString(amount));
            eq(false, store.savePlayer(player, temp, backup, forbidden));
            eq(BigInteger.valueOf(100 - amount), cell.getExactStoredAmount(key));
            eq(false, Files.exists(dir.resolve("player.pending")));
            eq(false, Files.exists(dir.resolve("commit")));
            checkBalances(player, disk, before);
            eq(amount == 30 ? "original" : "0", Files.readString(backup));
            var unrelated = Files.writeString(players.resolve("other.tmp"), "outdated");
            var logout = Files.writeString(players.resolve("logout.tmp"), "latest-" + amount);
            eq(false, store.savePlayer(other, unrelated, otherBackup, forbidden));
            eq(false, store.savePlayer(other, logout, otherBackup, forbidden));
            eq(false, Files.exists(unrelated));
            eq(true, Files.isRegularFile(logout));
            try {
                store.beforePlayerLoad(otherId);
                throw new AssertionError("Loaded an old player file while logout save was blocked");
            } catch (IllegalStateException expected) {
                eq(true, expected.getMessage().contains(otherId.toString()));
            }
            eq(amount == 30 ? "old" : "latest-30", Files.readString(other));
            Files.delete(blocker);
            store.prepareSave();
            store.flush();
            checkBalances(player, disk, before);
            eq(0L, cell.extract(key, 1, MODULATE, null));
            if (amount == 30) {
                var newer = Files.writeString(players.resolve("newer.tmp"), "30");
                eq(true, store.savePlayer(player, newer, backup, () -> Util.safeReplaceFile(player.toFile(), newer.toFile(), backup.toFile())));
            } else store.tick(200);
            checkBalances(player, disk, amount);
            eq(false, Files.exists(temp));
            eq(false, Files.exists(logout));
            eq("latest-" + amount, Files.readString(other));
            eq(amount == 30 ? "old" : "latest-30", Files.readString(otherBackup));
            eq(Integer.toString(before), Files.readString(backup));
        }
        // Vanilla can return without having moved the temp file. Reconnect must
        // finish the pending pair before it can read the player's inventory.
        eq(30L, cell.extract(key, 30, MODULATE, null));
        store.playerSerializationFailed(id);
        store.flush();
        checkBalances(player, disk, 0);
        Files.writeString(temp, "30");
        eq(false, store.savePlayer(player, temp, backup, () -> {}));
        store.flush();
        checkBalances(player, disk, 0);
        store.beforePlayerLoad(id);
        checkBalances(player, disk, 30);

        // Closing before retry must leave both files at their last good values.
        eq(30L, cell.insert(key, 30, MODULATE, null));
        Files.writeString(temp, "0");
        var blocker = Files.createDirectory(FastCellCheckpoint.stage(disk));
        eq(false, store.savePlayer(player, temp, backup, replace));
        store.close();
        Files.delete(blocker);
        checkBalances(player, disk, 30);
        eq(false, Files.exists(temp));
        store = start(root);
        cell = createInventory(stack, null);
        eq(BigInteger.valueOf(70), cell.getExactStoredAmount(key));
        Files.writeString(temp, "30");
        eq(true, store.savePlayer(player, temp, backup, replace));
        eq("30", Files.readString(backup));
        // The player was already replaced, but promotion to commit was interrupted.
        // Preserve the evidence and replay exactly once, even if another save arrives.
        eq(30L, cell.insert(key, 30, MODULATE, null));
        Files.writeString(temp, "0");
        var commit = dir.resolve("commit");
        eq(false, store.savePlayer(player, temp, backup, () -> {
            replace.run();
            eq(true, commit.toFile().mkdir());
        }));
        eq(true, Files.isRegularFile(dir.resolve("player.pending")));
        eq(false, store.savePlayer(player, Files.writeString(temp, "+0"), backup, forbidden));
        eq("0", Files.readString(player));
        Files.delete(commit);
        store.flush();
        store.flush();
        checkBalances(player, disk, 0);
        eq(false, Files.exists(dir.resolve("player.pending")));
        eq(false, Files.exists(commit));
        store.close();
        eq(false, Files.exists(temp));
        eq("+0", Files.readString(player));
        checkBalances(player, disk, 0);
        System.out.println("PASS player + cell balances across stage/manifest/replace/replay failure, flush, retry, deferred logout, reconnect and restart");
    }

    private static void checkBalances(Path player, Path disk, int expectedPlayer) throws Exception {
        int saved = Integer.parseInt(Files.readString(player));
        var entries = new FastCellFile(disk).readComplete();
        eq(1, entries.size());
        int stored = entries.values().iterator().next().amount().intValueExact();
        if (saved != expectedPlayer || stored != 100 - expectedPlayer)
            throw new AssertionError("player=" + saved + ", disk=" + stored + ", total=" + (saved + stored));
    }

    private static <T> T worker(Supplier<T> action) throws Exception {
        return CompletableFuture.supplyAsync(action).get(15, TimeUnit.SECONDS);
    }

    private static void checkWorkers(Path root, FastInfinityCell item, AEKey key) throws Exception {
        var stack = new ItemStack(item);
        var early = worker(() -> createInventory(stack, null));
        var store = start(root);
        eq(9L, worker(() -> early.insert(key, 9, SIMULATE, null)));
        eq(null, stack.getTag());
        onMountChanged(early, true);
        eq(9L, early.insert(key, 9, MODULATE, null));
        eq(0L, worker(() -> early.insert(key, 7, MODULATE, null)));
        eq(0L, worker(() -> early.extract(key, 7, MODULATE, null)));
        eq(9L, worker(() -> early.extract(key, 10, SIMULATE, null)));
        eq(BigInteger.valueOf(9), worker(() -> early.getExactStoredAmount(key)));
        eq(9L, worker(() -> early.getAvailableStacks().get(key)));
        var otherStack = stack.copy();
        var other = worker(() -> createInventory(otherStack, null));
        onMountChanged(other, true);
        eq(0L, worker(() -> other.getAvailableStacks().get(key)));
        onMountChanged(early, false);
        eq(9L, worker(() -> other.getAvailableStacks().get(key)));
        eq(0L, early.extract(key, 10, MODULATE, null));
        var reader = CompletableFuture.runAsync(() -> {
            for (int i = 0; i < 128; i++) {
                long count = other.getAvailableStacks().get(key);
                if (count < 9 || count > 10) throw new AssertionError("torn worker read " + count);
            }
        });
        for (int i = 0; i < 512; i++) {
            eq(1L, other.insert(key, 1, MODULATE, null));
            eq(1L, other.extract(key, 1, MODULATE, null));
        }
        reader.get(15, TimeUnit.SECONDS);
        store.close();
        store = start(root);
        eq(0L, other.insert(key, 1, MODULATE, null));
        eq(0L, worker(() -> other.extract(key, 10, SIMULATE, null)));
        var cold = worker(() -> createInventory(stack, null));
        eq(9L, worker(() -> cold.extract(key, 10, SIMULATE, null)));
        store.tick(1);
        eq(9L, worker(() -> cold.extract(key, 10, SIMULATE, null)));
        eq(9L, worker(() -> createInventory(stack.copy(), null).getAvailableStacks().get(key)));
        eq(1L, cold.insert(key, 1, MODULATE, null));
        store.close();
        System.out.println("PASS late binding, worker snapshots, cold load, write rejection, immediate handover, session isolation");
    }

    private static final class View implements MEStorage, ThroughputStorageView {

        List<MEStorage> children;

        View(MEStorage... children) {
            this.children = List.of(children);
        }

        @Override
        public List<MEStorage> gtlcore$getChildStorages() {
            return children;
        }

        @Override
        public Component getDescription() {
            return Component.empty();
        }
    }

    private static void checkMounts(Path root, FastInfinityCell item, AEKey key) throws Exception {
        var store = start(root);
        var stack = new ItemStack(item);
        var cell = createInventory(stack, null);
        eq(30L, cell.insert(key, 30, MODULATE, null));
        var dup = createInventory(stack.copy(), null);
        var first = new DriveWatcher(cell, () -> {});
        var second = new DriveWatcher(cell, () -> {});
        eq(SourceRegistry.idFor(first), SourceRegistry.idFor(second));
        var nested = new View(first, second);
        var parent = new View(nested, new View());
        var grid = new View();
        var grid2 = new View();
        FastCellMounts.changed(grid, parent, true);
        FastCellMounts.changed(grid, parent, true);
        FastCellMounts.changed(grid2, parent, true);
        FastCellMounts.changed(grid2, dup, true);
        eq(0L, dup.extract(key, 99, SIMULATE, null));
        var sum = new KeyCounter();
        FastCellMounts.beginListing();
        try {
            first.getAvailableStacks(sum);
            second.getAvailableStacks(sum);
            eq(30L, sum.get(key));
            eq(30L, cell.getAvailableStacks().get(key));
        } finally {
            FastCellMounts.endListing();
        }
        eq(30L, NetworkExtractionSimulation.network(() -> first.extract(key, 10, SIMULATE, null) + second.extract(key, 99, SIMULATE, null)));
        eq(30L, cell.extract(key, 99, SIMULATE, null));
        FastCellMounts.changed(grid, parent, false);
        FastCellMounts.changed(grid2, parent, false);
        eq(0L, dup.extract(key, 99, SIMULATE, null));
        nested.children = List.of(parent);
        FastCellMounts.childrenChanged(nested);
        eq(30L, dup.extract(key, 99, SIMULATE, null));
        nested.children = List.of(first);
        FastCellMounts.childrenChanged(nested);
        FastCellMounts.changed(grid2, dup, false);
        eq(30L, cell.extract(key, 99, SIMULATE, null));
        eq(0L, dup.extract(key, 99, SIMULATE, null));
        FastCellMounts.changed(grid, parent, false);
        MEStorage opaque = () -> Component.empty();
        var unknown = new View(opaque);
        FastCellMounts.changed(grid, unknown, true);
        var previous = FastCellMounts.enter(opaque);
        try {
            eq(30L, cell.getAvailableStacks().get(key));
        } finally {
            FastCellMounts.exit(previous);
        }
        onMountChanged(dup, true);
        eq(0L, dup.extract(key, 99, SIMULATE, null));
        FastCellMounts.changed(grid, unknown, false);
        eq(30L, dup.extract(key, 99, MODULATE, null));
        eq(0L, cell.extract(key, 99, MODULATE, null));
        store.close();
        System.out.println("PASS repeated mounts, multiple grids, cycles, delegation changes, opaque leaves, shared listing and simulation");
    }

    private static void checkDrainedStack(Path root, FastInfinityCell item, AEKey key) throws Exception {
        var stack = new ItemStack(item);
        var store = start(root);
        var cell = createInventory(stack, () -> {});
        eq(32L, cell.insert(key, 32, MODULATE, null));
        cell.persist();
        var chunk = new net.minecraft.nbt.CompoundTag();
        var slots = new net.minecraft.nbt.CompoundTag();
        var drive = new net.minecraft.nbt.CompoundTag();
        var blocks = new net.minecraft.nbt.ListTag();
        drive.put("inv", slots);
        blocks.add(drive);
        chunk.put("block_entities", blocks);
        store.chunkSaving(chunk);
        eq(false, Files.exists(root.resolve("data/gtlcore/fast_infinity_cells/" + cell.getDiskUUID() + ".gfc")));
        slots.put("item0", stack.save(new net.minecraft.nbt.CompoundTag()));
        store.chunkSaving(chunk);
        var stale = stack.copy();
        eq(true, Files.isRegularFile(root.resolve("data/gtlcore/fast_infinity_cells/" + cell.getDiskUUID() + ".gfc")));
        UUID old = cell.getDiskUUID();
        eq(32L, cell.extract(key, 100, MODULATE, null));
        eq(false, hasDiskUUID(stack));
        store.close();
        var directory = root.resolve("data/gtlcore/fast_infinity_cells");
        eq(false, Files.exists(directory.resolve(old + ".gfc")));
        var index = new FastCellCheckpoint(directory);
        index.open(true);
        eq(true, index.retired(old));
        store = start(root);
        var recovered = createInventory(stale.copy(), null);
        eq(0L, recovered.extract(key, 32, MODULATE, null));
        eq(6L, recovered.insert(key, 6, SIMULATE, null));
        eq(old, recovered.getDiskUUID());
        eq(6L, recovered.insert(key, 6, MODULATE, null));
        eq(false, old.equals(recovered.getDiskUUID()));
        var duplicate = createInventory(stale.copy(), null);
        eq(0L, duplicate.extract(key, 32, MODULATE, null));
        eq(18L, duplicate.insert(key, 18, MODULATE, null));
        eq(false, duplicate.getDiskUUID().equals(recovered.getDiskUUID()));
        eq(6L, recovered.extract(key, 32, SIMULATE, null));
        eq(1L, duplicate.insert(AEItemKey.of(stale), 1, MODULATE, null));
        eq(0L, duplicate.insert(AEItemKey.of(staleWithId(item, recovered.getDiskUUID())), 1, SIMULATE, null));
        var missing = staleWithId(item, UUID.randomUUID());
        var corrupt = staleWithId(item, UUID.randomUUID());
        Path broken = directory.resolve(corrupt.getTag().getUUID("diskuuid") + ".gfc");
        Files.write(broken, new byte[] { 1, 2, 3 });
        var invalid = new ItemStack(item);
        invalid.getOrCreateTag().putString("diskuuid", "bad");
        for (var bad : List.of(missing, corrupt, invalid)) {
            var before = bad.getTag().copy();
            eq(0L, duplicate.insert(AEItemKey.of(bad), 1, MODULATE, null));
            eq(0L, createInventory(bad, null).insert(key, 1, MODULATE, null));
            eq(before, bad.getTag());
        }
        store.close();
        eq(3L, Files.size(broken));
        eq(false, Files.exists(directory.resolve(missing.getTag().getUUID("diskuuid") + ".gfc")));
        System.out.println("PASS delayed persist, stale NBT after restart, independent IDs, nesting, missing and corrupt file protection");
    }

    private static ItemStack staleWithId(FastInfinityCell item, UUID id) {
        var stack = new ItemStack(item);
        stack.getOrCreateTag().putUUID("diskuuid", id);
        return stack;
    }
}
