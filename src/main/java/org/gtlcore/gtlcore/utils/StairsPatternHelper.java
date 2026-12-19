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
 * 楼梯的结构谓词：方块 + 相对控制器的朝向 + 上下。
 *
 * <p>
 * 不比对 {@code SHAPE} 和 {@code WATERLOGGED}：SHAPE 在墙角会被 {@code updateShape} 自动改成 inner/outer，
 * WATERLOGGED 取决于放置环境，写进匹配条件会让结构在墙角或水里永远无法成型。
 */
public final class StairsPatternHelper {

    private StairsPatternHelper() {}

    public static BlockState state(Block stairs, RelativeDirection facing, boolean top) {
        return stairs.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING,
                        DirectionalBlockStates.resolve(facing, Direction.NORTH))
                .setValue(BlockStateProperties.HALF, top ? Half.TOP : Half.BOTTOM);
    }

    public static BlockInfo info(Block stairs, RelativeDirection facing, boolean top) {
        return BlockInfo.fromBlockState(state(stairs, facing, top));
    }

    public static TraceabilityPredicate predicate(Block stairs, RelativeDirection facing, boolean top) {
        Half half = top ? Half.TOP : Half.BOTTOM;
        return Predicates.custom(
                worldState -> {
                    var controller = worldState.getController();
                    if (controller == null) return false;
                    Direction actual = DirectionalBlockStates.resolve(facing, controller.self().getFrontFacing());
                    return matches(worldState.getBlockState(), stairs, actual, half);
                },
                () -> new BlockInfo[] { info(stairs, facing, top) });
    }

    private static boolean matches(BlockState current, Block stairs, Direction facing, Half half) {
        return current.getBlock() == stairs &&
                current.getValue(BlockStateProperties.HORIZONTAL_FACING) == facing &&
                current.getValue(BlockStateProperties.HALF) == half;
    }
}
