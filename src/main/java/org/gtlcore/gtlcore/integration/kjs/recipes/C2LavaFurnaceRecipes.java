package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2LavaFurnaceRecipes {

    private C2LavaFurnaceRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:lava_furnace");
        recipe(type, "gtceu:lava_furnace", 200)
                .itemsIn(tag("forge:cobblestone", 1))
                .fluidsOut(fluid("minecraft:lava", 1000))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:lava_furnace1", 200)
                .itemsIn(tag("forge:stone", 1))
                .fluidsOut(fluid("minecraft:lava", 1000))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
    }
}
