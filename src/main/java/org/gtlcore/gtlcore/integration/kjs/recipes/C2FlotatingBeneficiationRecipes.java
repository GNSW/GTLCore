package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2FlotatingBeneficiationRecipes {

    private C2FlotatingBeneficiationRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:flotating_beneficiation");
        recipe(type, "gtceu:almandine_front", 4800)
                .itemsIn(item("gtceu:sodium_ethylxanthate_dust", 32), item("gtceu:milled_almandine", 64))
                .fluidsIn(fluid("gtceu:turpentine", 18000))
                .fluidsOut(fluid("gtceu:almandine_front", 1000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:chalcopyrite_front", 4800)
                .itemsIn(item("gtceu:potassium_ethylxanthate_dust", 32), item("gtceu:milled_chalcopyrite", 64))
                .fluidsIn(fluid("gtceu:turpentine", 12000))
                .fluidsOut(fluid("gtceu:chalcopyrite_front", 1000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:grossular_front", 4800)
                .itemsIn(item("gtceu:potassium_ethylxanthate_dust", 32), item("gtceu:milled_grossular", 64))
                .fluidsIn(fluid("gtceu:turpentine", 28000))
                .fluidsOut(fluid("gtceu:grossular_front", 1000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:monazite_front", 4800)
                .itemsIn(item("gtceu:sodium_ethylxanthate_dust", 32), item("gtceu:milled_monazite", 64))
                .fluidsIn(fluid("gtceu:turpentine", 30000))
                .fluidsOut(fluid("gtceu:monazite_front", 1000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:nickel_front", 4800)
                .itemsIn(item("gtceu:potassium_ethylxanthate_dust", 32), item("gtceu:milled_nickel", 64))
                .fluidsIn(fluid("gtceu:turpentine", 25000))
                .fluidsOut(fluid("gtceu:nickel_front", 1000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:platinum_front", 4800)
                .itemsIn(item("gtceu:sodium_ethylxanthate_dust", 32), item("gtceu:milled_platinum", 64))
                .fluidsIn(fluid("gtceu:turpentine", 35000))
                .fluidsOut(fluid("gtceu:platinum_front", 1000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:pyrope_front", 4800)
                .itemsIn(item("gtceu:sodium_ethylxanthate_dust", 32), item("gtceu:milled_pyrope", 64))
                .fluidsIn(fluid("gtceu:turpentine", 8000))
                .fluidsOut(fluid("gtceu:pyrope_front", 1000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:redstone_front", 4800)
                .itemsIn(item("gtceu:sodium_ethylxanthate_dust", 32), item("gtceu:milled_redstone", 64))
                .fluidsIn(fluid("gtceu:turpentine", 13000))
                .fluidsOut(fluid("gtceu:redstone_front", 1000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:spessartine_front", 4800)
                .itemsIn(item("gtceu:potassium_ethylxanthate_dust", 32), item("gtceu:milled_spessartine", 64))
                .fluidsIn(fluid("gtceu:turpentine", 35000))
                .fluidsOut(fluid("gtceu:spessartine_front", 1000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:sphalerite_front", 4800)
                .itemsIn(item("gtceu:sodium_ethylxanthate_dust", 32), item("gtceu:milled_sphalerite", 64))
                .fluidsIn(fluid("gtceu:turpentine", 14000))
                .fluidsOut(fluid("gtceu:sphalerite_front", 1000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:pentlandite_front", 4800)
                .itemsIn(item("gtceu:potassium_ethylxanthate_dust", 32), item("gtceu:milled_pentlandite", 64))
                .fluidsIn(fluid("gtceu:turpentine", 14000))
                .fluidsOut(fluid("gtceu:pentlandite_front", 1000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:enriched_naquadah_front", 9600)
                .itemsIn(item("gtceu:potassium_ethylxanthate_dust", 64), item("gtceu:milled_enriched_naquadah", 64))
                .fluidsIn(fluid("gtceu:turpentine", 140000))
                .fluidsOut(fluid("gtceu:enriched_naquadah_front", 1000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
    }
}
