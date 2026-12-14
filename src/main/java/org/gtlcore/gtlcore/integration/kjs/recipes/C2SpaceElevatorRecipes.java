package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2SpaceElevatorRecipes {

    private C2SpaceElevatorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:space_elevator");
        recipe(type, "gtceu:1", 400)
                .itemsIn(catalyst(circuit(1)))
                .eu(491520)
                .cwu(128)
                .data("euTier", 8)
                .save(sink);
    }
}
