package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2PcbFactoryRecipes {

    private C2PcbFactoryRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:pcb_factory");
        recipe(type, "gtceu:polyethylene_plate", 400)
                .itemsIn(item("gtceu:polyethylene_plate", 8), item("gtceu:copper_foil", 64))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 1000), fluid("gtceu:iron_iii_chloride", 500))
                .itemsOut(item("gtceu:plastic_printed_circuit_board", 8))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:polyethylene_plate1", 400)
                .itemsIn(item("gtceu:polyethylene_plate", 8), item("gtceu:copper_foil", 64))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 1000), fluid("gtceu:sodium_persulfate", 1000))
                .itemsOut(item("gtceu:plastic_printed_circuit_board", 8))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:polyvinyl_chloride_plate", 800)
                .itemsIn(item("gtceu:polyvinyl_chloride_plate", 8), item("gtceu:copper_foil", 96))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 2000), fluid("gtceu:iron_iii_chloride", 1000))
                .itemsOut(item("gtceu:plastic_printed_circuit_board", 16))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:polyvinyl_chloride_plate1", 800)
                .itemsIn(item("gtceu:polyvinyl_chloride_plate", 8), item("gtceu:copper_foil", 96))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 2000), fluid("gtceu:sodium_persulfate", 2000))
                .itemsOut(item("gtceu:plastic_printed_circuit_board", 16))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:polytetrafluoroethylene_plate", 1600)
                .itemsIn(item("gtceu:polytetrafluoroethylene_plate", 8), item("gtceu:copper_foil", 160))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 4000), fluid("gtceu:iron_iii_chloride", 2000))
                .itemsOut(item("gtceu:plastic_printed_circuit_board", 32))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:polytetrafluoroethylene_plate1", 1600)
                .itemsIn(item("gtceu:polytetrafluoroethylene_plate", 8), item("gtceu:copper_foil", 160))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 4000), fluid("gtceu:sodium_persulfate", 4000))
                .itemsOut(item("gtceu:plastic_printed_circuit_board", 32))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:polybenzimidazole_plate", 3200)
                .itemsIn(item("gtceu:polybenzimidazole_plate", 8), item("gtceu:copper_foil", 288))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 8000), fluid("gtceu:iron_iii_chloride", 4000))
                .itemsOut(item("gtceu:plastic_printed_circuit_board", 64))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:polybenzimidazole_plate1", 3200)
                .itemsIn(item("gtceu:polybenzimidazole_plate", 8), item("gtceu:copper_foil", 288))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 8000), fluid("gtceu:sodium_persulfate", 8000))
                .itemsOut(item("gtceu:plastic_printed_circuit_board", 64))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:epoxy_printed_circuit_board", 600)
                .itemsIn(item("gtceu:epoxy_plate", 8), item("gtceu:electrum_foil", 128))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 2000), fluid("gtceu:iron_iii_chloride", 1000))
                .itemsOut(item("gtceu:epoxy_printed_circuit_board", 8))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:epoxy_printed_circuit_board1", 600)
                .itemsIn(item("gtceu:epoxy_plate", 8), item("gtceu:electrum_foil", 128))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 2000), fluid("gtceu:sodium_persulfate", 2000))
                .itemsOut(item("gtceu:epoxy_printed_circuit_board", 8))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:fiber_reinforced_printed_circuit_board", 800)
                .itemsIn(item("gtceu:reinforced_epoxy_resin_plate", 8), item("gtceu:annealed_copper_foil", 160))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 500), fluid("gtceu:iron_iii_chloride", 2000))
                .itemsOut(item("gtceu:fiber_reinforced_printed_circuit_board", 8))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:fiber_reinforced_printed_circuit_board1", 800)
                .itemsIn(item("gtceu:reinforced_epoxy_resin_plate", 8), item("gtceu:annealed_copper_foil", 160))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 500), fluid("gtceu:sodium_persulfate", 4000))
                .itemsOut(item("gtceu:fiber_reinforced_printed_circuit_board", 8))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:multilayer_fiber_reinforced_printed_circuit_board", 800)
                .itemsIn(item("gtceu:fiber_reinforced_circuit_board", 16), item("gtceu:platinum_foil", 128))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 2000), fluid("gtceu:iron_iii_chloride", 1000))
                .itemsOut(item("gtceu:multilayer_fiber_reinforced_printed_circuit_board", 8))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:multilayer_fiber_reinforced_printed_circuit_board1", 800)
                .itemsIn(item("gtceu:fiber_reinforced_circuit_board", 16), item("gtceu:platinum_foil", 128))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 2000), fluid("gtceu:sodium_persulfate", 8000))
                .itemsOut(item("gtceu:multilayer_fiber_reinforced_printed_circuit_board", 8))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:wetware_printed_circuit_board", 450)
                .itemsIn(item("gtceu:wetware_circuit_board", 1), item("gtceu:niobium_titanium_foil", 32))
                .fluidsIn(fluid("gtceu:sodium_persulfate", 1000), fluid("gtceu:iron_iii_chloride", 500))
                .itemsOut(item("gtceu:wetware_printed_circuit_board", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "kubejs:bioware_printed_circuit_board", 525)
                .itemsIn(item("kubejs:bioware_circuit_board", 1), item("gtceu:vanadium_gallium_foil", 32))
                .fluidsIn(fluid("gtceu:sodium_persulfate", 2000), fluid("gtceu:iron_iii_chloride", 1000))
                .itemsOut(item("kubejs:bioware_printed_circuit_board", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "kubejs:optical_circuit_board", 600)
                .itemsIn(item("gtceu:kevlar_plate", 1), item("gtceu:rhodium_foil", 32))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 1000), fluid("gtceu:mithril_plasma", 100))
                .itemsOut(item("kubejs:optical_circuit_board", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "kubejs:optical_printed_circuit_board", 600)
                .itemsIn(item("kubejs:optical_circuit_board", 1), item("gtceu:ruthenium_foil", 32))
                .fluidsIn(fluid("gtceu:sodium_persulfate", 4000), fluid("gtceu:iron_iii_chloride", 2000))
                .itemsOut(item("kubejs:optical_printed_circuit_board", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "kubejs:exotic_circuit_board", 900)
                .itemsIn(item("gtceu:kevlar_plate", 2), item("gtceu:enderium_foil", 32))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 1000), fluid("gtceu:vibranium_plasma", 100))
                .itemsOut(item("kubejs:exotic_circuit_board", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "kubejs:exotic_printed_circuit_board", 900)
                .itemsIn(item("kubejs:exotic_circuit_board", 1), item("gtceu:americium_foil", 32))
                .fluidsIn(fluid("gtceu:sodium_persulfate", 8000), fluid("gtceu:iron_iii_chloride", 4000))
                .itemsOut(item("kubejs:exotic_printed_circuit_board", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "kubejs:cosmic_circuit_board", 1200)
                .itemsIn(item("gtceu:kevlar_plate", 4), item("gtceu:heavy_quark_degenerate_matter_foil", 32))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 1000), fluid("gtceu:metastable_hassium_plasma", 100))
                .itemsOut(item("kubejs:cosmic_circuit_board", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "kubejs:cosmic_printed_circuit_board", 1200)
                .itemsIn(item("kubejs:cosmic_circuit_board", 1), item("gtceu:uruium_foil", 32))
                .fluidsIn(fluid("gtceu:sodium_persulfate", 8000), fluid("gtceu:iron_iii_chloride", 4000))
                .itemsOut(item("kubejs:cosmic_printed_circuit_board", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "kubejs:supracausal_circuit_board", 1500)
                .itemsIn(item("kubejs:cosmic_circuit_board", 1), item("gtceu:echoite_foil", 32))
                .fluidsIn(fluid("gtceu:dense_neutron_plasma", 1000), fluid("gtceu:quantumchromodynamically_confined_matter_plasma", 100))
                .itemsOut(item("kubejs:supracausal_circuit_board", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "kubejs:supracausal_printed_circuit_board", 1500)
                .itemsIn(item("kubejs:supracausal_circuit_board", 1), item("gtceu:legendarium_foil", 32))
                .fluidsIn(fluid("gtceu:sodium_persulfate", 16000), fluid("gtceu:iron_iii_chloride", 8000))
                .itemsOut(item("kubejs:supracausal_printed_circuit_board", 1))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
    }
}
