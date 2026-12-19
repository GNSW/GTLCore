package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2AssemblyLineRecipes {

    private C2AssemblyLineRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
        part2(sink);
        part3(sink);
        part4(sink);
        part5(sink);
        part6(sink);
        part7(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembly_line");
        recipe(type, "gtceu:uhv_energy_input_hatch", 800)
                .itemsIn(item("gtceu:uhv_machine_hull", 1),
                        item("gtceu:europium_single_cable", 4),
                        item("kubejs:nm_chip", 2),
                        tag("gtceu:circuits/uhv", 1),
                        item("kubejs:uhv_voltage_coil", 2))
                .fluidsIn(fluid("gtceu:sodium_potassium", 10000), fluid("gtceu:soldering_alloy", 2880), fluid("gtceu:mutated_living_solder", 1296))
                .itemsOut(item("gtceu:uhv_energy_input_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uv_energy_input_hatch", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uv_energy_input_hatch"))))),
                        "type", "research"))
                .research("1x_gtceu_uv_energy_input_hatch", "{Count:1b,id:\"gtceu:uv_energy_input_hatch\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        512000, 1966080, 128)
                .save(sink);
        recipe(type, "gtceu:uhv_energy_output_hatch", 800)
                .itemsIn(item("gtceu:uhv_machine_hull", 1),
                        tag("forge:springs/europium", 4),
                        item("kubejs:nm_chip", 2),
                        tag("gtceu:circuits/uhv", 1),
                        item("kubejs:uhv_voltage_coil", 2))
                .fluidsIn(fluid("gtceu:sodium_potassium", 10000), fluid("gtceu:soldering_alloy", 2880), fluid("gtceu:mutated_living_solder", 1296))
                .itemsOut(item("gtceu:uhv_energy_output_hatch", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uv_energy_output_hatch", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uv_energy_output_hatch"))))),
                        "type", "research"))
                .research("1x_gtceu_uv_energy_output_hatch", "{Count:1b,id:\"gtceu:uv_energy_output_hatch\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 512000, 1966080, 128)
                .save(sink);
        recipe(type, "gtceu:uev_energy_input_hatch", 800)
                .itemsIn(item("gtceu:uev_machine_hull", 1),
                        item("gtceu:mithril_single_cable", 4),
                        item("kubejs:nm_chip", 2),
                        tag("gtceu:circuits/uev", 1),
                        item("kubejs:uev_voltage_coil", 2))
                .fluidsIn(fluid("gtceu:sodium_potassium", 10000), fluid("gtceu:soldering_alloy", 2880), fluid("gtceu:mutated_living_solder", 1296))
                .itemsOut(item("gtceu:uev_energy_input_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uhv_energy_input_hatch", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uhv_energy_input_hatch"))))),
                        "type", "research"))
                .research("1x_gtceu_uhv_energy_input_hatch", "{Count:1b,id:\"gtceu:uhv_energy_input_hatch\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 1024000, 7864320, 256)
                .save(sink);
        recipe(type, "gtceu:uev_energy_output_hatch", 800)
                .itemsIn(item("gtceu:uev_machine_hull", 1),
                        tag("forge:springs/mithril", 4),
                        item("kubejs:nm_chip", 2),
                        tag("gtceu:circuits/uev", 1),
                        item("kubejs:uev_voltage_coil", 2))
                .fluidsIn(fluid("gtceu:sodium_potassium", 10000), fluid("gtceu:soldering_alloy", 2880), fluid("gtceu:mutated_living_solder", 1296))
                .itemsOut(item("gtceu:uev_energy_output_hatch", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uhv_energy_output_hatch", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uhv_energy_output_hatch"))))),
                        "type", "research"))
                .research("1x_gtceu_uhv_energy_output_hatch", "{Count:1b,id:\"gtceu:uhv_energy_output_hatch\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 1024000, 7864320, 256)
                .save(sink);
        recipe(type, "gtceu:uiv_energy_input_hatch", 800)
                .itemsIn(item("gtceu:uiv_machine_hull", 1),
                        item("gtceu:neutronium_single_cable", 4),
                        item("kubejs:pm_chip", 2),
                        tag("gtceu:circuits/uiv", 1),
                        item("kubejs:uiv_voltage_coil", 2))
                .fluidsIn(fluid("gtceu:sodium_potassium", 10000), fluid("gtceu:soldering_alloy", 2880), fluid("gtceu:mutated_living_solder", 1296))
                .itemsOut(item("gtceu:uiv_energy_input_hatch", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uev_energy_input_hatch", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uev_energy_input_hatch"))))),
                        "type", "research"))
                .research("1x_gtceu_uev_energy_input_hatch", "{Count:1b,id:\"gtceu:uev_energy_input_hatch\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 2048000, 31457280, 512)
                .save(sink);
        recipe(type, "gtceu:uiv_energy_output_hatch", 800)
                .itemsIn(item("gtceu:uiv_machine_hull", 1),
                        tag("forge:springs/neutronium", 4),
                        item("kubejs:pm_chip", 2),
                        tag("gtceu:circuits/uiv", 1),
                        item("kubejs:uiv_voltage_coil", 2))
                .fluidsIn(fluid("gtceu:sodium_potassium", 10000), fluid("gtceu:soldering_alloy", 2880), fluid("gtceu:mutated_living_solder", 1296))
                .itemsOut(item("gtceu:uiv_energy_output_hatch", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uev_energy_output_hatch", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uev_energy_output_hatch"))))),
                        "type", "research"))
                .research("1x_gtceu_uev_energy_output_hatch", "{Count:1b,id:\"gtceu:uev_energy_output_hatch\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 2048000, 31457280, 512)
                .save(sink);
        recipe(type, "gtceu:uxv_energy_input_hatch", 800)
                .itemsIn(item("gtceu:uxv_machine_hull", 1),
                        item("gtceu:taranium_single_cable", 4),
                        item("kubejs:pm_chip", 2),
                        tag("gtceu:circuits/uxv", 1),
                        item("kubejs:uxv_voltage_coil", 2))
                .fluidsIn(fluid("gtceu:sodium_potassium", 10000), fluid("gtceu:soldering_alloy", 2880), fluid("gtceu:mutated_living_solder", 1296))
                .itemsOut(item("gtceu:uxv_energy_input_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uiv_energy_input_hatch", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uiv_energy_input_hatch"))))),
                        "type", "research"))
                .research("1x_gtceu_uiv_energy_input_hatch", "{Count:1b,id:\"gtceu:uiv_energy_input_hatch\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 4096000, 125829120, 1024)
                .save(sink);
        recipe(type, "gtceu:uxv_energy_output_hatch", 800)
                .itemsIn(item("gtceu:uxv_machine_hull", 1),
                        tag("forge:springs/taranium", 4),
                        item("kubejs:pm_chip", 2),
                        tag("gtceu:circuits/uxv", 1),
                        item("kubejs:uxv_voltage_coil", 2))
                .fluidsIn(fluid("gtceu:sodium_potassium", 10000), fluid("gtceu:soldering_alloy", 2880), fluid("gtceu:mutated_living_solder", 1296))
                .itemsOut(item("gtceu:uxv_energy_output_hatch", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uiv_energy_output_hatch", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uiv_energy_output_hatch"))))),
                        "type", "research"))
                .research("1x_gtceu_uiv_energy_output_hatch", "{Count:1b,id:\"gtceu:uiv_energy_output_hatch\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 4096000, 125829120, 1024)
                .save(sink);
        recipe(type, "gtceu:opv_energy_input_hatch", 800)
                .itemsIn(item("gtceu:opv_machine_hull", 1),
                        item("gtceu:crystalmatrix_single_cable", 4),
                        item("kubejs:fm_chip", 2),
                        tag("gtceu:circuits/opv", 1),
                        item("kubejs:opv_voltage_coil", 2))
                .fluidsIn(fluid("gtceu:sodium_potassium", 10000), fluid("gtceu:soldering_alloy", 2880), fluid("gtceu:mutated_living_solder", 1296))
                .itemsOut(item("gtceu:opv_energy_input_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uxv_energy_input_hatch", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uxv_energy_input_hatch"))))),
                        "type", "research"))
                .research("1x_gtceu_uxv_energy_input_hatch", "{Count:1b,id:\"gtceu:uxv_energy_input_hatch\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 8192000, 503316480, 2048)
                .save(sink);
        recipe(type, "gtceu:opv_energy_output_hatch", 800)
                .itemsIn(item("gtceu:opv_machine_hull", 1),
                        tag("forge:springs/crystalmatrix", 4),
                        item("kubejs:fm_chip", 2),
                        tag("gtceu:circuits/opv", 1),
                        item("kubejs:opv_voltage_coil", 2))
                .fluidsIn(fluid("gtceu:sodium_potassium", 10000), fluid("gtceu:soldering_alloy", 2880), fluid("gtceu:mutated_living_solder", 1296))
                .itemsOut(item("gtceu:opv_energy_output_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uxv_energy_output_hatch", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uxv_energy_output_hatch"))))),
                        "type", "research"))
                .research("1x_gtceu_uxv_energy_output_hatch", "{Count:1b,id:\"gtceu:uxv_energy_output_hatch\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 8192000, 503316480, 2048)
                .save(sink);
        recipe(type, "gtceu:max_energy_input_hatch", 800)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        item("gtceu:cosmicneutronium_single_cable", 4),
                        item("kubejs:fm_chip", 2),
                        tag("gtceu:circuits/max", 1),
                        item("kubejs:max_voltage_coil", 2))
                .fluidsIn(fluid("gtceu:sodium_potassium", 10000), fluid("gtceu:soldering_alloy", 2880), fluid("gtceu:mutated_living_solder", 1296))
                .itemsOut(item("gtceu:max_energy_input_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_opv_energy_input_hatch", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_opv_energy_input_hatch"))))),
                        "type", "research"))
                .research("1x_gtceu_opv_energy_input_hatch", "{Count:1b,id:\"gtceu:opv_energy_input_hatch\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 16384000, 503316480, 4096)
                .save(sink);
        recipe(type, "gtceu:max_energy_output_hatch", 800)
                .itemsIn(item("gtceu:max_machine_hull", 1),
                        tag("forge:springs/cosmicneutronium", 4),
                        item("kubejs:fm_chip", 2),
                        tag("gtceu:circuits/max", 1),
                        item("kubejs:max_voltage_coil", 2))
                .fluidsIn(fluid("gtceu:sodium_potassium", 10000), fluid("gtceu:soldering_alloy", 2880), fluid("gtceu:mutated_living_solder", 1296))
                .itemsOut(item("gtceu:max_energy_output_hatch", 1))
                .eu(503316480)
                .data("euTier", 13)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_opv_energy_output_hatch", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_opv_energy_output_hatch"))))),
                        "type", "research"))
                .research("1x_gtceu_opv_energy_output_hatch", "{Count:1b,id:\"gtceu:opv_energy_output_hatch\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 16384000, 503316480, 4096)
                .save(sink);
        recipe(type, "gtceu:magic_manufacturer", 600)
                .itemsIn(item("gtceu:adamantium_plate", 8),
                        item("gtceu:kanthal_rod", 16),
                        item("gtceu:ultimet_screw", 16),
                        item("minecraft:end_crystal", 16),
                        item("kubejs:ballast", 16),
                        item("gtceu:uev_electric_pump", 1),
                        item("gtceu:uev_field_generator", 2),
                        item("minecraft:dragon_egg", 1),
                        tag("gtceu:circuits/uiv", 4),
                        item("gtlcore:really_max_battery", 1),
                        item("gtceu:dense_obsidian_plate", 8),
                        item("gtceu:double_stellite_plate", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 2880),
                        fluid("gtceu:indalloy_140", 2592),
                        fluid("gtceu:mutated_living_solder", 1296),
                        fluid("gtceu:tairitsu", 1296))
                .itemsOut(item("gtceu:magic_manufacturer", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_magic_core", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_kubejs_magic_core"))))),
                        "type", "research"))
                .research("1x_kubejs_magic_core", "{Count:1b,id:\"kubejs:magic_core\"}", "{Count:1b,id:\"gtceu:data_module\"}", 512000, 7864320, 128)
                .save(sink);
        recipe(type, "kubejs:draconic_energy_core", 2400)
                .itemsIn(item("kubejs:wyvern_energy_core", 1),
                        item("gtceu:uv_lapotronic_battery", 64),
                        item("kubejs:awakened_core", 16),
                        item("kubejs:dragon_stabilizer_core", 16),
                        tag("gtceu:circuits/opv", 8),
                        item("gtceu:uv_solar_panel", 1),
                        item("kubejs:smd_capacitor_cosmic", 64),
                        item("kubejs:smd_diode_cosmic", 64),
                        item("kubejs:smd_resistor_cosmic", 64),
                        item("kubejs:smd_transistor_cosmic", 64),
                        item("kubejs:smd_inductor_cosmic", 64),
                        item("gtceu:draconiumawakened_block", 64))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 28800),
                        fluid("gtceu:draconiumawakened", 28800),
                        fluid("gtceu:cosmicneutronium", 14400),
                        fluid("gtceu:crystalmatrix", 14400))
                .itemsOut(item("kubejs:draconic_energy_core", 1))
                .eu(503316480)
                .data("euTier", 13)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_wyvern_energy_core", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_wyvern_energy_core"))))),
                        "type", "research"))
                .research("1x_kubejs_wyvern_energy_core", "{Count:1b,id:\"kubejs:wyvern_energy_core\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        4096000, 503316480, 1024)
                .save(sink);
        recipe(type, "gtceu:super_computation", 600)
                .itemsIn(item("gtceu:data_bank", 16),
                        tag("gtceu:circuits/uev", 64),
                        item("gtceu:uv_field_generator", 64),
                        item("gtceu:uv_field_generator", 64),
                        item("gtceu:data_module", 16),
                        item("gtceu:gold_nanoswarm", 8),
                        item("gtceu:hpca_bridge_component", 4),
                        item("gtceu:computer_monitor_cover", 16),
                        item("kubejs:optical_processing_core", 64),
                        item("kubejs:high_precision_crystal_soc", 64),
                        item("gtceu:enderite_quadruple_wire", 64),
                        item("gtceu:normal_optical_pipe", 64))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 2880),
                        fluid("gtceu:vanadium_gallium", 2880),
                        fluid("gtceu:pcb_coolant", 16000),
                        fluid("kubejs:gelid_cryotheum", 16000))
                .itemsOut(item("gtceu:super_computation", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_high_performance_computation_array", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_high_performance_computation_array"))))),
                        "type", "research"))
                .research("1x_gtceu_high_performance_computation_array", "{Count:1b,id:\"gtceu:high_performance_computation_array\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 1024000, 7864320, 256)
                .save(sink);
        recipe(type, "gtlcore:super_computation_component", 400)
                .itemsIn(item("gtceu:hpca_advanced_computation_component", 1),
                        item("gtceu:hpca_heat_sink_component", 1),
                        tag("gtceu:circuits/uhv", 4),
                        tag("gtceu:circuits/uev", 1),
                        item("gtceu:zpm_field_generator", 2),
                        item("gtceu:data_orb", 1),
                        item("kubejs:high_precision_crystal_soc", 1),
                        item("gtceu:normal_optical_pipe", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 576),
                        fluid("gtceu:vanadium_gallium", 576),
                        fluid("gtceu:pcb_coolant", 1000),
                        fluid("kubejs:gelid_cryotheum", 1000))
                .itemsOut(item("gtlcore:super_computation_component", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_advanced_computer_casing", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_advanced_computer_casing"))))),
                        "type", "research"))
                .research("1x_gtceu_advanced_computer_casing", "{Count:1b,id:\"gtceu:advanced_computer_casing\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 512000, 1966080, 128)
                .save(sink);
        recipe(type, "gtceu:large_chemical_plant", 400)
                .itemsIn(item("gtceu:large_chemical_reactor", 16),
                        item("gtceu:neutronium_spring", 4),
                        item("gtceu:uv_field_generator", 4),
                        tag("gtceu:circuits/uev", 4),
                        item("gtceu:polytetrafluoroethylene_nonuple_fluid_pipe", 4),
                        item("gtceu:uhv_electric_motor", 8),
                        item("gtceu:polytetrafluoroethylene_rod", 16),
                        item("gtceu:polytetrafluoroethylene_foil", 64),
                        item("gtceu:double_watertight_steel_plate", 16))
                .fluidsIn(fluid("gtceu:indalloy_140", 2880), fluid("gtceu:soldering_alloy", 2880), fluid("gtceu:polytetrafluoroethylene", 2880))
                .itemsOut(item("gtceu:large_chemical_plant", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_chemical_plant", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_chemical_plant"))))),
                        "type", "research"))
                .research("1x_gtceu_chemical_plant", "{Count:1b,id:\"gtceu:chemical_plant\"}", "{Count:1b,id:\"gtceu:data_module\"}", 256000,
                        1966080, 64)
                .save(sink);
        recipe(type, "gtceu:super_blast_smelter", 1200)
                .itemsIn(item("gtceu:tungsten_carbide_frame", 64),
                        item("gtceu:mega_blast_furnace", 64),
                        item("gtceu:mega_alloy_blast_smelter", 64),
                        item("gtceu:uv_field_generator", 64),
                        item("gtceu:iv_fluid_regulator", 64),
                        tag("gtceu:circuits/uev", 64),
                        item("gtceu:copper_nanoswarm", 64),
                        item("gtceu:ruthenium_trinium_americium_neutronate_hex_wire", 64),
                        item("gtceu:dense_tungsten_steel_plate", 14),
                        item("gtceu:dense_rhodium_plated_palladium_plate", 14),
                        item("gtceu:dense_naquadah_alloy_plate", 14),
                        item("gtceu:dense_darmstadtium_plate", 14),
                        item("gtceu:double_gallium_plate", 64),
                        item("gtceu:double_chromium_plate", 64),
                        item("gtceu:double_cobalt_plate", 64),
                        item("gtceu:double_ruthenium_trinium_americium_neutronate_plate", 64))
                .fluidsIn(fluid("gtceu:cobalt", 5760), fluid("gtceu:niobium", 5760), fluid("gtceu:astatine", 5760), fluid("gtceu:actinium", 5760))
                .itemsOut(item("gtceu:super_blast_smelter", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_multi_smelter", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_multi_smelter"))))),
                        "type", "research"))
                .research("1x_gtceu_multi_smelter", "{Count:1b,id:\"gtceu:multi_smelter\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1024000,
                        1966080, 256)
                .save(sink);
        recipe(type, "gtlcore:super_cooler_component", 400)
                .itemsIn(item("gtceu:hpca_active_cooler_component", 1),
                        item("gtceu:hpca_heat_sink_component", 1),
                        item("gtceu:tungsten_large_fluid_pipe", 4),
                        item("gtceu:naquadah_screw", 16),
                        item("gtceu:zpm_fluid_regulator", 1),
                        item("gtceu:fine_rhodium_wire", 32))
                .fluidsIn(fluid("gtceu:soldering_alloy", 576),
                        fluid("gtceu:vanadium_gallium", 576),
                        fluid("gtceu:pcb_coolant", 1000),
                        fluid("kubejs:gelid_cryotheum", 1000))
                .itemsOut(item("gtlcore:super_cooler_component", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_hpca_active_cooler_component", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_hpca_active_cooler_component"))))),
                        "type", "research"))
                .research("1x_gtceu_hpca_active_cooler_component", "{Count:1b,id:\"gtceu:hpca_active_cooler_component\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 512000, 1966080, 128)
                .save(sink);
        recipe(type, "gtceu:sps_crafting", 600)
                .itemsIn(item("gtceu:double_americium_plate", 8),
                        item("gtceu:uev_robot_arm", 32),
                        item("gtceu:uev_fluid_regulator", 8),
                        item("gtceu:long_rhodium_rod", 4),
                        tag("gtceu:circuits/uiv", 4),
                        item("gtceu:naquadah_nanoswarm", 4),
                        item("kubejs:pellet_antimatter", 1),
                        item("kubejs:rydberg_spinorial_assembly", 1),
                        item("gtceu:degenerate_rhenium_plate", 8),
                        item("gtceu:double_grisium_plate", 16))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1296),
                        fluid("gtceu:artherium_sn", 2880),
                        fluid("gtceu:soldering_alloy", 2880),
                        fluid("gtceu:mana", 10000))
                .itemsOut(item("gtceu:sps_crafting", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_pellet_antimatter", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_pellet_antimatter"))))),
                        "type", "research"))
                .research("1x_kubejs_pellet_antimatter", "{Count:1b,id:\"kubejs:pellet_antimatter\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        1024000, 31457280, 256)
                .save(sink);
        recipe(type, "gtceu:advanced_sps_crafting", 600)
                .itemsIn(item("gtceu:uiv_emitter", 4),
                        item("gtceu:uiv_sensor", 4),
                        item("kubejs:rydberg_spinorial_assembly", 4),
                        item("kubejs:pellet_antimatter", 16),
                        item("minecraft:reinforced_deepslate", 16),
                        item("minecraft:crying_obsidian", 64),
                        item("minecraft:crying_obsidian", 64),
                        tag("gtceu:circuits/uxv", 4),
                        item("gtceu:uiv_field_generator", 4),
                        item("gtlcore:really_max_battery", 1),
                        item("gtceu:neutronium_nanoswarm", 16),
                        item("gtceu:double_gold_plate", 16))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 864),
                        fluid("gtceu:mutated_living_solder", 1296),
                        fluid("gtceu:soldering_alloy", 2880),
                        fluid("gtceu:echoite", 2880))
                .itemsOut(item("gtceu:advanced_sps_crafting", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_sps_crafting", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_sps_crafting"))))),
                        "type", "research"))
                .research("1x_gtceu_sps_crafting", "{Count:1b,id:\"gtceu:sps_crafting\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1024000,
                        125829120, 256)
                .save(sink);
        recipe(type, "gtceu:mass_fabricator", 600)
                .itemsIn(item("gtceu:double_black_titanium_plate", 8),
                        item("gtceu:long_hsse_rod", 4),
                        item("gtceu:adamantium_screw", 16),
                        item("gtceu:uiv_field_generator", 4),
                        item("gtceu:uiv_electric_pump", 1),
                        item("gtceu:long_rhodium_rod", 4),
                        tag("gtceu:circuits/uxv", 4),
                        item("gtceu:enderium_nanoswarm", 8),
                        item("gtceu:double_blue_alloy_plate", 8),
                        item("gtceu:double_grisium_plate", 32))
                .fluidsIn(fluid("gtceu:soldering_alloy", 2880),
                        fluid("gtceu:tairitsu", 2880),
                        fluid("gtceu:indalloy_140", 2592),
                        fluid("gtceu:mutated_living_solder", 1296))
                .itemsOut(item("gtceu:mass_fabricator", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_matter_fabricator", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_matter_fabricator"))))),
                        "type", "research"))
                .research("1x_gtceu_matter_fabricator", "{Count:1b,id:\"gtceu:matter_fabricator\"}", "{Count:1b,id:\"gtceu:data_module\"}", 2048000,
                        125829120, 512)
                .save(sink);
        recipe(type, "gtceu:matter_fabricator", 800)
                .itemsIn(item("gtceu:double_tritanium_plate", 8),
                        item("gtceu:long_bismuth_bronze_rod", 16),
                        item("gtceu:sterling_silver_screw", 32),
                        item("gtceu:ruthenium_trinium_americium_neutronate_octal_wire", 4),
                        item("gtceu:uhv_field_generator", 2),
                        tag("gtceu:circuits/uev", 4),
                        item("gtceu:fluxed_electrum_plate", 16),
                        item("gtceu:technetium_plate", 16),
                        item("gtceu:double_abyssalalloy_plate", 8),
                        item("gtceu:double_rose_gold_plate", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1296),
                        fluid("gtceu:gold", 1296),
                        fluid("gtceu:silicon_carbide", 1296),
                        fluid("gtceu:aluminium_bronze", 1296))
                .itemsOut(item("gtceu:matter_fabricator", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_large_recycler", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_large_recycler"))))),
                        "type", "research"))
                .research("1x_gtceu_large_recycler", "{Count:1b,id:\"gtceu:large_recycler\"}", "{Count:1b,id:\"gtceu:data_module\"}", 512000,
                        1966080, 128)
                .save(sink);
        recipe(type, "gtceu:assembler_module", 1200)
                .itemsIn(item("gtlcore:advanced_assembly_line_unit", 4),
                        item("gtceu:uv_emitter", 4),
                        item("gtceu:uv_sensor", 4),
                        item("gtceu:uv_robot_arm", 4),
                        item("gtceu:uv_conveyor_module", 4),
                        tag("gtceu:circuits/uhv", 4),
                        item("gtceu:enriched_naquadah_trinium_europium_duranide_hex_wire", 4),
                        item("gtceu:double_pikyonium_plate", 8))
                .fluidsIn(fluid("gtceu:soldering_alloy", 2880), fluid("gtceu:artherium_sn", 2880))
                .itemsOut(item("gtceu:assembler_module", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_advanced_assembly_line", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_advanced_assembly_line"))))),
                        "type", "research"))
                .research("1x_gtceu_advanced_assembly_line", "{Count:1b,id:\"gtceu:advanced_assembly_line\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 1024000, 491520, 256)
                .save(sink);
        recipe(type, "gtceu:resource_collection", 1200)
                .itemsIn(item("gtceu:large_void_miner", 1),
                        item("gtceu:void_fluid_drilling_rig", 1),
                        item("gtceu:uv_robot_arm", 4),
                        item("gtceu:stellite_gear", 16),
                        item("gtceu:uv_conveyor_module", 4),
                        tag("gtceu:circuits/uhv", 4),
                        item("gtceu:enriched_naquadah_trinium_europium_duranide_hex_wire", 4),
                        item("gtceu:double_pikyonium_plate", 8))
                .fluidsIn(fluid("gtceu:soldering_alloy", 2880), fluid("gtceu:artherium_sn", 2880))
                .itemsOut(item("gtceu:resource_collection", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_luv_large_miner", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_luv_large_miner"))))),
                        "type", "research"))
                .research("1x_gtceu_luv_large_miner", "{Count:1b,id:\"gtceu:luv_large_miner\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1024000,
                        491520, 256)
                .save(sink);
        recipe(type, "gtlcore:power_module", 400)
                .itemsIn(item("gtceu:hssg_frame", 1),
                        item("gtceu:iv_field_generator", 2),
                        item("gtceu:luv_conveyor_module", 4),
                        item("gtceu:uv_electric_motor", 1),
                        item("gtceu:battery_alloy_rod", 4),
                        item("gtceu:small_darmstadtium_gear", 2),
                        item("gtceu:advanced_power_thruster", 4),
                        item("gtceu:double_blue_steel_plate", 6))
                .fluidsIn(fluid("gtceu:indalloy_140", 864),
                        fluid("gtceu:soldering_alloy", 1152),
                        fluid("gtceu:curium", 1152),
                        fluid("gtceu:lubricant", 2304))
                .itemsOut(item("gtlcore:power_module", 1))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_gravitation_engine_unit", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_gravitation_engine_unit"))))),
                        "type", "research"))
                .research("1x_gtceu_gravitation_engine_unit", "{Count:1b,id:\"gtceu:gravitation_engine_unit\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 256000, 30720, 64)
                .save(sink);
        recipe(type, "gtlcore:power_module_2", 400)
                .itemsIn(item("gtlcore:power_module", 1),
                        item("gtceu:luv_field_generator", 2),
                        item("gtceu:zpm_conveyor_module", 4),
                        item("gtceu:uhv_electric_motor", 1),
                        item("gtceu:small_neutronium_gear", 2),
                        item("gtceu:double_fluxed_electrum_plate", 6))
                .fluidsIn(fluid("gtceu:indalloy_140", 864),
                        fluid("gtceu:soldering_alloy", 1152),
                        fluid("gtceu:berkelium", 1152),
                        fluid("gtceu:lubricant", 2304))
                .itemsOut(item("gtlcore:power_module_2", 1))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_power_module", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_power_module"))))),
                        "type", "research"))
                .research("1x_gtlcore_power_module", "{Count:1b,id:\"gtlcore:power_module\"}", "{Count:1b,id:\"gtceu:data_module\"}", 512000,
                        122880, 128)
                .save(sink);
        recipe(type, "gtlcore:power_module_3", 400)
                .itemsIn(item("gtlcore:power_module_2", 1),
                        item("gtceu:zpm_field_generator", 2),
                        item("gtceu:uv_conveyor_module", 4),
                        item("gtceu:uev_electric_motor", 1),
                        item("gtceu:small_quantanium_gear", 2),
                        item("gtceu:double_titansteel_plate", 6))
                .fluidsIn(fluid("gtceu:indalloy_140", 864),
                        fluid("gtceu:soldering_alloy", 1152),
                        fluid("gtceu:californium", 1152),
                        fluid("gtceu:lubricant", 2304))
                .itemsOut(item("gtlcore:power_module_3", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_power_module_2", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_power_module_2"))))),
                        "type", "research"))
                .research("1x_gtlcore_power_module_2", "{Count:1b,id:\"gtlcore:power_module_2\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1024000,
                        491520, 256)
                .save(sink);
    }

    private static void part2(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembly_line");
        recipe(type, "gtlcore:power_module_4", 400)
                .itemsIn(item("gtlcore:power_module_3", 1),
                        item("gtceu:uv_field_generator", 2),
                        item("gtceu:uhv_conveyor_module", 4),
                        item("gtceu:uiv_electric_motor", 1),
                        item("gtceu:small_infuscolium_gear", 2),
                        item("gtceu:double_uruium_plate", 6))
                .fluidsIn(fluid("gtceu:indalloy_140", 864),
                        fluid("gtceu:soldering_alloy", 1152),
                        fluid("gtceu:fermium", 1152),
                        fluid("gtceu:lubricant", 2304))
                .itemsOut(item("gtlcore:power_module_4", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_power_module_3", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_power_module_3"))))),
                        "type", "research"))
                .research("1x_gtlcore_power_module_3", "{Count:1b,id:\"gtlcore:power_module_3\"}", "{Count:1b,id:\"gtceu:data_module\"}", 2048000,
                        1966080, 512)
                .save(sink);
        recipe(type, "gtlcore:power_module_5", 400)
                .itemsIn(item("gtlcore:power_module_4", 1),
                        item("gtceu:uhv_field_generator", 2),
                        item("gtceu:uev_conveyor_module", 4),
                        item("gtceu:uxv_electric_motor", 1),
                        item("gtceu:small_vibramantium_gear", 1),
                        item("gtceu:double_celestialtungsten_plate", 6))
                .fluidsIn(fluid("gtceu:indalloy_140", 864),
                        fluid("gtceu:soldering_alloy", 1152),
                        fluid("gtceu:mendelevium", 1152),
                        fluid("gtceu:lubricant", 2304))
                .itemsOut(item("gtlcore:power_module_5", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_power_module_4", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_power_module_4"))))),
                        "type", "research"))
                .research("1x_gtlcore_power_module_4", "{Count:1b,id:\"gtlcore:power_module_4\"}", "{Count:1b,id:\"gtceu:data_module\"}", 4096000,
                        7864320, 1024)
                .save(sink);
        recipe(type, "gtceu:stellar_forge", 600)
                .itemsIn(item("gtlcore:stellar_containment_casing", 4),
                        item("gtceu:naquadah_alloy_bolt", 64),
                        item("gtceu:trinium_plate", 32),
                        item("gtceu:darmstadtium_screw", 64),
                        item("gtceu:highurabilityompoundteel_rod", 64),
                        item("gtceu:titanium_tungsten_carbide_gear", 32),
                        item("kubejs:nm_chip", 32),
                        tag("gtceu:circuits/uev", 8),
                        item("gtceu:uhv_sensor", 8),
                        item("gtceu:uhv_emitter", 8),
                        item("gtceu:uhv_field_generator", 4),
                        item("gtceu:max_battery", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 20736),
                        fluid("gtceu:neutronium", 2880),
                        fluid("gtceu:protactinium", 2880),
                        fluid("gtceu:fermium", 2880))
                .itemsOut(item("gtceu:stellar_forge", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_stellar_containment_casing", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_stellar_containment_casing"))))),
                        "type", "research"))
                .research("1x_gtlcore_stellar_containment_casing", "{Count:1b,id:\"gtlcore:stellar_containment_casing\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 1024000, 1966080, 256)
                .save(sink);
        recipe(type, "gtceu:plasma_condenser", 300)
                .itemsIn(item("gtceu:inconel_792_screw", 64),
                        item("gtceu:rhodium_plated_palladium_plate", 16),
                        item("gtceu:small_neutronium_gear", 16),
                        item("gtceu:tungsten_carbide_gear", 8),
                        item("gtceu:uhv_electric_motor", 4),
                        item("gtceu:uhv_electric_pump", 4),
                        tag("gtceu:circuits/uev", 2),
                        item("kubejs:magnetic_trap", 4),
                        item("gtceu:copper_nanoswarm", 2),
                        item("gtceu:uhv_sensor", 4),
                        item("gtceu:double_tungsten_plate", 8),
                        item("gtceu:double_zirconium_carbide_plate", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 5760),
                        fluid("gtceu:zirconium_carbide", 5760),
                        fluid("gtceu:tungsten_carbide", 5760),
                        fluid("gtceu:tantalum_carbide", 5760))
                .itemsOut(item("gtceu:plasma_condenser", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_mega_vacuum_freezer", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_mega_vacuum_freezer"))))),
                        "type", "research"))
                .research("1x_gtceu_mega_vacuum_freezer", "{Count:1b,id:\"gtceu:mega_vacuum_freezer\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        256000, 1966080, 64)
                .save(sink);
        recipe(type, "gtceu:void_fluid_drilling_rig", 600)
                .itemsIn(item("gtceu:mv_fluid_drilling_rig", 1),
                        item("gtceu:hv_fluid_drilling_rig", 1),
                        item("gtceu:ev_fluid_drilling_rig", 1),
                        item("gtceu:mv_field_generator", 4),
                        item("gtceu:hv_field_generator", 4),
                        item("gtceu:ev_field_generator", 4),
                        tag("gtceu:circuits/luv", 4),
                        item("gtceu:hsse_screw", 16),
                        item("gtceu:long_hssg_rod", 4),
                        item("gtceu:hsse_plate", 8))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1440))
                .itemsOut(item("gtceu:void_fluid_drilling_rig", 1))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_ev_fluid_drilling_rig", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_ev_fluid_drilling_rig"))))),
                        "type", "research"))
                .research("1x_gtceu_ev_fluid_drilling_rig", "{Count:1b,id:\"gtceu:ev_fluid_drilling_rig\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        256000, 30720, 64)
                .save(sink);
        recipe(type, "gtceu:large_void_miner", 800)
                .itemsIn(item("gtceu:ev_large_miner", 4),
                        item("gtceu:iv_large_miner", 4),
                        item("gtceu:luv_large_miner", 4),
                        item("gtceu:uranium_triplatinum_single_wire", 64),
                        item("gtceu:samarium_iron_arsenic_oxide_single_wire", 64),
                        item("gtceu:indium_tin_barium_titanium_cuprate_single_wire", 64),
                        item("gtceu:ev_field_generator", 8),
                        item("gtceu:iv_field_generator", 8),
                        item("gtceu:luv_field_generator", 8),
                        item("gtceu:ev_sensor", 8),
                        item("gtceu:iv_sensor", 8),
                        item("gtceu:luv_sensor", 8),
                        tag("gtceu:circuits/uv", 16),
                        item("gtceu:double_osmium_plate", 16),
                        item("gtceu:double_black_steel_plate", 16),
                        item("gtceu:double_niobium_nitride_plate", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 5760),
                        fluid("gtceu:fall_king", 5760),
                        fluid("gtceu:energetic_alloy", 5760),
                        fluid("gtceu:tanmolyium", 5760))
                .itemsOut(item("gtceu:large_void_miner", 1))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_void_miner", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_void_miner"))))),
                        "type", "research"))
                .research("1x_gtceu_void_miner", "{Count:1b,id:\"gtceu:void_miner\"}", "{Count:1b,id:\"gtceu:data_module\"}", 256000, 122880, 64)
                .save(sink);
        recipe(type, "gtceu:annihilate_generator", 1800)
                .itemsIn(item("gtlcore:graviton_field_constraint_casing", 1),
                        item("gtceu:uxv_emitter", 4),
                        item("gtceu:uxv_sensor", 4),
                        tag("gtceu:circuits/opv", 4),
                        item("gtceu:uxv_field_generator", 16),
                        item("kubejs:rydberg_spinorial_assembly", 4),
                        item("kubejs:uxv_voltage_coil", 16),
                        item("gtlcore:insanely_max_battery", 1),
                        item("gtceu:double_draconium_plate", 8),
                        item("gtceu:double_legendarium_plate", 8))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 4000),
                        fluid("gtceu:neutronium_doped_nanotubes", 4000),
                        fluid("gtceu:europium", 8192),
                        fluid("gtceu:tairitsu", 8192))
                .itemsOut(item("gtceu:annihilate_generator", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_annihilation_constrainer", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_annihilation_constrainer"))))),
                        "type", "research"))
                .research("1x_kubejs_annihilation_constrainer", "{Count:1b,id:\"kubejs:annihilation_constrainer\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 16384000, 125829120, 4096)
                .save(sink);
        recipe(type, "kubejs:suprachronal_mainframe_complex", 8000)
                .itemsIn(item("gtceu:eternity_frame", 2),
                        item("kubejs:chaotic_core", 1),
                        item("gtceu:micro_processor_mainframe", 1),
                        item("gtceu:nano_processor_mainframe", 1),
                        item("gtceu:quantum_processor_mainframe", 1),
                        item("gtceu:crystal_processor_mainframe", 1),
                        item("gtceu:wetware_processor_mainframe", 1),
                        item("kubejs:bioware_mainframe", 1),
                        item("kubejs:optical_mainframe", 1),
                        item("kubejs:exotic_mainframe", 1),
                        item("kubejs:cosmic_mainframe", 1),
                        item("kubejs:supracausal_mainframe", 1),
                        item("kubejs:eternity_catalyst", 1),
                        item("kubejs:nuclear_star", 16),
                        item("gtceu:eternity_foil", 16),
                        item("gtceu:eternity_plate", 4))
                .fluidsIn(fluid("gtceu:infinity", 1000),
                        fluid("gtceu:spacetime", 1000),
                        fluid("gtceu:eternity", 1000),
                        fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 1000))
                .itemsOut(item("kubejs:suprachronal_mainframe_complex", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_suprachronal_max", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_suprachronal_max"))))),
                        "type", "research"))
                .research("1x_kubejs_suprachronal_max", "{Count:1b,id:\"kubejs:suprachronal_max\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        32768000, 2013265920, 8192)
                .save(sink);
        recipe(type, "gtceu:chemical_plant", 600)
                .itemsIn(item("gtceu:polybenzimidazole_foil", 32),
                        item("gtceu:watertight_steel_plate", 32),
                        item("gtceu:long_cupronickel_rod", 32),
                        item("gtceu:polytetrafluoroethylene_large_fluid_pipe", 8),
                        item("gtceu:ptfe_pipe_casing", 4),
                        item("gtceu:inert_machine_casing", 4),
                        tag("gtceu:circuits/luv", 4),
                        item("gtceu:luv_electric_motor", 4),
                        item("gtceu:double_watertight_steel_plate", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 2304), fluid("gtceu:polytetrafluoroethylene", 2304))
                .itemsOut(item("gtceu:chemical_plant", 1))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_large_chemical_reactor", "dataItem",
                                object("id", "gtceu:data_stick", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_large_chemical_reactor"))))),
                        "type", "research"))
                .research("1x_gtceu_large_chemical_reactor", "{Count:1b,id:\"gtceu:large_chemical_reactor\"}", "{Count:1b,id:\"gtceu:data_stick\"}",
                        2400, 7680, 0)
                .save(sink);
        recipe(type, "gtlcore:iridium_casing", 200)
                .itemsIn(item("gtceu:iridium_frame", 2),
                        item("gtceu:titanium_turbine_casing", 1),
                        item("gtceu:stainless_steel_turbine_casing", 1),
                        item("gtceu:osmiridium_foil", 4),
                        item("gtceu:iridium_foil", 4),
                        item("gtceu:tanmolyium_plate", 1),
                        item("gtceu:double_iridium_plate", 1),
                        item("gtceu:double_osmiridium_plate", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1440), fluid("gtceu:iridium", 576))
                .itemsOut(item("gtlcore:iridium_casing", 2))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_large_scale_assembler_casing", "dataItem",
                                object("id", "gtceu:data_stick", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_large_scale_assembler_casing"))))),
                        "type", "research"))
                .research("1x_gtceu_large_scale_assembler_casing", "{Count:1b,id:\"gtceu:large_scale_assembler_casing\"}",
                        "{Count:1b,id:\"gtceu:data_stick\"}", 1200, 30720, 0)
                .save(sink);
        recipe(type, "gtceu:hyper_reactor", 500)
                .itemsIn(item("gtceu:uhpic_chip", 64),
                        item("kubejs:nm_chip", 64),
                        tag("gtceu:circuits/uev", 4),
                        item("gtceu:uev_electric_pump", 2),
                        item("gtceu:uev_field_generator", 2),
                        item("gtceu:double_orichalcum_plate", 4),
                        item("gtceu:double_enderite_plate", 4),
                        item("gtceu:naquadria_gear", 8),
                        item("gtceu:naquadah_nanoswarm", 16),
                        item("gtceu:naquadria_screw", 32),
                        item("gtceu:max_battery", 1))
                .fluidsIn(fluid("gtceu:indalloy_140", 1296),
                        fluid("gtceu:soldering_alloy", 1296),
                        fluid("gtceu:mutated_living_solder", 864),
                        fluid("gtceu:artherium_sn", 864))
                .itemsOut(item("gtceu:hyper_reactor", 1))
                .eu(2000000)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_large_naquadah_reactor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_large_naquadah_reactor"))))),
                        "type", "research"))
                .research("1x_gtceu_large_naquadah_reactor", "{Count:1b,id:\"gtceu:large_naquadah_reactor\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 512000, 7864320, 128)
                .save(sink);
        recipe(type, "gtceu:advanced_hyper_reactor", 600)
                .itemsIn(item("kubejs:nm_chip", 64),
                        item("kubejs:pm_chip", 64),
                        tag("gtceu:circuits/uxv", 4),
                        item("gtceu:uiv_electric_pump", 2),
                        item("gtceu:uiv_field_generator", 2),
                        item("gtceu:double_seaborgium_plate", 8),
                        item("gtceu:double_taranium_plate", 8),
                        item("gtceu:naquadria_gear", 16),
                        item("gtceu:naquadria_screw", 64),
                        item("gtceu:infuscolium_nanoswarm", 64),
                        item("gtlcore:transcendent_max_battery", 1))
                .fluidsIn(fluid("gtceu:tairitsu", 2304),
                        fluid("gtceu:soldering_alloy", 1296),
                        fluid("gtceu:indalloy_140", 1296),
                        fluid("gtceu:super_mutated_living_solder", 864))
                .itemsOut(item("gtceu:advanced_hyper_reactor", 1))
                .eu(32000000)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_hyper_reactor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_hyper_reactor"))))),
                        "type", "research"))
                .research("1x_gtceu_hyper_reactor", "{Count:1b,id:\"gtceu:hyper_reactor\"}", "{Count:1b,id:\"gtceu:data_module\"}", 4096000,
                        31457280, 1024)
                .save(sink);
        recipe(type, "gtlcore:really_max_battery", 2400)
                .itemsIn(item("gtceu:double_neutronium_plate", 16),
                        tag("gtceu:circuits/uev", 16),
                        item("gtceu:max_battery", 1),
                        item("kubejs:bioware_processing_core", 8),
                        item("kubejs:nm_wafer", 64),
                        item("kubejs:nm_wafer", 64),
                        item("kubejs:smd_diode_bioware", 64),
                        item("kubejs:smd_capacitor_bioware", 64),
                        item("kubejs:smd_resistor_bioware", 64),
                        item("kubejs:smd_transistor_bioware", 64),
                        item("kubejs:smd_inductor_bioware", 64),
                        item("gtceu:enderite_double_wire", 64),
                        item("gtceu:quantanium_bolt", 64))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 17280),
                        fluid("gtceu:polyetheretherketone", 5760),
                        fluid("gtceu:neutronium", 1296),
                        fluid("gtceu:duranium", 2592))
                .itemsOut(item("gtlcore:really_max_battery", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_max_battery", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_max_battery"))))),
                        "type", "research"))
                .research("1x_gtceu_max_battery", "{Count:1b,id:\"gtceu:max_battery\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1152000, 1966080, 288)
                .save(sink);
        recipe(type, "gtlcore:transcendent_max_battery", 2800)
                .itemsIn(item("gtceu:double_quantanium_plate", 16),
                        tag("gtceu:circuits/uiv", 16),
                        item("gtlcore:really_max_battery", 1),
                        item("kubejs:optical_processing_core", 8),
                        item("kubejs:nm_wafer", 64),
                        item("kubejs:nm_wafer", 64),
                        item("kubejs:smd_diode_optical", 64),
                        item("kubejs:smd_capacitor_optical", 64),
                        item("kubejs:smd_resistor_optical", 64),
                        item("kubejs:smd_transistor_optical", 64),
                        item("kubejs:smd_inductor_optical", 64),
                        item("gtceu:echoite_double_wire", 64),
                        item("gtceu:adamantium_bolt", 64))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 17280),
                        fluid("gtceu:zylon", 5760),
                        fluid("gtceu:adamantine", 2592),
                        fluid("gtceu:adamantium", 2592))
                .itemsOut(item("gtlcore:transcendent_max_battery", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_really_max_battery", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_really_max_battery"))))),
                        "type", "research"))
                .research("1x_gtlcore_really_max_battery", "{Count:1b,id:\"gtlcore:really_max_battery\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        2304000, 7864320, 576)
                .save(sink);
        recipe(type, "gtlcore:extremely_max_battery", 3200)
                .itemsIn(item("gtceu:double_adamantium_plate", 16),
                        tag("gtceu:circuits/uxv", 16),
                        item("gtlcore:transcendent_max_battery", 1),
                        item("kubejs:exotic_processing_core", 8),
                        item("kubejs:pm_wafer", 64),
                        item("kubejs:pm_wafer", 64),
                        item("kubejs:smd_diode_exotic", 64),
                        item("kubejs:smd_capacitor_exotic", 64),
                        item("kubejs:smd_resistor_exotic", 64),
                        item("kubejs:smd_transistor_exotic", 64),
                        item("kubejs:smd_inductor_exotic", 64),
                        item("gtceu:legendarium_double_wire", 64),
                        item("gtceu:vibranium_bolt", 64))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 17280),
                        fluid("gtceu:kevlar", 5760),
                        fluid("gtceu:vibranium", 2592),
                        fluid("gtceu:heavy_quark_degenerate_matter", 2592))
                .itemsOut(item("gtlcore:extremely_max_battery", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_transcendent_max_battery", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_transcendent_max_battery"))))),
                        "type", "research"))
                .research("1x_gtlcore_transcendent_max_battery", "{Count:1b,id:\"gtlcore:transcendent_max_battery\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 4608000, 31457280, 1152)
                .save(sink);
        recipe(type, "gtlcore:insanely_max_battery", 3600)
                .itemsIn(item("gtceu:double_vibranium_plate", 16),
                        tag("gtceu:circuits/opv", 16),
                        item("gtlcore:extremely_max_battery", 1),
                        item("kubejs:cosmic_processing_core", 8),
                        item("kubejs:pm_wafer", 64),
                        item("kubejs:pm_wafer", 64),
                        item("kubejs:smd_diode_cosmic", 64),
                        item("kubejs:smd_capacitor_cosmic", 64),
                        item("kubejs:smd_resistor_cosmic", 64),
                        item("kubejs:smd_transistor_cosmic", 64),
                        item("kubejs:smd_inductor_cosmic", 64),
                        item("gtceu:draconiumawakened_double_wire", 64),
                        item("gtceu:draconium_bolt", 64))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 17280),
                        fluid("gtceu:fullerene_polymer_matrix_pulp", 5760),
                        fluid("gtceu:legendarium", 2592),
                        fluid("gtceu:draconiumawakened", 2592))
                .itemsOut(item("gtlcore:insanely_max_battery", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_extremely_max_battery", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_extremely_max_battery"))))),
                        "type", "research"))
                .research("1x_gtlcore_extremely_max_battery", "{Count:1b,id:\"gtlcore:extremely_max_battery\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 9216000, 125829120, 2304)
                .save(sink);
        recipe(type, "gtlcore:mega_max_battery", 4000)
                .itemsIn(item("gtceu:double_draconium_plate", 16),
                        tag("gtceu:circuits/max", 16),
                        item("gtlcore:insanely_max_battery", 1),
                        item("kubejs:supracausal_processing_core", 8),
                        item("kubejs:fm_wafer", 64),
                        item("kubejs:fm_wafer", 64),
                        item("kubejs:smd_diode_supracausal", 64),
                        item("kubejs:smd_capacitor_supracausal", 64),
                        item("kubejs:smd_resistor_supracausal", 64),
                        item("kubejs:smd_transistor_supracausal", 64),
                        item("kubejs:smd_inductor_supracausal", 64),
                        item("gtceu:infinity_quadruple_wire", 64),
                        item("gtceu:transcendentmetal_bolt", 64))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 24560),
                        fluid("gtceu:radox", 5760),
                        fluid("gtceu:infinity", 2592),
                        fluid("gtceu:spacetime", 2592))
                .itemsOut(item("gtlcore:mega_max_battery", 1))
                .eu(503316480)
                .data("euTier", 13)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_insanely_max_battery", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_insanely_max_battery"))))),
                        "type", "research"))
                .research("1x_gtlcore_insanely_max_battery", "{Count:1b,id:\"gtlcore:insanely_max_battery\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 18432000, 503316480, 4608)
                .save(sink);
        recipe(type, "gtceu:advanced_assembly_line", 400)
                .itemsIn(item("gtceu:assembly_line_casing", 4),
                        item("gtceu:uv_robot_arm", 2),
                        item("gtceu:uv_emitter", 2),
                        item("gtceu:uv_sensor", 2),
                        tag("gtceu:circuits/uhv", 4),
                        item("gtceu:stellite_gear", 8),
                        item("gtceu:double_hssg_plate", 8),
                        item("gtceu:double_tanmolyium_plate", 8))
                .fluidsIn(fluid("gtceu:soldering_alloy", 5760),
                        fluid("gtceu:rose_gold", 5760),
                        fluid("gtceu:osmiridium", 5760),
                        fluid("gtceu:vanadium_gallium", 5760))
                .itemsOut(item("gtceu:advanced_assembly_line", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_assembly_line", "dataItem",
                                object("id", "gtceu:data_orb", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_assembly_line"))))),
                        "type", "research"))
                .research("1x_gtceu_assembly_line", "{Count:1b,id:\"gtceu:assembly_line\"}", "{Count:1b,id:\"gtceu:data_orb\"}", 128000, 491520, 32)
                .save(sink);
        recipe(type, "gtceu:space_probe_surface_reception", 400)
                .itemsIn(item("gtceu:double_adamantine_plate", 12),
                        item("gtceu:neutronium_gear", 12),
                        item("gtceu:double_titansteel_plate", 16),
                        item("gtceu:fullerene_polymer_matrix_pulp_foil", 6),
                        tag("gtceu:circuits/uxv", 4),
                        item("gtceu:uxv_emitter", 4),
                        item("gtceu:uxv_sensor", 4),
                        item("gtceu:astraltitanium_rod", 16),
                        item("kubejs:lepton_trap_crystal", 8),
                        item("kubejs:scintillator", 4),
                        item("gtceu:fusion_coil", 2),
                        item("gtceu:double_arceusalloy2b_plate", 16))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 864),
                        fluid("gtceu:tairitsu", 1296),
                        fluid("gtceu:soldering_alloy", 1296),
                        fluid("gtceu:cinobite", 864))
                .itemsOut(item("gtceu:space_probe_surface_reception", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_resource_collection", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_resource_collection"))))),
                        "type", "research"))
                .research("1x_gtceu_resource_collection", "{Count:1b,id:\"gtceu:resource_collection\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        2048000, 125829120, 512)
                .save(sink);
        recipe(type, "gtceu:eye_of_harmony", 2400)
                .itemsIn(item("gtlcore:dimension_injection_casing", 16),
                        item("kubejs:spacetime_compression_field_generator", 16),
                        item("kubejs:dimensional_stability_casing", 16),
                        item("gtceu:uv_world_accelerator", 64),
                        item("gtceu:resource_collection", 64),
                        item("gtceu:high_performance_computation_array", 64),
                        item("kubejs:ctc_computational_unit", 32),
                        item("kubejs:stabilized_wormhole_generator", 32),
                        tag("gtceu:circuits/max", 16),
                        item("gtceu:cosmicneutronium_nanoswarm", 16),
                        item("gtceu:opv_emitter", 64),
                        item("gtceu:opv_sensor", 64),
                        item("gtceu:opv_robot_arm", 64),
                        item("kubejs:time_dilation_containment_unit", 64),
                        item("gtlcore:insanely_max_battery", 4),
                        item("gtceu:double_chaos_plate", 32))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 480000),
                        fluid("gtceu:liquid_degenerate_rhenium", 100000),
                        fluid("gtceu:neutronium", 57600),
                        fluid("gtceu:infinity", 16000))
                .itemsOut(item("gtceu:eye_of_harmony", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_recursively_folded_negative_space", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_recursively_folded_negative_space"))))),
                        "type", "research"))
                .research("1x_kubejs_recursively_folded_negative_space", "{Count:1b,id:\"kubejs:recursively_folded_negative_space\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 32768000, 2013265920, 8192)
                .save(sink);
        recipe(type, "gtceu:dimensionally_transcendent_plasma_forge", 4000)
                .itemsIn(item("gtceu:black_titanium_frame", 16),
                        item("kubejs:dimensional_bridge_casing", 8),
                        item("gtceu:super_blast_smelter", 16),
                        item("gtceu:uiv_energy_input_hatch", 4),
                        item("gtceu:echoite_hex_wire", 8),
                        tag("gtceu:circuits/uiv", 32),
                        item("gtceu:zpm_quantum_chest", 16),
                        item("gtceu:zpm_quantum_tank", 16),
                        item("gtceu:uiv_field_generator", 16),
                        item("gtceu:uiv_electric_pump", 8),
                        item("gtlcore:extremely_max_battery", 1),
                        item("gtceu:uruium_nanoswarm", 16),
                        item("gtceu:astraltitanium_plate", 64),
                        item("gtceu:arceusalloy2b_plate", 64),
                        item("gtceu:double_hassium_plate", 32),
                        item("gtceu:double_hastelloyx_78_plate", 32))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 12960),
                        fluid("gtceu:transition", 5760),
                        fluid("gtceu:hastelloyx_78", 5760),
                        fluid("gtceu:hastelloyk_243", 5760))
                .itemsOut(item("gtceu:dimensionally_transcendent_plasma_forge", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_stellar_forge", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_stellar_forge"))))),
                        "type", "research"))
                .research("1x_gtceu_stellar_forge", "{Count:1b,id:\"gtceu:stellar_forge\"}", "{Count:1b,id:\"gtceu:data_module\"}", 16384000,
                        31457280, 4096)
                .save(sink);
        recipe(type, "gtceu:dimensionally_transcendent_mixer", 2000)
                .itemsIn(item("gtceu:black_titanium_frame", 16),
                        item("gtceu:luv_mixer", 64),
                        item("gtceu:zpm_mixer", 48),
                        item("gtceu:uv_mixer", 32),
                        item("gtceu:uhv_mixer", 16),
                        item("gtceu:uev_mixer", 8),
                        item("gtceu:uiv_mixer", 4),
                        item("gtceu:luv_quantum_chest", 16),
                        item("gtceu:luv_quantum_tank", 16),
                        item("gtceu:uiv_field_generator", 4),
                        item("gtceu:uiv_electric_motor", 4),
                        item("gtceu:long_taranium_rod", 4),
                        item("gtceu:astraltitanium_gear", 16),
                        item("gtlcore:transcendent_max_battery", 1),
                        item("gtceu:vibranium_nanoswarm", 4),
                        item("gtceu:double_hastelloyx_78_plate", 16))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 12960),
                        fluid("gtceu:niobium_titanium", 5760),
                        fluid("gtceu:grisium", 5760),
                        fluid("gtceu:black_titanium", 5760))
                .itemsOut(item("gtceu:dimensionally_transcendent_mixer", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_large_mixer", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_large_mixer"))))),
                        "type", "research"))
                .research("1x_gtceu_large_mixer", "{Count:1b,id:\"gtceu:large_mixer\"}", "{Count:1b,id:\"gtceu:data_module\"}", 2048000, 31457280,
                        512)
                .save(sink);
        recipe(type, "gtceu:precision_assembler", 1000)
                .itemsIn(item("gtceu:zpm_robot_arm", 4),
                        item("gtceu:zpm_electric_piston", 4),
                        item("gtceu:zpm_conveyor_module", 4),
                        tag("gtceu:circuits/uv", 4),
                        item("gtceu:platinum_screw", 8),
                        item("gtceu:osmium_screw", 8),
                        item("gtceu:niobium_titanium_screw", 8),
                        item("gtceu:ruridit_screw", 8),
                        item("gtceu:mar_m_200_steel_rod", 8),
                        item("gtceu:trinium_gear", 4),
                        item("gtceu:double_inconel_792_plate", 8),
                        item("gtceu:double_hastelloy_n_plate", 8))
                .fluidsIn(fluid("gtceu:soldering_alloy", 5760),
                        fluid("gtceu:tantalum", 5760),
                        fluid("gtceu:manganese_phosphide", 5760),
                        fluid("gtceu:magnesium_diboride", 5760))
                .itemsOut(item("gtceu:precision_assembler", 1))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_large_assembler", "dataItem",
                                object("id", "gtceu:data_orb", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_large_assembler"))))),
                        "type", "research"))
                .research("1x_gtceu_large_assembler", "{Count:1b,id:\"gtceu:large_assembler\"}", "{Count:1b,id:\"gtceu:data_orb\"}", 192000, 122880,
                        48)
                .save(sink);
        recipe(type, "gtceu:decay_hastener", 400)
                .itemsIn(item("gtceu:neutron_reflector", 8),
                        item("gtceu:luv_field_generator", 4),
                        tag("gtceu:circuits/zpm", 4),
                        item("gtceu:fine_naquadria_wire", 16),
                        item("gtceu:long_darmstadtium_rod", 8),
                        item("gtceu:double_incoloy_ma_956_plate", 4),
                        item("gtceu:double_thorium_plate", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1296), fluid("gtceu:indalloy_140", 1296))
                .itemsOut(item("gtceu:decay_hastener", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_zpm_world_accelerator", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_zpm_world_accelerator"))))),
                        "type", "research"))
                .research("1x_gtceu_zpm_world_accelerator", "{Count:1b,id:\"gtceu:zpm_world_accelerator\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        128000, 491520, 32)
                .save(sink);
        recipe(type, "gtceu:compressed_stone_dust", 20)
                .itemsIn(item("gtceu:stone_dust", 64),
                        item("gtceu:stone_dust", 64),
                        item("gtceu:stone_dust", 64),
                        item("gtceu:stone_dust", 64),
                        item("gtceu:stone_dust", 64),
                        item("gtceu:stone_dust", 64),
                        item("gtceu:stone_dust", 64),
                        item("gtceu:stone_dust", 64),
                        item("gtceu:stone_dust", 64),
                        item("gtceu:stone_dust", 64),
                        item("gtceu:stone_dust", 64),
                        item("gtceu:stone_dust", 64),
                        item("gtceu:stone_dust", 64),
                        item("gtceu:stone_dust", 64),
                        item("gtceu:stone_dust", 64),
                        item("gtceu:stone_dust", 64))
                .itemsOut(item("gtceu:compressed_stone_dust", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_minecraft_reinforced_deepslate", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_minecraft_reinforced_deepslate"))))),
                        "type", "research"))
                .research("1x_minecraft_reinforced_deepslate", "{Count:1b,id:\"minecraft:reinforced_deepslate\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 512000, 31457280, 128)
                .save(sink);
        recipe(type, "kubejs:time_dilation_containment_unit", 100)
                .itemsIn(item("gtceu:naquadah_alloy_rod", 4),
                        item("gtceu:degenerate_rhenium_plate", 4),
                        item("gtceu:gravi_star", 2),
                        item("gtceu:ruthenium_trinium_americium_neutronate_single_wire", 2),
                        item("gtceu:uhv_emitter", 1))
                .fluidsIn(fluid("gtceu:fluxed_electrum", 288),
                        fluid("gtceu:mutated_living_solder", 288),
                        fluid("gtceu:neutronium", 288),
                        fluid("gtceu:tritanium", 576))
                .itemsOut(item("kubejs:time_dilation_containment_unit", 1))
                .eu(8000000)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_empty_laser_cooling_container", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_empty_laser_cooling_container"))))),
                        "type", "research"))
                .research("1x_kubejs_empty_laser_cooling_container", "{Count:1b,id:\"kubejs:empty_laser_cooling_container\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 256000, 31457280, 64)
                .save(sink);
        recipe(type, "kubejs:extremely_durable_plasma_cell", 150)
                .itemsIn(item("gtceu:neutronium_plate", 48),
                        item("gtceu:heavy_quark_degenerate_matter_large_fluid_pipe", 4),
                        item("gtceu:uxv_electric_pump", 2),
                        item("gtceu:uxv_field_generator", 2),
                        item("gtceu:infuscolium_nanoswarm", 1),
                        item("gtceu:quantumchromodynamically_confined_matter_frame", 2),
                        item("kubejs:force_field_glass", 4),
                        item("gtceu:fusion_coil", 8),
                        tag("gtceu:circuits/uiv", 2),
                        item("gtceu:double_adamantine_plate", 4),
                        item("gtceu:double_celestialtungsten_plate", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 2304),
                        fluid("gtceu:dalisenite", 2304),
                        fluid("gtceu:echoite", 2592),
                        fluid("gtceu:taranium", 1584))
                .itemsOut(item("kubejs:extremely_durable_plasma_cell", 1))
                .eu(15000000)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_plasma_containment_cell", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_plasma_containment_cell"))))),
                        "type", "research"))
                .research("1x_kubejs_plasma_containment_cell", "{Count:1b,id:\"kubejs:plasma_containment_cell\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 512000, 125829120, 128)
                .save(sink);
        recipe(type, "gtlcore:dimension_injection_casing", 400)
                .itemsIn(item("gtceu:osmiridium_plate", 6),
                        item("gtceu:lead_plate", 4),
                        item("gtceu:adamantium_bolt", 12),
                        tag("gtceu:circuits/iv", 2),
                        item("gtceu:enderite_single_wire", 2),
                        item("gtceu:ev_super_tank", 1),
                        item("gtceu:ev_super_chest", 1))
                .fluidsIn(fluid("gtceu:liquid_degenerate_rhenium", 200),
                        fluid("gtceu:vibrant_alloy", 288),
                        fluid("gtceu:astral_silver", 288),
                        fluid("gtceu:enriched_naquadah", 288))
                .itemsOut(item("gtlcore:dimension_injection_casing", 2))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_spacetime_assembly_line_casing", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_spacetime_assembly_line_casing"))))),
                        "type", "research"))
                .research("1x_kubejs_spacetime_assembly_line_casing", "{Count:1b,id:\"kubejs:spacetime_assembly_line_casing\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 2048000, 7864320, 512)
                .save(sink);
    }

    private static void part3(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembly_line");
        recipe(type, "kubejs:spacetime_compression_field_generator", 800)
                .itemsIn(item("gtlcore:dimensionally_transcendent_casing", 1),
                        item("kubejs:containment_field_generator", 1),
                        item("kubejs:dyson_deployment_casing", 4),
                        item("gtceu:opv_field_generator", 1),
                        item("kubejs:microwormhole_generator", 1),
                        item("gtceu:orichalcum_nanoswarm", 4),
                        item("gtceu:infinity_rod", 2),
                        item("gtceu:double_starmetal_plate", 1),
                        item("gtceu:double_quantumchromodynamically_confined_matter_plate", 1),
                        item("gtceu:double_titan_precision_steel_plate", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 576),
                        fluid("gtceu:cosmicneutronium", 288),
                        fluid("gtceu:crystalmatrix", 576),
                        fluid("gtceu:heavy_quark_degenerate_matter", 576))
                .itemsOut(item("kubejs:spacetime_compression_field_generator", 1))
                .eu(503316480)
                .data("euTier", 13)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_time_dilation_containment_unit", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_time_dilation_containment_unit"))))),
                        "type", "research"))
                .research("1x_kubejs_time_dilation_containment_unit", "{Count:1b,id:\"kubejs:time_dilation_containment_unit\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 4096000, 503316480, 1024)
                .save(sink);
        recipe(type, "kubejs:dimensional_bridge_casing", 400)
                .itemsIn(item("gtlcore:dimensionally_transcendent_casing", 1),
                        item("gtceu:uv_quantum_chest", 1),
                        item("gtceu:uv_quantum_tank", 1),
                        item("gtceu:enderite_single_wire", 2),
                        tag("gtceu:circuits/uv", 2),
                        item("gtceu:uhv_field_generator", 1))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 576),
                        fluid("gtceu:liquid_degenerate_rhenium", 200),
                        fluid("gtceu:duranium", 288),
                        fluid("gtceu:enriched_naquadah", 288))
                .itemsOut(item("kubejs:dimensional_bridge_casing", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_dimension_injection_casing", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_dimension_injection_casing"))))),
                        "type", "research"))
                .research("1x_gtlcore_dimension_injection_casing", "{Count:1b,id:\"gtlcore:dimension_injection_casing\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 4096000, 31457280, 1024)
                .save(sink);
        recipe(type, "kubejs:manifold_oscillatory_power_cell", 1800)
                .itemsIn(item("gtceu:titansteel_single_wire", 32),
                        item("gtceu:magnetic_neodymium_rod", 32),
                        item("gtceu:vibranium_plate", 16),
                        item("gtceu:fine_legendarium_wire", 8),
                        item("kubejs:amorphous_matter", 4),
                        item("gtceu:double_red_alloy_plate", 16),
                        item("gtceu:degenerate_rhenium_plate", 2),
                        item("gtceu:double_quantum_plate", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 144),
                        fluid("gtceu:taranium", 72),
                        fluid("gtceu:naquadria", 144),
                        fluid("gtceu:tritanium", 288))
                .itemsOut(item("kubejs:manifold_oscillatory_power_cell", 1))
                .eu(33550000)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_luv_vanadium_battery", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_luv_vanadium_battery"))))),
                        "type", "research"))
                .research("1x_gtceu_luv_vanadium_battery", "{Count:1b,id:\"gtceu:luv_vanadium_battery\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        512000, 31457280, 128)
                .save(sink);
        recipe(type, "kubejs:hyperdimensional_drone", 4800)
                .itemsIn(item("gtlcore:max_robot_arm", 2),
                        item("gtlcore:max_conveyor_module", 2),
                        item("gtlcore:max_emitter", 2),
                        item("gtlcore:max_sensor", 2),
                        item("gtlcore:max_field_generator", 1),
                        item("kubejs:chaotic_core", 1),
                        item("kubejs:draconic_energy_core", 1),
                        item("kubejs:spacetime_catalyst", 1),
                        item("kubejs:ctc_guidance_unit", 1),
                        item("gtceu:black_dwarf_mtter_nanoswarm", 1),
                        item("kubejs:dyson_swarm_module", 64),
                        item("kubejs:dyson_swarm_module", 64),
                        item("kubejs:dyson_swarm_module", 64),
                        item("kubejs:dyson_swarm_module", 64),
                        item("gtceu:double_transcendentmetal_plate", 16),
                        item("gtceu:double_hypogen_plate", 16))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 28800),
                        fluid("gtceu:transcendentmetal", 20000),
                        fluid("gtceu:rhugnor", 20000),
                        fluid("gtceu:spacetime", 10000))
                .itemsOut(item("kubejs:hyperdimensional_drone", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_space_drone_mk6", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_space_drone_mk6"))))),
                        "type", "research"))
                .research("1x_kubejs_space_drone_mk6", "{Count:1b,id:\"kubejs:space_drone_mk6\"}", "{Count:1b,id:\"gtceu:data_module\"}", 32768000,
                        2013265920, 8192)
                .save(sink);
        recipe(type, "kubejs:leptonic_charge", 400)
                .itemsIn(item("gtceu:enriched_naquadah_frame", 1),
                        item("gtceu:naquadriatictaranium_rod", 1),
                        item("gtceu:double_uranium_235_plate", 1),
                        item("gtceu:hexanitrohexaaxaisowurtzitane_dust", 1),
                        item("gtceu:degenerate_rhenium_dust", 1),
                        item("gtceu:protactinium_dust", 1),
                        item("gtceu:mendelevium_dust", 1),
                        item("gtceu:mithril_foil", 2),
                        item("gtceu:orichalcum_bolt", 6),
                        item("gtceu:enderium_plate", 1),
                        item("gtceu:vibranium_plate", 1))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1000),
                        fluid("gtceu:glyceryl_trinitrate", 1000),
                        fluid("gtceu:stellar_energy_rocket_fuel", 1000),
                        fluid("gtceu:free_electron_gas", 1000))
                .itemsOut(item("kubejs:leptonic_charge", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_naquadria_charge", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_naquadria_charge"))))),
                        "type", "research"))
                .research("1x_kubejs_naquadria_charge", "{Count:1b,id:\"kubejs:naquadria_charge\"}", "{Count:1b,id:\"gtceu:data_module\"}", 256000,
                        31457280, 64)
                .save(sink);
        recipe(type, "kubejs:quantum_chromodynamic_charge", 800)
                .itemsIn(item("gtceu:double_infuscolium_plate", 2),
                        item("gtceu:heavy_quark_degenerate_matter_plate", 2),
                        item("kubejs:time_dilation_containment_unit", 1),
                        item("kubejs:leptonic_charge", 1),
                        item("gtceu:double_superheavy_l_alloy_plate", 1),
                        item("gtceu:double_superheavy_h_alloy_plate", 1))
                .fluidsIn(fluid("gtceu:draconium", 72), fluid("gtceu:gluons", 1296), fluid("gtceu:legendarium", 144), fluid("gtceu:starmetal", 144))
                .itemsOut(item("kubejs:quantum_chromodynamic_charge", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_leptonic_charge", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_leptonic_charge"))))),
                        "type", "research"))
                .research("1x_kubejs_leptonic_charge", "{Count:1b,id:\"kubejs:leptonic_charge\"}", "{Count:1b,id:\"gtceu:data_module\"}", 512000,
                        125829120, 128)
                .save(sink);
        recipe(type, "gtceu:circuit_assembly_line", 800)
                .itemsIn(item("kubejs:machine_casing_circuit_assembly_line", 4),
                        tag("gtceu:circuits/uv", 4),
                        item("gtceu:zpm_electric_pump", 8),
                        item("gtceu:zpm_robot_arm", 8),
                        item("gtceu:zpm_conveyor_module", 8),
                        item("gtceu:zpm_sensor", 8),
                        item("gtceu:zpm_emitter", 8),
                        item("gtceu:long_mithril_rod", 4),
                        item("gtceu:double_niobium_titanium_plate", 4),
                        item("gtceu:double_vanadium_gallium_plate", 4),
                        item("gtceu:double_mithril_plate", 4),
                        item("gtceu:double_fluxed_electrum_plate", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 2880),
                        fluid("gtceu:rose_gold", 2880),
                        fluid("gtceu:osmium", 2880),
                        fluid("gtceu:stellite", 2880))
                .itemsOut(item("gtceu:circuit_assembly_line", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_large_circuit_assembler", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_large_circuit_assembler"))))),
                        "type", "research"))
                .research("1x_gtceu_large_circuit_assembler", "{Count:1b,id:\"gtceu:large_circuit_assembler\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 256000, 491520, 64)
                .save(sink);
        recipe(type, "kubejs:bioware_processing_core", 320)
                .itemsIn(item("kubejs:bioware_printed_circuit_board", 1),
                        item("kubejs:smd_capacitor_bioware", 8),
                        item("kubejs:smd_diode_bioware", 8),
                        item("kubejs:smd_resistor_bioware", 8),
                        item("kubejs:smd_transistor_bioware", 8),
                        item("kubejs:smd_inductor_bioware", 8),
                        item("gtceu:polyetheretherketone_foil", 2),
                        item("kubejs:biological_cells", 8),
                        item("kubejs:bioware_chip", 8),
                        item("gtceu:fine_naquadah_wire", 16),
                        item("gtceu:niobium_titanium_plate", 4))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000),
                        fluid("gtceu:polyethylene", 1296),
                        fluid("gtceu:polyvinyl_chloride", 864),
                        fluid("gtceu:soldering_alloy", 1296))
                .itemsOut(item("kubejs:bioware_processing_core", 8))
                .eu(368640)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_bioware_chip", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_bioware_chip"))))),
                        "type", "research"))
                .research("1x_kubejs_bioware_chip", "{Count:1b,id:\"kubejs:bioware_chip\"}", "{Count:1b,id:\"gtceu:data_module\"}", 256000, 491520,
                        64)
                .save(sink);
        recipe(type, "kubejs:optical_processing_core", 320)
                .itemsIn(item("kubejs:optical_printed_circuit_board", 1),
                        item("kubejs:smd_capacitor_optical", 8),
                        item("kubejs:smd_diode_optical", 8),
                        item("kubejs:smd_resistor_optical", 8),
                        item("kubejs:smd_transistor_optical", 8),
                        item("kubejs:smd_inductor_optical", 8),
                        item("gtceu:polyetheretherketone_foil", 2),
                        item("kubejs:non_linear_optical_lens", 2),
                        item("gtceu:normal_optical_pipe", 16),
                        item("kubejs:optical_soc", 8),
                        item("kubejs:solar_light_splitter", 4),
                        item("kubejs:low_frequency_laser", 1),
                        item("kubejs:medium_frequency_laser", 1),
                        item("kubejs:high_frequency_laser", 1),
                        item("kubejs:bose_einstein_cooling_container", 1),
                        item("gtceu:graphene_plate", 4))
                .fluidsIn(fluid("gtceu:polytetrafluoroethylene", 864),
                        fluid("gtceu:naquadah_alloy", 432),
                        fluid("gtceu:soldering_alloy", 1296),
                        fluid("gtceu:fullerene_doped_nanotubes", 144))
                .itemsOut(item("kubejs:optical_processing_core", 8))
                .eu(1474560)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_optical_soc", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_kubejs_optical_soc"))))),
                        "type", "research"))
                .research("1x_kubejs_optical_soc", "{Count:1b,id:\"kubejs:optical_soc\"}", "{Count:1b,id:\"gtceu:data_module\"}", 512000, 1966080,
                        128)
                .save(sink);
        recipe(type, "kubejs:exotic_processing_core", 160)
                .itemsIn(item("kubejs:exotic_printed_circuit_board", 1),
                        item("kubejs:smd_capacitor_exotic", 16),
                        item("kubejs:smd_diode_exotic", 16),
                        item("kubejs:smd_resistor_exotic", 16),
                        item("kubejs:smd_transistor_exotic", 16),
                        item("kubejs:smd_inductor_exotic", 16),
                        item("gtceu:trinium_titanium_foil", 8),
                        item("kubejs:high_precision_crystal_soc", 4),
                        item("kubejs:rydberg_spinorial_assembly", 1),
                        item("kubejs:x_ray_laser", 1),
                        item("kubejs:non_linear_optical_lens", 4),
                        item("gtceu:kevlar_foil", 8),
                        item("gtceu:degenerate_rhenium_plate", 4))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 576), fluid("gtceu:quantum_dots", 80))
                .itemsOut(item("kubejs:exotic_processing_core", 8))
                .eu(4000000)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_exotic_chip", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_kubejs_exotic_chip"))))),
                        "type", "research"))
                .research("1x_kubejs_exotic_chip", "{Count:1b,id:\"kubejs:exotic_chip\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1024000, 7864320,
                        256)
                .save(sink);
        recipe(type, "kubejs:cosmic_processing_core", 320)
                .itemsIn(item("kubejs:cosmic_printed_circuit_board", 1),
                        item("kubejs:smd_capacitor_cosmic", 24),
                        item("kubejs:smd_diode_cosmic", 24),
                        item("kubejs:smd_resistor_cosmic", 24),
                        item("kubejs:smd_transistor_cosmic", 24),
                        item("kubejs:smd_inductor_cosmic", 24),
                        item("kubejs:cosmic_processing_unit_core", 1),
                        item("kubejs:ultrashort_pulse_laser", 1),
                        item("gtceu:fine_cinobite_wire", 16),
                        item("gtceu:fine_borosilicate_glass_wire", 32),
                        item("kubejs:bose_einstein_cooling_container", 4),
                        item("gtceu:fullerene_polymer_matrix_pulp_foil", 2),
                        item("gtceu:black_titanium_plate", 4))
                .fluidsIn(fluid("gtceu:zylon", 864),
                        fluid("gtceu:adamantium", 432),
                        fluid("gtceu:mutated_living_solder", 1296),
                        fluid("gtceu:echoite", 432))
                .itemsOut(item("kubejs:cosmic_processing_core", 8))
                .eu(11796480)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_cosmic_processing_unit_core", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_cosmic_processing_unit_core"))))),
                        "type", "research"))
                .research("1x_kubejs_cosmic_processing_unit_core", "{Count:1b,id:\"kubejs:cosmic_processing_unit_core\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 2048000, 31457280, 512)
                .save(sink);
        recipe(type, "kubejs:supracausal_processing_core", 800)
                .itemsIn(item("kubejs:supracausal_printed_circuit_board", 1),
                        item("kubejs:smd_capacitor_supracausal", 64),
                        item("kubejs:smd_diode_supracausal", 64),
                        item("kubejs:smd_resistor_supracausal", 64),
                        item("kubejs:smd_transistor_supracausal", 64),
                        item("kubejs:smd_inductor_supracausal", 64),
                        item("kubejs:quantumchromodynamic_protective_plating", 3),
                        item("gtceu:legendarium_single_wire", 2),
                        item("kubejs:nuclear_clock", 1),
                        item("kubejs:topological_manipulator_unit", 1),
                        item("kubejs:relativistic_spinorial_memory_system", 1),
                        item("kubejs:graviton_transducer", 1),
                        item("gtceu:neutronium_plate", 4))
                .fluidsIn(fluid("gtceu:polyimide", 1296),
                        fluid("gtceu:zylon", 1296),
                        fluid("gtceu:fullerene_polymer_matrix_pulp", 1296),
                        fluid("gtceu:radox", 1296))
                .itemsOut(item("kubejs:supracausal_processing_core", 8))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_relativistic_spinorial_memory_system", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_relativistic_spinorial_memory_system"))))),
                        "type", "research"))
                .research("1x_kubejs_relativistic_spinorial_memory_system", "{Count:1b,id:\"kubejs:relativistic_spinorial_memory_system\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 4096000, 125829120, 1024)
                .save(sink);
        recipe(type, "gtlcore:qft_coil", 400)
                .itemsIn(item("gtceu:quantumchromodynamically_confined_matter_frame", 1),
                        item("kubejs:uruium_coil_block", 1),
                        item("gtceu:uev_field_generator", 1),
                        item("kubejs:quantumchromodynamic_protective_plating", 1),
                        item("gtceu:uv_fluid_regulator", 1),
                        item("gtceu:uhv_fluid_regulator", 1),
                        item("gtceu:uev_fluid_regulator", 1),
                        item("gtceu:uiv_fluid_regulator", 1),
                        item("gtceu:naquadah_huge_fluid_pipe", 1),
                        item("gtceu:neutronium_huge_fluid_pipe", 1),
                        item("gtceu:enderium_huge_fluid_pipe", 1),
                        item("gtceu:heavy_quark_degenerate_matter_huge_fluid_pipe", 1),
                        item("gtceu:ender_pearl_plate", 2),
                        item("gtceu:nether_star_plate", 2),
                        item("gtceu:legendarium_plate", 4),
                        item("gtceu:crystalmatrix_plate", 4))
                .fluidsIn(fluid("gtceu:vanadium_gallium", 1296),
                        fluid("gtceu:gallium_arsenide", 1296),
                        fluid("gtceu:quantum", 1296),
                        fluid("gtceu:hikarium", 1296))
                .itemsOut(item("gtlcore:qft_coil", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_fusion_coil", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_fusion_coil"))))),
                        "type", "research"))
                .research("1x_gtceu_fusion_coil", "{Count:1b,id:\"gtceu:fusion_coil\"}", "{Count:1b,id:\"gtceu:data_module\"}", 2048000, 125829120,
                        512)
                .save(sink);
        recipe(type, "gtlcore:spacetimecontinuumripper", 800)
                .itemsIn(item("gtlcore:manipulator", 1),
                        item("gtceu:uiv_emitter", 4),
                        item("gtceu:uiv_field_generator", 1),
                        item("gtceu:uxv_emitter", 1),
                        item("gtceu:echoite_octal_wire", 4),
                        item("gtceu:neutron_reflector", 8),
                        item("gtceu:double_dubnium_plate", 4),
                        item("gtceu:double_superheavy_l_alloy_plate", 4))
                .fluidsIn(fluid("gtceu:dimensionallytranscendentprosaiccatalyst", 1000),
                        fluid("gtceu:thulium", 2880),
                        fluid("gtceu:neptunium", 2880),
                        fluid("gtceu:fermium", 2880))
                .itemsOut(item("gtlcore:spacetimecontinuumripper", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_manipulator", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_manipulator"))))),
                        "type", "research"))
                .research("1x_gtlcore_manipulator", "{Count:1b,id:\"gtlcore:manipulator\"}", "{Count:1b,id:\"gtceu:data_module\"}", 2048000,
                        125829120, 512)
                .save(sink);
        recipe(type, "gtlcore:spacetimebendingcore", 800)
                .itemsIn(item("gtlcore:manipulator", 1),
                        item("gtceu:uiv_field_generator", 4),
                        item("gtceu:uxv_robot_arm", 4),
                        item("gtceu:uxv_fluid_regulator", 1),
                        item("gtceu:echoite_octal_wire", 4),
                        item("gtceu:neutron_reflector", 8),
                        item("gtceu:double_hassium_plate", 4),
                        item("gtceu:double_superheavy_h_alloy_plate", 4))
                .fluidsIn(fluid("gtceu:dimensionallytranscendentresplendentcatalyst", 1000),
                        fluid("gtceu:thulium", 2880),
                        fluid("gtceu:nobelium", 2880),
                        fluid("gtceu:lawrencium", 2880))
                .itemsOut(item("gtlcore:spacetimebendingcore", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_spacetimecontinuumripper", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_spacetimecontinuumripper"))))),
                        "type", "research"))
                .research("1x_gtlcore_spacetimecontinuumripper", "{Count:1b,id:\"gtlcore:spacetimecontinuumripper\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 4096000, 125829120, 1024)
                .save(sink);
        recipe(type, "gtceu:a_mass_fabricator", 1800)
                .itemsIn(item("gtceu:active_transformer", 16),
                        item("gtceu:mass_fabricator", 4),
                        item("kubejs:cosmic_processing_core", 4),
                        item("kubejs:magnetic_trap", 16),
                        item("kubejs:scintillator_crystal", 32),
                        item("kubejs:electron_source", 16),
                        item("kubejs:unstable_star", 8),
                        item("gtceu:vibranium_nanoswarm", 4),
                        item("kubejs:charged_lepton_trap_crystal", 16),
                        tag("gtceu:circuits/opv", 4),
                        item("gtlcore:extremely_max_battery", 1),
                        item("gtceu:superheavy_h_alloy_plate", 16),
                        item("gtceu:double_vibranium_plate", 32),
                        item("gtceu:double_arceusalloy2b_plate", 32))
                .fluidsIn(fluid("gtceu:uruium", 5760),
                        fluid("gtceu:zeron_100", 2880),
                        fluid("gtceu:maraging_steel_300", 2880),
                        fluid("gtceu:hastelloy_c_276", 2880))
                .itemsOut(item("gtceu:a_mass_fabricator", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_mass_fabricator", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_mass_fabricator"))))),
                        "type", "research"))
                .research("1x_gtceu_mass_fabricator", "{Count:1b,id:\"gtceu:mass_fabricator\"}", "{Count:1b,id:\"gtceu:data_module\"}", 4096000,
                        31457280, 1024)
                .save(sink);
        recipe(type, "gtceu:mage_assembler", 800)
                .itemsIn(item("gtceu:large_assembler", 16),
                        item("gtceu:large_circuit_assembler", 16),
                        item("kubejs:precision_circuit_assembly_robot_mk1", 16),
                        item("gtceu:uv_fluid_regulator", 32),
                        item("gtceu:uv_robot_arm", 64),
                        tag("gtceu:circuits/uhv", 32),
                        item("gtceu:tungsten_carbide_screw", 64),
                        item("gtceu:yttrium_barium_cuprate_screw", 64),
                        item("gtceu:rhodium_plated_palladium_screw", 64),
                        item("gtceu:naquadah_alloy_screw", 64),
                        item("gtceu:long_rtm_alloy_rod", 32),
                        item("gtceu:long_tungsten_carbide_rod", 32),
                        item("gtceu:long_hsla_steel_rod", 32),
                        item("gtceu:long_ultimet_rod", 32),
                        item("gtceu:lafium_plate", 16),
                        item("gtceu:double_iridium_plate", 8))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 5760),
                        fluid("gtceu:kanthal", 5760),
                        fluid("gtceu:nobelium", 2880),
                        fluid("gtceu:lawrencium", 2880))
                .itemsOut(item("gtceu:mage_assembler", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_precision_assembler", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_precision_assembler"))))),
                        "type", "research"))
                .research("1x_gtceu_precision_assembler", "{Count:1b,id:\"gtceu:precision_assembler\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        512000, 1966080, 128)
                .save(sink);
        recipe(type, "gtceu:cooling_tower", 1200)
                .itemsIn(item("gtceu:hsse_frame", 64),
                        item("gtceu:plasma_condenser", 16),
                        item("gtceu:mega_vacuum_freezer", 16),
                        item("kubejs:empty_laser_cooling_container", 64),
                        item("kubejs:high_frequency_laser", 64),
                        item("kubejs:medium_frequency_laser", 64),
                        item("kubejs:low_frequency_laser", 64),
                        item("gtceu:uhv_fluid_regulator", 64),
                        item("gtceu:uev_emitter", 16),
                        tag("gtceu:circuits/uiv", 16),
                        item("gtceu:double_invar_plate", 64),
                        item("gtceu:double_germanium_plate", 64),
                        item("gtceu:double_gallium_arsenide_plate", 64),
                        item("gtceu:double_tin_alloy_plate", 64),
                        item("gtceu:double_nickel_zinc_ferrite_plate", 64),
                        item("gtceu:double_ruridit_plate", 64))
                .fluidsIn(fluid("gtceu:hafnium", 5760), fluid("gtceu:indium", 5760), fluid("gtceu:nobelium", 5760), fluid("gtceu:lawrencium", 5760))
                .itemsOut(item("gtceu:cooling_tower", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_vacuum_freezer", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_vacuum_freezer"))))),
                        "type", "research"))
                .research("1x_gtceu_vacuum_freezer", "{Count:1b,id:\"gtceu:vacuum_freezer\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1024000,
                        1966080, 256)
                .save(sink);
        recipe(type, "gtceu:bedrock_drilling_rig", 1200)
                .itemsIn(item("gtceu:uev_rock_crusher", 16),
                        item("gtceu:uev_cutter", 16),
                        item("gtceu:uev_macerator", 16),
                        item("kubejs:machine_casing_grinding_head", 4),
                        item("kubejs:bedrock_drill", 4),
                        item("gtceu:uev_sensor", 8),
                        item("gtceu:uev_robot_arm", 16),
                        item("gtceu:uev_conveyor_module", 16),
                        item("gtceu:uhv_fluid_regulator", 64),
                        item("gtceu:uev_emitter", 16),
                        tag("gtceu:circuits/uiv", 8),
                        item("gtceu:orichalcum_nanoswarm", 4),
                        item("gtceu:double_red_steel_plate", 16),
                        item("gtceu:double_hastelloy_x_plate", 16),
                        item("gtceu:double_maraging_steel_300_plate", 16),
                        item("gtceu:double_hastelloy_c_276_plate", 16))
                .fluidsIn(fluid("gtceu:nickel", 5760), fluid("gtceu:tantalum", 5760), fluid("gtceu:palladium", 5760), fluid("gtceu:samarium", 5760))
                .itemsOut(item("gtceu:bedrock_drilling_rig", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_bedrock_drill", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_bedrock_drill"))))),
                        "type", "research"))
                .research("1x_kubejs_bedrock_drill", "{Count:1b,id:\"kubejs:bedrock_drill\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1024000,
                        7864320, 256)
                .save(sink);
        recipe(type, "gtceu:superconducting_electromagnetism", 1200)
                .itemsIn(item("gtceu:large_electrolyzer", 4),
                        item("gtceu:large_electromagnet", 4),
                        item("gtceu:large_arc_smelter", 4),
                        item("gtceu:uv_emitter", 16),
                        tag("gtceu:circuits/uev", 8),
                        item("gtceu:fine_uranium_rhodium_dinaquadide_wire", 64),
                        item("gtceu:fine_uranium_rhodium_dinaquadide_wire", 64),
                        item("gtceu:fine_uranium_rhodium_dinaquadide_wire", 64),
                        item("gtceu:fine_uranium_rhodium_dinaquadide_wire", 64),
                        item("gtceu:double_tantalum_plate", 8),
                        item("gtceu:double_silver_plate", 8),
                        item("gtceu:double_silicon_plate", 8),
                        item("gtceu:double_ruthenium_plate", 8))
                .fluidsIn(fluid("gtceu:indalloy_140", 2880),
                        fluid("gtceu:mutated_living_solder", 2880),
                        fluid("gtceu:soldering_alloy", 5760),
                        fluid("gtceu:enriched_naquadah_trinium_europium_duranide", 5760))
                .itemsOut(item("gtceu:superconducting_electromagnetism", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_superconducting_coil", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_superconducting_coil"))))),
                        "type", "research"))
                .research("1x_gtceu_superconducting_coil", "{Count:1b,id:\"gtceu:superconducting_coil\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        1024000, 7864320, 256)
                .save(sink);
        recipe(type, "gtceu:create_aggregation", 12000)
                .itemsIn(item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_frame", 32),
                        item("kubejs:chain_command_block_core", 16),
                        item("gtlcore:spacetimecontinuumripper", 16),
                        item("kubejs:create_aggregatione_core", 8),
                        item("gtlcore:max_robot_arm", 32),
                        item("gtlcore:max_emitter", 32),
                        item("gtlcore:max_field_generator", 16),
                        item("gtceu:infinity_octal_wire", 64),
                        item("gtlcore:mega_max_battery", 2),
                        item("gtceu:cosmic_plate", 64),
                        item("gtceu:double_shirabon_plate", 64),
                        item("gtceu:double_magnetohydrodynamicallyconstrainedstarmatter_plate", 64))
                .fluidsIn(fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 10000),
                        fluid("gtceu:primordialmatter", 16000),
                        fluid("gtceu:temporalfluid", 32000),
                        fluid("gtceu:spatialfluid", 32000))
                .itemsOut(item("gtceu:create_aggregation", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_create_aggregatione_core", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_create_aggregatione_core"))))),
                        "type", "research"))
                .research("1x_kubejs_create_aggregatione_core", "{Count:1b,id:\"kubejs:create_aggregatione_core\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 65536000, 125829120, 16384)
                .save(sink);
        recipe(type, "kubejs:create_aggregatione_core", 120000)
                .itemsIn(item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_frame", 1),
                        item("kubejs:dimension_creation_casing", 16),
                        item("kubejs:two_way_foil", 16),
                        item("gtceu:cosmic_foil", 16),
                        item("kubejs:black_body_naquadria_supersolid", 64),
                        item("gtlcore:max_field_generator", 16),
                        item("gtceu:magmatter_rod", 32),
                        item("kubejs:eigenfolded_kerr_manifold", 8),
                        item("gtlcore:max_robot_arm", 16),
                        item("gtlcore:insanely_max_battery", 1),
                        item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_foil", 16),
                        item("gtceu:eternity_foil", 64))
                .fluidsIn(fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 10000),
                        fluid("gtceu:chaos", 10000),
                        fluid("gtceu:temporalfluid", 10000),
                        fluid("gtceu:magmatter", 10000))
                .itemsOut(item("kubejs:create_aggregatione_core", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_dragon_stabilizer_core", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_dragon_stabilizer_core"))))),
                        "type", "research"))
                .research("1x_kubejs_dragon_stabilizer_core", "{Count:1b,id:\"kubejs:dragon_stabilizer_core\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 65536000, 491520, 16384)
                .save(sink);
        recipe(type, "gtceu:uhv_electric_motor", 600)
                .itemsIn(item("kubejs:magnetic_long_netherite_rod", 1),
                        item("gtceu:long_orichalcum_rod", 4),
                        item("gtceu:orichalcum_ring", 4),
                        item("gtceu:orichalcum_round", 8),
                        tag("forge:fine_wires/abyssalalloy", 64),
                        tag("forge:fine_wires/abyssalalloy", 64),
                        item("gtceu:europium_single_cable", 2))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 500),
                        fluid("gtceu:soldering_alloy", 1000),
                        fluid("gtceu:lubricant", 2000),
                        fluid("gtceu:highurabilityompoundteel", 576))
                .itemsOut(item("gtceu:uhv_electric_motor", 1))
                .eu(400000)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uv_electric_motor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uv_electric_motor"))))),
                        "type", "research"))
                .research("1x_gtceu_uv_electric_motor", "{Count:1b,id:\"gtceu:uv_electric_motor\"}", "{Count:1b,id:\"gtceu:data_module\"}", 256000,
                        400000, 64)
                .save(sink);
        recipe(type, "gtceu:uhv_electric_pump", 600)
                .itemsIn(item("gtceu:uhv_electric_motor", 1),
                        item("gtceu:neutronium_small_fluid_pipe", 1),
                        item("gtceu:orichalcum_plate", 2),
                        item("gtceu:orichalcum_screw", 8),
                        item("gtceu:styrene_butadiene_rubber_ring", 4),
                        item("gtceu:orichalcum_rotor", 1),
                        item("gtceu:europium_single_cable", 2))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 576),
                        fluid("gtceu:soldering_alloy", 1152),
                        fluid("gtceu:lubricant", 2000),
                        fluid("gtceu:highurabilityompoundteel", 576))
                .itemsOut(item("gtceu:uhv_electric_pump", 1))
                .eu(400000)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uv_electric_pump", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uv_electric_pump"))))),
                        "type", "research"))
                .research("1x_gtceu_uv_electric_pump", "{Count:1b,id:\"gtceu:uv_electric_pump\"}", "{Count:1b,id:\"gtceu:data_module\"}", 256000,
                        400000, 64)
                .save(sink);
        recipe(type, "gtceu:uhv_conveyor_module", 600)
                .itemsIn(item("gtceu:uhv_electric_motor", 2),
                        item("gtceu:orichalcum_plate", 2),
                        item("gtceu:orichalcum_ring", 4),
                        item("gtceu:orichalcum_round", 16),
                        item("gtceu:orichalcum_screw", 4),
                        item("gtceu:fluxed_electrum_plate", 2),
                        item("gtceu:europium_single_cable", 2))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 576),
                        fluid("gtceu:lubricant", 2000),
                        fluid("gtceu:styrene_butadiene_rubber", 4608),
                        fluid("gtceu:highurabilityompoundteel", 576))
                .itemsOut(item("gtceu:uhv_conveyor_module", 1))
                .eu(400000)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uv_conveyor_module", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uv_conveyor_module"))))),
                        "type", "research"))
                .research("1x_gtceu_uv_conveyor_module", "{Count:1b,id:\"gtceu:uv_conveyor_module\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        256000, 400000, 64)
                .save(sink);
        recipe(type, "gtceu:uhv_electric_piston", 600)
                .itemsIn(item("gtceu:uhv_electric_motor", 1),
                        item("gtceu:orichalcum_plate", 4),
                        item("gtceu:orichalcum_ring", 4),
                        item("gtceu:orichalcum_round", 16),
                        item("gtceu:orichalcum_rod", 4),
                        item("gtceu:orichalcum_gear", 1),
                        item("gtceu:small_orichalcum_gear", 2),
                        item("gtceu:europium_single_cable", 2))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 576),
                        fluid("gtceu:soldering_alloy", 1152),
                        fluid("gtceu:lubricant", 2000),
                        fluid("gtceu:highurabilityompoundteel", 576))
                .itemsOut(item("gtceu:uhv_electric_piston", 1))
                .eu(400000)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uv_electric_piston", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uv_electric_piston"))))),
                        "type", "research"))
                .research("1x_gtceu_uv_electric_piston", "{Count:1b,id:\"gtceu:uv_electric_piston\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        256000, 400000, 64)
                .save(sink);
        recipe(type, "gtceu:uhv_robot_arm", 600)
                .itemsIn(item("gtceu:long_orichalcum_rod", 4),
                        item("gtceu:orichalcum_gear", 1),
                        item("gtceu:small_orichalcum_gear", 3),
                        item("gtceu:uhv_electric_motor", 2),
                        item("gtceu:uhv_electric_piston", 1),
                        tag("gtceu:circuits/uhv", 1),
                        tag("gtceu:circuits/uv", 2),
                        tag("gtceu:circuits/zpm", 4),
                        item("gtceu:europium_single_cable", 4))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 576),
                        fluid("gtceu:soldering_alloy", 1152),
                        fluid("gtceu:lubricant", 2000),
                        fluid("gtceu:highurabilityompoundteel", 576))
                .itemsOut(item("gtceu:uhv_robot_arm", 1))
                .eu(400000)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uv_robot_arm", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_uv_robot_arm"))))),
                        "type", "research"))
                .research("1x_gtceu_uv_robot_arm", "{Count:1b,id:\"gtceu:uv_robot_arm\"}", "{Count:1b,id:\"gtceu:data_module\"}", 256000, 400000, 64)
                .save(sink);
        recipe(type, "gtceu:uhv_emitter", 600)
                .itemsIn(item("gtceu:neutronium_frame", 1),
                        item("gtceu:uhv_electric_motor", 1),
                        item("gtceu:long_orichalcum_rod", 4),
                        item("gtceu:gravi_star", 2),
                        tag("gtceu:circuits/uhv", 2),
                        tag("forge:foils/abyssalalloy", 64),
                        tag("forge:foils/fluxed_electrum", 64),
                        item("gtceu:europium_single_cable", 4))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1152),
                        fluid("gtceu:soldering_alloy", 2304),
                        fluid("gtceu:highurabilityompoundteel", 576))
                .itemsOut(item("gtceu:uhv_emitter", 1))
                .eu(400000)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uv_emitter", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_uv_emitter"))))),
                        "type", "research"))
                .research("1x_gtceu_uv_emitter", "{Count:1b,id:\"gtceu:uv_emitter\"}", "{Count:1b,id:\"gtceu:data_module\"}", 384000, 400000, 96)
                .save(sink);
    }

    private static void part4(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembly_line");
        recipe(type, "gtceu:uhv_sensor", 600)
                .itemsIn(item("gtceu:neutronium_frame", 1),
                        item("gtceu:uhv_electric_motor", 1),
                        item("gtceu:orichalcum_plate", 4),
                        item("gtceu:gravi_star", 2),
                        tag("gtceu:circuits/uhv", 2),
                        tag("forge:foils/abyssalalloy", 64),
                        tag("forge:foils/fluxed_electrum", 64),
                        item("gtceu:europium_single_cable", 4))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1152),
                        fluid("gtceu:soldering_alloy", 2304),
                        fluid("gtceu:highurabilityompoundteel", 576))
                .itemsOut(item("gtceu:uhv_sensor", 1))
                .eu(400000)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uv_sensor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_uv_sensor"))))),
                        "type", "research"))
                .research("1x_gtceu_uv_sensor", "{Count:1b,id:\"gtceu:uv_sensor\"}", "{Count:1b,id:\"gtceu:data_module\"}", 384000, 400000, 96)
                .save(sink);
        recipe(type, "gtceu:uhv_field_generator", 600)
                .itemsIn(item("gtceu:neutronium_frame", 1),
                        item("gtceu:neutronium_plate", 6),
                        item("gtceu:gravi_star", 2),
                        item("gtceu:uhv_emitter", 2),
                        tag("gtceu:circuits/uhv", 2),
                        tag("forge:fine_wires/ruthenium_trinium_americium_neutronate", 64),
                        tag("forge:fine_wires/ruthenium_trinium_americium_neutronate", 64),
                        item("gtceu:europium_single_cable", 4))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1152),
                        fluid("gtceu:soldering_alloy", 2304),
                        fluid("gtceu:highurabilityompoundteel", 576))
                .itemsOut(item("gtceu:uhv_field_generator", 1))
                .eu(400000)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uv_field_generator", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uv_field_generator"))))),
                        "type", "research"))
                .research("1x_gtceu_uv_field_generator", "{Count:1b,id:\"gtceu:uv_field_generator\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        384000, 400000, 96)
                .save(sink);
        recipe(type, "gtceu:uev_electric_motor", 600)
                .itemsIn(item("kubejs:magnetic_long_netherite_rod", 1),
                        item("gtceu:long_hastelloyx_78_rod", 4),
                        item("gtceu:hastelloyx_78_ring", 4),
                        item("gtceu:hastelloyx_78_round", 8),
                        tag("forge:fine_wires/titansteel", 64),
                        tag("forge:fine_wires/titansteel", 64),
                        item("gtceu:mithril_single_cable", 2))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1000),
                        fluid("gtceu:soldering_alloy", 2000),
                        fluid("gtceu:lubricant", 4000),
                        fluid("gtceu:bohrium", 576))
                .itemsOut(item("gtceu:uev_electric_motor", 1))
                .eu(1600000)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uhv_electric_motor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uhv_electric_motor"))))),
                        "type", "research"))
                .research("1x_gtceu_uhv_electric_motor", "{Count:1b,id:\"gtceu:uhv_electric_motor\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        512000, 1600000, 128)
                .save(sink);
        recipe(type, "gtceu:uev_electric_pump", 600)
                .itemsIn(item("gtceu:uev_electric_motor", 1),
                        item("gtceu:neutronium_small_fluid_pipe", 1),
                        item("gtceu:hastelloyx_78_plate", 2),
                        item("gtceu:hastelloyx_78_screw", 8),
                        item("gtceu:styrene_butadiene_rubber_ring", 8),
                        item("gtceu:hastelloyx_78_rotor", 1),
                        item("gtceu:mithril_single_cable", 2))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1152),
                        fluid("gtceu:soldering_alloy", 2304),
                        fluid("gtceu:lubricant", 4000),
                        fluid("gtceu:bohrium", 576))
                .itemsOut(item("gtceu:uev_electric_pump", 1))
                .eu(1600000)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uhv_electric_pump", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uhv_electric_pump"))))),
                        "type", "research"))
                .research("1x_gtceu_uhv_electric_pump", "{Count:1b,id:\"gtceu:uhv_electric_pump\"}", "{Count:1b,id:\"gtceu:data_module\"}", 512000,
                        1600000, 128)
                .save(sink);
        recipe(type, "gtceu:uev_conveyor_module", 600)
                .itemsIn(item("gtceu:uev_electric_motor", 2),
                        item("gtceu:hastelloyx_78_plate", 2),
                        item("gtceu:hastelloyx_78_ring", 4),
                        item("gtceu:hastelloyx_78_round", 16),
                        item("gtceu:hastelloyx_78_screw", 4),
                        item("gtceu:dalisenite_plate", 2),
                        item("gtceu:mithril_single_cable", 2))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1152),
                        fluid("gtceu:lubricant", 4000),
                        fluid("gtceu:styrene_butadiene_rubber", 5760),
                        fluid("gtceu:bohrium", 576))
                .itemsOut(item("gtceu:uev_conveyor_module", 1))
                .eu(1600000)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uhv_conveyor_module", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uhv_conveyor_module"))))),
                        "type", "research"))
                .research("1x_gtceu_uhv_conveyor_module", "{Count:1b,id:\"gtceu:uhv_conveyor_module\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        512000, 1600000, 128)
                .save(sink);
        recipe(type, "gtceu:uev_electric_piston", 600)
                .itemsIn(item("gtceu:uev_electric_motor", 1),
                        item("gtceu:hastelloyx_78_plate", 4),
                        item("gtceu:hastelloyx_78_ring", 4),
                        item("gtceu:hastelloyx_78_round", 16),
                        item("gtceu:hastelloyx_78_rod", 4),
                        item("gtceu:hastelloyx_78_gear", 1),
                        item("gtceu:small_hastelloyx_78_gear", 2),
                        item("gtceu:mithril_single_cable", 2))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1152),
                        fluid("gtceu:soldering_alloy", 2304),
                        fluid("gtceu:lubricant", 4000),
                        fluid("gtceu:bohrium", 576))
                .itemsOut(item("gtceu:uev_electric_piston", 1))
                .eu(1600000)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uhv_electric_piston", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uhv_electric_piston"))))),
                        "type", "research"))
                .research("1x_gtceu_uhv_electric_piston", "{Count:1b,id:\"gtceu:uhv_electric_piston\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        512000, 1600000, 128)
                .save(sink);
        recipe(type, "gtceu:uev_robot_arm", 600)
                .itemsIn(item("gtceu:long_hastelloyx_78_rod", 4),
                        item("gtceu:hastelloyx_78_gear", 1),
                        item("gtceu:small_hastelloyx_78_gear", 3),
                        item("gtceu:uev_electric_motor", 2),
                        item("gtceu:uev_electric_piston", 1),
                        tag("gtceu:circuits/uev", 1),
                        tag("gtceu:circuits/uhv", 2),
                        tag("gtceu:circuits/uv", 4),
                        item("gtceu:mithril_single_cable", 4))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1152),
                        fluid("gtceu:soldering_alloy", 2304),
                        fluid("gtceu:lubricant", 4000),
                        fluid("gtceu:bohrium", 576))
                .itemsOut(item("gtceu:uev_robot_arm", 1))
                .eu(1600000)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uhv_robot_arm", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uhv_robot_arm"))))),
                        "type", "research"))
                .research("1x_gtceu_uhv_robot_arm", "{Count:1b,id:\"gtceu:uhv_robot_arm\"}", "{Count:1b,id:\"gtceu:data_module\"}", 512000, 1600000,
                        128)
                .save(sink);
        recipe(type, "gtceu:uev_emitter", 600)
                .itemsIn(item("gtceu:quantanium_frame", 1),
                        item("gtceu:uev_electric_motor", 1),
                        item("gtceu:long_hastelloyx_78_rod", 4),
                        item("gtceu:gravi_star", 4),
                        tag("gtceu:circuits/uev", 2),
                        tag("forge:foils/titansteel", 64),
                        tag("forge:foils/dalisenite", 64),
                        item("gtceu:mithril_single_cable", 4))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 2304), fluid("gtceu:soldering_alloy", 4608), fluid("gtceu:bohrium", 576))
                .itemsOut(item("gtceu:uev_emitter", 1))
                .eu(1600000)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uhv_emitter", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_uhv_emitter"))))),
                        "type", "research"))
                .research("1x_gtceu_uhv_emitter", "{Count:1b,id:\"gtceu:uhv_emitter\"}", "{Count:1b,id:\"gtceu:data_module\"}", 768000, 1600000, 192)
                .save(sink);
        recipe(type, "gtceu:uev_sensor", 600)
                .itemsIn(item("gtceu:quantanium_frame", 1),
                        item("gtceu:uev_electric_motor", 1),
                        item("gtceu:hastelloyx_78_plate", 4),
                        item("gtceu:gravi_star", 4),
                        tag("gtceu:circuits/uev", 2),
                        tag("forge:foils/titansteel", 64),
                        tag("forge:foils/dalisenite", 64),
                        item("gtceu:mithril_single_cable", 4))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 2304), fluid("gtceu:soldering_alloy", 4608), fluid("gtceu:bohrium", 576))
                .itemsOut(item("gtceu:uev_sensor", 1))
                .eu(1600000)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uhv_sensor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_uhv_sensor"))))),
                        "type", "research"))
                .research("1x_gtceu_uhv_sensor", "{Count:1b,id:\"gtceu:uhv_sensor\"}", "{Count:1b,id:\"gtceu:data_module\"}", 768000, 1600000, 192)
                .save(sink);
        recipe(type, "gtceu:uev_field_generator", 600)
                .itemsIn(item("gtceu:quantanium_frame", 1),
                        item("gtceu:quantanium_plate", 6),
                        item("gtceu:gravi_star", 4),
                        item("gtceu:uev_emitter", 2),
                        tag("gtceu:circuits/uev", 2),
                        tag("forge:fine_wires/enderite", 64),
                        tag("forge:fine_wires/enderite", 64),
                        item("gtceu:mithril_single_cable", 4))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 2304), fluid("gtceu:soldering_alloy", 4608), fluid("gtceu:bohrium", 576))
                .itemsOut(item("gtceu:uev_field_generator", 1))
                .eu(1600000)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uhv_field_generator", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uhv_field_generator"))))),
                        "type", "research"))
                .research("1x_gtceu_uhv_field_generator", "{Count:1b,id:\"gtceu:uhv_field_generator\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        768000, 1600000, 192)
                .save(sink);
        recipe(type, "gtceu:uiv_electric_motor", 600)
                .itemsIn(item("gtceu:long_attuned_tengam_rod", 1),
                        item("gtceu:long_infuscolium_rod", 4),
                        item("gtceu:infuscolium_ring", 4),
                        item("gtceu:infuscolium_round", 8),
                        tag("forge:fine_wires/adamantine", 64),
                        tag("forge:fine_wires/adamantine", 64),
                        item("gtceu:neutronium_single_cable", 2))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 2000),
                        fluid("gtceu:soldering_alloy", 4000),
                        fluid("gtceu:lubricant", 8000),
                        fluid("gtceu:taranium", 576))
                .itemsOut(item("gtceu:uiv_electric_motor", 1))
                .eu(6400000)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uev_electric_motor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uev_electric_motor"))))),
                        "type", "research"))
                .research("1x_gtceu_uev_electric_motor", "{Count:1b,id:\"gtceu:uev_electric_motor\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        1024000, 6400000, 256)
                .save(sink);
        recipe(type, "gtceu:uiv_electric_pump", 600)
                .itemsIn(item("gtceu:uiv_electric_motor", 1),
                        item("gtceu:neutronium_small_fluid_pipe", 1),
                        item("gtceu:infuscolium_plate", 2),
                        item("gtceu:infuscolium_screw", 8),
                        item("gtceu:styrene_butadiene_rubber_ring", 16),
                        item("gtceu:infuscolium_rotor", 1),
                        item("gtceu:neutronium_single_cable", 2))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 2304),
                        fluid("gtceu:soldering_alloy", 4608),
                        fluid("gtceu:lubricant", 8000),
                        fluid("gtceu:taranium", 576))
                .itemsOut(item("gtceu:uiv_electric_pump", 1))
                .eu(6400000)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uev_electric_pump", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uev_electric_pump"))))),
                        "type", "research"))
                .research("1x_gtceu_uev_electric_pump", "{Count:1b,id:\"gtceu:uev_electric_pump\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1024000,
                        6400000, 256)
                .save(sink);
        recipe(type, "gtceu:uiv_conveyor_module", 600)
                .itemsIn(item("gtceu:uiv_electric_motor", 2),
                        item("gtceu:infuscolium_plate", 2),
                        item("gtceu:infuscolium_ring", 4),
                        item("gtceu:infuscolium_round", 16),
                        item("gtceu:infuscolium_screw", 4),
                        item("gtceu:arceusalloy2b_plate", 2),
                        item("gtceu:neutronium_single_cable", 2))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 2304),
                        fluid("gtceu:lubricant", 8000),
                        fluid("gtceu:styrene_butadiene_rubber", 8064),
                        fluid("gtceu:taranium", 576))
                .itemsOut(item("gtceu:uiv_conveyor_module", 1))
                .eu(6400000)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uev_conveyor_module", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uev_conveyor_module"))))),
                        "type", "research"))
                .research("1x_gtceu_uev_conveyor_module", "{Count:1b,id:\"gtceu:uev_conveyor_module\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        1024000, 6400000, 256)
                .save(sink);
        recipe(type, "gtceu:uiv_electric_piston", 600)
                .itemsIn(item("gtceu:uiv_electric_motor", 1),
                        item("gtceu:infuscolium_plate", 4),
                        item("gtceu:infuscolium_ring", 4),
                        item("gtceu:infuscolium_round", 16),
                        item("gtceu:infuscolium_rod", 4),
                        item("gtceu:infuscolium_gear", 1),
                        item("gtceu:small_infuscolium_gear", 2),
                        item("gtceu:neutronium_single_cable", 2))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 2304),
                        fluid("gtceu:soldering_alloy", 4608),
                        fluid("gtceu:lubricant", 8000),
                        fluid("gtceu:taranium", 576))
                .itemsOut(item("gtceu:uiv_electric_piston", 1))
                .eu(6400000)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uev_electric_piston", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uev_electric_piston"))))),
                        "type", "research"))
                .research("1x_gtceu_uev_electric_piston", "{Count:1b,id:\"gtceu:uev_electric_piston\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        1024000, 6400000, 256)
                .save(sink);
        recipe(type, "gtceu:uiv_robot_arm", 600)
                .itemsIn(item("gtceu:long_infuscolium_rod", 4),
                        item("gtceu:infuscolium_gear", 1),
                        item("gtceu:small_infuscolium_gear", 3),
                        item("gtceu:uiv_electric_motor", 2),
                        item("gtceu:uiv_electric_piston", 1),
                        tag("gtceu:circuits/uiv", 1),
                        tag("gtceu:circuits/uev", 2),
                        tag("gtceu:circuits/uhv", 4),
                        item("gtceu:neutronium_single_cable", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 2304),
                        fluid("gtceu:soldering_alloy", 4608),
                        fluid("gtceu:lubricant", 8000),
                        fluid("gtceu:taranium", 576))
                .itemsOut(item("gtceu:uiv_robot_arm", 1))
                .eu(6400000)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uev_robot_arm", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uev_robot_arm"))))),
                        "type", "research"))
                .research("1x_gtceu_uev_robot_arm", "{Count:1b,id:\"gtceu:uev_robot_arm\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1024000,
                        6400000, 256)
                .save(sink);
        recipe(type, "gtceu:uiv_emitter", 600)
                .itemsIn(item("gtceu:adamantium_frame", 1),
                        item("gtceu:uiv_electric_motor", 1),
                        item("gtceu:long_infuscolium_rod", 4),
                        item("kubejs:unstable_star", 1),
                        tag("gtceu:circuits/uiv", 2),
                        tag("forge:foils/adamantine", 64),
                        tag("forge:foils/arceusalloy2b", 64),
                        item("gtceu:neutronium_single_cable", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 4608), fluid("gtceu:soldering_alloy", 9216), fluid("gtceu:taranium", 576))
                .itemsOut(item("gtceu:uiv_emitter", 1))
                .eu(6400000)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uev_emitter", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_uev_emitter"))))),
                        "type", "research"))
                .research("1x_gtceu_uev_emitter", "{Count:1b,id:\"gtceu:uev_emitter\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1536000, 6400000, 384)
                .save(sink);
        recipe(type, "gtceu:uiv_sensor", 600)
                .itemsIn(item("gtceu:adamantium_frame", 1),
                        item("gtceu:uiv_electric_motor", 1),
                        item("gtceu:infuscolium_plate", 4),
                        item("kubejs:unstable_star", 1),
                        tag("gtceu:circuits/uiv", 2),
                        tag("forge:foils/adamantine", 64),
                        tag("forge:foils/arceusalloy2b", 64),
                        item("gtceu:neutronium_single_cable", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 4608), fluid("gtceu:soldering_alloy", 9216), fluid("gtceu:taranium", 576))
                .itemsOut(item("gtceu:uiv_sensor", 1))
                .eu(6400000)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uev_sensor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_uev_sensor"))))),
                        "type", "research"))
                .research("1x_gtceu_uev_sensor", "{Count:1b,id:\"gtceu:uev_sensor\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1536000, 6400000, 384)
                .save(sink);
        recipe(type, "gtceu:uiv_field_generator", 600)
                .itemsIn(item("gtceu:adamantium_frame", 1),
                        item("gtceu:adamantium_plate", 6),
                        item("kubejs:unstable_star", 1),
                        item("gtceu:uiv_emitter", 2),
                        tag("gtceu:circuits/uiv", 2),
                        tag("forge:fine_wires/echoite", 64),
                        tag("forge:fine_wires/echoite", 64),
                        item("gtceu:neutronium_single_cable", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 4608), fluid("gtceu:soldering_alloy", 9216), fluid("gtceu:taranium", 576))
                .itemsOut(item("gtceu:uiv_field_generator", 1))
                .eu(6400000)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uev_field_generator", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uev_field_generator"))))),
                        "type", "research"))
                .research("1x_gtceu_uev_field_generator", "{Count:1b,id:\"gtceu:uev_field_generator\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        1536000, 6400000, 384)
                .save(sink);
        recipe(type, "gtceu:uxv_electric_motor", 600)
                .itemsIn(item("gtceu:long_attuned_tengam_rod", 1),
                        item("gtceu:long_hastelloyk_243_rod", 4),
                        item("gtceu:hastelloyk_243_ring", 4),
                        item("gtceu:hastelloyk_243_round", 8),
                        tag("forge:fine_wires/naquadriatictaranium", 64),
                        tag("forge:fine_wires/naquadriatictaranium", 64),
                        item("gtceu:taranium_single_cable", 2))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 4000),
                        fluid("gtceu:soldering_alloy", 8000),
                        fluid("gtceu:lubricant", 16000),
                        fluid("gtceu:astraltitanium", 576))
                .itemsOut(item("gtceu:uxv_electric_motor", 1))
                .eu(25600000)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uiv_electric_motor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uiv_electric_motor"))))),
                        "type", "research"))
                .research("1x_gtceu_uiv_electric_motor", "{Count:1b,id:\"gtceu:uiv_electric_motor\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        2048000, 25600000, 512)
                .save(sink);
        recipe(type, "gtceu:uxv_electric_pump", 600)
                .itemsIn(item("gtceu:uxv_electric_motor", 1),
                        item("gtceu:neutronium_small_fluid_pipe", 1),
                        item("gtceu:hastelloyk_243_plate", 2),
                        item("gtceu:hastelloyk_243_screw", 8),
                        item("gtceu:styrene_butadiene_rubber_ring", 32),
                        item("gtceu:hastelloyk_243_rotor", 1),
                        item("gtceu:taranium_single_cable", 2))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 4608),
                        fluid("gtceu:soldering_alloy", 9216),
                        fluid("gtceu:lubricant", 16000),
                        fluid("gtceu:astraltitanium", 576))
                .itemsOut(item("gtceu:uxv_electric_pump", 1))
                .eu(25600000)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uiv_electric_pump", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uiv_electric_pump"))))),
                        "type", "research"))
                .research("1x_gtceu_uiv_electric_pump", "{Count:1b,id:\"gtceu:uiv_electric_pump\"}", "{Count:1b,id:\"gtceu:data_module\"}", 2048000,
                        25600000, 512)
                .save(sink);
        recipe(type, "gtceu:uxv_conveyor_module", 600)
                .itemsIn(item("gtceu:uxv_electric_motor", 2),
                        item("gtceu:hastelloyk_243_plate", 2),
                        item("gtceu:hastelloyk_243_ring", 4),
                        item("gtceu:hastelloyk_243_round", 16),
                        item("gtceu:hastelloyk_243_screw", 4),
                        item("gtceu:titan_precision_steel_plate", 2),
                        item("gtceu:taranium_single_cable", 2))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 4608),
                        fluid("gtceu:lubricant", 16000),
                        fluid("gtceu:styrene_butadiene_rubber", 12672),
                        fluid("gtceu:astraltitanium", 576))
                .itemsOut(item("gtceu:uxv_conveyor_module", 1))
                .eu(25600000)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uiv_conveyor_module", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uiv_conveyor_module"))))),
                        "type", "research"))
                .research("1x_gtceu_uiv_conveyor_module", "{Count:1b,id:\"gtceu:uiv_conveyor_module\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        2048000, 25600000, 512)
                .save(sink);
        recipe(type, "gtceu:uxv_electric_piston", 600)
                .itemsIn(item("gtceu:uxv_electric_motor", 1),
                        item("gtceu:hastelloyk_243_plate", 4),
                        item("gtceu:hastelloyk_243_ring", 4),
                        item("gtceu:hastelloyk_243_round", 16),
                        item("gtceu:hastelloyk_243_rod", 4),
                        item("gtceu:hastelloyk_243_gear", 1),
                        item("gtceu:small_hastelloyk_243_gear", 2),
                        item("gtceu:taranium_single_cable", 2))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 4608),
                        fluid("gtceu:soldering_alloy", 9216),
                        fluid("gtceu:lubricant", 16000),
                        fluid("gtceu:astraltitanium", 576))
                .itemsOut(item("gtceu:uxv_electric_piston", 1))
                .eu(25600000)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uiv_electric_piston", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uiv_electric_piston"))))),
                        "type", "research"))
                .research("1x_gtceu_uiv_electric_piston", "{Count:1b,id:\"gtceu:uiv_electric_piston\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        2048000, 25600000, 512)
                .save(sink);
        recipe(type, "gtceu:uxv_robot_arm", 600)
                .itemsIn(item("gtceu:long_hastelloyk_243_rod", 4),
                        item("gtceu:hastelloyk_243_gear", 1),
                        item("gtceu:small_hastelloyk_243_gear", 3),
                        item("gtceu:uxv_electric_motor", 2),
                        item("gtceu:uxv_electric_piston", 1),
                        tag("gtceu:circuits/uxv", 1),
                        tag("gtceu:circuits/uiv", 2),
                        tag("gtceu:circuits/uev", 4),
                        item("gtceu:taranium_single_cable", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 4608),
                        fluid("gtceu:soldering_alloy", 9216),
                        fluid("gtceu:lubricant", 16000),
                        fluid("gtceu:astraltitanium", 576))
                .itemsOut(item("gtceu:uxv_robot_arm", 1))
                .eu(25600000)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uiv_robot_arm", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uiv_robot_arm"))))),
                        "type", "research"))
                .research("1x_gtceu_uiv_robot_arm", "{Count:1b,id:\"gtceu:uiv_robot_arm\"}", "{Count:1b,id:\"gtceu:data_module\"}", 2048000,
                        25600000, 512)
                .save(sink);
        recipe(type, "gtceu:uxv_emitter", 600)
                .itemsIn(item("gtceu:vibranium_frame", 1),
                        item("gtceu:uxv_electric_motor", 1),
                        item("gtceu:long_hastelloyk_243_rod", 4),
                        item("kubejs:unstable_star", 2),
                        tag("gtceu:circuits/uxv", 2),
                        tag("forge:foils/naquadriatictaranium", 64),
                        tag("forge:foils/titan_precision_steel", 64),
                        item("gtceu:taranium_single_cable", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 9216), fluid("gtceu:soldering_alloy", 18432), fluid("gtceu:astraltitanium", 576))
                .itemsOut(item("gtceu:uxv_emitter", 1))
                .eu(25600000)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uiv_emitter", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_uiv_emitter"))))),
                        "type", "research"))
                .research("1x_gtceu_uiv_emitter", "{Count:1b,id:\"gtceu:uiv_emitter\"}", "{Count:1b,id:\"gtceu:data_module\"}", 3072000, 25600000,
                        768)
                .save(sink);
        recipe(type, "gtceu:uxv_sensor", 600)
                .itemsIn(item("gtceu:vibranium_frame", 1),
                        item("gtceu:uxv_electric_motor", 1),
                        item("gtceu:hastelloyk_243_plate", 4),
                        item("kubejs:unstable_star", 2),
                        tag("gtceu:circuits/uxv", 2),
                        tag("forge:foils/naquadriatictaranium", 64),
                        tag("forge:foils/titan_precision_steel", 64),
                        item("gtceu:taranium_single_cable", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 9216), fluid("gtceu:soldering_alloy", 18432), fluid("gtceu:astraltitanium", 576))
                .itemsOut(item("gtceu:uxv_sensor", 1))
                .eu(25600000)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uiv_sensor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_uiv_sensor"))))),
                        "type", "research"))
                .research("1x_gtceu_uiv_sensor", "{Count:1b,id:\"gtceu:uiv_sensor\"}", "{Count:1b,id:\"gtceu:data_module\"}", 3072000, 25600000, 768)
                .save(sink);
        recipe(type, "gtceu:uxv_field_generator", 600)
                .itemsIn(item("gtceu:vibranium_frame", 1),
                        item("gtceu:vibranium_plate", 6),
                        item("kubejs:unstable_star", 2),
                        item("gtceu:uxv_emitter", 2),
                        tag("gtceu:circuits/uxv", 2),
                        tag("forge:fine_wires/legendarium", 64),
                        tag("forge:fine_wires/legendarium", 64),
                        item("gtceu:taranium_single_cable", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 9216), fluid("gtceu:soldering_alloy", 18432), fluid("gtceu:astraltitanium", 576))
                .itemsOut(item("gtceu:uxv_field_generator", 1))
                .eu(25600000)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uiv_field_generator", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uiv_field_generator"))))),
                        "type", "research"))
                .research("1x_gtceu_uiv_field_generator", "{Count:1b,id:\"gtceu:uiv_field_generator\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        3072000, 25600000, 768)
                .save(sink);
        recipe(type, "gtceu:opv_electric_motor", 600)
                .itemsIn(item("gtceu:long_attuned_tengam_rod", 1),
                        item("gtceu:long_vibramantium_rod", 4),
                        item("gtceu:vibramantium_ring", 4),
                        item("gtceu:vibramantium_round", 8),
                        tag("forge:fine_wires/starmetal", 64),
                        tag("forge:fine_wires/starmetal", 64),
                        item("gtceu:crystalmatrix_single_cable", 2))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 8000),
                        fluid("gtceu:soldering_alloy", 16000),
                        fluid("gtceu:lubricant", 32000),
                        fluid("gtceu:celestialtungsten", 576))
                .itemsOut(item("gtceu:opv_electric_motor", 1))
                .eu(102400000)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uxv_electric_motor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uxv_electric_motor"))))),
                        "type", "research"))
                .research("1x_gtceu_uxv_electric_motor", "{Count:1b,id:\"gtceu:uxv_electric_motor\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        4096000, 102400000, 1024)
                .save(sink);
        recipe(type, "gtceu:opv_electric_pump", 600)
                .itemsIn(item("gtceu:opv_electric_motor", 1),
                        item("gtceu:neutronium_small_fluid_pipe", 1),
                        item("gtceu:vibramantium_plate", 2),
                        item("gtceu:vibramantium_screw", 8),
                        item("gtceu:styrene_butadiene_rubber_ring", 64),
                        item("gtceu:vibramantium_rotor", 1),
                        item("gtceu:crystalmatrix_single_cable", 2))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 9216),
                        fluid("gtceu:soldering_alloy", 18432),
                        fluid("gtceu:lubricant", 32000),
                        fluid("gtceu:celestialtungsten", 576))
                .itemsOut(item("gtceu:opv_electric_pump", 1))
                .eu(102400000)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uxv_electric_pump", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uxv_electric_pump"))))),
                        "type", "research"))
                .research("1x_gtceu_uxv_electric_pump", "{Count:1b,id:\"gtceu:uxv_electric_pump\"}", "{Count:1b,id:\"gtceu:data_module\"}", 4096000,
                        102400000, 1024)
                .save(sink);
    }

    private static void part5(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembly_line");
        recipe(type, "gtceu:opv_conveyor_module", 600)
                .itemsIn(item("gtceu:opv_electric_motor", 2),
                        item("gtceu:vibramantium_plate", 2),
                        item("gtceu:vibramantium_ring", 4),
                        item("gtceu:vibramantium_round", 16),
                        item("gtceu:vibramantium_screw", 4),
                        item("gtceu:hikarium_plate", 2),
                        item("gtceu:crystalmatrix_single_cable", 2))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 9216),
                        fluid("gtceu:lubricant", 32000),
                        fluid("gtceu:styrene_butadiene_rubber", 21888),
                        fluid("gtceu:celestialtungsten", 576))
                .itemsOut(item("gtceu:opv_conveyor_module", 1))
                .eu(102400000)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uxv_conveyor_module", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uxv_conveyor_module"))))),
                        "type", "research"))
                .research("1x_gtceu_uxv_conveyor_module", "{Count:1b,id:\"gtceu:uxv_conveyor_module\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        4096000, 102400000, 1024)
                .save(sink);
        recipe(type, "gtceu:opv_electric_piston", 600)
                .itemsIn(item("gtceu:opv_electric_motor", 1),
                        item("gtceu:vibramantium_plate", 4),
                        item("gtceu:vibramantium_ring", 4),
                        item("gtceu:vibramantium_round", 16),
                        item("gtceu:vibramantium_rod", 4),
                        item("gtceu:vibramantium_gear", 1),
                        item("gtceu:small_vibramantium_gear", 2),
                        item("gtceu:crystalmatrix_single_cable", 2))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 9216),
                        fluid("gtceu:soldering_alloy", 18432),
                        fluid("gtceu:lubricant", 32000),
                        fluid("gtceu:celestialtungsten", 576))
                .itemsOut(item("gtceu:opv_electric_piston", 1))
                .eu(102400000)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uxv_electric_piston", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uxv_electric_piston"))))),
                        "type", "research"))
                .research("1x_gtceu_uxv_electric_piston", "{Count:1b,id:\"gtceu:uxv_electric_piston\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        4096000, 102400000, 1024)
                .save(sink);
        recipe(type, "gtceu:opv_robot_arm", 600)
                .itemsIn(item("gtceu:long_vibramantium_rod", 4),
                        item("gtceu:vibramantium_gear", 1),
                        item("gtceu:small_vibramantium_gear", 3),
                        item("gtceu:opv_electric_motor", 2),
                        item("gtceu:opv_electric_piston", 1),
                        tag("gtceu:circuits/opv", 1),
                        tag("gtceu:circuits/uxv", 2),
                        tag("gtceu:circuits/uev", 4),
                        item("gtceu:crystalmatrix_single_cable", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 9216),
                        fluid("gtceu:soldering_alloy", 18432),
                        fluid("gtceu:lubricant", 32000),
                        fluid("gtceu:celestialtungsten", 576))
                .itemsOut(item("gtceu:opv_robot_arm", 1))
                .eu(102400000)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uxv_robot_arm", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uxv_robot_arm"))))),
                        "type", "research"))
                .research("1x_gtceu_uxv_robot_arm", "{Count:1b,id:\"gtceu:uxv_robot_arm\"}", "{Count:1b,id:\"gtceu:data_module\"}", 4096000,
                        102400000, 1024)
                .save(sink);
        recipe(type, "gtceu:opv_emitter", 600)
                .itemsIn(item("gtceu:draconium_frame", 1),
                        item("gtceu:opv_electric_motor", 1),
                        item("gtceu:long_vibramantium_rod", 4),
                        item("kubejs:unstable_star", 4),
                        tag("gtceu:circuits/opv", 2),
                        tag("forge:foils/starmetal", 64),
                        tag("forge:foils/hikarium", 64),
                        item("gtceu:crystalmatrix_single_cable", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 18432),
                        fluid("gtceu:soldering_alloy", 36864),
                        fluid("gtceu:celestialtungsten", 576))
                .itemsOut(item("gtceu:opv_emitter", 1))
                .eu(102400000)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uxv_emitter", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_uxv_emitter"))))),
                        "type", "research"))
                .research("1x_gtceu_uxv_emitter", "{Count:1b,id:\"gtceu:uxv_emitter\"}", "{Count:1b,id:\"gtceu:data_module\"}", 6144000, 102400000,
                        1536)
                .save(sink);
        recipe(type, "gtceu:opv_sensor", 600)
                .itemsIn(item("gtceu:draconium_frame", 1),
                        item("gtceu:opv_electric_motor", 1),
                        item("gtceu:vibramantium_plate", 4),
                        item("kubejs:unstable_star", 4),
                        tag("gtceu:circuits/opv", 2),
                        tag("forge:foils/starmetal", 64),
                        tag("forge:foils/hikarium", 64),
                        item("gtceu:crystalmatrix_single_cable", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 18432),
                        fluid("gtceu:soldering_alloy", 36864),
                        fluid("gtceu:celestialtungsten", 576))
                .itemsOut(item("gtceu:opv_sensor", 1))
                .eu(102400000)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uxv_sensor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_uxv_sensor"))))),
                        "type", "research"))
                .research("1x_gtceu_uxv_sensor", "{Count:1b,id:\"gtceu:uxv_sensor\"}", "{Count:1b,id:\"gtceu:data_module\"}", 6144000, 102400000,
                        1536)
                .save(sink);
        recipe(type, "gtceu:opv_field_generator", 600)
                .itemsIn(item("gtceu:draconium_frame", 1),
                        item("gtceu:draconium_plate", 6),
                        item("kubejs:unstable_star", 4),
                        item("gtceu:opv_emitter", 2),
                        tag("gtceu:circuits/opv", 2),
                        tag("forge:fine_wires/draconiumawakened", 64),
                        tag("forge:fine_wires/draconiumawakened", 64),
                        item("gtceu:crystalmatrix_single_cable", 4))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 18432),
                        fluid("gtceu:soldering_alloy", 36864),
                        fluid("gtceu:celestialtungsten", 576))
                .itemsOut(item("gtceu:opv_field_generator", 1))
                .eu(102400000)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uxv_field_generator", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uxv_field_generator"))))),
                        "type", "research"))
                .research("1x_gtceu_uxv_field_generator", "{Count:1b,id:\"gtceu:uxv_field_generator\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        6144000, 102400000, 1536)
                .save(sink);
        recipe(type, "kubejs:dimensional_stability_casing", 800)
                .itemsIn(item("kubejs:containment_field_generator", 1),
                        item("kubejs:dyson_control_casing", 4),
                        item("kubejs:dyson_control_toroid", 4),
                        item("gtceu:uxv_field_generator", 1),
                        item("gtceu:uiv_field_generator", 4),
                        item("gtceu:opv_electric_pump", 2),
                        item("gtceu:rtm_alloy_spring", 2),
                        tag("gtceu:circuits/uev", 1),
                        item("gtceu:crystalmatrix_rod", 2),
                        item("gtceu:double_crystalmatrix_plate", 1))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 288),
                        fluid("gtceu:liquid_degenerate_rhenium", 200),
                        fluid("gtceu:pikyonium", 288),
                        fluid("gtceu:periodicium", 288))
                .itemsOut(item("kubejs:dimensional_stability_casing", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_dimensional_bridge_casing", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_dimensional_bridge_casing"))))),
                        "type", "research"))
                .research("1x_kubejs_dimensional_bridge_casing", "{Count:1b,id:\"kubejs:dimensional_bridge_casing\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 4096000, 125829120, 1024)
                .save(sink);
        recipe(type, "gtceu:pcb_factory", 600)
                .itemsIn(item("gtceu:neutronium_frame", 4),
                        item("gtceu:uv_circuit_assembler", 4),
                        item("gtceu:chemical_plant", 4),
                        tag("gtceu:circuits/uev", 4),
                        item("gtceu:uhv_robot_arm", 4),
                        item("gtceu:uhv_electric_pump", 4),
                        item("gtceu:uhv_sensor", 2),
                        item("gtceu:uhv_emitter", 2),
                        item("gtceu:uhv_field_generator", 1),
                        item("gtceu:iridium_nanoswarm", 2),
                        item("gtceu:silver_nanoswarm", 2),
                        item("gtceu:double_grisium_plate", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 2592),
                        fluid("gtceu:bismuth_bronze", 2582),
                        fluid("gtceu:indalloy_140", 1440),
                        fluid("gtceu:enriched_naquadah", 1296))
                .itemsOut(item("gtceu:pcb_factory", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_bioware_circuit_board", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_bioware_circuit_board"))))),
                        "type", "research"))
                .research("1x_kubejs_bioware_circuit_board", "{Count:1b,id:\"kubejs:bioware_circuit_board\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 512000, 1966080, 128)
                .save(sink);
        recipe(type, "gtceu:large_naquadah_reactor", 1000)
                .itemsIn(item("gtceu:hpic_chip", 64),
                        item("gtceu:uhpic_chip", 64),
                        item("gtceu:uranium_rhodium_dinaquadide_single_wire", 32),
                        item("gtceu:enriched_naquadah_foil", 24),
                        item("gtceu:duranium_gear", 16),
                        item("gtceu:double_duranium_plate", 8),
                        item("gtceu:double_naquadria_plate", 8),
                        item("gtceu:uv_electric_piston", 2),
                        item("gtceu:uv_field_generator", 1),
                        item("gtceu:uv_electric_pump", 1),
                        tag("gtceu:circuits/uhv", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 5760), fluid("gtceu:indalloy_140", 2304), fluid("gtceu:trinium", 2304))
                .itemsOut(item("gtceu:large_naquadah_reactor", 1))
                .eu(90000)
                .data("euTier", 7)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_zpm_naquadah_reactor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_zpm_naquadah_reactor"))))),
                        "type", "research"))
                .research("1x_gtceu_zpm_naquadah_reactor", "{Count:1b,id:\"gtceu:zpm_naquadah_reactor\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        256000, 491520, 64)
                .save(sink);
        recipe(type, "gtceu:aggregation_device", 1600)
                .itemsIn(item("kubejs:draconium_block_charged", 4),
                        item("kubejs:pm_chip", 64),
                        item("kubejs:pm_chip", 64),
                        item("kubejs:reinforced_echo_shard", 8),
                        item("gtceu:enderite_hex_wire", 4),
                        item("gtceu:uev_field_generator", 4),
                        item("gtlcore:really_max_battery", 1),
                        item("gtceu:quantanium_screw", 64),
                        item("gtceu:double_dalisenite_plate", 8),
                        item("gtceu:double_seaborgium_plate", 8))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1296),
                        fluid("gtceu:neutronium", 576),
                        fluid("gtceu:mana", 1000),
                        fluid("gtceu:enriched_dragon_breath", 100))
                .itemsOut(item("gtceu:aggregation_device", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_aggregatione_core", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_aggregatione_core"))))),
                        "type", "research"))
                .research("1x_kubejs_aggregatione_core", "{Count:1b,id:\"kubejs:aggregatione_core\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        512000, 7864320, 128)
                .save(sink);
        recipe(type, "gtceu:super_particle_collider", 800)
                .itemsIn(item("gtceu:zpm_field_generator", 16),
                        item("gtceu:zpm_electric_pump", 16),
                        item("gtceu:uhpic_chip", 64),
                        item("gtceu:uhpic_chip", 64),
                        item("gtceu:uhpic_chip", 64),
                        item("gtceu:uhpic_chip", 64),
                        item("gtceu:uranium_rhodium_dinaquadide_hex_wire", 16),
                        tag("gtceu:circuits/uv", 32),
                        item("gtceu:neutron_reflector", 16),
                        item("gtceu:double_lafium_plate", 8))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1152),
                        fluid("gtceu:protactinium", 1152),
                        fluid("gtceu:uranium", 1152),
                        fluid("gtceu:neptunium", 1152))
                .itemsOut(item("gtceu:super_particle_collider", 1))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_accelerated_pipeline", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_accelerated_pipeline"))))),
                        "type", "research"))
                .research("1x_kubejs_accelerated_pipeline", "{Count:1b,id:\"kubejs:accelerated_pipeline\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        128000, 122880, 32)
                .save(sink);
        recipe(type, "gtceu:space_elevator", 1600)
                .itemsIn(item("gtceu:gravitation_engine_unit", 16),
                        item("gtceu:uv_field_generator", 8),
                        tag("gtceu:circuits/uhv", 8),
                        tag("gtceu:circuits/uv", 16),
                        tag("gtceu:circuits/zpm", 32),
                        tag("gtceu:circuits/luv", 64),
                        item("kubejs:module_connector", 4),
                        item("gtceu:indium_tin_barium_titanium_cuprate_hex_wire", 32),
                        item("gtceu:uranium_rhodium_dinaquadide_hex_wire", 16),
                        item("gtceu:enriched_naquadah_trinium_europium_duranide_hex_wire", 8),
                        item("gtceu:americium_huge_restrictive_item_pipe", 48),
                        item("gtceu:duranium_huge_fluid_pipe", 48),
                        item("gtceu:carbon_nanoswarm", 64),
                        item("gtceu:carbon_nanoswarm", 64),
                        item("gtceu:double_pikyonium_plate", 32),
                        item("gtceu:double_orichalcum_plate", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 4096),
                        fluid("gtceu:mendelevium", 4096),
                        fluid("gtceu:nobelium", 4096),
                        fluid("gtceu:lawrencium", 4096))
                .itemsOut(item("gtceu:space_elevator", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_ad_astra_rocketed_tier_7_rocket", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_ad_astra_rocketed_tier_7_rocket"))))),
                        "type", "research"))
                .research("1x_ad_astra_rocketed_tier_7_rocket", "{Count:1b,id:\"ad_astra_rocketed:tier_7_rocket\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 256000, 491520, 64)
                .save(sink);
        recipe(type, "gtceu:engraving_laser_plant", 1200)
                .itemsIn(item("gtceu:uv_laser_engraver", 8),
                        item("gtceu:uhv_emitter", 8),
                        item("gtceu:uhv_electric_piston", 8),
                        item("gtceu:uhv_sensor", 8),
                        item("gtceu:uhv_robot_arm", 8),
                        item("gtceu:uhv_electric_pump", 8),
                        item("gtceu:stellite_rod", 32),
                        tag("gtceu:circuits/uev", 8),
                        item("gtceu:fluxed_electrum_plate", 32),
                        item("gtceu:grisium_plate", 32),
                        item("gtceu:double_titanium_carbide_plate", 16),
                        item("gtceu:double_titanium_tungsten_carbide_plate", 16))
                .fluidsIn(fluid("gtceu:indalloy_140", 2592),
                        fluid("gtceu:artherium_sn", 1296),
                        fluid("gtceu:mutated_living_solder", 1296),
                        fluid("gtceu:soldering_alloy", 2880))
                .itemsOut(item("gtceu:engraving_laser_plant", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_large_engraving_laser", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_large_engraving_laser"))))),
                        "type", "research"))
                .research("1x_gtceu_large_engraving_laser", "{Count:1b,id:\"gtceu:large_engraving_laser\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        256000, 491520, 64)
                .save(sink);
        recipe(type, "gtceu:qft", 2400)
                .itemsIn(item("gtceu:vibranium_frame", 8),
                        item("gtlcore:spacetimecontinuumripper", 4),
                        item("gtlcore:spacetimebendingcore", 4),
                        item("kubejs:precision_circuit_assembly_robot_mk4", 8),
                        item("gtceu:uxv_sensor", 8),
                        item("gtceu:uxv_robot_arm", 8),
                        item("gtceu:uxv_electric_pump", 8),
                        item("gtceu:uxv_field_generator", 8),
                        tag("gtceu:circuits/opv", 8),
                        item("gtlcore:extremely_max_battery", 1),
                        item("gtceu:double_lafium_plate", 64),
                        item("gtceu:double_titan_precision_steel_plate", 64))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 1296),
                        fluid("gtceu:tairitsu", 2880),
                        fluid("gtceu:soldering_alloy", 2880),
                        fluid("gtceu:periodicium", 2880))
                .itemsOut(item("gtceu:qft", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_spacetimebendingcore", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_spacetimebendingcore"))))),
                        "type", "research"))
                .research("1x_gtlcore_spacetimebendingcore", "{Count:1b,id:\"gtlcore:spacetimebendingcore\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 8192000, 125829120, 2048)
                .save(sink);
        recipe(type, "kubejs:infinity_coil_block", 800)
                .itemsIn(item("gtlcore:qft_coil", 1),
                        item("gtceu:infinity_double_wire", 8),
                        item("gtceu:draconium_screw", 16),
                        item("gtceu:kevlar_foil", 64),
                        item("gtceu:radox_foil", 32))
                .fluidsIn(fluid("gtceu:starmetal", 576), fluid("gtceu:crystalmatrix", 576))
                .itemsOut(item("kubejs:infinity_coil_block", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_starmetal_coil_block", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_starmetal_coil_block"))))),
                        "type", "research"))
                .research("1x_kubejs_starmetal_coil_block", "{Count:1b,id:\"kubejs:starmetal_coil_block\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        8192000, 2013265920, 2048)
                .save(sink);
        recipe(type, "kubejs:hypogen_coil_block", 800)
                .itemsIn(item("gtlcore:qft_coil", 1),
                        item("gtceu:hypogen_double_wire", 8),
                        item("gtceu:transcendentmetal_screw", 16),
                        item("gtceu:radox_foil", 64),
                        item("gtceu:chaos_foil", 32))
                .fluidsIn(fluid("gtceu:infinity", 576), fluid("gtceu:cosmicneutronium", 576))
                .itemsOut(item("kubejs:hypogen_coil_block", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_infinity_coil_block", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_infinity_coil_block"))))),
                        "type", "research"))
                .research("1x_kubejs_infinity_coil_block", "{Count:1b,id:\"kubejs:infinity_coil_block\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        16384000, 2013265920, 4096)
                .save(sink);
        recipe(type, "kubejs:eternity_coil_block", 800)
                .itemsIn(item("gtlcore:qft_coil", 1),
                        item("gtceu:spacetime_double_wire", 8),
                        item("gtceu:eternity_rod", 4),
                        item("avaritia:eternal_singularity", 1),
                        item("kubejs:cosmic_fabric", 64),
                        item("gtceu:radox_foil", 64),
                        item("gtceu:radox_foil", 64),
                        item("gtceu:chaos_foil", 64))
                .fluidsIn(fluid("gtceu:hypogen", 576), fluid("gtceu:spacetime", 576))
                .itemsOut(item("kubejs:eternity_coil_block", 1))
                .eu(32212254720L)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_hypogen_coil_block", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_hypogen_coil_block"))))),
                        "type", "research"))
                .research("1x_kubejs_hypogen_coil_block", "{Count:1b,id:\"kubejs:hypogen_coil_block\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        32768000, 2013265920, 8192)
                .save(sink);
        recipe(type, "kubejs:dimension_creation_casing", 1200)
                .itemsIn(item("gtceu:infinity_frame", 1),
                        item("gtceu:lv_world_accelerator", 64),
                        item("gtceu:mv_world_accelerator", 64),
                        item("gtceu:hv_world_accelerator", 64),
                        item("gtceu:ev_world_accelerator", 64),
                        item("gtceu:iv_world_accelerator", 64),
                        item("gtceu:luv_world_accelerator", 64),
                        item("gtceu:zpm_world_accelerator", 64),
                        item("gtceu:uv_world_accelerator", 64),
                        item("gtlcore:hyper_core", 16),
                        item("gtlcore:spacetimebendingcore", 4),
                        item("kubejs:dimensional_stability_casing", 4),
                        item("kubejs:spacetime_compression_field_generator", 4),
                        item("kubejs:topological_manipulator_unit", 6),
                        item("gtlcore:max_field_generator", 1),
                        item("gtceu:double_eternity_plate", 4))
                .fluidsIn(fluid("gtceu:infinity", 576),
                        fluid("gtceu:super_mutated_living_solder", 1000),
                        fluid("gtceu:liquid_cosmic_mesh", 1000),
                        fluid("gtceu:spatialfluid", 2000))
                .itemsOut(item("kubejs:dimension_creation_casing", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_dimension_connection_casing", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_dimension_connection_casing"))))),
                        "type", "research"))
                .research("1x_gtlcore_dimension_connection_casing", "{Count:1b,id:\"gtlcore:dimension_connection_casing\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 32768000, 2013265920, 8192)
                .save(sink);
        recipe(type, "gtceu:door_of_create", 2400)
                .itemsIn(item("gtceu:infinity_frame", 16),
                        item("gtceu:eye_of_harmony", 16),
                        item("kubejs:dimension_creation_casing", 16),
                        item("gtlcore:dimension_connection_casing", 16),
                        item("kubejs:suprachronal_mainframe_complex", 8),
                        item("kubejs:cosmic_singularity", 8),
                        item("kubejs:chaotic_core", 8),
                        item("kubejs:void_matter", 64),
                        item("kubejs:quantum_anomaly", 16),
                        item("gtlcore:max_robot_arm", 16),
                        item("gtlcore:mega_max_battery", 1),
                        item("gtceu:double_cosmic_plate", 64))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 288000),
                        fluid("gtceu:infinity", 100000),
                        fluid("gtceu:liquid_cosmic_mesh", 100000),
                        fluid("gtceu:spacetime", 100000))
                .itemsOut(item("gtceu:door_of_create", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_dimension_creation_casing", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_dimension_creation_casing"))))),
                        "type", "research"))
                .research("1x_kubejs_dimension_creation_casing", "{Count:1b,id:\"kubejs:dimension_creation_casing\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 65536000, 2013265920, 16384)
                .save(sink);
        recipe(type, "kubejs:chaotic_energy_core", 2560)
                .itemsIn(item("kubejs:draconic_energy_core", 1),
                        item("gtceu:uhv_ultimate_battery", 64),
                        item("kubejs:chaotic_core", 16),
                        tag("gtceu:circuits/max", 32),
                        item("gtceu:white_dwarf_mtter_nanoswarm", 16),
                        item("gtceu:black_dwarf_mtter_nanoswarm", 16),
                        item("kubejs:smd_capacitor_supracausal", 64),
                        item("kubejs:smd_diode_supracausal", 64),
                        item("kubejs:smd_resistor_supracausal", 64),
                        item("kubejs:smd_transistor_supracausal", 64),
                        item("kubejs:smd_inductor_supracausal", 64),
                        item("gtceu:chaos_block", 64),
                        item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_rod", 64),
                        item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_plate", 64),
                        item("gtceu:shirabon_plate", 64),
                        item("gtceu:double_cosmic_plate", 32))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 28800),
                        fluid("gtceu:chaos", 28800),
                        fluid("gtceu:spacetime", 10000),
                        fluid("gtceu:primordialmatter", 10000))
                .itemsOut(item("kubejs:chaotic_energy_core", 1))
                .eu(128849018880L)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_create_ultimate_battery", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_create_ultimate_battery"))))),
                        "type", "research"))
                .research("1x_kubejs_create_ultimate_battery", "{Count:1b,id:\"kubejs:create_ultimate_battery\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 65536000, 2013265920, 16384)
                .save(sink);
        recipe(type, "kubejs:hollow_casing", 200)
                .itemsIn(item("gtlcore:molecular_casing", 1),
                        item("gtceu:magnalium_screw", 16),
                        item("gtceu:europium_plate", 4),
                        item("gtceu:apatite_rod", 4),
                        item("gtceu:double_uranium_plate", 2),
                        item("gtceu:molybdenum_screw", 16),
                        item("gtceu:double_duranium_plate", 4))
                .fluidsIn(fluid("gtceu:stainless_steel", 1296),
                        fluid("gtceu:indium_gallium_phosphide", 1296),
                        fluid("gtceu:wrought_iron", 1296),
                        fluid("gtceu:indium_tin_barium_titanium_cuprate", 1296))
                .itemsOut(item("kubejs:hollow_casing", 2))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_molecular_casing", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_molecular_casing"))))),
                        "type", "research"))
                .research("1x_gtlcore_molecular_casing", "{Count:1b,id:\"gtlcore:molecular_casing\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        512000, 491520, 128)
                .save(sink);
        recipe(type, "kubejs:spacetime_assembly_line_unit", 400)
                .itemsIn(item("gtceu:adamantium_frame", 1),
                        item("gtlcore:advanced_assembly_line_unit", 1),
                        item("kubejs:machine_casing_circuit_assembly_line", 1),
                        item("kubejs:precision_circuit_assembly_robot_mk2", 1),
                        item("gtceu:osmium_nanoswarm", 1),
                        item("kubejs:optical_processing_core", 6),
                        tag("gtceu:circuits/uev", 2),
                        item("gtceu:blue_steel_gear", 4),
                        item("gtceu:red_steel_gear", 4),
                        item("gtceu:zpm_robot_arm", 4),
                        item("gtceu:double_pikyonium_plate", 6))
                .fluidsIn(fluid("gtceu:liquidcrystalkevlar", 5760),
                        fluid("gtceu:enderite", 1296),
                        fluid("gtceu:highurabilityompoundteel", 1296),
                        fluid("gtceu:pikyonium", 1296))
                .itemsOut(item("kubejs:spacetime_assembly_line_unit", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_advanced_assembly_line_unit", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_advanced_assembly_line_unit"))))),
                        "type", "research"))
                .research("1x_gtlcore_advanced_assembly_line_unit", "{Count:1b,id:\"gtlcore:advanced_assembly_line_unit\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 1024000, 1966080, 256)
                .save(sink);
        recipe(type, "kubejs:molecular_coil", 400)
                .itemsIn(item("kubejs:hollow_casing", 1),
                        item("gtceu:naquadah_coil_block", 2),
                        item("gtceu:fusion_coil", 2),
                        item("gtceu:fine_europium_wire", 64),
                        item("gtceu:enriched_naquadah_trinium_europium_duranide_foil", 32))
                .fluidsIn(fluid("gtceu:borosilicate_glass", 2304),
                        fluid("gtceu:silicone_rubber", 5760),
                        fluid("gtceu:uranium_triplatinum", 1296),
                        fluid("gtceu:stellite_100", 1296))
                .itemsOut(item("kubejs:molecular_coil", 2))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_molybdenum_disilicide_coil_block", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_molybdenum_disilicide_coil_block"))))),
                        "type", "research"))
                .research("1x_gtceu_molybdenum_disilicide_coil_block", "{Count:1b,id:\"gtceu:molybdenum_disilicide_coil_block\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 512000, 491520, 128)
                .save(sink);
        recipe(type, "kubejs:containment_field_generator", 500)
                .itemsIn(item("kubejs:hollow_casing", 1),
                        item("gtceu:luv_field_generator", 4),
                        item("gtceu:indium_tin_barium_titanium_cuprate_quadruple_wire", 6),
                        tag("gtceu:circuits/uv", 4),
                        item("gtceu:uv_transformer_16a", 1),
                        item("gtceu:double_vanadium_gallium_plate", 6),
                        item("gtceu:double_enriched_naquadah_trinium_europium_duranide_plate", 4))
                .fluidsIn(fluid("gtceu:lanthanum", 2304),
                        fluid("gtceu:cobalt_brass", 5760),
                        fluid("gtceu:battery_alloy", 5760),
                        fluid("gtceu:molybdenum_disilicide", 1296))
                .itemsOut(item("kubejs:containment_field_generator", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_force_field_glass", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_force_field_glass"))))),
                        "type", "research"))
                .research("1x_kubejs_force_field_glass", "{Count:1b,id:\"kubejs:force_field_glass\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        512000, 491520, 128)
                .save(sink);
        recipe(type, "gtceu:crystalline_infinity", 600)
                .itemsIn(item("gtceu:uev_autoclave", 4),
                        item("gtceu:uev_chemical_bath", 4),
                        item("gtceu:uev_ore_washer", 4),
                        item("gtceu:uhv_emitter", 16),
                        item("gtceu:uhv_electric_pump", 16),
                        item("gtceu:adamantium_rotor", 8),
                        item("gtceu:neutronium_nanoswarm", 4),
                        tag("gtceu:circuits/uev", 32),
                        item("gtceu:titansteel_octal_cable", 16),
                        item("gtceu:double_indium_tin_barium_titanium_cuprate_plate", 16),
                        item("gtceu:double_tritanium_plate", 32))
                .fluidsIn(fluid("gtceu:lanthanum", 2304),
                        fluid("gtceu:cobalt_brass", 5760),
                        fluid("gtceu:battery_alloy", 5760),
                        fluid("gtceu:molybdenum_disilicide", 1296))
                .itemsOut(item("gtceu:crystalline_infinity", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_large_autoclave", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_large_autoclave"))))),
                        "type", "research"))
                .research("1x_gtceu_large_autoclave", "{Count:1b,id:\"gtceu:large_autoclave\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1024000,
                        7864320, 256)
                .save(sink);
        recipe(type, "gtceu:star_ultimate_material_forge_factory", 1200)
                .itemsIn(item("gtceu:stellar_forge", 4),
                        item("gtceu:uiv_electric_furnace", 4),
                        item("gtceu:uiv_arc_furnace", 4),
                        item("gtceu:uiv_alloy_smelter", 4),
                        item("gtceu:uiv_electric_pump", 16),
                        item("gtlcore:transcendent_max_battery", 1),
                        item("gtceu:uxv_sensor", 4),
                        tag("gtceu:circuits/uxv", 16),
                        item("kubejs:containment_field_generator", 8),
                        item("gtlcore:hyper_core", 8),
                        item("gtceu:vibranium_plate", 64),
                        item("gtceu:double_vibramantium_plate", 32))
                .fluidsIn(fluid("gtceu:incoloy_ma_956", 5760),
                        fluid("gtceu:germaniumtungstennitride", 5760),
                        fluid("gtceu:abyssalalloy", 5760),
                        fluid("gtceu:titanium_carbide", 5760))
                .itemsOut(item("gtceu:star_ultimate_material_forge_factory", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_ultimate_stellar_containment_casing", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_ultimate_stellar_containment_casing"))))),
                        "type", "research"))
                .research("1x_gtlcore_ultimate_stellar_containment_casing", "{Count:1b,id:\"gtlcore:ultimate_stellar_containment_casing\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 4096000, 31457280, 1024)
                .save(sink);
        recipe(type, "gtceu:suprachronal_assembly_line", 800)
                .itemsIn(item("gtlcore:infinite_cell_component", 1),
                        item("gtceu:advanced_assembly_line", 16),
                        item("gtceu:circuit_assembly_line", 16),
                        item("kubejs:spacetime_assembly_line_casing", 4),
                        item("kubejs:spacetime_assembly_line_unit", 4),
                        item("kubejs:molecular_coil", 32),
                        item("gtceu:uev_emitter", 16),
                        item("gtceu:uev_sensor", 16),
                        item("kubejs:precision_circuit_assembly_robot_mk3", 16),
                        tag("gtceu:circuits/uiv", 16),
                        item("gtceu:max_battery", 1),
                        item("gtceu:double_dalisenite_plate", 32))
                .fluidsIn(fluid("gtceu:borosilicate_glass", 3204),
                        fluid("gtceu:silicone_rubber", 5760),
                        fluid("gtceu:uranium_triplatinum", 1296),
                        fluid("gtceu:stellite_100", 1296))
                .itemsOut(item("gtceu:suprachronal_assembly_line", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_assembler_module", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_assembler_module"))))),
                        "type", "research"))
                .research("1x_gtceu_assembler_module", "{Count:1b,id:\"gtceu:assembler_module\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1024000,
                        7864320, 256)
                .save(sink);
        recipe(type, "gtceu:holy_separator", 1000)
                .itemsIn(item("gtceu:uhv_macerator", 4),
                        item("gtceu:uhv_cutter", 4),
                        item("gtceu:uhv_lathe", 4),
                        item("gtceu:uhv_centrifuge", 4),
                        item("gtceu:uev_robot_arm", 16),
                        tag("gtceu:circuits/uiv", 8),
                        item("gtceu:neutronium_gear", 8),
                        item("gtceu:small_rhodium_plated_palladium_gear", 64),
                        item("gtceu:long_orichalcum_rod", 32),
                        item("gtceu:osmiridium_huge_restrictive_item_pipe", 16),
                        item("gtceu:naquadria_plate", 16))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1440),
                        fluid("gtceu:dysprosium", 2880),
                        fluid("gtceu:rhodium", 2880),
                        fluid("gtceu:moscovium", 2880))
                .itemsOut(item("gtceu:holy_separator", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_large_cutter", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_large_cutter"))))),
                        "type", "research"))
                .research("1x_gtceu_large_cutter", "{Count:1b,id:\"gtceu:large_cutter\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1024000, 7864320,
                        256)
                .save(sink);
    }

    private static void part6(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembly_line");
        recipe(type, "kubejs:dyson_deployment_core", 1200)
                .itemsIn(item("gtceu:uiv_machine_hull", 4),
                        item("gtceu:uiv_conveyor_module", 32),
                        item("gtceu:uiv_robot_arm", 32),
                        item("gtceu:uiv_electric_piston", 32),
                        item("minecraft:dispenser", 64),
                        item("minecraft:dispenser", 64),
                        item("minecraft:dispenser", 64),
                        item("minecraft:dispenser", 64))
                .fluidsIn(fluid("gtceu:lubricant", 48000),
                        fluid("gtceu:mutated_living_solder", 12800),
                        fluid("kubejs:gelid_cryotheum", 128000),
                        fluid("gtceu:copernicium", 256000))
                .itemsOut(item("kubejs:dyson_deployment_core", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_power_core", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtlcore_power_core"))))),
                        "type", "research"))
                .research("1x_gtlcore_power_core", "{Count:1b,id:\"gtlcore:power_core\"}", "{Count:1b,id:\"gtceu:data_module\"}", 2048000, 31457280,
                        512)
                .save(sink);
        recipe(type, "gtceu:dyson_sphere", 1600)
                .itemsIn(item("gtceu:uiv_diode", 4),
                        item("kubejs:pm_wafer", 16),
                        item("gtceu:uiv_sensor", 16),
                        item("kubejs:dyson_control_toroid", 4),
                        item("gtceu:superconducting_coil", 64),
                        tag("gtceu:circuits/uxv", 16),
                        item("gtceu:echoite_hex_wire", 32),
                        item("kubejs:uxv_voltage_coil", 4),
                        item("gtceu:double_vibranium_plate", 16))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 12000),
                        fluid("kubejs:gelid_cryotheum", 12800),
                        fluid("gtceu:scandium", 576000),
                        fluid("gtceu:mercury_barium_calcium_cuprate", 576000))
                .itemsOut(item("gtceu:dyson_sphere", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_dyson_receiver_casing", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_dyson_receiver_casing"))))),
                        "type", "research"))
                .research("1x_kubejs_dyson_receiver_casing", "{Count:1b,id:\"kubejs:dyson_receiver_casing\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 2048000, 31457280, 512)
                .save(sink);
        recipe(type, "kubejs:dyson_deployment_casing", 600)
                .itemsIn(item("gtceu:uiv_diode", 1),
                        item("gtceu:uiv_sensor", 4),
                        item("gtceu:uiv_electric_pump", 2),
                        item("gtceu:uhv_quantum_tank", 1),
                        item("gtceu:uiv_conveyor_module", 1),
                        item("gtceu:double_darmstadtium_plate", 4))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 1000),
                        fluid("kubejs:gelid_cryotheum", 1000),
                        fluid("gtceu:lubricant", 2000),
                        fluid("gtceu:copernicium", 1296))
                .itemsOut(item("kubejs:dyson_deployment_casing", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_module_connector", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_module_connector"))))),
                        "type", "research"))
                .research("1x_kubejs_module_connector", "{Count:1b,id:\"kubejs:module_connector\"}", "{Count:1b,id:\"gtceu:data_module\"}", 2048000,
                        31457280, 512)
                .save(sink);
        recipe(type, "kubejs:dyson_control_toroid", 800)
                .itemsIn(item("gtceu:black_titanium_frame", 1),
                        item("gtceu:uiv_emitter", 4),
                        item("gtceu:uiv_electric_pump", 2),
                        tag("gtceu:circuits/uiv", 2),
                        item("kubejs:exotic_processing_core", 1),
                        item("gtceu:infuscolium_bolt", 8),
                        item("gtceu:neutronium_foil", 24))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 2000),
                        fluid("kubejs:gelid_cryotheum", 1000),
                        fluid("gtceu:zylon", 1296),
                        fluid("gtceu:kevlar", 1296))
                .itemsOut(item("kubejs:dyson_control_toroid", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_spacetime_assembly_line_unit", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_spacetime_assembly_line_unit"))))),
                        "type", "research"))
                .research("1x_kubejs_spacetime_assembly_line_unit", "{Count:1b,id:\"kubejs:spacetime_assembly_line_unit\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 2048000, 31457280, 512)
                .save(sink);
        recipe(type, "kubejs:restraint_device", 1600)
                .itemsIn(item("kubejs:hollow_casing", 2),
                        item("kubejs:force_field_glass", 2),
                        item("kubejs:laser_cooling_unit", 6),
                        item("gtceu:double_titansteel_plate", 8),
                        item("gtceu:double_plutonium_241_plate", 24),
                        item("gtceu:double_quantanium_plate", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 2304),
                        fluid("gtceu:lubricant", 2000),
                        fluid("gtceu:mutated_living_solder", 1000),
                        fluid("gtceu:highurabilityompoundteel", 576))
                .itemsOut(item("kubejs:restraint_device", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_containment_field_generator", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_containment_field_generator"))))),
                        "type", "research"))
                .research("1x_kubejs_containment_field_generator", "{Count:1b,id:\"kubejs:containment_field_generator\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 2048000, 1966080, 512)
                .save(sink);
        recipe(type, "gtceu:atomic_energy_excitation_plant", 4000)
                .itemsIn(item("gtceu:uev_mixer", 8),
                        item("gtceu:uev_centrifuge", 8),
                        item("gtceu:uev_chemical_reactor", 16),
                        tag("gtceu:circuits/uiv", 8),
                        item("gtceu:double_adamantine_plate", 12),
                        item("gtceu:double_highurabilityompoundteel_plate", 16),
                        item("gtceu:double_enderite_plate", 16),
                        item("kubejs:reinforced_echo_shard", 4))
                .fluidsIn(fluid("gtceu:lubricant", 8000),
                        fluid("gtceu:mutated_living_solder", 2000),
                        fluid("gtceu:echoite", 1152),
                        fluid("gtceu:mana", 32000))
                .itemsOut(item("gtceu:atomic_energy_excitation_plant", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_restraint_device", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_kubejs_restraint_device"))))),
                        "type", "research"))
                .research("1x_kubejs_restraint_device", "{Count:1b,id:\"kubejs:restraint_device\"}", "{Count:1b,id:\"gtceu:data_module\"}", 2048000,
                        31457280, 512)
                .save(sink);
        recipe(type, "gtceu:carbon_nanoswarm", 1200)
                .itemsIn(tag("gtceu:circuits/uv", 16),
                        item("gtceu:uv_robot_arm", 16),
                        item("gtceu:stem_cells", 32),
                        item("gtceu:naquadah_alloy_ring", 32),
                        item("gtceu:naquadah_alloy_rod", 16),
                        item("gtceu:carbon_dust", 64))
                .fluidsIn(fluid("gtceu:soldering_alloy", 4608),
                        fluid("gtceu:polytetrafluoroethylene", 4608),
                        fluid("gtceu:glowstone", 4608),
                        fluid("gtceu:rubber", 4608))
                .itemsOut(item("gtceu:carbon_nanoswarm", 2))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_activated_carbon_dust", "dataItem",
                                object("id", "gtceu:data_orb", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_activated_carbon_dust"))))),
                        "type", "research"))
                .research("1x_gtceu_activated_carbon_dust", "{Count:1b,id:\"gtceu:activated_carbon_dust\"}", "{Count:1b,id:\"gtceu:data_orb\"}",
                        128000, 122880, 32)
                .save(sink);
        recipe(type, "gtceu:nano_forge_1", 2400)
                .itemsIn(item("gtceu:uv_machine_hull", 16),
                        item("gtceu:carbon_nanoswarm", 16),
                        item("gtceu:zpm_field_generator", 16),
                        item("gtceu:uv_robot_arm", 16),
                        item("gtceu:uv_conveyor_module", 16),
                        item("gtceu:uv_electric_motor", 32),
                        tag("gtceu:circuits/uv", 16),
                        item("gtceu:naquadah_octal_wire", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 4608),
                        fluid("gtceu:hsss", 4608),
                        fluid("gtceu:osmiridium", 4608),
                        fluid("gtceu:enriched_naquadah", 4608))
                .itemsOut(item("gtceu:nano_forge_1", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_carbon_nanoswarm", "dataItem",
                                object("id", "gtceu:data_orb", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_carbon_nanoswarm"))))),
                        "type", "research"))
                .research("1x_gtceu_carbon_nanoswarm", "{Count:1b,id:\"gtceu:carbon_nanoswarm\"}", "{Count:1b,id:\"gtceu:data_orb\"}", 256000,
                        491520, 64)
                .save(sink);
        recipe(type, "gtceu:nano_forge_2", 2400)
                .itemsIn(item("gtceu:uev_machine_hull", 16),
                        item("gtceu:neutronium_nanoswarm", 16),
                        item("kubejs:draconic_core", 16),
                        item("gtceu:uev_robot_arm", 16),
                        item("gtceu:uev_conveyor_module", 16),
                        item("gtceu:uev_electric_motor", 32),
                        tag("gtceu:circuits/uev", 16),
                        item("gtceu:mithril_octal_wire", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 4608),
                        fluid("gtceu:hsss", 4608),
                        fluid("gtceu:osmiridium", 4608),
                        fluid("gtceu:enriched_naquadah", 4608))
                .itemsOut(item("gtceu:nano_forge_2", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_nano_forge_1", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_nano_forge_1"))))),
                        "type", "research"))
                .research("1x_gtceu_nano_forge_1", "{Count:1b,id:\"gtceu:nano_forge_1\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1024000, 7864320,
                        256)
                .save(sink);
        recipe(type, "gtceu:nano_forge_3", 2400)
                .itemsIn(item("gtceu:uxv_machine_hull", 16),
                        item("gtceu:draconium_nanoswarm", 16),
                        item("kubejs:awakened_core", 16),
                        item("gtceu:uxv_robot_arm", 16),
                        item("gtceu:uxv_conveyor_module", 16),
                        item("gtceu:uxv_electric_motor", 32),
                        tag("gtceu:circuits/uxv", 16),
                        item("gtceu:taranium_octal_wire", 16),
                        item("kubejs:wyvern_energy_core", 1),
                        item("gtceu:double_celestialtungsten_plate", 16))
                .fluidsIn(fluid("gtceu:soldering_alloy", 4608),
                        fluid("gtceu:hsss", 4608),
                        fluid("gtceu:osmiridium", 4608),
                        fluid("gtceu:enriched_naquadah", 4608))
                .itemsOut(item("gtceu:nano_forge_3", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_nano_forge_2", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_nano_forge_2"))))),
                        "type", "research"))
                .research("1x_gtceu_nano_forge_2", "{Count:1b,id:\"gtceu:nano_forge_2\"}", "{Count:1b,id:\"gtceu:data_module\"}", 8192000,
                        125829120, 2048)
                .save(sink);
        recipe(type, "gtceu:field_extruder_factory", 800)
                .itemsIn(item("gtceu:uhv_extruder", 4),
                        item("gtceu:uhv_compressor", 4),
                        item("gtceu:uev_field_generator", 8),
                        item("gtceu:uev_emitter", 4),
                        tag("gtceu:circuits/uiv", 4),
                        item("gtceu:rhenium_nanoswarm", 4),
                        item("gtceu:stress_proof_casing", 64),
                        item("gtceu:dalisenite_plate", 64))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 2304),
                        fluid("gtceu:platinum", 4608),
                        fluid("gtceu:reinforced_epoxy_resin", 4608),
                        fluid("gtceu:uranium_rhodium_dinaquadide", 4608))
                .itemsOut(item("gtceu:field_extruder_factory", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_large_extruder", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_large_extruder"))))),
                        "type", "research"))
                .research("1x_gtceu_large_extruder", "{Count:1b,id:\"gtceu:large_extruder\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1024000,
                        7864320, 256)
                .save(sink);
        recipe(type, "gtceu:mega_presser", 800)
                .itemsIn(item("gtceu:uhv_forming_press", 4),
                        item("gtceu:uhv_forge_hammer", 4),
                        item("gtceu:uhv_bender", 4),
                        item("gtceu:uev_electric_piston", 32),
                        item("gtceu:uev_robot_arm", 4),
                        tag("gtceu:circuits/uiv", 4),
                        item("gtceu:stress_proof_casing", 64),
                        item("gtceu:dalisenite_plate", 64))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 2304),
                        fluid("gtceu:palladium", 4608),
                        fluid("gtceu:reinforced_epoxy_resin", 4608),
                        fluid("gtceu:uranium_rhodium_dinaquadide", 4608))
                .itemsOut(item("gtceu:mega_presser", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_large_material_press", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_large_material_press"))))),
                        "type", "research"))
                .research("1x_gtceu_large_material_press", "{Count:1b,id:\"gtceu:large_material_press\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        1024000, 7864320, 256)
                .save(sink);
        recipe(type, "gtceu:mega_wiremill", 800)
                .itemsIn(item("gtceu:uhv_wiremill", 16),
                        item("gtceu:uev_electric_motor", 64),
                        item("gtceu:uev_robot_arm", 4),
                        tag("gtceu:circuits/uiv", 4),
                        item("gtceu:abyssalalloy_hex_wire", 8),
                        item("gtceu:double_germanium_plate", 32),
                        item("gtceu:double_maraging_steel_300_plate", 16))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 2304),
                        fluid("gtceu:niobium", 4608),
                        fluid("gtceu:tantalum_carbide", 4608),
                        fluid("gtceu:ruthenium_trinium_americium_neutronate", 4608))
                .itemsOut(item("gtceu:mega_wiremill", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_large_wiremill", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_large_wiremill"))))),
                        "type", "research"))
                .research("1x_gtceu_large_wiremill", "{Count:1b,id:\"gtceu:large_wiremill\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1024000,
                        7864320, 256)
                .save(sink);
        recipe(type, "gtceu:dimensional_focus_engraving_array", 1600)
                .itemsIn(item("gtceu:uhv_laser_engraver", 8),
                        item("gtceu:neutronium_nanoswarm", 16),
                        item("gtceu:normal_laser_pipe", 64),
                        item("gtceu:uev_field_generator", 8),
                        item("gtceu:uev_emitter", 4),
                        tag("gtceu:circuits/uiv", 16),
                        item("gtceu:quantanium_rod", 16),
                        item("gtceu:double_dubnium_plate", 32))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 28800),
                        fluid("gtceu:polyetheretherketone", 28800),
                        fluid("gtceu:pikyonium", 4608),
                        fluid("gtceu:abyssalalloy", 4608))
                .itemsOut(item("gtceu:dimensional_focus_engraving_array", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_engraving_laser_plant", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_engraving_laser_plant"))))),
                        "type", "research"))
                .research("1x_gtceu_engraving_laser_plant", "{Count:1b,id:\"gtceu:engraving_laser_plant\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        1024000, 7864320, 256)
                .save(sink);
        recipe(type, "gtceu:mega_extractor", 800)
                .itemsIn(item("gtceu:uhv_extractor", 16),
                        item("gtceu:uhv_fluid_solidifier", 16),
                        item("gtceu:uev_electric_piston", 32),
                        item("gtceu:uev_electric_pump", 8),
                        tag("gtceu:circuits/uiv", 4),
                        item("gtceu:titansteel_hex_wire", 16),
                        item("gtceu:double_quantum_plate", 16),
                        item("gtceu:double_hastelloy_x_plate", 32))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 2304),
                        fluid("gtceu:naquadria", 4608),
                        fluid("gtceu:plutonium", 4608),
                        fluid("gtceu:mithril", 4608))
                .itemsOut(item("gtceu:mega_extractor", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_large_extractor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_large_extractor"))))),
                        "type", "research"))
                .research("1x_gtceu_large_extractor", "{Count:1b,id:\"gtceu:large_extractor\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1024000,
                        7864320, 256)
                .save(sink);
        recipe(type, "gtceu:mega_fluid_heater", 1600)
                .itemsIn(item("gtceu:uev_fluid_heater", 16),
                        tag("gtceu:circuits/uxv", 8),
                        item("gtceu:uiv_fluid_heater", 16),
                        item("gtceu:uiv_fluid_regulator", 16),
                        item("gtceu:titansteel_hex_wire", 16),
                        item("gtceu:double_mithril_plate", 16),
                        item("gtceu:double_quantum_plate", 16))
                .fluidsIn(fluid("gtceu:taranium", 2304),
                        fluid("gtceu:vibranium", 2304),
                        fluid("gtceu:astraltitanium_plasma", 4608),
                        fluid("gtceu:degenerate_rhenium_plasma", 4608))
                .itemsOut(item("gtceu:mega_fluid_heater", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uiv_fluid_heater", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uiv_fluid_heater"))))),
                        "type", "research"))
                .research("1x_gtceu_uiv_fluid_heater", "{Count:1b,id:\"gtceu:uiv_fluid_heater\"}", "{Count:1b,id:\"gtceu:data_module\"}", 2048000,
                        31457280, 512)
                .save(sink);
        recipe(type, "gtceu:mega_canner", 800)
                .itemsIn(item("gtceu:uev_canner", 16),
                        item("gtceu:uev_robot_arm", 16),
                        item("gtceu:uev_electric_piston", 32),
                        item("gtceu:uev_electric_pump", 16),
                        item("gtceu:double_lafium_plate", 32),
                        item("gtceu:double_naquadria_plate", 32),
                        tag("gtceu:circuits/uiv", 4))
                .fluidsIn(fluid("gtceu:naquadria", 4608),
                        fluid("gtceu:orichalcum_plasma", 2304),
                        fluid("gtceu:mithril_plasma", 2304),
                        fluid("gtceu:darmstadtium", 4608))
                .itemsOut(item("gtceu:mega_canner", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uev_canner", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_uev_canner"))))),
                        "type", "research"))
                .research("1x_gtceu_uev_canner", "{Count:1b,id:\"gtceu:uev_canner\"}", "{Count:1b,id:\"gtceu:data_module\"}", 1024000, 7864320, 256)
                .save(sink);
        recipe(type, "gtceu:auto_configuration_maintenance_hatch", 800)
                .itemsIn(item("gtceu:iv_machine_hull", 1),
                        item("gtceu:configurable_maintenance_hatch", 4),
                        item("gtceu:iv_conveyor_module", 8),
                        item("gtceu:iv_robot_arm", 8),
                        tag("gtceu:circuits/iv", 16),
                        item("gtceu:iv_emitter", 4),
                        item("gtceu:iv_sensor", 4),
                        item("gtceu:rad_away_pill", 1),
                        item("gtceu:paracetamol_pill", 1),
                        item("gtceu:stainless_steel_foil", 16))
                .fluidsIn(fluid("gtceu:lubricant", 1000),
                        fluid("gtceu:soldering_alloy", 576),
                        fluid("gtceu:cupronickel", 576),
                        fluid("gtceu:brass", 576))
                .itemsOut(item("gtceu:auto_configuration_maintenance_hatch", 1))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_auto_maintenance_hatch", "dataItem",
                                object("id", "gtceu:data_orb", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_auto_maintenance_hatch"))))),
                        "type", "research"))
                .research("1x_gtceu_auto_maintenance_hatch", "{Count:1b,id:\"gtceu:auto_maintenance_hatch\"}", "{Count:1b,id:\"gtceu:data_orb\"}",
                        8000, 7680, 0)
                .save(sink);
        recipe(type, "gtceu:element_copying", 800)
                .itemsIn(item("gtceu:uxv_scanner", 4),
                        item("gtceu:uxv_canner", 4),
                        item("gtceu:uxv_packer", 4),
                        item("gtceu:uxv_extractor", 4),
                        tag("gtceu:circuits/uxv", 16),
                        item("gtceu:uxv_fluid_regulator", 8),
                        item("gtceu:heavy_quark_degenerate_matter_small_fluid_pipe", 16),
                        item("gtceu:uruium_nanoswarm", 4),
                        item("gtceu:molybdenum_disilicide_rod", 32),
                        item("gtceu:titanium_tungsten_carbide_rod", 32),
                        item("gtceu:double_silicon_carbide_plate", 32),
                        item("gtceu:double_heavy_quark_degenerate_matter_plate", 32))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 2304),
                        fluid("gtceu:periodicium", 2304),
                        fluid("gtceu:sunnarium", 4608),
                        fluid("gtceu:vibramantium", 4608))
                .itemsOut(item("gtceu:element_copying", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_star_ultimate_material_forge_factory", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_star_ultimate_material_forge_factory"))))),
                        "type", "research"))
                .research("1x_gtceu_star_ultimate_material_forge_factory", "{Count:1b,id:\"gtceu:star_ultimate_material_forge_factory\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 8192000, 125829120, 2048)
                .save(sink);
        recipe(type, "gtlcore:component_assembly_line_casing_luv", 600)
                .itemsIn(item("gtceu:europium_frame", 1),
                        item("gtceu:dense_rhodium_plated_palladium_plate", 6),
                        item("gtceu:luv_field_generator", 4),
                        item("gtceu:luv_electric_pump", 6),
                        item("gtceu:luv_robot_arm", 8),
                        item("gtceu:luv_sensor", 10),
                        item("gtceu:luv_conveyor_module", 16),
                        item("gtceu:osmiridium_gear", 4),
                        item("gtceu:small_rhodium_plated_palladium_gear", 16),
                        item("gtceu:indium_tin_barium_titanium_cuprate_octal_wire", 4),
                        tag("gtceu:circuits/luv", 8),
                        tag("gtceu:circuits/iv", 16))
                .fluidsIn(fluid("gtceu:indalloy_140", 3456),
                        fluid("gtceu:zeron_100", 1728),
                        fluid("gtceu:soldering_alloy", 1152),
                        fluid("gtceu:lubricant", 4000))
                .itemsOut(item("gtlcore:component_assembly_line_casing_luv", 1))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_component_assembly_line_casing_iv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_component_assembly_line_casing_iv"))))),
                        "type", "research"))
                .research("1x_gtlcore_component_assembly_line_casing_iv", "{Count:1b,id:\"gtlcore:component_assembly_line_casing_iv\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 512000, 30720, 128)
                .save(sink);
        recipe(type, "gtlcore:component_assembly_line_casing_zpm", 600)
                .itemsIn(item("gtceu:naquadah_alloy_frame", 1),
                        item("gtceu:dense_naquadah_alloy_plate", 6),
                        item("gtceu:zpm_field_generator", 4),
                        item("gtceu:zpm_electric_pump", 6),
                        item("gtceu:zpm_robot_arm", 8),
                        item("gtceu:zpm_sensor", 10),
                        item("gtceu:zpm_conveyor_module", 16),
                        item("gtceu:naquadah_alloy_gear", 4),
                        item("gtceu:small_naquadah_alloy_gear", 16),
                        item("gtceu:indium_tin_barium_titanium_cuprate_octal_wire", 4),
                        tag("gtceu:circuits/zpm", 8),
                        tag("gtceu:circuits/luv", 16))
                .fluidsIn(fluid("gtceu:indalloy_140", 4032),
                        fluid("gtceu:pikyonium", 2016),
                        fluid("gtceu:neutronium", 1008),
                        fluid("gtceu:lubricant", 5000))
                .itemsOut(item("gtlcore:component_assembly_line_casing_zpm", 1))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_component_assembly_line_casing_luv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_component_assembly_line_casing_luv"))))),
                        "type", "research"))
                .research("1x_gtlcore_component_assembly_line_casing_luv", "{Count:1b,id:\"gtlcore:component_assembly_line_casing_luv\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 768000, 122880, 192)
                .save(sink);
        recipe(type, "gtlcore:component_assembly_line_casing_uv", 600)
                .itemsIn(item("gtceu:tritanium_frame", 1),
                        item("gtceu:double_tritanium_plate", 24),
                        item("gtceu:uv_field_generator", 4),
                        item("gtceu:uv_electric_pump", 6),
                        item("gtceu:uv_robot_arm", 8),
                        item("gtceu:uv_sensor", 10),
                        item("gtceu:uv_conveyor_module", 16),
                        item("gtceu:tritanium_gear", 4),
                        item("gtceu:small_tritanium_gear", 16),
                        item("gtceu:indium_tin_barium_titanium_cuprate_octal_wire", 4),
                        tag("gtceu:circuits/uv", 8),
                        tag("gtceu:circuits/zpm", 16))
                .fluidsIn(fluid("gtceu:indalloy_140", 4608),
                        fluid("gtceu:artherium_sn", 2304),
                        fluid("gtceu:abyssalalloy", 1152),
                        fluid("gtceu:lubricant", 6000))
                .itemsOut(item("gtlcore:component_assembly_line_casing_uv", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_component_assembly_line_casing_zpm", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_component_assembly_line_casing_zpm"))))),
                        "type", "research"))
                .research("1x_gtlcore_component_assembly_line_casing_zpm", "{Count:1b,id:\"gtlcore:component_assembly_line_casing_zpm\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 1024000, 491520, 256)
                .save(sink);
        recipe(type, "gtlcore:component_assembly_line_casing_uhv", 600)
                .itemsIn(item("gtceu:mithril_frame", 1),
                        item("gtceu:double_mithril_plate", 24),
                        item("gtceu:uhv_field_generator", 4),
                        item("gtceu:uhv_electric_pump", 6),
                        item("gtceu:uhv_robot_arm", 8),
                        item("gtceu:uhv_sensor", 10),
                        item("gtceu:uhv_conveyor_module", 16),
                        item("gtceu:orichalcum_gear", 4),
                        item("gtceu:small_orichalcum_gear", 16),
                        item("gtceu:ruthenium_trinium_americium_neutronate_octal_wire", 4),
                        tag("gtceu:circuits/uhv", 8),
                        tag("gtceu:circuits/uv", 16))
                .fluidsIn(fluid("gtceu:indalloy_140", 5184),
                        fluid("gtceu:tairitsu", 2592),
                        fluid("gtceu:titansteel", 1296),
                        fluid("gtceu:lubricant", 7000))
                .itemsOut(item("gtlcore:component_assembly_line_casing_uhv", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_component_assembly_line_casing_uv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_component_assembly_line_casing_uv"))))),
                        "type", "research"))
                .research("1x_gtlcore_component_assembly_line_casing_uv", "{Count:1b,id:\"gtlcore:component_assembly_line_casing_uv\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 1536000, 1966080, 384)
                .save(sink);
        recipe(type, "gtlcore:component_assembly_line_casing_uev", 600)
                .itemsIn(item("gtceu:quantanium_frame", 1),
                        item("gtceu:double_echoite_plate", 24),
                        item("gtceu:uev_field_generator", 4),
                        item("gtceu:uev_electric_pump", 6),
                        item("gtceu:uev_robot_arm", 8),
                        item("gtceu:uev_sensor", 10),
                        item("gtceu:uev_conveyor_module", 16),
                        item("gtceu:infuscolium_gear", 4),
                        item("gtceu:small_infuscolium_gear", 16),
                        item("gtceu:enderite_octal_wire", 4),
                        tag("gtceu:circuits/uev", 8),
                        tag("gtceu:circuits/uhv", 16))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 5760),
                        fluid("gtceu:quantum", 2880),
                        fluid("gtceu:adamantine", 1440),
                        fluid("gtceu:lubricant", 8000))
                .itemsOut(item("gtlcore:component_assembly_line_casing_uev", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_component_assembly_line_casing_uhv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_component_assembly_line_casing_uhv"))))),
                        "type", "research"))
                .research("1x_gtlcore_component_assembly_line_casing_uhv", "{Count:1b,id:\"gtlcore:component_assembly_line_casing_uhv\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 2048000, 7864320, 512)
                .save(sink);
        recipe(type, "gtlcore:component_assembly_line_casing_uiv", 600)
                .itemsIn(item("gtceu:vibranium_frame", 1),
                        item("gtceu:double_vibranium_plate", 24),
                        item("gtceu:uiv_field_generator", 4),
                        item("gtceu:uiv_electric_pump", 6),
                        item("gtceu:uiv_robot_arm", 8),
                        item("gtceu:uiv_sensor", 10),
                        item("gtceu:uiv_conveyor_module", 16),
                        item("gtceu:hastelloyx_78_gear", 4),
                        item("gtceu:small_hastelloyx_78_gear", 16),
                        item("gtceu:echoite_octal_wire", 4),
                        tag("gtceu:circuits/uiv", 8),
                        tag("gtceu:circuits/uev", 16))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 6336),
                        fluid("gtceu:naquadriatictaranium", 3168),
                        fluid("gtceu:flerovium", 1584),
                        fluid("gtceu:lubricant", 9000))
                .itemsOut(item("gtlcore:component_assembly_line_casing_uiv", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_component_assembly_line_casing_uev", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_component_assembly_line_casing_uev"))))),
                        "type", "research"))
                .research("1x_gtlcore_component_assembly_line_casing_uev", "{Count:1b,id:\"gtlcore:component_assembly_line_casing_uev\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 4096000, 31457280, 1024)
                .save(sink);
        recipe(type, "gtlcore:component_assembly_line_casing_uxv", 600)
                .itemsIn(item("gtceu:draconium_frame", 1),
                        item("gtceu:double_draconiumawakened_plate", 24),
                        item("gtceu:uxv_field_generator", 4),
                        item("gtceu:uxv_electric_pump", 6),
                        item("gtceu:uxv_robot_arm", 8),
                        item("gtceu:uxv_sensor", 10),
                        item("gtceu:uxv_conveyor_module", 16),
                        item("gtceu:vibramantium_gear", 4),
                        item("gtceu:small_vibramantium_gear", 16),
                        item("gtceu:legendarium_octal_wire", 4),
                        tag("gtceu:circuits/uxv", 8),
                        tag("gtceu:circuits/uiv", 16))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 6912),
                        fluid("gtceu:crystalmatrix", 3456),
                        fluid("gtceu:quantumchromodynamically_confined_matter", 1782),
                        fluid("gtceu:lubricant", 10000))
                .itemsOut(item("gtlcore:component_assembly_line_casing_uxv", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_component_assembly_line_casing_uiv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_component_assembly_line_casing_uiv"))))),
                        "type", "research"))
                .research("1x_gtlcore_component_assembly_line_casing_uiv", "{Count:1b,id:\"gtlcore:component_assembly_line_casing_uiv\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 8192000, 125829120, 2048)
                .save(sink);
        recipe(type, "gtlcore:component_assembly_line_casing_opv", 600)
                .itemsIn(item("gtceu:infinity_frame", 1),
                        item("gtceu:double_hypogen_plate", 24),
                        item("gtceu:opv_field_generator", 4),
                        item("gtceu:opv_electric_pump", 6),
                        item("gtceu:opv_robot_arm", 8),
                        item("gtceu:opv_sensor", 10),
                        item("gtceu:opv_conveyor_module", 16),
                        item("gtceu:celestialtungsten_gear", 12),
                        item("gtceu:astraltitanium_gear", 24),
                        item("gtceu:draconiumawakened_octal_wire", 4),
                        tag("gtceu:circuits/opv", 8),
                        tag("gtceu:circuits/uxv", 16))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 7488),
                        fluid("gtceu:white_dwarf_mtter", 3744),
                        fluid("gtceu:chaos", 1872),
                        fluid("gtceu:lubricant", 20000))
                .itemsOut(item("gtlcore:component_assembly_line_casing_opv", 1))
                .eu(503316480)
                .data("euTier", 13)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_component_assembly_line_casing_uxv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_component_assembly_line_casing_uxv"))))),
                        "type", "research"))
                .research("1x_gtlcore_component_assembly_line_casing_uxv", "{Count:1b,id:\"gtlcore:component_assembly_line_casing_uxv\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 32768000, 503316480, 8192)
                .save(sink);
        recipe(type, "gtlcore:component_assembly_line_casing_max", 600)
                .itemsIn(item("gtceu:eternity_frame", 1),
                        item("gtceu:double_transcendentmetal_plate", 24),
                        item("gtlcore:max_field_generator", 4),
                        item("gtlcore:max_electric_pump", 6),
                        item("gtlcore:max_robot_arm", 8),
                        item("gtlcore:max_sensor", 10),
                        item("gtlcore:max_conveyor_module", 16),
                        item("gtceu:transcendentmetal_gear", 8),
                        item("gtceu:hypogen_octal_wire", 4),
                        tag("gtceu:circuits/max", 8),
                        tag("gtceu:circuits/opv", 16))
                .fluidsIn(fluid("gtceu:spacetime", 9216),
                        fluid("gtceu:black_dwarf_mtter", 4608),
                        fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 1872),
                        fluid("gtceu:lubricant", 30000))
                .itemsOut(item("gtlcore:component_assembly_line_casing_max", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_component_assembly_line_casing_opv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_component_assembly_line_casing_opv"))))),
                        "type", "research"))
                .research("1x_gtlcore_component_assembly_line_casing_opv", "{Count:1b,id:\"gtlcore:component_assembly_line_casing_opv\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 65536000, 2013265920, 16384)
                .save(sink);
    }

    private static void part7(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:assembly_line");
        recipe(type, "gtceu:component_assembly_line", 4200)
                .itemsIn(item("gtceu:advanced_assembly_line", 16),
                        item("gtceu:assembly_line_casing", 16),
                        item("gtlcore:advanced_assembly_line_unit", 32),
                        item("gtceu:uv_robot_arm", 16),
                        item("gtceu:uv_conveyor_module", 32),
                        item("gtceu:uhv_electric_motor", 32),
                        item("gtceu:polybenzimidazole_huge_fluid_pipe", 16),
                        item("gtceu:double_mithril_plate", 64),
                        item("gtceu:uhv_fluid_solidifier", 16),
                        tag("gtceu:circuits/uev", 16),
                        tag("gtceu:circuits/uhv", 20),
                        tag("gtceu:circuits/uv", 24))
                .fluidsIn(fluid("gtceu:indalloy_140", 1296),
                        fluid("gtceu:soldering_alloy", 1728),
                        fluid("gtceu:naquadria", 2304),
                        fluid("gtceu:lubricant", 16000))
                .itemsOut(item("gtceu:component_assembly_line", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_component_assembly_line_casing_ev", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_component_assembly_line_casing_ev"))))),
                        "type", "research"))
                .research("1x_gtlcore_component_assembly_line_casing_ev", "{Count:1b,id:\"gtlcore:component_assembly_line_casing_ev\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 2048000, 1966080, 512)
                .save(sink);
        recipe(type, "gtceu:isa_mill", 2400)
                .itemsIn(item("gtceu:luv_machine_hull", 1),
                        item("kubejs:inconel_625_gearbox", 2),
                        item("gtceu:double_inconel_625_plate", 8),
                        tag("gtceu:circuits/luv", 8),
                        item("gtceu:luv_conveyor_module", 4),
                        item("gtceu:inconel_792_gear", 4),
                        item("gtceu:small_inconel_625_gear", 16),
                        item("gtceu:tantalloy_61_screw", 32),
                        item("gtceu:titanium_plate", 8),
                        item("gtceu:niobium_titanium_quadruple_cable", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 5760), fluid("gtceu:lubricant", 6000), fluid("gtceu:zeron_100", 1152))
                .itemsOut(item("gtceu:isa_mill", 1))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_iv_macerator", "dataItem",
                                object("id", "gtceu:data_orb", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_iv_macerator"))))),
                        "type", "research"))
                .research("1x_gtceu_iv_macerator", "{Count:1b,id:\"gtceu:iv_macerator\"}", "{Count:1b,id:\"gtceu:data_orb\"}", 384000, 7680, 96)
                .save(sink);
        recipe(type, "gtceu:flotation_cell_regulator", 2400)
                .itemsIn(item("gtceu:luv_machine_hull", 1),
                        item("kubejs:flotation_cell", 2),
                        item("gtceu:double_hastelloy_n_75_plate", 8),
                        item("gtceu:double_incoloy_ma_956_plate", 8),
                        tag("gtceu:circuits/luv", 8),
                        item("gtceu:luv_electric_pump", 2),
                        item("gtceu:stellite_gear", 4),
                        item("gtceu:small_hastelloy_n_75_gear", 16),
                        item("gtceu:tungsten_steel_foil", 32),
                        item("gtceu:vanadium_gallium_quadruple_cable", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 5760), fluid("gtceu:lubricant", 6000), fluid("gtceu:watertight_steel", 1152))
                .itemsOut(item("gtceu:flotation_cell_regulator", 1))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_iv_ore_washer", "dataItem",
                                object("id", "gtceu:data_orb", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_iv_ore_washer"))))),
                        "type", "research"))
                .research("1x_gtceu_iv_ore_washer", "{Count:1b,id:\"gtceu:iv_ore_washer\"}", "{Count:1b,id:\"gtceu:data_orb\"}", 384000, 7680, 96)
                .save(sink);
        recipe(type, "gtceu:uhv_fusion_reactor", 1000)
                .itemsIn(item("gtlcore:advanced_fusion_coil", 1),
                        tag("gtceu:circuits/uev", 4),
                        item("gtceu:gravi_star", 1),
                        item("gtceu:double_orichalcum_plate", 1),
                        item("gtceu:uv_field_generator", 2),
                        item("kubejs:nm_chip", 64),
                        item("gtceu:ruthenium_trinium_americium_neutronate_single_wire", 32))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1152), fluid("gtceu:europium", 1152))
                .itemsOut(item("gtceu:uhv_fusion_reactor", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uv_fusion_reactor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uv_fusion_reactor"))))),
                        "type", "research"))
                .research("1x_gtceu_uv_fusion_reactor", "{Count:1b,id:\"gtceu:uv_fusion_reactor\"}", "{Count:1b,id:\"gtceu:data_module\"}", 960000,
                        1966080, 240)
                .save(sink);
        recipe(type, "gtceu:uev_fusion_reactor", 1000)
                .itemsIn(item("gtlcore:fusion_coil_mk2", 1),
                        tag("gtceu:circuits/uiv", 4),
                        item("kubejs:unstable_star", 1),
                        item("gtceu:double_seaborgium_plate", 1),
                        item("gtceu:uhv_field_generator", 2),
                        item("kubejs:nm_chip", 64),
                        item("kubejs:nm_chip", 64),
                        item("gtceu:enderite_single_wire", 32))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1152), fluid("gtceu:mithril", 1152))
                .itemsOut(item("gtceu:uev_fusion_reactor", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_uhv_fusion_reactor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_uhv_fusion_reactor"))))),
                        "type", "research"))
                .research("1x_gtceu_uhv_fusion_reactor", "{Count:1b,id:\"gtceu:uhv_fusion_reactor\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        2400000, 7864320, 600)
                .save(sink);
        recipe(type, "gtceu:mega_distillery", 800)
                .itemsIn(item("gtceu:distillation_tower", 16),
                        item("gtceu:evaporation_plant", 16),
                        item("gtceu:tungsten_steel_huge_fluid_pipe", 8),
                        item("gtceu:uhv_electric_pump", 16),
                        item("gtceu:uev_sensor", 4),
                        tag("gtceu:circuits/uiv", 4),
                        item("gtceu:annealed_copper_hex_wire", 32),
                        item("gtceu:watertight_steel_plate", 32))
                .fluidsIn(fluid("gtceu:soldering_alloy", 1152),
                        fluid("gtceu:indalloy_140", 1152),
                        fluid("gtceu:stainless_steel", 2304),
                        fluid("gtceu:polyvinyl_chloride", 2880))
                .itemsOut(item("gtceu:mega_distillery", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_large_distillery", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtceu_large_distillery"))))),
                        "type", "research"))
                .research("1x_gtceu_large_distillery", "{Count:1b,id:\"gtceu:large_distillery\"}", "{Count:1b,id:\"gtceu:data_module\"}", 2400000,
                        1966080, 600)
                .save(sink);
        recipe(type, "gtceu:nano_core", 800)
                .itemsIn(item("gtceu:opv_buffer", 16),
                        item("gtceu:cosmicneutronium_nanoswarm", 16),
                        item("gtceu:suprachronal_assembly_line", 16),
                        item("gtlcore:component_assembly_line_casing_opv", 8),
                        tag("gtceu:circuits/opv", 32),
                        item("gtceu:cosmicneutronium_plate", 16))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 4608),
                        fluid("gtceu:indalloy_140", 4608),
                        fluid("gtceu:naquadria", 4608),
                        fluid("gtceu:hastelloyk_243", 4608))
                .itemsOut(item("gtceu:nano_core", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_nano_forge_3", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id", "1x_gtceu_nano_forge_3"))))),
                        "type", "research"))
                .research("1x_gtceu_nano_forge_3", "{Count:1b,id:\"gtceu:nano_forge_3\"}", "{Count:1b,id:\"gtceu:data_module\"}", 4800000,
                        503316480, 1200)
                .save(sink);
        recipe(type, "gtlcore:max_storage", 400)
                .itemsIn(item("ae2:crafting_unit", 1),
                        item("gtlcore:cell_component_256m", 16),
                        item("gtceu:data_bank", 1),
                        item("gtceu:data_orb", 16),
                        tag("gtceu:circuits/uhv", 4),
                        item("gtceu:double_red_steel_plate", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 576), fluid("gtceu:pcb_coolant", 2000))
                .itemsOut(item("gtlcore:max_storage", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_256m_storage", "dataItem",
                                object("id", "gtceu:data_stick", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_256m_storage"))))),
                        "type", "research"))
                .research("1x_gtlcore_256m_storage", "{Count:1b,id:\"gtlcore:256m_storage\"}", "{Count:1b,id:\"gtceu:data_stick\"}", 1200, 30720, 0)
                .save(sink);
        recipe(type, "gtlcore:infinite_cell_component", 2400)
                .itemsIn(item("gtlcore:max_storage", 16),
                        item("gtceu:data_bank", 1),
                        item("gtceu:data_module", 16),
                        item("ae2:creative_energy_cell", 64),
                        tag("gtceu:circuits/uev", 64),
                        item("gtceu:ruthenium_trinium_americium_neutronate_hex_wire", 64),
                        item("gtceu:double_neutronium_plate", 4))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 20000), fluid("gtceu:tairitsu", 20000), fluid("gtceu:pcb_coolant", 100000))
                .itemsOut(item("gtlcore:infinite_cell_component", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_cell_component_256m", "dataItem",
                                object("id", "gtceu:data_orb", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_gtlcore_cell_component_256m"))))),
                        "type", "research"))
                .research("1x_gtlcore_cell_component_256m", "{Count:1b,id:\"gtlcore:cell_component_256m\"}", "{Count:1b,id:\"gtceu:data_orb\"}",
                        2400, 491520, 0)
                .save(sink);
        recipe(type, "ad_astra_rocketed:tier_7_rocket", 2400)
                .itemsIn(item("ad_astra:rocket_nose_cone", 1),
                        item("gtceu:zpm_field_generator", 1),
                        tag("gtceu:circuits/uv", 16),
                        item("gtceu:zpm_emitter", 4),
                        item("gtceu:zpm_fluid_regulator", 4),
                        item("ad_astra:calorite_tank", 4),
                        item("ad_astra:calorite_engine", 1),
                        item("ad_astra:ostrum_block", 8),
                        item("gtceu:fall_king_block", 32),
                        item("ad_astra:calorite_plate", 64),
                        item("ad_astra:rocket_fin", 4))
                .fluidsIn(fluid("gtceu:soldering_alloy", 5760),
                        fluid("gtceu:lubricant", 4000),
                        fluid("gtceu:pcb_coolant", 4000),
                        fluid("gtceu:indium_tin_barium_titanium_cuprate", 1296))
                .itemsOut(item("ad_astra_rocketed:tier_7_rocket", 1))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("research",
                        array(object("researchId", "1x_ad_astra_rocketed_tier_6_rocket", "dataItem",
                                object("id", "gtceu:data_orb", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:assembly_line", "research_id",
                                                "1x_ad_astra_rocketed_tier_6_rocket"))))),
                        "type", "research"))
                .research("1x_ad_astra_rocketed_tier_6_rocket", "{Count:1b,id:\"ad_astra_rocketed:tier_6_rocket\"}",
                        "{Count:1b,id:\"gtceu:data_orb\"}", 192000, 122880, 48)
                .save(sink);
    }
}
