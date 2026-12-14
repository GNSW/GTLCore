package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2DecayHastenerRecipes {

    private C2DecayHastenerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:decay_hastener");
        recipe(type, "kubejs:rutherfordium_dust", 4000)
                .fluidsIn(fluid("gtceu:seaborgium", 144))
                .itemsOut(item("gtceu:rutherfordium_dust", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:rutherfordium_dust1", 8000)
                .fluidsIn(fluid("gtceu:actinium", 144))
                .itemsOut(item("gtceu:rutherfordium_dust", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:actinium_dust", 2000)
                .fluidsIn(fluid("gtceu:radium", 144))
                .itemsOut(item("gtceu:actinium_dust", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:meitnerium_dust", 8000)
                .fluidsIn(fluid("gtceu:hassium", 144))
                .itemsOut(item("gtceu:meitnerium_dust", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:flyb_plasma", 160)
                .fluidsIn(fluid("gtceu:quasifissioning_plasma", 1000))
                .fluidsOut(fluid("gtceu:flyb_plasma", 1000))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:hafnium", 120)
                .fluidsIn(fluid("gtceu:ytterbium_178", 144))
                .fluidsOut(fluid("gtceu:hafnium", 144))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:polonium_dust", 8000)
                .fluidsIn(fluid("gtceu:bismuth", 144))
                .itemsOut(item("gtceu:polonium_dust", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:copper76_dust", 4000)
                .fluidsIn(fluid("gtceu:copper", 144))
                .itemsOut(item("gtceu:copper76_dust", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
    }
}
