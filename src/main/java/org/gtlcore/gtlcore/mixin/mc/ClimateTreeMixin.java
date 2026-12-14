package org.gtlcore.gtlcore.mixin.mc;

import org.gtlcore.gtlcore.integration.kjs.C2Pack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Comparator;
import java.util.List;

@Mixin(targets = "net.minecraft.world.level.biome.Climate$RTree")
public abstract class ClimateTreeMixin {

    @Shadow
    private static Comparator<Object> comparator(int axis, boolean absolute) {
        throw new AssertionError();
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
