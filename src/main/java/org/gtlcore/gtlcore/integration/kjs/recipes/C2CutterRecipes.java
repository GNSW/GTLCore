package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2CutterRecipes {

    private C2CutterRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:cutter");
        recipe(type, "kubejs:optical_slice", 560)
                .itemsIn(item("kubejs:optical_wafer", 1))
                .itemsOut(item("kubejs:optical_slice", 16))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:exotic_chip", 900)
                .itemsIn(item("kubejs:exotic_wafer", 1))
                .itemsOut(item("kubejs:exotic_chip", 4))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:photocoated_hassium_wafer", 280)
                .itemsIn(item("kubejs:photocoated_hassium_boule", 1))
                .itemsOut(item("kubejs:photocoated_hassium_wafer", 4))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:bioware_chip", 600)
                .itemsIn(item("kubejs:bioware_boule", 1))
                .itemsOut(item("kubejs:bioware_chip", 16), item("kubejs:biological_cells", 8))
                .eu(491520)
                .data("euTier", 8)
                .condition(object("cleanroom", "sterile_cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:taranium_wafer", 3200)
                .itemsIn(item("kubejs:taranium_boule", 1))
                .itemsOut(item("kubejs:taranium_wafer", 64), item("kubejs:taranium_wafer", 64))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:rutherfordium_neutronium_wafer", 3200)
                .itemsIn(item("kubejs:rutherfordium_neutronium_boule", 1))
                .itemsOut(item("kubejs:rutherfordium_neutronium_wafer", 64), item("kubejs:rutherfordium_neutronium_wafer", 32))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:nm_chip", 1800)
                .itemsIn(item("kubejs:nm_wafer", 1))
                .itemsOut(item("kubejs:nm_chip", 4))
                .eu(30720)
                .data("euTier", 6)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:pm_chip", 1800)
                .itemsIn(item("kubejs:pm_wafer", 1))
                .itemsOut(item("kubejs:pm_chip", 4))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:fm_chip", 2700)
                .itemsIn(item("kubejs:fm_wafer", 1))
                .itemsOut(item("kubejs:fm_chip", 2))
                .eu(524288)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:optical_ram_chip", 900)
                .itemsIn(item("kubejs:optical_ram_wafer", 1))
                .itemsOut(item("kubejs:optical_ram_chip", 32))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:exotic_ram_chip", 900)
                .itemsIn(item("kubejs:exotic_ram_wafer", 1))
                .itemsOut(item("kubejs:exotic_ram_chip", 32))
                .eu(524288)
                .data("euTier", 8)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:cosmic_ram_chip", 900)
                .itemsIn(item("kubejs:cosmic_ram_wafer", 1))
                .itemsOut(item("kubejs:cosmic_ram_chip", 32))
                .eu(2097152)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:supracausal_ram_chip", 900)
                .itemsIn(item("kubejs:supracausal_ram_wafer", 1))
                .itemsOut(item("kubejs:supracausal_ram_chip", 4))
                .eu(8388608)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:cosmic_soc", 900)
                .itemsIn(item("kubejs:cosmic_soc_wafer", 1))
                .itemsOut(item("kubejs:cosmic_soc", 8))
                .eu(7864320)
                .data("euTier", 10)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
    }
}
