package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2AggregationDeviceRecipes {

    private C2AggregationDeviceRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:aggregation_device");
        recipe(type, "kubejs:draconic_core", 400)
                .itemsIn(catalyst(item("kubejs:stabilizer_core", 1)),
                        item("kubejs:draconium_dust", 1),
                        item("gtceu:zpm_field_generator", 1),
                        item("gtceu:lapotronic_energy_orb", 1),
                        item("gtceu:mithril_block", 1),
                        item("gtceu:hexanitrohexaaxaisowurtzitane_dust", 1),
                        item("gtceu:uv_field_generator", 1),
                        item("minecraft:nether_star", 1),
                        item("gtceu:enderium_block", 1))
                .itemsOut(item("kubejs:draconic_core", 2))
                .eu(7864320)
                .data("euTier", 10)
                .data("eu_to_start", 4800000000L)
                .save(sink);
        recipe(type, "kubejs:wyvern_core", 400)
                .itemsIn(catalyst(item("kubejs:stabilizer_core", 1)),
                        item("kubejs:draconium_dust", 1),
                        item("gtceu:uhv_field_generator", 1),
                        item("gtceu:quantum_eye", 1),
                        item("gtceu:adamantine_block", 1),
                        item("kubejs:draconic_core", 1),
                        item("gtceu:uev_field_generator", 1),
                        item("gtceu:quantum_star", 1),
                        item("gtceu:orichalcum_block", 1))
                .itemsOut(item("kubejs:wyvern_core", 2))
                .eu(31457280)
                .data("euTier", 11)
                .data("eu_to_start", 4800000000L)
                .save(sink);
        recipe(type, "kubejs:awakened_core", 400)
                .itemsIn(catalyst(item("kubejs:dragon_stabilizer_core", 1)),
                        item("gtceu:draconium_dust", 1),
                        item("gtceu:uiv_field_generator", 1),
                        item("kubejs:dragon_heart", 1),
                        item("gtceu:vibranium_block", 1),
                        item("kubejs:wyvern_core", 1),
                        item("gtceu:uxv_field_generator", 1),
                        item("gtceu:gravi_star", 1),
                        item("gtceu:taranium_block", 1))
                .itemsOut(item("kubejs:awakened_core", 2))
                .eu(125829120)
                .data("euTier", 12)
                .data("eu_to_start", 4800000000L)
                .save(sink);
        recipe(type, "kubejs:chaotic_core", 400)
                .itemsIn(catalyst(item("kubejs:dragon_stabilizer_core", 1)),
                        item("gtceu:draconium_nanoswarm", 1),
                        item("gtceu:opv_field_generator", 1),
                        item("kubejs:chaos_shard", 1),
                        item("gtceu:legendarium_block", 1),
                        item("kubejs:awakened_core", 1),
                        item("gtlcore:max_field_generator", 1),
                        item("kubejs:unstable_star", 1),
                        item("gtceu:draconiumawakened_block", 1))
                .itemsOut(item("kubejs:chaotic_core", 2))
                .eu(503316480)
                .data("euTier", 13)
                .data("eu_to_start", 4800000000L)
                .save(sink);
    }
}
