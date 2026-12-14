package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2CrackerRecipes {

    private C2CrackerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:cracker");
        recipe(type, "gtceu:crackedradox", 300)
                .itemsIn(catalyst(circuit(1)))
                .fluidsIn(fluid("gtceu:superlightradox", 100), fluid("gtceu:silver_plasma", 10))
                .fluidsOut(fluid("gtceu:crackedradox", 100))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:superlightradox", 300)
                .itemsIn(catalyst(circuit(1)))
                .fluidsIn(fluid("gtceu:lightradox", 100), fluid("gtceu:silver_plasma", 10))
                .fluidsOut(fluid("gtceu:superlightradox", 50))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:lightradox", 200)
                .itemsIn(catalyst(circuit(1)))
                .fluidsIn(fluid("gtceu:heavyradox", 100), fluid("gtceu:silver_plasma", 10))
                .fluidsOut(fluid("gtceu:lightradox", 20))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:fluorine_cracked_aquadah", 120)
                .itemsIn(catalyst(circuit(1)))
                .fluidsIn(fluid("gtceu:naquadah_solution", 1000), fluid("gtceu:fluorine", 1000))
                .fluidsOut(fluid("gtceu:fluorine_cracked_aquadah", 1000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:radon_cracked_enriched_aquadah", 160)
                .itemsIn(catalyst(circuit(1)))
                .fluidsIn(fluid("gtceu:enriched_naquadah_solution", 1000), fluid("gtceu:radon", 1000))
                .fluidsOut(fluid("gtceu:radon_cracked_enriched_aquadah", 1000))
                .eu(1966080)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "gtceu:steam_cracked_turpentine", 200)
                .itemsIn(catalyst(circuit(1)))
                .fluidsIn(fluid("gtceu:leached_turpentine", 1000), fluid("gtceu:steam", 1000))
                .fluidsOut(fluid("gtceu:steam_cracked_turpentine", 1000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
    }
}
