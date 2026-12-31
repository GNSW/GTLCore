package org.gtlcore.gtlcore.mixin.bloom;

import org.gtlcore.gtlcore.client.bloom.BloomClient;
import org.gtlcore.gtlcore.client.bloom.SectionMeshes;
import org.gtlcore.gtlcore.client.bloom.TerrainCapture;

import net.minecraft.client.multiplayer.ClientLevel;

import me.jellysquid.mods.sodium.client.render.chunk.RenderSectionManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = RenderSectionManager.class, remap = false)
public abstract class EmbeddiumSectionManagerMixin implements TerrainCapture.Backend {

    @Shadow
    @Final
    private ClientLevel world;

    @Override
    public boolean gtlcore$built(int x, int y, int z) {
        return ((RenderSectionManager) (Object) this).isSectionBuilt(x, y, z);
    }

    // Called every terrain frame, even if the entire visible list predates enabling bloom.
    @Inject(method = "tickVisibleRenders", at = @At("HEAD"))
    private void gtlcore$activate(CallbackInfo ci) {
        if (SectionMeshes.tracking()) BloomClient.MESHES.bindTerrain(world, this);
    }

    @Inject(method = "destroy", at = @At("HEAD"))
    private void gtlcore$detach(CallbackInfo ci) {
        if (SectionMeshes.tracking()) BloomClient.MESHES.detachTerrain(this);
    }
}
