package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2ElectricImplosionCompressorRecipes {

    private C2ElectricImplosionCompressorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:electric_implosion_compressor");
        recipe(type, "eminecraft:echo_shard", 1)
                .itemsIn(item("gtceu:echo_shard_dust", 4))
                .itemsOut(item("minecraft:echo_shard", 3))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "ekubejs:command_block_core", 1)
                .itemsIn(item("minecraft:command_block", 1), item("kubejs:two_way_foil", 1))
                .itemsOut(item("kubejs:command_block_core", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "ekubejs:entangled_singularity", 1)
                .itemsIn(item("ae2:singularity", 1), item("kubejs:warped_ender_pearl", 1))
                .itemsOut(item("kubejs:entangled_singularity", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "ead_astra:steel_block", 1)
                .itemsIn(item("ad_astra:steel_plate", 4), item("gtceu:dense_tungsten_steel_plate", 2))
                .itemsOut(item("ad_astra:steel_block", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "eavaritia:neutron_nugget", 1)
                .itemsIn(item("avaritia:neutron_pile", 64), item("avaritia:neutron_pile", 64))
                .itemsOut(item("avaritia:neutron_nugget", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "eavaritia:neutron_ingot", 1)
                .itemsIn(item("avaritia:neutron_nugget", 9))
                .itemsOut(item("avaritia:neutron_ingot", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "eavaritia:neutron", 1)
                .itemsIn(item("avaritia:neutron_ingot", 9))
                .itemsOut(item("avaritia:neutron", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "eavaritia:double_compressed_crafting_table", 1)
                .itemsIn(item("avaritia:compressed_crafting_table", 64), item("avaritia:compressed_crafting_table", 64))
                .itemsOut(item("avaritia:double_compressed_crafting_table", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "eavaritia:diamond_lattice", 1)
                .itemsIn(item("gtceu:exquisite_diamond_gem", 4), item("minecraft:netherite_scrap", 1))
                .itemsOut(item("avaritia:diamond_lattice", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "eavaritia:crystal_matrix", 1)
                .itemsIn(item("avaritia:diamond_lattice", 8), item("minecraft:nether_star", 1))
                .itemsOut(item("avaritia:crystal_matrix", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "eavaritia:compressed_chest", 1)
                .itemsIn(item("minecraft:chest", 2), item("ae2:smooth_sky_stone_chest", 2))
                .itemsOut(item("avaritia:compressed_chest", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:diamond", 1)
                .itemsIn(item("minecraft:coal", 64), item("minecraft:coal", 64))
                .itemsOut(item("minecraft:diamond", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "avaritia:eternal_singularity", 20)
                .itemsIn(catalyst(item("gtceu:eternity_nanoswarm", 16)), item("gtceu:spacetime_dust", 1))
                .itemsOut(item("avaritia:eternal_singularity", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
    }
}
