package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2CentrifugeRecipes {

    private C2CentrifugeRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
        part2(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:centrifuge");
        recipe(type, "gtceu:free_electron_gas", 200)
                .itemsIn(catalyst(item("gtlcore:separation_electromagnet", 1)))
                .fluidsIn(fluid("gtceu:uu_matter", 1000))
                .fluidsOut(fluid("gtceu:free_electron_gas", 1000), fluid("gtceu:free_alpha_gas", 500))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:quark_gluon", 100)
                .itemsIn(catalyst(item("gtlcore:separation_electromagnet", 1)))
                .fluidsIn(fluid("gtceu:quark_gluon_plasma", 1000))
                .fluidsOut(fluid("gtceu:heavy_quarks", 200), fluid("gtceu:light_quarks", 600), fluid("gtceu:gluons", 200))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:nuclear_waste", 200)
                .itemsIn(item("kubejs:nuclear_waste", 1))
                .itemsOut(item("gtceu:tiny_plutonium_dust", 1),
                        item("gtceu:tiny_polonium_dust", 1),
                        item("gtceu:tiny_uranium_dust", 1),
                        item("gtceu:tiny_thorium_dust", 1),
                        item("gtceu:tiny_protactinium_dust", 1),
                        item("gtceu:tiny_neptunium_dust", 1))
                .eu(2048)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:iodine_dust", 200)
                .fluidsIn(fluid("gtceu:iodine_containing_slurry", 1000))
                .itemsOut(item("gtceu:iodine_dust", 1), item("gtceu:rock_salt_dust", 2))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:clean_bedrock_solution", 200)
                .fluidsIn(fluid("gtceu:bedrock_soot_solution", 2000))
                .itemsOut(item("gtceu:small_naquadah_dust", 1), item("gtceu:tiny_enriched_naquadah_dust", 1), item("gtceu:tiny_naquadria_dust", 1))
                .fluidsOut(fluid("gtceu:clean_bedrock_solution", 1000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:inert_residues_dust", 200)
                .itemsIn(catalyst(item("gtlcore:separation_electromagnet", 1)), item("gtceu:metal_residue_dust", 10))
                .fluidsIn(fluid("gtceu:distilled_water", 10000))
                .itemsOut(item("gtceu:inert_residues_dust", 1))
                .fluidsOut(fluid("gtceu:oxidized_residual_solution", 10000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:taranium_enriched_liquid_helium_3", 400)
                .itemsIn(catalyst(item("gtlcore:separation_electromagnet", 1)))
                .fluidsIn(fluid("gtceu:dusty_liquid_helium_iii", 1000))
                .fluidsOut(fluid("gtceu:taranium_enriched_liquid_helium_3", 500))
                .eu(3000)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:superheavyradox", 200)
                .fluidsIn(fluid("gtceu:superheavyradox", 1000))
                .fluidsOut(fluid("gtceu:heavyradox", 2000))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:dragon_element", 200)
                .fluidsIn(fluid("gtceu:turbid_dragon_blood", 1000))
                .itemsOut(item("gtceu:collagen_dust", 1))
                .fluidsOut(fluid("gtceu:dragon_element", 500))
                .eu(7680)
                .data("euTier", 5)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:titanium_50_tetrafluoride", 200)
                .fluidsIn(fluid("gtceu:titanium_tetrafluoride", 1000))
                .fluidsOut(fluid("gtceu:titanium_50_tetrafluoride", 10), fluid("gtceu:titanium_tetrafluoride", 990))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:tcetiedandelions", 200)
                .fluidsIn(fluid("gtceu:seaweedbroth", 1000))
                .itemsOut(item("kubejs:tcetiedandelions", 64))
                .eu(120)
                .data("euTier", 2)
                .condition(object("gravity", false, "height_threshold", 313, "type", "gravity"))
                .save(sink);
        recipe(type, "gtceu:flerovium", 290)
                .fluidsIn(fluid("gtceu:flyb_plasma", 1000))
                .fluidsOut(fluid("gtceu:flerovium", 288), fluid("gtceu:ytterbium_178", 288))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:fissioned_uranium_235_dust", 400)
                .itemsIn(item("gtceu:fissioned_uranium_235_dust", 1))
                .itemsOut(item("gtceu:tin_dust", 1), item("gtceu:technetium_dust", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:uranium_sulfate_waste_solution", 500)
                .fluidsIn(fluid("gtceu:uranium_sulfate_waste_solution", 1000))
                .itemsOut(item("gtceu:tiny_lead_dust", 1),
                        item("gtceu:tiny_barium_dust", 1),
                        item("gtceu:tiny_strontium_dust", 1),
                        item("gtceu:tiny_radium_dust", 1))
                .fluidsOut(fluid("gtceu:diluted_sulfuric_acid", 1000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:grade_1_purified_water", 200)
                .fluidsIn(fluid("minecraft:water", 1000))
                .itemsOut(chance(item("gtceu:small_stone_dust", 1), 5000, 10000, 0),
                        chance(item("gtceu:small_clay_dust", 1), 2000, 10000, 0),
                        chance(item("gtceu:small_calcite_dust", 1), 1000, 10000, 0),
                        chance(item("gtceu:small_salt_dust", 1), 1000, 10000, 0),
                        chance(item("gtceu:polyethylene_nugget", 1), 100, 10000, 0))
                .fluidsOut(fluid("gtceu:grade_1_purified_water", 900))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:rare_earth_chlorides", 200)
                .itemsIn(catalyst(item("gtceu:hv_item_magnet", 1)))
                .fluidsIn(fluid("gtceu:rare_earth_chlorides", 2000))
                .fluidsOut(fluid("gtceu:la_nd_oxides_solution", 250),
                        fluid("gtceu:sm_gd_oxides_solution", 250),
                        fluid("gtceu:tb_ho_oxides_solution", 250),
                        fluid("gtceu:er_lu_oxides_solution", 250),
                        fluid("gtceu:hydrochloric_acid", 1000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:neutronium_block", 800)
                .itemsIn(catalyst(item("gtceu:neutronium_nanoswarm", 1)), item("avaritia:neutron", 1))
                .itemsOut(item("gtceu:naquadah_dust", 9), item("gtceu:neutronium_dust", 9))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:depleted_reactor_uranium_simple", 40)
                .itemsIn(item("kubejs:depleted_reactor_uranium_simple", 1))
                .itemsOut(item("kubejs:reactor_fuel_rod", 1),
                        chance(item("gtceu:plutonium_dust", 6), 2500, 10000, 100),
                        chance(item("kubejs:nuclear_waste", 2), 1600, 10000, 500))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:depleted_reactor_uranium_dual", 80)
                .itemsIn(item("kubejs:depleted_reactor_uranium_dual", 1))
                .itemsOut(item("kubejs:reactor_fuel_rod", 2),
                        item("gtceu:steel_rod", 4),
                        chance(item("gtceu:plutonium_dust", 12), 2500, 10000, 100),
                        chance(item("kubejs:nuclear_waste", 4), 3600, 10000, 500))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:depleted_reactor_uranium_quad", 160)
                .itemsIn(item("kubejs:depleted_reactor_uranium_quad", 1))
                .itemsOut(item("kubejs:reactor_fuel_rod", 4),
                        item("gtceu:steel_rod", 12),
                        chance(item("gtceu:plutonium_dust", 24), 2500, 10000, 100),
                        chance(item("kubejs:nuclear_waste", 8), 8000, 10000, 500))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:depleted_reactor_thorium_simple", 40)
                .itemsIn(item("kubejs:depleted_reactor_thorium_simple", 1))
                .itemsOut(item("kubejs:reactor_fuel_rod", 1),
                        chance(item("gtceu:uranium_dust", 4), 4000, 10000, 500),
                        chance(item("kubejs:nuclear_waste", 2), 1600, 10000, 500))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:depleted_reactor_thorium_dual", 80)
                .itemsIn(item("kubejs:depleted_reactor_thorium_dual", 1))
                .itemsOut(item("kubejs:reactor_fuel_rod", 2),
                        item("gtceu:steel_rod", 4),
                        chance(item("gtceu:uranium_dust", 8), 4000, 10000, 500),
                        chance(item("kubejs:nuclear_waste", 4), 3600, 10000, 500))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:depleted_reactor_thorium_quad", 160)
                .itemsIn(item("kubejs:depleted_reactor_thorium_quad", 1))
                .itemsOut(item("kubejs:reactor_fuel_rod", 4),
                        item("gtceu:steel_rod", 12),
                        chance(item("gtceu:uranium_dust", 16), 4000, 10000, 500),
                        chance(item("kubejs:nuclear_waste", 8), 8000, 10000, 500))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:depleted_reactor_mox_simple", 40)
                .itemsIn(item("kubejs:depleted_reactor_mox_simple", 1))
                .itemsOut(item("kubejs:reactor_fuel_rod", 1),
                        chance(item("kubejs:nuclear_waste", 8), 2000, 10000, 1000),
                        chance(item("kubejs:nuclear_waste", 2), 1600, 10000, 500))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:depleted_reactor_mox_dual", 80)
                .itemsIn(item("kubejs:depleted_reactor_mox_dual", 1))
                .itemsOut(item("kubejs:reactor_fuel_rod", 2),
                        item("gtceu:steel_rod", 4),
                        chance(item("kubejs:nuclear_waste", 16), 2000, 10000, 1000),
                        chance(item("kubejs:nuclear_waste", 4), 3600, 10000, 500))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:depleted_reactor_mox_quad", 160)
                .itemsIn(item("kubejs:depleted_reactor_mox_quad", 1))
                .itemsOut(item("kubejs:reactor_fuel_rod", 4),
                        item("gtceu:steel_rod", 12),
                        chance(item("kubejs:nuclear_waste", 32), 2000, 10000, 1000),
                        chance(item("kubejs:nuclear_waste", 8), 8000, 10000, 500))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:depleted_reactor_naquadah_simple", 40)
                .itemsIn(item("kubejs:depleted_reactor_naquadah_simple", 1))
                .itemsOut(item("kubejs:tungsten_carbide_reactor_fuel_rod", 1),
                        chance(item("gtceu:plutonium_dust", 2), 8000, 10000, 200),
                        chance(item("kubejs:nuclear_waste", 2), 1600, 10000, 500))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:depleted_reactor_naquadah_dual", 80)
                .itemsIn(item("kubejs:depleted_reactor_naquadah_dual", 1))
                .itemsOut(item("kubejs:tungsten_carbide_reactor_fuel_rod", 2),
                        item("gtceu:tungsten_carbide_rod", 4),
                        chance(item("gtceu:plutonium_dust", 4), 8000, 10000, 200),
                        chance(item("kubejs:nuclear_waste", 4), 3600, 10000, 500))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
    }

    private static void part2(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:centrifuge");
        recipe(type, "kubejs:depleted_reactor_naquadah_quad", 160)
                .itemsIn(item("kubejs:depleted_reactor_naquadah_quad", 1))
                .itemsOut(item("kubejs:tungsten_carbide_reactor_fuel_rod", 4),
                        item("gtceu:tungsten_carbide_rod", 12),
                        chance(item("gtceu:plutonium_dust", 8), 8000, 10000, 200),
                        chance(item("kubejs:nuclear_waste", 8), 8000, 10000, 500))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:actinium_radium_nitrate_solution", 160)
                .itemsIn(catalyst(item("gtceu:trifluoroacetic_phosphate_ester_dust", 1)))
                .fluidsIn(fluid("gtceu:actinium_radium_nitrate_solution", 13000))
                .itemsOut(item("gtceu:actinium_nitrate_dust", 26),
                        item("gtceu:radium_nitrate_dust", 27),
                        chance(item("gtceu:francium_dust", 4), 2500, 10000, 0),
                        chance(item("gtceu:thorium_dust", 1), 2500, 10000, 0),
                        chance(item("gtceu:protactinium_dust", 2), 2500, 10000, 0),
                        chance(item("gtceu:radium_dust", 1), 2500, 10000, 0))
                .fluidsOut(fluid("minecraft:water", 13000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:heavily_fluorinated_trinium_solution", 350)
                .fluidsIn(fluid("gtceu:heavily_fluorinated_trinium_solution", 8000))
                .itemsOut(item("gtceu:trinium_tetrafluoride_dust", 60))
                .fluidsOut(fluid("gtceu:fluorine", 16000), fluid("gtceu:perfluorobenzene", 2000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
    }
}
