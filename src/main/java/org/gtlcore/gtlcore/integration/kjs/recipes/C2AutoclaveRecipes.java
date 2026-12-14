package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2AutoclaveRecipes {

    private C2AutoclaveRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:autoclave");
        recipe(type, "gtceu:draconium_dust", 200)
                .itemsIn(catalyst(item("gtceu:enderium_nanoswarm", 64)), item("kubejs:draconium_dust", 1))
                .fluidsIn(fluid("gtceu:dragon_element", 1000))
                .itemsOut(item("gtceu:draconium_dust", 1))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:spacetime_catalyst", 1200)
                .itemsIn(item("avaritia:infinity_catalyst", 1))
                .fluidsIn(fluid("gtceu:spacetime", 1000))
                .itemsOut(item("kubejs:spacetime_catalyst", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:periodically_poled_lithium_niobate_boule", 600)
                .itemsIn(catalyst(item("kubejs:electron_source", 1)), item("gtceu:lithium_niobate_nanoparticles_dust", 2))
                .fluidsIn(fluid("gtceu:xenon", 1000))
                .itemsOut(item("kubejs:periodically_poled_lithium_niobate_boule", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:contained_kerr_singularity", 400)
                .itemsIn(catalyst(item("gtceu:vibranium_nanoswarm", 1)), item("kubejs:contained_kerr_newmann_singularity", 1))
                .fluidsIn(fluid("gtceu:free_electron_gas", 1000))
                .itemsOut(item("kubejs:contained_kerr_singularity", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:unstable_star", 480)
                .itemsIn(catalyst(item("gtceu:orichalcum_nanoswarm", 1)), item("gtceu:gravi_star", 1))
                .fluidsIn(fluid("gtceu:adamantine", 288))
                .itemsOut(item("kubejs:unstable_star", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("gravity", true, "height_threshold", 313, "type", "gravity"))
                .save(sink);
        recipe(type, "kubejs:nuclear_star", 480)
                .itemsIn(catalyst(item("gtceu:cosmicneutronium_nanoswarm", 1)), item("kubejs:unstable_star", 1))
                .fluidsIn(fluid("gtceu:infinity", 288))
                .itemsOut(item("kubejs:nuclear_star", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("gravity", true, "height_threshold", 313, "type", "gravity"))
                .save(sink);
        recipe(type, "kubejs:imprinted_resonatic_circuit_board", 300)
                .itemsIn(item("kubejs:raw_imprinted_resonatic_circuit_board", 1))
                .fluidsIn(fluid("gtceu:soldering_alloy", 432))
                .itemsOut(item("kubejs:imprinted_resonatic_circuit_board", 1))
                .eu(1920)
                .data("euTier", 4)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:hassium_seed_crystal", 200)
                .itemsIn(item("gtceu:tiny_hassium_dust", 1))
                .fluidsIn(fluid("gtceu:nitrogen", 10000))
                .itemsOut(item("kubejs:hassium_seed_crystal", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:dry_graphene_gel_dust", 260)
                .itemsIn(item("gtceu:graphene_gel_suspension_dust", 1))
                .fluidsIn(fluid("gtceu:acetone", 1000))
                .itemsOut(item("gtceu:dry_graphene_gel_dust", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:super_mutated_living_solder", 2400)
                .itemsIn(item("kubejs:space_essence", 64), item("kubejs:draconium_dust", 64))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 10000))
                .itemsOut(item("kubejs:essence_block", 1))
                .fluidsOut(fluid("gtceu:super_mutated_living_solder", 10000))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "ae2:fluix_crystal_1", 1200)
                .itemsIn(tag("forge:dusts/fluix", 1))
                .fluidsIn(fluid("minecraft:water", 250))
                .itemsOut(item("ae2:fluix_crystal", 1))
                .eu(24)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "ae2:fluix_crystal_2", 600)
                .itemsIn(tag("forge:dusts/fluix", 1))
                .fluidsIn(fluid("gtceu:distilled_water", 50))
                .itemsOut(item("ae2:fluix_crystal", 1))
                .eu(24)
                .data("euTier", 1)
                .save(sink);
    }
}
