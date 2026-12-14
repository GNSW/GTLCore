package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2ExtractorRecipes {

    private C2ExtractorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:extractor");
        recipe(type, "gtceu:bones", 100)
                .itemsIn(tag("minecraft:dirt", 1))
                .itemsOut(chance(item("minecraft:bone", 1), 25, 10000, 0))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:tannic", 200)
                .itemsIn(item("minecraft:nether_wart_block", 1))
                .fluidsOut(fluid("gtceu:tannic", 50))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:dragon_breath", 200)
                .itemsIn(item("kubejs:infused_breath", 1))
                .itemsOut(item("minecraft:glass_bottle", 1))
                .fluidsOut(fluid("gtceu:dragon_breath", 1000))
                .eu(30)
                .data("euTier", 1)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:milk", 60)
                .itemsIn(item("minecraft:milk_bucket", 1))
                .itemsOut(item("minecraft:bucket", 1))
                .fluidsOut(fluid("gtceu:milk", 1000))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:milk1", 20)
                .itemsIn(catalyst(item("minecraft:cow_spawn_egg", 1)))
                .fluidsOut(fluid("gtceu:milk", 100))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:xpjuice", 20)
                .itemsIn(item("minecraft:sculk", 1))
                .fluidsOut(fluid("gtceu:xpjuice", 100))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "kubejs:tcetieseaweedextract", 200)
                .itemsIn(item("kubejs:tcetiedandelions", 64))
                .itemsOut(item("kubejs:tcetieseaweedextract", 1))
                .eu(16)
                .data("euTier", 1)
                .condition(object("gravity", false, "height_threshold", 313, "type", "gravity"))
                .save(sink);
        recipe(type, "kubejs:gelid_cryotheum", 80)
                .itemsIn(item("kubejs:dust_cryotheum", 1))
                .fluidsOut(fluid("kubejs:gelid_cryotheum", 144))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:antimatter", 2000)
                .itemsIn(item("kubejs:pellet_antimatter", 1))
                .fluidsOut(fluid("gtceu:antimatter", 1000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
    }
}
