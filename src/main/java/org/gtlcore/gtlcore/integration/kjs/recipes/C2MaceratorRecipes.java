package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2MaceratorRecipes {

    private C2MaceratorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:macerator");
        recipe(type, "gtceu:wheat_seeds", 200)
                .itemsIn(item("minecraft:wheat", 1))
                .itemsOut(item("minecraft:wheat_seeds", 64))
                .eu(2)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "gtceu:prismarine_shard", 200)
                .itemsIn(item("minecraft:prismarine", 1))
                .itemsOut(item("minecraft:prismarine_shard", 1))
                .eu(2)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "gtceu:degenerate_rhenium_dust", 100)
                .itemsIn(item("gtceu:degenerate_rhenium_plate", 1))
                .itemsOut(item("gtceu:degenerate_rhenium_dust", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "echodustminecraft:echo_shard", 100)
                .itemsIn(item("minecraft:echo_shard", 1))
                .itemsOut(item("gtceu:echo_shard_dust", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "echodustminecraft:sculk_catalyst", 100)
                .itemsIn(item("minecraft:sculk_catalyst", 1))
                .itemsOut(item("gtceu:echo_shard_dust", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "echodustminecraft:sculk_shrieker", 100)
                .itemsIn(item("minecraft:sculk_shrieker", 1))
                .itemsOut(item("gtceu:echo_shard_dust", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "echodustminecraft:sculk_sensor", 100)
                .itemsIn(item("minecraft:sculk_sensor", 1))
                .itemsOut(item("gtceu:echo_shard_dust", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:essence", 200)
                .itemsIn(item("kubejs:essence_block", 1))
                .itemsOut(item("kubejs:essence", 1),
                        chance(item("kubejs:essence", 1), 5000, 10000, 400),
                        chance(item("kubejs:essence", 1), 5000, 10000, 200),
                        chance(item("kubejs:essence", 1), 5000, 10000, 100))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:spacetime_dust", 400)
                .itemsIn(item("gtceu:spacetime_ingot", 1))
                .itemsOut(item("gtceu:spacetime_dust", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:draconium_dust", 400)
                .itemsIn(item("kubejs:draconium_block_charged", 1))
                .itemsOut(item("kubejs:draconium_dust", 9),
                        item("gtceu:obsidian_dust", 1),
                        item("gtceu:ender_eye_dust", 1),
                        item("minecraft:redstone", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:silicon_dust", 200)
                .itemsIn(item("ae2:silicon", 1))
                .itemsOut(item("gtceu:silicon_dust", 1))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "ae2:fluix_dust", 240)
                .itemsIn(item("ae2:fluix_crystal", 1))
                .itemsOut(item("ae2:fluix_dust", 1))
                .eu(2)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "ae2:sky_dust", 200)
                .itemsIn(item("ae2:sky_stone_block", 1))
                .itemsOut(item("ae2:sky_dust", 1))
                .eu(2)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "gtceu:obsidian_dust", 100)
                .itemsIn(item("minecraft:obsidian", 1))
                .itemsOut(item("gtceu:obsidian_dust", 1))
                .eu(2)
                .data("euTier", 0)
                .save(sink);
    }
}
