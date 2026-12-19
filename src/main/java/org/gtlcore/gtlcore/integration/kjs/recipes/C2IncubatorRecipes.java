package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2IncubatorRecipes {

    private C2IncubatorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
        part2(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:incubator");
        recipe(type, "kubejs:variation_wood", 2400)
                .itemsIn(item("kubejs:barnarda_log", 64),
                        item("minecraft:crimson_stem", 16),
                        tag("forge:dusts/wood", 64),
                        item("gtceu:lapotron_dust", 1))
                .fluidsIn(fluid("gtceu:unknowwater", 10000), fluid("gtceu:biomass", 1000))
                .itemsOut(item("kubejs:variation_wood", 64))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "kubejs:variation_wood1", 2400)
                .itemsIn(item("kubejs:barnarda_log", 64),
                        item("minecraft:warped_stem", 16),
                        tag("forge:dusts/wood", 64),
                        item("gtceu:lapotron_dust", 1))
                .fluidsIn(fluid("gtceu:unknowwater", 10000), fluid("gtceu:biomass", 1000))
                .itemsOut(item("kubejs:variation_wood", 64))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:xenoxene", 2400)
                .itemsIn(item("gtceu:antimony_trioxide_dust", 16), item("gtceu:osmium_dust", 16))
                .fluidsIn(fluid("gtceu:oil", 20000))
                .fluidsOut(fluid("gtceu:xenoxene", 20000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "kubejs:dragon_cells", 1600)
                .itemsIn(item("kubejs:dragon_stem_cells", 64), item("gtceu:naquadria_dust", 16))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 10000), fluid("gtceu:mutagen", 10000))
                .itemsOut(item("kubejs:dragon_cells", 64))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "overworld_e_kubejs:olivine_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/bentonite", 6),
                        tag("forge:ores/magnetite", 4),
                        tag("forge:ores/olivine", 4),
                        tag("forge:ores/glauconite_sand", 2))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:olivine_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:sapphire_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/almandine", 18),
                        tag("forge:ores/pyrope", 12),
                        tag("forge:ores/sapphire", 6),
                        tag("forge:ores/green_sapphire", 6))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:sapphire_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:iron_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/goethite", 6),
                        tag("forge:ores/yellow_limonite", 24),
                        tag("forge:ores/hematite", 24),
                        tag("forge:ores/malachite", 12))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:iron_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:lubricant_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/soapstone", 12),
                        tag("forge:ores/talc", 8),
                        tag("forge:ores/glauconite_sand", 8),
                        tag("forge:ores/pentlandite", 4))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:lubricant_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:manganese_vein_ow_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/grossular", 6),
                        tag("forge:ores/spessartine", 4),
                        tag("forge:ores/pyrolusite", 4),
                        tag("forge:ores/tantalite", 2))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:manganese_vein_ow_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:copper_tin_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/chalcopyrite", 25),
                        tag("forge:ores/zeolite", 1),
                        tag("forge:ores/cassiterite", 1),
                        tag("forge:ores/realgar", 5))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:copper_tin_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:coal_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)), item("kubejs:essence_seed", 1), tag("forge:ores/coal", 24))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:coal_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:copper_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/chalcopyrite", 4),
                        tag("forge:ores/iron", 16),
                        tag("forge:ores/pyrite", 16),
                        tag("forge:ores/copper", 16))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:copper_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:magnetite_vein_ow_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/magnetite", 24),
                        tag("forge:ores/vanadium_magnetite", 16),
                        tag("forge:ores/gold", 8))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:magnetite_vein_ow_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:lapis_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/lazurite", 12),
                        tag("forge:ores/sodalite", 8),
                        tag("forge:ores/lapis", 8),
                        tag("forge:ores/calcite", 4))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:lapis_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:galena_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/galena", 12),
                        tag("forge:ores/silver", 8),
                        tag("forge:ores/lead", 4))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:galena_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:mica_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/kyanite", 6),
                        tag("forge:ores/mica", 4),
                        tag("forge:ores/bauxite", 4),
                        tag("forge:ores/pollucite", 2))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:mica_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:cassiterite_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/tin", 32),
                        tag("forge:ores/cassiterite", 16))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:cassiterite_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:garnet_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/red_garnet", 12),
                        tag("forge:ores/yellow_garnet", 8),
                        tag("forge:ores/amethyst", 8),
                        tag("forge:ores/opal", 4))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:garnet_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:mineral_sand_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/basaltic_mineral_sand", 24),
                        tag("forge:ores/granitic_mineral_sand", 16),
                        tag("forge:ores/fullers_earth", 16),
                        tag("forge:ores/gypsum", 8))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:mineral_sand_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:salts_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/rock_salt", 15),
                        tag("forge:ores/salt", 1),
                        tag("forge:ores/lepidolite", 5),
                        tag("forge:ores/spodumene", 5))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:salts_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:redstone_vein_ow_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/redstone", 18),
                        tag("forge:ores/ruby", 12),
                        tag("forge:ores/cinnabar", 6))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:redstone_vein_ow_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:apatite_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/apatite", 12),
                        tag("forge:ores/tricalcium_phosphate", 8),
                        tag("forge:ores/pyrochlore", 4))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:apatite_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:garnet_tin_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/cassiterite_sand", 24),
                        tag("forge:ores/garnet_sand", 16),
                        tag("forge:ores/asbestos", 16),
                        tag("forge:ores/diatomite", 8))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:garnet_tin_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:oilsands_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)), item("kubejs:essence_seed", 1), tag("forge:ores/oilsands", 24))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:oilsands_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:diamond_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/graphite", 12),
                        tag("forge:ores/diamond", 8))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:diamond_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "overworld_e_kubejs:nickel_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:overworld_data", 16)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/garnierite", 12),
                        tag("forge:ores/nickel", 8),
                        tag("forge:ores/cobaltite", 8),
                        tag("forge:ores/pentlandite", 4))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:nickel_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "nether_e_kubejs:tetrahedrite_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:nether_data", 32)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/tetrahedrite", 28),
                        tag("forge:ores/copper", 14),
                        tag("forge:ores/stibnite", 7))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:tetrahedrite_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "nether_e_kubejs:monazite_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:nether_data", 32)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/bastnasite", 9),
                        tag("forge:ores/molybdenum", 3),
                        tag("forge:ores/neodymium", 3))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:monazite_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
    }

    private static void part2(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:incubator");
        recipe(type, "nether_e_kubejs:redstone_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:nether_data", 32)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/redstone", 18),
                        tag("forge:ores/ruby", 12),
                        tag("forge:ores/cinnabar", 6))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:redstone_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "nether_e_kubejs:saltpeter_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:nether_data", 32)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/saltpeter", 12),
                        tag("forge:ores/diatomite", 8),
                        tag("forge:ores/electrotine", 8),
                        tag("forge:ores/alunite", 4))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:saltpeter_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "nether_e_kubejs:beryllium_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:nether_data", 32)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/beryllium", 9),
                        tag("forge:ores/emerald", 12))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:beryllium_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "nether_e_kubejs:manganese_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:nether_data", 32)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/grossular", 6),
                        tag("forge:ores/pyrolusite", 4),
                        tag("forge:ores/tantalite", 2))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:manganese_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "nether_e_kubejs:molybdenum_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:nether_data", 32)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/wulfenite", 15),
                        tag("forge:ores/molybdenite", 1),
                        tag("forge:ores/molybdenum", 5),
                        tag("forge:ores/powellite", 5))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:molybdenum_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "nether_e_kubejs:banded_iron_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:nether_data", 32)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/goethite", 9),
                        tag("forge:ores/yellow_limonite", 6),
                        tag("forge:ores/hematite", 6),
                        tag("forge:ores/gold", 3))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:banded_iron_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "nether_e_kubejs:certus_quartz_essence", 12000)
                .itemsIn(catalyst(item("kubejs:nether_data", 32)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/quartzite", 12),
                        tag("forge:ores/certus_quartz", 8),
                        tag("forge:ores/barite", 4))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:certus_quartz_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "nether_e_kubejs:topaz_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:nether_data", 32)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/blue_topaz", 21),
                        tag("forge:ores/topaz", 14),
                        tag("forge:ores/chalcocite", 14),
                        tag("forge:ores/bornite", 7))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:topaz_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "nether_e_kubejs:nether_quartz_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:nether_data", 32)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/nether_quartz", 24),
                        tag("forge:ores/quartzite", 8),
                        item("minecraft:ancient_debris", 5))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:nether_quartz_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "nether_e_kubejs:sulfur_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:nether_data", 32)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/sulfur", 3),
                        tag("forge:ores/pyrite", 2),
                        tag("forge:ores/sphalerite", 1))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:sulfur_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "end_e_kubejs:magnetite_vein_end_essence", 12000)
                .itemsIn(catalyst(item("kubejs:end_data", 64)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/magnetite", 18),
                        tag("forge:ores/vanadium_magnetite", 12),
                        tag("forge:ores/chromite", 12),
                        tag("forge:ores/gold", 6))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:magnetite_vein_end_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "end_e_kubejs:bauxite_vein_end_essence", 12000)
                .itemsIn(catalyst(item("kubejs:end_data", 64)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/bauxite", 16),
                        tag("forge:ores/ilmenite", 8),
                        tag("forge:ores/aluminium", 8))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:bauxite_vein_end_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "end_e_kubejs:sheldonite_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:end_data", 64)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/bornite", 6),
                        tag("forge:ores/cooperite", 4),
                        tag("forge:ores/platinum", 4),
                        tag("forge:ores/palladium", 2))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:sheldonite_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "end_e_kubejs:scheelite_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:end_data", 64)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/scheelite", 12),
                        tag("forge:ores/tungstate", 8),
                        tag("forge:ores/lithium", 4))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:scheelite_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "end_e_kubejs:pitchblende_vein_end_essence", 12000)
                .itemsIn(catalyst(item("kubejs:end_data", 64)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/pitchblende", 18),
                        tag("forge:ores/uraninite", 12))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:pitchblende_vein_end_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "end_e_kubejs:naquadah_vein_essence", 12000)
                .itemsIn(catalyst(item("kubejs:end_data", 64)),
                        item("kubejs:essence_seed", 1),
                        tag("forge:ores/naquadah", 18),
                        tag("forge:ores/plutonium", 6))
                .fluidsIn(fluid("gtceu:biomass", 10000), fluid("gtceu:milk", 10000))
                .itemsOut(item("kubejs:naquadah_vein_essence", 64))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:space_essence", 1200)
                .itemsIn(tag("kubjes:vein_essence", 1), item("ae2:sky_dust", 1), item("gtceu:tiny_nether_star_dust", 1))
                .fluidsIn(fluid("gtceu:biomass", 100), fluid("gtceu:sterilized_growth_medium", 100))
                .itemsOut(item("kubejs:space_essence", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:cow_spawn_egg", 1200)
                .itemsIn(item("minecraft:beef", 4), item("minecraft:bone", 4), item("minecraft:leather", 4))
                .fluidsIn(fluid("gtceu:milk", 1000))
                .itemsOut(item("minecraft:cow_spawn_egg", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:chorus_fruit", 1200)
                .itemsIn(catalyst(item("minecraft:chorus_flower", 64)))
                .fluidsIn(fluid("gtceu:unknowwater", 1000), fluid("gtceu:ender_pearl", 100))
                .itemsOut(item("minecraft:chorus_fruit", 64))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:echo", 2400)
                .itemsIn(catalyst(item("minecraft:sculk_shrieker", 64)),
                        catalyst(item("minecraft:sculk_sensor", 64)),
                        item("minecraft:dirt", 64),
                        item("minecraft:sculk_vein", 64))
                .fluidsIn(fluid("gtceu:unknowwater", 1000), fluid("gtceu:xpjuice", 1000))
                .itemsOut(item("minecraft:sculk", 64))
                .fluidsOut(fluid("gtceu:echo_shard", 10000))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:biomediumraw", 1200)
                .itemsIn(item("gtceu:stem_cells", 64), item("kubejs:tcetieseaweedextract", 16), item("gtceu:tritanium_dust", 1))
                .fluidsIn(fluid("gtceu:raw_growth_medium", 1000))
                .fluidsOut(fluid("gtceu:biomediumraw", 1000))
                .eu(1920)
                .data("euTier", 4)
                .condition(object("gravity", true, "height_threshold", 313, "type", "gravity"))
                .save(sink);
        recipe(type, "gtceu:biomediumraw1", 1200)
                .itemsIn(item("kubejs:biological_cells", 64), item("kubejs:tcetieseaweedextract", 16), item("gtceu:tritanium_dust", 1))
                .fluidsIn(fluid("gtceu:raw_growth_medium", 10000))
                .fluidsOut(fluid("gtceu:biomediumraw", 10000))
                .eu(1920)
                .data("euTier", 4)
                .condition(object("gravity", true, "height_threshold", 313, "type", "gravity"))
                .save(sink);
        recipe(type, "gtceu:seaweedbroth", 4800)
                .itemsIn(item("minecraft:kelp", 64), item("gtceu:alien_algae_dust", 20), item("gtceu:energium_dust", 8),
                        item("gtceu:mithril_dust", 1))
                .fluidsIn(fluid("gtceu:unknownnutrientagar", 50000), fluid("gtceu:methane", 50000))
                .fluidsOut(fluid("gtceu:seaweedbroth", 50000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "kubejs:biological_cells", 800)
                .itemsIn(item("gtceu:stem_cells", 64), item("gtceu:enriched_naquadah_dust", 1))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 1000), fluid("gtceu:mutagen", 1000))
                .itemsOut(item("kubejs:biological_cells", 64))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:stem_cells", 300)
                .itemsIn(chance(item("kubejs:glacio_spirit", 1), 6000, 10000, 500), item("gtceu:osmiridium_dust", 1))
                .fluidsIn(fluid("gtceu:sterilized_growth_medium", 500), fluid("gtceu:bacteria", 500))
                .itemsOut(item("gtceu:stem_cells", 32))
                .fluidsOut(fluid("gtceu:bacterial_sludge", 500))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("gravity", true, "height_threshold", 313, "type", "gravity"))
                .save(sink);
        recipe(type, "kubejs:glacio_spirit", 2000)
                .itemsIn(chance(item("kubejs:glacio_spirit", 4), 1000, 10000, 100), item("gtceu:celestine_dust", 16), item("kubejs:essence", 1))
                .fluidsIn(fluid("ad_astra:cryo_fuel", 100), fluid("gtceu:ice", 900))
                .itemsOut(item("kubejs:glacio_spirit", 64))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
    }
}
