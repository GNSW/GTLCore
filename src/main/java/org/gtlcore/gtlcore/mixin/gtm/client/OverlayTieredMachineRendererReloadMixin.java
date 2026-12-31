package org.gtlcore.gtlcore.mixin.gtm.client;

import org.gtlcore.gtlcore.client.fix.IModelRendererCacheInvalidatable;

import com.gregtechceu.gtceu.client.renderer.machine.OverlayTieredMachineRenderer;

import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Portions adapted from GregTech-Odyssey/GregTech-Modern PR #66 (LGPL-3.0).
 * OverlayTieredMachineRenderer overrides getRotatedModel without calling super, but uses
 * the inherited blockModels map; invalidate it before its lazy bake.
 */
@Mixin(value = OverlayTieredMachineRenderer.class, remap = false)
public abstract class OverlayTieredMachineRendererReloadMixin {

    @Inject(method = "getRotatedModel(Lnet/minecraft/core/Direction;)Lnet/minecraft/client/resources/model/BakedModel;",
            at = @At("HEAD"),
            remap = false)
    private void gtlcore$refreshRotatedModel(Direction facing, CallbackInfoReturnable<BakedModel> cir) {
        ((IModelRendererCacheInvalidatable) (Object) this).gtlcore$invalidateStaleCaches();
    }
}
