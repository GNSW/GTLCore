package org.gtlcore.gtlcore.common.machine;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.api.gui.SealedVirtualIngredientListWidget;
import org.gtlcore.gtlcore.common.data.GTLItems;
import org.gtlcore.gtlcore.common.item.VirtualIngredientBehavior;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyMissingScanner;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyPatternHelper;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyRefundEscrowData;
import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.integration.ae2.graph.CraftingEngineRouter;
import org.gtlcore.gtlcore.integration.ae2.graph.GraphCpuController;
import org.gtlcore.gtlcore.integration.ae2.graph.GraphDispatchContext;

import com.gregtechceu.gtceu.api.capability.recipe.IO;
import com.gregtechceu.gtceu.api.gui.GuiTextures;
import com.gregtechceu.gtceu.api.gui.UITemplate;
import com.gregtechceu.gtceu.api.machine.IMachineBlockEntity;
import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.api.machine.feature.IDropSaveMachine;
import com.gregtechceu.gtceu.api.machine.feature.IMachineLife;
import com.gregtechceu.gtceu.api.machine.feature.IUIMachine;
import com.gregtechceu.gtceu.api.machine.trait.NotifiableFluidTank;
import com.gregtechceu.gtceu.api.machine.trait.NotifiableItemStackHandler;
import com.gregtechceu.gtceu.integration.ae2.machine.feature.IGridConnectedMachine;
import com.gregtechceu.gtceu.integration.ae2.machine.trait.GridNodeHolder;

import com.lowdragmc.lowdraglib.gui.modular.ModularUI;
import com.lowdragmc.lowdraglib.gui.texture.GuiTextureGroup;
import com.lowdragmc.lowdraglib.gui.texture.TextTexture;
import com.lowdragmc.lowdraglib.gui.widget.LabelWidget;
import com.lowdragmc.lowdraglib.gui.widget.SlotWidget;
import com.lowdragmc.lowdraglib.gui.widget.SwitchWidget;
import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;
import com.lowdragmc.lowdraglib.misc.FluidStorage;
import com.lowdragmc.lowdraglib.misc.ItemStackTransfer;
import com.lowdragmc.lowdraglib.side.fluid.FluidHelper;
import com.lowdragmc.lowdraglib.side.fluid.FluidStack;
import com.lowdragmc.lowdraglib.syncdata.annotation.DescSynced;
import com.lowdragmc.lowdraglib.syncdata.annotation.Persisted;
import com.lowdragmc.lowdraglib.syncdata.field.ManagedFieldHolder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandlerItem;

import appeng.api.config.Actionable;
import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridNodeListener;
import appeng.api.networking.IManagedGridNode;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.storage.IStorageService;
import appeng.api.networking.ticking.IGridTickable;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.networking.ticking.TickingRequest;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.IStorageMounts;
import appeng.api.storage.IStorageProvider;
import appeng.api.storage.MEStorage;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongMaps;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Publishes each sealed virtual ingredient infinitely to the ME network while enforcing bounded per-machine sealed
 * storage ({@code <= 16,384} unique entries, {@code <= 64 KiB} NBT per entry, {@code <= 1 MiB} total serialized NBT).
 * <p>
 * Supports:
 * <ul>
 * <li>Bounded deduplicated sealed storage (up to 16,384 items + fluids, {@code <= 64 KiB} each, {@code <= 1 MiB}
 * total), backward-compatible with legacy 288-slot saves;</li>
 * <li>External {@code IO.IN} Forge {@code IItemHandler} (dedup, 1/item) and {@code IFluidHandler} (seals on 1000
 * mB);</li>
 * <li>On-demand {@code ICraftingProvider} bridge ({@code 1x item} / {@code 1000 mB fluid -> 1x sealed wrapper}),
 * automatically gated to {@code GRAPH} (CGSE) mode with deterministic single-leader cross-peer delegation;</li>
 * <li>Missing virtual-ingredient discovery across encoded AE2 patterns and minimal GUI intake sealing.</li>
 * </ul>
 */
public class VirtualIngredientSupplyMachine extends MetaMachine
                                            implements IUIMachine, IDropSaveMachine, IMachineLife, MEStorage,
                                            IGridConnectedMachine, IStorageProvider, ICraftingProvider, IGridTickable {

    protected static final ManagedFieldHolder MANAGED_FIELD_HOLDER = new ManagedFieldHolder(
            VirtualIngredientSupplyMachine.class, MetaMachine.MANAGED_FIELD_HOLDER);

    /** Kept for backward binary compatibility with any external code referencing the legacy slot constant. */
    public static final int SLOT_COUNT = VirtualIngredientRegistry.LEGACY_SLOT_COUNT;

    /** Caps how much the crafting planner will pull from here, so anything short of unlimited caps order size. */
    private static final long PUBLISHED_AMOUNT = Long.MAX_VALUE;
    private static final long FLUID_SEAL_AMOUNT = FluidHelper.getBucket();
    private static final int MAX_PENDING_MAP_KEYS = 1_024;
    private static final int MAX_WORLD_DROP_STACKS = 2_048;
    private static final int ESCROW_FLUSH_BATCH = 32;
    /** Retry cadence for resolving an unowned grid's fallback security key without scanning every tick. */
    private static final int SECURITY_KEY_RESOLVE_RETRY_TICKS = 20;
    private static final int DROP_OUTER_FLAG_RESERVE_BYTES = 64;
    /** Total serialized byte budget for {@code pendingRefunds} keys kept in memory and world saves. */
    private static final long MAX_PENDING_REFUND_BYTES = 256L * 1024L;

    private static final String TAG_PARTIAL_FLUID = "partialFluid";
    private static final String TAG_AUTO_BRIDGE = "autoBridgeEnabled";
    private static final String TAG_PENDING_REFUNDS = "pendingRefunds";
    private static final String TAG_KEY = "key";
    private static final String TAG_AMOUNT = "amount";

    private enum SealResult {
        SEALED,
        ALREADY_SEALED,
        INSUFFICIENT_FLUID,
        INVALID
    }

    private record GuiSealOutcome(SealResult result, ItemStack remainder, @Nullable AEKey sealedKey) {}

    private record DeferredItemSpill(AEItemKey key, long amount) {}

    private record DeferredFluidSpill(AEFluidKey key, long amount) {}

    private record OrderedBridgeSupplier(VirtualIngredientSupplyMachine machine,
                                         VirtualIngredientRegistry.NodePos pos) {}

    @Persisted
    private final GridNodeHolder nodeHolder;

    @Persisted
    @DescSynced
    private boolean autoBridgeEnabled = true;

    @Persisted
    private long ownerSecurityKey = VirtualSupplyRefundEscrowData.UNOWNED_SECURITY_KEY;

    @DescSynced
    private boolean isOnline;

    /** External IO.IN 1000 mB fluid intake buffer (seals immediately upon reaching 1000 mB). */
    private final FluidStorage fluidIntakeStorage;

    private final VirtualIngredientRegistry registry = new VirtualIngredientRegistry();
    private final VirtualIngredientRegistry.BridgeCoordinator<AEKey> bridgeCoordinator = new VirtualIngredientRegistry.BridgeCoordinator<>();
    private final VirtualSupplyMissingScanner missingScanner = new VirtualSupplyMissingScanner();

    /** Derived from the sealed registry; rebuilt on change rather than persisted. */
    private final Object2LongMap<AEKey> published = new Object2LongOpenHashMap<>();
    private KeyCounter cachedStacks;
    private boolean dirty = true;

    /** Dynamic ICraftingProvider bridge state (elected leader on GRAPH only). */
    private final Map<AEKey, IPatternDetails> patternCache = new LinkedHashMap<>();
    private final Map<IPatternDetails, AEKey> activePatternToPayload = new IdentityHashMap<>();
    private List<IPatternDetails> publishedPatterns = List.of();
    private boolean patternsDirty = false;
    private boolean gridNotifyPending = false;
    private boolean positionEscrowClaimed = false;
    private boolean securityKeyDirty = true;
    private long lastSecurityKeyResolveTick = Long.MIN_VALUE;
    private int ticksSinceScan = 0;

    /** Bounded deferred concurrent-race & overflow refunds (world-persisted, capped at 1024 keys / <=64 KiB each). */
    private final Object2LongMap<AEKey> pendingRefunds = new Object2LongOpenHashMap<>();
    private long pendingRefundBytes = 0L;
    private final List<DeferredItemSpill> deferredWorldItemSpills = new ArrayList<>();
    private final List<DeferredFluidSpill> deferredFluidEscrowSpills = new ArrayList<>();

    /** Live-drop snapshot tracking when Explosion / destroyBlock(pos, true) runs saveToItem() before onRemove(). */
    private final Object2LongMap<AEKey> refundsSavedToLiveDrop = new Object2LongOpenHashMap<>();
    private List<CompoundTag> omittedQuarantineEntriesFromLiveDrop = List.of();
    private List<CompoundTag> omittedLegacySlotsFromLiveDrop = List.of();
    private boolean hasLiveDropSnapshot = false;
    private boolean partialFluidSavedToLiveDrop = false;
    private long liveDropSnapshotTick = Long.MIN_VALUE;
    private boolean dropSavedAfterRemove = false;
    private boolean lastMountedOnline = false;

    private final IActionSource actionSource = IActionSource.ofMachine(this);

    public VirtualIngredientSupplyMachine(IMachineBlockEntity holder) {
        super(holder);
        // MachineTrait self-registers into MetaMachine.traits inside super(this).
        new NotifiableItemStackHandler(this, 1, IO.NONE, IO.IN, ignored -> new ExternalItemSealTransfer());
        this.fluidIntakeStorage = new ExternalFluidSealStorage();
        new NotifiableFluidTank(this, List.of(this.fluidIntakeStorage), IO.NONE, IO.IN);

        this.nodeHolder = new GridNodeHolder(this);
        getMainNode().addService(IStorageProvider.class, this);
        getMainNode().addService(ICraftingProvider.class, this);
        getMainNode().addService(IGridTickable.class, this);
    }

    @Override
    public void onMachinePlaced(@Nullable LivingEntity player, ItemStack stack) {
        IMachineLife.super.onMachinePlaced(player, stack);
        if (player instanceof Player owningPlayer) {
            getMainNode().setOwningPlayer(owningPlayer);
            ownerSecurityKey = VirtualSupplyRefundEscrowData.securityKeyForUuid(owningPlayer.getUUID());
            securityKeyDirty = false;
            lastSecurityKeyResolveTick = Long.MIN_VALUE;
            positionEscrowClaimed = false;
            if (!isRemote() && getLevel() instanceof ServerLevel serverLevel) {
                reclaimPositionEscrowIfPresent(serverLevel);
            }
        }
    }

    @Override
    public void onLoad() {
        super.onLoad();
        positionEscrowClaimed = false;
        securityKeyDirty = true;
        lastSecurityKeyResolveTick = Long.MIN_VALUE;
        rebuildPublishedKeys(false);
        patternsDirty = true;
        if (!isRemote() && getLevel() instanceof ServerLevel serverLevel) {
            flushDeferredLoadOverflows(serverLevel);
            reclaimPositionEscrowIfPresent(serverLevel);
        }
    }

    @Override
    public void onUnload() {
        IGrid grid = !isRemote() ? getMainNode().getGrid() : null;
        patternCache.clear();
        clearDynamicBridgePatterns(false);
        missingScanner.clear();
        if (grid != null) {
            alertOtherGridSuppliers(grid);
        }
        super.onUnload();
    }

    @Override
    public void onMachineRemoved() {
        IGrid grid = getMainNode().getGrid();
        long securityKey = refreshAndGetSecurityKey(grid);
        List<VirtualIngredientSupplyMachine> gridPeers = collectOnlineGridPeers(grid);
        Level level = getLevel();
        BlockPos removalPos = getPos().immutable();
        gridNotifyPending = false;

        boolean hadLiveSnapshot = hasLiveDropSnapshot && currentTick() == liveDropSnapshotTick;
        clearLiveDropTrackingFlagsOnly();

        Map<AEKey, Long> reconciled = toJavaMap(pendingRefunds);
        FluidStack partial = fluidIntakeStorage.getFluid();
        AEFluidKey partialKey = toPreservedFluidKey(partial);
        long partialAmt = partial.isEmpty() ? 0L : partial.getAmount();

        boolean clearPartialBuffer = VirtualIngredientRegistry.RemovalFluidReconciler.reconcileOnRemove(
                reconciled,
                partialKey,
                partialAmt,
                hadLiveSnapshot,
                partialFluidSavedToLiveDrop,
                toJavaMap(refundsSavedToLiveDrop),
                false);
        if (clearPartialBuffer) {
            fluidIntakeStorage.setFluid(FluidStack.empty());
        }
        replacePendingRefundsFromMap(reconciled);
        refundsSavedToLiveDrop.clear();
        partialFluidSavedToLiveDrop = false;

        List<CompoundTag> omittedEntries = omittedQuarantineEntriesFromLiveDrop;
        List<CompoundTag> omittedSlots = omittedLegacySlotsFromLiveDrop;
        omittedQuarantineEntriesFromLiveDrop = List.of();
        omittedLegacySlotsFromLiveDrop = List.of();

        if (!hadLiveSnapshot && grid != null) {
            flushPendingRefunds(grid);
        }

        if (level instanceof ServerLevel serverLevel) {
            flushDeferredLoadOverflows(serverLevel);
            if (hadLiveSnapshot) {
                // Explosion / destroyBlock(pos, true) already executed saveToItem() right before onRemove:
                // spill/escrow any >1 MiB omitted quarantine entries, omitted partialFluid, and overflow refunds now.
                dropSavedAfterRemove = true;
                recoverQuarantineLists(serverLevel, removalPos, securityKey, omittedEntries, omittedSlots);
                recoverAllRemainingPendingRefunds(serverLevel, removalPos, securityKey, grid, gridPeers);
            } else if (!pendingRefunds.isEmpty() || !fluidIntakeStorage.getFluid().isEmpty() ||
                    registry.hasQuarantinedData() || !deferredWorldItemSpills.isEmpty() ||
                    !deferredFluidEscrowSpills.isEmpty()) {
                        // Survival harvest calls saveToItem() immediately after onRemove (setting dropSavedAfterRemove
                        // = true).
                        // No-drop removals (Creative break, wrong tool, /setblock air, destroyBlock(false)) never call
                        // saveToItem(), so this same-tick TickTask recovers partialFluid, quarantine slots, and
                        // pendingRefunds.
                        dropSavedAfterRemove = false;
                        WeakReference<IGrid> gridRef = new WeakReference<>(grid);
                        List<WeakReference<VirtualIngredientSupplyMachine>> peerRefs = toWeakPeerRefs(gridPeers);
                        int tick = serverLevel.getServer().getTickCount();
                        serverLevel.getServer().tell(new TickTask(tick,
                                () -> finalizeNoDropRemovalRecovery(serverLevel, removalPos, securityKey, gridRef, peerRefs)));
                    }
        }

        patternCache.clear();
        clearDynamicBridgePatterns(false);
        missingScanner.clear();
        if (grid != null) {
            invalidateGridStorageCache();
            alertOtherGridSuppliers(grid);
        }
        IMachineLife.super.onMachineRemoved();
    }

    private void clearLiveDropTrackingFlagsOnly() {
        hasLiveDropSnapshot = false;
        liveDropSnapshotTick = Long.MIN_VALUE;
    }

    private void clearAllLiveDropTracking() {
        clearLiveDropTrackingFlagsOnly();
        partialFluidSavedToLiveDrop = false;
        refundsSavedToLiveDrop.clear();
        omittedQuarantineEntriesFromLiveDrop = List.of();
        omittedLegacySlotsFromLiveDrop = List.of();
    }

    private void finalizeNoDropRemovalRecovery(ServerLevel level, BlockPos pos, long securityKey,
                                               WeakReference<IGrid> gridRef,
                                               List<WeakReference<VirtualIngredientSupplyMachine>> peerRefs) {
        if (dropSavedAfterRemove) {
            return;
        }
        flushDeferredLoadOverflows(level);
        FluidStack partial = fluidIntakeStorage.getFluid();
        AEFluidKey partialKey = toPreservedFluidKey(partial);
        long partialAmt = partial.isEmpty() ? 0L : partial.getAmount();
        Map<AEKey, Long> reconciled = toJavaMap(pendingRefunds);
        if (VirtualIngredientRegistry.RemovalFluidReconciler.reconcileOnRemove(
                reconciled, partialKey, partialAmt, false, false, Map.of(), true)) {
            fluidIntakeStorage.setFluid(FluidStack.empty());
        }
        replacePendingRefundsFromMap(reconciled);

        List<CompoundTag> qEntries = registry.drainAllQuarantinedEntries();
        List<CompoundTag> qSlots = registry.drainAllQuarantinedLegacySlots();
        recoverQuarantineLists(level, pos, securityKey, qEntries, qSlots);
        recoverAllRemainingPendingRefunds(level, pos, securityKey, gridRef.get(), resolveWeakPeers(peerRefs));
    }

    private void recoverAllRemainingPendingRefunds(ServerLevel level, BlockPos pos, long securityKey,
                                                   @Nullable IGrid grid,
                                                   Collection<VirtualIngredientSupplyMachine> gridPeers) {
        if (pendingRefunds.isEmpty()) {
            return;
        }
        int stacksDropped = 0;
        var it = Object2LongMaps.fastIterator(pendingRefunds);
        while (it.hasNext()) {
            var entry = it.next();
            long amount = entry.getLongValue();
            if (amount <= 0L) {
                it.remove();
                continue;
            }
            if (entry.getKey() instanceof AEItemKey itemKey) {
                stacksDropped = dropOrEscrowItemKey(level, pos, securityKey, itemKey, amount, stacksDropped);
                it.remove();
            } else if (entry.getKey() instanceof AEFluidKey fluidKey) {
                recoverUnsavedFluid(level, pos, securityKey, grid, gridPeers, fluidKey, amount);
                it.remove();
            } else {
                it.remove();
            }
        }
        pendingRefunds.clear();
        pendingRefundBytes = 0L;
    }

    private void recoverQuarantineLists(ServerLevel level, BlockPos pos, long securityKey,
                                        List<CompoundTag> omittedEntries,
                                        List<CompoundTag> omittedLegacySlots) {
        if (omittedEntries.isEmpty() && omittedLegacySlots.isEmpty()) {
            return;
        }
        int stacksDropped = 0;
        double x = pos.getX() + 0.5;
        double y = pos.getY() + 0.5;
        double z = pos.getZ() + 0.5;
        VirtualSupplyRefundEscrowData escrow = null;

        for (CompoundTag slotTag : omittedLegacySlots) {
            if (slotTag == null || slotTag.isEmpty()) continue;
            ItemStack parsed = ItemStack.of(slotTag);
            if (!parsed.isEmpty() && stacksDropped < MAX_WORLD_DROP_STACKS) {
                Containers.dropItemStack(level, x, y, z, parsed);
                stacksDropped++;
            } else {
                if (escrow == null) escrow = VirtualSupplyRefundEscrowData.get(level);
                escrow.depositQuarantineTag(pos.asLong(), securityKey, true, slotTag);
            }
        }
        for (CompoundTag rawEntry : omittedEntries) {
            if (rawEntry == null || rawEntry.isEmpty()) continue;
            if (escrow == null) escrow = VirtualSupplyRefundEscrowData.get(level);
            escrow.depositQuarantineTag(pos.asLong(), securityKey, false, rawEntry);
        }
    }

    private long recoverUnsavedFluid(ServerLevel level, BlockPos origin, long securityKey,
                                     @Nullable IGrid grid,
                                     Collection<VirtualIngredientSupplyMachine> gridPeers,
                                     AEFluidKey fluidKey, long amount) {
        if (amount <= 0L || fluidKey == null || fluidKey.getFluid() == Fluids.EMPTY) {
            return 0L;
        }
        return VirtualIngredientRegistry.RemovalFluidReconciler.routeUnsavedFluid(
                amount,
                rem -> insertFluidIntoLiveGrid(grid, fluidKey, rem),
                rem -> pushFluidToPeerSuppliers(gridPeers, fluidKey, rem),
                rem -> rem - pushSingleFluidToNeighbors(level, origin, fluidKey, rem),
                rem -> {
                    boolean ok = VirtualSupplyRefundEscrowData.get(level)
                            .depositRefund(origin, securityKey, fluidKey, rem);
                    if (ok) {
                        GTLCore.LOGGER.info(
                                "Escrowed {} mB of un-flushed fluid '{}' at {} into world SavedData for recovery",
                                rem, fluidKey.getId(), origin);
                    }
                    return ok;
                });
    }

    private long insertFluidIntoLiveGrid(@Nullable IGrid grid, AEFluidKey fluidKey, long amount) {
        if (grid == null || amount <= 0L) return 0L;
        if (grid.getActiveMachines(VirtualIngredientSupplyMachine.class).isEmpty() &&
                grid.getStorageService() == null) {
            return 0L;
        }
        try {
            MEStorage storage = grid.getStorageService().getInventory();
            return storage == null ? 0L : storage.insert(fluidKey, amount, Actionable.MODULATE, actionSource);
        } catch (RuntimeException ignored) {
            return 0L;
        }
    }

    private long pushFluidToPeerSuppliers(Collection<VirtualIngredientSupplyMachine> peers,
                                          AEFluidKey fluidKey, long amount) {
        if (peers == null || peers.isEmpty() || amount <= 0L) return 0L;
        long remaining = amount;
        for (VirtualIngredientSupplyMachine peer : peers) {
            if (remaining <= 0L) break;
            if (peer == null || peer == this || peer.isInValid() || !peer.isOnline()) continue;
            long accepted = peer.acceptTransferredFluidRefund(fluidKey, remaining);
            remaining -= accepted;
        }
        return amount - remaining;
    }

    private long acceptTransferredFluidRefund(AEFluidKey fluidKey, long amount) {
        if (isRemote() || isInValid() || fluidKey == null || fluidKey.getFluid() == Fluids.EMPTY || amount <= 0L) {
            return 0L;
        }
        AEFluidKey safeKey = sanitizeFluidRefundKey(fluidKey);
        if (!admitPendingRefundBudget(safeKey)) {
            return 0L;
        }
        addPending(pendingRefunds, safeKey, amount);
        markDirty();
        alertGridTick();
        return amount;
    }

    private long pushSingleFluidToNeighbors(ServerLevel level, BlockPos origin, AEFluidKey fluidKey, long amount) {
        long remaining = amount;
        for (Direction dir : Direction.values()) {
            if (remaining <= 0L) break;
            BlockPos neighborPos = origin.relative(dir);
            if (MetaMachine.getMachine(level, neighborPos) instanceof VirtualIngredientSupplyMachine neighborSupplier) {
                if (neighborSupplier != this && !neighborSupplier.isInValid()) {
                    remaining -= neighborSupplier.acceptTransferredFluidRefund(fluidKey, remaining);
                }
                continue;
            }
            BlockEntity neighborBe = level.getBlockEntity(neighborPos);
            if (neighborBe == null) continue;
            IFluidHandler handler = neighborBe.getCapability(ForgeCapabilities.FLUID_HANDLER, dir.getOpposite())
                    .resolve().orElse(null);
            if (handler == null) continue;
            while (remaining > 0L) {
                int step = (int) Math.min(remaining, Integer.MAX_VALUE);
                int filled = handler.fill(fluidKey.toStack(step), IFluidHandler.FluidAction.EXECUTE);
                if (filled <= 0) break;
                remaining -= filled;
            }
        }
        return remaining;
    }

    private static int dropOrEscrowItemKey(ServerLevel level, BlockPos pos, long securityKey,
                                           AEItemKey itemKey, long amount,
                                           int alreadyDroppedStacks) {
        if (amount <= 0L) return alreadyDroppedStacks;
        int maxStack = Math.max(1, itemKey.getMaxStackSize());
        long remaining = amount;
        int dropped = alreadyDroppedStacks;
        double x = pos.getX() + 0.5;
        double y = pos.getY() + 0.5;
        double z = pos.getZ() + 0.5;
        while (remaining > 0L) {
            if (dropped >= MAX_WORLD_DROP_STACKS) {
                boolean escrowed = VirtualIngredientRegistry.isWithinEntryNbtCap(itemKey) &&
                        VirtualSupplyRefundEscrowData.get(level).depositRefund(pos, securityKey, itemKey, remaining);
                if (escrowed) {
                    GTLCore.LOGGER.info("Escrowed remaining {}x '{}' beyond {} world drop stacks at {}",
                            remaining, itemKey.getId(), MAX_WORLD_DROP_STACKS, pos);
                } else {
                    GTLCore.LOGGER.warn("Capped world refund drops at {} stacks; omitted {}x '{}' at {}",
                            MAX_WORLD_DROP_STACKS, remaining, itemKey.getId(), pos);
                }
                break;
            }
            int count = (int) Math.min(remaining, maxStack);
            Containers.dropItemStack(level, x, y, z, itemKey.toStack(count));
            remaining -= count;
            dropped++;
        }
        return dropped;
    }

    private List<VirtualIngredientSupplyMachine> collectOnlineGridPeers(@Nullable IGrid grid) {
        if (grid == null) return List.of();
        List<VirtualIngredientSupplyMachine> peers = new ArrayList<>();
        for (VirtualIngredientSupplyMachine m : grid.getActiveMachines(VirtualIngredientSupplyMachine.class)) {
            if (m != null && m != this && !m.isInValid() && m.isOnline()) {
                peers.add(m);
            }
        }
        return peers;
    }

    private static List<WeakReference<VirtualIngredientSupplyMachine>> toWeakPeerRefs(
                                                                                      List<VirtualIngredientSupplyMachine> peers) {
        if (peers.isEmpty()) return List.of();
        List<WeakReference<VirtualIngredientSupplyMachine>> refs = new ArrayList<>(peers.size());
        for (VirtualIngredientSupplyMachine peer : peers) {
            refs.add(new WeakReference<>(peer));
        }
        return refs;
    }

    private static List<VirtualIngredientSupplyMachine> resolveWeakPeers(
                                                                         List<WeakReference<VirtualIngredientSupplyMachine>> refs) {
        if (refs.isEmpty()) return List.of();
        List<VirtualIngredientSupplyMachine> out = new ArrayList<>(refs.size());
        for (WeakReference<VirtualIngredientSupplyMachine> ref : refs) {
            VirtualIngredientSupplyMachine peer = ref.get();
            if (peer != null && !peer.isInValid()) {
                out.add(peer);
            }
        }
        return out;
    }

    private static Map<AEKey, Long> toJavaMap(Object2LongMap<AEKey> source) {
        if (source.isEmpty()) return new LinkedHashMap<>();
        Map<AEKey, Long> map = new LinkedHashMap<>(source.size());
        for (var e : Object2LongMaps.fastIterable(source)) {
            if (e.getLongValue() > 0L) {
                map.put(e.getKey(), e.getLongValue());
            }
        }
        return map;
    }

    private void replacePendingRefundsFromMap(Map<AEKey, Long> source) {
        pendingRefunds.clear();
        pendingRefundBytes = 0L;
        for (Map.Entry<AEKey, Long> e : source.entrySet()) {
            if (e.getKey() != null && e.getValue() != null && e.getValue() > 0L) {
                enqueueSafeRefund(e.getKey(), e.getValue());
            }
        }
    }

    private void flushDeferredLoadOverflows(ServerLevel serverLevel) {
        if (deferredWorldItemSpills.isEmpty() && deferredFluidEscrowSpills.isEmpty() &&
                !registry.hasOverflowSpills()) {
            return;
        }
        BlockPos pos = getPos();
        IGrid grid = getMainNode().getGrid();
        long securityKey = refreshAndGetSecurityKey(grid);
        if (!deferredWorldItemSpills.isEmpty()) {
            int dropped = 0;
            for (DeferredItemSpill spill : deferredWorldItemSpills) {
                dropped = dropOrEscrowItemKey(serverLevel, pos, securityKey, spill.key(), spill.amount(), dropped);
            }
            deferredWorldItemSpills.clear();
        }
        if (!deferredFluidEscrowSpills.isEmpty()) {
            List<VirtualIngredientSupplyMachine> peers = collectOnlineGridPeers(grid);
            for (DeferredFluidSpill spill : deferredFluidEscrowSpills) {
                recoverUnsavedFluid(serverLevel, pos, securityKey, grid, peers, spill.key(), spill.amount());
            }
            deferredFluidEscrowSpills.clear();
        }
        List<CompoundTag> overflowSlots = registry.drainOverflowLegacySlotSpills();
        List<CompoundTag> overflowEntries = registry.drainOverflowQuarantineEntrySpills();
        if (!overflowSlots.isEmpty() || !overflowEntries.isEmpty()) {
            recoverQuarantineLists(serverLevel, pos, securityKey, overflowEntries, overflowSlots);
        }
    }

    private void reclaimPositionEscrowIfPresent(ServerLevel serverLevel) {
        if (positionEscrowClaimed) return;
        positionEscrowClaimed = true;
        VirtualSupplyRefundEscrowData escrow = VirtualSupplyRefundEscrowData.get(serverLevel);
        if (escrow.isEmpty()) return;
        long posLong = getPos().asLong();
        long securityKey = refreshAndGetSecurityKey(getMainNode().getGrid());
        boolean changed = false;

        long claimedRefunds = escrow.reclaimPositionRawRefunds(posLong, securityKey, MAX_PENDING_MAP_KEYS,
                (keyTag, amount) -> {
                    AEKey key = AEKey.fromTagGeneric(keyTag);
                    if (key == null || VirtualIngredientRegistry.isVirtualWrapperKey(key)) {
                        return 0L;
                    }
                    if (!pendingRefunds.containsKey(key) && pendingRefunds.size() >= MAX_PENDING_MAP_KEYS) {
                        return 0L;
                    }
                    enqueueSafeRefund(key, amount);
                    return amount;
                });
        if (claimedRefunds > 0L) {
            changed = true;
        }

        int freeQ = Math.max(0, VirtualIngredientRegistry.MAX_QUARANTINE_ENTRIES -
                (registry.quarantinedEntriesView().size() + registry.quarantinedLegacySlotsView().size()));
        if (freeQ > 0) {
            List<VirtualSupplyRefundEscrowData.QuarantineRecord> claimedQ = escrow.claimQuarantineForPosition(
                    posLong, securityKey, freeQ);
            for (VirtualSupplyRefundEscrowData.QuarantineRecord rec : claimedQ) {
                if (!registry.admitReclaimedQuarantineTag(rec.legacySlot(), rec.rawTag())) {
                    escrow.depositQuarantineTag(posLong, rec.securityKey(), rec.legacySlot(), rec.rawTag());
                } else {
                    changed = true;
                }
            }
        }
        if (changed) {
            markDirty();
            alertGridTick();
        }
    }

    private long resolveGridSecurityKey(@Nullable IGrid grid) {
        IGridNode selfNode = getMainNode().getNode();
        if (selfNode != null) {
            UUID selfUuid = selfNode.getOwningPlayerProfileId();
            if (selfUuid != null) {
                return VirtualSupplyRefundEscrowData.securityKeyForUuid(selfUuid);
            }
            int selfId = selfNode.getOwningPlayerId();
            if (selfId >= 0) {
                return VirtualSupplyRefundEscrowData.securityKeyForPlayerId(selfId);
            }
        }
        if (grid != null) {
            UUID minUuid = null;
            int minPlayerId = Integer.MAX_VALUE;
            for (IGridNode node : grid.getNodes()) {
                if (node == null) continue;
                UUID nodeUuid = node.getOwningPlayerProfileId();
                if (nodeUuid != null && (minUuid == null || nodeUuid.compareTo(minUuid) < 0)) {
                    minUuid = nodeUuid;
                }
                int nodeId = node.getOwningPlayerId();
                if (nodeId >= 0 && nodeId < minPlayerId) {
                    minPlayerId = nodeId;
                }
            }
            if (minUuid != null) {
                return VirtualSupplyRefundEscrowData.securityKeyForUuid(minUuid);
            }
            if (minPlayerId != Integer.MAX_VALUE) {
                return VirtualSupplyRefundEscrowData.securityKeyForPlayerId(minPlayerId);
            }
        }
        return ownerSecurityKey;
    }

    /**
     * Returns the cached security key, resolving from the self node / grid only when ownership is unknown, the grid
     * state changed, or a periodic retry window elapses. Keeps per-tick callers O(1) instead of scanning every grid
     * node on each tick.
     */
    private long refreshAndGetSecurityKey(@Nullable IGrid grid) {
        if (!securityKeyDirty && ownerSecurityKey != VirtualSupplyRefundEscrowData.UNOWNED_SECURITY_KEY) {
            return ownerSecurityKey;
        }
        long now = currentServerTick();
        if (!securityKeyDirty && lastSecurityKeyResolveTick != Long.MIN_VALUE &&
                now >= lastSecurityKeyResolveTick &&
                now - lastSecurityKeyResolveTick < SECURITY_KEY_RESOLVE_RETRY_TICKS) {
            return ownerSecurityKey;
        }
        lastSecurityKeyResolveTick = now;
        long resolved = resolveGridSecurityKey(grid);
        securityKeyDirty = false;
        if (resolved != VirtualSupplyRefundEscrowData.UNOWNED_SECURITY_KEY &&
                resolved != ownerSecurityKey) {
            ownerSecurityKey = resolved;
            positionEscrowClaimed = false;
            markDirty();
        }
        return ownerSecurityKey;
    }

    private long currentServerTick() {
        Level level = getLevel();
        if (level instanceof ServerLevel serverLevel) {
            return serverLevel.getServer().getTickCount();
        }
        return level == null ? 0L : level.getGameTime();
    }

    @Override
    public void onMainNodeStateChanged(IGridNodeListener.@NotNull State reason) {
        IGridConnectedMachine.super.onMainNodeStateChanged(reason);
        boolean nowOnline = getMainNode().isOnline();
        setOnline(nowOnline);
        syncStorageMountState();
        patternsDirty = true;
        missingScanner.invalidate();
        securityKeyDirty = true;
        IGrid grid = getMainNode().getGrid();
        if (grid != null) {
            refreshAndGetSecurityKey(grid);
            refundPartialFluidIfSealedOnGrid();
        }
        if (nowOnline) {
            alertAllGridSuppliers();
        } else {
            clearDynamicBridgePatterns(false);
            if (grid != null) {
                alertOtherGridSuppliers(grid);
            }
        }
    }

    private void syncStorageMountState() {
        boolean nowOnline = getMainNode().isOnline();
        if (nowOnline != lastMountedOnline && getMainNode().isReady()) {
            lastMountedOnline = nowOnline;
            IStorageProvider.requestUpdate(getMainNode());
        }
    }

    // ==================== External IO.IN Automation Handlers ====================

    private final class ExternalItemSealTransfer extends ItemStackTransfer {

        ExternalItemSealTransfer() {
            super(1);
        }

        @Override
        public int getSlotLimit(int slot) {
            return 1;
        }

        @Override
        public boolean isItemValid(int slot, @NotNull ItemStack stack) {
            return slot == 0 && canAcceptExternalItem(stack);
        }

        @Override
        public @NotNull ItemStack insertItem(int slot, @NotNull ItemStack stack, boolean simulate,
                                             boolean notifyChanges) {
            if (slot != 0 || stack.isEmpty() || !canAcceptExternalItem(stack)) {
                return stack;
            }
            ItemStack remainder = stack.getCount() <= 1 ? ItemStack.EMPTY : stack.copyWithCount(stack.getCount() - 1);
            if (!simulate && !isRemote()) {
                AEKey payload = VirtualIngredientRegistry.extractSealablePayload(stack);
                if (payload == null || !sealPayloadInternal(payload)) {
                    return stack;
                }
            }
            return remainder;
        }

        @Override
        public @NotNull ItemStack extractItem(int slot, int amount, boolean simulate, boolean notifyChanges) {
            return ItemStack.EMPTY;
        }
    }

    private final class ExternalFluidSealStorage extends FluidStorage {

        ExternalFluidSealStorage() {
            super(FLUID_SEAL_AMOUNT);
        }

        @Override
        public boolean supportsDrain(int tank) {
            return false;
        }

        @Override
        public boolean isFluidValid(FluidStack stack) {
            return canAcceptExternalFluid(stack);
        }

        @Override
        public long fill(int tank, FluidStack resource, boolean simulate, boolean notifyChanges) {
            if (tank != 0 || resource == null || resource.isEmpty() || !canAcceptExternalFluid(resource)) return 0L;

            // Preserve fluid NBT while buffering < 1000 mB so any pre-seal refund retains full fluid NBT, while
            // sealing at 1000 mB still canonicalizes to the tagless catalyst AEFluidKey.
            long filled = super.fill(tank, resource, simulate, notifyChanges);
            if (!simulate && filled > 0L && !isRemote()) {
                FluidStack current = getFluid();
                if (!current.isEmpty() && current.getAmount() >= FLUID_SEAL_AMOUNT) {
                    AEFluidKey canonicalFluid = AEFluidKey.of(current.getFluid());
                    AEFluidKey preservedKey = toPreservedFluidKey(current);
                    long bufferedAmount = current.getAmount();
                    setFluid(FluidStack.empty());
                    if (!sealPayloadInternal(canonicalFluid) && preservedKey != null && bufferedAmount > 0L) {
                        enqueueSafeRefund(preservedKey, bufferedAmount);
                        alertGridTick();
                        markDirty();
                    }
                } else {
                    markDirty();
                }
            }
            return filled;
        }

        @Override
        public @NotNull FluidStack drain(int tank, FluidStack resource, boolean simulate, boolean notifyChanges) {
            return FluidStack.empty();
        }
    }

    private boolean canAcceptExternalItem(ItemStack stack) {
        if (stack.isEmpty()) return false;
        AEKey payload = VirtualIngredientRegistry.extractSealablePayload(stack);
        return payload != null && !isSealedOnGrid(payload) && registry.canSeal(payload);
    }

    private boolean canAcceptExternalFluid(FluidStack stack) {
        if (stack == null || stack.isEmpty() || stack.getFluid() == Fluids.EMPTY) return false;
        CompoundTag fluidTag = stack.getTag();
        if (fluidTag != null && fluidTag.sizeInBytes() > VirtualIngredientRegistry.MAX_ENTRY_NBT_BYTES) {
            return false;
        }
        AEFluidKey fluidKey = AEFluidKey.of(stack.getFluid());
        if (isSealedOnGrid(fluidKey) || !registry.canSeal(fluidKey)) return false;
        FluidStack current = fluidIntakeStorage.getFluid();
        return current.isEmpty() || current.isFluidEqual(stack);
    }

    @Nullable
    private static AEFluidKey toPreservedFluidKey(FluidStack stack) {
        if (stack == null || stack.isEmpty() || stack.getFluid() == Fluids.EMPTY) return null;
        CompoundTag tag = stack.getTag();
        return AEFluidKey.of(stack.getFluid(), tag == null || tag.isEmpty() ? null : tag);
    }

    private void refundPartialFluidIfSealedOnGrid() {
        if (isRemote()) return;
        FluidStack partial = fluidIntakeStorage.getFluid();
        if (partial.isEmpty() || partial.getFluid() == Fluids.EMPTY) return;
        AEFluidKey canonicalFluid = AEFluidKey.of(partial.getFluid());
        if (!isSealedOnGrid(canonicalFluid)) return;
        long partialAmount = partial.getAmount();
        AEFluidKey refundKey = toPreservedFluidKey(partial);
        fluidIntakeStorage.setFluid(FluidStack.empty());
        if (partialAmount > 0L && refundKey != null) {
            enqueueSafeRefund(refundKey, partialAmount);
        }
        markDirty();
        alertGridTick();
    }

    // ==================== Sealing, Destruction & GUI Intake ====================

    private boolean sealPayloadInternal(AEKey rawPayload) {
        if (VirtualIngredientRegistry.isVirtualWrapperKey(rawPayload)) {
            return false;
        }
        AEKey canonical = VirtualIngredientRegistry.canonicalPayload(rawPayload);
        if (canonical == null || isSealedOnGrid(canonical)) {
            return false;
        }
        if (!registry.seal(canonical)) {
            return false;
        }
        publishSealedKey(canonical, false);
        if (!fluidIntakeStorage.getFluid().isEmpty()) {
            refundPartialFluidIfSealedOnGrid();
        }
        scheduleGridNotification();
        return true;
    }

    private void scheduleGridNotification() {
        gridNotifyPending = true;
        patternsDirty = true;
        missingScanner.invalidate();
        markDirty();
        alertGridTick();
        IGrid grid = getMainNode().getGrid();
        if (grid != null) {
            alertOtherGridSuppliers(grid);
        }
    }

    private void flushPendingGridNotification() {
        if (!gridNotifyPending) {
            return;
        }
        gridNotifyPending = false;
        invalidateGridStorageCache();
        alertAllGridSuppliers();
    }

    /**
     * Pure read-only admission check matching {@link #trySealFromGuiStack(ItemStack)} without mutating the registry or
     * draining fluid containers, used by {@code SlotWidget.canMergeSlot} and {@code intake.isItemValid} so Shift-click
     * transfers at most 1 sealable item and rejects already-sealed or invalid stacks immediately.
     */
    private boolean canSealFromGuiStack(ItemStack input) {
        if (input == null || input.isEmpty() || VirtualIngredientRegistry.isPersistedSupplyMachineStack(input)) {
            return false;
        }
        if (GTLItems.VIRTUAL_INGREDIENT.isIn(input)) {
            AEKey payload = VirtualIngredientRegistry.extractSealablePayload(input);
            return payload != null && !isSealedOnGrid(payload) && registry.canSeal(payload);
        }
        ItemStack single = input.copyWithCount(1);
        var fluidHandlerOpt = FluidUtil.getFluidHandler(single).resolve();
        if (fluidHandlerOpt.isPresent()) {
            IFluidHandlerItem handler = fluidHandlerOpt.get();
            net.minecraftforge.fluids.FluidStack contained = findFirstNonEmptyFluid(handler);
            if (!contained.isEmpty()) {
                AEFluidKey fluidKey = AEFluidKey.of(contained.getFluid());
                if (isSealedOnGrid(fluidKey) || !registry.canSeal(fluidKey)) {
                    return false;
                }
                int bucketMb = (int) FLUID_SEAL_AMOUNT;
                net.minecraftforge.fluids.FluidStack toDrain = new net.minecraftforge.fluids.FluidStack(
                        contained.getFluid(), bucketMb, contained.getTag());
                return handler.drain(toDrain, IFluidHandler.FluidAction.SIMULATE).getAmount() >= bucketMb;
            }
        }
        AEItemKey itemKey = AEItemKey.of(single);
        return VirtualIngredientRegistry.isWithinEntryNbtCap(itemKey) &&
                !isSealedOnGrid(itemKey) && registry.canSeal(itemKey);
    }

    /**
     * Attempts to seal a raw item, bound {@code gtlcore:virtual_ingredient}, or filled fluid container (draining
     * {@code 1000 mB} and returning the emptied container) dropped into the GUI intake slot.
     */
    private GuiSealOutcome trySealFromGuiStack(ItemStack input) {
        if (input == null || input.isEmpty()) {
            return new GuiSealOutcome(SealResult.INVALID, ItemStack.EMPTY, null);
        }
        if (VirtualIngredientRegistry.isPersistedSupplyMachineStack(input)) {
            return new GuiSealOutcome(SealResult.INVALID, input, null);
        }

        // 1. Bound virtual ingredient wrapper.
        if (GTLItems.VIRTUAL_INGREDIENT.isIn(input)) {
            AEKey payload = VirtualIngredientRegistry.extractSealablePayload(input);
            if (payload == null) {
                return new GuiSealOutcome(SealResult.INVALID, input, null);
            }
            if (isSealedOnGrid(payload)) {
                return new GuiSealOutcome(SealResult.ALREADY_SEALED, input, payload);
            }
            if (!registry.canSeal(payload)) {
                return new GuiSealOutcome(SealResult.INVALID, input, null);
            }
            if (sealPayloadInternal(payload)) {
                ItemStack remainder = input.getCount() <= 1 ? ItemStack.EMPTY :
                        input.copyWithCount(input.getCount() - 1);
                return new GuiSealOutcome(SealResult.SEALED, remainder, payload);
            }
            return isSealedOnGrid(payload) ?
                    new GuiSealOutcome(SealResult.ALREADY_SEALED, input, payload) :
                    new GuiSealOutcome(SealResult.INVALID, input, null);
        }

        // 2. Filled fluid container (bucket, GT cell, portable fluid cell): drain 1000 mB and return empty container.
        ItemStack single = input.copyWithCount(1);
        var fluidHandlerOpt = FluidUtil.getFluidHandler(single).resolve();
        if (fluidHandlerOpt.isPresent()) {
            IFluidHandlerItem handler = fluidHandlerOpt.get();
            net.minecraftforge.fluids.FluidStack contained = findFirstNonEmptyFluid(handler);
            if (!contained.isEmpty()) {
                AEFluidKey fluidKey = AEFluidKey.of(contained.getFluid());
                if (isSealedOnGrid(fluidKey)) {
                    return new GuiSealOutcome(SealResult.ALREADY_SEALED, input, fluidKey);
                }
                if (!registry.canSeal(fluidKey)) {
                    return new GuiSealOutcome(SealResult.INVALID, input, null);
                }
                int bucketMb = (int) FLUID_SEAL_AMOUNT;
                net.minecraftforge.fluids.FluidStack toDrain = new net.minecraftforge.fluids.FluidStack(
                        contained.getFluid(), bucketMb, contained.getTag());
                net.minecraftforge.fluids.FluidStack simDrained = handler.drain(toDrain,
                        IFluidHandler.FluidAction.SIMULATE);
                if (simDrained.getAmount() < bucketMb) {
                    return new GuiSealOutcome(SealResult.INSUFFICIENT_FLUID, input, fluidKey);
                }
                net.minecraftforge.fluids.FluidStack drained = handler.drain(toDrain,
                        IFluidHandler.FluidAction.EXECUTE);
                if (drained.getAmount() < bucketMb) {
                    return new GuiSealOutcome(SealResult.INSUFFICIENT_FLUID, input, fluidKey);
                }
                if (sealPayloadInternal(fluidKey)) {
                    ItemStack emptiedContainer = handler.getContainer();
                    return new GuiSealOutcome(SealResult.SEALED, emptiedContainer, fluidKey);
                }
                return isSealedOnGrid(fluidKey) ?
                        new GuiSealOutcome(SealResult.ALREADY_SEALED, input, fluidKey) :
                        new GuiSealOutcome(SealResult.INVALID, input, null);
            }
        }

        // 3. Regular raw item.
        AEItemKey itemKey = AEItemKey.of(single);
        if (!VirtualIngredientRegistry.isWithinEntryNbtCap(itemKey)) {
            return new GuiSealOutcome(SealResult.INVALID, input, null);
        }
        if (isSealedOnGrid(itemKey)) {
            return new GuiSealOutcome(SealResult.ALREADY_SEALED, input, itemKey);
        }
        if (!registry.canSeal(itemKey)) {
            return new GuiSealOutcome(SealResult.INVALID, input, null);
        }
        if (sealPayloadInternal(itemKey)) {
            ItemStack remainder = input.getCount() <= 1 ? ItemStack.EMPTY :
                    input.copyWithCount(input.getCount() - 1);
            return new GuiSealOutcome(SealResult.SEALED, remainder, itemKey);
        }
        return isSealedOnGrid(itemKey) ?
                new GuiSealOutcome(SealResult.ALREADY_SEALED, input, itemKey) :
                new GuiSealOutcome(SealResult.INVALID, input, null);
    }

    private static net.minecraftforge.fluids.FluidStack findFirstNonEmptyFluid(IFluidHandlerItem handler) {
        for (int i = 0; i < handler.getTanks(); i++) {
            net.minecraftforge.fluids.FluidStack stack = handler.getFluidInTank(i);
            if (!stack.isEmpty() && stack.getFluid() != Fluids.EMPTY) {
                return stack;
            }
        }
        return net.minecraftforge.fluids.FluidStack.EMPTY;
    }

    /**
     * Creates a 1-slot GUI intake {@link ItemStackTransfer} with {@code slotLimit = 1}.
     * <p>
     * Both accepted (emptied fluid container) and rejected remainders are immediately returned to {@code player}'s
     * inventory and slot 0 is ALWAYS kept {@link ItemStack#EMPTY} so LDLib {@code SlotWidget.getMaxStackSize} can
     * never restore a previously rejected item into {@code setStackInSlot}.
     */
    private ItemStackTransfer createGuiIntakeTransfer(Player player) {
        return new ItemStackTransfer(1) {

            @Override
            public int getSlotLimit(int slot) {
                return 1;
            }

            @Override
            public boolean isItemValid(int slot, @NotNull ItemStack stack) {
                if (slot != 0 || stack.isEmpty() || VirtualIngredientRegistry.isPersistedSupplyMachineStack(stack)) {
                    return false;
                }
                return isRemote() || canSealFromGuiStack(stack);
            }

            @Override
            public void setStackInSlot(int slot, @NotNull ItemStack stack) {
                if (slot != 0 || stack.isEmpty() || isRemote()) {
                    super.setStackInSlot(slot, ItemStack.EMPTY);
                    return;
                }
                ItemStack single = stack.getCount() > 1 ? stack.copyWithCount(1) : stack;
                ItemStack extras = stack.getCount() > 1 ? stack.copyWithCount(stack.getCount() - 1) : ItemStack.EMPTY;
                GuiSealOutcome outcome = trySealFromGuiStack(single);
                if (!outcome.remainder().isEmpty()) {
                    player.getInventory().placeItemBackInInventory(outcome.remainder());
                }
                if (!extras.isEmpty()) {
                    player.getInventory().placeItemBackInInventory(extras);
                }
                super.setStackInSlot(0, ItemStack.EMPTY);
            }
        };
    }

    // ==================== Grid Coordination & Queries ====================

    private boolean isSealedOnGrid(@Nullable AEKey payload) {
        return isSealedOnGrid(getMainNode().getGrid(), payload);
    }

    private boolean isSealedOnGrid(@Nullable IGrid grid, @Nullable AEKey payload) {
        AEKey canonical = VirtualIngredientRegistry.canonicalPayload(payload);
        if (canonical == null) return false;
        if (registry.contains(canonical)) return true;
        if (grid == null) return false;
        for (VirtualIngredientSupplyMachine machine : grid.getActiveMachines(VirtualIngredientSupplyMachine.class)) {
            if (machine != null && machine != this && machine.registry.contains(canonical)) {
                return true;
            }
        }
        return false;
    }

    private static List<VirtualIngredientSupplyMachine> collectOrderedBridgeSuppliers(@Nullable IGrid grid) {
        if (grid == null) return List.of();
        List<OrderedBridgeSupplier> entries = new ArrayList<>();
        for (VirtualIngredientSupplyMachine m : grid.getActiveMachines(VirtualIngredientSupplyMachine.class)) {
            if (m != null && !m.isInValid() && m.isOnline() && m.getMainNode().isOnline() && m.autoBridgeEnabled) {
                entries.add(new OrderedBridgeSupplier(m, VirtualIngredientRegistry.nodePos(m.getLevel(), m.getPos())));
            }
        }
        if (entries.isEmpty()) return List.of();
        entries.sort(Comparator.comparing(OrderedBridgeSupplier::pos));
        List<VirtualIngredientSupplyMachine> ordered = new ArrayList<>(entries.size());
        for (OrderedBridgeSupplier entry : entries) {
            ordered.add(entry.machine());
        }
        return ordered;
    }

    public int getSealedTotalCount() {
        return registry.size();
    }

    public int getSealedItemCount() {
        return registry.itemCount();
    }

    public int getSealedFluidCount() {
        return registry.fluidCount();
    }

    public void copySealedPageInto(int startIndex, int maxCount, Collection<AEKey> out) {
        registry.copySealedPageInto(startIndex, maxCount, out);
    }

    public void copySealedPayloadsInto(Collection<AEKey> out) {
        registry.copyAllSealedInto(out);
    }

    public long getSealedRevision() {
        return registry.revision();
    }

    public boolean isAutoBridgeEnabled() {
        return autoBridgeEnabled;
    }

    private void setAutoBridgeEnabled(boolean enabled) {
        if (this.autoBridgeEnabled == enabled) return;
        this.autoBridgeEnabled = enabled;
        patternsDirty = true;
        missingScanner.invalidate();
        if (!isRemote()) {
            alertAllGridSuppliers();
            markDirty();
        }
    }

    private boolean isGraphEngineActive() {
        return CraftingEngineRouter.useGraph();
    }

    private boolean isServerAutoBridgeConfigEnabled() {
        return ConfigHolder.INSTANCE == null || ConfigHolder.INSTANCE.ae.enableVirtualIngredientAutoBridge;
    }

    private boolean isElectedBridgeLeader() {
        IGrid grid = getMainNode().getGrid();
        if (grid == null || !isOnline()) return false;
        List<VirtualIngredientRegistry.ElectionCandidate<VirtualIngredientSupplyMachine>> candidates = new ArrayList<>();
        for (VirtualIngredientSupplyMachine m : grid.getActiveMachines(VirtualIngredientSupplyMachine.class)) {
            if (m == null) continue;
            boolean eligible = m.isOnline() && m.autoBridgeEnabled;
            candidates.add(new VirtualIngredientRegistry.ElectionCandidate<>(
                    m, VirtualIngredientRegistry.nodePos(m.getLevel(), m.getPos()), eligible));
        }
        return VirtualIngredientRegistry.electLeader(candidates) == this;
    }

    private boolean isDynamicBridgeActive() {
        return isServerAutoBridgeConfigEnabled() && isGraphEngineActive() &&
                autoBridgeEnabled && isOnline() && isElectedBridgeLeader();
    }

    // ==================== Published MEStorage Incremental & Bulk Maintenance ====================

    private void publishSealedKey(AEKey canonical, boolean invalidateMeCache) {
        AEItemKey wrapper = VirtualIngredientRegistry.toSealedWrapperKey(canonical);
        if (wrapper != null) {
            published.put(wrapper, PUBLISHED_AMOUNT);
            dirty = true;
            if (cachedStacks != null) cachedStacks.clear();
            if (invalidateMeCache) {
                invalidateGridStorageCache();
            }
        }
    }

    private void rebuildPublishedKeys(boolean invalidateMeCache) {
        published.clear();
        for (AEItemKey itemKey : registry.sealedItems()) {
            AEItemKey wrapper = VirtualIngredientRegistry.toSealedWrapperKey(itemKey);
            if (wrapper != null) {
                published.put(wrapper, PUBLISHED_AMOUNT);
            }
        }
        for (AEFluidKey fluidKey : registry.sealedFluids()) {
            AEItemKey wrapper = VirtualIngredientRegistry.toSealedWrapperKey(fluidKey);
            if (wrapper != null) {
                published.put(wrapper, PUBLISHED_AMOUNT);
            }
        }
        dirty = true;
        if (cachedStacks != null) cachedStacks.clear();
        if (invalidateMeCache) {
            invalidateGridStorageCache();
        }
    }

    private void invalidateGridStorageCache() {
        IGrid grid = getMainNode().getGrid();
        if (grid != null) {
            IStorageService storageService = grid.getStorageService();
            storageService.invalidateCache();
        }
    }

    // ==================== AE2 MEStorage & IStorageProvider ====================

    @Override
    public void mountInventories(IStorageMounts storageMounts) {
        boolean online = getMainNode().isOnline();
        lastMountedOnline = online;
        if (!online) {
            return;
        }
        // Priority one below CraftingServiceStorage (Integer.MAX_VALUE) so CPU deliveries intercept before absorption.
        storageMounts.mount(this, Integer.MAX_VALUE - 1);
    }

    @Override
    public boolean isPreferredStorageFor(AEKey what, IActionSource source) {
        return what instanceof AEItemKey itemKey && isOwnWrapper(itemKey);
    }

    @Override
    public long insert(AEKey what, long amount, Actionable mode, IActionSource source) {
        if (amount <= 0 || !(what instanceof AEItemKey itemKey) || !isOwnWrapper(itemKey)) return 0;
        return amount;
    }

    private static boolean isOwnWrapper(AEItemKey itemKey) {
        ItemStack stack = itemKey.getReadOnlyStack();
        return GTLItems.VIRTUAL_INGREDIENT.isIn(stack) && VirtualIngredientBehavior.isMarked(stack);
    }

    @Override
    public long extract(AEKey what, long amount, Actionable mode, IActionSource source) {
        // Never decrements: wrappers are tokens, and the payload is not reachable from here.
        if (amount <= 0 || !(what instanceof AEItemKey itemKey) || !isOwnWrapper(itemKey)) return 0;
        if (published.containsKey(what)) return amount;
        // Old patterns or manually configured wrappers can retain empty item/fluid UI tags and different payload
        // counts. Accept the same sealed payload; preserve the payload's own NBT, and never supply an editable wrapper.
        ItemStack canonical = VirtualIngredientBehavior.canonicalStack(itemKey.getReadOnlyStack());
        return !canonical.isEmpty() && published.containsKey(AEItemKey.of(canonical)) ? amount : 0;
    }

    @Override
    public void getAvailableStacks(KeyCounter out) {
        for (var entry : Object2LongMaps.fastIterable(published)) {
            out.add(entry.getKey(), entry.getLongValue());
        }
    }

    @Override
    public KeyCounter getAvailableStacks() {
        if (cachedStacks == null) {
            cachedStacks = new KeyCounter();
            dirty = true;
        }
        if (dirty) {
            cachedStacks.clear();
            getAvailableStacks(cachedStacks);
            cachedStacks.removeEmptySubmaps();
            dirty = false;
        }
        return cachedStacks;
    }

    @Override
    public Component getDescription() {
        return Component.translatable(getBlockState().getBlock().getDescriptionId());
    }

    // ==================== AE2 ICraftingProvider (GRAPH On-Demand Bridge) ====================

    @Override
    public List<IPatternDetails> getAvailablePatterns() {
        return isDynamicBridgeActive() ? publishedPatterns : List.of();
    }

    @Override
    public boolean isBusy() {
        return !isDynamicBridgeActive();
    }

    @Override
    public boolean pushPattern(IPatternDetails patternDetails, KeyCounter[] inputHolder) {
        if (isRemote() || patternDetails == null || inputHolder == null || inputHolder.length == 0) {
            return false;
        }
        GraphCpuController controller = GraphDispatchContext.controller();
        if (controller == null || !isDynamicBridgeActive()) {
            return false;
        }
        IGrid grid = getMainNode().getGrid();
        if (grid == null || !isOnline() || !getMainNode().isOnline() || !autoBridgeEnabled) {
            return false;
        }
        AEKey payload = activePatternToPayload.get(patternDetails);
        if (payload == null) {
            if (!VirtualSupplyPatternHelper.isVirtualSupplyPattern(patternDetails)) {
                return false;
            }
            var primary = patternDetails.getPrimaryOutput();
            payload = primary == null ? null : VirtualIngredientRegistry.unwrapVirtualToken(primary.what());
            if (payload == null) return false;
        }
        payload = VirtualIngredientRegistry.canonicalPayload(payload);
        if (payload == null) {
            return false;
        }

        long required = VirtualSupplyPatternHelper.requiredInputAmount(payload);
        long delivered = countDeliveredInput(inputHolder, payload);
        if (delivered < required) {
            return false;
        }

        AEItemKey wrapperKey = VirtualIngredientRegistry.toSealedWrapperKey(payload);
        if (wrapperKey == null || !controller.canAcceptVirtualBridgeReturn(wrapperKey, 1L)) {
            return false;
        }

        ServerLevel serverLevel = getLevel() instanceof ServerLevel sl ? sl : null;
        VirtualIngredientRegistry.PushDecision decision = bridgeCoordinator.resolvePush(isSealedOnGrid(grid, payload));
        if (decision == VirtualIngredientRegistry.PushDecision.ALREADY_SEALED_REFUND_AND_RETURN) {
            if (!controller.acceptOrDeferVirtualBridgeReturn(serverLevel, wrapperKey, 1L)) {
                return false;
            }
            refundDeliveredInput(inputHolder, payload, delivered);
        } else {
            boolean sealed = this.registry.canSeal(payload) && this.sealPayloadInternal(payload);
            boolean duplicateRace = false;
            if (!sealed) {
                if (isSealedOnGrid(grid, payload)) {
                    duplicateRace = true;
                } else {
                    for (VirtualIngredientSupplyMachine peer : collectOrderedBridgeSuppliers(grid)) {
                        if (peer == this) continue;
                        if (isSealedOnGrid(grid, payload)) {
                            duplicateRace = true;
                            break;
                        }
                        if (peer.registry.canSeal(payload) && peer.sealPayloadInternal(payload)) {
                            sealed = true;
                            break;
                        }
                    }
                    if (!sealed && !duplicateRace && isSealedOnGrid(grid, payload)) {
                        duplicateRace = true;
                    }
                }
            }
            if (!sealed && !duplicateRace) {
                // Every eligible supplier on the grid is at capacity: reject with 0 side effects.
                patternsDirty = true;
                missingScanner.invalidate();
                alertGridTick();
                return false;
            }
            if (!controller.acceptOrDeferVirtualBridgeReturn(serverLevel, wrapperKey, 1L)) {
                return false;
            }
            if (duplicateRace) {
                refundDeliveredInput(inputHolder, payload, delivered);
            } else if (delivered > required) {
                refundDeliveredInput(inputHolder, payload, delivered - required);
            }
        }

        patternsDirty = true;
        missingScanner.invalidate();
        alertGridTick();
        markDirty();
        return true;
    }

    private void refundDeliveredInput(KeyCounter[] inputHolder, AEKey expectedPayload, long amountToRefund) {
        if (amountToRefund <= 0L) return;
        long remaining = amountToRefund;
        for (KeyCounter counter : inputHolder) {
            if (counter == null) continue;
            for (var entry : counter) {
                if (remaining <= 0L) return;
                long value = entry.getLongValue();
                if (value <= 0L) continue;
                AEKey canonical = VirtualIngredientRegistry.canonicalPayload(entry.getKey());
                if (expectedPayload.equals(canonical)) {
                    long take = Math.min(remaining, value);
                    enqueueSafeRefund(entry.getKey(), take);
                    remaining -= take;
                }
            }
        }
        if (remaining > 0L) {
            enqueueSafeRefund(expectedPayload, remaining);
        }
    }

    private static long countDeliveredInput(KeyCounter[] inputHolder, AEKey expectedPayload) {
        long total = 0L;
        for (KeyCounter counter : inputHolder) {
            if (counter == null) continue;
            for (var entry : counter) {
                if (entry.getLongValue() <= 0L) continue;
                AEKey canonical = VirtualIngredientRegistry.canonicalPayload(entry.getKey());
                if (expectedPayload.equals(canonical)) {
                    total += entry.getLongValue();
                }
            }
        }
        return total;
    }

    private AEFluidKey sanitizeFluidRefundKey(AEFluidKey fluidKey) {
        CompoundTag fluidTag = fluidKey.getTag();
        if (fluidTag != null && fluidTag.sizeInBytes() > VirtualIngredientRegistry.MAX_ENTRY_NBT_BYTES) {
            GTLCore.LOGGER.warn("Stripped oversized fluid refund NBT ({} B) for '{}' to keep pendingRefunds bounded",
                    fluidTag.sizeInBytes(), fluidKey.getId());
            return AEFluidKey.of(fluidKey.getFluid());
        }
        return fluidKey;
    }

    /**
     * Admits real item/fluid refunds into {@code pendingRefunds} while enforcing {@link #MAX_PENDING_MAP_KEYS} and
     * {@link VirtualIngredientRegistry#MAX_ENTRY_NBT_BYTES} so external/loaded keys never grow unbounded in memory or
     * world saves. Any oversized or over-cap key is spilled/escrowed immediately (or deferred until {@code onLoad}).
     */
    private void enqueueSafeRefund(@Nullable AEKey rawKey, long amount) {
        if (rawKey == null || amount <= 0L) return;
        if (rawKey instanceof AEItemKey itemKey) {
            if (isOwnWrapper(itemKey)) {
                return;
            }
            boolean validBoundedItem = isUnboundWrapperShellKey(itemKey) ?
                    VirtualIngredientRegistry.estimateEntryNbtBytes(itemKey) <=
                            VirtualIngredientRegistry.MAX_ENTRY_NBT_BYTES :
                    VirtualIngredientRegistry.isWithinEntryNbtCap(itemKey);
            if (validBoundedItem && admitPendingRefundBudget(itemKey)) {
                addPending(pendingRefunds, itemKey, amount);
                return;
            }
            if (getLevel() instanceof ServerLevel serverLevel) {
                long securityKey = refreshAndGetSecurityKey(getMainNode().getGrid());
                dropOrEscrowItemKey(serverLevel, getPos(), securityKey, itemKey, amount, 0);
            } else if (deferredWorldItemSpills.size() < MAX_PENDING_MAP_KEYS) {
                deferredWorldItemSpills.add(new DeferredItemSpill(itemKey, amount));
            }
            return;
        }
        if (rawKey instanceof AEFluidKey fluidKey) {
            if (fluidKey.getFluid() == Fluids.EMPTY) return;
            AEFluidKey safeFluid = sanitizeFluidRefundKey(fluidKey);
            if (admitPendingRefundBudget(safeFluid)) {
                addPending(pendingRefunds, safeFluid, amount);
                return;
            }
            if (getLevel() instanceof ServerLevel serverLevel) {
                IGrid grid = getMainNode().getGrid();
                long securityKey = refreshAndGetSecurityKey(grid);
                recoverUnsavedFluid(serverLevel, getPos(), securityKey, grid, collectOnlineGridPeers(grid),
                        safeFluid, amount);
            } else if (deferredFluidEscrowSpills.size() < MAX_PENDING_MAP_KEYS) {
                deferredFluidEscrowSpills.add(new DeferredFluidSpill(safeFluid, amount));
            }
        }
    }

    private static boolean isUnboundWrapperShellKey(AEItemKey itemKey) {
        ItemStack stack = itemKey.getReadOnlyStack();
        return GTLItems.VIRTUAL_INGREDIENT.isIn(stack) && !VirtualIngredientBehavior.isBound(stack) &&
                !VirtualIngredientBehavior.isMarked(stack);
    }

    private static int pendingEntryBytes(@Nullable AEKey key) {
        return key == null ? 0 : VirtualIngredientRegistry.estimateEntryNbtBytes(key) + 16;
    }

    /**
     * Ensures adding a new {@code pendingRefunds} key stays inside the map-key count and total serialized-byte budget.
     * Existing keys only increase their amount and consume no extra key bytes.
     */
    private boolean admitPendingRefundBudget(@Nullable AEKey key) {
        if (key == null) return false;
        if (pendingRefunds.containsKey(key)) return true;
        int bytes = pendingEntryBytes(key);
        if (pendingRefunds.size() >= MAX_PENDING_MAP_KEYS ||
                pendingRefundBytes + bytes > MAX_PENDING_REFUND_BYTES) {
            return false;
        }
        pendingRefundBytes += bytes;
        return true;
    }

    private static void addPending(Object2LongMap<AEKey> map, AEKey key, long amount) {
        if (amount <= 0L || key == null) return;
        long existing = map.getLong(key);
        long sum = existing > Long.MAX_VALUE - amount ? Long.MAX_VALUE : existing + amount;
        map.put(key, sum);
    }

    // ==================== AE2 IGridTickable (Deferred Flushes & Dynamic Bridge) ====================

    @Override
    public TickingRequest getTickingRequest(IGridNode node) {
        return new TickingRequest(1, 20, false, true);
    }

    @Override
    public TickRateModulation tickingRequest(IGridNode node, int ticksSinceLastCall) {
        if (isRemote()) return TickRateModulation.SLEEP;

        if (hasLiveDropSnapshot && currentTick() != liveDropSnapshotTick) {
            clearAllLiveDropTracking();
        }
        if (getLevel() instanceof ServerLevel serverLevel) {
            flushDeferredLoadOverflows(serverLevel);
            reclaimPositionEscrowIfPresent(serverLevel);
        }
        flushPendingGridNotification();

        boolean online = getMainNode().isOnline();
        if (online != isOnline) {
            setOnline(online);
        }
        syncStorageMountState();
        IGrid grid = getMainNode().getGrid();
        if (!online || grid == null) {
            clearDynamicBridgePatterns(false);
            return TickRateModulation.SLOWER;
        }
        if (!positionEscrowClaimed && getLevel() instanceof ServerLevel serverLevel) {
            reclaimPositionEscrowIfPresent(serverLevel);
        }

        // 1. Auto-refund any partial buffered fluid already sealed elsewhere on the grid, then flush pending refunds.
        refundPartialFluidIfSealedOnGrid();
        flushPendingRefunds(grid);

        // 2. Periodic / dirty bridge reconciliation (O(1) topology gate; no ME stock queries)
        // plus dimension escrow recovery into live ME storage.
        ticksSinceScan += Math.max(1, ticksSinceLastCall);
        int scanInterval = getScanIntervalTicks();
        if (patternsDirty || ticksSinceScan >= scanInterval) {
            ticksSinceScan = 0;
            patternsDirty = false;

            if (getLevel() instanceof ServerLevel serverLevel) {
                long securityKey = refreshAndGetSecurityKey(grid);
                if (!positionEscrowClaimed) {
                    reclaimPositionEscrowIfPresent(serverLevel);
                }
                VirtualSupplyRefundEscrowData escrow = VirtualSupplyRefundEscrowData.get(serverLevel);
                if (escrow.hasPendingRefunds()) {
                    escrow.flushToOnlineStorage(grid.getStorageService().getInventory(), actionSource,
                            getPos().asLong(), securityKey, ESCROW_FLUSH_BATCH);
                }
            }

            if (isDynamicBridgeActive()) {
                reconcileDynamicBridgePatterns(grid, missingScanner.refreshIfNeeded(grid));
            } else {
                clearDynamicBridgePatterns(true);
            }
        }

        boolean needsUrgent = gridNotifyPending || !pendingRefunds.isEmpty() || patternsDirty;
        return needsUrgent ? TickRateModulation.URGENT : TickRateModulation.SLOWER;
    }

    private void flushPendingRefunds(IGrid grid) {
        if (pendingRefunds.isEmpty()) return;

        MEStorage storage = grid.getStorageService().getInventory();
        boolean changed = false;

        var it = Object2LongMaps.fastIterator(pendingRefunds);
        while (it.hasNext()) {
            var entry = it.next();
            long amount = entry.getLongValue();
            if (amount <= 0L) {
                pendingRefundBytes = Math.max(0L, pendingRefundBytes - pendingEntryBytes(entry.getKey()));
                it.remove();
                continue;
            }
            long inserted = storage.insert(entry.getKey(), amount, Actionable.MODULATE, actionSource);
            if (inserted > 0L) {
                changed = true;
                if (inserted >= amount) {
                    pendingRefundBytes = Math.max(0L, pendingRefundBytes - pendingEntryBytes(entry.getKey()));
                    it.remove();
                } else {
                    entry.setValue(amount - inserted);
                }
            }
        }
        if (pendingRefunds.isEmpty()) {
            pendingRefundBytes = 0L;
        }

        if (changed) {
            markDirty();
        }
    }

    private void reconcileDynamicBridgePatterns(IGrid grid, Set<AEKey> desiredPayloads) {
        Level level = getLevel();
        if (level == null) return;
        Set<AEKey> admissiblePayloads = Set.of();
        if (!desiredPayloads.isEmpty()) {
            List<VirtualIngredientSupplyMachine> receivers = collectOrderedBridgeSuppliers(grid);
            if (!receivers.isEmpty()) {
                List<AEKey> candidates = new ArrayList<>(desiredPayloads.size());
                for (AEKey rawPayload : desiredPayloads) {
                    AEKey canonical = VirtualIngredientRegistry.canonicalPayload(rawPayload);
                    if (canonical != null &&
                            VirtualIngredientRegistry.isWithinEntryNbtCap(canonical) &&
                            !isSealedOnGrid(grid, canonical)) {
                        candidates.add(canonical);
                    }
                }
                if (!candidates.isEmpty()) {
                    candidates.sort(VirtualIngredientRegistry.deterministicPayloadComparator());
                    int[] freeEntries = new int[receivers.size()];
                    int[] freeBytes = new int[receivers.size()];
                    for (int i = 0; i < receivers.size(); i++) {
                        VirtualIngredientRegistry reg = receivers.get(i).registry;
                        freeEntries[i] = reg.remainingEntries();
                        freeBytes[i] = reg.remainingNbtBytes();
                    }
                    List<AEKey> selected = VirtualIngredientRegistry.selectAdmissibleCandidates(
                            candidates,
                            VirtualIngredientRegistry::estimateEntryNbtBytes,
                            VirtualIngredientRegistry.MAX_ENTRY_NBT_BYTES,
                            freeEntries,
                            freeBytes);
                    if (!selected.isEmpty()) {
                        admissiblePayloads = new LinkedHashSet<>(selected);
                    }
                }
            }
        }
        boolean patternsChanged = bridgeCoordinator.reconcilePublishedKeys(admissiblePayloads);
        if (patternsChanged) {
            activePatternToPayload.clear();
            Set<AEKey> canonicalPublished = bridgeCoordinator.publishedBridgeKeys();
            List<IPatternDetails> nextPatterns = new ArrayList<>(canonicalPublished.size());
            for (AEKey payload : canonicalPublished) {
                IPatternDetails pattern = VirtualSupplyPatternHelper.getOrCreatePattern(payload, level, patternCache);
                if (pattern != null && VirtualIngredientRegistry.toSealedWrapperKey(payload) != null) {
                    nextPatterns.add(pattern);
                    activePatternToPayload.put(pattern, payload);
                }
            }
            publishedPatterns = List.copyOf(nextPatterns);
            if (patternCache.size() > Math.max(512, canonicalPublished.size() * 2)) {
                patternCache.keySet().retainAll(canonicalPublished);
            }
            ICraftingProvider.requestUpdate(getMainNode());
        }
    }

    private void clearDynamicBridgePatterns(boolean notifyGrid) {
        if (!bridgeCoordinator.clearPublishedKeys() && publishedPatterns.isEmpty()) {
            return;
        }
        activePatternToPayload.clear();
        publishedPatterns = List.of();
        if (notifyGrid && getMainNode().isReady()) {
            ICraftingProvider.requestUpdate(getMainNode());
        }
    }

    private void alertGridTick() {
        IGrid grid = getMainNode().getGrid();
        IGridNode node = getMainNode().getNode();
        if (grid != null && node != null) {
            grid.getTickManager().alertDevice(node);
        }
    }

    private void alertAllGridSuppliers() {
        IGrid grid = getMainNode().getGrid();
        if (grid == null) {
            refundPartialFluidIfSealedOnGrid();
            alertGridTick();
            return;
        }
        for (VirtualIngredientSupplyMachine m : grid.getActiveMachines(VirtualIngredientSupplyMachine.class)) {
            if (m != null) {
                m.refundPartialFluidIfSealedOnGrid();
                m.patternsDirty = true;
                m.missingScanner.invalidate();
                m.alertGridTick();
            }
        }
    }

    private void alertOtherGridSuppliers(IGrid grid) {
        for (VirtualIngredientSupplyMachine m : grid.getActiveMachines(VirtualIngredientSupplyMachine.class)) {
            if (m != null && m != this) {
                m.refundPartialFluidIfSealedOnGrid();
                m.patternsDirty = true;
                m.missingScanner.invalidate();
                m.alertGridTick();
            }
        }
    }

    private long currentTick() {
        Level level = getLevel();
        return level == null ? 0L : level.getGameTime();
    }

    private int getScanIntervalTicks() {
        return ConfigHolder.INSTANCE == null ? 20 :
                Math.max(5, ConfigHolder.INSTANCE.ae.virtualIngredientScanIntervalTicks);
    }

    // ==================== Grid ====================

    @Override
    public IManagedGridNode getMainNode() {
        return nodeHolder.getMainNode();
    }

    @Override
    public boolean isOnline() {
        return isOnline;
    }

    @Override
    public void setOnline(boolean online) {
        this.isOnline = online;
    }

    // ==================== Persistence & IDropSaveMachine ====================

    @Override
    public boolean saveBreak() {
        return VirtualIngredientRegistry.shouldSaveDropState(
                registry.isEmpty(),
                registry.hasQuarantinedData(),
                fluidIntakeStorage.getFluid().isEmpty(),
                pendingRefunds.isEmpty(),
                autoBridgeEnabled);
    }

    @Override
    public boolean savePickClone() {
        return false;
    }

    @Override
    public void onRotated(@NotNull Direction oldFacing, @NotNull Direction newFacing) {
        super.onRotated(oldFacing, newFacing);
        if (!getHolder().self().getPersistentData().getBoolean("isAllFacing")) {
            getMainNode().setExposedOnSides(EnumSet.of(newFacing));
        }
    }

    @Override
    public void saveCustomPersistedData(@NotNull CompoundTag tag, boolean forDrop) {
        super.saveCustomPersistedData(tag, forDrop);
        registry.save(tag);
        savePartialFluid(tag);
        if (!forDrop) {
            saveBoundedKeyAmountMap(tag, TAG_PENDING_REFUNDS, pendingRefunds, MAX_PENDING_REFUND_BYTES);
        }
    }

    @Override
    public void loadCustomPersistedData(@NotNull CompoundTag tag) {
        super.loadCustomPersistedData(tag);
        if (tag.getCompound("ForgeData").getBoolean("isAllFacing")) {
            getMainNode().setExposedOnSides(EnumSet.allOf(Direction.class));
        }
        registry.loadAndMigrate(tag);
        loadBoundedPendingRefunds(tag);
        enqueueUnmigratedLegacyRefunds();
        // Must run AFTER loadBoundedPendingRefunds so an already-sealed partial fluid appends rather than gets cleared.
        loadPartialFluid(tag);
        rebuildPublishedKeys(false);
        patternsDirty = true;
    }

    @Override
    public void saveToItem(CompoundTag tag) {
        int maxDropBytes = VirtualIngredientRegistry.MAX_TOTAL_SEALED_NBT_BYTES;
        int payloadBudget = maxDropBytes - DROP_OUTER_FLAG_RESERVE_BYTES;
        if (isInValid()) {
            // Real block harvest after onMachineRemoved(): flush what ME can take now, persist within the unified
            // 1 MiB drop budget, spill/escrow any over-budget quarantine slots, partialFluid, or refunds, and clear.
            clearAllLiveDropTracking();
            dropSavedAfterRemove = true;
            if (getLevel() instanceof ServerLevel sl) flushDeferredLoadOverflows(sl);
            IGrid removalGrid = getMainNode().getGrid();
            if (removalGrid != null) {
                flushPendingRefunds(removalGrid);
            }
            VirtualIngredientRegistry.DropSaveResult dropRes = registry.saveForDrop(tag, payloadBudget);
            if (dropRes.hasOmittedData() && getLevel() instanceof ServerLevel serverLevel) {
                long securityKey = refreshAndGetSecurityKey(getMainNode().getGrid());
                recoverQuarantineLists(serverLevel, getPos(), securityKey,
                        dropRes.omittedQuarantinedEntries(), dropRes.omittedLegacySlots());
            }
            savePartialFluidForDrop(tag, payloadBudget, true);
            fluidIntakeStorage.setFluid(FluidStack.empty());
            savePendingRefundsForDrop(tag, pendingRefunds, payloadBudget, true, null);
            pendingRefunds.clear();
            pendingRefundBytes = 0L;
        } else {
            // Machine is still live (!isRemoved(), e.g. Explosion / destroyBlock(pos, true) calling getDrops() right
            // before onRemove()): flush ready pendingRefunds non-destructively and record exact saved vs omitted state
            // so onMachineRemoved() rescues every omitted partialFluid / quarantine / refund byte without duplicating!
            IGrid grid = getMainNode().getGrid();
            if (grid != null) {
                flushPendingRefunds(grid);
            }
            Object2LongMap<AEKey> snapshotRefunds = new Object2LongOpenHashMap<>(pendingRefunds);
            clearAllLiveDropTracking();
            hasLiveDropSnapshot = true;
            liveDropSnapshotTick = currentTick();
            VirtualIngredientRegistry.DropSaveResult dropRes = registry.saveForDrop(tag, payloadBudget);
            omittedQuarantineEntriesFromLiveDrop = dropRes.omittedQuarantinedEntries();
            omittedLegacySlotsFromLiveDrop = dropRes.omittedLegacySlots();
            partialFluidSavedToLiveDrop = savePartialFluidForDrop(tag, payloadBudget, false);
            savePendingRefundsForDrop(tag, snapshotRefunds, payloadBudget, false, refundsSavedToLiveDrop);
        }
        if (!autoBridgeEnabled) {
            tag.putBoolean(TAG_AUTO_BRIDGE, false);
        }
    }

    @Override
    public void loadFromItem(CompoundTag tag) {
        dropSavedAfterRemove = false;
        clearAllLiveDropTracking();
        registry.loadAndMigrate(tag);
        loadBoundedPendingRefunds(tag);
        enqueueUnmigratedLegacyRefunds();
        // Must run AFTER loadBoundedPendingRefunds so any already-sealed partial fluid refund is preserved.
        loadPartialFluid(tag);
        if (tag.contains(TAG_AUTO_BRIDGE, Tag.TAG_BYTE)) {
            autoBridgeEnabled = tag.getBoolean(TAG_AUTO_BRIDGE);
        } else {
            autoBridgeEnabled = true;
        }
        rebuildPublishedKeys(false);
        patternsDirty = true;
        if (!pendingRefunds.isEmpty() || !deferredWorldItemSpills.isEmpty() || !deferredFluidEscrowSpills.isEmpty()) {
            alertGridTick();
        }
    }

    private void enqueueUnmigratedLegacyRefunds() {
        for (ItemStack refundStack : registry.drainUnmigratedLegacyRefunds()) {
            if (refundStack == null || refundStack.isEmpty()) continue;
            AEItemKey key = AEItemKey.of(refundStack);
            if (key != null) {
                enqueueSafeRefund(key, refundStack.getCount());
            }
        }
    }

    private void savePartialFluid(CompoundTag tag) {
        FluidStack partial = fluidIntakeStorage.getFluid();
        if (!partial.isEmpty()) {
            tag.put(TAG_PARTIAL_FLUID, partial.saveToTag(new CompoundTag()));
        }
    }

    /**
     * Writes {@code TAG_PARTIAL_FLUID} into {@code tag} only if the resulting {@code tag.sizeInBytes()} stays within
     * {@code maxTotalBytes}.
     *
     * @return {@code true} if {@code partialFluid} was empty or successfully written to {@code tag}; {@code false} if
     *         omitted due to drop-budget overflow
     */
    private boolean savePartialFluidForDrop(CompoundTag tag, int maxTotalBytes, boolean recoverOnOverflow) {
        FluidStack partial = fluidIntakeStorage.getFluid();
        if (partial.isEmpty()) return true;
        CompoundTag fluidNbt = partial.saveToTag(new CompoundTag());
        if (tag.sizeInBytes() + fluidNbt.sizeInBytes() + 64 <= maxTotalBytes) {
            tag.put(TAG_PARTIAL_FLUID, fluidNbt);
            if (tag.sizeInBytes() <= maxTotalBytes) {
                return true;
            }
            tag.remove(TAG_PARTIAL_FLUID);
        }
        if (recoverOnOverflow && getLevel() instanceof ServerLevel serverLevel) {
            AEFluidKey fluidKey = toPreservedFluidKey(partial);
            if (fluidKey != null && partial.getAmount() > 0L) {
                IGrid grid = getMainNode().getGrid();
                long securityKey = refreshAndGetSecurityKey(grid);
                recoverUnsavedFluid(serverLevel, getPos(), securityKey, grid, collectOnlineGridPeers(grid),
                        fluidKey, partial.getAmount());
            }
        }
        return false;
    }

    private void savePendingRefundsForDrop(CompoundTag tag, Object2LongMap<AEKey> map, int maxTotalBytes,
                                           boolean recoverExcessNow,
                                           @Nullable Object2LongMap<AEKey> recordedSaved) {
        if (map.isEmpty()) return;
        int stacksDropped = 0;
        ListTag list = new ListTag();
        boolean putInTag = false;
        Level level = getLevel();
        IGrid grid = getMainNode().getGrid();
        long securityKey = refreshAndGetSecurityKey(grid);
        List<VirtualIngredientSupplyMachine> peers = recoverExcessNow ? collectOnlineGridPeers(grid) : List.of();

        for (var entry : Object2LongMaps.fastIterable(map)) {
            long amount = entry.getLongValue();
            if (amount <= 0L) continue;
            AEKey key = entry.getKey();
            CompoundTag itemTag = new CompoundTag();
            itemTag.put(TAG_KEY, key.toTagGeneric());
            itemTag.putLong(TAG_AMOUNT, amount);
            int candidateCost = itemTag.sizeInBytes() + (putInTag ? 16 : 96);
            boolean saved = false;
            if (tag.sizeInBytes() + candidateCost <= maxTotalBytes) {
                list.add(itemTag);
                if (!putInTag) {
                    tag.put(TAG_PENDING_REFUNDS, list);
                    putInTag = true;
                }
                if (tag.sizeInBytes() <= maxTotalBytes) {
                    saved = true;
                    if (recordedSaved != null) {
                        recordedSaved.put(key, amount);
                    }
                } else {
                    list.remove(list.size() - 1);
                    if (list.isEmpty()) {
                        tag.remove(TAG_PENDING_REFUNDS);
                        putInTag = false;
                    }
                }
            }
            if (!saved && recoverExcessNow && level instanceof ServerLevel serverLevel) {
                if (key instanceof AEItemKey itemKey) {
                    stacksDropped = dropOrEscrowItemKey(serverLevel, getPos(), securityKey, itemKey, amount, stacksDropped);
                } else if (key instanceof AEFluidKey fluidKey) {
                    recoverUnsavedFluid(serverLevel, getPos(), securityKey, grid, peers, fluidKey, amount);
                }
            }
        }
    }

    private void loadPartialFluid(CompoundTag tag) {
        if (tag.contains(TAG_PARTIAL_FLUID, Tag.TAG_COMPOUND)) {
            FluidStack loaded = FluidStack.loadFromTag(tag.getCompound(TAG_PARTIAL_FLUID));
            if (loaded != null && !loaded.isEmpty() && loaded.getFluid() != Fluids.EMPTY) {
                AEFluidKey canonicalFluid = AEFluidKey.of(loaded.getFluid());
                CompoundTag rawTag = loaded.getTag();
                CompoundTag preservedTag = rawTag == null || rawTag.isEmpty() ? null : rawTag;
                if (preservedTag != null &&
                        preservedTag.sizeInBytes() > VirtualIngredientRegistry.MAX_ENTRY_NBT_BYTES) {
                    // Explicit bounded degradation: route oversized-tag legacy partialFluid directly to refund recovery
                    // rather than keeping >64 KiB fluid NBT inside fluidIntakeStorage.
                    enqueueSafeRefund(AEFluidKey.of(loaded.getFluid(), preservedTag), loaded.getAmount());
                    fluidIntakeStorage.setFluid(FluidStack.empty());
                    return;
                }
                if (registry.contains(canonicalFluid)) {
                    enqueueSafeRefund(AEFluidKey.of(loaded.getFluid(), preservedTag), loaded.getAmount());
                    fluidIntakeStorage.setFluid(FluidStack.empty());
                    return;
                }
                fluidIntakeStorage.setFluid(FluidStack.create(loaded.getFluid(),
                        Math.min(loaded.getAmount(), FLUID_SEAL_AMOUNT - 1L), preservedTag));
                return;
            }
        }
        fluidIntakeStorage.setFluid(FluidStack.empty());
    }

    private static void saveBoundedKeyAmountMap(CompoundTag tag, String keyName, Object2LongMap<AEKey> map,
                                                long maxBytes) {
        if (map.isEmpty()) return;
        ListTag list = new ListTag();
        int written = 0;
        long usedBytes = 0L;
        for (var entry : Object2LongMaps.fastIterable(map)) {
            if (written >= MAX_PENDING_MAP_KEYS) break;
            if (entry.getLongValue() <= 0L) continue;
            CompoundTag keyTag = entry.getKey().toTagGeneric();
            int entryBytes = keyTag.sizeInBytes() + 32;
            if (maxBytes != Long.MAX_VALUE && usedBytes + entryBytes > maxBytes) break;
            usedBytes += entryBytes;
            CompoundTag itemTag = new CompoundTag();
            itemTag.put(TAG_KEY, keyTag);
            itemTag.putLong(TAG_AMOUNT, entry.getLongValue());
            list.add(itemTag);
            written++;
        }
        if (!list.isEmpty()) {
            tag.put(keyName, list);
        }
    }

    private void loadBoundedPendingRefunds(CompoundTag tag) {
        pendingRefunds.clear();
        pendingRefundBytes = 0L;
        if (!tag.contains(TAG_PENDING_REFUNDS, Tag.TAG_LIST)) return;
        ListTag list = tag.getList(TAG_PENDING_REFUNDS, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entryTag = list.getCompound(i);
            AEKey key = AEKey.fromTagGeneric(entryTag.getCompound(TAG_KEY));
            long amount = entryTag.getLong(TAG_AMOUNT);
            if (key != null && amount > 0L) {
                enqueueSafeRefund(key, amount);
            }
        }
    }

    @Override
    @NotNull
    public ManagedFieldHolder getFieldHolder() {
        return MANAGED_FIELD_HOLDER;
    }

    // ==================== GUI ====================

    @Override
    public ModularUI createUI(Player entityPlayer) {
        ModularUI ui = new ModularUI(196, 260, this, entityPlayer).background(GuiTextures.BACKGROUND);
        ItemStackTransfer intake = createGuiIntakeTransfer(entityPlayer);
        WidgetGroup group = new WidgetGroup(0, 0, 196, 58);
        group.addWidget(new LabelWidget(8, 6,
                () -> Component.translatable("gui.gtlcore.virtual_supply.title").getString()));
        group.addWidget(new SlotWidget(intake, 0, 8, 22, false, true) {

            @Override
            public boolean canMergeSlot(ItemStack stack) {
                return !isRemote() && super.canMergeSlot(stack) && canSealFromGuiStack(stack);
            }
        }.setBackground(GuiTextures.SLOT)
                .setHoverTooltips(Component.translatable("gui.gtlcore.virtual_supply.intake.tooltip")));
        group.addWidget(new LabelWidget(30, 20,
                () -> Component.translatable("gui.gtlcore.virtual_supply.intake.title").getString()));
        group.addWidget(new LabelWidget(30, 36,
                () -> Component.translatable("gui.gtlcore.virtual_supply.bridge.title").getString()));
        group.addWidget(new SwitchWidget(150, 32, 36, 14, (cd, pressed) -> {
            if (!cd.isRemote) {
                setAutoBridgeEnabled(pressed);
            }
        }).setSupplier(this::isAutoBridgeEnabled)
                .setPressed(isAutoBridgeEnabled())
                .setTexture(new GuiTextureGroup(GuiTextures.BUTTON, new TextTexture("OFF")),
                        new GuiTextureGroup(GuiTextures.BUTTON, new TextTexture("ON")))
                .setHoverTooltips(Component.translatable("gui.gtlcore.virtual_supply.bridge.tooltip")));
        ui.widget(group);
        ui.widget(new SealedVirtualIngredientListWidget(this));
        ui.widget(UITemplate.bindPlayerInventory(entityPlayer.getInventory(), GuiTextures.SLOT, 10, 176, true));
        return ui;
    }
}
