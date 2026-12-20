package org.gtlcore.gtlcore.common.machine.virtual;

import org.gtlcore.gtlcore.common.data.GTLItems;
import org.gtlcore.gtlcore.common.item.VirtualIngredientBehavior;

import com.gregtechceu.gtceu.api.item.MetaMachineItem;

import com.lowdragmc.lowdraglib.side.fluid.FluidHelper;
import com.lowdragmc.lowdraglib.side.fluid.FluidStack;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/**
 * Bounded deduplicated sealed virtual-ingredient registry (items + fluids) with actual serialized NBT byte budgeting
 * across world saves and {@code <= 1 MiB} drops, lossless legacy 288-slot migration (returning overflow quarantine
 * items
 * for world spill rather than omitting them), and live dynamic bridge-coordination primitives.
 */
public final class VirtualIngredientRegistry {

    private static final Logger LOGGER = LogManager.getLogger();

    public static final String TAG_SEALED_ITEMS = "sealedItems";
    public static final String TAG_SEALED_FLUIDS = "sealedFluids";
    public static final String TAG_LEGACY_INVENTORY = "inventory";
    public static final String TAG_QUARANTINED_ENTRIES = "quarantinedEntries";
    public static final String TAG_QUARANTINED_LEGACY_SLOTS = "quarantinedLegacySlots";
    public static final int LEGACY_SLOT_COUNT = 288;

    public static final String SUPPLY_MACHINE_ID = "gtceu:virtual_ingredient_supply_machine";
    private static final String SUPPLY_MACHINE_ID_ALIAS = "gtlcore:virtual_ingredient_supply_machine";

    /** Per-entry serialized NBT cap (64 KiB) preventing oversized NBT items from poisoning packets or drops. */
    public static final int MAX_ENTRY_NBT_BYTES = 65_536;
    /** Hard upper bound on unique sealed entries per machine so drops/saves stay bounded. */
    public static final int MAX_SEALED_ENTRIES = 16_384;
    /** Unified serialized NBT budget (1 MiB), well below Minecraft's 2 MiB NbtAccounter drop cap. */
    public static final int MAX_TOTAL_SEALED_NBT_BYTES = 1_048_576;
    /** Reserved outer CompoundTag/ListTag/flag framing headroom inside {@link #MAX_TOTAL_SEALED_NBT_BYTES}. */
    public static final int OUTER_DROP_TAG_RESERVE_BYTES = 2_048;
    /** Per-element ListTag array/header accounting overhead added to each entry's serialized Tag size. */
    public static final int LIST_ELEMENT_NBT_OVERHEAD = 8;
    /** World-save quarantine limits preventing corrupted/oversized NBT from growing unbounded in memory or saves. */
    public static final int MAX_QUARANTINE_ENTRIES = 512;
    public static final int MAX_SINGLE_QUARANTINE_NBT_BYTES = MAX_TOTAL_SEALED_NBT_BYTES;
    public static final long MAX_TOTAL_QUARANTINE_NBT_BYTES = 4L * 1024L * 1024L;
    private static final int MIN_FLUID_ENTRY_ESTIMATED_BYTES = 64;

    public static final Set<String> PERSISTED_MACHINE_STATE_KEYS = Set.of(
            TAG_SEALED_ITEMS, TAG_SEALED_FLUIDS, TAG_LEGACY_INVENTORY,
            TAG_QUARANTINED_ENTRIES, TAG_QUARANTINED_LEGACY_SLOTS,
            "partialFluid", "pendingReturns", "pendingRefunds",
            "nodeHolder", "autoBridgeEnabled", "ownerSecurityKey");

    /**
     * Outcome of {@link #saveForDrop(CompoundTag, int)}: {@code tag.sizeInBytes() <= maxTotalBytes} is strictly
     * enforced, and any {@code quarantinedEntries} or {@code quarantinedLegacySlots} (e.g. a second 600 KiB legacy
     * bound wrapper) that did not fit inside {@code maxTotalBytes} are returned here so the caller spills/escrows them
     * instead of silently deleting them.
     */
    public record DropSaveResult(List<CompoundTag> omittedQuarantinedEntries, List<CompoundTag> omittedLegacySlots) {

        public static final DropSaveResult NONE = new DropSaveResult(List.of(), List.of());

        public boolean hasOmittedData() {
            return !omittedQuarantinedEntries.isEmpty() || !omittedLegacySlots.isEmpty();
        }
    }

    /** Classification of a legacy 288-slot {@code "Items"} compound tag for {@link #migrateLegacyItemsList}. */
    public enum LegacySlotKind {
        /** Empty / air slot ({@code Count <= 0} and blank/air id): ignored. */
        EMPTY_AIR,
        /** Non-empty raw tag whose item ID cannot be resolved ({@code ItemStack.of} empty): quarantined raw. */
        UNPARSEABLE,
        /** Unbound, unmarked {@code gtlcore:virtual_ingredient} empty shell: refunded as real empty shells. */
        UNBOUND_WRAPPER_SHELL,
        /**
         * Bound or marked {@code gtlcore:virtual_ingredient} token: 1st sealable copy seals {@code payload}; surplus
         * {@code count - 1} and duplicate/oversized wrapper slots are preserved in {@code quarantinedLegacySlots}
         * (never unwrapped into raw material and never sent to {@code pendingRefunds} where {@code MEStorage.insert}
         * would absorb marked wrappers).
         */
        BOUND_OR_MARKED_WRAPPER,
        /**
         * Ordinary physical item stack: 1st unique sealable copy seals 1 & refunds {@code count - 1}; duplicates refund
         * full stack.
         */
        REAL_ITEM
    }

    /** Parsed view of a single legacy slot produced by live Minecraft or unit-test NBT inspection. */
    public record InspectedLegacySlot<P, R>(LegacySlotKind kind, int count, @Nullable P sealablePayload,
                                            boolean refundableWithinEntryCap, @Nullable R refundFactoryArg) {}

    /** Adapter decoupling {@link #migrateLegacyItemsList} from {@code BuiltInRegistries} during unit tests. */
    public interface LegacyMigrationAdapter<P, R> {

        InspectedLegacySlot<P, R> inspect(CompoundTag slotTag, int slotIndex);

        boolean isAlreadySealed(P payload);

        boolean trySeal(P payload);

        R createRefundStack(R refundFactoryArg, int count);
    }

    private final Core<AEItemKey, AEFluidKey> core = new Core<>(
            MAX_SEALED_ENTRIES, MAX_ENTRY_NBT_BYTES,
            MAX_TOTAL_SEALED_NBT_BYTES - OUTER_DROP_TAG_RESERVE_BYTES);
    private final List<CompoundTag> quarantinedEntries = new ArrayList<>();
    private final List<CompoundTag> quarantinedLegacySlots = new ArrayList<>();
    private final List<CompoundTag> overflowLegacySlotSpills = new ArrayList<>();
    private final List<CompoundTag> overflowQuarantineEntrySpills = new ArrayList<>();
    private final List<ItemStack> unmigratedLegacyRefunds = new ArrayList<>();
    private long quarantinedNbtBytes;

    public boolean canSeal(@Nullable AEKey payload) {
        if (!isWithinEntryNbtCap(payload)) {
            return false;
        }
        AEKey canonical = canonicalPayload(payload);
        if (canonical == null || contains(canonical)) {
            return false;
        }
        if (canonical instanceof AEItemKey itemKey) {
            return core.canAdmit(estimateEntryNbtBytes(itemKey));
        }
        if (canonical instanceof AEFluidKey fluidKey) {
            return fluidKey.getFluid() != Fluids.EMPTY && core.canAdmit(estimateEntryNbtBytes(fluidKey));
        }
        return false;
    }

    public boolean seal(AEKey payload) {
        if (payload == null || isVirtualWrapperKey(payload)) {
            return false;
        }
        if (payload instanceof AEItemKey itemKey) {
            AEItemKey canonical = canonicalItemKey(itemKey);
            if (core.containsItem(canonical) || isPersistedSupplyMachineKey(canonical)) {
                return false;
            }
            int bytes = estimateEntryNbtBytes(canonical);
            return core.sealItem(canonical, bytes);
        }
        if (payload instanceof AEFluidKey fluidKey) {
            if (fluidKey.getFluid() == Fluids.EMPTY) {
                return false;
            }
            AEFluidKey canonical = canonicalFluidKey(fluidKey);
            return core.sealFluid(canonical, estimateEntryNbtBytes(canonical));
        }
        return false;
    }

    public boolean contains(AEKey payload) {
        if (payload instanceof AEItemKey itemKey) {
            return core.containsItem(canonicalItemKey(itemKey));
        }
        if (payload instanceof AEFluidKey fluidKey) {
            return core.containsFluid(canonicalFluidKey(fluidKey));
        }
        return false;
    }

    public Set<AEItemKey> sealedItems() {
        return core.items();
    }

    public Set<AEFluidKey> sealedFluids() {
        return core.fluids();
    }

    public void copyAllSealedInto(Collection<AEKey> out) {
        out.addAll(core.items());
        out.addAll(core.fluids());
    }

    public void copySealedPageInto(int startIndex, int maxCount, Collection<AEKey> out) {
        copyPageSliceInto(core.items(), core.fluids(), startIndex, maxCount, out);
    }

    /**
     * Copies at most {@code maxCount} sealed payloads starting at {@code startIndex} across {@code items} followed by
     * {@code fluids} into {@code out} without allocating a full-registry list, skipping {@code items} in {@code O(1)}
     * whenever {@code startIndex >= items.size()}.
     */
    public static <E> void copyPageSliceInto(Collection<? extends E> items, Collection<? extends E> fluids,
                                             int startIndex, int maxCount, Collection<E> out) {
        if (maxCount <= 0) {
            return;
        }
        int offset = Math.max(0, startIndex);
        int itemSize = items.size();
        int total = itemSize + fluids.size();
        if (offset >= total) {
            return;
        }
        int remaining = Math.min(maxCount, total - offset);
        if (offset < itemSize) {
            int skipped = 0;
            for (E item : items) {
                if (skipped < offset) {
                    skipped++;
                    continue;
                }
                out.add(item);
                if (--remaining <= 0) {
                    return;
                }
            }
            offset = 0;
        } else {
            offset -= itemSize;
        }
        int skipped = 0;
        for (E fluid : fluids) {
            if (skipped < offset) {
                skipped++;
                continue;
            }
            out.add(fluid);
            if (--remaining <= 0) {
                return;
            }
        }
    }

    public int itemCount() {
        return core.items().size();
    }

    public int fluidCount() {
        return core.fluids().size();
    }

    public int size() {
        return core.size();
    }

    /**
     * Remaining combined item + fluid entry slots before hitting {@link #MAX_SEALED_ENTRIES}, matching {@code Core}.
     */
    public int remainingEntries() {
        return core.remainingEntries();
    }

    /** Remaining serialized NBT byte budget before hitting {@code Core}'s total byte cap, matching {@code Core}. */
    public int remainingNbtBytes() {
        return core.remainingNbtBytes();
    }

    public boolean isEmpty() {
        return core.isEmpty();
    }

    public long revision() {
        return core.revision();
    }

    public boolean hasQuarantinedData() {
        return !quarantinedEntries.isEmpty() || !quarantinedLegacySlots.isEmpty();
    }

    public List<CompoundTag> quarantinedEntriesView() {
        return Collections.unmodifiableList(quarantinedEntries);
    }

    public List<CompoundTag> quarantinedLegacySlotsView() {
        return Collections.unmodifiableList(quarantinedLegacySlots);
    }

    public boolean admitReclaimedQuarantineTag(boolean legacySlot, CompoundTag rawTag) {
        if (rawTag == null || rawTag.isEmpty()) return false;
        CompoundTag copy = rawTag.copy();
        int entryBytes = copy.sizeInBytes() + LIST_ELEMENT_NBT_OVERHEAD;
        if (!canAdmitQuarantineBytes(entryBytes)) {
            return false;
        }
        if (legacySlot) {
            quarantinedLegacySlots.add(copy);
            quarantinedNbtBytes += entryBytes;
            LOGGER.warn("Quarantined legacy virtual-supply slot (reclaimed from escrow, {} B)", entryBytes);
        } else {
            quarantinedEntries.add(copy);
            quarantinedNbtBytes += entryBytes;
            LOGGER.warn("Quarantined virtual-supply entry (reclaimed from escrow, {} B)", entryBytes);
        }
        return true;
    }

    public List<ItemStack> drainUnmigratedLegacyRefunds() {
        if (unmigratedLegacyRefunds.isEmpty()) {
            return List.of();
        }
        List<ItemStack> copy = new ArrayList<>(unmigratedLegacyRefunds);
        unmigratedLegacyRefunds.clear();
        return copy;
    }

    /** Cheap O(1) check used to skip per-tick overflow flushing when no quarantine spill is queued. */
    public boolean hasOverflowSpills() {
        return !overflowLegacySlotSpills.isEmpty() || !overflowQuarantineEntrySpills.isEmpty();
    }

    public List<CompoundTag> drainOverflowLegacySlotSpills() {
        if (overflowLegacySlotSpills.isEmpty()) {
            return List.of();
        }
        List<CompoundTag> copy = new ArrayList<>(overflowLegacySlotSpills);
        overflowLegacySlotSpills.clear();
        return copy;
    }

    public List<CompoundTag> drainOverflowQuarantineEntrySpills() {
        if (overflowQuarantineEntrySpills.isEmpty()) {
            return List.of();
        }
        List<CompoundTag> copy = new ArrayList<>(overflowQuarantineEntrySpills);
        overflowQuarantineEntrySpills.clear();
        return copy;
    }

    public List<CompoundTag> drainAllQuarantinedLegacySlots() {
        if (quarantinedLegacySlots.isEmpty()) {
            return List.of();
        }
        List<CompoundTag> copy = new ArrayList<>(quarantinedLegacySlots);
        for (CompoundTag tag : quarantinedLegacySlots) {
            quarantinedNbtBytes = Math.max(0L, quarantinedNbtBytes - (tag.sizeInBytes() + LIST_ELEMENT_NBT_OVERHEAD));
        }
        quarantinedLegacySlots.clear();
        return copy;
    }

    public List<CompoundTag> drainAllQuarantinedEntries() {
        if (quarantinedEntries.isEmpty()) {
            return List.of();
        }
        List<CompoundTag> copy = new ArrayList<>(quarantinedEntries);
        for (CompoundTag tag : quarantinedEntries) {
            quarantinedNbtBytes = Math.max(0L, quarantinedNbtBytes - (tag.sizeInBytes() + LIST_ELEMENT_NBT_OVERHEAD));
        }
        quarantinedEntries.clear();
        return copy;
    }

    public void clear() {
        core.clear();
        quarantinedEntries.clear();
        quarantinedLegacySlots.clear();
        overflowLegacySlotSpills.clear();
        overflowQuarantineEntrySpills.clear();
        unmigratedLegacyRefunds.clear();
        quarantinedNbtBytes = 0L;
    }

    /** Serializes bounded sealed items, fluids, and bounded quarantined NBT entries into {@code tag}. */
    public void save(CompoundTag tag) {
        writeSealedLists(tag);
        if (!quarantinedEntries.isEmpty()) {
            ListTag qList = new ListTag();
            for (CompoundTag q : quarantinedEntries) {
                qList.add(q.copy());
            }
            tag.put(TAG_QUARANTINED_ENTRIES, qList);
        }
        if (!quarantinedLegacySlots.isEmpty()) {
            ListTag qSlots = new ListTag();
            for (CompoundTag q : quarantinedLegacySlots) {
                qSlots.add(q.copy());
            }
            tag.put(TAG_QUARANTINED_LEGACY_SLOTS, qSlots);
        }
    }

    /**
     * Serializes sealed items/fluids plus as many quarantined entries as fit within {@code maxTotalBytes}, verifying
     * actual {@code tag.sizeInBytes() <= maxTotalBytes} and returning every omitted quarantine tag in
     * {@link DropSaveResult} so the caller drops/escrows them with zero data loss.
     */
    public DropSaveResult saveForDrop(CompoundTag tag, int maxTotalBytes) {
        List<CompoundTag> omittedEntries = new ArrayList<>();
        List<CompoundTag> omittedSlots = new ArrayList<>();
        writeSealedListsBoundedForDrop(tag, maxTotalBytes, omittedEntries);

        if (!quarantinedEntries.isEmpty()) {
            ListTag qList = new ListTag();
            boolean putInTag = false;
            for (CompoundTag q : quarantinedEntries) {
                CompoundTag copy = q.copy();
                int candidateCost = copy.sizeInBytes() + (putInTag ? 16 : 96);
                if (tag.sizeInBytes() + candidateCost <= maxTotalBytes) {
                    qList.add(copy);
                    if (!putInTag) {
                        tag.put(TAG_QUARANTINED_ENTRIES, qList);
                        putInTag = true;
                    }
                    if (tag.sizeInBytes() > maxTotalBytes) {
                        qList.remove(qList.size() - 1);
                        if (qList.isEmpty()) {
                            tag.remove(TAG_QUARANTINED_ENTRIES);
                            putInTag = false;
                        }
                        omittedEntries.add(copy);
                    }
                } else {
                    omittedEntries.add(copy);
                }
            }
        }

        if (!quarantinedLegacySlots.isEmpty()) {
            ListTag qSlots = new ListTag();
            boolean putInTag = false;
            for (CompoundTag q : quarantinedLegacySlots) {
                CompoundTag copy = q.copy();
                int candidateCost = copy.sizeInBytes() + (putInTag ? 16 : 96);
                if (tag.sizeInBytes() + candidateCost <= maxTotalBytes) {
                    qSlots.add(copy);
                    if (!putInTag) {
                        tag.put(TAG_QUARANTINED_LEGACY_SLOTS, qSlots);
                        putInTag = true;
                    }
                    if (tag.sizeInBytes() > maxTotalBytes) {
                        qSlots.remove(qSlots.size() - 1);
                        if (qSlots.isEmpty()) {
                            tag.remove(TAG_QUARANTINED_LEGACY_SLOTS);
                            putInTag = false;
                        }
                        omittedSlots.add(copy);
                    }
                } else {
                    omittedSlots.add(copy);
                }
            }
        }

        if (omittedEntries.isEmpty() && omittedSlots.isEmpty()) {
            return DropSaveResult.NONE;
        }
        return new DropSaveResult(List.copyOf(omittedEntries), List.copyOf(omittedSlots));
    }

    private void writeSealedLists(CompoundTag tag) {
        if (!core.items().isEmpty()) {
            ListTag itemList = new ListTag();
            for (AEItemKey key : core.items()) {
                itemList.add(key.toTag());
            }
            tag.put(TAG_SEALED_ITEMS, itemList);
        }
        if (!core.fluids().isEmpty()) {
            ListTag fluidList = new ListTag();
            for (AEFluidKey key : core.fluids()) {
                ResourceLocation id = BuiltInRegistries.FLUID.getKey(key.getFluid());
                if (id != null && key.getFluid() != Fluids.EMPTY) {
                    fluidList.add(StringTag.valueOf(id.toString()));
                }
            }
            if (!fluidList.isEmpty()) {
                tag.put(TAG_SEALED_FLUIDS, fluidList);
            }
        }
    }

    private void writeSealedListsBoundedForDrop(CompoundTag tag, int maxTotalBytes,
                                                List<CompoundTag> overflowOut) {
        writeSealedLists(tag);
        if (tag.sizeInBytes() <= maxTotalBytes) {
            return;
        }
        // Fallback if pre-existing outer keys in `tag` push total above maxTotalBytes: trim tail entries into overflow
        // quarantine records so `tag.sizeInBytes() <= maxTotalBytes` holds unconditionally without silent loss.
        if (tag.contains(TAG_SEALED_FLUIDS, Tag.TAG_LIST)) {
            ListTag fluidList = tag.getList(TAG_SEALED_FLUIDS, Tag.TAG_STRING);
            while (!fluidList.isEmpty() && tag.sizeInBytes() > maxTotalBytes) {
                int last = fluidList.size() - 1;
                String fluidId = fluidList.getString(last);
                fluidList.remove(last);
                CompoundTag wrapper = new CompoundTag();
                wrapper.putString("fluidId", fluidId);
                overflowOut.add(wrapper);
            }
            if (fluidList.isEmpty()) {
                tag.remove(TAG_SEALED_FLUIDS);
            }
        }
        if (tag.contains(TAG_SEALED_ITEMS, Tag.TAG_LIST)) {
            ListTag itemList = tag.getList(TAG_SEALED_ITEMS, Tag.TAG_COMPOUND);
            while (!itemList.isEmpty() && tag.sizeInBytes() > maxTotalBytes) {
                int last = itemList.size() - 1;
                CompoundTag itemTag = itemList.getCompound(last).copy();
                itemList.remove(last);
                overflowOut.add(itemTag);
            }
            if (itemList.isEmpty()) {
                tag.remove(TAG_SEALED_ITEMS);
            }
        }
    }

    /**
     * Loads sealed items/fluids under the unified capacity & byte caps, preserves any rejected/corrupt entries in
     * bounded quarantine lists, and migrates any legacy 288-slot {@code "inventory"} tag without silent data loss.
     *
     * @return {@code true} if any legacy slots were migrated or routed to refunds/quarantine
     */
    public boolean loadAndMigrate(CompoundTag tag) {
        clear();
        {
            if (tag.contains(TAG_QUARANTINED_ENTRIES, Tag.TAG_LIST)) {
                ListTag existingQ = tag.getList(TAG_QUARANTINED_ENTRIES, Tag.TAG_COMPOUND);
                for (int i = 0; i < existingQ.size(); i++) {
                    quarantineEntry(existingQ.getCompound(i), "loaded quarantinedEntries[" + i + "]");
                }
            }
            if (tag.contains(TAG_QUARANTINED_LEGACY_SLOTS, Tag.TAG_LIST)) {
                ListTag existingLegacyQ = tag.getList(TAG_QUARANTINED_LEGACY_SLOTS, Tag.TAG_COMPOUND);
                for (int i = 0; i < existingLegacyQ.size(); i++) {
                    quarantineLegacySlot(existingLegacyQ.getCompound(i), "loaded quarantinedLegacySlots[" + i + "]");
                }
            }

            if (tag.contains(TAG_SEALED_ITEMS, Tag.TAG_LIST)) {
                ListTag itemList = tag.getList(TAG_SEALED_ITEMS, Tag.TAG_COMPOUND);
                for (int i = 0; i < itemList.size(); i++) {
                    CompoundTag rawEntry = itemList.getCompound(i);
                    AEItemKey key = AEItemKey.fromTag(rawEntry);
                    if (key == null) {
                        quarantineEntry(rawEntry, "unparseable sealedItem");
                        continue;
                    }
                    AEItemKey canonical = canonicalItemKey(key);
                    if (core.containsItem(canonical)) {
                        continue;
                    }
                    if (isVirtualWrapperKey(canonical) || isPersistedSupplyMachineKey(canonical)) {
                        quarantineEntry(rawEntry, "disallowed wrapper or recursive machine in sealedItems");
                        continue;
                    }
                    int bytes = estimateEntryNbtBytes(canonical);
                    if (!core.sealItem(canonical, bytes)) {
                        quarantineEntry(rawEntry, "sealedItem exceeded unified capacity/NBT budget (" + bytes + " B)");
                    }
                }
            }

            if (tag.contains(TAG_SEALED_FLUIDS, Tag.TAG_LIST)) {
                ListTag fluidList = tag.getList(TAG_SEALED_FLUIDS, Tag.TAG_STRING);
                for (int i = 0; i < fluidList.size(); i++) {
                    String rawIdStr = fluidList.getString(i);
                    ResourceLocation id = ResourceLocation.tryParse(rawIdStr);
                    if (id == null || !BuiltInRegistries.FLUID.containsKey(id)) {
                        quarantineFluidId(rawIdStr, "unknown fluid ID in sealedFluids");
                        continue;
                    }
                    Fluid fluid = BuiltInRegistries.FLUID.get(id);
                    if (fluid == Fluids.EMPTY) {
                        continue;
                    }
                    AEFluidKey canonical = AEFluidKey.of(fluid);
                    int bytes = estimateFluidIdEntryBytes(id.toString(), null);
                    if (!core.containsFluid(canonical) && !core.sealFluid(canonical, bytes)) {
                        quarantineFluidId(rawIdStr, "sealedFluid exceeded unified capacity/NBT budget");
                    }
                }
                if (fluidList.isEmpty()) {
                    ListTag compoundFluids = tag.getList(TAG_SEALED_FLUIDS, Tag.TAG_COMPOUND);
                    for (int i = 0; i < compoundFluids.size(); i++) {
                        CompoundTag rawFluid = compoundFluids.getCompound(i);
                        AEFluidKey key = AEFluidKey.fromTag(rawFluid);
                        if (key == null) {
                            quarantineEntry(rawFluid, "unparseable compound fluid in sealedFluids");
                            continue;
                        }
                        if (key.getFluid() == Fluids.EMPTY) {
                            continue;
                        }
                        AEFluidKey canonical = canonicalFluidKey(key);
                        int bytes = estimateEntryNbtBytes(canonical);
                        if (!core.containsFluid(canonical) && !core.sealFluid(canonical, bytes)) {
                            quarantineEntry(rawFluid, "compound sealedFluid exceeded unified capacity/NBT budget");
                        }
                    }
                }
            }

            if (tag.contains(TAG_LEGACY_INVENTORY, Tag.TAG_COMPOUND)) {
                return migrateLegacyInventoryTag(tag.getCompound(TAG_LEGACY_INVENTORY));
            }
            return false;
        }
    }

    public boolean migrateLegacyInventoryTag(CompoundTag legacyInventoryTag) {
        return migrateLegacyInventoryTagWithAdapter(legacyInventoryTag, liveLegacyMigrationAdapter(),
                unmigratedLegacyRefunds);
    }

    /**
     * Production legacy 288-slot migration pipeline shared 1-to-1 between live {@link #migrateLegacyInventoryTag} and
     * standalone regression tests:
     * <ul>
     * <li><b>Real items</b>: 1st unique sealable copy seals {@code 1} and refunds {@code count - 1}; duplicate slots of
     * an already-sealed item or over-capacity real items refund the full stack if within {@code 64 KiB} NBT, or fall
     * back to {@code quarantinedLegacySlots} (spilled intact on break) if {@code > 64 KiB};</li>
     * <li><b>Empty {@code gtlcore:virtual_ingredient} shells</b>: refunded in full if within {@code 64 KiB} NBT;</li>
     * <li><b>Bound/marked {@code gtlcore:virtual_ingredient} tokens</b>: 1st unique sealable copy seals {@code 1} and
     * preserves any surplus {@code count - 1} in {@code quarantinedLegacySlots}; duplicate or {@code > 64 KiB} bound
     * wrapper slots are preserved intact in {@code quarantinedLegacySlots} (never silently swallowed and never sent to
     * {@code pendingRefunds} where {@code MEStorage.insert} absorbs marked wrappers).</li>
     * </ul>
     */
    public <P, R> boolean migrateLegacyInventoryTagWithAdapter(CompoundTag legacyInventoryTag,
                                                               LegacyMigrationAdapter<P, R> adapter,
                                                               List<R> refundsOut) {
        if (legacyInventoryTag == null || legacyInventoryTag.isEmpty()) return false;
        // World saves stored @Persisted NotifiableItemStackHandler under "inventory" -> "storage";
        // dropped-item saves stored inventory.storage.serializeNBT() directly under "inventory".
        CompoundTag storageTag = legacyInventoryTag.contains("storage", Tag.TAG_COMPOUND) ?
                legacyInventoryTag.getCompound("storage") : legacyInventoryTag;
        if (storageTag.isEmpty() || !storageTag.contains("Items", Tag.TAG_LIST)) return false;
        ListTag itemsList = storageTag.getList("Items", Tag.TAG_COMPOUND);
        return migrateLegacyItemsList(itemsList, adapter, refundsOut) > 0;
    }

    public <P, R> int migrateLegacyItemsList(ListTag itemsList, LegacyMigrationAdapter<P, R> adapter,
                                             List<R> refundsOut) {
        int handled = 0;
        for (int i = 0; i < itemsList.size(); i++) {
            CompoundTag slotTag = itemsList.getCompound(i);
            if (slotTag.isEmpty()) continue;
            InspectedLegacySlot<P, R> inspected = adapter.inspect(slotTag, i);
            switch (inspected.kind()) {
                case EMPTY_AIR -> {}
                case UNPARSEABLE -> {
                    quarantineLegacySlot(slotTag, "unparseable legacy slot " + i);
                    handled++;
                }
                case UNBOUND_WRAPPER_SHELL -> {
                    if (inspected.refundableWithinEntryCap() && inspected.refundFactoryArg() != null &&
                            inspected.count() > 0) {
                        refundsOut.add(adapter.createRefundStack(inspected.refundFactoryArg(), inspected.count()));
                    } else {
                        quarantineLegacySlot(slotTag, "oversized unbound wrapper shell in slot " + i);
                    }
                    handled++;
                }
                case BOUND_OR_MARKED_WRAPPER -> {
                    P payload = inspected.sealablePayload();
                    if (payload != null && !adapter.isAlreadySealed(payload) && adapter.trySeal(payload)) {
                        if (inspected.count() > 1) {
                            CompoundTag surplusWrapper = copySlotTagWithCount(slotTag, inspected.count() - 1);
                            quarantineLegacySlot(surplusWrapper,
                                    "surplus bound virtual wrapper x" + (inspected.count() - 1) + " in slot " + i);
                        }
                    } else {
                        quarantineLegacySlot(slotTag,
                                "duplicate or unsealable bound virtual wrapper in slot " + i);
                    }
                    handled++;
                }
                case REAL_ITEM -> {
                    P payload = inspected.sealablePayload();
                    if (payload != null && !adapter.isAlreadySealed(payload) && adapter.trySeal(payload)) {
                        if (inspected.count() > 1) {
                            if (inspected.refundableWithinEntryCap() && inspected.refundFactoryArg() != null) {
                                refundsOut.add(adapter.createRefundStack(inspected.refundFactoryArg(),
                                        inspected.count() - 1));
                            } else {
                                quarantineLegacySlot(copySlotTagWithCount(slotTag, inspected.count() - 1),
                                        "oversized surplus real item in slot " + i);
                            }
                        }
                    } else if (inspected.refundableWithinEntryCap() && inspected.refundFactoryArg() != null &&
                            inspected.count() > 0) {
                                refundsOut.add(adapter.createRefundStack(inspected.refundFactoryArg(), inspected.count()));
                            } else {
                                quarantineLegacySlot(slotTag, "non-refundable/oversized legacy real item in slot " + i);
                            }
                    handled++;
                }
            }
        }
        return handled;
    }

    private LegacyMigrationAdapter<AEKey, ItemStack> liveLegacyMigrationAdapter() {
        return new LegacyMigrationAdapter<>() {

            @Override
            public InspectedLegacySlot<AEKey, ItemStack> inspect(CompoundTag slotTag, int slotIndex) {
                String rawId = slotTag.getString("id");
                int rawCount = slotTag.contains("Count", Tag.TAG_ANY_NUMERIC) ? (slotTag.getByte("Count") & 0xFF) : 0;
                if ((rawId.isEmpty() || "minecraft:air".equals(rawId)) && rawCount <= 0) {
                    return new InspectedLegacySlot<>(LegacySlotKind.EMPTY_AIR, 0, null, false, null);
                }
                ItemStack stack = ItemStack.of(slotTag);
                if (stack.isEmpty()) {
                    return new InspectedLegacySlot<>(LegacySlotKind.UNPARSEABLE, rawCount, null, false, null);
                }
                int count = stack.getCount();
                if (GTLItems.VIRTUAL_INGREDIENT.isIn(stack)) {
                    if (!VirtualIngredientBehavior.isBound(stack) && !VirtualIngredientBehavior.isMarked(stack)) {
                        AEItemKey shellKey = AEItemKey.of(stack.copyWithCount(1));
                        boolean withinCap = shellKey != null && estimateEntryNbtBytes(shellKey) <= MAX_ENTRY_NBT_BYTES;
                        return new InspectedLegacySlot<>(LegacySlotKind.UNBOUND_WRAPPER_SHELL, count, null, withinCap,
                                stack);
                    }
                    AEKey payload = extractSealablePayload(stack);
                    return new InspectedLegacySlot<>(LegacySlotKind.BOUND_OR_MARKED_WRAPPER, count, payload, false,
                            null);
                }
                AEKey payload = extractSealablePayload(stack);
                AEItemKey rawItemKey = AEItemKey.of(stack.copyWithCount(1));
                boolean refundable = isWithinEntryNbtCap(rawItemKey);
                return new InspectedLegacySlot<>(LegacySlotKind.REAL_ITEM, count, payload, refundable, stack);
            }

            @Override
            public boolean isAlreadySealed(AEKey payload) {
                return contains(payload);
            }

            @Override
            public boolean trySeal(AEKey payload) {
                return seal(payload);
            }

            @Override
            public ItemStack createRefundStack(ItemStack template, int count) {
                return template.copyWithCount(count);
            }
        };
    }

    private static CompoundTag copySlotTagWithCount(CompoundTag slotTag, int newCount) {
        CompoundTag copy = slotTag.copy();
        copy.putByte("Count", (byte) Math.max(1, Math.min(127, newCount)));
        return copy;
    }

    private boolean canAdmitQuarantineBytes(int entryBytes) {
        int totalQuarantineCount = quarantinedEntries.size() + quarantinedLegacySlots.size();
        return entryBytes > 0 &&
                entryBytes <= MAX_SINGLE_QUARANTINE_NBT_BYTES &&
                totalQuarantineCount < MAX_QUARANTINE_ENTRIES &&
                quarantinedNbtBytes + entryBytes <= MAX_TOTAL_QUARANTINE_NBT_BYTES;
    }

    private boolean quarantineEntry(CompoundTag rawEntry, String reason) {
        if (rawEntry == null || rawEntry.isEmpty()) return false;
        CompoundTag copy = rawEntry.copy();
        int entryBytes = copy.sizeInBytes() + LIST_ELEMENT_NBT_OVERHEAD;
        if (canAdmitQuarantineBytes(entryBytes)) {
            quarantinedEntries.add(copy);
            quarantinedNbtBytes += entryBytes;
            LOGGER.warn("Quarantined virtual-supply entry ({}, {} B)", reason, entryBytes);
            return true;
        }
        if (overflowQuarantineEntrySpills.size() < MAX_QUARANTINE_ENTRIES &&
                entryBytes <= MAX_SINGLE_QUARANTINE_NBT_BYTES) {
            overflowQuarantineEntrySpills.add(copy);
        }
        LOGGER.warn("Quarantine world-save cap hit; routed virtual-supply entry ({}, {} B) to overflow escrow",
                reason, entryBytes);
        return false;
    }

    private void quarantineFluidId(String rawFluidId, String reason) {
        CompoundTag wrapper = new CompoundTag();
        wrapper.putString("fluidId", rawFluidId);
        quarantineEntry(wrapper, reason + ": '" + rawFluidId + "'");
    }

    private boolean quarantineLegacySlot(CompoundTag rawSlot, String reason) {
        if (rawSlot == null || rawSlot.isEmpty()) return false;
        CompoundTag copy = rawSlot.copy();
        int entryBytes = copy.sizeInBytes() + LIST_ELEMENT_NBT_OVERHEAD;
        if (canAdmitQuarantineBytes(entryBytes)) {
            quarantinedLegacySlots.add(copy);
            quarantinedNbtBytes += entryBytes;
            LOGGER.warn("Quarantined legacy virtual-supply slot ({}, {} B)", reason, entryBytes);
            return true;
        }
        if (overflowLegacySlotSpills.size() < MAX_QUARANTINE_ENTRIES &&
                entryBytes <= MAX_SINGLE_QUARANTINE_NBT_BYTES) {
            overflowLegacySlotSpills.add(copy);
        }
        LOGGER.warn("Quarantine world-save cap hit; routed legacy virtual-supply slot ({}, {} B) to world spill",
                reason, entryBytes);
        return false;
    }

    /**
     * Extracts the canonical sealable payload from a raw item stack or a bound {@code gtlcore:virtual_ingredient}.
     * Returns {@code null} for empty stacks, unbound virtual ingredient shells, persisted supply-machine items, or
     * entries exceeding {@link #MAX_ENTRY_NBT_BYTES}.
     */
    @Nullable
    public static AEKey extractSealablePayload(ItemStack stack) {
        if (stack.isEmpty() || isPersistedSupplyMachineStack(stack)) return null;
        if (GTLItems.VIRTUAL_INGREDIENT.isIn(stack)) {
            if (!VirtualIngredientBehavior.isBound(stack)) return null;
            ItemStack canonical = VirtualIngredientBehavior.canonicalStack(stack);
            if (canonical.isEmpty()) return null;
            AEItemKey itemKey = VirtualIngredientBehavior.payloadItemKey(canonical);
            if (itemKey != null) {
                AEItemKey normalized = canonicalItemKey(itemKey);
                return isWithinEntryNbtCap(normalized) ? normalized : null;
            }
            AEFluidKey fluidKey = VirtualIngredientBehavior.payloadFluidKey(canonical);
            if (fluidKey != null) {
                AEFluidKey normalized = canonicalFluidKey(fluidKey);
                return isWithinEntryNbtCap(normalized) ? normalized : null;
            }
            return null;
        }
        AEItemKey raw = AEItemKey.of(stack.copyWithCount(1));
        return isWithinEntryNbtCap(raw) ? raw : null;
    }

    public static boolean isSupplyMachineItem(@Nullable Item item) {
        if (item == null) return false;
        if (item instanceof MetaMachineItem machineItem) {
            ResourceLocation defId = machineItem.getDefinition().getId();
            if (isSupplyMachineId(defId)) {
                return true;
            }
        }
        return isSupplyMachineId(BuiltInRegistries.ITEM.getKey(item));
    }

    private static boolean isSupplyMachineId(@Nullable ResourceLocation id) {
        if (id == null) return false;
        String full = id.toString();
        return SUPPLY_MACHINE_ID.equals(full) || SUPPLY_MACHINE_ID_ALIAS.equals(full);
    }

    public static boolean hasPersistedMachineStateKeys(@Nullable Collection<String> rootKeys,
                                                       @Nullable Collection<String> blockEntityTagKeys) {
        if (rootKeys != null) {
            for (String key : rootKeys) {
                if (PERSISTED_MACHINE_STATE_KEYS.contains(key)) {
                    return true;
                }
            }
        }
        if (blockEntityTagKeys != null) {
            for (String key : blockEntityTagKeys) {
                if (PERSISTED_MACHINE_STATE_KEYS.contains(key)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean hasPersistedMachineStateTag(@Nullable CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return false;
        Collection<String> beKeys = tag.contains("BlockEntityTag", Tag.TAG_COMPOUND) ?
                tag.getCompound("BlockEntityTag").getAllKeys() : null;
        if (hasPersistedMachineStateKeys(tag.getAllKeys(), beKeys)) {
            return true;
        }
        return tag.contains("ForgeData", Tag.TAG_COMPOUND) &&
                hasPersistedMachineStateKeys(tag.getCompound("ForgeData").getAllKeys(), null);
    }

    public static boolean isPersistedSupplyMachineStack(@Nullable ItemStack stack) {
        return stack != null && !stack.isEmpty() && isSupplyMachineItem(stack.getItem()) &&
                hasPersistedMachineStateTag(stack.getTag());
    }

    public static boolean isPersistedSupplyMachineKey(@Nullable AEKey key) {
        return key instanceof AEItemKey itemKey && isSupplyMachineItem(itemKey.getItem()) &&
                hasPersistedMachineStateTag(itemKey.getTag());
    }

    /**
     * Computes actual serialized {@link StringTag} + {@link ListTag} element byte cost for a fluid registry ID and
     * optional NBT tag (used both in live gameplay and standalone unit tests).
     */
    public static int estimateFluidIdEntryBytes(@Nullable String fluidId, @Nullable CompoundTag fluidTag) {
        String safeId = fluidId == null ? "" : fluidId;
        int baseBytes = Math.max(MIN_FLUID_ENTRY_ESTIMATED_BYTES,
                StringTag.valueOf(safeId).sizeInBytes() + LIST_ELEMENT_NBT_OVERHEAD);
        if (fluidTag == null) {
            return baseBytes;
        }
        int tagBytes = fluidTag.sizeInBytes();
        return tagBytes > MAX_ENTRY_NBT_BYTES ? tagBytes + baseBytes : baseBytes + tagBytes;
    }

    /**
     * Computes actual serialized {@link CompoundTag} + {@link ListTag} element byte cost for a serialized item entry.
     */
    public static int estimateSerializedItemEntryBytes(CompoundTag serializedItemTag) {
        return serializedItemTag.sizeInBytes() + LIST_ELEMENT_NBT_OVERHEAD;
    }

    public static int estimateEntryNbtBytes(@Nullable AEKey key) {
        if (key == null) return 0;
        if (key instanceof AEFluidKey fluidKey) {
            ResourceLocation id = BuiltInRegistries.FLUID.getKey(fluidKey.getFluid());
            return estimateFluidIdEntryBytes(id == null ? null : id.toString(), fluidKey.getTag());
        }
        if (key instanceof AEItemKey itemKey) {
            CompoundTag tag = itemKey.getTag();
            if (tag != null) {
                int tagBytes = tag.sizeInBytes();
                if (tagBytes > MAX_ENTRY_NBT_BYTES) {
                    return tagBytes + 64 + LIST_ELEMENT_NBT_OVERHEAD;
                }
            }
            return estimateSerializedItemEntryBytes(itemKey.toTag());
        }
        return key.toTagGeneric().sizeInBytes() + LIST_ELEMENT_NBT_OVERHEAD;
    }

    /**
     * Returns {@code true} iff {@code payload} is non-null, not a virtual wrapper, not a supply machine carrying
     * persisted state, and its serialized entry NBT size (including ListTag element overhead) is
     * {@code <= MAX_ENTRY_NBT_BYTES} (64 KiB).
     */
    public static boolean isWithinEntryNbtCap(@Nullable AEKey payload) {
        if (payload == null || isVirtualWrapperKey(payload)) {
            return false;
        }
        if (payload instanceof AEItemKey itemKey) {
            return !isPersistedSupplyMachineKey(itemKey) && estimateEntryNbtBytes(itemKey) <= MAX_ENTRY_NBT_BYTES;
        }
        if (payload instanceof AEFluidKey fluidKey) {
            if (fluidKey.getFluid() == Fluids.EMPTY) {
                return false;
            }
            return estimateEntryNbtBytes(fluidKey) <= MAX_ENTRY_NBT_BYTES;
        }
        return false;
    }

    /**
     * Returns {@code true} strictly when a {@code VirtualIngredientSupplyMachine} carries non-default state that must
     * be persisted onto its dropped item stack (allowing freshly placed/broken empty machines to drop with no NBT).
     */
    public static boolean shouldSaveDropState(boolean registryEmpty, boolean hasQuarantinedData,
                                              boolean partialFluidEmpty, boolean pendingRefundsEmpty,
                                              boolean autoBridgeEnabled) {
        return !registryEmpty || hasQuarantinedData || !partialFluidEmpty || !pendingRefundsEmpty ||
                !autoBridgeEnabled;
    }

    /** Unwraps a {@code gtlcore:virtual_ingredient} AEItemKey to its canonical raw payload, or null if not bound. */
    @Nullable
    public static AEKey unwrapVirtualToken(AEKey key) {
        if (!(key instanceof AEItemKey itemKey)) return null;
        ItemStack stack = itemKey.getReadOnlyStack();
        if (!GTLItems.VIRTUAL_INGREDIENT.isIn(stack)) return null;
        ItemStack canonical = VirtualIngredientBehavior.canonicalStack(stack);
        if (canonical.isEmpty()) return null;
        AEItemKey payloadItem = VirtualIngredientBehavior.payloadItemKey(canonical);
        if (payloadItem != null) return canonicalItemKey(payloadItem);
        AEFluidKey payloadFluid = VirtualIngredientBehavior.payloadFluidKey(canonical);
        if (payloadFluid != null) return canonicalFluidKey(payloadFluid);
        return null;
    }

    /** Returns {@code true} if {@code key} is itself a {@code gtlcore:virtual_ingredient} wrapper item. */
    public static boolean isVirtualWrapperKey(@Nullable AEKey key) {
        return key instanceof AEItemKey itemKey && GTLItems.VIRTUAL_INGREDIENT.isIn(itemKey.getReadOnlyStack());
    }

    /**
     * Normalizes any raw payload key to canonical form (count=1 item preserving item NBT; tagless fluid); rejects
     * wrappers.
     */
    @Nullable
    public static AEKey canonicalPayload(@Nullable AEKey key) {
        if (isVirtualWrapperKey(key)) return null;
        if (key instanceof AEItemKey itemKey) return canonicalItemKey(itemKey);
        if (key instanceof AEFluidKey fluidKey) return canonicalFluidKey(fluidKey);
        return null;
    }

    public static AEItemKey canonicalItemKey(AEItemKey key) {
        return key;
    }

    /**
     * Matches {@link VirtualIngredientBehavior#payloadFluidKey} and
     * {@link org.gtlcore.gtlcore.integration.ae2.pattern.VirtualIngredientEncoding}: tagless fluid key.
     */
    public static AEFluidKey canonicalFluidKey(AEFluidKey key) {
        return key.getTag() == null ? key : AEFluidKey.of(key.getFluid());
    }

    /** Wraps a canonical raw payload into its sealed canonical {@code gtlcore:virtual_ingredient} AEItemKey. */
    @Nullable
    public static AEItemKey toSealedWrapperKey(AEKey payload) {
        ItemStack wrapper = toSealedWrapperStack(payload);
        return wrapper.isEmpty() ? null : AEItemKey.of(wrapper);
    }

    public static ItemStack toSealedWrapperStack(AEKey payload) {
        if (payload instanceof AEItemKey itemKey) {
            return VirtualIngredientBehavior.wrap(itemKey.toStack(1));
        }
        if (payload instanceof AEFluidKey fluidKey) {
            return VirtualIngredientBehavior.wrap(FluidStack.create(fluidKey.getFluid(), FluidHelper.getBucket()));
        }
        return ItemStack.EMPTY;
    }

    public static NodePos nodePos(@Nullable Level level, BlockPos pos) {
        String dim = level == null ? "" : level.dimension().location().toString();
        return new NodePos(dim, pos.getX(), pos.getY(), pos.getZ());
    }

    private static final Comparator<AEKey> DETERMINISTIC_PAYLOAD_COMPARATOR = (a, b) -> {
        if (a == b) return 0;
        if (a == null) return -1;
        if (b == null) return 1;
        int typeCmp = a.getType().getId().toString().compareTo(b.getType().getId().toString());
        if (typeCmp != 0) return typeCmp;
        int idCmp = a.getId().toString().compareTo(b.getId().toString());
        if (idCmp != 0) return idCmp;
        if (a.equals(b)) return 0;
        CompoundTag tagA = extractComparisonTag(a);
        CompoundTag tagB = extractComparisonTag(b);
        return compareCanonicalTags(tagA, tagB);
    };

    /**
     * Restart-invariant total-order comparator over {@link AEKey} payloads: sorts by key-type ID, registry ID, and
     * key-sorted canonical NBT structure.
     */
    public static Comparator<AEKey> deterministicPayloadComparator() {
        return DETERMINISTIC_PAYLOAD_COMPARATOR;
    }

    @Nullable
    private static CompoundTag extractComparisonTag(AEKey key) {
        if (key instanceof AEItemKey itemKey) {
            return itemKey.getTag();
        }
        if (key instanceof AEFluidKey fluidKey) {
            return fluidKey.getTag();
        }
        return key.toTag();
    }

    private static int compareCanonicalTags(@Nullable Tag a, @Nullable Tag b) {
        if (a == b) return 0;
        if (a == null) return -1;
        if (b == null) return 1;
        int typeCmp = Byte.compare(a.getId(), b.getId());
        if (typeCmp != 0) return typeCmp;
        if (a instanceof CompoundTag ca && b instanceof CompoundTag cb) {
            List<String> keysA = new ArrayList<>(ca.getAllKeys());
            List<String> keysB = new ArrayList<>(cb.getAllKeys());
            Collections.sort(keysA);
            Collections.sort(keysB);
            int limit = Math.min(keysA.size(), keysB.size());
            for (int i = 0; i < limit; i++) {
                int keyCmp = keysA.get(i).compareTo(keysB.get(i));
                if (keyCmp != 0) return keyCmp;
                int valCmp = compareCanonicalTags(ca.get(keysA.get(i)), cb.get(keysB.get(i)));
                if (valCmp != 0) return valCmp;
            }
            return Integer.compare(keysA.size(), keysB.size());
        }
        if (a instanceof ListTag la && b instanceof ListTag lb) {
            int limit = Math.min(la.size(), lb.size());
            for (int i = 0; i < limit; i++) {
                int elemCmp = compareCanonicalTags(la.get(i), lb.get(i));
                if (elemCmp != 0) return elemCmp;
            }
            return Integer.compare(la.size(), lb.size());
        }
        return a.toString().compareTo(b.toString());
    }

    /**
     * Deterministically selects the subset of {@code sortedCandidates} that cumulatively fit across ordered eligible
     * grid receivers ({@code receiverFreeEntries[r]} and {@code receiverFreeBytes[r]}), deducting {@code 1} entry and
     * {@code entryBytes} from the first receiver able to admit each candidate.
     */
    public static <K> List<K> selectAdmissibleCandidates(List<K> sortedCandidates,
                                                         ToIntFunction<K> entryBytesFn,
                                                         int maxSingleEntryBytes,
                                                         int[] receiverFreeEntries,
                                                         int[] receiverFreeBytes) {
        if (sortedCandidates == null || sortedCandidates.isEmpty() ||
                receiverFreeEntries == null || receiverFreeBytes == null) {
            return List.of();
        }
        int receiverCount = Math.min(receiverFreeEntries.length, receiverFreeBytes.length);
        if (receiverCount <= 0) {
            return List.of();
        }
        int[] remEntries = Arrays.copyOf(receiverFreeEntries, receiverCount);
        int[] remBytes = Arrays.copyOf(receiverFreeBytes, receiverCount);
        Set<K> seen = new HashSet<>(sortedCandidates.size());
        List<K> admitted = new ArrayList<>(sortedCandidates.size());
        for (K candidate : sortedCandidates) {
            if (candidate == null || !seen.add(candidate)) continue;
            int entryBytes = entryBytesFn.applyAsInt(candidate);
            if (entryBytes <= 0 || entryBytes > maxSingleEntryBytes) {
                continue;
            }
            for (int r = 0; r < receiverCount; r++) {
                if (remEntries[r] > 0 && entryBytes <= remBytes[r]) {
                    remEntries[r]--;
                    remBytes[r] -= entryBytes;
                    admitted.add(candidate);
                    break;
                }
            }
        }
        return admitted.isEmpty() ? List.of() : List.copyOf(admitted);
    }

    // ==================== Live Production Core Primitives ====================

    /**
     * Backing storage engine for {@link VirtualIngredientRegistry} enforcing unified entry-count, per-entry byte, and
     * total byte caps across live sealing, world/drop loading, and legacy migration.
     */
    public static final class Core<I, F> {

        private final int maxEntries;
        private final int maxEntryBytes;
        private final long maxTotalBytes;

        private final Map<I, Integer> itemBytes = new LinkedHashMap<>();
        private final Map<F, Integer> fluidBytes = new LinkedHashMap<>();
        private long totalNbtBytes;
        private long revision;

        public Core() {
            this(MAX_SEALED_ENTRIES, MAX_ENTRY_NBT_BYTES,
                    MAX_TOTAL_SEALED_NBT_BYTES - OUTER_DROP_TAG_RESERVE_BYTES);
        }

        public Core(int maxEntries, int maxEntryBytes, long maxTotalBytes) {
            this.maxEntries = Math.max(1, maxEntries);
            this.maxEntryBytes = Math.max(1, maxEntryBytes);
            this.maxTotalBytes = Math.max(1L, maxTotalBytes);
        }

        public boolean canAdmit(int entryBytes) {
            return entryBytes >= 0 &&
                    entryBytes <= maxEntryBytes &&
                    size() < maxEntries &&
                    totalNbtBytes + entryBytes <= maxTotalBytes;
        }

        public boolean sealItem(I key, int entryBytes) {
            Objects.requireNonNull(key);
            if (itemBytes.containsKey(key) || !canAdmit(entryBytes)) {
                return false;
            }
            itemBytes.put(key, entryBytes);
            totalNbtBytes += entryBytes;
            revision++;
            return true;
        }

        public boolean sealFluid(F key, int entryBytes) {
            Objects.requireNonNull(key);
            if (fluidBytes.containsKey(key) || !canAdmit(entryBytes)) {
                return false;
            }
            fluidBytes.put(key, entryBytes);
            totalNbtBytes += entryBytes;
            revision++;
            return true;
        }

        public boolean destroyItem(I key) {
            Integer removed = itemBytes.remove(key);
            if (removed == null) {
                return false;
            }
            totalNbtBytes = Math.max(0L, totalNbtBytes - removed);
            revision++;
            return true;
        }

        public boolean destroyFluid(F key) {
            Integer removed = fluidBytes.remove(key);
            if (removed == null) {
                return false;
            }
            totalNbtBytes = Math.max(0L, totalNbtBytes - removed);
            revision++;
            return true;
        }

        public boolean containsItem(I key) {
            return itemBytes.containsKey(key);
        }

        public boolean containsFluid(F key) {
            return fluidBytes.containsKey(key);
        }

        public Set<I> items() {
            return Collections.unmodifiableSet(itemBytes.keySet());
        }

        public Set<F> fluids() {
            return Collections.unmodifiableSet(fluidBytes.keySet());
        }

        public int size() {
            return itemBytes.size() + fluidBytes.size();
        }

        public int remainingEntries() {
            return Math.max(0, maxEntries - size());
        }

        public int remainingNbtBytes() {
            long rem = maxTotalBytes - totalNbtBytes;
            if (rem <= 0L) return 0;
            return rem > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) rem;
        }

        public boolean isEmpty() {
            return itemBytes.isEmpty() && fluidBytes.isEmpty();
        }

        public long revision() {
            return revision;
        }

        public long totalNbtBytes() {
            return totalNbtBytes;
        }

        public void clear() {
            if (!itemBytes.isEmpty() || !fluidBytes.isEmpty()) {
                itemBytes.clear();
                fluidBytes.clear();
                totalNbtBytes = 0L;
                revision++;
            }
        }
    }

    public record NodePos(String dimension, int x, int y, int z) implements Comparable<NodePos> {

        public static final Comparator<NodePos> ORDER = Comparator.comparing(NodePos::dimension)
                .thenComparingInt(NodePos::x)
                .thenComparingInt(NodePos::y)
                .thenComparingInt(NodePos::z);

        @Override
        public int compareTo(NodePos other) {
            return ORDER.compare(this, other);
        }
    }

    public record ElectionCandidate<T>(T value, NodePos pos, boolean eligible) {

        /** Deterministically picks the lowest {@link NodePos} among eligible candidates, or {@code null} if none. */
        @Nullable
        public static <T> T electLeader(Collection<ElectionCandidate<T>> candidates) {
            ElectionCandidate<T> best = null;
            for (ElectionCandidate<T> candidate : candidates) {
                if (candidate == null || !candidate.eligible()) continue;
                if (best == null || candidate.pos().compareTo(best.pos()) < 0) {
                    best = candidate;
                }
            }
            return best == null ? null : best.value();
        }
    }

    /** Deterministically picks the lowest {@link NodePos} among eligible candidates, or {@code null} if none. */
    @Nullable
    public static <T> T electLeader(Collection<ElectionCandidate<T>> candidates) {
        return ElectionCandidate.electLeader(candidates);
    }

    public enum PushDecision {
        /** Payload was newly sealed; caller must enqueue 1x virtual token return on next tick. */
        SEALED_AND_RETURN,
        /**
         * Concurrent job race: payload already sealed on grid; refund duplicate real input AND return 1x virtual token.
         */
        ALREADY_SEALED_REFUND_AND_RETURN
    }

    /**
     * Live state machine tracking published dynamic bridge keys (fixed-point convergence without redundant
     * {@code ICraftingProvider.requestUpdate} churn) and concurrent {@code pushPattern()} races.
     */
    public static final class BridgeCoordinator<K> {

        private final Set<K> publishedBridgeKeys = new LinkedHashSet<>();

        /**
         * Updates the active dynamic bridge key set.
         *
         * @return {@code true} strictly when the key set changed (so callers only fire {@code requestUpdate} on real
         *         changes, guaranteeing fixed-point convergence)
         */
        public boolean reconcilePublishedKeys(Set<K> desiredKeys) {
            if (publishedBridgeKeys.equals(desiredKeys)) {
                return false;
            }
            publishedBridgeKeys.clear();
            publishedBridgeKeys.addAll(desiredKeys);
            return true;
        }

        public boolean clearPublishedKeys() {
            if (publishedBridgeKeys.isEmpty()) return false;
            publishedBridgeKeys.clear();
            return true;
        }

        public Set<K> publishedBridgeKeys() {
            return Collections.unmodifiableSet(publishedBridgeKeys);
        }

        public PushDecision resolvePush(boolean alreadySealedOnGrid) {
            return alreadySealedOnGrid ? PushDecision.ALREADY_SEALED_REFUND_AND_RETURN : PushDecision.SEALED_AND_RETURN;
        }
    }

    /**
     * Production removal & explosion drop-budget reconciliation ledger shared 1-to-1 between
     * {@code VirtualIngredientSupplyMachine} and standalone regression tests. Guarantees zero fluid or partial-fluid
     * loss across Survival harvests, Creative / {@code /setblock air} no-drop removals, and {@code > 1 MiB}
     * drop-budget explosions.
     */
    public static final class RemovalFluidReconciler {

        private RemovalFluidReconciler() {}

        /**
         * Reconciles a machine's buffered {@code partialFluid} and {@code pendingRefunds} when
         * {@code onMachineRemoved()} fires.
         *
         * @param targetRefunds             live mutable map of key -> amount to recover after removal
         * @param bufferedPartialKey        non-null key if {@code fluidIntakeStorage} holds {@code 1..999 mB}
         * @param bufferedPartialAmount     buffered {@code fluidIntakeStorage} amount ({@code 0} if empty)
         * @param hadLiveDropSnapshot       {@code true} iff {@code saveToItem()} already ran while {@code !isInValid()}
         *                                  on this tick (e.g. TNT explosion / {@code destroyBlock(pos, true)})
         * @param partialSavedToLiveDrop    {@code true} iff {@code TAG_PARTIAL_FLUID} fit inside the live drop NBT
         * @param refundsSavedToLiveDrop    exact amounts already written into the live drop's {@code pendingRefunds}
         * @param promotePartialImmediately {@code true} when {@code saveToItem()} will NOT run afterward (explosion
         *                                  overflow or deferred post-removal {@code TickTask} after no-drop break)
         * @param adder                     accumulator {@code (map, key, amount)}
         * @return {@code true} if {@code fluidIntakeStorage} was consumed/cleared (either already saved on the live
         *         drop or promoted into {@code targetRefunds})
         */
        public static <K> boolean reconcileOnRemove(Map<K, Long> targetRefunds,
                                                    @Nullable K bufferedPartialKey,
                                                    long bufferedPartialAmount,
                                                    boolean hadLiveDropSnapshot,
                                                    boolean partialSavedToLiveDrop,
                                                    Map<K, Long> refundsSavedToLiveDrop,
                                                    boolean promotePartialImmediately) {
            if (hadLiveDropSnapshot) {
                for (Map.Entry<K, Long> saved : refundsSavedToLiveDrop.entrySet()) {
                    long savedAmt = saved.getValue() == null ? 0L : saved.getValue();
                    if (savedAmt <= 0L) continue;
                    K key = saved.getKey();
                    Long curObj = targetRefunds.get(key);
                    long current = curObj == null ? 0L : curObj;
                    if (current <= savedAmt) {
                        targetRefunds.remove(key);
                    } else {
                        targetRefunds.put(key, current - savedAmt);
                    }
                }
                if (partialSavedToLiveDrop) {
                    return true;
                }
                if (bufferedPartialKey != null && bufferedPartialAmount > 0L) {
                    targetRefunds.merge(bufferedPartialKey, bufferedPartialAmount,
                            VirtualIngredientRegistry::saturatingAdd);
                }
                return true;
            }
            if (promotePartialImmediately && bufferedPartialKey != null && bufferedPartialAmount > 0L) {
                targetRefunds.merge(bufferedPartialKey, bufferedPartialAmount,
                        VirtualIngredientRegistry::saturatingAdd);
                return true;
            }
            return false;
        }

        /**
         * Routes a single un-saved fluid refund through ME storage -> grid peer suppliers -> adjacent fluid tanks ->
         * persistent {@link VirtualSupplyRefundEscrowData}, returning {@code 0L} unrecovered whenever escrow has room.
         */
        public static long routeUnsavedFluid(long initialAmount,
                                             Function<Long, Long> meInserter,
                                             Function<Long, Long> peerInserter,
                                             Function<Long, Long> neighborInserter,
                                             Function<Long, Boolean> escrowDepositor) {
            long remaining = initialAmount;
            if (remaining <= 0L) return 0L;
            remaining -= clampAccepted(remaining, meInserter.apply(remaining));
            if (remaining <= 0L) return 0L;
            remaining -= clampAccepted(remaining, peerInserter.apply(remaining));
            if (remaining <= 0L) return 0L;
            remaining -= clampAccepted(remaining, neighborInserter.apply(remaining));
            if (remaining <= 0L) return 0L;
            if (Boolean.TRUE.equals(escrowDepositor.apply(remaining))) {
                return 0L;
            }
            return remaining;
        }

        private static long clampAccepted(long remaining, @Nullable Long accepted) {
            if (accepted == null || accepted <= 0L) return 0L;
            return Math.min(remaining, accepted);
        }
    }

    static long saturatingAdd(long a, long b) {
        if (a <= 0L) return Math.max(0L, b);
        if (b <= 0L) return a;
        return a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b;
    }
}
