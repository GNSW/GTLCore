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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.stream.IntStream;

/** Decode unchanged GT recipes while the event thread prepares the editable recipes. */
public final class C2OriginalRecipes {

    private record Input(ResourceLocation id, JsonObject data, GTRecipeSerializer serializer) {}

    private final List<Input> inputs = new ArrayList<>();
    private final Map<ResourceLocation, JsonElement> editable = new LinkedHashMap<>();
    private final ForkJoinTask<Recipe<?>[]> task;

    public static boolean nativeEditsOnly() {
        if (DataExport.export != null) return false;
        var listeners = new ArrayList<EventHandlerContainer>();
        ServerEvents.RECIPES.forEachListener(ScriptType.SERVER, listeners::add);
        return listeners.size() == 1 && listeners.get(0).handler == C2Recipes.EDITS;
    }

    public C2OriginalRecipes(Map<ResourceLocation, JsonElement> originals, ForkJoinPool pool) {
        var serializers = new HashMap<String, GTRecipeSerializer>();
        for (var entry : originals.entrySet()) {
            var id = entry.getKey();
            var value = entry.getValue();
            if (id != null && !id.getPath().startsWith("_") && !"laserio".equals(id.getNamespace()) &&
                    !C2Catalog.REMOVED.contains(id) && value instanceof JsonObject data &&
                    !data.has("conditions") && data.has("type") && data.get("type").isJsonPrimitive()) {
                String type = data.get("type").getAsString();
                if (type.startsWith("gtceu:")) {
                    var serializer = serializers.computeIfAbsent(type, name -> {
                        var key = ResourceLocation.tryParse(name);
                        return key != null && BuiltInRegistries.RECIPE_SERIALIZER.get(key) instanceof GTRecipeSerializer gt ? gt : null;
                    });
                    if (serializer != null) {
                        inputs.add(new Input(id, data, serializer));
                        continue;
                    }
                }
            }
            editable.put(id, value);
        }
        task = pool.submit(this::decode);
    }

    public Set<Map.Entry<ResourceLocation, JsonElement>> editableEntries() {
        return editable.entrySet();
    }

    private Recipe<?>[] decode() {
        var decoded = new Recipe<?>[inputs.size()];
        var platform = RecipePlatformHelper.get();
        IntStream.range(0, decoded.length).parallel().forEach(i -> {
            var input = inputs.get(i);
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
            if (decoded[i] != null) recipes.put(inputs.get(i).id(), decoded[i]);
        }
        GTLCore.LOGGER.info("Prepared {} unchanged GT recipes alongside {} editable recipes", inputs.size(), editable.size());
    }
}
