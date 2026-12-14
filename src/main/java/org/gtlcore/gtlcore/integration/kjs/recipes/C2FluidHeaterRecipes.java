package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2FluidHeaterRecipes {

    private C2FluidHeaterRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:fluid_heater");
        recipe(type, "gtceu:bedrock_gas", 100)
                .fluidsIn(fluid("gtceu:clean_bedrock_solution", 1000))
                .fluidsOut(fluid("gtceu:bedrock_gas", 1000))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:azafullerene", 120)
                .itemsIn(catalyst(item("gtceu:tiny_rhenium_dust", 36)))
                .fluidsIn(fluid("gtceu:aminated_fullerene", 100))
                .fluidsOut(fluid("gtceu:azafullerene", 100))
                .eu(480)
                .data("euTier", 3)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:biohmediumsterilized", 400)
                .fluidsIn(fluid("gtceu:biomediumraw", 100))
                .fluidsOut(fluid("gtceu:biohmediumsterilized", 100))
                .eu(480)
                .data("euTier", 3)
                .condition(object("cleanroom", "sterile_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:supercritical_carbon_dioxide", 200)
                .fluidsIn(fluid("gtceu:carbon_dioxide", 1000))
                .fluidsOut(fluid("gtceu:supercritical_carbon_dioxide", 1000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:grade_2_purified_water", 200)
                .fluidsIn(fluid("gtceu:grade_1_purified_water", 1000))
                .fluidsOut(fluid("gtceu:grade_2_purified_water", 900))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
    }
}
