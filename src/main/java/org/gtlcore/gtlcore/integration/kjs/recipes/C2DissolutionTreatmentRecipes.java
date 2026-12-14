package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2DissolutionTreatmentRecipes {

    private C2DissolutionTreatmentRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:dissolution_treatment");
        recipe(type, "gtceu:rhenium_sulfuric_solution", 30)
                .fluidsIn(fluid("gtceu:molybdenum_flue", 3000), fluid("minecraft:water", 250))
                .fluidsOut(fluid("gtceu:rhenium_sulfuric_solution", 3000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:rare_earth_hydroxides", 50)
                .itemsIn(item("gtceu:rare_earth_dust", 1), item("gtceu:sodium_hydroxide_dust", 3))
                .fluidsIn(fluid("gtceu:phosphoric_acid", 100), fluid("minecraft:water", 900))
                .fluidsOut(fluid("gtceu:rare_earth_hydroxides", 1000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:bedrock_soot_solution", 400)
                .itemsIn(item("gtceu:naquadah_dust", 1))
                .fluidsIn(fluid("gtceu:bedrock_smoke", 1000), fluid("gtceu:distilled_water", 1000))
                .fluidsOut(fluid("gtceu:bedrock_soot_solution", 1000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:actinium_radium_hydroxide_solution", 290)
                .fluidsIn(fluid("gtceu:actinium_radium_hydroxide_solution", 1000), fluid("gtceu:nitric_acid", 12000))
                .fluidsOut(fluid("gtceu:actinium_radium_nitrate_solution", 13000))
                .eu(3840)
                .data("euTier", 5)
                .save(sink);
    }
}
