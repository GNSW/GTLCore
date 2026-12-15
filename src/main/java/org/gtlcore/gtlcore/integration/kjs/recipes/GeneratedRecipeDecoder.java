package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.api.capability.recipe.*;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.GTRecipeSerializer;
import com.gregtechceu.gtceu.api.recipe.content.Content;
import com.gregtechceu.gtceu.api.registry.GTRegistries;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

import com.google.common.collect.ImmutableList;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import it.unimi.dsi.fastutil.objects.Object2ObjectArrayMap;

import java.util.List;
import java.util.Map;

/** Decode GT's fixed builder envelope, leaving the actual ingredients to their registered codecs. */
final class GeneratedRecipeDecoder {

    private GeneratedRecipeDecoder() {}

    static GTRecipe decode(GTRecipeSerializer serializer, ResourceLocation id, JsonObject json) {
        var recipe = tryDecode(id, json);
        return recipe != null ? recipe : serializer.fromJson(id, json);
    }

    private static GTRecipe tryDecode(ResourceLocation id, JsonObject json) {
        // Only accept a complete builder record. In particular, a KubeJS action, a condition
        // or a custom chance rule needs the original serializer, including its error reporting.
        boolean data = json.has("data");
        boolean fuel = json.has("isFuel");
        if (json.size() != 10 + (data ? 1 : 0) + (fuel ? 1 : 0) ||
                !empty(json.get("inputChanceLogics")) || !empty(json.get("outputChanceLogics")) ||
                !empty(json.get("tickInputChanceLogics")) || !empty(json.get("tickOutputChanceLogics")) ||
                !(json.get("type") instanceof JsonPrimitive name) || !name.isString() ||
                fuel && (!(json.get("isFuel") instanceof JsonPrimitive flag) || !flag.isBoolean()))
            return null;
        int duration = integer(json.get("duration"));
        if (duration < 0) return null;
        var type = GTRegistries.RECIPE_TYPES.get(new ResourceLocation(name.getAsString()));
        if (type == null) return null;
        var inputs = contents(json.get("inputs"));
        var outputs = contents(json.get("outputs"));
        var tickInputs = contents(json.get("tickInputs"));
        var tickOutputs = contents(json.get("tickOutputs"));
        if (inputs == null || outputs == null || tickInputs == null || tickOutputs == null) return null;
        var tag = data ? CompoundTag.CODEC.parse(JsonOps.INSTANCE, json.get("data")).result().orElse(null) : new CompoundTag();
        if (tag == null) return null;
        return new GTRecipe(type, id, inputs, outputs, tickInputs, tickOutputs,
                Map.of(), Map.of(), Map.of(), Map.of(), List.of(), List.of(), tag, duration,
                fuel && json.get("isFuel").getAsBoolean());
    }

    private static boolean empty(JsonElement value) {
        return value instanceof JsonObject object && object.size() == 0;
    }

    private static int integer(JsonElement value) {
        // GTRecipeBuilder writes actual ints. Leave other numeric formats to ExtraCodecs.
        return value instanceof JsonPrimitive p && p.isNumber() && p.getAsNumber() instanceof Integer n ? n : -1;
    }

    private static Map<RecipeCapability<?>, List<Content>> contents(JsonElement value) {
        if (!(value instanceof JsonObject object)) return null;
        // Match DispatchedMapCodec's mutable, insertion-ordered map and Codec.listOf's immutable lists.
        var result = new Object2ObjectArrayMap<RecipeCapability<?>, List<Content>>(object.size());
        for (var field : object.entrySet()) {
            var cap = GTRegistries.RECIPE_CAPABILITIES.get(field.getKey());
            if (cap == null || (cap != ItemRecipeCapability.CAP && cap != FluidRecipeCapability.CAP &&
                    cap != EURecipeCapability.CAP && cap != CWURecipeCapability.CAP))
                return null;
            if (!(field.getValue() instanceof JsonArray array)) return null;
            var codec = cap.serializer.codec();
            var list = ImmutableList.<Content>builderWithExpectedSize(array.size());
            for (var element : array) {
                if (!(element instanceof JsonObject slot) || slot.size() != 4 || !slot.has("content")) return null;
                int chance = integer(slot.get("chance"));
                int maxChance = integer(slot.get("maxChance"));
                int boost = integer(slot.get("tierChanceBoost"));
                if (chance < 0 || maxChance < 0 || boost < 0) return null;
                var ingredient = codec.parse(JsonOps.INSTANCE, slot.get("content")).result().orElse(null);
                if (ingredient == null) return null;
                list.add(new Content(ingredient, chance, maxChance, boost, null, null));
            }
            if (result.put(cap, list.build()) != null) return null;
        }
        return result;
    }
}
