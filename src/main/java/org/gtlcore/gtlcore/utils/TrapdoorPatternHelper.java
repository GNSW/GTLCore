package org.gtlcore.gtlcore.utils;

import com.gregtechceu.gtceu.api.pattern.Predicates;
import com.gregtechceu.gtceu.api.pattern.TraceabilityPredicate;
import com.gregtechceu.gtceu.api.pattern.util.RelativeDirection;

import com.lowdragmc.lowdraglib.utils.BlockInfo;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;

/**
 * 活板门的结构谓词：方块 + 相对控制器的朝向 + 上下 + 开合。
 *
 * <p>
 * 不比对 {@code POWERED} 和 {@code WATERLOGGED}：POWERED 由红石决定，WATERLOGGED 取决于放置环境，
 * 写进匹配条件会让红石旁或水里的活板门永远无法成型。
 */
public final class TrapdoorPatternHelper {

    private TrapdoorPatternHelper() {}

    public static BlockState state(Block trapdoor, RelativeDirection facing, boolean top, boolean open) {
        return trapdoor.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING,
                        DirectionalBlockStates.resolve(facing, Direction.NORTH))
                .setValue(BlockStateProperties.HALF, top ? Half.TOP : Half.BOTTOM)
                .setValue(BlockStateProperties.OPEN, open);
    }

    public static BlockInfo info(Block trapdoor, RelativeDirection facing, boolean top, boolean open) {
        return BlockInfo.fromBlockState(state(trapdoor, facing, top, open));
    }

    public static TraceabilityPredicate predicate(Block trapdoor, RelativeDirection facing, boolean top,
                                                  boolean open) {
        Half half = top ? Half.TOP : Half.BOTTOM;
        return Predicates.custom(
                worldState -> {
                    var controller = worldState.getController();
                    if (controller == null) return false;
                    Direction actual = DirectionalBlockStates.resolve(facing, controller.self().getFrontFacing());
                    return matches(worldState.getBlockState(), trapdoor, actual, half, open);
                },
                () -> new BlockInfo[] { info(trapdoor, facing, top, open) });
    }

    private static boolean matches(BlockState current, Block trapdoor, Direction facing, Half half, boolean open) {
        return current.getBlock() == trapdoor &&
                current.getValue(BlockStateProperties.HORIZONTAL_FACING) == facing &&
                current.getValue(BlockStateProperties.HALF) == half &&
                current.getValue(BlockStateProperties.OPEN) == open;
    }
}
