package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2MatterFabricatorRecipes {

    private C2MatterFabricatorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:matter_fabricator");
        recipe(type, "gtceu:uu_amplifier", 200)
                .itemsIn(item("kubejs:scrap", 1), catalyst(circuit(1)))
                .fluidsOut(fluid("gtceu:uu_amplifier", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:uu_amplifier_a", 200)
                .itemsIn(item("kubejs:scrap_box", 1), catalyst(circuit(1)))
                .fluidsOut(fluid("gtceu:uu_amplifier", 9))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:uu_amplifier_1", 1)
                .itemsIn(item("kubejs:scrap", 1), catalyst(circuit(2)))
                .itemsOut(item("ae2:matter_ball", 64))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:uu_amplifier_2", 1)
                .itemsIn(item("kubejs:scrap_box", 1), catalyst(circuit(2)))
                .itemsOut(item("ae2:matter_ball", 576))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
    }
}
