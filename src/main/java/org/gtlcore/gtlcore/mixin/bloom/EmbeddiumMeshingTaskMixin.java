package org.gtlcore.gtlcore.mixin.bloom;

import org.gtlcore.gtlcore.client.bloom.BloomClient;
import org.gtlcore.gtlcore.client.bloom.TerrainCapture;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSection;
import me.jellysquid.mods.sodium.client.render.chunk.compile.ChunkBuildOutput;
import me.jellysquid.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderContext;
import me.jellysquid.mods.sodium.client.render.chunk.compile.tasks.ChunkBuilderMeshingTask;
import me.jellysquid.mods.sodium.client.render.chunk.data.BuiltSectionInfo;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ChunkBuilderMeshingTask.class, remap = false)
public abstract class EmbeddiumMeshingTaskMixin {

    @Shadow
    @Final
    private RenderSection render;

    @Unique
    private TerrainCapture gtlcore$bloom;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void gtlcore$start(CallbackInfo ci) {
        gtlcore$bloom = BloomClient.MESHES.beginCapture(render.getChunkX(), render.getChunkY(), render.getChunkZ(),
                (TerrainCapture.InFlight) render);
    }

    @ModifyExpressionValue(method = "execute(Lme/jellysquid/mods/sodium/client/render/chunk/compile/ChunkBuildContext;Lme/jellysquid/mods/sodium/client/util/task/CancellationToken;)Lme/jellysquid/mods/sodium/client/render/chunk/compile/ChunkBuildOutput;",
                           at = @At(value = "NEW", target = "Lme/jellysquid/mods/sodium/client/render/chunk/compile/pipeline/BlockRenderContext;"))
    private BlockRenderContext gtlcore$attach(BlockRenderContext context) {
        ((TerrainCapture.Holder) context).gtlcore$capture(gtlcore$bloom);
        return context;
    }

    @Inject(method = "execute(Lme/jellysquid/mods/sodium/client/render/chunk/compile/ChunkBuildContext;Lme/jellysquid/mods/sodium/client/util/task/CancellationToken;)Lme/jellysquid/mods/sodium/client/render/chunk/compile/ChunkBuildOutput;",
            at = @At("RETURN"))
    private void gtlcore$finish(CallbackInfoReturnable<ChunkBuildOutput> ci) {
        ChunkBuildOutput output = ci.getReturnValue();
        if (gtlcore$bloom == null || output == null || output.info == null || output.info == BuiltSectionInfo.EMPTY) return;
        gtlcore$bloom.finish();
        ((TerrainCapture.Holder) output.info).gtlcore$capture(gtlcore$bloom);
    }
}
