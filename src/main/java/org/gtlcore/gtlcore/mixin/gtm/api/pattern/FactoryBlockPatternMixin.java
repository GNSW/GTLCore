package org.gtlcore.gtlcore.mixin.gtm.api.pattern;

import org.gtlcore.gtlcore.api.pattern.BlockPatternAccessor;
import org.gtlcore.gtlcore.api.pattern.GTLCorePatterns;
import org.gtlcore.gtlcore.api.pattern.PatternGroups;

import com.gregtechceu.gtceu.api.pattern.BlockPattern;
import com.gregtechceu.gtceu.api.pattern.FactoryBlockPattern;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;

import java.util.ArrayList;
import java.util.List;

/**
 * 把 {@link GTLCorePatterns} 登记的组写进构建好的 {@link BlockPattern}：组内各片的重复范围统一成组的范围，
 * 并生成 {@link PatternGroups}。没登记组的 pattern 原样返回。
 */
@Mixin(FactoryBlockPattern.class)
public abstract class FactoryBlockPatternMixin {

    @WrapMethod(method = "build", remap = false)
    private BlockPattern gtlcore$applyGroups(Operation<BlockPattern> original) {
        BlockPattern pattern = original.call();
        int[][] explicit = GTLCorePatterns.takeGroups((FactoryBlockPattern) (Object) this);
        if (explicit == null) return pattern;

        int aisles = pattern.aisleRepetitions.length;
        List<Integer> starts = new ArrayList<>(aisles);
        int cursor = 0;
        int index = 0;
        while (cursor < aisles) {
            if (index < explicit.length && explicit[index][0] == cursor) {
                int[] group = explicit[index++];
                int end = cursor + group[1];
                if (end > aisles) {
                    throw new IllegalArgumentException(
                            "repeatGroup: group at aisle " + cursor + " needs " + group[1] + " slices, only " + (aisles - cursor) + " left");
                }
                for (int aisle = cursor; aisle < end; aisle++) {
                    pattern.aisleRepetitions[aisle] = new int[] { group[2], group[3] };
                }
                starts.add(cursor);
                cursor = end;
                continue;
            }
            if (index < explicit.length && explicit[index][0] < cursor) {
                throw new IllegalArgumentException("repeatGroup: group at aisle " + explicit[index][0] + " overlaps another group");
            }
            starts.add(cursor);
            cursor++;
        }
        if (index < explicit.length) {
            throw new IllegalArgumentException("repeatGroup: group at aisle " + explicit[index][0] + " is out of range");
        }

        int[] groupStarts = new int[starts.size()];
        for (int i = 0; i < groupStarts.length; i++) groupStarts[i] = starts.get(i);
        ((BlockPatternAccessor) pattern).gtlcore$setGroups(PatternGroups.of(groupStarts, pattern.aisleRepetitions));
        return pattern;
    }
}
