package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2OreWasherRecipes {

    private C2OreWasherRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:ore_washer");
        recipe(type, "gtceu:clean_inert_residues_dust", 400)
                .itemsIn(item("gtceu:inert_residues_dust", 1))
                .fluidsIn(fluid("gtceu:aqua_regia", 1000))
                .itemsOut(item("gtceu:clean_inert_residues_dust", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:clean_raw_tengam_dust", 800)
                .itemsIn(item("gtceu:raw_tengam_dust", 1))
                .fluidsIn(fluid("gtceu:distilled_water", 1000))
                .itemsOut(item("gtceu:clean_raw_tengam_dust", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
    }
}
