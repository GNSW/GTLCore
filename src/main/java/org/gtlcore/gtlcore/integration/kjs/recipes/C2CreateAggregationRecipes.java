package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2CreateAggregationRecipes {

    private C2CreateAggregationRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:create_aggregation");
        recipe(type, "gtceu:1", 20)
                .itemsIn(catalyst(circuit(1)))
                .eu(32212254720L)
                .cwu(2013265920)
                .data("euTier", 14)
                .condition(object("dimension", "kubejs:create", "type", "dimension"))
                .save(sink);
    }
}
