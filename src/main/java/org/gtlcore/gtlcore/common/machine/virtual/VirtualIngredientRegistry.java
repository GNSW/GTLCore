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

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Bounded deduplicated sealed virtual-ingredient registry (items + fluids) with monotonic per-entry {@code syncId}s,
 * an {@code O(delta)} bounded ring change log for incremental GUI sync, unified save/load/migration admission caps,
 * and live production coordination primitives (grid leader election, fixed-point dynamic bridge reconciliation,
 * concurrent push race handling, and structural vs transient passive craft failure backoff).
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
    /** Ring-buffer capacity for {@link #changesSince(long)} incremental delta sync. */
    public static final int CHANGE_LOG_CAPACITY = 512;
    private static final int FLUID_ENTRY_ESTIMATED_BYTES = 64;

    public static final Set<String> PERSISTED_MACHINE_STATE_KEYS = Set.of(
            TAG_SEALED_ITEMS, TAG_SEALED_FLUIDS, TAG_LEGACY_INVENTORY,
            TAG_QUARANTINED_ENTRIES, TAG_QUARANTINED_LEGACY_SLOTS,
            "partialFluid", "pendingReturns", "pendingRefunds", "craftingLinks",
            "nodeHolder", "autoBridgeEnabled", "passiveAutoSeedEnabled");

    public record SealedEntrySync(long syncId, AEKey key) {}

    public record SealedChange(long revision, long syncId, AEKey key, boolean added) {}

    private final Core<AEItemKey, AEFluidKey> core = new Core<>(
            MAX_SEALED_ENTRIES, MAX_ENTRY_NBT_BYTES, MAX_TOTAL_SEALED_NBT_BYTES, CHANGE_LOG_CAPACITY);
    private final List<CompoundTag> quarantinedEntries = new ArrayList<>();
    private final List<CompoundTag> quarantinedLegacySlots = new ArrayList<>();
    private final List<ItemStack> unmigratedLegacyRefunds = new ArrayList<>();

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
            return fluidKey.getFluid() != Fluids.EMPTY && core.canAdmit(FLUID_ENTRY_ESTIMATED_BYTES);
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
            return core.sealFluid(canonical, FLUID_ENTRY_ESTIMATED_BYTES);
        }
        return false;
    }

    /**
     * Destroys the matching canonical sealed entry, falling back to packet-normalized {@link AEItemKey} matching for
     * capability-bearing or custom-share-tag items sent from client GUI packets.
     *
     * @return the actual canonical {@link AEKey} removed from this registry, or {@code null} if absent
     */
    @Nullable
    public AEKey destroyMatching(@Nullable AEKey payload) {
        if (payload instanceof AEItemKey itemKey) {
            AEItemKey canonical = canonicalItemKey(itemKey);
            AEItemKey target = core.containsItem(canonical) ? canonical :
                    resolvePacketNormalizedItem(core.items(), canonical);
            return target != null && core.destroyItem(target) ? target : null;
        }
        if (payload instanceof AEFluidKey fluidKey) {
            AEFluidKey canonical = canonicalFluidKey(fluidKey);
            return core.destroyFluid(canonical) ? canonical : null;
        }
        return null;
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

    public List<AEKey> allSealed() {
        List<AEKey> result = new ArrayList<>(core.size());
        result.addAll(core.items());
        result.addAll(core.fluids());
        return result;
    }

    public List<SealedEntrySync> allSealedWithSyncIds() {
        List<Core.SyncedEntry<AEItemKey>> items = core.itemsWithSyncIds();
        List<Core.SyncedEntry<AEFluidKey>> fluids = core.fluidsWithSyncIds();
        List<SealedEntrySync> result = new ArrayList<>(items.size() + fluids.size());
        for (Core.SyncedEntry<AEItemKey> e : items) {
            result.add(new SealedEntrySync(e.syncId(), e.key()));
        }
        for (Core.SyncedEntry<AEFluidKey> e : fluids) {
            result.add(new SealedEntrySync(e.syncId(), e.key()));
        }
        return result;
    }

    @Nullable
    public List<SealedChange> changesSince(long fromRevision) {
        List<Core.ChangeRecord<AEItemKey, AEFluidKey>> delta = core.changesSince(fromRevision);
        if (delta == null) {
            return null;
        }
        if (delta.isEmpty()) {
            return List.of();
        }
        List<SealedChange> out = new ArrayList<>(delta.size());
        for (Core.ChangeRecord<AEItemKey, AEFluidKey> c : delta) {
            AEKey key = c.itemKey() != null ? c.itemKey() : c.fluidKey();
            if (key != null) {
                out.add(new SealedChange(c.revision(), c.syncId(), key, c.added()));
            }
        }
        return out;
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

    public boolean isEmpty() {
        return core.isEmpty();
    }

    public long revision() {
        return core.revision();
    }

    public long totalSealedNbtBytes() {
        return core.totalNbtBytes();
    }

    public boolean hasQuarantinedData() {
        return !quarantinedEntries.isEmpty() || !quarantinedLegacySlots.isEmpty();
    }

    public List<ItemStack> drainUnmigratedLegacyRefunds() {
        if (unmigratedLegacyRefunds.isEmpty()) {
            return List.of();
        }
        List<ItemStack> copy = new ArrayList<>(unmigratedLegacyRefunds);
        unmigratedLegacyRefunds.clear();
        return copy;
    }

    public void clear() {
        core.clear();
        quarantinedEntries.clear();
        quarantinedLegacySlots.clear();
        unmigratedLegacyRefunds.clear();
    }

    /** Serializes sealed items, fluids, and any quarantined raw NBT entries into {@code tag}. */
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
     * Serializes sealed items/fluids plus as many quarantined entries as fit within {@code maxTotalBytes} so a dropped
     * machine item never exceeds the unified 1 MiB item NBT budget.
     */
    public void saveForDrop(CompoundTag tag, int maxTotalBytes) {
        writeSealedLists(tag);
        if (!hasQuarantinedData() && totalSealedNbtBytes() <= maxTotalBytes) {
            return;
        }
        int runningBytes = tag.sizeInBytes() + 64;
        if (!quarantinedEntries.isEmpty()) {
            ListTag qList = new ListTag();
            for (CompoundTag q : quarantinedEntries) {
                int entryBytes = q.sizeInBytes() + 16;
                if (runningBytes + entryBytes <= maxTotalBytes) {
                    qList.add(q.copy());
                    runningBytes += entryBytes;
                } else {
                    LOGGER.warn("Omitted oversized quarantined virtual-supply entry ({} B) from dropped item NBT",
                            entryBytes);
                }
            }
            if (!qList.isEmpty()) {
                tag.put(TAG_QUARANTINED_ENTRIES, qList);
            }
        }
        if (!quarantinedLegacySlots.isEmpty()) {
            ListTag qSlots = new ListTag();
            for (CompoundTag q : quarantinedLegacySlots) {
                int entryBytes = q.sizeInBytes() + 16;
                if (runningBytes + entryBytes <= maxTotalBytes) {
                    qSlots.add(q.copy());
                    runningBytes += entryBytes;
                } else {
                    LOGGER.warn("Omitted oversized quarantined legacy slot ({} B) from dropped item NBT", entryBytes);
                }
            }
            if (!qSlots.isEmpty()) {
                tag.put(TAG_QUARANTINED_LEGACY_SLOTS, qSlots);
            }
        }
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

    /**
     * Loads sealed items/fluids under the unified capacity & byte caps, preserves any rejected/corrupt entries in
     * quarantine lists, and migrates any legacy 288-slot {@code "inventory"} tag without silent data loss.
     *
     * @return {@code true} if any legacy slots were migrated or routed to refunds/quarantine
     */
    public boolean loadAndMigrate(CompoundTag tag) {
        clear();
        core.beginBulkLoad();
        try {
            if (tag.contains(TAG_QUARANTINED_ENTRIES, Tag.TAG_LIST)) {
                ListTag existingQ = tag.getList(TAG_QUARANTINED_ENTRIES, Tag.TAG_COMPOUND);
                for (int i = 0; i < existingQ.size(); i++) {
                    quarantinedEntries.add(existingQ.getCompound(i).copy());
                }
            }
            if (tag.contains(TAG_QUARANTINED_LEGACY_SLOTS, Tag.TAG_LIST)) {
                ListTag existingLegacyQ = tag.getList(TAG_QUARANTINED_LEGACY_SLOTS, Tag.TAG_COMPOUND);
                for (int i = 0; i < existingLegacyQ.size(); i++) {
                    quarantinedLegacySlots.add(existingLegacyQ.getCompound(i).copy());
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
                    if (!core.containsFluid(canonical) && !core.sealFluid(canonical, FLUID_ENTRY_ESTIMATED_BYTES)) {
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
                        if (!core.containsFluid(canonical) &&
                                !core.sealFluid(canonical, FLUID_ENTRY_ESTIMATED_BYTES)) {
                            quarantineEntry(rawFluid, "compound sealedFluid exceeded unified capacity/NBT budget");
                        }
                    }
                }
            }

            if (tag.contains(TAG_LEGACY_INVENTORY, Tag.TAG_COMPOUND)) {
                return migrateLegacyInventoryTag(tag.getCompound(TAG_LEGACY_INVENTORY));
            }
            return false;
        } finally {
            core.endBulkLoad();
        }
    }

    public boolean migrateLegacyInventoryTag(CompoundTag legacyInventoryTag) {
        boolean nestedBulk = core.isBulkLoading();
        if (!nestedBulk) {
            core.beginBulkLoad();
        }
        try {
            if (legacyInventoryTag.isEmpty()) return false;
            // World saves stored @Persisted NotifiableItemStackHandler under "inventory" -> "storage";
            // dropped-item saves stored inventory.storage.serializeNBT() directly under "inventory".
            CompoundTag storageTag = legacyInventoryTag.contains("storage", Tag.TAG_COMPOUND) ?
                    legacyInventoryTag.getCompound("storage") : legacyInventoryTag;
            if (storageTag.isEmpty() || !storageTag.contains("Items", Tag.TAG_LIST)) return false;

            ListTag itemsList = storageTag.getList("Items", Tag.TAG_COMPOUND);
            int handled = 0;
            for (int i = 0; i < itemsList.size(); i++) {
                CompoundTag slotTag = itemsList.getCompound(i);
                if (slotTag.isEmpty()) continue;
                String rawId = slotTag.getString("id");
                int rawCount = slotTag.contains("Count", Tag.TAG_ANY_NUMERIC) ? slotTag.getByte("Count") : 0;
                if ((rawId.isEmpty() || "minecraft:air".equals(rawId)) && rawCount <= 0) {
                    continue;
                }
                ItemStack stack = ItemStack.of(slotTag);
                if (stack.isEmpty()) {
                    quarantinedLegacySlots.add(slotTag.copy());
                    LOGGER.warn("Quarantined unparseable legacy virtual-supply slot {} (id='{}')", i, rawId);
                    handled++;
                    continue;
                }
                if (GTLItems.VIRTUAL_INGREDIENT.isIn(stack)) {
                    AEKey payload = extractSealablePayload(stack);
                    if (payload != null && (contains(payload) || seal(payload))) {
                        handled++;
                    } else {
                        quarantinedLegacySlots.add(slotTag.copy());
                        LOGGER.warn("Quarantined unmigrated virtual wrapper token in legacy slot {}", i);
                        handled++;
                    }
                    continue;
                }
                AEKey payload = extractSealablePayload(stack);
                if (payload != null && !contains(payload) && seal(payload)) {
                    handled++;
                    if (stack.getCount() > 1) {
                        unmigratedLegacyRefunds.add(stack.copyWithCount(stack.getCount() - 1));
                        LOGGER.warn("Queued {} surplus stack items from legacy virtual-supply slot {} into refunds",
                                stack.getCount() - 1, i);
                    }
                } else if (AEItemKey.of(stack) != null) {
                    unmigratedLegacyRefunds.add(stack.copy());
                    LOGGER.warn("Routed unmigrated real item '{}' x{} from legacy slot {} into pendingRefunds",
                            rawId, stack.getCount(), i);
                    handled++;
                } else {
                    quarantinedLegacySlots.add(slotTag.copy());
                    LOGGER.warn("Quarantined non-refundable legacy virtual-supply slot {} (id='{}')", i, rawId);
                    handled++;
                }
            }
            return handled > 0;
        } finally {
            if (!nestedBulk) {
                core.endBulkLoad();
            }
        }
    }

    private void quarantineEntry(CompoundTag rawEntry, String reason) {
        quarantinedEntries.add(rawEntry.copy());
        LOGGER.warn("Quarantined virtual-supply entry ({})", reason);
    }

    private void quarantineFluidId(String rawFluidId, String reason) {
        CompoundTag wrapper = new CompoundTag();
        wrapper.putString("fluidId", rawFluidId);
        quarantinedEntries.add(wrapper);
        LOGGER.warn("Quarantined virtual-supply fluid '{}' ({})", rawFluidId, reason);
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

    public static int estimateEntryNbtBytes(@Nullable AEKey key) {
        if (key == null) return 0;
        if (key instanceof AEFluidKey fluidKey) {
            CompoundTag fluidTag = fluidKey.getTag();
            if (fluidTag != null) {
                int tagBytes = fluidTag.sizeInBytes();
                if (tagBytes > MAX_ENTRY_NBT_BYTES) {
                    return tagBytes + FLUID_ENTRY_ESTIMATED_BYTES;
                }
                return FLUID_ENTRY_ESTIMATED_BYTES + tagBytes;
            }
            return FLUID_ENTRY_ESTIMATED_BYTES;
        }
        if (key instanceof AEItemKey itemKey) {
            CompoundTag tag = itemKey.getTag();
            if (tag != null) {
                int tagBytes = tag.sizeInBytes();
                if (tagBytes > MAX_ENTRY_NBT_BYTES) {
                    return tagBytes + 64;
                }
            }
            return itemKey.toTag().sizeInBytes();
        }
        return key.toTagGeneric().sizeInBytes();
    }

    /**
     * Returns {@code true} iff {@code payload} is non-null, not a virtual wrapper, not a supply machine carrying
     * persisted state, and its serialized entry NBT size is {@code <= MAX_ENTRY_NBT_BYTES} (64 KiB).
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
            CompoundTag fluidTag = fluidKey.getTag();
            return fluidTag == null || fluidTag.sizeInBytes() <= MAX_ENTRY_NBT_BYTES;
        }
        return false;
    }

    /**
     * Returns {@code true} strictly when a {@code VirtualIngredientSupplyMachine} carries non-default state that must
     * be persisted onto its dropped item stack (allowing freshly placed/broken empty machines to drop with no NBT).
     */
    public static boolean shouldSaveDropState(boolean registryEmpty, boolean hasQuarantinedData,
                                              boolean partialFluidEmpty, boolean pendingRefundsEmpty,
                                              boolean hasInFlightFluid, boolean autoBridgeEnabled,
                                              boolean passiveAutoSeedEnabled) {
        return !registryEmpty || hasQuarantinedData || !partialFluidEmpty || !pendingRefundsEmpty ||
                hasInFlightFluid || !autoBridgeEnabled || passiveAutoSeedEnabled;
    }

    /**
     * Reconstructs the exact {@link AEItemKey} produced by {@code AEItemKey.writeToPacket} followed by
     * {@code AEItemKey.fromPacket} ({@code Item.getShareTag} + {@code ItemStack.readShareTag}, stripping server-only
     * non-share tags or non-default {@code internedCaps}).
     */
    public static AEItemKey packetNormalizedItemKey(AEItemKey itemKey) {
        Item item = itemKey.getItem();
        CompoundTag shareTag = null;
        if (item.canBeDepleted() || item.shouldOverrideMultiplayerNbt()) {
            shareTag = item.getShareTag(itemKey.toStack());
        }
        ItemStack reconstructed = new ItemStack(item);
        reconstructed.readShareTag(shareTag);
        AEItemKey normalized = AEItemKey.of(reconstructed);
        return normalized == null ? itemKey : normalized;
    }

    @Nullable
    private static AEItemKey resolvePacketNormalizedItem(Collection<AEItemKey> candidates, AEItemKey query) {
        if (candidates.isEmpty()) return null;
        Item targetItem = query.getItem();
        AEItemKey normalizedQuery = null;
        for (AEItemKey candidate : candidates) {
            if (candidate == null || candidate.getItem() != targetItem) continue;
            if (candidate.equals(query)) return candidate;
            if (normalizedQuery == null) {
                normalizedQuery = packetNormalizedItemKey(query);
            }
            if (packetNormalizedItemKey(candidate).equals(normalizedQuery)) {
                return candidate;
            }
        }
        return null;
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

    // ==================== Live Production Core Primitives ====================

    /**
     * Backing storage engine for {@link VirtualIngredientRegistry} enforcing unified entry-count, per-entry byte, and
     * total byte caps across live sealing, world/drop loading, and legacy migration, while assigning monotonic
     * {@code syncId >= 1L} values and maintaining a bounded {@code O(delta)} change ring buffer.
     */
    public static final class Core<I, F> {

        public record SyncedEntry<T>(long syncId, T key) {}

        public record ChangeRecord<I, F>(long revision, long syncId, @Nullable I itemKey, @Nullable F fluidKey,
                                         boolean added) {}

        private record StoredMeta(long syncId, int nbtBytes) {}

        private final int maxEntries;
        private final int maxEntryBytes;
        private final long maxTotalBytes;
        private final ChangeRecord<I, F>[] changeRing;

        private final Map<I, StoredMeta> itemMeta = new LinkedHashMap<>();
        private final Map<F, StoredMeta> fluidMeta = new LinkedHashMap<>();
        private long totalNbtBytes;
        private long revision;
        private long nextSyncId = 1L;
        private long historyStartRevision;
        private int ringCount;
        private boolean bulkLoading;

        public Core() {
            this(MAX_SEALED_ENTRIES, MAX_ENTRY_NBT_BYTES, MAX_TOTAL_SEALED_NBT_BYTES, CHANGE_LOG_CAPACITY);
        }

        @SuppressWarnings("unchecked")
        public Core(int maxEntries, int maxEntryBytes, long maxTotalBytes, int changeLogCapacity) {
            this.maxEntries = Math.max(1, maxEntries);
            this.maxEntryBytes = Math.max(1, maxEntryBytes);
            this.maxTotalBytes = Math.max(1L, maxTotalBytes);
            this.changeRing = (ChangeRecord<I, F>[]) new ChangeRecord<?, ?>[Math.max(1, changeLogCapacity)];
        }

        public boolean canAdmit(int entryBytes) {
            return entryBytes >= 0 &&
                    entryBytes <= maxEntryBytes &&
                    size() < maxEntries &&
                    totalNbtBytes + entryBytes <= maxTotalBytes;
        }

        public boolean sealItem(I key, int entryBytes) {
            Objects.requireNonNull(key);
            if (itemMeta.containsKey(key) || !canAdmit(entryBytes)) {
                return false;
            }
            long syncId = nextSyncId++;
            itemMeta.put(key, new StoredMeta(syncId, entryBytes));
            totalNbtBytes += entryBytes;
            revision++;
            recordChange(new ChangeRecord<>(revision, syncId, key, null, true));
            return true;
        }

        public boolean sealFluid(F key, int entryBytes) {
            Objects.requireNonNull(key);
            if (fluidMeta.containsKey(key) || !canAdmit(entryBytes)) {
                return false;
            }
            long syncId = nextSyncId++;
            fluidMeta.put(key, new StoredMeta(syncId, entryBytes));
            totalNbtBytes += entryBytes;
            revision++;
            recordChange(new ChangeRecord<>(revision, syncId, null, key, true));
            return true;
        }

        public boolean destroyItem(I key) {
            StoredMeta removed = itemMeta.remove(key);
            if (removed == null) {
                return false;
            }
            totalNbtBytes = Math.max(0L, totalNbtBytes - removed.nbtBytes());
            revision++;
            recordChange(new ChangeRecord<>(revision, removed.syncId(), key, null, false));
            return true;
        }

        public boolean destroyFluid(F key) {
            StoredMeta removed = fluidMeta.remove(key);
            if (removed == null) {
                return false;
            }
            totalNbtBytes = Math.max(0L, totalNbtBytes - removed.nbtBytes());
            revision++;
            recordChange(new ChangeRecord<>(revision, removed.syncId(), null, key, false));
            return true;
        }

        private void recordChange(ChangeRecord<I, F> record) {
            if (bulkLoading) {
                historyStartRevision = revision;
                ringCount = 0;
                return;
            }
            int cap = changeRing.length;
            int slot = (int) ((record.revision() - 1L) % cap);
            changeRing[slot] = record;
            if (ringCount < cap) {
                ringCount++;
            } else {
                historyStartRevision = revision - cap;
            }
        }

        public void beginBulkLoad() {
            bulkLoading = true;
            resetChangeRing();
        }

        public void endBulkLoad() {
            bulkLoading = false;
            resetChangeRing();
        }

        public boolean isBulkLoading() {
            return bulkLoading;
        }

        private void resetChangeRing() {
            historyStartRevision = revision;
            ringCount = 0;
        }

        @Nullable
        public List<ChangeRecord<I, F>> changesSince(long fromRevision) {
            if (fromRevision == revision) {
                return List.of();
            }
            if (fromRevision < 0L || fromRevision > revision || fromRevision < historyStartRevision) {
                return null;
            }
            long deltaLong = revision - fromRevision;
            if (deltaLong > ringCount || deltaLong > changeRing.length) {
                return null;
            }
            int delta = (int) deltaLong;
            int cap = changeRing.length;
            List<ChangeRecord<I, F>> out = new ArrayList<>(delta);
            for (long r = fromRevision + 1L; r <= revision; r++) {
                ChangeRecord<I, F> rec = changeRing[(int) ((r - 1L) % cap)];
                if (rec == null || rec.revision() != r) {
                    return null;
                }
                out.add(rec);
            }
            return out;
        }

        public List<SyncedEntry<I>> itemsWithSyncIds() {
            List<SyncedEntry<I>> list = new ArrayList<>(itemMeta.size());
            for (Map.Entry<I, StoredMeta> e : itemMeta.entrySet()) {
                list.add(new SyncedEntry<>(e.getValue().syncId(), e.getKey()));
            }
            return list;
        }

        public List<SyncedEntry<F>> fluidsWithSyncIds() {
            List<SyncedEntry<F>> list = new ArrayList<>(fluidMeta.size());
            for (Map.Entry<F, StoredMeta> e : fluidMeta.entrySet()) {
                list.add(new SyncedEntry<>(e.getValue().syncId(), e.getKey()));
            }
            return list;
        }

        public boolean containsItem(I key) {
            return itemMeta.containsKey(key);
        }

        public boolean containsFluid(F key) {
            return fluidMeta.containsKey(key);
        }

        public Set<I> items() {
            return Collections.unmodifiableSet(itemMeta.keySet());
        }

        public Set<F> fluids() {
            return Collections.unmodifiableSet(fluidMeta.keySet());
        }

        public int size() {
            return itemMeta.size() + fluidMeta.size();
        }

        public boolean isEmpty() {
            return itemMeta.isEmpty() && fluidMeta.isEmpty();
        }

        public long revision() {
            return revision;
        }

        public long totalNbtBytes() {
            return totalNbtBytes;
        }

        public void clear() {
            if (!itemMeta.isEmpty() || !fluidMeta.isEmpty()) {
                itemMeta.clear();
                fluidMeta.clear();
                totalNbtBytes = 0L;
                revision++;
            }
            resetChangeRing();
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
     * Live state machine tracking published dynamic bridge keys (fixed-point loop prevention), obtainable subset for
     * {@code MERecipePatternBufferPartMachine}, concurrent {@code pushPattern()} races, and per-key retry backoff
     * distinguishing transient execution/CPU failures from structural missing-ingredient plan failures.
     */
    public static final class BridgeCoordinator<K> {

        private record StructuralFailureState(WeakReference<Object> inventoryTokenRef, long planningGeneration) {}

        private final Set<K> publishedBridgeKeys = new LinkedHashSet<>();
        private final Set<K> obtainableBridgeKeys = new LinkedHashSet<>();
        private final Map<K, Long> craftCooldownUntilTick = new HashMap<>();
        private final Map<K, StructuralFailureState> structuralFailureStates = new HashMap<>();

        /**
         * Updates the active dynamic bridge key set.
         *
         * @return {@code true} strictly when the key set changed (so callers only fire {@code requestUpdate} on real
         *         changes, guaranteeing fixed-point convergence with {@code MERecipePatternBufferPartMachine})
         */
        public boolean reconcilePublishedKeys(Set<K> desiredKeys) {
            if (publishedBridgeKeys.equals(desiredKeys)) {
                return false;
            }
            publishedBridgeKeys.clear();
            publishedBridgeKeys.addAll(desiredKeys);
            obtainableBridgeKeys.retainAll(publishedBridgeKeys);
            return true;
        }

        /**
         * Updates the subset of currently published bridge keys whose latest {@code MissingStatus} is obtainable
         * ({@code IN_ME_STOCK} or {@code CRAFTABLE}, excluding {@code UNAVAILABLE} {@code BOTH}-sourced keys).
         */
        public boolean reconcileObtainableKeys(Set<K> desiredObtainable) {
            Set<K> filtered = new LinkedHashSet<>();
            for (K key : desiredObtainable) {
                if (publishedBridgeKeys.contains(key)) {
                    filtered.add(key);
                }
            }
            if (obtainableBridgeKeys.equals(filtered)) {
                return false;
            }
            obtainableBridgeKeys.clear();
            obtainableBridgeKeys.addAll(filtered);
            return true;
        }

        public boolean clearPublishedKeys() {
            if (publishedBridgeKeys.isEmpty() && obtainableBridgeKeys.isEmpty()) return false;
            boolean hadPublished = !publishedBridgeKeys.isEmpty();
            publishedBridgeKeys.clear();
            obtainableBridgeKeys.clear();
            return hadPublished;
        }

        public Set<K> publishedBridgeKeys() {
            return Collections.unmodifiableSet(publishedBridgeKeys);
        }

        public Set<K> obtainableBridgeKeys() {
            return Collections.unmodifiableSet(obtainableBridgeKeys);
        }

        public PushDecision resolvePush(boolean alreadySealedOnGrid) {
            return alreadySealedOnGrid ? PushDecision.ALREADY_SEALED_REFUND_AND_RETURN : PushDecision.SEALED_AND_RETURN;
        }

        public boolean isOnCooldown(K key, long currentTick) {
            Long until = craftCooldownUntilTick.get(key);
            if (until == null) return false;
            if (currentTick >= until) {
                craftCooldownUntilTick.remove(key);
                return false;
            }
            return true;
        }

        /**
         * Returns {@code true} if passive 1x auto-craft should suppress {@code key}:
         * <ul>
         * <li>Transient failures (CPU busy, player cancel, runtime exception) only set the timed cooldown and retry as
         * soon as {@link #isOnCooldown} expires;</li>
         * <li>Structural plan failures (missing ingredients / simulation-only plan) stay suppressed while
         * {@link #isOnCooldown} OR while {@code (currentInventoryToken == failedToken && currentPlanningGeneration ==
         * failedGen)}, clearing immediately as soon as either grid state changes.</li>
         * </ul>
         */
        public boolean isPassiveCraftSuppressed(K key, long currentTick,
                                                @Nullable Object currentInventoryToken,
                                                long currentPlanningGeneration) {
            StructuralFailureState state = structuralFailureStates.get(key);
            boolean structurallyUnchanged = false;
            if (state != null) {
                Object failedInventory = state.inventoryTokenRef().get();
                if (currentInventoryToken != null && failedInventory == currentInventoryToken &&
                        state.planningGeneration() == currentPlanningGeneration) {
                    structurallyUnchanged = true;
                } else {
                    structuralFailureStates.remove(key);
                }
            }
            if (isOnCooldown(key, currentTick)) {
                return true;
            }
            return structurallyUnchanged;
        }

        /** Records a transient submission/execution failure (timed cooldown only; never locks on inventory state). */
        public void recordFailureCooldown(K key, long currentTick, long cooldownTicks) {
            craftCooldownUntilTick.put(key, currentTick + Math.max(1L, cooldownTicks));
            structuralFailureStates.remove(key);
        }

        /** Records a structural planning failure (missing ingredients) gated on {@code (inventoryToken, planGen)}. */
        public void recordStructuralPlanFailure(K key, long currentTick, long cooldownTicks,
                                                @Nullable Object inventoryToken, long planningGeneration) {
            craftCooldownUntilTick.put(key, currentTick + Math.max(1L, cooldownTicks));
            if (inventoryToken != null) {
                structuralFailureStates.put(key,
                        new StructuralFailureState(new WeakReference<>(inventoryToken), planningGeneration));
            } else {
                structuralFailureStates.remove(key);
            }
        }

        public void clearCooldown(K key) {
            craftCooldownUntilTick.remove(key);
            structuralFailureStates.remove(key);
        }

        public void pruneExpiredCooldowns(long currentTick) {
            craftCooldownUntilTick.values().removeIf(until -> currentTick >= until);
            structuralFailureStates.values().removeIf(state -> state.inventoryTokenRef().get() == null);
        }

        public void pruneExpiredCooldowns(long currentTick, @Nullable Object currentInventoryToken,
                                          long currentPlanningGeneration) {
            craftCooldownUntilTick.values().removeIf(until -> currentTick >= until);
            structuralFailureStates.entrySet().removeIf(entry -> {
                Object failedInv = entry.getValue().inventoryTokenRef().get();
                return failedInv == null || currentInventoryToken == null || failedInv != currentInventoryToken ||
                        entry.getValue().planningGeneration() != currentPlanningGeneration;
            });
        }

        public void clearAllCooldowns() {
            craftCooldownUntilTick.clear();
            structuralFailureStates.clear();
        }
    }

    /**
     * Decision model for {@code ICraftingRequester.insertCraftedItems}: guarantees deliveries are ALWAYS accepted up to
     * {@code remainingAmount} (so GRAPH never loops forever in {@code SETTLING}), refunding surplus or early-sealed
     * deliveries asynchronously on the next tick.
     */
    public record CraftDeliveryPlan(long accepted, long nextRemaining, long nextReceivedFluid,
                                    boolean attemptSeal, long refundPriorFluid, long refundDelivered) {

        public static CraftDeliveryPlan plan(boolean isFluid, long remainingAmount, long receivedFluid,
                                             long offeredAmount, long fluidSealThreshold,
                                             boolean alreadySealedOnGrid) {
            if (remainingAmount <= 0L || offeredAmount <= 0L) {
                return new CraftDeliveryPlan(0L, remainingAmount, receivedFluid, false, 0L, 0L);
            }
            long take = Math.min(offeredAmount, remainingAmount);
            long nextRemaining = remainingAmount - take;
            if (alreadySealedOnGrid) {
                return new CraftDeliveryPlan(take, nextRemaining, 0L, false, receivedFluid, take);
            }
            if (!isFluid) {
                return new CraftDeliveryPlan(take, nextRemaining, 0L, true, 0L, 0L);
            }
            long nextReceived = receivedFluid + take;
            if (nextReceived >= fluidSealThreshold) {
                long surplus = nextReceived - fluidSealThreshold;
                return new CraftDeliveryPlan(take, nextRemaining, 0L, true, 0L, surplus);
            }
            return new CraftDeliveryPlan(take, nextRemaining, nextReceived, false, 0L, 0L);
        }
    }
}
