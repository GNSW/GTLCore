package org.gtlcore.gtlcore.integration.jade;

import org.gtlcore.gtlcore.api.machine.trait.MEStock.IOptimizedMEList;
import org.gtlcore.gtlcore.common.machine.multiblock.part.MEDualHatchStockPartMachine;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEIOPartMachine;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEStockingPatternBufferPartMachine;
import org.gtlcore.gtlcore.integration.ae2.storage.PreciseInventoryDisplayService;
import org.gtlcore.gtlcore.mixin.gtm.ae.machine.MEHatchPartMachineAccessor;
import org.gtlcore.gtlcore.mixin.gtm.ae.machine.MEInputHatchPartMachineAccessor;
import org.gtlcore.gtlcore.utils.NumberUtils;

import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.common.machine.storage.CreativeTankMachine;
import com.gregtechceu.gtceu.integration.ae2.machine.MEBusPartMachine;
import com.gregtechceu.gtceu.integration.ae2.machine.MEHatchPartMachine;
import com.gregtechceu.gtceu.integration.ae2.machine.MEInputHatchPartMachine;
import com.gregtechceu.gtceu.integration.ae2.slot.ExportOnlyAEFluidList;
import com.gregtechceu.gtceu.integration.ae2.slot.ExportOnlyAEFluidSlot;

import com.lowdragmc.lowdraglib.side.fluid.FluidStack;
import com.lowdragmc.lowdraglib.side.fluid.IFluidTransfer;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.storage.MEStorage;
import it.unimi.dsi.fastutil.objects.Object2LongLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import org.jetbrains.annotations.Nullable;
import snownee.jade.api.fluid.JadeFluidObject;
import snownee.jade.api.ui.IDisplayHelper;
import snownee.jade.api.view.ClientViewGroup;
import snownee.jade.api.view.FluidView;
import snownee.jade.api.view.ViewGroup;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class MEStockingFluidJadeHelper {

    private static final String FLUID_ID_TAG = "fluid";
    private static final String FLUID_DATA_TAG = "tag";
    // 只有明确的无限来源才带此标记；网络提取返回 Long.MAX_VALUE 只是上限，不代表无限。
    private static final String INFINITE_TAG = "GTLJadeInfinite";
    // 高容量磁盘按 BigInteger 存储，提取值饱和为 long 上限时用它显示真实数量。
    private static final String EXACT_AMOUNT_TAG = "GTLJadeExactAmount";
    private static final int DISPLAY_FLUID_AMOUNT = 1;

    private MEStockingFluidJadeHelper() {}

    public static @Nullable List<ViewGroup<CompoundTag>> createGroups(MetaMachine machine) {
        if (machine instanceof MEStockingPatternBufferPartMachine stockingPatternBuffer) {
            List<CompoundTag> views = createFluidViews(stockingPatternBuffer, stockingPatternBuffer.getStockingFluidMap());
            if (views.isEmpty()) {
                return Collections.emptyList();
            }
            return List.of(new ViewGroup<>(views));
        }

        ExportOnlyAEFluidList aeFluidHandler = getAeFluidHandler(machine);
        List<CompoundTag> views;
        if (machine instanceof CreativeTankMachine) {
            IFluidTransfer fluidTransfer = machine.getFluidTransferCap(null, false);
            if (fluidTransfer == null || fluidTransfer.getTanks() == 0) {
                return null;
            }
            views = createFluidViews(fluidTransfer, true);
        } else if (aeFluidHandler != null) {
            views = createFluidViews(machine, aeFluidHandler);
        } else {
            IFluidTransfer fluidTransfer = machine.getFluidTransferCap(null, false);
            if (fluidTransfer == null || fluidTransfer.getTanks() == 0) {
                return null;
            }
            views = createFluidViews(fluidTransfer);
        }

        if (views.isEmpty()) {
            return Collections.emptyList();
        }
        return List.of(new ViewGroup<>(views));
    }

    public static List<ClientViewGroup<FluidView>> createClientGroups(List<ViewGroup<CompoundTag>> groups) {
        return ClientViewGroup.map(groups, MEStockingFluidJadeHelper::readFluidView, null);
    }

    private static @Nullable FluidView readFluidView(CompoundTag viewData) {
        FluidView view = FluidView.readDefault(viewData);
        if (view != null) {
            var fluid = BuiltInRegistries.FLUID.get(new ResourceLocation(viewData.getString(FLUID_ID_TAG)));
            CompoundTag fluidData = viewData.contains(FLUID_DATA_TAG) ? viewData.getCompound(FLUID_DATA_TAG) : null;
            view.fluidName = new net.minecraftforge.fluids.FluidStack(fluid, DISPLAY_FLUID_AMOUNT, fluidData).getDisplayName();
            if (viewData.getBoolean(INFINITE_TAG)) {
                view.current = "∞";
                view.max = "∞";
                view.ratio = 1.0F;
            } else if (viewData.contains(EXACT_AMOUNT_TAG)) {
                try {
                    String text = IDisplayHelper.get().humanReadableNumber(
                            new BigInteger(viewData.getString(EXACT_AMOUNT_TAG)).doubleValue(), "B", true, null);
                    view.current = text;
                    view.max = text;
                    view.ratio = 1.0F;
                } catch (NumberFormatException ignored) {
                    // 精确值损坏时保留 Jade 的默认数量显示。
                }
            }
        }
        return view;
    }

    private static @Nullable ExportOnlyAEFluidList getAeFluidHandler(MetaMachine machine) {
        if (machine instanceof MEInputHatchPartMachine inputHatch) {
            return ((MEInputHatchPartMachineAccessor) inputHatch).gtlcore$getAeFluidHandler();
        }
        if (machine instanceof MEDualHatchStockPartMachine dualHatch) {
            return dualHatch.aeFluidHandler;
        }
        return null;
    }

    private static List<CompoundTag> createFluidViews(MetaMachine machine, ExportOnlyAEFluidList fluidHandler) {
        if (fluidHandler instanceof IOptimizedMEList optimized && optimized.isStocking()) {
            if (machine instanceof MEBusPartMachine meMachine && meMachine.getMainNode().getGrid() == null) {
                return Collections.emptyList();
            }
            return createFluidViews(machine, optimized.getMEFluidList());
        }

        Object2LongLinkedOpenHashMap<AEFluidKey> amounts = new Object2LongLinkedOpenHashMap<>();
        for (ExportOnlyAEFluidSlot slot : fluidHandler.getInventory()) {
            GenericStack stock = slot.getStock();
            if (stock == null || stock.amount() <= 0L || !(stock.what() instanceof AEFluidKey fluidKey)) {
                continue;
            }
            amounts.put(fluidKey, NumberUtils.saturatedAdd(amounts.getLong(fluidKey), stock.amount()));
        }

        List<AEKey> saturated = new ArrayList<>();
        for (Object2LongMap.Entry<AEFluidKey> entry : amounts.object2LongEntrySet()) {
            if (entry.getLongValue() == Long.MAX_VALUE) saturated.add(entry.getKey());
        }
        Map<AEKey, BigInteger> exact = exactAmounts(machine, saturated);
        Set<AEKey> infinite = infiniteAmounts(machine, saturated);

        List<CompoundTag> views = new ArrayList<>(amounts.size());
        for (Object2LongMap.Entry<AEFluidKey> entry : amounts.object2LongEntrySet()) {
            long amount = entry.getLongValue();
            JadeFluidObject fluid = JadeFluidObject.of(entry.getKey().getFluid(), amount, entry.getKey().copyTag());
            CompoundTag view = FluidView.writeDefault(fluid, amount);
            applyDisplayAmount(view, entry.getKey(), exact, infinite);
            views.add(view);
        }
        return views;
    }

    private static List<CompoundTag> createFluidViews(MetaMachine machine, List<FluidStack> fluidStacks) {
        List<AEKey> saturated = new ArrayList<>();
        for (FluidStack fluidStack : fluidStacks) {
            if (!fluidStack.isEmpty() && fluidStack.getAmount() == Long.MAX_VALUE) {
                saturated.add(AEFluidKey.of(fluidStack.getFluid(), fluidStack.getTag()));
            }
        }
        Map<AEKey, BigInteger> exact = exactAmounts(machine, saturated);
        Set<AEKey> infinite = infiniteAmounts(machine, saturated);

        List<CompoundTag> views = new ArrayList<>(fluidStacks.size());
        for (FluidStack fluidStack : fluidStacks) {
            if (fluidStack.isEmpty() || fluidStack.getAmount() <= 0L) {
                continue;
            }
            long amount = fluidStack.getAmount();
            JadeFluidObject fluid = JadeFluidObject.of(fluidStack.getFluid(), amount, fluidStack.getTag());
            CompoundTag view = FluidView.writeDefault(fluid, amount);
            if (amount == Long.MAX_VALUE) {
                applyDisplayAmount(view, AEFluidKey.of(fluidStack.getFluid(), fluidStack.getTag()), exact, infinite);
            }
            views.add(view);
        }
        return views;
    }

    private static List<CompoundTag> createFluidViews(MetaMachine machine, @Nullable Object2LongMap<FluidStack> amounts) {
        if (amounts == null || amounts.isEmpty()) {
            return Collections.emptyList();
        }

        List<AEKey> saturated = new ArrayList<>();
        for (Object2LongMap.Entry<FluidStack> entry : amounts.object2LongEntrySet()) {
            if (entry.getLongValue() == Long.MAX_VALUE && !entry.getKey().isEmpty()) {
                saturated.add(AEFluidKey.of(entry.getKey().getFluid(), entry.getKey().getTag()));
            }
        }
        Map<AEKey, BigInteger> exact = exactAmounts(machine, saturated);
        Set<AEKey> infinite = infiniteAmounts(machine, saturated);

        List<CompoundTag> views = new ArrayList<>(amounts.size());
        for (Object2LongMap.Entry<FluidStack> entry : amounts.object2LongEntrySet()) {
            FluidStack fluidStack = entry.getKey();
            long amount = entry.getLongValue();
            if (fluidStack.isEmpty() || amount <= 0L) {
                continue;
            }
            JadeFluidObject fluid = JadeFluidObject.of(fluidStack.getFluid(), amount, fluidStack.getTag());
            CompoundTag view = FluidView.writeDefault(fluid, amount);
            if (amount == Long.MAX_VALUE) {
                applyDisplayAmount(view, AEFluidKey.of(fluidStack.getFluid(), fluidStack.getTag()), exact, infinite);
            }
            views.add(view);
        }
        return views;
    }

    private static void applyDisplayAmount(CompoundTag view, AEKey key, Map<AEKey, BigInteger> exact, Set<AEKey> infinite) {
        if (infinite.contains(key)) {
            view.putBoolean(INFINITE_TAG, true);
            return;
        }
        BigInteger exactAmount = exact.get(key);
        if (exactAmount != null) view.putString(EXACT_AMOUNT_TAG, exactAmount.toString());
    }

    private static Map<AEKey, BigInteger> exactAmounts(MetaMachine machine, List<AEKey> keys) {
        if (keys.isEmpty()) return Map.of();
        NetworkAccess access = networkAccess(machine);
        if (access == null) return Map.of();
        try {
            return PreciseInventoryDisplayService.query(access.inventory(), keys, access.source());
        } catch (RuntimeException ignored) {
            // 只影响数量显示，失败时退回 long 提取值。
            return Map.of();
        }
    }

    private static Set<AEKey> infiniteAmounts(MetaMachine machine, List<AEKey> keys) {
        if (keys.isEmpty()) return Set.of();
        NetworkAccess access = networkAccess(machine);
        if (access == null) return Set.of();
        try {
            return PreciseInventoryDisplayService.queryInfinite(access.inventory(), keys, access.source());
        } catch (RuntimeException ignored) {
            return Set.of();
        }
    }

    private static @Nullable NetworkAccess networkAccess(MetaMachine machine) {
        if (machine instanceof MEBusPartMachine bus) {
            IGrid grid = bus.getMainNode().getGrid();
            return grid == null ? null :
                    new NetworkAccess(grid.getStorageService().getInventory(), bus.getActionSource());
        }
        if (machine instanceof MEHatchPartMachine hatch) {
            IGrid grid = hatch.getMainNode().getGrid();
            return grid == null ? null :
                    new NetworkAccess(grid.getStorageService().getInventory(),
                            ((MEHatchPartMachineAccessor) hatch).getActionSource());
        }
        if (machine instanceof MEIOPartMachine ioPart) {
            IGrid grid = ioPart.getMainNode().getGrid();
            return grid == null ? null :
                    new NetworkAccess(grid.getStorageService().getInventory(),
                            IActionSource.ofMachine(ioPart.getMainNode()::getNode));
        }
        return null;
    }

    private record NetworkAccess(MEStorage inventory, IActionSource source) {}

    private static List<CompoundTag> createFluidViews(IFluidTransfer fluidTransfer) {
        return createFluidViews(fluidTransfer, false);
    }

    private static List<CompoundTag> createFluidViews(IFluidTransfer fluidTransfer, boolean infinite) {
        List<CompoundTag> views = new ArrayList<>(fluidTransfer.getTanks());
        for (int tank = 0; tank < fluidTransfer.getTanks(); tank++) {
            FluidStack fluidStack = fluidTransfer.getFluidInTank(tank);
            if (fluidStack.isEmpty()) {
                continue;
            }
            long amount = infinite ? Long.MAX_VALUE : fluidStack.getAmount();
            if (amount <= 0L) {
                continue;
            }
            long capacity = infinite ? amount : Math.max(amount, fluidTransfer.getTankCapacity(tank));
            JadeFluidObject fluid = JadeFluidObject.of(fluidStack.getFluid(), amount, fluidStack.getTag());
            CompoundTag view = FluidView.writeDefault(fluid, capacity);
            if (infinite || capacity == Long.MAX_VALUE) view.putBoolean(INFINITE_TAG, true);
            views.add(view);
        }
        return views;
    }
}
