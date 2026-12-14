package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2BedrockDrillingRigRecipes {

    private C2BedrockDrillingRigRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:bedrock_drilling_rig");
        recipe(type, "gtceu:bedrock_dust_1", 200)
                .itemsIn(chance(item("kubejs:bedrock_drill", 1), 10, 10000, 0), catalyst(circuit(1)))
                .itemsOut(item("gtceu:bedrock_dust", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:bedrock_dust_2", 400)
                .itemsIn(chance(item("kubejs:bedrock_drill", 4), 10, 10000, 0), catalyst(circuit(2)))
                .itemsOut(item("gtceu:bedrock_dust", 4))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:bedrock_dust_3", 800)
                .itemsIn(chance(item("kubejs:bedrock_drill", 16), 10, 10000, 0), catalyst(circuit(3)))
                .itemsOut(item("gtceu:bedrock_dust", 16))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:bedrock_dust_4", 1600)
                .itemsIn(chance(item("kubejs:bedrock_drill", 64), 10, 10000, 0), catalyst(circuit(4)))
                .itemsOut(item("gtceu:bedrock_dust", 64))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
    }
}
