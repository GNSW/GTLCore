package org.gtlcore.gtlcore.client.bloom;

import org.gtlcore.gtlcore.GTLCore;

import com.lowdragmc.lowdraglib.client.model.custommodel.LDLMetadataSection;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Atlas demand for surfaces that can switch between emissive and ordinary use of the same sprite. */
record ConditionalSprites(Set<ResourceLocation> blocks, Set<ResourceLocation> sprites) {

    // GTCEu 1.4.4 renders these -101 quads directly, without a model JSON or an _emissive suffix.
    private static final List<String> PROCEDURAL = List.of(
            "overlay/machine/overlay_item_output", "overlay/machine/overlay_fluid_output",
            "overlay/machine/overlay_pipe_in", "overlay/machine/overlay_fluid_hatch",
            "multiblock/large_turbine/base_ring", "multiblock/large_turbine/base_bg",
            "casings/firebox/machine_casing_firebox_bloom");

    static ConditionalSprites read(ResourceManager resources, Set<ResourceLocation> observed) {
        Set<ResourceLocation> blocks = BloomRules.conditionalBlocks(resources);
        Set<ResourceLocation> models = new HashSet<>();
        for (ResourceLocation block : blocks) {
            var id = new ResourceLocation(block.getNamespace(), "blockstates/" + block.getPath() + ".json");
            // Vanilla combines all entries in a multipart/variant stack.
            for (var resource : resources.getResourceStack(id)) {
                try (var reader = resource.openAsReader()) {
                    collectModels(JsonParser.parseReader(reader), models);
                } catch (Exception ignored) {
                    // Minecraft diagnoses malformed models. Keep unrelated aliases usable.
                }
            }
        }
        Set<ResourceLocation> result = new TreeSet<>(observed);
        for (String path : PROCEDURAL) result.add(new ResourceLocation("gtceu", "block/" + path));
        // WorkableOverlayModel also loads overlays supplied by other mods or resource packs.
        resources.listResources("textures/block", id -> id.getPath().endsWith("_emissive.png")).keySet().forEach(id -> {
            String path = id.getPath();
            result.add(new ResourceLocation(id.getNamespace(), path.substring(9, path.length() - 4)));
        });
        discoverFaces(resources, models, result);
        // LDLib may replace only part of a face with a connection sprite. It has independent UVs.
        var serializer = new LDLMetadataSection.Serializer();
        for (ResourceLocation sprite : List.copyOf(result)) {
            var source = resources.getResource(EmissiveAliases.texture(sprite));
            if (source.isEmpty()) continue;
            try {
                source.get().metadata().getSection(serializer).map(section -> section.connection).ifPresent(result::add);
            } catch (Exception failure) {
                GTLCore.LOGGER.debug("Cannot read connection texture of {}: {}", sprite, failure.toString());
            }
        }
        result.removeIf(EmissiveAliases::reserved);
        return new ConditionalSprites(blocks, result);
    }

    private static void collectModels(JsonElement value, Set<ResourceLocation> models) {
        if (value.isJsonArray()) {
            for (JsonElement child : value.getAsJsonArray()) collectModels(child, models);
        } else if (value.isJsonObject()) {
            for (var entry : value.getAsJsonObject().entrySet()) {
                if (entry.getKey().equals("model") && entry.getValue().isJsonPrimitive()) {
                    ResourceLocation id = ResourceLocation.tryParse(entry.getValue().getAsString());
                    if (id != null) models.add(id);
                } else collectModels(entry.getValue(), models);
            }
        }
    }

    private static void discoverFaces(ResourceManager resources, Set<ResourceLocation> fullModels, Set<ResourceLocation> result) {
        Map<ResourceLocation, Definition> definitions = new HashMap<>();
        // Most models are tiny. Avoid allocating a decoder and a buffered reader
        // for every JSON file. Stream larger definitions without a size limit.
        byte[] scratch = new byte[8192];
        resources.listResources("models", id -> id.getPath().endsWith(".json")).forEach((id, resource) -> {
            try (var input = resource.open()) {
                int size = input.readNBytes(scratch, 0, scratch.length);
                JsonElement json = size < scratch.length ?
                        JsonParser.parseString(new String(scratch, 0, size, StandardCharsets.UTF_8)) :
                        JsonParser.parseReader(new InputStreamReader(new SequenceInputStream(
                                new ByteArrayInputStream(scratch), input), StandardCharsets.UTF_8));
                String path = id.getPath();
                var model = new ResourceLocation(id.getNamespace(), path.substring(7, path.length() - 5));
                definitions.put(model, Definition.parse(json.getAsJsonObject()));
            } catch (Exception ignored) {
                // Custom loaders can use other schemas. Their actual tinted quads report demand.
            }
        });
        // Reuse scratch space across all models. Descendants override texture slots; only the
        // first nonempty elements array defines faces. Resolve inherited #keys after the walk.
        Set<ResourceLocation> parents = new HashSet<>();
        Map<String, String> textures = new HashMap<>();
        for (var model : definitions.keySet()) {
            boolean full = fullModels.contains(model);
            parents.clear();
            textures.clear();
            Definition geometry = null;
            ResourceLocation cursor = model;
            while (cursor != null && parents.add(cursor)) {
                Definition definition = definitions.get(cursor);
                if (definition == null) break;
                if (geometry == null && definition.hasElements) {
                    geometry = definition;
                    if (!full && definition.emissive.isEmpty()) break;
                }
                definition.textures.forEach(textures::putIfAbsent);
                cursor = definition.parent;
            }
            if (full) {
                for (String value : textures.values()) addResolved(result, value, textures);
            }
            if (geometry != null) {
                for (String face : full ? geometry.faces : geometry.emissive) addResolved(result, face, textures);
            }
        }
    }

    private static void addResolved(Set<ResourceLocation> result, String value, Map<String, String> textures) {
        // A longer chain than the number of slots necessarily contains a cycle or a missing key.
        int remaining = textures.size();
        while (value != null && value.startsWith("#")) {
            if (remaining-- == 0) return;
            value = textures.get(value.substring(1));
        }
        if (value != null) {
            var sprite = ResourceLocation.tryParse(value);
            if (sprite != null) result.add(sprite);
        }
    }

    private record Definition(@Nullable ResourceLocation parent, Map<String, String> textures,
                              boolean hasElements, List<String> faces, List<String> emissive) {

        static Definition parse(JsonObject json) {
            ResourceLocation parent = json.has("parent") ? ResourceLocation.tryParse(json.get("parent").getAsString()) : null;
            Map<String, String> textures = new HashMap<>();
            if (json.has("textures")) json.getAsJsonObject("textures").entrySet().forEach(entry -> {
                if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isString())
                    textures.put(entry.getKey(), entry.getValue().getAsString());
            });
            List<String> faces = new ArrayList<>(), emissive = new ArrayList<>();
            boolean hasElements = json.has("elements") && !json.getAsJsonArray("elements").isEmpty();
            if (hasElements) for (JsonElement element : json.getAsJsonArray("elements")) {
                JsonObject sides = element.getAsJsonObject().getAsJsonObject("faces");
                if (sides == null) continue;
                for (JsonElement value : sides.asMap().values()) {
                    JsonObject face = value.getAsJsonObject();
                    if (!face.has("texture")) continue;
                    String texture = face.get("texture").getAsString();
                    faces.add(texture);
                    if (face.has("tintindex") && BloomMetadata.conditionalTint(face.get("tintindex").getAsInt()))
                        emissive.add(texture);
                }
            }
            return new Definition(parent, textures, hasElements, faces, emissive);
        }
    }
}
