package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2GravitationShockburstRecipes {

    private C2GravitationShockburstRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:gravitation_shockburst");
        recipe(type, "kubejs:chain_command_block_core", 20)
                .itemsIn(item("kubejs:command_block_core", 1), item("minecraft:observer", 64))
                .itemsOut(item("kubejs:chain_command_block_core", 1))
                .eu(131941395333120L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:repeating_command_block_core", 20)
                .itemsIn(item("kubejs:chain_command_block_core", 1), item("minecraft:calibrated_sculk_sensor", 64))
                .itemsOut(item("kubejs:repeating_command_block_core", 1))
                .eu(131941395333120L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:command_block_broken", 20)
                .itemsIn(item("minecraft:command_block", 1), item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_dust", 1))
                .itemsOut(item("kubejs:command_block_broken", 1))
                .eu(131941395333120L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:chain_command_block_broken", 20)
                .itemsIn(item("minecraft:chain_command_block", 1), item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_dust", 1))
                .itemsOut(item("kubejs:chain_command_block_broken", 1))
                .eu(131941395333120L)
                .data("euTier", 14)
                .save(sink);
    }
}
