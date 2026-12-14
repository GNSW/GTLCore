package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2FissionReactorRecipes {

    private C2FissionReactorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:fission_reactor");
        recipe(type, "kubejs:reactor_thorium_simple", 134400)
                .itemsIn(item("kubejs:reactor_thorium_simple", 1))
                .itemsOut(item("kubejs:depleted_reactor_thorium_simple", 1))
                .eu(6)
                .data("FRheat", 1.0D)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:reactor_thorium_dual", 172800)
                .itemsIn(item("kubejs:reactor_thorium_dual", 1))
                .itemsOut(item("kubejs:depleted_reactor_thorium_dual", 1))
                .eu(8)
                .data("FRheat", 2.0D)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:reactor_thorium_quad", 216000)
                .itemsIn(item("kubejs:reactor_thorium_quad", 1))
                .itemsOut(item("kubejs:depleted_reactor_thorium_quad", 1))
                .eu(10)
                .data("FRheat", 3.0D)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:reactor_uranium_simple", 112000)
                .itemsIn(item("kubejs:reactor_uranium_simple", 1))
                .itemsOut(item("kubejs:depleted_reactor_uranium_simple", 1))
                .eu(3)
                .data("FRheat", 4.0D)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:reactor_uranium_dual", 144000)
                .itemsIn(item("kubejs:reactor_uranium_dual", 1))
                .itemsOut(item("kubejs:depleted_reactor_uranium_dual", 1))
                .eu(4)
                .data("FRheat", 5.0D)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:reactor_uranium_quad", 180000)
                .itemsIn(item("kubejs:reactor_uranium_quad", 1))
                .itemsOut(item("kubejs:depleted_reactor_uranium_quad", 1))
                .eu(5)
                .data("FRheat", 6.0D)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:reactor_mox_simple", 78400)
                .itemsIn(item("kubejs:reactor_mox_simple", 1))
                .itemsOut(item("kubejs:depleted_reactor_mox_simple", 1))
                .eu(1)
                .data("FRheat", 6.0D)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:reactor_mox_dual", 100800)
                .itemsIn(item("kubejs:reactor_mox_dual", 1))
                .itemsOut(item("kubejs:depleted_reactor_mox_dual", 1))
                .eu(2)
                .data("FRheat", 7.0D)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:reactor_mox_quad", 128000)
                .itemsIn(item("kubejs:reactor_mox_quad", 1))
                .itemsOut(item("kubejs:depleted_reactor_mox_quad", 1))
                .eu(3)
                .data("FRheat", 8.0D)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:reactor_naquadah_simple", 160000)
                .itemsIn(item("kubejs:reactor_naquadah_simple", 1))
                .itemsOut(item("kubejs:depleted_reactor_naquadah_simple", 1))
                .eu(3)
                .data("FRheat", 7.0D)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:reactor_naquadah_dual", 240000)
                .itemsIn(item("kubejs:reactor_naquadah_dual", 1))
                .itemsOut(item("kubejs:depleted_reactor_naquadah_dual", 1))
                .eu(5)
                .data("FRheat", 8.0D)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:reactor_naquadah_quad", 360000)
                .itemsIn(item("kubejs:reactor_naquadah_quad", 1))
                .itemsOut(item("kubejs:depleted_reactor_naquadah_quad", 1))
                .eu(7)
                .data("FRheat", 9.0D)
                .data("euTier", 0)
                .save(sink);
    }
}
