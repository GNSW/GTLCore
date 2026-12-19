package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2BreweryRecipes {

    private C2BreweryRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:brewery");
        recipe(type, "gtceu:dragon_blood", 6000)
                .itemsIn(item("kubejs:dragon_cells", 1))
                .fluidsIn(fluid("gtceu:sterilized_growth_medium", 1000))
                .fluidsOut(fluid("gtceu:dragon_blood", 1000))
                .eu(480)
                .data("euTier", 3)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:grade_8_purified_water", 200)
                .itemsIn(catalyst(item("gtceu:neutronium_dust", 1)))
                .fluidsIn(fluid("gtceu:grade_7_purified_water", 1000))
                .fluidsOut(fluid("gtceu:grade_8_purified_water", 1000))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
    }
}
