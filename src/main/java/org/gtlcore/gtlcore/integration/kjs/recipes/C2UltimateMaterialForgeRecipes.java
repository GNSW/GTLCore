package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2UltimateMaterialForgeRecipes {

    private C2UltimateMaterialForgeRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:ultimate_material_forge");
        recipe(type, "kubejs:proto_matter", 1600)
                .itemsIn(item("kubejs:triplet_neutronium_sphere", 1))
                .fluidsIn(fluid("gtceu:uu_matter", 1000))
                .itemsOut(item("kubejs:proto_matter", 1), chance(item("gtceu:neutronium_ingot", 1), 6000, 10000, 0))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "kubejs:pellet_antimatter", 2000)
                .itemsIn(item("ae2:matter_ball", 64), item("gtceu:neutronium_nugget", 1))
                .fluidsIn(fluid("gtceu:uu_matter", 1000), fluid("gtceu:antihydrogen", 10))
                .itemsOut(item("kubejs:pellet_antimatter", 1), chance(item("kubejs:void_matter", 1), 100, 10000, 0))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "kubejs:corporeal_matter", 800)
                .itemsIn(item("kubejs:proto_matter", 1), item("minecraft:iron_block", 1))
                .fluidsIn(fluid("gtceu:uu_matter", 1000), fluid("gtceu:nihonium", 100))
                .itemsOut(item("kubejs:corporeal_matter", 1), chance(item("gtceu:heavy_quark_degenerate_matter_nugget", 1), 500, 10000, 0))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "kubejs:kinetic_matter", 600)
                .itemsIn(item("kubejs:corporeal_matter", 1), item("gtceu:tritanium_block", 1))
                .fluidsIn(fluid("gtceu:uu_matter", 1000), fluid("gtceu:naquadria", 1000))
                .itemsOut(item("kubejs:kinetic_matter", 1), chance(item("kubejs:amorphous_matter", 1), 200, 10000, 0))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "kubejs:amorphous_matter", 800)
                .itemsIn(item("kubejs:corporeal_matter", 1), item("gtceu:carbon_nanotubes_block", 1))
                .fluidsIn(fluid("gtceu:uu_matter", 1000), fluid("gtceu:legendarium", 1000))
                .itemsOut(item("kubejs:amorphous_matter", 1), chance(item("kubejs:essentia_matter", 1), 100, 10000, 0))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "kubejs:essentia_matter", 1200)
                .itemsIn(item("kubejs:amorphous_matter", 1), item("gtceu:heavy_quark_degenerate_matter_block", 1))
                .fluidsIn(fluid("gtceu:uu_matter", 1000), fluid("gtceu:quantumchromodynamically_confined_matter", 1000))
                .itemsOut(item("kubejs:essentia_matter", 1), chance(item("kubejs:dark_matter", 1), 100, 10000, 0))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "kubejs:omni_matter", 800)
                .itemsIn(item("kubejs:essentia_matter", 1), item("kubejs:kinetic_matter", 1))
                .fluidsIn(fluid("gtceu:uu_matter", 1000), fluid("gtceu:dense_neutron_plasma", 1000))
                .itemsOut(item("kubejs:omni_matter", 1), chance(item("gtceu:tiny_cosmicneutronium_dust", 1), 1000, 10000, 0))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:void_matter", 400)
                .itemsIn(item("kubejs:omni_matter", 1), item("kubejs:pellet_antimatter", 1))
                .fluidsIn(fluid("gtceu:uu_matter", 2000), fluid("gtceu:gluons", 1000))
                .itemsOut(item("kubejs:void_matter", 1), chance(item("kubejs:corporeal_matter", 1), 2000, 10000, 0))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:temporal_matter", 600)
                .itemsIn(catalyst(item("kubejs:quantum_anomaly", 1)), item("kubejs:kinetic_matter", 1))
                .fluidsIn(fluid("gtceu:uu_matter", 1000), fluid("gtceu:draconiumawakened_plasma", 1000))
                .itemsOut(item("kubejs:temporal_matter", 1), chance(item("kubejs:omni_matter", 1), 500, 10000, 0))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:dark_matter", 1200)
                .itemsIn(item("kubejs:temporal_matter", 1), item("kubejs:void_matter", 1))
                .fluidsIn(fluid("gtceu:uu_matter", 3000), fluid("gtceu:dimensionallytranscendentcrudecatalyst", 1000))
                .itemsOut(item("kubejs:dark_matter", 1), chance(item("kubejs:kinetic_matter", 1), 1000, 10000, 0))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
    }
}
