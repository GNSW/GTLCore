package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2PrecisionLaserEngraverRecipes {

    private C2PrecisionLaserEngraverRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:precision_laser_engraver");
        recipe(type, "kubejs:prepared_cosmic_soc_wafer", 4800)
                .itemsIn(item("kubejs:taranium_wafer", 1),
                        catalyst(item("kubejs:lithography_mask", 1)),
                        catalyst(tag("forge:lenses/yellow", 1)),
                        catalyst(tag("forge:lenses/lime", 1)),
                        catalyst(tag("forge:lenses/light_blue", 1)),
                        catalyst(tag("forge:lenses/cyan", 1)),
                        catalyst(tag("forge:lenses/purple", 1)),
                        catalyst(tag("forge:lenses/black", 1)),
                        catalyst(tag("forge:lenses/blue", 1)))
                .fluidsIn(fluid("gtceu:gamma_rays_photoresist", 1000))
                .itemsOut(item("kubejs:prepared_cosmic_soc_wafer", 1))
                .eu(31457280)
                .cwu(1024)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:high_precision_crystal_soc", 2400)
                .itemsIn(item("gtceu:crystal_soc", 1),
                        catalyst(item("kubejs:lithography_mask", 1)),
                        catalyst(tag("forge:lenses/yellow", 1)),
                        catalyst(tag("forge:lenses/lime", 1)),
                        catalyst(tag("forge:lenses/light_blue", 1)),
                        catalyst(tag("forge:lenses/cyan", 1)),
                        catalyst(tag("forge:lenses/purple", 1)),
                        catalyst(tag("forge:lenses/black", 1)),
                        catalyst(tag("forge:lenses/blue", 1)))
                .fluidsIn(fluid("gtceu:euv_photoresist", 1000))
                .itemsOut(item("kubejs:high_precision_crystal_soc", 1))
                .eu(7864320)
                .cwu(256)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:nm_wafer", 900)
                .itemsIn(item("kubejs:rutherfordium_neutronium_wafer", 1),
                        catalyst(item("kubejs:lithography_mask", 1)),
                        catalyst(tag("forge:lenses/blue", 1)),
                        catalyst(tag("forge:lenses/brown", 1)),
                        catalyst(tag("forge:lenses/orange", 1)),
                        catalyst(tag("forge:lenses/red", 1)),
                        catalyst(item("gtceu:lime_glass_lens", 1)),
                        catalyst(tag("forge:lenses/pink", 1)),
                        catalyst(tag("forge:lenses/gray", 1)))
                .fluidsIn(fluid("gtceu:photoresist", 1000))
                .itemsOut(item("kubejs:nm_wafer", 1))
                .eu(491520)
                .cwu(128)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "kubejs:pm_wafer", 1800)
                .itemsIn(item("kubejs:taranium_wafer", 1),
                        catalyst(item("kubejs:lithography_mask", 1)),
                        catalyst(tag("forge:lenses/blue", 1)),
                        catalyst(tag("forge:lenses/brown", 1)),
                        catalyst(tag("forge:lenses/orange", 1)),
                        catalyst(tag("forge:lenses/red", 1)),
                        catalyst(item("gtceu:lime_glass_lens", 1)),
                        catalyst(tag("forge:lenses/pink", 1)),
                        catalyst(tag("forge:lenses/gray", 1)))
                .fluidsIn(fluid("gtceu:euv_photoresist", 1000))
                .itemsOut(item("kubejs:pm_wafer", 1))
                .eu(1966080)
                .cwu(256)
                .data("euTier", 9)
                .save(sink);
        recipe(type, "kubejs:fm_wafer", 2800)
                .itemsIn(item("kubejs:pm_wafer", 1),
                        catalyst(item("kubejs:grating_lithography_mask", 1)),
                        catalyst(tag("forge:lenses/blue", 1)),
                        catalyst(tag("forge:lenses/brown", 1)),
                        catalyst(tag("forge:lenses/orange", 1)),
                        catalyst(tag("forge:lenses/red", 1)),
                        catalyst(item("gtceu:lime_glass_lens", 1)),
                        catalyst(tag("forge:lenses/pink", 1)),
                        catalyst(tag("forge:lenses/gray", 1)))
                .fluidsIn(fluid("gtceu:gamma_rays_photoresist", 1000))
                .itemsOut(item("kubejs:fm_wafer", 1))
                .eu(7864320)
                .cwu(512)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:raw_photon_carrying_wafer", 600)
                .itemsIn(item("kubejs:rutherfordium_neutronium_wafer", 1),
                        catalyst(item("kubejs:lithography_mask", 1)),
                        catalyst(tag("forge:lenses/light_gray", 1)),
                        catalyst(tag("forge:lenses/purple", 1)),
                        catalyst(tag("forge:lenses/yellow", 1)),
                        catalyst(tag("forge:lenses/magenta", 1)),
                        catalyst(tag("forge:lenses/orange", 1)),
                        catalyst(tag("forge:lenses/light_blue", 1)),
                        catalyst(tag("forge:lenses/pink", 1)))
                .fluidsIn(fluid("gtceu:photoresist", 1000))
                .itemsOut(item("kubejs:raw_photon_carrying_wafer", 1))
                .eu(1966080)
                .cwu(128)
                .data("euTier", 9)
                .save(sink);
    }
}
