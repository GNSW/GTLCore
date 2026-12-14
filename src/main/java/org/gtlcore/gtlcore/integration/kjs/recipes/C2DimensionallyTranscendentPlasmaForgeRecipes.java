package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2DimensionallyTranscendentPlasmaForgeRecipes {

    private C2DimensionallyTranscendentPlasmaForgeRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:dimensionally_transcendent_plasma_forge");
        recipe(type, "kubejs:hypercube", 2400)
                .itemsIn(item("gtceu:cosmicneutronium_rod", 12), item("gtceu:celestialtungsten_rod", 24))
                .fluidsIn(fluid("gtceu:exciteddtec", 1000))
                .itemsOut(item("kubejs:hypercube", 1))
                .fluidsOut(fluid("gtceu:dimensionallytranscendentresidue", 100))
                .eu(2013265920)
                .data("euTier", 14)
                .data("ebf_temp", 30000)
                .save(sink);
        recipe(type, "gtceu:chaos_plasma", 1600)
                .itemsIn(item("kubejs:chaos_shard", 1))
                .fluidsIn(fluid("gtceu:dimensionallytranscendentresplendentcatalyst", 1000), fluid("gtceu:cosmic_mesh_plasma", 1000))
                .fluidsOut(fluid("gtceu:chaos_plasma", 1000), fluid("gtceu:dimensionallytranscendentresidue", 100))
                .eu(2013265920)
                .data("euTier", 14)
                .data("ebf_temp", 32000)
                .save(sink);
        recipe(type, "avaritia:infinity_catalyst", 4800)
                .itemsIn(item("kubejs:contained_exotic_matter", 64), item("kubejs:essentia_matter", 64))
                .fluidsIn(fluid("gtceu:infinity", 1000), fluid("gtceu:high_energy_quark_gluon_plasma", 100000))
                .itemsOut(item("avaritia:infinity_catalyst", 1), item("kubejs:time_dilation_containment_unit", 64))
                .fluidsOut(fluid("gtceu:dimensionallytranscendentresidue", 100))
                .eu(2013265920)
                .data("euTier", 14)
                .data("ebf_temp", 32000)
                .save(sink);
        recipe(type, "gtceu:transcendentmetal", 3200)
                .itemsIn(catalyst(item("kubejs:spacetime_catalyst", 1)), item("kubejs:hypercube", 1))
                .fluidsIn(fluid("gtceu:spacetime", 100), fluid("gtceu:tennessine", 144))
                .fluidsOut(fluid("gtceu:transcendentmetal", 144), fluid("gtceu:dimensionallytranscendentresidue", 100))
                .eu(2013265920)
                .data("euTier", 14)
                .data("ebf_temp", 36000)
                .save(sink);
        recipe(type, "kubejs:cosmic_neutron_plasma_cell", 800)
                .itemsIn(catalyst(item("avaritia:infinity_catalyst", 1)), item("kubejs:extremely_durable_plasma_cell", 5))
                .fluidsIn(fluid("gtceu:uu_matter", 1000000), fluid("gtceu:dense_neutron_plasma", 1000))
                .itemsOut(item("kubejs:cosmic_neutron_plasma_cell", 5))
                .fluidsOut(fluid("gtceu:dimensionallytranscendentresidue", 100))
                .eu(2013265920)
                .data("euTier", 14)
                .data("ebf_temp", 28000)
                .save(sink);
        recipe(type, "gtceu:crystalmatrix_plasma", 800)
                .itemsIn(catalyst(item("avaritia:infinity_catalyst", 1)), item("avaritia:crystal_matrix", 1))
                .fluidsIn(fluid("gtceu:uu_matter", 1000000), fluid("gtceu:free_proton_gas", 20000))
                .fluidsOut(fluid("gtceu:crystalmatrix_plasma", 10000), fluid("gtceu:dimensionallytranscendentresidue", 100))
                .eu(2013265920)
                .data("euTier", 14)
                .data("ebf_temp", 28000)
                .save(sink);
        recipe(type, "kubejs:infinity", 1600)
                .itemsIn(catalyst(item("kubejs:spacetime_catalyst", 1)))
                .fluidsIn(fluid("gtceu:crystalmatrix_plasma", 10000), fluid("gtceu:cosmicneutronium", 5000))
                .fluidsOut(fluid("gtceu:infinity", 1000), fluid("gtceu:dimensionallytranscendentresidue", 100))
                .eu(8053063680L)
                .data("euTier", 14)
                .data("ebf_temp", 32000)
                .save(sink);
        recipe(type, "gtceu:dimensionallytranscendentresidue", 400)
                .fluidsIn(fluid("gtceu:dimensionallytranscendentcrudecatalyst", 100), fluid("gtceu:raw_star_matter_plasma", 100))
                .fluidsOut(fluid("gtceu:dimensionallytranscendentresidue", 100))
                .eu(2013265920)
                .data("euTier", 14)
                .data("ebf_temp", 36000)
                .save(sink);
        recipe(type, "gtceu:spacetime_ingot", 6400)
                .itemsIn(catalyst(item("kubejs:ingot_field_shape", 8)), catalyst(item("gtlcore:spacetimebendingcore", 64)))
                .fluidsIn(fluid("gtceu:spacetime", 1000), fluid("gtceu:raw_star_matter_plasma", 1000))
                .itemsOut(item("gtceu:spacetime_ingot", 8))
                .fluidsOut(fluid("gtceu:dimensionallytranscendentresidue", 100))
                .eu(2013265920)
                .data("euTier", 14)
                .data("ebf_temp", 62000)
                .save(sink);
        recipe(type, "gtceu:spacetime", 1600)
                .itemsIn(catalyst(item("kubejs:spacetime_catalyst", 1)))
                .fluidsIn(fluid("gtceu:infinity", 100), fluid("gtceu:hypogen", 100))
                .fluidsOut(fluid("gtceu:spacetime", 200), fluid("gtceu:dimensionallytranscendentresidue", 100))
                .eu(8053063680L)
                .data("euTier", 14)
                .data("ebf_temp", 36000)
                .save(sink);
        recipe(type, "gtceu:magnetohydrodynamicallyconstrainedstarmatter", 25600)
                .itemsIn(catalyst(item("kubejs:eternity_catalyst", 1)), item("gtceu:eternity_nanoswarm", 1))
                .fluidsIn(fluid("gtceu:raw_star_matter_plasma", 400000), fluid("gtceu:exciteddtsc", 100000))
                .fluidsOut(fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 400000), fluid("gtceu:dimensionallytranscendentresidue", 100))
                .eu(2061584302080L)
                .data("euTier", 14)
                .data("ebf_temp", 81000)
                .save(sink);
        recipe(type, "gtceu:dense_neutron_plasma", 800)
                .itemsIn(catalyst(item("avaritia:infinity_catalyst", 1)), item("kubejs:neutron_plasma_containment_cell", 1))
                .fluidsIn(fluid("gtceu:heavy_quark_degenerate_matter_plasma", 10000), fluid("gtceu:periodicium", 1000))
                .itemsOut(item("kubejs:plasma_containment_cell", 1))
                .fluidsOut(fluid("gtceu:dense_neutron_plasma", 10000), fluid("gtceu:dimensionallytranscendentresidue", 100))
                .eu(2013265920)
                .data("euTier", 14)
                .data("ebf_temp", 26000)
                .save(sink);
        recipe(type, "gtceu:eternity", 4800)
                .itemsIn(catalyst(item("kubejs:eternity_catalyst", 1)), item("avaritia:eternal_singularity", 1))
                .fluidsIn(fluid("gtceu:primordialmatter", 1000), fluid("gtceu:raw_star_matter_plasma", 9000))
                .fluidsOut(fluid("gtceu:eternity", 10000), fluid("gtceu:dimensionallytranscendentresidue", 100))
                .eu(32212254720L)
                .data("euTier", 14)
                .data("ebf_temp", 56000)
                .save(sink);
        recipe(type, "gtceu:rhugnor", 3600)
                .itemsIn(catalyst(item("avaritia:infinity_catalyst", 1)), item("gtceu:energy_crystal", 64))
                .fluidsIn(fluid("gtceu:infinity", 10000), fluid("gtceu:quantum", 10000))
                .fluidsOut(fluid("gtceu:rhugnor", 10000), fluid("gtceu:dimensionallytranscendentresidue", 100))
                .eu(8053063680L)
                .data("euTier", 14)
                .data("ebf_temp", 36000)
                .save(sink);
        recipe(type, "gtceu:hypogen", 1200)
                .itemsIn(catalyst(item("avaritia:infinity_catalyst", 1)), item("gtceu:quantumchromodynamically_confined_matter_block", 1))
                .fluidsIn(fluid("gtceu:rhugnor", 10000), fluid("gtceu:dragon_blood", 10000))
                .fluidsOut(fluid("gtceu:hypogen", 10000), fluid("gtceu:dimensionallytranscendentresidue", 100))
                .eu(2013265920)
                .data("euTier", 14)
                .data("ebf_temp", 26000)
                .save(sink);
        recipe(type, "kubejs:hypercube_1", 6400)
                .itemsIn(item("gtceu:transcendentmetal_rod", 16), item("kubejs:quantum_anomaly", 1))
                .fluidsIn(fluid("gtceu:exciteddtec", 1000), fluid("gtceu:spatialfluid", 1000))
                .itemsOut(item("kubejs:hypercube", 64))
                .fluidsOut(fluid("gtceu:dimensionallytranscendentresidue", 100))
                .eu(32212254720L)
                .data("euTier", 14)
                .data("ebf_temp", 62000)
                .save(sink);
        recipe(type, "gtlcore:infinity_glass", 1600)
                .itemsIn(item("kubejs:black_body_naquadria_supersolid", 1), item("gtceu:infinity_dust", 2))
                .fluidsIn(fluid("gtceu:dimensionallytranscendentexoticcatalyst", 1000), fluid("gtceu:woods_glass", 9216))
                .itemsOut(item("gtlcore:infinity_glass", 1))
                .eu(8246337208320L)
                .data("euTier", 14)
                .data("ebf_temp", 88000)
                .save(sink);
        recipe(type, "gtlcore:create_casing", 3200)
                .itemsIn(item("gtceu:eternity_frame", 1), item("kubejs:command_block_core", 1))
                .fluidsIn(fluid("gtceu:exciteddtsc", 1000), fluid("gtceu:primordialmatter", 1000))
                .itemsOut(item("gtlcore:create_casing", 1))
                .eu(32985348833280L)
                .data("euTier", 14)
                .data("ebf_temp", 96000)
                .save(sink);
    }
}
