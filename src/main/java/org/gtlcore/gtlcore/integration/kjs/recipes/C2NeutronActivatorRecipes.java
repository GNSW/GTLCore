package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2NeutronActivatorRecipes {

    private C2NeutronActivatorRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:neutron_activator");
        recipe(type, "gtceu:hassium", 200)
                .fluidsIn(fluid("gtceu:liquid_metastable_hassium", 1000))
                .fluidsOut(fluid("gtceu:hassium", 1000))
                .data("ev_max", 380.0D)
                .data("evt", 480.0D)
                .data("ev_min", 340.0D)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:oganesson", 200)
                .fluidsIn(fluid("gtceu:metastable_oganesson", 1000))
                .fluidsOut(fluid("gtceu:oganesson", 1000))
                .data("ev_max", 800.0D)
                .data("evt", 1200.0D)
                .data("ev_min", 720.0D)
                .condition(object("cleanroom", "cleanroom", "type", "cleanroom"))
                .save(sink);
        recipe(type, "gtceu:quantanium", 1200)
                .itemsIn(item("gtceu:quantum_star", 4),
                        item("gtceu:quantum_eye", 8),
                        item("gtceu:mithril_dust", 16),
                        item("gtceu:gadolinium_dust", 16),
                        item("minecraft:netherite_scrap", 64),
                        item("ae2:fluix_dust", 64))
                .fluidsIn(fluid("gtceu:neon", 10000))
                .fluidsOut(fluid("gtceu:quantanium", 10000))
                .data("ev_max", 1200.0D)
                .data("evt", 3840.0D)
                .data("ev_min", 1020.0D)
                .save(sink);
        recipe(type, "kubejs:draconium_dust", 800)
                .itemsIn(catalyst(item("gtceu:degenerate_rhenium_plate", 1)), item("minecraft:dragon_egg", 1))
                .fluidsIn(fluid("gtceu:uu_amplifier", 1000))
                .itemsOut(item("gtceu:ender_eye_dust", 8), item("gtceu:ender_pearl_dust", 4),
                        chance(item("kubejs:draconium_dust", 1), 4000, 10000, 0))
                .data("ev_max", 900.0D)
                .data("evt", 5760.0D)
                .data("ev_min", 800.0D)
                .save(sink);
    }
}
