package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2DragonEggCopierRecipes {

    private C2DragonEggCopierRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:dragon_egg_copier");
        recipe(type, "gtceu:dragon_egg_copier", 200)
                .itemsIn(item("minecraft:dragon_egg", 1))
                .fluidsIn(fluid("gtceu:biohmediumsterilized", 100))
                .itemsOut(item("minecraft:dragon_egg", 1), chance(item("minecraft:dragon_egg", 1), 2000, 10000, 1000))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
    }
}
