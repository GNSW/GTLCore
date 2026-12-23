package org.gtlcore.gtlcore.verification;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.integration.ae2.InventorySnapshotVersion;
import org.gtlcore.gtlcore.integration.ae2.storage.CircuitInfinityCellInventory;
import org.gtlcore.gtlcore.integration.ae2.storage.IndexedStorageCell;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageGraphManager;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Items;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.core.definitions.AEItems;
import appeng.me.cells.BasicCellInventory;
import appeng.me.service.StorageService;
import appeng.me.storage.DelegatingMEInventory;
import appeng.me.storage.DriveWatcher;
import appeng.me.storage.NetworkStorage;

import java.util.Set;

/** Runs on a server with the actual transformed AE2 classes and the default graph settings. */
@GameTestHolder(GTLCore.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StorageGraphGameTests {

    @GameTest(template = "vre_empty", batch = "gtl_storage_graph", timeoutTicks = 200)
    public static void mixedStorageKeepsUniqueInventory(GameTestHelper helper) {
        try {
            verify(helper);
            verifyRefillDuringExtraction(helper);
            verifySaturatedTotals(helper);
            helper.succeed();
            GTLCore.LOGGER.info("GTL_STORAGE_GRAPH_PASS gtla={}", ModList.get().isLoaded("gtladditions"));
        } catch (Exception | AssertionError error) {
            GTLCore.LOGGER.error("GTL_STORAGE_GRAPH_FAIL", error);
            throw new IllegalStateException(error);
        }
    }

    private static void verify(GameTestHelper helper) throws ReflectiveOperationException {
        var service = new StorageService();
        var root = (NetworkStorage) service.getInventory();
        var sub = new NetworkStorage();
        var cell = BasicCellInventory.createInventory(AEItems.ITEM_CELL_1K.stack(), null);
        var iron = AEItemKey.of(Items.IRON_INGOT);
        var gold = AEItemKey.of(Items.GOLD_INGOT);
        var actor = IActionSource.empty();
        var first = new DriveWatcher(cell, () -> {});
        var second = new DriveWatcher(cell, () -> {});
        sub.mount(1, first);
        sub.mount(0, second);
        root.mount(2, sub);
        root.mount(1, sub);
        var circuit = new CircuitInfinityCellInventory();
        root.mount(0, new DriveWatcher(circuit, () -> {}));
        var external = new MEStorage() {
            long amount = 3;
            int reads;
            boolean fail;

            @Override
            public void getAvailableStacks(KeyCounter out) {
                reads++;
                if (fail) throw new IllegalStateException("intentional read error");
                if (amount > 0) out.add(iron, amount);
            }

            @Override
            public Component getDescription() {
                return Component.literal("Mutable storage");
            }
        };
        root.mount(0, external);
        var version = (InventorySnapshotVersion) (Object) service;
        try {
            var indexed = (IndexedStorageCell) (Object) cell;
            helper.assertTrue(cell.insert(iron, 7, Actionable.MODULATE, actor) == 7, "initial stock");
            helper.assertTrue(indexed.gtlcore$sourceIndex() != null, "basic cell index");
            helper.assertTrue(service.getCachedInventory().get(iron) == 7 && external.reads == 1, "read each physical source once");
            helper.assertTrue(version.gtlcore$physicalCheck().required(iron) && !version.gtlcore$physicalCheck().required(gold), "opaque scope");
            Set<AEKey> requested = Set.of(iron, gold);
            var selected = new KeyCounter();
            selected.add(iron, 5);
            helper.assertTrue(!StorageGraphManager.fillUniqueIfExact(root, selected, requested) && selected.get(iron) == 5, "atomic exact failure");
            var check = StorageGraphManager.fillVisible(root, selected, requested);
            helper.assertTrue(check != null && check.required(iron) && !check.required(gold) && selected.get(iron) == 12, "visible bound");

            external.amount = 12;
            service.invalidateCache();
            helper.assertTrue(service.getCachedInventory().get(iron) == 12, "opaque increase");
            external.amount = 0;
            helper.assertTrue(cell.insert(gold, 11, Actionable.MODULATE, actor) == 11, "insert gold");
            service.invalidateCache();
            var inventory = service.getCachedInventory();
            helper.assertTrue(inventory.get(iron) == 7 && inventory.get(gold) == 11 && !version.gtlcore$physicalCheck().any(), "opaque deletion");
            selected.clear();
            helper.assertTrue(StorageGraphManager.fillUniqueIfExact(root, selected, requested) &&
                    selected.get(iron) == 7 && selected.get(gold) == 11, "batch amount");
            helper.assertTrue(root.extract(iron, 20, Actionable.SIMULATE, actor) == 7, "shared simulation");
            helper.assertTrue(root.extract(iron, 20, Actionable.MODULATE, actor) == 7, "shared debit");
            service.invalidateCache();
            helper.assertTrue(service.getCachedInventory().get(iron) == 0 && indexed.gtlcore$amountOf(iron) == 0, "index deletion");
            first.setExtractFiltering(true, true);
            first.setAllowExtraction(false);
            service.invalidateCache();
            helper.assertTrue(service.getCachedInventory().get(gold) == 11, "one visible alias");
            second.setExtractFiltering(true, true);
            second.setAllowExtraction(false);
            service.invalidateCache();
            helper.assertTrue(service.getCachedInventory().get(gold) == 0, "two hidden aliases");
            second.setAllowExtraction(true);
            service.invalidateCache();
            helper.assertTrue(service.getCachedInventory().get(gold) == 11, "live policy");

            long published = version.gtlcore$inventorySnapshotVersion();
            external.fail = true;
            service.invalidateCache();
            try {
                service.getCachedInventory();
                helper.fail("lost read error");
            } catch (IllegalStateException expected) {
                if (!"intentional read error".equals(expected.getMessage())) throw expected;
            }
            helper.assertTrue(published == version.gtlcore$inventorySnapshotVersion(), "partial publication");
            external.fail = false;
            helper.assertTrue(service.getCachedInventory().get(gold) == 11, "retry");
            var circuits = circuit.getAvailableStacks();
            helper.assertTrue(circuits.size() == 33, "circuit variants");
            for (var entry : circuits) {
                helper.assertTrue(service.getCachedInventory().get(entry.getKey()) == Long.MAX_VALUE, "circuit stock");
            }
            var previous = StorageGraphManager.snapshot(root);
            StorageGraphManager.setNetworkDetached(sub, true);
            helper.assertTrue(previous != StorageGraphManager.snapshot(root) &&
                    StorageGraphManager.snapshot(root) != StorageGraphManager.snapshot(root), "detached subnet retained");
            StorageGraphManager.setNetworkDetached(sub, false);
            helper.assertTrue(StorageGraphManager.snapshot(root) == StorageGraphManager.snapshot(root), "reattached subnet");
        } finally {
            StorageGraphManager.onTopologyChanged(root);
            StorageGraphManager.onTopologyChanged(sub);
        }
    }

    // A direct drive comes first. The same empty child then appears on both sides
    // of an external callback which replenishes it during the native priority walk.
    private static void verifyRefillDuringExtraction(GameTestHelper helper) {
        var root = new NetworkStorage();
        var child = new NetworkStorage();
        var first = BasicCellInventory.createInventory(AEItems.ITEM_CELL_1K.stack(), null);
        var second = BasicCellInventory.createInventory(AEItems.ITEM_CELL_1K.stack(), null);
        var iron = AEItemKey.of(Items.IRON_INGOT);
        var actor = IActionSource.empty();
        helper.assertTrue(first.insert(iron, 2, Actionable.MODULATE, actor) == 2, "initial direct stock");
        child.mount(0, new DriveWatcher(second, () -> {}));
        var supply = new MEStorage() {
            int calls;

            @Override
            public long extract(AEKey key, long amount, Actionable mode, IActionSource source) {
                if (mode == Actionable.MODULATE && iron.equals(key)) {
                    calls++;
                    helper.assertTrue(second.insert(iron, 5, mode, source) == 5, "external refill");
                }
                return 0;
            }

            @Override
            public Component getDescription() {
                return Component.literal("Refill callback");
            }
        };
        root.mount(-2, new DriveWatcher(first, () -> {}));
        root.mount(-1, new DelegatingMEInventory(child));
        root.mount(0, supply);
        root.mount(1, new DelegatingMEInventory(child));
        try {
            long taken = root.extract(iron, 10, Actionable.MODULATE, actor);
            helper.assertTrue(taken == 7 && supply.calls == 1, "stale empty proof after refill");
            helper.assertTrue(first.getAvailableStacks().get(iron) == 0 && second.getAvailableStacks().get(iron) == 0, "debit balance");
        } finally {
            StorageGraphManager.onTopologyChanged(root);
            StorageGraphManager.onTopologyChanged(child);
        }
    }

    private static void verifySaturatedTotals(GameTestHelper helper) {
        var service = new StorageService();
        var root = (NetworkStorage) service.getInventory();
        var first = new CircuitInfinityCellInventory();
        var second = new CircuitInfinityCellInventory();
        var third = new CircuitInfinityCellInventory();
        var externalAmounts = new KeyCounter();
        var external = new MEStorage() {

            @Override
            public void getAvailableStacks(KeyCounter out) {
                for (var entry : externalAmounts) out.add(entry.getKey(), entry.getLongValue());
            }

            @Override
            public Component getDescription() {
                return Component.literal("Opaque saturation source");
            }
        };
        root.mount(1, new DriveWatcher(first, () -> {}));
        root.mount(2, new DriveWatcher(second, () -> {}));
        root.mount(3, new DriveWatcher(third, () -> {}));
        root.mount(0, external);
        try {
            service.invalidateCache();
            var inventory = service.getCachedInventory();
            var circuitStock = first.getAvailableStacks();
            helper.assertTrue(circuitStock.size() == 33, "three-source circuit variants");
            for (var entry : circuitStock) {
                helper.assertTrue(inventory.get(entry.getKey()) == Long.MAX_VALUE, "full read saturation");
            }
            for (var entry : circuitStock) externalAmounts.set(entry.getKey(), 1L);
            var extra = AEItemKey.of(Items.DIAMOND);
            externalAmounts.set(extra, 1L);
            service.invalidateCache();
            inventory = service.getCachedInventory();
            for (var entry : circuitStock) {
                helper.assertTrue(inventory.get(entry.getKey()) == Long.MAX_VALUE, "batch saturation");
            }
            helper.assertTrue(inventory.get(extra) == 1L, "polled opaque lower bound");
            AEKey circuitKey = circuitStock.iterator().next().getKey();
            externalAmounts.set(circuitKey, 2L);
            service.invalidateCache();
            inventory = service.getCachedInventory();
            helper.assertTrue(inventory.get(circuitKey) == Long.MAX_VALUE, "scalar saturation");
        } finally {
            StorageGraphManager.onTopologyChanged(root);
        }
    }
}
