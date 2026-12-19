package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2DimensionalFocusEngravingArrayRecipes {

    private C2DimensionalFocusEngravingArrayRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:dimensional_focus_engraving_array");
        recipe(type, "kubejs:raw_photon_carrying_wafer", 600)
                .itemsIn(item("kubejs:rutherfordium_neutronium_wafer", 1), catalyst(tag("forge:lenses/yellow", 1)))
                .fluidsIn(fluid("gtceu:photoresist", 100))
                .itemsOut(item("kubejs:raw_photon_carrying_wafer", 1))
                .eu(1966080)
                .cwu(1)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_raw_photon_carrying_wafer", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:dimensional_focus_engraving_array", "research_id",
                                                "1x_kubejs_raw_photon_carrying_wafer"))))),
                        "type", "research"))
                .research("1x_kubejs_raw_photon_carrying_wafer", "{Count:1b,id:\"kubejs:raw_photon_carrying_wafer\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 2400, 1966080, 0)
                .save(sink);
        recipe(type, "kubejs:prepared_cosmic_soc_wafer", 4800)
                .itemsIn(item("kubejs:taranium_wafer", 1), catalyst(tag("forge:lenses/light_blue", 1)))
                .fluidsIn(fluid("gtceu:gamma_rays_photoresist", 100))
                .itemsOut(item("kubejs:prepared_cosmic_soc_wafer", 1))
                .eu(31457280)
                .cwu(8)
                .data("euTier", 11)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_prepared_cosmic_soc_wafer", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:dimensional_focus_engraving_array", "research_id",
                                                "1x_kubejs_prepared_cosmic_soc_wafer"))))),
                        "type", "research"))
                .research("1x_kubejs_prepared_cosmic_soc_wafer", "{Count:1b,id:\"kubejs:prepared_cosmic_soc_wafer\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 2400, 31457280, 0)
                .save(sink);
        recipe(type, "kubejs:high_precision_crystal_soc", 2400)
                .itemsIn(item("gtceu:crystal_soc", 1), catalyst(tag("forge:lenses/lime", 1)))
                .fluidsIn(fluid("gtceu:euv_photoresist", 100))
                .itemsOut(item("kubejs:high_precision_crystal_soc", 1))
                .eu(7864320)
                .cwu(2)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_high_precision_crystal_soc", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:dimensional_focus_engraving_array", "research_id",
                                                "1x_kubejs_high_precision_crystal_soc"))))),
                        "type", "research"))
                .research("1x_kubejs_high_precision_crystal_soc", "{Count:1b,id:\"kubejs:high_precision_crystal_soc\"}",
                        "{Count:1b,id:\"gtceu:data_module\"}", 2400, 7864320, 0)
                .save(sink);
        recipe(type, "kubejs:nm_wafer", 900)
                .itemsIn(item("kubejs:rutherfordium_neutronium_wafer", 1), catalyst(tag("forge:lenses/blue", 1)))
                .fluidsIn(fluid("gtceu:photoresist", 100))
                .itemsOut(item("kubejs:nm_wafer", 1))
                .eu(491520)
                .cwu(1)
                .data("euTier", 8)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_nm_wafer", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:dimensional_focus_engraving_array", "research_id",
                                                "1x_kubejs_nm_wafer"))))),
                        "type", "research"))
                .research("1x_kubejs_nm_wafer", "{Count:1b,id:\"kubejs:nm_wafer\"}", "{Count:1b,id:\"gtceu:data_module\"}", 2400, 491520, 0)
                .save(sink);
        recipe(type, "kubejs:pm_wafer", 1800)
                .itemsIn(item("kubejs:taranium_wafer", 1), catalyst(tag("forge:lenses/magenta", 1)))
                .fluidsIn(fluid("gtceu:euv_photoresist", 100))
                .itemsOut(item("kubejs:pm_wafer", 1))
                .eu(1966080)
                .cwu(2)
                .data("euTier", 9)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_pm_wafer", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:dimensional_focus_engraving_array", "research_id",
                                                "1x_kubejs_pm_wafer"))))),
                        "type", "research"))
                .research("1x_kubejs_pm_wafer", "{Count:1b,id:\"kubejs:pm_wafer\"}", "{Count:1b,id:\"gtceu:data_module\"}", 2400, 1966080, 0)
                .save(sink);
        recipe(type, "kubejs:fm_wafer", 2700)
                .itemsIn(item("kubejs:pm_wafer", 1), catalyst(tag("forge:lenses/orange", 1)))
                .fluidsIn(fluid("gtceu:gamma_rays_photoresist", 100))
                .itemsOut(item("kubejs:fm_wafer", 1))
                .eu(7864320)
                .cwu(4)
                .data("euTier", 10)
                .condition(object("research",
                        array(object("researchId", "1x_kubejs_fm_wafer", "dataItem",
                                object("id", "gtceu:data_module", "Count", 1, "tag",
                                        object("assembly_line_research", object("research_type", "gtceu:dimensional_focus_engraving_array", "research_id",
                                                "1x_kubejs_fm_wafer"))))),
                        "type", "research"))
                .research("1x_kubejs_fm_wafer", "{Count:1b,id:\"kubejs:fm_wafer\"}", "{Count:1b,id:\"gtceu:data_module\"}", 2400, 7864320, 0)
                .save(sink);
        recipe(type, "gtceu:fullerene_dust2", 100)
                .itemsIn(item("gtceu:unfolded_fullerene_dust", 1), catalyst(item("gtceu:ruby_lens", 1)))
                .fluidsIn(fluid("gtceu:euv_photoresist", 5))
                .itemsOut(item("gtceu:fullerene_dust", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:lanthanum_embedded_fullerene_dust2", 80)
                .itemsIn(item("gtceu:lanthanum_fullerene_mix_dust", 2), catalyst(item("gtceu:sapphire_lens", 1)))
                .fluidsIn(fluid("gtceu:euv_photoresist", 5))
                .itemsOut(item("gtceu:lanthanum_embedded_fullerene_dust", 2))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
    }
}
