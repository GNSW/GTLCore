package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2LightningProcessorRecipes {

    private C2LightningProcessorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:lightning_processor");
        recipe(type, "gtceu:ghast_tear", 400)
                .itemsIn(tag("forge:tiny_dusts/potassium", 1), tag("forge:tiny_dusts/lithium", 1))
                .fluidsIn(fluid("gtceu:salt_water", 1000))
                .itemsOut(item("minecraft:ghast_tear", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:skeleton_skull", 100)
                .itemsIn(catalyst(circuit(1)), item("minecraft:bone", 9))
                .itemsOut(item("minecraft:skeleton_skull", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:nether_star_dust", 200)
                .itemsIn(tag("forge:dusts/diamond", 1), tag("forge:dusts/iridium", 1))
                .fluidsIn(fluid("gtceu:rocket_fuel", 1000), fluid("gtceu:nether_air", 8000))
                .itemsOut(item("gtceu:nether_star_dust", 1))
                .eu(480)
                .data("euTier", 3)
                .condition(object("gravity", true, "height_threshold", 313, "type", "gravity"))
                .save(sink);
        recipe(type, "gtceu:nether_star", 100)
                .itemsIn(item("minecraft:soul_sand", 4), item("minecraft:wither_skeleton_skull", 3))
                .itemsOut(item("minecraft:nether_star", 1))
                .eu(120)
                .data("euTier", 2)
                .condition(object("gravity", true, "height_threshold", 313, "type", "gravity"))
                .save(sink);
        recipe(type, "gtceu:reinforced_deepslate", 200)
                .itemsIn(item("minecraft:deepslate", 1), item("gtceu:echo_shard_block", 1), item("kubejs:echobone", 4))
                .fluidsIn(fluid("gtceu:echo_shard", 1440))
                .itemsOut(item("minecraft:reinforced_deepslate", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:echobone", 400)
                .itemsIn(catalyst(circuit(2)), item("minecraft:bone", 1))
                .fluidsIn(fluid("gtceu:echo_shard", 144))
                .itemsOut(item("kubejs:echobone", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:glowstone_dust", 200)
                .itemsIn(item("gtceu:gold_dust", 1), item("minecraft:redstone", 1))
                .itemsOut(item("minecraft:glowstone_dust", 2))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:prismarine", 200)
                .itemsIn(item("minecraft:cobblestone", 1))
                .fluidsIn(fluid("gtceu:salt_water", 10))
                .itemsOut(item("minecraft:prismarine", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:dragon_egg", 2000)
                .itemsIn(item("minecraft:egg", 1), item("kubejs:warped_ender_pearl", 64))
                .fluidsIn(fluid("gtceu:antimatter", 1000), fluid("gtceu:ender_eye", 10000), fluid("gtceu:sterilized_growth_medium", 10000))
                .itemsOut(chance(item("minecraft:dragon_egg", 1), 9000, 10000, 0))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:crying_obsidian", 200)
                .itemsIn(item("minecraft:obsidian", 1))
                .fluidsIn(fluid("gtceu:antimatter", 10))
                .itemsOut(item("minecraft:crying_obsidian", 1))
                .eu(480)
                .data("euTier", 3)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:netherite_scrap", 240)
                .itemsIn(item("minecraft:ancient_debris", 1), item("minecraft:prismarine_shard", 1))
                .fluidsIn(fluid("gtceu:nether_air", 100))
                .itemsOut(item("minecraft:netherite_scrap", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:naquadah_contain_rare_earth_fluoride_dust", 400)
                .itemsIn(item("gtceu:alunite_dust", 1))
                .fluidsIn(fluid("gtceu:rare_earth_chlorides", 6000),
                        fluid("gtceu:acidic_enriched_naquadah_solution", 3000),
                        fluid("gtceu:acidic_naquadria_solution", 3000),
                        fluid("gtceu:hydrofluoric_acid", 2000),
                        fluid("gtceu:enriched_naquadah_front", 1000))
                .itemsOut(item("gtceu:naquadah_contain_rare_earth_fluoride_dust", 1))
                .fluidsOut(fluid("gtceu:hydrochloric_acid", 6000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:adamantine_compounds_dust_a", 20)
                .itemsIn(catalyst(item("kubejs:microwormhole_generator", 1)), item("gtceu:adamantine_compounds_dust", 4))
                .fluidsIn(fluid("gtceu:mana", 1000))
                .itemsOut(item("gtceu:adamantine_dust", 1))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:nether_air", 400)
                .itemsIn(item("minecraft:gunpowder", 64))
                .fluidsIn(fluid("gtceu:blaze", 1000),
                        fluid("gtceu:hydrogen_sulfide", 10000),
                        fluid("gtceu:sulfur_dioxide", 10000),
                        fluid("gtceu:carbon_monoxide", 10000),
                        fluid("gtceu:coal_gas", 1000),
                        fluid("gtceu:helium", 1000))
                .fluidsOut(fluid("gtceu:nether_air", 1000))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:ender_air", 800)
                .itemsIn(item("gtceu:ender_pearl_dust", 64))
                .fluidsIn(fluid("gtceu:fuming_nitric_acid", 1000),
                        fluid("gtceu:nitrogen_dioxide", 10000),
                        fluid("gtceu:helium", 10000),
                        fluid("gtceu:radon", 1000),
                        fluid("gtceu:deuterium", 1000),
                        fluid("gtceu:xenon", 1000))
                .fluidsOut(fluid("gtceu:ender_air", 1000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:thaumium_dust", 480)
                .itemsIn(item("gtceu:infused_gold_dust", 8), item("gtceu:iron_dust", 8), item("gtceu:lapis_dust", 16))
                .fluidsIn(fluid("gtceu:distilled_water", 1000))
                .itemsOut(item("gtceu:thaumium_dust", 16))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:nitric_oxide", 200)
                .fluidsIn(fluid("gtceu:air", 10000))
                .fluidsOut(fluid("gtceu:nitric_oxide", 1000))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "ae2:charged_certus_quartz_crystal", 60)
                .itemsIn(item("gtceu:certus_quartz_gem", 1), catalyst(circuit(1)))
                .itemsOut(item("ae2:charged_certus_quartz_crystal", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "ae2:fluix_crystal", 80)
                .itemsIn(item("minecraft:redstone", 1), item("minecraft:quartz", 1), item("gtceu:certus_quartz_gem", 1))
                .fluidsIn(fluid("minecraft:water", 1000))
                .itemsOut(item("ae2:fluix_crystal", 2))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "ae2:fluix_pearl", 160)
                .itemsIn(item("minecraft:ender_pearl", 1), item("ae2:fluix_crystal", 8))
                .itemsOut(item("ae2:fluix_pearl", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "ad_astra:ice_shard", 200)
                .itemsIn(item("minecraft:blue_ice", 1))
                .itemsOut(item("ad_astra:ice_shard", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
    }
}
