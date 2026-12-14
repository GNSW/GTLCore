package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2SuprachronalAssemblyLineRecipes {

    private C2SuprachronalAssemblyLineRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:suprachronal_assembly_line");
        recipe(type, "kubejs:create_ultimate_battery", 8000)
                .itemsIn(item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_frame", 1),
                        item("kubejs:suprachronal_mainframe_complex", 4),
                        item("gtlcore:mega_max_battery", 16),
                        item("gtlcore:max_field_generator", 16),
                        item("kubejs:fm_wafer", 64),
                        item("kubejs:fm_wafer", 64),
                        item("kubejs:fm_wafer", 64),
                        item("kubejs:fm_wafer", 64),
                        item("kubejs:fm_wafer", 64),
                        item("kubejs:fm_wafer", 64),
                        item("kubejs:fm_wafer", 64),
                        item("kubejs:fm_wafer", 64),
                        item("gtceu:infinity_hex_wire", 16),
                        item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_foil", 64),
                        item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_plate", 32),
                        item("gtceu:double_cosmic_plate", 32))
                .fluidsIn(fluid("gtceu:infinity", 1000),
                        fluid("gtceu:spacetime", 1000),
                        fluid("gtceu:eternity", 1000),
                        fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 1000))
                .itemsOut(item("kubejs:create_ultimate_battery", 1))
                .eu(32212254720L)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_gtlcore_mega_max_battery", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_gtlcore_mega_max_battery"))))),
                        "type", "research"))
                .research("1x_gtlcore_mega_max_battery", "{Count:1b,id:\"gtlcore:mega_max_battery\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        65536000, 2013265920, 16384)
                .save(sink);
        recipe(type, "kubejs:suprachronal_ulv", 2)
                .itemsIn(catalyst(item("kubejs:hyperdimensional_drone", 1)), item("kubejs:timepiece", 1), catalyst(circuit(1)))
                .fluidsIn(fluid("gtceu:spacetime", 1),
                        fluid("gtceu:raw_star_matter_plasma", 10),
                        fluid("gtceu:uu_matter", 100),
                        fluid("gtceu:periodicium", 100))
                .itemsOut(item("kubejs:suprachronal_ulv", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_supracausal_mainframe", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_kubejs_supracausal_mainframe"))))),
                        "type", "research"))
                .research("1x_kubejs_supracausal_mainframe", "{Count:1b,id:\"kubejs:supracausal_mainframe\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 32768000, 2013265920, 8192)
                .save(sink);
        recipe(type, "kubejs:suprachronal_lv", 4)
                .itemsIn(catalyst(item("kubejs:hyperdimensional_drone", 1)), item("kubejs:timepiece", 1), catalyst(circuit(2)))
                .fluidsIn(fluid("gtceu:spacetime", 2),
                        fluid("gtceu:raw_star_matter_plasma", 20),
                        fluid("gtceu:uu_matter", 200),
                        fluid("gtceu:periodicium", 200))
                .itemsOut(item("kubejs:suprachronal_lv", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_suprachronal_ulv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_kubejs_suprachronal_ulv"))))),
                        "type", "research"))
                .research("1x_kubejs_suprachronal_ulv", "{Count:1b,id:\"kubejs:suprachronal_ulv\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        32768000, 2013265920, 8192)
                .save(sink);
        recipe(type, "kubejs:suprachronal_mv", 6)
                .itemsIn(catalyst(item("kubejs:hyperdimensional_drone", 1)), item("kubejs:timepiece", 1), catalyst(circuit(3)))
                .fluidsIn(fluid("gtceu:spacetime", 3),
                        fluid("gtceu:raw_star_matter_plasma", 30),
                        fluid("gtceu:uu_matter", 300),
                        fluid("gtceu:periodicium", 300))
                .itemsOut(item("kubejs:suprachronal_mv", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_suprachronal_lv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_kubejs_suprachronal_lv"))))),
                        "type", "research"))
                .research("1x_kubejs_suprachronal_lv", "{Count:1b,id:\"kubejs:suprachronal_lv\"}", "{Count:1b,id:\"gtceu:data_module\"}", 32768000,
                        2013265920, 8192)
                .save(sink);
        recipe(type, "kubejs:suprachronal_hv", 8)
                .itemsIn(catalyst(item("kubejs:hyperdimensional_drone", 1)), item("kubejs:timepiece", 1), catalyst(circuit(4)))
                .fluidsIn(fluid("gtceu:spacetime", 4),
                        fluid("gtceu:raw_star_matter_plasma", 40),
                        fluid("gtceu:uu_matter", 400),
                        fluid("gtceu:periodicium", 400))
                .itemsOut(item("kubejs:suprachronal_hv", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_suprachronal_mv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_kubejs_suprachronal_mv"))))),
                        "type", "research"))
                .research("1x_kubejs_suprachronal_mv", "{Count:1b,id:\"kubejs:suprachronal_mv\"}", "{Count:1b,id:\"gtceu:data_module\"}", 32768000,
                        2013265920, 8192)
                .save(sink);
        recipe(type, "kubejs:suprachronal_ev", 10)
                .itemsIn(catalyst(item("kubejs:hyperdimensional_drone", 1)), item("kubejs:timepiece", 1), catalyst(circuit(5)))
                .fluidsIn(fluid("gtceu:spacetime", 5),
                        fluid("gtceu:raw_star_matter_plasma", 50),
                        fluid("gtceu:uu_matter", 500),
                        fluid("gtceu:periodicium", 500))
                .itemsOut(item("kubejs:suprachronal_ev", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_suprachronal_hv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_kubejs_suprachronal_hv"))))),
                        "type", "research"))
                .research("1x_kubejs_suprachronal_hv", "{Count:1b,id:\"kubejs:suprachronal_hv\"}", "{Count:1b,id:\"gtceu:data_module\"}", 32768000,
                        2013265920, 8192)
                .save(sink);
        recipe(type, "kubejs:suprachronal_iv", 12)
                .itemsIn(catalyst(item("kubejs:hyperdimensional_drone", 1)), item("kubejs:timepiece", 1), catalyst(circuit(6)))
                .fluidsIn(fluid("gtceu:spacetime", 6),
                        fluid("gtceu:raw_star_matter_plasma", 60),
                        fluid("gtceu:uu_matter", 600),
                        fluid("gtceu:periodicium", 600))
                .itemsOut(item("kubejs:suprachronal_iv", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_suprachronal_ev", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_kubejs_suprachronal_ev"))))),
                        "type", "research"))
                .research("1x_kubejs_suprachronal_ev", "{Count:1b,id:\"kubejs:suprachronal_ev\"}", "{Count:1b,id:\"gtceu:data_module\"}", 32768000,
                        2013265920, 8192)
                .save(sink);
        recipe(type, "kubejs:suprachronal_luv", 14)
                .itemsIn(catalyst(item("kubejs:hyperdimensional_drone", 1)), item("kubejs:timepiece", 1), catalyst(circuit(7)))
                .fluidsIn(fluid("gtceu:spacetime", 7),
                        fluid("gtceu:raw_star_matter_plasma", 70),
                        fluid("gtceu:uu_matter", 700),
                        fluid("gtceu:periodicium", 700))
                .itemsOut(item("kubejs:suprachronal_luv", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_suprachronal_iv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_kubejs_suprachronal_iv"))))),
                        "type", "research"))
                .research("1x_kubejs_suprachronal_iv", "{Count:1b,id:\"kubejs:suprachronal_iv\"}", "{Count:1b,id:\"gtceu:data_module\"}", 32768000,
                        2013265920, 8192)
                .save(sink);
        recipe(type, "kubejs:suprachronal_zpm", 16)
                .itemsIn(catalyst(item("kubejs:hyperdimensional_drone", 1)), item("kubejs:timepiece", 1), catalyst(circuit(8)))
                .fluidsIn(fluid("gtceu:spacetime", 8),
                        fluid("gtceu:raw_star_matter_plasma", 80),
                        fluid("gtceu:uu_matter", 800),
                        fluid("gtceu:periodicium", 800))
                .itemsOut(item("kubejs:suprachronal_zpm", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_suprachronal_luv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_kubejs_suprachronal_luv"))))),
                        "type", "research"))
                .research("1x_kubejs_suprachronal_luv", "{Count:1b,id:\"kubejs:suprachronal_luv\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        32768000, 2013265920, 8192)
                .save(sink);
        recipe(type, "kubejs:suprachronal_uv", 18)
                .itemsIn(catalyst(item("kubejs:hyperdimensional_drone", 1)), item("kubejs:timepiece", 1), catalyst(circuit(9)))
                .fluidsIn(fluid("gtceu:spacetime", 9),
                        fluid("gtceu:raw_star_matter_plasma", 90),
                        fluid("gtceu:uu_matter", 900),
                        fluid("gtceu:periodicium", 900))
                .itemsOut(item("kubejs:suprachronal_uv", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_suprachronal_zpm", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_kubejs_suprachronal_zpm"))))),
                        "type", "research"))
                .research("1x_kubejs_suprachronal_zpm", "{Count:1b,id:\"kubejs:suprachronal_zpm\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        32768000, 2013265920, 8192)
                .save(sink);
        recipe(type, "kubejs:suprachronal_uhv", 20)
                .itemsIn(catalyst(item("kubejs:hyperdimensional_drone", 1)), item("kubejs:timepiece", 1), catalyst(circuit(10)))
                .fluidsIn(fluid("gtceu:spacetime", 10),
                        fluid("gtceu:raw_star_matter_plasma", 100),
                        fluid("gtceu:uu_matter", 1000),
                        fluid("gtceu:periodicium", 1000))
                .itemsOut(item("kubejs:suprachronal_uhv", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_suprachronal_uv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_kubejs_suprachronal_uv"))))),
                        "type", "research"))
                .research("1x_kubejs_suprachronal_uv", "{Count:1b,id:\"kubejs:suprachronal_uv\"}", "{Count:1b,id:\"gtceu:data_module\"}", 32768000,
                        2013265920, 8192)
                .save(sink);
        recipe(type, "kubejs:suprachronal_uev", 22)
                .itemsIn(catalyst(item("kubejs:hyperdimensional_drone", 1)), item("kubejs:timepiece", 1), catalyst(circuit(11)))
                .fluidsIn(fluid("gtceu:spacetime", 11),
                        fluid("gtceu:raw_star_matter_plasma", 110),
                        fluid("gtceu:uu_matter", 1100),
                        fluid("gtceu:periodicium", 1100))
                .itemsOut(item("kubejs:suprachronal_uev", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_suprachronal_uhv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_kubejs_suprachronal_uhv"))))),
                        "type", "research"))
                .research("1x_kubejs_suprachronal_uhv", "{Count:1b,id:\"kubejs:suprachronal_uhv\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        32768000, 2013265920, 8192)
                .save(sink);
        recipe(type, "kubejs:suprachronal_uiv", 24)
                .itemsIn(catalyst(item("kubejs:hyperdimensional_drone", 1)), item("kubejs:timepiece", 1), catalyst(circuit(12)))
                .fluidsIn(fluid("gtceu:spacetime", 12),
                        fluid("gtceu:raw_star_matter_plasma", 120),
                        fluid("gtceu:uu_matter", 1200),
                        fluid("gtceu:periodicium", 1200))
                .itemsOut(item("kubejs:suprachronal_uiv", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_suprachronal_uev", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_kubejs_suprachronal_uev"))))),
                        "type", "research"))
                .research("1x_kubejs_suprachronal_uev", "{Count:1b,id:\"kubejs:suprachronal_uev\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        32768000, 2013265920, 8192)
                .save(sink);
        recipe(type, "kubejs:suprachronal_uxv", 26)
                .itemsIn(catalyst(item("kubejs:hyperdimensional_drone", 1)), item("kubejs:timepiece", 1), catalyst(circuit(13)))
                .fluidsIn(fluid("gtceu:spacetime", 13),
                        fluid("gtceu:raw_star_matter_plasma", 130),
                        fluid("gtceu:uu_matter", 1300),
                        fluid("gtceu:periodicium", 1300))
                .itemsOut(item("kubejs:suprachronal_uxv", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_suprachronal_uiv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_kubejs_suprachronal_uiv"))))),
                        "type", "research"))
                .research("1x_kubejs_suprachronal_uiv", "{Count:1b,id:\"kubejs:suprachronal_uiv\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        32768000, 2013265920, 8192)
                .save(sink);
        recipe(type, "kubejs:suprachronal_opv", 28)
                .itemsIn(catalyst(item("kubejs:hyperdimensional_drone", 1)), item("kubejs:timepiece", 1), catalyst(circuit(14)))
                .fluidsIn(fluid("gtceu:spacetime", 14),
                        fluid("gtceu:raw_star_matter_plasma", 140),
                        fluid("gtceu:uu_matter", 1400),
                        fluid("gtceu:periodicium", 1400))
                .itemsOut(item("kubejs:suprachronal_opv", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_suprachronal_uxv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_kubejs_suprachronal_uxv"))))),
                        "type", "research"))
                .research("1x_kubejs_suprachronal_uxv", "{Count:1b,id:\"kubejs:suprachronal_uxv\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        32768000, 2013265920, 8192)
                .save(sink);
        recipe(type, "kubejs:suprachronal_max", 30)
                .itemsIn(catalyst(item("kubejs:hyperdimensional_drone", 1)), item("kubejs:timepiece", 1), catalyst(circuit(15)))
                .fluidsIn(fluid("gtceu:spacetime", 15),
                        fluid("gtceu:raw_star_matter_plasma", 150),
                        fluid("gtceu:uu_matter", 1500),
                        fluid("gtceu:periodicium", 1500))
                .itemsOut(item("kubejs:suprachronal_max", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_suprachronal_opv", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_kubejs_suprachronal_opv"))))),
                        "type", "research"))
                .research("1x_kubejs_suprachronal_opv", "{Count:1b,id:\"kubejs:suprachronal_opv\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        32768000, 2013265920, 8192)
                .save(sink);
        recipe(type, "gtlcore:max_electric_motor", 1200)
                .itemsIn(item("gtceu:long_magmatter_rod", 1),
                        item("gtceu:long_transcendentmetal_rod", 8),
                        item("gtceu:transcendentmetal_ring", 8),
                        item("gtceu:transcendentmetal_round", 16),
                        item("gtceu:fine_black_dwarf_mtter_wire", 64),
                        item("gtceu:fine_black_dwarf_mtter_wire", 64),
                        item("gtceu:fine_white_dwarf_mtter_wire", 64),
                        item("gtceu:fine_white_dwarf_mtter_wire", 64),
                        item("gtceu:cosmicneutronium_single_cable", 16))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 16000),
                        fluid("gtceu:soldering_alloy", 32000),
                        fluid("gtceu:lubricant", 64000),
                        fluid("gtceu:infinity", 576))
                .itemsOut(item("gtlcore:max_electric_motor", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_opv_electric_motor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_gtceu_opv_electric_motor"))))),
                        "type", "research"))
                .research("1x_gtceu_opv_electric_motor", "{Count:1b,id:\"gtceu:opv_electric_motor\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        16384000, 2013265920, 4096)
                .save(sink);
        recipe(type, "gtlcore:max_electric_pump", 1200)
                .itemsIn(item("gtlcore:max_electric_motor", 1),
                        item("gtceu:neutronium_small_fluid_pipe", 64),
                        item("gtceu:transcendentmetal_plate", 4),
                        item("gtceu:transcendentmetal_screw", 16),
                        item("gtceu:double_black_dwarf_mtter_plate", 4),
                        item("gtceu:double_white_dwarf_mtter_plate", 4),
                        item("gtceu:transcendentmetal_rotor", 1),
                        item("gtceu:cosmicneutronium_single_cable", 16))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 18432),
                        fluid("gtceu:soldering_alloy", 36864),
                        fluid("gtceu:lubricant", 64000),
                        fluid("gtceu:infinity", 576))
                .itemsOut(item("gtlcore:max_electric_pump", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_opv_electric_pump", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_gtceu_opv_electric_pump"))))),
                        "type", "research"))
                .research("1x_gtceu_opv_electric_pump", "{Count:1b,id:\"gtceu:opv_electric_pump\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        16384000, 2013265920, 4096)
                .save(sink);
        recipe(type, "gtlcore:max_conveyor_module", 1200)
                .itemsIn(item("gtlcore:max_electric_motor", 2),
                        item("gtceu:transcendentmetal_plate", 4),
                        item("gtceu:transcendentmetal_ring", 8),
                        item("gtceu:transcendentmetal_round", 32),
                        item("gtceu:transcendentmetal_screw", 8),
                        item("gtceu:white_dwarf_mtter_plate", 8),
                        item("gtceu:black_dwarf_mtter_plate", 8),
                        item("gtceu:cosmicneutronium_single_cable", 16))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 18432),
                        fluid("gtceu:lubricant", 64000),
                        fluid("gtceu:styrene_butadiene_rubber", 40320),
                        fluid("gtceu:infinity", 576))
                .itemsOut(item("gtlcore:max_conveyor_module", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_opv_conveyor_module", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_gtceu_opv_conveyor_module"))))),
                        "type", "research"))
                .research("1x_gtceu_opv_conveyor_module", "{Count:1b,id:\"gtceu:opv_conveyor_module\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        16384000, 2013265920, 4096)
                .save(sink);
        recipe(type, "gtlcore:max_electric_piston", 1200)
                .itemsIn(item("gtlcore:max_electric_motor", 1),
                        item("gtceu:transcendentmetal_plate", 8),
                        item("gtceu:transcendentmetal_ring", 8),
                        item("gtceu:transcendentmetal_round", 32),
                        item("gtceu:transcendentmetal_rod", 8),
                        item("gtceu:transcendentmetal_gear", 2),
                        item("gtceu:small_transcendentmetal_gear", 4),
                        item("gtceu:cosmicneutronium_single_cable", 16))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 18432),
                        fluid("gtceu:soldering_alloy", 36864),
                        fluid("gtceu:lubricant", 64000),
                        fluid("gtceu:infinity", 576))
                .itemsOut(item("gtlcore:max_electric_piston", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_opv_electric_piston", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_gtceu_opv_electric_piston"))))),
                        "type", "research"))
                .research("1x_gtceu_opv_electric_piston", "{Count:1b,id:\"gtceu:opv_electric_piston\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        16384000, 2013265920, 4096)
                .save(sink);
        recipe(type, "gtlcore:max_robot_arm", 1200)
                .itemsIn(item("gtceu:long_transcendentmetal_rod", 8),
                        item("gtceu:transcendentmetal_gear", 2),
                        item("gtceu:small_transcendentmetal_gear", 6),
                        item("gtlcore:max_electric_motor", 4),
                        item("gtlcore:max_electric_piston", 1),
                        tag("gtceu:circuits/max", 1),
                        tag("gtceu:circuits/opv", 2),
                        tag("gtceu:circuits/uxv", 4),
                        item("gtceu:cosmicneutronium_single_cable", 16))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 18432),
                        fluid("gtceu:soldering_alloy", 36864),
                        fluid("gtceu:lubricant", 64000),
                        fluid("gtceu:infinity", 576))
                .itemsOut(item("gtlcore:max_robot_arm", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_opv_robot_arm", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_gtceu_opv_robot_arm"))))),
                        "type", "research"))
                .research("1x_gtceu_opv_robot_arm", "{Count:1b,id:\"gtceu:opv_robot_arm\"}", "{Count:1b,id:\"gtceu:data_module\"}", 16384000,
                        2013265920, 4096)
                .save(sink);
        recipe(type, "gtlcore:max_emitter", 1200)
                .itemsIn(item("gtceu:infinity_frame", 1),
                        item("gtlcore:max_electric_motor", 1),
                        item("gtceu:long_transcendentmetal_rod", 8),
                        item("kubejs:nuclear_star", 4),
                        tag("gtceu:circuits/max", 2),
                        item("gtceu:white_dwarf_mtter_foil", 64),
                        item("gtceu:black_dwarf_mtter_foil", 64),
                        item("gtceu:shirabon_foil", 64),
                        item("gtceu:cosmic_foil", 64),
                        item("gtceu:cosmicneutronium_single_cable", 32))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 36864), fluid("gtceu:soldering_alloy", 73728), fluid("gtceu:infinity", 576))
                .itemsOut(item("gtlcore:max_emitter", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_opv_emitter", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_gtceu_opv_emitter"))))),
                        "type", "research"))
                .research("1x_gtceu_opv_emitter", "{Count:1b,id:\"gtceu:opv_emitter\"}", "{Count:1b,id:\"gtceu:data_module\"}", 24456000,
                        2013265920, 6114)
                .save(sink);
        recipe(type, "gtlcore:max_sensor", 1200)
                .itemsIn(item("gtceu:infinity_frame", 1),
                        item("gtlcore:max_electric_motor", 1),
                        item("gtceu:transcendentmetal_plate", 8),
                        item("kubejs:nuclear_star", 4),
                        tag("gtceu:circuits/max", 2),
                        item("gtceu:white_dwarf_mtter_foil", 64),
                        item("gtceu:black_dwarf_mtter_foil", 64),
                        item("gtceu:shirabon_foil", 64),
                        item("gtceu:cosmic_foil", 64),
                        item("gtceu:cosmicneutronium_single_cable", 32))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 36864), fluid("gtceu:soldering_alloy", 73728), fluid("gtceu:infinity", 576))
                .itemsOut(item("gtlcore:max_sensor", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_opv_sensor", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_gtceu_opv_sensor"))))),
                        "type", "research"))
                .research("1x_gtceu_opv_sensor", "{Count:1b,id:\"gtceu:opv_sensor\"}", "{Count:1b,id:\"gtceu:data_module\"}", 24456000, 2013265920,
                        6114)
                .save(sink);
        recipe(type, "gtlcore:max_field_generator", 1200)
                .itemsIn(item("gtceu:infinity_frame", 1),
                        item("gtceu:chaos_plate", 12),
                        item("kubejs:nuclear_star", 4),
                        item("gtlcore:max_emitter", 2),
                        tag("gtceu:circuits/max", 2),
                        item("gtceu:fine_white_dwarf_mtter_wire", 64),
                        item("gtceu:fine_black_dwarf_mtter_wire", 64),
                        item("gtceu:fine_shirabon_wire", 64),
                        item("gtceu:fine_cosmic_wire", 64),
                        item("gtceu:cosmicneutronium_single_cable", 32))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 36864), fluid("gtceu:soldering_alloy", 73728), fluid("gtceu:infinity", 576))
                .itemsOut(item("gtlcore:max_field_generator", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .condition(object("research",
                        array(object("researchId", "1x_gtceu_opv_field_generator", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:suprachronal_assembly_line", "research_id",
                                                "1x_gtceu_opv_field_generator"))))),
                        "type", "research"))
                .research("1x_gtceu_opv_field_generator", "{Count:1b,id:\"gtceu:opv_field_generator\"}", "{Count:1b,id:\"gtceu:data_module\"}",
                        24456000, 2013265920, 6114)
                .save(sink);
    }
}
