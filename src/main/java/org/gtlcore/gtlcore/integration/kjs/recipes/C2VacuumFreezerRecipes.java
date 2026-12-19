package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2VacuumFreezerRecipes {

    private C2VacuumFreezerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:vacuum_freezer");
        recipe(type, "gtceu:liquid_hydrogen", 240)
                .fluidsIn(fluid("gtceu:hydrogen", 1000))
                .fluidsOut(fluid("gtceu:liquid_hydrogen", 1000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:draconium_ingot", 100)
                .itemsIn(item("gtceu:hot_draconium_ingot", 1))
                .fluidsIn(fluid("gtceu:liquid_helium", 1000))
                .itemsOut(item("gtceu:draconium_ingot", 1))
                .fluidsOut(fluid("gtceu:helium", 500))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:fullerene_polymer_matrix_fine_tubing", 240)
                .itemsIn(item("kubejs:fullerene_polymer_matrix_soft_tubing", 1))
                .itemsOut(item("kubejs:fullerene_polymer_matrix_fine_tubing", 1))
                .eu(500)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtlcore:cold_ice_casing", 200)
                .itemsIn(item("gtceu:frostproof_machine_casing", 1))
                .fluidsIn(fluid("gtceu:ice", 10000), fluid("gtceu:vanadium_gallium", 576))
                .itemsOut(item("gtlcore:cold_ice_casing", 1))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:metastable_oganesson", 280)
                .fluidsIn(fluid("gtceu:hot_oganesson", 1000), fluid("kubejs:gelid_cryotheum", 144))
                .itemsOut(item("gtceu:small_enderium_dust", 2))
                .fluidsOut(fluid("gtceu:metastable_oganesson", 144))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:fuming_nitric_acid", 180)
                .fluidsIn(fluid("gtceu:fuming_nitric_acid", 1000))
                .itemsOut(item("gtceu:crystalline_nitric_acid_dust", 5))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
    }
}
