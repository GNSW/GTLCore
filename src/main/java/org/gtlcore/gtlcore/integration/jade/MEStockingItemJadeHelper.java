package org.gtlcore.gtlcore.integration.jade;

import org.gtlcore.gtlcore.api.machine.trait.MEStock.IOptimizedMEList;
import org.gtlcore.gtlcore.common.machine.multiblock.part.MEDualHatchStockPartMachine;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEIOPartMachine;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEStockingPatternBufferPartMachine;
import org.gtlcore.gtlcore.integration.ae2.storage.PreciseInventoryDisplayService;
import org.gtlcore.gtlcore.mixin.gtm.ae.machine.MEInputBusPartMachineAccessor;
import org.gtlcore.gtlcore.utils.NumberUtils;

import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.integration.ae2.machine.MEBusPartMachine;
import com.gregtechceu.gtceu.integration.ae2.machine.MEInputBusPartMachine;
import com.gregtechceu.gtceu.integration.ae2.slot.ExportOnlyAEItemList;
import com.gregtechceu.gtceu.integration.ae2.slot.ExportOnlyAEItemSlot;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;

import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.storage.MEStorage;
import it.unimi.dsi.fastutil.objects.Object2LongLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import org.jetbrains.annotations.Nullable;
import snownee.jade.api.ui.IDisplayHelper;
import snownee.jade.api.view.ClientViewGroup;
import snownee.jade.api.view.ItemView;
import snownee.jade.api.view.ViewGroup;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class MEStockingItemJadeHelper {

    private static final String LONG_AMOUNT_TAG = "GTLJadeLongAmount";
    // 只有明确的无限来源才带此标记；网络提取返回 Long.MAX_VALUE 只是上限，不代表无限。
    private static final String INFINITE_TAG = "GTLJadeInfinite";
    // 高容量磁盘按 BigInteger 存储，提取值饱和为 long 上限时用它显示真实数量。
    private static final String EXACT_AMOUNT_TAG = "GTLJadeExactAmount";

    private MEStockingItemJadeHelper() {}

    public static @Nullable List<ViewGroup<ItemStack>> createGroups(MetaMachine machine) {
        if (machine instanceof MEStockingPatternBufferPartMachine stockingPatternBuffer) {
            List<ItemStack> views = createItemViews(stockingPatternBuffer, stockingPatternBuffer.getStockingItemMap());
            if (views.isEmpty()) {
                return Collections.emptyList();
            }
            return List.of(new ViewGroup<>(views));
        }

        ExportOnlyAEItemList itemHandler = getStockingItemHandler(machine);
        if (itemHandler == null) {
            return null;
        }

        List<ItemStack> views = createItemViews(machine, itemHandler);
        if (views.isEmpty()) {
            return Collections.emptyList();
        }
        return List.of(new ViewGroup<>(views));
    }

    public static List<ClientViewGroup<ItemView>> createClientGroups(List<ViewGroup<ItemStack>> groups) {
        return ClientViewGroup.map(groups, MEStockingItemJadeHelper::createItemView, null);
    }

    private static @Nullable ExportOnlyAEItemList getStockingItemHandler(MetaMachine machine) {
        if (machine instanceof MEInputBusPartMachine) {
            return ((MEInputBusPartMachineAccessor) machine).gtlcore$getAeItemHandler();
        }

        ExportOnlyAEItemList itemHandler = null;
        if (machine instanceof MEDualHatchStockPartMachine dualHatch) {
            itemHandler = dualHatch.aeItemHandler;
        }
        if (itemHandler instanceof IOptimizedMEList optimized && optimized.isStocking()) {
            return itemHandler;
        }
        return null;
    }

    private static List<ItemStack> createItemViews(MetaMachine machine, ExportOnlyAEItemList itemHandler) {
        if (itemHandler instanceof IOptimizedMEList optimized && optimized.isStocking()) {
            if (machine instanceof MEBusPartMachine meMachine && meMachine.getMainNode().getGrid() == null) {
                return Collections.emptyList();
            }
            return createItemViews(machine, optimized.getMEItemMap());
        }

        Object2LongLinkedOpenHashMap<AEItemKey> amounts = new Object2LongLinkedOpenHashMap<>();
        for (ExportOnlyAEItemSlot slot : itemHandler.getInventory()) {
            GenericStack stock = slot.getStock();
            if (stock == null || stock.amount() <= 0L || !(stock.what() instanceof AEItemKey itemKey)) {
                continue;
            }
            long amount = NumberUtils.saturatedAdd(amounts.getLong(itemKey), stock.amount());
            amounts.put(itemKey, amount);
        }

        List<AEKey> saturated = new ArrayList<>();
        for (Object2LongMap.Entry<AEItemKey> entry : amounts.object2LongEntrySet()) {
            if (entry.getLongValue() == Long.MAX_VALUE) saturated.add(entry.getKey());
        }
        Map<AEKey, BigInteger> exact = exactAmounts(machine, saturated);
        Set<AEKey> infinite = infiniteAmounts(machine, saturated);

        List<ItemStack> views = new ArrayList<>(amounts.size());
        for (Object2LongMap.Entry<AEItemKey> entry : amounts.object2LongEntrySet()) {
            long amount = entry.getLongValue();
            if (amount <= 0L) {
                continue;
            }
            ItemStack stack = entry.getKey().toStack(1);
            if (!stack.isEmpty()) {
                stack.getOrCreateTag().putLong(LONG_AMOUNT_TAG, amount);
                if (amount == Long.MAX_VALUE) applyAmountTags(stack, entry.getKey(), exact, infinite);
                views.add(stack);
            }
        }
        return views;
    }

    private static List<ItemStack> createItemViews(MetaMachine machine, @Nullable Object2LongMap<ItemStack> amounts) {
        if (amounts == null || amounts.isEmpty()) {
            return Collections.emptyList();
        }

        List<AEKey> saturated = new ArrayList<>();
        for (Object2LongMap.Entry<ItemStack> entry : amounts.object2LongEntrySet()) {
            if (entry.getLongValue() == Long.MAX_VALUE && !entry.getKey().isEmpty()) {
                saturated.add(AEItemKey.of(entry.getKey()));
            }
        }
        Map<AEKey, BigInteger> exact = exactAmounts(machine, saturated);
        Set<AEKey> infinite = infiniteAmounts(machine, saturated);

        List<ItemStack> views = new ArrayList<>(amounts.size());
        for (Object2LongMap.Entry<ItemStack> entry : amounts.object2LongEntrySet()) {
            long amount = entry.getLongValue();
            ItemStack stack = entry.getKey();
            if (amount <= 0L || stack.isEmpty()) {
                continue;
            }
            stack = stack.copy();
            stack.setCount(1);
            stack.getOrCreateTag().putLong(LONG_AMOUNT_TAG, amount);
            if (amount == Long.MAX_VALUE) applyAmountTags(stack, AEItemKey.of(entry.getKey()), exact, infinite);
            views.add(stack);
        }
        return views;
    }

    private static ItemView createItemView(ItemStack stack) {
        long amount = getLongAmount(stack);
        if (amount <= 0L) {
            return new ItemView(stack);
        }
        CompoundTag tag = stack.getTag();
        String text;
        if (tag != null && tag.getBoolean(INFINITE_TAG)) {
            text = "∞";
        } else {
            String exact = tag == null ? "" : tag.getString(EXACT_AMOUNT_TAG);
            if (!exact.isEmpty()) {
                try {
                    text = IDisplayHelper.get().humanReadableNumber(new BigInteger(exact).doubleValue(), "", false, null);
                } catch (NumberFormatException ignored) {
                    // 精确值损坏时保留 Jade 的默认数量显示。
                    text = NumberUtils.formatLong(amount);
                }
            } else {
                text = NumberUtils.formatLong(amount);
            }
        }
        return new ItemView(removeAmountTags(stack), text);
    }

    private static void applyAmountTags(ItemStack stack, AEKey key, Map<AEKey, BigInteger> exact, Set<AEKey> infinite) {
        if (infinite.contains(key)) {
            stack.getOrCreateTag().putBoolean(INFINITE_TAG, true);
            return;
        }
        BigInteger exactAmount = exact.get(key);
        if (exactAmount != null) stack.getOrCreateTag().putString(EXACT_AMOUNT_TAG, exactAmount.toString());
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
        if (machine instanceof MEIOPartMachine ioPart) {
            IGrid grid = ioPart.getMainNode().getGrid();
            return grid == null ? null :
                    new NetworkAccess(grid.getStorageService().getInventory(),
                            IActionSource.ofMachine(ioPart.getMainNode()::getNode));
        }
        return null;
    }

    private record NetworkAccess(MEStorage inventory, IActionSource source) {}

    private static long getLongAmount(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        return tag != null && tag.contains(LONG_AMOUNT_TAG, Tag.TAG_LONG) ? tag.getLong(LONG_AMOUNT_TAG) : 0L;
    }

    private static ItemStack removeAmountTags(ItemStack stack) {
        ItemStack displayStack = stack.copy();
        CompoundTag tag = displayStack.getTag();
        if (tag != null) {
            tag.remove(LONG_AMOUNT_TAG);
            tag.remove(INFINITE_TAG);
            tag.remove(EXACT_AMOUNT_TAG);
            if (tag.isEmpty()) {
                displayStack.setTag(null);
            }
        }
        return displayStack;
    }
}
