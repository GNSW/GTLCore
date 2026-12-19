package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2AssemblerRecipes {

    private C2AssemblerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
        part2(sink);
        part3(sink);
        part4(sink);
        part5(sink);
        part6(sink);
        part7(sink);
        part8(sink);
        part9(sink);
        part10(sink);
        part11(sink);
        part12(sink);
        part13(sink);
        part14(sink);
        part15(sink);
        part16(sink);
        part17(sink);
        part18(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "gtceu:netherite_upgrade_smithing_template", 200)
                .itemsIn(catalyst(circuit(2)),
                        catalyst(item("minecraft:netherite_upgrade_smithing_template", 1)),
                        item("gtceu:diamond_dust", 7),
                        item("minecraft:netherrack", 1))
                .itemsOut(item("minecraft:netherite_upgrade_smithing_template", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:uhv_fluid_regulator", 100)
                .itemsIn(item("gtceu:uhv_electric_pump", 1), tag("gtceu:circuits/uhv", 2), catalyst(circuit(1)))
                .itemsOut(item("gtceu:uhv_fluid_regulator", 1))
                .eu(400000)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:uev_fluid_regulator", 100)
                .itemsIn(item("gtceu:uev_electric_pump", 1), tag("gtceu:circuits/uev", 2), catalyst(circuit(1)))
                .itemsOut(item("gtceu:uev_fluid_regulator", 1))
                .eu(1600000)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:uiv_fluid_regulator", 100)
                .itemsIn(item("gtceu:uiv_electric_pump", 1), tag("gtceu:circuits/uiv", 2), catalyst(circuit(1)))
                .itemsOut(item("gtceu:uiv_fluid_regulator", 1))
                .eu(6400000)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:uxv_fluid_regulator", 100)
                .itemsIn(item("gtceu:uxv_electric_pump", 1), tag("gtceu:circuits/uxv", 2), catalyst(circuit(1)))
                .itemsOut(item("gtceu:uxv_fluid_regulator", 1))
                .eu(25600000)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:opv_fluid_regulator", 100)
                .itemsIn(item("gtceu:opv_electric_pump", 1), tag("gtceu:circuits/opv", 2), catalyst(circuit(1)))
                .itemsOut(item("gtceu:opv_fluid_regulator", 1))
                .eu(102400000)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtmthings:uhv_wireless_energy_receive_cover", 200)
                .itemsIn(item("gtceu:uhv_sensor", 1),
                        item("gtceu:uhv_emitter", 1),
                        item("gtceu:ender_pearl_plate", 4),
                        tag("gtceu:circuits/uhv", 2),
                        item("kubejs:uhv_voltage_coil", 1),
                        item("kubejs:nm_chip", 1),
                        item("gtceu:europium_single_cable", 2),
                        item("gtceu:red_alloy_single_cable", 2),
                        item("gtceu:neutronium_plate", 4))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 144))
                .itemsOut(item("gtmthings:uhv_wireless_energy_receive_cover", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtmthings:uhv_4a_wireless_energy_receive_cover", 200)
                .itemsIn(item("gtmthings:uhv_wireless_energy_receive_cover", 2),
                        item("kubejs:smd_inductor_bioware", 8),
                        item("gtceu:niobium_titanium_quadruple_cable", 4),
                        item("kubejs:uhv_voltage_coil", 2),
                        item("gtceu:double_battery_alloy_plate", 2))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 144))
                .itemsOut(item("gtmthings:uhv_4a_wireless_energy_receive_cover", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtmthings:uev_wireless_energy_receive_cover", 200)
                .itemsIn(item("gtceu:uev_sensor", 1),
                        item("gtceu:uev_emitter", 1),
                        item("gtceu:ender_pearl_plate", 4),
                        tag("gtceu:circuits/uev", 2),
                        item("kubejs:uev_voltage_coil", 1),
                        item("kubejs:nm_chip", 1),
                        item("gtceu:mithril_single_cable", 2),
                        item("gtceu:red_alloy_single_cable", 2),
                        item("gtceu:quantanium_plate", 4))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 144))
                .itemsOut(item("gtmthings:uev_wireless_energy_receive_cover", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtmthings:uev_4a_wireless_energy_receive_cover", 200)
                .itemsIn(item("gtmthings:uev_wireless_energy_receive_cover", 2),
                        item("kubejs:smd_inductor_optical", 8),
                        item("gtceu:niobium_titanium_quadruple_cable", 4),
                        item("kubejs:uev_voltage_coil", 2),
                        item("gtceu:double_battery_alloy_plate", 2))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 144))
                .itemsOut(item("gtmthings:uev_4a_wireless_energy_receive_cover", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtmthings:uiv_wireless_energy_receive_cover", 200)
                .itemsIn(item("gtceu:uiv_sensor", 1),
                        item("gtceu:uiv_emitter", 1),
                        item("gtceu:ender_pearl_plate", 4),
                        tag("gtceu:circuits/uiv", 2),
                        item("kubejs:uiv_voltage_coil", 1),
                        item("kubejs:pm_chip", 1),
                        item("gtceu:neutronium_single_cable", 2),
                        item("gtceu:red_alloy_single_cable", 2),
                        item("gtceu:adamantium_plate", 4))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 144))
                .itemsOut(item("gtmthings:uiv_wireless_energy_receive_cover", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtmthings:uiv_4a_wireless_energy_receive_cover", 200)
                .itemsIn(item("gtmthings:uiv_wireless_energy_receive_cover", 2),
                        item("kubejs:smd_inductor_exotic", 8),
                        item("gtceu:niobium_titanium_quadruple_cable", 4),
                        item("kubejs:uiv_voltage_coil", 2),
                        item("gtceu:double_battery_alloy_plate", 2))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 144))
                .itemsOut(item("gtmthings:uiv_4a_wireless_energy_receive_cover", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtmthings:uxv_wireless_energy_receive_cover", 200)
                .itemsIn(item("gtceu:uxv_sensor", 1),
                        item("gtceu:uxv_emitter", 1),
                        item("gtceu:ender_pearl_plate", 4),
                        tag("gtceu:circuits/uxv", 2),
                        item("kubejs:uxv_voltage_coil", 1),
                        item("kubejs:pm_chip", 1),
                        item("gtceu:taranium_single_cable", 2),
                        item("gtceu:red_alloy_single_cable", 2),
                        item("gtceu:vibranium_plate", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 144))
                .itemsOut(item("gtmthings:uxv_wireless_energy_receive_cover", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtmthings:uxv_4a_wireless_energy_receive_cover", 200)
                .itemsIn(item("gtmthings:uxv_wireless_energy_receive_cover", 2),
                        item("kubejs:smd_inductor_cosmic", 8),
                        item("gtceu:niobium_titanium_quadruple_cable", 4),
                        item("kubejs:uxv_voltage_coil", 2),
                        item("gtceu:double_battery_alloy_plate", 2))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 144))
                .itemsOut(item("gtmthings:uxv_4a_wireless_energy_receive_cover", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtmthings:opv_wireless_energy_receive_cover", 200)
                .itemsIn(item("gtceu:opv_sensor", 1),
                        item("gtceu:opv_emitter", 1),
                        item("gtceu:ender_pearl_plate", 4),
                        tag("gtceu:circuits/opv", 2),
                        item("kubejs:opv_voltage_coil", 1),
                        item("kubejs:fm_chip", 1),
                        item("gtceu:crystalmatrix_single_cable", 2),
                        item("gtceu:red_alloy_single_cable", 2),
                        item("gtceu:draconium_plate", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 144))
                .itemsOut(item("gtmthings:opv_wireless_energy_receive_cover", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtmthings:opv_4a_wireless_energy_receive_cover", 200)
                .itemsIn(item("gtmthings:opv_wireless_energy_receive_cover", 2),
                        item("kubejs:smd_inductor_supracausal", 8),
                        item("gtceu:niobium_titanium_quadruple_cable", 4),
                        item("kubejs:opv_voltage_coil", 2),
                        item("gtceu:double_battery_alloy_plate", 2))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 144))
                .itemsOut(item("gtmthings:opv_4a_wireless_energy_receive_cover", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtmthings:max_wireless_energy_receive_cover", 200)
                .itemsIn(item("gtlcore:max_sensor", 1),
                        item("gtlcore:max_emitter", 1),
                        item("gtceu:ender_pearl_plate", 4),
                        tag("gtceu:circuits/max", 2),
                        item("kubejs:max_voltage_coil", 1),
                        item("kubejs:fm_chip", 1),
                        item("gtceu:cosmicneutronium_single_cable", 2),
                        item("gtceu:red_alloy_single_cable", 2),
                        item("gtceu:chaos_plate", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 144))
                .itemsOut(item("gtmthings:max_wireless_energy_receive_cover", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtmthings:max_4a_wireless_energy_receive_cover", 200)
                .itemsIn(item("gtmthings:max_wireless_energy_receive_cover", 2),
                        item("gtceu:shirabon_foil", 8),
                        item("gtceu:niobium_titanium_quadruple_cable", 4),
                        item("kubejs:max_voltage_coil", 2),
                        item("gtceu:double_battery_alloy_plate", 2))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 144))
                .itemsOut(item("gtmthings:max_4a_wireless_energy_receive_cover", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtmthings:iv_16384a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:iv_16384a_laser_target_hatch", 1),
                        item("gtmthings:iv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:iv_16384a_wireless_laser_target_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtmthings:iv_16384a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:iv_16384a_laser_source_hatch", 1),
                        item("gtmthings:iv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:iv_16384a_wireless_laser_source_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtmthings:iv_65536a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:iv_65536a_laser_target_hatch", 1),
                        item("gtmthings:iv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:iv_65536a_wireless_laser_target_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtmthings:iv_65536a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:iv_65536a_laser_source_hatch", 1),
                        item("gtmthings:iv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:iv_65536a_wireless_laser_source_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtmthings:iv_262144a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:iv_262144a_laser_target_hatch", 1),
                        item("gtmthings:iv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:iv_262144a_wireless_laser_target_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtmthings:iv_262144a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:iv_262144a_laser_source_hatch", 1),
                        item("gtmthings:iv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:iv_262144a_wireless_laser_source_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtmthings:iv_1048576a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:iv_1048576a_laser_target_hatch", 1),
                        item("gtmthings:iv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:iv_1048576a_wireless_laser_target_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtmthings:iv_1048576a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:iv_1048576a_laser_source_hatch", 1),
                        item("gtmthings:iv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:iv_1048576a_wireless_laser_source_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtmthings:iv_4194304a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:iv_4194304a_laser_target_hatch", 1),
                        item("gtmthings:iv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:iv_4194304a_wireless_laser_target_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtmthings:iv_4194304a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:iv_4194304a_laser_source_hatch", 1),
                        item("gtmthings:iv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:iv_4194304a_wireless_laser_source_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
    }

    private static void part2(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "gtmthings:luv_16384a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:luv_16384a_laser_target_hatch", 1),
                        item("gtmthings:luv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:luv_16384a_wireless_laser_target_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtmthings:luv_16384a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:luv_16384a_laser_source_hatch", 1),
                        item("gtmthings:luv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:luv_16384a_wireless_laser_source_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtmthings:luv_65536a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:luv_65536a_laser_target_hatch", 1),
                        item("gtmthings:luv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:luv_65536a_wireless_laser_target_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtmthings:luv_65536a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:luv_65536a_laser_source_hatch", 1),
                        item("gtmthings:luv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:luv_65536a_wireless_laser_source_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtmthings:luv_262144a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:luv_262144a_laser_target_hatch", 1),
                        item("gtmthings:luv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:luv_262144a_wireless_laser_target_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtmthings:luv_262144a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:luv_262144a_laser_source_hatch", 1),
                        item("gtmthings:luv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:luv_262144a_wireless_laser_source_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtmthings:luv_1048576a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:luv_1048576a_laser_target_hatch", 1),
                        item("gtmthings:luv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:luv_1048576a_wireless_laser_target_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtmthings:luv_1048576a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:luv_1048576a_laser_source_hatch", 1),
                        item("gtmthings:luv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:luv_1048576a_wireless_laser_source_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtmthings:luv_4194304a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:luv_4194304a_laser_target_hatch", 1),
                        item("gtmthings:luv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:luv_4194304a_wireless_laser_target_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtmthings:luv_4194304a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:luv_4194304a_laser_source_hatch", 1),
                        item("gtmthings:luv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:luv_4194304a_wireless_laser_source_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtmthings:zpm_16384a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:zpm_16384a_laser_target_hatch", 1),
                        item("gtmthings:zpm_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:zpm_16384a_wireless_laser_target_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtmthings:zpm_16384a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:zpm_16384a_laser_source_hatch", 1),
                        item("gtmthings:zpm_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:zpm_16384a_wireless_laser_source_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtmthings:zpm_65536a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:zpm_65536a_laser_target_hatch", 1),
                        item("gtmthings:zpm_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:zpm_65536a_wireless_laser_target_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtmthings:zpm_65536a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:zpm_65536a_laser_source_hatch", 1),
                        item("gtmthings:zpm_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:zpm_65536a_wireless_laser_source_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtmthings:zpm_262144a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:zpm_262144a_laser_target_hatch", 1),
                        item("gtmthings:zpm_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:zpm_262144a_wireless_laser_target_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtmthings:zpm_262144a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:zpm_262144a_laser_source_hatch", 1),
                        item("gtmthings:zpm_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:zpm_262144a_wireless_laser_source_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtmthings:zpm_1048576a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:zpm_1048576a_laser_target_hatch", 1),
                        item("gtmthings:zpm_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:zpm_1048576a_wireless_laser_target_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtmthings:zpm_1048576a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:zpm_1048576a_laser_source_hatch", 1),
                        item("gtmthings:zpm_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:zpm_1048576a_wireless_laser_source_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtmthings:zpm_4194304a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:zpm_4194304a_laser_target_hatch", 1),
                        item("gtmthings:zpm_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:zpm_4194304a_wireless_laser_target_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtmthings:zpm_4194304a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:zpm_4194304a_laser_source_hatch", 1),
                        item("gtmthings:zpm_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:zpm_4194304a_wireless_laser_source_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtmthings:uv_16384a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uv_16384a_laser_target_hatch", 1),
                        item("gtmthings:uv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uv_16384a_wireless_laser_target_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtmthings:uv_16384a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uv_16384a_laser_source_hatch", 1),
                        item("gtmthings:uv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uv_16384a_wireless_laser_source_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtmthings:uv_65536a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uv_65536a_laser_target_hatch", 1),
                        item("gtmthings:uv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uv_65536a_wireless_laser_target_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtmthings:uv_65536a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uv_65536a_laser_source_hatch", 1),
                        item("gtmthings:uv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uv_65536a_wireless_laser_source_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtmthings:uv_262144a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uv_262144a_laser_target_hatch", 1),
                        item("gtmthings:uv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uv_262144a_wireless_laser_target_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtmthings:uv_262144a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uv_262144a_laser_source_hatch", 1),
                        item("gtmthings:uv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uv_262144a_wireless_laser_source_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtmthings:uv_1048576a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uv_1048576a_laser_target_hatch", 1),
                        item("gtmthings:uv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uv_1048576a_wireless_laser_target_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtmthings:uv_1048576a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uv_1048576a_laser_source_hatch", 1),
                        item("gtmthings:uv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uv_1048576a_wireless_laser_source_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
    }

    private static void part3(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "gtmthings:uv_4194304a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uv_4194304a_laser_target_hatch", 1),
                        item("gtmthings:uv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uv_4194304a_wireless_laser_target_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtmthings:uv_4194304a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uv_4194304a_laser_source_hatch", 1),
                        item("gtmthings:uv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uv_4194304a_wireless_laser_source_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtmthings:uhv_16384a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uhv_16384a_laser_target_hatch", 1),
                        item("gtmthings:uhv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uhv_16384a_wireless_laser_target_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtmthings:uhv_16384a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uhv_16384a_laser_source_hatch", 1),
                        item("gtmthings:uhv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uhv_16384a_wireless_laser_source_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtmthings:uhv_65536a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uhv_65536a_laser_target_hatch", 1),
                        item("gtmthings:uhv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uhv_65536a_wireless_laser_target_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtmthings:uhv_65536a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uhv_65536a_laser_source_hatch", 1),
                        item("gtmthings:uhv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uhv_65536a_wireless_laser_source_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtmthings:uhv_262144a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uhv_262144a_laser_target_hatch", 1),
                        item("gtmthings:uhv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uhv_262144a_wireless_laser_target_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtmthings:uhv_262144a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uhv_262144a_laser_source_hatch", 1),
                        item("gtmthings:uhv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uhv_262144a_wireless_laser_source_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtmthings:uhv_1048576a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uhv_1048576a_laser_target_hatch", 1),
                        item("gtmthings:uhv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uhv_1048576a_wireless_laser_target_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtmthings:uhv_1048576a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uhv_1048576a_laser_source_hatch", 1),
                        item("gtmthings:uhv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uhv_1048576a_wireless_laser_source_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtmthings:uhv_4194304a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uhv_4194304a_laser_target_hatch", 1),
                        item("gtmthings:uhv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uhv_4194304a_wireless_laser_target_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtmthings:uhv_4194304a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uhv_4194304a_laser_source_hatch", 1),
                        item("gtmthings:uhv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uhv_4194304a_wireless_laser_source_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtmthings:uev_16384a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uev_16384a_laser_target_hatch", 1),
                        item("gtmthings:uev_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uev_16384a_wireless_laser_target_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtmthings:uev_16384a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uev_16384a_laser_source_hatch", 1),
                        item("gtmthings:uev_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uev_16384a_wireless_laser_source_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtmthings:uev_65536a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uev_65536a_laser_target_hatch", 1),
                        item("gtmthings:uev_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uev_65536a_wireless_laser_target_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtmthings:uev_65536a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uev_65536a_laser_source_hatch", 1),
                        item("gtmthings:uev_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uev_65536a_wireless_laser_source_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtmthings:uev_262144a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uev_262144a_laser_target_hatch", 1),
                        item("gtmthings:uev_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uev_262144a_wireless_laser_target_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtmthings:uev_262144a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uev_262144a_laser_source_hatch", 1),
                        item("gtmthings:uev_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uev_262144a_wireless_laser_source_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtmthings:uev_1048576a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uev_1048576a_laser_target_hatch", 1),
                        item("gtmthings:uev_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uev_1048576a_wireless_laser_target_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtmthings:uev_1048576a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uev_1048576a_laser_source_hatch", 1),
                        item("gtmthings:uev_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uev_1048576a_wireless_laser_source_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtmthings:uev_4194304a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uev_4194304a_laser_target_hatch", 1),
                        item("gtmthings:uev_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uev_4194304a_wireless_laser_target_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtmthings:uev_4194304a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uev_4194304a_laser_source_hatch", 1),
                        item("gtmthings:uev_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uev_4194304a_wireless_laser_source_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtmthings:uiv_16384a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uiv_16384a_laser_target_hatch", 1),
                        item("gtmthings:uiv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uiv_16384a_wireless_laser_target_hatch", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtmthings:uiv_16384a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uiv_16384a_laser_source_hatch", 1),
                        item("gtmthings:uiv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uiv_16384a_wireless_laser_source_hatch", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtmthings:uiv_65536a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uiv_65536a_laser_target_hatch", 1),
                        item("gtmthings:uiv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uiv_65536a_wireless_laser_target_hatch", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtmthings:uiv_65536a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uiv_65536a_laser_source_hatch", 1),
                        item("gtmthings:uiv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uiv_65536a_wireless_laser_source_hatch", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtmthings:uiv_262144a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uiv_262144a_laser_target_hatch", 1),
                        item("gtmthings:uiv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uiv_262144a_wireless_laser_target_hatch", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtmthings:uiv_262144a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uiv_262144a_laser_source_hatch", 1),
                        item("gtmthings:uiv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uiv_262144a_wireless_laser_source_hatch", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
    }

    private static void part4(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "gtmthings:uiv_1048576a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uiv_1048576a_laser_target_hatch", 1),
                        item("gtmthings:uiv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uiv_1048576a_wireless_laser_target_hatch", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtmthings:uiv_1048576a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uiv_1048576a_laser_source_hatch", 1),
                        item("gtmthings:uiv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uiv_1048576a_wireless_laser_source_hatch", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtmthings:uiv_4194304a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uiv_4194304a_laser_target_hatch", 1),
                        item("gtmthings:uiv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uiv_4194304a_wireless_laser_target_hatch", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtmthings:uiv_4194304a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uiv_4194304a_laser_source_hatch", 1),
                        item("gtmthings:uiv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uiv_4194304a_wireless_laser_source_hatch", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtmthings:uxv_16384a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uxv_16384a_laser_target_hatch", 1),
                        item("gtmthings:uxv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uxv_16384a_wireless_laser_target_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtmthings:uxv_16384a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uxv_16384a_laser_source_hatch", 1),
                        item("gtmthings:uxv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uxv_16384a_wireless_laser_source_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtmthings:uxv_65536a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uxv_65536a_laser_target_hatch", 1),
                        item("gtmthings:uxv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uxv_65536a_wireless_laser_target_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtmthings:uxv_65536a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uxv_65536a_laser_source_hatch", 1),
                        item("gtmthings:uxv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uxv_65536a_wireless_laser_source_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtmthings:uxv_262144a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uxv_262144a_laser_target_hatch", 1),
                        item("gtmthings:uxv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uxv_262144a_wireless_laser_target_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtmthings:uxv_262144a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uxv_262144a_laser_source_hatch", 1),
                        item("gtmthings:uxv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uxv_262144a_wireless_laser_source_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtmthings:uxv_1048576a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uxv_1048576a_laser_target_hatch", 1),
                        item("gtmthings:uxv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uxv_1048576a_wireless_laser_target_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtmthings:uxv_1048576a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uxv_1048576a_laser_source_hatch", 1),
                        item("gtmthings:uxv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uxv_1048576a_wireless_laser_source_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtmthings:uxv_4194304a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:uxv_4194304a_laser_target_hatch", 1),
                        item("gtmthings:uxv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uxv_4194304a_wireless_laser_target_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtmthings:uxv_4194304a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:uxv_4194304a_laser_source_hatch", 1),
                        item("gtmthings:uxv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:uxv_4194304a_wireless_laser_source_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtmthings:opv_16384a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:opv_16384a_laser_target_hatch", 1),
                        item("gtmthings:opv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:opv_16384a_wireless_laser_target_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtmthings:opv_16384a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:opv_16384a_laser_source_hatch", 1),
                        item("gtmthings:opv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:opv_16384a_wireless_laser_source_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtmthings:opv_65536a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:opv_65536a_laser_target_hatch", 1),
                        item("gtmthings:opv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:opv_65536a_wireless_laser_target_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtmthings:opv_65536a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:opv_65536a_laser_source_hatch", 1),
                        item("gtmthings:opv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:opv_65536a_wireless_laser_source_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtmthings:opv_262144a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:opv_262144a_laser_target_hatch", 1),
                        item("gtmthings:opv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:opv_262144a_wireless_laser_target_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtmthings:opv_262144a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:opv_262144a_laser_source_hatch", 1),
                        item("gtmthings:opv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:opv_262144a_wireless_laser_source_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtmthings:opv_1048576a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:opv_1048576a_laser_target_hatch", 1),
                        item("gtmthings:opv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:opv_1048576a_wireless_laser_target_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtmthings:opv_1048576a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:opv_1048576a_laser_source_hatch", 1),
                        item("gtmthings:opv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:opv_1048576a_wireless_laser_source_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtmthings:opv_4194304a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:opv_4194304a_laser_target_hatch", 1),
                        item("gtmthings:opv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:opv_4194304a_wireless_laser_target_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtmthings:opv_4194304a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:opv_4194304a_laser_source_hatch", 1),
                        item("gtmthings:opv_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:opv_4194304a_wireless_laser_source_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtmthings:max_16384a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:max_16384a_laser_target_hatch", 1),
                        item("gtmthings:max_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:max_16384a_wireless_laser_target_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtmthings:max_16384a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:max_16384a_laser_source_hatch", 1),
                        item("gtmthings:max_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 1),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:max_16384a_wireless_laser_source_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtmthings:max_65536a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:max_65536a_laser_target_hatch", 1),
                        item("gtmthings:max_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:max_65536a_wireless_laser_target_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtmthings:max_65536a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:max_65536a_laser_source_hatch", 1),
                        item("gtmthings:max_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 1),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:max_65536a_wireless_laser_source_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
    }

    private static void part5(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "gtmthings:max_262144a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:max_262144a_laser_target_hatch", 1),
                        item("gtmthings:max_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:max_262144a_wireless_laser_target_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtmthings:max_262144a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:max_262144a_laser_source_hatch", 1),
                        item("gtmthings:max_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 2),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 16),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:max_262144a_wireless_laser_source_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtmthings:max_1048576a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:max_1048576a_laser_target_hatch", 1),
                        item("gtmthings:max_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:max_1048576a_wireless_laser_target_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtmthings:max_1048576a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:max_1048576a_laser_source_hatch", 1),
                        item("gtmthings:max_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 4),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 4),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:max_1048576a_wireless_laser_source_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtmthings:max_4194304a_wireless_laser_target_hatch", 200)
                .itemsIn(item("gtceu:max_4194304a_laser_target_hatch", 1),
                        item("gtmthings:max_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:max_4194304a_wireless_laser_target_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtmthings:max_4194304a_wireless_laser_source_hatch", 200)
                .itemsIn(item("gtceu:max_4194304a_laser_source_hatch", 1),
                        item("gtmthings:max_4a_wireless_energy_receive_cover", 16),
                        item("gtceu:active_transformer", 2),
                        item("gtceu:superconducting_coil", 8),
                        item("gtceu:high_power_casing", 2),
                        item("gtceu:normal_laser_pipe", 32),
                        item("kubejs:molecular_coil", 8),
                        item("gtceu:advanced_energy_detector_cover", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:max_4194304a_wireless_laser_source_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:large_recycler", 400)
                .itemsIn(item("gtceu:double_vanadium_steel_plate", 4),
                        item("gtceu:black_bronze_gear", 4),
                        item("gtceu:eglin_steel_rod", 8),
                        item("gtceu:hv_electric_motor", 4),
                        item("gtceu:hv_emitter", 4),
                        tag("gtceu:circuits/ev", 4),
                        item("gtceu:double_eglin_steel_plate", 4),
                        item("gtceu:double_brass_plate", 8),
                        item("gtceu:double_tin_plate", 8))
                .fluidsIn(fluid("gtceu:soldering_alloy", 864))
                .itemsOut(item("gtceu:large_recycler", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtlcore:space_elevator_mechanical_casing", 50)
                .itemsIn(item("gtceu:hssg_frame", 1), item("gtceu:inconel_792_plate", 6), item("gtceu:double_pikyonium_plate", 6),
                        catalyst(circuit(6)))
                .itemsOut(item("gtlcore:space_elevator_mechanical_casing", 2))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtlcore:space_elevator_support", 400)
                .itemsIn(item("gtceu:naquadah_frame", 1), item("gtceu:red_steel_rod", 4), item("gtceu:black_steel_plate", 6))
                .fluidsIn(fluid("gtceu:concrete", 1152))
                .itemsOut(item("gtlcore:space_elevator_support", 2))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:space_elevator_internal_support", 400)
                .itemsIn(item("gtceu:naquadah_frame", 1),
                        item("gtceu:niobium_titanium_single_wire", 2),
                        item("gtceu:fine_annealed_copper_wire", 16),
                        tag("gtceu:circuits/luv", 1),
                        item("gtceu:double_iridium_plate", 6))
                .fluidsIn(fluid("gtceu:concrete", 1152))
                .itemsOut(item("kubejs:space_elevator_internal_support", 2))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:void_miner", 800)
                .itemsIn(item("gtceu:lv_miner", 1),
                        item("gtceu:mv_miner", 1),
                        item("gtceu:hv_miner", 1),
                        item("gtceu:lv_field_generator", 4),
                        item("gtceu:mv_field_generator", 4),
                        item("gtceu:hv_field_generator", 4),
                        tag("gtceu:circuits/ev", 4),
                        item("gtceu:long_titanium_rod", 1),
                        item("gtceu:titanium_plate", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1440))
                .itemsOut(item("gtceu:void_miner", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:uhv_voltage_coil", 200)
                .itemsIn(item("kubejs:magnetic_netherite_rod", 1), tag("forge:fine_wires/abyssalalloy", 16), catalyst(circuit(1)))
                .itemsOut(item("kubejs:uhv_voltage_coil", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "kubejs:abyssalalloy_coil_block", 800)
                .itemsIn(item("gtceu:abyssalalloy_double_wire", 8), item("gtceu:europium_foil", 8))
                .fluidsIn(fluid("gtceu:tritanium", 144))
                .itemsOut(item("kubejs:abyssalalloy_coil_block", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "kubejs:uev_voltage_coil", 200)
                .itemsIn(item("kubejs:magnetic_netherite_rod", 1), tag("forge:fine_wires/titansteel", 16), catalyst(circuit(1)))
                .itemsOut(item("kubejs:uev_voltage_coil", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:titansteel_coil_block", 800)
                .itemsIn(item("gtceu:titansteel_double_wire", 8), item("gtceu:mithril_foil", 8))
                .fluidsIn(fluid("gtceu:abyssalalloy", 144))
                .itemsOut(item("kubejs:titansteel_coil_block", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:uiv_voltage_coil", 200)
                .itemsIn(item("gtceu:attuned_tengam_rod", 1), tag("forge:fine_wires/adamantine", 16), catalyst(circuit(1)))
                .itemsOut(item("kubejs:uiv_voltage_coil", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:adamantine_coil_block", 800)
                .itemsIn(item("gtceu:adamantine_double_wire", 8), item("gtceu:neutronium_foil", 8))
                .fluidsIn(fluid("gtceu:titansteel", 144))
                .itemsOut(item("kubejs:adamantine_coil_block", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:uxv_voltage_coil", 200)
                .itemsIn(item("gtceu:attuned_tengam_rod", 1), tag("forge:fine_wires/naquadriatictaranium", 16), catalyst(circuit(1)))
                .itemsOut(item("kubejs:uxv_voltage_coil", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:naquadriatictaranium_coil_block", 800)
                .itemsIn(item("gtceu:naquadriatictaranium_double_wire", 8), item("gtceu:taranium_foil", 8))
                .fluidsIn(fluid("gtceu:adamantine", 144))
                .itemsOut(item("kubejs:naquadriatictaranium_coil_block", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:opv_voltage_coil", 200)
                .itemsIn(item("gtceu:attuned_tengam_rod", 1), tag("forge:fine_wires/starmetal", 16), catalyst(circuit(1)))
                .itemsOut(item("kubejs:opv_voltage_coil", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "kubejs:starmetal_coil_block", 800)
                .itemsIn(item("gtceu:starmetal_double_wire", 8), item("gtceu:crystalmatrix_foil", 8))
                .fluidsIn(fluid("gtceu:naquadriatictaranium", 144))
                .itemsOut(item("kubejs:starmetal_coil_block", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "kubejs:max_voltage_coil", 200)
                .itemsIn(item("gtceu:attuned_tengam_rod", 1), tag("forge:fine_wires/cosmicneutronium", 16), catalyst(circuit(1)))
                .itemsOut(item("kubejs:max_voltage_coil", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:ingot_field_shape", 200)
                .itemsIn(item("gtceu:polyphenylene_sulfide_plate", 2),
                        item("gtceu:polybenzimidazole_plate", 2),
                        item("gtceu:uv_field_generator", 1),
                        item("gtceu:ingot_casting_mold", 1))
                .itemsOut(item("kubejs:ingot_field_shape", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "kubejs:ball_field_shape", 200)
                .itemsIn(item("gtceu:polyphenylene_sulfide_plate", 2),
                        item("gtceu:polybenzimidazole_plate", 2),
                        item("gtceu:uv_field_generator", 1),
                        item("gtceu:ball_casting_mold", 1))
                .itemsOut(item("kubejs:ball_field_shape", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:rare_earth_centrifugal", 1000)
                .itemsIn(item("gtceu:europium_plate", 8),
                        item("gtceu:uhv_electric_motor", 16),
                        item("gtceu:hsss_gear", 16),
                        item("gtceu:long_mithril_rod", 8),
                        item("gtceu:hsse_plate", 16),
                        item("gtceu:fine_naquadria_wire", 64),
                        tag("gtceu:circuits/uhv", 4),
                        item("gtceu:stellite_plate", 32))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1296))
                .itemsOut(item("gtceu:rare_earth_centrifugal", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:plasma_containment_cell", 400)
                .itemsIn(item("gtceu:osmiridium_plate", 4),
                        item("gtceu:uv_field_generator", 1),
                        item("gtceu:long_naquadah_alloy_rod", 1),
                        item("gtceu:fusion_glass", 2),
                        item("gtceu:fluxed_electrum_foil", 8))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 576))
                .itemsOut(item("kubejs:plasma_containment_cell", 1))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:magic_core", 400)
                .itemsIn(item("gtceu:double_stellite_100_plate", 8),
                        item("kubejs:bose_einstein_cooling_container", 1),
                        item("minecraft:conduit", 1),
                        item("gtceu:double_enderium_plate", 8))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 576))
                .itemsOut(item("kubejs:magic_core", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtlcore:separation_electromagnet", 600)
                .itemsIn(item("gtceu:fine_yttrium_barium_cuprate_wire", 64),
                        item("gtceu:fine_niobium_titanium_wire", 64),
                        item("gtceu:polybenzimidazole_foil", 16),
                        item("gtceu:niobium_nitride_plate", 8),
                        item("gtceu:long_vanadium_gallium_rod", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 288))
                .itemsOut(item("gtlcore:separation_electromagnet", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
    }

    private static void part6(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "gtlcore:hyper_core", 400)
                .itemsIn(item("gtceu:highurabilityompoundteel_screw", 16),
                        item("gtceu:naquadria_frame", 4),
                        item("gtceu:naquadria_plate", 4),
                        item("gtceu:uev_field_generator", 2),
                        item("gtceu:naquadah_nanoswarm", 1),
                        item("gtceu:uev_sensor", 1),
                        item("gtceu:uev_emitter", 1),
                        tag("gtceu:circuits/uev", 1))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 288))
                .itemsOut(item("gtlcore:hyper_core", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:annihilate_core", 400)
                .itemsIn(item("gtceu:quantumchromodynamically_confined_matter_frame", 1),
                        item("kubejs:graviton_transducer", 1),
                        item("kubejs:topological_manipulator_unit", 1),
                        item("gtceu:uxv_field_generator", 1),
                        tag("gtceu:circuits/uxv", 2),
                        item("gtceu:double_cinobite_plate", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 1296))
                .itemsOut(item("kubejs:annihilate_core", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:neutronium_gearbox", 50)
                .itemsIn(item("gtceu:neutronium_plate", 4), item("gtceu:neutronium_gear", 2), item("gtceu:neutronium_frame", 1), catalyst(circuit(4)))
                .itemsOut(item("kubejs:neutronium_gearbox", 2))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtlcore:graviton_field_constraint_casing", 100)
                .itemsIn(item("gtceu:draconium_frame", 1),
                        item("kubejs:annihilation_constrainer", 1),
                        item("gtceu:neutronium_nanoswarm", 1),
                        item("gtceu:celestialtungsten_gear", 1),
                        item("gtceu:double_adamantium_plate", 4))
                .fluidsIn(fluid("gtceu:neutronium", 288))
                .itemsOut(item("gtlcore:graviton_field_constraint_casing", 2))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:laser_cooling_casing", 200)
                .itemsIn(item("gtceu:hsse_frame", 1),
                        item("kubejs:laser_cooling_unit", 1),
                        item("kubejs:uhv_voltage_coil", 2),
                        item("gtceu:zirconium_carbide_plate", 6),
                        item("gtceu:double_fluxed_electrum_plate", 2),
                        item("gtceu:double_zeron_100_plate", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 576))
                .itemsOut(item("kubejs:laser_cooling_casing", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:fishing_ground", 400)
                .itemsIn(item("gtceu:lv_fisher", 1),
                        item("gtceu:mv_fisher", 1),
                        item("gtceu:hv_fisher", 1),
                        item("gtceu:lv_sensor", 1),
                        item("gtceu:mv_sensor", 1),
                        item("gtceu:hv_sensor", 1),
                        tag("gtceu:circuits/ev", 2),
                        item("gtceu:eglin_steel_plate", 4),
                        item("gtceu:double_aluminium_bronze_plate", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 576))
                .itemsOut(item("gtceu:fishing_ground", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtlcore:extreme_strength_tritanium_casing", 50)
                .itemsIn(item("gtceu:tritanium_frame", 1), item("gtceu:tritanium_plate", 6), catalyst(circuit(6)))
                .itemsOut(item("gtlcore:extreme_strength_tritanium_casing", 2))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtlcore:aluminium_bronze_casing", 50)
                .itemsIn(item("gtceu:aluminium_bronze_frame", 1), item("gtceu:aluminium_bronze_plate", 6), catalyst(circuit(6)))
                .itemsOut(item("gtlcore:aluminium_bronze_casing", 2))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtlcore:hyper_mechanical_casing", 50)
                .itemsIn(item("gtceu:naquadah_alloy_frame", 1), item("gtceu:naquadria_plate", 6), catalyst(circuit(6)))
                .itemsOut(item("gtlcore:hyper_mechanical_casing", 2))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtlcore:enhance_hyper_mechanical_casing", 50)
                .itemsIn(item("gtceu:naquadria_frame", 1),
                        item("gtceu:double_naquadah_alloy_plate", 2),
                        item("gtceu:double_naquadah_plate", 2),
                        item("gtceu:double_enriched_naquadah_plate", 2),
                        catalyst(circuit(6)))
                .fluidsIn(fluid("gtceu:naquadria", 576))
                .itemsOut(item("gtlcore:enhance_hyper_mechanical_casing", 2))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtlcore:dimensionally_transcendent_casing", 200)
                .itemsIn(item("gtceu:mithril_frame", 1),
                        item("gtlcore:dimension_injection_casing", 2),
                        item("gtlcore:molecular_casing", 2),
                        item("gtceu:iv_quantum_chest", 1),
                        item("gtceu:iv_quantum_tank", 1),
                        item("gtceu:adamantium_bolt", 12),
                        item("gtceu:enderite_single_wire", 1),
                        item("gtceu:palladium_plate", 6),
                        item("gtceu:osmiridium_plate", 6))
                .fluidsIn(fluid("gtceu:liquid_degenerate_rhenium", 200))
                .itemsOut(item("gtlcore:dimensionally_transcendent_casing", 2))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:uruium_coil_block", 600)
                .itemsIn(item("gtceu:uruium_double_wire", 64),
                        item("gtceu:uruium_double_wire", 64),
                        item("gtceu:neutronium_ring", 16),
                        item("gtceu:vibramantium_bolt", 32),
                        item("gtceu:black_steel_foil", 64),
                        item("gtceu:cupronickel_foil", 64),
                        item("gtceu:ruthenium_trinium_americium_neutronate_foil", 64),
                        item("gtceu:hssg_foil", 64),
                        item("gtceu:styrene_butadiene_rubber_foil", 64))
                .fluidsIn(fluid("gtceu:molybdenum", 576))
                .itemsOut(item("kubejs:uruium_coil_block", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:woven_kevlar", 200)
                .itemsIn(item("kubejs:kevlar_fiber", 8), catalyst(circuit(8)))
                .itemsOut(item("kubejs:woven_kevlar", 1))
                .eu(120)
                .data("euTier", 2)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:highly_dense_polymer_plate", 350)
                .itemsIn(item("gtceu:carbon_nanotubes_plate", 1),
                        item("gtceu:double_cosmicneutronium_plate", 1),
                        item("gtceu:fullerene_polymer_matrix_pulp_plate", 1))
                .fluidsIn(fluid("gtceu:neutronium_doped_nanotubes", 2000))
                .itemsOut(item("kubejs:highly_dense_polymer_plate", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:low_frequency_laser", 320)
                .itemsIn(item("gtceu:red_garnet_rod", 1),
                        item("kubejs:red_halide_lamp", 1),
                        item("kubejs:highly_reflective_mirror", 1),
                        item("kubejs:non_linear_optical_lens", 1),
                        item("kubejs:smd_diode_optical", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 576))
                .itemsOut(item("kubejs:low_frequency_laser", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:medium_frequency_laser", 320)
                .itemsIn(item("gtceu:lazurite_rod", 1),
                        item("kubejs:green_halide_lamp", 1),
                        item("kubejs:highly_reflective_mirror", 1),
                        item("kubejs:non_linear_optical_lens", 1),
                        item("kubejs:smd_diode_optical", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 576))
                .itemsOut(item("kubejs:medium_frequency_laser", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:high_frequency_laser", 320)
                .itemsIn(item("gtceu:amethyst_rod", 1),
                        item("kubejs:blue_halide_lamp", 1),
                        item("kubejs:highly_reflective_mirror", 1),
                        item("kubejs:non_linear_optical_lens", 1),
                        item("kubejs:smd_diode_optical", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 576))
                .itemsOut(item("kubejs:high_frequency_laser", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:ballast", 290)
                .itemsIn(item("gtceu:fine_annealed_copper_wire", 2),
                        item("gtceu:resistor", 1),
                        item("gtceu:inductor", 1),
                        item("gtceu:double_annealed_copper_plate", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("kubejs:ballast", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "kubejs:laser_diode", 260)
                .itemsIn(item("gtceu:fine_gold_wire", 2),
                        item("kubejs:smd_diode_bioware", 1),
                        item("gtceu:amethyst_lens", 1),
                        item("gtceu:double_nichrome_plate", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 288))
                .itemsOut(item("kubejs:laser_diode", 1))
                .eu(980000)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:laser_cooling_unit", 300)
                .itemsIn(item("gtceu:fine_gold_wire", 4),
                        item("gtceu:frostproof_machine_casing", 1),
                        item("kubejs:laser_diode", 1),
                        tag("gtceu:circuits/hv", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 288))
                .itemsOut(item("kubejs:laser_cooling_unit", 1))
                .eu(1200000)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:empty_laser_cooling_container", 380)
                .itemsIn(item("gtceu:steel_plate", 8),
                        item("kubejs:laser_cooling_unit", 1),
                        item("kubejs:magnetic_trap", 1),
                        item("gtceu:double_magnalium_plate", 2))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("kubejs:empty_laser_cooling_container", 1))
                .eu(1150000)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:magnetic_trap", 480)
                .itemsIn(item("gtceu:enriched_naquadah_trinium_europium_duranide_double_wire", 2),
                        item("gtceu:frostproof_machine_casing", 1),
                        item("gtceu:double_kanthal_plate", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 432))
                .itemsOut(item("kubejs:magnetic_trap", 1))
                .eu(1000000)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:red_halide_lamp", 110)
                .itemsIn(item("gtceu:electrum_foil", 2),
                        item("gtceu:potassium_bromide_dust", 1),
                        item("gtceu:strontium_europium_aluminate_dust", 4),
                        item("gtceu:cubic_zirconia_plate", 2),
                        item("gtceu:maraging_steel_300_rod", 4),
                        item("gtceu:borosilicate_glass_ingot", 2),
                        item("kubejs:ballast", 1),
                        item("gtceu:glass_tube", 1),
                        item("gtceu:molybdenum_foil", 2))
                .fluidsIn(fluid("gtceu:nitrogen", 1000))
                .itemsOut(item("kubejs:red_halide_lamp", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "kubejs:green_halide_lamp", 110)
                .itemsIn(item("gtceu:electrum_foil", 2),
                        item("gtceu:iridium_chloride_dust", 1),
                        item("gtceu:strontium_europium_aluminate_dust", 4),
                        item("gtceu:cubic_zirconia_plate", 2),
                        item("gtceu:maraging_steel_300_rod", 4),
                        item("gtceu:borosilicate_glass_ingot", 2),
                        item("kubejs:ballast", 1),
                        item("gtceu:glass_tube", 1),
                        item("gtceu:molybdenum_foil", 2))
                .fluidsIn(fluid("gtceu:nitrogen", 1000))
                .itemsOut(item("kubejs:green_halide_lamp", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "kubejs:blue_halide_lamp", 110)
                .itemsIn(item("gtceu:electrum_foil", 2),
                        item("gtceu:titanium_trifluoride_dust", 1),
                        item("gtceu:strontium_europium_aluminate_dust", 4),
                        item("gtceu:cubic_zirconia_plate", 2),
                        item("gtceu:maraging_steel_300_rod", 4),
                        item("gtceu:borosilicate_glass_ingot", 2),
                        item("kubejs:ballast", 1),
                        item("gtceu:glass_tube", 1),
                        item("gtceu:molybdenum_foil", 2))
                .fluidsIn(fluid("gtceu:nitrogen", 1000))
                .itemsOut(item("kubejs:blue_halide_lamp", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "kubejs:electron_source", 200)
                .itemsIn(item("gtceu:mendelevium_plate", 1),
                        item("gtceu:radium_dust", 1),
                        item("gtceu:polyetheretherketone_plate", 6),
                        item("gtceu:polybenzimidazole_plate", 4),
                        item("gtceu:steel_plate", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("kubejs:electron_source", 1))
                .eu(750000)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:rotating_transparent_surface", 200)
                .itemsIn(item("gtceu:graphene_plate", 4), item("gtceu:uhv_electric_motor", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("kubejs:rotating_transparent_surface", 1))
                .eu(1250000)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtlcore:microfocus_x_ray_tube", 160)
                .itemsIn(item("gtceu:fine_enderium_wire", 4),
                        item("gtceu:echoite_rod", 1),
                        item("gtceu:glass_tube", 1),
                        item("gtceu:double_palladium_plate", 1))
                .itemsOut(item("gtlcore:microfocus_x_ray_tube", 1))
                .eu(8000)
                .data("euTier", 5)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
    }

    private static void part7(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "kubejs:cryogenic_interface", 160)
                .itemsIn(item("gtceu:double_graphene_plate", 1),
                        item("gtceu:graphene_foil", 8),
                        item("gtceu:fine_trinium_titanium_wire", 1),
                        item("gtceu:mendelevium_foil", 8),
                        item("gtceu:zirconium_carbide_plate", 2))
                .fluidsIn(fluid("gtceu:zylon", 72))
                .itemsOut(item("kubejs:cryogenic_interface", 1))
                .eu(8000)
                .data("euTier", 5)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:grating_lithography_mask", 200)
                .itemsIn(item("kubejs:lithography_mask", 1), item("gtceu:glass_lens", 1))
                .itemsOut(item("kubejs:grating_lithography_mask", 1))
                .eu(1920)
                .data("euTier", 4)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:ultrashort_pulse_laser", 270)
                .itemsIn(item("kubejs:diffractor_grating_mirror", 4),
                        item("gtceu:fine_borosilicate_glass_wire", 8),
                        item("kubejs:high_frequency_laser", 1),
                        item("kubejs:insulation_wire_assembly", 2),
                        item("gtceu:yellow_garnet_rod", 1),
                        item("gtceu:lapis_rod", 1),
                        item("gtceu:exquisite_olivine_gem", 1),
                        item("gtceu:ev_emitter", 1),
                        item("gtceu:double_platinum_plate", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 288))
                .itemsOut(item("kubejs:ultrashort_pulse_laser", 1))
                .eu(45000000)
                .data("euTier", 12)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:insulation_wire_assembly", 200)
                .itemsIn(item("gtceu:reinforced_epoxy_resin_rod", 1),
                        item("kubejs:aerographene", 1),
                        item("gtlcore:highly_insulating_foil", 1),
                        item("kubejs:memory_foam_block", 1),
                        item("gtceu:fullerene_polymer_matrix_pulp_foil", 1))
                .fluidsIn(fluid("gtceu:polyimide", 144))
                .itemsOut(item("kubejs:insulation_wire_assembly", 1))
                .eu(480)
                .data("euTier", 3)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:graviton_transducer", 600)
                .itemsIn(item("kubejs:quantumchromodynamic_protective_plating", 2),
                        item("kubejs:contained_reissner_nordstrom_singularity", 1),
                        item("kubejs:microwormhole_generator", 1),
                        item("kubejs:dark_matter", 1),
                        item("gtceu:uiv_sensor", 1))
                .fluidsIn(fluid("gtceu:neutronium", 144))
                .itemsOut(item("kubejs:graviton_transducer", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:solar_light_splitter", 200)
                .itemsIn(item("gtceu:laminated_glass", 1), item("gtceu:ruby_lens", 1), item("gtceu:emerald_lens", 1), item("gtceu:sapphire_lens", 1))
                .fluidsIn(fluid("gtceu:glowstone", 576))
                .itemsOut(item("kubejs:solar_light_splitter", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:atomic_casing", 50)
                .itemsIn(item("gtceu:naquadah_alloy_frame", 1),
                        item("gtceu:abyssalalloy_plate", 2),
                        item("gtceu:enriched_naquadah_plate", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:atomic_casing", 2))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtlcore:stellar_containment_casing", 140)
                .itemsIn(item("gtceu:trinium_frame", 1),
                        item("gtceu:trinium_screw", 16),
                        item("gtceu:uv_field_generator", 1),
                        item("gtceu:yttrium_barium_cuprate_quadruple_wire", 1),
                        item("gtceu:naquadah_alloy_rod", 4),
                        item("gtceu:double_highurabilityompoundteel_plate", 4))
                .fluidsIn(fluid("gtceu:neutronium", 144))
                .itemsOut(item("gtlcore:stellar_containment_casing", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "kubejs:naquadria_charge", 100)
                .itemsIn(item("gtceu:black_steel_frame", 1),
                        item("gtceu:titanium_bolt", 4),
                        item("gtceu:hmxexplosive_dust", 1),
                        item("gtceu:naquadria_dust", 1),
                        item("gtceu:uranium_plate", 1),
                        item("gtceu:osmium_bolt", 1),
                        item("gtceu:hexanitrohexaaxaisowurtzitane_dust", 1),
                        item("gtceu:thorium_plate", 1))
                .fluidsIn(fluid("gtceu:glyceryl_trinitrate", 1000))
                .itemsOut(item("kubejs:naquadria_charge", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtlcore:antifreeze_heatproof_machine_casing", 50)
                .itemsIn(item("gtceu:inconel_792_frame", 1),
                        item("gtceu:double_hsse_plate", 2),
                        item("gtceu:double_rhodium_plated_palladium_plate", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtlcore:antifreeze_heatproof_machine_casing", 2))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtlcore:pikyonium_machine_casing", 50)
                .itemsIn(item("gtceu:hastelloy_x_frame", 1), item("gtceu:pikyonium_plate", 6), catalyst(circuit(6)))
                .itemsOut(item("gtlcore:pikyonium_machine_casing", 2))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtlcore:oxidation_resistant_hastelloy_n_mechanical_casing", 50)
                .itemsIn(item("gtceu:hastelloy_n_frame", 1), item("gtceu:hastelloy_n_plate", 6), catalyst(circuit(6)))
                .itemsOut(item("gtlcore:oxidation_resistant_hastelloy_n_mechanical_casing", 2))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:precision_circuit_assembly_robot_mk1", 400)
                .itemsIn(item("gtceu:uv_robot_arm", 2),
                        item("gtceu:uv_sensor", 1),
                        tag("gtceu:circuits/uhv", 4),
                        item("gtceu:silver_nanoswarm", 1),
                        item("gtceu:pikyonium_plate", 2))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1440))
                .itemsOut(item("kubejs:precision_circuit_assembly_robot_mk1", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "kubejs:precision_circuit_assembly_robot_mk2", 400)
                .itemsIn(item("gtceu:uhv_robot_arm", 2),
                        item("gtceu:uhv_sensor", 1),
                        tag("gtceu:circuits/uev", 4),
                        item("gtceu:silver_nanoswarm", 1),
                        item("gtceu:pikyonium_plate", 2))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1440))
                .itemsOut(item("kubejs:precision_circuit_assembly_robot_mk2", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:precision_circuit_assembly_robot_mk3", 400)
                .itemsIn(item("gtceu:uev_robot_arm", 2),
                        item("gtceu:uev_sensor", 1),
                        tag("gtceu:circuits/uiv", 4),
                        item("gtceu:silver_nanoswarm", 1),
                        item("gtceu:pikyonium_plate", 2))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1440))
                .itemsOut(item("kubejs:precision_circuit_assembly_robot_mk3", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:precision_circuit_assembly_robot_mk4", 400)
                .itemsIn(item("gtceu:uiv_robot_arm", 2),
                        item("gtceu:uiv_sensor", 1),
                        tag("gtceu:circuits/uxv", 4),
                        item("gtceu:silver_nanoswarm", 1),
                        item("gtceu:pikyonium_plate", 2))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1440))
                .itemsOut(item("kubejs:precision_circuit_assembly_robot_mk4", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:precision_circuit_assembly_robot_mk5", 400)
                .itemsIn(item("gtceu:uxv_robot_arm", 2),
                        item("gtceu:uxv_sensor", 1),
                        tag("gtceu:circuits/opv", 4),
                        item("gtceu:silver_nanoswarm", 1),
                        item("gtceu:pikyonium_plate", 2))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1440))
                .itemsOut(item("kubejs:precision_circuit_assembly_robot_mk5", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "kubejs:smd_transistor_bioware", 100)
                .itemsIn(item("gtceu:fine_naquadah_alloy_wire", 8),
                        item("gtceu:germaniumtungstennitride_plate", 2),
                        item("gtceu:silicon_carbide_plate", 2))
                .fluidsIn(fluid("gtceu:polyimide", 288))
                .itemsOut(item("kubejs:smd_transistor_bioware", 16))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "sterile_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_capacitor_bioware", 100)
                .itemsIn(item("gtceu:fine_naquadah_alloy_wire", 8), item("gtceu:silicon_foil", 8), item("gtceu:naquadah_foil", 4))
                .fluidsIn(fluid("gtceu:polyimide", 288))
                .itemsOut(item("kubejs:smd_capacitor_bioware", 16))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "sterile_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_resistor_bioware", 100)
                .itemsIn(item("gtceu:fine_naquadah_alloy_wire", 8), item("gtceu:naquadria_plate", 1), item("gtceu:tritanium_plate", 1))
                .fluidsIn(fluid("gtceu:polyimide", 288))
                .itemsOut(item("kubejs:smd_resistor_bioware", 16))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "sterile_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_diode_bioware", 100)
                .itemsIn(item("gtceu:fine_naquadah_alloy_wire", 8), item("gtceu:lutetium_dust", 1), item("gtceu:tritanium_dust", 1))
                .fluidsIn(fluid("gtceu:polyimide", 288))
                .itemsOut(item("kubejs:smd_diode_bioware", 16))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "sterile_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_inductor_bioware", 100)
                .itemsIn(item("gtceu:fine_naquadah_alloy_wire", 8), item("gtceu:naquadah_alloy_ring", 1))
                .fluidsIn(fluid("gtceu:polyimide", 288))
                .itemsOut(item("kubejs:smd_inductor_bioware", 16))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "sterile_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_transistor_optical", 100)
                .itemsIn(item("gtceu:fine_dubnium_wire", 8),
                        item("gtceu:polyetheretherketone_foil", 4),
                        item("gtceu:nether_star_plate", 2),
                        item("gtceu:molybdenum_disilicide_plate", 2))
                .fluidsIn(fluid("gtceu:polyimide", 576))
                .itemsOut(item("kubejs:smd_transistor_optical", 16))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_capacitor_optical", 100)
                .itemsIn(item("gtceu:fine_dubnium_wire", 8), item("gtceu:polyetheretherketone_foil", 4), item("gtceu:tritanium_foil", 2))
                .fluidsIn(fluid("gtceu:polyimide", 576))
                .itemsOut(item("kubejs:smd_capacitor_optical", 16))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_resistor_optical", 100)
                .itemsIn(item("gtceu:fine_dubnium_wire", 8),
                        item("gtceu:polyetheretherketone_foil", 4),
                        item("gtceu:sodium_seaborgate_dust", 3),
                        item("gtceu:ender_eye_plate", 2))
                .fluidsIn(fluid("gtceu:polyimide", 576))
                .itemsOut(item("kubejs:smd_resistor_optical", 16))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_diode_optical", 100)
                .itemsIn(item("gtceu:fine_dubnium_wire", 8),
                        item("gtceu:polyetheretherketone_foil", 4),
                        item("gtceu:vanadium_gallium_plate", 2),
                        item("gtceu:beryllium_plate", 2))
                .fluidsIn(fluid("gtceu:polyimide", 576))
                .itemsOut(item("kubejs:smd_diode_optical", 16))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_inductor_optical", 100)
                .itemsIn(item("gtceu:fine_dubnium_wire", 8), item("gtceu:quantanium_ring", 1))
                .fluidsIn(fluid("gtceu:polyimide", 576))
                .itemsOut(item("kubejs:smd_inductor_optical", 16))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_transistor_exotic", 100)
                .itemsIn(item("gtceu:degenerate_rhenium_plate", 1), item("gtceu:dubnium_plate", 1), item("gtceu:duranium_foil", 2))
                .fluidsIn(fluid("gtceu:fullerene_polymer_matrix_pulp", 72))
                .itemsOut(item("kubejs:smd_transistor_exotic", 16))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
    }

    private static void part8(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "kubejs:smd_capacitor_exotic", 100)
                .itemsIn(item("gtceu:glowstone_plate", 1),
                        item("gtceu:quantum_plate", 1),
                        item("gtceu:cinobite_foil", 2),
                        item("gtceu:carbon_nanotubes_foil", 2))
                .fluidsIn(fluid("gtceu:fullerene_polymer_matrix_pulp", 72))
                .itemsOut(item("kubejs:smd_capacitor_exotic", 16))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_resistor_exotic", 100)
                .itemsIn(item("gtceu:fine_cinobite_wire", 4),
                        item("gtceu:quantum_dust", 1),
                        item("gtceu:indium_tin_barium_titanium_cuprate_foil", 2),
                        item("gtceu:enderite_foil", 2))
                .fluidsIn(fluid("gtceu:fullerene_polymer_matrix_pulp", 72))
                .itemsOut(item("kubejs:smd_resistor_exotic", 16))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_diode_exotic", 100)
                .itemsIn(item("gtceu:enderite_plate", 1),
                        item("gtceu:trinium_titanium_plate", 1),
                        item("gtceu:dubnium_foil", 2),
                        item("gtceu:quantum_foil", 2))
                .fluidsIn(fluid("gtceu:fullerene_polymer_matrix_pulp", 72))
                .itemsOut(item("kubejs:smd_diode_exotic", 16))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_inductor_exotic", 100)
                .itemsIn(item("gtceu:fine_cinobite_wire", 8), item("gtceu:adamantium_ring", 1))
                .fluidsIn(fluid("gtceu:fullerene_polymer_matrix_pulp", 72))
                .itemsOut(item("kubejs:smd_inductor_exotic", 16))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_transistor_cosmic", 100)
                .itemsIn(item("gtceu:fine_hastelloyx_78_wire", 8),
                        item("gtceu:degenerate_rhenium_plate", 4),
                        item("gtceu:hassium_plate", 1),
                        item("gtceu:polytetrafluoroethylene_foil", 2))
                .fluidsIn(fluid("gtceu:fullerene_polymer_matrix_pulp", 144))
                .itemsOut(item("kubejs:smd_transistor_cosmic", 16))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_capacitor_cosmic", 100)
                .itemsIn(item("gtceu:fine_hastelloyx_78_wire", 8),
                        item("gtceu:graphene_plate", 4),
                        item("gtceu:taranium_foil", 4),
                        item("gtceu:polycaprolactam_foil", 2))
                .fluidsIn(fluid("gtceu:fullerene_polymer_matrix_pulp", 144))
                .itemsOut(item("kubejs:smd_capacitor_cosmic", 16))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_resistor_cosmic", 100)
                .itemsIn(item("gtceu:fine_hastelloyx_78_wire", 8),
                        item("gtceu:black_titanium_plate", 4),
                        item("gtceu:superheavy_l_alloy_plate", 2),
                        item("gtceu:naquadah_alloy_foil", 2))
                .fluidsIn(fluid("gtceu:fullerene_polymer_matrix_pulp", 144))
                .itemsOut(item("kubejs:smd_resistor_cosmic", 16))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_diode_cosmic", 100)
                .itemsIn(item("gtceu:fine_hastelloyx_78_wire", 8),
                        item("gtceu:abyssalalloy_plate", 4),
                        item("gtceu:superheavy_h_alloy_plate", 2),
                        item("gtceu:niobium_nitride_foil", 2))
                .fluidsIn(fluid("gtceu:fullerene_polymer_matrix_pulp", 144))
                .itemsOut(item("kubejs:smd_diode_cosmic", 16))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_inductor_cosmic", 100)
                .itemsIn(item("gtceu:fine_hastelloyx_78_wire", 8), item("gtceu:vibranium_ring", 1))
                .fluidsIn(fluid("gtceu:fullerene_polymer_matrix_pulp", 144))
                .itemsOut(item("kubejs:smd_inductor_cosmic", 16))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_capacitor_supracausal", 400)
                .itemsIn(catalyst(item("kubejs:microwormhole_generator", 1)), item("gtceu:adamantine_plate", 1))
                .fluidsIn(fluid("gtceu:radox", 144))
                .itemsOut(item("kubejs:smd_capacitor_supracausal", 32))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_diode_supracausal", 400)
                .itemsIn(catalyst(item("kubejs:microwormhole_generator", 1)), item("gtceu:vibramantium_plate", 1))
                .fluidsIn(fluid("gtceu:radox", 144))
                .itemsOut(item("kubejs:smd_diode_supracausal", 32))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_transistor_supracausal", 400)
                .itemsIn(catalyst(item("kubejs:microwormhole_generator", 1)), item("gtceu:neutronium_plate", 1))
                .fluidsIn(fluid("gtceu:radox", 144))
                .itemsOut(item("kubejs:smd_transistor_supracausal", 32))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_resistor_supracausal", 400)
                .itemsIn(catalyst(item("kubejs:microwormhole_generator", 1)), item("gtceu:fullerene_polymer_matrix_pulp_foil", 1))
                .fluidsIn(fluid("gtceu:radox", 144))
                .itemsOut(item("kubejs:smd_resistor_supracausal", 32))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:smd_inductor_supracausal", 400)
                .itemsIn(catalyst(item("kubejs:microwormhole_generator", 1)), item("gtceu:draconium_ring", 1))
                .fluidsIn(fluid("gtceu:radox", 144))
                .itemsOut(item("kubejs:smd_inductor_supracausal", 32))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:huge_input_hatch_lv", 200)
                .itemsIn(item("gtceu:lv_input_hatch", 1), item("gtceu:lv_super_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:lv_huge_input_hatch", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:huge_output_hatch_lv", 200)
                .itemsIn(item("gtceu:lv_output_hatch", 1), item("gtceu:lv_super_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:lv_huge_output_hatch", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:huge_input_hatch_mv", 200)
                .itemsIn(item("gtceu:mv_input_hatch", 1), item("gtceu:mv_super_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:mv_huge_input_hatch", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:huge_output_hatch_mv", 200)
                .itemsIn(item("gtceu:mv_output_hatch", 1), item("gtceu:mv_super_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:mv_huge_output_hatch", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:huge_input_hatch_hv", 200)
                .itemsIn(item("gtceu:hv_input_hatch", 1), item("gtceu:hv_super_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:hv_huge_input_hatch", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:huge_output_hatch_hv", 200)
                .itemsIn(item("gtceu:hv_output_hatch", 1), item("gtceu:hv_super_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:hv_huge_output_hatch", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:huge_input_hatch_ev", 200)
                .itemsIn(item("gtceu:ev_input_hatch", 1), item("gtceu:ev_super_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:ev_huge_input_hatch", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:huge_output_hatch_ev", 200)
                .itemsIn(item("gtceu:ev_output_hatch", 1), item("gtceu:ev_super_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:ev_huge_output_hatch", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:huge_input_hatch_iv", 200)
                .itemsIn(item("gtceu:iv_input_hatch", 1), item("gtceu:iv_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:iv_huge_input_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:huge_output_hatch_iv", 200)
                .itemsIn(item("gtceu:iv_output_hatch", 1), item("gtceu:iv_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:iv_huge_output_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:huge_input_hatch_luv", 200)
                .itemsIn(item("gtceu:luv_input_hatch", 1), item("gtceu:luv_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:luv_huge_input_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:huge_output_hatch_luv", 200)
                .itemsIn(item("gtceu:luv_output_hatch", 1), item("gtceu:luv_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:luv_huge_output_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:huge_input_hatch_zpm", 200)
                .itemsIn(item("gtceu:zpm_input_hatch", 1), item("gtceu:zpm_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:zpm_huge_input_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:huge_output_hatch_zpm", 200)
                .itemsIn(item("gtceu:zpm_output_hatch", 1), item("gtceu:zpm_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:zpm_huge_output_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
    }

    private static void part9(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "gtceu:huge_input_hatch_uv", 200)
                .itemsIn(item("gtceu:uv_input_hatch", 1), item("gtceu:uv_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:uv_huge_input_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:huge_output_hatch_uv", 200)
                .itemsIn(item("gtceu:uv_output_hatch", 1), item("gtceu:uv_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:uv_huge_output_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:huge_input_hatch_uhv", 200)
                .itemsIn(item("gtceu:uhv_input_hatch", 1), item("gtceu:uhv_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:uhv_huge_input_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:huge_output_hatch_uhv", 200)
                .itemsIn(item("gtceu:uhv_output_hatch", 1), item("gtceu:uhv_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:uhv_huge_output_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:huge_input_hatch_uev", 200)
                .itemsIn(item("gtceu:uev_input_hatch", 1), item("gtceu:uev_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:uev_huge_input_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:huge_output_hatch_uev", 200)
                .itemsIn(item("gtceu:uev_output_hatch", 1), item("gtceu:uev_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:uev_huge_output_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:huge_input_hatch_uiv", 200)
                .itemsIn(item("gtceu:uiv_input_hatch", 1), item("gtceu:uiv_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:uiv_huge_input_hatch", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:huge_output_hatch_uiv", 200)
                .itemsIn(item("gtceu:uiv_output_hatch", 1), item("gtceu:uiv_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:uiv_huge_output_hatch", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:huge_input_hatch_uxv", 200)
                .itemsIn(item("gtceu:uxv_input_hatch", 1), item("gtceu:uxv_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:uxv_huge_input_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:huge_output_hatch_uxv", 200)
                .itemsIn(item("gtceu:uxv_output_hatch", 1), item("gtceu:uxv_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:uxv_huge_output_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:huge_input_hatch_opv", 200)
                .itemsIn(item("gtceu:opv_input_hatch", 1), item("gtceu:opv_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:opv_huge_input_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:huge_output_hatch_opv", 200)
                .itemsIn(item("gtceu:opv_output_hatch", 1), item("gtceu:opv_quantum_tank", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtceu:opv_huge_output_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:large_gas_collector", 400)
                .itemsIn(item("gtceu:mv_gas_collector", 1),
                        item("gtceu:hv_gas_collector", 1),
                        item("gtceu:ev_gas_collector", 1),
                        item("gtceu:mv_field_generator", 2),
                        item("gtceu:hv_field_generator", 2),
                        item("gtceu:ev_field_generator", 2),
                        tag("gtceu:circuits/luv", 2),
                        item("gtceu:iridium_huge_fluid_pipe", 1),
                        item("gtceu:double_sterling_silver_plate", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1296))
                .itemsOut(item("gtceu:large_gas_collector", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:large_incubator", 800)
                .itemsIn(item("gtceu:incubator", 1),
                        item("gtceu:luv_field_generator", 4),
                        item("gtceu:luv_sensor", 4),
                        item("gtceu:luv_fluid_regulator", 4),
                        item("gtceu:indium_tin_barium_titanium_cuprate_octal_wire", 4),
                        item("gtceu:laminated_glass", 16))
                .fluidsIn(fluid("gtceu:polytetrafluoroethylene", 1440))
                .itemsOut(item("gtceu:large_incubator", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "kubejs:accelerated_pipeline", 400)
                .itemsIn(item("gtceu:europium_quadruple_fluid_pipe", 1),
                        item("gtceu:luv_voltage_coil", 2),
                        tag("gtceu:circuits/luv", 1),
                        item("gtceu:niobium_nitride_single_cable", 1),
                        item("gtceu:copper76_dust", 1),
                        item("gtceu:double_neodymium_plate", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 288))
                .itemsOut(item("kubejs:accelerated_pipeline", 1))
                .eu(7680)
                .data("euTier", 5)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtlcore:lafium_mechanical_casing", 50)
                .itemsIn(item("gtceu:enriched_naquadah_frame", 1), item("gtceu:lafium_plate", 6), catalyst(circuit(6)))
                .itemsOut(item("gtlcore:lafium_mechanical_casing", 2))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:module_connector", 400)
                .itemsIn(item("gtceu:hv_item_passthrough_hatch", 64),
                        item("gtceu:hv_fluid_passthrough_hatch", 64),
                        tag("gtceu:circuits/zpm", 2),
                        item("gtceu:trinium_single_cable", 4),
                        item("gtceu:double_manganese_plate", 16),
                        item("gtceu:double_technetium_plate", 64))
                .fluidsIn(fluid("gtceu:soldering_alloy", 2880))
                .itemsOut(item("kubejs:module_connector", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "kubejs:module_base", 400)
                .itemsIn(item("kubejs:high_strength_concrete", 1), item("gtceu:technetium_plate", 4), item("gtceu:osmium_plate", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 288))
                .itemsOut(item("kubejs:module_base", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:luv_solar_panel", 1200)
                .itemsIn(item("kubejs:pm_wafer", 4),
                        item("gtceu:solar_panel", 16),
                        item("gtceu:ulv_solar_panel", 16),
                        item("gtceu:lv_solar_panel", 16),
                        item("gtceu:cosmicneutronium_quadruple_wire", 2),
                        item("gtceu:fusion_glass", 4),
                        item("gtceu:double_hastelloyk_243_plate", 4))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 576))
                .itemsOut(item("gtceu:luv_solar_panel", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:zpm_solar_panel", 1200)
                .itemsIn(item("kubejs:fm_wafer", 4),
                        item("gtceu:mv_solar_panel", 16),
                        item("gtceu:hv_solar_panel", 16),
                        item("gtceu:ev_solar_panel", 16),
                        item("gtceu:cosmicneutronium_hex_wire", 2),
                        item("gtceu:fusion_glass", 16),
                        item("gtceu:double_vibranium_plate", 16))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1296))
                .itemsOut(item("gtceu:zpm_solar_panel", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:uv_solar_panel", 1200)
                .itemsIn(item("kubejs:fm_wafer", 16),
                        item("gtceu:iv_solar_panel", 16),
                        item("gtceu:luv_solar_panel", 16),
                        item("gtceu:zpm_solar_panel", 16),
                        item("gtceu:infinity_hex_wire", 2),
                        item("gtceu:fusion_glass", 64),
                        item("gtceu:double_neutronium_plate", 64))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 576))
                .itemsOut(item("gtceu:uv_solar_panel", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtlcore:manipulator", 400)
                .itemsIn(item("gtceu:neutron_reflector", 2),
                        tag("gtceu:circuits/uhv", 4),
                        item("gtceu:uev_robot_arm", 1),
                        item("gtceu:inconel_792_bolt", 32),
                        item("gtceu:diamond_screw", 16),
                        item("gtceu:double_iridium_plate", 4),
                        item("gtceu:double_zeron_100_plate", 8))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 576))
                .itemsOut(item("gtlcore:manipulator", 1))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:wyvern_energy_core", 2400)
                .itemsIn(item("kubejs:wyvern_core", 16),
                        item("kubejs:draconium_block_charged", 64),
                        item("gtceu:iv_lapotronic_battery", 64),
                        item("gtceu:luv_lapotronic_battery", 64),
                        item("gtceu:double_draconium_plate", 64))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 5760))
                .itemsOut(item("kubejs:wyvern_energy_core", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:integrated_ore_processor", 1000)
                .itemsIn(item("gtceu:large_maceration_tower", 1),
                        item("gtceu:large_centrifuge", 1),
                        item("gtceu:large_sifting_funnel", 1),
                        item("gtceu:large_chemical_bath", 1),
                        item("gtceu:zpm_robot_arm", 8),
                        item("gtceu:zpm_electric_pump", 8),
                        item("gtceu:zpm_conveyor_module", 8),
                        tag("gtceu:circuits/uhv", 4),
                        item("gtceu:double_hsss_plate", 16))
                .fluidsIn(fluid("gtceu:duranium", 2880))
                .itemsOut(item("gtceu:integrated_ore_processor", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtlcore:dimension_connection_casing", 400)
                .itemsIn(item("gtceu:draconium_frame", 1),
                        item("kubejs:dimensional_bridge_casing", 1),
                        item("gtceu:periodicium_block", 1),
                        item("gtceu:double_mithril_plate", 8),
                        item("gtceu:cosmic_plate", 4),
                        item("gtceu:double_shirabon_plate", 2))
                .itemsOut(item("gtlcore:dimension_connection_casing", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:magnetohydrodynamicallyconstrainedstarmatter_helmet", 200)
                .itemsIn(catalyst(item("gtceu:spacetime_nanoswarm", 1)),
                        catalyst(item("gtceu:cosmicneutronium_nanoswarm", 1)),
                        item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_ingot", 50),
                        item("kubejs:command_block_core", 1),
                        catalyst(circuit(1)))
                .itemsOut(item("kubejs:magnetohydrodynamicallyconstrainedstarmatter_helmet", 1))
                .eu(131941395333120L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:magnetohydrodynamicallyconstrainedstarmatter_chestplate", 200)
                .itemsIn(catalyst(item("gtceu:spacetime_nanoswarm", 1)),
                        catalyst(item("gtceu:cosmicneutronium_nanoswarm", 1)),
                        item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_ingot", 80),
                        item("kubejs:command_block_core", 1),
                        catalyst(circuit(2)))
                .itemsOut(item("kubejs:magnetohydrodynamicallyconstrainedstarmatter_chestplate", 1))
                .eu(131941395333120L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:magnetohydrodynamicallyconstrainedstarmatter_leggings", 200)
                .itemsIn(catalyst(item("gtceu:spacetime_nanoswarm", 1)),
                        catalyst(item("gtceu:cosmicneutronium_nanoswarm", 1)),
                        item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_ingot", 70),
                        item("kubejs:command_block_core", 1),
                        catalyst(circuit(3)))
                .itemsOut(item("kubejs:magnetohydrodynamicallyconstrainedstarmatter_leggings", 1))
                .eu(131941395333120L)
                .data("euTier", 14)
                .save(sink);
    }

    private static void part10(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "kubejs:magnetohydrodynamicallyconstrainedstarmatter_boots", 200)
                .itemsIn(catalyst(item("gtceu:spacetime_nanoswarm", 1)),
                        catalyst(item("gtceu:cosmicneutronium_nanoswarm", 1)),
                        item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_ingot", 40),
                        item("kubejs:command_block_core", 1),
                        catalyst(circuit(4)))
                .itemsOut(item("kubejs:magnetohydrodynamicallyconstrainedstarmatter_boots", 1))
                .eu(131941395333120L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtlcore:echo_casing", 200)
                .itemsIn(item("gtceu:europium_frame", 1),
                        item("kubejs:reinforced_echo_shard", 1),
                        item("gtceu:double_hsse_plate", 6),
                        catalyst(circuit(6)))
                .itemsOut(item("gtlcore:echo_casing", 2))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:two_way_foil", 200)
                .itemsIn(item("gtceu:chaos_foil", 1), item("kubejs:hyper_stable_self_healing_adhesive", 1), item("kubejs:cosmic_fabric", 1))
                .itemsOut(item("kubejs:two_way_foil", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:force_field_glass", 400)
                .itemsIn(item("gtceu:laminated_glass", 1),
                        item("gtceu:uhv_field_generator", 1),
                        item("gtceu:long_naquadah_alloy_rod", 4),
                        item("gtceu:long_mithril_rod", 2),
                        item("gtceu:double_uranium_rhodium_dinaquadide_plate", 4),
                        item("gtceu:double_naquadah_alloy_plate", 2))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1296))
                .itemsOut(item("kubejs:force_field_glass", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtlcore:molecular_casing", 400)
                .itemsIn(item("gtceu:high_power_casing", 1),
                        item("gtceu:double_battery_alloy_plate", 4),
                        item("gtceu:iv_emitter", 1),
                        item("gtceu:darmstadtium_ring", 24),
                        item("gtceu:tungsten_foil", 12),
                        item("gtceu:ruridit_foil", 12),
                        item("gtceu:tungsten_steel_foil", 24),
                        item("gtceu:rhodium_plate", 6),
                        item("gtceu:double_ruthenium_plate", 4))
                .fluidsIn(fluid("gtceu:niobium_nitride", 864))
                .itemsOut(item("gtlcore:molecular_casing", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:spacetime_assembly_line_casing", 400)
                .itemsIn(item("gtceu:assembly_line_casing", 1),
                        item("gtceu:uhv_emitter", 1),
                        item("gtceu:uev_electric_motor", 4),
                        item("gtceu:uev_conveyor_module", 2),
                        item("gtceu:uev_electric_piston", 2),
                        tag("gtceu:circuits/uev", 2),
                        item("gtceu:double_zinc_plate", 8))
                .fluidsIn(fluid("gtceu:liquid_degenerate_rhenium", 200))
                .itemsOut(item("kubejs:spacetime_assembly_line_casing", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:electric_implosion_compressor", 600)
                .itemsIn(item("gtceu:implosion_compressor", 4),
                        item("gtceu:luv_transformer_16a", 4),
                        item("gtceu:luv_diode", 4),
                        item("gtceu:luv_field_generator", 8),
                        item("gtceu:tritanium_hex_cable", 16),
                        item("gtceu:dense_obsidian_plate", 4),
                        item("gtceu:dense_tungsten_steel_plate", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1296))
                .itemsOut(item("gtceu:electric_implosion_compressor", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:steam_mega_turbine", 1200)
                .itemsIn(item("gtceu:steam_large_turbine", 8),
                        tag("gtceu:circuits/iv", 16),
                        item("gtceu:ev_electric_pump", 4),
                        item("gtceu:ev_electric_piston", 8),
                        item("gtceu:black_bronze_turbine_blade", 8),
                        item("gtceu:double_molybdenum_plate", 8),
                        item("gtceu:double_steel_plate", 32))
                .itemsOut(item("gtceu:steam_mega_turbine", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:gas_mega_turbine", 1200)
                .itemsIn(item("gtceu:gas_large_turbine", 8),
                        tag("gtceu:circuits/luv", 16),
                        item("gtceu:ev_electric_pump", 8),
                        item("gtceu:ev_electric_piston", 32),
                        item("gtceu:neodymium_turbine_blade", 8),
                        item("gtceu:double_sterling_silver_plate", 8),
                        item("gtceu:double_stainless_steel_plate", 32))
                .itemsOut(item("gtceu:gas_mega_turbine", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:rocket_mega_turbine", 1200)
                .itemsIn(item("gtceu:rocket_large_turbine", 8),
                        tag("gtceu:circuits/zpm", 16),
                        item("gtceu:iv_electric_motor", 4),
                        item("gtceu:iv_electric_piston", 8),
                        item("gtceu:tungsten_turbine_blade", 8),
                        item("gtceu:double_vanadium_steel_plate", 8),
                        item("gtceu:double_titanium_plate", 32))
                .itemsOut(item("gtceu:rocket_mega_turbine", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:plasma_mega_turbine", 1200)
                .itemsIn(item("gtceu:plasma_large_turbine", 8),
                        tag("gtceu:circuits/uv", 16),
                        item("gtceu:iv_electric_pump", 8),
                        item("gtceu:iv_electric_piston", 16),
                        item("gtceu:osmiridium_turbine_blade", 8),
                        item("gtceu:double_ultimet_plate", 8),
                        item("gtceu:double_tungsten_steel_plate", 32))
                .itemsOut(item("gtceu:plasma_mega_turbine", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:chemical_energy_devourer", 1200)
                .itemsIn(item("gtceu:extreme_combustion_engine", 4),
                        item("gtceu:iv_field_generator", 4),
                        item("gtceu:iv_emitter", 8),
                        item("gtceu:iv_electric_pump", 8),
                        item("gtceu:ev_fluid_regulator", 16),
                        item("gtceu:small_tungsten_spring", 8),
                        item("gtceu:small_vanadium_gallium_spring", 8),
                        item("gtceu:luv_transformer_4a", 8),
                        item("gtceu:dense_tungsten_steel_plate", 4))
                .fluidsIn(fluid("gtceu:lubricant", 10000))
                .itemsOut(item("gtceu:chemical_energy_devourer", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtlcore:degenerate_rhenium_constrained_casing", 1200)
                .itemsIn(catalyst(circuit(6)), item("gtceu:quantanium_frame", 1), item("gtceu:degenerate_rhenium_plate", 6))
                .itemsOut(item("gtlcore:degenerate_rhenium_constrained_casing", 2))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtlcore:rhenium_reinforced_energy_glass", 1200)
                .itemsIn(item("gtceu:fusion_glass", 4), item("gtceu:degenerate_rhenium_plate", 6))
                .itemsOut(item("gtlcore:rhenium_reinforced_energy_glass", 2))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:petrochemical_plant", 1000)
                .itemsIn(item("gtceu:watertight_steel_frame", 16),
                        item("gtceu:large_distillery", 8),
                        item("gtceu:large_cracker", 4),
                        item("gtceu:chemical_plant", 1),
                        tag("gtceu:circuits/uhv", 4),
                        item("gtceu:zpm_emitter", 4),
                        item("gtceu:zpm_fluid_regulator", 16),
                        item("gtceu:stainless_steel_nonuple_fluid_pipe", 16),
                        item("gtceu:double_stainless_steel_plate", 32))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1296))
                .itemsOut(item("gtceu:petrochemical_plant", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:iv_16384a_laser_target_hatch", 2400)
                .itemsIn(item("gtceu:iv_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:iv_sensor", 8),
                        item("gtceu:iv_electric_pump", 8),
                        item("gtceu:platinum_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:iv_16384a_laser_target_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:iv_16384a_laser_source_hatch", 2400)
                .itemsIn(item("gtceu:iv_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:iv_emitter", 8),
                        item("gtceu:iv_electric_pump", 8),
                        item("gtceu:platinum_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:iv_16384a_laser_source_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:iv_65536a_laser_target_hatch", 4800)
                .itemsIn(item("gtceu:iv_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:iv_sensor", 16),
                        item("gtceu:iv_electric_pump", 16),
                        item("gtceu:platinum_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:iv_65536a_laser_target_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:iv_65536a_laser_source_hatch", 4800)
                .itemsIn(item("gtceu:iv_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:iv_emitter", 16),
                        item("gtceu:iv_electric_pump", 16),
                        item("gtceu:platinum_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:iv_65536a_laser_source_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:iv_262144a_laser_target_hatch", 9600)
                .itemsIn(item("gtceu:iv_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:iv_sensor", 32),
                        item("gtceu:iv_electric_pump", 32),
                        item("gtceu:platinum_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:iv_262144a_laser_target_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:iv_262144a_laser_source_hatch", 9600)
                .itemsIn(item("gtceu:iv_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:iv_emitter", 32),
                        item("gtceu:iv_electric_pump", 32),
                        item("gtceu:platinum_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:iv_262144a_laser_source_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:iv_1048576a_laser_target_hatch", 19200)
                .itemsIn(item("gtceu:iv_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:iv_sensor", 64),
                        item("gtceu:iv_electric_pump", 64),
                        item("gtceu:platinum_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:iv_1048576a_laser_target_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:iv_1048576a_laser_source_hatch", 19200)
                .itemsIn(item("gtceu:iv_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:iv_emitter", 64),
                        item("gtceu:iv_electric_pump", 64),
                        item("gtceu:platinum_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:iv_1048576a_laser_source_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:iv_4194304a_laser_target_hatch", 38400)
                .itemsIn(item("gtceu:iv_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:iv_sensor", 128),
                        item("gtceu:iv_electric_pump", 128),
                        item("gtceu:platinum_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:iv_4194304a_laser_target_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:iv_4194304a_laser_source_hatch", 38400)
                .itemsIn(item("gtceu:iv_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:iv_emitter", 128),
                        item("gtceu:iv_electric_pump", 128),
                        item("gtceu:platinum_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:iv_4194304a_laser_source_hatch", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:luv_16384a_laser_target_hatch", 2400)
                .itemsIn(item("gtceu:luv_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:luv_sensor", 8),
                        item("gtceu:luv_electric_pump", 8),
                        item("gtceu:niobium_titanium_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:luv_16384a_laser_target_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:luv_16384a_laser_source_hatch", 2400)
                .itemsIn(item("gtceu:luv_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:luv_emitter", 8),
                        item("gtceu:luv_electric_pump", 8),
                        item("gtceu:niobium_titanium_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:luv_16384a_laser_source_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:luv_65536a_laser_target_hatch", 4800)
                .itemsIn(item("gtceu:luv_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:luv_sensor", 16),
                        item("gtceu:luv_electric_pump", 16),
                        item("gtceu:niobium_titanium_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:luv_65536a_laser_target_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
    }

    private static void part11(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "gtceu:luv_65536a_laser_source_hatch", 4800)
                .itemsIn(item("gtceu:luv_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:luv_emitter", 16),
                        item("gtceu:luv_electric_pump", 16),
                        item("gtceu:niobium_titanium_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:luv_65536a_laser_source_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:luv_262144a_laser_target_hatch", 9600)
                .itemsIn(item("gtceu:luv_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:luv_sensor", 32),
                        item("gtceu:luv_electric_pump", 32),
                        item("gtceu:niobium_titanium_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:luv_262144a_laser_target_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:luv_262144a_laser_source_hatch", 9600)
                .itemsIn(item("gtceu:luv_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:luv_emitter", 32),
                        item("gtceu:luv_electric_pump", 32),
                        item("gtceu:niobium_titanium_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:luv_262144a_laser_source_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:luv_1048576a_laser_target_hatch", 19200)
                .itemsIn(item("gtceu:luv_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:luv_sensor", 64),
                        item("gtceu:luv_electric_pump", 64),
                        item("gtceu:niobium_titanium_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:luv_1048576a_laser_target_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:luv_1048576a_laser_source_hatch", 19200)
                .itemsIn(item("gtceu:luv_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:luv_emitter", 64),
                        item("gtceu:luv_electric_pump", 64),
                        item("gtceu:niobium_titanium_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:luv_1048576a_laser_source_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:luv_4194304a_laser_target_hatch", 38400)
                .itemsIn(item("gtceu:luv_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:luv_sensor", 128),
                        item("gtceu:luv_electric_pump", 128),
                        item("gtceu:niobium_titanium_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:luv_4194304a_laser_target_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:luv_4194304a_laser_source_hatch", 38400)
                .itemsIn(item("gtceu:luv_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:luv_emitter", 128),
                        item("gtceu:luv_electric_pump", 128),
                        item("gtceu:niobium_titanium_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:luv_4194304a_laser_source_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:zpm_16384a_laser_target_hatch", 2400)
                .itemsIn(item("gtceu:zpm_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:zpm_sensor", 8),
                        item("gtceu:zpm_electric_pump", 8),
                        item("gtceu:vanadium_gallium_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:zpm_16384a_laser_target_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:zpm_16384a_laser_source_hatch", 2400)
                .itemsIn(item("gtceu:zpm_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:zpm_emitter", 8),
                        item("gtceu:zpm_electric_pump", 8),
                        item("gtceu:vanadium_gallium_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:zpm_16384a_laser_source_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:zpm_65536a_laser_target_hatch", 4800)
                .itemsIn(item("gtceu:zpm_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:zpm_sensor", 16),
                        item("gtceu:zpm_electric_pump", 16),
                        item("gtceu:vanadium_gallium_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:zpm_65536a_laser_target_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:zpm_65536a_laser_source_hatch", 4800)
                .itemsIn(item("gtceu:zpm_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:zpm_emitter", 16),
                        item("gtceu:zpm_electric_pump", 16),
                        item("gtceu:vanadium_gallium_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:zpm_65536a_laser_source_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:zpm_262144a_laser_target_hatch", 9600)
                .itemsIn(item("gtceu:zpm_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:zpm_sensor", 32),
                        item("gtceu:zpm_electric_pump", 32),
                        item("gtceu:vanadium_gallium_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:zpm_262144a_laser_target_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:zpm_262144a_laser_source_hatch", 9600)
                .itemsIn(item("gtceu:zpm_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:zpm_emitter", 32),
                        item("gtceu:zpm_electric_pump", 32),
                        item("gtceu:vanadium_gallium_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:zpm_262144a_laser_source_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:zpm_1048576a_laser_target_hatch", 19200)
                .itemsIn(item("gtceu:zpm_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:zpm_sensor", 64),
                        item("gtceu:zpm_electric_pump", 64),
                        item("gtceu:vanadium_gallium_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:zpm_1048576a_laser_target_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:zpm_1048576a_laser_source_hatch", 19200)
                .itemsIn(item("gtceu:zpm_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:zpm_emitter", 64),
                        item("gtceu:zpm_electric_pump", 64),
                        item("gtceu:vanadium_gallium_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:zpm_1048576a_laser_source_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:zpm_4194304a_laser_target_hatch", 38400)
                .itemsIn(item("gtceu:zpm_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:zpm_sensor", 128),
                        item("gtceu:zpm_electric_pump", 128),
                        item("gtceu:vanadium_gallium_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:zpm_4194304a_laser_target_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:zpm_4194304a_laser_source_hatch", 38400)
                .itemsIn(item("gtceu:zpm_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:zpm_emitter", 128),
                        item("gtceu:zpm_electric_pump", 128),
                        item("gtceu:vanadium_gallium_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:zpm_4194304a_laser_source_hatch", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:uv_16384a_laser_target_hatch", 2400)
                .itemsIn(item("gtceu:uv_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:uv_sensor", 8),
                        item("gtceu:uv_electric_pump", 8),
                        item("gtceu:yttrium_barium_cuprate_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:uv_16384a_laser_target_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:uv_16384a_laser_source_hatch", 2400)
                .itemsIn(item("gtceu:uv_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:uv_emitter", 8),
                        item("gtceu:uv_electric_pump", 8),
                        item("gtceu:yttrium_barium_cuprate_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:uv_16384a_laser_source_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:uv_65536a_laser_target_hatch", 4800)
                .itemsIn(item("gtceu:uv_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:uv_sensor", 16),
                        item("gtceu:uv_electric_pump", 16),
                        item("gtceu:yttrium_barium_cuprate_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:uv_65536a_laser_target_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:uv_65536a_laser_source_hatch", 4800)
                .itemsIn(item("gtceu:uv_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:uv_emitter", 16),
                        item("gtceu:uv_electric_pump", 16),
                        item("gtceu:yttrium_barium_cuprate_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:uv_65536a_laser_source_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:uv_262144a_laser_target_hatch", 9600)
                .itemsIn(item("gtceu:uv_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:uv_sensor", 32),
                        item("gtceu:uv_electric_pump", 32),
                        item("gtceu:yttrium_barium_cuprate_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:uv_262144a_laser_target_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:uv_262144a_laser_source_hatch", 9600)
                .itemsIn(item("gtceu:uv_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:uv_emitter", 32),
                        item("gtceu:uv_electric_pump", 32),
                        item("gtceu:yttrium_barium_cuprate_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:uv_262144a_laser_source_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:uv_1048576a_laser_target_hatch", 19200)
                .itemsIn(item("gtceu:uv_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:uv_sensor", 64),
                        item("gtceu:uv_electric_pump", 64),
                        item("gtceu:yttrium_barium_cuprate_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:uv_1048576a_laser_target_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:uv_1048576a_laser_source_hatch", 19200)
                .itemsIn(item("gtceu:uv_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:uv_emitter", 64),
                        item("gtceu:uv_electric_pump", 64),
                        item("gtceu:yttrium_barium_cuprate_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:uv_1048576a_laser_source_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:uv_4194304a_laser_target_hatch", 38400)
                .itemsIn(item("gtceu:uv_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:uv_sensor", 128),
                        item("gtceu:uv_electric_pump", 128),
                        item("gtceu:yttrium_barium_cuprate_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:uv_4194304a_laser_target_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:uv_4194304a_laser_source_hatch", 38400)
                .itemsIn(item("gtceu:uv_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:uv_emitter", 128),
                        item("gtceu:uv_electric_pump", 128),
                        item("gtceu:yttrium_barium_cuprate_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:uv_4194304a_laser_source_hatch", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:uhv_16384a_laser_target_hatch", 2400)
                .itemsIn(item("gtceu:uhv_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:uhv_sensor", 8),
                        item("gtceu:uhv_electric_pump", 8),
                        item("gtceu:europium_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:uhv_16384a_laser_target_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
    }

    private static void part12(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "gtceu:uhv_16384a_laser_source_hatch", 2400)
                .itemsIn(item("gtceu:uhv_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:uhv_emitter", 8),
                        item("gtceu:uhv_electric_pump", 8),
                        item("gtceu:europium_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:uhv_16384a_laser_source_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:uhv_65536a_laser_target_hatch", 4800)
                .itemsIn(item("gtceu:uhv_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:uhv_sensor", 16),
                        item("gtceu:uhv_electric_pump", 16),
                        item("gtceu:europium_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:uhv_65536a_laser_target_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:uhv_65536a_laser_source_hatch", 4800)
                .itemsIn(item("gtceu:uhv_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:uhv_emitter", 16),
                        item("gtceu:uhv_electric_pump", 16),
                        item("gtceu:europium_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:uhv_65536a_laser_source_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:uhv_262144a_laser_target_hatch", 9600)
                .itemsIn(item("gtceu:uhv_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:uhv_sensor", 32),
                        item("gtceu:uhv_electric_pump", 32),
                        item("gtceu:europium_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:uhv_262144a_laser_target_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:uhv_262144a_laser_source_hatch", 9600)
                .itemsIn(item("gtceu:uhv_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:uhv_emitter", 32),
                        item("gtceu:uhv_electric_pump", 32),
                        item("gtceu:europium_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:uhv_262144a_laser_source_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:uhv_1048576a_laser_target_hatch", 19200)
                .itemsIn(item("gtceu:uhv_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:uhv_sensor", 64),
                        item("gtceu:uhv_electric_pump", 64),
                        item("gtceu:europium_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:uhv_1048576a_laser_target_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:uhv_1048576a_laser_source_hatch", 19200)
                .itemsIn(item("gtceu:uhv_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:uhv_emitter", 64),
                        item("gtceu:uhv_electric_pump", 64),
                        item("gtceu:europium_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:uhv_1048576a_laser_source_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:uhv_4194304a_laser_target_hatch", 38400)
                .itemsIn(item("gtceu:uhv_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:uhv_sensor", 128),
                        item("gtceu:uhv_electric_pump", 128),
                        item("gtceu:europium_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:uhv_4194304a_laser_target_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:uhv_4194304a_laser_source_hatch", 38400)
                .itemsIn(item("gtceu:uhv_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:uhv_emitter", 128),
                        item("gtceu:uhv_electric_pump", 128),
                        item("gtceu:europium_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:uhv_4194304a_laser_source_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:uev_16384a_laser_target_hatch", 2400)
                .itemsIn(item("gtceu:uev_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:uev_sensor", 8),
                        item("gtceu:uev_electric_pump", 8),
                        item("gtceu:mithril_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:uev_16384a_laser_target_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:uev_16384a_laser_source_hatch", 2400)
                .itemsIn(item("gtceu:uev_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:uev_emitter", 8),
                        item("gtceu:uev_electric_pump", 8),
                        item("gtceu:mithril_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:uev_16384a_laser_source_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:uev_65536a_laser_target_hatch", 4800)
                .itemsIn(item("gtceu:uev_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:uev_sensor", 16),
                        item("gtceu:uev_electric_pump", 16),
                        item("gtceu:mithril_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:uev_65536a_laser_target_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:uev_65536a_laser_source_hatch", 4800)
                .itemsIn(item("gtceu:uev_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:uev_emitter", 16),
                        item("gtceu:uev_electric_pump", 16),
                        item("gtceu:mithril_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:uev_65536a_laser_source_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:uev_262144a_laser_target_hatch", 9600)
                .itemsIn(item("gtceu:uev_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:uev_sensor", 32),
                        item("gtceu:uev_electric_pump", 32),
                        item("gtceu:mithril_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:uev_262144a_laser_target_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:uev_262144a_laser_source_hatch", 9600)
                .itemsIn(item("gtceu:uev_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:uev_emitter", 32),
                        item("gtceu:uev_electric_pump", 32),
                        item("gtceu:mithril_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:uev_262144a_laser_source_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:uev_1048576a_laser_target_hatch", 19200)
                .itemsIn(item("gtceu:uev_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:uev_sensor", 64),
                        item("gtceu:uev_electric_pump", 64),
                        item("gtceu:mithril_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:uev_1048576a_laser_target_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:uev_1048576a_laser_source_hatch", 19200)
                .itemsIn(item("gtceu:uev_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:uev_emitter", 64),
                        item("gtceu:uev_electric_pump", 64),
                        item("gtceu:mithril_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:uev_1048576a_laser_source_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:uev_4194304a_laser_target_hatch", 38400)
                .itemsIn(item("gtceu:uev_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:uev_sensor", 128),
                        item("gtceu:uev_electric_pump", 128),
                        item("gtceu:mithril_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:uev_4194304a_laser_target_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:uev_4194304a_laser_source_hatch", 38400)
                .itemsIn(item("gtceu:uev_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:uev_emitter", 128),
                        item("gtceu:uev_electric_pump", 128),
                        item("gtceu:mithril_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:uev_4194304a_laser_source_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:uiv_16384a_laser_target_hatch", 2400)
                .itemsIn(item("gtceu:uiv_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:uiv_sensor", 8),
                        item("gtceu:uiv_electric_pump", 8),
                        item("gtceu:neutronium_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:uiv_16384a_laser_target_hatch", 1))
                .eu(34257280)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uiv_16384a_laser_source_hatch", 2400)
                .itemsIn(item("gtceu:uiv_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:uiv_emitter", 8),
                        item("gtceu:uiv_electric_pump", 8),
                        item("gtceu:neutronium_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:uiv_16384a_laser_source_hatch", 1))
                .eu(34257280)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uiv_65536a_laser_target_hatch", 4800)
                .itemsIn(item("gtceu:uiv_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:uiv_sensor", 16),
                        item("gtceu:uiv_electric_pump", 16),
                        item("gtceu:neutronium_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:uiv_65536a_laser_target_hatch", 1))
                .eu(34257280)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uiv_65536a_laser_source_hatch", 4800)
                .itemsIn(item("gtceu:uiv_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:uiv_emitter", 16),
                        item("gtceu:uiv_electric_pump", 16),
                        item("gtceu:neutronium_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:uiv_65536a_laser_source_hatch", 1))
                .eu(34257280)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uiv_262144a_laser_target_hatch", 9600)
                .itemsIn(item("gtceu:uiv_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:uiv_sensor", 32),
                        item("gtceu:uiv_electric_pump", 32),
                        item("gtceu:neutronium_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:uiv_262144a_laser_target_hatch", 1))
                .eu(34257280)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uiv_262144a_laser_source_hatch", 9600)
                .itemsIn(item("gtceu:uiv_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:uiv_emitter", 32),
                        item("gtceu:uiv_electric_pump", 32),
                        item("gtceu:neutronium_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:uiv_262144a_laser_source_hatch", 1))
                .eu(34257280)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uiv_1048576a_laser_target_hatch", 19200)
                .itemsIn(item("gtceu:uiv_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:uiv_sensor", 64),
                        item("gtceu:uiv_electric_pump", 64),
                        item("gtceu:neutronium_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:uiv_1048576a_laser_target_hatch", 1))
                .eu(34257280)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uiv_1048576a_laser_source_hatch", 19200)
                .itemsIn(item("gtceu:uiv_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:uiv_emitter", 64),
                        item("gtceu:uiv_electric_pump", 64),
                        item("gtceu:neutronium_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:uiv_1048576a_laser_source_hatch", 1))
                .eu(34257280)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uiv_4194304a_laser_target_hatch", 38400)
                .itemsIn(item("gtceu:uiv_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:uiv_sensor", 128),
                        item("gtceu:uiv_electric_pump", 128),
                        item("gtceu:neutronium_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:uiv_4194304a_laser_target_hatch", 1))
                .eu(34257280)
                .data("euTier", 12)
                .save(sink);
    }

    private static void part13(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "gtceu:uiv_4194304a_laser_source_hatch", 38400)
                .itemsIn(item("gtceu:uiv_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:uiv_emitter", 128),
                        item("gtceu:uiv_electric_pump", 128),
                        item("gtceu:neutronium_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:uiv_4194304a_laser_source_hatch", 1))
                .eu(34257280)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uxv_16384a_laser_target_hatch", 2400)
                .itemsIn(item("gtceu:uxv_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:uxv_sensor", 8),
                        item("gtceu:uxv_electric_pump", 8),
                        item("gtceu:taranium_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:uxv_16384a_laser_target_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uxv_16384a_laser_source_hatch", 2400)
                .itemsIn(item("gtceu:uxv_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:uxv_emitter", 8),
                        item("gtceu:uxv_electric_pump", 8),
                        item("gtceu:taranium_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:uxv_16384a_laser_source_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uxv_65536a_laser_target_hatch", 4800)
                .itemsIn(item("gtceu:uxv_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:uxv_sensor", 16),
                        item("gtceu:uxv_electric_pump", 16),
                        item("gtceu:taranium_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:uxv_65536a_laser_target_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uxv_65536a_laser_source_hatch", 4800)
                .itemsIn(item("gtceu:uxv_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:uxv_emitter", 16),
                        item("gtceu:uxv_electric_pump", 16),
                        item("gtceu:taranium_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:uxv_65536a_laser_source_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uxv_262144a_laser_target_hatch", 9600)
                .itemsIn(item("gtceu:uxv_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:uxv_sensor", 32),
                        item("gtceu:uxv_electric_pump", 32),
                        item("gtceu:taranium_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:uxv_262144a_laser_target_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uxv_262144a_laser_source_hatch", 9600)
                .itemsIn(item("gtceu:uxv_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:uxv_emitter", 32),
                        item("gtceu:uxv_electric_pump", 32),
                        item("gtceu:taranium_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:uxv_262144a_laser_source_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uxv_1048576a_laser_target_hatch", 19200)
                .itemsIn(item("gtceu:uxv_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:uxv_sensor", 64),
                        item("gtceu:uxv_electric_pump", 64),
                        item("gtceu:taranium_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:uxv_1048576a_laser_target_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uxv_1048576a_laser_source_hatch", 19200)
                .itemsIn(item("gtceu:uxv_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:uxv_emitter", 64),
                        item("gtceu:uxv_electric_pump", 64),
                        item("gtceu:taranium_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:uxv_1048576a_laser_source_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uxv_4194304a_laser_target_hatch", 38400)
                .itemsIn(item("gtceu:uxv_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:uxv_sensor", 128),
                        item("gtceu:uxv_electric_pump", 128),
                        item("gtceu:taranium_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:uxv_4194304a_laser_target_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:uxv_4194304a_laser_source_hatch", 38400)
                .itemsIn(item("gtceu:uxv_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:uxv_emitter", 128),
                        item("gtceu:uxv_electric_pump", 128),
                        item("gtceu:taranium_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:uxv_4194304a_laser_source_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:opv_16384a_laser_target_hatch", 2400)
                .itemsIn(item("gtceu:opv_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:opv_sensor", 8),
                        item("gtceu:opv_electric_pump", 8),
                        item("gtceu:crystalmatrix_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:opv_16384a_laser_target_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:opv_16384a_laser_source_hatch", 2400)
                .itemsIn(item("gtceu:opv_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtceu:opv_emitter", 8),
                        item("gtceu:opv_electric_pump", 8),
                        item("gtceu:crystalmatrix_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:opv_16384a_laser_source_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:opv_65536a_laser_target_hatch", 4800)
                .itemsIn(item("gtceu:opv_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:opv_sensor", 16),
                        item("gtceu:opv_electric_pump", 16),
                        item("gtceu:crystalmatrix_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:opv_65536a_laser_target_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:opv_65536a_laser_source_hatch", 4800)
                .itemsIn(item("gtceu:opv_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtceu:opv_emitter", 16),
                        item("gtceu:opv_electric_pump", 16),
                        item("gtceu:crystalmatrix_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:opv_65536a_laser_source_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:opv_262144a_laser_target_hatch", 9600)
                .itemsIn(item("gtceu:opv_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:opv_sensor", 32),
                        item("gtceu:opv_electric_pump", 32),
                        item("gtceu:crystalmatrix_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:opv_262144a_laser_target_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:opv_262144a_laser_source_hatch", 9600)
                .itemsIn(item("gtceu:opv_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtceu:opv_emitter", 32),
                        item("gtceu:opv_electric_pump", 32),
                        item("gtceu:crystalmatrix_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:opv_262144a_laser_source_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:opv_1048576a_laser_target_hatch", 19200)
                .itemsIn(item("gtceu:opv_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:opv_sensor", 64),
                        item("gtceu:opv_electric_pump", 64),
                        item("gtceu:crystalmatrix_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:opv_1048576a_laser_target_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:opv_1048576a_laser_source_hatch", 19200)
                .itemsIn(item("gtceu:opv_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtceu:opv_emitter", 64),
                        item("gtceu:opv_electric_pump", 64),
                        item("gtceu:crystalmatrix_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:opv_1048576a_laser_source_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:opv_4194304a_laser_target_hatch", 38400)
                .itemsIn(item("gtceu:opv_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:opv_sensor", 128),
                        item("gtceu:opv_electric_pump", 128),
                        item("gtceu:crystalmatrix_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:opv_4194304a_laser_target_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:opv_4194304a_laser_source_hatch", 38400)
                .itemsIn(item("gtceu:opv_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtceu:opv_emitter", 128),
                        item("gtceu:opv_electric_pump", 128),
                        item("gtceu:crystalmatrix_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:opv_4194304a_laser_source_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:max_256a_laser_target_hatch", 300)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("gtceu:diamond_lens", 1),
                        item("gtlcore:max_sensor", 1),
                        item("gtlcore:max_electric_pump", 1),
                        item("gtceu:cosmicneutronium_single_cable", 4),
                        catalyst(circuit(1)))
                .itemsOut(item("gtceu:max_256a_laser_target_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:max_256a_laser_source_hatch", 300)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("gtceu:diamond_lens", 1),
                        item("gtlcore:max_emitter", 1),
                        item("gtlcore:max_electric_pump", 1),
                        item("gtceu:cosmicneutronium_single_cable", 4),
                        catalyst(circuit(1)))
                .itemsOut(item("gtceu:max_256a_laser_source_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:max_1024a_laser_target_hatch", 600)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("gtceu:diamond_lens", 2),
                        item("gtlcore:max_sensor", 2),
                        item("gtlcore:max_electric_pump", 2),
                        item("gtceu:cosmicneutronium_single_cable", 4),
                        catalyst(circuit(2)))
                .itemsOut(item("gtceu:max_1024a_laser_target_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:max_1024a_laser_source_hatch", 600)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("gtceu:diamond_lens", 2),
                        item("gtlcore:max_emitter", 2),
                        item("gtlcore:max_electric_pump", 2),
                        item("gtceu:cosmicneutronium_single_cable", 4),
                        catalyst(circuit(2)))
                .itemsOut(item("gtceu:max_1024a_laser_source_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:max_4096a_laser_target_hatch", 1200)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("gtceu:diamond_lens", 4),
                        item("gtlcore:max_sensor", 4),
                        item("gtlcore:max_electric_pump", 4),
                        item("gtceu:cosmicneutronium_single_cable", 4),
                        catalyst(circuit(3)))
                .itemsOut(item("gtceu:max_4096a_laser_target_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:max_4096a_laser_source_hatch", 1200)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("gtceu:diamond_lens", 4),
                        item("gtlcore:max_emitter", 4),
                        item("gtlcore:max_electric_pump", 4),
                        item("gtceu:cosmicneutronium_single_cable", 4),
                        catalyst(circuit(3)))
                .itemsOut(item("gtceu:max_4096a_laser_source_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:max_16384a_laser_target_hatch", 2400)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtlcore:max_sensor", 8),
                        item("gtlcore:max_electric_pump", 8),
                        item("gtceu:cosmicneutronium_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:max_16384a_laser_target_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
    }

    private static void part14(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "gtceu:max_16384a_laser_source_hatch", 2400)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("gtceu:diamond_lens", 8),
                        item("gtlcore:max_emitter", 8),
                        item("gtlcore:max_electric_pump", 8),
                        item("gtceu:cosmicneutronium_single_cable", 4),
                        catalyst(circuit(4)))
                .itemsOut(item("gtceu:max_16384a_laser_source_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:max_65536a_laser_target_hatch", 4800)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtlcore:max_sensor", 16),
                        item("gtlcore:max_electric_pump", 16),
                        item("gtceu:cosmicneutronium_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:max_65536a_laser_target_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:max_65536a_laser_source_hatch", 4800)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("gtceu:diamond_lens", 16),
                        item("gtlcore:max_emitter", 16),
                        item("gtlcore:max_electric_pump", 16),
                        item("gtceu:cosmicneutronium_single_cable", 4),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:max_65536a_laser_source_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:max_262144a_laser_target_hatch", 9600)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtlcore:max_sensor", 32),
                        item("gtlcore:max_electric_pump", 32),
                        item("gtceu:cosmicneutronium_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:max_262144a_laser_target_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:max_262144a_laser_source_hatch", 9600)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("gtceu:diamond_lens", 32),
                        item("gtlcore:max_emitter", 32),
                        item("gtlcore:max_electric_pump", 32),
                        item("gtceu:cosmicneutronium_single_cable", 4),
                        catalyst(circuit(6)))
                .itemsOut(item("gtceu:max_262144a_laser_source_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:max_1048576a_laser_target_hatch", 19200)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtlcore:max_sensor", 64),
                        item("gtlcore:max_electric_pump", 64),
                        item("gtceu:cosmicneutronium_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:max_1048576a_laser_target_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:max_1048576a_laser_source_hatch", 19200)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("gtceu:diamond_lens", 64),
                        item("gtlcore:max_emitter", 64),
                        item("gtlcore:max_electric_pump", 64),
                        item("gtceu:cosmicneutronium_single_cable", 4),
                        catalyst(circuit(7)))
                .itemsOut(item("gtceu:max_1048576a_laser_source_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:max_4194304a_laser_target_hatch", 38400)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtlcore:max_sensor", 128),
                        item("gtlcore:max_electric_pump", 128),
                        item("gtceu:cosmicneutronium_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:max_4194304a_laser_target_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:max_4194304a_laser_source_hatch", 38400)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("gtceu:diamond_lens", 128),
                        item("gtlcore:max_emitter", 128),
                        item("gtlcore:max_electric_pump", 128),
                        item("gtceu:cosmicneutronium_single_cable", 4),
                        catalyst(circuit(8)))
                .itemsOut(item("gtceu:max_4194304a_laser_source_hatch", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:slaughterhouse", 400)
                .itemsIn(item("gtceu:steel_frame", 1),
                        item("gtceu:lv_world_accelerator", 1),
                        tag("gtceu:circuits/lv", 4),
                        item("gtceu:lv_electric_motor", 8),
                        item("gtceu:lv_robot_arm", 4),
                        item("gtceu:invar_gear", 8),
                        item("gtceu:diamond_grinding_head", 2),
                        item("gtceu:double_steel_plate", 4))
                .itemsOut(item("gtceu:slaughterhouse", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:dyson_deployment_magnet", 600)
                .itemsIn(item("gtceu:uiv_energy_output_hatch", 1),
                        item("gtceu:superconducting_coil", 4),
                        item("kubejs:pm_chip", 8),
                        tag("gtceu:circuits/uiv", 4),
                        item("gtceu:neutronium_plate", 6))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1296))
                .itemsOut(item("kubejs:dyson_deployment_magnet", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtlcore:sps_casing", 800)
                .itemsIn(item("gtceu:zylon_block", 1),
                        item("kubejs:restraint_device", 1),
                        tag("gtceu:circuits/uev", 4),
                        item("gtceu:small_quantanium_gear", 4),
                        item("gtceu:neutronium_hex_cable", 1),
                        item("gtceu:polyetheretherketone_foil", 32))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 576))
                .itemsOut(item("gtlcore:sps_casing", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtlcore:naquadah_alloy_casing", 50)
                .itemsIn(item("gtceu:naquadah_alloy_frame", 1), item("gtceu:naquadah_alloy_plate", 6), catalyst(circuit(6)))
                .itemsOut(item("gtlcore:naquadah_alloy_casing", 1))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:chemical_distort", 400)
                .itemsIn(item("gtceu:chemical_plant", 1),
                        item("gtceu:carbon_nanoswarm", 16),
                        item("gtceu:uv_electric_pump", 8),
                        item("gtceu:uv_emitter", 8),
                        tag("gtceu:circuits/uv", 8),
                        item("gtceu:naquadria_plate", 8))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1296))
                .itemsOut(item("gtceu:chemical_distort", 1))
                .eu(524288)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "kubejs:inverter", 200)
                .itemsIn(item("gtceu:polyethylene_plate", 4),
                        item("gtceu:ilc_chip", 4),
                        item("gtceu:exquisite_quartzite_gem", 2),
                        item("gtceu:computer_monitor_cover", 1),
                        tag("gtceu:circuits/ev", 1),
                        item("gtceu:diode", 4),
                        item("gtceu:aluminium_single_wire", 8))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("kubejs:inverter", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:ulv_neutron_accelerator", 400)
                .itemsIn(item("gtceu:ulv_machine_hull", 1),
                        item("kubejs:inverter", 1),
                        item("gtceu:lead_rotor", 2),
                        item("gtceu:double_beryllium_plate", 1),
                        item("gtceu:polyvinyl_chloride_plate", 2))
                .fluidsIn(fluid("gtceu:polonium", 288))
                .itemsOut(item("gtceu:ulv_neutron_accelerator", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:lv_neutron_accelerator", 400)
                .itemsIn(item("gtceu:lv_machine_hull", 1),
                        item("kubejs:inverter", 1),
                        item("gtceu:lv_electric_motor", 2),
                        item("gtceu:double_beryllium_plate", 1),
                        item("gtceu:polyvinyl_chloride_plate", 2))
                .fluidsIn(fluid("gtceu:polonium", 288))
                .itemsOut(item("gtceu:lv_neutron_accelerator", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:mv_neutron_accelerator", 400)
                .itemsIn(item("gtceu:mv_machine_hull", 1),
                        item("kubejs:inverter", 1),
                        item("gtceu:mv_electric_motor", 2),
                        item("gtceu:double_beryllium_plate", 1),
                        item("gtceu:polyvinyl_chloride_plate", 2))
                .fluidsIn(fluid("gtceu:polonium", 288))
                .itemsOut(item("gtceu:mv_neutron_accelerator", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:hv_neutron_accelerator", 400)
                .itemsIn(item("gtceu:hv_machine_hull", 1),
                        item("kubejs:inverter", 1),
                        item("gtceu:hv_electric_motor", 2),
                        item("gtceu:double_beryllium_plate", 1),
                        item("gtceu:polyvinyl_chloride_plate", 2))
                .fluidsIn(fluid("gtceu:polonium", 288))
                .itemsOut(item("gtceu:hv_neutron_accelerator", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:ev_neutron_accelerator", 400)
                .itemsIn(item("gtceu:ev_machine_hull", 1),
                        item("kubejs:inverter", 1),
                        item("gtceu:ev_electric_motor", 2),
                        item("gtceu:double_beryllium_plate", 1),
                        item("gtceu:polyvinyl_chloride_plate", 2))
                .fluidsIn(fluid("gtceu:polonium", 288))
                .itemsOut(item("gtceu:ev_neutron_accelerator", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:iv_neutron_accelerator", 400)
                .itemsIn(item("gtceu:iv_machine_hull", 1),
                        item("kubejs:inverter", 1),
                        item("gtceu:iv_electric_motor", 2),
                        item("gtceu:double_beryllium_plate", 1),
                        item("gtceu:polyvinyl_chloride_plate", 2))
                .fluidsIn(fluid("gtceu:polonium", 288))
                .itemsOut(item("gtceu:iv_neutron_accelerator", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:luv_neutron_accelerator", 400)
                .itemsIn(item("gtceu:luv_machine_hull", 1),
                        item("kubejs:inverter", 1),
                        item("gtceu:luv_electric_motor", 2),
                        item("gtceu:double_beryllium_plate", 1),
                        item("gtceu:polyvinyl_chloride_plate", 2))
                .fluidsIn(fluid("gtceu:polonium", 288))
                .itemsOut(item("gtceu:luv_neutron_accelerator", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:zpm_neutron_accelerator", 400)
                .itemsIn(item("gtceu:zpm_machine_hull", 1),
                        item("kubejs:inverter", 1),
                        item("gtceu:zpm_electric_motor", 2),
                        item("gtceu:double_beryllium_plate", 1),
                        item("gtceu:polyvinyl_chloride_plate", 2))
                .fluidsIn(fluid("gtceu:polonium", 288))
                .itemsOut(item("gtceu:zpm_neutron_accelerator", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:uv_neutron_accelerator", 400)
                .itemsIn(item("gtceu:uv_machine_hull", 1),
                        item("kubejs:inverter", 1),
                        item("gtceu:uv_electric_motor", 2),
                        item("gtceu:double_beryllium_plate", 1),
                        item("gtceu:polyvinyl_chloride_plate", 2))
                .fluidsIn(fluid("gtceu:polonium", 288))
                .itemsOut(item("gtceu:uv_neutron_accelerator", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:uhv_neutron_accelerator", 400)
                .itemsIn(item("gtceu:uhv_machine_hull", 1),
                        item("kubejs:inverter", 1),
                        item("gtceu:uhv_electric_motor", 2),
                        item("gtceu:double_beryllium_plate", 1),
                        item("gtceu:polyvinyl_chloride_plate", 2))
                .fluidsIn(fluid("gtceu:polonium", 288))
                .itemsOut(item("gtceu:uhv_neutron_accelerator", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:uev_neutron_accelerator", 400)
                .itemsIn(item("gtceu:uev_machine_hull", 1),
                        item("kubejs:inverter", 1),
                        item("gtceu:uev_electric_motor", 2),
                        item("gtceu:double_beryllium_plate", 1),
                        item("gtceu:polyvinyl_chloride_plate", 2))
                .fluidsIn(fluid("gtceu:polonium", 288))
                .itemsOut(item("gtceu:uev_neutron_accelerator", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:uiv_neutron_accelerator", 400)
                .itemsIn(item("gtceu:uiv_machine_hull", 1),
                        item("kubejs:inverter", 1),
                        item("gtceu:uiv_electric_motor", 2),
                        item("gtceu:double_beryllium_plate", 1),
                        item("gtceu:polyvinyl_chloride_plate", 2))
                .fluidsIn(fluid("gtceu:polonium", 288))
                .itemsOut(item("gtceu:uiv_neutron_accelerator", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:uxv_neutron_accelerator", 400)
                .itemsIn(item("gtceu:uxv_machine_hull", 1),
                        item("kubejs:inverter", 1),
                        item("gtceu:uxv_electric_motor", 2),
                        item("gtceu:double_beryllium_plate", 1),
                        item("gtceu:polyvinyl_chloride_plate", 2))
                .fluidsIn(fluid("gtceu:polonium", 288))
                .itemsOut(item("gtceu:uxv_neutron_accelerator", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
    }

    private static void part15(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "gtceu:opv_neutron_accelerator", 400)
                .itemsIn(item("gtceu:opv_machine_hull", 1),
                        item("kubejs:inverter", 1),
                        item("gtceu:opv_electric_motor", 2),
                        item("gtceu:double_beryllium_plate", 1),
                        item("gtceu:polyvinyl_chloride_plate", 2))
                .fluidsIn(fluid("gtceu:polonium", 288))
                .itemsOut(item("gtceu:opv_neutron_accelerator", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:max_neutron_accelerator", 400)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("kubejs:inverter", 1),
                        item("gtlcore:max_electric_motor", 2),
                        item("gtceu:double_beryllium_plate", 1),
                        item("gtceu:polyvinyl_chloride_plate", 2))
                .fluidsIn(fluid("gtceu:polonium", 288))
                .itemsOut(item("gtceu:max_neutron_accelerator", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:neutron_sensor", 200)
                .itemsIn(item("gtceu:iv_machine_hull", 1),
                        item("gtceu:advanced_activity_detector_cover", 1),
                        item("gtceu:computer_monitor_cover", 1),
                        item("gtceu:vibrant_alloy_hex_wire", 1),
                        tag("gtceu:circuits/ev", 1),
                        item("gtceu:hv_sensor", 2))
                .fluidsIn(fluid("gtceu:helium", 1000))
                .itemsOut(item("gtceu:neutron_sensor", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:neutron_activator", 200)
                .itemsIn(item("gtceu:iv_machine_hull", 1),
                        item("kubejs:hui_circuit_1", 4),
                        tag("gtceu:circuits/iv", 1),
                        item("gtceu:data_stick", 2),
                        item("gtceu:ev_sensor", 1),
                        item("gtceu:ev_emitter", 2),
                        item("gtceu:uranium_235_block", 1),
                        item("gtceu:polonium_block", 1),
                        item("gtceu:neutron_reflector", 2))
                .fluidsIn(fluid("gtceu:stainless_steel", 1296))
                .itemsOut(item("gtceu:neutron_activator", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "kubejs:speeding_pipe", 200)
                .itemsIn(item("ad_astra:fluid_pipe_duct", 1),
                        item("gtceu:stainless_steel_huge_fluid_pipe", 1),
                        item("gtceu:blue_alloy_rod", 16),
                        tag("gtceu:circuits/ev", 1),
                        item("gtceu:mercury_barium_calcium_cuprate_single_wire", 32),
                        item("gtceu:beryllium_plate", 32))
                .fluidsIn(fluid("gtceu:mar_m_200_steel", 576))
                .itemsOut(item("kubejs:speeding_pipe", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtlcore:process_machine_casing", 200)
                .itemsIn(item("gtceu:solid_machine_casing", 1),
                        tag("gtceu:circuits/iv", 2),
                        item("gtceu:double_stainless_steel_plate", 2),
                        item("gtceu:double_mar_m_200_steel_plate", 4))
                .fluidsIn(fluid("gtceu:fall_king", 576))
                .itemsOut(item("gtlcore:process_machine_casing", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:disassembly", 800)
                .itemsIn(item("gtceu:assembly_line", 1),
                        item("gtceu:naquadah_alloy_gear", 4),
                        item("gtceu:luv_robot_arm", 16),
                        item("gtceu:luv_conveyor_module", 8),
                        item("gtceu:luv_emitter", 8),
                        item("gtceu:double_naquadah_alloy_plate", 4))
                .fluidsIn(fluid("gtceu:naquadah", 1440))
                .itemsOut(item("gtceu:disassembly", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:heat_exchanger", 400)
                .itemsIn(item("gtceu:iv_machine_hull", 1),
                        item("gtceu:tungsten_carbide_huge_fluid_pipe", 8),
                        item("gtceu:mar_m_200_steel_gear", 16),
                        item("gtceu:lapis_plate", 16),
                        item("gtceu:diamond_plate", 16),
                        item("gtceu:obsidian_plate", 16),
                        item("gtceu:double_mar_m_200_steel_plate", 8),
                        item("gtceu:double_tungsten_steel_plate", 16),
                        item("gtceu:double_tungsten_steel_plate", 16))
                .fluidsIn(fluid("gtceu:redstone", 5760))
                .itemsOut(item("gtceu:heat_exchanger", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtlcore:supercritical_turbine_casing", 50)
                .itemsIn(item("gtceu:tungstensteel_turbine_casing", 1),
                        item("gtceu:mar_m_200_steel_rod", 2),
                        item("gtceu:mar_m_200_steel_gear", 1),
                        item("gtceu:mar_m_200_steel_plate", 6))
                .itemsOut(item("gtlcore:supercritical_turbine_casing", 1))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:supercritical_steam_turbine", 200)
                .itemsIn(item("gtceu:luv_machine_hull", 1),
                        tag("gtceu:circuits/luv", 4),
                        item("gtceu:luv_electric_motor", 2),
                        item("gtceu:mar_m_200_steel_gear", 2),
                        item("gtceu:tungsten_carbide_large_fluid_pipe", 2),
                        item("gtceu:mar_m_200_steel_plate", 8))
                .itemsOut(item("gtceu:supercritical_steam_turbine", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:supercritical_mega_steam_turbine", 1200)
                .itemsIn(item("gtceu:supercritical_steam_turbine", 8),
                        tag("gtceu:circuits/uv", 8),
                        item("gtceu:luv_electric_piston", 8),
                        item("gtceu:luv_electric_pump", 16),
                        item("gtceu:naquadah_turbine_blade", 8),
                        item("gtceu:double_hsss_plate", 8),
                        item("gtceu:double_mar_m_200_steel_plate", 32))
                .itemsOut(item("gtceu:supercritical_mega_steam_turbine", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtlcore:fission_reactor_casing", 50)
                .itemsIn(item("gtceu:vanadium_steel_frame", 1), item("gtceu:lead_plate", 6), item("gtceu:reactor_steel_plate", 6))
                .itemsOut(item("gtlcore:fission_reactor_casing", 2))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtlcore:cooler", 200)
                .itemsIn(item("gtlcore:fission_reactor_casing", 1),
                        item("gtceu:annealed_copper_hex_wire", 2),
                        item("gtceu:vanadium_steel_tiny_fluid_pipe", 8),
                        item("gtceu:stainless_steel_plate", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 288))
                .itemsOut(item("gtlcore:cooler", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtlcore:fission_fuel_assembly", 200)
                .itemsIn(item("gtceu:graphite_block", 1), item("gtceu:long_stainless_steel_rod", 4), item("gtceu:double_reactor_steel_plate", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 288))
                .itemsOut(item("gtlcore:fission_fuel_assembly", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:fission_reactor", 200)
                .itemsIn(item("gtceu:iv_machine_hull", 1),
                        tag("gtceu:circuits/iv", 4),
                        item("gtceu:computer_monitor_cover", 1),
                        item("gtceu:neutron_reflector", 4),
                        item("gtceu:dense_reactor_steel_plate", 8))
                .fluidsIn(fluid("gtceu:soldering_alloy", 288))
                .itemsOut(item("gtceu:fission_reactor", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:reactor_uranium_dual", 40)
                .itemsIn(item("kubejs:reactor_uranium_simple", 2), item("gtceu:steel_rod", 4))
                .itemsOut(item("kubejs:reactor_uranium_dual", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:reactor_uranium_quad", 80)
                .itemsIn(item("kubejs:reactor_uranium_dual", 2), item("gtceu:steel_rod", 4))
                .itemsOut(item("kubejs:reactor_uranium_quad", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:reactor_thorium_dual", 40)
                .itemsIn(item("kubejs:reactor_thorium_simple", 2), item("gtceu:steel_rod", 4))
                .itemsOut(item("kubejs:reactor_thorium_dual", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:reactor_thorium_quad", 80)
                .itemsIn(item("kubejs:reactor_thorium_dual", 2), item("gtceu:steel_rod", 4))
                .itemsOut(item("kubejs:reactor_thorium_quad", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:reactor_mox_dual", 40)
                .itemsIn(item("kubejs:reactor_mox_simple", 2), item("gtceu:steel_rod", 4))
                .itemsOut(item("kubejs:reactor_mox_dual", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:reactor_mox_quad", 80)
                .itemsIn(item("kubejs:reactor_mox_dual", 2), item("gtceu:steel_rod", 4))
                .itemsOut(item("kubejs:reactor_mox_quad", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:reactor_naquadah_dual", 40)
                .itemsIn(item("kubejs:reactor_naquadah_simple", 2), item("gtceu:tungsten_carbide_rod", 4))
                .itemsOut(item("kubejs:reactor_naquadah_dual", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:reactor_naquadah_quad", 80)
                .itemsIn(item("kubejs:reactor_naquadah_dual", 2), item("gtceu:tungsten_carbide_rod", 4))
                .itemsOut(item("kubejs:reactor_naquadah_quad", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtmthings:ulv_huge_item_import_bus", 200)
                .itemsIn(item("gtceu:ulv_input_bus", 1),
                        item("gtlcore:primitive_robot_arm", 1),
                        item("gtceu:bronze_crate", 1),
                        tag("gtceu:circuits/ulv", 4),
                        item("gtceu:wrought_iron_plate", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:ulv_huge_item_import_bus", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "gtmthings:ulv_huge_item_export_bus", 200)
                .itemsIn(item("gtceu:ulv_output_bus", 1),
                        item("gtlcore:primitive_robot_arm", 1),
                        item("gtceu:bronze_crate", 1),
                        tag("gtceu:circuits/ulv", 4),
                        item("gtceu:wrought_iron_plate", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 144))
                .itemsOut(item("gtmthings:ulv_huge_item_export_bus", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "gtceu:advanced_integrated_ore_processor", 800)
                .itemsIn(item("gtceu:integrated_ore_processor", 16),
                        item("gtceu:crushing_wheels", 64),
                        tag("gtceu:circuits/uiv", 32),
                        item("gtceu:uiv_robot_arm", 16),
                        item("gtceu:uiv_conveyor_module", 32),
                        item("gtceu:uiv_electric_pump", 8),
                        item("gtceu:uiv_emitter", 8),
                        item("gtceu:double_dalisenite_plate", 64),
                        item("gtceu:double_dalisenite_plate", 64))
                .fluidsIn(fluid("gtceu:inconel_792", 82944))
                .itemsOut(item("gtceu:advanced_integrated_ore_processor", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtlcore:advanced_stellar_containment_casing", 280)
                .itemsIn(item("gtlcore:stellar_containment_casing", 1),
                        item("gtceu:uhv_field_generator", 1),
                        item("gtceu:vibranium_screw", 8),
                        item("gtceu:enderite_octal_wire", 1),
                        item("gtceu:taranium_plate", 4))
                .fluidsIn(fluid("gtceu:astraltitanium", 144))
                .itemsOut(item("gtlcore:advanced_stellar_containment_casing", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtlcore:ultimate_stellar_containment_casing", 460)
                .itemsIn(item("gtlcore:advanced_stellar_containment_casing", 1),
                        item("gtceu:uev_field_generator", 1),
                        item("gtceu:vibramantium_screw", 8),
                        item("gtceu:legendarium_quadruple_wire", 1),
                        item("gtceu:heavy_quark_degenerate_matter_plate", 8))
                .fluidsIn(fluid("gtceu:celestialtungsten", 144))
                .itemsOut(item("gtlcore:ultimate_stellar_containment_casing", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
    }

    private static void part16(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "gtlcore:component_assembly_line_casing_lv", 320)
                .itemsIn(item("gtceu:steel_frame", 1),
                        item("gtceu:dense_steel_plate", 4),
                        item("gtceu:lv_robot_arm", 4),
                        item("gtceu:lv_electric_piston", 8),
                        item("gtceu:lv_electric_motor", 10),
                        item("gtceu:steel_gear", 4),
                        item("gtceu:manganese_phosphide_octal_wire", 3),
                        tag("gtceu:circuits/lv", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 288))
                .itemsOut(item("gtlcore:component_assembly_line_casing_lv", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtlcore:component_assembly_line_casing_mv", 320)
                .itemsIn(item("gtceu:aluminium_frame", 1),
                        item("gtceu:double_aluminium_plate", 16),
                        item("gtceu:mv_robot_arm", 4),
                        item("gtceu:mv_electric_piston", 8),
                        item("gtceu:mv_electric_motor", 10),
                        item("gtceu:aluminium_gear", 4),
                        item("gtceu:magnesium_diboride_octal_wire", 3),
                        tag("gtceu:circuits/mv", 8),
                        tag("gtceu:circuits/lv", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 432))
                .itemsOut(item("gtlcore:component_assembly_line_casing_mv", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtlcore:component_assembly_line_casing_hv", 320)
                .itemsIn(item("gtceu:stainless_steel_frame", 1),
                        item("gtceu:double_stainless_steel_plate", 16),
                        item("gtceu:hv_robot_arm", 4),
                        item("gtceu:hv_electric_piston", 8),
                        item("gtceu:hv_electric_motor", 10),
                        item("gtceu:stainless_steel_gear", 4),
                        item("gtceu:mercury_barium_calcium_cuprate_octal_wire", 3),
                        tag("gtceu:circuits/hv", 8),
                        tag("gtceu:circuits/mv", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 576))
                .itemsOut(item("gtlcore:component_assembly_line_casing_hv", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtlcore:component_assembly_line_casing_ev", 320)
                .itemsIn(item("gtceu:titanium_frame", 1),
                        item("gtceu:double_titanium_plate", 16),
                        item("gtceu:ev_robot_arm", 4),
                        item("gtceu:ev_electric_piston", 8),
                        item("gtceu:ev_electric_motor", 10),
                        item("gtceu:titanium_gear", 4),
                        item("gtceu:uranium_triplatinum_octal_wire", 3),
                        tag("gtceu:circuits/ev", 8),
                        tag("gtceu:circuits/hv", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 720))
                .itemsOut(item("gtlcore:component_assembly_line_casing_ev", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtlcore:component_assembly_line_casing_iv", 320)
                .itemsIn(item("gtceu:tungsten_steel_frame", 1),
                        item("gtceu:double_tungsten_steel_plate", 16),
                        item("gtceu:iv_robot_arm", 4),
                        item("gtceu:iv_electric_piston", 8),
                        item("gtceu:iv_electric_motor", 10),
                        item("gtceu:tungsten_steel_gear", 4),
                        item("gtceu:samarium_iron_arsenic_oxide_octal_wire", 3),
                        tag("gtceu:circuits/iv", 8),
                        tag("gtceu:circuits/ev", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 864))
                .itemsOut(item("gtlcore:component_assembly_line_casing_iv", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtlcore:hsss_reinforced_borosilicate_glass", 600)
                .itemsIn(item("gtceu:laminated_glass", 4), item("gtceu:double_hsss_plate", 4), item("gtceu:fine_borosilicate_glass_wire", 32))
                .itemsOut(item("gtlcore:hsss_reinforced_borosilicate_glass", 2))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "kubejs:inconel_625_casing", 480)
                .itemsIn(item("gtceu:ev_machine_hull", 2),
                        item("gtceu:double_inconel_625_plate", 4),
                        item("gtceu:double_hsse_plate", 8),
                        item("gtceu:inconel_625_bolt", 16))
                .fluidsIn(fluid("gtceu:titanium", 1152))
                .itemsOut(item("kubejs:inconel_625_casing", 2))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "kubejs:inconel_625_pipe", 480)
                .itemsIn(item("gtceu:hsss_frame", 2),
                        item("gtceu:double_inconel_625_plate", 4),
                        item("gtceu:double_hsse_plate", 8),
                        item("gtceu:inconel_625_bolt", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1152))
                .itemsOut(item("kubejs:inconel_625_pipe", 2))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "kubejs:inconel_625_gearbox", 600)
                .itemsIn(item("gtceu:hsse_frame", 1),
                        item("gtceu:inconel_625_gear", 3),
                        item("gtceu:small_hsss_gear", 6),
                        item("gtceu:hssg_bolt", 16),
                        item("gtceu:tungsten_grinding_head", 2))
                .fluidsIn(fluid("gtceu:zeron_100", 576))
                .itemsOut(item("kubejs:inconel_625_gearbox", 2))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "kubejs:hastelloy_n_75_casing", 500)
                .itemsIn(item("gtceu:ev_machine_hull", 2),
                        item("gtceu:double_nichrome_plate", 4),
                        item("gtceu:double_watertight_steel_plate", 4),
                        item("gtceu:long_hssg_rod", 2),
                        item("gtceu:hastelloy_n_75_bolt", 16))
                .fluidsIn(fluid("gtceu:stainless_steel", 1152))
                .itemsOut(item("kubejs:hastelloy_n_75_casing", 2))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "kubejs:hastelloy_n_75_gearbox", 280)
                .itemsIn(item("gtceu:hssg_frame", 1),
                        item("gtceu:double_hssg_plate", 4),
                        item("gtceu:hastelloy_n_75_gear", 3),
                        item("gtceu:hastelloy_n_75_gear", 6),
                        item("gtceu:tungsten_carbide_bolt", 16))
                .fluidsIn(fluid("gtceu:hastelloy_x", 576))
                .itemsOut(item("kubejs:hastelloy_n_75_gearbox", 2))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "kubejs:hastelloy_n_75_pipe", 480)
                .itemsIn(item("gtceu:watertight_steel_frame", 1),
                        item("gtceu:double_hastelloy_n_75_plate", 6),
                        item("gtceu:tungsten_steel_small_fluid_pipe", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1152))
                .itemsOut(item("kubejs:hastelloy_n_75_pipe", 2))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "kubejs:flotation_cell", 400)
                .itemsIn(item("gtceu:hastelloy_n_75_plate", 7), item("gtceu:assembly_line_grating", 1), item("gtceu:iv_electric_pump", 1))
                .itemsOut(item("kubejs:flotation_cell", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "kubejs:red_steel_casing", 600)
                .itemsIn(catalyst(circuit(6)),
                        item("gtceu:hsla_steel_frame", 1),
                        item("gtceu:titanium_carbide_plate", 2),
                        item("gtceu:double_red_steel_plate", 4))
                .itemsOut(item("kubejs:red_steel_casing", 2))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:vacuum_drying_furnace", 600)
                .itemsIn(item("gtceu:hsse_frame", 1),
                        item("gtceu:iv_dehydrator", 4),
                        item("gtceu:double_titanium_tungsten_carbide_plate", 2),
                        tag("gtceu:circuits/iv", 4),
                        item("gtceu:iv_electric_piston", 2),
                        item("gtceu:iridium_gear", 3),
                        item("gtceu:small_titanium_gear", 6),
                        item("gtceu:tantalloy_61_screw", 24))
                .fluidsIn(fluid("gtceu:platinum", 1152))
                .itemsOut(item("gtceu:vacuum_drying_furnace", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtlcore:advanced_fusion_coil", 100)
                .itemsIn(item("gtlcore:improved_superconductor_coil", 1),
                        item("gtceu:luv_field_generator", 2),
                        item("gtceu:iv_electric_pump", 1),
                        item("gtceu:neutron_reflector", 4),
                        item("kubejs:hui_circuit_2", 1),
                        tag("gtceu:circuits/luv", 4),
                        item("gtceu:naquadah_normal_fluid_pipe", 1),
                        item("gtceu:duranium_plate", 4))
                .fluidsIn(fluid("gtceu:yttrium_barium_cuprate", 576))
                .itemsOut(item("gtlcore:advanced_fusion_coil", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtlcore:fusion_coil_mk2", 100)
                .itemsIn(item("gtlcore:compressed_fusion_coil_mk2_prototype", 1),
                        item("gtceu:zpm_field_generator", 2),
                        item("gtceu:luv_electric_pump", 1),
                        item("gtceu:neutron_reflector", 4),
                        item("kubejs:hui_circuit_3", 1),
                        tag("gtceu:circuits/zpm", 4),
                        item("gtceu:naquadah_large_fluid_pipe", 1),
                        item("gtceu:dubnium_plate", 4))
                .fluidsIn(fluid("gtceu:yttrium_barium_cuprate", 576))
                .itemsOut(item("gtlcore:fusion_coil_mk2", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtlcore:fusion_casing_mk4", 100)
                .itemsIn(item("gtceu:uhv_machine_casing", 1),
                        item("gtlcore:advanced_fusion_coil", 1),
                        item("kubejs:uhv_voltage_coil", 2),
                        item("kubejs:hui_circuit_4", 2),
                        item("gtceu:uv_field_generator", 1),
                        item("gtceu:orichalcum_plate", 6))
                .fluidsIn(fluid("gtceu:polybenzimidazole", 1152))
                .itemsOut(item("gtlcore:fusion_casing_mk4", 2))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtlcore:fusion_casing_mk5", 100)
                .itemsIn(item("gtceu:uev_machine_casing", 1),
                        item("gtlcore:fusion_coil_mk2", 1),
                        item("kubejs:uev_voltage_coil", 2),
                        item("kubejs:hui_circuit_5", 2),
                        item("gtceu:uhv_field_generator", 1),
                        item("gtceu:seaborgium_plate", 6))
                .fluidsIn(fluid("gtceu:polybenzimidazole", 2304))
                .itemsOut(item("gtlcore:fusion_casing_mk5", 2))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtlcore:protonated_fullerene_sieving_matrix", 350)
                .itemsIn(item("gtceu:fluorocarborane_dust", 50), item("gtceu:fine_carbon_nanotubes_wire", 6), item("gtceu:fullerene_dust", 1))
                .fluidsIn(fluid("gtceu:perfluorobenzene", 2000))
                .itemsOut(item("gtlcore:protonated_fullerene_sieving_matrix", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:digestion_tank", 400)
                .itemsIn(item("gtceu:tungsten_steel_frame", 1),
                        tag("gtceu:circuits/iv", 4),
                        item("gtceu:iv_electric_pump", 2),
                        item("gtceu:chromium_normal_fluid_pipe", 4),
                        item("gtceu:double_electrum_plate", 4),
                        item("gtceu:double_cupronickel_plate", 4),
                        item("gtceu:double_tungsten_steel_plate", 4))
                .itemsOut(item("gtceu:digestion_tank", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:dissolving_tank", 400)
                .itemsIn(item("gtceu:ev_machine_hull", 1),
                        tag("gtceu:circuits/ev", 4),
                        item("gtceu:ev_electric_pump", 4),
                        item("gtceu:gold_normal_fluid_pipe", 4),
                        item("gtceu:double_stainless_steel_plate", 8))
                .itemsOut(item("gtceu:dissolving_tank", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "ae2:fluix_covered_cable", 20)
                .itemsIn(item("ae2:fluix_glass_cable", 1))
                .fluidsIn(fluid("gtceu:rubber", 4))
                .itemsOut(item("ae2:fluix_covered_cable", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "ae2:fluix_covered_cable1", 20)
                .itemsIn(item("ae2:fluix_glass_cable", 1))
                .fluidsIn(fluid("gtceu:silicone_rubber", 2))
                .itemsOut(item("ae2:fluix_covered_cable", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "ae2:fluix_covered_cable2", 20)
                .itemsIn(item("ae2:fluix_glass_cable", 1))
                .fluidsIn(fluid("gtceu:styrene_butadiene_rubber", 1))
                .itemsOut(item("ae2:fluix_covered_cable", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:blank_pattern", 200)
                .itemsIn(tag("forge:plates/steel", 3),
                        tag("forge:plates/polyethylene", 2),
                        tag("forge:fine_wires/red_alloy", 4),
                        tag("gtceu:circuits/mv", 1))
                .fluidsIn(fluid("gtceu:glass", 144))
                .itemsOut(item("ae2:blank_pattern", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:blank_pattern_good", 200)
                .itemsIn(tag("forge:plates/steel", 3),
                        tag("forge:plates/polyvinyl_chloride", 2),
                        tag("forge:fine_wires/red_alloy", 4),
                        tag("gtceu:circuits/mv", 1))
                .fluidsIn(fluid("gtceu:glass", 288))
                .itemsOut(item("ae2:blank_pattern", 4))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:blank_pattern_better", 200)
                .itemsIn(tag("forge:plates/steel", 3),
                        tag("forge:plates/polytetrafluoroethylene", 2),
                        tag("forge:fine_wires/red_alloy", 4),
                        tag("gtceu:circuits/mv", 1))
                .fluidsIn(fluid("gtceu:glass", 576))
                .itemsOut(item("ae2:blank_pattern", 16))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
    }

    private static void part17(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "gtceu:blank_pattern_best", 200)
                .itemsIn(tag("forge:plates/steel", 3),
                        tag("forge:plates/polybenzimidazole", 2),
                        tag("forge:fine_wires/red_alloy", 4),
                        tag("gtceu:circuits/mv", 1))
                .fluidsIn(fluid("gtceu:glass", 1152))
                .itemsOut(item("ae2:blank_pattern", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "ae2:cell_component_4k", 200)
                .itemsIn(item("ae2:cell_component_1k", 1),
                        tag("gtceu:circuits/ulv", 2),
                        item("ae2:logic_processor", 1),
                        item("gtceu:redstone_plate", 1),
                        item("ae2:calculation_processor", 1),
                        item("gtceu:quartzite_plate", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 72))
                .itemsOut(item("ae2:cell_component_4k", 1))
                .eu(1)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "ae2:cell_component_16k", 200)
                .itemsIn(item("ae2:cell_component_4k", 1),
                        tag("gtceu:circuits/lv", 2),
                        item("ae2:logic_processor", 1),
                        item("gtceu:redstone_plate", 1),
                        item("ae2:calculation_processor", 1),
                        item("gtceu:quartzite_plate", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 72))
                .itemsOut(item("ae2:cell_component_16k", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "ae2:cell_component_64k", 200)
                .itemsIn(item("ae2:cell_component_16k", 1),
                        tag("gtceu:circuits/mv", 2),
                        item("ae2:logic_processor", 1),
                        item("gtceu:redstone_plate", 1),
                        item("ae2:calculation_processor", 1),
                        item("gtceu:quartzite_plate", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 72))
                .itemsOut(item("ae2:cell_component_64k", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "ae2:cell_component_256k", 200)
                .itemsIn(item("ae2:cell_component_64k", 1),
                        tag("gtceu:circuits/hv", 2),
                        item("ae2:logic_processor", 1),
                        item("gtceu:redstone_plate", 1),
                        item("ae2:calculation_processor", 1),
                        item("gtceu:quartzite_plate", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 72))
                .itemsOut(item("ae2:cell_component_256k", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtlcore:cell_component_1m", 200)
                .itemsIn(item("ae2:cell_component_256k", 1),
                        tag("gtceu:circuits/ev", 2),
                        item("ae2:logic_processor", 1),
                        item("ae2:engineering_processor", 1),
                        item("ae2:calculation_processor", 1),
                        item("gtceu:quartzite_plate", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 72))
                .itemsOut(item("gtlcore:cell_component_1m", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtlcore:cell_component_4m", 200)
                .itemsIn(item("gtlcore:cell_component_1m", 1),
                        tag("gtceu:circuits/iv", 2),
                        item("ae2:logic_processor", 1),
                        item("ae2:engineering_processor", 1),
                        item("ae2:calculation_processor", 1),
                        item("gtceu:quartzite_plate", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 72))
                .itemsOut(item("gtlcore:cell_component_4m", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtlcore:cell_component_16m", 200)
                .itemsIn(item("gtlcore:cell_component_4m", 1),
                        tag("gtceu:circuits/luv", 2),
                        item("ae2:logic_processor", 1),
                        item("ae2:engineering_processor", 1),
                        item("ae2:calculation_processor", 1),
                        item("gtceu:quartzite_plate", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 72))
                .itemsOut(item("gtlcore:cell_component_16m", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtlcore:cell_component_64m", 200)
                .itemsIn(item("gtlcore:cell_component_16m", 1),
                        tag("gtceu:circuits/zpm", 2),
                        item("ae2:logic_processor", 1),
                        item("ae2:engineering_processor", 1),
                        item("ae2:calculation_processor", 1),
                        item("gtceu:quartzite_plate", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 72))
                .itemsOut(item("gtlcore:cell_component_64m", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtlcore:cell_component_256m", 200)
                .itemsIn(item("gtlcore:cell_component_64m", 1),
                        tag("gtceu:circuits/uv", 2),
                        item("ae2:logic_processor", 1),
                        item("ae2:engineering_processor", 1),
                        item("ae2:calculation_processor", 1),
                        item("gtceu:quartzite_plate", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 72))
                .itemsOut(item("gtlcore:cell_component_256m", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "kubejs:fishbig_frame", 200)
                .itemsIn(catalyst(circuit(6)),
                        item("gtceu:cosmic_plate", 64),
                        item("gtceu:eternity_nanoswarm", 64),
                        item("gtceu:long_cosmic_rod", 64),
                        item("gtceu:infinity_frame", 64),
                        item("gtceu:long_transcendentmetal_rod", 64),
                        item("gtceu:long_cosmicneutronium_rod", 64),
                        item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_frame", 64),
                        item("gtceu:long_magmatter_rod", 64))
                .fluidsIn(fluid("gtceu:shirabon", 18432))
                .itemsOut(item("kubejs:fishbig_frame", 1))
                .eu(131941395333120L)
                .data("euTier", 14)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:fishbig_body", 200)
                .itemsIn(item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_frame", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("gtceu:create_aggregation", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_frame", 64),
                        item("kubejs:fishbig_fabric", 64))
                .fluidsIn(fluid("gtceu:eternity", 18432))
                .itemsOut(item("kubejs:fishbig_body", 1))
                .eu(131941395333120L)
                .data("euTier", 14)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:fishbig_hade", 200)
                .itemsIn(item("gtceu:double_cosmic_plate", 64),
                        item("gtceu:double_cosmic_plate", 64),
                        item("gtceu:double_cosmic_plate", 64),
                        item("gtlcore:max_sensor", 64),
                        item("gtceu:create_computation", 64),
                        item("gtlcore:max_sensor", 64),
                        item("gtceu:double_cosmic_plate", 64),
                        item("kubejs:fishbig_frame", 64),
                        item("gtceu:double_cosmic_plate", 64))
                .fluidsIn(fluid("gtceu:transcendentmetal", 18432))
                .itemsOut(item("kubejs:fishbig_hade", 1))
                .eu(131941395333120L)
                .data("euTier", 14)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:fishbig_hair", 200)
                .itemsIn(item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_frame", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("gtlcore:infinity_glass", 64),
                        item("kubejs:fishbig_fabric", 64))
                .fluidsIn(fluid("gtceu:eternity", 18432))
                .itemsOut(item("kubejs:fishbig_hair", 1))
                .eu(131941395333120L)
                .data("euTier", 14)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:fishbig_rleg", 200)
                .itemsIn(item("kubejs:fishbig_frame", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("gtceu:max_buffer", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("gtmthings:creative_laser_hatch", 4),
                        item("kubejs:fishbig_fabric", 64))
                .fluidsIn(fluid("gtceu:eternity", 18432))
                .itemsOut(item("kubejs:fishbig_rleg", 1))
                .eu(131941395333120L)
                .data("euTier", 14)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:fishbig_lleg", 200)
                .itemsIn(item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_frame", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("gtceu:max_buffer", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("gtceu:creative_data_access_hatch", 4),
                        item("kubejs:fishbig_fabric", 64))
                .fluidsIn(fluid("gtceu:eternity", 18432))
                .itemsOut(item("kubejs:fishbig_lleg", 1))
                .eu(131941395333120L)
                .data("euTier", 14)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:fishbig_rhand", 200)
                .itemsIn(item("kubejs:fishbig_frame", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("gtlcore:component_assembly_line_casing_max", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("gtmthings:creative_laser_hatch", 4),
                        item("kubejs:fishbig_fabric", 64))
                .fluidsIn(fluid("gtceu:eternity", 18432))
                .itemsOut(item("kubejs:fishbig_rhand", 1))
                .eu(131941395333120L)
                .data("euTier", 14)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:fishbig_lhand", 200)
                .itemsIn(item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_frame", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("gtlcore:component_assembly_line_casing_max", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("kubejs:fishbig_fabric", 64),
                        item("gtceu:creative_data_access_hatch", 4),
                        item("kubejs:fishbig_fabric", 64))
                .fluidsIn(fluid("gtceu:eternity", 18432))
                .itemsOut(item("kubejs:fishbig_lhand", 1))
                .eu(131941395333120L)
                .data("euTier", 14)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "ad_astra:rocket_nose_cone", 200)
                .itemsIn(item("gtceu:stainless_steel_frame", 1),
                        item("minecraft:lightning_rod", 1),
                        item("kubejs:ultimate_control_circuit", 1),
                        item("gtceu:exquisite_glass_gem", 1),
                        item("gtceu:computer_monitor_cover", 1),
                        item("gtceu:double_aluminium_plate", 2))
                .fluidsIn(fluid("gtceu:soldering_alloy", 576))
                .itemsOut(item("ad_astra:rocket_nose_cone", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "ad_astra:fan", 200)
                .itemsIn(item("ad_astra:steel_rod", 2), item("gtceu:stainless_steel_turbine_blade", 4), item("gtceu:stainless_steel_screw", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 576))
                .itemsOut(item("ad_astra:fan", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "ad_astra:steel_tank", 200)
                .itemsIn(item("gtceu:stainless_steel_fluid_cell", 1),
                        item("gtceu:stainless_steel_small_fluid_pipe", 1),
                        item("gtceu:hv_electric_pump", 1),
                        item("gtceu:stainless_steel_foil", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 288))
                .itemsOut(item("ad_astra:steel_tank", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "ad_astra:engine_frame", 400)
                .itemsIn(item("gtceu:black_steel_frame", 1), item("gtceu:cobalt_normal_restrictive_item_pipe", 2), item("gtceu:steel_foil", 32))
                .itemsOut(item("ad_astra:engine_frame", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "ad_astra:steel_engine", 400)
                .itemsIn(item("ad_astra:engine_frame", 1),
                        item("gtceu:steel_pipe_casing", 1),
                        item("ad_astra:fan", 1),
                        item("ad_astra:steel_tank", 1),
                        item("gtceu:hv_fluid_regulator", 1),
                        tag("gtceu:circuits/ev", 16),
                        item("gtceu:liquid_fuel_jetpack", 1),
                        item("gtceu:stainless_steel_plate", 8))
                .fluidsIn(fluid("gtceu:steel", 1296))
                .itemsOut(item("ad_astra:steel_engine", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "ad_astra:rocket_fin", 200)
                .itemsIn(item("ad_astra:iron_plate", 2),
                        item("gtceu:double_aluminium_bronze_plate", 1),
                        item("gtceu:double_aluminium_plate", 1),
                        item("gtceu:double_stainless_steel_plate", 1))
                .fluidsIn(fluid("gtceu:magnalium", 1296))
                .itemsOut(item("ad_astra:rocket_fin", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "ad_astra:desh_engine", 400)
                .itemsIn(item("gtceu:blue_steel_frame", 1),
                        item("ad_astra:steel_engine", 1),
                        item("gtceu:ev_field_generator", 2),
                        tag("gtceu:circuits/iv", 16),
                        item("gtceu:ev_fluid_regulator", 1),
                        item("ad_astra:desh_fluid_pipe", 16),
                        item("ad_astra:desh_plate", 8))
                .fluidsIn(fluid("gtceu:tungsten_steel", 1296))
                .itemsOut(item("ad_astra:desh_engine", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "ad_astra:desh_tank", 200)
                .itemsIn(item("gtceu:titanium_fluid_cell", 1),
                        item("ad_astra:desh_fluid_pipe", 8),
                        item("gtceu:ev_electric_pump", 1),
                        item("gtceu:titanium_plate", 8),
                        item("ad_astra:desh_plate", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 288))
                .itemsOut(item("ad_astra:desh_tank", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "ad_astra:ostrum_tank", 200)
                .itemsIn(item("gtceu:tungstensteel_fluid_cell", 1),
                        item("ad_astra:ostrum_fluid_pipe", 8),
                        item("gtceu:iv_electric_pump", 1),
                        item("gtceu:double_palladium_plate", 8),
                        item("ad_astra:ostrum_plate", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 288))
                .itemsOut(item("ad_astra:ostrum_tank", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "ad_astra:ostrum_engine", 400)
                .itemsIn(item("gtceu:hsse_frame", 1),
                        item("ad_astra:steel_engine", 1),
                        item("gtceu:iv_field_generator", 2),
                        tag("gtceu:circuits/luv", 16),
                        item("gtceu:iv_fluid_regulator", 1),
                        item("ad_astra:ostrum_fluid_pipe", 16),
                        item("ad_astra:ostrum_plate", 8))
                .fluidsIn(fluid("gtceu:rhodium_plated_palladium", 1296))
                .itemsOut(item("ad_astra:ostrum_engine", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
    }

    private static void part18(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembler");
        recipe(type, "ad_astra:calorite_tank", 200)
                .itemsIn(item("gtceu:tungstensteel_fluid_cell", 1),
                        item("gtceu:naquadah_normal_fluid_pipe", 8),
                        item("gtceu:luv_electric_pump", 1),
                        item("gtceu:enriched_naquadah_plate", 8),
                        item("ad_astra:calorite_plate", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 288))
                .itemsOut(item("ad_astra:calorite_tank", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "ad_astra:calorite_engine", 400)
                .itemsIn(item("gtceu:naquadah_frame", 1),
                        item("ad_astra:steel_engine", 1),
                        item("gtceu:luv_field_generator", 2),
                        tag("gtceu:circuits/zpm", 16),
                        item("gtceu:luv_fluid_regulator", 1),
                        item("gtceu:naquadah_normal_fluid_pipe", 16),
                        item("ad_astra:calorite_plate", 8))
                .fluidsIn(fluid("gtceu:naquadah_alloy", 1296))
                .itemsOut(item("ad_astra:calorite_engine", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
    }
}
