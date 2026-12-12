package org.gtlcore.gtlcore.utils;

import com.gregtechceu.gtceu.api.pattern.Predicates;
import com.gregtechceu.gtceu.api.pattern.TraceabilityPredicate;

import com.lowdragmc.lowdraglib.utils.BlockInfo;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;

/**
 * 半砖的结构谓词：方块 + 上/下/双层。
 *
 * <p>
 * 不比对 {@code WATERLOGGED}：取决于放置环境，写进匹配条件会让水里的半砖永远无法成型。
 */
public final class SlabPatternHelper {

    private SlabPatternHelper() {}

    public static BlockState state(Block slab, SlabType type) {
        return slab.defaultBlockState().setValue(SlabBlock.TYPE, type);
    }

    public static BlockInfo info(Block slab, SlabType type) {
        return BlockInfo.fromBlockState(state(slab, type));
    }

    public static TraceabilityPredicate predicate(Block slab, SlabType type) {
        return Predicates.custom(
                worldState -> matches(worldState.getBlockState(), slab, type),
                () -> new BlockInfo[] { info(slab, type) });
    }

    private static boolean matches(BlockState current, Block slab, SlabType type) {
        return current.getBlock() == slab && current.getValue(SlabBlock.TYPE) == type;
    }
}
