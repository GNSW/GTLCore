package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2ElectromagneticSeparatorRecipes {

    private C2ElectromagneticSeparatorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:electromagnetic_separator");
        recipe(type, "gtceu:purified_tengam_dust", 200)
                .itemsIn(item("gtceu:clean_raw_tengam_dust", 1))
                .itemsOut(item("gtceu:purified_tengam_dust", 1),
                        chance(item("gtceu:magnetic_neodymium_dust", 1), 1000, 10000, 0),
                        chance(item("gtceu:magnetic_samarium_dust", 1), 500, 10000, 0))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:raw_tengam_dust", 200)
                .itemsIn(item("gtceu:pure_jasper_dust", 1))
                .itemsOut(item("gtceu:jasper_dust", 1),
                        chance(item("gtceu:raw_tengam_dust", 1), 1000, 10000, 0),
                        chance(item("gtceu:raw_tengam_dust", 1), 500, 10000, 0))
                .eu(24)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:graphene_oxide_dust", 120)
                .itemsIn(item("kubejs:graphene_iron_plate", 1))
                .itemsOut(item("gtceu:graphene_oxide_dust", 3), item("gtceu:iron_dust", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
    }
}
