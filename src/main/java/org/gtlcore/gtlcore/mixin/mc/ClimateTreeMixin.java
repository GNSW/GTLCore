package org.gtlcore.gtlcore.mixin.mc;

import org.gtlcore.gtlcore.integration.kjs.C2Pack;

import net.minecraft.world.level.biome.Climate;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.RandomAccess;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;

@Mixin(targets = "net.minecraft.world.level.biome.Climate$RTree")
public abstract class ClimateTreeMixin {

    // A subtree's bounding box needs just the extrema on each axis. The original
    // span fold allocates a new immutable interval at every intermediate step.
    @Inject(method = "buildParameterSpace", at = @At("HEAD"), cancellable = true)
    private static void gtlcore$bounds(List<?> nodes, CallbackInfoReturnable<List<Climate.Parameter>> cir) {
        if (!C2Pack.ENABLED || nodes.isEmpty() || !(nodes instanceof RandomAccess)) return;
        var first = ((ClimateNodeAccessor) nodes.get(0)).gtlcore$parameters();
        var bounds = new ArrayList<Climate.Parameter>(first.length);
        for (int axis = 0; axis < first.length; axis++) {
            var initial = first[axis];
            long min = initial.min();
            long max = initial.max();
            for (int i = 1; i < nodes.size(); i++) {
                var interval = ((ClimateNodeAccessor) nodes.get(i)).gtlcore$parameters()[axis];
                min = Math.min(min, interval.min());
                max = Math.max(max, interval.max());
            }
            bounds.add(min == initial.min() && max == initial.max() ? initial : new Climate.Parameter(min, max));
        }
        cir.setReturnValue(bounds);
    }

    @Shadow
    private static Comparator<Object> comparator(int axis, boolean absolute) {
        throw new AssertionError();
    }

    // Each trial compares every axis, just with a different leading axis. Two
    // nodes compare equal in one trial iff they tie in all trials. Stable sorting
    // independent copies therefore keeps exactly the same ties as sequential sorts.
    // Vanilla still chooses the winning split and builds the children in order.
    @WrapOperation(method = "build",
                   at = @At(value = "INVOKE",
                            ordinal = 0,
                            target = "Lnet/minecraft/world/level/biome/Climate$RTree;sort(Ljava/util/List;IIZ)V"))
    private static void gtlcore$trialSort(List<Object> nodes, int dimensions, int first, boolean absolute,
                                          Operation<Void> sort,
                                          @Share("orders") LocalRef<List<ForkJoinTask<List<Object>>>> orders) {
        if (!C2Pack.ENABLED || absolute || nodes.size() < 256 || ForkJoinPool.getCommonPoolParallelism() < 2) {
            sort.call(nodes, dimensions, first, absolute);
            return;
        }
        if (first == 0) {
            var jobs = new ArrayList<ForkJoinTask<List<Object>>>(dimensions - 1);
            for (int i = 1; i < dimensions; i++) {
                int axis = i;
                List<Object> copy = new ArrayList<>(nodes);
                jobs.add(ForkJoinPool.commonPool().submit(() -> {
                    sort.call(copy, dimensions, axis, false);
                    return copy;
                }));
            }
            orders.set(jobs);
            sort.call(nodes, dimensions, first, false);
        } else {
            Collections.copy(nodes, orders.get().get(first - 1).join());
        }
    }

    // Vanilla sorts once per possible leading axis at each split. Compare in the
    // same cyclic order, without walking a nested thenComparing chain on every hit.
    @Inject(method = "sort", at = @At("HEAD"), cancellable = true)
    private static void gtlcore$sort(List<?> nodes, int dimensions, int first, boolean absolute, CallbackInfo ci) {
        if (!C2Pack.ENABLED || dimensions < 2) return;

        @SuppressWarnings("unchecked")
        Comparator<Object>[] axes = (Comparator<Object>[]) new Comparator<?>[dimensions];
        for (int i = 0; i < dimensions; i++) {
            axes[i] = comparator((first + i) % dimensions, absolute);
        }
        nodes.sort((a, b) -> {
            for (var axis : axes) {
                int result = axis.compare(a, b);
                if (result != 0) return result;
            }
            return 0;
        });
        ci.cancel();
    }
}
