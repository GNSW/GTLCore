package org.gtlcore.gtlcore.mixin.bloom;

import org.gtlcore.gtlcore.client.bloom.TerrainCapture;

import me.jellysquid.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(value = BlockRenderContext.class, remap = false)
public abstract class EmbeddiumBlockContextMixin implements TerrainCapture.Holder {

    @Unique
    private TerrainCapture gtlcore$bloom;

    @Override
    public TerrainCapture gtlcore$capture() {
        return gtlcore$bloom;
    }

    @Override
    public void gtlcore$capture(TerrainCapture capture) {
        gtlcore$bloom = capture;
    }
}
