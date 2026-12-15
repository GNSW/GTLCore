package org.gtlcore.gtlcore.integration.kjs.recipes;

import org.gtlcore.gtlcore.GTLCore;

import com.gregtechceu.gtceu.api.recipe.GTRecipeSerializer;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraftforge.common.crafting.conditions.ICondition;

import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;

/** Decode fixed GT inputs in parallel with Forge's ordinary, context-sensitive recipe loading. */
public final class C2OriginalRecipes {

    private record Input(ResourceLocation id, JsonObject data, GTRecipeSerializer serializer, Early early) {

        Recipe<?> decode() {
            if (early != null && early.serializer == serializer && early.matches(data)) return early.ready;
            try {
                return GeneratedRecipeDecoder.decode(serializer, id, data);
            } catch (IllegalArgumentException | JsonParseException e) {
                GTLCore.LOGGER.error("Failed to parse GT recipe {}", id, e);
                return null;
            }
        }
    }

    private static final class Early {

        final ResourceLocation id;
        final JsonObject source;
        final GTRecipeSerializer serializer;
        Object[] tokens;
        Recipe<?> ready;

        Early(ResourceLocation id, JsonObject data, GTRecipeSerializer serializer) {
            this.id = id;
            this.source = data;
            this.serializer = serializer;
        }

        void decode(ArrayList<Object> scratch) {
            try {
                scratch.clear();
                capture(source, scratch);
                tokens = scratch.toArray();
                ready = GeneratedRecipeDecoder.decode(serializer, id, source);
            } catch (RuntimeException ignored) {
                // A later pack edit or world context can change the outcome. The ordinary
                // apply path remains responsible for errors in recipes that actually survive.
            }
        }

        // Retain the identities of immutable leaves and the ordered container boundaries,
        // not a second tree of maps and arrays. An in-place edit, even under an existing
        // key, must force ordinary decoding. Replacing a leaf with an equal one is safe too.
        private static void capture(JsonElement value, ArrayList<Object> tokens) {
            if (value instanceof JsonObject object) {
                tokens.add(object);
                for (var field : object.entrySet()) {
                    tokens.add(field.getKey());
                    capture(field.getValue(), tokens);
                }
                tokens.add(null);
            } else if (value.isJsonArray()) {
                tokens.add(value);
                for (var item : value.getAsJsonArray()) capture(item, tokens);
                tokens.add(null);
            } else {
                tokens.add(value);
            }
        }

        boolean matches(JsonObject data) {
            return ready != null && source == data && match(data, 0) == tokens.length;
        }

        private int match(JsonElement value, int index) {
            if (tokens[index++] != value) return -1;
            if (value instanceof JsonObject object) {
                for (var field : object.entrySet()) {
                    if (tokens[index++] != field.getKey()) return -1;
                    index = match(field.getValue(), index);
                    if (index < 0) return -1;
                }
            } else if (value.isJsonArray()) {
                for (var item : value.getAsJsonArray()) {
                    index = match(item, index);
                    if (index < 0) return -1;
                }
            } else return index;
            return tokens[index] == null ? index + 1 : -1;
        }
    }

    public interface ScanOwner {

        void gtlcore$attachScan(ResourceManager resources, ForkJoinTask<Scan> task);
    }

    /** Scoped to one RecipeManager prepare/apply pair. Only winning files reach this map. */
    public static final class Scan extends HashMap<ResourceLocation, JsonElement> {

        private final Map<String, GTRecipeSerializer> serializers = serializers();
        private final Map<ResourceLocation, Early> pending = new HashMap<>();
        private final ArrayList<ForkJoinTask<?>> tasks = new ArrayList<>();
        private ArrayList<Early> batch = new ArrayList<>();

        @Override
        public JsonElement put(ResourceLocation id, JsonElement json) {
            var previous = super.put(id, json);
            if (batch != null && json instanceof JsonObject data && !data.has("conditions") &&
                    !data.has("recipeConditions") && !data.has("kubejs:actions") && !id.getPath().startsWith("_")) {
                var type = data.get("type");
                var serializer = type != null && type.isJsonPrimitive() ? serializers.get(type.getAsString()) : null;
                if (serializer != null) {
                    var input = new Early(id, data, serializer);
                    pending.put(id, input);
                    batch.add(input);
                    if (batch.size() == 256) submit();
                }
            }
            return previous;
        }

        private void submit() {
            var inputs = batch;
            tasks.add(ForkJoinPool.commonPool().submit(() -> {
                var scratch = new ArrayList<Object>();
                for (var input : inputs) input.decode(scratch);
            }));
            batch = new ArrayList<>();
        }

        public void finish() {
            if (!batch.isEmpty()) submit();
            batch = null;
            // Readers share the scan's private JSON until the resource loader returns it.
            // No worker may still be reading when downstream reload hooks can edit the map.
            for (var task : tasks) task.join();
            tasks.clear();
        }
    }

    private final Map<ResourceLocation, JsonElement> ordinary = new LinkedHashMap<>();
    private final Map<ResourceLocation, Recipe<?>> prepared = new LinkedHashMap<>();
    private final Map<ResourceLocation, JsonElement> additions = new LinkedHashMap<>();
    private final ForkJoinTask<Recipe<?>[]> originalsTask;
    private final ForkJoinTask<Recipe<?>[]> additionsTask;

    private static Map<String, GTRecipeSerializer> serializers() {
        // Snapshot the registry before releasing work to the shared workers.
        var serializers = new HashMap<String, GTRecipeSerializer>();
        for (var entry : BuiltInRegistries.RECIPE_SERIALIZER.entrySet()) {
            var id = entry.getKey().location();
            if (id.getNamespace().equals("gtceu") && entry.getValue().getClass() == GTRecipeSerializer.class) {
                serializers.put(id.toString(), (GTRecipeSerializer) entry.getValue());
            }
        }
        return serializers;
    }

    public C2OriginalRecipes(Map<ResourceLocation, JsonElement> originals, ICondition.IContext context) {
        var serializers = serializers();
        C2Recipes.removeOriginals(originals);
        originalsTask = split(originals, serializers);

        // Resolve this world's tags and research while the original GT recipes decode.
        C2Recipes.addTo(additions, context, prepared);
        prepared.keySet().removeAll(additions.keySet());
        ordinary.keySet().removeAll(prepared.keySet());
        ordinary.keySet().removeAll(additions.keySet());
        additionsTask = split(additions, serializers);
    }

    private ForkJoinTask<Recipe<?>[]> split(Map<ResourceLocation, JsonElement> source,
                                            Map<String, GTRecipeSerializer> serializers) {
        var inputs = new ArrayList<Input>();
        source.forEach((id, json) -> {
            if (!id.getPath().startsWith("_") && json instanceof JsonObject data && !data.has("conditions")) {
                var type = data.get("type");
                if (type != null && type.isJsonPrimitive()) {
                    var serializer = serializers.get(type.getAsString());
                    if (serializer != null) {
                        inputs.add(new Input(id, data, serializer, source instanceof Scan scan ? scan.pending.remove(id) : null));
                        return;
                    }
                }
            }
            ordinary.put(id, json);
        });
        return ForkJoinPool.commonPool().submit(() -> inputs.parallelStream().map(Input::decode).toArray(Recipe<?>[]::new));
    }

    public Set<Map.Entry<ResourceLocation, JsonElement>> ordinaryEntries() {
        return ordinary.entrySet();
    }

    public boolean replacesOriginal(Recipe<?> recipe) {
        return C2Recipes.excluded(BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer())) &&
                !additions.containsKey(recipe.getId());
    }

    public void publish(Map<RecipeType<?>, ImmutableMap.Builder<ResourceLocation, Recipe<?>>> byType,
                        ImmutableMap.Builder<ResourceLocation, Recipe<?>> byId) {
        var originals = originalsTask.join();
        var extra = additionsTask.join();
        for (var recipe : originals) {
            if (recipe != null && !additions.containsKey(recipe.getId()) && !prepared.containsKey(recipe.getId())) {
                add(byType, byId, recipe);
            }
        }
        for (var recipe : prepared.values()) add(byType, byId, recipe);
        for (var recipe : extra) {
            if (recipe != null) add(byType, byId, recipe);
        }
        GTLCore.LOGGER.debug("Decoded {} GT recipes, reused {} prepared recipes alongside {} Forge recipes",
                originals.length + extra.length, prepared.size(), ordinary.size());
    }

    private static void add(Map<RecipeType<?>, ImmutableMap.Builder<ResourceLocation, Recipe<?>>> byType,
                            ImmutableMap.Builder<ResourceLocation, Recipe<?>> byId, Recipe<?> recipe) {
        byType.computeIfAbsent(recipe.getType(), type -> ImmutableMap.builder()).put(recipe.getId(), recipe);
        byId.put(recipe.getId(), recipe);
    }
}
