package org.gtlcore.gtlcore.mixin.mc.client;

import org.gtlcore.gtlcore.client.fix.MaterialIconTypeCaches;

import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;

/**
 * Portions adapted from GregTech-Odyssey/GregTech-Modern PR #66 (LGPL-3.0).
 * Cache invalidation must happen before the atlas stitches, so do it at reload start
 * rather than at model bake time.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftReloadCacheMixin {

    @Inject(method = "reloadResourcePacks(Z)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"))
    private void gtlcore$invalidateMaterialTextureCachesOnReload(boolean error,
                                                                 CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        MaterialIconTypeCaches.clearIconCaches();
    }
}
