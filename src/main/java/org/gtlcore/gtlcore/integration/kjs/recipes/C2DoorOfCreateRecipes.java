package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2DoorOfCreateRecipes {

    private C2DoorOfCreateRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:door_of_create");
        recipe(type, "gtceu:1", 20)
                .itemsIn(catalyst(circuit(1)))
                .eu(8053063680L)
                .data("euTier", 14)
                .condition(object("dimension", "minecraft:overworld", "type", "dimension"))
                .save(sink);
    }
}
