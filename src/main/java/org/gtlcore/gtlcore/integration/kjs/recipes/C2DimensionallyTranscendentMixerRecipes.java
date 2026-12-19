package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2DimensionallyTranscendentMixerRecipes {

    private C2DimensionallyTranscendentMixerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:dimensionally_transcendent_mixer");
        recipe(type, "gtceu:not_found", 2200)
                .itemsIn(item("gtceu:carbon_dust", 1),
                        item("gtceu:phosphorus_dust", 1),
                        item("gtceu:sulfur_dust", 1),
                        item("gtceu:selenium_dust", 1),
                        item("gtceu:iodine_dust", 1))
                .fluidsIn(fluid("gtceu:hydrogen", 1000),
                        fluid("gtceu:nitrogen", 1000),
                        fluid("gtceu:oxygen", 1000),
                        fluid("gtceu:fluorine", 1000),
                        fluid("gtceu:chlorine", 1000),
                        fluid("gtceu:bromine", 1000))
                .fluidsOut(fluid("gtceu:not_found", 11000))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:noble_gas", 1200)
                .fluidsIn(fluid("gtceu:helium", 1000),
                        fluid("gtceu:neon", 1000),
                        fluid("gtceu:argon", 1000),
                        fluid("gtceu:krypton", 1000),
                        fluid("gtceu:xenon", 1000),
                        fluid("gtceu:radon", 1000))
                .fluidsOut(fluid("gtceu:noble_gas", 6000))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:metalloid_dust", 1400)
                .itemsIn(item("gtceu:boron_dust", 1),
                        item("gtceu:silicon_dust", 1),
                        item("gtceu:germanium_dust", 1),
                        item("gtceu:arsenic_dust", 1),
                        item("gtceu:antimony_dust", 1),
                        item("gtceu:tellurium_dust", 1),
                        item("gtceu:astatine_dust", 1))
                .itemsOut(item("gtceu:metalloid_dust", 7))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:poor_dust", 1600)
                .itemsIn(item("gtceu:aluminium_dust", 1),
                        item("gtceu:gallium_dust", 1),
                        item("gtceu:indium_dust", 1),
                        item("gtceu:tin_dust", 1),
                        item("gtceu:thallium_dust", 1),
                        item("gtceu:lead_dust", 1),
                        item("gtceu:bismuth_dust", 1),
                        item("gtceu:polonium_dust", 1))
                .itemsOut(item("gtceu:poor_dust", 8))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:transition_1_dust", 1800)
                .itemsIn(item("gtceu:titanium_dust", 1),
                        item("gtceu:vanadium_dust", 1),
                        item("gtceu:chromium_dust", 1),
                        item("gtceu:manganese_dust", 1),
                        item("gtceu:iron_dust", 1),
                        item("gtceu:cobalt_dust", 1),
                        item("gtceu:nickel_dust", 1),
                        item("gtceu:copper_dust", 1),
                        item("gtceu:zinc_dust", 1))
                .itemsOut(item("gtceu:transition_1_dust", 9))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:transition_2_dust", 1800)
                .itemsIn(item("gtceu:zirconium_dust", 1),
                        item("gtceu:niobium_dust", 1),
                        item("gtceu:molybdenum_dust", 1),
                        item("gtceu:technetium_dust", 1),
                        item("gtceu:ruthenium_dust", 1),
                        item("gtceu:rhodium_dust", 1),
                        item("gtceu:palladium_dust", 1),
                        item("gtceu:silver_dust", 1),
                        item("gtceu:cadmium_dust", 1))
                .itemsOut(item("gtceu:transition_2_dust", 9))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:transition_3_dust", 1800)
                .itemsIn(item("gtceu:hafnium_dust", 1),
                        item("gtceu:tantalum_dust", 1),
                        item("gtceu:tungsten_dust", 1),
                        item("gtceu:rhenium_dust", 1),
                        item("gtceu:osmium_dust", 1),
                        item("gtceu:iridium_dust", 1),
                        item("gtceu:platinum_dust", 1),
                        item("gtceu:gold_dust", 1))
                .fluidsIn(fluid("gtceu:mercury", 1000))
                .itemsOut(item("gtceu:transition_3_dust", 9))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:alkaline_earth_dust", 1200)
                .itemsIn(item("gtceu:beryllium_dust", 1),
                        item("gtceu:magnesium_dust", 1),
                        item("gtceu:calcium_dust", 1),
                        item("gtceu:strontium_dust", 1),
                        item("gtceu:barium_dust", 1),
                        item("gtceu:radium_dust", 1))
                .itemsOut(item("gtceu:alkaline_earth_dust", 6))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:alkaline_dust", 1200)
                .itemsIn(item("gtceu:lithium_dust", 1),
                        item("gtceu:sodium_dust", 1),
                        item("gtceu:potassium_dust", 1),
                        item("gtceu:rubidium_dust", 1),
                        item("gtceu:caesium_dust", 1),
                        item("gtceu:francium_dust", 1))
                .itemsOut(item("gtceu:alkaline_dust", 6))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:actinoids_1_dust", 1600)
                .itemsIn(item("gtceu:actinium_dust", 1),
                        item("gtceu:thorium_dust", 1),
                        item("gtceu:protactinium_dust", 1),
                        item("gtceu:uranium_dust", 1),
                        item("gtceu:neptunium_dust", 1),
                        item("gtceu:plutonium_dust", 1),
                        item("gtceu:americium_dust", 1),
                        item("gtceu:curium_dust", 1))
                .itemsOut(item("gtceu:actinoids_1_dust", 8))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:actinoids_2_dust", 1400)
                .itemsIn(item("gtceu:berkelium_dust", 1),
                        item("gtceu:californium_dust", 1),
                        item("gtceu:einsteinium_dust", 1),
                        item("gtceu:fermium_dust", 1),
                        item("gtceu:mendelevium_dust", 1),
                        item("gtceu:nobelium_dust", 1),
                        item("gtceu:lawrencium_dust", 1))
                .itemsOut(item("gtceu:actinoids_2_dust", 7))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:lanthanoids_1_dust", 1600)
                .itemsIn(item("gtceu:lanthanum_dust", 1),
                        item("gtceu:cerium_dust", 1),
                        item("gtceu:praseodymium_dust", 1),
                        item("gtceu:neodymium_dust", 1),
                        item("gtceu:promethium_dust", 1),
                        item("gtceu:samarium_dust", 1),
                        item("gtceu:europium_dust", 1),
                        item("gtceu:gadolinium_dust", 1))
                .itemsOut(item("gtceu:lanthanoids_1_dust", 8))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:lanthanoids_2_dust", 1400)
                .itemsIn(item("gtceu:terbium_dust", 1),
                        item("gtceu:dysprosium_dust", 1),
                        item("gtceu:holmium_dust", 1),
                        item("gtceu:erbium_dust", 1),
                        item("gtceu:thulium_dust", 1),
                        item("gtceu:ytterbium_dust", 1),
                        item("gtceu:lutetium_dust", 1))
                .itemsOut(item("gtceu:lanthanoids_2_dust", 7))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:dimensionallytranscendentprosaiccatalyst", 400)
                .fluidsIn(fluid("gtceu:dimensionallytranscendentcrudecatalyst", 1000),
                        fluid("gtceu:heavy_quark_enriched_mixture", 1000),
                        fluid("gtceu:oxygen_plasma", 1000),
                        fluid("gtceu:argon_plasma", 1000),
                        fluid("gtceu:iron_plasma", 1000),
                        fluid("gtceu:nickel_plasma", 1000))
                .fluidsOut(fluid("gtceu:dimensionallytranscendentprosaiccatalyst", 1000))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:dimensionallytranscendentresplendentcatalyst", 800)
                .fluidsIn(fluid("gtceu:dimensionallytranscendentprosaiccatalyst", 1000),
                        fluid("gtceu:heavy_quark_enriched_mixture", 1000),
                        fluid("gtceu:mithril_plasma", 1000),
                        fluid("gtceu:orichalcum_plasma", 1000),
                        fluid("gtceu:enderium_plasma", 1000),
                        fluid("gtceu:infuscolium_plasma", 1000))
                .fluidsOut(fluid("gtceu:dimensionallytranscendentresplendentcatalyst", 1000))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:dimensionallytranscendentexoticcatalyst", 1600)
                .fluidsIn(fluid("gtceu:dimensionallytranscendentresplendentcatalyst", 1000),
                        fluid("gtceu:heavy_quark_enriched_mixture", 1000),
                        fluid("gtceu:echoite_plasma", 1000),
                        fluid("gtceu:adamantium_plasma", 1000),
                        fluid("gtceu:vibranium_plasma", 1000),
                        fluid("gtceu:starmetal_plasma", 1000))
                .fluidsOut(fluid("gtceu:dimensionallytranscendentexoticcatalyst", 1000))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:dimensionallytranscendentstellarcatalyst", 3200)
                .fluidsIn(fluid("gtceu:dimensionallytranscendentexoticcatalyst", 1000),
                        fluid("gtceu:heavy_quark_enriched_mixture", 1000),
                        fluid("gtceu:legendarium_plasma", 1000),
                        fluid("gtceu:crystalmatrix_plasma", 1000),
                        fluid("gtceu:draconiumawakened_plasma", 1000),
                        fluid("gtceu:raw_star_matter_plasma", 1000))
                .fluidsOut(fluid("gtceu:dimensionallytranscendentstellarcatalyst", 1000))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:exciteddtsc", 12000)
                .fluidsIn(fluid("gtceu:dimensionallytranscendentstellarcatalyst", 10000),
                        fluid("gtceu:concentration_mixing_hyper_fuel_2", 1000),
                        fluid("gtceu:high_energy_quark_gluon_plasma", 1000))
                .fluidsOut(fluid("gtceu:exciteddtsc", 10000))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:primordialmatter", 1200)
                .fluidsIn(fluid("gtceu:raw_star_matter_plasma", 1000),
                        fluid("gtceu:spacetime", 1000),
                        fluid("gtceu:spatialfluid", 1000),
                        fluid("gtceu:dimensionallytranscendentresidue", 1000))
                .fluidsOut(fluid("gtceu:primordialmatter", 1000))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:chaos_plasma", 1200)
                .itemsIn(item("kubejs:chaos_shard", 1))
                .fluidsIn(fluid("gtceu:uu_matter", 4000),
                        fluid("gtceu:cosmicneutronium", 2000),
                        fluid("gtceu:cosmic_mesh_plasma", 2000),
                        fluid("gtceu:raw_star_matter_plasma", 1000),
                        fluid("gtceu:dimensionallytranscendentexoticcatalyst", 1000))
                .fluidsOut(fluid("gtceu:chaos_plasma", 10000))
                .eu(2013265920)
                .data("euTier", 14)
                .save(sink);
    }
}
