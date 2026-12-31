package org.gtlcore.gtlcore.mixin.bloom;

import org.gtlcore.gtlcore.client.bloom.BloomClient;
import org.gtlcore.gtlcore.client.bloom.SectionMeshes;
import org.gtlcore.gtlcore.client.bloom.TerrainCapture;

import me.jellysquid.mods.sodium.client.render.chunk.RenderSection;
import me.jellysquid.mods.sodium.client.render.chunk.data.BuiltSectionInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = RenderSection.class, remap = false)
public abstract class EmbeddiumRenderSectionMixin implements TerrainCapture.InFlight {

    @Override
    public boolean gtlcore$compiling() {
        var token = ((RenderSection) (Object) this).getBuildCancellationToken();
        return token != null && !token.isCancelled();
    }

    // Only the renderer can decide which build won. Cancelled or superseded tasks never publish.
    @Inject(method = "setInfo", at = @At("RETURN"))
    private void gtlcore$accept(BuiltSectionInfo info, CallbackInfo ci) {
        if (info instanceof TerrainCapture.Holder holder) {
            TerrainCapture capture = holder.gtlcore$capture();
            if (capture != null) {
                holder.gtlcore$capture(null);
                BloomClient.MESHES.acceptCapture(capture);
            } else if (SectionMeshes.tracking()) {
                // The task may have been submitted while local bloom was off.
                var section = (RenderSection) (Object) this;
                BloomClient.MESHES.terrainReady(section.getChunkX(), section.getChunkY(), section.getChunkZ());
            }
        }
    }
}
