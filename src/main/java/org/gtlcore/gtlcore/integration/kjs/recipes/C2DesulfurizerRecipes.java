package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2DesulfurizerRecipes {

    private C2DesulfurizerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:desulfurizer");
        recipe(type, "gtceu:light_fuel", 120)
                .fluidsIn(fluid("gtceu:sulfuric_light_fuel", 12000))
                .itemsOut(item("gtceu:sulfur_dust", 1))
                .fluidsOut(fluid("gtceu:light_fuel", 12000))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:heavy_fuel", 120)
                .fluidsIn(fluid("gtceu:sulfuric_heavy_fuel", 12000))
                .itemsOut(item("gtceu:sulfur_dust", 1))
                .fluidsOut(fluid("gtceu:heavy_fuel", 12000))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:naphtha", 120)
                .fluidsIn(fluid("gtceu:sulfuric_naphtha", 12000))
                .itemsOut(item("gtceu:sulfur_dust", 1))
                .fluidsOut(fluid("gtceu:naphtha", 12000))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:gas", 120)
                .fluidsIn(fluid("gtceu:sulfuric_gas", 12000))
                .itemsOut(item("gtceu:sulfur_dust", 1))
                .fluidsOut(fluid("gtceu:refinery_gas", 12000))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
    }
}
