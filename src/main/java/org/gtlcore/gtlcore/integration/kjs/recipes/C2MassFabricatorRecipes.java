package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2MassFabricatorRecipes {

    private C2MassFabricatorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:mass_fabricator");
        recipe(type, "gtceu:uu_matter", 20)
                .itemsIn(item("ae2:matter_ball", 1))
                .fluidsIn(fluid("gtceu:uu_amplifier", 10))
                .fluidsOut(fluid("gtceu:uu_matter", 10))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:quasifissioning_plasma", 200)
                .itemsIn(item("gtceu:uranium_ingot", 1))
                .fluidsIn(fluid("gtceu:uranium", 144))
                .fluidsOut(fluid("gtceu:quasifissioning_plasma", 144))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
    }
}
