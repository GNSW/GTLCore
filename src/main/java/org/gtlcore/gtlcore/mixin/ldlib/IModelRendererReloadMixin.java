package org.gtlcore.gtlcore.mixin.ldlib;

import org.gtlcore.gtlcore.client.fix.IModelRendererCacheInvalidatable;
import org.gtlcore.gtlcore.client.fix.ResourceReloadEpoch;

import com.lowdragmc.lowdraglib.client.renderer.impl.IModelRenderer;

import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;

/**
 * Portions adapted from GregTech-Odyssey/GregTech-Modern PR #66 (LGPL-3.0) and its
 * ReloadAwareModelRenderer design. LDLib clears its model caches at atlas prepare time,
 * before the new atlas uploads; a cache entry baked in that window keeps old sprites.
 * Every IModelRenderer must drop those caches once per uploaded block-atlas epoch.
 */
@Mixin(value = IModelRenderer.class, remap = false)
public abstract class IModelRendererReloadMixin implements IModelRendererCacheInvalidatable {

    @Shadow
    protected BakedModel itemModel;

    @Shadow
    protected Map<Direction, BakedModel> blockModels;

    @Shadow
    protected Map<ModelState, BakedModel> modelCaches;

    @Unique
    private volatile int gtlcore$cacheEpoch = -1;

    @Override
    @Unique
    public void gtlcore$invalidateStaleCaches() {
        int current = ResourceReloadEpoch.get();
        if (current == gtlcore$cacheEpoch) return;
        itemModel = null;
        if (blockModels != null) blockModels.clear();
        if (modelCaches != null) modelCaches.clear();
        gtlcore$cacheEpoch = current;
    }

    @Inject(method = "getItemBakedModel()Lnet/minecraft/client/resources/model/BakedModel;",
            at = @At("HEAD"),
            remap = false)
    private void gtlcore$refreshItemModel(CallbackInfoReturnable<BakedModel> cir) {
        gtlcore$invalidateStaleCaches();
    }

    @Inject(method = "getBlockBakedModel(Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/client/resources/model/BakedModel;",
            at = @At("HEAD"),
            remap = false)
    private void gtlcore$refreshBlockModel(BlockAndTintGetter level, BlockPos pos, BlockState state,
                                           CallbackInfoReturnable<BakedModel> cir) {
        gtlcore$invalidateStaleCaches();
    }

    @Inject(method = "getRotatedModel(Lnet/minecraft/core/Direction;)Lnet/minecraft/client/resources/model/BakedModel;",
            at = @At("HEAD"),
            remap = false)
    private void gtlcore$refreshRotatedModel(Direction facing, CallbackInfoReturnable<BakedModel> cir) {
        gtlcore$invalidateStaleCaches();
    }
}
