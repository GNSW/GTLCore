package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2LargeRecyclerRecipes {

    private C2LargeRecyclerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:large_recycler");
        recipe(type, "kubejs:scrap_1", 200)
                .itemsIn(tag("forge:ingots", 1))
                .itemsOut(item("kubejs:scrap", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:scrap_2", 200)
                .itemsIn(tag("forge:dusts", 1))
                .itemsOut(item("kubejs:scrap", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "kubejs:scrap_3", 200)
                .itemsIn(tag("forge:small_dusts", 4))
                .itemsOut(item("kubejs:scrap", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "kubejs:scrap_4", 200)
                .itemsIn(tag("forge:tiny_dusts", 9))
                .itemsOut(item("kubejs:scrap", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "kubejs:scrap_5", 400)
                .itemsIn(tag("forge:storage_blocks", 1))
                .itemsOut(item("kubejs:scrap", 9))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "kubejs:scrap_6", 200)
                .itemsIn(tag("forge:nuggets", 9))
                .itemsOut(item("kubejs:scrap", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:scrap_7", 200)
                .itemsIn(tag("forge:gems", 1))
                .itemsOut(item("kubejs:scrap", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:scrap_8", 200)
                .itemsIn(tag("minecraft:logs", 1))
                .itemsOut(item("kubejs:scrap", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
    }
}
