package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2WorldDataScannerRecipes {

    private C2WorldDataScannerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:world_data_scanner");
        recipe(type, "kubejs:overworld_data", 4000)
                .itemsIn(item("gtceu:data_stick", 1), item("gtceu:stone_dust", 64), catalyst(circuit(1)))
                .fluidsIn(fluid("gtceu:pcb_coolant", 100), fluid("gtceu:air", 64000))
                .itemsOut(item("kubejs:overworld_data", 1))
                .eu(32)
                .data("euTier", 1)
                .condition(object("dimension", "minecraft:overworld", "type", "dimension"))
                .save(sink);
        recipe(type, "kubejs:nether_data", 4000)
                .itemsIn(item("gtceu:data_stick", 2), item("gtceu:netherrack_dust", 64), catalyst(circuit(1)))
                .fluidsIn(fluid("gtceu:pcb_coolant", 200), fluid("gtceu:nether_air", 64000))
                .itemsOut(item("kubejs:nether_data", 1))
                .eu(128)
                .data("euTier", 2)
                .condition(object("dimension", "ad_astra:venus", "type", "dimension"))
                .save(sink);
        recipe(type, "kubejs:end_data", 4000)
                .itemsIn(item("gtceu:data_stick", 4), item("gtceu:endstone_dust", 64), catalyst(circuit(1)))
                .fluidsIn(fluid("gtceu:pcb_coolant", 400), fluid("gtceu:ender_air", 64000))
                .itemsOut(item("kubejs:end_data", 1))
                .eu(512)
                .data("euTier", 3)
                .condition(object("dimension", "kubejs:pluto", "type", "dimension"))
                .save(sink);
    }
}
