package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2SlaughterhouseRecipes {

    private C2SlaughterhouseRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:slaughterhouse");
        recipe(type, "gtceu:1", 20)
                .itemsIn(catalyst(circuit(1)))
                .eu(128)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:2", 20)
                .itemsIn(catalyst(circuit(2)))
                .eu(128)
                .data("euTier", 2)
                .save(sink);
    }
}
