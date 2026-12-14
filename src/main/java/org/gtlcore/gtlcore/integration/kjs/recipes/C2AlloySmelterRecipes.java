package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2AlloySmelterRecipes {

    private C2AlloySmelterRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:alloy_smelter");
        recipe(type, "gtceu:pulsating_alloy_ingot", 80)
                .itemsIn(item("minecraft:iron_ingot", 1), item("minecraft:gunpowder", 1))
                .itemsOut(item("gtceu:pulsating_alloy_ingot", 1))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:conductive_alloy_ingot", 160)
                .itemsIn(item("gtceu:pulsating_alloy_ingot", 1), item("minecraft:redstone", 1))
                .itemsOut(item("gtceu:conductive_alloy_ingot", 1))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:infused_obsidian", 200)
                .itemsIn(item("kubejs:ender_obsidian", 1), item("kubejs:draconium_dust", 1))
                .itemsOut(item("kubejs:infused_obsidian", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:dust_cryotheum", 160)
                .itemsIn(item("kubejs:dust_blizz", 1), item("gtceu:enderium_dust", 1))
                .itemsOut(item("kubejs:dust_cryotheum", 2))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtlcore:dragon_strength_tritanium_casing", 2000)
                .itemsIn(item("gtlcore:extreme_strength_tritanium_casing", 16), item("kubejs:draconium_block_charged", 16))
                .itemsOut(item("gtlcore:dragon_strength_tritanium_casing", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:cadmium_sulfide_dust", 2400)
                .itemsIn(item("gtceu:cadmium_dust", 1), item("gtceu:sulfur_dust", 1))
                .itemsOut(item("gtceu:cadmium_sulfide_dust", 2))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "ad_astra:calorite_ingot", 1200)
                .itemsIn(item("gtceu:naquadah_ingot", 1), item("gtceu:calorite_dust", 1))
                .itemsOut(item("ad_astra:calorite_ingot", 1))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
    }
}
