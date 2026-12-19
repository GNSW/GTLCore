package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2LargeGasCollectorRecipes {

    private C2LargeGasCollectorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:large_gas_collector");
        recipe(type, "gtceu:1", 200)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(1)))
                .fluidsOut(fluid("gtceu:air", 100000))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:2", 200)
                .itemsIn(catalyst(item("kubejs:nether_data", 2)), catalyst(circuit(1)))
                .fluidsOut(fluid("gtceu:nether_air", 100000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:3", 200)
                .itemsIn(catalyst(item("kubejs:end_data", 4)), catalyst(circuit(1)))
                .fluidsOut(fluid("gtceu:ender_air", 100000))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:4", 2000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(item("gtceu:vacuum_freezer", 1)))
                .fluidsOut(fluid("gtceu:liquid_air", 100000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:5", 2000)
                .itemsIn(catalyst(item("kubejs:nether_data", 2)), catalyst(item("gtceu:vacuum_freezer", 1)))
                .fluidsOut(fluid("gtceu:liquid_nether_air", 100000))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:6", 2000)
                .itemsIn(catalyst(item("kubejs:end_data", 4)), catalyst(item("gtceu:vacuum_freezer", 1)))
                .fluidsOut(fluid("gtceu:liquid_ender_air", 100000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
    }
}
