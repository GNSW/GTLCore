package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2NanoForgeRecipes {

    private C2NanoForgeRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:nano_forge");
        recipe(type, "gtceu:carbon_nanoswarm", 40000)
                .itemsIn(catalyst(item("gtceu:lime_glass_lens", 1)), item("gtceu:carbon_block", 64), item("gtceu:soc", 64))
                .fluidsIn(fluid("gtceu:soldering_alloy", 20000), fluid("gtceu:lubricant", 20000))
                .itemsOut(item("gtceu:carbon_nanoswarm", 64))
                .eu(491520)
                .data("euTier", 8)
                .data("nano_forge_tier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:glowstone_nanoswarm", 160000)
                .itemsIn(catalyst(item("gtceu:orange_glass_lens", 1)), item("minecraft:glowstone", 64), item("gtceu:advanced_soc", 64))
                .fluidsIn(fluid("gtceu:uu_amplifier", 10000), fluid("gtceu:soldering_alloy", 20000), fluid("gtceu:lubricant", 20000))
                .itemsOut(item("gtceu:glowstone_nanoswarm", 64))
                .eu(491520)
                .data("euTier", 8)
                .data("nano_forge_tier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:copper_nanoswarm", 20000)
                .itemsIn(catalyst(item("gtceu:brown_glass_lens", 1)), item("minecraft:copper_block", 8), item("gtceu:soc", 8))
                .fluidsIn(fluid("gtceu:naquadah", 2000), fluid("gtceu:soldering_alloy", 10000), fluid("gtceu:bismuth", 10000))
                .itemsOut(item("gtceu:copper_nanoswarm", 1))
                .eu(491520)
                .data("euTier", 8)
                .data("nano_forge_tier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:iron_nanoswarm", 20000)
                .itemsIn(catalyst(item("gtceu:gray_glass_lens", 1)), item("minecraft:iron_block", 8), item("gtceu:soc", 8))
                .fluidsIn(fluid("gtceu:naquadah", 2000), fluid("gtceu:soldering_alloy", 10000), fluid("gtceu:bismuth", 10000))
                .itemsOut(item("gtceu:iron_nanoswarm", 1))
                .eu(491520)
                .data("euTier", 8)
                .data("nano_forge_tier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:gold_nanoswarm", 20000)
                .itemsIn(catalyst(item("gtceu:yellow_glass_lens", 1)), item("minecraft:gold_block", 8), item("gtceu:soc", 16))
                .fluidsIn(fluid("gtceu:enriched_naquadah", 2000), fluid("gtceu:soldering_alloy", 20000), fluid("gtceu:bismuth", 20000))
                .itemsOut(item("gtceu:gold_nanoswarm", 1))
                .eu(491520)
                .data("euTier", 8)
                .data("nano_forge_tier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:silver_nanoswarm", 20000)
                .itemsIn(catalyst(item("gtceu:light_gray_glass_lens", 1)), item("gtceu:silver_block", 8), item("gtceu:soc", 16))
                .fluidsIn(fluid("gtceu:enriched_naquadah", 2000), fluid("gtceu:soldering_alloy", 20000), fluid("gtceu:bismuth", 20000))
                .itemsOut(item("gtceu:silver_nanoswarm", 1))
                .eu(491520)
                .data("euTier", 8)
                .data("nano_forge_tier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:iridium_nanoswarm", 40000)
                .itemsIn(catalyst(item("gtceu:glass_lens", 1)), item("gtceu:iridium_block", 8), item("gtceu:soc", 32))
                .fluidsIn(fluid("gtceu:naquadria", 2000), fluid("gtceu:hafnium", 8000), fluid("gtceu:soldering_alloy", 20000))
                .itemsOut(item("gtceu:iridium_nanoswarm", 1))
                .eu(491520)
                .data("euTier", 8)
                .data("nano_forge_tier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:osmium_nanoswarm", 40000)
                .itemsIn(catalyst(item("gtceu:diamond_lens", 1)), item("gtceu:osmium_block", 8), item("gtceu:soc", 32))
                .fluidsIn(fluid("gtceu:naquadria", 2000), fluid("gtceu:hafnium", 8000), fluid("gtceu:soldering_alloy", 20000))
                .itemsOut(item("gtceu:osmium_nanoswarm", 1))
                .eu(491520)
                .data("euTier", 8)
                .data("nano_forge_tier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:rhenium_nanoswarm", 80000)
                .itemsIn(catalyst(item("gtceu:cyan_glass_lens", 1)), item("gtceu:rhenium_block", 8), item("gtceu:soc", 64))
                .fluidsIn(fluid("gtceu:naquadria", 2000), fluid("gtceu:uu_amplifier", 2000), fluid("gtceu:soldering_alloy", 20000))
                .itemsOut(item("gtceu:rhenium_nanoswarm", 1))
                .eu(491520)
                .data("euTier", 8)
                .data("nano_forge_tier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:naquadah_nanoswarm", 160000)
                .itemsIn(catalyst(item("gtceu:emerald_lens", 1)), item("gtceu:naquadah_block", 8), item("gtceu:advanced_soc", 16))
                .fluidsIn(fluid("gtceu:naquadria", 8000), fluid("gtceu:uu_amplifier", 2000), fluid("gtceu:mutated_living_solder", 20000))
                .itemsOut(item("gtceu:naquadah_nanoswarm", 1))
                .eu(491520)
                .data("euTier", 8)
                .data("nano_forge_tier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:neutronium_nanoswarm", 320000)
                .itemsIn(catalyst(item("gtceu:nether_star_lens", 1)),
                        item("gtceu:neutronium_block", 8),
                        item("gtceu:soc", 64),
                        item("gtceu:advanced_soc", 32))
                .fluidsIn(fluid("gtceu:neutronium", 4000), fluid("gtceu:uu_amplifier", 2000), fluid("gtceu:mutated_living_solder", 20000))
                .itemsOut(item("gtceu:neutronium_nanoswarm", 1))
                .eu(491520)
                .data("euTier", 8)
                .data("nano_forge_tier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:orichalcum_nanoswarm", 320000)
                .itemsIn(catalyst(item("gtceu:magenta_glass_lens", 1)),
                        item("gtceu:orichalcum_block", 8),
                        item("gtceu:advanced_soc", 64),
                        item("gtceu:advanced_soc", 64))
                .fluidsIn(fluid("gtceu:neutronium", 8000), fluid("gtceu:uu_amplifier", 4000), fluid("gtceu:mutated_living_solder", 40000))
                .itemsOut(item("gtceu:orichalcum_nanoswarm", 1))
                .eu(491520)
                .data("euTier", 8)
                .data("nano_forge_tier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:enderium_nanoswarm", 20000)
                .itemsIn(catalyst(item("gtceu:green_glass_lens", 1)),
                        item("gtceu:enderium_block", 8),
                        item("gtceu:advanced_soc", 64),
                        item("gtceu:advanced_soc", 64))
                .fluidsIn(fluid("gtceu:neutronium", 8000), fluid("gtceu:uu_amplifier", 4000), fluid("gtceu:mutated_living_solder", 40000))
                .itemsOut(item("gtceu:enderium_nanoswarm", 1))
                .eu(7864320)
                .data("euTier", 10)
                .data("nano_forge_tier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:infuscolium_nanoswarm", 20000)
                .itemsIn(catalyst(item("gtceu:pink_glass_lens", 1)),
                        item("gtceu:infuscolium_block", 8),
                        item("gtceu:advanced_soc", 64),
                        item("gtceu:highly_advanced_soc", 32))
                .fluidsIn(fluid("gtceu:neutronium", 8000), fluid("gtceu:uu_amplifier", 4000), fluid("gtceu:mutated_living_solder", 40000))
                .itemsOut(item("gtceu:infuscolium_nanoswarm", 1))
                .eu(7864320)
                .data("euTier", 10)
                .data("nano_forge_tier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:uruium_nanoswarm", 40000)
                .itemsIn(catalyst(item("gtceu:light_blue_glass_lens", 1)),
                        item("gtceu:uruium_block", 8),
                        item("gtceu:advanced_soc", 64),
                        item("gtceu:highly_advanced_soc", 64))
                .fluidsIn(fluid("gtceu:uu_matter", 20000),
                        fluid("gtceu:mutated_living_solder", 40000),
                        fluid("gtceu:super_mutated_living_solder", 40000))
                .itemsOut(item("gtceu:uruium_nanoswarm", 1))
                .eu(7864320)
                .data("euTier", 10)
                .data("nano_forge_tier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:vibranium_nanoswarm", 40000)
                .itemsIn(catalyst(item("gtceu:light_blue_glass_lens", 1)),
                        item("gtceu:vibranium_block", 8),
                        item("gtceu:highly_advanced_soc", 64),
                        item("gtceu:highly_advanced_soc", 64))
                .fluidsIn(fluid("gtceu:uu_matter", 20000),
                        fluid("gtceu:mutated_living_solder", 40000),
                        fluid("gtceu:super_mutated_living_solder", 40000))
                .itemsOut(item("gtceu:vibranium_nanoswarm", 1))
                .eu(7864320)
                .data("euTier", 10)
                .data("nano_forge_tier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:starmetal_nanoswarm", 80000)
                .itemsIn(catalyst(item("gtceu:red_glass_lens", 1)),
                        item("gtceu:starmetal_block", 8),
                        item("gtceu:highly_advanced_soc", 64),
                        item("gtceu:highly_advanced_soc", 64),
                        item("gtceu:exquisite_glass_gem", 64),
                        item("gtceu:exquisite_amethyst_gem", 64))
                .fluidsIn(fluid("gtceu:uu_matter", 40000),
                        fluid("gtceu:mutated_living_solder", 80000),
                        fluid("gtceu:super_mutated_living_solder", 80000))
                .itemsOut(item("gtceu:starmetal_nanoswarm", 1))
                .eu(7864320)
                .data("euTier", 10)
                .data("nano_forge_tier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:draconium_nanoswarm", 160000)
                .itemsIn(catalyst(item("gtceu:purple_glass_lens", 1)),
                        item("gtceu:draconium_block", 8),
                        item("gtceu:highly_advanced_soc_wafer", 32),
                        item("kubejs:optical_ram_wafer", 32),
                        item("kubejs:optical_soc", 32),
                        item("kubejs:exotic_processing_core", 8))
                .fluidsIn(fluid("gtceu:uu_matter", 40000),
                        fluid("gtceu:mutated_living_solder", 80000),
                        fluid("gtceu:super_mutated_living_solder", 80000))
                .itemsOut(item("gtceu:draconium_nanoswarm", 1))
                .eu(7864320)
                .data("euTier", 10)
                .data("nano_forge_tier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:cosmicneutronium_nanoswarm", 20000)
                .itemsIn(catalyst(item("gtceu:black_glass_lens", 1)),
                        item("gtceu:cosmicneutronium_block", 8),
                        item("kubejs:optical_soc", 32),
                        item("kubejs:exotic_wafer", 32),
                        item("kubejs:cosmic_ram_wafer", 16),
                        item("kubejs:cosmic_processing_unit_core", 8))
                .fluidsIn(fluid("gtceu:uu_matter", 40000), fluid("gtceu:crystalmatrix", 40000), fluid("gtceu:liquid_cosmic_mesh", 40000))
                .itemsOut(item("gtceu:cosmicneutronium_nanoswarm", 1))
                .eu(125829120)
                .data("euTier", 12)
                .data("nano_forge_tier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:white_dwarf_mtter_nanoswarm", 10000)
                .itemsIn(catalyst(item("gtceu:ruby_lens", 1)),
                        item("gtceu:white_dwarf_mtter_block", 8),
                        item("kubejs:cosmic_processing_unit_core", 8))
                .fluidsIn(fluid("gtceu:uu_matter", 40000), fluid("gtceu:neutronium", 40000), fluid("gtceu:cosmic_element", 40000))
                .itemsOut(item("gtceu:white_dwarf_mtter_nanoswarm", 1))
                .eu(125829120)
                .data("euTier", 12)
                .data("nano_forge_tier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:black_dwarf_mtter_nanoswarm", 10000)
                .itemsIn(catalyst(item("gtceu:ruby_lens", 1)),
                        item("gtceu:black_dwarf_mtter_block", 8),
                        item("kubejs:cosmic_processing_unit_core", 8))
                .fluidsIn(fluid("gtceu:uu_matter", 40000), fluid("gtceu:neutronium", 40000), fluid("gtceu:cosmic_element", 40000))
                .itemsOut(item("gtceu:black_dwarf_mtter_nanoswarm", 1))
                .eu(125829120)
                .data("euTier", 12)
                .data("nano_forge_tier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:spacetime_nanoswarm", 40000)
                .itemsIn(catalyst(item("gtceu:sapphire_lens", 1)),
                        catalyst(item("kubejs:quantum_anomaly", 1)),
                        item("gtceu:spacetime_block", 8),
                        item("kubejs:eigenfolded_kerr_manifold", 4),
                        item("kubejs:supracausal_ram_wafer", 16),
                        item("kubejs:supracausal_processing_core", 8))
                .fluidsIn(fluid("gtceu:uu_matter", 80000), fluid("gtceu:infinity", 40000), fluid("gtceu:temporalfluid", 40000))
                .itemsOut(item("gtceu:spacetime_nanoswarm", 1))
                .eu(125829120)
                .data("euTier", 12)
                .data("nano_forge_tier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:transcendentmetal_nanoswarm", 80000)
                .itemsIn(catalyst(item("kubejs:non_linear_optical_lens", 1)),
                        catalyst(item("kubejs:hypercube", 1)),
                        item("gtceu:rhenium_nanoswarm", 1),
                        item("gtceu:transcendentmetal_block", 8),
                        item("kubejs:recursively_folded_negative_space", 8),
                        tag("gtceu:circuits/max", 1))
                .fluidsIn(fluid("gtceu:uu_matter", 80000), fluid("gtceu:raw_star_matter_plasma", 40000), fluid("gtceu:spatialfluid", 20000))
                .itemsOut(item("gtceu:transcendentmetal_nanoswarm", 1))
                .eu(125829120)
                .data("euTier", 12)
                .data("nano_forge_tier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:eternity_nanoswarm", 160000)
                .itemsIn(catalyst(item("gtceu:blue_glass_lens", 1)),
                        catalyst(item("kubejs:quantum_anomaly", 1)),
                        catalyst(item("kubejs:eternity_catalyst", 1)),
                        item("gtceu:neutronium_nanoswarm", 1),
                        item("gtceu:eternity_block", 8),
                        item("kubejs:ctc_computational_unit", 8))
                .fluidsIn(fluid("gtceu:spatialfluid", 80000), fluid("gtceu:exciteddtsc", 80000), fluid("gtceu:primordialmatter", 80000))
                .itemsOut(item("gtceu:eternity_nanoswarm", 1))
                .eu(125829120)
                .data("euTier", 12)
                .data("nano_forge_tier", 3.0D)
                .save(sink);
    }
}
