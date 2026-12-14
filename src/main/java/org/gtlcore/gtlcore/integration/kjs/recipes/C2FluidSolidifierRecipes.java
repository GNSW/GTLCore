package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2FluidSolidifierRecipes {

    private C2FluidSolidifierRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:fluid_solidifier");
        recipe(type, "gtceu:degenerate_rhenium_plate", 400)
                .itemsIn(catalyst(item("gtceu:plate_casting_mold", 1)))
                .fluidsIn(fluid("gtceu:liquid_degenerate_rhenium", 144))
                .itemsOut(item("gtceu:degenerate_rhenium_plate", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "gtceu:xenoxene_crystal_dust", 200)
                .itemsIn(item("gtceu:perlite_dust", 3))
                .fluidsIn(fluid("gtceu:xenoxene_mixture", 1000))
                .itemsOut(item("gtceu:xenoxene_crystal_dust", 3))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "kubejs:kevlar_fiber", 800)
                .itemsIn(catalyst(item("gtceu:nugget_casting_mold", 1)))
                .fluidsIn(fluid("gtceu:liquidcrystalkevlar", 72))
                .itemsOut(item("kubejs:kevlar_fiber", 1))
                .eu(30)
                .data("euTier", 1)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:memory_foam_block", 60)
                .itemsIn(catalyst(item("gtceu:block_casting_mold", 1)))
                .fluidsIn(fluid("gtceu:viscoelastic_polyurethane_foam", 1000))
                .itemsOut(item("kubejs:memory_foam_block", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:pellet_antimatter", 800)
                .itemsIn(catalyst(item("kubejs:ball_field_shape", 1)))
                .fluidsIn(fluid("gtceu:antimatter", 1000))
                .itemsOut(item("kubejs:pellet_antimatter", 1))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:luminessence_dust", 200)
                .itemsIn(item("gtceu:highenergymixture_dust", 2))
                .fluidsIn(fluid("gtceu:phosphoric_acid", 2000))
                .itemsOut(item("gtceu:luminessence_dust", 1))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
    }
}
