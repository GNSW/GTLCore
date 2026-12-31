package org.gtlcore.gtlcore.client.bloom;

import org.gtlcore.gtlcore.config.GlowStyle;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.world.phys.Vec3;

import com.mojang.blaze3d.systems.RenderSystem;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL45C;

import java.io.IOException;
import java.nio.ByteBuffer;

import static org.lwjgl.opengl.GL33C.*;

public final class BloomPipeline implements AutoCloseable {

    private static final int LEVELS = 4;
    private static final float[] BLACK = new float[4];

    private GlProgram emission, blur, composite;
    private int fullscreenVao, sceneSampler;
    private int sceneDepth, sceneColor, width, height;
    private boolean opaqueDepthReady;
    private Target mask;
    private final Target[] horizontal = new Target[LEVELS], vertical = new Target[LEVELS];

    public void beginFrame() {
        opaqueDepthReady = false;
        if (sceneColor != 0 && !BloomConfig.quality()) releaseColor();
    }

    /** Preserve opaque occlusion before glass/water can write a nearer depth. */
    public void captureOpaqueDepth() throws IOException {
        if (opaqueDepthReady) return;
        var main = Minecraft.getInstance().getMainRenderTarget();
        if (main.width <= 0 || main.height <= 0) return;
        // Shader renderers may use a different framebuffer during terrain rendering.
        int source = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        // Fabulous' depth-copy stage can leave framebuffer 0 bound until the terrain
        // RenderType is set up. The opaque main target is still valid at this point.
        if (source == 0 || glGetFramebufferAttachmentParameteri(GL_DRAW_FRAMEBUFFER, GL_DEPTH_ATTACHMENT,
                GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) == GL_NONE) {
            if (main.getDepthTextureId() <= 0) return;
            source = main.frameBufferId;
        }
        // Only depth is needed at this stage. Delay colour allocations and shader
        // compilation until there is geometry to draw. Keep the active unit intact.
        int readFbo = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
        int previousTexture = glGetInteger(GL_TEXTURE_BINDING_2D);
        try {
            prepareDepth(main.width, main.height);
            copyDepth(source);
            opaqueDepthReady = true;
        } finally {
            glBindTexture(GL_TEXTURE_2D, previousTexture);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, readFbo);
        }
    }

    private void prepareDepth(int w, int h) throws IOException {
        if (width == w && height == h && sceneDepth != 0) return;
        closeTargets();
        width = w;
        height = h;
        sceneDepth = allocateTexture(GL_DEPTH_COMPONENT32F, width, height);
    }

    private void copyDepth(int framebuffer) {
        // Keep an immutable copy: composite writes to main and cannot sample its attachment.
        glBindFramebuffer(GL_READ_FRAMEBUFFER, framebuffer);
        glBindTexture(GL_TEXTURE_2D, sceneDepth);
        glCopyTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height);
    }

    public void render(SectionMeshes meshes, DynamicEmission dynamic, Matrix4f view, Matrix4f projection,
                       Frustum frustum, Vec3 camera, float fogStart, float fogEnd, int fogShape) throws IOException {
        Minecraft mc = Minecraft.getInstance();
        var main = mc.getMainRenderTarget();
        if (main.width <= 0 || main.height <= 0) return;
        DepthMapping mapping = DepthMapping.current();
        if (mapping == null) return;
        if (main.getDepthTextureId() <= 0) throw new IOException("Main framebuffer has no readable depth texture");
        boolean quality = BloomConfig.quality();
        try (var state = new GlState(quality ? LEVELS + 1 : LEVELS)) {
            state.prepare();
            prepareDepth(main.width, main.height);
            // Normally captured before translucent terrain. Fall back only if that render
            // stage was skipped; never reuse another frame's camera/occlusion snapshot.
            if (!opaqueDepthReady) copyDepth(main.frameBufferId);
            if (emission == null) initPrograms();
            if (mask == null) initTargets();
            mask.bind();
            glClearBufferfv(GL_COLOR, 0, BLACK);
            GlowStyle style = BloomConfig.glowStyle();
            float amount = style == GlowStyle.NATURAL ? 0 : (float) BloomConfig.styleStrength();
            float streak = style == GlowStyle.STREAK ? amount : 0;
            state.mergeEmission();
            emission.use();
            mapping.apply(emission);
            emission.integer("Quality", quality ? 1 : 0);
            // Positive for soft, negative for neon. Affect only the mask, never the original face.
            emission.scalar("Tint", style == GlowStyle.SOFT ? amount : style == GlowStyle.NEON ? -amount : 0);
            emission.matrix("Projection", projection);
            emission.scalar("FogStart", fogStart);
            emission.scalar("FogEnd", fogEnd);
            emission.integer("FogShape", fogShape);
            texture(1, sceneDepth);
            texture(0, mc.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getId());
            emission.integer("Textured", 1);
            // Terrain discards back faces. Inside a wall those faces have no scene depth,
            // so depth sampling alone cannot stop their otherwise invisible bloom.
            glCullFace(GL_BACK);
            glFrontFace(GL_CCW);
            glEnable(GL_CULL_FACE);
            boolean terrain = meshes.draw(emission, view, frustum, camera);
            if (!terrain && !dynamic.hasMesh()) return;
            glDisable(GL_CULL_FACE);
            if (dynamic.hasMesh()) {
                // Dynamic vertices already include the camera-relative pose transform.
                emission.integer("Textured", 0);
                emission.integer("SectionOffsets", 0);
                emission.matrix("ModelView", RenderSystem.getModelViewMatrix());
                emission.vec3("ChunkOffset", 0, 0, 0);
                dynamic.draw(emission);
            }

            glDisablei(GL_BLEND, 0);
            glBindVertexArray(fullscreenVao);
            glActiveTexture(GL_TEXTURE0);
            blur.use();
            float occlusion = quality ? (float) BloomConfig.occlusion() : 0;
            if (occlusion > 0) {
                // Unit 1 still holds opaque depth. Dynamic batches only change the atlas on unit 0.
                mapping.apply(blur);
                // In perspective, (farDepth - z) is proportional to inverse view distance.
                // Orthographic projections compare absolute window depth instead.
                blur.scalar("FarDepth", Math.abs(projection.m23()) > 0.5f ? (1.0f - projection.m22()) * 0.5f : 0);
                blur.integer("SeedDepth", 1);
            }
            blur.scalar("VerticalScale", 1 - streak);
            blur.scalar("Occlusion", 0);
            int source = mask.texture;
            for (int i = 0; i < LEVELS; i++) {
                // Keep the tight optical halo continuous across silhouettes. Only the
                // wider scattering component depends on foreground occlusion.
                if (i == 1 && occlusion > 0) blur.scalar("Occlusion", occlusion);
                filter(source, horizontal[i]);
                if (i == 0 && occlusion > 0) blur.integer("SeedDepth", 0);
                source = horizontal[i].texture;
                // At full stretch the vertical kernel is the identity. Do not draw
                // four redundant passes, and never sample last frame's vertical targets.
                if (streak < 1) {
                    filter(source, vertical[i]);
                    source = vertical[i].texture;
                }
            }

            // Visibility was resolved at the source. Optical halos can cross silhouettes.
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, main.frameBufferId);
            glViewport(0, 0, main.viewWidth, main.viewHeight);
            composite.use();
            Target[] pyramid = streak < 1 ? vertical : horizontal;
            for (int i = 0; i < LEVELS; i++) texture(i, pyramid[i].texture);
            configureGlow(style, amount, quality);
            composite.integer("Quality", quality ? 1 : 0);
            composite.integer("SceneColor", quality ? LEVELS : 0);
            if (quality) {
                bindSceneColor(state, main.frameBufferId, main.getColorTextureId());
                glColorMaski(0, true, true, true, false);
            } else {
                state.additive();
            }
            glDrawArrays(GL_TRIANGLES, 0, 3);
        }
    }

    private void bindSceneColor(GlState state, int framebuffer, int color) throws IOException {
        var caps = GL.getCapabilities();
        glActiveTexture(GL_TEXTURE0 + LEVELS);
        // One full-screen triangle, one unfiltered fetch of the fragment's own pixel.
        // ARB_texture_barrier permits this read/modify/write after prior draws complete.
        // A replaced attachment (e.g. a third-party renderer) still needs a snapshot.
        if (color > 0 && (caps.OpenGL45 || caps.GL_ARB_texture_barrier) &&
                (caps.OpenGL33 || caps.GL_ARB_sampler_objects) &&
                glGetFramebufferAttachmentParameteri(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                        GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) == GL_TEXTURE &&
                glGetFramebufferAttachmentParameteri(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                        GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME) == color) {
            releaseColor();
            glBindTexture(GL_TEXTURE_2D, color);
            // A one-level attachment may still have a mipmapped min filter. Sampling
            // it would return black. Do not modify the renderer's own texture parameters.
            if (sceneSampler == 0) {
                sceneSampler = glGenSamplers();
                glSamplerParameteri(sceneSampler, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
                glSamplerParameteri(sceneSampler, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            }
            state.sceneSampler(LEVELS, sceneSampler);
            GL45C.glTextureBarrier();
        } else {
            if (sceneColor == 0) sceneColor = allocateTexture(GL_RGBA8, width, height);
            glBindTexture(GL_TEXTURE_2D, sceneColor);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, framebuffer);
            glCopyTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height);
        }
    }

    // Redistribute the four blur scales on the CPU. Keep radius meaningful in every
    // style and hold the quality path's total energy constant across kernel changes.
    private void configureGlow(GlowStyle style, float amount, boolean quality) {
        float r = (float) BloomConfig.radius();
        float near = 1 - 0.8f * r, mid = 0.8f - 0.4f * r, wide = 0.6f, far = 0.4f + 0.4f * r;
        float total = near + mid + wide + far;
        if (amount > 0) {
            float bias = switch (style) {
                case NATURAL -> 0;
                case SOFT -> 0.85f;
                case NEON -> -0.96f;
                case STREAK -> 0.45f;
            } * amount;
            near *= 1 - bias;
            mid *= 1 - 0.55f * bias;
            wide *= 1 + 0.65f * bias;
            far *= 1 + bias;
        }
        float gain = (quality ? 0.55f : total) / (near + mid + wide + far);
        composite.vec4("Weights", near * gain, mid * gain, wide * gain, far * gain);
        composite.scalar("Strength", (float) BloomConfig.strength());
    }

    private void filter(int source, Target output) {
        output.bind();
        glBindTexture(GL_TEXTURE_2D, source);
        blur.integer("Count", output.kernel.length / 3);
        blur.vec3s("Kernel[0]", output.kernel);
        glDrawArrays(GL_TRIANGLES, 0, 3);
    }

    private void initPrograms() throws IOException {
        try {
            emission = new GlProgram("emission.vert", "emission.frag");
            blur = new GlProgram("fullscreen.vert", "blur.frag");
            composite = new GlProgram("fullscreen.vert", "composite.frag");
            fullscreenVao = glGenVertexArrays();
            emission.use();
            emission.integer("Atlas", 0);
            emission.integer("SceneDepth", 1);
            blur.use();
            blur.integer("Source", 0);
            blur.integer("SceneDepth", 1);
            composite.use();
            for (int i = 0; i < LEVELS; i++) composite.integer("Blur" + i, i);
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    private void initTargets() throws IOException {
        // UNORM vertex/atlas colour, opacity and fog are bounded by one. GL_MAX keeps
        // that bound even with overlapping faces. Pack only the full-resolution mask:
        // repeatedly quantising a sparse halo during filtering loses dim/distant lights.
        try {
            mask = new Target(width, height, GL_RGB10_A2, null);
            composite.use();
            int w = width, h = height;
            for (int i = 0; i < LEVELS; i++) {
                // Always cover a full 2x2 footprint. Replicate just the last row or
                // column when odd, without shifting every interior tap by half a pixel.
                int nextW = (w + 1) / 2, nextH = (h + 1) / 2;
                int radius = 3 + i * 2;
                horizontal[i] = new Target(nextW, nextH, GL_RGBA16F, kernel(radius, w, h, false));
                w = nextW;
                h = nextH;
                vertical[i] = new Target(w, h, GL_RGBA16F, kernel(radius, w, h, true));
                // The replicated edge of an odd-sized image is padding, not scene content.
                int footprint = 2 << i;
                composite.vec2("BlurScale[" + i + "]", (float) width / (w * footprint), (float) height / (h * footprint));
            }
        } catch (IOException | RuntimeException e) {
            closeTargets();
            throw e;
        }
    }

    // The original truncated Gaussian, normalised once per size. Vertical inputs match
    // the output grid: two adjacent samples a,b become one bilinear fetch at i+b/(a+b).
    // Horizontal inputs are downsampled, so their taps are not adjacent source texels.
    private static float[] kernel(int radius, int width, int height, boolean vertical) {
        double[] weights = new double[radius];
        double sum = 1;
        for (int i = 1; i < radius; i++) {
            weights[i] = Math.exp(-0.5 * i * i / (radius * radius));
            sum += 2 * weights[i];
        }
        int step = vertical ? 2 : 1;
        float[] taps = new float[3 * (1 + (radius - 1) / step)];
        // The centre entry maps output pixel coordinates to source UVs.
        taps[0] = (vertical ? 1f : 2f) / width;
        taps[1] = (vertical ? 1f : 2f) / height;
        taps[2] = (float) (1 / sum);
        for (int i = 1, j = 3; i < radius; i += step, j += 3) {
            double extra = vertical ? weights[i + 1] : 0;
            double pair = weights[i] + extra;
            taps[j + (vertical ? 1 : 0)] = (float) ((i + extra / pair) * taps[vertical ? 1 : 0]);
            taps[j + 2] = (float) (pair / sum);
        }
        return taps;
    }

    private static void texture(int slot, int id) {
        glActiveTexture(GL_TEXTURE0 + slot);
        glBindTexture(GL_TEXTURE_2D, id);
    }

    private static int allocateTexture(int format, int width, int height) throws IOException {
        boolean depth = format == GL_DEPTH_COMPONENT32F;
        int unpack = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
        int texture = glGenTextures();
        try {
            if (unpack != 0) glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
            glBindTexture(GL_TEXTURE_2D, texture);
            glTexImage2D(GL_TEXTURE_2D, 0, format, width, height, 0,
                    depth ? GL_DEPTH_COMPONENT : GL_RGBA, GL_FLOAT, (ByteBuffer) null);
            if (glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_WIDTH) != width)
                throw new IOException("Cannot allocate bloom texture at " + width + "x" + height);
            // Exact visibility uses texelFetch. Only the wide halo's depth guide
            // samples the depth copy with linear filtering.
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            return texture;
        } catch (IOException | RuntimeException e) {
            glDeleteTextures(texture);
            throw e;
        } finally {
            if (unpack != 0) glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpack);
        }
    }

    /** World or mode change. Linked programs belong to the resource pack, not the world. */
    public void releaseTargets() {
        DepthMapping.reset();
        closeTargets();
    }

    private void releaseColor() {
        if (sceneColor != 0) {
            glDeleteTextures(sceneColor);
            sceneColor = 0;
        }
    }

    private void closeTargets() {
        releaseColor();
        opaqueDepthReady = false;
        if (sceneDepth != 0) {
            glDeleteTextures(sceneDepth);
            sceneDepth = 0;
        }
        if (mask != null) {
            mask.close();
            mask = null;
        }
        for (int i = 0; i < LEVELS; i++) {
            if (horizontal[i] != null) {
                horizontal[i].close();
                horizontal[i] = null;
            }
            if (vertical[i] != null) {
                vertical[i].close();
                vertical[i] = null;
            }
        }
    }

    @Override
    public void close() {
        releaseTargets();
        if (sceneSampler != 0) {
            glDeleteSamplers(sceneSampler);
            sceneSampler = 0;
        }
        if (emission != null) {
            emission.close();
            emission = null;
        }
        if (blur != null) {
            blur.close();
            blur = null;
        }
        if (composite != null) {
            composite.close();
            composite = null;
        }
        if (fullscreenVao != 0) {
            glDeleteVertexArrays(fullscreenVao);
            fullscreenVao = 0;
        }
    }

    private static final class Target implements AutoCloseable {

        final int width, height, texture, framebuffer;
        final float[] kernel;

        Target(int width, int height, int format, float[] kernel) throws IOException {
            this.width = width;
            this.height = height;
            this.kernel = kernel;
            texture = allocateTexture(format, width, height);
            framebuffer = glGenFramebuffers();
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
            glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
            if (glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
                close();
                throw new IOException("Incomplete bloom framebuffer at " + width + "x" + height);
            }
        }

        void bind() {
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
            glViewport(0, 0, width, height);
        }

        @Override
        public void close() {
            glDeleteFramebuffers(framebuffer);
            glDeleteTextures(texture);
        }
    }
}
