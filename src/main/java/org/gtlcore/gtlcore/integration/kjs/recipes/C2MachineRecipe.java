package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.api.capability.recipe.*;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.recipe.RecipeCondition;
import com.gregtechceu.gtceu.api.recipe.content.Content;
import com.gregtechceu.gtceu.api.recipe.ingredient.FluidIngredient;
import com.gregtechceu.gtceu.api.recipe.ingredient.IntCircuitIngredient;
import com.gregtechceu.gtceu.api.recipe.ingredient.SizedIngredient;
import com.gregtechceu.gtceu.config.ConfigHolder;
import com.gregtechceu.gtceu.core.mixins.IngredientAccessor;
import com.gregtechceu.gtceu.core.mixins.ItemValueAccessor;
import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;

import com.google.gson.JsonObject;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.JsonOps;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Use the same GT builder for primary recipes and the research, cutter and other dependent recipes it emits. */
final class C2MachineRecipe {

    private static final String[] ROCKET_FUELS = {
            "gtceu:rocket_fuel", "gtceu:rocket_fuel_rp_1", "gtceu:dense_hydrazine_fuel_mixture",
            "gtceu:rocket_fuel_cn3h7o3", "gtceu:rocket_fuel_h8n4c2o4", "ad_astra:cryo_fuel",
            "gtceu:stellar_energy_rocket_fuel"
    };

    private final GTRecipeBuilder builder;

    private C2MachineRecipe(GTRecipeType type, String name, int duration) {
        this.builder = type.recipeBuilder(new ResourceLocation(name));
        builder.duration = duration;
    }

    static GTRecipeType machine(String id) {
        return (GTRecipeType) BuiltInRegistries.RECIPE_TYPE.getOptional(new ResourceLocation(id)).orElseThrow();
    }

    static C2MachineRecipe recipe(GTRecipeType type, String name, int duration) {
        return new C2MachineRecipe(type, name, duration);
    }

    // GT's save callbacks can emit dependent recipes and update global research tables.
    // Inspect the original ingredient values without expanding tags before world load.
    static boolean canPrepare(GTRecipeBuilder builder) {
        return builder.onSave == null && builder.conditions.isEmpty() && builder.researchRecipeEntries().isEmpty() &&
                fixedContents(builder.input) && fixedContents(builder.output) &&
                fixedContents(builder.tickInput) && fixedContents(builder.tickOutput);
    }

    private static boolean fixedContents(Map<RecipeCapability<?>, List<Content>> contents) {
        for (var entry : contents.entrySet()) {
            var capability = entry.getKey();
            for (var content : entry.getValue()) {
                if (capability == ItemRecipeCapability.CAP) {
                    if (!(content.content instanceof SizedIngredient sized)) return false;
                    var inner = sized.getInner();
                    if (inner instanceof IntCircuitIngredient) continue;
                    if (inner.getClass() != Ingredient.class || !(inner instanceof IngredientAccessor ingredient)) return false;
                    for (var value : ingredient.getValues()) {
                        if (!(value instanceof ItemValueAccessor)) return false;
                    }
                } else if (capability == FluidRecipeCapability.CAP) {
                    if (!(content.content instanceof FluidIngredient fluid)) return false;
                    for (var value : fluid.values) {
                        if (!(value instanceof FluidIngredient.FluidValue)) return false;
                    }
                } else if (capability != EURecipeCapability.CAP && capability != CWURecipeCapability.CAP) {
                    return false;
                }
            }
        }
        return true;
    }

    static Content item(String name, int count) {
        var id = new ResourceLocation(name);
        return sized(Ingredient.of(BuiltInRegistries.ITEM.getOptional(id).orElseThrow()), count);
    }

    static Content tag(String name, int count) {
        return sized(Ingredient.of(ItemTags.create(new ResourceLocation(name))), count);
    }

    static Content circuit(int configuration) {
        return sized(IntCircuitIngredient.circuitInput(configuration), 1);
    }

    static Content sized(Ingredient ingredient, int count) {
        return content(SizedIngredient.create(ingredient, count));
    }

    static Content fluid(String name, long amount) {
        return content(FluidIngredient.of(amount, BuiltInRegistries.FLUID.getOptional(new ResourceLocation(name)).orElseThrow()));
    }

    static Content rocketFuel(int index, int amount) {
        return fluid(ROCKET_FUELS[index], amount);
    }

    private static Content content(Object value) {
        return new Content(value, 10000, 10000, 0, null, null);
    }

    static Content chance(Content input, int chance, int maximum, int boost) {
        return new Content(input.content, chance, maximum, boost, null, null);
    }

    static Content catalyst(Content input) {
        return chance(input, 0, 10000, 0);
    }

    C2MachineRecipe itemsIn(Content... entries) {
        builder.input.put(ItemRecipeCapability.CAP, new ArrayList<>(List.of(entries)));
        return this;
    }

    C2MachineRecipe itemsOut(Content... entries) {
        builder.output.put(ItemRecipeCapability.CAP, new ArrayList<>(List.of(entries)));
        return this;
    }

    C2MachineRecipe fluidsIn(Content... entries) {
        builder.input.put(FluidRecipeCapability.CAP, new ArrayList<>(List.of(entries)));
        return this;
    }

    C2MachineRecipe fluidsOut(Content... entries) {
        builder.output.put(FluidRecipeCapability.CAP, new ArrayList<>(List.of(entries)));
        return this;
    }

    C2MachineRecipe eu(long value) {
        builder.tickInput.put(EURecipeCapability.CAP, new ArrayList<>(List.of(content(value))));
        return this;
    }

    C2MachineRecipe euOut(long value) {
        builder.tickOutput.put(EURecipeCapability.CAP, new ArrayList<>(List.of(content(value))));
        return this;
    }

    C2MachineRecipe cwu(int value) {
        builder.tickInput.put(CWURecipeCapability.CAP, new ArrayList<>(List.of(content(value))));
        return this;
    }

    C2MachineRecipe data(String key, int value) {
        builder.data.putInt(key, value);
        return this;
    }

    C2MachineRecipe data(String key, long value) {
        builder.data.putLong(key, value);
        return this;
    }

    C2MachineRecipe data(String key, double value) {
        builder.data.putDouble(key, value);
        return this;
    }

    C2MachineRecipe condition(JsonObject condition) {
        // Match GTRecipeJS.applyResearchProperty for both the prerequisite and its generated recipe.
        if (!ConfigHolder.INSTANCE.machines.enableResearch && "research".equals(condition.get("type").getAsString())) return this;
        builder.conditions.add(RecipeCondition.CODEC.parse(JsonOps.INSTANCE, condition).getOrThrow(false, message -> {
            throw new IllegalArgumentException(message);
        }));
        return this;
    }

    C2MachineRecipe research(String id, String stack, String data, int duration, int eu, int cwu) {
        if (!ConfigHolder.INSTANCE.machines.enableResearch) return this;
        try {
            builder.researchRecipeEntries().add(new GTRecipeBuilder.ResearchRecipeEntry(id,
                    ItemStack.of(TagParser.parseTag(stack)), ItemStack.of(TagParser.parseTag(data)), duration, eu, cwu));
        } catch (CommandSyntaxException e) {
            throw new IllegalArgumentException(id, e);
        }
        return this;
    }

    void save(Consumer<GTRecipeBuilder> sink) {
        sink.accept(builder);
    }
}
