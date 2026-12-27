package org.gtlcore.gtlcore.api.pattern;

import com.gregtechceu.gtceu.api.block.MetaMachineBlock;
import com.gregtechceu.gtceu.api.machine.IMachineBlockEntity;
import com.gregtechceu.gtceu.api.machine.feature.IDropSaveMachine;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiController;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.IdentityHashMap;
import java.util.Map;

/** Reuse facts about fresh GT machines for the duration of one JEI index pass. */
public final class PreviewMachineIndex {

    private static final ThreadLocal<PreviewMachineIndex> CURRENT = new ThreadLocal<>();

    private final Map<MetaMachineBlock, Boolean[]> facings = new IdentityHashMap<>();
    private final Map<BlockState, ItemStack> picks = new IdentityHashMap<>();

    public static void run(Runnable registration) {
        var previous = CURRENT.get();
        CURRENT.set(new PreviewMachineIndex());
        try {
            registration.run();
        } finally {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        }
    }

    public static boolean allows(MetaMachineBlock block, Direction facing) {
        var index = CURRENT.get();
        if (index == null || block.getClass() != MetaMachineBlock.class) return check(block, facing);
        var flags = index.facings.computeIfAbsent(block, ignored -> new Boolean[Direction.values().length]);
        if (flags[facing.ordinal()] == null) flags[facing.ordinal()] = check(block, facing);
        return flags[facing.ordinal()];
    }

    private static boolean check(MetaMachineBlock block, Direction facing) {
        if (block.newBlockEntity(BlockPos.ZERO, block.defaultBlockState()) instanceof IMachineBlockEntity holder) {
            var machine = holder.getMetaMachine();
            return !(machine instanceof IMultiController) && machine.isFacingValid(facing);
        }
        return true;
    }

    public static ItemStack pick(BlockGetter level, BlockPos pos, BlockState state) {
        var index = CURRENT.get();
        var block = state.getBlock();
        if (index == null || block.getClass() != MetaMachineBlock.class) return cloneItem(level, pos, state);
        var cached = index.picks.get(state);
        if (cached != null) return cached.copy();
        var pick = cloneItem(level, pos, state);
        // GT asks IDropSaveMachine to supply per-entity pick data. Always re-evaluate those.
        if (!pick.isEmpty() && !pick.hasTag() && level.getBlockEntity(pos) instanceof IMachineBlockEntity holder &&
                !(holder.getMetaMachine() instanceof IDropSaveMachine)) {
            index.picks.put(state, pick.copy());
        }
        return pick;
    }

    // 有些方块（如 GT 的灯）只在 Forge 的 5 参数 pick 方法里把状态写进物品 NBT，旧的三参数重载拿不到。
    public static ItemStack cloneItem(BlockGetter level, BlockPos pos, BlockState state) {
        return state.getBlock().getCloneItemStack(state,
                new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false), level, pos, null);
    }
}
