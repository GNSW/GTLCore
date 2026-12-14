package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2DigestionTreatmentRecipes {

    private C2DigestionTreatmentRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:digestion_treatment");
        recipe(type, "gtceu:rare_earth_oxide_dust", 800)
                .itemsIn(item("gtceu:sodium_oxide_dust", 3))
                .fluidsIn(fluid("gtceu:rare_earth_chlorides", 1000))
                .itemsOut(item("gtceu:rare_earth_oxide_dust", 1))
                .fluidsOut(fluid("gtceu:salt_water", 1000))
                .eu(1920)
                .data("euTier", 4)
                .data("ebf_temp", 2580)
                .save(sink);
        recipe(type, "gtceu:rare_earth_metal_dust", 400)
                .itemsIn(item("gtceu:rare_earth_oxide_dust", 1))
                .fluidsIn(fluid("gtceu:hydrogen", 1000))
                .itemsOut(item("gtceu:rare_earth_metal_dust", 1))
                .fluidsOut(fluid("minecraft:water", 500))
                .eu(7680)
                .data("euTier", 5)
                .data("ebf_temp", 1760)
                .save(sink);
        recipe(type, "gtceu:naquadah_contain_rare_earth_dust", 800)
                .itemsIn(item("gtceu:naquadah_contain_rare_earth_fluoride_dust", 1))
                .fluidsIn(fluid("gtceu:hydrogen", 2000))
                .itemsOut(item("gtceu:naquadah_contain_rare_earth_dust", 1))
                .fluidsOut(fluid("gtceu:hydrofluoric_acid", 2000))
                .eu(491520)
                .data("euTier", 8)
                .data("ebf_temp", 6800)
                .save(sink);
    }
}
