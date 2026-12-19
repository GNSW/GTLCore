package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2RocketEngineRecipes {

    private C2RocketEngineRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:rocket_engine");
        recipe(type, "gtceu:rocket_engine_fuel_7", 120)
                .fluidsIn(fluid("ad_astra:cryo_fuel", 10))
                .euOut(2048)
                .data("euTier", 4)
                .save(sink);
    }
}
