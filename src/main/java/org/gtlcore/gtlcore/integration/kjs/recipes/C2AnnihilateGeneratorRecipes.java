package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2AnnihilateGeneratorRecipes {

    private C2AnnihilateGeneratorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:annihilate_generator");
        recipe(type, "kubejs:neutronium_antimatter_fuel_rod", 200)
                .itemsIn(item("kubejs:neutronium_antimatter_fuel_rod", 1))
                .itemsOut(chance(item("kubejs:annihilation_constrainer", 1), 9000, 10000, 0))
                .euOut(549755813888L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:draconium_antimatter_fuel_rod", 200)
                .itemsIn(item("kubejs:draconium_antimatter_fuel_rod", 1))
                .itemsOut(chance(item("kubejs:annihilation_constrainer", 1), 8000, 10000, 0))
                .euOut(8796093022208L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:cosmicneutronium_antimatter_fuel_rod", 200)
                .itemsIn(item("kubejs:cosmicneutronium_antimatter_fuel_rod", 1))
                .itemsOut(chance(item("kubejs:annihilation_constrainer", 1), 7000, 10000, 0))
                .euOut(140737488355328L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:infinity_antimatter_fuel_rod", 200)
                .itemsIn(item("kubejs:infinity_antimatter_fuel_rod", 1))
                .itemsOut(chance(item("kubejs:annihilation_constrainer", 1), 6000, 10000, 0))
                .euOut(2251799813685248L)
                .data("euTier", 14)
                .save(sink);
    }
}
