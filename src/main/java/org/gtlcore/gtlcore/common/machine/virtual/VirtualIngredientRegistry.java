package org.gtlcore.gtlcore.common.machine.virtual;

import org.gtlcore.gtlcore.common.data.GTLItems;
import org.gtlcore.gtlcore.common.item.VirtualIngredientBehavior;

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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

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

    private final Core<AEItemKey, AEFluidKey> core = new Core<>();

    public boolean seal(AEKey payload) {
        if (isVirtualWrapperKey(payload)) {
            return false;
        }
        if (payload instanceof AEItemKey itemKey) {
            return core.sealItem(canonicalItemKey(itemKey));
        }
        if (payload instanceof AEFluidKey fluidKey) {
            return core.sealFluid(canonicalFluidKey(fluidKey));
        }
        return false;
    }

    public boolean destroy(AEKey payload) {
        if (payload instanceof AEItemKey itemKey) {
            return core.destroyItem(canonicalItemKey(itemKey));
        }
        if (payload instanceof AEFluidKey fluidKey) {
            return core.destroyFluid(canonicalFluidKey(fluidKey));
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

    public void clear() {
        core.clear();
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
        core.clear();
        if (tag.contains(TAG_SEALED_ITEMS, Tag.TAG_LIST)) {
            ListTag itemList = tag.getList(TAG_SEALED_ITEMS, Tag.TAG_COMPOUND);
            for (int i = 0; i < itemList.size(); i++) {
                AEItemKey key = AEItemKey.fromTag(itemList.getCompound(i));
                if (key != null) {
                    core.sealItem(canonicalItemKey(key));
                }
            }
        }
        if (tag.contains(TAG_SEALED_FLUIDS, Tag.TAG_LIST)) {
            ListTag fluidList = tag.getList(TAG_SEALED_FLUIDS, Tag.TAG_STRING);
            for (int i = 0; i < fluidList.size(); i++) {
                ResourceLocation id = ResourceLocation.tryParse(fluidList.getString(i));
                if (id != null && BuiltInRegistries.FLUID.containsKey(id)) {
                    Fluid fluid = BuiltInRegistries.FLUID.get(id);
                    if (fluid != Fluids.EMPTY) {
                        core.sealFluid(AEFluidKey.of(fluid));
                    }
                }
            }
            // Fallback for compound-serialized fluid entries if ever present.
            if (fluidList.isEmpty()) {
                ListTag compoundFluids = tag.getList(TAG_SEALED_FLUIDS, Tag.TAG_COMPOUND);
                for (int i = 0; i < compoundFluids.size(); i++) {
                    AEFluidKey key = AEFluidKey.fromTag(compoundFluids.getCompound(i));
                    if (key != null && key.getFluid() != Fluids.EMPTY) {
                        core.sealFluid(canonicalFluidKey(key));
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
        List<LegacySlot<AEItemKey, AEFluidKey>> slots = new ArrayList<>();
        for (int i = 0; i < legacy.getSlots(); i++) {
            ItemStack stack = legacy.getStackInSlot(i);
            if (stack.isEmpty()) continue;
            AEKey payload = extractSealablePayload(stack);
            if (payload instanceof AEItemKey itemKey) {
                slots.add(LegacySlot.item(itemKey));
            } else if (payload instanceof AEFluidKey fluidKey) {
                slots.add(LegacySlot.fluid(fluidKey));
            }
        }
        return core.migrateLegacy(slots) > 0;
    }

    /**
     * Extracts the canonical sealable payload from a raw item stack or a bound {@code gtlcore:virtual_ingredient}.
     * Returns {@code null} for empty stacks or unbound virtual ingredient shells.
     */
    @Nullable
    public static AEKey extractSealablePayload(ItemStack stack) {
        if (stack.isEmpty()) return null;
        if (GTLItems.VIRTUAL_INGREDIENT.isIn(stack)) {
            if (!VirtualIngredientBehavior.isBound(stack)) return null;
            ItemStack canonical = VirtualIngredientBehavior.canonicalStack(stack);
            if (canonical.isEmpty()) return null;
            AEItemKey itemKey = VirtualIngredientBehavior.payloadItemKey(canonical);
            if (itemKey != null) return canonicalItemKey(itemKey);
            AEFluidKey fluidKey = VirtualIngredientBehavior.payloadFluidKey(canonical);
            if (fluidKey != null) return canonicalFluidKey(fluidKey);
            return null;
        }
        return AEItemKey.of(stack.copyWithCount(1));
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

        private final Set<K> publishedBridgeKeys = new LinkedHashSet<>();
        private final Map<K, Long> craftCooldownUntilTick = new HashMap<>();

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

        public void recordFailureCooldown(K key, long currentTick, long cooldownTicks) {
            craftCooldownUntilTick.put(key, currentTick + Math.max(1L, cooldownTicks));
        }

        public void clearCooldown(K key) {
            craftCooldownUntilTick.remove(key);
        }

        public void pruneExpiredCooldowns(long currentTick) {
            craftCooldownUntilTick.values().removeIf(until -> currentTick >= until);
        }

        public void clearAllCooldowns() {
            craftCooldownUntilTick.clear();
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
            boolean needStage1 = force || gridChanged || providerGen < 0L ||
                    providerGen != lastProviderGen ||
                    sealedStamp != lastSealedStamp ||
                    recipeBufferStamp != lastRecipeBufferStamp;
            if (needStage1) {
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
            boolean stockOrCraftChanged = storageVersion < 0L ||
                    storageVersion != lastStorageVersion ||
                    activeCraftsHash != lastActiveCraftsHash;
            return stockOrCraftChanged ? StagePlan.STAGE2_ONLY : StagePlan.SKIP_ALL;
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
}
