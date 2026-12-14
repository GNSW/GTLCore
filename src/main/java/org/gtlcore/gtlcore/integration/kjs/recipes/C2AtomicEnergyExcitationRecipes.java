package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2AtomicEnergyExcitationRecipes {

    private C2AtomicEnergyExcitationRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:atomic_energy_excitation");
        recipe(type, "gtceu:naquadah_fuel", 4000)
                .itemsIn(catalyst(item("gtceu:orichalcum_nanoswarm", 1)), item("gtceu:naquadah_dust", 16))
                .fluidsIn(fluid("gtceu:hydrogen", 30000),
                        fluid("gtceu:nitrogen", 15000),
                        fluid("gtceu:fluorine", 8000),
                        fluid("gtceu:nitric_acid", 8000))
                .fluidsOut(fluid("gtceu:naquadah_fuel", 20000))
                .eu(122880)
                .data("euTier", 7)
                .data("ebf_temp", 12000)
                .save(sink);
        recipe(type, "gtceu:enriched_naquadah_fuel", 4000)
                .itemsIn(catalyst(item("gtceu:vibranium_nanoswarm", 1)), item("gtceu:enriched_naquadah_dust", 16), item("gtceu:antimony_dust", 4))
                .fluidsIn(catalyst(fluid("gtceu:caesium_fluoride", 1000)),
                        fluid("gtceu:hydrogen", 48000),
                        fluid("gtceu:nitrogen", 30000),
                        fluid("gtceu:fluorine", 12000),
                        fluid("gtceu:xenon", 8000),
                        fluid("gtceu:radon", 6000))
                .fluidsOut(fluid("gtceu:enriched_naquadah_fuel", 20000))
                .eu(491520)
                .data("euTier", 8)
                .data("ebf_temp", 12500)
                .save(sink);
        recipe(type, "gtceu:hyper_fuel_1", 3800)
                .itemsIn(item("gtceu:naquadria_dust", 14), item("gtceu:enriched_naquadah_dust", 20), item("gtceu:naquadah_dust", 40))
                .fluidsIn(fluid("gtceu:hydrogen", 100000),
                        fluid("gtceu:nitrogen", 76000),
                        fluid("gtceu:fluorine", 10000),
                        fluid("gtceu:radon", 2000),
                        fluid("gtceu:xenon", 4000),
                        fluid("gtceu:thorium", 4608))
                .fluidsOut(fluid("gtceu:hyper_fuel_1", 24000))
                .eu(1966080)
                .data("euTier", 9)
                .data("ebf_temp", 13200)
                .save(sink);
        recipe(type, "gtceu:hyper_fuel_2", 4000)
                .itemsIn(item("gtceu:dubnium_dust", 4), item("gtceu:fermium_dust", 6))
                .fluidsIn(fluid("gtceu:hyper_fuel_1", 6000),
                        fluid("gtceu:radon", 40000),
                        fluid("gtceu:xenon", 32000),
                        fluid("gtceu:thorium", 3456),
                        fluid("gtceu:naquadria", 864),
                        fluid("gtceu:uranium_235", 2304))
                .fluidsOut(fluid("gtceu:hyper_fuel_2", 9600), fluid("gtceu:hyper_fuel_1", 500))
                .eu(7864320)
                .data("euTier", 10)
                .data("ebf_temp", 14000)
                .save(sink);
        recipe(type, "gtceu:hyper_fuel_3", 4000)
                .itemsIn(item("gtceu:lawrencium_dust", 6), item("gtceu:adamantine_dust", 8))
                .fluidsIn(fluid("gtceu:hyper_fuel_2", 6000),
                        fluid("gtceu:naquadria", 864),
                        fluid("gtceu:thorium", 1728),
                        fluid("gtceu:fermium", 5184),
                        fluid("gtceu:uranium_235", 2304),
                        fluid("gtceu:plutonium_241", 4608))
                .fluidsOut(fluid("gtceu:hyper_fuel_3", 12000), fluid("gtceu:hyper_fuel_2", 750))
                .eu(31457280)
                .data("euTier", 11)
                .data("ebf_temp", 15200)
                .save(sink);
        recipe(type, "gtceu:hyper_fuel_4", 4200)
                .itemsIn(item("gtceu:neutronium_dust", 8), item("gtceu:taranium_dust", 12))
                .fluidsIn(fluid("gtceu:hyper_fuel_3", 6000),
                        fluid("gtceu:nobelium", 8000),
                        fluid("gtceu:thorium", 1728),
                        fluid("gtceu:fermium", 2340),
                        fluid("gtceu:uranium_235", 2304),
                        fluid("gtceu:plutonium_241", 5184))
                .fluidsOut(fluid("gtceu:hyper_fuel_4", 16000), fluid("gtceu:hyper_fuel_3", 1000))
                .eu(31457280)
                .data("euTier", 11)
                .data("ebf_temp", 18000)
                .save(sink);
        recipe(type, "gtceu:concentration_mixing_hyper_fuel_1", 1200)
                .itemsIn(catalyst(item("gtceu:white_dwarf_mtter_nanoswarm", 1)), item("kubejs:resonating_gem", 4), item("gtceu:hassium_dust", 16))
                .fluidsIn(fluid("gtceu:hyper_fuel_4", 8000),
                        fluid("gtceu:helium_plasma", 6000),
                        fluid("gtceu:nickel_plasma", 6000),
                        fluid("gtceu:oganesson", 1152),
                        fluid("gtceu:naquadriatictaranium", 2304),
                        fluid("gtceu:plutonium_241", 864))
                .fluidsOut(fluid("gtceu:concentration_mixing_hyper_fuel_1", 12000), fluid("gtceu:hyper_fuel_4", 1500))
                .eu(125829120)
                .data("euTier", 12)
                .data("ebf_temp", 18800)
                .save(sink);
        recipe(type, "gtceu:concentration_mixing_hyper_fuel_2", 2400)
                .itemsIn(catalyst(item("gtceu:black_dwarf_mtter_nanoswarm", 1)), item("gtceu:draconium_dust", 16), item("gtceu:starmetal_dust", 18))
                .fluidsIn(fluid("gtceu:concentration_mixing_hyper_fuel_1", 6000),
                        fluid("gtceu:cosmic_element", 60000),
                        fluid("gtceu:oxygen_plasma", 6000),
                        fluid("gtceu:argon_plasma", 6000),
                        fluid("gtceu:iron_plasma", 6000),
                        fluid("gtceu:nitrogen_plasma", 6000))
                .fluidsOut(fluid("gtceu:concentration_mixing_hyper_fuel_2", 12000), fluid("gtceu:concentration_mixing_hyper_fuel_1", 2000))
                .eu(503316480)
                .data("euTier", 13)
                .data("ebf_temp", 21000)
                .save(sink);
    }
}
