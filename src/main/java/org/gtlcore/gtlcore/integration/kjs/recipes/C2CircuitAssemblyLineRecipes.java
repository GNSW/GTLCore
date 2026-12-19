package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2CircuitAssemblyLineRecipes {

    private C2CircuitAssemblyLineRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
        part2(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:circuit_assembly_line");
        recipe(type, "kubejs:bioware_assembly1", 400)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk1", 1)),
                        item("kubejs:bioware_printed_circuit_board", 1),
                        item("kubejs:bioware_processor", 2),
                        item("kubejs:smd_capacitor_bioware", 16),
                        item("kubejs:smd_diode_bioware", 16),
                        item("kubejs:smd_resistor_bioware", 16),
                        item("kubejs:smd_transistor_bioware", 16),
                        item("kubejs:smd_inductor_bioware", 16),
                        item("gtceu:fine_naquadah_wire", 16),
                        item("gtceu:ram_chip", 48),
                        item("gtceu:polybenzimidazole_foil", 16),
                        item("gtceu:duranium_plate", 2))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000),
                        fluid("gtceu:americium", 576),
                        fluid("gtceu:polyethylene", 2592),
                        fluid("gtceu:enriched_naquadah", 1296))
                .itemsOut(item("kubejs:bioware_assembly", 2))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "kubejs:bioware_computer1", 400)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk1", 1)),
                        item("kubejs:bioware_printed_circuit_board", 1),
                        item("kubejs:bioware_assembly", 2),
                        item("kubejs:smd_capacitor_bioware", 32),
                        item("kubejs:smd_diode_bioware", 32),
                        item("kubejs:smd_resistor_bioware", 32),
                        item("kubejs:smd_transistor_bioware", 32),
                        item("kubejs:smd_inductor_bioware", 32),
                        item("gtceu:fine_naquadah_wire", 32),
                        item("gtceu:ram_chip", 64),
                        item("gtceu:nor_memory_chip", 32),
                        item("gtceu:uhpic_chip", 2),
                        item("gtceu:polybenzimidazole_foil", 32),
                        item("gtceu:neutronium_plate", 2))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000),
                        fluid("gtceu:darmstadtium", 576),
                        fluid("gtceu:polybenzimidazole", 1296),
                        fluid("gtceu:enriched_naquadah", 1296))
                .itemsOut(item("kubejs:bioware_computer", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "kubejs:bioware_mainframe1", 800)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk1", 1)),
                        item("gtceu:neutronium_frame", 2),
                        item("kubejs:bioware_computer", 2),
                        item("kubejs:smd_capacitor_bioware", 64),
                        item("kubejs:smd_diode_bioware", 64),
                        item("kubejs:smd_resistor_bioware", 64),
                        item("kubejs:smd_transistor_bioware", 64),
                        item("kubejs:smd_inductor_bioware", 64),
                        item("gtceu:ram_chip", 64),
                        item("gtceu:uhpic_chip", 4),
                        item("gtceu:ruthenium_trinium_americium_neutronate_double_wire", 16),
                        item("gtceu:polybenzimidazole_foil", 64),
                        item("gtceu:gravi_star", 1),
                        item("gtceu:mithril_plate", 2))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000),
                        fluid("gtceu:darmstadtium", 1296),
                        fluid("gtceu:polybenzimidazole", 2592),
                        fluid("gtceu:naquadria", 1296))
                .itemsOut(item("kubejs:bioware_mainframe", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "kubejs:bioware_assembly2", 100)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk2", 1)),
                        item("kubejs:bioware_printed_circuit_board", 1),
                        item("kubejs:bioware_processor", 2),
                        item("kubejs:smd_capacitor_bioware", 16),
                        item("kubejs:smd_diode_bioware", 16),
                        item("kubejs:smd_resistor_bioware", 16),
                        item("kubejs:smd_transistor_bioware", 16),
                        item("kubejs:smd_inductor_bioware", 16),
                        item("gtceu:fine_naquadah_wire", 16),
                        item("gtceu:ram_chip", 48),
                        item("gtceu:polybenzimidazole_foil", 16),
                        item("gtceu:duranium_plate", 2))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000),
                        fluid("gtceu:americium", 576),
                        fluid("gtceu:polyethylene", 2592),
                        fluid("gtceu:enriched_naquadah", 1296))
                .itemsOut(item("kubejs:bioware_assembly", 2))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "kubejs:bioware_computer2", 100)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk2", 1)),
                        item("kubejs:bioware_printed_circuit_board", 1),
                        item("kubejs:bioware_assembly", 2),
                        item("kubejs:smd_capacitor_bioware", 32),
                        item("kubejs:smd_diode_bioware", 32),
                        item("kubejs:smd_resistor_bioware", 32),
                        item("kubejs:smd_transistor_bioware", 32),
                        item("kubejs:smd_inductor_bioware", 32),
                        item("gtceu:fine_naquadah_wire", 32),
                        item("gtceu:ram_chip", 64),
                        item("gtceu:nor_memory_chip", 32),
                        item("gtceu:uhpic_chip", 2),
                        item("gtceu:polybenzimidazole_foil", 32),
                        item("gtceu:neutronium_plate", 2))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000),
                        fluid("gtceu:darmstadtium", 576),
                        fluid("gtceu:polybenzimidazole", 1296),
                        fluid("gtceu:enriched_naquadah", 1296))
                .itemsOut(item("kubejs:bioware_computer", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "kubejs:bioware_mainframe2", 200)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk2", 1)),
                        item("gtceu:neutronium_frame", 2),
                        item("kubejs:bioware_computer", 2),
                        item("kubejs:smd_capacitor_bioware", 64),
                        item("kubejs:smd_diode_bioware", 64),
                        item("kubejs:smd_resistor_bioware", 64),
                        item("kubejs:smd_transistor_bioware", 64),
                        item("kubejs:smd_inductor_bioware", 64),
                        item("gtceu:ram_chip", 64),
                        item("gtceu:uhpic_chip", 4),
                        item("gtceu:ruthenium_trinium_americium_neutronate_double_wire", 16),
                        item("gtceu:polybenzimidazole_foil", 64),
                        item("gtceu:gravi_star", 1),
                        item("gtceu:mithril_plate", 2))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000),
                        fluid("gtceu:darmstadtium", 1296),
                        fluid("gtceu:polybenzimidazole", 2592),
                        fluid("gtceu:naquadria", 1296))
                .itemsOut(item("kubejs:bioware_mainframe", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "kubejs:bioware_assembly3", 25)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk3", 1)),
                        item("kubejs:bioware_printed_circuit_board", 1),
                        item("kubejs:bioware_processor", 2),
                        item("kubejs:smd_capacitor_bioware", 16),
                        item("kubejs:smd_diode_bioware", 16),
                        item("kubejs:smd_resistor_bioware", 16),
                        item("kubejs:smd_transistor_bioware", 16),
                        item("kubejs:smd_inductor_bioware", 16),
                        item("gtceu:fine_naquadah_wire", 16),
                        item("gtceu:ram_chip", 48),
                        item("gtceu:polybenzimidazole_foil", 16),
                        item("gtceu:duranium_plate", 2))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000),
                        fluid("gtceu:americium", 576),
                        fluid("gtceu:polyethylene", 2592),
                        fluid("gtceu:enriched_naquadah", 1296))
                .itemsOut(item("kubejs:bioware_assembly", 2))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:bioware_computer3", 25)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk3", 1)),
                        item("kubejs:bioware_printed_circuit_board", 1),
                        item("kubejs:bioware_assembly", 2),
                        item("kubejs:smd_capacitor_bioware", 32),
                        item("kubejs:smd_diode_bioware", 32),
                        item("kubejs:smd_resistor_bioware", 32),
                        item("kubejs:smd_transistor_bioware", 32),
                        item("kubejs:smd_inductor_bioware", 32),
                        item("gtceu:fine_naquadah_wire", 32),
                        item("gtceu:ram_chip", 64),
                        item("gtceu:nor_memory_chip", 32),
                        item("gtceu:uhpic_chip", 2),
                        item("gtceu:polybenzimidazole_foil", 32),
                        item("gtceu:neutronium_plate", 2))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000),
                        fluid("gtceu:darmstadtium", 576),
                        fluid("gtceu:polybenzimidazole", 1296),
                        fluid("gtceu:enriched_naquadah", 1296))
                .itemsOut(item("kubejs:bioware_computer", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:bioware_mainframe3", 50)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk3", 1)),
                        item("gtceu:neutronium_frame", 2),
                        item("kubejs:bioware_computer", 2),
                        item("kubejs:smd_capacitor_bioware", 64),
                        item("kubejs:smd_diode_bioware", 64),
                        item("kubejs:smd_resistor_bioware", 64),
                        item("kubejs:smd_transistor_bioware", 64),
                        item("kubejs:smd_inductor_bioware", 64),
                        item("gtceu:ram_chip", 64),
                        item("gtceu:uhpic_chip", 4),
                        item("gtceu:ruthenium_trinium_americium_neutronate_double_wire", 16),
                        item("gtceu:polybenzimidazole_foil", 64),
                        item("gtceu:gravi_star", 1),
                        item("gtceu:mithril_plate", 2))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000),
                        fluid("gtceu:darmstadtium", 1296),
                        fluid("gtceu:polybenzimidazole", 2592),
                        fluid("gtceu:naquadria", 1296))
                .itemsOut(item("kubejs:bioware_mainframe", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:bioware_assembly4", 6)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk4", 1)),
                        item("kubejs:bioware_printed_circuit_board", 1),
                        item("kubejs:bioware_processor", 2),
                        item("kubejs:smd_capacitor_bioware", 16),
                        item("kubejs:smd_diode_bioware", 16),
                        item("kubejs:smd_resistor_bioware", 16),
                        item("kubejs:smd_transistor_bioware", 16),
                        item("kubejs:smd_inductor_bioware", 16),
                        item("gtceu:fine_naquadah_wire", 16),
                        item("gtceu:ram_chip", 48),
                        item("gtceu:polybenzimidazole_foil", 16),
                        item("gtceu:duranium_plate", 2))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000),
                        fluid("gtceu:americium", 576),
                        fluid("gtceu:polyethylene", 2592),
                        fluid("gtceu:enriched_naquadah", 1296))
                .itemsOut(item("kubejs:bioware_assembly", 2))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:bioware_computer4", 6)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk4", 1)),
                        item("kubejs:bioware_printed_circuit_board", 1),
                        item("kubejs:bioware_assembly", 2),
                        item("kubejs:smd_capacitor_bioware", 32),
                        item("kubejs:smd_diode_bioware", 32),
                        item("kubejs:smd_resistor_bioware", 32),
                        item("kubejs:smd_transistor_bioware", 32),
                        item("kubejs:smd_inductor_bioware", 32),
                        item("gtceu:fine_naquadah_wire", 32),
                        item("gtceu:ram_chip", 64),
                        item("gtceu:nor_memory_chip", 32),
                        item("gtceu:uhpic_chip", 2),
                        item("gtceu:polybenzimidazole_foil", 32),
                        item("gtceu:neutronium_plate", 2))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000),
                        fluid("gtceu:darmstadtium", 576),
                        fluid("gtceu:polybenzimidazole", 1296),
                        fluid("gtceu:enriched_naquadah", 1296))
                .itemsOut(item("kubejs:bioware_computer", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:bioware_mainframe4", 12)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk4", 1)),
                        item("gtceu:neutronium_frame", 2),
                        item("kubejs:bioware_computer", 2),
                        item("kubejs:smd_capacitor_bioware", 64),
                        item("kubejs:smd_diode_bioware", 64),
                        item("kubejs:smd_resistor_bioware", 64),
                        item("kubejs:smd_transistor_bioware", 64),
                        item("kubejs:smd_inductor_bioware", 64),
                        item("gtceu:ram_chip", 64),
                        item("gtceu:uhpic_chip", 4),
                        item("gtceu:ruthenium_trinium_americium_neutronate_double_wire", 16),
                        item("gtceu:polybenzimidazole_foil", 64),
                        item("gtceu:gravi_star", 1),
                        item("gtceu:mithril_plate", 2))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000),
                        fluid("gtceu:darmstadtium", 1296),
                        fluid("gtceu:polybenzimidazole", 2592),
                        fluid("gtceu:naquadria", 1296))
                .itemsOut(item("kubejs:bioware_mainframe", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:bioware_assembly5", 1)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk5", 1)),
                        item("kubejs:bioware_printed_circuit_board", 1),
                        item("kubejs:bioware_processor", 2),
                        item("kubejs:smd_capacitor_bioware", 16),
                        item("kubejs:smd_diode_bioware", 16),
                        item("kubejs:smd_resistor_bioware", 16),
                        item("kubejs:smd_transistor_bioware", 16),
                        item("kubejs:smd_inductor_bioware", 16),
                        item("gtceu:fine_naquadah_wire", 16),
                        item("gtceu:ram_chip", 48),
                        item("gtceu:polybenzimidazole_foil", 16),
                        item("gtceu:duranium_plate", 2))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000),
                        fluid("gtceu:americium", 576),
                        fluid("gtceu:polyethylene", 2592),
                        fluid("gtceu:enriched_naquadah", 1296))
                .itemsOut(item("kubejs:bioware_assembly", 2))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:bioware_computer5", 1)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk5", 1)),
                        item("kubejs:bioware_printed_circuit_board", 1),
                        item("kubejs:bioware_assembly", 2),
                        item("kubejs:smd_capacitor_bioware", 32),
                        item("kubejs:smd_diode_bioware", 32),
                        item("kubejs:smd_resistor_bioware", 32),
                        item("kubejs:smd_transistor_bioware", 32),
                        item("kubejs:smd_inductor_bioware", 32),
                        item("gtceu:fine_naquadah_wire", 32),
                        item("gtceu:ram_chip", 64),
                        item("gtceu:nor_memory_chip", 32),
                        item("gtceu:uhpic_chip", 2),
                        item("gtceu:polybenzimidazole_foil", 32),
                        item("gtceu:neutronium_plate", 2))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000),
                        fluid("gtceu:darmstadtium", 576),
                        fluid("gtceu:polybenzimidazole", 1296),
                        fluid("gtceu:enriched_naquadah", 1296))
                .itemsOut(item("kubejs:bioware_computer", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:bioware_mainframe5", 3)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk5", 1)),
                        item("gtceu:neutronium_frame", 2),
                        item("kubejs:bioware_computer", 2),
                        item("kubejs:smd_capacitor_bioware", 64),
                        item("kubejs:smd_diode_bioware", 64),
                        item("kubejs:smd_resistor_bioware", 64),
                        item("kubejs:smd_transistor_bioware", 64),
                        item("kubejs:smd_inductor_bioware", 64),
                        item("gtceu:ram_chip", 64),
                        item("gtceu:uhpic_chip", 4),
                        item("gtceu:ruthenium_trinium_americium_neutronate_double_wire", 16),
                        item("gtceu:polybenzimidazole_foil", 64),
                        item("gtceu:gravi_star", 1),
                        item("gtceu:mithril_plate", 2))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000),
                        fluid("gtceu:darmstadtium", 1296),
                        fluid("gtceu:polybenzimidazole", 2592),
                        fluid("gtceu:naquadria", 1296))
                .itemsOut(item("kubejs:bioware_mainframe", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:optical_assembly2", 400)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk2", 1)),
                        item("kubejs:optical_printed_circuit_board", 1),
                        item("kubejs:optical_processor", 2),
                        item("kubejs:smd_capacitor_optical", 16),
                        item("kubejs:smd_diode_optical", 16),
                        item("kubejs:smd_resistor_optical", 16),
                        item("kubejs:smd_transistor_optical", 16),
                        item("kubejs:smd_inductor_optical", 16),
                        item("gtceu:fine_dubnium_wire", 16),
                        item("kubejs:optical_ram_chip", 24),
                        item("gtceu:polyetheretherketone_foil", 8),
                        item("gtceu:highurabilityompoundteel_plate", 2))
                .fluidsIn(fluid("gtceu:duranium", 576), fluid("gtceu:polyvinyl_chloride", 1296), fluid("gtceu:enriched_naquadah", 1296))
                .itemsOut(item("kubejs:optical_assembly", 2))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "kubejs:optical_computer2", 400)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk2", 1)),
                        item("kubejs:optical_printed_circuit_board", 1),
                        item("kubejs:optical_assembly", 2),
                        item("kubejs:smd_capacitor_optical", 32),
                        item("kubejs:smd_diode_optical", 32),
                        item("kubejs:smd_resistor_optical", 32),
                        item("kubejs:smd_transistor_optical", 32),
                        item("kubejs:smd_inductor_optical", 32),
                        item("gtceu:fine_dubnium_wire", 32),
                        item("kubejs:optical_ram_chip", 32),
                        item("gtceu:nor_memory_chip", 64),
                        item("gtceu:nand_memory_chip", 64),
                        item("kubejs:nm_chip", 2),
                        item("gtceu:polyetheretherketone_foil", 16),
                        item("gtceu:gravi_star", 1),
                        item("gtceu:seaborgium_plate", 2))
                .fluidsIn(fluid("gtceu:tritanium", 576), fluid("gtceu:polyetheretherketone", 576), fluid("gtceu:naquadria", 1296))
                .itemsOut(item("kubejs:optical_computer", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "kubejs:optical_mainframe2", 800)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk2", 1)),
                        item("gtceu:quantanium_frame", 2),
                        item("kubejs:optical_computer", 2),
                        item("kubejs:smd_capacitor_optical", 64),
                        item("kubejs:smd_diode_optical", 64),
                        item("kubejs:smd_resistor_optical", 64),
                        item("kubejs:smd_transistor_optical", 64),
                        item("kubejs:smd_inductor_optical", 64),
                        item("kubejs:optical_ram_chip", 64),
                        item("kubejs:nm_chip", 4),
                        item("gtceu:enderite_double_wire", 16),
                        item("gtceu:polyetheretherketone_foil", 32),
                        item("gtceu:gravi_star", 2),
                        item("gtceu:titansteel_plate", 2))
                .fluidsIn(fluid("gtceu:tritanium", 1296), fluid("gtceu:polyetheretherketone", 1296), fluid("gtceu:neutronium", 576))
                .itemsOut(item("kubejs:optical_mainframe", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "kubejs:optical_assembly3", 100)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk3", 1)),
                        item("kubejs:optical_printed_circuit_board", 1),
                        item("kubejs:optical_processor", 2),
                        item("kubejs:smd_capacitor_optical", 16),
                        item("kubejs:smd_diode_optical", 16),
                        item("kubejs:smd_resistor_optical", 16),
                        item("kubejs:smd_transistor_optical", 16),
                        item("kubejs:smd_inductor_optical", 16),
                        item("gtceu:fine_dubnium_wire", 16),
                        item("kubejs:optical_ram_chip", 24),
                        item("gtceu:polyetheretherketone_foil", 8),
                        item("gtceu:highurabilityompoundteel_plate", 2))
                .fluidsIn(fluid("gtceu:duranium", 576), fluid("gtceu:polyvinyl_chloride", 1296), fluid("gtceu:enriched_naquadah", 1296))
                .itemsOut(item("kubejs:optical_assembly", 2))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:optical_computer3", 100)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk3", 1)),
                        item("kubejs:optical_printed_circuit_board", 1),
                        item("kubejs:optical_assembly", 2),
                        item("kubejs:smd_capacitor_optical", 32),
                        item("kubejs:smd_diode_optical", 32),
                        item("kubejs:smd_resistor_optical", 32),
                        item("kubejs:smd_transistor_optical", 32),
                        item("kubejs:smd_inductor_optical", 32),
                        item("gtceu:fine_dubnium_wire", 32),
                        item("kubejs:optical_ram_chip", 32),
                        item("gtceu:nor_memory_chip", 64),
                        item("gtceu:nand_memory_chip", 64),
                        item("kubejs:nm_chip", 2),
                        item("gtceu:polyetheretherketone_foil", 16),
                        item("gtceu:gravi_star", 1),
                        item("gtceu:seaborgium_plate", 2))
                .fluidsIn(fluid("gtceu:tritanium", 576), fluid("gtceu:polyetheretherketone", 576), fluid("gtceu:naquadria", 1296))
                .itemsOut(item("kubejs:optical_computer", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:optical_mainframe3", 200)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk3", 1)),
                        item("gtceu:quantanium_frame", 2),
                        item("kubejs:optical_computer", 2),
                        item("kubejs:smd_capacitor_optical", 64),
                        item("kubejs:smd_diode_optical", 64),
                        item("kubejs:smd_resistor_optical", 64),
                        item("kubejs:smd_transistor_optical", 64),
                        item("kubejs:smd_inductor_optical", 64),
                        item("kubejs:optical_ram_chip", 64),
                        item("kubejs:nm_chip", 4),
                        item("gtceu:enderite_double_wire", 16),
                        item("gtceu:polyetheretherketone_foil", 32),
                        item("gtceu:gravi_star", 2),
                        item("gtceu:titansteel_plate", 2))
                .fluidsIn(fluid("gtceu:tritanium", 1296), fluid("gtceu:polyetheretherketone", 1296), fluid("gtceu:neutronium", 576))
                .itemsOut(item("kubejs:optical_mainframe", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:optical_assembly4", 25)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk4", 1)),
                        item("kubejs:optical_printed_circuit_board", 1),
                        item("kubejs:optical_processor", 2),
                        item("kubejs:smd_capacitor_optical", 16),
                        item("kubejs:smd_diode_optical", 16),
                        item("kubejs:smd_resistor_optical", 16),
                        item("kubejs:smd_transistor_optical", 16),
                        item("kubejs:smd_inductor_optical", 16),
                        item("gtceu:fine_dubnium_wire", 16),
                        item("kubejs:optical_ram_chip", 24),
                        item("gtceu:polyetheretherketone_foil", 8),
                        item("gtceu:highurabilityompoundteel_plate", 2))
                .fluidsIn(fluid("gtceu:duranium", 576), fluid("gtceu:polyvinyl_chloride", 1296), fluid("gtceu:enriched_naquadah", 1296))
                .itemsOut(item("kubejs:optical_assembly", 2))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:optical_computer4", 25)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk4", 1)),
                        item("kubejs:optical_printed_circuit_board", 1),
                        item("kubejs:optical_assembly", 2),
                        item("kubejs:smd_capacitor_optical", 32),
                        item("kubejs:smd_diode_optical", 32),
                        item("kubejs:smd_resistor_optical", 32),
                        item("kubejs:smd_transistor_optical", 32),
                        item("kubejs:smd_inductor_optical", 32),
                        item("gtceu:fine_dubnium_wire", 32),
                        item("kubejs:optical_ram_chip", 32),
                        item("gtceu:nor_memory_chip", 64),
                        item("gtceu:nand_memory_chip", 64),
                        item("kubejs:nm_chip", 2),
                        item("gtceu:polyetheretherketone_foil", 16),
                        item("gtceu:gravi_star", 1),
                        item("gtceu:seaborgium_plate", 2))
                .fluidsIn(fluid("gtceu:tritanium", 576), fluid("gtceu:polyetheretherketone", 576), fluid("gtceu:naquadria", 1296))
                .itemsOut(item("kubejs:optical_computer", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:optical_mainframe4", 50)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk4", 1)),
                        item("gtceu:quantanium_frame", 2),
                        item("kubejs:optical_computer", 2),
                        item("kubejs:smd_capacitor_optical", 64),
                        item("kubejs:smd_diode_optical", 64),
                        item("kubejs:smd_resistor_optical", 64),
                        item("kubejs:smd_transistor_optical", 64),
                        item("kubejs:smd_inductor_optical", 64),
                        item("kubejs:optical_ram_chip", 64),
                        item("kubejs:nm_chip", 4),
                        item("gtceu:enderite_double_wire", 16),
                        item("gtceu:polyetheretherketone_foil", 32),
                        item("gtceu:gravi_star", 2),
                        item("gtceu:titansteel_plate", 2))
                .fluidsIn(fluid("gtceu:tritanium", 1296), fluid("gtceu:polyetheretherketone", 1296), fluid("gtceu:neutronium", 576))
                .itemsOut(item("kubejs:optical_mainframe", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:optical_assembly5", 6)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk5", 1)),
                        item("kubejs:optical_printed_circuit_board", 1),
                        item("kubejs:optical_processor", 2),
                        item("kubejs:smd_capacitor_optical", 16),
                        item("kubejs:smd_diode_optical", 16),
                        item("kubejs:smd_resistor_optical", 16),
                        item("kubejs:smd_transistor_optical", 16),
                        item("kubejs:smd_inductor_optical", 16),
                        item("gtceu:fine_dubnium_wire", 16),
                        item("kubejs:optical_ram_chip", 24),
                        item("gtceu:polyetheretherketone_foil", 8),
                        item("gtceu:highurabilityompoundteel_plate", 2))
                .fluidsIn(fluid("gtceu:duranium", 576), fluid("gtceu:polyvinyl_chloride", 1296), fluid("gtceu:enriched_naquadah", 1296))
                .itemsOut(item("kubejs:optical_assembly", 2))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:optical_computer5", 6)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk5", 1)),
                        item("kubejs:optical_printed_circuit_board", 1),
                        item("kubejs:optical_assembly", 2),
                        item("kubejs:smd_capacitor_optical", 32),
                        item("kubejs:smd_diode_optical", 32),
                        item("kubejs:smd_resistor_optical", 32),
                        item("kubejs:smd_transistor_optical", 32),
                        item("kubejs:smd_inductor_optical", 32),
                        item("gtceu:fine_dubnium_wire", 32),
                        item("kubejs:optical_ram_chip", 32),
                        item("gtceu:nor_memory_chip", 64),
                        item("gtceu:nand_memory_chip", 64),
                        item("kubejs:nm_chip", 2),
                        item("gtceu:polyetheretherketone_foil", 16),
                        item("gtceu:gravi_star", 1),
                        item("gtceu:seaborgium_plate", 2))
                .fluidsIn(fluid("gtceu:tritanium", 576), fluid("gtceu:polyetheretherketone", 576), fluid("gtceu:naquadria", 1296))
                .itemsOut(item("kubejs:optical_computer", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:optical_mainframe5", 12)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk5", 1)),
                        item("gtceu:quantanium_frame", 2),
                        item("kubejs:optical_computer", 2),
                        item("kubejs:smd_capacitor_optical", 64),
                        item("kubejs:smd_diode_optical", 64),
                        item("kubejs:smd_resistor_optical", 64),
                        item("kubejs:smd_transistor_optical", 64),
                        item("kubejs:smd_inductor_optical", 64),
                        item("kubejs:optical_ram_chip", 64),
                        item("kubejs:nm_chip", 4),
                        item("gtceu:enderite_double_wire", 16),
                        item("gtceu:polyetheretherketone_foil", 32),
                        item("gtceu:gravi_star", 2),
                        item("gtceu:titansteel_plate", 2))
                .fluidsIn(fluid("gtceu:tritanium", 1296), fluid("gtceu:polyetheretherketone", 1296), fluid("gtceu:neutronium", 576))
                .itemsOut(item("kubejs:optical_mainframe", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:exotic_assembly3", 400)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk3", 1)),
                        item("kubejs:exotic_printed_circuit_board", 1),
                        item("kubejs:exotic_processor", 2),
                        item("kubejs:smd_capacitor_exotic", 16),
                        item("kubejs:smd_diode_exotic", 16),
                        item("kubejs:smd_resistor_exotic", 16),
                        item("kubejs:smd_transistor_exotic", 16),
                        item("kubejs:smd_inductor_exotic", 16),
                        item("kubejs:draconic_core", 1),
                        item("gtceu:fine_cinobite_wire", 16),
                        item("kubejs:exotic_ram_chip", 24),
                        item("gtceu:polyetheretherketone_foil", 16),
                        item("gtceu:infuscolium_plate", 2))
                .fluidsIn(fluid("gtceu:tritanium", 576), fluid("gtceu:zylon", 288), fluid("gtceu:quantanium", 288), fluid("gtceu:naquadria", 1296))
                .itemsOut(item("kubejs:exotic_assembly", 2))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
    }

    private static void part2(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:circuit_assembly_line");
        recipe(type, "kubejs:exotic_computer3", 400)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk3", 1)),
                        item("kubejs:exotic_printed_circuit_board", 1),
                        item("kubejs:exotic_assembly", 2),
                        item("kubejs:smd_capacitor_exotic", 32),
                        item("kubejs:smd_diode_exotic", 32),
                        item("kubejs:smd_resistor_exotic", 32),
                        item("kubejs:smd_transistor_exotic", 32),
                        item("kubejs:smd_inductor_exotic", 32),
                        item("gtceu:fine_cinobite_wire", 32),
                        item("kubejs:exotic_ram_chip", 32),
                        item("gtceu:nor_memory_chip", 64),
                        item("gtceu:nor_memory_chip", 64),
                        item("kubejs:pm_chip", 2),
                        item("gtceu:polyetheretherketone_foil", 32),
                        item("kubejs:unstable_star", 1),
                        item("gtceu:adamantine_plate", 2))
                .fluidsIn(fluid("gtceu:enderium", 576), fluid("gtceu:zylon", 576), fluid("gtceu:quantanium", 576), fluid("gtceu:orichalcum", 1296))
                .itemsOut(item("kubejs:exotic_computer", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:exotic_mainframe3", 800)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk3", 1)),
                        item("gtceu:adamantium_frame", 2),
                        item("kubejs:exotic_computer", 2),
                        item("kubejs:smd_capacitor_exotic", 64),
                        item("kubejs:smd_diode_exotic", 64),
                        item("kubejs:smd_resistor_exotic", 64),
                        item("kubejs:smd_transistor_exotic", 64),
                        item("kubejs:smd_inductor_exotic", 64),
                        item("kubejs:exotic_ram_chip", 64),
                        item("gtceu:data_stick", 16),
                        item("kubejs:pm_chip", 4),
                        item("gtceu:echoite_double_wire", 16),
                        item("gtceu:polyetheretherketone_foil", 64),
                        item("kubejs:unstable_star", 2),
                        item("gtceu:black_titanium_plate", 2),
                        item("gtceu:double_technetium_plate", 4))
                .fluidsIn(fluid("gtceu:enderium", 1296), fluid("gtceu:zylon", 1296), fluid("gtceu:quantanium", 1296), fluid("gtceu:seaborgium", 1296))
                .itemsOut(item("kubejs:exotic_mainframe", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:exotic_assembly4", 100)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk4", 1)),
                        item("kubejs:exotic_printed_circuit_board", 1),
                        item("kubejs:exotic_processor", 2),
                        item("kubejs:smd_capacitor_exotic", 16),
                        item("kubejs:smd_diode_exotic", 16),
                        item("kubejs:smd_resistor_exotic", 16),
                        item("kubejs:smd_transistor_exotic", 16),
                        item("kubejs:smd_inductor_exotic", 16),
                        item("kubejs:draconic_core", 1),
                        item("gtceu:fine_cinobite_wire", 16),
                        item("kubejs:exotic_ram_chip", 24),
                        item("gtceu:polyetheretherketone_foil", 16),
                        item("gtceu:infuscolium_plate", 2))
                .fluidsIn(fluid("gtceu:tritanium", 576), fluid("gtceu:zylon", 288), fluid("gtceu:quantanium", 288), fluid("gtceu:naquadria", 1296))
                .itemsOut(item("kubejs:exotic_assembly", 2))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:exotic_computer4", 100)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk4", 1)),
                        item("kubejs:exotic_printed_circuit_board", 1),
                        item("kubejs:exotic_assembly", 2),
                        item("kubejs:smd_capacitor_exotic", 32),
                        item("kubejs:smd_diode_exotic", 32),
                        item("kubejs:smd_resistor_exotic", 32),
                        item("kubejs:smd_transistor_exotic", 32),
                        item("kubejs:smd_inductor_exotic", 32),
                        item("gtceu:fine_cinobite_wire", 32),
                        item("kubejs:exotic_ram_chip", 32),
                        item("gtceu:nor_memory_chip", 64),
                        item("gtceu:nor_memory_chip", 64),
                        item("kubejs:pm_chip", 2),
                        item("gtceu:polyetheretherketone_foil", 32),
                        item("kubejs:unstable_star", 1),
                        item("gtceu:adamantine_plate", 2))
                .fluidsIn(fluid("gtceu:enderium", 576), fluid("gtceu:zylon", 576), fluid("gtceu:quantanium", 576), fluid("gtceu:orichalcum", 1296))
                .itemsOut(item("kubejs:exotic_computer", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:exotic_mainframe4", 200)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk4", 1)),
                        item("gtceu:adamantium_frame", 2),
                        item("kubejs:exotic_computer", 2),
                        item("kubejs:smd_capacitor_exotic", 64),
                        item("kubejs:smd_diode_exotic", 64),
                        item("kubejs:smd_resistor_exotic", 64),
                        item("kubejs:smd_transistor_exotic", 64),
                        item("kubejs:smd_inductor_exotic", 64),
                        item("kubejs:exotic_ram_chip", 64),
                        item("gtceu:data_stick", 16),
                        item("kubejs:pm_chip", 4),
                        item("gtceu:echoite_double_wire", 16),
                        item("gtceu:polyetheretherketone_foil", 64),
                        item("kubejs:unstable_star", 2),
                        item("gtceu:black_titanium_plate", 2),
                        item("gtceu:double_technetium_plate", 4))
                .fluidsIn(fluid("gtceu:enderium", 1296), fluid("gtceu:zylon", 1296), fluid("gtceu:quantanium", 1296), fluid("gtceu:seaborgium", 1296))
                .itemsOut(item("kubejs:exotic_mainframe", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:exotic_assembly5", 25)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk5", 1)),
                        item("kubejs:exotic_printed_circuit_board", 1),
                        item("kubejs:exotic_processor", 2),
                        item("kubejs:smd_capacitor_exotic", 16),
                        item("kubejs:smd_diode_exotic", 16),
                        item("kubejs:smd_resistor_exotic", 16),
                        item("kubejs:smd_transistor_exotic", 16),
                        item("kubejs:smd_inductor_exotic", 16),
                        item("kubejs:draconic_core", 1),
                        item("gtceu:fine_cinobite_wire", 16),
                        item("kubejs:exotic_ram_chip", 24),
                        item("gtceu:polyetheretherketone_foil", 16),
                        item("gtceu:infuscolium_plate", 2))
                .fluidsIn(fluid("gtceu:tritanium", 576), fluid("gtceu:zylon", 288), fluid("gtceu:quantanium", 288), fluid("gtceu:naquadria", 1296))
                .itemsOut(item("kubejs:exotic_assembly", 2))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:exotic_computer5", 25)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk5", 1)),
                        item("kubejs:exotic_printed_circuit_board", 1),
                        item("kubejs:exotic_assembly", 2),
                        item("kubejs:smd_capacitor_exotic", 32),
                        item("kubejs:smd_diode_exotic", 32),
                        item("kubejs:smd_resistor_exotic", 32),
                        item("kubejs:smd_transistor_exotic", 32),
                        item("kubejs:smd_inductor_exotic", 32),
                        item("gtceu:fine_cinobite_wire", 32),
                        item("kubejs:exotic_ram_chip", 32),
                        item("gtceu:nor_memory_chip", 64),
                        item("gtceu:nor_memory_chip", 64),
                        item("kubejs:pm_chip", 2),
                        item("gtceu:polyetheretherketone_foil", 32),
                        item("kubejs:unstable_star", 1),
                        item("gtceu:adamantine_plate", 2))
                .fluidsIn(fluid("gtceu:enderium", 576), fluid("gtceu:zylon", 576), fluid("gtceu:quantanium", 576), fluid("gtceu:orichalcum", 1296))
                .itemsOut(item("kubejs:exotic_computer", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:exotic_mainframe5", 50)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk5", 1)),
                        item("gtceu:adamantium_frame", 2),
                        item("kubejs:exotic_computer", 2),
                        item("kubejs:smd_capacitor_exotic", 64),
                        item("kubejs:smd_diode_exotic", 64),
                        item("kubejs:smd_resistor_exotic", 64),
                        item("kubejs:smd_transistor_exotic", 64),
                        item("kubejs:smd_inductor_exotic", 64),
                        item("kubejs:exotic_ram_chip", 64),
                        item("gtceu:data_stick", 16),
                        item("kubejs:pm_chip", 4),
                        item("gtceu:echoite_double_wire", 16),
                        item("gtceu:polyetheretherketone_foil", 64),
                        item("kubejs:unstable_star", 2),
                        item("gtceu:black_titanium_plate", 2),
                        item("gtceu:double_technetium_plate", 4))
                .fluidsIn(fluid("gtceu:enderium", 1296), fluid("gtceu:zylon", 1296), fluid("gtceu:quantanium", 1296), fluid("gtceu:seaborgium", 1296))
                .itemsOut(item("kubejs:exotic_mainframe", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:cosmic_assembly4", 400)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk4", 1)),
                        item("kubejs:cosmic_printed_circuit_board", 1),
                        item("kubejs:cosmic_processor", 2),
                        item("kubejs:smd_capacitor_cosmic", 32),
                        item("kubejs:smd_diode_cosmic", 32),
                        item("kubejs:smd_resistor_cosmic", 32),
                        item("kubejs:smd_transistor_cosmic", 32),
                        item("kubejs:smd_inductor_cosmic", 32),
                        item("kubejs:wyvern_core", 1),
                        item("gtceu:enderite_single_wire", 4),
                        item("kubejs:cosmic_ram_chip", 24),
                        item("gtceu:zylon_foil", 16),
                        item("gtceu:cinobite_plate", 2))
                .fluidsIn(fluid("gtceu:mithril", 576),
                        fluid("gtceu:fullerene_polymer_matrix_pulp", 288),
                        fluid("gtceu:enriched_naquadah", 576),
                        fluid("gtceu:adamantine", 288))
                .itemsOut(item("kubejs:cosmic_assembly", 2))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:cosmic_computer4", 400)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk4", 1)),
                        item("kubejs:cosmic_printed_circuit_board", 1),
                        item("kubejs:cosmic_assembly", 2),
                        item("kubejs:smd_capacitor_cosmic", 64),
                        item("kubejs:smd_diode_cosmic", 64),
                        item("kubejs:smd_resistor_cosmic", 64),
                        item("kubejs:smd_transistor_cosmic", 64),
                        item("kubejs:smd_inductor_cosmic", 64),
                        item("gtceu:echoite_single_wire", 8),
                        item("kubejs:cosmic_ram_chip", 32),
                        item("kubejs:exotic_ram_chip", 32),
                        item("gtceu:nor_memory_chip", 64),
                        item("kubejs:fm_chip", 2),
                        item("gtceu:fullerene_polymer_matrix_pulp_foil", 12),
                        item("kubejs:unstable_star", 2),
                        item("gtceu:double_trinium_titanium_plate", 4))
                .fluidsIn(fluid("gtceu:mithril", 1296), fluid("gtceu:fullerene_polymer_matrix_pulp", 576), fluid("gtceu:infuscolium", 1296))
                .itemsOut(item("kubejs:cosmic_computer", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:cosmic_mainframe4", 800)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk4", 1)),
                        item("gtceu:vibranium_frame", 2),
                        item("kubejs:cosmic_computer", 2),
                        item("kubejs:smd_capacitor_cosmic", 64),
                        item("kubejs:smd_diode_cosmic", 64),
                        item("kubejs:smd_resistor_cosmic", 64),
                        item("kubejs:smd_transistor_cosmic", 64),
                        item("kubejs:smd_inductor_cosmic", 64),
                        item("kubejs:cosmic_ram_chip", 64),
                        item("gtceu:data_orb", 16),
                        item("kubejs:fm_chip", 4),
                        item("gtceu:legendarium_double_wire", 16),
                        item("gtceu:fullerene_polymer_matrix_pulp_foil", 64),
                        item("kubejs:unstable_star", 4),
                        item("kubejs:proto_matter", 16),
                        item("gtceu:double_naquadriatictaranium_plate", 8))
                .fluidsIn(fluid("gtceu:taranium", 576),
                        fluid("gtceu:trinium_titanium", 1296),
                        fluid("gtceu:fullerene_polymer_matrix_pulp", 1296),
                        fluid("gtceu:rareearth", 1296))
                .itemsOut(item("kubejs:cosmic_mainframe", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:cosmic_assembly5", 100)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk5", 1)),
                        item("kubejs:cosmic_printed_circuit_board", 1),
                        item("kubejs:cosmic_processor", 2),
                        item("kubejs:smd_capacitor_cosmic", 32),
                        item("kubejs:smd_diode_cosmic", 32),
                        item("kubejs:smd_resistor_cosmic", 32),
                        item("kubejs:smd_transistor_cosmic", 32),
                        item("kubejs:smd_inductor_cosmic", 32),
                        item("kubejs:wyvern_core", 1),
                        item("gtceu:enderite_single_wire", 4),
                        item("kubejs:cosmic_ram_chip", 24),
                        item("gtceu:zylon_foil", 16),
                        item("gtceu:cinobite_plate", 2))
                .fluidsIn(fluid("gtceu:mithril", 576),
                        fluid("gtceu:fullerene_polymer_matrix_pulp", 288),
                        fluid("gtceu:enriched_naquadah", 576),
                        fluid("gtceu:adamantine", 288))
                .itemsOut(item("kubejs:cosmic_assembly", 2))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:cosmic_computer5", 100)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk5", 1)),
                        item("kubejs:cosmic_printed_circuit_board", 1),
                        item("kubejs:cosmic_assembly", 2),
                        item("kubejs:smd_capacitor_cosmic", 64),
                        item("kubejs:smd_diode_cosmic", 64),
                        item("kubejs:smd_resistor_cosmic", 64),
                        item("kubejs:smd_transistor_cosmic", 64),
                        item("kubejs:smd_inductor_cosmic", 64),
                        item("gtceu:echoite_single_wire", 8),
                        item("kubejs:cosmic_ram_chip", 32),
                        item("kubejs:exotic_ram_chip", 32),
                        item("gtceu:nor_memory_chip", 64),
                        item("kubejs:fm_chip", 2),
                        item("gtceu:fullerene_polymer_matrix_pulp_foil", 12),
                        item("kubejs:unstable_star", 2),
                        item("gtceu:double_trinium_titanium_plate", 4))
                .fluidsIn(fluid("gtceu:mithril", 1296), fluid("gtceu:fullerene_polymer_matrix_pulp", 576), fluid("gtceu:infuscolium", 1296))
                .itemsOut(item("kubejs:cosmic_computer", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:cosmic_mainframe5", 200)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk5", 1)),
                        item("gtceu:vibranium_frame", 2),
                        item("kubejs:cosmic_computer", 2),
                        item("kubejs:smd_capacitor_cosmic", 64),
                        item("kubejs:smd_diode_cosmic", 64),
                        item("kubejs:smd_resistor_cosmic", 64),
                        item("kubejs:smd_transistor_cosmic", 64),
                        item("kubejs:smd_inductor_cosmic", 64),
                        item("kubejs:cosmic_ram_chip", 64),
                        item("gtceu:data_orb", 16),
                        item("kubejs:fm_chip", 4),
                        item("gtceu:legendarium_double_wire", 16),
                        item("gtceu:fullerene_polymer_matrix_pulp_foil", 64),
                        item("kubejs:unstable_star", 4),
                        item("kubejs:proto_matter", 16),
                        item("gtceu:double_naquadriatictaranium_plate", 8))
                .fluidsIn(fluid("gtceu:taranium", 576),
                        fluid("gtceu:trinium_titanium", 1296),
                        fluid("gtceu:fullerene_polymer_matrix_pulp", 1296),
                        fluid("gtceu:rareearth", 1296))
                .itemsOut(item("kubejs:cosmic_mainframe", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:supracausal_assembly", 200)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk5", 1)),
                        item("kubejs:supracausal_printed_circuit_board", 1),
                        item("kubejs:supracausal_processor", 2),
                        item("kubejs:smd_capacitor_supracausal", 16),
                        item("kubejs:smd_diode_supracausal", 16),
                        item("kubejs:smd_resistor_supracausal", 16),
                        item("kubejs:smd_transistor_supracausal", 16),
                        item("kubejs:smd_inductor_supracausal", 16),
                        item("kubejs:awakened_core", 1),
                        item("gtceu:fine_heavy_quark_degenerate_matter_wire", 64),
                        item("gtceu:radox_foil", 16),
                        item("gtceu:legendarium_single_wire", 8),
                        item("kubejs:optical_soc", 8),
                        item("kubejs:recursively_folded_negative_space", 1),
                        item("kubejs:contained_exotic_matter", 1),
                        item("gtceu:trinium_titanium_plate", 16))
                .fluidsIn(fluid("gtceu:taranium", 432),
                        fluid("gtceu:trinium_titanium", 1296),
                        fluid("gtceu:adamantine", 576),
                        fluid("gtceu:fullerene_polymer_matrix_pulp", 2304))
                .itemsOut(item("kubejs:supracausal_assembly", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:supracausal_computer", 200)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk5", 1)),
                        item("kubejs:supracausal_printed_circuit_board", 1),
                        item("kubejs:supracausal_assembly", 2),
                        item("kubejs:smd_capacitor_supracausal", 32),
                        item("kubejs:smd_diode_supracausal", 32),
                        item("kubejs:smd_resistor_supracausal", 32),
                        item("kubejs:smd_transistor_supracausal", 32),
                        item("kubejs:smd_inductor_supracausal", 32),
                        item("kubejs:supracausal_ram_chip", 32),
                        item("gtceu:data_module", 16),
                        item("gtceu:trinium_titanium_plate", 32),
                        item("gtceu:legendarium_single_wire", 64),
                        item("gtceu:starmetal_plate", 16),
                        item("kubejs:nuclear_star", 1),
                        item("kubejs:eigenfolded_kerr_manifold", 1),
                        item("gtceu:cosmicneutronium_plate", 4))
                .fluidsIn(fluid("gtceu:taranium", 288),
                        fluid("gtceu:trinium_titanium", 1296),
                        fluid("gtceu:adamantine", 432),
                        fluid("gtceu:fullerene_polymer_matrix_pulp", 864))
                .itemsOut(item("kubejs:supracausal_computer", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:supracausal_mainframe", 400)
                .itemsIn(catalyst(item("kubejs:precision_circuit_assembly_robot_mk5", 1)),
                        item("gtceu:infinity_frame", 2),
                        item("kubejs:supracausal_computer", 2),
                        item("kubejs:smd_capacitor_supracausal", 64),
                        item("kubejs:smd_diode_supracausal", 64),
                        item("kubejs:smd_resistor_supracausal", 64),
                        item("kubejs:smd_transistor_supracausal", 64),
                        item("kubejs:smd_inductor_supracausal", 64),
                        item("gtceu:radox_plate", 64),
                        item("gtceu:draconiumawakened_double_wire", 64),
                        item("kubejs:cosmic_fabric", 64),
                        item("kubejs:cosmic_processing_unit_core", 32),
                        item("kubejs:ultrashort_pulse_laser", 8),
                        item("kubejs:nuclear_star", 2),
                        item("kubejs:ctc_computational_unit", 1),
                        item("gtceu:quantumchromodynamically_confined_matter_plate", 64))
                .fluidsIn(fluid("gtceu:taranium", 9216),
                        fluid("gtceu:adamantine", 9216),
                        fluid("gtceu:fullerene_polymer_matrix_pulp", 9216),
                        fluid("gtceu:periodicium", 9216))
                .itemsOut(item("kubejs:supracausal_mainframe", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
    }
}
