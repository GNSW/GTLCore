package org.gtlcore.gtlcore.mixin.bloom;

import org.gtlcore.gtlcore.client.bloom.EmissiveAliases;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.world.level.block.state.BlockState;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/**
 * These Forge models emit their quads only from the model-data overload. Preserve the original
 * model identity, renderer dispatch and CTM processing. Inventory-only models never get a binding.
 */
@Pseudo
@Mixin(targets = { "com.lowdragmc.lowdraglib.client.model.forge.LDLRendererModel$RendererBakedModel",
        "net.minecraftforge.client.model.CompositeModel$Baked" },
       remap = false)
public abstract class OculusRendererModelMixin implements EmissiveAliases.Direct {

    @Unique
    private EmissiveAliases.Binding gtlcore$bloom$binding;

    @Override
    public boolean gtlcore$bloom$bind(EmissiveAliases.Binding target) {
        if (gtlcore$bloom$binding == target) return false;
        gtlcore$bloom$binding = target;
        return true;
    }

    @ModifyReturnValue(method = "getQuads(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/Direction;Lnet/minecraft/util/RandomSource;Lnet/minecraftforge/client/model/data/ModelData;Lnet/minecraft/client/renderer/RenderType;)Ljava/util/List;",
                       at = @At("RETURN"),
                       require = 0)
    private List<BakedQuad> gtlcore$bloom$material(List<BakedQuad> quads, BlockState state) {
        return gtlcore$bloom$binding == null ? quads : gtlcore$bloom$binding.replace(quads, state);
    }
}
