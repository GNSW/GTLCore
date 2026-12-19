package org.gtlcore.gtlcore.common.item.manipulator;

import org.gtlcore.gtlcore.config.ConfigHolder;

import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.wrapper.PlayerMainInvWrapper;

import appeng.api.config.Actionable;
import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;

import java.util.LinkedHashMap;
import java.util.Map;

public final class ManipulatorResources {

    private ManipulatorResources() {}

    public static void add(Map<AEKey, Long> map, AEKey key, long amount) {
        if (key != null && amount > 0) map.merge(key, amount, Math::addExact);
    }

    public static void add(Map<AEKey, Long> map, ItemStack stack) {
        if (stack.isEmpty()) return;
        GenericStack wrapped = GenericStack.unwrapItemStack(stack);
        if (wrapped != null) add(map, wrapped.what(), wrapped.amount());
        else add(map, AEItemKey.of(stack), stack.getCount());
    }

    public static ListTag save(Map<AEKey, Long> map) {
        ListTag tag = new ListTag();
        map.forEach((key, amount) -> {
            CompoundTag entry = new CompoundTag();
            entry.put("Key", key.toTagGeneric());
            entry.putLong("Amount", amount);
            tag.add(entry);
        });
        return tag;
    }

    public static Map<AEKey, Long> read(ListTag tag) {
        Map<AEKey, Long> result = new LinkedHashMap<>();
        for (Tag t : tag) {
            CompoundTag entry = (CompoundTag) t;
            AEKey key = AEKey.fromTagGeneric(entry.getCompound("Key"));
            if (key == null) throw new IllegalArgumentException("mm.error.saved_data");
            add(result, key, entry.getLong("Amount"));
        }
        return result;
    }

    public static long extract(ServerPlayer player, IGrid grid, AEKey key, long amount, boolean simulate) {
        long got = grid == null ? 0 : grid.getStorageService().getInventory().extract(key, amount,
                simulate ? Actionable.SIMULATE : Actionable.MODULATE, IActionSource.ofPlayer(player));
        if (got == amount) return got;
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize() && got < amount; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (key instanceof AEItemKey item && item.matches(stack)) {
                int take = (int) Math.min(amount - got, stack.getCount());
                if (!simulate) inventory.removeItem(slot, take);
                got += take;
            } else if (key instanceof AEFluidKey fluid && stack.getCount() == 1) {
                var handler = FluidUtil.getFluidHandler(stack.copy()).orElse(null);
                if (handler == null) continue;
                var action = simulate ? IFluidHandler.FluidAction.SIMULATE : IFluidHandler.FluidAction.EXECUTE;
                var taken = handler.drain(fluid.toStack((int) Math.min(Integer.MAX_VALUE, amount - got)), action);
                got += taken.getAmount();
                if (!simulate && !taken.isEmpty()) inventory.setItem(slot, handler.getContainer());
            }
        }
        return got;
    }

    /** All commits, undo steps and cancellation share the task's allowance for the server tick. */
    static final class RefundBudget {

        private int tick = -1;
        private int remaining;
        private long deadline;

        void begin(int currentTick, long deadline) {
            if (tick != currentTick) {
                tick = currentTick;
                remaining = Math.max(1, ConfigHolder.INSTANCE.manipulator.operationsPerSecond / SharedConstants.TICKS_PER_SECOND);
            }
            this.deadline = deadline;
        }

        boolean available() {
            return remaining > 0 && System.nanoTime() < deadline;
        }
    }

    /** Returns the unaccepted amount; callers keep it in saved escrow. */
    static long insert(ServerPlayer player, IGrid grid, AEKey key, long amount, RefundBudget budget) {
        if (grid != null) amount -= grid.getStorageService().getInventory().insert(key, amount, Actionable.MODULATE, IActionSource.ofPlayer(player));
        if (amount == 0) return 0;
        if (key instanceof AEItemKey item) {
            var inventory = new PlayerMainInvWrapper(player.getInventory());
            var level = player.serverLevel();
            int stackSize = item.toStack().getMaxStackSize();
            while (amount > 0 && budget.available()) {
                budget.remaining--;
                ItemStack stack = item.toStack((int) Math.min(amount, stackSize));
                int count = stack.getCount();
                // Inventory.add silently deletes overflow in creative mode.
                stack = ItemHandlerHelper.insertItemStacked(inventory, stack, false);
                amount -= count - stack.getCount();
                if (!stack.isEmpty()) {
                    if (level.restoringBlockSnapshots || !level.getGameRules().getBoolean(GameRules.RULE_DOBLOCKDROPS)) break;
                    int dropped = stack.getCount();
                    ItemEntity entity = new ItemEntity(level, player.getX(), player.getY(), player.getZ(), stack);
                    entity.setDefaultPickUpDelay();
                    if (!level.addFreshEntity(entity)) break;
                    amount -= dropped;
                }
            }
        } else if (key instanceof AEFluidKey fluid) {
            budget.remaining--;
            var inventory = player.getInventory();
            for (int slot = 0; slot < inventory.getContainerSize() && amount > 0; slot++) {
                ItemStack stack = inventory.getItem(slot);
                if (stack.getCount() != 1) continue;
                var handler = FluidUtil.getFluidHandler(stack.copy()).orElse(null);
                if (handler == null) continue;
                int filled = handler.fill(fluid.toStack((int) Math.min(Integer.MAX_VALUE, amount)), IFluidHandler.FluidAction.EXECUTE);
                if (filled > 0) {
                    inventory.setItem(slot, handler.getContainer());
                    amount -= filled;
                }
            }
        }
        return amount;
    }
}
