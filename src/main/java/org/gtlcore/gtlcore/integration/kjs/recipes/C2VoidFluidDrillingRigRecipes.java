package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2VoidFluidDrillingRigRecipes {

    private C2VoidFluidDrillingRigRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:void_fluid_drilling_rig");
        recipe(type, "gtceu:overworld_fluid_1", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(1)))
                .fluidsOut(fluid("gtceu:oil_medium", 20000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:overworld_fluid_2", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(2)))
                .fluidsOut(fluid("gtceu:oil", 20000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:overworld_fluid_3", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(3)))
                .fluidsOut(fluid("gtceu:oil_heavy", 15000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:overworld_fluid_4", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(4)))
                .fluidsOut(fluid("gtceu:oil_light", 25000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:overworld_fluid_5", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(5)))
                .fluidsOut(fluid("gtceu:natural_gas", 15000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:overworld_fluid_6", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(6)))
                .fluidsOut(fluid("gtceu:salt_water", 40000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:nether_fluid_1", 20)
                .itemsIn(catalyst(item("kubejs:nether_data", 2)), catalyst(circuit(1)))
                .fluidsOut(fluid("minecraft:lava", 65000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:nether_fluid_2", 20)
                .itemsIn(catalyst(item("kubejs:nether_data", 2)), catalyst(circuit(2)))
                .fluidsOut(fluid("gtceu:natural_gas", 35000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
    }
}
