package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2LaserEngraverRecipes {

    private C2LaserEngraverRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:laser_engraver");
        recipe(type, "gtceu:fullerene_dust", 400)
                .itemsIn(item("gtceu:unfolded_fullerene_dust", 1), catalyst(item("gtceu:ruby_lens", 1)))
                .fluidsIn(fluid("gtceu:nitrogen", 10000))
                .itemsOut(item("gtceu:fullerene_dust", 1))
                .fluidsOut(fluid("gtceu:ammonia", 10000))
                .eu(2000000)
                .data("euTier", 9)
                .data("special", 1)
                .save(sink);
        recipe(type, "kubejs:exotic_wafer", 600)
                .itemsIn(catalyst(item("gtceu:magenta_glass_lens", 1)), item("gtceu:highly_advanced_soc_wafer", 1))
                .itemsOut(item("kubejs:exotic_wafer", 1))
                .eu(1966080)
                .data("euTier", 9)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "kubejs:diffractor_grating_mirror", 600)
                .itemsIn(item("kubejs:photocoated_hassium_wafer", 1), catalyst(item("kubejs:grating_lithography_mask", 1)))
                .itemsOut(item("kubejs:diffractor_grating_mirror", 1))
                .eu(31457280)
                .data("euTier", 11)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:ilc_wafer", 13)
                .itemsIn(item("kubejs:taranium_wafer", 1), catalyst(tag("forge:lenses/red", 1)))
                .itemsOut(item("gtceu:ilc_wafer", 64))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:ram_wafer", 13)
                .itemsIn(item("kubejs:taranium_wafer", 1), catalyst(tag("forge:lenses/green", 1)))
                .itemsOut(item("gtceu:ram_wafer", 64))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:lpic_wafer", 13)
                .itemsIn(item("kubejs:taranium_wafer", 1), catalyst(tag("forge:lenses/orange", 1)))
                .itemsOut(item("gtceu:lpic_wafer", 64))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:simple_soc_wafer", 13)
                .itemsIn(item("kubejs:taranium_wafer", 1), catalyst(tag("forge:lenses/cyan", 1)))
                .itemsOut(item("gtceu:simple_soc_wafer", 64))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:ulpic_wafer", 13)
                .itemsIn(item("kubejs:taranium_wafer", 1), catalyst(tag("forge:lenses/blue", 1)))
                .itemsOut(item("gtceu:ulpic_wafer", 64))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:cpu_wafer", 13)
                .itemsIn(item("kubejs:taranium_wafer", 1), catalyst(tag("forge:lenses/light_blue", 1)))
                .itemsOut(item("gtceu:cpu_wafer", 64))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:soc_wafer", 50)
                .itemsIn(item("kubejs:taranium_wafer", 1), catalyst(tag("forge:lenses/yellow", 1)))
                .itemsOut(item("gtceu:soc_wafer", 32))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:nor_memory_wafer", 50)
                .itemsIn(item("kubejs:taranium_wafer", 1), catalyst(tag("forge:lenses/pink", 1)))
                .itemsOut(item("gtceu:nor_memory_wafer", 32))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:mpic_wafer", 50)
                .itemsIn(item("kubejs:taranium_wafer", 1), catalyst(tag("forge:lenses/brown", 1)))
                .itemsOut(item("gtceu:mpic_wafer", 32))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:nand_memory_wafer", 50)
                .itemsIn(item("kubejs:taranium_wafer", 1), catalyst(tag("forge:lenses/gray", 1)))
                .itemsOut(item("gtceu:nand_memory_wafer", 32))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:advanced_soc_wafer", 125)
                .itemsIn(item("kubejs:taranium_wafer", 1), catalyst(tag("forge:lenses/purple", 1)))
                .itemsOut(item("gtceu:advanced_soc_wafer", 8))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:highly_advanced_soc_wafer", 225)
                .itemsIn(item("kubejs:taranium_wafer", 1), catalyst(tag("forge:lenses/black", 1)))
                .itemsOut(item("gtceu:highly_advanced_soc_wafer", 4))
                .eu(122880)
                .data("euTier", 7)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:lanthanum_embedded_fullerene_dust", 320)
                .itemsIn(item("gtceu:lanthanum_fullerene_mix_dust", 2), catalyst(item("gtceu:sapphire_lens", 1)))
                .fluidsIn(fluid("gtceu:nitrogen", 10000))
                .itemsOut(item("gtceu:lanthanum_embedded_fullerene_dust", 2))
                .fluidsOut(fluid("gtceu:ammonia", 10000))
                .eu(1966080)
                .data("euTier", 9)
                .data("special", 1)
                .save(sink);
        recipe(type, "avaritia:singularity", 1600)
                .itemsIn(item("gtceu:magmatter_block", 16),
                        sized(net.minecraft.world.item.crafting.Ingredient.fromJson(object("type", "forge:partial_nbt", "item",
                                "avaritia:singularity", "nbt", "{Id:\"avaritia:spacetime\"}")), 1))
                .itemsOut(item("avaritia:singularity", 1))
                .eu(527765581332480L)
                .data("euTier", 14)
                .save(sink);
    }
}
