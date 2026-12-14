package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2GasCollectorRecipes {

    private C2GasCollectorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:gas_collector");
        recipe(type, "gtceu:void", 200)
                .itemsIn(catalyst(circuit(4)))
                .fluidsOut(fluid("gtceu:air", 10000))
                .eu(16)
                .data("euTier", 1)
                .condition(object("dimension", "kubejs:void", "type", "dimension"))
                .save(sink);
        recipe(type, "gtceu:flat", 200)
                .itemsIn(catalyst(circuit(5)))
                .fluidsOut(fluid("gtceu:air", 10000))
                .eu(16)
                .data("euTier", 1)
                .condition(object("dimension", "kubejs:flat", "type", "dimension"))
                .save(sink);
        recipe(type, "gtceu:barnarda", 200)
                .itemsIn(catalyst(circuit(6)))
                .fluidsOut(fluid("gtceu:barnarda_air", 10000))
                .eu(1024)
                .data("euTier", 4)
                .condition(object("dimension", "kubejs:barnarda", "type", "dimension"))
                .save(sink);
    }
}
