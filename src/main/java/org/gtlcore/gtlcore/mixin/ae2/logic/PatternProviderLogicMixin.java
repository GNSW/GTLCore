package org.gtlcore.gtlcore.mixin.ae2.logic;

import org.gtlcore.gtlcore.api.crafting.IAutoExpandSettings;
import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.integration.ae2.AEUtils;
import org.gtlcore.gtlcore.integration.ae2.compat.MAE2Compat;
import org.gtlcore.gtlcore.integration.ae2.crafting.IPatternProviderAutoExpand;
import org.gtlcore.gtlcore.integration.ae2.crafting.PatternCapacityProbe;
import org.gtlcore.gtlcore.integration.ae2.graph.GraphDispatchContext;
import org.gtlcore.gtlcore.integration.ae2.pattern.PatternProviderBindings;
import org.gtlcore.gtlcore.utils.NumberUtils;

import com.gregtechceu.gtceu.common.data.GTItems;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.items.IItemHandler;

import appeng.api.crafting.IPatternDetails;
import appeng.api.implementations.blockentities.ICraftingMachine;
import appeng.api.networking.IManagedGridNode;
import appeng.api.parts.IPartHost;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.helpers.InterfaceLogicHost;
import appeng.helpers.patternprovider.PatternProviderLogic;
import appeng.helpers.patternprovider.PatternProviderLogicHost;
import appeng.helpers.patternprovider.PatternProviderTarget;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * @author EasterFG on 2024/10/13
 */
@Mixin(PatternProviderLogic.class)
public abstract class PatternProviderLogicMixin implements PatternProviderBindings, IAutoExpandSettings, IPatternProviderAutoExpand,
                                                org.gtlcore.gtlcore.integration.ae2.manipulator.SharedManipulatorPatterns {

    @Shadow(remap = false)
    @Final
    private List<IPatternDetails> patterns;
    @Unique
    private net.minecraft.core.BlockPos gtlcore$manipulatorSource;
    @Unique
    private Direction gtlcore$manipulatorSourceSide;

    @Override
    public net.minecraft.core.BlockPos gtlcore$manipulatorSource() {
        return gtlcore$manipulatorSource;
    }

    @Override
    public Direction gtlcore$manipulatorSourceSide() {
        return gtlcore$manipulatorSourceSide;
    }

    @Override
    public void gtlcore$setManipulatorSource(net.minecraft.core.BlockPos pos, Direction side) {
        gtlcore$manipulatorSource = pos;
        gtlcore$manipulatorSourceSide = side;
        org.gtlcore.gtlcore.integration.ae2.manipulator.ManipulatorPatternSharing.track((PatternProviderLogic) (Object) this);
        ((PatternProviderLogic) (Object) this).updatePatterns();
        saveChanges();
    }

    @Unique
    private Set<ResourceLocation> gtlcore$bindings = Set.of();

    @Override
    public Set<ResourceLocation> gtlcore$bindings() {
        return gtlcore$bindings;
    }

    @Override
    public void gtlcore$setBindings(Set<ResourceLocation> bindings) {
        gtlcore$bindings = Set.copyOf(bindings);
        saveChanges();
    }

    @Override
    public Set<Direction> gtlcore$outputSides() {
        return getActiveSides();
    }

    private static final String AUTO_EXPAND_KEY = "gtlcore:auto_expand";

    @Shadow(remap = false)
    @Final
    private PatternProviderLogicHost host;

    @Shadow(remap = false)
    @Final
    private Set<AEKey> patternInputs;

    @Shadow(remap = false)
    private Set<Direction> getActiveSides() {
        throw new AssertionError();
    }

    @Shadow(remap = false)
    private PatternProviderTarget findAdapter(Direction direction) {
        throw new AssertionError();
    }

    @Shadow(remap = false)
    private boolean isBlocking() {
        throw new AssertionError();
    }

    @Shadow(remap = false)
    public abstract void saveChanges();

    @Unique
    private boolean gtlcore$autoExpand = false;

    @Override
    public boolean isPatternAutoExpand() {
        return gtlcore$autoExpand;
    }

    @Override
    public void setPatternAutoExpand(boolean enabled) {
        this.gtlcore$autoExpand = enabled;
    }

    @Inject(method = "writeToNBT", at = @At("TAIL"), remap = false)
    private void gtlcore$writeAutoExpand(CompoundTag tag, CallbackInfo ci) {
        if (gtlcore$bindings.isEmpty()) tag.remove(PatternProviderBindings.KEY);
        else tag.putString(PatternProviderBindings.KEY, PatternProviderBindings.encode(gtlcore$bindings));
        tag.putBoolean(AUTO_EXPAND_KEY, gtlcore$autoExpand);
        if (gtlcore$manipulatorSource != null) {
            tag.putLong("gtlcore:manipulator_source", gtlcore$manipulatorSource.asLong());
            if (gtlcore$manipulatorSourceSide != null) tag.putInt("gtlcore:manipulator_side", gtlcore$manipulatorSourceSide.ordinal());
        }
    }

    @Inject(method = "readFromNBT", at = @At("TAIL"), remap = false)
    private void gtlcore$readAutoExpand(CompoundTag tag, CallbackInfo ci) {
        gtlcore$bindings = Set.copyOf(PatternProviderBindings.decode(tag.getString(PatternProviderBindings.KEY)));
        gtlcore$manipulatorSource = tag.contains("gtlcore:manipulator_source") ? net.minecraft.core.BlockPos.of(tag.getLong("gtlcore:manipulator_source")) : null;
        gtlcore$manipulatorSourceSide = tag.contains("gtlcore:manipulator_side") ? Direction.values()[tag.getInt("gtlcore:manipulator_side")] : null;
        if (gtlcore$manipulatorSource != null) org.gtlcore.gtlcore.integration.ae2.manipulator.ManipulatorPatternSharing.track((PatternProviderLogic) (Object) this);
        if (tag.contains(AUTO_EXPAND_KEY)) {
            gtlcore$autoExpand = tag.getBoolean(AUTO_EXPAND_KEY);
        } else {
            gtlcore$autoExpand = isPatternProviderAutoExpandEnabledByDefault();
        }
    }

    @Inject(method = "<init>(Lappeng/api/networking/IManagedGridNode;Lappeng/helpers/patternprovider/PatternProviderLogicHost;)V",
            at = @At("RETURN"),
            remap = false)
    private void gtlcore$initAutoExpandDefault(IManagedGridNode node, PatternProviderLogicHost host, CallbackInfo ci) {
        this.gtlcore$autoExpand = isPatternProviderAutoExpandEnabledByDefault();
    }

    @Inject(method = "<init>(Lappeng/api/networking/IManagedGridNode;Lappeng/helpers/patternprovider/PatternProviderLogicHost;I)V",
            at = @At("RETURN"),
            remap = false)
    private void gtlcore$initAutoExpandDefault(IManagedGridNode node, PatternProviderLogicHost host, int slots,
                                               CallbackInfo ci) {
        this.gtlcore$autoExpand = isPatternProviderAutoExpandEnabledByDefault();
    }

    @Unique
    private static boolean isPatternProviderAutoExpandEnabledByDefault() {
        return ConfigHolder.INSTANCE != null && ConfigHolder.INSTANCE.ae.ae2PatternProviderAutoExpandDefault;
    }

    @Inject(method = "exportSettings", at = @At("TAIL"), remap = false)
    private void gtlcore$exportAutoExpand(CompoundTag output, CallbackInfo ci) {
        output.putBoolean(AUTO_EXPAND_KEY, gtlcore$autoExpand);
    }

    @Inject(method = "importSettings", at = @At("TAIL"), remap = false)
    private void gtlcore$importAutoExpand(CompoundTag input, Player player, CallbackInfo ci) {
        if (input.contains(AUTO_EXPAND_KEY)) {
            gtlcore$autoExpand = input.getBoolean(AUTO_EXPAND_KEY);
            saveChanges();
        }
    }

    @Inject(method = "updatePatterns", at = @At("TAIL"), remap = false)
    public void updatePatternsHook(CallbackInfo ci) {
        if (gtlcore$manipulatorSource != null) {
            patterns.clear();
            patterns.addAll(org.gtlcore.gtlcore.integration.ae2.manipulator.ManipulatorPatternSharing.patterns(host, this));
            patternInputs.clear();
            for (var pattern : patterns) for (var input : pattern.getInputs()) for (var stack : input.getPossibleInputs()) patternInputs.add(stack.what());
        }
        patternInputs.remove(AEItemKey.of(GTItems.INTEGRATED_CIRCUIT.get()));
    }

    @Unique
    private Map<PatternProviderTarget, Direction> gtlcore$targetDirections;

    @Unique
    private Map<PatternProviderTarget, Direction> gtlcore$targetDirections() {
        if (gtlcore$targetDirections == null) {
            gtlcore$targetDirections = new WeakHashMap<>();
        }
        return gtlcore$targetDirections;
    }

    @Inject(method = "pushPattern", at = @At("HEAD"), remap = false)
    private void gtlcore$clearTargetDirections(IPatternDetails patternDetails, KeyCounter[] inputHolder,
                                               CallbackInfoReturnable<Boolean> cir) {
        gtlcore$targetDirections().clear();
    }

    /**
     * Records which direction each {@link PatternProviderTarget} belongs to, so that
     * {@code adapterAcceptsAll} can validate the actual neighbor instead of guessing from
     * the stale {@code sendDirection} field (which is only updated after a successful push).
     * Hooking the return of findAdapter (rather than its call site in pushPattern) keeps this
     * compatible with mods like MAE2 1.x that overwrite pushPattern entirely: the recorded
     * instance is exactly the one the caller will use, and no call-site matching is needed.
     */
    @Inject(method = "findAdapter", at = @At("RETURN"), remap = false)
    private void gtlcore$recordTargetDirection(Direction direction, CallbackInfoReturnable<PatternProviderTarget> cir) {
        var target = cir.getReturnValue();
        if (target != null && gtlcore$autoExpand) {
            gtlcore$targetDirections().put(target, direction);
        }
    }

    @Inject(method = "adapterAcceptsAll", at = @At("HEAD"), remap = false, cancellable = true)
    private void gtlcore$requireFullTargetCapacity(PatternProviderTarget target, KeyCounter[] inputHolder,
                                                   CallbackInfoReturnable<Boolean> cir) {
        if (!gtlcore$autoExpand) {
            return;
        }

        BlockEntity targetBE = null;
        Direction side = gtlcore$targetDirections().get(target);
        if (side != null) {
            targetBE = host.getBlockEntity().getLevel().getBlockEntity(host.getBlockEntity().getBlockPos().relative(side));
        }
        // An interface forwards into network storage, including formation planes that
        // accept only part of a request per insertion. Keep AE2's original admission
        // check and send-list retries instead of requiring the whole batch to fit now.
        // Batch-size estimation still uses the simulated capacity below.
        if (targetBE instanceof InterfaceLogicHost ||
                (targetBE != null && side != null && gtlcore$isInterfacePart(targetBE, side.getOpposite()))) {
            return;
        }
        cir.setReturnValue(gtlcore$canTargetAccept(new PatternCapacityProbe(target), targetBE,
                side == null ? null : side.getOpposite(),
                gtlcore$toInputCounter(inputHolder), 1));
    }

    @Override
    public long gtlcore$getMaxPatternOperations(IPatternDetails pattern, long requestedOperations) {
        if (!gtlcore$autoExpand || requestedOperations <= 1 || !pattern.supportsPushInputsToExternalInventory()) {
            return Math.min(requestedOperations, 1);
        }

        var blockEntity = host.getBlockEntity();
        Level level = blockEntity.getLevel();
        if (level == null) {
            return requestedOperations;
        }

        var baseInputs = gtlcore$toInputCounter(pattern);
        long maxOperations = 0;
        long p2pMaxOperations = Long.MAX_VALUE;
        boolean hasAdapter = false;
        boolean hasP2PTunnel = false;
        boolean hasUnlimitedMachine = false;

        for (var direction : getActiveSides()) {
            var targetPosition = blockEntity.getBlockPos().relative(direction);
            var targetBlockEntity = level.getBlockEntity(targetPosition);
            var machine = ICraftingMachine.of(level, targetPosition, direction.getOpposite(), targetBlockEntity);
            if (machine != null && machine.acceptsPlans()) {
                if (MAE2Compat.isPatternP2PTunnelLogic(machine)) {
                    // MAE2 pattern P2P tunnels route one whole batch to a single output.
                    // The safe expansion is therefore limited by the smallest capacity among
                    // all of the tunnel's outputs. Because the provider may select this side
                    // before any other active side, we cap the global operation count by it.
                    hasP2PTunnel = true;
                    p2pMaxOperations = Math.min(p2pMaxOperations,
                            MAE2Compat.getPatternP2PMaxOperations(machine, pattern, requestedOperations,
                                    level, baseInputs, isBlocking(), patternInputs, this));
                } else {
                    hasUnlimitedMachine = true;
                }
                continue;
            }

            // MAE2 1.x pattern P2P tunnels are plain parts on the adjacent cable:
            // no ICraftingMachine and no external storage, so findAdapter below
            // would miss them entirely. Detect the part like MAE2 1.x itself does.
            if (targetBlockEntity instanceof IPartHost partHost) {
                var part = partHost.getPart(direction.getOpposite());
                if (part != null && MAE2Compat.isLegacyPatternP2PTunnel(part)) {
                    hasP2PTunnel = true;
                    p2pMaxOperations = Math.min(p2pMaxOperations,
                            MAE2Compat.getLegacyPatternP2PMaxOperations(part, requestedOperations,
                                    level, baseInputs, isBlocking(), patternInputs, this));
                    continue;
                }
            }

            var target = findAdapter(direction);
            if (target == null || (isBlocking() && target.containsPatternInput(patternInputs))) {
                continue;
            }
            hasAdapter = true;
            maxOperations = Math.max(maxOperations,
                    gtlcore$findMaxOperations(target, targetBlockEntity, direction.getOpposite(),
                            baseInputs, requestedOperations));
        }

        if (hasUnlimitedMachine && !hasP2PTunnel) {
            return requestedOperations;
        }

        if (!hasAdapter && !hasP2PTunnel) {
            // No usable target this tick (nothing adjacent, or every target was skipped
            // by blocking mode). Vanilla pushPattern will reject the push with the same
            // side/target view, so only extract a single operation's worth of inputs
            // instead of churning the whole remaining batch in and out every tick.
            return 1;
        }

        long result = hasP2PTunnel ? p2pMaxOperations : maxOperations;
        if (hasP2PTunnel && hasAdapter) {
            result = Math.min(result, maxOperations);
        }
        return Math.max(1, result);
    }

    @Override
    public long gtlcore$findMaxOperationsForTarget(PatternProviderTarget target, BlockEntity targetBE, Direction side,
                                                   KeyCounter baseInputs, long requestedOperations) {
        return gtlcore$findMaxOperations(target, targetBE, side, baseInputs, requestedOperations);
    }

    @Unique
    private long gtlcore$findMaxOperations(PatternProviderTarget target, BlockEntity targetBE, Direction side,
                                           KeyCounter baseInputs, long requestedOperations) {
        PatternCapacityProbe probe = new PatternCapacityProbe(target);
        if (!gtlcore$canTargetAccept(probe, targetBE, side, baseInputs, requestedOperations)) {
            long low = 0;
            long high = requestedOperations - 1;
            while (low < high) {
                long middle = low + ((high - low + 1) >>> 1);
                if (gtlcore$canTargetAccept(probe, targetBE, side, baseInputs, middle)) {
                    low = middle;
                } else {
                    high = middle - 1;
                }
            }
            return low;
        }
        return requestedOperations;
    }

    @Unique
    private boolean gtlcore$canTargetAccept(PatternCapacityProbe probe, BlockEntity targetBE, Direction side,
                                            KeyCounter baseInputs, long operations) {
        if (operations <= 0) {
            return true;
        }

        // ME interfaces (block or cable part) expose their local config slots as item
        // capability, which does not match the network-backed storage the adapter pushes
        // into, so they must keep using the aggregate capacity check. Other AE2 machines
        // (e.g. the inscriber) expose the same inventory the adapter wraps, and NEED the
        // exact per-slot simulation: their recipe-driven slot filters lock each input to
        // dedicated non-overlapping slots, which the aggregate slot heuristic cannot
        // represent (it assumes shared slots and rejects multi-input patterns even at 1x).
        if (targetBE == null || side == null || targetBE instanceof InterfaceLogicHost || gtlcore$isInterfacePart(targetBE, side)) {
            return gtlcore$targetAcceptsAll(probe, baseInputs, operations);
        }

        var itemCap = targetBE.getCapability(ForgeCapabilities.ITEM_HANDLER, side);
        var fluidCap = targetBE.getCapability(ForgeCapabilities.FLUID_HANDLER, side);
        boolean hasHandler = itemCap.isPresent() || fluidCap.isPresent();

        // First pass: each key must fit its own available space (cheap reject).
        // Slot reality is verified precisely below; the aggregate slot heuristic only
        // runs on the aggregate-only path.
        if (!gtlcore$keysFitIndividually(probe, baseInputs, operations)) {
            return false;
        }

        if (itemCap.isPresent() &&
                !gtlcore$canItemHandlerAcceptAll(probe, itemCap.orElseThrow(NullPointerException::new), baseInputs, operations)) {
            return false;
        }

        if (fluidCap.isPresent() &&
                !gtlcore$canFluidHandlerAcceptAll(fluidCap.orElseThrow(NullPointerException::new), baseInputs, operations)) {
            return false;
        }

        if (!hasHandler) {
            return gtlcore$targetAcceptsAll(probe, baseInputs, operations);
        }
        return true;
    }

    @Unique
    private static boolean gtlcore$isInterfacePart(BlockEntity targetBE, Direction side) {
        return targetBE instanceof IPartHost partHost && partHost.getPart(side) instanceof InterfaceLogicHost;
    }

    /**
     * Cross-key slot-aware capacity check. Every key is simulated against the real handler,
     * but slots already claimed by a previous key in the same batch are accounted for, so
     * multiple item types competing for the same free slots cannot over-accept (which would
     * strand the overflow in the provider's sendList and stall the craft).
     */
    @Unique
    private boolean gtlcore$canItemHandlerAcceptAll(PatternCapacityProbe probe, IItemHandler handler, KeyCounter baseInputs, long operations) {
        int slots = probe.slots(handler);
        AEItemKey[] slotOwner = new AEItemKey[slots];
        long[] slotReserved = new long[slots];

        List<Entry<AEItemKey>> requirements = new ArrayList<>();
        for (var input : baseInputs) {
            if (input.getKey() instanceof AEItemKey itemKey) {
                long amount = NumberUtils.saturatedMultiply(input.getLongValue(), operations);
                if (amount > 0) {
                    requirements.add(new Entry<>(itemKey, amount));
                }
            }
        }

        // Most constrained keys first: fewer usable slots means higher risk of being
        // squeezed out by greedy allocation. Counts do not depend on batch size and are
        // memoized for this search; sorting must not rescan the inventory on every comparison.
        requirements.sort((a, b) -> Integer.compare(
                probe.usableSlots(handler, a.key()),
                probe.usableSlots(handler, b.key())));

        for (var requirement : requirements) {
            AEItemKey itemKey = requirement.key();
            ItemStack representative = itemKey.toStack();
            long remaining = requirement.amount();

            for (int i = 0; i < slots && remaining > 0; i++) {
                ItemStack current = handler.getStackInSlot(i);
                if (!current.isEmpty()) {
                    if (!ItemStack.isSameItem(current, representative)) {
                        continue;
                    }
                } else if (slotOwner[i] != null && slotOwner[i] != itemKey) {
                    continue;
                }

                // Simulate inserting the whole remainder into this slot. This respects both
                // filters and unlimited-capacity slots (e.g. gtmthings huge buses), instead of
                // clamping per-slot capacity to the item's vanilla max stack size.
                long probeAmount = remaining + slotReserved[i];
                int chunk = (int) Math.min(probeAmount, Integer.MAX_VALUE);
                ItemStack remainder = handler.insertItem(i, itemKey.toStack(chunk), true);
                long accepted = remainder.isEmpty() ? chunk : Math.max(0, chunk - remainder.getCount());
                long free = accepted - slotReserved[i];
                if (free <= 0) {
                    continue;
                }

                long taken = Math.min(free, remaining);
                slotReserved[i] += taken;
                if (current.isEmpty()) {
                    slotOwner[i] = itemKey;
                }
                remaining -= taken;
            }

            if (remaining > 0) {
                return false;
            }
        }

        return true;
    }

    /**
     * Fluid equivalent of {@link #gtlcore$canItemHandlerAcceptAll}: tanks already claimed by
     * another fluid in the same batch are excluded, so multiple fluids cannot over-accept a
     * shared tank.
     */
    @Unique
    private boolean gtlcore$canFluidHandlerAcceptAll(IFluidHandler handler, KeyCounter baseInputs, long operations) {
        int tanks = handler.getTanks();
        AEFluidKey[] tankOwner = new AEFluidKey[tanks];
        long[] tankReserved = new long[tanks];

        List<Entry<AEFluidKey>> requirements = new ArrayList<>();
        for (var input : baseInputs) {
            if (input.getKey() instanceof AEFluidKey fluidKey) {
                long amount = NumberUtils.saturatedMultiply(input.getLongValue(), operations);
                if (amount > 0) {
                    requirements.add(new Entry<>(fluidKey, amount));
                }
            }
        }

        for (var requirement : requirements) {
            AEFluidKey fluidKey = requirement.key();
            FluidStack representative = fluidKey.toStack(1);
            long remaining = requirement.amount();

            for (int i = 0; i < tanks && remaining > 0; i++) {
                FluidStack current = handler.getFluidInTank(i);
                if (!current.isEmpty()) {
                    if (!current.isFluidEqual(representative)) {
                        continue;
                    }
                } else if (tankOwner[i] != null && tankOwner[i] != fluidKey) {
                    continue;
                }

                long free = handler.getTankCapacity(i) - current.getAmount() - tankReserved[i];
                if (free <= 0) {
                    continue;
                }

                // Verify the handler accepts this fluid at all (respects filters).
                FluidStack probe = representative.copy();
                probe.setAmount((int) Math.min(free, Integer.MAX_VALUE));
                int accepted = handler.fill(probe, IFluidHandler.FluidAction.SIMULATE);
                if (accepted <= 0) {
                    continue;
                }

                long taken = Math.min(Math.min(free, accepted), remaining);
                tankReserved[i] += taken;
                if (current.isEmpty()) {
                    tankOwner[i] = fluidKey;
                }
                remaining -= taken;
            }

            if (remaining > 0) {
                return false;
            }
        }

        return true;
    }

    @Unique
    private record Entry<K extends AEKey>(K key, long amount) {}

    /**
     * Aggregate-path capacity check for targets without a usable capability view (ME
     * interfaces, unknown inventories). Combines the per-key check with a conservative
     * slot-count bound: it assumes slots are shared, so it may underestimate for machines
     * with dedicated filtered slots — but those should be reached via the exact capability
     * path instead.
     */
    @Unique
    private boolean gtlcore$targetAcceptsAll(PatternCapacityProbe probe, KeyCounter baseInputs, long operations) {
        if (!gtlcore$keysFitIndividually(probe, baseInputs, operations)) {
            return false;
        }

        // For items we additionally enforce a slot-aware bound, because single-slot
        // inventories cannot mix different item types in the same slot.
        long requiredItemSlots = 0;
        long availableItemSlots = 0;

        for (var input : baseInputs) {
            long amount = NumberUtils.saturatedMultiply(input.getLongValue(), operations);
            if (amount <= 0 || !(input.getKey() instanceof AEItemKey itemKey)) {
                continue;
            }

            long available = probe.available(itemKey);
            int maxStack = Math.max(1, itemKey.getItem().getMaxStackSize());
            requiredItemSlots = NumberUtils.saturatedAdd(requiredItemSlots, gtlcore$ceilDiv(amount, maxStack));
            availableItemSlots = Math.max(availableItemSlots, gtlcore$ceilDiv(available, maxStack));
        }

        return requiredItemSlots <= availableItemSlots;
    }

    @Unique
    private boolean gtlcore$keysFitIndividually(PatternCapacityProbe probe, KeyCounter baseInputs, long operations) {
        // Per-key capacity check: each key must fit its own required amount.
        // Aggregating per AEKeyType with a min() capacity would let a single
        // special-stack item (e.g. maxStackSize=1) cap the whole pattern.
        for (var input : baseInputs) {
            long amount = NumberUtils.saturatedMultiply(input.getLongValue(), operations);
            if (amount <= 0) {
                continue;
            }

            long available = probe.available(input.getKey());
            if (amount > available) {
                return false;
            }
        }

        return true;
    }

    @Unique
    private long gtlcore$ceilDiv(long a, long b) {
        if (b <= 0) {
            return Long.MAX_VALUE;
        }
        return a / b + (a % b == 0 ? 0 : 1);
    }

    @Unique
    private KeyCounter gtlcore$toInputCounter(KeyCounter[] inputHolder) {
        var combinedInputs = new KeyCounter();
        for (var inputList : inputHolder) {
            for (var input : inputList) {
                // Programmed circuits only configure the circuit slot (always accepted,
                // overwritten in place), so they must not participate in capacity checks.
                if (AEUtils.isIntegratedCircuit(input.getKey())) {
                    continue;
                }
                combinedInputs.add(input.getKey(), input.getLongValue());
            }
        }
        return combinedInputs;
    }

    @Unique
    private KeyCounter gtlcore$toInputCounter(IPatternDetails pattern) {
        var baseInputs = new KeyCounter();
        var selected = GraphDispatchContext.selectedInputs();
        if (selected != null) {
            selected.forEach((key, amount) -> {
                if (!AEUtils.isIntegratedCircuit(key)) baseInputs.add(key, amount);
            });
            return baseInputs;
        }
        for (var input : pattern.getInputs()) {
            var possibleInputs = input.getPossibleInputs();
            if (possibleInputs.length == 0) {
                continue;
            }
            // See above: circuits are exempt from expansion capacity checks.
            if (AEUtils.isIntegratedCircuit(possibleInputs[0].what())) {
                continue;
            }
            baseInputs.add(possibleInputs[0].what(), Math.multiplyExact(possibleInputs[0].amount(), input.getMultiplier()));
        }
        return baseInputs;
    }
}
