package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2FormingPressRecipes {

    private C2FormingPressRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:forming_press");
        recipe(type, "kubejs:netherite_rod", 400)
                .itemsIn(item("minecraft:netherite_upgrade_smithing_template", 1),
                        item("gtceu:neodymium_rod", 2),
                        item("minecraft:netherite_ingot", 1))
                .itemsOut(item("kubejs:netherite_rod", 2))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:scintillator_crystal", 280)
                .itemsIn(item("gtceu:vibranium_plate", 1),
                        item("gtceu:thallium_thulium_doped_caesium_iodide_dust", 1),
                        item("gtceu:polycyclic_aromatic_mixture_dust", 1),
                        item("gtceu:cadmium_tungstate_dust", 1),
                        item("gtceu:bismuth_germanate_dust", 1),
                        item("gtceu:mithril_plate", 2))
                .itemsOut(item("kubejs:scintillator_crystal", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:optical_soc_containment_housing", 290)
                .itemsIn(item("gtceu:multilayer_fiber_reinforced_printed_circuit_board", 1),
                        item("gtceu:titanium_foil", 1),
                        item("gtceu:yttrium_barium_cuprate_foil", 1),
                        item("gtceu:nickel_zinc_ferrite_foil", 1),
                        item("gtceu:uranium_rhodium_dinaquadide_foil", 1),
                        item("gtceu:darmstadtium_bolt", 4))
                .itemsOut(item("kubejs:optical_soc_containment_housing", 1))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:optical_ram_wafer", 150)
                .itemsIn(item("kubejs:rutherfordium_neutronium_wafer", 1), item("gtceu:ram_wafer", 1), item("kubejs:photon_carrying_wafer", 1))
                .itemsOut(item("kubejs:optical_ram_wafer", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:exotic_ram_wafer", 350)
                .itemsIn(item("kubejs:optical_ram_wafer", 1),
                        item("gtceu:nor_memory_wafer", 1),
                        item("gtceu:nand_memory_wafer", 1),
                        item("gtceu:amethyst_plate", 1),
                        item("gtceu:technetium_plate", 1))
                .itemsOut(item("kubejs:exotic_ram_wafer", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:cosmic_ram_wafer", 550)
                .itemsIn(item("kubejs:taranium_wafer", 1), item("gtceu:ram_wafer", 1), item("kubejs:prepared_cosmic_soc_wafer", 1))
                .itemsOut(item("kubejs:cosmic_ram_wafer", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:supracausal_ram_wafer", 750)
                .itemsIn(item("kubejs:cosmic_ram_wafer", 1),
                        item("kubejs:exotic_ram_wafer", 1),
                        item("kubejs:pellet_antimatter", 1),
                        item("gtceu:legendarium_foil", 1),
                        item("gtceu:double_hikarium_plate", 1))
                .itemsOut(item("kubejs:supracausal_ram_wafer", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:raw_imprinted_resonatic_circuit_board", 300)
                .itemsIn(item("gtceu:circuit_compound_dust", 4), item("gtceu:magneto_resonatic_dust", 1))
                .itemsOut(item("kubejs:raw_imprinted_resonatic_circuit_board", 1))
                .eu(480)
                .data("euTier", 3)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:reactor_fuel_rod", 200)
                .itemsIn(catalyst(item("gtceu:cell_extruder_mold", 1)), item("gtceu:magnetic_steel_ingot", 1))
                .itemsOut(item("kubejs:reactor_fuel_rod", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:tungsten_carbide_reactor_fuel_rod", 200)
                .itemsIn(catalyst(item("gtceu:cell_extruder_mold", 1)),
                        item("gtceu:magnetic_neodymium_ingot", 1),
                        item("gtceu:tungsten_carbide_ingot", 1))
                .itemsOut(item("kubejs:tungsten_carbide_reactor_fuel_rod", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "kubejs:grindball_soapstone", 800)
                .itemsIn(catalyst(item("gtceu:ball_casting_mold", 1)), item("gtceu:soapstone_dust", 16), item("gtceu:soldering_alloy_ingot", 2))
                .itemsOut(sized(net.minecraft.world.item.crafting.Ingredient.fromJson(object("type", "forge:nbt", "item",
                        "kubejs:grindball_soapstone", "count", 1, "nbt", "{Damage:0}")), 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "kubejs:grindball_aluminium", 800)
                .itemsIn(catalyst(item("gtceu:ball_casting_mold", 1)), item("gtceu:aluminium_dust", 16), item("gtceu:soldering_alloy_ingot", 2))
                .itemsOut(sized(net.minecraft.world.item.crafting.Ingredient.fromJson(object("type", "forge:nbt", "item",
                        "kubejs:grindball_aluminium", "count", 1, "nbt", "{Damage:0}")), 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "ae2:logic_processor", 200)
                .itemsIn(catalyst(item("ae2:silicon_press", 1)),
                        catalyst(item("ae2:logic_processor_press", 1)),
                        tag("forge:plates/gold", 1),
                        item("ae2:silicon", 1),
                        tag("forge:plates/redstone", 1))
                .itemsOut(item("ae2:logic_processor", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "ae2:logic_processor1", 20)
                .itemsIn(catalyst(item("ae2:silicon_press", 1)),
                        catalyst(item("ae2:logic_processor_press", 1)),
                        item("gtceu:gold_dust", 1),
                        item("gtceu:silicon_dust", 1),
                        item("minecraft:redstone", 1))
                .itemsOut(item("ae2:logic_processor", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "ae2:calculation_processor", 200)
                .itemsIn(catalyst(item("ae2:silicon_press", 1)),
                        catalyst(item("ae2:calculation_processor_press", 1)),
                        tag("forge:plates/certus_quartz", 1),
                        item("ae2:silicon", 1),
                        tag("forge:plates/redstone", 1))
                .itemsOut(item("ae2:calculation_processor", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "ae2:calculation_processor1", 20)
                .itemsIn(catalyst(item("ae2:silicon_press", 1)),
                        catalyst(item("ae2:calculation_processor_press", 1)),
                        item("gtceu:certus_quartz_dust", 1),
                        item("gtceu:silicon_dust", 1),
                        item("minecraft:redstone", 1))
                .itemsOut(item("ae2:calculation_processor", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "ae2:engineering_processor1", 200)
                .itemsIn(catalyst(item("ae2:silicon_press", 1)),
                        catalyst(item("ae2:engineering_processor_press", 1)),
                        tag("forge:plates/diamond", 1),
                        item("ae2:silicon", 1),
                        tag("forge:plates/redstone", 1))
                .itemsOut(item("ae2:engineering_processor", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "ae2:engineering_processor", 20)
                .itemsIn(catalyst(item("ae2:silicon_press", 1)),
                        catalyst(item("ae2:engineering_processor_press", 1)),
                        item("gtceu:diamond_dust", 1),
                        item("gtceu:silicon_dust", 1),
                        item("minecraft:redstone", 1))
                .itemsOut(item("ae2:engineering_processor", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:fishbig_fabric", 200)
                .itemsIn(item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_foil", 64),
                        item("gtceu:shirabon_foil", 64),
                        item("kubejs:two_way_foil", 64),
                        item("gtceu:cosmic_foil", 64),
                        item("gtceu:cosmicneutronium_foil", 64),
                        item("gtceu:eternity_foil", 64))
                .itemsOut(item("kubejs:fishbig_fabric", 1))
                .eu(131941395333120L)
                .data("euTier", 14)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
    }
}
