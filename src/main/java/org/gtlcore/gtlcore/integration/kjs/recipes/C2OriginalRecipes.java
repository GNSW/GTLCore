package org.gtlcore.gtlcore.integration.kjs.recipes;

import org.gtlcore.gtlcore.GTLCore;

import com.gregtechceu.gtceu.api.recipe.GTRecipeSerializer;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Recipe;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.latvian.mods.kubejs.bindings.event.ServerEvents;
import dev.latvian.mods.kubejs.event.EventHandlerContainer;
import dev.latvian.mods.kubejs.platform.RecipePlatformHelper;
import dev.latvian.mods.kubejs.script.ScriptType;
import dev.latvian.mods.kubejs.server.DataExport;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.stream.IntStream;

/** Decode unchanged GT recipes while the event thread prepares the editable recipes. */
public final class C2OriginalRecipes {

    private record Input(ResourceLocation id, JsonObject data, GTRecipeSerializer serializer) {}

    private final Input[] inputs;
    private final Map<ResourceLocation, JsonElement> editable = new LinkedHashMap<>();
    private final ForkJoinTask<Recipe<?>[]> task;

    public static boolean nativeEditsOnly() {
        if (DataExport.export != null) return false;
        var listeners = new ArrayList<EventHandlerContainer>();
        ServerEvents.RECIPES.forEachListener(ScriptType.SERVER, listeners::add);
        return listeners.size() == 1 && listeners.get(0).handler == C2Recipes.EDITS;
    }

    public C2OriginalRecipes(Map<ResourceLocation, JsonElement> originals, ForkJoinPool pool) {
        // Freeze serializer lookup on the event thread. Worker tasks only inspect their
        // own JSON values. Retain the exact encounter order, even for unordered maps.
        var serializers = new HashMap<String, GTRecipeSerializer>();
        for (var entry : BuiltInRegistries.RECIPE_SERIALIZER.entrySet()) {
            var id = entry.getKey().location();
            if (id.getNamespace().equals("gtceu") && entry.getValue() instanceof GTRecipeSerializer gt) {
                serializers.put(id.toString(), gt);
            }
        }
        var ordered = new ArrayList<>(originals.entrySet());
        inputs = new Input[ordered.size()];
        pool.submit(() -> IntStream.range(0, ordered.size()).parallel().forEach(i -> {
            var entry = ordered.get(i);
            var id = entry.getKey();
            if (id == null || id.getPath().startsWith("_") || "laserio".equals(id.getNamespace()) ||
                    C2Catalog.REMOVED.contains(id) || !(entry.getValue() instanceof JsonObject data))
                return;
            var type = data.get("type");
            if (type == null || !type.isJsonPrimitive()) return;
            var serializer = serializers.get(type.getAsString());
            if (serializer != null && !data.has("conditions")) inputs[i] = new Input(id, data, serializer);
        })).join();
        task = pool.submit(this::decode);
        // GT decoding can already run while we assemble the smaller editable map.
        for (int i = 0; i < inputs.length; i++) {
            if (inputs[i] != null) continue;
            var entry = ordered.get(i);
            editable.put(entry.getKey(), entry.getValue());
        }
    }

    public Set<Map.Entry<ResourceLocation, JsonElement>> editableEntries() {
        return editable.entrySet();
    }

    private Recipe<?>[] decode() {
        var decoded = new Recipe<?>[inputs.length];
        var platform = RecipePlatformHelper.get();
        IntStream.range(0, decoded.length).parallel().forEach(i -> {
            var input = inputs[i];
            if (input == null) return;
            try {
                decoded[i] = platform.fromJson(input.serializer(), input.id(), input.data());
            } catch (RuntimeException e) {
                GTLCore.LOGGER.error("Failed to parse GT recipe {}", input.id(), e);
            }
        });
        return decoded;
    }

    public void publish(Map<ResourceLocation, Recipe<?>> recipes) {
        var decoded = task.join();
        for (int i = 0; i < decoded.length; i++) {
            if (decoded[i] != null) recipes.put(inputs[i].id(), decoded[i]);
        }
        GTLCore.LOGGER.info("Prepared {} unchanged GT recipes alongside {} editable recipes", inputs.length - editable.size(), editable.size());
    }
}
