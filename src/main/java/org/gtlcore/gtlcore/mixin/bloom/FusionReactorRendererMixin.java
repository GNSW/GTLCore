package org.gtlcore.gtlcore.mixin.bloom;

import org.gtlcore.gtlcore.client.bloom.BloomAPI;

import net.minecraft.client.renderer.MultiBufferSource;

import com.mojang.blaze3d.vertex.VertexFormat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Pseudo
@Mixin(targets = "com.gregtechceu.gtceu.client.renderer.machine.FusionReactorRenderer", remap = false)
public abstract class FusionReactorRendererMixin {

    @ModifyVariable(method = "render", at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0, remap = false)
    private MultiBufferSource gtlcore$bloom$captureRing(MultiBufferSource original) {
        if (!BloomAPI.isCollecting()) return original;
        return type -> {
            var vertices = original.getBuffer(type);
            return type.mode() == VertexFormat.Mode.TRIANGLE_STRIP ?
                    BloomAPI.emissive(vertices, type.mode(), null) : vertices;
        };
    }
}
