package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2CircuitAssemblerRecipes {

    private C2CircuitAssemblerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:circuit_assembler");
        recipe(type, "kubejs:basic_control_circuit", 40)
                .itemsIn(catalyst(item("gtceu:vacuum_tube", 1)), item("gtceu:steel_plate", 1), item("minecraft:redstone", 1))
                .fluidsIn(fluid("gtceu:glue", 20))
                .itemsOut(item("kubejs:basic_control_circuit", 2))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:advanced_control_circuit", 80)
                .itemsIn(catalyst(item("gtceu:basic_electronic_circuit", 1)),
                        item("kubejs:basic_control_circuit", 1),
                        item("gtceu:iron_plate", 1),
                        item("gtceu:red_alloy_dust", 1))
                .fluidsIn(fluid("gtceu:glue", 20))
                .itemsOut(item("kubejs:advanced_control_circuit", 2))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:elite_control_circuit", 160)
                .itemsIn(catalyst(item("gtceu:good_electronic_circuit", 1)),
                        item("minecraft:paper", 1),
                        item("kubejs:advanced_control_circuit", 2),
                        item("gtceu:wrought_iron_plate", 1),
                        item("gtceu:small_diamond_dust", 1))
                .fluidsIn(fluid("gtceu:glue", 20))
                .itemsOut(item("kubejs:elite_control_circuit", 2))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:ultimate_control_circuit", 80)
                .itemsIn(catalyst(item("gtceu:advanced_integrated_circuit", 1)),
                        item("gtceu:resin_printed_circuit_board", 1),
                        item("kubejs:elite_control_circuit", 1),
                        item("gtceu:steel_plate", 1),
                        item("gtceu:small_obsidian_dust", 1),
                        item("gtceu:red_alloy_screw", 2))
                .fluidsIn(fluid("gtceu:glue", 20))
                .itemsOut(item("kubejs:ultimate_control_circuit", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "kubejs:ultima_control_circuit", 200)
                .itemsIn(item("gtceu:phenolic_printed_circuit_board", 1), item("kubejs:ultimate_control_circuit", 4), item("gtceu:red_alloy_foil", 8))
                .itemsOut(item("kubejs:ultima_control_circuit", 4))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:bioware_circuit_board", 2400)
                .itemsIn(item("gtceu:wetware_circuit_board", 32),
                        item("gtlcore:electricaly_wired_petri_dish", 8),
                        item("gtceu:uv_electric_pump", 1),
                        item("gtceu:luv_sensor", 2),
                        tag("gtceu:circuits/luv", 1),
                        item("gtceu:vanadium_gallium_foil", 32))
                .itemsOut(item("kubejs:bioware_circuit_board", 32))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "sterile_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:bioware_processor", 200)
                .itemsIn(item("kubejs:bioware_processing_core", 1),
                        item("gtceu:qbit_cpu_chip", 4),
                        item("gtceu:highly_advanced_soc", 1),
                        item("kubejs:smd_capacitor_bioware", 8),
                        item("kubejs:smd_transistor_bioware", 8),
                        item("gtceu:fine_naquadah_wire", 8))
                .itemsOut(item("kubejs:bioware_processor", 4))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "sterile_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:optical_processor", 200)
                .itemsIn(item("kubejs:optical_processing_core", 1),
                        item("kubejs:optical_ram_chip", 4),
                        item("gtceu:highly_advanced_soc", 1),
                        item("kubejs:smd_capacitor_optical", 8),
                        item("kubejs:smd_transistor_optical", 8),
                        item("gtceu:fine_dubnium_wire", 8))
                .itemsOut(item("kubejs:optical_processor", 4))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:exotic_processor", 200)
                .itemsIn(item("kubejs:exotic_processing_core", 1),
                        item("kubejs:exotic_ram_chip", 4),
                        item("gtceu:highly_advanced_soc", 1),
                        item("kubejs:smd_capacitor_exotic", 8),
                        item("kubejs:smd_transistor_exotic", 8),
                        item("gtceu:fine_cinobite_wire", 8))
                .itemsOut(item("kubejs:exotic_processor", 4))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:cosmic_processor", 200)
                .itemsIn(item("kubejs:cosmic_processing_core", 1),
                        item("kubejs:cosmic_ram_chip", 4),
                        item("gtceu:highly_advanced_soc", 1),
                        item("kubejs:smd_capacitor_cosmic", 16),
                        item("kubejs:smd_transistor_cosmic", 16),
                        item("gtceu:fine_cinobite_wire", 8))
                .itemsOut(item("kubejs:cosmic_processor", 4))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:supracausal_processor", 100)
                .itemsIn(item("kubejs:supracausal_processing_core", 1),
                        item("kubejs:supracausal_ram_chip", 4),
                        item("kubejs:cosmic_processing_unit_core", 16),
                        item("kubejs:microwormhole_generator", 1),
                        item("kubejs:manifold_oscillatory_power_cell", 1),
                        item("gtceu:crystalmatrix_plate", 1))
                .itemsOut(item("kubejs:supracausal_processor", 2))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:circuit_resonatic_ulv", 50)
                .itemsIn(item("gtceu:tantalum_capacitor", 4),
                        item("gtceu:resistor", 4),
                        item("gtceu:inductor", 4),
                        item("kubejs:imprinted_resonatic_circuit_board", 1),
                        item("gtceu:magneto_resonatic_gem", 1),
                        item("gtceu:vacuum_tube", 1))
                .itemsOut(item("kubejs:circuit_resonatic_ulv", 4))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:circuit_resonatic_lv", 90)
                .itemsIn(item("gtceu:diode", 4),
                        item("gtceu:capacitor", 4),
                        item("gtceu:transistor", 4),
                        item("kubejs:imprinted_resonatic_circuit_board", 1),
                        item("gtceu:magneto_resonatic_gem", 1),
                        item("kubejs:circuit_resonatic_ulv", 1))
                .itemsOut(item("kubejs:circuit_resonatic_lv", 4))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "kubejs:circuit_resonatic_mv", 150)
                .itemsIn(item("gtceu:diode", 8),
                        item("gtceu:capacitor", 8),
                        item("gtceu:transistor", 8),
                        item("kubejs:imprinted_resonatic_circuit_board", 1),
                        item("gtceu:magneto_resonatic_gem", 1),
                        item("kubejs:circuit_resonatic_lv", 1))
                .itemsOut(item("kubejs:circuit_resonatic_mv", 4))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:circuit_resonatic_hv", 230)
                .itemsIn(item("gtceu:smd_diode", 4),
                        item("gtceu:smd_capacitor", 4),
                        item("gtceu:smd_transistor", 4),
                        item("kubejs:imprinted_resonatic_circuit_board", 2),
                        item("gtceu:flawless_magneto_resonatic_gem", 1),
                        item("kubejs:circuit_resonatic_mv", 1))
                .itemsOut(item("kubejs:circuit_resonatic_hv", 4))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "kubejs:circuit_resonatic_ev", 330)
                .itemsIn(item("gtceu:smd_diode", 8),
                        item("gtceu:smd_capacitor", 8),
                        item("gtceu:smd_transistor", 8),
                        item("kubejs:imprinted_resonatic_circuit_board", 4),
                        item("gtceu:flawless_magneto_resonatic_gem", 1),
                        item("kubejs:circuit_resonatic_hv", 1))
                .itemsOut(item("kubejs:circuit_resonatic_ev", 4))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "kubejs:circuit_resonatic_iv", 450)
                .itemsIn(item("gtceu:advanced_smd_diode", 4),
                        item("gtceu:advanced_smd_capacitor", 4),
                        item("gtceu:advanced_smd_transistor", 4),
                        item("kubejs:imprinted_resonatic_circuit_board", 4),
                        item("gtceu:flawless_magneto_resonatic_gem", 1),
                        item("kubejs:circuit_resonatic_ev", 1))
                .itemsOut(item("kubejs:circuit_resonatic_iv", 4))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "kubejs:circuit_resonatic_luv", 570)
                .itemsIn(item("gtceu:advanced_smd_diode", 8),
                        item("gtceu:advanced_smd_capacitor", 8),
                        item("gtceu:advanced_smd_transistor", 8),
                        item("kubejs:imprinted_resonatic_circuit_board", 4),
                        item("gtceu:flawless_magneto_resonatic_gem", 1),
                        item("kubejs:circuit_resonatic_iv", 1))
                .itemsOut(item("kubejs:circuit_resonatic_luv", 4))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "kubejs:circuit_resonatic_zpm", 710)
                .itemsIn(item("kubejs:smd_diode_bioware", 16),
                        item("kubejs:smd_capacitor_bioware", 16),
                        item("kubejs:smd_transistor_bioware", 16),
                        item("kubejs:imprinted_resonatic_circuit_board", 8),
                        item("gtceu:exquisite_magneto_resonatic_gem", 1),
                        item("kubejs:circuit_resonatic_luv", 1))
                .itemsOut(item("kubejs:circuit_resonatic_zpm", 4))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "kubejs:circuit_resonatic_uv", 730)
                .itemsIn(item("kubejs:smd_diode_optical", 16),
                        item("kubejs:smd_capacitor_optical", 16),
                        item("kubejs:smd_transistor_optical", 16),
                        item("kubejs:imprinted_resonatic_circuit_board", 8),
                        item("gtceu:exquisite_magneto_resonatic_gem", 1),
                        item("kubejs:circuit_resonatic_zpm", 1))
                .itemsOut(item("kubejs:circuit_resonatic_uv", 4))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "kubejs:circuit_resonatic_uhv", 750)
                .itemsIn(item("kubejs:smd_diode_exotic", 16),
                        item("kubejs:smd_capacitor_exotic", 16),
                        item("kubejs:smd_transistor_exotic", 16),
                        item("kubejs:imprinted_resonatic_circuit_board", 8),
                        item("gtceu:exquisite_magneto_resonatic_gem", 1),
                        item("kubejs:circuit_resonatic_uv", 1))
                .itemsOut(item("kubejs:circuit_resonatic_uhv", 4))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:circuit_resonatic_uev", 770)
                .itemsIn(item("kubejs:smd_diode_cosmic", 16),
                        item("kubejs:smd_capacitor_cosmic", 16),
                        item("kubejs:smd_transistor_cosmic", 16),
                        item("kubejs:imprinted_resonatic_circuit_board", 8),
                        item("gtceu:exquisite_magneto_resonatic_gem", 1),
                        item("kubejs:circuit_resonatic_uhv", 1))
                .itemsOut(item("kubejs:circuit_resonatic_uev", 4))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:circuit_resonatic_uiv", 790)
                .itemsIn(item("kubejs:smd_diode_supracausal", 16),
                        item("kubejs:smd_capacitor_supracausal", 16),
                        item("kubejs:smd_transistor_supracausal", 16),
                        item("kubejs:imprinted_resonatic_circuit_board", 8),
                        item("gtceu:exquisite_magneto_resonatic_gem", 1),
                        item("kubejs:circuit_resonatic_uev", 1))
                .itemsOut(item("kubejs:circuit_resonatic_uiv", 4))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:hui_circuit_1", 320)
                .itemsIn(item("gtceu:fiber_reinforced_printed_circuit_board", 1),
                        item("gtceu:yellow_garnet_plate", 16),
                        item("gtceu:soc", 8),
                        item("gtceu:nor_memory_chip", 32),
                        item("gtceu:aluminium_single_wire", 8),
                        item("gtceu:aluminium_rotor", 1))
                .itemsOut(item("kubejs:hui_circuit_1", 1))
                .eu(7680)
                .data("euTier", 5)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
    }
}
