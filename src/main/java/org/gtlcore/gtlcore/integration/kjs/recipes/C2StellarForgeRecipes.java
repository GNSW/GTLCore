package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2StellarForgeRecipes {

    private C2StellarForgeRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
        part2(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:stellar_forge");
        recipe(type, "gtceu:exciteddtec", 200)
                .itemsIn(item("kubejs:quantum_chromodynamic_charge", 1))
                .fluidsIn(fluid("gtceu:dimensionallytranscendentexoticcatalyst", 10000))
                .fluidsOut(fluid("gtceu:exciteddtec", 10000))
                .eu(503316480)
                .data("euTier", 13)
                .data("SCTier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:cosmic_mesh_plasma", 200)
                .itemsIn(item("kubejs:quantum_chromodynamic_charge", 1), item("kubejs:highly_dense_polymer_plate", 1))
                .fluidsOut(fluid("gtceu:cosmic_mesh_plasma", 1000))
                .eu(503316480)
                .data("euTier", 13)
                .data("SCTier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:eternity_dust", 800)
                .itemsIn(item("kubejs:quantum_chromodynamic_charge", 4), item("avaritia:eternal_singularity", 1))
                .fluidsIn(fluid("gtceu:primordialmatter", 1000), fluid("gtceu:dimensionallytranscendentresidue", 1000))
                .itemsOut(item("gtceu:eternity_dust", 1))
                .fluidsOut(fluid("gtceu:temporalfluid", 1000))
                .eu(2013265920)
                .data("euTier", 14)
                .data("SCTier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:temporalfluid", 800)
                .itemsIn(item("kubejs:quantum_chromodynamic_charge", 4), item("kubejs:hypercube", 1))
                .fluidsIn(fluid("gtceu:spacetime", 1000), fluid("gtceu:dimensionallytranscendentresidue", 100))
                .fluidsOut(fluid("gtceu:temporalfluid", 500), fluid("gtceu:spatialfluid", 500))
                .eu(2013265920)
                .data("euTier", 14)
                .data("SCTier", 3.0D)
                .save(sink);
        recipe(type, "kubejs:neutron_plasma_containment_cell", 200)
                .itemsIn(item("kubejs:naquadria_charge", 1), item("kubejs:plasma_containment_cell", 1))
                .fluidsIn(fluid("gtceu:neutronium", 1000), fluid("gtceu:heavy_lepton_mixture", 1000))
                .itemsOut(item("kubejs:neutron_plasma_containment_cell", 1))
                .eu(31457280)
                .data("euTier", 11)
                .data("SCTier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:free_proton_gas", 200)
                .itemsIn(item("kubejs:naquadria_charge", 1), item("kubejs:contained_high_density_protonic_matter", 1))
                .itemsOut(item("kubejs:time_dilation_containment_unit", 1))
                .fluidsOut(fluid("gtceu:free_proton_gas", 10000))
                .eu(31457280)
                .data("euTier", 11)
                .data("SCTier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:enderium_plasma", 200)
                .itemsIn(item("kubejs:naquadria_charge", 1), item("kubejs:warped_ender_pearl", 1))
                .fluidsIn(fluid("gtceu:ender_eye", 2304),
                        fluid("gtceu:lead", 2304),
                        fluid("gtceu:bismuth", 2304),
                        fluid("gtceu:platinum", 1152),
                        fluid("gtceu:liquid_ender_air", 100000))
                .fluidsOut(fluid("gtceu:enderium_plasma", 2304))
                .eu(31457280)
                .data("euTier", 11)
                .data("SCTier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:adamantium_plasma", 200)
                .itemsIn(item("kubejs:naquadria_charge", 1), item("gtceu:bloodstone_dust", 24))
                .fluidsIn(fluid("gtceu:orichalcum", 576),
                        fluid("gtceu:tin", 1024),
                        fluid("gtceu:antimony", 864),
                        fluid("gtceu:iron", 1152),
                        fluid("gtceu:mercury", 1000))
                .fluidsOut(fluid("gtceu:adamantium_plasma", 2304))
                .eu(31457280)
                .data("euTier", 11)
                .data("SCTier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:degenerate_rhenium_plasma", 200)
                .itemsIn(item("kubejs:naquadria_charge", 1), item("gtceu:double_rhenium_plate", 5))
                .fluidsOut(fluid("gtceu:degenerate_rhenium_plasma", 10000))
                .eu(31457280)
                .data("euTier", 11)
                .data("SCTier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:infuscolium_plasma", 200)
                .itemsIn(item("kubejs:naquadria_charge", 1), item("minecraft:end_crystal", 16), item("minecraft:popped_chorus_fruit", 16))
                .fluidsIn(fluid("gtceu:adamantine", 2304), fluid("gtceu:mana", 10000))
                .fluidsOut(fluid("gtceu:infuscolium_plasma", 2304))
                .eu(31457280)
                .data("euTier", 11)
                .data("SCTier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:legendarium_plasma", 200)
                .itemsIn(item("kubejs:leptonic_charge", 1), item("kubejs:neutron_plasma_containment_cell", 1))
                .fluidsIn(fluid("gtceu:naquadriatictaranium", 576),
                        fluid("gtceu:trinium", 288),
                        fluid("gtceu:duranium", 288),
                        fluid("gtceu:tritanium", 288),
                        fluid("gtceu:orichalcum", 288),
                        fluid("gtceu:mithril", 288),
                        fluid("gtceu:adamantium", 288),
                        fluid("gtceu:adamantine", 288),
                        fluid("gtceu:vibranium", 288))
                .itemsOut(item("kubejs:plasma_containment_cell", 1))
                .fluidsOut(fluid("gtceu:legendarium_plasma", 2304))
                .eu(125829120)
                .data("euTier", 12)
                .data("SCTier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:quark_gluon_plasma", 200)
                .itemsIn(item("kubejs:leptonic_charge", 1), item("gtceu:degenerate_rhenium_dust", 10))
                .fluidsOut(fluid("gtceu:quark_gluon_plasma", 10000))
                .eu(125829120)
                .data("euTier", 12)
                .data("SCTier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:heavy_quark_degenerate_matter_plasma", 200)
                .itemsIn(item("kubejs:leptonic_charge", 1))
                .fluidsIn(fluid("gtceu:heavy_quark_enriched_mixture", 1152),
                        fluid("gtceu:flerovium", 144),
                        fluid("gtceu:oganesson", 144),
                        fluid("gtceu:hassium", 144),
                        fluid("gtceu:deuterium", 1000))
                .fluidsOut(fluid("gtceu:heavy_quark_degenerate_matter_plasma", 1152))
                .eu(125829120)
                .data("euTier", 12)
                .data("SCTier", 2.0D)
                .save(sink);
        recipe(type, "kubejs:contained_high_density_protonic_matter", 200)
                .itemsIn(item("kubejs:leptonic_charge", 1),
                        item("kubejs:time_dilation_containment_unit", 1),
                        item("kubejs:charged_triplet_neutronium_sphere", 1))
                .itemsOut(item("kubejs:contained_high_density_protonic_matter", 1))
                .eu(125829120)
                .data("euTier", 12)
                .data("SCTier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:crystalmatrix_plasma", 200)
                .itemsIn(item("kubejs:leptonic_charge", 1), item("avaritia:crystal_matrix", 1), item("kubejs:corporeal_matter", 16))
                .fluidsIn(fluid("gtceu:free_proton_gas", 20000))
                .fluidsOut(fluid("gtceu:crystalmatrix_plasma", 1000))
                .eu(125829120)
                .data("euTier", 12)
                .data("SCTier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:starmetal_plasma", 200)
                .itemsIn(item("kubejs:leptonic_charge", 1), item("kubejs:resonating_gem", 10))
                .fluidsIn(fluid("gtceu:free_proton_gas", 1000), fluid("gtceu:free_electron_gas", 1000))
                .fluidsOut(fluid("gtceu:starmetal_plasma", 1000))
                .eu(125829120)
                .data("euTier", 12)
                .data("SCTier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:high_energy_quark_gluon_plasma", 200)
                .itemsIn(item("kubejs:quantum_chromodynamic_charge", 1), item("gtceu:double_heavy_quark_degenerate_matter_plate", 10))
                .fluidsOut(fluid("gtceu:high_energy_quark_gluon_plasma", 2000))
                .eu(125829120)
                .data("euTier", 12)
                .data("SCTier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:quantumchromodynamically_confined_matter_plasma", 200)
                .itemsIn(item("kubejs:quantum_chromodynamic_charge", 1), item("kubejs:quantumchromodynamic_protective_plating", 20))
                .fluidsOut(fluid("gtceu:quantumchromodynamically_confined_matter_plasma", 2000))
                .eu(503316480)
                .data("euTier", 13)
                .data("SCTier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:dense_neutron_plasma", 200)
                .itemsIn(item("kubejs:quantum_chromodynamic_charge", 1),
                        item("gtceu:neutronium_block", 5),
                        item("gtceu:heavy_quark_degenerate_matter_block", 5))
                .fluidsIn(fluid("gtceu:periodicium", 2736), fluid("gtceu:gluons", 6000), fluid("gtceu:heavy_lepton_mixture", 6000))
                .fluidsOut(fluid("gtceu:dense_neutron_plasma", 6000))
                .eu(503316480)
                .data("euTier", 13)
                .data("SCTier", 3.0D)
                .save(sink);
        recipe(type, "kubejs:extremely_durable_plasma_cell", 200)
                .itemsIn(item("kubejs:quantum_chromodynamic_charge", 1), item("kubejs:dense_neutron_plasma_cell", 2))
                .itemsOut(item("kubejs:cosmic_neutron_plasma_cell", 1), item("kubejs:extremely_durable_plasma_cell", 1))
                .eu(503316480)
                .data("euTier", 13)
                .data("SCTier", 3.0D)
                .save(sink);
        recipe(type, "avaritia:infinity_ingot", 200)
                .itemsIn(item("kubejs:quantum_chromodynamic_charge", 1))
                .fluidsIn(fluid("gtceu:crystalmatrix", 2000), fluid("gtceu:cosmicneutronium", 1000))
                .itemsOut(item("gtceu:hot_infinity_ingot", 1))
                .fluidsOut(fluid("gtceu:infinity", 10))
                .eu(503316480)
                .data("euTier", 13)
                .data("SCTier", 3.0D)
                .save(sink);
        recipe(type, "kubejs:contained_reissner_nordstrom_singularity", 200)
                .itemsIn(item("kubejs:naquadria_charge", 1),
                        item("kubejs:time_dilation_containment_unit", 64),
                        item("kubejs:charged_triplet_neutronium_sphere", 64))
                .itemsOut(item("kubejs:contained_reissner_nordstrom_singularity", 64))
                .eu(31457280)
                .data("euTier", 11)
                .data("SCTier", 1.0D)
                .save(sink);
        recipe(type, "kubejs:contained_kerr_newmann_singularity", 200)
                .itemsIn(item("kubejs:leptonic_charge", 1), item("kubejs:contained_reissner_nordstrom_singularity", 64))
                .itemsOut(item("kubejs:contained_kerr_newmann_singularity", 1), item("kubejs:time_dilation_containment_unit", 63))
                .eu(125829120)
                .data("euTier", 12)
                .data("SCTier", 2.0D)
                .save(sink);
        recipe(type, "kubejs:contained_exotic_matter", 200)
                .itemsIn(item("kubejs:leptonic_charge", 1),
                        item("kubejs:contained_high_density_protonic_matter", 1),
                        item("gtceu:tiny_degenerate_rhenium_dust", 9))
                .itemsOut(item("kubejs:contained_exotic_matter", 1))
                .eu(125829120)
                .data("euTier", 12)
                .data("SCTier", 2.0D)
                .save(sink);
        recipe(type, "kubejs:recursively_folded_negative_space", 200)
                .itemsIn(item("kubejs:quantum_chromodynamic_charge", 1), item("kubejs:macrowormhole_generator", 2), item("kubejs:temporal_matter", 2))
                .itemsOut(item("kubejs:recursively_folded_negative_space", 1))
                .eu(503316480)
                .data("euTier", 13)
                .data("SCTier", 3.0D)
                .save(sink);
        recipe(type, "kubejs:eigenfolded_kerr_manifold", 200)
                .itemsIn(item("kubejs:quantum_chromodynamic_charge", 1),
                        item("kubejs:stabilized_wormhole_generator", 1),
                        item("kubejs:recursively_folded_negative_space", 1))
                .itemsOut(item("kubejs:eigenfolded_kerr_manifold", 1))
                .eu(503316480)
                .data("euTier", 13)
                .data("SCTier", 3.0D)
                .save(sink);
        recipe(type, "kubejs:ctc_computational_unit", 200)
                .itemsIn(item("kubejs:quantum_chromodynamic_charge", 1),
                        item("kubejs:eigenfolded_kerr_manifold", 1),
                        item("kubejs:ctc_computational_unit_container", 1))
                .itemsOut(item("kubejs:ctc_computational_unit", 1))
                .eu(503316480)
                .data("euTier", 13)
                .data("SCTier", 3.0D)
                .save(sink);
        recipe(type, "kubejs:dragon_heart", 200)
                .itemsIn(item("kubejs:naquadria_charge", 1), item("minecraft:dragon_egg", 64), item("gtceu:double_draconiumawakened_plate", 1))
                .itemsOut(item("kubejs:dragon_heart", 1))
                .eu(31457280)
                .data("euTier", 11)
                .data("SCTier", 1.0D)
                .save(sink);
    }

    private static void part2(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:stellar_forge");
        recipe(type, "kubejs:chaos_shard", 200)
                .itemsIn(item("kubejs:quantum_chromodynamic_charge", 1), item("kubejs:infused_obsidian", 1), item("minecraft:bedrock", 1))
                .fluidsIn(fluid("gtceu:radox", 1000))
                .itemsOut(item("kubejs:chaos_shard", 1))
                .eu(503316480)
                .data("euTier", 13)
                .data("SCTier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:actinium_superhydride_plasma", 200)
                .itemsIn(item("kubejs:naquadria_charge", 1), item("gtceu:atinium_hydride_dust", 36))
                .fluidsIn(fluid("gtceu:hydrogen", 81000))
                .fluidsOut(fluid("gtceu:actinium_superhydride_plasma", 36000))
                .eu(31457280)
                .data("euTier", 11)
                .data("SCTier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:astraltitanium_plasma", 200)
                .itemsIn(item("kubejs:naquadria_charge", 1))
                .fluidsIn(fluid("gtceu:force", 576),
                        fluid("gtceu:titanium", 576),
                        fluid("gtceu:cobalt", 288),
                        fluid("gtceu:copper", 288),
                        fluid("gtceu:tritium", 1000))
                .fluidsOut(fluid("gtceu:astraltitanium_plasma", 1000))
                .eu(31457280)
                .data("euTier", 11)
                .data("SCTier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:celestialtungsten_plasma", 200)
                .itemsIn(item("kubejs:naquadria_charge", 1))
                .fluidsIn(fluid("gtceu:tartarite", 576),
                        fluid("gtceu:tungsten", 576),
                        fluid("gtceu:americium", 288),
                        fluid("gtceu:titan_precision_steel", 144),
                        fluid("gtceu:astraltitanium", 144),
                        fluid("gtceu:xenon", 1000))
                .fluidsOut(fluid("gtceu:celestialtungsten_plasma", 1000))
                .eu(31457280)
                .data("euTier", 11)
                .data("SCTier", 1.0D)
                .save(sink);
    }
}
