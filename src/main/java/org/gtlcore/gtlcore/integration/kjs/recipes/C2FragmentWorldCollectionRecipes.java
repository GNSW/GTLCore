package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2FragmentWorldCollectionRecipes {

    private C2FragmentWorldCollectionRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:fragment_world_collection");
        recipe(type, "gtceu:make_world_fragments_10", 200)
                .itemsIn(item("gtlcore:world_fragments_overworld", 1), catalyst(item("ad_astra_rocketed:tier_6_rocket", 1)), catalyst(circuit(32)))
                .fluidsIn(fluid("ad_astra:cryo_fuel", 16000))
                .itemsOut(chance(item("gtlcore:miracle_crystal", 1), 1, 10000, 0), item("gtlcore:world_fragments_pluto", 1))
                .eu(8)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "gtceu:make_world_fragments_11", 200)
                .itemsIn(item("gtlcore:world_fragments_overworld", 1), catalyst(item("ad_astra_rocketed:tier_6_rocket", 1)), catalyst(circuit(31)))
                .fluidsIn(fluid("ad_astra:cryo_fuel", 16000))
                .itemsOut(chance(item("gtlcore:miracle_crystal", 1), 1, 10000, 0), item("gtlcore:world_fragments_enceladus", 1))
                .eu(8)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "gtceu:make_world_fragments_12", 200)
                .itemsIn(item("gtlcore:world_fragments_overworld", 1), catalyst(item("ad_astra_rocketed:tier_6_rocket", 1)), catalyst(circuit(30)))
                .fluidsIn(fluid("ad_astra:cryo_fuel", 16000))
                .itemsOut(chance(item("gtlcore:miracle_crystal", 1), 1, 10000, 0), item("gtlcore:world_fragments_titan", 1))
                .eu(8)
                .data("euTier", 0)
                .save(sink);
    }
}
