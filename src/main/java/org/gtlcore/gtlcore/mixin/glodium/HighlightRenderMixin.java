package org.gtlcore.gtlcore.mixin.glodium;

import org.gtlcore.gtlcore.client.fix.ShaderHighlightOverlay;

import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent.Stage;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 光影包启用时把 Glodium 的方块高亮推迟到 AFTER_LEVEL 阶段补画（见 {@link ShaderHighlightOverlay}）。
 */
@Pseudo
@Mixin(targets = "com.glodblock.github.glodium.client.render.highlight.HighlightRender", remap = false)
public abstract class HighlightRenderMixin {

    @Inject(method = "hook", at = @At("HEAD"), cancellable = true, remap = false)
    private static void gtlcore$deferShaderHighlight(RenderLevelStageEvent event, CallbackInfo ci) {
        if (event.getStage() == Stage.AFTER_PARTICLES && ShaderHighlightOverlay.deferIfShaderActive(event)) {
            ci.cancel();
        }
    }
}
