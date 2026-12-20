package org.gtlcore.gtlcore.common.machine;

import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.BridgeCoordinator;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.Core;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.DropSaveResult;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.ElectionCandidate;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.InspectedLegacySlot;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.LegacyMigrationAdapter;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.LegacySlotKind;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.NodePos;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.PushDecision;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.RemovalFluidReconciler;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyMissingScanner;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyRefundEscrowData;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyRefundEscrowData.DeferredReturnRecord;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyRefundEscrowData.QuarantineRecord;
import org.gtlcore.gtlcore.integration.ae2.graph.GraphCpuController;
import org.gtlcore.gtlcore.integration.ae2.graph.GraphDispatchContext;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Automated standalone regression suite wired into Gradle {@code test} and {@code check} via
 * {@code verifyVirtualIngredientSupply}. Exercises live production code paths across {@link VirtualIngredientRegistry},
 * {@link VirtualSupplyRefundEscrowData}, and {@link VirtualSupplyMissingScanner} without requiring full Minecraft
 * registry bootstrap.
 */
public final class VirtualIngredientRegistryTest {

    private static int checks;

    public static void main(String[] args) {
        testUnlimitedDedupAndCoreByteCaps();
        testLegacy288SlotMigrationDuplicatesShellsAndTwo600KiBDropSpill();
        testNoDropAndExplosionOverflowFluidAndEscrowConservation();
        testActualSerializedByteBudgetAndWorldQuarantineCaps();
        testEmptyDropSaveState();
        testDeterministicGridLeaderElection();
        testBridgeCoordinatorAndConcurrentPushDecisions();
        testUnorderedPositionIdentityMachineStamps();
        testScannerTopologyGate();
        testSkyblockMultiTeamEscrowIsolation();
        testQuarantineSecurityKeyIsolation();
        testPagedRegistrySliceBoundaryAndO1ItemSkip();
        testLegacy288SlotWorldAndDropNbtStructures();
        testDeferredVirtualReturnMirrorLifecycle();
        testDeferredVirtualReturnMirrorTimestampEviction();
        testMultiSupplierCumulativeCapacitySimulation();
        testGraphDispatchContextControllerPropagation();
        System.out.println("PASS " + checks + " virtual ingredient supply regression checks");
    }

    private static void testUnlimitedDedupAndCoreByteCaps() {
        Core<String, String> core = new Core<>();
        expect(0L, core.revision(), "initial revision");
        expect(0L, core.totalNbtBytes(), "initial total bytes");
        expect(true, core.isEmpty(), "initial empty");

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
        expect(true, core.destroyItem("gtceu:item_0"), "destroy existing item entry");
        expect(false, core.destroyItem("gtceu:item_0"), "repeat destroy returns false");
        expect(600L * 100L + 200L * 64L - 100L, core.totalNbtBytes(), "total bytes drop by exact item cost");
        expect(true, core.destroyFluid("gtceu:fluid_0"), "destroy existing fluid entry");
        expect(798, core.size(), "size decremented after destroys");

        Core<String, String> capped = new Core<>(3, 1_000, 1_800L);
        expect(false, capped.canAdmit(1_001), "per-entry byte cap rejects 1001 B > 1000 B");
        expect(true, capped.sealItem("a", 900), "admit 900 B entry a");
        expect(true, capped.sealItem("b", 800), "admit 800 B entry b (total 1700 <= 1800)");
        expect(false, capped.sealItem("c_over_total", 200), "reject 200 B entry pushing total 1900 > 1800");
        expect(true, capped.sealFluid("f_fits", 100), "admit 100 B fluid (total 1800 == 1800, count 3 == 3)");
        expect(false, capped.sealFluid("f_over_count", 0), "reject 4th entry when maxEntries == 3");
        expect(true, capped.destroyItem("b"), "destroy 800 B entry b frees capacity");
        expect(1_000L, capped.totalNbtBytes(), "totalNbtBytes drops from 1800 to 1000");
        expect(true, capped.sealItem("c_now_fits", 750), "750 B entry now fits after freeing b");
    }

    private static void testLegacy288SlotMigrationDuplicatesShellsAndTwo600KiBDropSpill() {
        // Exercises live VirtualIngredientRegistry.migrateLegacyInventoryTagWithAdapter + saveForDrop on real NBT
        // covering Fourth Review #2 (two 600 KiB bound wrappers on break) and #5 (duplicate slots & surplus counts).
        record RefundStack(String id, int count) {}

        VirtualIngredientRegistry registry = new VirtualIngredientRegistry();
        Set<String> sealedPayloads = new LinkedHashSet<>();
        List<RefundStack> refunds = new ArrayList<>();

        CompoundTag legacyRoot = new CompoundTag();
        CompoundTag storageTag = new CompoundTag();
        ListTag items = new ListTag();

        // Slot 0: 5x real iron ingot -> seals 1x iron, refunds 4x iron.
        items.add(makeLegacySlot(0, "minecraft:iron_ingot", 5, null));
        // Slot 1: 3x real iron ingot (duplicate slot of already-sealed item!) -> refunds full 3x iron (never
        // swallowed).
        items.add(makeLegacySlot(1, "minecraft:iron_ingot", 3, null));
        // Slot 2: 16x empty unbound gtlcore:virtual_ingredient shell -> refunds 16x empty shells.
        items.add(makeLegacySlot(2, "gtlcore:virtual_ingredient", 16, null));
        // Slot 3: 3x bound virtual wrapper (copper) -> seals 1x copper, quarantines surplus Count=2 bound wrapper.
        CompoundTag copperWrapperTag = new CompoundTag();
        copperWrapperTag.putString("boundPayload", "minecraft:copper_ingot");
        copperWrapperTag.putBoolean("marked", true);
        items.add(makeLegacySlot(3, "gtlcore:virtual_ingredient", 3, copperWrapperTag));
        // Slot 4: 1x duplicate bound virtual wrapper (copper) in another slot -> quarantined intact (never swallowed!).
        items.add(makeLegacySlot(4, "gtlcore:virtual_ingredient", 1, copperWrapperTag.copy()));
        // Slot 5: unparseable removed-mod item -> quarantined raw.
        items.add(makeLegacySlot(5, "removed_mod:deleted_catalyst", 2, null));
        // Slot 6 & Slot 7: Two ~600 KiB bound virtual wrappers (> 64 KiB cap; Fourth Review #2 exact scenario!).
        CompoundTag hugeWrapperA = new CompoundTag();
        hugeWrapperA.putString("boundPayload", "gtceu:huge_nbt_catalyst_a");
        hugeWrapperA.putBoolean("marked", true);
        hugeWrapperA.putByteArray("blob", new byte[600 * 1024]);
        items.add(makeLegacySlot(6, "gtlcore:virtual_ingredient", 1, hugeWrapperA));

        CompoundTag hugeWrapperB = new CompoundTag();
        hugeWrapperB.putString("boundPayload", "gtceu:huge_nbt_catalyst_b");
        hugeWrapperB.putBoolean("marked", true);
        hugeWrapperB.putByteArray("blob", new byte[600 * 1024]);
        items.add(makeLegacySlot(7, "gtlcore:virtual_ingredient", 1, hugeWrapperB));

        // Slot 8: 2x oversized 70 KiB real item -> quarantined in legacy slots (not unbounded pendingRefunds).
        CompoundTag oversizedRealTag = new CompoundTag();
        oversizedRealTag.putByteArray("realBlob", new byte[70 * 1024]);
        items.add(makeLegacySlot(8, "gtceu:oversized_real_tool", 2, oversizedRealTag));

        storageTag.put("Items", items);
        legacyRoot.put("storage", storageTag);

        LegacyMigrationAdapter<String, RefundStack> adapter = new LegacyMigrationAdapter<>() {

            @Override
            public InspectedLegacySlot<String, RefundStack> inspect(CompoundTag slotTag, int slotIndex) {
                String id = slotTag.getString("id");
                int count = slotTag.getByte("Count") & 0xFF;
                if (id.isEmpty() || "minecraft:air".equals(id)) {
                    return new InspectedLegacySlot<>(LegacySlotKind.EMPTY_AIR, 0, null, false, null);
                }
                if (id.startsWith("removed_mod:")) {
                    return new InspectedLegacySlot<>(LegacySlotKind.UNPARSEABLE, count, null, false, null);
                }
                CompoundTag itemTag = slotTag.contains("tag", Tag.TAG_COMPOUND) ? slotTag.getCompound("tag") : null;
                boolean within64KiB = itemTag == null ||
                        itemTag.sizeInBytes() <= VirtualIngredientRegistry.MAX_ENTRY_NBT_BYTES;
                if ("gtlcore:virtual_ingredient".equals(id)) {
                    if (itemTag == null || (!itemTag.contains("boundPayload") && !itemTag.getBoolean("marked"))) {
                        return new InspectedLegacySlot<>(LegacySlotKind.UNBOUND_WRAPPER_SHELL, count, null, within64KiB,
                                new RefundStack(id, 1));
                    }
                    String payload = within64KiB ? itemTag.getString("boundPayload") : null;
                    return new InspectedLegacySlot<>(LegacySlotKind.BOUND_OR_MARKED_WRAPPER, count, payload, false,
                            null);
                }
                String payload = within64KiB ? id : null;
                return new InspectedLegacySlot<>(LegacySlotKind.REAL_ITEM, count, payload, within64KiB,
                        new RefundStack(id, 1));
            }

            @Override
            public boolean isAlreadySealed(String payload) {
                return sealedPayloads.contains(payload);
            }

            @Override
            public boolean trySeal(String payload) {
                return sealedPayloads.add(payload);
            }

            @Override
            public RefundStack createRefundStack(RefundStack template, int count) {
                return new RefundStack(template.id(), count);
            }
        };

        boolean migrated = registry.migrateLegacyInventoryTagWithAdapter(legacyRoot, adapter, refunds);
        expect(true, migrated, "legacy 288-slot migration handled non-empty slots");
        expect(Set.of("minecraft:iron_ingot", "minecraft:copper_ingot"), sealedPayloads,
                "unique sealable real item and bound wrapper payloads sealed once each");

        // Verify refunds: 4x surplus iron from slot 0 + 3x duplicate-slot iron from slot 1 + 16x empty shells from slot
        // 2.
        expect(List.of(
                new RefundStack("minecraft:iron_ingot", 4),
                new RefundStack("minecraft:iron_ingot", 3),
                new RefundStack("gtlcore:virtual_ingredient", 16)),
                refunds,
                "surplus real stack, duplicate real slot, and empty wrapper shells all refunded consistently");

        // Verify quarantinedLegacySlots:
        // 1) surplus Count=2 copper wrapper (slot 3), 2) duplicate Count=1 copper wrapper (slot 4),
        // 3) unparseable removed_mod (slot 5), 4) 600 KiB wrapper A (slot 6), 5) 600 KiB wrapper B (slot 7),
        // 6) 70 KiB real tool x2 (slot 8) => 6 total quarantined legacy slots, ZERO swallowed!
        List<CompoundTag> qSlots = registry.quarantinedLegacySlotsView();
        expect(6, qSlots.size(), "all surplus/duplicate/oversized wrappers and unparseable slots preserved");
        expect((byte) 2, qSlots.get(0).getByte("Count"), "slot 3 surplus bound wrapper retains exact Count=2");
        expect((byte) 1, qSlots.get(1).getByte("Count"), "slot 4 duplicate bound wrapper retains exact Count=1");

        // World save preserves all 6 quarantined slots (including both 600 KiB bound wrappers).
        CompoundTag worldSave = new CompoundTag();
        registry.save(worldSave);
        expect(6, worldSave.getList(VirtualIngredientRegistry.TAG_QUARANTINED_LEGACY_SLOTS, 10).size(),
                "world save preserves both 600 KiB bound wrappers and all duplicate/unparseable slots");

        // Normal Survival harvest / drop budget (1 MiB = 1,048,576 B):
        // The first 600 KiB wrapper fits inside the dropped machine NBT, while the second 600 KiB wrapper CANNOT fit
        // in the same 1 MiB item NBT and MUST be returned in DropSaveResult.omittedLegacySlots() for world drop!
        CompoundTag dropTag = new CompoundTag();
        DropSaveResult dropResult = registry.saveForDrop(dropTag, VirtualIngredientRegistry.MAX_TOTAL_SEALED_NBT_BYTES);
        expect(true, dropTag.sizeInBytes() <= VirtualIngredientRegistry.MAX_TOTAL_SEALED_NBT_BYTES,
                "dropped machine NBT strictly obeys <= 1 MiB budget (" + dropTag.sizeInBytes() + " B)");
        int savedInDrop = dropTag.getList(VirtualIngredientRegistry.TAG_QUARANTINED_LEGACY_SLOTS, 10).size();
        int spilledToWorld = dropResult.omittedLegacySlots().size();
        expect(true, spilledToWorld >= 1,
                "second 600 KiB bound wrapper is returned in omittedLegacySlots instead of silently lost");
        expect(6, savedInDrop + spilledToWorld,
                "100% of quarantined legacy slots conserved across dropped item NBT + world spill (6 == " +
                        savedInDrop + " + " + spilledToWorld + ")");
    }

    private static void testNoDropAndExplosionOverflowFluidAndEscrowConservation() {
        // Fourth Review #1A: Creative break / /setblock air (no saveToItem) with 600 mB buffered partialFluid and
        // empty pendingRefunds MUST promote partialFluid and route it into persistent VirtualSupplyRefundEscrowData!
        Map<String, Long> targetRefunds1A = new LinkedHashMap<>();
        boolean clearedPartial1A = RemovalFluidReconciler.reconcileOnRemove(
                targetRefunds1A,
                "gtceu:molten_naquadah",
                600L,
                false,
                false,
                Map.of(),
                true);
        expect(true, clearedPartial1A, "no-drop finalizer drains fluidIntakeStorage partialFluid");
        expect(600L, targetRefunds1A.get("gtceu:molten_naquadah"),
                "600 mB buffered partialFluid promoted into removal recovery");

        VirtualSupplyRefundEscrowData escrow = new VirtualSupplyRefundEscrowData();
        long posA = 0x123456789AL;
        CompoundTag naquadahTag = makeFluidKeyTag("gtceu:molten_naquadah", null);
        long unrecovered1A = RemovalFluidReconciler.routeUnsavedFluid(
                600L,
                rem -> 0L, // ME offline
                rem -> 0L, // no online grid peers
                rem -> 0L, // no adjacent fluid tanks
                rem -> escrow.depositRawRefund(posA, naquadahTag, rem));
        expect(0L, unrecovered1A, "zero unrecovered mB when ME/peers/neighbors reject fluid");
        expect(600L, escrow.getRawRefundAmount(posA, naquadahTag), "600 mB safely persisted in SavedData escrow");

        // Fourth Review #1B: pendingRefunds fluid partially accepted by neighbor tank (250 of 750 mB), remainder
        // persisted across SavedData NBT disk save/load round-trip, then reclaimed incrementally by online ME flush!
        CompoundTag uuMatterTag = makeFluidKeyTag("gtceu:uu_matter", "custom_nbt");
        long unrecovered1B = RemovalFluidReconciler.routeUnsavedFluid(
                750L,
                rem -> 0L,
                rem -> 0L,
                rem -> 250L, // neighbor tank only has 250 mB free space
                rem -> escrow.depositRawRefund(posA, uuMatterTag, rem));
        expect(0L, unrecovered1B, "remaining 500 mB after 250 mB neighbor fill escrowed without deletion");
        expect(500L, escrow.getRawRefundAmount(posA, uuMatterTag), "exact 500 mB remainder in escrow");

        // Also deposit an unparseable quarantine record during no-drop removal and verify SavedData disk round-trip.
        CompoundTag rawQuarantine = new CompoundTag();
        rawQuarantine.putString("id", "unloaded_mod:future_item");
        long quarantineOwnerKey = VirtualSupplyRefundEscrowData.securityKeyForUuid(
                UUID.fromString("12121212-3434-5656-7878-909090909090"));
        expect(true, escrow.depositQuarantineTag(posA, quarantineOwnerKey, true, rawQuarantine),
                "escrow admits raw quarantine tag");

        CompoundTag savedEscrowNbt = escrow.save(new CompoundTag());
        VirtualSupplyRefundEscrowData reloadedEscrow = VirtualSupplyRefundEscrowData.load(savedEscrowNbt);
        expect(600L, reloadedEscrow.getRawRefundAmount(posA, naquadahTag),
                "reloaded SavedData preserves 600 mB partialFluid");
        expect(500L, reloadedEscrow.getRawRefundAmount(posA, uuMatterTag),
                "reloaded SavedData preserves 500 mB pendingRefunds remainder");
        expect(1, reloadedEscrow.quarantineRecordCount(), "reloaded SavedData preserves quarantine record");

        // Online supplier drains up to 400 mB per storage insert first, then drains all remaining fluid on next tick.
        AtomicLong meReceived = new AtomicLong();
        long firstFlush = reloadedEscrow.drainRawRefunds(null, 32, (keyTag, amount) -> {
            long take = Math.min(400L, amount);
            meReceived.addAndGet(take);
            return take;
        });
        expect(800L, firstFlush, "first online ME flush drains 400 mB from each of the 2 buckets");
        long secondFlush = reloadedEscrow.drainRawRefunds(null, 32, (keyTag, amount) -> {
            meReceived.addAndGet(amount);
            return amount;
        });
        expect(300L, secondFlush, "second online ME flush drains remaining 200 + 100 = 300 mB");
        expect(1_100L, meReceived.get(), "exact total fluid conserved into ME (600 + 500 = 1100 mB)");
        expect(false, reloadedEscrow.hasPendingRefunds(), "escrow refund buckets empty after full recovery");

        expect(0, reloadedEscrow.claimQuarantineForPosition(posA, quarantineOwnerKey + 1L, 16).size(),
                "foreign security key cannot claim owned quarantine record at same position");
        List<QuarantineRecord> claimedQ = reloadedEscrow.claimQuarantineForPosition(posA, quarantineOwnerKey, 16);
        expect(1, claimedQ.size(), "re-placed owner machine at posA reclaims position quarantine record");
        expect(true, reloadedEscrow.isEmpty(), "escrow completely empty after refund & quarantine recovery");

        // Fourth Review #1C: TNT Explosion live-snapshot regression!
        // Case 1C-overflow: saveToItem() ran while !isInValid(), sealed NBT was ~1 MiB so partialFluid (600 mB) did NOT
        // fit (partialSavedToLiveDrop == false), only 100 mB of 500 mB pendingRefunds fit. onMachineRemoved() MUST
        // rescue 600 + (500 - 100) = 1,000 mB!
        Map<String, Long> explosionOverflowRefunds = new LinkedHashMap<>();
        explosionOverflowRefunds.put("gtceu:fluid_refund", 500L);
        boolean clearedOverflowPartial = RemovalFluidReconciler.reconcileOnRemove(
                explosionOverflowRefunds,
                "gtceu:partial_intake_fluid",
                600L,
                true,
                false, // partialSavedToLiveDrop == false (omitted due to 1 MiB budget!)
                Map.of("gtceu:fluid_refund", 100L),
                false);
        expect(true, clearedOverflowPartial, "explosion overflow clears partial buffer after promoting it");
        expect(400L, explosionOverflowRefunds.get("gtceu:fluid_refund"),
                "exact unsaved 400 mB refund overflow retained (500 - 100 saved)");
        expect(600L, explosionOverflowRefunds.get("gtceu:partial_intake_fluid"),
                "600 mB omitted partialFluid rescued into removal pipeline instead of silently lost");

        // Case 1C-fit: partialFluid DID fit in the exploded machine item (partialSavedToLiveDrop == true) and all
        // 500 mB of pendingRefunds fit. onMachineRemoved() MUST clear partialFluid without duplicating it!
        Map<String, Long> explosionFitRefunds = new LinkedHashMap<>();
        explosionFitRefunds.put("gtceu:fluid_refund", 500L);
        boolean clearedFitPartial = RemovalFluidReconciler.reconcileOnRemove(
                explosionFitRefunds,
                "gtceu:partial_intake_fluid",
                600L,
                true,
                true, // partialSavedToLiveDrop == true (already inside dropped machine NBT!)
                Map.of("gtceu:fluid_refund", 500L),
                false);
        expect(true, clearedFitPartial, "explosion fit clears partial buffer without promoting duplicate");
        expect(true, explosionFitRefunds.isEmpty(),
                "zero duplicate refunds when 100% of partialFluid and pendingRefunds fit in dropped item");
    }

    private static void testActualSerializedByteBudgetAndWorldQuarantineCaps() {
        // Fourth Review #3: Fluid byte estimate scales with actual serialized ResourceLocation StringTag + ListTag
        // overhead rather than underestimating long fluid IDs at a flat 64 B.
        int shortFluidBytes = VirtualIngredientRegistry.estimateFluidIdEntryBytes("a:b", null);
        String longFluidId = "gtceu:extremely_long_synthetic_superheavy_plasma_mixture_" + "x".repeat(120);
        int longFluidBytes = VirtualIngredientRegistry.estimateFluidIdEntryBytes(longFluidId, null);
        expect(true, shortFluidBytes >= 64, "short fluid ID respects minimum 64 B estimate");
        expect(true, longFluidBytes > shortFluidBytes && longFluidBytes > 250,
                "long fluid ResourceLocation ID serialized UTF-16/StringTag size accounted in byte ledger");

        // Verify removed legacy fields are no longer in PERSISTED_MACHINE_STATE_KEYS.
        expect(false, VirtualIngredientRegistry.PERSISTED_MACHINE_STATE_KEYS.contains("passiveAutoSeedEnabled"),
                "removed passiveAutoSeedEnabled no longer in PERSISTED_MACHINE_STATE_KEYS");
        expect(false, VirtualIngredientRegistry.PERSISTED_MACHINE_STATE_KEYS.contains("craftingLinks"),
                "removed craftingLinks no longer in PERSISTED_MACHINE_STATE_KEYS");
        expect(true, VirtualIngredientRegistry.PERSISTED_MACHINE_STATE_KEYS.contains("ownerSecurityKey"),
                "persisted ownerSecurityKey tracked in PERSISTED_MACHINE_STATE_KEYS");
        for (String key : VirtualIngredientRegistry.PERSISTED_MACHINE_STATE_KEYS) {
            CompoundTag beWrapped = new CompoundTag();
            CompoundTag beTag = new CompoundTag();
            beTag.putBoolean(key, true);
            beWrapped.put("BlockEntityTag", beTag);
            expect(true, VirtualIngredientRegistry.hasPersistedMachineStateTag(beWrapped),
                    "BlockEntityTag key '" + key + "' detected as persisted machine state");
        }

        // Verify saveForDrop enforces actual tag.sizeInBytes() <= maxTotalBytes even when pre-existing outer tags
        // already consume most of the budget, returning omitted entries rather than exceeding maxTotalBytes!
        VirtualIngredientRegistry registry = new VirtualIngredientRegistry();
        CompoundTag input = new CompoundTag();
        ListTag qEntries = new ListTag();
        for (int i = 0; i < 5; i++) {
            CompoundTag q = new CompoundTag();
            q.putInt("idx", i);
            q.putByteArray("payload", new byte[300]);
            qEntries.add(q);
        }
        input.put(VirtualIngredientRegistry.TAG_QUARANTINED_ENTRIES, qEntries);
        registry.loadAndMigrate(input);

        CompoundTag prePopulatedDrop = new CompoundTag();
        prePopulatedDrop.putByteArray("outerHeader", new byte[900]);
        DropSaveResult boundedRes = registry.saveForDrop(prePopulatedDrop, 1_500);
        expect(true, prePopulatedDrop.sizeInBytes() <= 1_500,
                "saveForDrop strictly enforces actual serialized tag.sizeInBytes() <= maxTotalBytes (" +
                        prePopulatedDrop.sizeInBytes() + " <= 1500)");
        int kept = prePopulatedDrop.getList(VirtualIngredientRegistry.TAG_QUARANTINED_ENTRIES, 10).size();
        expect(5, kept + boundedRes.omittedQuarantinedEntries().size(),
                "every quarantined entry either fits within actual byte cap or is returned in DropSaveResult");

        // Verify world-save quarantine cap (MAX_QUARANTINE_ENTRIES = 512) bounds memory & save size and spills excess.
        VirtualIngredientRegistry cappedWorldReg = new VirtualIngredientRegistry();
        CompoundTag hugeQuarantineInput = new CompoundTag();
        ListTag tooManySlots = new ListTag();
        for (int i = 0; i < VirtualIngredientRegistry.MAX_QUARANTINE_ENTRIES + 25; i++) {
            tooManySlots.add(makeLegacySlot(i, "gtlcore:virtual_ingredient", 1, null));
        }
        hugeQuarantineInput.put(VirtualIngredientRegistry.TAG_QUARANTINED_LEGACY_SLOTS, tooManySlots);
        cappedWorldReg.loadAndMigrate(hugeQuarantineInput);
        expect(VirtualIngredientRegistry.MAX_QUARANTINE_ENTRIES,
                cappedWorldReg.quarantinedLegacySlotsView().size(),
                "in-memory & world-save quarantine list capped at MAX_QUARANTINE_ENTRIES (512)");
        expect(true, cappedWorldReg.hasOverflowSpills(),
                "overflow quarantine spill is visible to O(1) per-tick flush gate");
        expect(25, cappedWorldReg.drainOverflowLegacySlotSpills().size(),
                "25 excess quarantined legacy slots routed to deferred world spill rather than dropped or unbounded");
        expect(false, cappedWorldReg.hasOverflowSpills(),
                "overflow spill flag clears immediately after draining");

        // Verify overflowQuarantineEntrySpills branch of hasOverflowSpills() as well.
        VirtualIngredientRegistry cappedEntryReg = new VirtualIngredientRegistry();
        CompoundTag hugeEntryQuarantineInput = new CompoundTag();
        ListTag tooManyEntries = new ListTag();
        for (int i = 0; i < VirtualIngredientRegistry.MAX_QUARANTINE_ENTRIES + 19; i++) {
            CompoundTag rawEntry = new CompoundTag();
            rawEntry.putString("id", "removed_mod:entry_" + i);
            tooManyEntries.add(rawEntry);
        }
        hugeEntryQuarantineInput.put(VirtualIngredientRegistry.TAG_QUARANTINED_ENTRIES, tooManyEntries);
        cappedEntryReg.loadAndMigrate(hugeEntryQuarantineInput);
        expect(VirtualIngredientRegistry.MAX_QUARANTINE_ENTRIES,
                cappedEntryReg.quarantinedEntriesView().size(),
                "in-memory & world-save quarantine entry list capped at MAX_QUARANTINE_ENTRIES (512)");
        expect(true, cappedEntryReg.hasOverflowSpills(),
                "overflow quarantine entry spill is visible to O(1) per-tick flush gate");
        expect(19, cappedEntryReg.drainOverflowQuarantineEntrySpills().size(),
                "19 excess quarantined entries routed to deferred world spill");
        expect(false, cappedEntryReg.hasOverflowSpills(),
                "overflow entry spill flag clears immediately after draining");

        // Count-capped admitReclaimedQuarantineTag rejection must not enqueue duplicate overflow spills.
        CompoundTag extraReclaim = makeLegacySlot(0, "removed_mod:extra", 1, null);
        expect(false, cappedEntryReg.admitReclaimedQuarantineTag(true, extraReclaim),
                "reclaim rejected when quarantine count == MAX_QUARANTINE_ENTRIES");
        expect(false, cappedEntryReg.admitReclaimedQuarantineTag(false, extraReclaim),
                "entry reclaim rejected when quarantine count == MAX_QUARANTINE_ENTRIES");
        expect(false, cappedEntryReg.hasOverflowSpills(),
                "count-cap reclaim rejection never enqueues overflow spills");

        // Byte-cap (MAX_TOTAL_QUARANTINE_NBT_BYTES = 4 MiB) rejection in admitReclaimedQuarantineTag when count < 512
        // MUST return false WITHOUT enqueueing into overflowLegacySlotSpills or overflowQuarantineEntrySpills (so
        // reclaimPositionEscrowIfPresent re-depositing into escrow never duplicates world drops or escrow records).
        VirtualIngredientRegistry byteCapReclaimReg = new VirtualIngredientRegistry();
        expect(false, byteCapReclaimReg.admitReclaimedQuarantineTag(true, null),
                "null reclaimed quarantine tag rejected cleanly");
        expect(false, byteCapReclaimReg.admitReclaimedQuarantineTag(false, new CompoundTag()),
                "empty reclaimed quarantine tag rejected cleanly");

        CompoundTag chunk950KiB = new CompoundTag();
        chunk950KiB.putString("id", "gtlcore:virtual_ingredient");
        chunk950KiB.putByte("Count", (byte) 1);
        CompoundTag blobTag = new CompoundTag();
        blobTag.putBoolean("marked", true);
        blobTag.putByteArray("blob", new byte[950 * 1024]);
        chunk950KiB.put("tag", blobTag);

        expect(true, byteCapReclaimReg.admitReclaimedQuarantineTag(true, chunk950KiB),
                "admit 1st ~950 KiB reclaimed legacy slot");
        expect(true, byteCapReclaimReg.admitReclaimedQuarantineTag(true, chunk950KiB),
                "admit 2nd ~950 KiB reclaimed legacy slot");
        expect(true, byteCapReclaimReg.admitReclaimedQuarantineTag(false, chunk950KiB),
                "admit 3rd ~950 KiB reclaimed quarantine entry");
        expect(true, byteCapReclaimReg.admitReclaimedQuarantineTag(false, chunk950KiB),
                "admit 4th ~950 KiB reclaimed quarantine entry (~3.7 MiB <= 4 MiB)");
        expect(false, byteCapReclaimReg.hasOverflowSpills(),
                "no overflow spills after valid reclaimed quarantine admissions");

        expect(false, byteCapReclaimReg.admitReclaimedQuarantineTag(true, chunk950KiB),
                "5th ~950 KiB reclaimed legacy slot rejected by 4 MiB byte cap even with count 4 < 512");
        expect(false, byteCapReclaimReg.admitReclaimedQuarantineTag(false, chunk950KiB),
                "5th ~950 KiB reclaimed quarantine entry rejected by 4 MiB byte cap even with count 4 < 512");
        expect(false, byteCapReclaimReg.hasOverflowSpills(),
                "4 MiB byte-cap rejection in admitReclaimedQuarantineTag leaves hasOverflowSpills() == false");
        expect(List.of(), byteCapReclaimReg.drainOverflowLegacySlotSpills(),
                "4 MiB byte-cap rejection enqueues zero duplicate legacy slot spills");
        expect(List.of(), byteCapReclaimReg.drainOverflowQuarantineEntrySpills(),
                "4 MiB byte-cap rejection enqueues zero duplicate quarantine entry spills");
        expect(2, byteCapReclaimReg.quarantinedLegacySlotsView().size(),
                "admitted legacy slot count remains 2 after byte-cap rejection");
        expect(2, byteCapReclaimReg.quarantinedEntriesView().size(),
                "admitted quarantine entry count remains 2 after byte-cap rejection");
    }

    private static void testEmptyDropSaveState() {
        expect(false, VirtualIngredientRegistry.shouldSaveDropState(true, false, true, true, true),
                "default empty machine returns saveBreak() == false so drops have null NBT and stack cleanly");
        expect(true, VirtualIngredientRegistry.shouldSaveDropState(false, false, true, true, true),
                "non-empty sealed registry triggers saveBreak()");
        expect(true, VirtualIngredientRegistry.shouldSaveDropState(true, true, true, true, true),
                "quarantined data triggers saveBreak()");
        expect(true, VirtualIngredientRegistry.shouldSaveDropState(true, false, false, true, true),
                "buffered partial fluid triggers saveBreak()");
        expect(true, VirtualIngredientRegistry.shouldSaveDropState(true, false, true, false, true),
                "unflushed pendingRefunds triggers saveBreak()");
        expect(true, VirtualIngredientRegistry.shouldSaveDropState(true, false, true, true, false),
                "non-default autoBridgeEnabled=false triggers saveBreak()");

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
        expect(null, VirtualIngredientRegistry.electLeader(List.of(
                new ElectionCandidate<>("M1", overworldLow, false))), "null when all candidates ineligible");
    }

    private static void testBridgeCoordinatorAndConcurrentPushDecisions() {
        BridgeCoordinator<String> coordinator = new BridgeCoordinator<>();
        expect(true, coordinator.reconcilePublishedKeys(Set.of("mold:plate", "mold:gear")),
                "initial publish reports change");
        expect(false, coordinator.reconcilePublishedKeys(Set.of("mold:gear", "mold:plate")),
                "identical key set converges at fixed point (no redundant ICraftingProvider.requestUpdate)");
        expect(Set.of("mold:plate", "mold:gear"), coordinator.publishedBridgeKeys(), "published bridge keys view");
        expect(true, coordinator.clearPublishedKeys(), "clear non-empty published keys");
        expect(false, coordinator.clearPublishedKeys(), "second clear is no-op");

        expect(PushDecision.SEALED_AND_RETURN, coordinator.resolvePush(false),
                "first push seals and returns 1x token");
        expect(PushDecision.ALREADY_SEALED_REFUND_AND_RETURN, coordinator.resolvePush(true),
                "concurrent duplicate push refunds real input and still returns 1x token");
    }

    private static void testUnorderedPositionIdentityMachineStamps() {
        record MockMachine(long posLong, int idHash, long rev, long flags) {}

        MockMachine m1 = new MockMachine(1001L, 0x1111, 5L, 1L);
        MockMachine m2 = new MockMachine(2002L, 0x2222, 5L, 1L);
        MockMachine m3 = new MockMachine(3003L, 0x3333, 9L, 0L);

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
    }

    private static void testScannerTopologyGate() {
        expect(false, VirtualSupplyMissingScanner.needsStage1(false, false, 7L, 7L, 11L, 11L),
                "discovery skipped when grid, providerGen, and sealedStamp are unchanged");
        expect(true, VirtualSupplyMissingScanner.needsStage1(false, false, 8L, 7L, 11L, 11L),
                "discovery runs on providerGen change");
        expect(true, VirtualSupplyMissingScanner.needsStage1(false, false, 7L, 7L, 12L, 11L),
                "discovery runs on sealedStamp change");
        expect(true, VirtualSupplyMissingScanner.needsStage1(false, true, 7L, 7L, 11L, 11L),
                "discovery runs on grid change");
        expect(true, VirtualSupplyMissingScanner.needsStage1(false, false, -1L, -1L, 11L, 11L),
                "discovery runs when GraphRequestTracker is absent (providerGen < 0)");
        expect(true, VirtualSupplyMissingScanner.needsStage1(true, false, 7L, 7L, 11L, 11L),
                "discovery runs when forced");

        VirtualSupplyMissingScanner scanner = new VirtualSupplyMissingScanner();
        expect(Set.of(), scanner.bridgeablePayloads(), "fresh scanner has no bridgeable payloads");
        scanner.invalidate();
        expect(Set.of(), scanner.bridgeablePayloads(), "invalidate preserves cached payloads until next refresh");
        scanner.clear();
        expect(Set.of(), scanner.bridgeablePayloads(), "clear resets cached payloads");
        expect(true, VirtualSupplyMissingScanner.shouldIgnorePatternInStage1(null),
                "null pattern ignored during discovery");
    }

    private static void testSkyblockMultiTeamEscrowIsolation() {
        long unowned = VirtualSupplyRefundEscrowData.UNOWNED_SECURITY_KEY;
        expect(-1L, unowned, "UNOWNED_SECURITY_KEY sentinel is -1L");
        expect(unowned, VirtualSupplyRefundEscrowData.securityKeyForUuid(null), "null UUID maps to UNOWNED");
        expect(unowned, VirtualSupplyRefundEscrowData.securityKeyForPlayerId(-1), "negative AE2 playerId maps to UNOWNED");

        UUID uuidTeamA = UUID.fromString("11111111-2222-3333-4444-555555555555");
        UUID uuidTeamB = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        long secTeamA = VirtualSupplyRefundEscrowData.securityKeyForUuid(uuidTeamA);
        long secTeamB = VirtualSupplyRefundEscrowData.securityKeyForUuid(uuidTeamB);
        long secAe2Id = VirtualSupplyRefundEscrowData.securityKeyForPlayerId(42);
        expect(false, secTeamA == unowned, "Team A UUID securityKey is never UNOWNED");
        expect(false, secTeamB == unowned, "Team B UUID securityKey is never UNOWNED");
        expect(false, secAe2Id == unowned, "AE2 playerId securityKey is never UNOWNED");
        expect(secTeamA, VirtualSupplyRefundEscrowData.securityKeyForUuid(uuidTeamA), "UUID securityKey is deterministic");
        expect(false, secTeamA == secTeamB, "distinct team UUIDs produce distinct securityKeys");
        expect(false, secTeamA == secAe2Id, "UUID and AE2 playerId namespaces remain distinct");

        long posTeamA = 0x1001L;
        long posTeamB = 0x2002L;
        long posLegacy = 0x3003L;
        long posTeamARelocated = 0x4004L;
        long posTeamBOnline = 0x5005L;

        // Direct predicate matrix verification.
        expect(true, VirtualSupplyRefundEscrowData.canClaimRefund(posTeamA, secTeamA, posTeamARelocated, secTeamA),
                "owned escrow is claimable by same owner across any position in the dimension");
        expect(false, VirtualSupplyRefundEscrowData.canClaimRefund(posTeamA, secTeamA, posTeamBOnline, secTeamB),
                "owned escrow cannot be drained remotely by another Skyblock team");
        expect(false, VirtualSupplyRefundEscrowData.canClaimRefund(posTeamA, secTeamA, posTeamA, secTeamB),
                "another team placing a machine at Team A's old BlockPos still cannot steal Team A's owned escrow");
        expect(false, VirtualSupplyRefundEscrowData.canClaimRefund(posTeamA, secTeamA, posTeamA, unowned),
                "unowned machine cannot claim Team A's owned escrow even at the same BlockPos");
        expect(false, VirtualSupplyRefundEscrowData.canClaimRefund(posLegacy, unowned, posTeamBOnline, secTeamB),
                "unowned legacy record is strictly position-bound and never drained remotely by another island");
        expect(false, VirtualSupplyRefundEscrowData.canClaimRefund(posLegacy, unowned, posTeamBOnline, unowned),
                "unowned legacy record cannot be drained from a different BlockPos");
        expect(true, VirtualSupplyRefundEscrowData.canClaimRefund(posLegacy, unowned, posLegacy, secTeamA),
                "unowned legacy record is reclaimed strictly at its exact original BlockPos");

        // End-to-end deposit -> SavedData NBT save/load round-trip -> isolated multi-team draining.
        VirtualSupplyRefundEscrowData escrow = new VirtualSupplyRefundEscrowData();
        CompoundTag neutroniumTag = makeFluidKeyTag("gtceu:molten_neutronium", null);
        CompoundTag naquadriaTag = makeFluidKeyTag("gtceu:molten_naquadria", null);
        CompoundTag uuTag = makeFluidKeyTag("gtceu:uu_matter", null);

        expect(true, escrow.depositRawRefund(posTeamA, secTeamA, neutroniumTag, 1_000L), "deposit Team A refund");
        expect(true, escrow.depositRawRefund(posTeamB, secTeamB, naquadriaTag, 500L), "deposit Team B refund");
        expect(true, escrow.depositRawRefund(posLegacy, unowned, uuTag, 750L), "deposit unowned legacy refund");

        CompoundTag saved = escrow.save(new CompoundTag());
        VirtualSupplyRefundEscrowData reloaded = VirtualSupplyRefundEscrowData.load(saved);
        expect(1_000L, reloaded.getRawRefundAmount(posTeamA, neutroniumTag), "Team A refund persisted across NBT");
        expect(500L, reloaded.getRawRefundAmount(posTeamB, naquadriaTag), "Team B refund persisted across NBT");
        expect(750L, reloaded.getRawRefundAmount(posLegacy, uuTag), "unowned refund persisted across NBT");

        // 1. Team B comes online at posTeamBOnline: MUST drain ONLY Team B's 500 mB (0 from Team A, 0 from legacy).
        List<String> teamBClaimedIds = new ArrayList<>();
        long teamBDrained = reloaded.drainClaimableRawRefunds(posTeamBOnline, secTeamB, 32, (keyTag, amount) -> {
            teamBClaimedIds.add(keyTag.getString("id"));
            return amount;
        });
        expect(500L, teamBDrained, "Team B online supplier drains strictly its own 500 mB");
        expect(List.of("gtceu:molten_naquadria"), teamBClaimedIds, "Team B receives only its own fluid");
        expect(1_000L, reloaded.getRawRefundAmount(posTeamA, neutroniumTag), "Team A 1000 mB untouched by Team B");
        expect(750L, reloaded.getRawRefundAmount(posLegacy, uuTag), "unowned 750 mB untouched by remote Team B");

        // 2. Team B places a supplier directly on Team A's former coordinates posTeamA: MUST drain 0!
        long hijackAttempt = reloaded.reclaimPositionRawRefunds(posTeamA, secTeamB, 32, (keyTag, amount) -> amount);
        expect(0L, hijackAttempt, "Team B cannot hijack Team A's owned refund by placing at posTeamA");
        expect(1_000L, reloaded.getRawRefundAmount(posTeamA, neutroniumTag), "Team A 1000 mB still intact");

        // 3. Unowned machine at unrelated position drains 0, while machine at exact posLegacy reclaims 750 mB.
        long remoteUnownedAttempt = reloaded.drainClaimableRawRefunds(posTeamBOnline, unowned, 32,
                (keyTag, amount) -> amount);
        expect(0L, remoteUnownedAttempt, "remote unowned supplier drains 0 from posLegacy");
        long legacyReclaimed = reloaded.reclaimPositionRawRefunds(posLegacy, secTeamA, 32,
                (keyTag, amount) -> amount);
        expect(750L, legacyReclaimed, "supplier placed at exact posLegacy reclaims all 750 mB");

        // 4. Team A comes online at a relocated block position posTeamARelocated and reclaims all 1000 mB.
        long teamADrained = reloaded.drainClaimableRawRefunds(posTeamARelocated, secTeamA, 32,
                (keyTag, amount) -> amount);
        expect(1_000L, teamADrained, "Team A online supplier at new position reclaims full 1000 mB");
        expect(false, reloaded.hasPendingRefunds(), "all escrowed refunds cleanly drained with zero cross-team leak");
    }

    private static void testQuarantineSecurityKeyIsolation() {
        long unowned = VirtualSupplyRefundEscrowData.UNOWNED_SECURITY_KEY;
        long secTeamA = VirtualSupplyRefundEscrowData.securityKeyForUuid(
                UUID.fromString("11111111-2222-3333-4444-555555555555"));
        long secTeamB = VirtualSupplyRefundEscrowData.securityKeyForUuid(
                UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"));
        long posA = 0x6101L;
        long posB = 0x6202L;
        CompoundTag rawTag = new CompoundTag();
        rawTag.putString("id", "unloaded_mod:future_item");

        // Owned quarantine record: persisted with SecurityKey, claimable only by the same key at the original pos.
        VirtualSupplyRefundEscrowData escrow = new VirtualSupplyRefundEscrowData();
        expect(true, escrow.depositQuarantineTag(posA, secTeamA, false, rawTag), "owned quarantine deposited");
        CompoundTag saved = escrow.save(new CompoundTag());
        CompoundTag savedEntry = saved.getList("Quarantine", 10).getCompound(0);
        expect(true, savedEntry.contains("SecurityKey"), "owned quarantine record persists SecurityKey");
        expect(secTeamA, savedEntry.getLong("SecurityKey"), "owned quarantine SecurityKey round-trips");

        VirtualSupplyRefundEscrowData reloaded = VirtualSupplyRefundEscrowData.load(saved);
        expect(0, reloaded.claimQuarantineForPosition(posA, secTeamB, 16).size(),
                "another team cannot claim owned quarantine at same BlockPos");
        expect(0, reloaded.claimQuarantineForPosition(posA, unowned, 16).size(),
                "unowned machine cannot claim owned quarantine at same BlockPos");
        expect(0, reloaded.claimQuarantineForPosition(posB, secTeamA, 16).size(),
                "same team cannot claim position-local quarantine from a different BlockPos");
        expect(1, reloaded.quarantineRecordCount(), "record remains escrowed after rejected claims");
        List<QuarantineRecord> claimed = reloaded.claimQuarantineForPosition(posA, secTeamA, 16);
        expect(1, claimed.size(), "owner key claims owned quarantine at original BlockPos");
        expect(secTeamA, claimed.get(0).securityKey(), "claimed record preserves owner securityKey");
        expect(true, reloaded.isEmpty(), "escrow empty after owner claim");

        // Legacy/unowned quarantine record (no SecurityKey in save): position-bound, any valid machine at exact pos.
        VirtualSupplyRefundEscrowData legacy = new VirtualSupplyRefundEscrowData();
        expect(true, legacy.depositQuarantineTag(posB, unowned, true, rawTag), "legacy quarantine deposited");
        CompoundTag legacySaved = legacy.save(new CompoundTag());
        CompoundTag legacyEntry = legacySaved.getList("Quarantine", 10).getCompound(0);
        expect(false, legacyEntry.contains("SecurityKey"), "unowned quarantine omits SecurityKey field");
        VirtualSupplyRefundEscrowData reloadedLegacy = VirtualSupplyRefundEscrowData.load(legacySaved);
        expect(0, reloadedLegacy.claimQuarantineForPosition(posA, secTeamA, 16).size(),
                "legacy quarantine is not claimable from a different BlockPos");
        List<QuarantineRecord> legacyClaimed = reloadedLegacy.claimQuarantineForPosition(posB, secTeamA, 16);
        expect(1, legacyClaimed.size(), "legacy unowned quarantine stays position-bound and backwards compatible");
        expect(unowned, legacyClaimed.get(0).securityKey(), "loaded legacy record defaults to UNOWNED securityKey");
    }

    private static void testPagedRegistrySliceBoundaryAndO1ItemSkip() {
        List<String> out = new ArrayList<>();
        VirtualIngredientRegistry.copyPageSliceInto(List.of(), List.of(), 0, 45, out);
        expect(List.of(), out, "empty item+fluid collections yield empty slice");

        Core<String, String> core = new Core<>();
        for (int i = 0; i < 60; i++) {
            core.sealItem("item_" + i, 32);
        }
        for (int i = 0; i < 40; i++) {
            core.sealFluid("fluid_" + i, 32);
        }

        // maxCount <= 0 and negative startIndex edge cases.
        VirtualIngredientRegistry.copyPageSliceInto(core.items(), core.fluids(), 0, 0, out);
        expect(List.of(), out, "maxCount == 0 yields empty slice");
        VirtualIngredientRegistry.copyPageSliceInto(core.items(), core.fluids(), -5, 3, out);
        expect(List.of("item_0", "item_1", "item_2"), out, "negative startIndex clamps cleanly to 0");

        // Page 0 (0..44): 45 items.
        out.clear();
        VirtualIngredientRegistry.copyPageSliceInto(core.items(), core.fluids(), 0, 45, out);
        expect(45, out.size(), "page 0 returns 45 items");
        expect("item_0", out.get(0), "page 0 starts at item_0");
        expect("item_44", out.get(44), "page 0 ends at item_44");

        // Page 1 (45..89): mixed boundary of 15 items (item_45..item_59) + 30 fluids (fluid_0..fluid_29).
        out.clear();
        VirtualIngredientRegistry.copyPageSliceInto(core.items(), core.fluids(), 45, 45, out);
        expect(45, out.size(), "page 1 returns 45 mixed entries across item/fluid boundary");
        expect("item_45", out.get(0), "page 1 starts at item_45");
        expect("item_59", out.get(14), "page 1 item tail is item_59");
        expect("fluid_0", out.get(15), "page 1 transitions seamlessly to fluid_0");
        expect("fluid_29", out.get(44), "page 1 ends at fluid_29");

        // Page 2 (90..99): fluid-only page (startIndex >= items.size()) MUST skip items in O(1) without calling
        // items.iterator()!
        AbstractCollection<String> forbidIterateItems = new AbstractCollection<>() {

            @Override
            public Iterator<String> iterator() {
                throw new AssertionError("items.iterator() must not be called when startIndex >= items.size()");
            }

            @Override
            public int size() {
                return 60;
            }
        };
        out.clear();
        VirtualIngredientRegistry.copyPageSliceInto(forbidIterateItems, core.fluids(), 90, 45, out);
        expect(10, out.size(), "page 2 returns remaining 10 fluids while skipping items in O(1)");
        expect("fluid_30", out.get(0), "page 2 starts at fluid_30");
        expect("fluid_39", out.get(9), "page 2 ends at fluid_39");

        // Out-of-range page (startIndex >= total) returns empty without iterating either collection.
        out.clear();
        VirtualIngredientRegistry.copyPageSliceInto(forbidIterateItems, core.fluids(), 100, 45, out);
        expect(List.of(), out, "startIndex == total returns empty slice");
    }

    private static void testLegacy288SlotWorldAndDropNbtStructures() {
        record RefundEntry(String id, int count, String tagMarker) {}

        for (boolean worldSaveStructure : new boolean[] { true, false }) {
            String mode = worldSaveStructure ? "world-save inventory.storage.Items" : "dropped-item inventory.Items";
            ListTag items = new ListTag();

            // Slot 0: 12x real mold with custom NBT -> 1 sealed, 11 refunded.
            CompoundTag moldNbt = new CompoundTag();
            moldNbt.putString("marker", "plate_mold_v1");
            items.add(makeLegacySlot(0, "gtceu:plate_casting_mold", 12, moldNbt));

            // Slot 17: 7x duplicate slot of same real mold -> all 7 refunded in full.
            items.add(makeLegacySlot(17, "gtceu:plate_casting_mold", 7, moldNbt.copy()));

            // Slot 42: 32x empty unbound virtual_ingredient shells -> all 32 refunded in full.
            items.add(makeLegacySlot(42, "gtlcore:virtual_ingredient", 32, null));

            // Slot 105: 4x marked virtual_ingredient wrapper -> 1 payload sealed, surplus Count=3 quarantined.
            CompoundTag markedLensWrapper = new CompoundTag();
            markedLensWrapper.putString("boundPayload", "gtceu:ruby_lens");
            markedLensWrapper.putBoolean("marked", true);
            items.add(makeLegacySlot(105, "gtlcore:virtual_ingredient", 4, markedLensWrapper));

            // Slot 287: 2x duplicate marked wrapper in final 288th slot -> preserved intact in quarantinedLegacySlots.
            items.add(makeLegacySlot(287, "gtlcore:virtual_ingredient", 2, markedLensWrapper.copy()));

            CompoundTag serializedHandler = new CompoundTag();
            serializedHandler.putInt("Size", VirtualIngredientRegistry.LEGACY_SLOT_COUNT);
            serializedHandler.put("Items", items);

            CompoundTag inventoryTag = new CompoundTag();
            if (worldSaveStructure) {
                inventoryTag.put("storage", serializedHandler);
            } else {
                inventoryTag = serializedHandler;
            }

            VirtualIngredientRegistry registry = new VirtualIngredientRegistry();
            Set<String> sealed = new LinkedHashSet<>();
            List<RefundEntry> refunds = new ArrayList<>();

            LegacyMigrationAdapter<String, RefundEntry> adapter = new LegacyMigrationAdapter<>() {

                @Override
                public InspectedLegacySlot<String, RefundEntry> inspect(CompoundTag slotTag, int slotIndex) {
                    String id = slotTag.getString("id");
                    int count = slotTag.getByte("Count") & 0xFF;
                    if (id.isEmpty() || "minecraft:air".equals(id) || count <= 0) {
                        return new InspectedLegacySlot<>(LegacySlotKind.EMPTY_AIR, 0, null, false, null);
                    }
                    CompoundTag tag = slotTag.contains("tag", Tag.TAG_COMPOUND) ? slotTag.getCompound("tag") : null;
                    if ("gtlcore:virtual_ingredient".equals(id)) {
                        if (tag == null || (!tag.contains("boundPayload") && !tag.getBoolean("marked"))) {
                            return new InspectedLegacySlot<>(LegacySlotKind.UNBOUND_WRAPPER_SHELL, count, null, true,
                                    new RefundEntry(id, 1, ""));
                        }
                        return new InspectedLegacySlot<>(LegacySlotKind.BOUND_OR_MARKED_WRAPPER, count,
                                tag.getString("boundPayload"), false, null);
                    }
                    String marker = tag != null ? tag.getString("marker") : "";
                    String payloadKey = marker.isEmpty() ? id : id + "#" + marker;
                    return new InspectedLegacySlot<>(LegacySlotKind.REAL_ITEM, count, payloadKey, true,
                            new RefundEntry(id, 1, marker));
                }

                @Override
                public boolean isAlreadySealed(String payload) {
                    return sealed.contains(payload);
                }

                @Override
                public boolean trySeal(String payload) {
                    return sealed.add(payload);
                }

                @Override
                public RefundEntry createRefundStack(RefundEntry template, int count) {
                    return new RefundEntry(template.id(), count, template.tagMarker());
                }
            };

            expect(true, registry.migrateLegacyInventoryTagWithAdapter(inventoryTag, adapter, refunds),
                    mode + " reports migrated=true");
            expect(Set.of("gtceu:plate_casting_mold#plate_mold_v1", "gtceu:ruby_lens"), sealed,
                    mode + " seals 1 copy of real item and 1 copy of marked wrapper payload");
            expect(List.of(
                    new RefundEntry("gtceu:plate_casting_mold", 11, "plate_mold_v1"),
                    new RefundEntry("gtceu:plate_casting_mold", 7, "plate_mold_v1"),
                    new RefundEntry("gtlcore:virtual_ingredient", 32, "")),
                    refunds,
                    mode + " refunds Count-1 real items, full duplicate real slots, and full empty shells");
            List<CompoundTag> quarantined = registry.quarantinedLegacySlotsView();
            expect(2, quarantined.size(),
                    mode + " preserves surplus and duplicate marked virtual wrappers in quarantinedLegacySlots");
            expect(105, quarantined.get(0).getInt("Slot"), mode + " surplus wrapper retains Slot=105");
            expect((byte) 3, quarantined.get(0).getByte("Count"), mode + " surplus wrapper retains Count=3");
            expect(287, quarantined.get(1).getInt("Slot"), mode + " duplicate wrapper retains Slot=287");
            expect((byte) 2, quarantined.get(1).getByte("Count"), mode + " duplicate wrapper retains Count=2");
        }
    }

    private static void testDeferredVirtualReturnMirrorLifecycle() {
        VirtualSupplyRefundEscrowData escrow = new VirtualSupplyRefundEscrowData();
        expect(true, escrow.isEmpty(), "fresh escrow with zero deferred returns is empty");

        UUID jobA = UUID.fromString("10101010-2020-3030-4040-505050505050");
        UUID jobB = UUID.fromString("a1a1a1a1-b2b2-c3c3-d4d4-e5e5e5e5e5e5");
        UUID ticketA1 = UUID.fromString("00000001-0000-0000-0000-000000000001");
        UUID ticketA2 = UUID.fromString("00000002-0000-0000-0000-000000000002");
        UUID ticketB1 = UUID.fromString("00000003-0000-0000-0000-000000000003");
        UUID ticketB2 = UUID.fromString("00000004-0000-0000-0000-000000000004");

        CompoundTag wrapperTag1 = makeWrapperKeyTag("gtceu:plate_casting_mold");
        CompoundTag wrapperTag2 = makeWrapperKeyTag("gtceu:gear_casting_mold");
        CompoundTag wrapperTag3 = makeWrapperKeyTag("gtceu:rotor_casting_mold");

        // Reject invalid inputs cleanly.
        expect(false, escrow.putDeferredVirtualReturn(null, jobA, wrapperTag1, 1L), "null ticketId rejected");
        expect(false, escrow.putDeferredVirtualReturn(ticketA1, null, wrapperTag1, 1L), "null jobId rejected");
        expect(false, escrow.putDeferredVirtualReturn(ticketA1, jobA, new CompoundTag(), 1L), "empty keyTag rejected");
        expect(false, escrow.putDeferredVirtualReturn(ticketA1, jobA, wrapperTag1, 0L), "zero amount rejected");

        // Insert tickets across two concurrent crafting jobs.
        expect(true, escrow.putDeferredVirtualReturn(ticketA1, jobA, wrapperTag1, 1L), "admit ticketA1 for jobA");
        expect(true, escrow.putDeferredVirtualReturn(ticketA2, jobA, wrapperTag2, 2L), "admit ticketA2 for jobA");
        expect(true, escrow.putDeferredVirtualReturn(ticketB1, jobB, wrapperTag3, 1L), "admit ticketB1 for jobB");
        expect(false, escrow.isEmpty(), "escrow non-empty while deferred virtual returns are mirrored");
        expect(false, escrow.hasPendingRefunds(),
                "deferred CPU virtual returns never masquerade as MEStorage pendingRefunds");

        // Duplicate ticketId insertion is idempotent and preserves original ticket record.
        expect(true, escrow.putDeferredVirtualReturn(ticketA1, jobA, wrapperTag1, 99L),
                "duplicate ticketId insert returns true idempotently");

        // NBT save/load round-trip preserves all tickets and amounts.
        CompoundTag saved = escrow.save(new CompoundTag());
        expect(true, saved.contains("DeferredVirtualReturns", Tag.TAG_LIST),
                "SavedData persists DeferredVirtualReturns list");
        VirtualSupplyRefundEscrowData reloaded = VirtualSupplyRefundEscrowData.load(saved);
        expect(false, reloaded.isEmpty(), "reloaded escrow retains mirrored deferred virtual returns");

        // Single-ticket retirement removes strictly that ticket.
        expect(false, reloaded.removeDeferredVirtualReturnTicket(null), "null ticket removal returns false");
        expect(true, reloaded.removeDeferredVirtualReturnTicket(ticketA2), "remove delivered ticketA2");
        expect(false, reloaded.removeDeferredVirtualReturnTicket(ticketA2), "repeat ticketA2 removal returns false");

        // Claiming for jobA returns strictly jobA's remaining deduplicated ticket without touching concurrent jobB.
        List<DeferredReturnRecord> claimedJobA = reloaded.claimDeferredVirtualReturnsForJob(jobA);
        expect(1, claimedJobA.size(), "claimDeferredVirtualReturnsForJob(jobA) claims remaining 1 ticket");
        expect(ticketA1, claimedJobA.get(0).ticketId(), "claimed ticketId matches ticketA1");
        expect(jobA, claimedJobA.get(0).jobId(), "claimed jobId matches jobA");
        expect(1L, claimedJobA.get(0).amount(), "idempotent dedup preserved original amount=1L");
        expect("gtceu:plate_casting_mold", claimedJobA.get(0).rawKeyTag().getString("payload"),
                "claimed rawKeyTag round-trips intact");
        expect(List.of(), reloaded.claimDeferredVirtualReturnsForJob(jobA), "jobA mirror empty after claim");
        expect(false, reloaded.isEmpty(), "concurrent jobB ticket remains untouched in mirror");

        // Purging jobB on order cancel/finish removes all jobB tickets and leaves escrow completely empty.
        expect(true, reloaded.putDeferredVirtualReturn(ticketB2, jobB, wrapperTag2, 3L), "admit ticketB2 for jobB");
        expect(0, reloaded.purgeDeferredVirtualReturnsForJob(jobA), "purging already-empty jobA removes 0");
        expect(2, reloaded.purgeDeferredVirtualReturnsForJob(jobB), "purging cancelled/finished jobB removes 2 tickets");
        expect(List.of(), reloaded.claimDeferredVirtualReturnsForJob(jobB), "jobB has 0 tickets after purge");
        expect(true, reloaded.isEmpty(), "escrow completely empty after jobA claim + jobB purge");
        expect(true, reloaded.save(new CompoundTag()).isEmpty(), "empty escrow omits DeferredVirtualReturns tag");
    }

    private static void testDeferredVirtualReturnMirrorTimestampEviction() {
        // 1. Timestamp round-trip, duplicate-ticket immutability, and legacy default 0.
        UUID job = UUID.fromString("20202020-3030-4040-5050-606060606060");
        UUID ticket = UUID.fromString("00000010-0000-0000-0000-000000000010");
        CompoundTag wrapperTag = makeWrapperKeyTag("gtceu:plate_casting_mold");
        VirtualSupplyRefundEscrowData timed = new VirtualSupplyRefundEscrowData();
        expect(true, timed.putDeferredVirtualReturn(ticket, job, wrapperTag, 4L, 123_456_789L),
                "admit timestamped deferred mirror ticket");
        expect(true, timed.putDeferredVirtualReturn(ticket, job, wrapperTag, 99L, 999_999_999L),
                "duplicate ticketId insert with later timestamp stays idempotent");
        CompoundTag saved = timed.save(new CompoundTag());
        ListTag savedList = saved.getList("DeferredVirtualReturns", Tag.TAG_COMPOUND);
        expect(1, savedList.size(), "single mirror ticket persisted");
        expect(123_456_789L, savedList.getCompound(0).getLong("CreatedAt"),
                "mirror save persists original CreatedAt timestamp");
        List<DeferredReturnRecord> reloadedClaim = VirtualSupplyRefundEscrowData.load(saved)
                .claimDeferredVirtualReturnsForJob(job);
        expect(1, reloadedClaim.size(), "timestamped ticket claimed after reload");
        expect(123_456_789L, reloadedClaim.get(0).createdAtMillis(),
                "original timestamp survives load and duplicate insert does not overwrite it");
        expect(4L, reloadedClaim.get(0).amount(), "original amount survives duplicate insert");

        savedList.getCompound(0).remove("CreatedAt");
        List<DeferredReturnRecord> legacyClaim = VirtualSupplyRefundEscrowData.load(saved)
                .claimDeferredVirtualReturnsForJob(job);
        expect(1, legacyClaim.size(), "legacy mirror entry without CreatedAt still loads");
        expect(0L, legacyClaim.get(0).createdAtMillis(), "legacy mirror entry defaults to timestamp 0 (oldest)");

        // 2. Entry-count cap: eviction picks the smallest timestamp, even when it was inserted last.
        VirtualSupplyRefundEscrowData full = new VirtualSupplyRefundEscrowData();
        int maxTickets = VirtualSupplyRefundEscrowData.MAX_DEFERRED_VIRTUAL_RETURNS;
        CompoundTag smallMirrorTag = new CompoundTag();
        smallMirrorTag.putBoolean("v", true);
        boolean filled = true;
        for (int i = 0; i < maxTickets; i++) {
            filled &= full.putDeferredVirtualReturn(
                    new UUID(0x4444L, i), new UUID(0x3333L, i), smallMirrorTag, 1L, 10_000L + i);
        }
        expect(true, filled, "all MAX_DEFERRED_VIRTUAL_RETURNS timestamped tickets admitted");
        expect(maxTickets, full.save(new CompoundTag()).getList("DeferredVirtualReturns", Tag.TAG_COMPOUND).size(),
                "count-cap fill holds all MAX_DEFERRED_VIRTUAL_RETURNS tickets before pressure");
        UUID lateTicket = new UUID(0x4444L, 9_001L);
        UUID lateJob = new UUID(0x3333L, 9_001L);
        expect(true, full.putDeferredVirtualReturn(lateTicket, lateJob, smallMirrorTag, 7L, 5L),
                "insert at count cap succeeds by evicting the oldest timestamp");
        expect(true, full.putDeferredVirtualReturn(
                new UUID(0x4444L, 9_002L), new UUID(0x3333L, 9_002L), smallMirrorTag, 8L, 20_000L),
                "second insert at count cap succeeds");
        expect(0, full.claimDeferredVirtualReturnsForJob(new UUID(0x3333L, 0)).size(),
                "ticket with smallest old timestamp evicted first on count cap");
        expect(0, full.claimDeferredVirtualReturnsForJob(lateJob).size(),
                "late-inserted ticket with globally smallest timestamp is evicted next");
        List<DeferredReturnRecord> newestClaim = full.claimDeferredVirtualReturnsForJob(new UUID(0x3333L, 9_002L));
        expect(1, newestClaim.size(), "newly admitted ticket survives cap eviction");
        expect(20_000L, newestClaim.get(0).createdAtMillis(), "newly admitted ticket keeps its explicit timestamp");
        expect(1, full.claimDeferredVirtualReturnsForJob(new UUID(0x3333L, 1)).size(),
                "second-oldest ticket survives count-cap eviction of index 0");
        expect(1, full.claimDeferredVirtualReturnsForJob(new UUID(0x3333L, maxTickets - 1)).size(),
                "newest original ticket survives count-cap eviction");
        expect(maxTickets - 3, full.save(new CompoundTag()).getList("DeferredVirtualReturns", Tag.TAG_COMPOUND).size(),
                "count-cap eviction leaves MAX_DEFERRED_VIRTUAL_RETURNS - 3 tickets after 3 claimed tickets");

        // 3. Byte-cap eviction: evict oldest until the NBT budget fits; oversized entry rejected without mutating.
        VirtualSupplyRefundEscrowData bytesCapped = new VirtualSupplyRefundEscrowData();
        StringBuilder blobBuilder = new StringBuilder(100_000);
        for (int i = 0; i < 100_000; i++) blobBuilder.append('a');
        CompoundTag bigKeyTag = new CompoundTag();
        bigKeyTag.putString("payload", blobBuilder.toString());
        int perEntryBytes = bigKeyTag.sizeInBytes() + 64;
        int fitting = VirtualSupplyRefundEscrowData.MAX_DEFERRED_VIRTUAL_RETURN_NBT_BYTES / perEntryBytes;
        expect(true, fitting >= 3, "100 KB mirror entries fit at least 3 into the deferred NBT budget");
        boolean byteFilled = true;
        for (int i = 0; i < fitting; i++) {
            byteFilled &= bytesCapped.putDeferredVirtualReturn(
                    new UUID(0x5555L, i), new UUID(0x6666L, i), bigKeyTag, 1L, 100L + i);
        }
        expect(true, byteFilled, "fill deferred mirror to its NBT byte budget");
        int entriesAfterFill = bytesCapped.save(new CompoundTag())
                .getList("DeferredVirtualReturns", Tag.TAG_COMPOUND).size();
        expect(fitting, entriesAfterFill, "byte-budget fill admits exactly floor(budget / entryBytes) entries");
        CompoundTag hugeKeyTag = new CompoundTag();
        StringBuilder hugeBuilder = new StringBuilder(1_100_000);
        for (int i = 0; i < 1_100_000; i++) hugeBuilder.append('b');
        hugeKeyTag.putString("payload", hugeBuilder.toString());
        expect(false, bytesCapped.putDeferredVirtualReturn(
                new UUID(0x5555L, 9_500L), new UUID(0x6666L, 9_500L), hugeKeyTag, 1L, 1L),
                "individually oversized mirror entry rejected");
        expect(entriesAfterFill, bytesCapped.save(new CompoundTag())
                .getList("DeferredVirtualReturns", Tag.TAG_COMPOUND).size(),
                "oversized rejection does not evict existing mirror entries");
        UUID byteNewJob = new UUID(0x6666L, 9_001L);
        expect(true, bytesCapped.putDeferredVirtualReturn(
                new UUID(0x5555L, 9_001L), byteNewJob, bigKeyTag, 2L, 999L),
                "byte-cap insert succeeds by evicting oldest entries until it fits");
        expect(0, bytesCapped.claimDeferredVirtualReturnsForJob(new UUID(0x6666L, 0)).size(),
                "byte-cap eviction drops oldest timestamp entry");
        expect(1, bytesCapped.claimDeferredVirtualReturnsForJob(new UUID(0x6666L, 1)).size(),
                "byte-cap eviction keeps next-oldest entry");
        List<DeferredReturnRecord> byteNewClaim = bytesCapped.claimDeferredVirtualReturnsForJob(byteNewJob);
        expect(1, byteNewClaim.size(), "byte-cap admitted ticket survives");
        expect(999L, byteNewClaim.get(0).createdAtMillis(), "byte-cap admitted ticket keeps timestamp");
        expect(1, bytesCapped.claimDeferredVirtualReturnsForJob(new UUID(0x6666L, fitting - 1)).size(),
                "byte-cap eviction keeps newest original entry");
    }

    private static void testMultiSupplierCumulativeCapacitySimulation() {
        // 1. Parity between remainingEntries() / remainingNbtBytes() and Core.canAdmit across combined items + fluids.
        Core<String, String> core = new Core<>(3, 1_000, 1_800L);
        expect(3, core.remainingEntries(), "initial remainingEntries == 3");
        expect(1_800, core.remainingNbtBytes(), "initial remainingNbtBytes == 1800");

        expect(true, core.sealItem("item_a", 900), "seal 900 B item");
        expect(2, core.remainingEntries(), "remainingEntries drops to 2");
        expect(900, core.remainingNbtBytes(), "remainingNbtBytes drops to 900");
        expect(true, core.canAdmit(core.remainingNbtBytes()), "canAdmit accepts exact remainingNbtBytes (900 B)");
        expect(false, core.canAdmit(core.remainingNbtBytes() + 1), "canAdmit rejects remainingNbtBytes + 1 (901 B)");

        expect(true, core.sealFluid("fluid_b", 600), "seal 600 B fluid into shared capacity ledger");
        expect(1, core.remainingEntries(), "combined item+fluid remainingEntries drops to 1");
        expect(300, core.remainingNbtBytes(), "combined item+fluid remainingNbtBytes drops to 300");
        expect(true, core.canAdmit(300), "canAdmit accepts exact 300 B remainder");
        expect(false, core.canAdmit(301), "canAdmit rejects 301 B");

        expect(true, core.sealItem("item_c", 300), "seal final 300 B item filling both count and byte caps");
        expect(0, core.remainingEntries(), "remainingEntries == 0 at capacity");
        expect(0, core.remainingNbtBytes(), "remainingNbtBytes == 0 at capacity");
        expect(false, core.canAdmit(0), "canAdmit rejects 0 B when remainingEntries == 0");

        expect(true, core.destroyFluid("fluid_b"), "destroy 600 B fluid restores capacity");
        expect(1, core.remainingEntries(), "remainingEntries restored to 1");
        expect(600, core.remainingNbtBytes(), "remainingNbtBytes restored to 600");

        VirtualIngredientRegistry freshReg = new VirtualIngredientRegistry();
        expect(VirtualIngredientRegistry.MAX_SEALED_ENTRIES, freshReg.remainingEntries(),
                "fresh registry exposes MAX_SEALED_ENTRIES (16,384)");
        expect(VirtualIngredientRegistry.MAX_TOTAL_SEALED_NBT_BYTES -
                VirtualIngredientRegistry.OUTER_DROP_TAG_RESERVE_BYTES,
                freshReg.remainingNbtBytes(),
                "fresh registry exposes exact Core NBT byte budget (1,046,528 B)");

        // 2. P2 Sub-case 5A: Leader M1 full (by count or bytes), Peer M2 empty -> M2 seamlessly admits all candidates.
        List<String> candidates5A = List.of("cat:a_300", "cat:b_400", "cat:c_500");
        Map<String, Integer> sizes5A = Map.of("cat:a_300", 300, "cat:b_400", 400, "cat:c_500", 500);
        expect(candidates5A,
                VirtualIngredientRegistry.selectAdmissibleCandidates(
                        candidates5A, sizes5A::get, 1_000,
                        new int[] { 0, 16_384 }, new int[] { 500_000, 1_046_528 }),
                "full-count leader M1 delegates all bridge candidates to empty peer M2");
        expect(candidates5A,
                VirtualIngredientRegistry.selectAdmissibleCandidates(
                        candidates5A, sizes5A::get, 1_000,
                        new int[] { 100, 16_384 }, new int[] { 0, 1_046_528 }),
                "byte-exhausted leader M1 delegates all bridge candidates to empty peer M2");

        // 3. P2 Sub-case 5B: M1 has 900 B left facing two 600 B candidates in deterministic sorted order.
        List<String> two600Candidates = List.of("cat:alpha_600", "cat:beta_600");
        int[] singleFreeEntries = new int[] { 10 };
        int[] singleFreeBytes = new int[] { 900 };
        List<String> admittedSingle = VirtualIngredientRegistry.selectAdmissibleCandidates(
                two600Candidates, k -> 600, 1_000, singleFreeEntries, singleFreeBytes);
        expect(List.of("cat:alpha_600"), admittedSingle,
                "single supplier with 900 B free admits only the 1st 600 B candidate in deterministic sorted order");
        expect(true, Arrays.equals(new int[] { 10 }, singleFreeEntries) &&
                Arrays.equals(new int[] { 900 }, singleFreeBytes),
                "selectAdmissibleCandidates does not mutate caller capacity arrays");

        // Adding peer M2 with 700 B free allows alpha_600 on M1 and beta_600 on M2, while withholding gamma_600
        // and skipping duplicate / invalid-byte candidates.
        List<String> mixedCandidates = List.of(
                "cat:alpha_600",
                "cat:alpha_600", // duplicate ignored
                "cat:oversized_1200", // > maxSingleEntryBytes (1000) skipped
                "cat:zero_0", // <= 0 skipped
                "cat:beta_600",
                "cat:gamma_600");
        Map<String, Integer> mixedSizes = Map.of(
                "cat:alpha_600", 600,
                "cat:oversized_1200", 1_200,
                "cat:zero_0", 0,
                "cat:beta_600", 600,
                "cat:gamma_600", 600);
        List<String> admittedDual = VirtualIngredientRegistry.selectAdmissibleCandidates(
                mixedCandidates, mixedSizes::get, 1_000,
                new int[] { 10, 10 }, new int[] { 900, 700 });
        expect(List.of("cat:alpha_600", "cat:beta_600"), admittedDual,
                "cumulative simulation packs alpha_600 into M1 (900->300) and beta_600 into M2 (700->100), withholding gamma_600");
    }

    private static void testGraphDispatchContextControllerPropagation() {
        GraphCpuController first = bareGraphCpuController();
        GraphCpuController second = bareGraphCpuController();

        expect(null, GraphDispatchContext.controller(), "no originating controller outside dispatch");
        expect(false, GraphDispatchContext.active(), "dispatch context inactive outside dispatch");
        expect(1L, GraphDispatchContext.operations(), "operations default to 1 outside dispatch");

        GraphCpuController captured = GraphDispatchContext.call(first, Map.of(), 3L, () -> GraphDispatchContext.controller());
        expect(first, captured, "dispatch call exposes originating GraphCpuController");
        expect(null, GraphDispatchContext.controller(), "controller cleared after top-level dispatch returns");

        long nestedOperations = GraphDispatchContext.call(first, Map.of(), 4L, () -> GraphDispatchContext.call(Map.of(), 9L, GraphDispatchContext::operations));
        expect(9L, nestedOperations, "nested legacy overload preserves context and updates operations");
        expect(null, GraphDispatchContext.controller(), "nested legacy overload leaves no leaked context");

        GraphCpuController restored = GraphDispatchContext.call(first, Map.of(), 2L, () -> {
            GraphCpuController inner = GraphDispatchContext.call(second, Map.of(), 5L, () -> {
                expect(second, GraphDispatchContext.controller(), "nested explicit controller overrides batch");
                expect(true, GraphDispatchContext.active(), "nested dispatch remains active");
                return GraphDispatchContext.controller();
            });
            expect(second, inner, "nested explicit controller call returns inner controller");
            return GraphDispatchContext.controller();
        });
        expect(first, restored, "outer controller restored after nested explicit controller call");
        expect(null, GraphDispatchContext.controller(), "controller cleared after nested outer call exits");

        try {
            GraphDispatchContext.call(first, Map.of(), 1L, () -> {
                throw new IllegalStateException("boom");
            });
            expect(false, true, "exception expected from dispatch supplier");
        } catch (IllegalStateException expected) {
            expect("boom", expected.getMessage(), "dispatch supplier exception propagates");
        }
        expect(null, GraphDispatchContext.controller(), "controller cleared after supplier exception");
        expect(false, GraphDispatchContext.active(), "dispatch active flag cleared after supplier exception");

        // Guard contract: an uninitialised controller (no runtime/link yet) must fail closed and never throw.
        expect(false, first.canAcceptVirtualBridgeReturn(null, 1L), "null wrapper rejected by preflight");
        expect(false, first.canAcceptVirtualBridgeReturn(null, 0L), "non-positive amount rejected by preflight");
        expect(false, first.acceptOrDeferVirtualBridgeReturn(null, null, 1L),
                "invalid controller rejects accept/defer without throwing");
        expect(false, first.forceAcceptOrDeferVirtualBridgeReturn(null, null, 1L),
                "invalid controller rejects forced post-seal defer fallback without throwing");
    }

    private static final Unsafe TEST_UNSAFE;

    static {
        try {
            Field field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            TEST_UNSAFE = (Unsafe) field.get(null);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /**
     * Allocates a host-less controller without bootstrapping AE2 registries; only identity/guard fields are touched.
     */
    private static GraphCpuController bareGraphCpuController() {
        try {
            return (GraphCpuController) TEST_UNSAFE.allocateInstance(GraphCpuController.class);
        } catch (InstantiationException e) {
            throw new AssertionError(e);
        }
    }

    private static CompoundTag makeWrapperKeyTag(String payloadId) {
        CompoundTag tag = new CompoundTag();
        tag.putString("#c", "ae2:i");
        tag.putString("id", "gtlcore:virtual_ingredient");
        tag.putString("payload", payloadId);
        return tag;
    }

    private static CompoundTag makeLegacySlot(int slot, String id, int count, CompoundTag itemTag) {
        CompoundTag slotTag = new CompoundTag();
        slotTag.putInt("Slot", slot);
        slotTag.putString("id", id);
        slotTag.putByte("Count", (byte) count);
        if (itemTag != null) {
            slotTag.put("tag", itemTag);
        }
        return slotTag;
    }

    private static CompoundTag makeFluidKeyTag(String fluidId, String optionalNbt) {
        CompoundTag keyTag = new CompoundTag();
        keyTag.putString("#c", "ae2:f");
        keyTag.putString("id", fluidId);
        if (optionalNbt != null) {
            CompoundTag nbt = new CompoundTag();
            nbt.putString("custom", optionalNbt);
            keyTag.put("tag", nbt);
        }
        return keyTag;
    }

    private static void expect(Object expected, Object actual, String name) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(name + ": expected=" + expected + ", actual=" + actual);
        }
    }
}
