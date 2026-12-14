package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2FusionReactorRecipes {

    private C2FusionReactorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:fusion_reactor");
        recipe(type, "gtceu:mithril_plasma", 200)
                .fluidsIn(fluid("gtceu:berkelium", 144), fluid("gtceu:potassium", 1152))
                .fluidsOut(fluid("gtceu:mithril_plasma", 144))
                .eu(122880)
                .data("euTier", 7)
                .data("eu_to_start", 600000000)
                .save(sink);
        recipe(type, "gtceu:orichalcum_plasma", 200)
                .fluidsIn(fluid("gtceu:einsteinium", 144), fluid("gtceu:sodium", 1152))
                .fluidsOut(fluid("gtceu:orichalcum_plasma", 144))
                .eu(122880)
                .data("euTier", 7)
                .data("eu_to_start", 600000000)
                .save(sink);
        recipe(type, "gtceu:silver_plasma", 18)
                .fluidsIn(fluid("gtceu:europium", 16), fluid("gtceu:arsenic", 16))
                .fluidsOut(fluid("gtceu:silver_plasma", 16))
                .eu(65536)
                .data("euTier", 7)
                .data("eu_to_start", 480000000)
                .save(sink);
        recipe(type, "gtceu:moscovium", 128)
                .fluidsIn(fluid("gtceu:calcium", 32), fluid("gtceu:curium", 32))
                .fluidsOut(fluid("gtceu:moscovium", 32))
                .eu(122880)
                .data("euTier", 7)
                .data("eu_to_start", 800000000)
                .save(sink);
        recipe(type, "gtceu:livermorium", 128)
                .fluidsIn(fluid("gtceu:thorium", 32), fluid("gtceu:iron", 32))
                .fluidsOut(fluid("gtceu:livermorium", 32))
                .eu(122880)
                .data("euTier", 7)
                .data("eu_to_start", 800000000)
                .save(sink);
        recipe(type, "gtceu:dubnium", 128)
                .fluidsIn(fluid("gtceu:europium", 64), fluid("gtceu:neon", 250))
                .fluidsOut(fluid("gtceu:dubnium", 64))
                .eu(65536)
                .data("euTier", 7)
                .data("eu_to_start", 720000000)
                .save(sink);
        recipe(type, "gtceu:seaborgium", 128)
                .fluidsIn(fluid("gtceu:calcium", 64), fluid("gtceu:plutonium", 64))
                .fluidsOut(fluid("gtceu:seaborgium", 64))
                .eu(65536)
                .data("euTier", 7)
                .data("eu_to_start", 720000000)
                .save(sink);
        recipe(type, "gtceu:tennessine", 64)
                .fluidsIn(fluid("gtceu:lead", 16), fluid("gtceu:bromine", 16))
                .fluidsOut(fluid("gtceu:tennessine", 16))
                .eu(262144)
                .data("euTier", 8)
                .data("eu_to_start", 960000000)
                .save(sink);
        recipe(type, "gtceu:taranium_rich_liquid_helium_4_plasma", 128)
                .fluidsIn(fluid("gtceu:taranium_enriched_liquid_helium_3", 125), fluid("gtceu:hydrogen", 125))
                .fluidsOut(fluid("gtceu:taranium_rich_liquid_helium_4_plasma", 125))
                .eu(1048576)
                .data("euTier", 9)
                .data("eu_to_start", 1200000000)
                .save(sink);
        recipe(type, "gtceu:vibranium_plasma", 200)
                .fluidsIn(fluid("gtceu:vibranium_unstable", 16), fluid("gtceu:adamantium", 16))
                .fluidsOut(fluid("gtceu:vibranium_plasma", 16))
                .eu(1966080)
                .data("euTier", 9)
                .data("eu_to_start", 1800000000)
                .save(sink);
        recipe(type, "gtceu:hassium", 64)
                .fluidsIn(fluid("gtceu:scandium_titanium_50_mixture", 32), fluid("gtceu:radon", 250))
                .fluidsOut(fluid("gtceu:metastable_hassium_plasma", 32))
                .eu(491520)
                .data("euTier", 8)
                .data("eu_to_start", 960000000)
                .save(sink);
        recipe(type, "gtceu:hot_oganesson", 64)
                .fluidsIn(fluid("gtceu:oganesson_breeding_base", 16), fluid("gtceu:dysprosium", 16))
                .fluidsOut(fluid("gtceu:hot_oganesson", 125))
                .eu(491520)
                .data("euTier", 8)
                .data("eu_to_start", 960000000)
                .save(sink);
        recipe(type, "gtceu:draconiumawakened_plasma", 800)
                .fluidsIn(fluid("gtceu:draconium", 125), fluid("gtceu:quantumchromodynamically_confined_matter", 125))
                .fluidsOut(fluid("gtceu:draconiumawakened_plasma", 125))
                .eu(7864320)
                .data("euTier", 10)
                .data("eu_to_start", 2100000000)
                .save(sink);
        recipe(type, "gtceu:infinity", 4800)
                .fluidsIn(fluid("gtceu:crystalmatrix", 2000), fluid("gtceu:cosmicneutronium", 1000))
                .fluidsOut(fluid("gtceu:infinity", 64))
                .eu(7864320)
                .data("euTier", 10)
                .data("eu_to_start", 2100000000)
                .save(sink);
    }
}
