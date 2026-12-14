package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2PyrolyseOvenRecipes {

    private C2PyrolyseOvenRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:pyrolyse_oven");
        recipe(type, "gtceu:rawradox", 900)
                .itemsIn(item("kubejs:variation_wood", 16), catalyst(circuit(1)))
                .fluidsIn(fluid("gtceu:xenoxene", 1000))
                .itemsOut(item("gtceu:ash_dust", 1))
                .fluidsOut(fluid("gtceu:rawradox", 1000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:rawradox1", 600)
                .itemsIn(item("kubejs:variation_wood", 16), catalyst(circuit(1)))
                .fluidsIn(fluid("gtceu:enriched_xenoxene", 1000))
                .itemsOut(item("gtceu:ash_dust", 1))
                .fluidsOut(fluid("gtceu:rawradox", 10000))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
    }
}
