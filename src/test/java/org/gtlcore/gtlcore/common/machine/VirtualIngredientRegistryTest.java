package org.gtlcore.gtlcore.common.machine;

import org.gtlcore.gtlcore.api.gui.VirtualSupplyBrowserWidget;
import org.gtlcore.gtlcore.api.gui.VirtualSupplyBrowserWidget.MissingRowMode;
import org.gtlcore.gtlcore.api.gui.VirtualSupplyBrowserWidget.PacketSlice;
import org.gtlcore.gtlcore.api.gui.VirtualSupplyBrowserWidget.SealedDelta;
import org.gtlcore.gtlcore.api.gui.VirtualSupplyBrowserWidget.SealedMirror;
import org.gtlcore.gtlcore.api.gui.VirtualSupplyBrowserWidget.SyncPacketFramer;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.BridgeCoordinator;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.Core;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.Core.ChangeRecord;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.Core.SyncedEntry;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.CraftDeliveryPlan;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.ElectionCandidate;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.NodePos;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.PushDecision;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.SealedChange;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.SealedEntrySync;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyMissingScanner;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyMissingScanner.MissingStatus;
import org.gtlcore.gtlcore.integration.ae2.InventorySnapshot;
import org.gtlcore.gtlcore.integration.ae2.handler.MERecipePatternHelper;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Standalone regression suite exercising live production methods across {@link VirtualIngredientRegistry},
 * {@link VirtualSupplyMissingScanner}, {@link MERecipePatternHelper}, and {@link VirtualSupplyBrowserWidget} without
 * bootstrapping Minecraft registries.
 */
public final class VirtualIngredientRegistryTest {

    private static int checks;

    public static void main(String[] args) {
        testUnlimitedDedupByteCapsAndRingChangeLog();
        testQuarantinePersistenceAndUnifiedDropNbtBudget();
        testEmptyDropSaveStateAndFf6f3ddaAlignment();
        testDeterministicGridLeaderElection();
        testFixedPointBridgeAndObtainableTokenFiltering();
        testStructuralVsTransientPassiveCraftBackoff();
        testConcurrentPushAndEarlySealedCraftDeliveryPlan();
        testUnorderedPositionIdentityMachineStamps();
        testMissingScannerGatesPatternFilteringAndDeduplication();
        testCatalystCoverageCircuitExclusionAndHandlerVetoes();
        testMissingRowModeAbsorbPrecedenceOverInFlightCraft();
        testSyncIdSealedMirrorDeltaCoalescingAndStrict256KiBSlicing();
        System.out.println("PASS " + checks + " virtual ingredient registry checks");
    }

    private static void testUnlimitedDedupByteCapsAndRingChangeLog() {
        Core<String, String> core = new Core<>();
        expect(0L, core.revision(), "initial revision");
        expect(0L, core.totalNbtBytes(), "initial total bytes");
        expect(true, core.isEmpty(), "initial empty");
        expect(List.of(), core.changesSince(0L), "no changes at rev 0");
        expect(null, core.changesSince(-1L), "initial GUI open (-1) requests full snapshot");

        // Seal 600 unique items + 200 unique fluids (exceeding legacy 288-slot ceiling) with dedup & byte tracking.
        for (int i = 0; i < 600; i++) {
            expect(true, core.sealItem("gtceu:item_" + i, 100), "first seal item " + i);
            expect(false, core.sealItem("gtceu:item_" + i, 100), "duplicate seal item " + i + " rejected");
        }
        for (int i = 0; i < 200; i++) {
            expect(true, core.sealFluid("gtceu:fluid_" + i, 64), "first seal fluid " + i);
            expect(false, core.sealFluid("gtceu:fluid_" + i, 64), "duplicate seal fluid " + i + " rejected");
        }
        expect(800, core.size(), "800 total unique entries");
        expect(800L, core.revision(), "revision increments strictly on accepted changes");
        expect(600L * 100L + 200L * 64L, core.totalNbtBytes(), "exact total NBT byte ledger");

        // Ring capacity is 512, so requesting from rev 0 after 800 ops overflows cleanly (returns null).
        expect(null, core.changesSince(0L), "ring overflow (>512 ops) returns null for full resync");
        List<ChangeRecord<String, String>> tail10 = core.changesSince(790L);
        expect(false, tail10 == null, "recent 10-op delta within 512-op ring succeeds");
        expect(10, tail10.size(), "exact 10-op delta count");
        expect(791L, tail10.get(0).revision(), "first delta revision");
        expect(800L, tail10.get(9).revision(), "last delta revision");

        // Monotonic syncIds preserved across destruction, freeing exact byte budget.
        List<SyncedEntry<String>> itemsWithIds = core.itemsWithSyncIds();
        expect(600, itemsWithIds.size(), "600 synced item entries");
        expect(1L, itemsWithIds.get(0).syncId(), "first syncId starts at 1");
        expect(600L, itemsWithIds.get(599).syncId(), "600th item syncId");
        expect(true, core.destroyItem("gtceu:item_0"), "destroy item_0");
        expect(false, core.destroyItem("gtceu:item_0"), "destroy missing item_0 returns false");
        List<ChangeRecord<String, String>> destroyDelta = core.changesSince(800L);
        expect(1, destroyDelta.size(), "1 destroy record");
        expect(1L, destroyDelta.get(0).syncId(), "destroy record carries original syncId 1");
        expect(false, destroyDelta.get(0).added(), "destroy record marked added=false");

        // Tight-cap Core verifying unified entry count, per-entry byte cap, total byte cap, and bulk-load ring reset.
        Core<String, String> capped = new Core<>(3, 1_000, 1_800L, 8);
        expect(false, capped.canAdmit(1_001), "per-entry byte cap rejects 1001 B > 1000 B");
        expect(false, capped.sealItem("oversized", 1_001), "sealItem rejects oversized entry");
        expect(true, capped.sealItem("a", 900), "admit 900 B entry a");
        expect(true, capped.sealItem("b", 800), "admit 800 B entry b (total 1700 <= 1800)");
        expect(false, capped.sealItem("c_over_total", 200), "reject 200 B entry pushing total 1900 > 1800");
        expect(true, capped.sealFluid("f_fits", 100), "admit 100 B fluid (total 1800 == 1800, count 3 == 3)");
        expect(false, capped.sealFluid("f_over_count", 0), "reject 4th entry when maxEntries == 3");
        expect(true, capped.destroyItem("b"), "destroy 800 B entry b frees capacity");
        expect(1_000L, capped.totalNbtBytes(), "totalNbtBytes drops from 1800 to 1000");
        expect(true, capped.sealItem("c_now_fits", 750), "750 B entry now fits after freeing b");

        // Bulk load (used by loadAndMigrate and migrateLegacyInventoryTag) enforces identical caps and resets ring.
        capped.clear();
        expect(null, capped.changesSince(0L), "clear() invalidates prior delta history");
        capped.beginBulkLoad();
        expect(true, capped.isBulkLoading(), "isBulkLoading active");
        expect(true, capped.sealItem("loaded_ok", 950), "bulk load admits valid entry");
        expect(false, capped.sealItem("loaded_too_big", 1_050), "bulk load enforces per-entry byte cap");
        expect(false, capped.sealItem("loaded_over_budget", 900), "bulk load enforces total byte cap");
        capped.endBulkLoad();
        expect(false, capped.isBulkLoading(), "isBulkLoading cleared");
        expect(null, capped.changesSince(capped.revision() - 1L), "bulk load forces full snapshot sync afterward");
        expect(List.of(), capped.changesSince(capped.revision()), "post-load current revision has empty delta");
    }

    private static void testQuarantinePersistenceAndUnifiedDropNbtBudget() {
        // Verify registry constants & anti-recursive supply machine NBT detection (GNSW Second Review #7 / Third #2).
        expect("gtceu:virtual_ingredient_supply_machine", VirtualIngredientRegistry.SUPPLY_MACHINE_ID,
                "supply machine ID uses GTRegistration REGISTRATE namespace gtceu");
        expect(65_536, VirtualIngredientRegistry.MAX_ENTRY_NBT_BYTES, "64 KiB per-entry NBT cap");
        expect(16_384, VirtualIngredientRegistry.MAX_SEALED_ENTRIES, "16,384 max sealed entries");
        expect(1_048_576, VirtualIngredientRegistry.MAX_TOTAL_SEALED_NBT_BYTES, "1 MiB unified NBT budget");

        expect(false, VirtualIngredientRegistry.hasPersistedMachineStateTag(null), "null tag has no machine state");
        expect(false, VirtualIngredientRegistry.hasPersistedMachineStateTag(new CompoundTag()),
                "empty tag has no machine state");

        CompoundTag customNamedBlank = new CompoundTag();
        CompoundTag display = new CompoundTag();
        display.putString("Name", "\"Blank Supplier\"");
        customNamedBlank.put("display", display);
        expect(false, VirtualIngredientRegistry.hasPersistedMachineStateTag(customNamedBlank),
                "display-only tag is not persisted machine state");

        for (String key : VirtualIngredientRegistry.PERSISTED_MACHINE_STATE_KEYS) {
            CompoundTag rootState = new CompoundTag();
            rootState.putBoolean(key, true);
            expect(true, VirtualIngredientRegistry.hasPersistedMachineStateTag(rootState),
                    "root key '" + key + "' detected as persisted machine state");

            CompoundTag beWrapped = new CompoundTag();
            CompoundTag beTag = new CompoundTag();
            beTag.putBoolean(key, true);
            beWrapped.put("BlockEntityTag", beTag);
            expect(true, VirtualIngredientRegistry.hasPersistedMachineStateTag(beWrapped),
                    "BlockEntityTag key '" + key + "' detected as persisted machine state");
        }

        // Verify live VirtualIngredientRegistry quarantine round-trip & saveForDrop unified byte cap (GNSW Third
        // #2/#5).
        VirtualIngredientRegistry registry = new VirtualIngredientRegistry();
        CompoundTag savedWithQuarantine = new CompoundTag();
        ListTag qEntries = new ListTag();
        CompoundTag smallQ = new CompoundTag();
        smallQ.putString("fluidId", "unknown_mod:mystery_fluid");
        qEntries.add(smallQ);
        CompoundTag hugeQ = new CompoundTag();
        hugeQ.putByteArray("oversizedPayload", new byte[2_048]);
        qEntries.add(hugeQ);
        savedWithQuarantine.put(VirtualIngredientRegistry.TAG_QUARANTINED_ENTRIES, qEntries);

        ListTag qLegacy = new ListTag();
        CompoundTag corruptSlot = new CompoundTag();
        corruptSlot.putString("id", "removed_mod:deleted_catalyst");
        corruptSlot.putByte("Count", (byte) 1);
        qLegacy.add(corruptSlot);
        savedWithQuarantine.put(VirtualIngredientRegistry.TAG_QUARANTINED_LEGACY_SLOTS, qLegacy);

        expect(false, registry.loadAndMigrate(savedWithQuarantine), "quarantine-only load has no legacy inventory");
        expect(true, registry.hasQuarantinedData(), "quarantined entries preserved across loadAndMigrate");

        CompoundTag worldSave = new CompoundTag();
        registry.save(worldSave);
        expect(2, worldSave.getList(VirtualIngredientRegistry.TAG_QUARANTINED_ENTRIES, 10).size(),
                "world save preserves all quarantinedEntries without silent loss");
        expect(1, worldSave.getList(VirtualIngredientRegistry.TAG_QUARANTINED_LEGACY_SLOTS, 10).size(),
                "world save preserves quarantinedLegacySlots without silent loss");

        CompoundTag boundedDrop = new CompoundTag();
        registry.saveForDrop(boundedDrop, 1_000);
        expect(true, boundedDrop.sizeInBytes() <= 1_000,
                "saveForDrop enforces maxTotalBytes budget on dropped item NBT");
        expect(1, boundedDrop.getList(VirtualIngredientRegistry.TAG_QUARANTINED_ENTRIES, 10).size(),
                "saveForDrop keeps fitting quarantined entry and omits 2 KiB overflow");
        expect(1, boundedDrop.getList(VirtualIngredientRegistry.TAG_QUARANTINED_LEGACY_SLOTS, 10).size(),
                "saveForDrop keeps fitting quarantined legacy slot");
    }

    private static void testEmptyDropSaveStateAndFf6f3ddaAlignment() {
        // User Issue #4 + upstream ff6f3dda: freshly placed & broken default machine must NOT write empty drop NBT.
        expect(false, VirtualIngredientRegistry.shouldSaveDropState(true, false, true, true, false, true, false),
                "default empty machine returns saveBreak() == false so drops have null NBT and stack cleanly");

        expect(true, VirtualIngredientRegistry.shouldSaveDropState(false, false, true, true, false, true, false),
                "non-empty sealed registry triggers saveBreak()");
        expect(true, VirtualIngredientRegistry.shouldSaveDropState(true, true, true, true, false, true, false),
                "quarantined data triggers saveBreak()");
        expect(true, VirtualIngredientRegistry.shouldSaveDropState(true, false, false, true, false, true, false),
                "buffered partial fluid triggers saveBreak()");
        expect(true, VirtualIngredientRegistry.shouldSaveDropState(true, false, true, false, false, true, false),
                "unflushed pendingRefunds triggers saveBreak()");
        expect(true, VirtualIngredientRegistry.shouldSaveDropState(true, false, true, true, true, true, false),
                "in-flight crafted fluid (explosion saveBreak before onRemove) triggers saveBreak()");
        expect(true, VirtualIngredientRegistry.shouldSaveDropState(true, false, true, true, false, false, false),
                "non-default autoBridgeEnabled=false triggers saveBreak()");
        expect(true, VirtualIngredientRegistry.shouldSaveDropState(true, false, true, true, false, true, true),
                "non-default passiveAutoSeedEnabled=true triggers saveBreak()");

        VirtualIngredientRegistry emptyRegistry = new VirtualIngredientRegistry();
        CompoundTag emptySave = new CompoundTag();
        emptyRegistry.save(emptySave);
        expect(true, emptySave.isEmpty(), "empty registry writes zero empty ListTags");
    }

    private static void testDeterministicGridLeaderElection() {
        NodePos overworldLow = new NodePos("minecraft:overworld", -10, 64, 5);
        NodePos overworldHighX = new NodePos("minecraft:overworld", 0, 10, -100);
        NodePos overworldHighY = new NodePos("minecraft:overworld", -10, 65, 5);
        NodePos overworldHighZ = new NodePos("minecraft:overworld", -10, 64, 6);
        NodePos endPos = new NodePos("minecraft:the_end", -999, 0, -999);

        List<ElectionCandidate<String>> base = List.of(
                new ElectionCandidate<>("M_end", endPos, true),
                new ElectionCandidate<>("M_highX", overworldHighX, true),
                new ElectionCandidate<>("M_low", overworldLow, true),
                new ElectionCandidate<>("M_highY", overworldHighY, true),
                new ElectionCandidate<>("M_highZ", overworldHighZ, true),
                new ElectionCandidate<>("M_offline_lower", new NodePos("a:first", -1000, 0, 0), false));

        Random rng = new Random(0x341L);
        for (int trial = 0; trial < 32; trial++) {
            List<ElectionCandidate<String>> shuffled = new ArrayList<>(base);
            Collections.shuffle(shuffled, rng);
            expect("M_low", VirtualIngredientRegistry.electLeader(shuffled),
                    "lexicographically lowest dimension+pos eligible leader wins regardless of set iteration order");
        }

        List<ElectionCandidate<String>> sameDim = List.of(
                new ElectionCandidate<>("M_highX", overworldHighX, true),
                new ElectionCandidate<>("M_low", overworldLow, true),
                new ElectionCandidate<>("M_highY", overworldHighY, true),
                new ElectionCandidate<>("M_highZ", overworldHighZ, true));
        expect("M_low", VirtualIngredientRegistry.electLeader(sameDim), "lowest (x, y, z) wins within dimension");

        List<ElectionCandidate<String>> noneEligible = List.of(
                new ElectionCandidate<>("M1", overworldLow, false),
                new ElectionCandidate<>("M2", overworldHighX, false));
        expect(null, VirtualIngredientRegistry.electLeader(noneEligible), "null when all candidates ineligible");
    }

    private static void testFixedPointBridgeAndObtainableTokenFiltering() {
        BridgeCoordinator<String> coordinator = new BridgeCoordinator<>();

        // Fixed-point dynamic bridge pattern reconciliation (GNSW First Review #4).
        Set<String> desired = Set.of("mold:plate", "mold:gear");
        expect(true, coordinator.reconcilePublishedKeys(desired), "initial publish reports change");
        expect(false, coordinator.reconcilePublishedKeys(Set.of("mold:gear", "mold:plate")),
                "identical key set converges at fixed point (no redundant ICraftingProvider.requestUpdate)");

        // User Issue #3: BOTH-sourced mold:plate is published for pattern diagnostics, while only mold:gear is
        // obtainable (IN_ME_STOCK / CRAFTABLE). reconcileObtainableKeys tracks strictly the obtainable subset.
        expect(true, coordinator.reconcileObtainableKeys(Set.of("mold:gear", "not_published")),
                "obtainable subset filters against publishedBridgeKeys");
        expect(Set.of("mold:gear"), coordinator.obtainableBridgeKeys(),
                "UNAVAILABLE mold:plate excluded from obtainableBridgeKeys");
        expect(false, coordinator.reconcileObtainableKeys(Set.of("mold:gear")),
                "unchanged obtainable subset reports false");

        // User Issue #3 in MERecipePatternBufferPartMachine: multi-candidate catalyst group [C1, C2] where C1 is BOTH +
        // UNAVAILABLE and C2 is RECIPE_BUFFER + IN_ME_STOCK must skip C1 and bind C2's obtainable bridge token!
        Map<String, String> sealedMap = Map.of("mold:rotor", "vtoken:sealed:rotor");
        Map<String, String> obtainableBridgeMap = Map.of("mold:gear", "vtoken:bridged:gear");

        String pickedMulti = MERecipePatternHelper.selectCatalystVirtualToken(
                List.of("mold:plate", "mold:gear"),
                k -> false,
                sealedMap::get,
                obtainableBridgeMap::get,
                () -> false);
        expect("vtoken:bridged:gear", pickedMulti,
                "UNAVAILABLE BOTH-sourced C1 (mold:plate) is skipped in favor of obtainable C2 (mold:gear)");

        String pickedSingleUnavailable = MERecipePatternHelper.selectCatalystVirtualToken(
                List.of("mold:plate"),
                k -> false,
                sealedMap::get,
                obtainableBridgeMap::get,
                () -> false);
        expect(null, pickedSingleUnavailable,
                "single UNAVAILABLE BOTH-sourced catalyst is NOT injected into MERecipePatternBuffer recipes");

        String pickedSealedOverShared = MERecipePatternHelper.selectCatalystVirtualToken(
                List.of("mold:rotor", "mold:gear"),
                k -> false,
                sealedMap::get,
                obtainableBridgeMap::get,
                () -> true);
        expect("vtoken:sealed:rotor", pickedSealedOverShared, "already-sealed token wins before shared-catalyst check");

        String suppressedByShared = MERecipePatternHelper.selectCatalystVirtualToken(
                List.of("mold:gear"),
                k -> false,
                sealedMap::get,
                obtainableBridgeMap::get,
                () -> true);
        expect(null, suppressedByShared, "shared-catalyst coverage suppresses dynamic bridge fallback");

        String vetoSkipsFirst = MERecipePatternHelper.selectCatalystVirtualToken(
                List.of("fluid:vetoed_potion", "mold:gear"),
                "fluid:vetoed_potion"::equals,
                sealedMap::get,
                obtainableBridgeMap::get,
                () -> false);
        expect("vtoken:bridged:gear", vetoSkipsFirst, "base-fluid vetoed alternative skipped cleanly");

        // Shrinking published keys automatically trims obtainableBridgeKeys.
        expect(true, coordinator.reconcilePublishedKeys(Set.of("mold:plate")), "shrink published keys");
        expect(Set.of(), coordinator.obtainableBridgeKeys(), "obtainableBridgeKeys retains only still-published keys");
        expect(true, coordinator.clearPublishedKeys(), "clear non-empty published keys");
        expect(false, coordinator.clearPublishedKeys(), "second clear is no-op");
    }

    private static void testStructuralVsTransientPassiveCraftBackoff() {
        BridgeCoordinator<String> coordinator = new BridgeCoordinator<>();
        Object invV1 = new Object();
        Object invV2 = new Object();

        // 1. GNSW Third Review #1: Transient failure (all CPUs busy on submitJob, player cancel in jobStateChange, or
        // exception) MUST retry automatically once the 600t cooldown expires even when InventorySnapshot & planningGen
        // did NOT change!
        coordinator.recordFailureCooldown("cpu_busy_catalyst", 100L, 600L);
        expect(true, coordinator.isPassiveCraftSuppressed("cpu_busy_catalyst", 250L, invV1, 5L),
                "transient CPU-busy failure suppressed while 600t cooldown is active");
        expect(true, coordinator.isPassiveCraftSuppressed("cpu_busy_catalyst", 699L, invV1, 5L),
                "transient CPU-busy failure still suppressed at tick 699");
        expect(false, coordinator.isPassiveCraftSuppressed("cpu_busy_catalyst", 700L, invV1, 5L),
                "transient CPU-busy failure RETRIES at tick 700 even with unchanged InventorySnapshot & planningGen");

        // 2. GNSW Second Review #6 + Third Review #1: Structural missing-ingredient failure (plan.simulation() ||
        // !plan.missingItems().isEmpty()) stays suppressed across >= 200 keys until InventorySnapshot or planningGen
        // changes, preventing perpetual craft-calculation churn on unobtainable catalysts.
        for (int i = 0; i < 200; i++) {
            coordinator.recordStructuralPlanFailure("missing_ing_" + i, 100L, 600L, invV1, 5L);
        }
        for (int i = 0; i < 200; i++) {
            expect(true, coordinator.isPassiveCraftSuppressed("missing_ing_" + i, 5_000L, invV1, 5L),
                    "200 structural failures all stay suppressed past 600t without LRU eviction while grid unchanged");
        }
        expect(false, coordinator.isPassiveCraftSuppressed("missing_ing_0", 5_000L, invV2, 5L),
                "structural suppression clears immediately after cooldown when InventorySnapshot advances");
        expect(false, coordinator.isPassiveCraftSuppressed("missing_ing_1", 5_000L, invV1, 6L),
                "structural suppression clears immediately after cooldown when planningGeneration advances");

        // A subsequent transient failure on a formerly structural key replaces the old structural lock cleanly.
        coordinator.recordStructuralPlanFailure("upgraded_key", 100L, 600L, invV1, 5L);
        coordinator.recordFailureCooldown("upgraded_key", 800L, 600L);
        expect(false, coordinator.isPassiveCraftSuppressed("upgraded_key", 1_400L, invV1, 5L),
                "transient cooldown clears prior structural failure state");

        coordinator.pruneExpiredCooldowns(10_000L, invV2, 6L);
        expect(false, coordinator.isOnCooldown("missing_ing_99", 10_000L), "expired cooldowns pruned cleanly");
    }

    private static void testConcurrentPushAndEarlySealedCraftDeliveryPlan() {
        BridgeCoordinator<String> coordinator = new BridgeCoordinator<>();
        expect(PushDecision.SEALED_AND_RETURN, coordinator.resolvePush(false), "first push seals and returns 1x token");
        expect(PushDecision.ALREADY_SEALED_REFUND_AND_RETURN, coordinator.resolvePush(true),
                "concurrent duplicate push refunds real input and still returns 1x token");

        // 1x item delivery.
        CraftDeliveryPlan itemNormal = CraftDeliveryPlan.plan(false, 1L, 0L, 1L, 1000L, false);
        expect(1L, itemNormal.accepted(), "normal 1x item accepted");
        expect(0L, itemNormal.nextRemaining(), "item remaining reaches 0");
        expect(true, itemNormal.attemptSeal(), "normal item seals");
        expect(0L, itemNormal.refundDelivered(), "no refund on normal seal");

        // Multi-batch > 1000 mB fluid craft delivery (400 + 400 + 400 = 1200 mB -> seals at 1000 mB, refunds 200 mB).
        CraftDeliveryPlan f1 = CraftDeliveryPlan.plan(true, 1200L, 0L, 400L, 1000L, false);
        expect(400L, f1.accepted(), "batch 1 accepts 400 mB");
        expect(800L, f1.nextRemaining(), "800 mB remaining");
        expect(400L, f1.nextReceivedFluid(), "400 mB buffered");
        expect(false, f1.attemptSeal(), "not yet at 1000 mB");

        CraftDeliveryPlan f2 = CraftDeliveryPlan.plan(true, f1.nextRemaining(), f1.nextReceivedFluid(), 400L, 1000L,
                false);
        expect(800L, f2.nextReceivedFluid(), "800 mB buffered after batch 2");
        expect(false, f2.attemptSeal(), "still below 1000 mB");

        CraftDeliveryPlan f3 = CraftDeliveryPlan.plan(true, f2.nextRemaining(), f2.nextReceivedFluid(), 400L, 1000L,
                false);
        expect(400L, f3.accepted(), "batch 3 accepts final 400 mB");
        expect(0L, f3.nextRemaining(), "remaining reaches 0");
        expect(0L, f3.nextReceivedFluid(), "buffer cleared on seal");
        expect(true, f3.attemptSeal(), "seals upon crossing 1000 mB");
        expect(200L, f3.refundDelivered(), "200 mB over-threshold surplus refunded");

        // Early-sealed while craft in flight (GNSW Second Review #1): accepts delivery so GRAPH exits SETTLING, and
        // refunds both previously buffered fluid (600 mB) and newly delivered fluid (400 mB) without double-counting.
        CraftDeliveryPlan earlyFluid = CraftDeliveryPlan.plan(true, 400L, 600L, 400L, 1000L, true);
        expect(400L, earlyFluid.accepted(), "accepts 400 mB so GRAPH remainingDelivery hits 0");
        expect(0L, earlyFluid.nextRemaining(), "remainingDelivery == 0");
        expect(0L, earlyFluid.nextReceivedFluid(), "receivedFluid cleared");
        expect(false, earlyFluid.attemptSeal(), "does not re-seal");
        expect(600L, earlyFluid.refundPriorFluid(), "refunds prior 600 mB");
        expect(400L, earlyFluid.refundDelivered(), "refunds delivered 400 mB");
    }

    private static void testUnorderedPositionIdentityMachineStamps() {
        record MockMachine(long posLong, int idHash, long rev, long flags) {}

        MockMachine m1 = new MockMachine(1001L, 0x1111, 5L, 1L);
        MockMachine m2 = new MockMachine(2002L, 0x2222, 5L, 1L);
        MockMachine m3 = new MockMachine(3003L, 0x3333, 9L, 0L);

        // 1. User Issue #2: Order independence across all 6 permutations of unordered grid.getActiveMachines(...) Set.
        List<List<MockMachine>> permutations = List.of(
                List.of(m1, m2, m3),
                List.of(m1, m3, m2),
                List.of(m2, m1, m3),
                List.of(m2, m3, m1),
                List.of(m3, m1, m2),
                List.of(m3, m2, m1));
        long expectedStamp = VirtualSupplyMissingScanner.computeUnorderedMachineStamp(
                VirtualSupplyMissingScanner.SEALED_STAMP_SEED,
                permutations.get(0),
                m -> VirtualSupplyMissingScanner.machineStampTerm(m.posLong(), m.idHash(), m.rev(), m.flags()));
        for (List<MockMachine> perm : permutations) {
            long actual = VirtualSupplyMissingScanner.computeUnorderedMachineStamp(
                    VirtualSupplyMissingScanner.SEALED_STAMP_SEED,
                    perm,
                    m -> VirtualSupplyMissingScanner.machineStampTerm(m.posLong(), m.idHash(), m.rev(), m.flags()));
            expect(expectedStamp, actual, "unordered machine stamp is invariant under Set iteration permutation");
        }

        // 2. User Issue #2: Swapping M1@posA(rev=5, flags=1) for M2@posB(rev=5, flags=1) MUST change the stamp!
        long onlyM1 = VirtualSupplyMissingScanner.computeUnorderedMachineStamp(
                VirtualSupplyMissingScanner.SEALED_STAMP_SEED,
                List.of(m1),
                m -> VirtualSupplyMissingScanner.machineStampTerm(m.posLong(), m.idHash(), m.rev(), m.flags()));
        long onlyM2SameRev = VirtualSupplyMissingScanner.computeUnorderedMachineStamp(
                VirtualSupplyMissingScanner.SEALED_STAMP_SEED,
                List.of(m2),
                m -> VirtualSupplyMissingScanner.machineStampTerm(m.posLong(), m.idHash(), m.rev(), m.flags()));
        expect(false, onlyM1 == onlyM2SameRev,
                "swapping M1@posA(rev=5) with M2@posB(rev=5) produces a distinct stamp");

        // 3. Replacing a broken machine at the EXACT same BlockPos with a new instance (both rev=0) changes the stamp.
        MockMachine oldAtPos = new MockMachine(1001L, 0xAAAA, 0L, 1L);
        MockMachine newAtSamePos = new MockMachine(1001L, 0xBBBB, 0L, 1L);
        long oldStamp = VirtualSupplyMissingScanner.machineStampTerm(
                oldAtPos.posLong(), oldAtPos.idHash(), oldAtPos.rev(), oldAtPos.flags());
        long newStamp = VirtualSupplyMissingScanner.machineStampTerm(
                newAtSamePos.posLong(), newAtSamePos.idHash(), newAtSamePos.rev(), newAtSamePos.flags());
        expect(false, oldStamp == newStamp, "same-BlockPos replacement with new JVM identity changes stamp");
    }

    private static void testMissingScannerGatesPatternFilteringAndDeduplication() {
        // Stage 1 gate.
        expect(false, VirtualSupplyMissingScanner.needsStage1(false, false, 7L, 7L, 11L, 11L, 22L, 22L),
                "Stage 1 skipped when grid, providerGen, sealedStamp, and recipeBufferStamp are unchanged");
        expect(true, VirtualSupplyMissingScanner.needsStage1(false, false, 8L, 7L, 11L, 11L, 22L, 22L),
                "Stage 1 runs on providerGen change");
        expect(true, VirtualSupplyMissingScanner.needsStage1(false, false, 7L, 7L, 12L, 11L, 22L, 22L),
                "Stage 1 runs on sealedStamp change");
        expect(true, VirtualSupplyMissingScanner.needsStage1(false, false, 7L, 7L, 11L, 11L, 23L, 22L),
                "Stage 1 runs on recipeBufferStamp change");

        // GNSW Second Review #1: Stage 1 skips MERecipePatternBuffer-generated patterns carrying "gtlcoreRecipe".
        CompoundTag bufferTag = new CompoundTag();
        bufferTag.putString(VirtualSupplyMissingScanner.TAG_RECIPE_BUFFER_PATTERN, "gtceu:assembler/test");
        expect(true, VirtualSupplyMissingScanner.isRecipeBufferPatternTag(bufferTag),
                "gtlcoreRecipe tag recognized as MERecipePatternBuffer pattern");
        expect(false, VirtualSupplyMissingScanner.isRecipeBufferPatternTag(new CompoundTag()),
                "ordinary encoded AE2 pattern tag is not skipped");
        expect(false, VirtualSupplyMissingScanner.isRecipeBufferPatternTag(null),
                "null pattern tag is not skipped");

        // GNSW Second Review #4: InventorySnapshot reference gate skips Stage 2 on 0-change storage ticks.
        InventorySnapshot snap = InventorySnapshot.EMPTY;
        expect(true, VirtualSupplyMissingScanner.hasRelevantSnapshotChange(snap, null, 10L, Long.MIN_VALUE, k -> true),
                "initial null baseline triggers Stage 2");
        expect(false, VirtualSupplyMissingScanner.hasRelevantSnapshotChange(snap, snap, 11L, 10L, k -> true),
                "identical InventorySnapshot skips Stage 2 even when postRefreshStorageVersion advances 10 -> 11");
        expect(false, VirtualSupplyMissingScanner.needsStage2Evaluation(false, false, false, 999L, 999L),
                "Stage 2 skipped when snapshot and candidate state signature are unchanged");
        expect(true, VirtualSupplyMissingScanner.needsStage2Evaluation(false, false, false, 1000L, 999L),
                "Stage 2 runs when candidate state signature changes");

        // Group deduplication & >64 KiB unsealable alternative dropping (H4 + GNSW Third Review #4).
        List<List<String>> rawGroups = new ArrayList<>();
        for (int i = 0; i < 250; i++) {
            rawGroups.add(List.of("mold:plate"));
            rawGroups.add(Arrays.asList("lens:ruby", "oversized_70kb_item", "lens:red_garnet", "lens:ruby"));
            rawGroups.add(List.of("mold:already_sealed"));
        }
        Set<String> sealed = Set.of("mold:already_sealed");
        List<List<String>> deduped = VirtualSupplyMissingScanner.deduplicateUncoveredGroups(
                rawGroups,
                s -> "oversized_70kb_item".equals(s) ? null : s,
                sealed::contains);
        expect(2, deduped.size(), "750 raw groups collapse to 2 unique unsealed canonical groups");
        expect(List.of("mold:plate"), deduped.get(0), "first deduplicated group");
        expect(List.of("lens:ruby", "lens:red_garnet"), deduped.get(1),
                "oversized alternative dropped and remaining alternatives deduplicated in order");
    }

    private static void testCatalystCoverageCircuitExclusionAndHandlerVetoes() {
        expect(true, MERecipePatternHelper.shouldExcludeCatalystItem(false, false, true),
                "programmed circuit excluded from virtual supply");
        expect(true, MERecipePatternHelper.shouldExcludeCatalystItem(false, true, false),
                "research data item excluded from virtual supply");
        expect(false, MERecipePatternHelper.shouldExcludeCatalystItem(false, false, false),
                "ordinary non-consumed mold/lens retained");

        // Summed multi-slot shared catalyst quantity & whole-handler consumed-input veto (GNSW First #2 / Second #3).
        Map<String, Long> sharedQty = Map.of("mold:plate", 3L, "gtceu:consumed_acid", 2000L, "gtceu:cat_fluid", 16000L);
        expect(false, MERecipePatternHelper.isCatalystGroupCoveredByShared(
                false, List.of("mold:plate"), k -> true, false, false, k -> 4L, sharedQty::get),
                "3 < 4 required catalyst items is NOT covered");
        expect(true, MERecipePatternHelper.isCatalystGroupCoveredByShared(
                false, List.of("mold:plate"), k -> true, false, false, k -> 3L, sharedQty::get),
                "3 >= 3 required catalyst items IS covered");

        boolean fluidVetoed = MERecipePatternHelper.isSharedHandlerVetoedByConsumedInputs(
                List.of("gtceu:consumed_acid"), sharedQty::containsKey);
        expect(true, fluidVetoed, "consumed fluid present in shared tank vetoes shared fluid handler");
        expect(false, MERecipePatternHelper.isCatalystGroupCoveredByShared(
                false, List.of("gtceu:cat_fluid"), k -> false, false, fluidVetoed, k -> 1000L, sharedQty::get),
                "vetoed shared fluid tank cannot claim catalyst coverage");
        expect(false, MERecipePatternHelper.isCatalystGroupCoveredByShared(
                true, List.of("mold:plate"), k -> true, false, false, k -> 1L, sharedQty::get),
                "perTick (tickInputs) catalyst is never covered by shared handler");

        Set<String> consumedBaseFluids = Set.of("gtceu:potion_fluid");
        expect(true, MERecipePatternHelper.isVirtualFluidTokenVetoed("gtceu:potion_fluid", consumedBaseFluids),
                "same base fluid consumed under NBT tag vetoes tagless virtual fluid token");
        expect(false, MERecipePatternHelper.isVirtualFluidTokenVetoed("gtceu:nitrogen", consumedBaseFluids),
                "distinct base fluid is not vetoed");
    }

    private static void testMissingRowModeAbsorbPrecedenceOverInFlightCraft() {
        // User Issue #1: IN_ME_STOCK must remain clickable (ABSORB) even when a slow supplier craft is in flight,
        // and CRAFTABLE is clickable whenever no supplier craft on this grid is active.
        expect(MissingRowMode.ABSORB, MissingRowMode.resolve(MissingStatus.IN_ME_STOCK, false),
                "IN_ME_STOCK without craft -> ABSORB");
        expect(MissingRowMode.ABSORB, MissingRowMode.resolve(MissingStatus.IN_ME_STOCK, true),
                "IN_ME_STOCK WITH in-flight supplier craft -> ABSORB takes precedence");
        expect(MissingRowMode.CRAFT, MissingRowMode.resolve(MissingStatus.CRAFTABLE, false),
                "CRAFTABLE without supplier craft -> CRAFT");
        expect(MissingRowMode.CRAFTING, MissingRowMode.resolve(MissingStatus.CRAFTABLE, true),
                "CRAFTABLE with active supplier craft -> CRAFTING");
        expect(MissingRowMode.UNAVAILABLE, MissingRowMode.resolve(MissingStatus.UNAVAILABLE, false),
                "UNAVAILABLE without craft -> UNAVAILABLE");
        expect(MissingRowMode.CRAFTING, MissingRowMode.resolve(MissingStatus.UNAVAILABLE, true),
                "in-flight supplier craft whose ingredients ran out -> CRAFTING");
    }

    private static void testSyncIdSealedMirrorDeltaCoalescingAndStrict256KiBSlicing() {
        // 1. GNSW Third Review #5b: Two distinct server keys whose custom getShareTag() collapses to an equal client
        // key ("item:share_collapsed") retain distinct syncIds (1L and 2L); deleting 1L NEVER wipes 2L!
        SealedMirror<String> mirror = new SealedMirror<>();
        mirror.resetTo(
                LongArrayList.of(1L, 2L),
                List.of("item:share_collapsed", "item:share_collapsed"),
                false);
        // Remainder frame arrives on tick 0 with fluid syncId 3L and SEALED_FRAME_FINAL.
        expect(true, mirror.applyFrame(
                VirtualSupplyBrowserWidget.SEALED_FRAME_FINAL,
                LongList.of(),
                LongArrayList.of(3L),
                List.of("fluid:water")),
                "final remainder frame commits staged initial mirror");

        List<String> projected = new ArrayList<>();
        int itemCount = mirror.project(projected, s -> s.startsWith("item:"), s -> s.startsWith("fluid:"));
        expect(2, itemCount, "both shareTag-colliding server items remain distinct by syncId");
        expect(List.of("item:share_collapsed", "item:share_collapsed", "fluid:water"), projected,
                "projected items + fluids before delete");

        // Server destroys syncId 1L only.
        expect(true, mirror.applyFrame(
                VirtualSupplyBrowserWidget.SEALED_FRAME_FINAL,
                LongArrayList.of(1L),
                LongList.of(),
                List.of()),
                "single-frame delta remove commits immediately");
        projected.clear();
        expect(1, mirror.project(projected, s -> s.startsWith("item:"), s -> s.startsWith("fluid:")),
                "sibling syncId 2L survives deletion of syncId 1L");
        expect(List.of("item:share_collapsed", "fluid:water"), projected,
                "exact remaining entries after deleting syncId 1L");

        // Staged full resync (SEALED_FRAME_BEGIN .. SEALED_FRAME_FINAL) keeps live view intact until final frame.
        expect(false, mirror.applyFrame(
                VirtualSupplyBrowserWidget.SEALED_FRAME_BEGIN,
                LongList.of(),
                LongArrayList.of(10L),
                List.of("item:new_a")),
                "non-final resync chunk does not commit prematurely");
        projected.clear();
        mirror.project(projected, s -> s.startsWith("item:"), s -> s.startsWith("fluid:"));
        expect(List.of("item:share_collapsed", "fluid:water"), projected,
                "live client mirror remains stable while multi-chunk resync is mid-flight");
        expect(true, mirror.applyFrame(
                VirtualSupplyBrowserWidget.SEALED_FRAME_FINAL,
                LongList.of(),
                LongArrayList.of(11L),
                List.of("fluid:lava")),
                "final resync chunk swaps staging into live atomically");
        projected.clear();
        mirror.project(projected, s -> s.startsWith("item:"), s -> s.startsWith("fluid:"));
        expect(List.of("item:new_a", "fluid:lava"), projected, "atomic full resync result");

        // 2. GNSW Third Review #6a: O(delta) ring-log coalescing cancels transient +id/-id in the same window.
        LongSet clientIds = new LongOpenHashSet(new long[] { 10L, 11L });
        List<SealedChange> changes = List.of(
                new SealedChange(21L, 12L, null, true),
                new SealedChange(22L, 12L, null, false),
                new SealedChange(23L, 10L, null, false),
                new SealedChange(24L, 13L, null, true));
        SealedDelta delta = SyncPacketFramer.coalesceSealedChanges(changes, clientIds::contains);
        expect(LongArrayList.of(10L), delta.removedIds(), "only pre-existing syncId 10L emitted as remove");
        expect(1, delta.added().size(), "transient +12/-12 cancelled; only syncId 13L emitted as add");
        expect(13L, delta.added().get(0).syncId(), "added syncId 13L");

        // 3. GNSW Third Review #4: Strict <= 256 KiB per-packet bound and rejection of any > rowByteBudget() entry.
        int rowBudget = SyncPacketFramer.rowByteBudget();
        expect(262_144, VirtualSupplyBrowserWidget.MAX_SYNC_PACKET_BYTES, "256 KiB hard sync packet cap");
        expect(true, VirtualSupplyBrowserWidget.MAX_ENTRY_WIRE_BYTES <= rowBudget,
                "MAX_ENTRY_WIRE_BYTES (128 KiB) fits strictly inside rowByteBudget");
        expect(true, rowBudget < SyncPacketFramer.payloadByteBudget() &&
                SyncPacketFramer.payloadByteBudget() < VirtualSupplyBrowserWidget.MAX_SYNC_PACKET_BYTES,
                "rowByteBudget reserves chunk and outer LDLib packet framing headroom");

        int[] heavyRows = new int[200];
        Arrays.fill(heavyRows, 65_536);
        int inlineCount = SyncPacketFramer.fitInlinePrefixCount(heavyRows, 128, rowBudget);
        expect(true, inlineCount >= 1 && inlineCount * 65_536 <= rowBudget && inlineCount < 128,
                "inline prefix stops at 256 KiB byte budget");

        List<PacketSlice> slices = SyncPacketFramer.planByteBudgetedSlices(heavyRows, 128, rowBudget);
        int cursor = 0;
        for (PacketSlice slice : slices) {
            expect(cursor, slice.start(), "contiguous slice start");
            expect(true, slice.count() >= 1 && slice.count() <= 128, "slice count in [1, 128]");
            expect(true, slice.count() * 65_536 <= rowBudget, "every chunk strictly <= rowByteBudget (< 256 KiB)");
            cursor = slice.end();
        }
        expect(200, cursor, "100% of rows framed with zero silent skip");

        boolean rejectedOversized = false;
        try {
            SyncPacketFramer.planByteBudgetedSlices(new int[] { rowBudget + 1 }, 128, rowBudget);
        } catch (IllegalArgumentException expected) {
            rejectedOversized = true;
        }
        expect(true, rejectedOversized,
                "single entry > rowByteBudget (e.g. 262,081-900,000 B) is strictly rejected so >256 KiB packet is impossible");
    }

    private static void expect(Object expected, Object actual, String name) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(name + ": expected=" + expected + ", actual=" + actual);
        }
    }
}
