package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2MagicManufacturerRecipes {

    private C2MagicManufacturerRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:magic_manufacturer");
        recipe(type, "gtceu:mana_0", 20)
                .itemsIn(catalyst(item("gtceu:uev_field_generator", 1)), catalyst(circuit(1)))
                .fluidsOut(fluid("gtceu:mana", 100))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:mana_1", 20)
                .itemsIn(catalyst(item("gtceu:uiv_field_generator", 1)), catalyst(circuit(1)))
                .fluidsOut(fluid("gtceu:mana", 1000))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:mana_2", 20)
                .itemsIn(catalyst(item("gtceu:uxv_field_generator", 1)), catalyst(circuit(1)))
                .fluidsOut(fluid("gtceu:mana", 10000))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:mana_3", 20)
                .itemsIn(catalyst(item("gtceu:opv_field_generator", 1)), catalyst(circuit(1)))
                .fluidsOut(fluid("gtceu:mana", 100000))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:mana_4", 40)
                .itemsIn(catalyst(item("gtceu:uev_field_generator", 4)), catalyst(circuit(2)))
                .fluidsOut(fluid("gtceu:mana", 400))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:mana_5", 40)
                .itemsIn(catalyst(item("gtceu:uiv_field_generator", 4)), catalyst(circuit(2)))
                .fluidsOut(fluid("gtceu:mana", 4000))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:mana_6", 40)
                .itemsIn(catalyst(item("gtceu:uxv_field_generator", 4)), catalyst(circuit(2)))
                .fluidsOut(fluid("gtceu:mana", 40000))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:mana_7", 40)
                .itemsIn(catalyst(item("gtceu:opv_field_generator", 4)), catalyst(circuit(2)))
                .fluidsOut(fluid("gtceu:mana", 400000))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:mana_8", 80)
                .itemsIn(catalyst(item("gtceu:uev_field_generator", 16)), catalyst(circuit(3)))
                .fluidsOut(fluid("gtceu:mana", 1600))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:mana_9", 80)
                .itemsIn(catalyst(item("gtceu:uiv_field_generator", 16)), catalyst(circuit(3)))
                .fluidsOut(fluid("gtceu:mana", 16000))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:mana_10", 80)
                .itemsIn(catalyst(item("gtceu:uxv_field_generator", 16)), catalyst(circuit(3)))
                .fluidsOut(fluid("gtceu:mana", 160000))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:mana_11", 80)
                .itemsIn(catalyst(item("gtceu:opv_field_generator", 16)), catalyst(circuit(3)))
                .fluidsOut(fluid("gtceu:mana", 1600000))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "gtceu:mana_12", 160)
                .itemsIn(catalyst(item("gtceu:uev_field_generator", 64)), catalyst(circuit(4)))
                .fluidsOut(fluid("gtceu:mana", 6400))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:mana_13", 160)
                .itemsIn(catalyst(item("gtceu:uiv_field_generator", 64)), catalyst(circuit(4)))
                .fluidsOut(fluid("gtceu:mana", 64000))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:mana_14", 160)
                .itemsIn(catalyst(item("gtceu:uxv_field_generator", 64)), catalyst(circuit(4)))
                .fluidsOut(fluid("gtceu:mana", 640000))
                .eu(125829120)
                .data("euTier", 12)
                .save(sink);
        recipe(type, "gtceu:mana_15", 160)
                .itemsIn(catalyst(item("gtceu:opv_field_generator", 64)), catalyst(circuit(4)))
                .fluidsOut(fluid("gtceu:mana", 6400000))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
    }
}
