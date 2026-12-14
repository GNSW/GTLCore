package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2ImplosionCompressorRecipes {

    private C2ImplosionCompressorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
        part2(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:implosion_compressor");
        recipe(type, "gtceu:echo_shard_powderbarrel", 20)
                .itemsIn(item("gtceu:echo_shard_dust", 4), item("gtceu:powderbarrel", 8))
                .itemsOut(item("minecraft:echo_shard", 3), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:echo_shard_tnt", 20)
                .itemsIn(item("gtceu:echo_shard_dust", 4), item("minecraft:tnt", 4))
                .itemsOut(item("minecraft:echo_shard", 3), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:echo_shard_dynamite", 20)
                .itemsIn(item("gtceu:echo_shard_dust", 4), item("gtceu:dynamite", 2))
                .itemsOut(item("minecraft:echo_shard", 3), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:echo_shard_itnt", 20)
                .itemsIn(item("gtceu:echo_shard_dust", 4), item("gtceu:industrial_tnt", 1))
                .itemsOut(item("minecraft:echo_shard", 3), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:command_block_core_powderbarrel", 20)
                .itemsIn(item("minecraft:command_block", 1), item("kubejs:two_way_foil", 1), item("gtceu:powderbarrel", 8))
                .itemsOut(item("kubejs:command_block_core", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:command_block_core_tnt", 20)
                .itemsIn(item("minecraft:command_block", 1), item("kubejs:two_way_foil", 1), item("minecraft:tnt", 4))
                .itemsOut(item("kubejs:command_block_core", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:command_block_core_dynamite", 20)
                .itemsIn(item("minecraft:command_block", 1), item("kubejs:two_way_foil", 1), item("gtceu:dynamite", 2))
                .itemsOut(item("kubejs:command_block_core", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:command_block_core_itnt", 20)
                .itemsIn(item("minecraft:command_block", 1), item("kubejs:two_way_foil", 1), item("gtceu:industrial_tnt", 1))
                .itemsOut(item("kubejs:command_block_core", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:entangled_singularity_powderbarrel", 20)
                .itemsIn(item("ae2:singularity", 1), item("kubejs:warped_ender_pearl", 1), item("gtceu:powderbarrel", 8))
                .itemsOut(item("kubejs:entangled_singularity", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:entangled_singularity_tnt", 20)
                .itemsIn(item("ae2:singularity", 1), item("kubejs:warped_ender_pearl", 1), item("minecraft:tnt", 4))
                .itemsOut(item("kubejs:entangled_singularity", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:entangled_singularity_dynamite", 20)
                .itemsIn(item("ae2:singularity", 1), item("kubejs:warped_ender_pearl", 1), item("gtceu:dynamite", 2))
                .itemsOut(item("kubejs:entangled_singularity", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:entangled_singularity_itnt", 20)
                .itemsIn(item("ae2:singularity", 1), item("kubejs:warped_ender_pearl", 1), item("gtceu:industrial_tnt", 1))
                .itemsOut(item("kubejs:entangled_singularity", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "ad_astra:steel_block_powderbarrel", 20)
                .itemsIn(item("ad_astra:steel_plate", 4), item("gtceu:dense_tungsten_steel_plate", 2), item("gtceu:powderbarrel", 8))
                .itemsOut(item("ad_astra:steel_block", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "ad_astra:steel_block_tnt", 20)
                .itemsIn(item("ad_astra:steel_plate", 4), item("gtceu:dense_tungsten_steel_plate", 2), item("minecraft:tnt", 4))
                .itemsOut(item("ad_astra:steel_block", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "ad_astra:steel_block_dynamite", 20)
                .itemsIn(item("ad_astra:steel_plate", 4), item("gtceu:dense_tungsten_steel_plate", 2), item("gtceu:dynamite", 2))
                .itemsOut(item("ad_astra:steel_block", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "ad_astra:steel_block_itnt", 20)
                .itemsIn(item("ad_astra:steel_plate", 4), item("gtceu:dense_tungsten_steel_plate", 2), item("gtceu:industrial_tnt", 1))
                .itemsOut(item("ad_astra:steel_block", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:neutron_nugget_powderbarrel", 20)
                .itemsIn(item("avaritia:neutron_pile", 64), item("avaritia:neutron_pile", 64), item("gtceu:powderbarrel", 8))
                .itemsOut(item("avaritia:neutron_nugget", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:neutron_nugget_tnt", 20)
                .itemsIn(item("avaritia:neutron_pile", 64), item("avaritia:neutron_pile", 64), item("minecraft:tnt", 4))
                .itemsOut(item("avaritia:neutron_nugget", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:neutron_nugget_dynamite", 20)
                .itemsIn(item("avaritia:neutron_pile", 64), item("avaritia:neutron_pile", 64), item("gtceu:dynamite", 2))
                .itemsOut(item("avaritia:neutron_nugget", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:neutron_nugget_itnt", 20)
                .itemsIn(item("avaritia:neutron_pile", 64), item("avaritia:neutron_pile", 64), item("gtceu:industrial_tnt", 1))
                .itemsOut(item("avaritia:neutron_nugget", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:neutron_ingot_powderbarrel", 20)
                .itemsIn(item("avaritia:neutron_nugget", 9), item("gtceu:powderbarrel", 8))
                .itemsOut(item("avaritia:neutron_ingot", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:neutron_ingot_tnt", 20)
                .itemsIn(item("avaritia:neutron_nugget", 9), item("minecraft:tnt", 4))
                .itemsOut(item("avaritia:neutron_ingot", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:neutron_ingot_dynamite", 20)
                .itemsIn(item("avaritia:neutron_nugget", 9), item("gtceu:dynamite", 2))
                .itemsOut(item("avaritia:neutron_ingot", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:neutron_ingot_itnt", 20)
                .itemsIn(item("avaritia:neutron_nugget", 9), item("gtceu:industrial_tnt", 1))
                .itemsOut(item("avaritia:neutron_ingot", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:neutron_powderbarrel", 20)
                .itemsIn(item("avaritia:neutron_ingot", 9), item("gtceu:powderbarrel", 8))
                .itemsOut(item("avaritia:neutron", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:neutron_tnt", 20)
                .itemsIn(item("avaritia:neutron_ingot", 9), item("minecraft:tnt", 4))
                .itemsOut(item("avaritia:neutron", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:neutron_dynamite", 20)
                .itemsIn(item("avaritia:neutron_ingot", 9), item("gtceu:dynamite", 2))
                .itemsOut(item("avaritia:neutron", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:neutron_itnt", 20)
                .itemsIn(item("avaritia:neutron_ingot", 9), item("gtceu:industrial_tnt", 1))
                .itemsOut(item("avaritia:neutron", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
    }

    private static void part2(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:implosion_compressor");
        recipe(type, "avaritia:double_compressed_crafting_table_powderbarrel", 20)
                .itemsIn(item("avaritia:compressed_crafting_table", 64),
                        item("avaritia:compressed_crafting_table", 64),
                        item("gtceu:powderbarrel", 8))
                .itemsOut(item("avaritia:double_compressed_crafting_table", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:double_compressed_crafting_table_tnt", 20)
                .itemsIn(item("avaritia:compressed_crafting_table", 64), item("avaritia:compressed_crafting_table", 64), item("minecraft:tnt", 4))
                .itemsOut(item("avaritia:double_compressed_crafting_table", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:double_compressed_crafting_table_dynamite", 20)
                .itemsIn(item("avaritia:compressed_crafting_table", 64), item("avaritia:compressed_crafting_table", 64), item("gtceu:dynamite", 2))
                .itemsOut(item("avaritia:double_compressed_crafting_table", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:double_compressed_crafting_table_itnt", 20)
                .itemsIn(item("avaritia:compressed_crafting_table", 64),
                        item("avaritia:compressed_crafting_table", 64),
                        item("gtceu:industrial_tnt", 1))
                .itemsOut(item("avaritia:double_compressed_crafting_table", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:diamond_lattice_powderbarrel", 20)
                .itemsIn(item("gtceu:exquisite_diamond_gem", 4), item("minecraft:netherite_scrap", 1), item("gtceu:powderbarrel", 8))
                .itemsOut(item("avaritia:diamond_lattice", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:diamond_lattice_tnt", 20)
                .itemsIn(item("gtceu:exquisite_diamond_gem", 4), item("minecraft:netherite_scrap", 1), item("minecraft:tnt", 4))
                .itemsOut(item("avaritia:diamond_lattice", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:diamond_lattice_dynamite", 20)
                .itemsIn(item("gtceu:exquisite_diamond_gem", 4), item("minecraft:netherite_scrap", 1), item("gtceu:dynamite", 2))
                .itemsOut(item("avaritia:diamond_lattice", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:diamond_lattice_itnt", 20)
                .itemsIn(item("gtceu:exquisite_diamond_gem", 4), item("minecraft:netherite_scrap", 1), item("gtceu:industrial_tnt", 1))
                .itemsOut(item("avaritia:diamond_lattice", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:crystal_matrix_powderbarrel", 20)
                .itemsIn(item("avaritia:diamond_lattice", 8), item("minecraft:nether_star", 1), item("gtceu:powderbarrel", 8))
                .itemsOut(item("avaritia:crystal_matrix", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:crystal_matrix_tnt", 20)
                .itemsIn(item("avaritia:diamond_lattice", 8), item("minecraft:nether_star", 1), item("minecraft:tnt", 4))
                .itemsOut(item("avaritia:crystal_matrix", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:crystal_matrix_dynamite", 20)
                .itemsIn(item("avaritia:diamond_lattice", 8), item("minecraft:nether_star", 1), item("gtceu:dynamite", 2))
                .itemsOut(item("avaritia:crystal_matrix", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:crystal_matrix_itnt", 20)
                .itemsIn(item("avaritia:diamond_lattice", 8), item("minecraft:nether_star", 1), item("gtceu:industrial_tnt", 1))
                .itemsOut(item("avaritia:crystal_matrix", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:compressed_chest_powderbarrel", 20)
                .itemsIn(item("minecraft:chest", 2), item("ae2:smooth_sky_stone_chest", 2), item("gtceu:powderbarrel", 8))
                .itemsOut(item("avaritia:compressed_chest", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:compressed_chest_tnt", 20)
                .itemsIn(item("minecraft:chest", 2), item("ae2:smooth_sky_stone_chest", 2), item("minecraft:tnt", 4))
                .itemsOut(item("avaritia:compressed_chest", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:compressed_chest_dynamite", 20)
                .itemsIn(item("minecraft:chest", 2), item("ae2:smooth_sky_stone_chest", 2), item("gtceu:dynamite", 2))
                .itemsOut(item("avaritia:compressed_chest", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "avaritia:compressed_chest_itnt", 20)
                .itemsIn(item("minecraft:chest", 2), item("ae2:smooth_sky_stone_chest", 2), item("gtceu:industrial_tnt", 1))
                .itemsOut(item("avaritia:compressed_chest", 1), chance(item("gtceu:dark_ash_dust", 1), 2500, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
    }
}
