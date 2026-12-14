package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2EvaporationRecipes {

    private C2EvaporationRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:evaporation");
        recipe(type, "gtceu:salt_water", 600)
                .fluidsIn(fluid("minecraft:water", 50000))
                .fluidsOut(fluid("gtceu:salt_water", 1000))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:grade_7_purified_water", 4000)
                .fluidsIn(fluid("gtceu:grade_6_purified_water", 1000000))
                .fluidsOut(fluid("gtceu:grade_7_purified_water", 900000),
                        fluid("gtceu:grade_6_purified_water", 50000),
                        fluid("gtceu:grade_5_purified_water", 20000),
                        fluid("gtceu:acetic_acid", 20),
                        fluid("gtceu:ethanol", 40))
                .eu(524288)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:grade_12_purified_water", 2000)
                .fluidsIn(fluid("gtceu:grade_11_purified_water", 10000000))
                .itemsOut(item("gtceu:tiny_neutronium_dust", 1))
                .fluidsOut(fluid("gtceu:grade_12_purified_water", 9999000), fluid("gtceu:helium_3", 100))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
    }
}
