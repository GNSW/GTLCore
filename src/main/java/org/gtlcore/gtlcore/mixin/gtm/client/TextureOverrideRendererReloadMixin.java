package org.gtlcore.gtlcore.mixin.gtm.client;

import org.gtlcore.gtlcore.client.fix.IModelRendererCacheInvalidatable;

import com.gregtechceu.gtceu.client.renderer.block.TextureOverrideRenderer;

import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Portions adapted from GregTech-Odyssey/GregTech-Modern PR #66 (LGPL-3.0).
 * TextureOverrideRenderer bypasses LDLib's cache-entry methods, so invalidate before its
 * own overrides read itemModel/blockModels.
 */
@Mixin(value = TextureOverrideRenderer.class, remap = false)
public abstract class TextureOverrideRendererReloadMixin {

    @Inject(method = "getItemBakedModel()Lnet/minecraft/client/resources/model/BakedModel;",
            at = @At("HEAD"),
            remap = false)
    private void gtlcore$refreshItemModel(CallbackInfoReturnable<BakedModel> cir) {
        ((IModelRendererCacheInvalidatable) (Object) this).gtlcore$invalidateStaleCaches();
    }

    @Inject(method = "getRotatedModel(Lnet/minecraft/core/Direction;)Lnet/minecraft/client/resources/model/BakedModel;",
            at = @At("HEAD"),
            remap = false)
    private void gtlcore$refreshRotatedModel(Direction facing, CallbackInfoReturnable<BakedModel> cir) {
        ((IModelRendererCacheInvalidatable) (Object) this).gtlcore$invalidateStaleCaches();
    }
}
