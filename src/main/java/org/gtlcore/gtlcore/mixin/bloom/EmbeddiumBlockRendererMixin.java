package org.gtlcore.gtlcore.mixin.bloom;

import org.gtlcore.gtlcore.client.bloom.TerrainCapture;

import net.caffeinemc.mods.sodium.api.util.ColorMixer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.world.phys.Vec3;

import me.jellysquid.mods.sodium.client.model.light.data.QuadLightData;
import me.jellysquid.mods.sodium.client.model.quad.BakedQuadView;
import me.jellysquid.mods.sodium.client.model.quad.properties.ModelQuadOrientation;
import me.jellysquid.mods.sodium.client.render.chunk.compile.ChunkBuildBuffers;
import me.jellysquid.mods.sodium.client.render.chunk.compile.buffers.ChunkModelBuilder;
import me.jellysquid.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderContext;
import me.jellysquid.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.terrain.material.Material;
import me.jellysquid.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import me.jellysquid.mods.sodium.client.util.ModelQuadUtil;
import org.embeddedt.embeddium.render.chunk.ChunkColorWriter;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = BlockRenderer.class, remap = false)
public abstract class EmbeddiumBlockRendererMixin {

    @Shadow
    @Final
    private ChunkVertexEncoder.Vertex[] vertices;

    @Shadow
    @Final
    private ChunkColorWriter colorEncoder;

    @Shadow
    private boolean useReorienting;

    @Inject(method = "renderModel", at = @At("HEAD"))
    private void gtlcore$begin(BlockRenderContext context, ChunkBuildBuffers buffers, CallbackInfo ci) {
        var capture = ((TerrainCapture.Holder) context).gtlcore$capture();
        if (capture != null) capture.begin(context.pos(), context.state());
    }

    // These paths bypass writeGeometry. Let Forge handle just this block with its model data.
    @Inject(method = "renderModel",
            at = {
                    @At(value = "INVOKE", target = "Lme/jellysquid/mods/sodium/client/compat/ccl/SinkingVertexBuilder;flush(Lme/jellysquid/mods/sodium/client/render/chunk/compile/buffers/ChunkModelBuilder;Lme/jellysquid/mods/sodium/client/render/chunk/terrain/material/Material;Lorg/joml/Vector3fc;)Z"),
                    @At(value = "INVOKE", target = "Lorg/embeddedt/embeddium/render/frapi/FRAPIRenderHandler;flush(Lme/jellysquid/mods/sodium/client/render/chunk/compile/ChunkBuildBuffers;Lorg/joml/Vector3fc;)V")
            })
    private void gtlcore$custom(BlockRenderContext context, ChunkBuildBuffers buffers, CallbackInfo ci) {
        var capture = ((TerrainCapture.Holder) context).gtlcore$capture();
        if (capture != null) capture.requireLocal();
    }

    // Capture before compact encoding. Connected UVs, neighbour culling, model offsets, tint
    // and vertex reordering have already been resolved against Embeddium's own world slice.
    @Inject(method = "writeGeometry",
            at = @At(value = "INVOKE",
                     target = "Lme/jellysquid/mods/sodium/client/render/chunk/vertex/builder/ChunkMeshBufferBuilder;push([Lme/jellysquid/mods/sodium/client/render/chunk/vertex/format/ChunkVertexEncoder$Vertex;Lme/jellysquid/mods/sodium/client/render/chunk/terrain/material/Material;)V"))
    private void gtlcore$quad(BlockRenderContext context, ChunkModelBuilder builder, Vec3 offset,
                              Material material, BakedQuadView quad, int[] colors, QuadLightData light, CallbackInfo ci) {
        var capture = ((TerrainCapture.Holder) context).gtlcore$capture();
        if (capture == null) return;
        if (!(quad instanceof BakedQuad baked)) {
            capture.requireLocal();
            return;
        }
        var data = capture.quad(baked);
        if (data == null) return;
        boolean legacy = colorEncoder == ChunkColorWriter.LEGACY;
        var order = legacy && useReorienting ? ModelQuadOrientation.orientByBrightness(light.br, light.lm) : ModelQuadOrientation.NORMAL;
        for (int i = 0; i < 4; i++) {
            var v = vertices[i];
            int color = v.color;
            if (legacy) {
                // Oculus can store AO in the alpha byte. Restore surface opacity and bake AO into RGB.
                int source = order.getVertexIndex(i);
                int rgba = ModelQuadUtil.mixARGBColors(colors[source], quad.getColor(source));
                color = ColorMixer.mulSingleWithoutAlpha(rgba, color >>> 24);
            }
            data.putFloat(v.x).putFloat(v.y).putFloat(v.z).putInt(color)
                    .putFloat(v.u).putFloat(v.v).putInt(v.light).putInt(0);
        }
    }
}
