package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2PetrochemicalPlantRecipes {

    private C2PetrochemicalPlantRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:petrochemical_plant");
        recipe(type, "gtceu:petrochemical_plant_1", 200)
                .fluidsIn(fluid("gtceu:oil", 1000), fluid("gtceu:steam", 1000))
                .fluidsOut(fluid("gtceu:toluene", 60),
                        fluid("gtceu:benzene", 180),
                        fluid("gtceu:octane", 60),
                        fluid("gtceu:butane", 80),
                        fluid("gtceu:butene", 100),
                        fluid("gtceu:butadiene", 90),
                        fluid("gtceu:propane", 80),
                        fluid("gtceu:propene", 400),
                        fluid("gtceu:ethane", 80),
                        fluid("gtceu:ethylene", 400),
                        fluid("gtceu:methane", 400),
                        fluid("gtceu:helium", 20))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:petrochemical_plant_2", 200)
                .fluidsIn(fluid("gtceu:oil_medium", 1000), fluid("gtceu:steam", 1000))
                .fluidsOut(fluid("gtceu:toluene", 40),
                        fluid("gtceu:benzene", 200),
                        fluid("gtceu:octane", 30),
                        fluid("gtceu:butane", 70),
                        fluid("gtceu:butene", 100),
                        fluid("gtceu:butadiene", 100),
                        fluid("gtceu:propane", 30),
                        fluid("gtceu:propene", 600),
                        fluid("gtceu:ethane", 130),
                        fluid("gtceu:ethylene", 1000),
                        fluid("gtceu:methane", 1000),
                        fluid("gtceu:helium", 10))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:petrochemical_plant_3", 200)
                .fluidsIn(fluid("gtceu:oil_heavy", 1000), fluid("gtceu:steam", 1000))
                .fluidsOut(fluid("gtceu:toluene", 240),
                        fluid("gtceu:benzene", 1200),
                        fluid("gtceu:octane", 20),
                        fluid("gtceu:butane", 60),
                        fluid("gtceu:butene", 240),
                        fluid("gtceu:butadiene", 150),
                        fluid("gtceu:propane", 30),
                        fluid("gtceu:propene", 300),
                        fluid("gtceu:ethane", 45),
                        fluid("gtceu:ethylene", 450),
                        fluid("gtceu:methane", 450),
                        fluid("gtceu:helium", 10))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:petrochemical_plant_4", 200)
                .fluidsIn(fluid("gtceu:oil_light", 1000), fluid("gtceu:steam", 1000))
                .fluidsOut(fluid("gtceu:toluene", 20),
                        fluid("gtceu:benzene", 100),
                        fluid("gtceu:octane", 20),
                        fluid("gtceu:butane", 120),
                        fluid("gtceu:butene", 80),
                        fluid("gtceu:butadiene", 80),
                        fluid("gtceu:propane", 140),
                        fluid("gtceu:propene", 90),
                        fluid("gtceu:ethane", 200),
                        fluid("gtceu:ethylene", 250),
                        fluid("gtceu:methane", 2000),
                        fluid("gtceu:helium", 40))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
    }
}
