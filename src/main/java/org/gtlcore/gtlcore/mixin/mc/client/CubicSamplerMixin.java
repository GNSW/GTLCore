package org.gtlcore.gtlcore.mixin.mc.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.util.CubicSampler;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(CubicSampler.class)
public abstract class CubicSamplerMixin {

    @Shadow
    @Final
    private static double[] GAUSSIAN_SAMPLE_KERNEL;

    // Keep the sky/fog call sites available to shader and weather mods. Only accelerate
    // vanilla render fetchers that actually reach CubicSampler. Other callers keep their sampler.
    @WrapMethod(method = "gaussianSampleVec3")
    private static Vec3 gtlcore$sampleColor(Vec3 pos, CubicSampler.Vec3Fetcher fetcher, Operation<Vec3> original) {
        Class<?> owner = fetcher.getClass().getNestHost();
        if (owner != ClientLevel.class && owner != FogRenderer.class) return original.call(pos, fetcher);

        int x = Mth.floor(pos.x()), y = Mth.floor(pos.y()), z = Mth.floor(pos.z());
        double dx = pos.x() - x, dy = pos.y() - y, dz = pos.z() - z;
        double red = 0, green = 0, blue = 0, total = 0;
        // Preserve fetch order, zero-weight samples and double rounding. Scalar sums
        // remove the loop-carried Vec3 allocation without caching any biome or time data.
        double[] kernel = GAUSSIAN_SAMPLE_KERNEL;
        for (int i = 0; i < kernel.length - 1; i++) {
            double wx = Mth.lerp(dx, kernel[i + 1], kernel[i]);
            for (int j = 0; j < kernel.length - 1; j++) {
                double wxy = wx * Mth.lerp(dy, kernel[j + 1], kernel[j]);
                for (int k = 0; k < kernel.length - 1; k++) {
                    double weight = wxy * Mth.lerp(dz, kernel[k + 1], kernel[k]);
                    total += weight;
                    Vec3 color = fetcher.fetch(x - 2 + i, y - 2 + j, z - 2 + k).scale(weight);
                    red += color.x;
                    green += color.y;
                    blue += color.z;
                }
            }
        }
        double scale = 1.0 / total;
        return new Vec3(red * scale, green * scale, blue * scale);
    }
}
