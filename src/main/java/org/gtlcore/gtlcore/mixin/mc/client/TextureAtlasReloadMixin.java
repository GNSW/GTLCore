package org.gtlcore.gtlcore.mixin.mc.client;

import org.gtlcore.gtlcore.client.fix.ResourceReloadEpoch;

import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Portions adapted from GregTech-Odyssey/GregTech-Modern PR #66 (LGPL-3.0).
 * Bumps the cache epoch only after the block atlas upload has replaced its sprites.
 */
@Mixin(TextureAtlas.class)
public abstract class TextureAtlasReloadMixin {

    @Shadow
    @Final
    private ResourceLocation location;

    @Inject(method = "upload", at = @At("RETURN"))
    private void gtlcore$bumpEpochOnAtlasUpload(SpriteLoader.Preparations preparations, CallbackInfo ci) {
        if (TextureAtlas.LOCATION_BLOCKS.equals(this.location)) {
            ResourceReloadEpoch.onAtlasReloaded();
        }
    }
}
