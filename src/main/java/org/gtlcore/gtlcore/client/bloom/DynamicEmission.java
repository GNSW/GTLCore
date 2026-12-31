package org.gtlcore.gtlcore.client.bloom;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Objects;

import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4fc;

import static org.lwjgl.opengl.GL33C.*;

/** Render-thread geometry. One streaming mesh per texture, no allocation for an empty frame. */
public final class DynamicEmission {

    private final ArrayList<Batch> batches = new ArrayList<>();
    private int used, lastVertexCount;
    private boolean collecting, needsDepth;
    private long frame;

    public void begin() {
        endFrame();
        frame++;
        collecting = true;
    }

    boolean accepting() {
        return collecting && RenderSystem.isOnRenderThread() && BloomClient.active() && !ShaderCompat.shadowPass();
    }

    void requestDepth() {
        if (accepting()) needsDepth = true;
    }

    boolean hasSubmissions() {
        return needsDepth;
    }

    VertexConsumer consumer(VertexFormat.Mode mode, @Nullable ResourceLocation texture) {
        return consumer(mode, texture, false);
    }

    VertexConsumer consumer(VertexFormat.Mode mode, @Nullable ResourceLocation texture, boolean cameraRelative) {
        if (mode != VertexFormat.Mode.TRIANGLES && mode != VertexFormat.Mode.QUADS &&
                mode != VertexFormat.Mode.TRIANGLE_STRIP && mode != VertexFormat.Mode.TRIANGLE_FAN) {
            throw new IllegalArgumentException("Unsupported bloom primitive " + mode);
        }
        for (int i = 0; i < used; i++) {
            var batch = batches.get(i);
            if (Objects.equals(batch.texture, texture)) return new Stream(batch, mode, cameraRelative);
        }
        if (used == batches.size()) batches.add(new Batch());
        var batch = batches.get(used++);
        batch.texture = texture;
        batch.builder.begin(VertexFormat.Mode.TRIANGLES, EmissionFormat.BLOCK);
        return new Stream(batch, mode, cameraRelative);
    }

    public void finish() {
        if (!collecting) return;
        collecting = false;
        lastVertexCount = 0;
        for (int i = 0; i < used; i++) {
            Batch batch = batches.get(i);
            var result = batch.builder.endOrDiscardIfEmpty();
            if (result == null) continue;
            try {
                if (batch.mesh == null) batch.mesh = RawMesh.upload(result, false);
                else batch.mesh.streamTriangles(result.vertexBuffer());
                batch.textureId = batch.texture == null ? 0 :
                        Minecraft.getInstance().getTextureManager().getTexture(batch.texture).getId();
                batch.ready = true;
                lastVertexCount += result.drawState().vertexCount();
            } finally {
                result.release();
            }
        }
    }

    public boolean hasMesh() {
        return !collecting && used > 0 && lastVertexCount > 0;
    }

    public int lastVertexCount() {
        return lastVertexCount;
    }

    void draw(GlProgram emission) {
        for (int i = 0; i < used; i++) {
            var batch = batches.get(i);
            if (!batch.ready) continue;
            emission.integer("Textured", batch.textureId == 0 ? 0 : 1);
            if (batch.textureId != 0) glBindTexture(GL_TEXTURE_2D, batch.textureId);
            batch.mesh.draw();
        }
    }

    void endFrame() {
        for (int i = 0; i < used; i++) {
            var batch = batches.get(i);
            if (batch.builder.building()) {
                var discarded = batch.builder.endOrDiscardIfEmpty();
                if (discarded != null) discarded.release();
                batch.builder.discard();
            }
            batch.ready = false;
            batch.texture = null;
        }
        used = 0;
        collecting = needsDepth = false;
    }

    public void clear() {
        endFrame();
        for (var batch : batches) {
            if (batch.mesh != null) batch.mesh.close();
        }
        batches.clear();
        lastVertexCount = 0;
    }

    private static final class Batch {
        final BufferBuilder builder = new BufferBuilder(4096);
        ResourceLocation texture;
        int textureId;
        RawMesh mesh;
        boolean ready;
    }

    // Keep incomplete primitives isolated to one submission. Strips cannot join across renderers.
    private final class Stream implements VertexConsumer {

        private final long submitted = frame;
        private final Batch batch;
        private final VertexFormat.Mode mode;
        private final Matrix4fc view;
        private final float[][] previous;
        private final float[] current = { 0, 0, 0, 255, 255, 255, 255, 0, 0 };
        private int count;

        private Stream(Batch batch, VertexFormat.Mode mode, boolean cameraRelative) {
            this.batch = batch;
            this.mode = mode;
            previous = new float[mode == VertexFormat.Mode.QUADS ? 3 : 2][9];
            view = cameraRelative ? BloomClient.view() : null;
        }

        public VertexConsumer vertex(double x, double y, double z) {
            float px = (float) x, py = (float) y, pz = (float) z;
            if (view == null) {
                current[0] = px;
                current[1] = py;
                current[2] = pz;
            } else {
                current[0] = view.m00() * px + view.m10() * py + view.m20() * pz + view.m30();
                current[1] = view.m01() * px + view.m11() * py + view.m21() * pz + view.m31();
                current[2] = view.m02() * px + view.m12() * py + view.m22() * pz + view.m32();
            }
            return this;
        }

        public VertexConsumer color(int r, int g, int b, int a) {
            current[3] = r;
            current[4] = g;
            current[5] = b;
            current[6] = a;
            return this;
        }

        public VertexConsumer uv(float u, float v) {
            current[7] = u;
            current[8] = v;
            return this;
        }

        public VertexConsumer overlayCoords(int u, int v) {
            return this;
        }

        public VertexConsumer uv2(int u, int v) {
            return this;
        }

        public VertexConsumer normal(float x, float y, float z) {
            return this;
        }

        public void defaultColor(int r, int g, int b, int a) {
            color(r, g, b, a);
        }

        public void unsetDefaultColor() {
            Arrays.fill(current, 3, 7, 255);
        }

        public void endVertex() {
            if (!collecting || submitted != frame) return;
            if (mode == VertexFormat.Mode.QUADS) {
                // Publish the complete quad atomically, even if a producer aborts mid-face.
                if (count < 3) {
                    System.arraycopy(current, 0, previous[count++], 0, 9);
                    return;
                }
                emit(previous[0]);
                emit(previous[1]);
                emit(previous[2]);
                emit(previous[0]);
                emit(previous[2]);
                emit(current);
                needsDepth = true;
                count = 0;
                return;
            }
            if (count >= 2) {
                // Dynamic emission draws two-sided.
                int first = mode == VertexFormat.Mode.TRIANGLE_STRIP ? count & 1 : 0;
                emit(previous[first]);
                emit(previous[1 - first]);
                emit(current);
                needsDepth = true;
            }
            if (mode == VertexFormat.Mode.TRIANGLE_STRIP) {
                System.arraycopy(current, 0, previous[count & 1], 0, 9);
                count++;
            } else if (mode == VertexFormat.Mode.TRIANGLES && count == 2) {
                count = 0;
            } else {
                System.arraycopy(current, 0, previous[count == 0 ? 0 : 1], 0, 9);
                count++;
            }
        }

        private void emit(float[] v) {
            batch.builder.vertex(v[0], v[1], v[2]).color((int) v[3], (int) v[4], (int) v[5], (int) v[6])
                    .uv(v[7], v[8]).uv2(0x00F000F0).normal(0, 1, 0).endVertex();
        }
    }
}
