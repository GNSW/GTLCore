package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2FuelRefiningRecipes {

    private C2FuelRefiningRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:fuel_refining");
        recipe(type, "gtceu:cetane_boosted_diesel", 400)
                .itemsIn(item("gtceu:carbon_dust", 16), catalyst(circuit(2)))
                .fluidsIn(fluid("gtceu:hydrogen", 10000),
                        fluid("gtceu:oxygen", 5000),
                        fluid("gtceu:light_fuel", 10000),
                        fluid("gtceu:heavy_fuel", 2000),
                        fluid("gtceu:nitration_mixture", 4000))
                .fluidsOut(fluid("gtceu:cetane_boosted_diesel", 18000))
                .eu(1920)
                .data("euTier", 4)
                .data("ebf_temp", 2200)
                .save(sink);
        recipe(type, "gtceu:cetane_boosted_diesel_b", 600)
                .itemsIn(item("gtceu:carbon_dust", 12), catalyst(circuit(3)))
                .fluidsIn(fluid("gtceu:hydrogen", 10000),
                        fluid("gtceu:oxygen", 5000),
                        fluid("gtceu:bio_diesel", 16000),
                        fluid("gtceu:nitration_mixture", 4000))
                .fluidsOut(fluid("gtceu:cetane_boosted_diesel", 14000))
                .eu(1920)
                .data("euTier", 4)
                .data("ebf_temp", 2500)
                .save(sink);
        recipe(type, "gtceu:high_octane_gasoline", 1200)
                .itemsIn(item("gtceu:carbon_dust", 44), catalyst(circuit(4)))
                .fluidsIn(fluid("gtceu:oxygen", 12000),
                        fluid("gtceu:nitrogen", 8000),
                        fluid("gtceu:naphtha", 16000),
                        fluid("gtceu:refinery_gas", 2000),
                        fluid("gtceu:toluene", 4000),
                        fluid("gtceu:octane", 3000))
                .fluidsOut(fluid("gtceu:high_octane_gasoline", 50000))
                .eu(7680)
                .data("euTier", 5)
                .data("ebf_temp", 4800)
                .save(sink);
        recipe(type, "gtceu:rocket_fuel", 1600)
                .itemsIn(item("gtceu:carbon_dust", 8), catalyst(circuit(5)))
                .fluidsIn(fluid("gtceu:hydrogen", 32000), fluid("gtceu:oxygen", 14000), fluid("gtceu:nitrogen", 12000),
                        fluid("gtceu:chlorine", 10000))
                .fluidsOut(fluid("gtceu:rocket_fuel", 36000))
                .eu(1920)
                .data("euTier", 4)
                .data("ebf_temp", 2600)
                .save(sink);
        recipe(type, "gtceu:rocket_fuel_rp_1", 1200)
                .itemsIn(item("gtceu:carbon_dust", 64), catalyst(circuit(6)))
                .fluidsIn(fluid("gtceu:coal_gas", 80000), fluid("gtceu:oxygen", 10000))
                .fluidsOut(fluid("gtceu:rocket_fuel_rp_1", 4000))
                .eu(1920)
                .data("euTier", 4)
                .data("ebf_temp", 3800)
                .save(sink);
        recipe(type, "gtceu:dense_hydrazine_fuel_mixture", 800)
                .itemsIn(item("gtceu:carbon_dust", 32), catalyst(circuit(7)))
                .fluidsIn(fluid("gtceu:hydrogen", 12000),
                        fluid("gtceu:oxygen", 8000),
                        fluid("gtceu:nitrogen", 10000),
                        fluid("gtceu:hydrogen_peroxide", 4000))
                .fluidsOut(fluid("gtceu:dense_hydrazine_fuel_mixture", 8000))
                .eu(1920)
                .data("euTier", 4)
                .data("ebf_temp", 3200)
                .save(sink);
        recipe(type, "gtceu:rocket_fuel_cn3h7o3", 1200)
                .itemsIn(catalyst(circuit(1)), item("gtceu:carbon_dust", 12))
                .fluidsIn(fluid("gtceu:hydrogen", 14000),
                        fluid("gtceu:nitrogen", 6000),
                        fluid("gtceu:nitric_acid", 3000),
                        fluid("gtceu:hydrogen_peroxide", 2000))
                .fluidsOut(fluid("gtceu:rocket_fuel_cn3h7o3", 4000))
                .eu(7680)
                .data("euTier", 5)
                .data("ebf_temp", 3400)
                .save(sink);
        recipe(type, "gtceu:rocket_fuel_h8n4c2o4", 2000)
                .itemsIn(item("gtceu:carbon_dust", 18), catalyst(circuit(8)))
                .fluidsIn(fluid("gtceu:hydrogen", 30000), fluid("gtceu:nitrogen", 18000), fluid("gtceu:oxygen", 24000))
                .fluidsOut(fluid("gtceu:rocket_fuel_h8n4c2o4", 12000))
                .eu(7680)
                .data("euTier", 5)
                .data("ebf_temp", 5000)
                .save(sink);
        recipe(type, "ad_astra:cryo_fuel", 6400)
                .itemsIn(item("ad_astra:ice_shard", 8), item("gtceu:carbon_dust", 60), catalyst(circuit(9)))
                .fluidsIn(fluid("gtceu:hydrogen", 42000),
                        fluid("gtceu:oxygen", 20000),
                        fluid("gtceu:nitrogen", 8000),
                        fluid("gtceu:heavy_fuel", 1000),
                        fluid("gtceu:light_fuel", 4000))
                .fluidsOut(fluid("ad_astra:cryo_fuel", 8000))
                .eu(30720)
                .data("euTier", 6)
                .data("ebf_temp", 10000)
                .save(sink);
        recipe(type, "gtceu:stellar_energy_rocket_fuel", 7200)
                .itemsIn(item("minecraft:fire_charge", 64), item("gtceu:hmxexplosive_dust", 8), item("gtceu:enriched_naquadah_dust", 4))
                .fluidsIn(fluid("gtceu:hydrogen_peroxide", 8000),
                        fluid("gtceu:rocket_fuel_cn3h7o3", 8000),
                        fluid("gtceu:dense_hydrazine_fuel_mixture", 12000),
                        fluid("gtceu:rocket_fuel_rp_1", 4000),
                        fluid("gtceu:nitration_mixture", 4000),
                        fluid("gtceu:benzene", 4000))
                .fluidsOut(fluid("gtceu:stellar_energy_rocket_fuel", 40000))
                .eu(7680)
                .data("euTier", 5)
                .data("ebf_temp", 14400)
                .save(sink);
    }
}
