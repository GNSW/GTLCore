package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.api.recipe.content.Content;
import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2MinerModuleRecipes {

    private static final int[] MAX_CIRCUIT = { 24, 25, 27, 29, 31, 32 };
    private static final int[] FUEL_AMOUNT = { 20000, 16000, 12000, 8000, 6000, 4000, 2000 };

    private C2MinerModuleRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:miner_module");
        for (int mk = 1; mk <= MAX_CIRCUIT.length; mk++) {
            int duration = 600 >> (mk - 1);
            int eu = 491520 << (2 * (mk - 1));
            for (int slot = 1; slot <= MAX_CIRCUIT[mk - 1]; slot++) {
                for (int fuel = 0; fuel < FUEL_AMOUNT.length; fuel++) {
                    recipe(type, "gtceu:space_ore_" + (fuel + 1) + "_" + slot + mk, duration)
                            .itemsIn(catalyst(item("kubejs:space_drone_mk" + mk, 16)), catalyst(circuit(slot)))
                            .fluidsIn(rocketFuel(fuel, FUEL_AMOUNT[fuel]))
                            .itemsOut(ores(slot))
                            .eu(eu).data("euTier", mk + 7).save(sink);
                }
            }
        }
    }

    private static Content[] ores(int slot) {
        return switch (slot) {
            case 1 -> new Content[] { item("gtceu:tetrahedrite_ore", 280),
                    item("gtceu:copper_ore", 140),
                    item("gtceu:bentonite_ore", 60),
                    item("gtceu:magnetite_ore", 40),
                    item("gtceu:olivine_ore", 40),
                    item("gtceu:glauconite_sand_ore", 20) };
            case 2 -> new Content[] { item("gtceu:almandine_ore", 180),
                    item("gtceu:pyrope_ore", 120),
                    item("gtceu:sapphire_ore", 60),
                    item("gtceu:green_sapphire_ore", 60),
                    item("gtceu:stibnite_ore", 70),
                    item("gtceu:uraninite_ore", 120) };
            case 3 -> new Content[] { item("gtceu:bastnasite_ore", 90),
                    item("gtceu:molybdenum_ore", 30),
                    item("gtceu:goethite_ore", 60),
                    item("gtceu:yellow_limonite_ore", 240),
                    item("gtceu:hematite_ore", 240),
                    item("gtceu:malachite_ore", 120) };
            case 4 -> new Content[] { item("gtceu:soapstone_ore", 120),
                    item("gtceu:talc_ore", 80),
                    item("gtceu:glauconite_sand_ore", 80),
                    item("gtceu:pentlandite_ore", 40),
                    item("gtceu:neodymium_ore", 30),
                    item("gtceu:monazite_ore", 60) };
            case 5 -> new Content[] { item("gtceu:redstone_ore", 180),
                    item("gtceu:ruby_ore", 120),
                    item("gtceu:grossular_ore", 60),
                    item("gtceu:spessartine_ore", 40),
                    item("gtceu:pyrolusite_ore", 40),
                    item("gtceu:tantalite_ore", 20) };
            case 6 -> new Content[] { item("gtceu:chalcopyrite_ore", 250),
                    item("gtceu:zeolite_ore", 10),
                    item("gtceu:cassiterite_ore", 10),
                    item("gtceu:realgar_ore", 50),
                    item("gtceu:cinnabar_ore", 60),
                    item("ae2:sky_stone_block", 80) };
            case 7 -> new Content[] { item("gtceu:saltpeter_ore", 120),
                    item("gtceu:diatomite_ore", 80),
                    item("gtceu:electrotine_ore", 80),
                    item("gtceu:alunite_ore", 40),
                    item("gtceu:coal_ore", 240),
                    item("gtceu:rubidium_ore", 40) };
            case 8 -> new Content[] { item("gtceu:beryllium_ore", 90),
                    item("gtceu:emerald_ore", 120),
                    item("gtceu:chalcopyrite_ore", 40),
                    item("gtceu:iron_ore", 160),
                    item("gtceu:pyrite_ore", 160),
                    item("gtceu:copper_ore", 160) };
            case 9 -> new Content[] { item("gtceu:grossular_ore", 60),
                    item("gtceu:pyrolusite_ore", 40),
                    item("gtceu:tantalite_ore", 20),
                    item("gtceu:magnetite_ore", 240),
                    item("gtceu:vanadium_magnetite_ore", 160),
                    item("gtceu:gold_ore", 80) };
            case 10 -> new Content[] { item("gtceu:lazurite_ore", 120),
                    item("gtceu:sodalite_ore", 80),
                    item("gtceu:lapis_ore", 80),
                    item("gtceu:calcite_ore", 40),
                    item("gtceu:wulfenite_ore", 150),
                    item("gtceu:calorite_ore", 30) };
            case 11 -> new Content[] { item("gtceu:galena_ore", 120),
                    item("gtceu:silver_ore", 80),
                    item("gtceu:lead_ore", 40),
                    item("gtceu:molybdenite_ore", 100),
                    item("gtceu:molybdenum_ore", 50),
                    item("gtceu:powellite_ore", 50) };
            case 12 -> new Content[] { item("gtceu:goethite_ore", 90),
                    item("gtceu:yellow_limonite_ore", 60),
                    item("gtceu:kyanite_ore", 60),
                    item("gtceu:mica_ore", 40),
                    item("gtceu:bauxite_ore", 40),
                    item("gtceu:pollucite_ore", 20) };
            case 13 -> new Content[] { item("gtceu:quartzite_ore", 120),
                    item("gtceu:certus_quartz_ore", 80),
                    item("gtceu:zircon_ore", 140),
                    item("gtceu:cassiterite_ore", 160),
                    item("gtceu:hematite_ore", 60),
                    item("gtceu:gold_ore", 30) };
            case 14 -> new Content[] { item("gtceu:barite_ore", 40),
                    item("gtceu:red_garnet_ore", 120),
                    item("gtceu:yellow_garnet_ore", 80),
                    item("gtceu:amethyst_ore", 80),
                    item("gtceu:opal_ore", 40),
                    item("gtceu:alien_algae_ore", 20) };
            case 15 -> new Content[] { item("gtceu:blue_topaz_ore", 210),
                    item("gtceu:topaz_ore", 140),
                    item("gtceu:basaltic_mineral_sand_ore", 240),
                    item("gtceu:granitic_mineral_sand_ore", 160),
                    item("gtceu:fullers_earth_ore", 160),
                    item("gtceu:gypsum_ore", 80) };
            case 16 -> new Content[] { item("gtceu:rock_salt_ore", 150),
                    item("gtceu:salt_ore", 10),
                    item("gtceu:lepidolite_ore", 50),
                    item("gtceu:spodumene_ore", 50),
                    item("gtceu:chalcocite_ore", 140),
                    item("gtceu:bornite_ore", 70) };
            case 17 -> new Content[] { item("gtceu:redstone_ore", 180),
                    item("gtceu:ruby_ore", 120),
                    item("gtceu:cinnabar_ore", 60),
                    item("gtceu:nether_quartz_ore", 240),
                    item("gtceu:quartzite_ore", 80),
                    item("minecraft:ancient_debris", 50) };
            case 18 -> new Content[] { item("gtceu:apatite_ore", 120),
                    item("gtceu:tricalcium_phosphate_ore", 80),
                    item("gtceu:pyrochlore_ore", 40),
                    item("gtceu:sulfur_ore", 300),
                    item("gtceu:pyrite_ore", 200),
                    item("gtceu:sphalerite_ore", 100) };
            case 19 -> new Content[] { item("gtceu:magnetite_ore", 180),
                    item("gtceu:vanadium_magnetite_ore", 120),
                    item("gtceu:cassiterite_sand_ore", 240),
                    item("gtceu:garnet_sand_ore", 160),
                    item("gtceu:asbestos_ore", 160),
                    item("gtceu:diatomite_ore", 80) };
            case 20 -> new Content[] { item("gtceu:oilsands_ore", 240),
                    item("gtceu:gold_ore", 60),
                    item("gtceu:infused_gold_ore", 80),
                    item("gtceu:bauxite_ore", 160),
                    item("gtceu:ilmenite_ore", 80),
                    item("gtceu:aluminium_ore", 80) };
            case 21 -> new Content[] { item("gtceu:bornite_ore", 60),
                    item("gtceu:cooperite_ore", 40),
                    item("gtceu:graphite_ore", 120),
                    item("gtceu:diamond_ore", 80),
                    item("gtceu:coal_ore", 40),
                    item("gtceu:titanium_ore", 40) };
            case 22 -> new Content[] { item("gtceu:garnierite_ore", 120),
                    item("gtceu:nickel_ore", 80),
                    item("gtceu:cobaltite_ore", 80),
                    item("gtceu:pentlandite_ore", 40),
                    item("gtceu:platinum_ore", 40),
                    item("gtceu:palladium_ore", 20) };
            case 23 -> new Content[] { item("gtceu:scheelite_ore", 120),
                    item("gtceu:tungstate_ore", 80),
                    item("gtceu:lithium_ore", 40),
                    item("gtceu:tellurium_ore", 20),
                    item("gtceu:tungsten_ore", 30),
                    item("gtceu:pitchblende_ore", 180) };
            case 24 -> new Content[] { item("gtceu:naquadah_ore", 180),
                    item("gtceu:chromite_ore", 120),
                    item("gtceu:plutonium_ore", 60),
                    item("gtceu:enriched_naquadah_ore", 30),
                    item("gtceu:trinium_compound_ore", 90),
                    item("gtceu:indium_ore", 30) };
            case 25 -> new Content[] { item("gtceu:jasper_ore", 20),
                    item("gtceu:red_garnet_ore", 140),
                    item("gtceu:topaz_ore", 60),
                    item("gtceu:emerald_ore", 40),
                    item("gtceu:amethyst_ore", 40),
                    item("gtceu:celestine_ore", 20) };
            case 26 -> new Content[] { item("gtceu:iron_ore", 140),
                    item("gtceu:tin_ore", 140),
                    item("gtceu:nickel_ore", 60),
                    item("gtceu:uruium_ore", 60),
                    item("gtceu:force_ore", 40),
                    item("gtceu:cobalt_ore", 20) };
            case 27 -> new Content[] { item("gtceu:bloodstone_ore", 120),
                    item("gtceu:redstone_ore", 80),
                    item("gtceu:red_garnet_ore", 120),
                    item("gtceu:gravel_ruby_ore", 40),
                    item("gtceu:almandine_ore", 40),
                    item("gtceu:pyrope_ore", 40) };
            case 28 -> new Content[] { item("gtceu:naquadah_ore", 80),
                    item("gtceu:adamantine_compounds_ore", 40),
                    item("gtceu:rare_earth_metal_ore", 60),
                    item("gtceu:monazite_ore", 40),
                    item("gtceu:bastnasite_ore", 40),
                    item("gtceu:enriched_naquadah_ore", 20) };
            case 29 -> new Content[] { item("gtceu:earth_crystal_ore", 40),
                    item("gtceu:ignis_crystal_ore", 40),
                    item("gtceu:uraninite_ore", 80),
                    item("gtceu:orichalcum_ore", 40),
                    item("gtceu:mithril_ore", 60),
                    item("gtceu:salt_ore", 80) };
            case 30 -> new Content[] { item("gtceu:enderium_ore", 80),
                    item("gtceu:sodalite_ore", 120),
                    item("gtceu:celestine_ore", 60),
                    item("gtceu:lapis_ore", 80),
                    item("gtceu:bauxite_ore", 60),
                    item("gtceu:pitchblende_ore", 40) };
            case 31 -> new Content[] { item("gtceu:silver_ore", 40),
                    item("gtceu:andesite_platinum_ore", 60),
                    item("gtceu:tartarite_ore", 60),
                    item("gtceu:vibranium_ore", 80),
                    item("gtceu:aluminium_ore", 120),
                    item("gtceu:iron_ore", 120) };
            case 32 -> new Content[] { item("gtceu:lazurite_ore", 12),
                    item("gtceu:sapphire_ore", 80),
                    item("gtceu:starmetal_ore", 60),
                    item("gtceu:green_sapphire_ore", 80),
                    item("gtceu:yellow_garnet_ore", 120),
                    item("gtceu:pollucite_ore", 80) };
            default -> throw new IllegalArgumentException("Unknown space circuit " + slot);
        };
    }
}
