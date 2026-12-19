package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.api.recipe.content.Content;
import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2DrillingModuleRecipes {

    private static final int[] MAX_CIRCUIT = { 12, 19, 28, 28, 28, 30 };
    private static final int[] FUEL_AMOUNT = { 10000, 8000, 7000, 5000, 4000, 2000, 1000 };

    private C2DrillingModuleRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:drilling_module");
        for (int mk = 1; mk <= MAX_CIRCUIT.length; mk++) {
            int duration = 600 >> (mk - 1);
            int eu = 491520 << (2 * (mk - 1));
            for (int slot = 1; slot <= MAX_CIRCUIT[mk - 1]; slot++) {
                boolean dwarfMatter = slot > 28;
                for (int fuel = 0; fuel < FUEL_AMOUNT.length; fuel++) {
                    int amount = slot > 19 && fuel == 3 ? 6000 : FUEL_AMOUNT[fuel];
                    recipe(type, "gtceu:" + mk + (fuel + 1) + "_space_fluid_" + slot, dwarfMatter ? 750 : duration)
                            .itemsIn(catalyst(item("kubejs:space_drone_mk" + mk, dwarfMatter ? 64 : 16)), catalyst(circuit(slot)))
                            .fluidsIn(rocketFuel(fuel, dwarfMatter ? amount * 10 : amount))
                            .fluidsOut(product(slot))
                            .eu(eu).data("euTier", mk + 7).save(sink);
                }
            }
        }
    }

    private static Content product(int slot) {
        return switch (slot) {
            case 1 -> fluid("gtceu:hydrogen", 1000000L);
            case 2 -> fluid("gtceu:helium", 1000000L);
            case 3 -> fluid("gtceu:nitrogen", 1000000L);
            case 4 -> fluid("gtceu:methane", 1000000L);
            case 5 -> fluid("gtceu:sulfur_dioxide", 1000000L);
            case 6 -> fluid("gtceu:carbon_dioxide", 1000000L);
            case 7 -> fluid("gtceu:nitrogen_dioxide", 1000000L);
            case 8 -> fluid("gtceu:ammonia", 1000000L);
            case 9 -> fluid("gtceu:chlorine", 1000000L);
            case 10 -> fluid("gtceu:fluorine", 1000000L);
            case 11 -> fluid("gtceu:carbon_monoxide", 1000000L);
            case 12 -> fluid("gtceu:oxygen", 1000000L);
            case 13 -> fluid("gtceu:unknowwater", 10000L);
            case 14 -> fluid("gtceu:neon", 100000L);
            case 15 -> fluid("gtceu:argon", 100000L);
            case 16 -> fluid("gtceu:krypton", 100000L);
            case 17 -> fluid("gtceu:xenon", 100000L);
            case 18 -> fluid("gtceu:radon", 100000L);
            case 19 -> fluid("gtceu:helium_3", 100000L);
            case 20 -> fluid("gtceu:deuterium", 100000L);
            case 21 -> fluid("gtceu:tritium", 100000L);
            case 22 -> fluid("gtceu:heavy_fuel", 100000L);
            case 23 -> fluid("gtceu:light_fuel", 100000L);
            case 24 -> fluid("gtceu:naphtha", 100000L);
            case 25 -> fluid("gtceu:refinery_gas", 100000L);
            case 26 -> fluid("gtceu:coal_gas", 100000L);
            case 27 -> fluid("gtceu:bromine", 100000L);
            case 28 -> fluid("gtceu:barnarda_air", 100000L);
            case 29 -> fluid("gtceu:white_dwarf_mtter", 100000L);
            case 30 -> fluid("gtceu:black_dwarf_mtter", 100000L);
            default -> throw new IllegalArgumentException("Unknown space circuit " + slot);
        };
    }
}
