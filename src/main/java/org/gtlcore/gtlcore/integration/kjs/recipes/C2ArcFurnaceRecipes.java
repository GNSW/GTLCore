package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2ArcFurnaceRecipes {

    private C2ArcFurnaceRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:arc_furnace");
        recipe(type, "gtceu:germanium_ash_dust", 120)
                .itemsIn(item("gtceu:germanium_containing_precipitate_dust", 2))
                .itemsOut(item("gtceu:germanium_ash_dust", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:anthracene", 400)
                .itemsIn(item("gtceu:coke_gem", 1))
                .fluidsOut(fluid("gtceu:anthracene", 100))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:grade_13_purified_water", 60)
                .itemsIn(item("gtceu:degenerate_rhenium_dust", 1))
                .fluidsIn(fluid("gtceu:grade_12_purified_water", 10000))
                .itemsOut(item("gtceu:degenerate_rhenium_plate", 1))
                .fluidsOut(fluid("gtceu:grade_13_purified_water", 9990))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:cosmic_singularity", 200)
                .itemsIn(item("avaritia:eternal_singularity", 1))
                .fluidsIn(fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 9216))
                .itemsOut(item("kubejs:cosmic_singularity", 1), item("gtceu:shirabon_dust", 64))
                .fluidsOut(fluid("gtceu:helium_plasma", 1000))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
    }
}
