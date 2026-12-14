package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2BlockConversionRecipes {

    private C2BlockConversionRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:block_conversion");
        recipe(type, "gtceu:1", 400)
                .itemsIn(catalyst(circuit(1)))
                .eu(128)
                .data("euTier", 2)
                .save(sink);
    }
}
