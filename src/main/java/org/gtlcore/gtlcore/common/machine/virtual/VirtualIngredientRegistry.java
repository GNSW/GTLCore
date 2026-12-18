package org.gtlcore.gtlcore.common.machine.virtual;

import org.gtlcore.gtlcore.common.data.GTLItems;
import org.gtlcore.gtlcore.common.item.VirtualIngredientBehavior;

import com.gregtechceu.gtceu.api.item.MetaMachineItem;

import com.lowdragmc.lowdraglib.misc.ItemStackTransfer;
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
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Unlimited deduplicated sealed virtual-ingredient registry (items + fluids), together with pure-Java coordination
 * primitives (grid leader election, fixed-point pattern-set updates, concurrent push race handling, and craft retry
 * backoff) that can be regression-tested without bootstrapping Minecraft.
 */
public final class VirtualIngredientRegistry {

    public static final String TAG_SEALED_ITEMS = "sealedItems";
    public static final String TAG_SEALED_FLUIDS = "sealedFluids";
    public static final String TAG_LEGACY_INVENTORY = "inventory";
    public static final int LEGACY_SLOT_COUNT = 288;

    public static final String SUPPLY_MACHINE_ID = "gtceu:virtual_ingredient_supply_machine";
    private static final String SUPPLY_MACHINE_ID_ALIAS = "gtlcore:virtual_ingredient_supply_machine";
    /** Per-entry serialized NBT cap (64 KiB) preventing oversized NBT items from poisoning packets or drops. */
    public static final int MAX_ENTRY_NBT_BYTES = 65_536;
    /** Hard upper bound on unique sealed entries per machine so drops/saves stay bounded. */
    public static final int MAX_SEALED_ENTRIES = 16_384;
    /** Total serialized sealed-entry NBT budget (1 MiB), well below Minecraft's 2 MiB NbtAccounter drop cap. */
    public static final int MAX_TOTAL_SEALED_NBT_BYTES = 1_048_576;
    private static final int FLUID_ENTRY_ESTIMATED_BYTES = 64;

    public static final Set<String> PERSISTED_MACHINE_STATE_KEYS = Set.of(
            TAG_SEALED_ITEMS, TAG_SEALED_FLUIDS, TAG_LEGACY_INVENTORY,
            "partialFluid", "pendingReturns", "pendingRefunds", "craftingLinks",
            "nodeHolder", "autoBridgeEnabled", "passiveAutoSeedEnabled");

    private final Core<AEItemKey, AEFluidKey> core = new Core<>();
    private final Map<AEItemKey, Integer> itemEntryBytes = new HashMap<>();
    private long totalSealedNbtBytes = 0L;

    public boolean canSeal(@Nullable AEKey payload) {
        if (payload == null || isVirtualWrapperKey(payload)) {
            return false;
        }
        AEKey canonical = canonicalPayload(payload);
        if (canonical == null || contains(canonical)) {
            return false;
        }
        if (core.size() >= MAX_SEALED_ENTRIES) {
            return false;
        }
        if (canonical instanceof AEItemKey itemKey) {
            if (isPersistedSupplyMachineKey(itemKey)) {
                return false;
            }
            int bytes = estimateEntryNbtBytes(itemKey);
            return bytes <= MAX_ENTRY_NBT_BYTES && totalSealedNbtBytes + bytes <= MAX_TOTAL_SEALED_NBT_BYTES;
        }
        if (canonical instanceof AEFluidKey fluidKey) {
            return fluidKey.getFluid() != Fluids.EMPTY &&
                    totalSealedNbtBytes + FLUID_ENTRY_ESTIMATED_BYTES <= MAX_TOTAL_SEALED_NBT_BYTES;
        }
        return false;
    }

    public boolean seal(AEKey payload) {
        if (payload == null || isVirtualWrapperKey(payload) || core.size() >= MAX_SEALED_ENTRIES) {
            return false;
        }
        if (payload instanceof AEItemKey itemKey) {
            AEItemKey canonical = canonicalItemKey(itemKey);
            if (core.containsItem(canonical) || isPersistedSupplyMachineKey(canonical)) {
                return false;
            }
            int bytes = estimateEntryNbtBytes(canonical);
            if (bytes > MAX_ENTRY_NBT_BYTES || totalSealedNbtBytes + bytes > MAX_TOTAL_SEALED_NBT_BYTES) {
                return false;
            }
            if (core.sealItem(canonical)) {
                itemEntryBytes.put(canonical, bytes);
                totalSealedNbtBytes += bytes;
                return true;
            }
            return false;
        }
        if (payload instanceof AEFluidKey fluidKey) {
            if (fluidKey.getFluid() == Fluids.EMPTY ||
                    totalSealedNbtBytes + FLUID_ENTRY_ESTIMATED_BYTES > MAX_TOTAL_SEALED_NBT_BYTES) {
                return false;
            }
            AEFluidKey canonical = canonicalFluidKey(fluidKey);
            if (core.sealFluid(canonical)) {
                totalSealedNbtBytes += FLUID_ENTRY_ESTIMATED_BYTES;
                return true;
            }
            return false;
        }
        return false;
    }

    public boolean destroy(AEKey payload) {
        return destroyMatching(payload) != null;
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
            if (target != null && core.destroyItem(target)) {
                Integer removedBytes = itemEntryBytes.remove(target);
                if (removedBytes != null) {
                    totalSealedNbtBytes = Math.max(0L, totalSealedNbtBytes - removedBytes);
                }
                return target;
            }
            return null;
        }
        if (payload instanceof AEFluidKey fluidKey) {
            AEFluidKey canonical = canonicalFluidKey(fluidKey);
            if (core.destroyFluid(canonical)) {
                totalSealedNbtBytes = Math.max(0L, totalSealedNbtBytes - FLUID_ENTRY_ESTIMATED_BYTES);
                return canonical;
            }
            return null;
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

    @Nullable
    public AEKey findSealedOrPacketMatch(@Nullable AEKey payload) {
        AEKey canonical = canonicalPayload(payload);
        if (canonical == null) return null;
        if (contains(canonical)) return canonical;
        if (canonical instanceof AEItemKey queryItem) {
            return resolvePacketNormalizedItem(core.items(), queryItem);
        }
        return null;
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
        return totalSealedNbtBytes;
    }

    public void clear() {
        core.clear();
        itemEntryBytes.clear();
        totalSealedNbtBytes = 0L;
    }

    /** Serializes sealed items and fluids into {@code tag}. Never writes legacy {@code "inventory"}. */
    public void save(CompoundTag tag) {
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
     * Loads sealed items/fluids and seamlessly migrates any legacy 288-slot {@code "inventory"} compound tag.
     *
     * @return {@code true} if any legacy slots were migrated
     */
    public boolean loadAndMigrate(CompoundTag tag) {
        clear();
        if (tag.contains(TAG_SEALED_ITEMS, Tag.TAG_LIST)) {
            ListTag itemList = tag.getList(TAG_SEALED_ITEMS, Tag.TAG_COMPOUND);
            for (int i = 0; i < itemList.size(); i++) {
                CompoundTag rawEntry = itemList.getCompound(i);
                AEItemKey key = AEItemKey.fromTag(rawEntry);
                if (key != null && !isVirtualWrapperKey(key) && !isPersistedSupplyMachineKey(key)) {
                    AEItemKey canonical = canonicalItemKey(key);
                    int bytes = Math.max(1, rawEntry.sizeInBytes());
                    if (core.sealItem(canonical)) {
                        itemEntryBytes.put(canonical, bytes);
                        totalSealedNbtBytes += bytes;
                    }
                }
            }
        }
        if (tag.contains(TAG_SEALED_FLUIDS, Tag.TAG_LIST)) {
            ListTag fluidList = tag.getList(TAG_SEALED_FLUIDS, Tag.TAG_STRING);
            for (int i = 0; i < fluidList.size(); i++) {
                ResourceLocation id = ResourceLocation.tryParse(fluidList.getString(i));
                if (id != null && BuiltInRegistries.FLUID.containsKey(id)) {
                    Fluid fluid = BuiltInRegistries.FLUID.get(id);
                    if (fluid != Fluids.EMPTY && core.sealFluid(AEFluidKey.of(fluid))) {
                        totalSealedNbtBytes += FLUID_ENTRY_ESTIMATED_BYTES;
                    }
                }
            }
            // Fallback for compound-serialized fluid entries if ever present.
            if (fluidList.isEmpty()) {
                ListTag compoundFluids = tag.getList(TAG_SEALED_FLUIDS, Tag.TAG_COMPOUND);
                for (int i = 0; i < compoundFluids.size(); i++) {
                    AEFluidKey key = AEFluidKey.fromTag(compoundFluids.getCompound(i));
                    if (key != null && key.getFluid() != Fluids.EMPTY && core.sealFluid(canonicalFluidKey(key))) {
                        totalSealedNbtBytes += FLUID_ENTRY_ESTIMATED_BYTES;
                    }
                }
            }
        }

        if (tag.contains(TAG_LEGACY_INVENTORY, Tag.TAG_COMPOUND)) {
            return migrateLegacyInventoryTag(tag.getCompound(TAG_LEGACY_INVENTORY));
        }
        return false;
    }

    public boolean migrateLegacyInventoryTag(CompoundTag legacyInventoryTag) {
        if (legacyInventoryTag.isEmpty()) return false;
        // World saves stored @Persisted NotifiableItemStackHandler under "inventory" -> "storage";
        // dropped-item saves stored inventory.storage.serializeNBT() directly under "inventory".
        CompoundTag storageTag = legacyInventoryTag.contains("storage", Tag.TAG_COMPOUND) ?
                legacyInventoryTag.getCompound("storage") : legacyInventoryTag;
        if (storageTag.isEmpty()) return false;
        ItemStackTransfer legacy = new ItemStackTransfer(LEGACY_SLOT_COUNT);
        legacy.deserializeNBT(storageTag);
        int migrated = 0;
        for (int i = 0; i < legacy.getSlots(); i++) {
            ItemStack stack = legacy.getStackInSlot(i);
            if (stack.isEmpty()) continue;
            AEKey payload = extractSealablePayload(stack);
            if (payload != null && seal(payload)) {
                migrated++;
            }
        }
        return migrated > 0;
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
                return isSealablePayload(normalized) ? normalized : null;
            }
            AEFluidKey fluidKey = VirtualIngredientBehavior.payloadFluidKey(canonical);
            if (fluidKey != null) {
                AEFluidKey normalized = canonicalFluidKey(fluidKey);
                return isSealablePayload(normalized) ? normalized : null;
            }
            return null;
        }
        AEItemKey raw = AEItemKey.of(stack.copyWithCount(1));
        return isSealablePayload(raw) ? raw : null;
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
        if (key instanceof AEFluidKey) {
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

    public static boolean isSealablePayload(@Nullable AEKey key) {
        AEKey canonical = canonicalPayload(key);
        if (canonical == null) return false;
        if (canonical instanceof AEItemKey itemKey) {
            if (isPersistedSupplyMachineKey(itemKey)) return false;
            return estimateEntryNbtBytes(itemKey) <= MAX_ENTRY_NBT_BYTES;
        }
        if (canonical instanceof AEFluidKey fluidKey) {
            return fluidKey.getFluid() != Fluids.EMPTY;
        }
        return false;
    }

    public static boolean isEntryAllowed(boolean isSupplyMachineItem,
                                         @Nullable Collection<String> rootTagKeys,
                                         @Nullable Collection<String> blockEntityTagKeys,
                                         int entryNbtBytes, int currentCount, long currentTotalBytes) {
        if (entryNbtBytes < 0 || entryNbtBytes > MAX_ENTRY_NBT_BYTES) return false;
        if (currentCount >= MAX_SEALED_ENTRIES) return false;
        if (currentTotalBytes + entryNbtBytes > MAX_TOTAL_SEALED_NBT_BYTES) return false;
        return !(isSupplyMachineItem && hasPersistedMachineStateKeys(rootTagKeys, blockEntityTagKeys));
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

    /**
     * Pure-Java resolver preferring an exact match and falling back to packet-normalized equality when exact lookup
     * misses (used for capability-bearing items sent via client GUI packets).
     */
    @Nullable
    public static <K> K resolveExactOrPacketNormalized(Collection<K> candidates, K query,
                                                       Function<K, K> packetNormalizer,
                                                       Predicate<K> filter) {
        if (query == null || candidates.isEmpty()) return null;
        for (K candidate : candidates) {
            if (candidate != null && candidate.equals(query) && filter.test(candidate)) {
                return candidate;
            }
        }
        K normalizedQuery = packetNormalizer.apply(query);
        for (K candidate : candidates) {
            if (candidate == null || !filter.test(candidate)) continue;
            if (Objects.equals(packetNormalizer.apply(candidate), normalizedQuery)) {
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

    // ==================== Pure-Java Core Primitives (unit-testable offline) ====================

    public record LegacySlot<I, F>(@Nullable I item, @Nullable F fluid) {

        public static <I, F> LegacySlot<I, F> item(I item) {
            return new LegacySlot<>(Objects.requireNonNull(item), null);
        }

        public static <I, F> LegacySlot<I, F> fluid(F fluid) {
            return new LegacySlot<>(null, Objects.requireNonNull(fluid));
        }
    }

    public static final class Core<I, F> {

        private final Set<I> items = new LinkedHashSet<>();
        private final Set<F> fluids = new LinkedHashSet<>();
        private long revision;

        public boolean sealItem(I key) {
            Objects.requireNonNull(key);
            if (items.add(key)) {
                revision++;
                return true;
            }
            return false;
        }

        public boolean sealFluid(F key) {
            Objects.requireNonNull(key);
            if (fluids.add(key)) {
                revision++;
                return true;
            }
            return false;
        }

        public boolean destroyItem(I key) {
            if (items.remove(key)) {
                revision++;
                return true;
            }
            return false;
        }

        public boolean destroyFluid(F key) {
            if (fluids.remove(key)) {
                revision++;
                return true;
            }
            return false;
        }

        public boolean containsItem(I key) {
            return items.contains(key);
        }

        public boolean containsFluid(F key) {
            return fluids.contains(key);
        }

        public int migrateLegacy(Collection<LegacySlot<I, F>> slots) {
            int added = 0;
            for (LegacySlot<I, F> slot : slots) {
                if (slot == null) continue;
                if (slot.item() != null && slot.fluid() == null) {
                    if (sealItem(slot.item())) added++;
                } else if (slot.fluid() != null && slot.item() == null) {
                    if (sealFluid(slot.fluid())) added++;
                }
            }
            return added;
        }

        public Set<I> items() {
            return Collections.unmodifiableSet(items);
        }

        public Set<F> fluids() {
            return Collections.unmodifiableSet(fluids);
        }

        public int size() {
            return items.size() + fluids.size();
        }

        public boolean isEmpty() {
            return items.isEmpty() && fluids.isEmpty();
        }

        public long revision() {
            return revision;
        }

        public void clear() {
            if (!items.isEmpty() || !fluids.isEmpty()) {
                items.clear();
                fluids.clear();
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
     * Pure-Java state machine tracking published dynamic bridge keys (fixed-point loop prevention), concurrent
     * {@code pushPattern()} races, and per-key retry backoff for passive auto-seeding.
     */
    public static final class BridgeCoordinator<K> {

        private record FailureState(WeakReference<Object> inventoryTokenRef, long planningGeneration) {}

        private final Set<K> publishedBridgeKeys = new LinkedHashSet<>();
        private final Map<K, Long> craftCooldownUntilTick = new HashMap<>();
        private final Map<K, FailureState> craftFailureStates = new HashMap<>();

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
         * Returns {@code true} if passive 1x auto-craft should suppress {@code key}: either its timed cooldown is still
         * active OR a previous plan/job failed under the exact same {@code currentInventoryToken} reference and
         * {@code currentPlanningGeneration} (preventing infinite round-robin recalculation on unchanged networks).
         */
        public boolean isPassiveCraftSuppressed(K key, long currentTick,
                                                @Nullable Object currentInventoryToken,
                                                long currentPlanningGeneration) {
            if (isOnCooldown(key, currentTick)) {
                return true;
            }
            FailureState state = craftFailureStates.get(key);
            if (state == null) {
                return false;
            }
            Object failedInventory = state.inventoryTokenRef().get();
            if (currentInventoryToken != null && failedInventory == currentInventoryToken &&
                    state.planningGeneration() == currentPlanningGeneration) {
                return true;
            }
            craftFailureStates.remove(key);
            return false;
        }

        public void recordFailureCooldown(K key, long currentTick, long cooldownTicks) {
            craftCooldownUntilTick.put(key, currentTick + Math.max(1L, cooldownTicks));
            craftFailureStates.remove(key);
        }

        public void recordFailureCooldown(K key, long currentTick, long cooldownTicks,
                                          @Nullable Object inventoryToken, long planningGeneration) {
            craftCooldownUntilTick.put(key, currentTick + Math.max(1L, cooldownTicks));
            if (inventoryToken != null) {
                craftFailureStates.put(key, new FailureState(new WeakReference<>(inventoryToken), planningGeneration));
            } else {
                craftFailureStates.remove(key);
            }
        }

        public void clearCooldown(K key) {
            craftCooldownUntilTick.remove(key);
            craftFailureStates.remove(key);
        }

        public void pruneExpiredCooldowns(long currentTick) {
            craftCooldownUntilTick.values().removeIf(until -> currentTick >= until);
            craftFailureStates.values().removeIf(state -> state.inventoryTokenRef().get() == null);
        }

        public void pruneExpiredCooldowns(long currentTick, @Nullable Object currentInventoryToken,
                                          long currentPlanningGeneration) {
            craftCooldownUntilTick.values().removeIf(until -> currentTick >= until);
            craftFailureStates.entrySet().removeIf(entry -> {
                if (craftCooldownUntilTick.containsKey(entry.getKey())) {
                    return false;
                }
                Object failedInv = entry.getValue().inventoryTokenRef().get();
                return failedInv == null || currentInventoryToken == null || failedInv != currentInventoryToken ||
                        entry.getValue().planningGeneration() != currentPlanningGeneration;
            });
        }

        public void clearAllCooldowns() {
            craftCooldownUntilTick.clear();
            craftFailureStates.clear();
        }
    }

    /**
     * Pure-Java 2-stage cache decision gate separating expensive O(P) topology/pattern discovery (Stage 1) from cheap
     * O(K) stock/craftable status classification (Stage 2), plus zero-churn snapshot stamp progression.
     */
    public static final class TwoStageScanGate {

        public enum StagePlan {
            /** Nothing relevant changed; reuse cached snapshot in O(1). */
            SKIP_ALL,
            /** Topology unchanged; only re-classify the small cached candidate set K. */
            STAGE2_ONLY,
            /** Topology/grid/sealed/recipe-buffer changed; run Stage 1 discovery then Stage 2 classification. */
            STAGE1_AND_STAGE2
        }

        private long lastProviderGen = Long.MIN_VALUE;
        private long lastSealedStamp = Long.MIN_VALUE;
        private long lastRecipeBufferStamp = Long.MIN_VALUE;
        private long lastStorageVersion = Long.MIN_VALUE;
        private int lastActiveCraftsHash = Integer.MIN_VALUE;
        private long stamp = 0L;

        public void invalidate() {
            lastProviderGen = Long.MIN_VALUE;
            lastSealedStamp = Long.MIN_VALUE;
            lastRecipeBufferStamp = Long.MIN_VALUE;
            lastStorageVersion = Long.MIN_VALUE;
            lastActiveCraftsHash = Integer.MIN_VALUE;
        }

        public void reset() {
            invalidate();
            stamp = 0L;
        }

        public long stamp() {
            return stamp;
        }

        public boolean needsStage1(boolean gridChanged, long providerGen, long sealedStamp, long recipeBufferStamp,
                                   boolean force) {
            return force || gridChanged || providerGen < 0L ||
                    providerGen != lastProviderGen ||
                    sealedStamp != lastSealedStamp ||
                    recipeBufferStamp != lastRecipeBufferStamp;
        }

        /** Evaluates Stage 2 using a POST-refresh {@code storageVersion} sampled AFTER {@code getCachedInventory()}. */
        public boolean needsStage2(long postRefreshStorageVersion, int activeCraftsHash, boolean force) {
            return force || postRefreshStorageVersion < 0L ||
                    postRefreshStorageVersion != lastStorageVersion ||
                    activeCraftsHash != lastActiveCraftsHash;
        }

        /**
         * Decides which stages must execute.
         *
         * @param gridChanged                 true if the live ME grid reference changed
         * @param providerGen                 monotonic crafting-provider generation (-1 if unavailable)
         * @param sealedStamp                 grid sealed-set revision hash
         * @param recipeBufferStamp           grid recipe-buffer config/catalyst revision hash
         * @param storageVersion              monotonic ME inventory snapshot version (-1 if unavailable)
         * @param activeCraftsHash            lightweight local active-craft signature
         * @param hasCachedCandidates         true if Stage 1 previously found >= 1 missing candidate
         * @param hasCachedRecipeBufferGroups true if Stage 1 previously found >= 1 uncovered recipe-buffer group
         * @param classifyOnStockChange       true if caller cares about IN_ME_STOCK/CRAFTABLE transitions (GUI/passive)
         * @param force                       true to force a full Stage 1 + Stage 2 refresh
         */
        public StagePlan plan(boolean gridChanged, long providerGen, long sealedStamp, long recipeBufferStamp,
                              long storageVersion, int activeCraftsHash, boolean hasCachedCandidates,
                              boolean hasCachedRecipeBufferGroups, boolean classifyOnStockChange, boolean force) {
            if (needsStage1(gridChanged, providerGen, sealedStamp, recipeBufferStamp, force)) {
                return StagePlan.STAGE1_AND_STAGE2;
            }
            if (!hasCachedCandidates) {
                // Zero missing candidates: ignore storage/craft churn completely in O(1).
                lastStorageVersion = storageVersion;
                lastActiveCraftsHash = activeCraftsHash;
                return StagePlan.SKIP_ALL;
            }
            if (!classifyOnStockChange && !hasCachedRecipeBufferGroups) {
                // Bridge-only tick with only PATTERN-sourced candidates: bridgeable set does not depend on stock.
                return StagePlan.SKIP_ALL;
            }
            return needsStage2(storageVersion, activeCraftsHash, false) ? StagePlan.STAGE2_ONLY : StagePlan.SKIP_ALL;
        }

        public void commitStage1(long providerGen, long sealedStamp, long recipeBufferStamp) {
            lastProviderGen = providerGen;
            lastSealedStamp = sealedStamp;
            lastRecipeBufferStamp = recipeBufferStamp;
        }

        public void commitStage2(long storageVersion, int activeCraftsHash) {
            lastStorageVersion = storageVersion;
            lastActiveCraftsHash = activeCraftsHash;
        }

        /** Bumps and returns {@link #stamp()} strictly when {@code contentChanged} is true (prevents GUI spam). */
        public long advanceStampIfChanged(boolean contentChanged) {
            if (contentChanged) {
                stamp++;
            }
            return stamp;
        }
    }

    /**
     * Pure-Java decision model for {@code ICraftingRequester.insertCraftedItems}: guarantees deliveries are ALWAYS
     * accepted up to {@code remainingAmount} (so GRAPH never loops forever in {@code SETTLING}), refunding surplus or
     * early-sealed deliveries asynchronously on the next tick.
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

    /**
     * Pure-Java model of shared catalyst coverage matching {@code CatalystItemStackHandlerMixin} and
     * {@code CatalystFluidStackHandlerMixin} (exact key including fluid NBT, summed count/amount >= required).
     */
    public record RequiredCatalyst<K>(K key, long requiredAmount) {

        public static <K> boolean isGroupCovered(Collection<RequiredCatalyst<K>> alternatives,
                                                 Map<K, Long> sharedTotals) {
            if (alternatives.isEmpty() || sharedTotals.isEmpty()) return false;
            for (RequiredCatalyst<K> alt : alternatives) {
                if (alt == null || alt.requiredAmount() <= 0L) continue;
                long available = sharedTotals.getOrDefault(alt.key(), 0L);
                if (available >= alt.requiredAmount()) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Pure-Java order-independent removal/drop state machine verifying zero-loss and zero-dupe transfer of
     * {@code pendingRefunds} regardless of whether {@code onMachineRemoved()} or {@code saveToItem()} executes first.
     */
    public static final class RemovalRefundTransfer<K> {

        private final Map<K, Long> pendingRefunds = new HashMap<>();
        private final Map<K, Long> inFlightCraftFluid = new HashMap<>();
        private boolean liveSnapshotTransferredThisTick = false;

        public void addPendingRefund(K key, long amount) {
            if (amount > 0L) pendingRefunds.merge(key, amount, Long::sum);
        }

        public void addInFlightFluid(K key, long amount) {
            if (amount > 0L) inFlightCraftFluid.merge(key, amount, Long::sum);
        }

        public Map<K, Long> pendingRefunds() {
            return Collections.unmodifiableMap(pendingRefunds);
        }

        public Map<K, Long> inFlightCraftFluid() {
            return Collections.unmodifiableMap(inFlightCraftFluid);
        }

        public void onNextLiveTick() {
            liveSnapshotTransferredThisTick = false;
        }

        private void flushPendingToMe(@Nullable Map<K, Long> meDestination, long maxInsertPerKey) {
            if (meDestination != null && maxInsertPerKey > 0L) {
                var it = pendingRefunds.entrySet().iterator();
                while (it.hasNext()) {
                    var e = it.next();
                    long accepted = Math.min(e.getValue(), maxInsertPerKey);
                    if (accepted > 0L) {
                        meDestination.merge(e.getKey(), accepted, Long::sum);
                        long left = e.getValue() - accepted;
                        if (left <= 0L) it.remove();
                        else e.setValue(left);
                    }
                }
            }
        }

        public void prepareForRemoval(@Nullable Map<K, Long> meDestination, long maxInsertPerKey) {
            for (Map.Entry<K, Long> e : inFlightCraftFluid.entrySet()) {
                if (e.getValue() > 0L) {
                    pendingRefunds.merge(e.getKey(), e.getValue(), Long::sum);
                }
            }
            inFlightCraftFluid.clear();
            flushPendingToMe(meDestination, maxInsertPerKey);
        }

        public void onMachineRemoved(@Nullable Map<K, Long> meDestination, long maxInsertPerKey) {
            if (liveSnapshotTransferredThisTick) {
                // Explosion / destroyBlock ran saveToItemWhileLive() right before onMachineRemoved() in the same tick:
                // cancel crafts without double-flushing amounts already written into the dropped item, while keeping
                // pendingRefunds intact in case a read-only getDrops() preview preceded a normal player break.
                for (Map.Entry<K, Long> e : inFlightCraftFluid.entrySet()) {
                    if (e.getValue() > 0L) {
                        pendingRefunds.merge(e.getKey(), e.getValue(), Long::sum);
                    }
                }
                inFlightCraftFluid.clear();
                liveSnapshotTransferredThisTick = false;
                return;
            }
            prepareForRemoval(meDestination, maxInsertPerKey);
            // Intentionally keep un-flushed pendingRefunds so a subsequent saveToItem() can transfer them into the
            // drop.
        }

        public Map<K, Long> saveToItem(@Nullable Map<K, Long> meDestination, long maxInsertPerKey) {
            liveSnapshotTransferredThisTick = false;
            prepareForRemoval(meDestination, maxInsertPerKey);
            Map<K, Long> transferred = new HashMap<>(pendingRefunds);
            pendingRefunds.clear();
            return transferred;
        }

        /**
         * Non-destructive {@code saveToItem} when called while {@code !isRemoved()} (e.g. read-only {@code getDrops}
         * inspection OR {@code Explosion} right before {@code onRemove}): flushes ready {@code pendingRefunds} to ME
         * without cancelling live crafts, and snapshots remaining {@code pendingRefunds + inFlightCraftFluid}.
         */
        public Map<K, Long> saveToItemWhileLive(@Nullable Map<K, Long> meDestination, long maxInsertPerKey) {
            flushPendingToMe(meDestination, maxInsertPerKey);
            Map<K, Long> snapshot = new HashMap<>(pendingRefunds);
            for (Map.Entry<K, Long> e : inFlightCraftFluid.entrySet()) {
                if (e.getValue() > 0L) {
                    snapshot.merge(e.getKey(), e.getValue(), Long::sum);
                }
            }
            liveSnapshotTransferredThisTick = !snapshot.isEmpty();
            return snapshot;
        }
    }

    /**
     * Pure-Java O(1) incremental published-wrapper map with batch cache-invalidation coalescing (verifies M4 / GNSW
     * second-review #7 without bootstrapping AE2).
     */
    public static final class IncrementalPublishIndex<K, W> {

        private final Function<K, W> wrapperMapper;
        private final long publishedAmount;
        private final Map<W, Long> published = new LinkedHashMap<>();
        private long invalidationCount;

        public IncrementalPublishIndex(Function<K, W> wrapperMapper, long publishedAmount) {
            this.wrapperMapper = Objects.requireNonNull(wrapperMapper);
            this.publishedAmount = publishedAmount;
        }

        public boolean publishOne(K canonical, boolean invalidateNow) {
            W wrapper = wrapperMapper.apply(canonical);
            if (wrapper == null) return false;
            published.put(wrapper, publishedAmount);
            if (invalidateNow) {
                invalidationCount++;
            }
            return true;
        }

        public boolean unpublishOne(K canonical, boolean invalidateNow) {
            W wrapper = wrapperMapper.apply(canonical);
            if (wrapper == null || published.remove(wrapper) == null) return false;
            if (invalidateNow) {
                invalidationCount++;
            }
            return true;
        }

        public void flushBatchInvalidation(int changedCount) {
            if (changedCount > 0) {
                invalidationCount++;
            }
        }

        public void rebuildAll(Collection<? extends K> items, Collection<? extends K> fluids, boolean invalidateNow) {
            published.clear();
            for (K item : items) {
                W wrapper = wrapperMapper.apply(item);
                if (wrapper != null) published.put(wrapper, publishedAmount);
            }
            for (K fluid : fluids) {
                W wrapper = wrapperMapper.apply(fluid);
                if (wrapper != null) published.put(wrapper, publishedAmount);
            }
            if (invalidateNow) {
                invalidationCount++;
            }
        }

        public Map<W, Long> published() {
            return Collections.unmodifiableMap(published);
        }

        public long invalidationCount() {
            return invalidationCount;
        }
    }

    /**
     * Pure-Java transaction model of the 1-slot GUI intake slot ({@code createGuiIntakeTransfer} +
     * {@code IntakeSlotWidget}) verifying GNSW second-review #2: slot 0 is ALWAYS kept empty after accepted or rejected
     * inputs, {@code >1000 mB} fluid containers conserve exact remainder fluid without container duplication, and
     * LDLib's 4-step {@code getMaxStackSize(ItemStack)} capacity query never mutates {@code registry} or player items.
     */
    public static final class GuiIntakeSlotModel<K> {

        public enum OutcomeKind {
            SEALED,
            ALREADY_SEALED,
            INSUFFICIENT_FLUID,
            INVALID
        }

        public record SlotStack<K>(@Nullable K itemKey, @Nullable K fluidKey, long fluidAmountMb, int count,
                                   boolean allowedToSeal) {

            public static <K> SlotStack<K> item(K itemKey, int count) {
                return new SlotStack<>(Objects.requireNonNull(itemKey), null, 0L, count, true);
            }

            public static <K> SlotStack<K> invalidItem(K itemKey, int count) {
                return new SlotStack<>(Objects.requireNonNull(itemKey), null, 0L, count, false);
            }

            public static <K> SlotStack<K> fluidContainer(K containerKey, K fluidKey, long fluidAmountMb, int count) {
                return new SlotStack<>(Objects.requireNonNull(containerKey), Objects.requireNonNull(fluidKey),
                        fluidAmountMb, count, true);
            }

            public boolean isEmpty() {
                return count <= 0 || (itemKey == null && fluidKey == null);
            }

            public boolean isFluidContainer() {
                return fluidKey != null && fluidAmountMb > 0L;
            }
        }

        private final Set<K> sealedPayloads = new LinkedHashSet<>();
        private final List<SlotStack<K>> returnedToPlayer = new ArrayList<>();
        private final long fluidSealThresholdMb;
        @Nullable
        private SlotStack<K> slotZero = null;

        public GuiIntakeSlotModel(long fluidSealThresholdMb) {
            this.fluidSealThresholdMb = fluidSealThresholdMb;
        }

        public Set<K> sealedPayloads() {
            return Collections.unmodifiableSet(sealedPayloads);
        }

        public List<SlotStack<K>> returnedToPlayer() {
            return Collections.unmodifiableList(returnedToPlayer);
        }

        @Nullable
        public SlotStack<K> getStackInSlotZero() {
            return slotZero;
        }

        public boolean destroySealed(K key) {
            return sealedPayloads.remove(key);
        }

        public boolean canSeal(@Nullable SlotStack<K> stack) {
            if (stack == null || stack.isEmpty() || !stack.allowedToSeal()) return false;
            if (stack.isFluidContainer()) {
                return !sealedPayloads.contains(stack.fluidKey()) && stack.fluidAmountMb() >= fluidSealThresholdMb;
            }
            return stack.itemKey() != null && !sealedPayloads.contains(stack.itemKey());
        }

        public int simulateInsert(@Nullable SlotStack<K> stack) {
            if (stack == null || stack.isEmpty()) return 0;
            return canSeal(stack) ? 1 : 0;
        }

        public OutcomeKind setStackInSlotZero(@Nullable SlotStack<K> stack) {
            if (stack == null || stack.isEmpty()) {
                slotZero = null;
                return OutcomeKind.INVALID;
            }
            SlotStack<K> single = new SlotStack<>(stack.itemKey(), stack.fluidKey(), stack.fluidAmountMb(), 1,
                    stack.allowedToSeal());
            SlotStack<K> extras = stack.count() > 1 ?
                    new SlotStack<>(stack.itemKey(), stack.fluidKey(), stack.fluidAmountMb(), stack.count() - 1,
                            stack.allowedToSeal()) :
                    null;

            OutcomeKind outcome;
            SlotStack<K> remainder;
            if (!single.allowedToSeal()) {
                outcome = OutcomeKind.INVALID;
                remainder = single;
            } else if (single.isFluidContainer()) {
                K fluid = single.fluidKey();
                if (sealedPayloads.contains(fluid)) {
                    outcome = OutcomeKind.ALREADY_SEALED;
                    remainder = single;
                } else if (single.fluidAmountMb() < fluidSealThresholdMb) {
                    outcome = OutcomeKind.INSUFFICIENT_FLUID;
                    remainder = single;
                } else {
                    sealedPayloads.add(fluid);
                    outcome = OutcomeKind.SEALED;
                    long leftMb = single.fluidAmountMb() - fluidSealThresholdMb;
                    remainder = new SlotStack<>(single.itemKey(), leftMb > 0L ? fluid : null, leftMb, 1, true);
                }
            } else if (single.itemKey() == null) {
                outcome = OutcomeKind.INVALID;
                remainder = single;
            } else if (sealedPayloads.contains(single.itemKey())) {
                outcome = OutcomeKind.ALREADY_SEALED;
                remainder = single;
            } else {
                sealedPayloads.add(single.itemKey());
                outcome = OutcomeKind.SEALED;
                remainder = null;
            }

            if (remainder != null && !remainder.isEmpty()) {
                returnedToPlayer.add(remainder);
            }
            if (extras != null && !extras.isEmpty()) {
                returnedToPlayer.add(extras);
            }
            // Slot 0 MUST always remain empty so subsequent read-only capacity queries can never re-submit old stacks.
            slotZero = null;
            return outcome;
        }

        /**
         * Simulates LDLib {@code WidgetSlotItemTransfer.getMaxStackSize(ItemStack)} verbatim (save slot 0, clear slot
         * 0, simulate insert, restore saved stack into slot 0) PLUS {@code IntakeSlotWidget}'s read-only override.
         */
        public int runLdlibCapacityQuery(SlotStack<K> carried) {
            SlotStack<K> saved = getStackInSlotZero();
            setStackInSlotZero(null);
            int accepted = simulateInsert(carried);
            setStackInSlotZero(saved);
            return Math.max(1, accepted);
        }
    }
}
