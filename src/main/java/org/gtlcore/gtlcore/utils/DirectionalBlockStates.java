package org.gtlcore.gtlcore.utils;

import com.gregtechceu.gtceu.api.pattern.util.RelativeDirection;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * 结构里的朝向一律按「相对控制器」表达：定义时写 {@link RelativeDirection}，匹配和搭建时再换算成世界方向。
 *
 * <p>
 * 不能直接存世界方向：同一个结构整体旋转 90° 后，楼梯、活板门的朝向应当跟着转，而世界方向是死的。
 */
public final class DirectionalBlockStates {

    private static final RelativeDirection[] HORIZONTALS = {
            RelativeDirection.FRONT, RelativeDirection.BACK, RelativeDirection.LEFT, RelativeDirection.RIGHT
    };

    private DirectionalBlockStates() {}

    /** 相对方向在给定控制器朝向下对应的世界方向。 */
    public static Direction resolve(RelativeDirection dir, Direction facing) {
        return switch (dir) {
            case FRONT -> facing;
            case BACK -> facing.getOpposite();
            case LEFT -> facing.getCounterClockWise();
            case RIGHT -> facing.getClockWise();
            case UP -> Direction.UP;
            case DOWN -> Direction.DOWN;
        };
    }

    /** 世界方向相对基准朝向的表示；非水平方向退化成 FRONT。 */
    public static RelativeDirection toRelative(Direction world, Direction base) {
        for (RelativeDirection dir : HORIZONTALS) {
            if (resolve(dir, base) == world) return dir;
        }
        return RelativeDirection.FRONT;
    }

    /** 把以世界方向记录的 state 换成以 base 为基准的相对朝向。 */
    public static BlockState toRelativeState(BlockState state, Direction base) {
        if (!state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) return state;
        Direction world = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        return state.setValue(BlockStateProperties.HORIZONTAL_FACING,
                resolve(toRelative(world, base), Direction.NORTH));
    }

    /** 把以 NORTH 为基准的相对朝向换成 facing 下的世界朝向；搭结构时用。 */
    public static BlockState toActualState(BlockState state, Direction facing) {
        if (!state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) return state;
        Direction relative = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        return state.setValue(BlockStateProperties.HORIZONTAL_FACING,
                resolve(toRelative(relative, Direction.NORTH), facing));
    }
}
