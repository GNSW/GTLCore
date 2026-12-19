package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2LatheRecipes {

    private C2LatheRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:lathe");
        recipe(type, "kubejs:non_linear_optical_lens", 360)
                .itemsIn(item("kubejs:periodically_poled_lithium_niobate_boule", 1))
                .itemsOut(item("kubejs:non_linear_optical_lens", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:magmatter_rod", 200)
                .itemsIn(item("gtceu:magmatter_ingot", 1))
                .itemsOut(item("gtceu:magmatter_rod", 1), item("gtceu:small_magmatter_dust", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
    }
}
