package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2AlloyBlastSmelterRecipes {

    private C2AlloyBlastSmelterRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:alloy_blast_smelter");
        recipe(type, "gtceu:carbon_disulfide", 350)
                .itemsIn(catalyst(circuit(8)), item("gtceu:carbon_dust", 1), item("gtceu:sulfur_dust", 2))
                .fluidsOut(fluid("gtceu:carbon_disulfide", 1000))
                .eu(120)
                .data("euTier", 2)
                .data("ebf_temp", 1200)
                .save(sink);
    }
}
