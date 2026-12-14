package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2ExtruderRecipes {

    private C2ExtruderRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:extruder");
        recipe(type, "kubejs:special_ceramics", 20)
                .itemsIn(item("gtceu:special_ceramics_dust", 2), catalyst(item("gtceu:plate_extruder_mold", 1)))
                .itemsOut(item("kubejs:special_ceramics", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
    }
}
