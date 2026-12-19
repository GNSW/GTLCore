package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2SuperParticleColliderRecipes {

    private C2SuperParticleColliderRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:super_particle_collider");
        recipe(type, "gtceu:curiuma", 200)
                .fluidsIn(fluid("gtceu:plutonium", 4096), fluid("gtceu:helium_plasma", 4096))
                .fluidsOut(fluid("gtceu:curium", 4000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:uraniuma", 200)
                .fluidsIn(fluid("gtceu:thorium", 4096), fluid("gtceu:helium_plasma", 4096))
                .fluidsOut(fluid("gtceu:uranium", 4000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:plutoniuma", 200)
                .fluidsIn(fluid("gtceu:uranium", 4096), fluid("gtceu:helium_plasma", 4096))
                .fluidsOut(fluid("gtceu:plutonium", 4000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:neptuniuma", 200)
                .fluidsIn(fluid("gtceu:protactinium", 4096), fluid("gtceu:helium_plasma", 4096))
                .fluidsOut(fluid("gtceu:neptunium", 4000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:berkeliuma", 200)
                .fluidsIn(fluid("gtceu:americium", 4096), fluid("gtceu:helium_plasma", 4096))
                .fluidsOut(fluid("gtceu:berkelium", 4000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:einsteiniuma", 200)
                .fluidsIn(fluid("gtceu:curium", 4096), fluid("gtceu:helium_plasma", 4096))
                .fluidsOut(fluid("gtceu:einsteinium", 4000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:californiuma", 200)
                .fluidsIn(fluid("gtceu:berkelium", 4096), fluid("gtceu:helium_plasma", 4096))
                .fluidsOut(fluid("gtceu:californium", 4000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:mendeleviuma", 200)
                .fluidsIn(fluid("gtceu:einsteinium", 4096), fluid("gtceu:helium_plasma", 4096))
                .fluidsOut(fluid("gtceu:mendelevium", 4000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:nobeliuma", 200)
                .fluidsIn(fluid("gtceu:fermium", 4096), fluid("gtceu:helium_plasma", 4096))
                .fluidsOut(fluid("gtceu:nobelium", 4000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:lawrenciuma", 200)
                .fluidsIn(fluid("gtceu:mendelevium", 4096), fluid("gtceu:helium_plasma", 4096))
                .fluidsOut(fluid("gtceu:lawrencium", 4000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:fermiuma", 200)
                .fluidsIn(fluid("gtceu:californium", 4096), fluid("gtceu:helium_plasma", 4096))
                .fluidsOut(fluid("gtceu:fermium", 4000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:astatinea", 200)
                .fluidsIn(fluid("gtceu:bismuth", 4096), fluid("gtceu:helium_plasma", 4096))
                .fluidsOut(fluid("gtceu:astatine", 4000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:roentgeniuma", 200)
                .fluidsIn(fluid("gtceu:meitnerium", 4096), fluid("gtceu:helium_plasma", 4096))
                .fluidsOut(fluid("gtceu:roentgenium", 4000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:coperniciuma", 200)
                .fluidsIn(fluid("gtceu:darmstadtium", 4096), fluid("gtceu:helium_plasma", 4096))
                .fluidsOut(fluid("gtceu:copernicium", 4000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:nihoniuma", 200)
                .fluidsIn(fluid("gtceu:roentgenium", 4096), fluid("gtceu:helium_plasma", 4096))
                .fluidsOut(fluid("gtceu:nihonium", 4000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:bohriuma", 200)
                .fluidsIn(fluid("gtceu:dubnium", 4096), fluid("gtceu:helium_plasma", 4096))
                .fluidsOut(fluid("gtceu:bohrium", 4000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:positive_electron", 200)
                .fluidsIn(fluid("gtceu:phosphorus", 200), fluid("gtceu:lithium", 200))
                .fluidsOut(fluid("gtceu:positive_electron", 100))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:antiproton", 200)
                .fluidsIn(fluid("gtceu:liquid_hydrogen", 1000), fluid("gtceu:helium_plasma", 200))
                .fluidsOut(fluid("gtceu:antiproton", 100))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:antineutron", 200)
                .fluidsIn(fluid("gtceu:positive_electron", 100), fluid("gtceu:antiproton", 100))
                .fluidsOut(fluid("gtceu:antineutron", 2))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:antimatter", 200)
                .fluidsIn(fluid("gtceu:antihydrogen", 2000), fluid("gtceu:antineutron", 2000))
                .fluidsOut(fluid("gtceu:antimatter", 100))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
    }
}
