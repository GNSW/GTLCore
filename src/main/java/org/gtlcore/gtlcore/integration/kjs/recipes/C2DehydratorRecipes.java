package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2DehydratorRecipes {

    private C2DehydratorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:dehydrator");
        recipe(type, "gtceu:germanium_dioxide_dust", 800)
                .fluidsIn(fluid("gtceu:germanium_tetrachloride_solution", 1000), fluid("gtceu:hydrogen", 4000))
                .itemsOut(item("gtceu:germanium_dioxide_dust", 3))
                .fluidsOut(fluid("gtceu:hydrochloric_acid", 4000))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:boron_trioxide_dust", 400)
                .fluidsIn(fluid("gtceu:boric_acide", 2000))
                .itemsOut(item("gtceu:boron_trioxide_dust", 5))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:zeolite_sieving_pellets_dust", 50)
                .itemsIn(item("gtceu:wet_zeolite_sieving_pellets_dust", 1))
                .itemsOut(item("gtceu:zeolite_sieving_pellets_dust", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:phthalic_anhydride_dust", 400)
                .fluidsIn(fluid("gtceu:phthalic_acid", 1000))
                .itemsOut(item("gtceu:phthalic_anhydride_dust", 15))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "kubejs:graphene_iron_plate", 40)
                .itemsIn(catalyst(item("gtceu:long_yttrium_barium_cuprate_rod", 1)))
                .fluidsIn(fluid("gtceu:glucose_iron_solution", 1000))
                .itemsOut(item("kubejs:graphene_iron_plate", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:monomethylhydrazine", 240)
                .itemsIn(item("gtceu:carbon_dust", 1))
                .fluidsIn(fluid("gtceu:hydrazine", 1000), fluid("gtceu:hydrogen", 2000))
                .fluidsOut(fluid("gtceu:monomethylhydrazine", 1000))
                .eu(240)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:la_nd_oxides_solution", 220)
                .fluidsIn(fluid("gtceu:la_nd_oxides_solution", 4000))
                .itemsOut(chance(item("gtceu:lanthanum_oxide_dust", 5), 4300, 10000, 275),
                        chance(item("gtceu:cerium_oxide_dust", 5), 4300, 10000, 275),
                        chance(item("gtceu:praseodymium_oxide_dust", 5), 4300, 10000, 275),
                        chance(item("gtceu:neodymium_oxide_dust", 5), 4300, 10000, 275))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:sm_gd_oxides_solution", 220)
                .fluidsIn(fluid("gtceu:sm_gd_oxides_solution", 4000))
                .itemsOut(chance(item("gtceu:scandium_oxide_dust", 5), 4300, 10000, 275),
                        chance(item("gtceu:samarium_oxide_dust", 5), 4300, 10000, 275),
                        chance(item("gtceu:europium_oxide_dust", 5), 4300, 10000, 275),
                        chance(item("gtceu:gadolinium_oxide_dust", 5), 4300, 10000, 275))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:tb_ho_oxides_solution", 220)
                .fluidsIn(fluid("gtceu:tb_ho_oxides_solution", 4000))
                .itemsOut(chance(item("gtceu:yttrium_oxide_dust", 5), 4300, 10000, 275),
                        chance(item("gtceu:terbium_oxide_dust", 5), 4300, 10000, 275),
                        chance(item("gtceu:dysprosium_oxide_dust", 5), 4300, 10000, 275),
                        chance(item("gtceu:holmium_oxide_dust", 5), 4300, 10000, 275))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:er_lu_oxides_solution", 220)
                .fluidsIn(fluid("gtceu:er_lu_oxides_solution", 4000))
                .itemsOut(chance(item("gtceu:erbium_oxide_dust", 5), 4300, 10000, 275),
                        chance(item("gtceu:thulium_oxide_dust", 5), 4300, 10000, 275),
                        chance(item("gtceu:ytterbium_oxide_dust", 5), 4300, 10000, 275),
                        chance(item("gtceu:lutetium_oxide_dust", 5), 4300, 10000, 275))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:polyimide", 270)
                .fluidsIn(fluid("gtceu:paa", 144))
                .fluidsOut(fluid("gtceu:polyimide", 144))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:stearic_acid", 160)
                .fluidsIn(fluid("gtceu:deglycerated_soap", 1000))
                .itemsOut(item("gtceu:salt_dust", 1))
                .fluidsOut(fluid("gtceu:stearic_acid", 800))
                .eu(2000)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:tungsten_trioxide_dust", 150)
                .itemsIn(item("gtceu:tungstic_acid_dust", 7))
                .itemsOut(item("gtceu:tungsten_trioxide_dust", 4))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:silica_gel_dust", 130)
                .fluidsIn(fluid("gtceu:silica_gel_base", 1000))
                .itemsOut(item("gtceu:silica_gel_dust", 3), item("gtceu:salt_dust", 2))
                .eu(480)
                .data("euTier", 3)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:salt_dust", 160)
                .fluidsIn(fluid("gtceu:salt_water", 1000))
                .itemsOut(item("gtceu:salt_dust", 2))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:residual_triniite_solution", 190)
                .fluidsIn(fluid("gtceu:residual_triniite_solution", 2000))
                .itemsOut(item("gtceu:salt_dust", 1),
                        item("gtceu:sodium_nitrate_dust", 20),
                        chance(item("gtceu:naquadria_dust", 2), 4800, 10000, 0),
                        chance(item("gtceu:enriched_naquadah_dust", 1), 5200, 10000, 0))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:diethyl_ether", 120)
                .itemsIn(catalyst(circuit(1)))
                .fluidsIn(catalyst(fluid("gtceu:sulfuric_acid", 1000)), fluid("gtceu:ethanol", 2000))
                .fluidsOut(fluid("gtceu:diethyl_ether", 1000))
                .eu(750)
                .data("euTier", 4)
                .save(sink);
    }
}
