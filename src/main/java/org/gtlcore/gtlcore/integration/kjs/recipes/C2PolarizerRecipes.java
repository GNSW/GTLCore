package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2PolarizerRecipes {

    private C2PolarizerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:polarizer");
        recipe(type, "kubejs:magnetic_netherite_rod", 200)
                .itemsIn(item("kubejs:netherite_rod", 1))
                .itemsOut(item("kubejs:magnetic_netherite_rod", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "kubejs:magnetic_long_netherite_rod", 400)
                .itemsIn(item("kubejs:long_netherite_rod", 1))
                .itemsOut(item("kubejs:magnetic_long_netherite_rod", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "kubejs:triplet_neutronium_sphere", 200)
                .itemsIn(item("kubejs:neutronium_sphere", 1))
                .itemsOut(item("kubejs:triplet_neutronium_sphere", 1))
                .eu(5000000)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:attuned_tengam_dust", 400)
                .itemsIn(item("gtceu:purified_tengam_dust", 1))
                .itemsOut(item("gtceu:attuned_tengam_dust", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:small_attuned_tengam_dust", 400)
                .itemsIn(item("gtceu:small_purified_tengam_dust", 1))
                .itemsOut(item("gtceu:small_attuned_tengam_dust", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
    }
}
