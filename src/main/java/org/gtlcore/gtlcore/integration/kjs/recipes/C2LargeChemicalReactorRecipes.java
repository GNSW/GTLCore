package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2LargeChemicalReactorRecipes {

    private C2LargeChemicalReactorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
        part2(sink);
        part3(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:large_chemical_reactor");
        recipe(type, "gtceu:co_ac_ab_catalyst_dust", 20)
                .itemsIn(item("gtceu:charcoal_dust", 2), item("gtceu:cobalt_dust", 1), item("gtceu:polybenzimidazole_plate", 1))
                .fluidsIn(fluid("gtceu:steam", 1000), fluid("gtceu:acetylene", 1000))
                .itemsOut(item("gtceu:co_ac_ab_catalyst_dust", 1))
                .fluidsOut(fluid("gtceu:hydrogen", 4000), fluid("gtceu:carbon_monoxide", 1000))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:difluorobenzophenone_dust", 100)
                .itemsIn(catalyst(item("gtceu:znfealcl_catalyst_dust", 1)))
                .fluidsIn(fluid("gtceu:fluorotoluene", 1000),
                        fluid("gtceu:chlorine", 6000),
                        fluid("minecraft:water", 1000),
                        fluid("gtceu:fluoro_benzene", 1000))
                .itemsOut(item("gtceu:difluorobenzophenone_dust", 24))
                .fluidsOut(fluid("gtceu:hydrochloric_acid", 6000))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:polyetheretherketone", 250)
                .itemsIn(item("gtceu:difluorobenzophenone_dust", 24), item("gtceu:soda_ash_dust", 6))
                .fluidsIn(fluid("gtceu:hydroquinone", 1000))
                .itemsOut(item("gtceu:sodium_fluoride_dust", 4))
                .fluidsOut(fluid("gtceu:polyetheretherketone", 2592), fluid("minecraft:water", 1000), fluid("gtceu:carbon_dioxide", 1000))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:cycloparaphenylene", 800)
                .itemsIn(item("gtceu:dichlorocyclooctadieneplatinium_dust", 23), item("gtceu:carbon_dust", 8), item("gtceu:diiodobiphenyl_dust", 4))
                .fluidsIn(fluid("gtceu:trimethyltin_chloride", 4000), fluid("gtceu:silver_tetrafluoroborate", 4000))
                .itemsOut(item("gtceu:platinum_raw_dust", 3), item("gtceu:silver_dust", 4))
                .fluidsOut(fluid("gtceu:cycloparaphenylene", 10000),
                        fluid("gtceu:boron_fluoride", 4000),
                        fluid("gtceu:1_octene", 3000),
                        fluid("gtceu:hydrofluoric_acid", 4000))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:dichlorocyclooctadieneplatinium_dust", 400)
                .itemsIn(item("gtceu:platinum_dust", 1), item("gtceu:potassium_dust", 2))
                .fluidsIn(fluid("gtceu:nitric_acid", 4000), fluid("gtceu:hydrochloric_acid", 4000), fluid("gtceu:cyclooctadiene", 1000))
                .itemsOut(item("gtceu:dichlorocyclooctadieneplatinium_dust", 23), item("gtceu:rock_salt_dust", 4))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:diiodobiphenyl_dust", 200)
                .itemsIn(catalyst(item("gtceu:blacklight", 1)), item("gtceu:iodine_dust", 2), item("gtceu:biphenyl_dust", 22))
                .itemsOut(item("gtceu:diiodobiphenyl_dust", 22))
                .fluidsOut(fluid("gtceu:hydrogen", 2000))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:trimethyltin_chloride", 320)
                .itemsIn(catalyst(item("gtceu:magnesium_dust", 1)), item("gtceu:tin_dust", 1))
                .fluidsIn(fluid("gtceu:methane", 3000), fluid("gtceu:oxygen", 1000), fluid("gtceu:chlorine", 2000))
                .fluidsOut(fluid("gtceu:trimethyltin_chloride", 1000), fluid("gtceu:diluted_hydrochloric_acid", 2000))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:dibenzyltetraacetylhexaazaisowurtzitane_dust", 120)
                .itemsIn(item("gtceu:succinimidyl_acetate_dust", 72), item("gtceu:hexabenzylhexaazaisowurtzitane_dust", 102))
                .fluidsIn(catalyst(fluid("gtceu:hydrobromic_acid", 10000)), fluid("gtceu:hydrogen", 8000))
                .itemsOut(item("gtceu:dibenzyltetraacetylhexaazaisowurtzitane_dust", 70))
                .fluidsOut(fluid("gtceu:toluene", 6000))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:hydroxylamine_hydrochloride", 100)
                .itemsIn(item("gtceu:hydroxylammonium_sulfate_dust", 17), item("gtceu:barium_chloride_dust", 3))
                .itemsOut(item("gtceu:barite_dust", 6))
                .fluidsOut(fluid("gtceu:hydroxylamine_hydrochloride", 2000), fluid("minecraft:water", 1000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:acetonitrile_dust", 200)
                .fluidsIn(fluid("gtceu:ammonia", 1000), fluid("gtceu:carbon_monoxide", 2000), fluid("gtceu:hydrogen", 4000))
                .itemsOut(item("gtceu:acetonitrile_dust", 6))
                .fluidsOut(fluid("minecraft:water", 2000))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:glyoxal", 120)
                .fluidsIn(fluid("gtceu:acetaldehyde", 2000), fluid("gtceu:nitric_acid", 2000))
                .fluidsOut(fluid("minecraft:water", 3000), fluid("gtceu:glyoxal", 2000), fluid("gtceu:nitrogen_dioxide", 1000))
                .eu(60)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:benzylamine", 200)
                .itemsIn(item("gtceu:hexamethylenetetramine_dust", 22))
                .fluidsIn(fluid("minecraft:water", 6000), fluid("gtceu:hydrochloric_acid", 2000), fluid("gtceu:benzyl_chloride", 1000))
                .itemsOut(item("gtceu:ammonium_chloride_dust", 18))
                .fluidsOut(fluid("gtceu:benzylamine", 1000), fluid("gtceu:formaldehyde", 6000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:adamantine_dust", 400)
                .itemsIn(item("gtceu:adamantine_compounds_dust", 2), item("gtceu:mirabilite_dust", 17))
                .fluidsIn(fluid("gtceu:nitration_mixture", 1000), fluid("gtceu:aqua_regia", 2000), fluid("gtceu:mana", 100))
                .itemsOut(item("gtceu:adamantine_dust", 1), item("gtceu:sodium_nitrate_dust", 5), item("gtceu:sodium_bisulfate_dust", 7))
                .fluidsOut(fluid("gtceu:rare_earth_chlorides", 1000))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:vibranium_unstable", 200)
                .itemsIn(item("gtceu:adamantine_dust", 2))
                .fluidsIn(fluid("gtceu:bedrock_gas", 1000), fluid("gtceu:hydrochloric_acid", 4000))
                .itemsOut(item("gtceu:iridium_chloride_dust", 4))
                .fluidsOut(fluid("gtceu:vibranium_unstable", 500), fluid("gtceu:rare_earth_chlorides", 1000))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:terephthalaldehyde_dust", 50)
                .fluidsIn(fluid("gtceu:sulfuric_acid", 1000), fluid("gtceu:dibromomethylbenzene", 1000))
                .itemsOut(item("gtceu:terephthalaldehyde_dust", 16))
                .fluidsOut(fluid("gtceu:bromine", 2000),
                        fluid("gtceu:hydrogen_sulfide", 1000),
                        fluid("minecraft:water", 1000),
                        fluid("gtceu:oxygen", 1000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:dinitrodipropanyloxybenzene", 50)
                .itemsIn(item("gtceu:sodium_oxide_dust", 3))
                .fluidsIn(fluid("gtceu:acetic_anhydride", 1000),
                        fluid("gtceu:isochloropropane", 1000),
                        fluid("gtceu:resorcinol", 1000),
                        fluid("gtceu:propene", 1000),
                        fluid("gtceu:nitric_acid", 2000))
                .fluidsOut(fluid("gtceu:dinitrodipropanyloxybenzene", 1000), fluid("minecraft:water", 2000), fluid("gtceu:acetic_acid", 2000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:methylbenzophenanthrene_dust", 600)
                .itemsIn(catalyst(item("gtceu:iodine_dust", 1)))
                .fluidsIn(fluid("gtceu:naphthalene", 1000),
                        fluid("gtceu:formaldehyde", 1000),
                        fluid("gtceu:oxygen", 1000),
                        fluid("gtceu:ethylbenzene", 1000))
                .itemsOut(item("gtceu:methylbenzophenanthrene_dust", 33))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:unfolded_fullerene_dust", 250)
                .itemsIn(catalyst(item("gtceu:titanium_dust", 1)),
                        catalyst(item("gtceu:aluminium_dust", 1)),
                        item("gtceu:benzophenanthrenylacetonitrile_dust", 102))
                .fluidsIn(catalyst(fluid("gtceu:chlorine", 1000)))
                .itemsOut(item("gtceu:unfolded_fullerene_dust", 1))
                .eu(7680)
                .data("euTier", 5)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:benzophenanthrenylacetonitrile_dust", 100)
                .itemsIn(item("gtceu:methylbenzophenanthrene_dust", 33),
                        item("gtceu:bromo_succinimide_dust", 12),
                        item("gtceu:potassium_cyanide_dust", 3))
                .itemsOut(item("gtceu:benzophenanthrenylacetonitrile_dust", 34),
                        item("gtceu:succinimide_dust", 12),
                        item("gtceu:potassium_bromide_dust", 2))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:phenylpentanoic_acid", 200)
                .itemsIn(item("gtceu:lithium_aluminium_hydride_dust", 6))
                .fluidsIn(catalyst(fluid("gtceu:trimethyltin_chloride", 1000)),
                        fluid("minecraft:water", 2000),
                        fluid("gtceu:hydroiodic_acid", 1000),
                        fluid("gtceu:acrylonitrile", 1000),
                        fluid("gtceu:styrene", 1000))
                .itemsOut(item("gtceu:aluminium_hydride_dust", 4), item("gtceu:lithium_iodide_dust", 2))
                .fluidsOut(fluid("gtceu:phenylpentanoic_acid", 1000), fluid("gtceu:ammonia", 1000))
                .eu(8000000)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:polyurethaneresin", 600)
                .itemsIn(item("gtceu:pentaerythritol_dust", 1), item("gtceu:diphenylmethane_diisocyanate_dust", 5))
                .fluidsIn(fluid("gtceu:ethyleneglycol", 4000), fluid("gtceu:siliconoil", 1000))
                .fluidsOut(fluid("gtceu:polyurethaneresin", 1000))
                .eu(7680)
                .data("euTier", 5)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:diphenylmethanediisocyanatemixture", 600)
                .fluidsIn(fluid("gtceu:diaminodiphenylmethanmixture", 1000), fluid("gtceu:phosgene", 2000))
                .fluidsOut(fluid("gtceu:diphenylmethanediisocyanatemixture", 1000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:diaminodiphenylmethanmixture", 200)
                .fluidsIn(fluid("gtceu:formaldehyde", 1000), fluid("gtceu:aniline", 2000), fluid("gtceu:hydrochloric_acid", 1000))
                .fluidsOut(fluid("gtceu:diaminodiphenylmethanmixture", 1000))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:siliconoil", 1000)
                .fluidsIn(fluid("gtceu:ethylene_oxide", 1000), fluid("gtceu:dimethyldichlorosilane", 4000), fluid("gtceu:distilled_water", 5000))
                .fluidsOut(fluid("gtceu:siliconoil", 5000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:pentaerythritol_dust", 1200)
                .itemsIn(catalyst(item("gtceu:sodium_hydroxide_dust", 1)))
                .fluidsIn(fluid("gtceu:formaldehyde", 4000), fluid("gtceu:acetaldehyde", 1000))
                .itemsOut(item("gtceu:pentaerythritol_dust", 21))
                .fluidsOut(fluid("gtceu:carbon_monoxide", 1000))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:sarcosine_dust", 200)
                .fluidsIn(fluid("gtceu:acetic_acid", 1000), fluid("gtceu:chlorine", 2000), fluid("gtceu:methanol", 1000),
                        fluid("gtceu:ammonia", 1000))
                .itemsOut(item("gtceu:sarcosine_dust", 13))
                .fluidsOut(fluid("gtceu:diluted_hydrochloric_acid", 3000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:palladium_fullerene_matrix_dust", 100)
                .itemsIn(item("gtceu:sarcosine_dust", 13), item("gtceu:fullerene_dust", 1), item("gtceu:palladium_dust", 1))
                .fluidsIn(fluid("gtceu:ferrocene", 1000))
                .itemsOut(item("gtceu:palladium_fullerene_matrix_dust", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:pcbs", 80)
                .itemsIn(item("gtceu:fullerene_dust", 8), catalyst(item("gtceu:dmap_dust", 1)))
                .fluidsIn(fluid("gtceu:phenylpentanoic_acid", 8000),
                        fluid("gtceu:dichloromethane", 8000),
                        fluid("gtceu:styrene", 7000),
                        fluid("gtceu:chlorobenzene", 8000),
                        fluid("gtceu:dimethyl_sulfide", 8000))
                .fluidsOut(fluid("gtceu:toluene", 8000),
                        fluid("gtceu:hydrogen_sulfide", 8000),
                        fluid("gtceu:hydrochloric_acid", 24000),
                        fluid("gtceu:pcbs", 8000))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
    }

    private static void part2(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:large_chemical_reactor");
        recipe(type, "gtceu:neutronium_doped_nanotubes", 500)
                .itemsIn(item("gtceu:neutronium_dust", 1), catalyst(item("gtceu:rhenium_plate", 1)))
                .fluidsIn(fluid("gtceu:methane", 800), fluid("gtceu:cycloparaphenylene", 200))
                .fluidsOut(fluid("gtceu:neutronium_doped_nanotubes", 1000))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:hyper_fuel_1", 400)
                .fluidsIn(fluid("gtceu:naquadria_solution", 1000),
                        fluid("gtceu:naquadah_fuel", 1000),
                        fluid("gtceu:enriched_naquadah_fuel", 1000),
                        fluid("gtceu:thorium", 2304))
                .fluidsOut(fluid("gtceu:hyper_fuel_1", 3000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:paa", 400)
                .itemsIn(item("gtceu:pyromellitic_dianhydride_dust", 18))
                .fluidsIn(fluid("gtceu:oxydianiline", 1000))
                .fluidsOut(fluid("gtceu:paa", 1000))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:lithium_niobate_nanoparticles_dust", 1200)
                .itemsIn(catalyst(item("gtceu:hafnium_dust", 1)), item("gtceu:lithium_dust", 2), item("gtceu:niobium_dust", 1))
                .fluidsIn(fluid("gtceu:oxygen", 3000))
                .itemsOut(item("gtceu:lithium_niobate_nanoparticles_dust", 6))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:sodium_seaborgate_dust", 200)
                .itemsIn(item("gtceu:seaborgium_dust", 1), item("gtceu:sodium_hydroxide_dust", 6))
                .fluidsIn(fluid("gtceu:fluorine", 6000), fluid("minecraft:water", 1000))
                .itemsOut(item("gtceu:sodium_seaborgate_dust", 7))
                .fluidsOut(fluid("gtceu:hydrofluoric_acid", 6000))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:optical_wafer", 400)
                .itemsIn(item("gtceu:francium_caesium_cadmium_bromide_dust", 2),
                        item("kubejs:photon_carrying_wafer", 1),
                        item("gtceu:glowstone_nanoswarm", 1))
                .fluidsIn(fluid("gtceu:seaborgium_doped_nanotubes", 144), fluid("gtceu:carbon_nanotubes", 144))
                .itemsOut(item("kubejs:optical_wafer", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:seaborgium_doped_nanotubes", 390)
                .itemsIn(item("gtceu:seaborgium_dust", 1), catalyst(item("gtceu:rhenium_plate", 1)))
                .fluidsIn(fluid("gtceu:methane", 800), fluid("gtceu:cycloparaphenylene", 200))
                .fluidsOut(fluid("gtceu:seaborgium_doped_nanotubes", 144))
                .eu(320000)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:cosmic_computing_mixture", 100)
                .itemsIn(catalyst(item("gtceu:vibranium_nanoswarm", 1)))
                .fluidsIn(fluid("gtceu:gluons", 1000), fluid("gtceu:heavy_quarks", 1000), fluid("gtceu:heavy_lepton_mixture", 1000))
                .fluidsOut(fluid("gtceu:cosmic_computing_mixture", 3000))
                .eu(24000000)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:aminated_fullerene", 120)
                .itemsIn(item("gtceu:fullerene_dust", 1))
                .fluidsIn(fluid("gtceu:carbon_monoxide", 4000), fluid("minecraft:water", 8000), fluid("gtceu:tertbuthylcarbonylazide", 4000))
                .fluidsOut(fluid("gtceu:aminated_fullerene", 1000), fluid("gtceu:carbon_dioxide", 8000), fluid("gtceu:tert_butanol", 4000))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:tertbuthylcarbonylazide", 110)
                .itemsIn(item("gtceu:ditertbutyl_dicarbonate_dust", 33), item("gtceu:sodium_azide_dust", 8), item("gtceu:potassium_dust", 2))
                .itemsOut(item("gtceu:sodium_dust", 2), item("gtceu:potash_dust", 6))
                .fluidsOut(fluid("gtceu:tertbuthylcarbonylazide", 2000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:unknownnutrientagar", 800)
                .itemsIn(item("gtceu:salt_dust", 16), item("gtceu:meat_dust", 16), item("gtceu:agar_dust", 16))
                .fluidsIn(fluid("gtceu:unknowwater", 4000), fluid("gtceu:phthalic_acid", 4000))
                .fluidsOut(fluid("gtceu:unknownnutrientagar", 8000))
                .eu(1920)
                .data("euTier", 4)
                .condition(object("cleanroom", "sterile_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:photoresist", 800)
                .fluidsIn(fluid("gtceu:ethyl_acrylate", 1000), fluid("gtceu:styrene", 1000), fluid("gtceu:titanium_tetrachloride", 100))
                .fluidsOut(fluid("gtceu:photoresist", 1000))
                .eu(1920)
                .data("euTier", 4)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:trichloroflerane", 150)
                .itemsIn(catalyst(item("gtceu:ferrosilite_dust", 1)), item("gtceu:flerovium_dust", 1))
                .fluidsIn(fluid("gtceu:hydrochloric_acid", 3000))
                .fluidsOut(fluid("gtceu:trichloroflerane", 1000), fluid("gtceu:hydrogen", 3000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:cyclopentadienyl_titanium_trichloride_dust", 780)
                .fluidsIn(fluid("gtceu:titanium_tetrachloride", 1000), fluid("gtceu:propadiene", 2000), fluid("gtceu:acetylene", 2000))
                .itemsOut(item("gtceu:cyclopentadienyl_titanium_trichloride_dust", 23))
                .fluidsOut(fluid("gtceu:hydrochloric_acid", 2000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:propadiene", 2400)
                .fluidsIn(fluid("gtceu:butene", 1000), fluid("gtceu:propene", 1000))
                .fluidsOut(fluid("gtceu:butane", 1000), fluid("gtceu:propadiene", 1000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:bromodihydrothiine", 400)
                .itemsIn(item("gtceu:sodium_thiosulfate_dust", 14))
                .fluidsIn(fluid("gtceu:ethane", 1000), fluid("gtceu:chlorine", 1000), fluid("gtceu:dibromoacrolein", 1000))
                .itemsOut(item("gtceu:salt_dust", 4), item("gtceu:sodium_bisulfate_dust", 14))
                .fluidsOut(fluid("gtceu:bromodihydrothiine", 1000), fluid("gtceu:hydrogen", 1000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:dibromoacrolein", 360)
                .fluidsIn(fluid("gtceu:formic_acid", 2000), fluid("minecraft:water", 2000), fluid("gtceu:bromine", 2000))
                .itemsOut(item("gtceu:sodium_hydroxide_dust", 12))
                .fluidsOut(fluid("gtceu:dibromoacrolein", 1000), fluid("gtceu:hydrogen", 2000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:fullerene_doped_nanotubes", 290)
                .itemsIn(item("gtceu:fullerene_dust", 1), catalyst(item("gtceu:rhenium_plate", 1)))
                .fluidsIn(fluid("gtceu:methane", 14400), fluid("gtceu:cycloparaphenylene", 3600))
                .fluidsOut(fluid("gtceu:fullerene_doped_nanotubes", 18000))
                .eu(320000)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:californium_trichloride_dust", 150)
                .itemsIn(catalyst(item("gtceu:ferrosilite_dust", 1)), item("gtceu:californium_dust", 1))
                .fluidsIn(fluid("gtceu:hydrochloric_acid", 6000))
                .itemsOut(item("gtceu:californium_trichloride_dust", 4))
                .fluidsOut(fluid("gtceu:hydrogen", 3000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:silver_perchlorate_dust", 350)
                .itemsIn(item("gtceu:silver_oxide_dust", 3), item("gtceu:sodium_perchlorate_dust", 12))
                .fluidsIn(fluid("gtceu:hydrochloric_acid", 1000))
                .itemsOut(item("gtceu:silver_perchlorate_dust", 12), item("gtceu:sodium_oxide_dust", 3))
                .fluidsOut(fluid("gtceu:diluted_hydrochloric_acid", 1000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:succinaldehyde", 600)
                .itemsIn(item("gtceu:succinic_acid_dust", 14), item("gtceu:lithium_aluminium_hydride_dust", 4))
                .itemsOut(item("gtceu:lithium_dust", 1), item("gtceu:aluminium_dust", 1))
                .fluidsOut(fluid("gtceu:succinaldehyde", 1000), fluid("minecraft:water", 2000))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:photopolymer", 340)
                .itemsIn(item("gtceu:cyclopentadienyl_titanium_trichloride_dust", 69),
                        item("gtceu:ice_dust", 42),
                        item("gtceu:silver_perchlorate_dust", 12))
                .fluidsIn(fluid("gtceu:phenylsodium", 8000),
                        fluid("gtceu:silver_tetrafluoroborate", 2000),
                        fluid("gtceu:hydrochloric_acid", 2000),
                        fluid("gtceu:n_difluorophenylpyrrole", 6000),
                        fluid("gtceu:tetraethylammonium_bromide", 2000))
                .itemsOut(item("gtceu:silver_chloride_dust", 8), item("gtceu:sodium_bromide_dust", 4))
                .fluidsOut(fluid("gtceu:salt_water", 6000), fluid("gtceu:photopolymer", 8000))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:acetylating_reagent", 350)
                .itemsIn(item("gtceu:magnesium_chloride_dust", 6))
                .fluidsIn(fluid("gtceu:bromine", 2000), fluid("gtceu:trimethylchlorosilane", 1000), fluid("gtceu:acetylene", 3000))
                .fluidsOut(fluid("gtceu:hydrochloric_acid", 3000), fluid("gtceu:chlorine", 2000), fluid("gtceu:acetylating_reagent", 1000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:dihydroiodotetracene", 350)
                .itemsIn(catalyst(item("gtceu:rhodium_rhenium_naquadah_catalyst_dust", 1)), item("gtceu:bromo_succinimide_dust", 12))
                .fluidsIn(fluid("gtceu:iodine_monochloride", 1000),
                        fluid("gtceu:acetylating_reagent", 1000),
                        fluid("gtceu:dimethylnaphthalene", 1000),
                        fluid("gtceu:chlorine", 2000))
                .itemsOut(item("gtceu:magnesium_chloride_bromide_dust", 6), item("gtceu:succinimide_dust", 12))
                .fluidsOut(fluid("gtceu:dihydroiodotetracene", 1000), fluid("gtceu:trimethylchlorosilane", 1000),
                        fluid("gtceu:hydrobromic_acid", 1000))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:dichlorodicyanobenzoquinone", 250)
                .fluidsIn(fluid("gtceu:hydrogen_cyanide", 2000),
                        fluid("gtceu:chlorine", 10000),
                        fluid("gtceu:phenol", 1000),
                        fluid("gtceu:oxygen", 1000))
                .fluidsOut(fluid("gtceu:diluted_hydrochloric_acid", 8000), fluid("gtceu:dichlorodicyanobenzoquinone", 1000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:tetracene_dust", 260)
                .itemsIn(catalyst(item("gtceu:blacklight", 1)))
                .fluidsIn(fluid("gtceu:isopropyl_alcohol", 1000),
                        fluid("gtceu:dichlorodicyanobenzoquinone", 2000),
                        fluid("gtceu:dihydroiodotetracene", 2000))
                .itemsOut(item("gtceu:tetracene_dust", 60), item("gtceu:iodine_dust", 2))
                .fluidsOut(fluid("gtceu:dichlorodicyanohydroquinone", 2000), fluid("gtceu:acetone", 1000))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:rhenium_hassium_thallium_isophtaloylbisdiethylthiourea_hexaf_dust", 200)
                .itemsIn(item("gtceu:thallium_chloride_dust", 2), item("gtceu:hassium_chloride_dust", 5), item("gtceu:rhenium_chloride_dust", 6))
                .fluidsIn(fluid("gtceu:hexafluorophosphoric_acid", 1000), fluid("gtceu:isophthaloylbis", 3000))
                .itemsOut(item("gtceu:rhenium_hassium_thallium_isophtaloylbisdiethylthiourea_hexaf_dust", 125))
                .fluidsOut(fluid("gtceu:hydrochloric_acid", 7000), fluid("gtceu:chlorine", 3000))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:isophthaloylbis", 250)
                .fluidsIn(fluid("gtceu:phenylenedioxydiacetic_acid", 1000),
                        fluid("gtceu:thionyl_chloride", 2000),
                        fluid("gtceu:diethylthiourea", 2000))
                .fluidsOut(fluid("gtceu:isophthaloylbis", 1000), fluid("gtceu:sulfur_dioxide", 2000), fluid("gtceu:hydrochloric_acid", 4000))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
    }

    private static void part3(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:large_chemical_reactor");
        recipe(type, "gtceu:diethylthiourea", 210)
                .fluidsIn(fluid("gtceu:hydrochloric_acid", 1000), fluid("gtceu:ethylamine", 2000), fluid("gtceu:sodium_thiocyanate", 1000))
                .itemsOut(item("gtceu:salt_dust", 2))
                .fluidsOut(fluid("gtceu:diethylthiourea", 1000), fluid("gtceu:ammonia", 1000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:phenylenedioxydiacetic_acid", 320)
                .fluidsIn(fluid("minecraft:water", 1000),
                        fluid("gtceu:hydrogen_peroxide", 1000),
                        fluid("gtceu:phenol", 1000),
                        fluid("gtceu:ethenone", 2000),
                        fluid("gtceu:chlorine", 4000))
                .fluidsOut(fluid("gtceu:phenylenedioxydiacetic_acid", 1000), fluid("gtceu:hydrochloric_acid", 4000))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:hexafluorophosphoric_acid", 280)
                .fluidsIn(fluid("gtceu:antimony_pentafluoride", 1000),
                        fluid("gtceu:phosphorus_trichloride", 1000),
                        fluid("gtceu:hydrofluoric_acid", 1000))
                .itemsOut(item("gtceu:antimony_trichloride_dust", 4))
                .fluidsOut(fluid("gtceu:hexafluorophosphoric_acid", 1000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:cosmic_superconductor", 600)
                .itemsIn(item("gtceu:rhenium_hassium_thallium_isophtaloylbisdiethylthiourea_hexaf_dust", 125),
                        item("gtceu:actinium_superhydride_dust", 39),
                        item("gtceu:charged_caesium_cerium_cobalt_indium_dust", 14))
                .fluidsIn(fluid("gtceu:light_quarks", 10000), fluid("gtceu:free_alpha_gas", 1000))
                .fluidsOut(fluid("gtceu:cosmic_superconductor", 10000))
                .eu(125829120)
                .data("euTier", 12)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:charged_lepton_trap_crystal", 240)
                .itemsIn(catalyst(item("gtceu:starmetal_nanoswarm", 1)), item("kubejs:lepton_trap_crystal", 1), item("gtceu:small_vibranium_dust", 2))
                .fluidsIn(fluid("gtceu:free_electron_gas", 1000), fluid("gtceu:heavy_lepton_mixture", 1000))
                .itemsOut(item("kubejs:charged_lepton_trap_crystal", 1))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:glycerol_a", 150)
                .itemsIn(catalyst(circuit(1)), catalyst(item("gtceu:soda_ash_dust", 1)), item("gtceu:sodium_hydroxide_dust", 3))
                .fluidsIn(catalyst(fluid("gtceu:carbon_dioxide", 10000)), fluid("gtceu:epichlorohydrin", 1000), fluid("minecraft:water", 2000))
                .fluidsOut(fluid("gtceu:glycerol", 1000), fluid("gtceu:salt_water", 1000))
                .eu(7680)
                .data("euTier", 5)
                .save(sink);
        recipe(type, "gtceu:toluene_diisocyanate", 130)
                .fluidsIn(fluid("gtceu:nitric_acid", 2000), fluid("gtceu:phosgene", 2000), fluid("gtceu:toluene", 1000),
                        fluid("gtceu:hydrogen", 1000))
                .fluidsOut(fluid("gtceu:toluene_diisocyanate", 2000), fluid("gtceu:hydrochloric_acid", 4000), fluid("minecraft:water", 6000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:mutated_living_solder", 1200)
                .itemsIn(catalyst(item("gtceu:gravi_star", 1)), item("kubejs:biological_cells", 16), item("gtceu:quantum_star", 1))
                .fluidsIn(fluid("gtceu:helium_plasma", 2000),
                        fluid("gtceu:oxygen_plasma", 2000),
                        fluid("gtceu:tin", 2000),
                        fluid("gtceu:carbon", 2000),
                        fluid("gtceu:beryllium", 2000))
                .itemsOut(item("gtceu:tiny_nether_star_dust", 4))
                .fluidsOut(fluid("gtceu:mutated_living_solder", 2000))
                .eu(491520)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:grade_11_purified_water", 200)
                .itemsIn(catalyst(item("kubejs:fullerene_polymer_matrix_soft_tubing", 1)),
                        catalyst(item("kubejs:electron_source", 1)),
                        item("gtceu:carbon_nanotubes_dust", 64))
                .fluidsIn(fluid("gtceu:grade_10_purified_water", 1000))
                .itemsOut(item("gtceu:carbon_nanotubes_nugget", 576))
                .fluidsOut(fluid("gtceu:grade_11_purified_water", 900))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:hydrazine", 320)
                .fluidsIn(fluid("gtceu:hydrogen_peroxide", 1000), fluid("gtceu:ammonia", 2000))
                .fluidsOut(fluid("gtceu:hydrazine", 1000), fluid("minecraft:water", 1000))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:stellar_energy_rocket_fuel", 120)
                .itemsIn(item("gtceu:enriched_naquadah_dust", 1), item("gtceu:hmxexplosive_dust", 2))
                .fluidsIn(fluid("gtceu:rocket_fuel_cn3h7o3", 2000),
                        fluid("gtceu:explosivehydrazine", 3000),
                        fluid("gtceu:nitrobenzene", 8000),
                        fluid("gtceu:dinitrogen_tetroxide", 6000),
                        fluid("gtceu:kerosene", 4000))
                .itemsOut(item("gtceu:naquadah_dust", 1))
                .fluidsOut(fluid("gtceu:stellar_energy_rocket_fuel", 5000))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "sterile_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:zirconium_oxide_dust", 100)
                .itemsIn(item("gtceu:ammonium_chloride_dust", 36), item("gtceu:potassium_hydroxide_dust", 9), item("gtceu:hematite_dust", 10))
                .fluidsIn(fluid("gtceu:zirconiu_hafnium_oxychloride", 3000),
                        fluid("gtceu:sulfur_trioxide", 3000),
                        fluid("gtceu:hydrogen_peroxide", 6000))
                .itemsOut(item("gtceu:potassium_sulfate_dust", 21),
                        item("gtceu:zirconium_oxide_dust", 3),
                        chance(item("gtceu:hafnium_oxide_dust", 3), 8000, 10000, 0))
                .fluidsOut(fluid("gtceu:ammonia", 6000), fluid("gtceu:iron_iii_chloride", 4000))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:p_phenylenediamine_dust", 60)
                .itemsIn(catalyst(item("gtceu:palladium_dust", 1)))
                .fluidsIn(fluid("gtceu:nitrogen_dioxide", 100), fluid("gtceu:hydrogen", 6000), fluid("gtceu:p_nitroaniline", 1000))
                .itemsOut(item("gtceu:p_phenylenediamine_dust", 16))
                .fluidsOut(fluid("minecraft:water", 2000))
                .eu(122880)
                .data("euTier", 7)
                .save(sink);
        recipe(type, "gtceu:terephthaloyl_chloride_dust", 240)
                .fluidsIn(catalyst(fluid("gtceu:pyridine", 1000)),
                        fluid("gtceu:terephthalicacid", 1000), fluid("gtceu:thionyl_chloride", 2000))
                .itemsOut(item("gtceu:terephthaloyl_chloride_dust", 1))
                .fluidsOut(fluid("gtceu:sulfur_dioxide", 2000), fluid("gtceu:hydrochloric_acid", 2000))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:liquidcrystalkevlar", 160)
                .itemsIn(item("gtceu:calcium_chloride_dust", 1),
                        item("gtceu:terephthaloyl_chloride_dust", 9),
                        item("gtceu:p_phenylenediamine_dust", 9))
                .fluidsIn(fluid("gtceu:nmethylpyrolidone", 1000))
                .fluidsOut(fluid("gtceu:liquidcrystalkevlar", 9000))
                .eu(524288)
                .data("euTier", 8)
                .save(sink);
        recipe(type, "gtceu:iridium_chloride_dust", 800)
                .itemsIn(catalyst(circuit(24)), item("gtceu:iridium_dust", 1))
                .fluidsIn(fluid("gtceu:chlorine", 3000))
                .itemsOut(item("gtceu:iridium_chloride_dust", 4))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:titanium_trifluoride_dust", 600)
                .itemsIn(catalyst(circuit(24)), item("gtceu:titanium_dust", 1))
                .fluidsIn(fluid("gtceu:fluorine", 3000))
                .itemsOut(item("gtceu:titanium_trifluoride_dust", 4))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:barium_sulfide_dust", 400)
                .itemsIn(catalyst(circuit(24)), item("gtceu:barite_dust", 6))
                .fluidsIn(fluid("gtceu:hydrogen", 4000))
                .itemsOut(item("gtceu:barium_sulfide_dust", 2))
                .fluidsOut(fluid("minecraft:water", 4000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:aluminium_sulfite_dust", 400)
                .itemsIn(catalyst(circuit(24)), item("gtceu:aluminium_dust", 2))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 3000))
                .itemsOut(item("gtceu:aluminium_sulfite_dust", 14))
                .fluidsOut(fluid("minecraft:water", 3000))
                .eu(30720)
                .data("euTier", 6)
                .save(sink);
        recipe(type, "gtceu:bismuth_nitrate_solution", 350)
                .itemsIn(item("gtceu:bismuth_dust", 1))
                .fluidsIn(fluid("gtceu:nitric_acid", 6000))
                .fluidsOut(fluid("gtceu:bismuth_nitrate_solution", 1000), fluid("gtceu:nitrogen_dioxide", 3000), fluid("minecraft:water", 2000))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:potassium_ethylate_dust", 100)
                .itemsIn(catalyst(circuit(2)), item("gtceu:potash_dust", 3), item("gtceu:quicklime_dust", 5))
                .fluidsIn(fluid("gtceu:carbon_dioxide", 1000), fluid("minecraft:water", 5000))
                .itemsOut(item("gtceu:potassium_ethylate_dust", 6), item("gtceu:high_purity_calcium_carbonate_dust", 5))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:ethyl_trifluoroacetate", 230)
                .fluidsIn(fluid("gtceu:hydrofluoric_acid", 3000), fluid("gtceu:acetyl_chloride", 1000), fluid("gtceu:ethanol", 1000))
                .fluidsOut(fluid("gtceu:ethyl_trifluoroacetate", 1000), fluid("gtceu:hydrogen", 6000), fluid("gtceu:hydrochloric_acid", 1000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:fluorocarborane_dust", 320)
                .itemsIn(item("gtceu:cesium_carborane_dust", 50), item("gtceu:silver_nitrate_dust", 10), item("gtceu:iodine_dust", 2))
                .fluidsIn(fluid("gtceu:trimethylsilane", 1000), fluid("gtceu:hydrochloric_acid", 1000), fluid("gtceu:fluorine", 44000))
                .itemsOut(item("gtceu:fluorocarborane_dust", 50), item("gtceu:caesium_nitrate_dust", 10), item("gtceu:silver_iodide_dust", 4))
                .fluidsOut(fluid("gtceu:hydrofluoric_acid", 22000), fluid("gtceu:trimethylchlorosilane", 1000))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:cesium_carborane_dust", 260)
                .itemsIn(item("gtceu:cesium_carborane_precursor_dust", 38), item("gtceu:sodium_hydride_dust", 2))
                .fluidsIn(catalyst(fluid("gtceu:tetrahydrofuran", 1000)), fluid("gtceu:borane_dimethyl_sulfide", 1000))
                .itemsOut(item("gtceu:cesium_carborane_dust", 25), item("gtceu:salt_dust", 2))
                .fluidsOut(fluid("gtceu:trimethylamine", 1000), fluid("gtceu:hydrogen_sulfide", 1000), fluid("gtceu:methane", 2000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:cesium_carborane_precursor_dust", 240)
                .itemsIn(item("gtceu:decaborane_dust", 24), item("gtceu:caesium_hydroxide_dust", 3))
                .fluidsIn(catalyst(fluid("gtceu:sulfuric_acid", 1000)),
                        fluid("gtceu:methanol", 3000),
                        fluid("gtceu:hydrochloric_acid", 2000),
                        fluid("gtceu:sodium_cyanide", 1000))
                .itemsOut(item("gtceu:cesium_carborane_precursor_dust", 38), item("gtceu:salt_dust", 2))
                .fluidsOut(fluid("minecraft:water", 4000))
                .eu(480)
                .data("euTier", 3)
                .save(sink);
        recipe(type, "gtceu:decaborane_dust", 380)
                .itemsIn(item("gtceu:sodium_borohydride_dust", 51))
                .fluidsIn(fluid("gtceu:boron_trifluoride_acetate", 10000),
                        fluid("gtceu:hydrogen_peroxide", 2000),
                        fluid("gtceu:hydrofluoric_acid", 1000))
                .itemsOut(item("gtceu:decaborane_dust", 24), item("gtceu:sodium_fluoride_dust", 2), item("gtceu:sodium_tetrafluoroborate_dust", 45))
                .fluidsOut(fluid("minecraft:water", 1000), fluid("gtceu:hydrogen", 20000), fluid("gtceu:diethyl_ether", 10000))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
    }
}
