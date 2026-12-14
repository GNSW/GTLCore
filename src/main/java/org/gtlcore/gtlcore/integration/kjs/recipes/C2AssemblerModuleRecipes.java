package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2AssemblerModuleRecipes {

    private C2AssemblerModuleRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler_module");
        recipe(type, "kubejs:scintillator", 400)
                .itemsIn(item("gtceu:highurabilityompoundteel_screw", 12),
                        item("gtceu:fine_cinobite_wire", 12),
                        item("gtceu:zylon_foil", 6),
                        item("gtceu:cinobite_plate", 4),
                        item("gtceu:echoite_plate", 4),
                        item("kubejs:scintillator_crystal", 1),
                        item("gtlcore:separation_electromagnet", 1),
                        item("gtceu:double_astraltitanium_plate", 1))
                .fluidsIn(fluid("gtceu:trinium_titanium", 432), fluid("gtceu:soldering_alloy", 288), fluid("gtceu:mutated_living_solder", 144))
                .itemsOut(item("kubejs:scintillator", 1))
                .eu(7864320)
                .data("euTier", 10)
                .data("SEPMTier", 2.0D)
                .save(sink);
        recipe(type, "kubejs:relativistic_spinorial_memory_system", 800)
                .itemsIn(item("gtceu:neutron_reflector", 2),
                        item("kubejs:rydberg_spinorial_assembly", 1),
                        item("kubejs:charged_lepton_trap_crystal", 4),
                        item("gtceu:legendarium_single_wire", 2),
                        item("gtceu:uhv_field_generator", 1),
                        item("gtceu:uiv_sensor", 1),
                        item("gtceu:fusion_coil", 1))
                .fluidsIn(fluid("gtceu:uu_matter", 10000),
                        fluid("gtceu:noble_gas", 2000),
                        fluid("gtceu:cosmic_computing_mixture", 1000),
                        fluid("gtceu:neutronium", 1296))
                .itemsOut(item("kubejs:relativistic_spinorial_memory_system", 1))
                .eu(125829120)
                .data("euTier", 12)
                .data("SEPMTier", 4.0D)
                .save(sink);
        recipe(type, "kubejs:microwormhole_generator", 200)
                .itemsIn(item("gtceu:zpm_emitter", 2),
                        item("gtceu:enriched_naquadah_trinium_europium_duranide_single_wire", 2),
                        item("gtceu:neutronium_plate", 2),
                        item("gtceu:zpm_field_generator", 1),
                        item("kubejs:contained_kerr_singularity", 1),
                        item("kubejs:void_matter", 1),
                        item("gtceu:enderium_nanoswarm", 1),
                        item("gtceu:celestialtungsten_plate", 2))
                .fluidsIn(fluid("gtceu:tritanium", 576))
                .itemsOut(item("kubejs:microwormhole_generator", 1))
                .eu(100000)
                .data("euTier", 7)
                .data("SEPMTier", 4.0D)
                .save(sink);
        recipe(type, "kubejs:nuclear_clock", 1600)
                .itemsIn(item("gtceu:uiv_sensor", 2),
                        item("kubejs:ultrashort_pulse_laser", 2),
                        item("gtceu:neutronium_plate", 2),
                        item("kubejs:scintillator", 1),
                        item("kubejs:bose_einstein_cooling_container", 1),
                        item("gtceu:iron_nanoswarm", 1),
                        item("gtceu:uv_naquadria_battery", 1),
                        item("gtceu:double_rhodium_plate", 2))
                .fluidsIn(fluid("gtceu:thorium", 144), fluid("gtceu:black_titanium", 1296))
                .itemsOut(item("kubejs:nuclear_clock", 1))
                .eu(33550000)
                .data("euTier", 11)
                .data("SEPMTier", 3.0D)
                .save(sink);
        recipe(type, "kubejs:macrowormhole_generator", 400)
                .itemsIn(item("gtceu:uv_emitter", 4),
                        item("gtceu:uv_sensor", 4),
                        item("gtceu:uv_field_generator", 2),
                        item("kubejs:contained_high_density_protonic_matter", 1),
                        item("kubejs:microwormhole_generator", 1),
                        item("kubejs:contained_kerr_singularity", 1),
                        item("gtceu:zpm_naquadria_battery", 1),
                        item("kubejs:kinetic_matter", 1))
                .fluidsIn(fluid("gtceu:naquadah_alloy", 576))
                .itemsOut(item("kubejs:macrowormhole_generator", 1))
                .eu(1000000)
                .data("euTier", 9)
                .data("SEPMTier", 4.0D)
                .save(sink);
        recipe(type, "kubejs:stabilized_wormhole_generator", 800)
                .itemsIn(item("gtceu:uev_emitter", 4),
                        item("gtceu:uev_sensor", 4),
                        item("gtceu:uev_field_generator", 2),
                        item("kubejs:contained_exotic_matter", 1),
                        item("kubejs:macrowormhole_generator", 1),
                        item("kubejs:contained_kerr_singularity", 1),
                        item("gtceu:energy_cluster", 1),
                        item("kubejs:omni_matter", 1))
                .fluidsIn(fluid("gtceu:naquadah_alloy", 576))
                .itemsOut(item("kubejs:stabilized_wormhole_generator", 1))
                .eu(10000000)
                .data("euTier", 11)
                .data("SEPMTier", 4.0D)
                .save(sink);
        recipe(type, "kubejs:ctc_computational_unit_container", 800)
                .itemsIn(item("gtceu:enriched_naquadah_plate", 36),
                        item("gtceu:fullerene_polymer_matrix_pulp_plate", 36),
                        item("gtceu:heavy_quark_degenerate_matter_plate", 6),
                        item("gtceu:uhv_field_generator", 3),
                        item("gtceu:taranium_plate", 2),
                        item("kubejs:ctc_guidance_unit", 1),
                        item("kubejs:manifold_oscillatory_power_cell", 1),
                        item("gtceu:double_uranium_plate", 4),
                        item("gtceu:dense_darmstadtium_plate", 1),
                        item("gtceu:neutronium_frame", 1),
                        item("kubejs:time_dilation_containment_unit", 1),
                        item("kubejs:stabilized_wormhole_generator", 1),
                        item("kubejs:dark_matter", 2),
                        item("gtceu:starmetal_nanoswarm", 1),
                        item("gtceu:double_black_dwarf_mtter_plate", 8),
                        item("gtceu:double_trinium_plate", 8))
                .fluidsIn(fluid("gtceu:superheavy_l_alloy", 1296),
                        fluid("gtceu:superheavy_h_alloy", 1296),
                        fluid("gtceu:trinium_titanium", 1296),
                        fluid("gtceu:adamantine", 1296))
                .itemsOut(item("kubejs:ctc_computational_unit_container", 1))
                .eu(125829120)
                .data("euTier", 12)
                .data("SEPMTier", 5.0D)
                .save(sink);
        recipe(type, "kubejs:space_probe_mk1", 400)
                .itemsIn(item("gtceu:energy_module", 1),
                        item("gtceu:data_module", 4),
                        item("gtceu:uiv_emitter", 2),
                        item("gtceu:uiv_sensor", 2),
                        item("gtceu:uiv_field_generator", 1),
                        item("gtceu:adamantium_plate", 4))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1296),
                        fluid("gtceu:soldering_alloy", 2880),
                        fluid("gtceu:lubricant", 5760),
                        fluid("gtceu:neutronium", 1296))
                .itemsOut(item("kubejs:space_probe_mk1", 1))
                .eu(31457280)
                .data("euTier", 11)
                .data("SEPMTier", 3.0D)
                .save(sink);
        recipe(type, "kubejs:space_probe_mk2", 400)
                .itemsIn(item("gtceu:energy_cluster", 1),
                        item("gtceu:data_module", 16),
                        item("gtceu:uxv_emitter", 2),
                        item("gtceu:uxv_sensor", 2),
                        item("gtceu:uxv_field_generator", 1),
                        item("gtceu:vibranium_plate", 4),
                        item("gtceu:celestialtungsten_plate", 8))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1296),
                        fluid("gtceu:soldering_alloy", 2880),
                        fluid("gtceu:lubricant", 5760),
                        fluid("gtceu:neutronium", 1296))
                .itemsOut(item("kubejs:space_probe_mk2", 1))
                .eu(125829120)
                .data("euTier", 12)
                .data("SEPMTier", 4.0D)
                .save(sink);
        recipe(type, "kubejs:space_probe_mk3", 400)
                .itemsIn(item("gtceu:max_battery", 1),
                        item("gtceu:data_module", 64),
                        item("gtceu:opv_emitter", 2),
                        item("gtceu:opv_sensor", 2),
                        item("gtceu:opv_field_generator", 1),
                        item("gtceu:cosmicneutronium_nanoswarm", 1),
                        item("gtceu:draconium_plate", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 1296),
                        fluid("gtceu:mutated_living_solder", 2880),
                        fluid("gtceu:lubricant", 5760),
                        fluid("gtceu:cosmicneutronium", 1296))
                .itemsOut(item("kubejs:space_probe_mk3", 1))
                .eu(503316480)
                .data("euTier", 13)
                .data("SEPMTier", 5.0D)
                .save(sink);
        recipe(type, "kubejs:space_drone_mk1", 600)
                .itemsIn(item("gtceu:titanium_drill_head", 1),
                        item("gtceu:ev_vanadium_battery", 4),
                        tag("gtceu:circuits/uv", 4),
                        item("ae2:wireless_receiver", 1),
                        item("gtceu:uv_electric_pump", 1),
                        item("gtceu:uv_electric_piston", 1),
                        item("gtceu:uv_electric_motor", 2),
                        item("gtceu:uv_conveyor_module", 2),
                        item("gtceu:uv_robot_arm", 2),
                        item("gtceu:uv_sensor", 1),
                        item("gtceu:uv_emitter", 1),
                        item("gtceu:tritanium_quadruple_wire", 4),
                        item("gtceu:power_thruster", 4),
                        item("gtceu:steel_minecart_wheels", 2),
                        item("gtceu:steel_spring", 4),
                        item("gtceu:darmstadtium_plate", 8))
                .fluidsIn(fluid("gtceu:soldering_alloy", 2880), fluid("gtceu:manganese", 2880), fluid("gtceu:potin", 2880),
                        fluid("gtceu:ultimet", 2880))
                .itemsOut(item("kubejs:space_drone_mk1", 1))
                .eu(491520)
                .data("euTier", 8)
                .data("SEPMTier", 1.0D)
                .save(sink);
        recipe(type, "kubejs:space_drone_mk2", 600)
                .itemsIn(item("gtceu:ultimet_drill_head", 1),
                        item("gtceu:ev_vanadium_battery", 16),
                        tag("gtceu:circuits/uhv", 4),
                        item("ae2:wireless_receiver", 1),
                        item("gtceu:uhv_electric_pump", 1),
                        item("gtceu:uhv_electric_piston", 1),
                        item("gtceu:uhv_electric_motor", 2),
                        item("gtceu:uhv_conveyor_module", 2),
                        item("gtceu:uhv_robot_arm", 2),
                        item("gtceu:uhv_sensor", 1),
                        item("gtceu:uhv_emitter", 1),
                        item("gtceu:abyssalalloy_quadruple_wire", 4),
                        item("gtceu:power_thruster", 4),
                        item("gtceu:steel_minecart_wheels", 2),
                        item("gtceu:steel_spring", 4),
                        item("gtceu:neutronium_plate", 8))
                .fluidsIn(fluid("gtceu:soldering_alloy", 2880),
                        fluid("gtceu:steel", 2880),
                        fluid("gtceu:electrum", 2880),
                        fluid("gtceu:vanadium_steel", 2880))
                .itemsOut(item("kubejs:space_drone_mk2", 1))
                .eu(1966080)
                .data("euTier", 9)
                .data("SEPMTier", 1.0D)
                .save(sink);
        recipe(type, "kubejs:space_drone_mk3", 600)
                .itemsIn(item("gtceu:hsse_drill_head", 1),
                        item("gtceu:iv_vanadium_battery", 4),
                        tag("gtceu:circuits/uev", 4),
                        item("ae2:wireless_receiver", 1),
                        item("gtceu:uev_electric_pump", 1),
                        item("gtceu:uev_electric_piston", 1),
                        item("gtceu:uev_electric_motor", 2),
                        item("gtceu:uev_conveyor_module", 2),
                        item("gtceu:uev_robot_arm", 2),
                        item("gtceu:uev_sensor", 1),
                        item("gtceu:uev_emitter", 1),
                        item("gtceu:titansteel_quadruple_wire", 4),
                        item("gtceu:power_thruster", 4),
                        item("gtceu:steel_minecart_wheels", 2),
                        item("gtceu:steel_spring", 4),
                        item("gtceu:quantanium_plate", 8))
                .fluidsIn(fluid("gtceu:soldering_alloy", 2880),
                        fluid("gtceu:yttrium", 2880),
                        fluid("gtceu:blue_alloy", 2880),
                        fluid("gtceu:rtm_alloy", 2880))
                .itemsOut(item("kubejs:space_drone_mk3", 1))
                .eu(7864320)
                .data("euTier", 10)
                .data("SEPMTier", 2.0D)
                .save(sink);
        recipe(type, "kubejs:space_drone_mk4", 600)
                .itemsIn(item("gtceu:naquadah_alloy_drill_head", 1),
                        item("gtceu:iv_vanadium_battery", 16),
                        tag("gtceu:circuits/uiv", 4),
                        item("ae2:wireless_receiver", 1),
                        item("gtceu:uiv_electric_pump", 1),
                        item("gtceu:uiv_electric_piston", 1),
                        item("gtceu:uiv_electric_motor", 2),
                        item("gtceu:uiv_conveyor_module", 2),
                        item("gtceu:uiv_robot_arm", 2),
                        item("gtceu:uiv_sensor", 1),
                        item("gtceu:uiv_emitter", 1),
                        item("gtceu:adamantine_quadruple_wire", 4),
                        item("gtceu:power_thruster", 4),
                        item("gtceu:steel_minecart_wheels", 2),
                        item("gtceu:steel_spring", 4),
                        item("gtceu:adamantium_plate", 8))
                .fluidsIn(fluid("gtceu:soldering_alloy", 2880),
                        fluid("gtceu:bohrium", 2880),
                        fluid("gtceu:tungsten_carbide", 2880),
                        fluid("gtceu:rhodium_plated_palladium", 1000))
                .itemsOut(item("kubejs:space_drone_mk4", 1))
                .eu(31457280)
                .data("euTier", 11)
                .data("SEPMTier", 3.0D)
                .save(sink);
        recipe(type, "kubejs:space_drone_mk5", 600)
                .itemsIn(item("gtceu:duranium_drill_head", 1),
                        item("gtceu:luv_vanadium_battery", 4),
                        tag("gtceu:circuits/uxv", 4),
                        item("ae2:wireless_receiver", 1),
                        item("gtceu:uxv_electric_pump", 1),
                        item("gtceu:uxv_electric_piston", 1),
                        item("gtceu:uxv_electric_motor", 2),
                        item("gtceu:uxv_conveyor_module", 2),
                        item("gtceu:uxv_robot_arm", 2),
                        item("gtceu:uxv_sensor", 1),
                        item("gtceu:uxv_emitter", 1),
                        item("gtceu:naquadriatictaranium_quadruple_wire", 4),
                        item("gtceu:power_thruster", 4),
                        item("gtceu:steel_minecart_wheels", 2),
                        item("gtceu:steel_spring", 4),
                        item("gtceu:vibranium_plate", 8))
                .fluidsIn(fluid("gtceu:soldering_alloy", 2880),
                        fluid("gtceu:meitnerium", 2880),
                        fluid("gtceu:black_bronze", 2880),
                        fluid("gtceu:hssg", 2880))
                .itemsOut(item("kubejs:space_drone_mk5", 1))
                .eu(125829120)
                .data("euTier", 12)
                .data("SEPMTier", 4.0D)
                .save(sink);
        recipe(type, "kubejs:space_drone_mk6", 600)
                .itemsIn(item("gtceu:neutronium_drill_head", 1),
                        item("gtceu:luv_vanadium_battery", 16),
                        tag("gtceu:circuits/opv", 4),
                        item("ae2:wireless_receiver", 1),
                        item("gtceu:opv_electric_pump", 1),
                        item("gtceu:opv_electric_piston", 1),
                        item("gtceu:opv_electric_motor", 2),
                        item("gtceu:opv_conveyor_module", 2),
                        item("gtceu:opv_robot_arm", 2),
                        item("gtceu:opv_sensor", 1),
                        item("gtceu:opv_emitter", 1),
                        item("gtceu:starmetal_quadruple_wire", 4),
                        item("gtceu:power_thruster", 4),
                        item("gtceu:steel_minecart_wheels", 2),
                        item("gtceu:steel_spring", 4),
                        item("gtceu:draconium_plate", 8))
                .fluidsIn(fluid("gtceu:soldering_alloy", 2880),
                        fluid("gtceu:livermorium", 2880),
                        fluid("gtceu:sterling_silver", 2880),
                        fluid("gtceu:titanium_tungsten_carbide", 2880))
                .itemsOut(item("kubejs:space_drone_mk6", 1))
                .eu(503316480)
                .data("euTier", 13)
                .data("SEPMTier", 5.0D)
                .save(sink);
    }
}
