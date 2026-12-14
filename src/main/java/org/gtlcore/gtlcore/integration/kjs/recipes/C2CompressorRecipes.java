package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2CompressorRecipes {

    private C2CompressorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:compressor");
        recipe(type, "avaritia:compressed_crafting_table", 200)
                .itemsIn(item("minecraft:crafting_table", 64))
                .itemsOut(item("avaritia:compressed_crafting_table", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:spongebob", 200)
                .itemsIn(tag("forge:foils/polycaprolactam", 2))
                .itemsOut(item("minecraft:sponge", 1))
                .eu(2)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "gtceu:bedrock", 4000)
                .itemsIn(item("gtceu:bedrock_dust", 4))
                .itemsOut(item("minecraft:bedrock", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:rubber_plate", 100)
                .itemsIn(item("gtceu:sticky_resin", 2))
                .itemsOut(item("gtceu:rubber_plate", 1))
                .eu(2)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "gtceu:spacetime_block", 3000)
                .itemsIn(item("gtceu:spacetime_ingot", 9))
                .itemsOut(item("gtceu:spacetime_block", 1))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:dimensionally_transcendent_dirt_forge", 1200)
                .itemsIn(item("gtceu:primitive_blast_furnace", 16))
                .itemsOut(item("gtceu:dimensionally_transcendent_dirt_forge", 1))
                .eu(8)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "gtceu:dimensionally_transcendent_steam_boiler", 1200)
                .itemsIn(item("gtceu:tungstensteel_large_boiler", 16))
                .itemsOut(item("gtceu:dimensionally_transcendent_steam_boiler", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:dimensionally_transcendent_steam_oven", 1200)
                .itemsIn(item("gtceu:steam_oven", 16))
                .itemsOut(item("gtceu:dimensionally_transcendent_steam_oven", 1))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:graphite_ingot", 300)
                .itemsIn(item("gtceu:graphite_dust", 1))
                .itemsOut(item("gtceu:graphite_ingot", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:diamond_compressed_block", 300)
                .itemsIn(item("minecraft:diamond_block", 8))
                .itemsOut(item("kubejs:diamond_compressed_block", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "ad_astra:desh_plate", 200)
                .itemsIn(item("ad_astra:desh_ingot", 9))
                .itemsOut(item("ad_astra:desh_plate", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "ad_astra:ostrum_plate", 200)
                .itemsIn(item("ad_astra:ostrum_ingot", 9))
                .itemsOut(item("ad_astra:ostrum_plate", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "ad_astra:calorite_plate", 200)
                .itemsIn(item("ad_astra:calorite_ingot", 9))
                .itemsOut(item("ad_astra:calorite_plate", 1))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
    }
}
