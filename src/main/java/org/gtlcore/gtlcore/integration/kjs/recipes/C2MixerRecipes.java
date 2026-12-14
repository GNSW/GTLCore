package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2MixerRecipes {

    private C2MixerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
        part2(sink);
        part3(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:mixer");
        recipe(type, "kubejs:vibrant_alloy_dust", 260)
                .itemsIn(tag("forge:dusts/energetic_alloy", 1), tag("forge:dusts/ender_pearl", 1))
                .itemsOut(item("gtceu:vibrant_alloy_dust", 2))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:energetic_alloy_dust", 140)
                .itemsIn(tag("forge:dusts/gold", 2), tag("forge:dusts/redstone", 1), tag("forge:dusts/glowstone", 1))
                .itemsOut(item("gtceu:energetic_alloy_dust", 4))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:fertilizer_", 40)
                .itemsIn(item("gtceu:fertilizer", 1), item("kubejs:scrap", 2))
                .itemsOut(item("gtceu:fertilizer", 2))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:dimensionallytranscendentcrudecatalyst", 200)
                .itemsIn(item("kubejs:resonating_gem", 1))
                .fluidsIn(fluid("gtceu:nitrogen_plasma", 1000), fluid("gtceu:helium_plasma", 1000))
                .fluidsOut(fluid("gtceu:dimensionallytranscendentcrudecatalyst", 1000))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:concentration_mixing_hyper_fuel_1", 800)
                .itemsIn(item("gtceu:hassium_dust", 1), item("gtceu:oganesson_dust", 1))
                .fluidsIn(fluid("gtceu:hyper_fuel_4", 1000), fluid("gtceu:dimensionallytranscendentcrudecatalyst", 1000))
                .fluidsOut(fluid("gtceu:concentration_mixing_hyper_fuel_1", 1000))
                .eu(134217728)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:concentration_mixing_hyper_fuel_2", 800)
                .itemsIn(item("gtceu:starmetal_dust", 1), item("gtceu:draconium_dust", 1))
                .fluidsIn(fluid("gtceu:concentration_mixing_hyper_fuel_1", 1000), fluid("gtceu:dimensionallytranscendentprosaiccatalyst", 1000))
                .fluidsOut(fluid("gtceu:concentration_mixing_hyper_fuel_2", 1000))
                .eu(536870912)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:sodium_nitrate_solution", 80)
                .itemsIn(item("gtceu:sodium_nitrate_dust", 5))
                .fluidsIn(fluid("minecraft:water", 1000))
                .fluidsOut(fluid("gtceu:sodium_nitrate_solution", 1000))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:znfealcl_catalyst_dust", 250)
                .itemsIn(item("gtceu:zinc_dust", 1), item("gtceu:iron_dust", 1), item("gtceu:aluminium_dust", 1))
                .fluidsIn(fluid("gtceu:chlorine", 1000))
                .itemsOut(item("gtceu:znfealcl_catalyst_dust", 4))
                .eu(15360)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:kelp_slurry", 600)
                .itemsIn(item("minecraft:dried_kelp", 8))
                .fluidsIn(fluid("minecraft:water", 1000))
                .fluidsOut(fluid("gtceu:kelp_slurry", 1000))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:germanium_containing_precipitate_dust", 200)
                .fluidsIn(fluid("gtceu:ash_leaching_solution", 1000), fluid("gtceu:tannic", 1000))
                .itemsOut(item("gtceu:germanium_containing_precipitate_dust", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:silica_gel_base", 80)
                .itemsIn(item("gtceu:silicon_dioxide_dust", 3), item("gtceu:sodium_hydroxide_dust", 3))
                .fluidsIn(fluid("gtceu:distilled_water", 1000))
                .fluidsOut(fluid("gtceu:silica_gel_base", 1000))
                .eu(120)
                .data("euTier", 2)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:xenoxene_mixture", 800)
                .itemsIn(item("gtceu:tiny_radox_dust", 1),
                        item("gtceu:antimony_dust", 1),
                        item("gtceu:osmium_dust", 1),
                        item("gtceu:ender_eye_dust", 1))
                .fluidsIn(fluid("gtceu:xenoxene", 1000), fluid("gtceu:xenon", 9000))
                .fluidsOut(fluid("gtceu:xenoxene_mixture", 10000))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:enriched_xenoxene", 600)
                .itemsIn(item("gtceu:taranium_dust", 1))
                .fluidsIn(fluid("gtceu:purified_xenoxene", 10000), fluid("gtceu:radox_gas", 100))
                .fluidsOut(fluid("gtceu:enriched_xenoxene", 10000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:perlite_dust", 300)
                .itemsIn(item("gtceu:obsidian_dust", 2))
                .fluidsIn(fluid("minecraft:water", 1000))
                .itemsOut(item("gtceu:perlite_dust", 3))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:turbid_dragon_blood", 800)
                .itemsIn(item("gtceu:silica_gel_dust", 1))
                .fluidsIn(fluid("gtceu:dragon_blood", 1000), fluid("gtceu:gelatin_mixture", 1000))
                .fluidsOut(fluid("gtceu:turbid_dragon_blood", 1000))
                .eu(1920)
                .data("euTier", 4)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:oganesson_breeding_base", 480)
                .fluidsIn(fluid("gtceu:titanium_50", 1440), fluid("gtceu:californium", 576))
                .fluidsOut(fluid("gtceu:oganesson_breeding_base", 2016))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:scandium_titanium_50_mixture", 120)
                .fluidsIn(fluid("gtceu:titanium_50", 144), fluid("gtceu:scandium", 144))
                .fluidsOut(fluid("gtceu:scandium_titanium_50_mixture", 288))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:silica_alumina_gel_dust", 60)
                .itemsIn(item("gtceu:alumina_dust", 5), item("gtceu:silica_gel_dust", 3))
                .itemsOut(item("gtceu:silica_alumina_gel_dust", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:naquadah_solution", 400)
                .itemsIn(item("gtceu:naquadah_dust", 2))
                .fluidsIn(fluid("gtceu:ammonium_nitrate_solution", 1000))
                .fluidsOut(fluid("gtceu:naquadah_solution", 1000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:iridium_trichloride_solution", 360)
                .itemsIn(item("gtceu:iridium_chloride_dust", 4))
                .fluidsIn(fluid("gtceu:hypochlorous_acid", 1000), fluid("gtceu:nitric_acid", 1000))
                .fluidsOut(fluid("gtceu:iridium_trichloride_solution", 1000))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:heavy_quark_enriched_mixture", 100)
                .fluidsIn(fluid("gtceu:heavy_quarks", 750), fluid("gtceu:light_quarks", 250))
                .fluidsOut(fluid("gtceu:heavy_quark_enriched_mixture", 1000))
                .eu(32500000)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:essence_seed", 400)
                .itemsIn(tag("forge:seeds", 16), item("kubejs:essence", 1))
                .fluidsIn(fluid("gtceu:distilled_water", 1000), fluid("gtceu:carbon_dioxide", 1000))
                .itemsOut(item("kubejs:essence_seed", 16))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:eglin_steel_dust", 600)
                .itemsIn(item("gtceu:iron_dust", 4),
                        item("gtceu:kanthal_dust", 1),
                        item("gtceu:invar_dust", 5),
                        item("gtceu:sulfur_dust", 1),
                        item("gtceu:silicon_dust", 1),
                        item("gtceu:carbon_dust", 1))
                .itemsOut(item("gtceu:eglin_steel_dust", 13))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:aluminium_bronze_dust", 400)
                .itemsIn(item("gtceu:aluminium_dust", 1), item("gtceu:bronze_dust", 6), catalyst(circuit(1)))
                .itemsOut(item("gtceu:aluminium_bronze_dust", 7))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:hastelloy_n_dust", 1000)
                .itemsIn(item("gtceu:iridium_dust", 2),
                        item("gtceu:molybdenum_dust", 4),
                        item("gtceu:chromium_dust", 2),
                        item("gtceu:titanium_dust", 2),
                        item("gtceu:nickel_dust", 15),
                        catalyst(circuit(5)))
                .itemsOut(item("gtceu:hastelloy_n_dust", 25))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:magneto_resonatic_dust", 80)
                .itemsIn(item("gtceu:prasiolite_dust", 3),
                        item("gtceu:bismuth_tellurite_dust", 6),
                        item("gtceu:cubic_zirconia_dust", 1),
                        item("gtceu:magnetic_steel_dust", 1))
                .itemsOut(item("gtceu:magneto_resonatic_dust", 9))
                .eu(30)
                .data("euTier", 1)
                .condition(object("gravity", true, "height_threshold", 313, "type", "gravity"))
                .save(sink);
        recipe(type, "gtceu:circuit_compound_dust", 890)
                .itemsIn(item("gtceu:dibismuthhydroborat_dust", 3),
                        item("gtceu:bismuth_tellurite_dust", 2),
                        item("gtceu:indium_gallium_phosphide_dust", 1))
                .itemsOut(item("gtceu:circuit_compound_dust", 6))
                .eu(15)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:euv_photoresist", 400)
                .itemsIn(item("gtceu:bisethylenedithiotetraselenafulvalene_perrhenate_dust", 31))
                .fluidsIn(fluid("gtceu:photoresist", 1000), fluid("gtceu:polyurethaneresin", 1000))
                .fluidsOut(fluid("gtceu:euv_photoresist", 1000))
                .eu(524288)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
    }

    private static void part2(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:mixer");
        recipe(type, "gtceu:gamma_rays_photoresist", 800)
                .itemsIn(item("gtceu:borocarbide_dust", 29), item("gtceu:lanthanum_embedded_fullerene_dust", 4))
                .fluidsIn(fluid("gtceu:euv_photoresist", 1000), fluid("gtceu:trichloroflerane", 1000))
                .fluidsOut(fluid("gtceu:gamma_rays_photoresist", 1000))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:astatide_solution", 200)
                .itemsIn(item("gtceu:astatine_dust", 1))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 1000))
                .fluidsOut(fluid("gtceu:astatide_solution", 1000))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:mixed_astatide_salts_dust", 400)
                .itemsIn(item("gtceu:holmium_dust", 1),
                        item("gtceu:thulium_dust", 1),
                        item("gtceu:copernicium_dust", 1),
                        item("gtceu:flerovium_dust", 1))
                .fluidsIn(fluid("gtceu:astatide_solution", 3000), fluid("gtceu:distilled_water", 3000))
                .itemsOut(item("gtceu:mixed_astatide_salts_dust", 7))
                .fluidsOut(fluid("gtceu:diluted_sulfuric_acid", 6000))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:lanthanum_fullerene_mix_dust", 200)
                .itemsIn(item("gtceu:lanthanum_dust", 1), item("gtceu:unfolded_fullerene_dust", 1))
                .itemsOut(item("gtceu:lanthanum_fullerene_mix_dust", 2))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:actinoids_dust", 400)
                .itemsIn(item("gtceu:actinoids_1_dust", 1), item("gtceu:actinoids_2_dust", 1))
                .itemsOut(item("gtceu:actinoids_dust", 2))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:rhodium_rhenium_naquadah_catalyst_dust", 260)
                .itemsIn(item("gtceu:rhenium_dust", 1), item("gtceu:rhodium_dust", 1), item("gtceu:naquadah_dust", 1))
                .itemsOut(item("gtceu:rhodium_rhenium_naquadah_catalyst_dust", 1))
                .eu(84500)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:polycyclic_aromatic_mixture_dust", 240)
                .itemsIn(item("gtceu:tetracene_dust", 2))
                .fluidsIn(fluid("gtceu:naphthalene", 1000))
                .itemsOut(item("gtceu:polycyclic_aromatic_mixture_dust", 3))
                .eu(7680)
                .data("euTier", 5)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:charged_caesium_cerium_cobalt_indium_dust", 400)
                .itemsIn(item("gtceu:indium_dust", 10), item("gtceu:cobalt_dust", 2), item("gtceu:cerium_dust", 1), item("gtceu:caesium_dust", 1))
                .fluidsIn(fluid("gtceu:cosmic_computing_mixture", 1000))
                .itemsOut(item("gtceu:charged_caesium_cerium_cobalt_indium_dust", 14))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:viscoelastic_polyurethane", 110)
                .itemsIn(item("gtceu:calcite_dust", 5))
                .fluidsIn(fluid("gtceu:polyurethane", 1000), fluid("gtceu:ethyleneglycol", 1000))
                .fluidsOut(fluid("gtceu:viscoelastic_polyurethane", 2000))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:viscoelastic_polyurethane_foam", 150)
                .fluidsIn(fluid("gtceu:viscoelastic_polyurethane", 1000), fluid("gtceu:air", 1000))
                .fluidsOut(fluid("gtceu:viscoelastic_polyurethane_foam", 2000))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:glucose_iron_solution", 80)
                .itemsIn(item("gtceu:glucose_dust", 24))
                .fluidsIn(fluid("gtceu:iron_iii_chloride", 1000))
                .fluidsOut(fluid("gtceu:glucose_iron_solution", 1000))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:graphene_gel_suspension_dust", 100)
                .itemsIn(item("gtceu:graphene_oxide_dust", 3))
                .fluidsIn(fluid("gtceu:resorcinol", 1000), fluid("gtceu:formaldehyde", 1000))
                .itemsOut(item("gtceu:graphene_gel_suspension_dust", 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:grade_9_purified_water", 600)
                .itemsIn(item("minecraft:blaze_powder", 1))
                .fluidsIn(fluid("gtceu:grade_8_purified_water", 1000), fluid("gtceu:liquid_oxygen", 1000))
                .itemsOut(item("gtceu:dark_ash_dust", 1))
                .fluidsOut(fluid("gtceu:grade_9_purified_water", 900))
                .eu(524288)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:antihydrogen", 400)
                .itemsIn(catalyst(item("gtceu:uv_field_generator", 1)))
                .fluidsIn(fluid("gtceu:positive_electron", 200), fluid("gtceu:antiproton", 200))
                .fluidsOut(fluid("gtceu:antihydrogen", 200))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:rocket_fuel_rp_1", 16)
                .fluidsIn(fluid("gtceu:rp_1", 1000), fluid("gtceu:liquid_oxygen", 1000))
                .fluidsOut(fluid("gtceu:rocket_fuel_rp_1", 1000))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:dense_hydrazine_fuel_mixture", 320)
                .fluidsIn(fluid("gtceu:hydrazine", 1000), fluid("gtceu:methanol", 1000))
                .fluidsOut(fluid("gtceu:dense_hydrazine_fuel_mixture", 1000))
                .eu(240)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:rocket_fuel_h8n4c2o4", 480)
                .fluidsIn(fluid("gtceu:dimethylhydrazine", 1000), fluid("gtceu:dinitrogen_tetroxide", 1000))
                .fluidsOut(fluid("gtceu:rocket_fuel_h8n4c2o4", 1000))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:rocket_fuel_cn3h7o3", 200)
                .fluidsIn(fluid("gtceu:monomethylhydrazine", 1000), fluid("gtceu:nitric_acid", 1000))
                .fluidsOut(fluid("gtceu:rocket_fuel_cn3h7o3", 1000))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "ad_astra:cryo_fuel", 320)
                .itemsIn(item("ad_astra:ice_shard", 16))
                .fluidsIn(fluid("gtceu:cetane_boosted_diesel", 1000), fluid("gtceu:explosivehydrazine", 1000))
                .fluidsOut(fluid("ad_astra:cryo_fuel", 1000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:explosivehydrazine", 480)
                .itemsIn(catalyst(item("gtceu:luv_field_generator", 1)), item("gtceu:gelled_toluene", 16), item("minecraft:fire_charge", 8))
                .fluidsIn(fluid("gtceu:glyceryl_trinitrate", 1000), fluid("gtceu:dense_hydrazine_fuel_mixture", 3000))
                .fluidsOut(fluid("gtceu:explosivehydrazine", 4000))
                .eu(1920)
                .data("euTier", 4)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:potassium_pyrosulfate_dust", 120)
                .itemsIn(item("gtceu:potassium_dust", 2), item("gtceu:sulfur_dust", 2))
                .fluidsIn(fluid("gtceu:oxygen", 7000))
                .itemsOut(item("gtceu:potassium_pyrosulfate_dust", 11))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:astral_silver_dust", 400)
                .itemsIn(item("gtceu:silver_dust", 2), item("gtceu:thaumium_dust", 1))
                .itemsOut(item("gtceu:astral_silver_dust", 3))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:highenergymixture_dust", 600)
                .itemsIn(item("minecraft:glowstone_dust", 4), item("minecraft:redstone", 2), item("gtceu:aluminium_dust", 1), catalyst(circuit(3)))
                .itemsOut(item("gtceu:highenergymixture_dust", 4))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:sunnarium", 400)
                .itemsIn(catalyst(item("gtceu:uxv_field_generator", 1)))
                .fluidsIn(fluid("gtceu:helium_plasma", 1000), fluid("gtceu:glowstone", 1000))
                .fluidsOut(fluid("gtceu:sunnarium", 1000))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:sodium_ethylate_dust", 100)
                .itemsIn(item("gtceu:sodium_dust", 1))
                .fluidsIn(fluid("gtceu:ethanol", 1000))
                .itemsOut(item("gtceu:sodium_ethylate_dust", 9))
                .fluidsOut(fluid("gtceu:hydrogen", 1000))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:actinium_trinium_hydroxides_dust", 210)
                .itemsIn(item("gtceu:actinium_trinium_hydroxides_dust", 58),
                        item("gtceu:radium_dust", 6),
                        item("gtlcore:protonated_fullerene_sieving_matrix", 1))
                .fluidsIn(fluid("minecraft:water", 2000))
                .itemsOut(item("gtlcore:saturated_fullerene_sieving_matrix", 1))
                .fluidsOut(fluid("gtceu:actinium_radium_hydroxide_solution", 2000))
                .eu(245760)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:molten_calcium_salts", 160)
                .itemsIn(item("gtceu:calcium_dust", 1))
                .fluidsIn(fluid("gtceu:fluorite", 432))
                .fluidsOut(fluid("gtceu:molten_calcium_salts", 1000))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:boron_trifluoride_acetate", 150)
                .fluidsIn(fluid("gtceu:diethyl_ether", 1000), fluid("gtceu:boron_fluoride", 1000))
                .fluidsOut(fluid("gtceu:boron_trifluoride_acetate", 1000))
                .eu(125)
                .data("euTier", 2)
                .save(sink);
    }

    private static void part3(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:mixer");
        recipe(type, "gtceu:sodium_aluminium_hydride_dust", 190)
                .itemsIn(item("gtceu:aluminium_hydride_dust", 4), item("gtceu:sodium_hydride_dust", 2))
                .itemsOut(item("gtceu:sodium_aluminium_hydride_dust", 6))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "ae2:fluix_dust", 200)
                .itemsIn(tag("forge:dusts/nether_quartz", 1), tag("forge:dusts/certus_quartz", 1), tag("forge:dusts/redstone", 1))
                .itemsOut(item("ae2:fluix_dust", 3))
                .eu(16)
                .data("euTier", 1)
                .save(sink);
    }
}
