package org.gtlcore.gtlcore.mixin.gtm.client;

import org.gtlcore.gtlcore.client.fix.MaterialFrameModels;

import com.gregtechceu.gtceu.client.renderer.block.MaterialBlockRenderer;
import com.gregtechceu.gtceu.data.pack.GTDynamicResourcePack;

import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonElement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.function.Supplier;

/**
 * 材质框架的方块模型改成镂空模型，避免框架表面闪烁（见 {@link MaterialFrameModels}）。
 */
@Mixin(value = MaterialBlockRenderer.class, remap = false)
public abstract class MaterialFrameModelMixin {

    @Redirect(
              method = "reinitModels",
              at = @At(
                       value = "INVOKE",
                       target = "Lcom/gregtechceu/gtceu/data/pack/GTDynamicResourcePack;addBlockModel(Lnet/minecraft/resources/ResourceLocation;Ljava/util/function/Supplier;)V"),
              require = 0)
    private static void gtlcore$registerFrameModel(ResourceLocation modelId, Supplier<JsonElement> original) {
        GTDynamicResourcePack.addBlockModel(modelId, MaterialFrameModels.rewrite(modelId, original.get()));
    }
}
