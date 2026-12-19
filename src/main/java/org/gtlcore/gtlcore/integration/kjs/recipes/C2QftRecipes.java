package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2QftRecipes {

    private C2QftRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:qft");
        recipe(type, "gtceu:radox", 8000)
                .itemsIn(item("gtceu:molybdenum_trioxide_dust", 16),
                        item("gtceu:chromium_trioxide_dust", 16),
                        item("gtceu:phosphorus_pentoxide_dust", 14),
                        item("gtceu:cubic_zirconia_dust", 12),
                        item("gtceu:germanium_dioxide_dust", 12),
                        item("gtceu:silicon_dioxide_dust", 12),
                        item("gtceu:arsenic_trioxide_dust", 10),
                        item("gtceu:antimony_trioxide_dust", 10),
                        item("gtceu:boron_trioxide_dust", 10),
                        item("gtceu:zincite_dust", 8),
                        item("gtceu:magnesia_dust", 8),
                        item("gtceu:cobalt_oxide_dust", 8),
                        item("gtceu:massicot_dust", 8),
                        item("gtceu:cupric_oxide_dust", 8),
                        item("gtceu:potash_dust", 6),
                        item("gtceu:silver_oxide_dust", 6),
                        item("gtceu:sodium_oxide_dust", 6),
                        item("gtceu:rare_earth_oxide_dust", 4))
                .fluidsIn(fluid("gtceu:radox_gas", 21600), fluid("gtceu:oxygen_plasma", 75000), fluid("gtceu:titanium_50_tetrachloride", 1000))
                .fluidsOut(fluid("gtceu:radox", 10800))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:spacetime_single_wire", 400)
                .itemsIn(catalyst(item("gtceu:spacetime_nanoswarm", 1)),
                        catalyst(item("gtceu:transcendentmetal_nanoswarm", 1)),
                        item("gtceu:infinity_single_wire", 1))
                .fluidsIn(fluid("gtceu:spacetime", 100), fluid("gtceu:rhugnor", 100))
                .itemsOut(item("gtceu:spacetime_single_wire", 1))
                .eu(32212254720L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:spacetime_double_wire", 800)
                .itemsIn(catalyst(item("gtceu:spacetime_nanoswarm", 4)),
                        catalyst(item("gtceu:transcendentmetal_nanoswarm", 4)),
                        item("gtceu:spacetime_single_wire", 2))
                .fluidsIn(fluid("gtceu:rhugnor", 200))
                .itemsOut(item("gtceu:spacetime_double_wire", 1))
                .eu(32212254720L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:spacetime_quadruple_wire", 1600)
                .itemsIn(catalyst(item("gtceu:spacetime_nanoswarm", 8)),
                        catalyst(item("gtceu:transcendentmetal_nanoswarm", 8)),
                        item("gtceu:spacetime_double_wire", 2))
                .fluidsIn(fluid("gtceu:rhugnor", 400))
                .itemsOut(item("gtceu:spacetime_quadruple_wire", 1))
                .eu(32212254720L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:spacetime_octal_wire", 3200)
                .itemsIn(catalyst(item("gtceu:spacetime_nanoswarm", 16)),
                        catalyst(item("gtceu:transcendentmetal_nanoswarm", 16)),
                        item("gtceu:spacetime_quadruple_wire", 2))
                .fluidsIn(fluid("gtceu:rhugnor", 800))
                .itemsOut(item("gtceu:spacetime_octal_wire", 1))
                .eu(32212254720L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:spacetime_hex_wire", 6400)
                .itemsIn(catalyst(item("gtceu:spacetime_nanoswarm", 32)),
                        catalyst(item("gtceu:transcendentmetal_nanoswarm", 32)),
                        item("gtceu:spacetime_octal_wire", 2))
                .fluidsIn(fluid("gtceu:rhugnor", 1600))
                .itemsOut(item("gtceu:spacetime_hex_wire", 1))
                .eu(32212254720L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "avaritia:eternal_singularity", 200)
                .itemsIn(catalyst(item("avaritia:infinity_catalyst", 1)),
                        item("gtceu:neutronium_block", 64),
                        item("kubejs:combined_singularity_0", 1),
                        item("kubejs:combined_singularity_1", 1),
                        item("kubejs:combined_singularity_2", 1),
                        item("kubejs:combined_singularity_3", 1),
                        item("kubejs:combined_singularity_4", 1),
                        item("kubejs:combined_singularity_5", 1),
                        item("kubejs:combined_singularity_6", 1),
                        item("kubejs:combined_singularity_7", 1),
                        item("kubejs:combined_singularity_8", 1),
                        item("kubejs:combined_singularity_9", 1),
                        item("kubejs:combined_singularity_10", 1),
                        item("kubejs:combined_singularity_11", 1),
                        item("kubejs:combined_singularity_12", 1),
                        item("kubejs:combined_singularity_13", 1),
                        item("kubejs:combined_singularity_14", 1),
                        item("kubejs:combined_singularity_15", 1))
                .fluidsIn(fluid("gtceu:draconiumawakened", 1000),
                        fluid("gtceu:cosmicneutronium", 1000),
                        fluid("gtceu:dimensionallytranscendentstellarcatalyst", 1000))
                .itemsOut(item("avaritia:eternal_singularity", 1))
                .eu(32212254720L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "avaritia:eternal_singularity_1", 200)
                .itemsIn(catalyst(item("kubejs:eternity_catalyst", 1)),
                        item("gtceu:neutronium_block", 64),
                        item("kubejs:combined_singularity_0", 1),
                        item("kubejs:combined_singularity_1", 1),
                        item("kubejs:combined_singularity_2", 1),
                        item("kubejs:combined_singularity_3", 1),
                        item("kubejs:combined_singularity_4", 1),
                        item("kubejs:combined_singularity_5", 1),
                        item("kubejs:combined_singularity_6", 1),
                        item("kubejs:combined_singularity_7", 1),
                        item("kubejs:combined_singularity_8", 1),
                        item("kubejs:combined_singularity_9", 1),
                        item("kubejs:combined_singularity_10", 1),
                        item("kubejs:combined_singularity_11", 1),
                        item("kubejs:combined_singularity_12", 1),
                        item("kubejs:combined_singularity_13", 1),
                        item("kubejs:combined_singularity_14", 1),
                        item("kubejs:combined_singularity_15", 1))
                .fluidsIn(fluid("gtceu:cosmicneutronium", 1000), fluid("gtceu:exciteddtec", 1000), fluid("gtceu:spatialfluid", 1000))
                .itemsOut(item("avaritia:eternal_singularity", 16))
                .eu(32212254720L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:spatialfluid", 600)
                .itemsIn(catalyst(item("kubejs:hypercube", 1)), catalyst(item("kubejs:quantum_anomaly", 1)), item("gtceu:cosmicneutronium_plate", 16))
                .fluidsIn(fluid("gtceu:temporalfluid", 10000), fluid("gtceu:exciteddtsc", 10000))
                .fluidsOut(fluid("gtceu:spatialfluid", 10000))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:quantum_anomaly", 400)
                .itemsIn(chance(item("gtceu:draconium_nanoswarm", 1), 100, 10000, 0), item("kubejs:entangled_singularity", 1))
                .fluidsIn(fluid("gtceu:duranium", 144), fluid("gtceu:exciteddtec", 100))
                .itemsOut(chance(item("kubejs:quantum_anomaly", 1), 1000, 10000, 0))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:radox_gas", 400)
                .itemsIn(catalyst(item("kubejs:quantum_anomaly", 1)), item("kubejs:variation_wood", 64))
                .fluidsIn(fluid("gtceu:xenoxene", 10000), fluid("gtceu:unknowwater", 90000), fluid("gtceu:temporalfluid", 100))
                .fluidsOut(fluid("gtceu:radox_gas", 100000))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:grade_8_purified_water", 20)
                .itemsIn(catalyst(circuit(1)))
                .fluidsIn(fluid("minecraft:water", 8000))
                .fluidsOut(fluid("gtceu:grade_8_purified_water", 1000))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:grade_16_purified_water", 20)
                .itemsIn(catalyst(circuit(2)))
                .fluidsIn(fluid("minecraft:water", 16000))
                .fluidsOut(fluid("gtceu:grade_16_purified_water", 1000))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:hyper_stable_self_healing_adhesive", 20)
                .itemsIn(chance(item("gtceu:uruium_nanoswarm", 1), 500, 10000, 0),
                        item("gtceu:activated_carbon_dust", 64),
                        item("gtceu:bismuth_dust", 64))
                .fluidsIn(fluid("gtceu:oxygen", 20000), fluid("gtceu:hydrogen", 20000))
                .itemsOut(chance(item("kubejs:hyper_stable_self_healing_adhesive", 1), 2000, 10000, 0))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:black_body_naquadria_supersolid", 20)
                .itemsIn(chance(item("gtceu:uruium_nanoswarm", 1), 500, 10000, 0), item("gtceu:naquadria_dust", 64), item("gtceu:magnesium_dust", 64))
                .fluidsIn(fluid("gtceu:phosphoric_acid", 20000), fluid("gtceu:sulfuric_acid", 20000))
                .itemsOut(chance(item("kubejs:black_body_naquadria_supersolid", 1), 2000, 10000, 0))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:fullerene_polymer_matrix_pulp_dust", 400)
                .itemsIn(catalyst(item("gtceu:starmetal_nanoswarm", 1)), item("gtceu:fullerene_dust", 16), item("gtceu:palladium_dust", 8))
                .fluidsIn(fluid("gtceu:nitrogen", 15000), fluid("gtceu:hydrogen", 73000), fluid("gtceu:oxygen", 13000))
                .itemsOut(item("gtceu:fullerene_polymer_matrix_pulp_dust", 16))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:taranium_dust", 1600)
                .itemsIn(catalyst(item("avaritia:infinity_catalyst", 1)),
                        item("gtceu:bedrock_dust", 176),
                        item("gtceu:carbon_dust", 64),
                        item("gtceu:deepslate_dust", 640))
                .fluidsIn(fluid("gtceu:helium", 37000), fluid("gtceu:hydrogen", 73000), fluid("gtceu:xenon", 3000))
                .itemsOut(item("gtceu:taranium_dust", 64))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:timepiece", 200)
                .itemsIn(catalyst(item("gtceu:white_dwarf_mtter_nanoswarm", 1)),
                        catalyst(item("gtceu:black_dwarf_mtter_nanoswarm", 1)),
                        chance(item("gtceu:spacetime_hex_wire", 1), 1, 10000, 0))
                .fluidsIn(fluid("gtceu:cosmic_element", 100))
                .itemsOut(chance(item("kubejs:timepiece", 1), 2500, 10000, 0))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:cosmic_ingot", 200)
                .itemsIn(catalyst(item("gtceu:cosmicneutronium_nanoswarm", 1)),
                        chance(item("kubejs:cosmic_singularity", 1), 1000, 10000, 0),
                        item("kubejs:hypercube", 1),
                        item("avaritia:infinity_ingot", 1))
                .fluidsIn(fluid("gtceu:white_dwarf_mtter", 576), fluid("gtceu:black_dwarf_mtter", 576), fluid("gtceu:primordialmatter", 500))
                .itemsOut(item("gtceu:cosmic_ingot", 1))
                .eu(128849018880L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:magmatter", 800)
                .itemsIn(catalyst(item("kubejs:spacetime_catalyst", 1)), item("gtceu:attuned_tengam_block", 1))
                .fluidsIn(fluid("gtceu:chaos", 1000), fluid("gtceu:spatialfluid", 1000), fluid("gtceu:exciteddtsc", 1000))
                .fluidsOut(fluid("gtceu:magmatter", 1000))
                .eu(32212254720L)
                .data("euTier", 14)
                .save(sink);
    }
}
