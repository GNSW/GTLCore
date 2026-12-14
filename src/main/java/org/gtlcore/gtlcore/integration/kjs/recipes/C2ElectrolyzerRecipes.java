package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2ElectrolyzerRecipes {

    private C2ElectrolyzerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:electrolyzer");
        recipe(type, "gtceu:purified_xenoxene", 900)
                .itemsIn(item("gtceu:xenoxene_crystal_dust", 4))
                .fluidsIn(fluid("gtceu:oil", 1000))
                .fluidsOut(fluid("gtceu:purified_xenoxene", 1000), fluid("minecraft:water", 1000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:sodium_chlorate_dust", 210)
                .itemsIn(item("gtceu:sodium_hypochlorite_dust", 9))
                .itemsOut(item("gtceu:sodium_chlorate_dust", 5), item("gtceu:salt_dust", 4))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:trinium_tetrafluoride_dust", 200)
                .itemsIn(item("gtceu:trinium_tetrafluoride_dust", 5))
                .fluidsIn(fluid("gtceu:molten_calcium_salts", 1000))
                .itemsOut(item("gtceu:trinium_dust", 1), item("gtceu:calcium_dust", 2))
                .fluidsOut(fluid("gtceu:fluorine", 6000))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:caesium_nitrate_dust", 170)
                .itemsIn(item("gtceu:caesium_nitrate_dust", 5))
                .itemsOut(item("gtceu:caesium_dust", 1))
                .fluidsOut(fluid("gtceu:nitrogen", 1000), fluid("gtceu:oxygen", 3000))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:radium_nitrate_dust", 160)
                .itemsIn(item("gtceu:radium_nitrate_dust", 9))
                .itemsOut(item("gtceu:radium_dust", 1))
                .fluidsOut(fluid("gtceu:nitrogen", 2000), fluid("gtceu:oxygen", 6000))
                .eu(500)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:actinium_nitrate_dust", 210)
                .itemsIn(item("gtceu:actinium_nitrate_dust", 13))
                .itemsOut(item("gtceu:actinium_dust", 1))
                .fluidsOut(fluid("gtceu:nitrogen", 3000), fluid("gtceu:oxygen", 9000))
                .eu(500)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:trimethylamine", 140)
                .fluidsIn(fluid("gtceu:trimethylamine", 13000))
                .itemsOut(item("gtceu:carbon_dust", 3))
                .fluidsOut(fluid("gtceu:hydrogen", 9000), fluid("gtceu:nitrogen", 1000))
                .eu(125)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:lithium_aluminium_fluoride_dust", 250)
                .itemsIn(item("gtceu:lithium_aluminium_fluoride_dust", 6))
                .itemsOut(item("gtceu:aluminium_trifluoride_dust", 4), item("gtceu:lithium_fluoride_dust", 2))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:sodium_hexafluoroaluminate", 200)
                .itemsIn(item("gtceu:alumina_dust", 10))
                .fluidsIn(fluid("gtceu:sodium_hexafluoroaluminate", 1000))
                .itemsOut(item("gtceu:aluminium_dust", 4), item("gtceu:sodium_fluoride_dust", 6), item("gtceu:aluminium_trifluoride_dust", 4))
                .fluidsOut(fluid("gtceu:oxygen", 6000))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:trinium_compound_dust", 560)
                .itemsIn(item("gtceu:trinium_compound_dust", 14))
                .itemsOut(item("gtceu:trinium_dust", 3), item("gtceu:actinium_dust", 3), item("gtceu:selenium_dust", 4),
                        item("gtceu:astatine_dust", 4))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
    }
}
