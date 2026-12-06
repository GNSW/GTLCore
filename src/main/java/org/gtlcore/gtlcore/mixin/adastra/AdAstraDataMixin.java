package org.gtlcore.gtlcore.mixin.adastra;

import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import earth.terrarium.adastra.common.planets.AdAstraData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AdAstraData.class)
public abstract class AdAstraDataMixin {

    @Inject(method = "canLaunchFrom", at = @At("HEAD"), cancellable = true, remap = false)
    private static void gtlcore$canLaunchFrom(ResourceKey<Level> dimension, CallbackInfoReturnable<Boolean> cir) {
        ResourceLocation location = dimension.location();
        if ("kubejs".equals(location.getNamespace()) && ("void".equals(location.getPath()) || "flat".equals(location.getPath()))) {
            cir.setReturnValue(true);
        }
    }
}
