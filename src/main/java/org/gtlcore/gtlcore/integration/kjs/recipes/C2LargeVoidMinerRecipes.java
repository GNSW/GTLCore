package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2LargeVoidMinerRecipes {

    private C2LargeVoidMinerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
        part2(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:large_void_miner");
        recipe(type, "overworld_void_ore_kubejs:olivine_vein_essence", 200)
                .itemsIn(item("kubejs:olivine_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:bentonite_ore", 60),
                        item("gtceu:magnetite_ore", 40),
                        item("gtceu:olivine_ore", 40),
                        item("gtceu:glauconite_sand_ore", 20))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:sapphire_vein_essence", 200)
                .itemsIn(item("kubejs:sapphire_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:almandine_ore", 180),
                        item("gtceu:pyrope_ore", 120),
                        item("gtceu:sapphire_ore", 60),
                        item("gtceu:green_sapphire_ore", 60))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:iron_vein_essence", 200)
                .itemsIn(item("kubejs:iron_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:goethite_ore", 60),
                        item("gtceu:yellow_limonite_ore", 240),
                        item("gtceu:hematite_ore", 240),
                        item("gtceu:malachite_ore", 120))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:lubricant_vein_essence", 200)
                .itemsIn(item("kubejs:lubricant_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:soapstone_ore", 120),
                        item("gtceu:talc_ore", 80),
                        item("gtceu:glauconite_sand_ore", 80),
                        item("gtceu:pentlandite_ore", 40))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:manganese_vein_ow_essence", 200)
                .itemsIn(item("kubejs:manganese_vein_ow_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:grossular_ore", 60),
                        item("gtceu:spessartine_ore", 40),
                        item("gtceu:pyrolusite_ore", 40),
                        item("gtceu:tantalite_ore", 20))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:copper_tin_vein_essence", 200)
                .itemsIn(item("kubejs:copper_tin_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:chalcopyrite_ore", 250),
                        item("gtceu:zeolite_ore", 10),
                        item("gtceu:cassiterite_ore", 10),
                        item("gtceu:realgar_ore", 50))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:coal_vein_essence", 200)
                .itemsIn(item("kubejs:coal_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:coal_ore", 240))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:copper_vein_essence", 200)
                .itemsIn(item("kubejs:copper_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:chalcopyrite_ore", 40), item("gtceu:iron_ore", 160), item("gtceu:pyrite_ore", 160),
                        item("gtceu:copper_ore", 160))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:magnetite_vein_ow_essence", 200)
                .itemsIn(item("kubejs:magnetite_vein_ow_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:magnetite_ore", 240), item("gtceu:vanadium_magnetite_ore", 160), item("gtceu:gold_ore", 80))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:lapis_vein_essence", 200)
                .itemsIn(item("kubejs:lapis_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:lazurite_ore", 120), item("gtceu:sodalite_ore", 80), item("gtceu:lapis_ore", 80), item("gtceu:calcite_ore", 40))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:galena_vein_essence", 200)
                .itemsIn(item("kubejs:galena_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:galena_ore", 120), item("gtceu:silver_ore", 80), item("gtceu:lead_ore", 40))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:mica_vein_essence", 200)
                .itemsIn(item("kubejs:mica_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:kyanite_ore", 60), item("gtceu:mica_ore", 40), item("gtceu:bauxite_ore", 40), item("gtceu:pollucite_ore", 20))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:cassiterite_vein_essence", 200)
                .itemsIn(item("kubejs:cassiterite_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:tin_ore", 320), item("gtceu:cassiterite_ore", 160))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:garnet_vein_essence", 200)
                .itemsIn(item("kubejs:garnet_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:red_garnet_ore", 120),
                        item("gtceu:yellow_garnet_ore", 80),
                        item("gtceu:amethyst_ore", 80),
                        item("gtceu:opal_ore", 40))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:mineral_sand_vein_essence", 200)
                .itemsIn(item("kubejs:mineral_sand_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:basaltic_mineral_sand_ore", 240),
                        item("gtceu:granitic_mineral_sand_ore", 160),
                        item("gtceu:fullers_earth_ore", 160),
                        item("gtceu:gypsum_ore", 80))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:salts_vein_essence", 200)
                .itemsIn(item("kubejs:salts_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:rock_salt_ore", 150),
                        item("gtceu:salt_ore", 10),
                        item("gtceu:lepidolite_ore", 50),
                        item("gtceu:spodumene_ore", 50))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:redstone_vein_ow_essence", 200)
                .itemsIn(item("kubejs:redstone_vein_ow_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:redstone_ore", 180), item("gtceu:ruby_ore", 120), item("gtceu:cinnabar_ore", 60))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:apatite_vein_essence", 200)
                .itemsIn(item("kubejs:apatite_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:apatite_ore", 120), item("gtceu:tricalcium_phosphate_ore", 80), item("gtceu:pyrochlore_ore", 40))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:garnet_tin_vein_essence", 200)
                .itemsIn(item("kubejs:garnet_tin_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:cassiterite_sand_ore", 240),
                        item("gtceu:garnet_sand_ore", 160),
                        item("gtceu:asbestos_ore", 160),
                        item("gtceu:diatomite_ore", 80))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:oilsands_vein_essence", 200)
                .itemsIn(item("kubejs:oilsands_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:oilsands_ore", 240))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:diamond_vein_essence", 200)
                .itemsIn(item("kubejs:diamond_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:graphite_ore", 120), item("gtceu:diamond_ore", 80), item("gtceu:coal_ore", 40))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "overworld_void_ore_kubejs:nickel_vein_essence", 200)
                .itemsIn(item("kubejs:nickel_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:garnierite_ore", 120),
                        item("gtceu:nickel_ore", 80),
                        item("gtceu:cobaltite_ore", 80),
                        item("gtceu:pentlandite_ore", 40))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "nether_void_ore_kubejs:tetrahedrite_vein_essence", 200)
                .itemsIn(item("kubejs:tetrahedrite_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:netherrack_tetrahedrite_ore", 280),
                        item("gtceu:netherrack_copper_ore", 140),
                        item("gtceu:netherrack_stibnite_ore", 70))
                .eu(61440)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "nether_void_ore_kubejs:monazite_vein_essence", 200)
                .itemsIn(item("kubejs:monazite_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:netherrack_bastnasite_ore", 90),
                        item("gtceu:netherrack_molybdenum_ore", 30),
                        item("gtceu:netherrack_neodymium_ore", 30),
                        item("gtceu:netherrack_monazite_ore", 30))
                .eu(61440)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "nether_void_ore_kubejs:redstone_vein_essence", 200)
                .itemsIn(item("kubejs:redstone_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:netherrack_redstone_ore", 180),
                        item("gtceu:netherrack_ruby_ore", 120),
                        item("gtceu:netherrack_cinnabar_ore", 60),
                        item("gtceu:netherrack_rubidium_ore", 20))
                .eu(61440)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "nether_void_ore_kubejs:saltpeter_vein_essence", 200)
                .itemsIn(item("kubejs:saltpeter_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:netherrack_saltpeter_ore", 120),
                        item("gtceu:netherrack_diatomite_ore", 80),
                        item("gtceu:netherrack_electrotine_ore", 80),
                        item("gtceu:netherrack_alunite_ore", 40))
                .eu(61440)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "nether_void_ore_kubejs:beryllium_vein_essence", 200)
                .itemsIn(item("kubejs:beryllium_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:netherrack_beryllium_ore", 90),
                        item("gtceu:netherrack_emerald_ore", 120),
                        item("gtceu:netherrack_celestine_ore", 20))
                .eu(61440)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "nether_void_ore_kubejs:manganese_vein_essence", 200)
                .itemsIn(item("kubejs:manganese_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:netherrack_grossular_ore", 60),
                        item("gtceu:netherrack_pyrolusite_ore", 40),
                        item("gtceu:netherrack_tantalite_ore", 20),
                        item("gtceu:netherrack_zircon_ore", 20))
                .eu(61440)
                .data("euTier", 7)
                .save(sink);
    }

    private static void part2(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:large_void_miner");
        recipe(type, "nether_void_ore_kubejs:molybdenum_vein_essence", 200)
                .itemsIn(item("kubejs:molybdenum_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:netherrack_wulfenite_ore", 150),
                        item("gtceu:netherrack_molybdenite_ore", 100),
                        item("gtceu:netherrack_molybdenum_ore", 50),
                        item("gtceu:netherrack_powellite_ore", 50))
                .eu(61440)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "nether_void_ore_kubejs:banded_iron_vein_essence", 200)
                .itemsIn(item("kubejs:banded_iron_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:netherrack_goethite_ore", 90),
                        item("gtceu:netherrack_yellow_limonite_ore", 60),
                        item("gtceu:netherrack_hematite_ore", 60),
                        item("gtceu:netherrack_gold_ore", 30))
                .eu(61440)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "nether_void_ore_kubejs:certus_quartz_essence", 200)
                .itemsIn(item("kubejs:certus_quartz_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:netherrack_quartzite_ore", 120),
                        item("gtceu:netherrack_certus_quartz_ore", 80),
                        item("gtceu:netherrack_barite_ore", 40))
                .eu(61440)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "nether_void_ore_kubejs:topaz_vein_essence", 200)
                .itemsIn(item("kubejs:topaz_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:netherrack_blue_topaz_ore", 210),
                        item("gtceu:netherrack_topaz_ore", 140),
                        item("gtceu:netherrack_chalcocite_ore", 140),
                        item("gtceu:netherrack_bornite_ore", 70))
                .eu(61440)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "nether_void_ore_kubejs:nether_quartz_vein_essence", 200)
                .itemsIn(item("kubejs:nether_quartz_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:netherrack_nether_quartz_ore", 240),
                        item("gtceu:netherrack_quartzite_ore", 80),
                        item("minecraft:ancient_debris", 50))
                .eu(61440)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "nether_void_ore_kubejs:sulfur_vein_essence", 200)
                .itemsIn(item("kubejs:sulfur_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:netherrack_sulfur_ore", 300),
                        item("gtceu:netherrack_pyrite_ore", 200),
                        item("gtceu:netherrack_sphalerite_ore", 100),
                        item("gtceu:netherrack_indium_ore", 20))
                .eu(61440)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "end_void_ore_kubejs:magnetite_vein_end_essence", 200)
                .itemsIn(item("kubejs:magnetite_vein_end_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:endstone_magnetite_ore", 180),
                        item("gtceu:endstone_vanadium_magnetite_ore", 120),
                        item("gtceu:endstone_chromite_ore", 120),
                        item("gtceu:endstone_gold_ore", 60))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "end_void_ore_kubejs:bauxite_vein_end_essence", 200)
                .itemsIn(item("kubejs:bauxite_vein_end_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:endstone_bauxite_ore", 160),
                        item("gtceu:endstone_ilmenite_ore", 80),
                        item("gtceu:endstone_aluminium_ore", 80),
                        item("gtceu:endstone_titanium_ore", 30))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "end_void_ore_kubejs:sheldonite_vein_essence", 200)
                .itemsIn(item("kubejs:sheldonite_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:endstone_bornite_ore", 60),
                        item("gtceu:endstone_cooperite_ore", 40),
                        item("gtceu:endstone_platinum_ore", 40),
                        item("gtceu:endstone_palladium_ore", 20))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "end_void_ore_kubejs:scheelite_vein_essence", 200)
                .itemsIn(item("kubejs:scheelite_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:endstone_scheelite_ore", 120),
                        item("gtceu:endstone_tungstate_ore", 80),
                        item("gtceu:endstone_lithium_ore", 40),
                        item("gtceu:endstone_tellurium_ore", 20))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "end_void_ore_kubejs:pitchblende_vein_end_essence", 200)
                .itemsIn(item("kubejs:pitchblende_vein_end_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:endstone_pitchblende_ore", 180),
                        item("gtceu:endstone_uraninite_ore", 120),
                        item("gtceu:endstone_tungsten_ore", 30))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "end_void_ore_kubejs:naquadah_vein_essence", 200)
                .itemsIn(item("kubejs:naquadah_vein_essence", 1))
                .fluidsIn(fluid("gtceu:drilling_fluid", 1000000))
                .itemsOut(item("gtceu:endstone_naquadah_ore", 180),
                        item("gtceu:endstone_enriched_naquadah_ore", 80),
                        item("gtceu:endstone_plutonium_ore", 60),
                        item("gtceu:endstone_trinium_compound_ore", 40))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
    }
}
