package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2ChemicalBathRecipes {

    private C2ChemicalBathRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:chemical_bath");
        recipe(type, "kubejs:ender_obsidian", 200)
                .itemsIn(item("kubejs:shining_obsidian", 1))
                .fluidsIn(fluid("gtceu:ender_eye", 1152))
                .itemsOut(item("kubejs:ender_obsidian", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:black_candle", 200)
                .itemsIn(item("minecraft:string", 1))
                .fluidsIn(fluid("gtceu:oil", 100))
                .itemsOut(item("minecraft:black_candle", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:netherrack", 800)
                .itemsIn(item("minecraft:granite", 1))
                .fluidsIn(fluid("gtceu:liquid_nether_air", 1000))
                .itemsOut(item("minecraft:netherrack", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:end_stone", 800)
                .itemsIn(item("minecraft:andesite", 1))
                .fluidsIn(fluid("gtceu:liquid_ender_air", 1000))
                .itemsOut(item("minecraft:end_stone", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:high_strength_concrete", 200)
                .itemsIn(tag("forge:concretes", 1))
                .fluidsIn(fluid("gtceu:concrete", 1152))
                .itemsOut(item("kubejs:high_strength_concrete", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:ash_leaching_solution", 400)
                .itemsIn(tag("forge:dusts/ash", 12))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 1000))
                .fluidsOut(fluid("gtceu:ash_leaching_solution", 1000))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:metal_residue_dust", 200)
                .itemsIn(item("gtceu:partially_oxidized_residues_dust", 1))
                .fluidsIn(fluid("gtceu:bedrock_gas", 100))
                .itemsOut(item("gtceu:metal_residue_dust", 1))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:kevlar_plate", 400)
                .itemsIn(item("kubejs:woven_kevlar", 1))
                .fluidsIn(fluid("gtceu:polyurethaneresin", 1000))
                .itemsOut(item("gtceu:kevlar_plate", 1))
                .eu(480)
                .data("euTier", 3)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:fullerene_polymer_matrix_pulp_dust", 40)
                .itemsIn(item("gtceu:palladium_fullerene_matrix_dust", 1))
                .fluidsIn(fluid("gtceu:pcbs", 1000))
                .itemsOut(item("gtceu:fullerene_polymer_matrix_pulp_dust", 2))
                .eu(8000000)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:resonating_gem", 400)
                .itemsIn(item("gtceu:exquisite_sapphire_gem", 1))
                .fluidsIn(fluid("gtceu:liquid_starlight", 1000))
                .itemsOut(item("kubejs:resonating_gem", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:eternity_catalyst", 1600)
                .itemsIn(item("kubejs:spacetime_catalyst", 1))
                .fluidsIn(fluid("gtceu:eternity", 1000))
                .itemsOut(item("kubejs:eternity_catalyst", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:photon_carrying_wafer", 800)
                .itemsIn(item("kubejs:raw_photon_carrying_wafer", 1))
                .fluidsIn(fluid("gtceu:blaze", 288))
                .itemsOut(item("kubejs:photon_carrying_wafer", 1))
                .eu(1920)
                .data("euTier", 4)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:x_ray_mirror_plate", 240)
                .itemsIn(item("gtceu:graphene_plate", 1))
                .fluidsIn(fluid("gtceu:iridium_trichloride_solution", 100))
                .itemsOut(item("kubejs:x_ray_mirror_plate", 1))
                .eu(2000000)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:x_ray_waveguide", 240)
                .itemsIn(item("kubejs:fullerene_polymer_matrix_fine_tubing", 1))
                .fluidsIn(fluid("gtceu:iridium_trichloride_solution", 100))
                .itemsOut(item("kubejs:x_ray_waveguide", 1))
                .eu(8000000)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtlcore:highly_insulating_foil", 70)
                .itemsIn(item("gtceu:polyetheretherketone_foil", 1))
                .fluidsIn(fluid("gtceu:azafullerene", 10))
                .itemsOut(item("gtlcore:highly_insulating_foil", 1))
                .eu(7680)
                .data("euTier", 5)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:sculk_vein", 200)
                .itemsIn(item("minecraft:vine", 1))
                .fluidsIn(fluid("gtceu:echo_shard", 10))
                .itemsOut(item("minecraft:sculk_vein", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "kubejs:cosmic_soc_wafer", 600)
                .itemsIn(item("kubejs:prepared_cosmic_soc_wafer", 1))
                .fluidsIn(fluid("gtceu:argon_plasma", 1000))
                .itemsOut(item("kubejs:cosmic_soc_wafer", 1))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:fullerene_polymer_matrix_soft_tubing", 80)
                .itemsIn(item("gtceu:fine_polyetheretherketone_wire", 1))
                .fluidsIn(fluid("gtceu:fullerene_polymer_matrix_pulp", 18))
                .itemsOut(item("kubejs:fullerene_polymer_matrix_soft_tubing", 1))
                .eu(100)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:glucose", 300)
                .itemsIn(item("gtceu:sugar_gem", 2))
                .fluidsIn(fluid("minecraft:water", 1000))
                .itemsOut(item("gtceu:glucose_dust", 24))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:naquadria_sulfate_dust", 200)
                .itemsIn(item("gtceu:sodium_dust", 6))
                .fluidsIn(fluid("gtceu:acidic_naquadria_caesiumfluoride", 3000))
                .itemsOut(item("gtceu:naquadria_sulfate_dust", 6),
                        item("gtceu:trinium_sulfide_dust", 2),
                        item("gtceu:sodium_fluoride_dust", 8),
                        item("gtceu:sodium_sulfate_dust", 7),
                        chance(item("gtceu:caesium_dust", 1), 8000, 10000, 500))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:grade_4_purified_water", 600)
                .itemsIn(item("gtceu:activated_carbon_dust", 64))
                .fluidsIn(fluid("gtceu:grade_3_purified_water", 1000))
                .itemsOut(item("gtceu:carbon_dust", 64))
                .fluidsOut(fluid("gtceu:grade_4_purified_water", 950))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:damascus_steel_dust", 200)
                .itemsIn(item("gtceu:steel_dust", 1))
                .fluidsIn(fluid("gtceu:lubricant", 100))
                .itemsOut(item("gtceu:damascus_steel_dust", 1))
                .eu(120)
                .data("euTier", 2)
                .condition(object("dimension", "kubejs:ancient_world", "type", "dimension"))
                .save(sink);
        recipe(type, "gtceu:leached_turpentine", 80)
                .itemsIn(tag("minecraft:logs", 1))
                .fluidsIn(fluid("gtceu:naphtha", 1000))
                .fluidsOut(fluid("gtceu:leached_turpentine", 1000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:caesium_hydroxide_dust", 180)
                .itemsIn(item("gtceu:caesium_dust", 2))
                .fluidsIn(fluid("gtceu:hydrogen_peroxide", 1000))
                .itemsOut(item("gtceu:caesium_hydroxide_dust", 6))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "ae2:flawless_budding_quartz", 400)
                .itemsIn(item("ae2:flawed_budding_quartz", 1))
                .fluidsIn(fluid("minecraft:water", 1000))
                .itemsOut(item("ae2:flawless_budding_quartz", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
    }
}
