package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2VoidMinerRecipes {

    private C2VoidMinerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
        part2(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:void_miner");
        recipe(type, "gtceu:overworld_void_ore_1", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(1)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_bentonite", 3), 2000, 10000, 0),
                        chance(item("gtceu:raw_magnetite", 2), 2000, 10000, 0),
                        chance(item("gtceu:raw_olivine", 2), 2000, 10000, 0),
                        chance(item("gtceu:raw_glauconite_sand", 1), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_2", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(2)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_almandine", 9), 2000, 10000, 0),
                        chance(item("gtceu:raw_pyrope", 6), 2000, 10000, 0),
                        chance(item("gtceu:raw_sapphire", 3), 2000, 10000, 0),
                        chance(item("gtceu:raw_green_sapphire", 3), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_3", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(3)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_goethite", 3), 2000, 10000, 0),
                        chance(item("gtceu:raw_yellow_limonite", 12), 2000, 10000, 0),
                        chance(item("gtceu:raw_hematite", 12), 2000, 10000, 0),
                        chance(item("gtceu:raw_malachite", 6), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_4", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(4)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_soapstone", 6), 2000, 10000, 0),
                        chance(item("gtceu:raw_talc", 4), 2000, 10000, 0),
                        chance(item("gtceu:raw_glauconite_sand", 4), 2000, 10000, 0),
                        chance(item("gtceu:raw_pentlandite", 2), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_5", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(5)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_grossular", 3), 2000, 10000, 0),
                        chance(item("gtceu:raw_spessartine", 2), 2000, 10000, 0),
                        chance(item("gtceu:raw_pyrolusite", 2), 2000, 10000, 0),
                        chance(item("gtceu:raw_tantalite", 1), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_6", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(6)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_chalcopyrite", 13), 2000, 10000, 0),
                        chance(item("gtceu:raw_zeolite", 1), 2000, 10000, 0),
                        chance(item("gtceu:raw_cassiterite", 1), 2000, 10000, 0),
                        chance(item("gtceu:raw_realgar", 3), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_7", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(7)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_coal", 12), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_8", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(8)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_chalcopyrite", 2), 2000, 10000, 0),
                        chance(item("minecraft:raw_iron", 8), 2000, 10000, 0),
                        chance(item("gtceu:raw_pyrite", 8), 2000, 10000, 0),
                        chance(item("minecraft:raw_copper", 8), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_9", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(9)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_magnetite", 12), 2000, 10000, 0),
                        chance(item("gtceu:raw_vanadium_magnetite", 8), 2000, 10000, 0),
                        chance(item("minecraft:raw_gold", 4), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_10", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(10)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_lazurite", 6), 2000, 10000, 0),
                        chance(item("gtceu:raw_sodalite", 4), 2000, 10000, 0),
                        chance(item("gtceu:raw_lapis", 4), 2000, 10000, 0),
                        chance(item("gtceu:raw_calcite", 2), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_11", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(11)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_galena", 6), 2000, 10000, 0),
                        chance(item("gtceu:raw_silver", 4), 2000, 10000, 0),
                        chance(item("gtceu:raw_lead", 2), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_12", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(12)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_kyanite", 3), 2000, 10000, 0),
                        chance(item("gtceu:raw_mica", 2), 2000, 10000, 0),
                        chance(item("gtceu:raw_pollucite", 1), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_13", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(13)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_tin", 16), 2000, 10000, 0), chance(item("gtceu:raw_cassiterite", 8), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_14", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(14)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_red_garnet", 6), 2000, 10000, 0),
                        chance(item("gtceu:raw_yellow_garnet", 4), 2000, 10000, 0),
                        chance(item("gtceu:raw_amethyst", 4), 2000, 10000, 0),
                        chance(item("gtceu:raw_opal", 2), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_15", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(15)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_basaltic_mineral_sand", 12), 2000, 10000, 0),
                        chance(item("gtceu:raw_granitic_mineral_sand", 8), 2000, 10000, 0),
                        chance(item("gtceu:raw_fullers_earth", 8), 2000, 10000, 0),
                        chance(item("gtceu:raw_gypsum", 4), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_16", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(16)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_rock_salt", 8), 2000, 10000, 0),
                        chance(item("gtceu:raw_salt", 1), 2000, 10000, 0),
                        chance(item("gtceu:raw_lepidolite", 3), 2000, 10000, 0),
                        chance(item("gtceu:raw_spodumene", 3), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_17", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(17)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_redstone", 9), 2000, 10000, 0),
                        chance(item("gtceu:raw_ruby", 6), 2000, 10000, 0),
                        chance(item("gtceu:raw_cinnabar", 3), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_18", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(18)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_apatite", 6), 2000, 10000, 0), chance(item("gtceu:raw_tricalcium_phosphate", 4), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_19", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(19)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_cassiterite_sand", 12), 2000, 10000, 0),
                        chance(item("gtceu:raw_garnet_sand", 8), 2000, 10000, 0),
                        chance(item("gtceu:raw_asbestos", 8), 2000, 10000, 0),
                        chance(item("gtceu:raw_diatomite", 4), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_20", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(20)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_oilsands", 12), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_21", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(21)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_graphite", 6), 2000, 10000, 0),
                        chance(item("gtceu:raw_diamond", 4), 2000, 10000, 0),
                        chance(item("gtceu:raw_coal", 2), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:overworld_void_ore_22", 20)
                .itemsIn(catalyst(item("kubejs:overworld_data", 1)), catalyst(circuit(22)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_garnierite", 6), 2000, 10000, 0),
                        chance(item("gtceu:raw_nickel", 4), 2000, 10000, 0),
                        chance(item("gtceu:raw_cobaltite", 4), 2000, 10000, 0),
                        chance(item("gtceu:raw_pentlandite", 2), 2000, 10000, 0))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:nether_void_ore_1", 20)
                .itemsIn(catalyst(item("kubejs:nether_data", 2)), catalyst(circuit(1)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:green_sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_tetrahedrite", 14), 2000, 10000, 0),
                        chance(item("minecraft:raw_copper", 7), 2000, 10000, 0),
                        chance(item("gtceu:raw_stibnite", 4), 2000, 10000, 0))
                .eu(3840)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:nether_void_ore_2", 20)
                .itemsIn(catalyst(item("kubejs:nether_data", 2)), catalyst(circuit(2)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:green_sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_bastnasite", 5), 2000, 10000, 0),
                        chance(item("gtceu:raw_molybdenum", 2), 2000, 10000, 0),
                        chance(item("gtceu:raw_neodymium", 2), 2000, 10000, 0),
                        chance(item("gtceu:raw_monazite", 2), 2000, 10000, 0))
                .eu(3840)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:nether_void_ore_3", 20)
                .itemsIn(catalyst(item("kubejs:nether_data", 2)), catalyst(circuit(3)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:green_sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_redstone", 9), 2000, 10000, 0),
                        chance(item("gtceu:raw_ruby", 6), 2000, 10000, 0),
                        chance(item("gtceu:raw_cinnabar", 3), 2000, 10000, 0))
                .eu(3840)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:nether_void_ore_4", 20)
                .itemsIn(catalyst(item("kubejs:nether_data", 2)), catalyst(circuit(4)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:green_sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_saltpeter", 6), 2000, 10000, 0),
                        chance(item("gtceu:raw_diatomite", 4), 2000, 10000, 0),
                        chance(item("gtceu:raw_electrotine", 4), 2000, 10000, 0),
                        chance(item("gtceu:raw_alunite", 2), 2000, 10000, 0))
                .eu(3840)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:nether_void_ore_5", 20)
                .itemsIn(catalyst(item("kubejs:nether_data", 2)), catalyst(circuit(5)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:green_sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_beryllium", 5), 2000, 10000, 0), chance(item("gtceu:raw_emerald", 6), 2000, 10000, 0))
                .eu(3840)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:nether_void_ore_6", 20)
                .itemsIn(catalyst(item("kubejs:nether_data", 2)), catalyst(circuit(6)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:green_sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_grossular", 3), 2000, 10000, 0),
                        chance(item("gtceu:raw_pyrolusite", 2), 2000, 10000, 0),
                        chance(item("gtceu:raw_tantalite", 1), 2000, 10000, 0))
                .eu(3840)
                .data("euTier", 5)
                .save(sink);
    }

    private static void part2(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:void_miner");
        recipe(type, "gtceu:nether_void_ore_7", 20)
                .itemsIn(catalyst(item("kubejs:nether_data", 2)), catalyst(circuit(7)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:green_sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_wulfenite", 8), 2000, 10000, 0),
                        chance(item("gtceu:raw_molybdenite", 5), 2000, 10000, 0),
                        chance(item("gtceu:raw_molybdenum", 3), 2000, 10000, 0),
                        chance(item("gtceu:raw_powellite", 3), 2000, 10000, 0))
                .eu(3840)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:nether_void_ore_8", 20)
                .itemsIn(catalyst(item("kubejs:nether_data", 2)), catalyst(circuit(8)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:green_sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_goethite", 5), 2000, 10000, 0),
                        chance(item("gtceu:raw_yellow_limonite", 3), 2000, 10000, 0),
                        chance(item("gtceu:raw_hematite", 3), 2000, 10000, 0),
                        chance(item("minecraft:raw_gold", 2), 2000, 10000, 0))
                .eu(3840)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:nether_void_ore_9", 20)
                .itemsIn(catalyst(item("kubejs:nether_data", 2)), catalyst(circuit(9)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:green_sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_quartzite", 6), 2000, 10000, 0),
                        chance(item("gtceu:raw_certus_quartz", 4), 2000, 10000, 0),
                        chance(item("gtceu:raw_barite", 2), 2000, 10000, 0))
                .eu(3840)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:nether_void_ore_10", 20)
                .itemsIn(catalyst(item("kubejs:nether_data", 2)), catalyst(circuit(10)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:green_sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_blue_topaz", 11), 2000, 10000, 0),
                        chance(item("gtceu:raw_topaz", 7), 2000, 10000, 0),
                        chance(item("gtceu:raw_chalcocite", 7), 2000, 10000, 0),
                        chance(item("gtceu:raw_bornite", 4), 2000, 10000, 0))
                .eu(3840)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:nether_void_ore_11", 20)
                .itemsIn(catalyst(item("kubejs:nether_data", 2)), catalyst(circuit(11)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:green_sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_nether_quartz", 12), 2000, 10000, 0), chance(item("gtceu:raw_quartzite", 4), 2000, 10000, 0))
                .eu(3840)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:nether_void_ore_12", 20)
                .itemsIn(catalyst(item("kubejs:nether_data", 2)), catalyst(circuit(12)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:green_sapphire_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_sulfur", 15), 2000, 10000, 0),
                        chance(item("gtceu:raw_pyrite", 10), 2000, 10000, 0),
                        chance(item("gtceu:raw_sphalerite", 5), 2000, 10000, 0))
                .eu(3840)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:end_void_ore_1", 20)
                .itemsIn(catalyst(item("kubejs:end_data", 4)), catalyst(circuit(1)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:ruby_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_magnetite", 9), 2000, 10000, 0),
                        chance(item("gtceu:raw_vanadium_magnetite", 6), 2000, 10000, 0),
                        chance(item("gtceu:raw_chromite", 6), 2000, 10000, 0),
                        chance(item("minecraft:raw_gold", 3), 2000, 10000, 0))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:end_void_ore_2", 20)
                .itemsIn(catalyst(item("kubejs:end_data", 4)), catalyst(circuit(2)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:ruby_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_bauxite", 8), 2000, 10000, 0),
                        chance(item("gtceu:raw_ilmenite", 4), 2000, 10000, 0),
                        chance(item("gtceu:raw_aluminium", 4), 2000, 10000, 0))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:end_void_ore_3", 20)
                .itemsIn(catalyst(item("kubejs:end_data", 4)), catalyst(circuit(3)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:ruby_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_bornite", 3), 2000, 10000, 0),
                        chance(item("gtceu:raw_cooperite", 2), 2000, 10000, 0),
                        chance(item("gtceu:raw_platinum", 2), 2000, 10000, 0),
                        chance(item("gtceu:raw_palladium", 1), 2000, 10000, 0))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:end_void_ore_4", 20)
                .itemsIn(catalyst(item("kubejs:end_data", 4)), catalyst(circuit(4)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:ruby_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_scheelite", 6), 2000, 10000, 0),
                        chance(item("gtceu:raw_tungstate", 4), 2000, 10000, 0),
                        chance(item("gtceu:raw_lithium", 2), 2000, 10000, 0))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:end_void_ore_5", 20)
                .itemsIn(catalyst(item("kubejs:end_data", 4)), catalyst(circuit(5)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:ruby_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_pitchblende", 9), 2000, 10000, 0), chance(item("gtceu:raw_uraninite", 6), 2000, 10000, 0))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:end_void_ore_6", 20)
                .itemsIn(catalyst(item("kubejs:end_data", 4)), catalyst(circuit(6)))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000), fluid("gtceu:ruby_slurry", 20))
                .itemsOut(chance(item("gtceu:raw_naquadah", 9), 2000, 10000, 0), chance(item("gtceu:raw_plutonium", 3), 2000, 10000, 0))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
    }
}
