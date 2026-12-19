package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2RareEarthCentrifugalRecipes {

    private C2RareEarthCentrifugalRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:rare_earth_centrifugal");
        recipe(type, "gtceu:rare_earth_centrifugal", 200)
                .itemsIn(item("gtceu:rare_earth_metal_dust", 1))
                .itemsOut(item("gtceu:small_lanthanum_dust", 1),
                        item("gtceu:small_cerium_dust", 1),
                        item("gtceu:small_neodymium_dust", 1),
                        item("gtceu:small_promethium_dust", 1),
                        item("gtceu:small_samarium_dust", 1),
                        item("gtceu:small_europium_dust", 1),
                        item("gtceu:small_praseodymium_dust", 1),
                        item("gtceu:small_gadolinium_dust", 1),
                        item("gtceu:small_terbium_dust", 1),
                        item("gtceu:small_dysprosium_dust", 1),
                        item("gtceu:small_holmium_dust", 1),
                        item("gtceu:small_erbium_dust", 1),
                        item("gtceu:small_thulium_dust", 1),
                        item("gtceu:small_ytterbium_dust", 1),
                        item("gtceu:small_scandium_dust", 1),
                        item("gtceu:small_lutetium_dust", 1),
                        item("gtceu:small_yttrium_dust", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:raw_adamantine", 200)
                .itemsIn(item("gtceu:naquadah_contain_rare_earth_dust", 1))
                .itemsOut(chance(item("gtceu:raw_adamantine_compounds", 1), 5000, 10000, 1000),
                        item("gtceu:enriched_naquadah_sulfate_dust", 6),
                        item("gtceu:naquadria_sulfate_dust", 6))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
    }
}
