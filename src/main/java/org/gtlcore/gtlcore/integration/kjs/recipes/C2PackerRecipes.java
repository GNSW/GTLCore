package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2PackerRecipes {

    private C2PackerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:packer");
        recipe(type, "kubejs:scrap_box", 200)
                .itemsIn(item("kubejs:scrap", 9))
                .itemsOut(item("kubejs:scrap_box", 1))
                .eu(12)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "kubejs:ulv_universal_circuit", 2)
                .itemsIn(tag("gtceu:circuits/ulv", 1))
                .itemsOut(item("kubejs:ulv_universal_circuit", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:lv_universal_circuit", 4)
                .itemsIn(tag("gtceu:circuits/lv", 1))
                .itemsOut(item("kubejs:lv_universal_circuit", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:mv_universal_circuit", 8)
                .itemsIn(tag("gtceu:circuits/mv", 1))
                .itemsOut(item("kubejs:mv_universal_circuit", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:hv_universal_circuit", 16)
                .itemsIn(tag("gtceu:circuits/hv", 1))
                .itemsOut(item("kubejs:hv_universal_circuit", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:ev_universal_circuit", 32)
                .itemsIn(tag("gtceu:circuits/ev", 1))
                .itemsOut(item("kubejs:ev_universal_circuit", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:iv_universal_circuit", 64)
                .itemsIn(tag("gtceu:circuits/iv", 1))
                .itemsOut(item("kubejs:iv_universal_circuit", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:luv_universal_circuit", 128)
                .itemsIn(tag("gtceu:circuits/luv", 1))
                .itemsOut(item("kubejs:luv_universal_circuit", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:zpm_universal_circuit", 256)
                .itemsIn(tag("gtceu:circuits/zpm", 1))
                .itemsOut(item("kubejs:zpm_universal_circuit", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:uv_universal_circuit", 512)
                .itemsIn(tag("gtceu:circuits/uv", 1))
                .itemsOut(item("kubejs:uv_universal_circuit", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:uhv_universal_circuit", 1024)
                .itemsIn(tag("gtceu:circuits/uhv", 1))
                .itemsOut(item("kubejs:uhv_universal_circuit", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:uev_universal_circuit", 2048)
                .itemsIn(tag("gtceu:circuits/uev", 1))
                .itemsOut(item("kubejs:uev_universal_circuit", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:uiv_universal_circuit", 4096)
                .itemsIn(tag("gtceu:circuits/uiv", 1))
                .itemsOut(item("kubejs:uiv_universal_circuit", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:uxv_universal_circuit", 8192)
                .itemsIn(tag("gtceu:circuits/uxv", 1))
                .itemsOut(item("kubejs:uxv_universal_circuit", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:opv_universal_circuit", 16384)
                .itemsIn(tag("gtceu:circuits/opv", 1))
                .itemsOut(item("kubejs:opv_universal_circuit", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "kubejs:max_universal_circuit", 32768)
                .itemsIn(tag("gtceu:circuits/max", 1))
                .itemsOut(item("kubejs:max_universal_circuit", 1))
                .eu(7)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "gtceu:zero_point_module", 2000)
                .itemsIn(item("kubejs:zero_point_module_fragments", 64))
                .itemsOut(sized(net.minecraft.world.item.crafting.Ingredient.fromJson(object("type", "forge:nbt", "item", "gtceu:zero_point_module",
                        "count", 1, "nbt", "{Charge:2000000000000L}")), 1))
                .eu(120)
                .data("euTier", 2)
                .save(sink);
        recipe(type, "gtceu:tiny_degenerate_rhenium_dust", 20)
                .itemsIn(item("gtceu:degenerate_rhenium_dust", 1))
                .itemsOut(item("gtceu:tiny_degenerate_rhenium_dust", 9))
                .eu(1920)
                .data("euTier", 4)
                .save(sink);
        recipe(type, "gtceu:magmatter_dust", 20)
                .itemsIn(catalyst(item("gtceu:transcendentmetal_nanoswarm", 1)), item("gtceu:small_magmatter_dust", 4))
                .itemsOut(item("gtceu:magmatter_dust", 1))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
    }
}
