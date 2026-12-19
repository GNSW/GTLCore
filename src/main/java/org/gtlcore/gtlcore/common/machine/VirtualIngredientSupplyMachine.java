package org.gtlcore.gtlcore.common.machine;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.api.gui.VirtualSupplyBrowserWidget;
import org.gtlcore.gtlcore.common.data.GTLItems;
import org.gtlcore.gtlcore.common.item.VirtualIngredientBehavior;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyMissingScanner;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyPatternHelper;
import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.integration.ae2.InventorySnapshot;
import org.gtlcore.gtlcore.integration.ae2.InventorySnapshotVersion;
import org.gtlcore.gtlcore.integration.ae2.graph.CraftingEngineRouter;
import org.gtlcore.gtlcore.integration.ae2.graph.GraphRequestTracker;

import com.gregtechceu.gtceu.api.capability.recipe.IO;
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
import appeng.api.config.FuzzyMode;
import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridNodeListener;
import appeng.api.networking.IManagedGridNode;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.networking.crafting.ICraftingSimulationRequester;
import appeng.api.networking.crafting.ICraftingSubmitResult;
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
import appeng.api.storage.StorageHelper;
import com.google.common.collect.ImmutableSet;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongMaps;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/**
 * Publishes unlimited sealed virtual ingredients to the ME network for every item and fluid sealed inside.
 * <p>
 * Supports:
 * <ul>
 * <li>Unlimited deduplicated sealed storage (items + fluids), backward-compatible with legacy 288-slot saves;</li>
 * <li>External {@code IO.IN} Forge {@code IItemHandler} (dedup, 1/item) and {@code IFluidHandler} (seals on 1000
 * mB);</li>
 * <li>On-demand {@code ICraftingProvider} bridge ({@code 1x item} / {@code 1000 mB fluid -> 1x sealed wrapper}),
 * automatically gated to {@code GRAPH} (CGSE) mode and deterministic single-leader per ME grid;</li>
 * <li>Missing-catalyst discovery across encoded patterns and {@code MERecipePatternBufferPartMachine}, one-click ME
 * stock absorption, one-click {@code 1x} {@code ICraftingRequester} crafting, and optional passive auto-seeding.</li>
 * </ul>
 */
public class VirtualIngredientSupplyMachine extends MetaMachine
                                            implements IUIMachine, IDropSaveMachine, IMachineLife, MEStorage,
                                            IGridConnectedMachine, IStorageProvider, ICraftingProvider,
                                            ICraftingRequester, IGridTickable {

    protected static final ManagedFieldHolder MANAGED_FIELD_HOLDER = new ManagedFieldHolder(
            VirtualIngredientSupplyMachine.class, MetaMachine.MANAGED_FIELD_HOLDER);

    /** Kept for backward binary compatibility with any external code referencing the legacy slot constant. */
    public static final int SLOT_COUNT = VirtualIngredientRegistry.LEGACY_SLOT_COUNT;

    /** Caps how much the crafting planner will pull from here, so anything short of unlimited caps order size. */
    private static final long PUBLISHED_AMOUNT = Long.MAX_VALUE;
    private static final long FLUID_SEAL_AMOUNT = FluidHelper.getBucket();
    private static final int MAX_PENDING_RETURNS_BEFORE_BUSY = 64;
    private static final int MAX_PASSIVE_ABSORBS_PER_CYCLE = 16;
    private static final int MAX_WORLD_DROP_STACKS = 2048;
    private static final long PASSIVE_CRAFT_RETRY_COOLDOWN_TICKS = 600L;

    private static final String TAG_PARTIAL_FLUID = "partialFluid";
    private static final String TAG_AUTO_BRIDGE = "autoBridgeEnabled";
    private static final String TAG_PASSIVE_SEED = "passiveAutoSeedEnabled";
    private static final String TAG_PENDING_RETURNS = "pendingReturns";
    private static final String TAG_PENDING_REFUNDS = "pendingRefunds";
    private static final String TAG_CRAFTING_LINKS = "craftingLinks";
    private static final String TAG_KEY = "key";
    private static final String TAG_AMOUNT = "amount";
    private static final String TAG_LINK = "link";
    private static final String TAG_RECEIVED_FLUID = "receivedFluid";

    public enum SealResult {
        SEALED,
        ALREADY_SEALED,
        INSUFFICIENT_FLUID,
        INVALID
    }

    public record GuiSealOutcome(SealResult result, ItemStack remainder, @Nullable AEKey sealedKey) {}

    private static final class ActiveCraft {

        final ICraftingLink link;
        final AEKey payload;
        long remainingAmount;
        long receivedFluid;

        ActiveCraft(ICraftingLink link, AEKey payload, long remainingAmount, long receivedFluid) {
            this.link = link;
            this.payload = payload;
            this.remainingAmount = remainingAmount;
            this.receivedFluid = receivedFluid;
        }
    }

    private record PendingPlan(Future<ICraftingPlan> future,
                               @Nullable WeakReference<Object> submittedInventoryRef,
                               long submittedPlanningGen) {}

    @Persisted
    private final GridNodeHolder nodeHolder;

    @Persisted
    @DescSynced
    private boolean autoBridgeEnabled = true;

    @Persisted
    @DescSynced
    private boolean passiveAutoSeedEnabled = false;

    @DescSynced
    private boolean isOnline;

    /** External IO.IN 1-slot dedup item seal intake (seals immediately on MODULATE and stays empty). */
    private final NotifiableItemStackHandler itemSealIntake;

    /** External IO.IN 1000 mB fluid intake buffer (seals immediately upon reaching 1000 mB). */
    private final FluidStorage fluidIntakeStorage;
    private final NotifiableFluidTank fluidSealIntake;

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
    private final Map<AEKey, AEItemKey> bridgedTokenByPayload = new LinkedHashMap<>();
    private final Map<AEKey, AEItemKey> obtainableBridgedTokenByPayload = new LinkedHashMap<>();
    private List<IPatternDetails> publishedPatterns = List.of();
    private boolean patternsDirty = false;
    private boolean gridNotifyPending = false;
    private int ticksSinceScan = 0;

    /** Deferred next-tick outputs & concurrent-race refunds (world-persisted, omitted from item drops). */
    private final Object2LongMap<AEKey> pendingReturns = new Object2LongOpenHashMap<>();
    private final Object2LongMap<AEKey> pendingRefunds = new Object2LongOpenHashMap<>();

    /** ICraftingRequester state for one-click & optional passive 1x auto-craft jobs. */
    private final Map<UUID, ActiveCraft> activeCrafts = new LinkedHashMap<>();
    private final Map<AEKey, PendingPlan> pendingPlans = new LinkedHashMap<>();
    private final Object2LongMap<AEKey> refundsSavedToLiveDrop = new Object2LongOpenHashMap<>();
    private boolean lastMountedOnline = false;
    private long liveDropSnapshotTick = Long.MIN_VALUE;
    private boolean refundsSavedToDropItem = false;
    private final IActionSource actionSource = IActionSource.ofMachine(this);
    private final ICraftingSimulationRequester simulationRequester = new ICraftingSimulationRequester() {

        @Override
        public IActionSource getActionSource() {
            return actionSource;
        }

        @Override
        public IGridNode getGridNode() {
            return getMainNode().getNode();
        }
    };

    public VirtualIngredientSupplyMachine(IMachineBlockEntity holder) {
        super(holder);
        this.itemSealIntake = new NotifiableItemStackHandler(this, 1, IO.NONE, IO.IN,
                ignored -> new ExternalItemSealTransfer());
        this.fluidIntakeStorage = new ExternalFluidSealStorage();
        this.fluidSealIntake = new NotifiableFluidTank(this, List.of(this.fluidIntakeStorage), IO.NONE, IO.IN);

        this.nodeHolder = new GridNodeHolder(this);
        getMainNode().addService(IStorageProvider.class, this);
        getMainNode().addService(ICraftingProvider.class, this);
        getMainNode().addService(ICraftingRequester.class, this);
        getMainNode().addService(IGridTickable.class, this);
    }

    @Override
    public void onLoad() {
        super.onLoad();
        rebuildPublishedKeys(false);
        patternsDirty = true;
    }

    @Override
    public void onUnload() {
        cancelPendingPlanFutures();
        patternCache.clear();
        missingScanner.clear();
        super.onUnload();
    }

    private void cancelInFlightCraftsToPendingRefunds() {
        cancelPendingPlanFutures();
        for (ActiveCraft craft : List.copyOf(activeCrafts.values())) {
            if (craft.receivedFluid > 0L) {
                addPending(pendingRefunds, craft.payload, craft.receivedFluid);
                craft.receivedFluid = 0L;
            }
            if (!craft.link.isDone() && !craft.link.isCanceled()) {
                craft.link.cancel();
            }
        }
        activeCrafts.clear();
    }

    /**
     * Cancels in-flight craft plans/links, moves any partial crafted fluid into {@code pendingRefunds}, and attempts to
     * flush pending queues to the ME network. Un-insertable {@code pendingRefunds} are retained so {@link #saveToItem}
     * can transfer them safely regardless of break callback order.
     */
    private void preparePendingRefundsForRemoval() {
        cancelInFlightCraftsToPendingRefunds();
        IGrid grid = getMainNode().getGrid();
        if (grid != null) {
            flushPendingQueues(grid);
        }
    }

    @Override
    public void onMachineRemoved() {
        IGrid grid = getMainNode().getGrid();
        Level level = getLevel();
        BlockPos removalPos = getPos().immutable();
        gridNotifyPending = false;
        boolean hadLiveDropSnapshot = !refundsSavedToLiveDrop.isEmpty() && currentTick() == liveDropSnapshotTick;
        if (hadLiveDropSnapshot) {
            // Explosion / Level.destroyBlock(pos, true) ran saveToItem() while !isInValid() right before onRemove:
            // cancel active crafts and subtract the exact refund amounts already written into the dropped item so
            // neither ME storage nor world spill can duplicate them, while still spilling any >1 MiB overflow.
            cancelInFlightCraftsToPendingRefunds();
            subtractSavedAmounts(pendingRefunds, refundsSavedToLiveDrop);
            refundsSavedToLiveDrop.clear();
        } else {
            refundsSavedToLiveDrop.clear();
            preparePendingRefundsForRemoval();
        }
        // Push any un-flushed fluid refunds into adjacent fluid tanks before block removal completes.
        if (!pendingRefunds.isEmpty() && level instanceof ServerLevel serverLevel) {
            pushRemainingFluidRefundsToNeighbors(serverLevel, removalPos);
        }
        // Drop virtual token returns (grid-local). If real pendingRefunds still remain, schedule a same-tick TickTask:
        // Survival harvest calls saveToItem() immediately after onRemove() (setting refundsSavedToDropItem = true),
        // whereas no-drop removals (Creative break, wrong tool, /setblock air, destroyBlock(false)) never call
        // saveToItem() and spill remaining AEItemKey refunds into the world so zero real items are lost.
        pendingReturns.clear();
        if (!pendingRefunds.isEmpty() && level instanceof ServerLevel serverLevel) {
            refundsSavedToDropItem = false;
            int tick = serverLevel.getServer().getTickCount();
            serverLevel.getServer().tell(new TickTask(tick,
                    () -> spillUnsavedItemRefundsAfterRemoval(serverLevel, removalPos)));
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

    private static void subtractSavedAmounts(Object2LongMap<AEKey> target, Object2LongMap<AEKey> saved) {
        for (var entry : Object2LongMaps.fastIterable(saved)) {
            long savedAmount = entry.getLongValue();
            if (savedAmount <= 0L) continue;
            AEKey key = entry.getKey();
            long current = target.getLong(key);
            if (current <= savedAmount) {
                target.removeLong(key);
            } else {
                target.put(key, current - savedAmount);
            }
        }
    }

    private void pushRemainingFluidRefundsToNeighbors(ServerLevel level, BlockPos origin) {
        var it = Object2LongMaps.fastIterator(pendingRefunds);
        while (it.hasNext()) {
            var entry = it.next();
            if (!(entry.getKey() instanceof AEFluidKey fluidKey)) continue;
            long remaining = entry.getLongValue();
            if (remaining <= 0L) {
                it.remove();
                continue;
            }
            long left = pushSingleFluidToNeighbors(level, origin, fluidKey, remaining);
            if (left <= 0L) {
                it.remove();
            } else if (left != remaining) {
                entry.setValue(left);
            }
        }
    }

    private static long pushSingleFluidToNeighbors(ServerLevel level, BlockPos origin, AEFluidKey fluidKey,
                                                   long amount) {
        long remaining = amount;
        for (Direction dir : Direction.values()) {
            if (remaining <= 0L) break;
            BlockPos neighborPos = origin.relative(dir);
            if (MetaMachine.getMachine(level, neighborPos) instanceof VirtualIngredientSupplyMachine) {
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

    private void spillUnsavedItemRefundsAfterRemoval(ServerLevel level, BlockPos pos) {
        if (refundsSavedToDropItem || pendingRefunds.isEmpty()) {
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
                stacksDropped = dropItemKeyToWorld(level, pos, itemKey, amount, stacksDropped);
                it.remove();
            } else if (entry.getKey() instanceof AEFluidKey fluidKey) {
                long left = pushSingleFluidToNeighbors(level, pos, fluidKey, amount);
                if (left > 0L) {
                    GTLCore.LOGGER.warn("Unrecoverable {} mB of fluid '{}' during no-drop virtual supplier removal at {}",
                            left, fluidKey.getId(), pos);
                }
                it.remove();
            }
        }
        pendingRefunds.clear();
    }

    private static int dropItemKeyToWorld(ServerLevel level, BlockPos pos, AEItemKey itemKey, long amount,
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
                GTLCore.LOGGER.warn("Capped world refund drops at {} stacks; omitted {}x '{}' at {}",
                        MAX_WORLD_DROP_STACKS, remaining, itemKey.getId(), pos);
                break;
            }
            int count = (int) Math.min(remaining, maxStack);
            Containers.dropItemStack(level, x, y, z, itemKey.toStack(count));
            remaining -= count;
            dropped++;
        }
        return dropped;
    }

    @Override
    public void onMainNodeStateChanged(IGridNodeListener.@NotNull State reason) {
        IGridConnectedMachine.super.onMainNodeStateChanged(reason);
        boolean nowOnline = getMainNode().isOnline();
        setOnline(nowOnline);
        syncStorageMountState();
        patternsDirty = true;
        missingScanner.invalidate();
        IGrid grid = getMainNode().getGrid();
        if (grid != null) {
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
                        addPending(pendingRefunds, preservedKey, bufferedAmount);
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
            addPending(pendingRefunds, refundKey, partialAmount);
        }
        markDirty();
        alertGridTick();
    }

    // ==================== Sealing, Destruction & GUI Intake ====================

    private boolean sealPayloadInternal(AEKey rawPayload) {
        return sealPayloadInternal(rawPayload, true);
    }

    private boolean sealPayloadInternal(AEKey rawPayload, boolean notifyNow) {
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
        bridgeCoordinator.clearCooldown(canonical);
        publishSealedKey(canonical, false);
        if (!fluidIntakeStorage.getFluid().isEmpty()) {
            refundPartialFluidIfSealedOnGrid();
        }
        scheduleGridNotification(notifyNow);
        return true;
    }

    private void scheduleGridNotification(boolean alertTickNow) {
        gridNotifyPending = true;
        patternsDirty = true;
        missingScanner.invalidate();
        markDirty();
        if (alertTickNow) {
            alertGridTick();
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

    private void finishBatchSeal() {
        scheduleGridNotification(true);
    }

    /** Destroys a sealed entry from this machine without refunding any item or fluid. */
    public boolean destroySealed(@Nullable AEKey payload) {
        if (isRemote() || payload == null) return false;
        AEKey removed = registry.destroyMatching(payload);
        if (removed == null) {
            return false;
        }
        unpublishSealedKey(removed, false);
        scheduleGridNotification(true);
        return true;
    }

    /**
     * Pure read-only check matching {@link #trySealFromGuiStack(ItemStack)} with zero side effects (uses
     * {@code FluidAction.SIMULATE} for fluid containers). Used by {@code IntakeSlotWidget.canMergeSlot} so
     * Shift+Clicking a stack of items stops immediately after sealing 1 item instead of looping across the remainder.
     */
    public boolean canSealFromGuiStack(@Nullable ItemStack input) {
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
                net.minecraftforge.fluids.FluidStack simDrained = handler.drain(toDrain,
                        IFluidHandler.FluidAction.SIMULATE);
                return simDrained.getAmount() >= bucketMb;
            }
        }
        AEItemKey itemKey = AEItemKey.of(single);
        return VirtualIngredientRegistry.isWithinEntryNbtCap(itemKey) && !isSealedOnGrid(itemKey) &&
                registry.canSeal(itemKey);
    }

    /**
     * Attempts to seal a raw item, bound {@code gtlcore:virtual_ingredient}, or filled fluid container (draining
     * {@code 1000 mB} and returning the emptied container) dropped into the GUI intake slot.
     */
    public GuiSealOutcome trySealFromGuiStack(ItemStack input) {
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
            if (isRemote()) {
                return new GuiSealOutcome(SealResult.SEALED,
                        input.getCount() <= 1 ? ItemStack.EMPTY : input.copyWithCount(input.getCount() - 1), payload);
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
                if (isRemote()) {
                    return new GuiSealOutcome(SealResult.SEALED, ItemStack.EMPTY, fluidKey);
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
        if (isRemote()) {
            return new GuiSealOutcome(SealResult.SEALED,
                    input.getCount() <= 1 ? ItemStack.EMPTY : input.copyWithCount(input.getCount() - 1), itemKey);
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
    public ItemStackTransfer createGuiIntakeTransfer(Player player, @Nullable Consumer<GuiSealOutcome> outcomeCallback) {
        return new ItemStackTransfer(1) {

            @Override
            public int getSlotLimit(int slot) {
                return 1;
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
                if (outcomeCallback != null) {
                    outcomeCallback.accept(outcome);
                }
            }
        };
    }

    // ==================== ME Stock Absorption & 1x Auto-Crafting Actions ====================

    /** Absorbs 1x item or 1000 mB fluid directly from live ME storage and seals it into this machine. */
    public boolean absorbSingle(@Nullable AEKey rawPayload) {
        return absorbSingleInternal(rawPayload, true);
    }

    private boolean absorbSingleInternal(@Nullable AEKey rawPayload, boolean notifyNow) {
        if (isRemote() || rawPayload == null || VirtualIngredientRegistry.isVirtualWrapperKey(rawPayload)) {
            return false;
        }
        AEKey canonical = VirtualIngredientRegistry.canonicalPayload(rawPayload);
        if (canonical == null) return false;

        IGrid grid = getMainNode().getGrid();
        if (grid == null || !isOnline()) return false;

        MEStorage storage = grid.getStorageService().getInventory();
        AEKey target = resolveExtractablePayload(grid, storage, canonical);
        if (target == null || !registry.canSeal(target)) {
            return false;
        }
        long required = VirtualSupplyPatternHelper.requiredInputAmount(target);
        long extracted = storage.extract(target, required, Actionable.MODULATE, actionSource);
        if (extracted < required) {
            rollbackExtractedPayload(storage, target, extracted);
            return false;
        }
        if (!sealPayloadInternal(target, notifyNow)) {
            rollbackExtractedPayload(storage, target, extracted);
            return false;
        }
        return true;
    }

    private void rollbackExtractedPayload(MEStorage storage, AEKey payload, long extracted) {
        if (extracted <= 0L) return;
        long reinserted = storage.insert(payload, extracted, Actionable.MODULATE, actionSource);
        if (reinserted < extracted) {
            addPending(pendingRefunds, payload, extracted - reinserted);
            alertGridTick();
            markDirty();
        }
    }

    @Nullable
    private AEKey resolveExtractablePayload(IGrid grid, MEStorage storage, AEKey canonical) {
        long required = VirtualSupplyPatternHelper.requiredInputAmount(canonical);
        if (VirtualIngredientRegistry.isWithinEntryNbtCap(canonical) && !isSealedOnGrid(canonical) &&
                storage.extract(canonical, required, Actionable.SIMULATE, actionSource) >= required) {
            return canonical;
        }
        if (canonical instanceof AEFluidKey fluidKey) {
            if (!VirtualIngredientRegistry.isWithinEntryNbtCap(fluidKey) || isSealedOnGrid(fluidKey)) {
                return null;
            }
            KeyCounter cached = grid.getStorageService().getCachedInventory();
            for (var entry : cached.findFuzzy(fluidKey, FuzzyMode.IGNORE_ALL)) {
                if (entry.getLongValue() < required || !(entry.getKey() instanceof AEFluidKey candidateFluid)) {
                    continue;
                }
                if (candidateFluid.getFluid() == fluidKey.getFluid() &&
                        storage.extract(candidateFluid, required, Actionable.SIMULATE, actionSource) >= required) {
                    return candidateFluid;
                }
            }
            return null;
        }
        if (!(canonical instanceof AEItemKey queryItem)) {
            return null;
        }
        KeyCounter cached = grid.getStorageService().getCachedInventory();
        var fuzzyMatches = cached.findFuzzy(queryItem, FuzzyMode.IGNORE_ALL);
        if (fuzzyMatches.isEmpty()) {
            return null;
        }
        AEItemKey normalizedQuery = null;
        for (var entry : fuzzyMatches) {
            if (entry.getLongValue() < required || !(entry.getKey() instanceof AEItemKey candidate)) continue;
            if (VirtualIngredientRegistry.isVirtualWrapperKey(candidate) ||
                    !VirtualIngredientRegistry.isWithinEntryNbtCap(candidate) ||
                    isSealedOnGrid(candidate)) {
                continue;
            }
            if (normalizedQuery == null) {
                normalizedQuery = VirtualIngredientRegistry.packetNormalizedItemKey(queryItem);
            }
            if (VirtualIngredientRegistry.packetNormalizedItemKey(candidate).equals(normalizedQuery) &&
                    storage.extract(candidate, required, Actionable.SIMULATE, actionSource) >= required) {
                return candidate;
            }
        }
        return null;
    }

    /** Absorbs all currently {@code IN_ME_STOCK} missing virtual catalysts into this machine. */
    public int absorbAllStock() {
        if (isRemote()) return 0;
        List<VirtualSupplyMissingScanner.MissingEntry> entries = getMissingEntries(true);
        int count = 0;
        for (VirtualSupplyMissingScanner.MissingEntry entry : entries) {
            if (entry.status() == VirtualSupplyMissingScanner.MissingStatus.IN_ME_STOCK) {
                if (absorbSingleInternal(entry.key(), false)) {
                    count++;
                }
            }
        }
        if (count > 0) {
            finishBatchSeal();
        }
        return count;
    }

    /**
     * Submits a {@code 1x} (or {@code 1000 mB}) AE2 {@code ICraftingRequester} job for the underlying real material.
     * Never requests {@code gtlcore:virtual_ingredient} itself.
     */
    public boolean requestCraftSingle(@Nullable AEKey rawPayload) {
        return requestCraftSingleInternal(rawPayload, false);
    }

    private boolean requestCraftSingleInternal(@Nullable AEKey rawPayload, boolean respectCooldown) {
        if (isRemote() || rawPayload == null) return false;
        AEKey payload = VirtualIngredientRegistry.canonicalPayload(rawPayload);
        if (payload == null) return false;

        IGrid grid = getMainNode().getGrid();
        Level level = getLevel();
        if (grid == null || level == null || !isOnline()) return false;

        // If ME storage already holds extractable stock (including packet-normalized capability variants), absorb
        // directly rather than wasting a crafting job.
        MEStorage storage = grid.getStorageService().getInventory();
        AEKey extractable = resolveExtractablePayload(grid, storage, payload);
        if (extractable != null && registry.canSeal(extractable) && absorbSingleInternal(extractable, true)) {
            return true;
        }

        ICraftingService craftingService = grid.getCraftingService();
        if (!craftingService.isCraftable(payload) && payload instanceof AEItemKey queryItem) {
            AEItemKey normalizedQuery = VirtualIngredientRegistry.packetNormalizedItemKey(queryItem);
            AEKey fuzzy = craftingService.getFuzzyCraftable(queryItem,
                    candidate -> candidate instanceof AEItemKey candItem &&
                            !VirtualIngredientRegistry.isVirtualWrapperKey(candItem) &&
                            VirtualIngredientRegistry.isWithinEntryNbtCap(candItem) &&
                            !isSealedOnGrid(candItem) &&
                            VirtualIngredientRegistry.packetNormalizedItemKey(candItem).equals(normalizedQuery));
            if (fuzzy != null) {
                payload = fuzzy;
            }
        }

        if (!VirtualIngredientRegistry.isWithinEntryNbtCap(payload) || isSealedOnGrid(payload) ||
                !registry.canSeal(payload)) {
            return false;
        }
        if (payload instanceof AEItemKey itemKey && GTLItems.VIRTUAL_INGREDIENT.isIn(itemKey.getReadOnlyStack())) {
            return false;
        }

        InventorySnapshot invToken = currentInventorySnapshotToken(grid);
        long planningGen = currentPlanningGeneration(grid);
        if (respectCooldown &&
                bridgeCoordinator.isPassiveCraftSuppressed(payload, currentTick(), invToken, planningGen)) {
            return false;
        }
        if (isCraftingOnGrid(payload)) return false;

        if (!craftingService.isCraftable(payload)) {
            return false;
        }

        int maxConcurrent = getMaxConcurrentCrafts();
        if (getGridActiveCraftCount(grid) >= maxConcurrent) {
            return false;
        }

        long required = VirtualSupplyPatternHelper.requiredInputAmount(payload);
        Future<ICraftingPlan> future = craftingService.beginCraftingCalculation(
                level, simulationRequester, payload, required, CalculationStrategy.REPORT_MISSING_ITEMS);
        if (future == null) {
            return false;
        }
        pendingPlans.put(payload,
                new PendingPlan(future, invToken == null ? null : new WeakReference<>(invToken), planningGen));
        bridgeCoordinator.clearCooldown(payload);
        invalidateGridMissingScanners(grid);
        alertGridTick();
        return true;
    }

    /**
     * Absorbs any {@code IN_ME_STOCK} entries first, then schedules up to {@code virtualIngredientMaxConcurrentCrafts}
     * {@code 1x} craft jobs for {@code CRAFTABLE} missing entries (plus any read-only stock entries that are
     * craftable).
     */
    public int requestCraftAllCraftable() {
        if (isRemote()) return 0;
        IGrid grid = getMainNode().getGrid();
        if (grid == null || !isOnline()) return 0;
        List<VirtualSupplyMissingScanner.MissingEntry> entries = getMissingEntries(true);
        int absorbed = 0;
        List<AEKey> readOnlyCraftFallbacks = null;
        ICraftingService craftingService = grid.getCraftingService();
        for (VirtualSupplyMissingScanner.MissingEntry entry : entries) {
            if (entry.status() == VirtualSupplyMissingScanner.MissingStatus.IN_ME_STOCK) {
                if (absorbSingleInternal(entry.key(), false)) {
                    absorbed++;
                } else {
                    boolean canFallback = !entry.crafting() && !isSealedOnGrid(entry.key()) &&
                            registry.canSeal(entry.key()) && craftingService.isCraftable(entry.key());
                    if (canFallback) {
                        if (readOnlyCraftFallbacks == null) {
                            readOnlyCraftFallbacks = new ArrayList<>();
                        }
                        readOnlyCraftFallbacks.add(entry.key());
                    }
                }
            }
        }
        if (absorbed > 0) {
            finishBatchSeal();
        }
        int started = absorbed;
        int maxConcurrent = getMaxConcurrentCrafts();
        if (readOnlyCraftFallbacks != null) {
            for (AEKey fallbackKey : readOnlyCraftFallbacks) {
                if (getGridActiveCraftCount(grid) >= maxConcurrent) break;
                if (requestCraftSingleInternal(fallbackKey, false)) {
                    started++;
                }
            }
        }
        for (VirtualSupplyMissingScanner.MissingEntry entry : entries) {
            if (getGridActiveCraftCount(grid) >= maxConcurrent) break;
            if (entry.status() == VirtualSupplyMissingScanner.MissingStatus.CRAFTABLE && !entry.crafting()) {
                if (requestCraftSingleInternal(entry.key(), false)) {
                    started++;
                }
            }
        }
        return started;
    }

    // ==================== Grid Coordination & Queries (Public API for GUI & Pattern Buffer) ====================

    public boolean containsSealed(@Nullable AEKey payload) {
        AEKey canonical = VirtualIngredientRegistry.canonicalPayload(payload);
        return canonical != null && registry.contains(canonical);
    }

    public boolean isSealedOnGrid(@Nullable AEKey payload) {
        AEKey canonical = VirtualIngredientRegistry.canonicalPayload(payload);
        if (canonical == null) return false;
        if (registry.contains(canonical)) return true;
        IGrid grid = getMainNode().getGrid();
        if (grid == null) return false;
        for (VirtualIngredientSupplyMachine machine : grid.getActiveMachines(VirtualIngredientSupplyMachine.class)) {
            if (machine != null && machine != this && machine.registry.contains(canonical)) {
                return true;
            }
        }
        return false;
    }

    public List<AEItemKey> getSealedItems() {
        return List.copyOf(registry.sealedItems());
    }

    public List<AEFluidKey> getSealedFluids() {
        return List.copyOf(registry.sealedFluids());
    }

    public List<AEKey> getAllSealed() {
        return registry.allSealed();
    }

    public List<VirtualIngredientRegistry.SealedEntrySync> getAllSealedWithSyncIds() {
        return registry.allSealedWithSyncIds();
    }

    @Nullable
    public List<VirtualIngredientRegistry.SealedChange> getSealedChangesSince(long fromRevision) {
        return registry.changesSince(fromRevision);
    }

    public int getSealedItemCount() {
        return registry.itemCount();
    }

    public int getSealedFluidCount() {
        return registry.fluidCount();
    }

    public int getSealedTotalCount() {
        return registry.size();
    }

    public long getSealedRevision() {
        return registry.revision();
    }

    public FluidStack getPartialFluid() {
        FluidStack fluid = fluidIntakeStorage.getFluid();
        return fluid.isEmpty() ? FluidStack.empty() : fluid.copy();
    }

    public List<VirtualSupplyMissingScanner.MissingEntry> getMissingEntries(boolean forceRefresh) {
        flushPendingGridNotification();
        IGrid grid = getMainNode().getGrid();
        if (grid == null || !isOnline()) {
            return List.of();
        }
        VirtualSupplyMissingScanner.ScanSnapshot scan = missingScanner.refreshIfNeeded(
                grid, this::isSealedOnGrid, this::isCraftingOnGrid, computeGridCraftsSignature(grid), forceRefresh);
        if (!bridgedTokenByPayload.isEmpty()) {
            syncObtainableBridgedTokensFromScan(scan);
        }
        return scan.entries();
    }

    public long getMissingScanStamp() {
        return missingScanner.current().stamp();
    }

    public boolean isCraftingActive(@Nullable AEKey payload) {
        AEKey canonical = VirtualIngredientRegistry.canonicalPayload(payload);
        if (canonical == null) return false;
        if (pendingPlans.containsKey(canonical)) return true;
        for (ActiveCraft craft : activeCrafts.values()) {
            if (craft.payload.equals(canonical)) return true;
        }
        return false;
    }

    public boolean isCraftingOnGrid(@Nullable AEKey payload) {
        AEKey canonical = VirtualIngredientRegistry.canonicalPayload(payload);
        if (canonical == null) return false;
        if (isCraftingActive(canonical)) return true;
        IGrid grid = getMainNode().getGrid();
        if (grid == null) return false;
        for (VirtualIngredientSupplyMachine machine : grid.getActiveMachines(VirtualIngredientSupplyMachine.class)) {
            if (machine != null && machine != this && machine.isCraftingActive(canonical)) {
                return true;
            }
        }
        return false;
    }

    public int getActiveCraftCount() {
        return activeCrafts.size() + pendingPlans.size();
    }

    public int getGridActiveCraftCount(@Nullable IGrid grid) {
        if (grid == null) {
            return getActiveCraftCount();
        }
        int total = 0;
        boolean seenSelf = false;
        for (VirtualIngredientSupplyMachine machine : grid.getActiveMachines(VirtualIngredientSupplyMachine.class)) {
            if (machine == null) continue;
            if (machine == this) seenSelf = true;
            total += machine.getActiveCraftCount();
        }
        return seenSelf ? total : total + getActiveCraftCount();
    }

    public boolean isAutoBridgeEnabled() {
        return autoBridgeEnabled;
    }

    public void setAutoBridgeEnabled(boolean enabled) {
        if (this.autoBridgeEnabled == enabled) return;
        this.autoBridgeEnabled = enabled;
        patternsDirty = true;
        missingScanner.invalidate();
        if (!isRemote()) {
            alertAllGridSuppliers();
            markDirty();
        }
    }

    public boolean isPassiveAutoSeedEnabled() {
        return passiveAutoSeedEnabled;
    }

    public void setPassiveAutoSeedEnabled(boolean enabled) {
        if (this.passiveAutoSeedEnabled == enabled) return;
        this.passiveAutoSeedEnabled = enabled;
        if (enabled) {
            bridgeCoordinator.clearAllCooldowns();
        }
        if (!isRemote()) {
            alertAllGridSuppliers();
            markDirty();
        }
    }

    public boolean isGraphEngineActive() {
        return CraftingEngineRouter.useGraph();
    }

    public boolean isServerAutoBridgeConfigEnabled() {
        return ConfigHolder.INSTANCE == null || ConfigHolder.INSTANCE.ae.enableVirtualIngredientAutoBridge;
    }

    public boolean isElectedLeader() {
        return isElectedBridgeLeader();
    }

    public boolean isElectedBridgeLeader() {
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

    public boolean isElectedPassiveLeader() {
        IGrid grid = getMainNode().getGrid();
        if (grid == null || !isOnline() || !passiveAutoSeedEnabled) return false;
        List<VirtualIngredientRegistry.ElectionCandidate<VirtualIngredientSupplyMachine>> candidates = new ArrayList<>();
        for (VirtualIngredientSupplyMachine m : grid.getActiveMachines(VirtualIngredientSupplyMachine.class)) {
            if (m == null) continue;
            boolean eligible = m.isOnline() && m.passiveAutoSeedEnabled;
            candidates.add(new VirtualIngredientRegistry.ElectionCandidate<>(
                    m, VirtualIngredientRegistry.nodePos(m.getLevel(), m.getPos()), eligible));
        }
        return VirtualIngredientRegistry.electLeader(candidates) == this;
    }

    public boolean isDynamicBridgeActive() {
        return isServerAutoBridgeConfigEnabled() && isGraphEngineActive() &&
                autoBridgeEnabled && isOnline() && isElectedBridgeLeader();
    }

    /**
     * Used by {@code MERecipePatternBufferPartMachine} on {@code GRAPH}: returns the sealed canonical token ONLY if
     * this supplier is actively publishing a dynamic {@code ICraftingProvider} pattern for {@code material}.
     */
    @Nullable
    public AEItemKey getBridgedVirtualToken(@Nullable AEKey material) {
        if (!isDynamicBridgeActive() || material == null) return null;
        AEKey canonical = VirtualIngredientRegistry.canonicalPayload(material);
        return canonical == null ? null : bridgedTokenByPayload.get(canonical);
    }

    /**
     * Used by {@code MERecipePatternBufferPartMachine}: returns the bridged virtual token ONLY when this supplier is
     * actively bridging {@code material} AND its latest classified {@code MissingStatus} is obtainable
     * ({@code != MissingStatus.UNAVAILABLE}), preventing {@code UNAVAILABLE} {@code BOTH}-sourced keys from blocking
     * obtainable catalyst alternatives.
     */
    @Nullable
    public AEItemKey getObtainableBridgedVirtualToken(@Nullable AEKey material) {
        if (!isDynamicBridgeActive() || material == null) return null;
        AEKey canonical = VirtualIngredientRegistry.canonicalPayload(material);
        return canonical == null ? null : obtainableBridgedTokenByPayload.get(canonical);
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

    private void unpublishSealedKey(AEKey canonical, boolean invalidateMeCache) {
        AEItemKey wrapper = VirtualIngredientRegistry.toSealedWrapperKey(canonical);
        if (wrapper != null && published.removeLong(wrapper) != 0L) {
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
        return !isDynamicBridgeActive() || pendingReturns.size() >= MAX_PENDING_RETURNS_BEFORE_BUSY;
    }

    @Override
    public boolean pushPattern(IPatternDetails patternDetails, KeyCounter[] inputHolder) {
        if (isRemote() || !isDynamicBridgeActive() || patternDetails == null || inputHolder == null ||
                inputHolder.length == 0) {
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

        long required = VirtualSupplyPatternHelper.requiredInputAmount(payload);
        long delivered = countDeliveredInput(inputHolder, payload);
        if (delivered < required) {
            return false;
        }

        AEItemKey wrapperKey = VirtualIngredientRegistry.toSealedWrapperKey(payload);
        if (wrapperKey == null) {
            return false;
        }

        VirtualIngredientRegistry.PushDecision decision = bridgeCoordinator.resolvePush(isSealedOnGrid(payload));
        if (decision == VirtualIngredientRegistry.PushDecision.SEALED_AND_RETURN) {
            if (!sealPayloadInternal(payload)) {
                if (!isSealedOnGrid(payload)) {
                    // Registry admission cap hit: reject push so CPU keeps the real input instead of losing it.
                    return false;
                }
                refundDeliveredInput(inputHolder, payload, delivered);
            } else if (delivered > required) {
                refundDeliveredInput(inputHolder, payload, delivered - required);
            }
        } else {
            // Concurrent crafting job race: refund the duplicate real input on next tick instead of wasting it.
            refundDeliveredInput(inputHolder, payload, delivered);
        }

        // Never call storage.insert() or ICraftingProvider.requestUpdate() synchronously inside pushPattern().
        addPending(pendingReturns, wrapperKey, 1L);
        patternsDirty = true;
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
                    addPending(pendingRefunds, entry.getKey(), take);
                    remaining -= take;
                }
            }
        }
        if (remaining > 0L) {
            addPending(pendingRefunds, expectedPayload, remaining);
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

    private static void addPending(Object2LongMap<AEKey> map, AEKey key, long amount) {
        if (amount <= 0L || key == null) return;
        long existing = map.getLong(key);
        long sum = existing > Long.MAX_VALUE - amount ? Long.MAX_VALUE : existing + amount;
        map.put(key, sum);
    }

    // ==================== AE2 ICraftingRequester (1x Manual & Passive Auto-Craft) ====================

    @Override
    public ImmutableSet<ICraftingLink> getRequestedJobs() {
        if (activeCrafts.isEmpty()) return ImmutableSet.of();
        ImmutableSet.Builder<ICraftingLink> builder = ImmutableSet.builder();
        for (ActiveCraft craft : activeCrafts.values()) {
            builder.add(craft.link);
        }
        return builder.build();
    }

    @Override
    public long insertCraftedItems(ICraftingLink link, AEKey what, long amount, Actionable mode) {
        if (isRemote() || link == null || what == null || amount <= 0L) return 0L;
        ActiveCraft craft = activeCrafts.get(link.getCraftingID());
        if (craft == null || craft.remainingAmount <= 0L) return 0L;

        AEKey canonical = VirtualIngredientRegistry.canonicalPayload(what);
        if (!craft.payload.equals(canonical)) return 0L;

        boolean isFluid = craft.payload instanceof AEFluidKey;
        if (!isFluid && !(craft.payload instanceof AEItemKey)) return 0L;

        VirtualIngredientRegistry.CraftDeliveryPlan plan = VirtualIngredientRegistry.CraftDeliveryPlan.plan(
                isFluid, craft.remainingAmount, craft.receivedFluid, amount, FLUID_SEAL_AMOUNT,
                isSealedOnGrid(craft.payload));
        if (plan.accepted() <= 0L) return 0L;
        if (mode == Actionable.SIMULATE) {
            return plan.accepted();
        }

        craft.remainingAmount = plan.nextRemaining();
        craft.receivedFluid = plan.nextReceivedFluid();
        boolean needsRefundAlert = false;

        if (plan.refundPriorFluid() > 0L) {
            addPending(pendingRefunds, craft.payload, plan.refundPriorFluid());
            needsRefundAlert = true;
        }

        if (plan.attemptSeal()) {
            if (!sealPayloadInternal(craft.payload)) {
                long toRefund = isFluid ? (FLUID_SEAL_AMOUNT + plan.refundDelivered()) : plan.accepted();
                addPending(pendingRefunds, what, toRefund);
                needsRefundAlert = true;
            } else if (plan.refundDelivered() > 0L) {
                addPending(pendingRefunds, what, plan.refundDelivered());
                needsRefundAlert = true;
            }
        } else if (plan.refundDelivered() > 0L) {
            // Early-sealed while craft was in-flight: still accept so GRAPH settles cleanly, then refund next tick.
            addPending(pendingRefunds, what, plan.refundDelivered());
            needsRefundAlert = true;
        }

        if (needsRefundAlert) {
            alertGridTick();
        }
        markDirty();
        return plan.accepted();
    }

    @Override
    public void jobStateChange(ICraftingLink link) {
        if (link == null) return;
        if (!link.isDone() && !link.isCanceled()) return;

        ActiveCraft removed = activeCrafts.remove(link.getCraftingID());
        if (removed != null) {
            if (removed.receivedFluid > 0L) {
                addPending(pendingRefunds, removed.payload, removed.receivedFluid);
                removed.receivedFluid = 0L;
                alertGridTick();
            }
            IGrid grid = getMainNode().getGrid();
            if (!isSealedOnGrid(removed.payload)) {
                // Transient cancel/termination of an already-submitted craft: set timed cooldown only (never lock on
                // InventorySnapshot) so passive auto-seed retries once the 600t cooldown expires.
                bridgeCoordinator.recordFailureCooldown(removed.payload, currentTick(),
                        PASSIVE_CRAFT_RETRY_COOLDOWN_TICKS);
            }
            invalidateGridMissingScanners(grid);
            markDirty();
        }
    }

    // ==================== AE2 IGridTickable (Deferred Flushes, Dynamic Patterns & Passive Seed) ====================

    @Override
    public TickingRequest getTickingRequest(IGridNode node) {
        return new TickingRequest(1, 20, false, true);
    }

    @Override
    public TickRateModulation tickingRequest(IGridNode node, int ticksSinceLastCall) {
        if (isRemote()) return TickRateModulation.SLEEP;

        if (!refundsSavedToLiveDrop.isEmpty() && currentTick() != liveDropSnapshotTick) {
            refundsSavedToLiveDrop.clear();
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

        // 1. Auto-refund any partial buffered fluid already sealed elsewhere on the grid, then flush pending queues.
        refundPartialFluidIfSealedOnGrid();
        flushPendingQueues(grid);

        // 2. Poll finished ICraftingPlan futures and submit 1x jobs.
        pollPendingPlans(grid);

        // 3. Periodic / dirty scan, dynamic ICraftingProvider reconciliation, and optional passive seeding.
        ticksSinceScan += Math.max(1, ticksSinceLastCall);
        int scanInterval = getScanIntervalTicks();
        if (patternsDirty || ticksSinceScan >= scanInterval) {
            ticksSinceScan = 0;
            patternsDirty = false;

            boolean bridgeActive = isDynamicBridgeActive();
            boolean passiveActive = passiveAutoSeedEnabled && isElectedPassiveLeader();
            if (passiveActive) {
                bridgeCoordinator.pruneExpiredCooldowns(currentTick(),
                        currentInventorySnapshotToken(grid), currentPlanningGeneration(grid));
            } else {
                bridgeCoordinator.pruneExpiredCooldowns(currentTick());
            }

            if (bridgeActive || passiveActive) {
                VirtualSupplyMissingScanner.ScanSnapshot scan = missingScanner.refreshIfNeeded(
                        grid, this::isSealedOnGrid, this::isCraftingOnGrid, computeGridCraftsSignature(grid),
                        true, false);

                if (bridgeActive) {
                    reconcileDynamicBridgePatterns(scan);
                } else {
                    clearDynamicBridgePatterns(true);
                }

                if (passiveActive) {
                    tickPassiveAutoSeed(grid, scan);
                    flushPendingGridNotification();
                }
            } else {
                clearDynamicBridgePatterns(true);
            }
        }

        boolean needsUrgent = gridNotifyPending || !pendingReturns.isEmpty() || !pendingRefunds.isEmpty() ||
                !pendingPlans.isEmpty() || patternsDirty;
        return needsUrgent ? TickRateModulation.URGENT : TickRateModulation.SLOWER;
    }

    private void flushPendingQueues(IGrid grid) {
        if (pendingReturns.isEmpty() && pendingRefunds.isEmpty()) return;

        MEStorage storage = grid.getStorageService().getInventory();
        boolean changed = false;

        // Only flush virtual wrapper token returns while online (so this supplier is mounted at Integer.MAX_VALUE - 1
        // and never leaks virtual wrapper items into regular ME storage cells while unmounted).
        if (getMainNode().isOnline() && !pendingReturns.isEmpty()) {
            var it = Object2LongMaps.fastIterator(pendingReturns);
            while (it.hasNext()) {
                var entry = it.next();
                long amount = entry.getLongValue();
                if (amount <= 0L) {
                    it.remove();
                    continue;
                }
                long inserted = storage.insert(entry.getKey(), amount, Actionable.MODULATE, actionSource);
                if (inserted > 0L) {
                    changed = true;
                    if (inserted >= amount) {
                        it.remove();
                    } else {
                        entry.setValue(amount - inserted);
                    }
                }
            }
        }

        if (!pendingRefunds.isEmpty()) {
            var it = Object2LongMaps.fastIterator(pendingRefunds);
            while (it.hasNext()) {
                var entry = it.next();
                long amount = entry.getLongValue();
                if (amount <= 0L) {
                    it.remove();
                    continue;
                }
                long inserted = storage.insert(entry.getKey(), amount, Actionable.MODULATE, actionSource);
                if (inserted > 0L) {
                    changed = true;
                    if (inserted >= amount) {
                        it.remove();
                    } else {
                        entry.setValue(amount - inserted);
                    }
                }
            }
        }

        if (changed) {
            markDirty();
        }
    }

    private void pollPendingPlans(IGrid grid) {
        if (pendingPlans.isEmpty()) return;
        ICraftingService craftingService = grid.getCraftingService();
        Iterator<Map.Entry<AEKey, PendingPlan>> it = pendingPlans.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<AEKey, PendingPlan> entry = it.next();
            PendingPlan pending = entry.getValue();
            Future<ICraftingPlan> future = pending.future();
            if (!future.isDone()) continue;
            AEKey payload = entry.getKey();
            Object submittedInv = pending.submittedInventoryRef() == null ? null :
                    pending.submittedInventoryRef().get();
            long submittedPlanGen = pending.submittedPlanningGen();
            it.remove();
            try {
                ICraftingPlan plan = future.get();
                if (isSealedOnGrid(payload)) {
                    invalidateGridMissingScanners(grid);
                    continue;
                }
                if (plan == null) {
                    bridgeCoordinator.recordFailureCooldown(payload, currentTick(),
                            PASSIVE_CRAFT_RETRY_COOLDOWN_TICKS);
                    invalidateGridMissingScanners(grid);
                    continue;
                }
                if (plan.simulation() || !plan.missingItems().isEmpty()) {
                    // Structural missing-ingredient failure: suppress until InventorySnapshot or planningGen changes.
                    bridgeCoordinator.recordStructuralPlanFailure(payload, currentTick(),
                            PASSIVE_CRAFT_RETRY_COOLDOWN_TICKS, submittedInv, submittedPlanGen);
                    invalidateGridMissingScanners(grid);
                    continue;
                }
                ICraftingSubmitResult result = craftingService.submitJob(plan, this, null, false, actionSource);
                if (result.successful() && result.link() != null) {
                    long required = VirtualSupplyPatternHelper.requiredInputAmount(payload);
                    activeCrafts.put(result.link().getCraftingID(),
                            new ActiveCraft(result.link(), payload, required, 0L));
                    markDirty();
                } else {
                    // Transient submission failure (e.g. all CPUs busy): timed cooldown only so retry fires once free.
                    bridgeCoordinator.recordFailureCooldown(payload, currentTick(),
                            PASSIVE_CRAFT_RETRY_COOLDOWN_TICKS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                bridgeCoordinator.recordFailureCooldown(payload, currentTick(), PASSIVE_CRAFT_RETRY_COOLDOWN_TICKS);
            } catch (ExecutionException | RuntimeException e) {
                bridgeCoordinator.recordFailureCooldown(payload, currentTick(), PASSIVE_CRAFT_RETRY_COOLDOWN_TICKS);
            }
            invalidateGridMissingScanners(grid);
        }
    }

    private void reconcileDynamicBridgePatterns(VirtualSupplyMissingScanner.ScanSnapshot scan) {
        Level level = getLevel();
        if (level == null) return;
        Set<AEKey> desiredPayloads = scan.bridgeablePayloads();
        Set<AEKey> admissiblePayloads = desiredPayloads;
        if (!desiredPayloads.isEmpty()) {
            LinkedHashSet<AEKey> filtered = new LinkedHashSet<>(desiredPayloads.size());
            for (AEKey payload : desiredPayloads) {
                if (VirtualIngredientRegistry.isWithinEntryNbtCap(payload) && registry.canSeal(payload)) {
                    filtered.add(payload);
                }
            }
            admissiblePayloads = filtered;
        }
        boolean patternsChanged = bridgeCoordinator.reconcilePublishedKeys(admissiblePayloads);
        if (patternsChanged) {
            activePatternToPayload.clear();
            bridgedTokenByPayload.clear();
            Set<AEKey> canonicalPublished = bridgeCoordinator.publishedBridgeKeys();
            List<IPatternDetails> nextPatterns = new ArrayList<>(canonicalPublished.size());
            for (AEKey payload : canonicalPublished) {
                IPatternDetails pattern = VirtualSupplyPatternHelper.getOrCreatePattern(payload, level, patternCache);
                AEItemKey token = VirtualIngredientRegistry.toSealedWrapperKey(payload);
                if (pattern != null && token != null) {
                    nextPatterns.add(pattern);
                    activePatternToPayload.put(pattern, payload);
                    bridgedTokenByPayload.put(payload, token);
                }
            }
            publishedPatterns = List.copyOf(nextPatterns);
            if (patternCache.size() > Math.max(512, canonicalPublished.size() * 2)) {
                patternCache.keySet().retainAll(canonicalPublished);
            }
        }
        syncObtainableBridgedTokensFromScan(scan);
        if (patternsChanged) {
            ICraftingProvider.requestUpdate(getMainNode());
        }
    }

    private void syncObtainableBridgedTokensFromScan(VirtualSupplyMissingScanner.ScanSnapshot scan) {
        Set<AEKey> desiredObtainable = new LinkedHashSet<>();
        for (VirtualSupplyMissingScanner.MissingEntry entry : scan.entries()) {
            if (entry.status() != VirtualSupplyMissingScanner.MissingStatus.UNAVAILABLE &&
                    bridgedTokenByPayload.containsKey(entry.key())) {
                desiredObtainable.add(entry.key());
            }
        }
        bridgeCoordinator.reconcileObtainableKeys(desiredObtainable);
        obtainableBridgedTokenByPayload.clear();
        for (AEKey key : bridgeCoordinator.obtainableBridgeKeys()) {
            AEItemKey token = bridgedTokenByPayload.get(key);
            if (token != null) {
                obtainableBridgedTokenByPayload.put(key, token);
            }
        }
    }

    private void clearDynamicBridgePatterns(boolean notifyGrid) {
        if (!bridgeCoordinator.clearPublishedKeys() && publishedPatterns.isEmpty() &&
                obtainableBridgedTokenByPayload.isEmpty()) {
            return;
        }
        activePatternToPayload.clear();
        bridgedTokenByPayload.clear();
        obtainableBridgedTokenByPayload.clear();
        publishedPatterns = List.of();
        if (notifyGrid && getMainNode().isReady()) {
            ICraftingProvider.requestUpdate(getMainNode());
        }
    }

    private void tickPassiveAutoSeed(IGrid grid, VirtualSupplyMissingScanner.ScanSnapshot scan) {
        int absorbed = 0;
        List<AEKey> readOnlyCraftFallbacks = null;
        ICraftingService craftingService = grid.getCraftingService();
        for (VirtualSupplyMissingScanner.MissingEntry entry : scan.entries()) {
            if (entry.status() != VirtualSupplyMissingScanner.MissingStatus.IN_ME_STOCK) {
                continue;
            }
            if (absorbed >= MAX_PASSIVE_ABSORBS_PER_CYCLE) {
                break;
            }
            if (absorbSingleInternal(entry.key(), false)) {
                absorbed++;
            } else {
                boolean canFallback = !entry.crafting() && !isSealedOnGrid(entry.key()) &&
                        registry.canSeal(entry.key()) && craftingService.isCraftable(entry.key());
                if (canFallback) {
                    if (readOnlyCraftFallbacks == null) {
                        readOnlyCraftFallbacks = new ArrayList<>();
                    }
                    readOnlyCraftFallbacks.add(entry.key());
                }
            }
        }
        if (absorbed > 0) {
            finishBatchSeal();
        }
        int maxConcurrent = getMaxConcurrentCrafts();
        if (readOnlyCraftFallbacks != null) {
            for (AEKey fallbackKey : readOnlyCraftFallbacks) {
                if (getGridActiveCraftCount(grid) >= maxConcurrent) return;
                requestCraftSingleInternal(fallbackKey, true);
            }
        }
        for (VirtualSupplyMissingScanner.MissingEntry entry : scan.entries()) {
            if (getGridActiveCraftCount(grid) >= maxConcurrent) break;
            if (entry.status() == VirtualSupplyMissingScanner.MissingStatus.CRAFTABLE && !entry.crafting()) {
                requestCraftSingleInternal(entry.key(), true);
            }
        }
    }

    private void cancelPendingPlanFutures() {
        for (PendingPlan pending : pendingPlans.values()) {
            pending.future().cancel(true);
        }
        pendingPlans.clear();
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

    private void invalidateGridMissingScanners(@Nullable IGrid grid) {
        missingScanner.invalidate();
        if (grid == null) return;
        for (VirtualIngredientSupplyMachine m : grid.getActiveMachines(VirtualIngredientSupplyMachine.class)) {
            if (m != null && m != this) {
                m.missingScanner.invalidate();
            }
        }
    }

    @Nullable
    private static InventorySnapshot currentInventorySnapshotToken(IGrid grid) {
        IStorageService storageService = grid.getStorageService();
        storageService.getCachedInventory();
        return storageService instanceof InventorySnapshotVersion version ?
                version.gtlcore$inventorySnapshot() : null;
    }

    private static long currentPlanningGeneration(IGrid grid) {
        ICraftingService craftingService = grid.getCraftingService();
        return craftingService instanceof GraphRequestTracker tracker ?
                tracker.gtlcore$graphPlanningGeneration() : -1L;
    }

    private long currentTick() {
        Level level = getLevel();
        return level == null ? 0L : level.getGameTime();
    }

    private int getScanIntervalTicks() {
        return ConfigHolder.INSTANCE == null ? 20 :
                Math.max(5, ConfigHolder.INSTANCE.ae.virtualIngredientScanIntervalTicks);
    }

    private int getMaxConcurrentCrafts() {
        return ConfigHolder.INSTANCE == null ? 4 :
                Math.max(1, ConfigHolder.INSTANCE.ae.virtualIngredientMaxConcurrentCrafts);
    }

    private int computeLocalCraftsSignature() {
        int h = activeCrafts.size() * 31 + pendingPlans.size();
        for (UUID id : activeCrafts.keySet()) {
            h = 31 * h + id.hashCode();
        }
        for (AEKey key : pendingPlans.keySet()) {
            h = 31 * h + key.hashCode();
        }
        return h;
    }

    private int computeGridCraftsSignature(@Nullable IGrid grid) {
        if (grid == null) {
            return computeLocalCraftsSignature();
        }
        int sum = 0;
        int xor = 0;
        int activeMachinesWithCrafts = 0;
        boolean seenSelf = false;
        for (VirtualIngredientSupplyMachine m : grid.getActiveMachines(VirtualIngredientSupplyMachine.class)) {
            if (m == null) continue;
            if (m == this) seenSelf = true;
            if (m.getActiveCraftCount() == 0) continue;
            int mh = Long.hashCode(m.getPos().asLong()) * 31 + m.computeLocalCraftsSignature();
            mh ^= (mh >>> 16);
            sum += mh;
            xor ^= mh;
            activeMachinesWithCrafts++;
        }
        if (!seenSelf && getActiveCraftCount() > 0) {
            int mh = Long.hashCode(getPos().asLong()) * 31 + computeLocalCraftsSignature();
            mh ^= (mh >>> 16);
            sum += mh;
            xor ^= mh;
            activeMachinesWithCrafts++;
        }
        return (sum * 31 + xor) * 31 + activeMachinesWithCrafts;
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
                hasInFlightCraftFluid(),
                autoBridgeEnabled,
                passiveAutoSeedEnabled);
    }

    private boolean hasInFlightCraftFluid() {
        for (ActiveCraft craft : activeCrafts.values()) {
            if (craft.receivedFluid > 0L) {
                return true;
            }
        }
        return false;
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
            saveKeyAmountMap(tag, TAG_PENDING_RETURNS, pendingReturns);
            saveKeyAmountMap(tag, TAG_PENDING_REFUNDS, pendingRefunds);
            saveCraftingLinks(tag);
        }
    }

    @Override
    public void loadCustomPersistedData(@NotNull CompoundTag tag) {
        super.loadCustomPersistedData(tag);
        if (tag.getCompound("ForgeData").getBoolean("isAllFacing")) {
            getMainNode().setExposedOnSides(EnumSet.allOf(Direction.class));
        }
        registry.loadAndMigrate(tag);
        loadKeyAmountMap(tag, TAG_PENDING_RETURNS, pendingReturns);
        loadKeyAmountMap(tag, TAG_PENDING_REFUNDS, pendingRefunds);
        enqueueUnmigratedLegacyRefunds();
        // Must run AFTER loadKeyAmountMap(pendingRefunds) so an already-sealed partial fluid appends rather than gets
        // cleared.
        loadPartialFluid(tag);
        loadCraftingLinks(tag);
        rebuildPublishedKeys(false);
        patternsDirty = true;
    }

    @Override
    public void saveToItem(CompoundTag tag) {
        int maxDropBytes = VirtualIngredientRegistry.MAX_TOTAL_SEALED_NBT_BYTES;
        if (isInValid()) {
            // Real block harvest after onMachineRemoved(): flush what ME can take now, persist refunds within the
            // unified 1 MiB drop budget, spill any over-budget AEItemKey entries directly into the world, and clear.
            refundsSavedToLiveDrop.clear();
            refundsSavedToDropItem = true;
            preparePendingRefundsForRemoval();
            registry.saveForDrop(tag, maxDropBytes);
            savePartialFluidForDrop(tag, maxDropBytes, true);
            savePendingRefundsForDrop(tag, pendingRefunds, maxDropBytes, true, null);
            pendingRefunds.clear();
        } else {
            // Machine is still live (!isRemoved(), e.g. read-only getDrops() inspection OR Explosion / destroyBlock
            // calling getDrops() right before onRemove()): flush ready pendingRefunds non-destructively without
            // cancelling live activeCrafts, and snapshot fitting pendingRefunds + in-flight craft fluid.
            IGrid grid = getMainNode().getGrid();
            if (grid != null) {
                flushPendingQueues(grid);
            }
            Object2LongMap<AEKey> snapshotRefunds = new Object2LongOpenHashMap<>(pendingRefunds);
            for (ActiveCraft craft : activeCrafts.values()) {
                if (craft.receivedFluid > 0L) {
                    addPending(snapshotRefunds, craft.payload, craft.receivedFluid);
                }
            }
            refundsSavedToLiveDrop.clear();
            liveDropSnapshotTick = currentTick();
            registry.saveForDrop(tag, maxDropBytes);
            savePartialFluidForDrop(tag, maxDropBytes, false);
            savePendingRefundsForDrop(tag, snapshotRefunds, maxDropBytes, false, refundsSavedToLiveDrop);
        }
        if (!autoBridgeEnabled) {
            tag.putBoolean(TAG_AUTO_BRIDGE, false);
        }
        if (passiveAutoSeedEnabled) {
            tag.putBoolean(TAG_PASSIVE_SEED, true);
        }
    }

    @Override
    public void loadFromItem(CompoundTag tag) {
        refundsSavedToDropItem = false;
        refundsSavedToLiveDrop.clear();
        registry.loadAndMigrate(tag);
        loadKeyAmountMap(tag, TAG_PENDING_REFUNDS, pendingRefunds);
        enqueueUnmigratedLegacyRefunds();
        // Must run AFTER loadKeyAmountMap(pendingRefunds) so any already-sealed partial fluid refund is preserved.
        loadPartialFluid(tag);
        if (tag.contains(TAG_AUTO_BRIDGE, Tag.TAG_BYTE)) {
            autoBridgeEnabled = tag.getBoolean(TAG_AUTO_BRIDGE);
        } else {
            autoBridgeEnabled = true;
        }
        if (tag.contains(TAG_PASSIVE_SEED, Tag.TAG_BYTE)) {
            passiveAutoSeedEnabled = tag.getBoolean(TAG_PASSIVE_SEED);
        } else {
            passiveAutoSeedEnabled = false;
        }
        rebuildPublishedKeys(false);
        patternsDirty = true;
        if (!pendingRefunds.isEmpty()) {
            alertGridTick();
        }
    }

    private void enqueueUnmigratedLegacyRefunds() {
        for (ItemStack refundStack : registry.drainUnmigratedLegacyRefunds()) {
            if (refundStack == null || refundStack.isEmpty()) continue;
            AEItemKey key = AEItemKey.of(refundStack);
            if (key != null) {
                addPending(pendingRefunds, key, refundStack.getCount());
            }
        }
    }

    private void savePartialFluid(CompoundTag tag) {
        FluidStack partial = fluidIntakeStorage.getFluid();
        if (!partial.isEmpty()) {
            tag.put(TAG_PARTIAL_FLUID, partial.saveToTag(new CompoundTag()));
        }
    }

    private void savePartialFluidForDrop(CompoundTag tag, int maxTotalBytes, boolean spillOnOverflow) {
        FluidStack partial = fluidIntakeStorage.getFluid();
        if (partial.isEmpty()) return;
        CompoundTag fluidNbt = partial.saveToTag(new CompoundTag());
        if (tag.sizeInBytes() + fluidNbt.sizeInBytes() + 64 <= maxTotalBytes) {
            tag.put(TAG_PARTIAL_FLUID, fluidNbt);
            return;
        }
        if (spillOnOverflow && getLevel() instanceof ServerLevel serverLevel) {
            AEFluidKey fluidKey = toPreservedFluidKey(partial);
            long left = fluidKey == null ? partial.getAmount() :
                    pushSingleFluidToNeighbors(serverLevel, getPos(), fluidKey, partial.getAmount());
            if (left > 0L) {
                GTLCore.LOGGER.warn("Omitted oversized partialFluid ({} B, {} mB left) from dropped supplier item NBT",
                        fluidNbt.sizeInBytes(), left);
            }
        }
    }

    private void savePendingRefundsForDrop(CompoundTag tag, Object2LongMap<AEKey> map, int maxTotalBytes,
                                           boolean spillExcessToWorld,
                                           @Nullable Object2LongMap<AEKey> recordedSaved) {
        if (map.isEmpty()) return;
        int runningBytes = tag.sizeInBytes() + 64;
        int stacksDropped = 0;
        ListTag list = new ListTag();
        Level level = getLevel();
        for (var entry : Object2LongMaps.fastIterable(map)) {
            long amount = entry.getLongValue();
            if (amount <= 0L) continue;
            AEKey key = entry.getKey();
            CompoundTag itemTag = new CompoundTag();
            itemTag.put(TAG_KEY, key.toTagGeneric());
            itemTag.putLong(TAG_AMOUNT, amount);
            int entryBytes = itemTag.sizeInBytes() + 16;
            if (runningBytes + entryBytes <= maxTotalBytes) {
                list.add(itemTag);
                runningBytes += entryBytes;
                if (recordedSaved != null) {
                    recordedSaved.put(key, amount);
                }
            } else if (spillExcessToWorld && level instanceof ServerLevel serverLevel) {
                if (key instanceof AEItemKey itemKey) {
                    stacksDropped = dropItemKeyToWorld(serverLevel, getPos(), itemKey, amount, stacksDropped);
                } else if (key instanceof AEFluidKey fluidKey) {
                    long left = pushSingleFluidToNeighbors(serverLevel, getPos(), fluidKey, amount);
                    if (left > 0L) {
                        GTLCore.LOGGER.warn("Omitted over-budget fluid refund '{}' ({} mB) from dropped supplier NBT",
                                fluidKey.getId(), left);
                    }
                }
            }
        }
        if (!list.isEmpty()) {
            tag.put(TAG_PENDING_REFUNDS, list);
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
                    GTLCore.LOGGER.warn("Stripped oversized partialFluid NBT ({} B) on virtual supplier load",
                            preservedTag.sizeInBytes());
                    preservedTag = null;
                }
                if (registry.contains(canonicalFluid)) {
                    addPending(pendingRefunds, AEFluidKey.of(loaded.getFluid(), preservedTag), loaded.getAmount());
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

    private static void saveKeyAmountMap(CompoundTag tag, String keyName, Object2LongMap<AEKey> map) {
        if (map.isEmpty()) return;
        ListTag list = new ListTag();
        for (var entry : Object2LongMaps.fastIterable(map)) {
            if (entry.getLongValue() <= 0L) continue;
            CompoundTag itemTag = new CompoundTag();
            itemTag.put(TAG_KEY, entry.getKey().toTagGeneric());
            itemTag.putLong(TAG_AMOUNT, entry.getLongValue());
            list.add(itemTag);
        }
        if (!list.isEmpty()) {
            tag.put(keyName, list);
        }
    }

    private static void loadKeyAmountMap(CompoundTag tag, String keyName, Object2LongMap<AEKey> map) {
        map.clear();
        if (!tag.contains(keyName, Tag.TAG_LIST)) return;
        ListTag list = tag.getList(keyName, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entryTag = list.getCompound(i);
            AEKey key = AEKey.fromTagGeneric(entryTag.getCompound(TAG_KEY));
            long amount = entryTag.getLong(TAG_AMOUNT);
            if (key != null && amount > 0L) {
                addPending(map, key, amount);
            }
        }
    }

    private void saveCraftingLinks(CompoundTag tag) {
        if (activeCrafts.isEmpty()) return;
        ListTag list = new ListTag();
        for (ActiveCraft craft : activeCrafts.values()) {
            if (craft.link.isDone() || craft.link.isCanceled()) continue;
            CompoundTag entryTag = new CompoundTag();
            CompoundTag linkTag = new CompoundTag();
            craft.link.writeToNBT(linkTag);
            entryTag.put(TAG_LINK, linkTag);
            entryTag.put(TAG_KEY, craft.payload.toTagGeneric());
            entryTag.putLong(TAG_AMOUNT, craft.remainingAmount);
            entryTag.putLong(TAG_RECEIVED_FLUID, craft.receivedFluid);
            list.add(entryTag);
        }
        if (!list.isEmpty()) {
            tag.put(TAG_CRAFTING_LINKS, list);
        }
    }

    private void loadCraftingLinks(CompoundTag tag) {
        activeCrafts.clear();
        if (!tag.contains(TAG_CRAFTING_LINKS, Tag.TAG_LIST)) return;
        ListTag list = tag.getList(TAG_CRAFTING_LINKS, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entryTag = list.getCompound(i);
            AEKey payload = VirtualIngredientRegistry.canonicalPayload(
                    AEKey.fromTagGeneric(entryTag.getCompound(TAG_KEY)));
            if (payload == null) continue;
            ICraftingLink link = StorageHelper.loadCraftingLink(entryTag.getCompound(TAG_LINK), this);
            if (link == null || link.isDone() || link.isCanceled()) continue;
            long remaining = entryTag.getLong(TAG_AMOUNT);
            long receivedFluid = entryTag.getLong(TAG_RECEIVED_FLUID);
            activeCrafts.put(link.getCraftingID(), new ActiveCraft(link, payload, remaining, receivedFluid));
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
        return VirtualSupplyBrowserWidget.createUI(this, entityPlayer);
    }
}
