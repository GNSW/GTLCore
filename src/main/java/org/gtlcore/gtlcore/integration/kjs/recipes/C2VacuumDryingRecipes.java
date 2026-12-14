package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2VacuumDryingRecipes {

    private C2VacuumDryingRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:vacuum_drying");
        recipe(type, "gtceu:almandine_front_pro", 2400)
                .itemsIn(catalyst(circuit(1)))
                .fluidsIn(fluid("gtceu:almandine_front", 4000))
                .itemsOut(item("gtceu:aluminium_dust", 64),
                        item("gtceu:aluminium_dust", 64),
                        item("gtceu:manganese_dust", 64),
                        item("gtceu:manganese_dust", 24),
                        item("gtceu:yttrium_dust", 24),
                        item("gtceu:ytterbium_dust", 16))
                .fluidsOut(fluid("gtceu:red_mud", 200), fluid("minecraft:water", 2000))
                .eu(7680)
                .data("euTier", 5)
                .data("ebf_temp", 5500)
                .save(sink);
        recipe(type, "gtceu:chalcopyrite_front_pro", 2400)
                .itemsIn(catalyst(circuit(2)))
                .fluidsIn(fluid("gtceu:chalcopyrite_front", 4000))
                .itemsOut(item("gtceu:copper_dust", 64),
                        item("gtceu:copper_dust", 64),
                        item("gtceu:iron_dust", 64),
                        item("gtceu:iron_dust", 48),
                        item("gtceu:cadmium_dust", 48),
                        item("gtceu:indium_dust", 32))
                .fluidsOut(fluid("gtceu:red_mud", 200), fluid("minecraft:water", 2000))
                .eu(7680)
                .data("euTier", 5)
                .data("ebf_temp", 4500)
                .save(sink);
        recipe(type, "gtceu:grossular_front_pro", 2400)
                .itemsIn(catalyst(circuit(3)))
                .fluidsIn(fluid("gtceu:grossular_front", 4000))
                .itemsOut(item("gtceu:calcium_dust", 64),
                        item("gtceu:calcium_dust", 64),
                        item("gtceu:aluminium_dust", 64),
                        item("gtceu:aluminium_dust", 64),
                        item("gtceu:tungsten_dust", 64),
                        item("gtceu:thallium_dust", 16))
                .fluidsOut(fluid("gtceu:red_mud", 200), fluid("minecraft:water", 2000))
                .eu(30720)
                .data("euTier", 6)
                .data("ebf_temp", 5500)
                .save(sink);
        recipe(type, "gtceu:monazite_front_pro", 2400)
                .itemsIn(catalyst(circuit(4)))
                .fluidsIn(fluid("gtceu:monazite_front", 4000))
                .itemsOut(item("gtceu:erbium_dust", 64),
                        item("gtceu:neodymium_dust", 64),
                        item("gtceu:thorium_dust", 48),
                        item("gtceu:lanthanum_dust", 32),
                        item("gtceu:lutetium_dust", 16),
                        item("gtceu:europium_dust", 8))
                .fluidsOut(fluid("gtceu:red_mud", 200), fluid("minecraft:water", 2000))
                .eu(122880)
                .data("euTier", 7)
                .data("ebf_temp", 5500)
                .save(sink);
        recipe(type, "gtceu:nickel_front_pro", 2400)
                .itemsIn(catalyst(circuit(5)))
                .fluidsIn(fluid("gtceu:nickel_front", 4000))
                .itemsOut(item("gtceu:nickel_dust", 64),
                        item("gtceu:nickel_dust", 64),
                        item("gtceu:cobalt_dust", 64),
                        item("gtceu:cobalt_dust", 64),
                        item("gtceu:iron_dust", 32),
                        item("gtceu:rhodium_dust", 32))
                .fluidsOut(fluid("gtceu:red_mud", 200), fluid("minecraft:water", 2000))
                .eu(7680)
                .data("euTier", 5)
                .data("ebf_temp", 4500)
                .save(sink);
        recipe(type, "gtceu:platinum_front_pro", 2400)
                .itemsIn(catalyst(circuit(6)))
                .fluidsIn(fluid("gtceu:platinum_front", 4000))
                .itemsOut(item("gtceu:platinum_dust", 64),
                        item("gtceu:nickel_dust", 48),
                        item("gtceu:iridium_dust", 32),
                        item("gtceu:osmium_dust", 32),
                        item("gtceu:palladium_dust", 32),
                        item("gtceu:cobalt_dust", 32))
                .fluidsOut(fluid("gtceu:red_mud", 200), fluid("minecraft:water", 2000))
                .eu(30720)
                .data("euTier", 6)
                .data("ebf_temp", 5500)
                .save(sink);
        recipe(type, "gtceu:pyrope_front_pro", 2400)
                .itemsIn(catalyst(circuit(7)))
                .fluidsIn(fluid("gtceu:pyrope_front", 4000))
                .itemsOut(item("gtceu:magnesium_dust", 64),
                        item("gtceu:magnesium_dust", 64),
                        item("gtceu:aluminium_dust", 64),
                        item("gtceu:manganese_dust", 64),
                        item("gtceu:boron_dust", 64),
                        item("gtceu:silicon_dust", 48))
                .fluidsOut(fluid("gtceu:red_mud", 200), fluid("minecraft:water", 2000))
                .eu(1920)
                .data("euTier", 4)
                .data("ebf_temp", 3500)
                .save(sink);
        recipe(type, "gtceu:redstone_front_pro", 2400)
                .itemsIn(catalyst(circuit(8)))
                .fluidsIn(fluid("gtceu:redstone_front", 4000))
                .itemsOut(item("minecraft:redstone", 64),
                        item("minecraft:redstone", 64),
                        item("gtceu:manganese_dust", 64),
                        item("gtceu:manganese_dust", 64),
                        item("gtceu:yttrium_dust", 32),
                        item("gtceu:ytterbium_dust", 16))
                .fluidsOut(fluid("gtceu:red_mud", 200), fluid("minecraft:water", 2000))
                .eu(7680)
                .data("euTier", 5)
                .data("ebf_temp", 4500)
                .save(sink);
        recipe(type, "gtceu:spessartine_front_pro", 2400)
                .itemsIn(catalyst(circuit(9)))
                .fluidsIn(fluid("gtceu:spessartine_front", 4000))
                .itemsOut(item("gtceu:manganese_dust", 64),
                        item("gtceu:manganese_dust", 64),
                        item("gtceu:aluminium_dust", 64),
                        item("gtceu:aluminium_dust", 32),
                        item("gtceu:palladium_dust", 32),
                        item("gtceu:strontium_dust", 16))
                .fluidsOut(fluid("gtceu:red_mud", 200), fluid("minecraft:water", 2000))
                .eu(30720)
                .data("euTier", 6)
                .data("ebf_temp", 5500)
                .save(sink);
        recipe(type, "gtceu:sphalerite_front_pro", 2400)
                .itemsIn(catalyst(circuit(10)))
                .fluidsIn(fluid("gtceu:sphalerite_front", 4000))
                .itemsOut(item("gtceu:zinc_dust", 64),
                        item("gtceu:zinc_dust", 64),
                        item("gtceu:iron_dust", 64),
                        item("gtceu:iron_dust", 32),
                        item("gtceu:indium_dust", 64),
                        item("gtceu:gallium_dust", 64))
                .fluidsOut(fluid("gtceu:red_mud", 200), fluid("minecraft:water", 2000))
                .eu(30720)
                .data("euTier", 6)
                .data("ebf_temp", 5500)
                .save(sink);
        recipe(type, "gtceu:pentlandite_front_pro", 2400)
                .itemsIn(catalyst(circuit(11)))
                .fluidsIn(fluid("gtceu:pentlandite_front", 4000))
                .itemsOut(item("gtceu:iron_dust", 64),
                        item("gtceu:iron_dust", 64),
                        item("gtceu:nickel_dust", 64),
                        item("gtceu:nickel_dust", 64),
                        item("gtceu:bismuth_dust", 64),
                        item("gtceu:ruthenium_dust", 48))
                .fluidsOut(fluid("gtceu:red_mud", 200), fluid("minecraft:water", 2000))
                .eu(30720)
                .data("euTier", 6)
                .data("ebf_temp", 5500)
                .save(sink);
        recipe(type, "gtceu:enriched_naquadah_front_pro", 2400)
                .itemsIn(catalyst(circuit(12)))
                .fluidsIn(fluid("gtceu:enriched_naquadah_front", 4000))
                .itemsOut(item("gtceu:enriched_naquadah_dust", 64),
                        item("gtceu:enriched_naquadah_dust", 64),
                        item("gtceu:naquadah_dust", 64),
                        item("gtceu:naquadah_dust", 32),
                        item("gtceu:naquadria_dust", 64),
                        item("gtceu:trinium_dust", 32))
                .fluidsOut(fluid("gtceu:red_mud", 200), fluid("minecraft:water", 2000))
                .eu(122880)
                .data("euTier", 7)
                .data("ebf_temp", 9500)
                .save(sink);
    }
}
