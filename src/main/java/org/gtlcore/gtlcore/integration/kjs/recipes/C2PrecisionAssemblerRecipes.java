package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2PrecisionAssemblerRecipes {

    private C2PrecisionAssemblerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
        part2(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:precision_assembler");
        recipe(type, "kubejs:annihilation_constrainer", 800)
                .itemsIn(item("kubejs:hypercube", 1),
                        item("kubejs:contained_reissner_nordstrom_singularity", 8),
                        tag("gtceu:circuits/uxv", 4),
                        item("gtceu:cosmicneutronium_foil", 16))
                .fluidsIn(fluid("gtceu:cinobite", 1152), fluid("gtceu:neutronium_doped_nanotubes", 2000))
                .itemsOut(item("kubejs:annihilation_constrainer", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:neutronium_antimatter_fuel_rod", 2000)
                .itemsIn(item("kubejs:pellet_antimatter", 64), item("kubejs:annihilation_constrainer", 1))
                .fluidsIn(fluid("gtceu:liquid_hydrogen", 200000), fluid("gtceu:zylon", 100), fluid("gtceu:neutronium", 100))
                .itemsOut(item("kubejs:neutronium_antimatter_fuel_rod", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:draconium_antimatter_fuel_rod", 2000)
                .itemsIn(item("kubejs:pellet_antimatter", 64), item("kubejs:pellet_antimatter", 64), item("kubejs:annihilation_constrainer", 1))
                .fluidsIn(fluid("gtceu:liquid_hydrogen", 200000), fluid("gtceu:fullerene_polymer_matrix_pulp", 100), fluid("gtceu:draconium", 100))
                .itemsOut(item("kubejs:draconium_antimatter_fuel_rod", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:cosmicneutronium_antimatter_fuel_rod", 2000)
                .itemsIn(item("kubejs:pellet_antimatter", 64),
                        item("kubejs:pellet_antimatter", 64),
                        item("kubejs:pellet_antimatter", 64),
                        item("kubejs:annihilation_constrainer", 1))
                .fluidsIn(fluid("gtceu:liquid_hydrogen", 200000), fluid("gtceu:radox", 100), fluid("gtceu:cosmicneutronium", 100))
                .itemsOut(item("kubejs:cosmicneutronium_antimatter_fuel_rod", 1))
                .eu(503316480)
                .data("euTier", 13)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:infinity_antimatter_fuel_rod", 2000)
                .itemsIn(item("kubejs:pellet_antimatter", 64),
                        item("kubejs:pellet_antimatter", 64),
                        item("kubejs:pellet_antimatter", 64),
                        item("kubejs:annihilation_constrainer", 1))
                .fluidsIn(fluid("gtceu:liquid_hydrogen", 200000),
                        fluid("gtceu:heavy_quark_degenerate_matter_plasma", 1000),
                        fluid("gtceu:liquid_cosmic_mesh", 100),
                        fluid("gtceu:infinity", 100))
                .itemsOut(item("kubejs:infinity_antimatter_fuel_rod", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:reinforced_echo_shard", 200)
                .itemsIn(item("gtceu:echo_shard_plate", 4),
                        item("kubejs:echobone", 4),
                        item("minecraft:netherite_scrap", 2),
                        item("gtceu:double_echoite_plate", 1))
                .fluidsIn(fluid("gtceu:liquid_hydrogen", 8000), fluid("gtceu:echoite_plasma", 1000))
                .itemsOut(item("kubejs:reinforced_echo_shard", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:optical_soc", 400)
                .itemsIn(item("kubejs:optical_soc_containment_housing", 1),
                        item("kubejs:optical_slice", 1),
                        item("gtceu:gold_bolt", 8),
                        item("gtceu:fine_zinc_wire", 8))
                .fluidsIn(fluid("gtceu:lumiium", 144),
                        fluid("gtceu:mutated_living_solder", 144),
                        fluid("gtceu:soldering_alloy", 288),
                        fluid("gtceu:helium", 100))
                .itemsOut(item("kubejs:optical_soc", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:x_ray_laser", 320)
                .itemsIn(item("kubejs:x_ray_waveguide", 1),
                        item("gtlcore:microfocus_x_ray_tube", 1),
                        item("gtceu:exquisite_jasper_gem", 1),
                        item("kubejs:x_ray_mirror_plate", 1))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 144),
                        fluid("gtceu:soldering_alloy", 288),
                        fluid("gtceu:iridium", 144),
                        fluid("gtceu:californium_cyclopentadienide", 10))
                .itemsOut(item("kubejs:x_ray_laser", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:rydberg_spinorial_assembly", 560)
                .itemsIn(item("kubejs:cryogenic_interface", 1),
                        item("kubejs:rotating_transparent_surface", 1),
                        item("kubejs:exotic_chip", 1),
                        item("kubejs:x_ray_waveguide", 1))
                .fluidsIn(catalyst(fluid("gtceu:xenon", 10)),
                        fluid("gtceu:quantum_dots", 10),
                        fluid("gtceu:zylon", 144),
                        fluid("gtceu:liquid_hydrogen", 10))
                .itemsOut(item("kubejs:rydberg_spinorial_assembly", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:lithography_mask", 1200)
                .itemsIn(item("gtceu:fine_borosilicate_glass_wire", 64), item("gtceu:polytetrafluoroethylene_foil", 16))
                .fluidsIn(fluid("gtceu:polyethylene", 288),
                        fluid("gtceu:polytetrafluoroethylene", 288),
                        fluid("gtceu:polycaprolactam", 288),
                        fluid("gtceu:polyvinyl_butyral", 288))
                .itemsOut(item("kubejs:lithography_mask", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "sterile_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:cosmic_processing_unit_core", 3500)
                .itemsIn(item("gtceu:fine_heavy_quark_degenerate_matter_wire", 6),
                        item("kubejs:cosmic_soc", 4),
                        item("gtceu:degenerate_rhenium_plate", 3),
                        item("kubejs:empty_laser_cooling_container", 1))
                .fluidsIn(fluid("gtceu:cosmic_computing_mixture", 1000),
                        fluid("gtceu:cosmic_superconductor", 1000),
                        fluid("gtceu:fullerene_polymer_matrix_pulp", 288),
                        fluid("gtceu:quantum_dots", 100))
                .itemsOut(item("kubejs:cosmic_processing_unit_core", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:topological_manipulator_unit", 1800)
                .itemsIn(item("kubejs:quantumchromodynamic_protective_plating", 2),
                        item("kubejs:contained_kerr_newmann_singularity", 1),
                        item("kubejs:microwormhole_generator", 1),
                        item("gtceu:uhv_field_generator", 1))
                .fluidsIn(fluid("gtceu:antineutron", 10),
                        fluid("gtceu:neutronium", 144),
                        fluid("gtceu:arceusalloy2b", 144),
                        fluid("gtceu:nitrogen", 10000))
                .itemsOut(item("kubejs:topological_manipulator_unit", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:ctc_guidance_unit", 1600)
                .itemsIn(item("kubejs:cosmic_ram_chip", 64),
                        item("kubejs:supracausal_processing_core", 1),
                        item("gtceu:data_module", 1),
                        item("kubejs:nuclear_clock", 1))
                .fluidsIn(fluid("gtceu:arceusalloy2b", 1296),
                        fluid("gtceu:super_mutated_living_solder", 1296),
                        fluid("gtceu:trinium_titanium", 1296),
                        fluid("gtceu:vibranium", 1296))
                .itemsOut(item("kubejs:ctc_guidance_unit", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:bioware_boule", 600)
                .itemsIn(item("gtceu:neutronium_wafer", 1),
                        item("kubejs:biological_cells", 16),
                        item("gtceu:small_actinium_dust", 1),
                        item("gtceu:small_strontium_dust", 1))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000), fluid("gtceu:lubricant", 1000), fluid("gtceu:nitrogen", 10000))
                .itemsOut(item("kubejs:bioware_boule", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "sterile_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:machine_casing_grinding_head", 1600)
                .itemsIn(item("gtceu:europium_frame", 1),
                        item("kubejs:reinforced_echo_shard", 8),
                        item("gtceu:tungsten_grinding_head", 6),
                        item("gtceu:double_hsse_plate", 36))
                .fluidsIn(fluid("gtceu:annealed_copper", 1440),
                        fluid("gtceu:invar", 1440),
                        fluid("gtceu:nickel_zinc_ferrite", 1440),
                        fluid("gtceu:osmiridium", 1440))
                .itemsOut(item("kubejs:machine_casing_grinding_head", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:bedrock_drill", 1600)
                .itemsIn(item("kubejs:reinforced_echo_shard", 1),
                        item("minecraft:bedrock", 1),
                        item("gtceu:neutronium_buzz_saw_blade", 1),
                        item("gtceu:double_neutronium_plate", 4))
                .fluidsIn(fluid("gtceu:rhodium", 576), fluid("gtceu:hastelloy_x", 576), fluid("gtceu:hsss", 576), fluid("gtceu:hsse", 576))
                .itemsOut(item("kubejs:bedrock_drill", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtlcore:power_core", 2400)
                .itemsIn(item("gtlcore:power_module", 4),
                        item("gtceu:uv_field_generator", 8),
                        item("gtceu:gravitation_engine_unit", 64),
                        item("gtceu:double_naquadria_plate", 16))
                .fluidsIn(fluid("gtceu:rhodium", 2880),
                        fluid("gtceu:americium", 2880),
                        fluid("gtceu:enriched_naquadah", 2880),
                        fluid("gtceu:trinium", 2880))
                .itemsOut(item("gtlcore:power_core", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:dyson_swarm_module", 800)
                .itemsIn(item("gtceu:enriched_naquadah_frame", 16),
                        item("gtceu:solar_panel", 64),
                        item("gtceu:uev_sensor", 1),
                        item("gtceu:uev_emitter", 1))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 20000),
                        fluid("kubejs:gelid_cryotheum", 20000),
                        fluid("gtceu:neutronium", 18432),
                        fluid("gtceu:orichalcum", 18432))
                .itemsOut(item("kubejs:dyson_swarm_module", 64))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:dyson_control_casing", 400)
                .itemsIn(item("gtceu:uiv_machine_hull", 1),
                        item("kubejs:exotic_processing_core", 1),
                        tag("gtceu:circuits/uiv", 1),
                        item("gtceu:high_performance_computation_array", 1))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 576),
                        fluid("gtceu:pcb_coolant", 2000),
                        fluid("gtceu:ruthenium", 2304),
                        fluid("gtceu:naquadah", 1296))
                .itemsOut(item("kubejs:dyson_control_casing", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:dyson_receiver_casing", 400)
                .itemsIn(item("gtceu:uiv_charger_4x", 1),
                        item("kubejs:pm_chip", 2),
                        item("kubejs:uiv_voltage_coil", 4),
                        item("gtceu:echoite_quadruple_wire", 1))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1296),
                        fluid("kubejs:gelid_cryotheum", 576),
                        fluid("gtceu:echo_shard", 2304),
                        fluid("gtceu:infuscolium", 1296))
                .itemsOut(item("kubejs:dyson_receiver_casing", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:hui_circuit_2", 200)
                .itemsIn(item("kubejs:hui_circuit_1", 1),
                        item("gtceu:blue_topaz_plate", 8),
                        item("gtceu:nand_memory_chip", 16),
                        item("gtceu:platinum_single_wire", 8))
                .fluidsIn(fluid("gtceu:polyethylene", 288),
                        fluid("gtceu:vanadium", 288),
                        fluid("gtceu:bronze", 144),
                        fluid("gtceu:annealed_copper", 144))
                .itemsOut(item("kubejs:hui_circuit_2", 1))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:hui_circuit_3", 200)
                .itemsIn(item("kubejs:hui_circuit_2", 1),
                        item("gtceu:sodalite_plate", 8),
                        item("gtceu:raw_crystal_chip", 1),
                        item("gtceu:niobium_titanium_single_wire", 8))
                .fluidsIn(fluid("gtceu:polyvinyl_chloride", 288),
                        fluid("gtceu:yttrium", 288),
                        fluid("gtceu:black_steel", 144),
                        fluid("gtceu:eglin_steel", 144))
                .itemsOut(item("kubejs:hui_circuit_3", 1))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:hui_circuit_4", 200)
                .itemsIn(item("kubejs:hui_circuit_3", 1),
                        item("gtceu:red_garnet_plate", 8),
                        item("gtceu:qbit_cpu_chip", 16),
                        item("gtceu:vanadium_gallium_single_wire", 8))
                .fluidsIn(fluid("gtceu:polytetrafluoroethylene", 288),
                        fluid("gtceu:lutetium", 288),
                        fluid("gtceu:tantalloy_61", 144),
                        fluid("gtceu:hastelloy_n", 144))
                .itemsOut(item("kubejs:hui_circuit_4", 1))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:hui_circuit_5", 200)
                .itemsIn(item("kubejs:hui_circuit_4", 1),
                        item("gtceu:opal_plate", 8),
                        item("gtceu:neuro_processing_unit", 1),
                        item("gtceu:yttrium_barium_cuprate_single_wire", 8))
                .fluidsIn(fluid("gtceu:polybenzimidazole", 288),
                        fluid("gtceu:cerium", 288),
                        fluid("gtceu:indalloy_140", 144),
                        fluid("gtceu:lafium", 144))
                .itemsOut(item("kubejs:hui_circuit_5", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtlcore:improved_superconductor_coil", 200)
                .itemsIn(item("gtceu:superconducting_coil", 1), item("kubejs:special_ceramics", 2), item("kubejs:hui_circuit_1", 1))
                .fluidsIn(fluid("gtceu:mar_m_200_steel", 1152), fluid("gtceu:europium", 144))
                .itemsOut(item("gtlcore:improved_superconductor_coil", 1))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtlcore:compressed_fusion_coil", 200)
                .itemsIn(item("gtceu:fusion_coil", 1), item("kubejs:inverter", 1), item("kubejs:hui_circuit_2", 1))
                .fluidsIn(fluid("gtceu:tanmolyium", 1152), fluid("gtceu:americium", 144))
                .itemsOut(item("gtlcore:compressed_fusion_coil", 1))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtlcore:advanced_compressed_fusion_coil", 200)
                .itemsIn(item("gtlcore:compressed_fusion_coil", 1), item("gtceu:quantum_star", 1), item("kubejs:hui_circuit_3", 1))
                .fluidsIn(fluid("gtceu:artherium_sn", 1152), fluid("gtceu:mithril", 144))
                .itemsOut(item("gtlcore:advanced_compressed_fusion_coil", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtlcore:compressed_fusion_coil_mk2_prototype", 200)
                .itemsIn(item("gtlcore:advanced_fusion_coil", 1), item("gtceu:gravi_star", 1), item("kubejs:hui_circuit_4", 1))
                .fluidsIn(fluid("gtceu:dalisenite", 1152), fluid("gtceu:bohrium", 144))
                .itemsOut(item("gtlcore:compressed_fusion_coil_mk2_prototype", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
    }

    private static void part2(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:precision_assembler");
        recipe(type, "gtlcore:compressed_fusion_coil_mk2", 200)
                .itemsIn(item("gtlcore:fusion_coil_mk2", 1), item("kubejs:unstable_star", 1), item("kubejs:hui_circuit_5", 1))
                .fluidsIn(fluid("gtceu:cinobite", 1152), fluid("gtceu:vibranium", 144))
                .itemsOut(item("gtlcore:compressed_fusion_coil_mk2", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:luv_compressed_fusion_reactor", 400)
                .itemsIn(item("gtceu:luv_fusion_reactor", 1),
                        item("gtlcore:improved_superconductor_coil", 1),
                        item("kubejs:hui_circuit_1", 16),
                        item("gtceu:double_osmiridium_plate", 16))
                .fluidsIn(fluid("gtceu:niobium_titanium", 864),
                        fluid("gtceu:indalloy_140", 1152),
                        fluid("gtceu:soldering_alloy", 2304),
                        fluid("gtceu:polybenzimidazole", 2304))
                .itemsOut(item("gtceu:luv_compressed_fusion_reactor", 1))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:zpm_compressed_fusion_reactor", 400)
                .itemsIn(item("gtceu:zpm_fusion_reactor", 1),
                        item("gtlcore:compressed_fusion_coil", 1),
                        item("kubejs:hui_circuit_2", 16),
                        item("gtceu:double_europium_plate", 16))
                .fluidsIn(fluid("gtceu:vanadium_gallium", 864),
                        fluid("gtceu:indalloy_140", 1152),
                        fluid("gtceu:soldering_alloy", 2304),
                        fluid("gtceu:polybenzimidazole", 2304))
                .itemsOut(item("gtceu:zpm_compressed_fusion_reactor", 1))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:uv_compressed_fusion_reactor", 400)
                .itemsIn(item("gtceu:uv_fusion_reactor", 1),
                        item("gtlcore:advanced_compressed_fusion_coil", 1),
                        item("kubejs:hui_circuit_3", 16),
                        item("gtceu:double_americium_plate", 16))
                .fluidsIn(fluid("gtceu:yttrium_barium_cuprate", 864),
                        fluid("gtceu:indalloy_140", 1152),
                        fluid("gtceu:soldering_alloy", 2304),
                        fluid("gtceu:polybenzimidazole", 2304))
                .itemsOut(item("gtceu:uv_compressed_fusion_reactor", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:uhv_compressed_fusion_reactor", 400)
                .itemsIn(item("gtceu:uhv_fusion_reactor", 1),
                        item("gtlcore:compressed_fusion_coil_mk2_prototype", 1),
                        item("kubejs:hui_circuit_4", 16),
                        item("gtceu:double_orichalcum_plate", 16))
                .fluidsIn(fluid("gtceu:europium", 864),
                        fluid("gtceu:indalloy_140", 1152),
                        fluid("gtceu:soldering_alloy", 2304),
                        fluid("gtceu:polybenzimidazole", 2304))
                .itemsOut(item("gtceu:uhv_compressed_fusion_reactor", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:uev_compressed_fusion_reactor", 400)
                .itemsIn(item("gtceu:uev_fusion_reactor", 1),
                        item("gtlcore:compressed_fusion_coil_mk2", 1),
                        item("kubejs:hui_circuit_5", 16),
                        item("gtceu:double_seaborgium_plate", 16))
                .fluidsIn(fluid("gtceu:mithril", 864),
                        fluid("gtceu:indalloy_140", 1152),
                        fluid("gtceu:soldering_alloy", 2304),
                        fluid("gtceu:polybenzimidazole", 2304))
                .itemsOut(item("gtceu:uev_compressed_fusion_reactor", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
    }
}
