package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2NeutronCompressorRecipes {

    private C2NeutronCompressorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:neutron_compressor");
        recipe(type, "kubejs:combined_singularity_0", 200)
                .itemsIn(item("gtceu:lafium_block", 64), item("gtceu:potin_block", 64))
                .itemsOut(item("kubejs:combined_singularity_0", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:combined_singularity_1", 200)
                .itemsIn(item("gtceu:enderite_block", 64), item("gtceu:indium_gallium_phosphide_block", 64))
                .itemsOut(item("kubejs:combined_singularity_1", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:combined_singularity_2", 200)
                .itemsIn(item("gtceu:ruthenium_trinium_americium_neutronate_block", 64), item("gtceu:yttrium_barium_cuprate_block", 64))
                .itemsOut(item("kubejs:combined_singularity_2", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:combined_singularity_3", 200)
                .itemsIn(item("gtceu:hastelloyk_243_block", 64), item("gtceu:cobalt_brass_block", 64))
                .itemsOut(item("kubejs:combined_singularity_3", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:combined_singularity_4", 200)
                .itemsIn(item("gtceu:titansteel_block", 64), item("gtceu:uranium_rhodium_dinaquadide_block", 64))
                .itemsOut(item("kubejs:combined_singularity_4", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:combined_singularity_5", 200)
                .itemsIn(item("gtceu:hastelloy_x_block", 64), item("gtceu:red_steel_block", 64))
                .itemsOut(item("kubejs:combined_singularity_5", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:combined_singularity_6", 200)
                .itemsIn(item("gtceu:highurabilityompoundteel_block", 64), item("gtceu:germaniumtungstennitride_block", 64))
                .itemsOut(item("kubejs:combined_singularity_6", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:combined_singularity_7", 200)
                .itemsIn(item("gtceu:hsse_block", 64), item("gtceu:watertight_steel_block", 64))
                .itemsOut(item("kubejs:combined_singularity_7", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:combined_singularity_8", 200)
                .itemsIn(item("gtceu:pikyonium_block", 64), item("gtceu:aluminium_bronze_block", 64))
                .itemsOut(item("kubejs:combined_singularity_8", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:combined_singularity_9", 200)
                .itemsIn(item("gtceu:abyssalalloy_block", 64), item("gtceu:soldering_alloy_block", 64))
                .itemsOut(item("kubejs:combined_singularity_9", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:combined_singularity_10", 200)
                .itemsIn(item("gtceu:black_titanium_block", 64), item("gtceu:nickel_zinc_ferrite_block", 64))
                .itemsOut(item("kubejs:combined_singularity_10", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:combined_singularity_11", 200)
                .itemsIn(item("gtceu:ultimet_block", 64), item("gtceu:hsla_steel_block", 64))
                .itemsOut(item("kubejs:combined_singularity_11", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:combined_singularity_12", 200)
                .itemsIn(item("gtceu:enriched_naquadah_trinium_europium_duranide_block", 64), item("gtceu:rtm_alloy_block", 64))
                .itemsOut(item("kubejs:combined_singularity_12", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:combined_singularity_13", 200)
                .itemsIn(item("gtceu:blue_steel_block", 64), item("gtceu:hastelloy_c_276_block", 64))
                .itemsOut(item("kubejs:combined_singularity_13", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:combined_singularity_14", 200)
                .itemsIn(item("gtceu:cinobite_block", 64), item("gtceu:stellite_100_block", 64))
                .itemsOut(item("kubejs:combined_singularity_14", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:combined_singularity_15", 200)
                .itemsIn(item("gtceu:maraging_steel_300_block", 64), item("gtceu:grisium_block", 64))
                .itemsOut(item("kubejs:combined_singularity_15", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
    }
}
