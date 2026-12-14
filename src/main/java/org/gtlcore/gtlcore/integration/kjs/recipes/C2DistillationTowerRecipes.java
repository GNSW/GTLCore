package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2DistillationTowerRecipes {

    private C2DistillationTowerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:distillation_tower");
        recipe(type, "gtceu:radox_gas", 600)
                .fluidsIn(fluid("gtceu:crackedradox", 1000))
                .itemsOut(item("gtceu:ash_dust", 1))
                .fluidsOut(fluid("gtceu:radox_gas", 100), fluid("gtceu:lightradox", 200))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:dilutedxenoxene", 200)
                .fluidsIn(fluid("gtceu:dilutedxenoxene", 1000))
                .itemsOut(item("gtceu:ash_dust", 1))
                .fluidsOut(fluid("gtceu:xenoxene", 250), fluid("gtceu:lightradox", 300))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:rawradox", 800)
                .fluidsIn(fluid("gtceu:rawradox", 5000))
                .itemsOut(item("gtceu:ash_dust", 5))
                .fluidsOut(fluid("gtceu:oil_heavy", 600),
                        fluid("gtceu:oil", 300),
                        fluid("gtceu:creosote", 1000),
                        fluid("minecraft:water", 1400),
                        fluid("gtceu:bacteria", 50),
                        fluid("gtceu:fermented_biomass", 50),
                        fluid("gtceu:superheavyradox", 100),
                        fluid("gtceu:heavyradox", 100),
                        fluid("gtceu:dilutedxenoxene", 100),
                        fluid("gtceu:lightradox", 100),
                        fluid("gtceu:superlightradox", 100))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:diphenylmethane_diisocyanate_dust", 700)
                .fluidsIn(fluid("gtceu:diphenylmethanediisocyanatemixture", 1000))
                .itemsOut(item("gtceu:diphenylmethane_diisocyanate_dust", 29))
                .fluidsOut(fluid("gtceu:hydrochloric_acid", 5000))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:naquadah_fuel", 600)
                .fluidsIn(fluid("gtceu:fluorine_cracked_aquadah", 1000))
                .fluidsOut(fluid("gtceu:naquadah_fuel", 800),
                        fluid("gtceu:nitric_acid", 200),
                        fluid("gtceu:enriched_naquadah_waste", 100),
                        fluid("gtceu:ammonia", 200),
                        fluid("gtceu:fluorine", 200))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:enriched_naquadah_fuel", 600)
                .fluidsIn(fluid("gtceu:radon_cracked_enriched_aquadah", 1000))
                .fluidsOut(fluid("gtceu:enriched_naquadah_fuel", 800),
                        fluid("gtceu:naquadria_waste", 100),
                        fluid("gtceu:radon", 200),
                        fluid("gtceu:fluorine", 200))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:grade_3_purified_water", 200)
                .fluidsIn(fluid("gtceu:grade_2_purified_water", 1000))
                .fluidsOut(fluid("gtceu:grade_3_purified_water", 900),
                        fluid("gtceu:grade_2_purified_water", 50),
                        fluid("gtceu:grade_1_purified_water", 50),
                        fluid("gtceu:oil", 10),
                        fluid("gtceu:ammonia", 10))
                .eu(1920)
                .data("euTier", 4)
                .data("disable_distillery", 1)
                .save(sink);
        recipe(type, "gtceu:turpentine", 400)
                .fluidsIn(fluid("gtceu:steam_cracked_turpentine", 1000))
                .fluidsOut(fluid("gtceu:turpentine", 1000), fluid("gtceu:naphtha", 900))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
    }
}
