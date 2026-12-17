package org.gtlcore.gtlcore.common.machine;

import org.gtlcore.gtlcore.api.gui.VirtualSupplyBrowserWidget;
import org.gtlcore.gtlcore.common.data.GTLItems;
import org.gtlcore.gtlcore.common.item.VirtualIngredientBehavior;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyMissingScanner;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyPatternHelper;
import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.integration.ae2.graph.CraftingEngineRouter;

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

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandlerItem;

import appeng.api.config.Actionable;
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

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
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
    private List<IPatternDetails> publishedPatterns = List.of();
    private boolean patternsDirty = false;
    private int ticksSinceScan = 0;

    /** Deferred next-tick outputs & concurrent-race refunds (world-persisted, omitted from item drops). */
    private final Object2LongMap<AEKey> pendingReturns = new Object2LongOpenHashMap<>();
    private final Object2LongMap<AEKey> pendingRefunds = new Object2LongOpenHashMap<>();

    /** ICraftingRequester state for one-click & optional passive 1x auto-craft jobs. */
    private final Map<UUID, ActiveCraft> activeCrafts = new LinkedHashMap<>();
    private final Map<AEKey, Future<ICraftingPlan>> pendingPlans = new LinkedHashMap<>();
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
        super.onUnload();
    }

    @Override
    public void onMachineRemoved() {
        cancelPendingPlanFutures();
        IGrid grid = getMainNode().getGrid();
        // Cancel active crafts FIRST so any partial fluid received is moved into pendingRefunds before flushing.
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
        if (grid != null) {
            flushPendingQueues(grid);
        }
        pendingReturns.clear();
        pendingRefunds.clear();
        patternCache.clear();
        clearDynamicBridgePatterns(false);
        missingScanner.clear();
        if (grid != null) {
            alertOtherGridSuppliers(grid);
        }
        IMachineLife.super.onMachineRemoved();
    }

    @Override
    public void onMainNodeStateChanged(IGridNodeListener.@NotNull State reason) {
        IGridConnectedMachine.super.onMainNodeStateChanged(reason);
        setOnline(getMainNode().isOnline());
        patternsDirty = true;
        missingScanner.invalidate();
        IGrid grid = getMainNode().getGrid();
        if (getMainNode().isOnline()) {
            alertAllGridSuppliers();
        } else {
            clearDynamicBridgePatterns(false);
            if (grid != null) {
                alertOtherGridSuppliers(grid);
            }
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
            if (tank != 0 || resource == null || resource.isEmpty()) return 0L;
            // Strip fluid NBT so partial fills of the same fluid accumulate cleanly toward the tagless canonical key.
            FluidStack normalized = FluidStack.create(resource.getFluid(), resource.getAmount());
            if (!canAcceptExternalFluid(normalized)) return 0L;

            long filled = super.fill(tank, normalized, simulate, notifyChanges);
            if (!simulate && filled > 0L && !isRemote()) {
                FluidStack current = getFluid();
                if (!current.isEmpty() && current.getAmount() >= FLUID_SEAL_AMOUNT) {
                    AEFluidKey fluidKey = AEFluidKey.of(current.getFluid());
                    setFluid(FluidStack.empty());
                    sealPayloadInternal(fluidKey);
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
        return payload != null && !isSealedOnGrid(payload);
    }

    private boolean canAcceptExternalFluid(FluidStack stack) {
        if (stack == null || stack.isEmpty() || stack.getFluid() == Fluids.EMPTY) return false;
        AEFluidKey fluidKey = AEFluidKey.of(stack.getFluid());
        if (isSealedOnGrid(fluidKey)) return false;
        FluidStack current = fluidIntakeStorage.getFluid();
        return current.isEmpty() || current.getFluid().equals(stack.getFluid());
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
        // Clear any matching partial fluid buffer if this fluid was sealed via GUI/ME absorb/craft.
        if (canonical instanceof AEFluidKey fluidKey) {
            FluidStack partial = fluidIntakeStorage.getFluid();
            if (!partial.isEmpty() && partial.getFluid().equals(fluidKey.getFluid())) {
                fluidIntakeStorage.setFluid(FluidStack.empty());
            }
        }
        bridgeCoordinator.clearCooldown(canonical);
        rebuildPublishedKeys(true);
        patternsDirty = true;
        missingScanner.invalidate();
        alertAllGridSuppliers();
        markDirty();
        return true;
    }

    /** Destroys a sealed entry from this machine without refunding any item or fluid. */
    public boolean destroySealed(@Nullable AEKey payload) {
        if (isRemote() || payload == null) return false;
        AEKey canonical = VirtualIngredientRegistry.canonicalPayload(payload);
        if (canonical == null || !registry.destroy(canonical)) {
            return false;
        }
        rebuildPublishedKeys(true);
        patternsDirty = true;
        missingScanner.invalidate();
        alertAllGridSuppliers();
        markDirty();
        return true;
    }

    /**
     * Attempts to seal a raw item, bound {@code gtlcore:virtual_ingredient}, or filled fluid container (draining
     * {@code 1000 mB} and returning the emptied container) dropped into the GUI intake slot.
     */
    public GuiSealOutcome trySealFromGuiStack(ItemStack input) {
        if (input == null || input.isEmpty()) {
            return new GuiSealOutcome(SealResult.INVALID, ItemStack.EMPTY, null);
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
            if (isRemote()) {
                return new GuiSealOutcome(SealResult.SEALED,
                        input.getCount() <= 1 ? ItemStack.EMPTY : input.copyWithCount(input.getCount() - 1), payload);
            }
            if (sealPayloadInternal(payload)) {
                ItemStack remainder = input.getCount() <= 1 ? ItemStack.EMPTY :
                        input.copyWithCount(input.getCount() - 1);
                return new GuiSealOutcome(SealResult.SEALED, remainder, payload);
            }
            return new GuiSealOutcome(SealResult.ALREADY_SEALED, input, payload);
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
                return new GuiSealOutcome(SealResult.ALREADY_SEALED, input, fluidKey);
            }
        }

        // 3. Regular raw item.
        AEItemKey itemKey = AEItemKey.of(single);
        if (isSealedOnGrid(itemKey)) {
            return new GuiSealOutcome(SealResult.ALREADY_SEALED, input, itemKey);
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
        return new GuiSealOutcome(SealResult.ALREADY_SEALED, input, itemKey);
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
     * On {@link SealResult#SEALED}, any emptied fluid container is returned directly to {@code player}'s inventory so
     * the slot stays empty for rapid consecutive feeding. Rejected items remain safely in slot 0 (and the GUI's close
     * listener should return any remaining slot-0 stack to {@code player}).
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
                    super.setStackInSlot(slot, stack);
                    return;
                }
                ItemStack single = stack.getCount() > 1 ? stack.copyWithCount(1) : stack;
                ItemStack extras = stack.getCount() > 1 ? stack.copyWithCount(stack.getCount() - 1) : ItemStack.EMPTY;
                GuiSealOutcome outcome = trySealFromGuiStack(single);
                if (outcome.result() == SealResult.SEALED) {
                    if (!outcome.remainder().isEmpty()) {
                        player.getInventory().placeItemBackInInventory(outcome.remainder());
                    }
                    if (!extras.isEmpty()) {
                        player.getInventory().placeItemBackInInventory(extras);
                    }
                    super.setStackInSlot(0, ItemStack.EMPTY);
                } else {
                    if (!extras.isEmpty()) {
                        player.getInventory().placeItemBackInInventory(extras);
                    }
                    super.setStackInSlot(0, outcome.remainder());
                }
                if (outcomeCallback != null) {
                    outcomeCallback.accept(outcome);
                }
            }
        };
    }

    // ==================== ME Stock Absorption & 1x Auto-Crafting Actions ====================

    /** Absorbs 1x item or 1000 mB fluid directly from live ME storage and seals it into this machine. */
    public boolean absorbSingle(@Nullable AEKey rawPayload) {
        if (isRemote() || rawPayload == null || VirtualIngredientRegistry.isVirtualWrapperKey(rawPayload)) {
            return false;
        }
        AEKey payload = VirtualIngredientRegistry.canonicalPayload(rawPayload);
        if (payload == null || isSealedOnGrid(payload)) return false;

        IGrid grid = getMainNode().getGrid();
        if (grid == null || !isOnline()) return false;

        MEStorage storage = grid.getStorageService().getInventory();
        long required = VirtualSupplyPatternHelper.requiredInputAmount(payload);
        if (storage.extract(payload, required, Actionable.SIMULATE, actionSource) < required) {
            return false;
        }
        long extracted = storage.extract(payload, required, Actionable.MODULATE, actionSource);
        if (extracted < required) {
            if (extracted > 0L) {
                storage.insert(payload, extracted, Actionable.MODULATE, actionSource);
            }
            return false;
        }
        if (!sealPayloadInternal(payload)) {
            storage.insert(payload, extracted, Actionable.MODULATE, actionSource);
            return false;
        }
        return true;
    }

    /** Absorbs all currently {@code IN_ME_STOCK} missing virtual catalysts into this machine. */
    public int absorbAllStock() {
        if (isRemote()) return 0;
        List<VirtualSupplyMissingScanner.MissingEntry> entries = getMissingEntries(true);
        int count = 0;
        for (VirtualSupplyMissingScanner.MissingEntry entry : entries) {
            if (entry.status() == VirtualSupplyMissingScanner.MissingStatus.IN_ME_STOCK) {
                if (absorbSingle(entry.key())) {
                    count++;
                }
            }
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
        if (payload == null || isSealedOnGrid(payload)) return false;
        if (payload instanceof AEItemKey itemKey && GTLItems.VIRTUAL_INGREDIENT.isIn(itemKey.getReadOnlyStack())) {
            return false;
        }

        IGrid grid = getMainNode().getGrid();
        Level level = getLevel();
        if (grid == null || level == null || !isOnline()) return false;

        if (respectCooldown && bridgeCoordinator.isOnCooldown(payload, currentTick())) {
            return false;
        }
        if (isCraftingActive(payload)) return false;

        ICraftingService craftingService = grid.getCraftingService();
        if (!craftingService.isCraftable(payload) || craftingService.isRequesting(payload)) {
            return false;
        }

        int maxConcurrent = getMaxConcurrentCrafts();
        if (getActiveCraftCount() >= maxConcurrent) {
            return false;
        }

        // If ME storage already holds enough stock, absorb directly rather than wasting a crafting job.
        long required = VirtualSupplyPatternHelper.requiredInputAmount(payload);
        if (grid.getStorageService().getInventory().extract(payload, required, Actionable.SIMULATE,
                actionSource) >= required) {
            return absorbSingle(payload);
        }

        Future<ICraftingPlan> future = craftingService.beginCraftingCalculation(
                level, simulationRequester, payload, required, CalculationStrategy.REPORT_MISSING_ITEMS);
        if (future == null) {
            return false;
        }
        pendingPlans.put(payload, future);
        bridgeCoordinator.clearCooldown(payload);
        missingScanner.invalidate();
        alertGridTick();
        return true;
    }

    /**
     * Absorbs any {@code IN_ME_STOCK} entries first, then schedules up to {@code virtualIngredientMaxConcurrentCrafts}
     * {@code 1x} craft jobs for {@code CRAFTABLE} missing entries.
     */
    public int requestCraftAllCraftable() {
        if (isRemote()) return 0;
        List<VirtualSupplyMissingScanner.MissingEntry> entries = getMissingEntries(true);
        int started = 0;
        for (VirtualSupplyMissingScanner.MissingEntry entry : entries) {
            if (entry.status() == VirtualSupplyMissingScanner.MissingStatus.IN_ME_STOCK) {
                if (absorbSingle(entry.key())) {
                    started++;
                }
            }
        }
        int maxConcurrent = getMaxConcurrentCrafts();
        for (VirtualSupplyMissingScanner.MissingEntry entry : entries) {
            if (getActiveCraftCount() >= maxConcurrent) break;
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
        IGrid grid = getMainNode().getGrid();
        if (grid == null || !isOnline()) {
            return List.of();
        }
        return missingScanner.refreshIfNeeded(grid, this::isSealedOnGrid, this::isCraftingActive,
                computeLocalCraftsSignature(), forceRefresh).entries();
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

    public int getActiveCraftCount() {
        return activeCrafts.size() + pendingPlans.size();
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

    // ==================== Published MEStorage Rebuild ====================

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
            sealPayloadInternal(payload);
        } else {
            // Concurrent crafting job race: refund the duplicate real input on next tick instead of wasting it.
            addPending(pendingRefunds, payload, delivered);
        }

        // Never call storage.insert() or ICraftingProvider.requestUpdate() synchronously inside pushPattern().
        addPending(pendingReturns, wrapperKey, 1L);
        if (delivered > required && decision == VirtualIngredientRegistry.PushDecision.SEALED_AND_RETURN) {
            addPending(pendingRefunds, payload, delivered - required);
        }
        patternsDirty = true;
        alertGridTick();
        markDirty();
        return true;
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

        // If already sealed (e.g. player sealed manually while craft was running), return 0 so crafted item goes to ME.
        if (isSealedOnGrid(craft.payload)) {
            return 0L;
        }

        long take = Math.min(amount, craft.remainingAmount);
        if (mode == Actionable.SIMULATE) {
            return take;
        }

        if (craft.payload instanceof AEItemKey) {
            if (sealPayloadInternal(craft.payload)) {
                craft.remainingAmount = 0L;
                return take;
            }
            return 0L;
        }

        if (craft.payload instanceof AEFluidKey) {
            craft.remainingAmount -= take;
            craft.receivedFluid += take;
            if (craft.receivedFluid >= FLUID_SEAL_AMOUNT) {
                long surplus = craft.receivedFluid - FLUID_SEAL_AMOUNT;
                craft.receivedFluid = 0L;
                if (!sealPayloadInternal(craft.payload)) {
                    addPending(pendingRefunds, craft.payload, FLUID_SEAL_AMOUNT + surplus);
                } else if (surplus > 0L) {
                    addPending(pendingRefunds, craft.payload, surplus);
                }
            }
            markDirty();
            return take;
        }
        return 0L;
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
            if (!isSealedOnGrid(removed.payload)) {
                bridgeCoordinator.recordFailureCooldown(removed.payload, currentTick(),
                        PASSIVE_CRAFT_RETRY_COOLDOWN_TICKS);
            }
            missingScanner.invalidate();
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

        boolean online = getMainNode().isOnline();
        if (online != isOnline) {
            setOnline(online);
        }
        IGrid grid = getMainNode().getGrid();
        if (!online || grid == null) {
            clearDynamicBridgePatterns(false);
            return TickRateModulation.SLOWER;
        }

        // 1. Flush pending 1-tick virtual token returns and race/partial refunds first.
        flushPendingQueues(grid);

        // 2. Poll finished ICraftingPlan futures and submit 1x jobs.
        pollPendingPlans(grid);

        // 3. Periodic / dirty scan, dynamic ICraftingProvider reconciliation, and optional passive seeding.
        ticksSinceScan += Math.max(1, ticksSinceLastCall);
        int scanInterval = getScanIntervalTicks();
        if (patternsDirty || ticksSinceScan >= scanInterval) {
            ticksSinceScan = 0;
            patternsDirty = false;
            bridgeCoordinator.pruneExpiredCooldowns(currentTick());

            boolean bridgeActive = isDynamicBridgeActive();
            boolean passiveActive = passiveAutoSeedEnabled && isElectedPassiveLeader();

            if (bridgeActive || passiveActive) {
                VirtualSupplyMissingScanner.ScanSnapshot scan = missingScanner.refreshIfNeeded(
                        grid, this::isSealedOnGrid, this::isCraftingActive, computeLocalCraftsSignature(),
                        passiveActive, false);

                if (bridgeActive) {
                    reconcileDynamicBridgePatterns(scan.bridgeablePayloads());
                } else {
                    clearDynamicBridgePatterns(true);
                }

                if (passiveActive) {
                    tickPassiveAutoSeed(scan);
                }
            } else {
                clearDynamicBridgePatterns(true);
            }
        }

        boolean needsUrgent = !pendingReturns.isEmpty() || !pendingRefunds.isEmpty() || !pendingPlans.isEmpty() ||
                patternsDirty;
        return needsUrgent ? TickRateModulation.URGENT : TickRateModulation.SLOWER;
    }

    private void flushPendingQueues(IGrid grid) {
        if (pendingReturns.isEmpty() && pendingRefunds.isEmpty()) return;

        MEStorage storage = grid.getStorageService().getInventory();
        boolean changed = false;

        if (!pendingReturns.isEmpty()) {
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
        Iterator<Map.Entry<AEKey, Future<ICraftingPlan>>> it = pendingPlans.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<AEKey, Future<ICraftingPlan>> entry = it.next();
            Future<ICraftingPlan> future = entry.getValue();
            if (!future.isDone()) continue;
            AEKey payload = entry.getKey();
            it.remove();
            try {
                ICraftingPlan plan = future.get();
                if (plan == null || plan.simulation() || !plan.missingItems().isEmpty() || isSealedOnGrid(payload)) {
                    if (!isSealedOnGrid(payload)) {
                        bridgeCoordinator.recordFailureCooldown(payload, currentTick(),
                                PASSIVE_CRAFT_RETRY_COOLDOWN_TICKS);
                    }
                    continue;
                }
                ICraftingSubmitResult result = craftingService.submitJob(plan, this, null, false, actionSource);
                if (result.successful() && result.link() != null) {
                    long required = VirtualSupplyPatternHelper.requiredInputAmount(payload);
                    activeCrafts.put(result.link().getCraftingID(),
                            new ActiveCraft(result.link(), payload, required, 0L));
                    markDirty();
                } else {
                    bridgeCoordinator.recordFailureCooldown(payload, currentTick(),
                            PASSIVE_CRAFT_RETRY_COOLDOWN_TICKS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                bridgeCoordinator.recordFailureCooldown(payload, currentTick(), PASSIVE_CRAFT_RETRY_COOLDOWN_TICKS);
            } catch (ExecutionException | RuntimeException e) {
                bridgeCoordinator.recordFailureCooldown(payload, currentTick(), PASSIVE_CRAFT_RETRY_COOLDOWN_TICKS);
            }
            missingScanner.invalidate();
        }
    }

    private void reconcileDynamicBridgePatterns(Set<AEKey> desiredPayloads) {
        Level level = getLevel();
        if (level == null) return;
        if (!bridgeCoordinator.reconcilePublishedKeys(desiredPayloads)) {
            return;
        }
        activePatternToPayload.clear();
        bridgedTokenByPayload.clear();
        List<IPatternDetails> nextPatterns = new ArrayList<>(desiredPayloads.size());
        for (AEKey payload : desiredPayloads) {
            IPatternDetails pattern = VirtualSupplyPatternHelper.getOrCreatePattern(payload, level, patternCache);
            AEItemKey token = VirtualIngredientRegistry.toSealedWrapperKey(payload);
            if (pattern != null && token != null) {
                nextPatterns.add(pattern);
                activePatternToPayload.put(pattern, payload);
                bridgedTokenByPayload.put(payload, token);
            }
        }
        publishedPatterns = List.copyOf(nextPatterns);
        if (patternCache.size() > Math.max(512, desiredPayloads.size() * 2)) {
            patternCache.keySet().retainAll(desiredPayloads);
        }
        ICraftingProvider.requestUpdate(getMainNode());
    }

    private void clearDynamicBridgePatterns(boolean notifyGrid) {
        if (!bridgeCoordinator.clearPublishedKeys() && publishedPatterns.isEmpty()) {
            return;
        }
        activePatternToPayload.clear();
        bridgedTokenByPayload.clear();
        publishedPatterns = List.of();
        if (notifyGrid && getMainNode().isReady()) {
            ICraftingProvider.requestUpdate(getMainNode());
        }
    }

    private void tickPassiveAutoSeed(VirtualSupplyMissingScanner.ScanSnapshot scan) {
        int absorbed = 0;
        for (VirtualSupplyMissingScanner.MissingEntry entry : scan.entries()) {
            if (absorbed >= MAX_PASSIVE_ABSORBS_PER_CYCLE) break;
            if (entry.status() == VirtualSupplyMissingScanner.MissingStatus.IN_ME_STOCK) {
                if (absorbSingle(entry.key())) {
                    absorbed++;
                }
            }
        }
        int maxConcurrent = getMaxConcurrentCrafts();
        for (VirtualSupplyMissingScanner.MissingEntry entry : scan.entries()) {
            if (getActiveCraftCount() >= maxConcurrent) break;
            if (entry.status() == VirtualSupplyMissingScanner.MissingStatus.CRAFTABLE && !entry.crafting()) {
                requestCraftSingleInternal(entry.key(), true);
            }
        }
    }

    private void cancelPendingPlanFutures() {
        for (Future<ICraftingPlan> future : pendingPlans.values()) {
            future.cancel(true);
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
            alertGridTick();
            return;
        }
        for (VirtualIngredientSupplyMachine m : grid.getActiveMachines(VirtualIngredientSupplyMachine.class)) {
            if (m != null) {
                m.patternsDirty = true;
                m.missingScanner.invalidate();
                m.alertGridTick();
            }
        }
    }

    private void alertOtherGridSuppliers(IGrid grid) {
        for (VirtualIngredientSupplyMachine m : grid.getActiveMachines(VirtualIngredientSupplyMachine.class)) {
            if (m != null && m != this) {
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
        return true;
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
        loadPartialFluid(tag);
        loadKeyAmountMap(tag, TAG_PENDING_RETURNS, pendingReturns);
        loadKeyAmountMap(tag, TAG_PENDING_REFUNDS, pendingRefunds);
        loadCraftingLinks(tag);
        rebuildPublishedKeys(false);
        patternsDirty = true;
    }

    @Override
    public void saveToItem(CompoundTag tag) {
        registry.save(tag);
        savePartialFluid(tag);
        tag.putBoolean(TAG_AUTO_BRIDGE, autoBridgeEnabled);
        tag.putBoolean(TAG_PASSIVE_SEED, passiveAutoSeedEnabled);
    }

    @Override
    public void loadFromItem(CompoundTag tag) {
        registry.loadAndMigrate(tag);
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
    }

    private void savePartialFluid(CompoundTag tag) {
        FluidStack partial = fluidIntakeStorage.getFluid();
        if (!partial.isEmpty()) {
            tag.put(TAG_PARTIAL_FLUID, partial.saveToTag(new CompoundTag()));
        }
    }

    private void loadPartialFluid(CompoundTag tag) {
        if (tag.contains(TAG_PARTIAL_FLUID, Tag.TAG_COMPOUND)) {
            FluidStack loaded = FluidStack.loadFromTag(tag.getCompound(TAG_PARTIAL_FLUID));
            if (loaded != null && !loaded.isEmpty() && loaded.getFluid() != Fluids.EMPTY &&
                    !registry.contains(AEFluidKey.of(loaded.getFluid()))) {
                fluidIntakeStorage.setFluid(FluidStack.create(loaded.getFluid(),
                        Math.min(loaded.getAmount(), FLUID_SEAL_AMOUNT - 1L)));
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
