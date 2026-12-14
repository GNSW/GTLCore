package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2PlasmaGeneratorRecipes {

    private C2PlasmaGeneratorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:plasma_generator");
        recipe(type, "gtceu:orichalcum", 384)
                .fluidsIn(fluid("gtceu:orichalcum_plasma", 1))
                .fluidsOut(fluid("gtceu:orichalcum", 1))
                .euOut(2048)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:mithril", 422)
                .fluidsIn(fluid("gtceu:mithril_plasma", 1))
                .fluidsOut(fluid("gtceu:mithril", 1))
                .euOut(2048)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:silver", 256)
                .fluidsIn(fluid("gtceu:silver_plasma", 1))
                .fluidsOut(fluid("gtceu:silver", 1))
                .euOut(2048)
                .data("euTier", 4)
                .save(sink);
    }
}
