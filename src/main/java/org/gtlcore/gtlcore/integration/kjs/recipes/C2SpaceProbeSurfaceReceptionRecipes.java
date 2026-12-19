package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2SpaceProbeSurfaceReceptionRecipes {

    private C2SpaceProbeSurfaceReceptionRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:space_probe_surface_reception");
        recipe(type, "gtceu:starlight2", 200)
                .itemsIn(catalyst(item("kubejs:space_probe_mk2", 1)), catalyst(circuit(2)))
                .fluidsOut(fluid("gtceu:starlight", 1000))
                .eu(125829120)
                .cwu(256)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:starlight3", 200)
                .itemsIn(catalyst(item("kubejs:space_probe_mk3", 1)), catalyst(circuit(2)))
                .fluidsOut(fluid("gtceu:starlight", 10000))
                .eu(503316480)
                .cwu(256)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:heavy_lepton_mixture1", 200)
                .itemsIn(catalyst(item("kubejs:space_probe_mk1", 1)), catalyst(circuit(1)))
                .fluidsOut(fluid("gtceu:heavy_lepton_mixture", 100))
                .eu(31457280)
                .cwu(128)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:heavy_lepton_mixture2", 200)
                .itemsIn(catalyst(item("kubejs:space_probe_mk2", 1)), catalyst(circuit(1)))
                .fluidsOut(fluid("gtceu:heavy_lepton_mixture", 1000))
                .eu(125829120)
                .cwu(128)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:heavy_lepton_mixture3", 200)
                .itemsIn(catalyst(item("kubejs:space_probe_mk3", 1)), catalyst(circuit(1)))
                .fluidsOut(fluid("gtceu:heavy_lepton_mixture", 10000))
                .eu(503316480)
                .cwu(128)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:cosmic_element3", 200)
                .itemsIn(catalyst(item("kubejs:space_probe_mk3", 1)), catalyst(circuit(3)))
                .fluidsOut(fluid("gtceu:cosmic_element", 10000))
                .eu(503316480)
                .cwu(512)
                .data("euTier", 13)
                .save(sink);
    }
}
