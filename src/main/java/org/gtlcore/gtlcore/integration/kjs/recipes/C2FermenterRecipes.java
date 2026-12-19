package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2FermenterRecipes {

    private C2FermenterRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:fermenter");
        recipe(type, "gtceu:poisonous_potato", 400)
                .itemsIn(item("minecraft:potato", 1))
                .itemsOut(item("minecraft:poisonous_potato", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:rotten_flesh", 400)
                .itemsIn(item("gtceu:meat_dust", 1))
                .itemsOut(item("minecraft:rotten_flesh", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:taranium_dust", 200000)
                .itemsIn(item("gtceu:activated_carbon_dust", 1))
                .fluidsIn(fluid("gtceu:taranium_rich_liquid_helium_4", 1000))
                .itemsOut(item("gtceu:taranium_dust", 1))
                .eu(2)
                .data("euTier", 0)
                .save(sink);
    }
}
