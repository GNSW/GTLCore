package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2DysonSphereRecipes {

    private C2DysonSphereRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:dyson_sphere");
        recipe(type, "gtceu:dysonsphere", 20)
                .itemsIn(catalyst(circuit(1)))
                .fluidsIn(fluid("kubejs:gelid_cryotheum", 1))
                .cwu(1)
                .euOut(2147483648L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:dysonspherelaunch", 200)
                .itemsIn(item("kubejs:dyson_swarm_module", 64))
                .eu(33554432)
                .cwu(512)
                .data("euTier", 11)
                .save(sink);
    }
}
