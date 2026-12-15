package org.gtlcore.gtlcore.mixin.mc;

import org.gtlcore.gtlcore.integration.kjs.world.C2World;

import com.gregtechceu.gtceu.core.IGTTagLoader;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.TagLoader;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Map;

// Apply pack defaults before KubeJS patch listeners (1000) and GT's generated tags (500).
@Mixin(value = TagLoader.class, priority = 1100)
public abstract class C2TagLoaderMixin {

    @Inject(method = "load", at = @At("RETURN"))
    private void gtlcore$applyPackTags(ResourceManager resources,
                                       CallbackInfoReturnable<Map<ResourceLocation, List<TagLoader.EntryWithSource>>> cir) {
        var registry = ((IGTTagLoader<?>) this).gtceu$getRegistry();
        if (registry != null) C2World.applyTags(cir.getReturnValue(), registry);
    }
}
