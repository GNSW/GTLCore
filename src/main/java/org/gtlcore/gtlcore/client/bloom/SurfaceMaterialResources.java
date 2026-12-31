package org.gtlcore.gtlcore.client.bloom;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.config.PbrStyle;

import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

import com.google.gson.*;
import org.jetbrains.annotations.Nullable;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** One instance per atlas load: bounded, reload-scoped cache; no per-frame image processing. */
final class SurfaceMaterialResources {

    private static final ResourceLocation PROFILES = new ResourceLocation("gtlbloom", "surface_profiles.json");

    private record Profile(String hash, String category, int width, int height, int frameWidth, int frameHeight,
                           String structure, ResourceLocation mask, String maskHash) {}

    private record Key(ResourceLocation sprite, boolean normal, double strength, PbrStyle style) {}

    private record Panel(int width, int height, int frameWidth, int frameHeight, double strength, PbrStyle style) {}

    private Map<ResourceLocation, Profile> profiles;
    private final Map<Key, Optional<Resource>> cache = new HashMap<>();
    private final Map<Panel, byte[]> panelNormals = new HashMap<>();

    // Oculus requests both channels consecutively. Only keep the last validated source
    // and its generated specular pixels available to the emission merge in this session.
    private Profile lastProfile;
    private Resource lastSource, lastSpecular;
    private BufferedImage albedo, specular;

    @Nullable
    BufferedImage decoded(Resource resource) {
        if (resource == lastSource) return albedo;
        return resource == lastSpecular ? specular : null;
    }

    // Bound by the small profile table. Metadata eligibility and both material channels
    // share one source lookup; never keep a second copy of the block atlas in this cache.
    private final Map<ResourceLocation, Optional<Resource>> sources = new HashMap<>();

    boolean supports(ResourceManager manager, ResourceLocation sprite, boolean normal) {
        if (!BloomConfig.surfaces() || normal && !BloomConfig.normals()) return false;
        if (profiles == null) profiles = readProfiles(manager);
        Profile profile = profiles.get(sprite);
        return profile != null && (!normal || profile.mask() != null ||
                profile.structure().equals("panel") && BloomConfig.style() != PbrStyle.CLASSIC && BloomConfig.normalStrength() > 0);
    }

    Optional<Resource> source(ResourceManager manager, ResourceLocation sprite) {
        if (profiles == null || !profiles.containsKey(sprite)) return manager.getResource(EmissiveAliases.texture(sprite));
        return sources.computeIfAbsent(sprite, id -> manager.getResource(EmissiveAliases.texture(id)));
    }

    Optional<Resource> resource(ResourceManager manager, ResourceLocation sprite, Resource source, boolean normal) {
        double strength = normal ? BloomConfig.normalStrength() : BloomConfig.surfaceStrength();
        Key key = new Key(sprite, normal, strength, BloomConfig.style());
        return cache.computeIfAbsent(key, k -> generate(manager, k, profiles.get(sprite), source));
    }

    private static Map<ResourceLocation, Profile> readProfiles(ResourceManager manager) {
        Optional<Resource> resource = manager.getResource(PROFILES);
        if (resource.isEmpty()) return Map.of();
        try {
            byte[] bytes = read(resource.get(), 1024 * 1024);
            JsonObject root = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
            if (root.get("schema_version").getAsInt() != 1) throw new IllegalArgumentException("Unknown surface schema");
            JsonArray rows = root.getAsJsonArray("profiles");
            if (rows.size() > 1024) throw new IllegalArgumentException("Too many surface profiles");
            Map<ResourceLocation, Profile> parsed = new HashMap<>();
            for (JsonElement element : rows) {
                JsonObject row = element.getAsJsonObject();
                ResourceLocation sprite = new ResourceLocation(row.get("sprite").getAsString());
                String category = row.get("category").getAsString(), structure = row.get("structure").getAsString();
                if (!Set.of("metal", "paint", "glass").contains(category) || !Set.of("none", "height_mask", "panel").contains(structure)) throw new IllegalArgumentException("Unknown surface policy");
                int w = row.get("width").getAsInt(), h = row.get("height").getAsInt(), fw = row.get("frame_width").getAsInt(), fh = row.get("frame_height").getAsInt();
                if (w < 1 || h < 1 || (long) w * h > 1048576 || fw < 1 || fh < 1 || w % fw != 0 || h % fh != 0) throw new IllegalArgumentException("Invalid surface dimensions");
                if (structure.equals("panel") && (fw < 7 || fh < 7 || sprite.getPath().endsWith("_ctm") || category.equals("glass")))
                    throw new IllegalArgumentException("Invalid bevel profile");
                ResourceLocation mask = null;
                String mh = null;
                if (structure.equals("height_mask")) {
                    if (w != fw || h != fh || sprite.getPath().endsWith("_ctm") || category.equals("glass")) throw new IllegalArgumentException("Unsafe height-mask layout");
                    mask = new ResourceLocation(row.get("mask").getAsString());
                    mh = hashValue(row, "mask_sha256");
                }
                Profile profile = new Profile(hashValue(row, "source_sha256"), category, w, h, fw, fh, structure, mask, mh);
                if (parsed.put(sprite, profile) != null) throw new IllegalArgumentException("Duplicate surface profile");
            }
            return Map.copyOf(parsed);
        } catch (Exception failure) {
            GTLCore.LOGGER.warn("Surface profiles ignored: {}", failure.toString());
            return Map.of();
        }
    }

    private Optional<Resource> generate(ResourceManager manager, Key key, Profile p, Resource source) {
        try {
            if (lastSource != source || lastProfile != p) {
                lastProfile = p;
                lastSource = source;
                albedo = specular = null;
                lastSpecular = null;
                albedo = load(source, p);
            }
            if (albedo == null) return Optional.empty();

            boolean panel = p.structure().equals("panel");
            Panel layout = null;
            if (key.normal() && panel && opaque(albedo)) {
                // Opaque panel normals depend only on frame geometry and bevel parameters.
                // Each sprite still carries its own pack and animation metadata.
                layout = new Panel(p.width(), p.height(), p.frameWidth(), p.frameHeight(), key.strength(), key.style());
                byte[] png = panelNormals.get(layout);
                if (png != null) return Optional.of(resource(source, png));
            }
            BufferedImage mask = null;
            if (key.normal() && p.mask() != null) {
                Optional<Resource> mr = manager.getResource(p.mask());
                if (mr.isEmpty()) return Optional.empty();
                byte[] bytes = read(mr.get(), 4 * 1024 * 1024);
                if (!sha256(bytes).equals(p.maskHash())) return Optional.empty();
                mask = LabPbrPixels.decodePng(bytes);
                if (mask.getWidth() != p.width() || mask.getHeight() != p.height()) return Optional.empty();
            }

            // A connected sprite rearranges subtiles, so derivatives across boundaries are invalid.
            double variation = key.normal() || key.sprite().getPath().endsWith("_ctm") ? 0.0 : key.strength();
            var result = SurfaceMaterialPixels.generate(albedo, p.category(), p.frameWidth(), p.frameHeight(),
                    mask, variation, key.normal() ? key.strength() : 0, key.style(), panel, !key.normal(), key.normal());
            BufferedImage image = key.normal() ? result.normal() : result.specular();
            if (image == null) return Optional.empty();
            byte[] png = LabPbrPixels.encodePng(image);
            Resource generated = resource(source, png);
            if (layout != null) panelNormals.put(layout, png);
            if (!key.normal()) {
                lastSpecular = generated;
                specular = image;
            }
            return Optional.of(generated);
        } catch (Exception failure) {
            GTLCore.LOGGER.warn("Surface material ignored for {}: {}", key.sprite(), failure.toString());
            return Optional.empty();
        }
    }

    @Nullable
    private static BufferedImage load(Resource source, Profile p) throws Exception {
        byte[] bytes = read(source, 4 * 1024 * 1024);
        if (!sha256(bytes).equals(p.hash())) return null;
        BufferedImage image = LabPbrPixels.decodePng(bytes);
        if (image.getWidth() != p.width() || image.getHeight() != p.height()) return null;
        var animation = source.metadata().getSection(AnimationMetadataSection.SERIALIZER).orElse(AnimationMetadataSection.EMPTY);
        var frame = animation.calculateFrameSize(p.width(), p.height());
        return frame.width() == p.frameWidth() && frame.height() == p.frameHeight() ? image : null;
    }

    private static boolean opaque(BufferedImage image) {
        if (!image.getColorModel().hasAlpha()) return true;
        int width = image.getWidth();
        int[] row = new int[width];
        for (int y = 0; y < image.getHeight(); y++) {
            image.getRGB(0, y, width, 1, row, 0, width);
            for (int pixel : row)
                if (pixel >>> 24 != 255) return false;
        }
        return true;
    }

    private static Resource resource(Resource source, byte[] bytes) {
        return new Resource(source.source(), () -> new ByteArrayInputStream(bytes), source::metadata);
    }

    private static byte[] read(Resource resource, int max) throws Exception {
        try (var input = resource.open()) {
            byte[] bytes = input.readNBytes(max + 1);
            if (bytes.length > max) throw new IllegalArgumentException("Surface resource too large");
            return bytes;
        }
    }

    private static String hashValue(JsonObject row, String key) {
        String value = row.get(key).getAsString();
        if (!value.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid source hash");
        return value;
    }

    static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
