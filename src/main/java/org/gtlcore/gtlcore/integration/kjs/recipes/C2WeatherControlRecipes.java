package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2WeatherControlRecipes {

    private C2WeatherControlRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:weather_control");
        recipe(type, "gtceu:1", 200)
                .itemsIn(catalyst(circuit(1)))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:2", 200)
                .itemsIn(catalyst(circuit(2)))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:3", 200)
                .itemsIn(catalyst(circuit(3)))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
    }
}
