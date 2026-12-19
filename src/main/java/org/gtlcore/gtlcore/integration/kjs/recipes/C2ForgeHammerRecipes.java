package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2ForgeHammerRecipes {

    private C2ForgeHammerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:forge_hammer");
        recipe(type, "gtceu:prismarine_crystals", 20)
                .itemsIn(item("minecraft:prismarine_shard", 1))
                .itemsOut(item("minecraft:prismarine_crystals", 1))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:long_netherite_rod", 200)
                .itemsIn(item("kubejs:netherite_rod", 2))
                .itemsOut(item("kubejs:long_netherite_rod", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:magnetic_long_netherite_rod", 200)
                .itemsIn(item("kubejs:magnetic_netherite_rod", 2))
                .itemsOut(item("kubejs:magnetic_long_netherite_rod", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:long_magmatter_rod", 300)
                .itemsIn(item("gtceu:magmatter_rod", 2))
                .itemsOut(item("gtceu:long_magmatter_rod", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:special_ceramics_dust", 20)
                .itemsIn(item("minecraft:brown_glazed_terracotta", 1))
                .itemsOut(item("gtceu:special_ceramics_dust", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
    }
}
