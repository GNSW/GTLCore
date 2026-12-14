package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2HeatExchangerRecipes {

    private C2HeatExchangerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:heat_exchanger");
        recipe(type, "gtceu:hot_sodium_potassium", 200)
                .fluidsIn(fluid("gtceu:hot_sodium_potassium", 1), fluid("minecraft:water", 160))
                .fluidsOut(fluid("gtceu:sodium_potassium", 1), fluid("gtceu:steam", 25600))
                .save(sink);
        recipe(type, "gtceu:supercritical_sodium_potassium", 200)
                .fluidsIn(fluid("gtceu:supercritical_sodium_potassium", 1), fluid("gtceu:distilled_water", 80))
                .fluidsOut(fluid("gtceu:sodium_potassium", 1), fluid("gtceu:supercritical_steam", 12800))
                .data("eu", 12800.0D)
                .save(sink);
    }
}
