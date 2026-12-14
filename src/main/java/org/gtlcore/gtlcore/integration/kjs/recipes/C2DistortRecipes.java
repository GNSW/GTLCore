package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2DistortRecipes {

    private C2DistortRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:distort");
        recipe(type, "gtceu:epoxy", 24)
                .itemsIn(catalyst(item("gtceu:copper_nanoswarm", 1)), item("gtceu:phosphorus_dust", 1), item("gtceu:salt_dust", 16))
                .fluidsIn(fluid("minecraft:water", 21500), fluid("gtceu:oxygen", 10500), fluid("gtceu:propene", 4000), fluid("gtceu:benzene", 6000))
                .itemsOut(item("gtceu:sodium_hydroxide_dust", 86))
                .fluidsOut(fluid("gtceu:epoxy", 4000), fluid("gtceu:hydrogen", 16000), fluid("gtceu:hydrochloric_acid", 4000))
                .eu(122880)
                .data("euTier", 7)
                .data("ebf_temp", 5600)
                .save(sink);
        recipe(type, "gtceu:polybenzimidazole", 200)
                .itemsIn(catalyst(item("gtceu:iridium_nanoswarm", 1)),
                        catalyst(item("gtceu:potassium_dichromate_dust", 1)),
                        item("gtceu:carbon_dust", 1152),
                        item("gtceu:copper_dust", 16),
                        item("gtceu:zinc_dust", 144))
                .fluidsIn(fluid("gtceu:chlorobenzene", 28800),
                        fluid("gtceu:sulfuric_acid", 14400),
                        fluid("gtceu:hydrogen", 316800),
                        fluid("gtceu:nitrogen", 57600),
                        fluid("gtceu:oxygen", 201600))
                .fluidsOut(fluid("gtceu:polybenzimidazole", 21600))
                .eu(1966080)
                .data("euTier", 9)
                .data("ebf_temp", 6000)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:polyphenylene_sulfide", 12)
                .itemsIn(catalyst(item("gtceu:silver_nanoswarm", 1)), item("gtceu:sulfur_dust", 16))
                .fluidsIn(fluid("gtceu:benzene", 16000))
                .fluidsOut(fluid("gtceu:polyphenylene_sulfide", 24000), fluid("gtceu:hydrogen", 32000))
                .eu(491520)
                .data("euTier", 8)
                .data("ebf_temp", 800)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:platinum_dust", 240)
                .itemsIn(catalyst(item("gtceu:iridium_nanoswarm", 1)), item("gtceu:platinum_group_sludge_dust", 576), item("gtceu:sulfur_dust", 16))
                .fluidsIn(fluid("gtceu:hydrogen", 72000), fluid("gtceu:oxygen", 128000), fluid("gtceu:chlorine", 14400))
                .itemsOut(item("gtceu:platinum_dust", 64),
                        item("gtceu:palladium_dust", 64),
                        item("gtceu:ruthenium_dust", 60),
                        item("gtceu:iridium_dust", 32),
                        item("gtceu:rhodium_dust", 48),
                        item("gtceu:osmium_dust", 32))
                .fluidsOut(fluid("gtceu:hydrogen", 2800), fluid("minecraft:water", 7200), fluid("gtceu:chlorine", 6400))
                .eu(491520)
                .data("euTier", 8)
                .data("ebf_temp", 9000)
                .save(sink);
        recipe(type, "gtceu:polyimide", 200)
                .itemsIn(catalyst(item("gtceu:glowstone_nanoswarm", 1)), item("gtceu:carbon_dust", 486))
                .fluidsIn(fluid("gtceu:hydrogen", 256000), fluid("gtceu:nitrogen_dioxide", 64000))
                .fluidsOut(fluid("gtceu:polyimide", 21000), fluid("gtceu:hydrogen", 12800), fluid("gtceu:nitrogen", 6400))
                .eu(8388608)
                .data("euTier", 10)
                .data("ebf_temp", 14400)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:cycloparaphenylene", 200)
                .itemsIn(catalyst(item("gtceu:osmium_nanoswarm", 1)), item("gtceu:carbon_dust", 1920), item("gtceu:iodine_dust", 64))
                .fluidsIn(fluid("gtceu:hydrogen", 640000), fluid("gtceu:oxygen", 96000), fluid("gtceu:chlorine", 96000),
                        fluid("gtceu:fluorine", 96000))
                .fluidsOut(fluid("gtceu:cycloparaphenylene", 32000), fluid("gtceu:fluorine", 4800), fluid("gtceu:chlorine", 3200))
                .eu(31457280)
                .data("euTier", 11)
                .data("ebf_temp", 16200)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:polyvinyl_chloride", 16)
                .itemsIn(catalyst(item("gtceu:glowstone_nanoswarm", 1)))
                .fluidsIn(fluid("gtceu:oxygen", 10000), fluid("gtceu:chlorine", 1440), fluid("gtceu:ethylene", 1440))
                .fluidsOut(fluid("gtceu:polyvinyl_chloride", 2160), fluid("gtceu:hydrogen", 1440))
                .eu(7680)
                .data("euTier", 5)
                .data("ebf_temp", 800)
                .save(sink);
        recipe(type, "gtceu:silicone_rubber", 32)
                .itemsIn(catalyst(item("gtceu:carbon_nanoswarm", 1)), item("gtceu:silicon_dust", 3), item("gtceu:sulfur_dust", 1))
                .fluidsIn(fluid("minecraft:water", 2000), fluid("gtceu:methane", 4000))
                .fluidsOut(fluid("gtceu:silicone_rubber", 1296), fluid("gtceu:hydrogen", 4000))
                .eu(30720)
                .data("euTier", 6)
                .data("ebf_temp", 1200)
                .save(sink);
        recipe(type, "gtceu:styrene_butadiene_rubber", 12)
                .itemsIn(catalyst(item("gtceu:iron_nanoswarm", 1)), item("gtceu:sulfur_dust", 5))
                .fluidsIn(fluid("gtceu:butadiene", 3000), fluid("gtceu:benzene", 1000), fluid("gtceu:ethylene", 1000), fluid("gtceu:oxygen", 15000))
                .fluidsOut(fluid("gtceu:styrene_butadiene_rubber", 6480), fluid("gtceu:hydrogen", 2000))
                .eu(122880)
                .data("euTier", 7)
                .data("ebf_temp", 1800)
                .save(sink);
        recipe(type, "gtceu:polytetrafluoroethylene", 24)
                .itemsIn(catalyst(item("gtceu:copper_nanoswarm", 1)))
                .fluidsIn(fluid("gtceu:oxygen", 5000), fluid("gtceu:methane", 1440), fluid("gtceu:fluorine", 2880))
                .fluidsOut(fluid("gtceu:polytetrafluoroethylene", 1080), fluid("gtceu:hydrogen", 5760))
                .eu(122880)
                .data("euTier", 7)
                .data("ebf_temp", 2600)
                .save(sink);
        recipe(type, "gtceu:naquadria_dust", 360)
                .itemsIn(catalyst(item("gtceu:naquadah_nanoswarm", 1)), item("gtceu:naquadah_dust", 128), item("gtceu:caesium_dust", 16))
                .fluidsIn(fluid("gtceu:fluorine", 32000),
                        fluid("gtceu:fluoroantimonic_acid", 64000),
                        fluid("gtceu:sulfuric_acid", 12000),
                        fluid("gtceu:radon", 8000),
                        fluid("gtceu:nitrogen_dioxide", 4000),
                        fluid("gtceu:xenon", 4000))
                .itemsOut(item("gtceu:naquadria_dust", 64), item("gtceu:trinium_dust", 64), item("gtceu:antimony_trifluoride_dust", 256))
                .fluidsOut(fluid("gtceu:hydrofluoric_acid", 272000),
                        fluid("gtceu:radon_trioxide", 8000),
                        fluid("gtceu:xenon_trioxide", 4000),
                        fluid("gtceu:caesium_fluoride", 16000))
                .eu(1966080)
                .data("euTier", 9)
                .data("ebf_temp", 12600)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:unfolded_fullerene_dust", 3200)
                .itemsIn(catalyst(item("gtceu:enderium_nanoswarm", 1)), item("gtceu:carbon_dust", 3780))
                .fluidsIn(fluid("gtceu:methane", 60000), fluid("gtceu:bromine", 60000), fluid("gtceu:nitrogen", 60000))
                .itemsOut(item("gtceu:unfolded_fullerene_dust", 64))
                .fluidsOut(fluid("gtceu:hydrobromic_acid", 60000))
                .eu(31457280)
                .data("euTier", 11)
                .data("ebf_temp", 16800)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:stem_cells", 60)
                .itemsIn(catalyst(item("gtceu:naquadah_nanoswarm", 1)),
                        chance(item("kubejs:glacio_spirit", 1), 8000, 10000, 100),
                        item("gtceu:tiny_naquadah_dust", 1),
                        item("gtceu:osmiridium_dust", 1),
                        item("gtceu:salt_dust", 1),
                        item("gtceu:calcium_dust", 1),
                        item("gtceu:meat_dust", 4),
                        item("gtceu:bio_chaff", 4),
                        item("minecraft:bone", 2))
                .fluidsIn(fluid("gtceu:phosphoric_acid", 1000),
                        fluid("minecraft:water", 3000),
                        fluid("gtceu:distilled_water", 2000),
                        fluid("gtceu:biomass", 1000))
                .itemsOut(item("gtceu:stem_cells", 64), item("gtceu:phosphorus_dust", 1))
                .eu(1966080)
                .data("euTier", 9)
                .data("ebf_temp", 12200)
                .condition(object("cleanroom", "sterile_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:polyurethaneresin", 270)
                .itemsIn(catalyst(item("gtceu:gold_nanoswarm", 1)),
                        item("gtceu:tin_dust", 45),
                        item("gtceu:carbon_dust", 64),
                        item("gtceu:nickel_dust", 5),
                        item("gtceu:palladium_dust", 5),
                        item("gtceu:iron_dust", 5),
                        item("gtceu:silicon_dust", 36))
                .fluidsIn(fluid("gtceu:oxygen", 1964000),
                        fluid("gtceu:hydrogen", 529000),
                        fluid("gtceu:chlorine", 870000),
                        fluid("gtceu:nitrogen", 45000))
                .fluidsOut(fluid("gtceu:polyurethaneresin", 45000))
                .eu(7864320)
                .data("euTier", 10)
                .data("ebf_temp", 16200)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:liquidcrystalkevlar", 400)
                .itemsIn(catalyst(item("gtceu:rhenium_nanoswarm", 1)),
                        catalyst(item("gtceu:annealed_copper_dust", 1)),
                        item("gtceu:carbon_dust", 64),
                        item("gtceu:calcium_dust", 2))
                .fluidsIn(fluid("gtceu:hydrogen", 100000), fluid("gtceu:chlorine", 16000), fluid("gtceu:oxygen", 18000),
                        fluid("gtceu:nitrogen", 18000))
                .fluidsOut(fluid("gtceu:liquidcrystalkevlar", 45000))
                .eu(31457280)
                .data("euTier", 11)
                .data("ebf_temp", 17200)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:zirconium_dust", 640)
                .itemsIn(catalyst(item("gtceu:osmium_nanoswarm", 1)), item("gtceu:zircon_dust", 1152), item("gtceu:potassium_dust", 64))
                .fluidsIn(fluid("gtceu:chlorine", 512000),
                        fluid("gtceu:hydrogen", 256000),
                        fluid("gtceu:hydrogen_peroxide", 128000),
                        fluid("gtceu:sulfur_trioxide", 64000))
                .itemsOut(item("gtceu:zirconium_dust", 64), item("gtceu:hafnium_dust", 48), item("gtceu:potassium_sulfate_dust", 448))
                .fluidsOut(fluid("gtceu:hydrochloric_acid", 512000))
                .eu(7864320)
                .data("euTier", 10)
                .data("ebf_temp", 16200)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:hexanitrohexaaxaisowurtzitane_dust", 5120)
                .itemsIn(catalyst(item("gtceu:orichalcum_nanoswarm", 1)),
                        catalyst(item("kubejs:unstable_star", 16)),
                        item("gtceu:silica_gel_dust", 191),
                        item("gtceu:succinic_acid_dust", 76),
                        item("gtceu:activated_carbon_dust", 144),
                        item("gtceu:sodium_dust", 216),
                        item("gtceu:boron_trioxide_dust", 47),
                        item("gtceu:potassium_carbonate_dust", 39),
                        item("gtceu:barium_chloride_dust", 101))
                .fluidsIn(fluid("gtceu:hydrogen", 470000),
                        fluid("gtceu:hydrofluoric_acid", 12000),
                        fluid("gtceu:methanol", 62000),
                        fluid("gtceu:nitric_acid", 15000),
                        fluid("gtceu:ammonia", 39000),
                        fluid("gtceu:glyoxal", 47000),
                        fluid("gtceu:oxygen_plasma", 11000),
                        fluid("gtceu:acetic_anhydride", 9000),
                        fluid("gtceu:nitrogen_plasma", 7000))
                .itemsOut(item("gtceu:hexanitrohexaaxaisowurtzitane_dust", 288))
                .eu(125829120)
                .data("euTier", 12)
                .data("ebf_temp", 21600)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:photoresist", 960)
                .itemsIn(catalyst(item("gtceu:uruium_nanoswarm", 1)),
                        item("gtceu:rutile_dust", 91),
                        item("gtceu:carbon_dust", 60),
                        item("gtceu:sodium_hydroxide_dust", 42))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 80000),
                        fluid("gtceu:ethanol", 7000),
                        fluid("gtceu:chlorine", 81000),
                        fluid("gtceu:propene", 15000),
                        fluid("gtceu:benzene", 39000),
                        fluid("gtceu:ethylene", 47000))
                .fluidsOut(fluid("gtceu:photoresist", 16000))
                .eu(7864320)
                .data("euTier", 10)
                .data("ebf_temp", 16200)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:euv_photoresist", 1280)
                .itemsIn(catalyst(item("gtceu:infuscolium_nanoswarm", 1)),
                        item("gtceu:rhenium_dust", 30),
                        item("gtceu:lithium_dust", 56),
                        item("gtceu:selenium_dust", 40),
                        item("gtceu:activated_carbon_dust", 50),
                        item("gtceu:rutile_dust", 60),
                        item("gtceu:quicklime_dust", 55))
                .fluidsIn(fluid("gtceu:ethane", 12000),
                        fluid("gtceu:chlorine", 75000),
                        fluid("gtceu:photoresist", 8000),
                        fluid("gtceu:hydrogen", 4700),
                        fluid("gtceu:oxygen", 89000),
                        fluid("gtceu:nitrogen", 40000),
                        fluid("gtceu:butane", 57000))
                .fluidsOut(fluid("gtceu:euv_photoresist", 21600))
                .eu(503316480)
                .data("euTier", 13)
                .data("ebf_temp", 21600)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:photopolymer", 2560)
                .itemsIn(catalyst(item("gtceu:white_dwarf_mtter_nanoswarm", 1)),
                        item("gtceu:carbon_dust", 768),
                        item("gtceu:rutile_dust", 50),
                        item("gtceu:succinic_acid_dust", 70),
                        item("gtceu:ice_dust", 32),
                        item("gtceu:silver_dust", 20),
                        item("gtceu:quicklime_dust", 25),
                        item("gtceu:boron_dust", 40),
                        item("gtceu:sodium_dust", 120))
                .fluidsIn(fluid("gtceu:benzene", 40000),
                        fluid("gtceu:bromine", 25000),
                        fluid("gtceu:oxygen", 21600),
                        fluid("gtceu:chlorine", 5600),
                        fluid("gtceu:propene", 16000),
                        fluid("gtceu:butene", 80000))
                .fluidsOut(fluid("gtceu:photopolymer", 16000))
                .eu(2013265920)
                .data("euTier", 14)
                .data("ebf_temp", 21600)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:polyetheretherketone", 1640)
                .itemsIn(catalyst(item("gtceu:vibranium_nanoswarm", 1)), item("gtceu:sodium_dust", 16))
                .fluidsIn(fluid("gtceu:chlorine", 48000),
                        fluid("gtceu:benzene", 16000),
                        fluid("gtceu:oxygen", 60000),
                        fluid("gtceu:propene", 8000),
                        fluid("gtceu:nitric_acid", 8000))
                .itemsOut(item("gtceu:sodium_fluoride_dust", 32))
                .fluidsOut(fluid("gtceu:polyetheretherketone", 20736), fluid("minecraft:water", 8000), fluid("gtceu:carbon_dioxide", 8000))
                .eu(31457280)
                .data("euTier", 11)
                .data("ebf_temp", 14400)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:zylon_dust", 320)
                .itemsIn(catalyst(item("gtceu:black_dwarf_mtter_nanoswarm", 1)), item("gtceu:sulfur_dust", 1762), item("gtceu:sodium_dust", 41))
                .fluidsIn(fluid("gtceu:bromine", 15200),
                        fluid("gtceu:toluene", 432000),
                        fluid("gtceu:hydrogen", 412000),
                        fluid("gtceu:ethane", 6000),
                        fluid("gtceu:propene", 50000),
                        fluid("gtceu:nitric_acid", 67000),
                        fluid("gtceu:oxygen", 40000),
                        fluid("gtceu:benzene", 70000))
                .itemsOut(item("gtceu:zylon_dust", 115))
                .eu(125829120)
                .data("euTier", 12)
                .data("ebf_temp", 18900)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:mutagen", 200)
                .itemsIn(catalyst(item("gtceu:silver_nanoswarm", 1)), item("gtceu:bio_chaff", 256), item("gtceu:naquadria_dust", 1))
                .fluidsIn(fluid("gtceu:distilled_water", 10000))
                .fluidsOut(fluid("gtceu:mutagen", 10000))
                .eu(491520)
                .data("euTier", 8)
                .data("ebf_temp", 12600)
                .condition(object("cleanroom", "sterile_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:biological_cells", 400)
                .itemsIn(catalyst(item("gtceu:neutronium_nanoswarm", 1)),
                        item("gtceu:stem_cells", 256),
                        item("gtceu:meat_dust", 64),
                        item("gtceu:salt_dust", 64),
                        item("gtceu:calcium_dust", 64),
                        item("gtceu:agar_dust", 64),
                        item("kubejs:tcetieseaweedextract", 4),
                        item("gtceu:enriched_naquadah_dust", 2),
                        item("gtceu:tritanium_dust", 1))
                .fluidsIn(fluid("gtceu:mutagen", 10000))
                .itemsOut(item("kubejs:biological_cells", 64))
                .eu(491520)
                .data("euTier", 8)
                .data("ebf_temp", 16200)
                .condition(object("cleanroom", "sterile_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:polyvinyl_butyral", 240)
                .itemsIn(catalyst(item("gtceu:carbon_nanoswarm", 1)), item("gtceu:carbon_dust", 96), item("gtceu:rutile_dust", 4))
                .fluidsIn(fluid("gtceu:hydrogen", 52000),
                        fluid("gtceu:oxygen", 32000),
                        fluid("gtceu:chlorine", 4000),
                        fluid("gtceu:propene", 1000),
                        fluid("gtceu:ethylene", 10000))
                .fluidsOut(fluid("gtceu:polyvinyl_butyral", 36864))
                .eu(491520)
                .data("euTier", 8)
                .data("ebf_temp", 6000)
                .save(sink);
        recipe(type, "gtceu:cosmic_superconductor", 4000)
                .itemsIn(catalyst(item("gtceu:draconium_nanoswarm", 1)),
                        item("gtceu:phosphorus_dust", 1),
                        item("gtceu:sulfur_dust", 18),
                        item("gtceu:sodium_dust", 6),
                        item("gtceu:thallium_dust", 1),
                        item("gtceu:rhenium_chloride_dust", 6),
                        item("gtceu:hassium_chloride_dust", 5),
                        item("gtceu:atinium_hydride_dust", 36),
                        item("gtceu:charged_caesium_cerium_cobalt_indium_dust", 14))
                .fluidsIn(fluid("gtceu:chlorine", 34000),
                        fluid("gtceu:fluorine", 3000),
                        fluid("gtceu:ethylene", 12000),
                        fluid("gtceu:oxygen", 46000),
                        fluid("gtceu:hydrogen", 102000),
                        fluid("gtceu:uu_matter", 2000),
                        fluid("gtceu:quark_gluon_plasma", 17000),
                        fluid("gtceu:benzene", 3000),
                        fluid("gtceu:acetone", 6000))
                .fluidsOut(fluid("gtceu:cosmic_superconductor", 10000))
                .eu(2013265920)
                .data("euTier", 14)
                .data("ebf_temp", 36000)
                .condition(object("cleanroom", "law_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:acidic_naquadria_solution", 20)
                .itemsIn(catalyst(item("gtceu:carbon_nanoswarm", 1)), item("gtceu:enriched_naquadah_dust", 1))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 2000))
                .fluidsOut(fluid("gtceu:acidic_naquadria_solution", 3000))
                .eu(491520)
                .data("euTier", 8)
                .data("ebf_temp", 9000)
                .save(sink);
        recipe(type, "gtceu:acidic_enriched_naquadah_solution", 20)
                .itemsIn(catalyst(item("gtceu:carbon_nanoswarm", 1)), item("gtceu:naquadria_dust", 1))
                .fluidsIn(fluid("gtceu:sulfuric_acid", 2000))
                .fluidsOut(fluid("gtceu:acidic_enriched_naquadah_solution", 3000))
                .eu(491520)
                .data("euTier", 8)
                .data("ebf_temp", 9000)
                .save(sink);
    }
}
