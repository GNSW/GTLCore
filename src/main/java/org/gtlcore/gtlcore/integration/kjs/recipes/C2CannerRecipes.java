package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2CannerRecipes {

    private C2CannerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:canner");
        recipe(type, "kubejs:rhenium_plasma_containment_cell", 20)
                .itemsIn(catalyst(item("gtceu:naquadah_nanoswarm", 1)), item("kubejs:plasma_containment_cell", 1))
                .fluidsIn(fluid("gtceu:degenerate_rhenium_plasma", 1000))
                .itemsOut(item("kubejs:rhenium_plasma_containment_cell", 1))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:charged_triplet_neutronium_sphere", 200)
                .itemsIn(catalyst(item("gtceu:neutronium_nanoswarm", 1)), item("kubejs:triplet_neutronium_sphere", 1))
                .fluidsIn(fluid("gtceu:free_alpha_gas", 1000))
                .itemsOut(item("kubejs:charged_triplet_neutronium_sphere", 1))
                .eu(500000)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:draconiumawakened_plasma_containment_cell", 20)
                .itemsIn(catalyst(item("gtceu:draconium_nanoswarm", 1)), item("kubejs:plasma_containment_cell", 1))
                .fluidsIn(fluid("gtceu:draconiumawakened_plasma", 1000))
                .itemsOut(item("kubejs:draconiumawakened_plasma_containment_cell", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:dense_neutron_plasma_cell", 20)
                .itemsIn(catalyst(item("gtceu:neutronium_nanoswarm", 1)), item("kubejs:extremely_durable_plasma_cell", 1))
                .fluidsIn(fluid("gtceu:dense_neutron_plasma", 1000))
                .itemsOut(item("kubejs:dense_neutron_plasma_cell", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:chaos_containment_unit", 20)
                .itemsIn(catalyst(item("gtceu:cosmicneutronium_nanoswarm", 1)), item("kubejs:time_dilation_containment_unit", 1))
                .fluidsIn(fluid("gtceu:chaos_plasma", 1000))
                .itemsOut(item("kubejs:chaos_containment_unit", 1))
                .eu(503316480)
                .data("euTier", 13)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:infused_breath", 400)
                .itemsIn(item("minecraft:dragon_breath", 1))
                .fluidsIn(fluid("gtceu:xpjuice", 1000))
                .itemsOut(item("kubejs:infused_breath", 1))
                .eu(480)
                .data("euTier", 3)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:cosmic_mesh_containment_unit", 20)
                .itemsIn(catalyst(item("gtceu:uruium_nanoswarm", 1)), item("kubejs:time_dilation_containment_unit", 1))
                .fluidsIn(fluid("gtceu:cosmic_mesh_plasma", 1000))
                .itemsOut(item("kubejs:cosmic_mesh_containment_unit", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "kubejs:bose_einstein_cooling_container", 280)
                .itemsIn(catalyst(item("gtceu:iridium_nanoswarm", 1)), item("kubejs:empty_laser_cooling_container", 1))
                .fluidsIn(fluid("gtceu:rubidium", 288))
                .itemsOut(item("kubejs:bose_einstein_cooling_container", 1))
                .eu(90000)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:sculk", 600)
                .itemsIn(item("minecraft:dirt", 1), item("minecraft:sculk_vein", 1))
                .fluidsIn(fluid("gtceu:xpjuice", 10))
                .itemsOut(item("minecraft:sculk", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:crystalmatrix_plasma_containment_cell", 20)
                .itemsIn(catalyst(item("gtceu:enderium_nanoswarm", 1)), item("kubejs:plasma_containment_cell", 1))
                .fluidsIn(fluid("gtceu:crystalmatrix_plasma", 1000))
                .itemsOut(item("kubejs:crystalmatrix_plasma_containment_cell", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:actinium_superhydride_plasma_containment_cell", 20)
                .itemsIn(catalyst(item("gtceu:infuscolium_nanoswarm", 1)), item("kubejs:plasma_containment_cell", 1))
                .fluidsIn(fluid("gtceu:actinium_superhydride_plasma", 1000))
                .itemsOut(item("kubejs:actinium_superhydride_plasma_containment_cell", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:reactor_uranium_simple", 120)
                .itemsIn(item("kubejs:reactor_fuel_rod", 1), item("gtceu:uranium_dust", 16))
                .fluidsIn(fluid("gtceu:uranium_235", 96))
                .itemsOut(item("kubejs:reactor_uranium_simple", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "kubejs:reactor_thorium_simple", 120)
                .itemsIn(item("kubejs:reactor_fuel_rod", 1), item("gtceu:thorium_dust", 12))
                .itemsOut(item("kubejs:reactor_thorium_simple", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:reactor_mox_simple", 120)
                .itemsIn(item("kubejs:reactor_fuel_rod", 1), item("gtceu:uranium_dust", 18))
                .fluidsIn(fluid("gtceu:plutonium", 432))
                .itemsOut(item("kubejs:reactor_mox_simple", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "kubejs:reactor_naquadah_simple", 120)
                .itemsIn(item("kubejs:tungsten_carbide_reactor_fuel_rod", 1), item("gtceu:naquadah_dust", 4))
                .fluidsIn(fluid("gtceu:thorium", 144))
                .itemsOut(item("kubejs:reactor_naquadah_simple", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
    }
}
