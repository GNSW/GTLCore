package org.gtlcore.gtlcore.client.bloom;

import org.gtlcore.gtlcore.GTLCore;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.metadata.MetadataSectionSerializer;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/** Shared emission semantics. Only a state or face predicate ever needs a second material identity. */
public final class BloomMetadata {

    private static volatile Set<ResourceLocation> sprites = Set.of();
    private static volatile boolean installed;
    private static final MetadataSectionSerializer<Boolean> SECTION = new MetadataSectionSerializer<>() {

        public String getMetadataSectionName() {
            return "shimmer";
        }

        public Boolean fromJson(JsonObject json) {
            return json.has("bloom") && json.get("bloom").getAsBoolean();
        }
    };

    static boolean marked(ResourceLocation id, Resource resource) {
        try {
            return resource.metadata().getSection(SECTION).orElse(false);
        } catch (IOException | RuntimeException e) {
            GTLCore.LOGGER.warn("Ignoring invalid bloom metadata for {}: {}", id, e.toString());
            return false;
        }
    }

    public static Set<ResourceLocation> read(ResourceManager resources) {
        Set<ResourceLocation> result = new HashSet<>();
        resources.listResources("textures", id -> id.getPath().endsWith(".png")).forEach((id, resource) -> {
            if (marked(id, resource)) {
                String path = id.getPath();
                result.add(new ResourceLocation(id.getNamespace(), path.substring(9, path.length() - 4)));
            }
        });
        return Set.copyOf(result);
    }

    static void beforeStitch() {
        installed = false;
    }

    static boolean installed() {
        return installed;
    }

    public static void install(Set<ResourceLocation> value) {
        sprites = Set.copyOf(value);
        installed = true;
        GTLCore.LOGGER.info("Loaded {} Shimmer bloom texture markers", value.size());
    }

    static boolean conditionalTint(int tint) {
        return tint < -100;
    }

    static boolean conditional(BakedQuad quad, boolean fullBlock) {
        return fullBlock || conditionalTint(quad.getTintIndex());
    }

    public static boolean matches(BakedQuad quad) {
        return conditional(quad, false) || matchesTexture(quad.getSprite().contents().name());
    }

    static boolean matchesTexture(ResourceLocation sprite) {
        return sprites.contains(sprite) || BloomRules.texture(sprite);
    }

    public static int count() {
        return sprites.size();
    }

    private BloomMetadata() {}
}
