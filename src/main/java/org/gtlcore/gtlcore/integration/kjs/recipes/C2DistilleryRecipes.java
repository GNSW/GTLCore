package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2DistilleryRecipes {

    private C2DistilleryRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:distillery");
        recipe(type, "gtceu:fluoro_benzene", 100)
                .fluidsIn(fluid("gtceu:benzenediazonium_tetrafluoroborate", 1000))
                .fluidsOut(fluid("gtceu:fluoro_benzene", 1000))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:enriched_potassium_iodide_slurry", 200)
                .fluidsIn(fluid("gtceu:kelp_slurry", 1000))
                .fluidsOut(fluid("gtceu:enriched_potassium_iodide_slurry", 100))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:enriched_dragon_breath", 100)
                .fluidsIn(fluid("gtceu:dragon_breath", 10))
                .fluidsOut(fluid("gtceu:enriched_dragon_breath", 5))
                .eu(120)
                .data("euTier", 2)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:cyclopentadiene", 240)
                .itemsIn(catalyst(circuit(12)))
                .fluidsIn(fluid("gtceu:severely_steam_cracked_naphtha", 1000))
                .fluidsOut(fluid("gtceu:cyclopentadiene", 150))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:grade_10_purified_water", 200)
                .itemsIn(item("minecraft:echo_shard", 1))
                .fluidsIn(fluid("gtceu:grade_9_purified_water", 1000))
                .itemsOut(item("gtceu:tiny_echo_shard_dust", 9))
                .fluidsOut(fluid("gtceu:grade_10_purified_water", 900))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:kerosene", 30)
                .itemsIn(item("gtceu:coke_dust", 1))
                .fluidsIn(fluid("gtceu:coal_tar", 200))
                .itemsOut(item("gtceu:dark_ash_dust", 1))
                .fluidsOut(fluid("gtceu:kerosene", 100))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:rp_1", 16)
                .itemsIn(catalyst(circuit(1)))
                .fluidsIn(fluid("gtceu:kerosene", 50))
                .fluidsOut(fluid("gtceu:rp_1", 25))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
    }
}
