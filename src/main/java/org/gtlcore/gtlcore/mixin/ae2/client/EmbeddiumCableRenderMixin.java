package org.gtlcore.gtlcore.mixin.ae2.client;

import org.gtlcore.gtlcore.client.ae2.CableRenderFilter;

import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.world.level.block.entity.BlockEntity;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = SodiumWorldRenderer.class, remap = false)
public abstract class EmbeddiumCableRenderMixin {

    // Only the per-pass traversal is filtered. Never modify RenderSection's persistent lists
    // or the separate iterator used by shadow renderers.
    @ModifyExpressionValue(method = "renderBlockEntities(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/RenderBuffers;Lit/unimi/dsi/fastutil/longs/Long2ObjectMap;FLnet/minecraft/client/renderer/MultiBufferSource$BufferSource;DDDLnet/minecraft/client/renderer/blockentity/BlockEntityRenderDispatcher;)V",
                           require = 0,
                           at = @At(value = "INVOKE", target = "Lme/jellysquid/mods/sodium/client/render/chunk/RenderSection;getCulledBlockEntities()[Lnet/minecraft/world/level/block/entity/BlockEntity;"))
    private BlockEntity[] gtlcore$visibleCables(BlockEntity[] entries,
                                                @Local(argsOnly = true) Long2ObjectMap<?> breaking,
                                                @Local(argsOnly = true) BlockEntityRenderDispatcher dispatcher,
                                                @Share("cables") LocalRef<CableRenderFilter> pass) {
        if (entries == null || entries.length == 0) return entries;
        var filter = pass.get();
        if (filter == null) pass.set(filter = new CableRenderFilter());
        return filter.select(entries, breaking, dispatcher);
    }
}
