package org.gtlcore.gtlcore.client.bloom;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexMultiConsumer;

import org.jetbrains.annotations.Nullable;

/** Client-only API, usable from KubeJS client_scripts through Java.loadClass. No KubeJS dependency. */
public final class BloomAPI {

    /** Entire model, optionally constrained by state: kubejs:lamp[active=true]. */
    public static void registerBlock(String selector) {
        var rule = BloomRules.BlockRule.parse(selector);
        Minecraft.getInstance().execute(() -> BloomRules.scriptBlock(rule, true));
    }

    public static void unregisterBlock(String selector) {
        var rule = BloomRules.BlockRule.parse(selector);
        Minecraft.getInstance().execute(() -> BloomRules.scriptBlock(rule, false));
    }

    /** Atlas sprite ID, without textures/ prefix or .png suffix. */
    public static void registerTexture(String sprite) {
        var id = new ResourceLocation(sprite);
        Minecraft.getInstance().execute(() -> BloomRules.scriptTexture(id, true));
    }

    public static void unregisterTexture(String sprite) {
        var id = new ResourceLocation(sprite);
        Minecraft.getInstance().execute(() -> BloomRules.scriptTexture(id, false));
    }

    /** Clears only API registrations, leaving resource/config rules and original metadata intact. */
    public static void clearScriptRegistrations() {
        Minecraft.getInstance().execute(BloomRules::clearScripts);
    }

    /** True only inside the local color pass. Never build extra geometry for an inactive renderer. */
    public static boolean isCollecting() {
        return BloomClient.DYNAMIC.accepting();
    }

    /**
     * Duplicate existing pose-transformed vertices into the local mask. Use a new stream for every
     * primitive sequence. Texture is the bound atlas ID, or null for plain vertex colours.
     * Off-thread and shader passes return the original consumer unchanged.
     */
    public static VertexConsumer emissive(VertexConsumer original, VertexFormat.Mode mode,
                                          @Nullable ResourceLocation texture) {
        var sink = emission(mode, texture);
        return sink == null ? original : VertexMultiConsumer.create(original, sink);
    }

    /** Vanilla particle vertices are camera-relative. Apply the view rotation to the mask only. */
    public static VertexConsumer emissiveParticle(VertexConsumer original) {
        return emissiveCameraRelative(original, TextureAtlas.LOCATION_PARTICLES);
    }

    /** For camera-relative quads with UVs in an existing atlas (e.g. a rendered fluid surface). */
    public static VertexConsumer emissiveCameraRelative(VertexConsumer original, ResourceLocation atlas) {
        if (!isCollecting()) return original;
        return VertexMultiConsumer.create(original, BloomClient.DYNAMIC.consumer(VertexFormat.Mode.QUADS, atlas, true));
    }

    /** For a separate mask, e.g. a machine effect or fluid surface. The sink expires this frame. */
    @Nullable
    public static VertexConsumer emission(VertexFormat.Mode mode, @Nullable ResourceLocation texture) {
        return isCollecting() ? BloomClient.DYNAMIC.consumer(mode, texture) : null;
    }

    /** Call before translucent terrain when the first submission will occur later, e.g. particles. */
    public static void requestOpaqueDepth() {
        BloomClient.DYNAMIC.requestDepth();
    }

    private BloomAPI() {}
}
