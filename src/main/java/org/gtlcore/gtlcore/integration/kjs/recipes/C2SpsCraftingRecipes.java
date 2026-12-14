package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2SpsCraftingRecipes {

    private C2SpsCraftingRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:sps_crafting");
        recipe(type, "gtceu:sculk_catalyst", 20)
                .itemsIn(item("minecraft:terracotta", 1))
                .fluidsIn(fluid("gtceu:mana", 1000), fluid("gtceu:echo_shard", 100))
                .itemsOut(item("minecraft:sculk_catalyst", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:echoite_plasma", 400)
                .itemsIn(item("gtceu:exquisite_echo_shard_gem", 16), item("kubejs:rhenium_plasma_containment_cell", 1))
                .fluidsIn(fluid("gtceu:mana", 16000), fluid("gtceu:enderium", 1152), fluid("gtceu:infuscolium", 1152))
                .itemsOut(item("kubejs:plasma_containment_cell", 1))
                .fluidsOut(fluid("gtceu:echoite_plasma", 2304))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:bedrock_dust", 1200)
                .itemsIn(item("gtceu:compressed_stone_dust", 64), item("gtceu:compressed_stone_dust", 64))
                .fluidsIn(fluid("gtceu:mana", 100000), fluid("gtceu:thulium", 9216), fluid("gtceu:copernicium", 9216))
                .itemsOut(item("gtceu:bedrock_dust", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "gtceu:dragon_breath", 80)
                .itemsIn(item("minecraft:glass_bottle", 1), item("minecraft:dragon_egg", 1))
                .fluidsIn(fluid("gtceu:mana", 1000), fluid("gtceu:dragon_blood", 10))
                .itemsOut(item("minecraft:dragon_breath", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:dragon_stem_cells", 400)
                .itemsIn(item("gtceu:stem_cells", 1))
                .fluidsIn(fluid("gtceu:mana", 1000), fluid("gtceu:mutagen", 100), fluid("gtceu:enriched_dragon_breath", 100))
                .itemsOut(item("kubejs:dragon_stem_cells", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:liquid_starlight", 9600)
                .itemsIn(item("minecraft:blue_ice", 64), item("minecraft:blue_ice", 64))
                .fluidsIn(fluid("gtceu:mana", 10000), fluid("gtceu:starlight", 10000))
                .fluidsOut(fluid("gtceu:liquid_starlight", 10000))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "kubejs:cosmic_fabric", 200)
                .itemsIn(catalyst(item("gtceu:cosmicneutronium_nanoswarm", 1)), item("gtceu:rubber_foil", 1), item("kubejs:amorphous_matter", 1))
                .fluidsIn(fluid("gtceu:mana", 1000), fluid("gtceu:enriched_xenoxene", 1000), fluid("gtceu:liquid_cosmic_mesh", 100))
                .itemsOut(item("kubejs:cosmic_fabric", 1))
                .eu(503316480)
                .data("euTier", 13)
                .save(sink);
        recipe(type, "kubejs:photocoated_hassium_boule", 1000)
                .itemsIn(item("gtceu:silicon_boule", 1), item("gtceu:hassium_ingot", 2), item("kubejs:hassium_seed_crystal", 1))
                .fluidsIn(fluid("gtceu:mana", 10000), fluid("gtceu:woods_glass", 2304), fluid("gtceu:photopolymer", 2000))
                .itemsOut(item("kubejs:photocoated_hassium_boule", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:magnetohydrodynamicallyconstrainedstarmatteringot", 200)
                .itemsIn(item("gtceu:eternity_ingot", 1), item("kubejs:solar_light_splitter", 1))
                .fluidsIn(fluid("gtceu:mana", 10000),
                        fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 144),
                        fluid("gtceu:dimensionallytranscendentresidue", 1000))
                .itemsOut(item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_ingot", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:magnetohydrodynamicallyconstrainedstarmatterdust", 200)
                .itemsIn(item("gtceu:eternity_dust", 1), item("kubejs:solar_light_splitter", 1))
                .fluidsIn(fluid("gtceu:mana", 10000),
                        fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 144),
                        fluid("gtceu:dimensionallytranscendentresidue", 1000))
                .itemsOut(item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_dust", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:magnetohydrodynamicallyconstrainedstarmatternugget", 200)
                .itemsIn(item("gtceu:eternity_nugget", 1), item("kubejs:solar_light_splitter", 1))
                .fluidsIn(fluid("gtceu:mana", 10000),
                        fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 16),
                        fluid("gtceu:dimensionallytranscendentresidue", 1000))
                .itemsOut(item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_nugget", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:magnetohydrodynamicallyconstrainedstarmatterrod", 200)
                .itemsIn(item("gtceu:eternity_rod", 1), item("kubejs:solar_light_splitter", 1))
                .fluidsIn(fluid("gtceu:mana", 10000),
                        fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 72),
                        fluid("gtceu:dimensionallytranscendentresidue", 1000))
                .itemsOut(item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_rod", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:magnetohydrodynamicallyconstrainedstarmatterplate", 200)
                .itemsIn(item("gtceu:eternity_plate", 1), item("kubejs:solar_light_splitter", 1))
                .fluidsIn(fluid("gtceu:mana", 10000),
                        fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 144),
                        fluid("gtceu:dimensionallytranscendentresidue", 1000))
                .itemsOut(item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_plate", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:magnetohydrodynamicallyconstrainedstarmatterfoil", 200)
                .itemsIn(item("gtceu:eternity_foil", 1), item("kubejs:solar_light_splitter", 1))
                .fluidsIn(fluid("gtceu:mana", 10000),
                        fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 36),
                        fluid("gtceu:dimensionallytranscendentresidue", 1000))
                .itemsOut(item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_foil", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:magnetohydrodynamicallyconstrainedstarmatterblock", 200)
                .itemsIn(item("gtceu:eternity_block", 1), item("kubejs:solar_light_splitter", 1))
                .fluidsIn(fluid("gtceu:mana", 10000),
                        fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 1296),
                        fluid("gtceu:dimensionallytranscendentresidue", 1000))
                .itemsOut(item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_block", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:magnetohydrodynamicallyconstrainedstarmatterframe", 200)
                .itemsIn(item("gtceu:eternity_frame", 1), item("kubejs:solar_light_splitter", 1))
                .fluidsIn(fluid("gtceu:mana", 10000),
                        fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 288),
                        fluid("gtceu:dimensionallytranscendentresidue", 1000))
                .itemsOut(item("gtceu:magnetohydrodynamicallyconstrainedstarmatter_frame", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:double_magnetohydrodynamicallyconstrainedstarmatter_plate", 200)
                .itemsIn(item("gtceu:double_eternity_plate", 1), item("kubejs:solar_light_splitter", 1))
                .fluidsIn(fluid("gtceu:mana", 10000),
                        fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 288),
                        fluid("gtceu:dimensionallytranscendentresidue", 1000))
                .itemsOut(item("gtceu:double_magnetohydrodynamicallyconstrainedstarmatter_plate", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:tiny_magnetohydrodynamicallyconstrainedstarmatter_dust", 200)
                .itemsIn(item("gtceu:tiny_eternity_dust", 1), item("kubejs:solar_light_splitter", 1))
                .fluidsIn(fluid("gtceu:mana", 10000),
                        fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 16),
                        fluid("gtceu:dimensionallytranscendentresidue", 1000))
                .itemsOut(item("gtceu:tiny_magnetohydrodynamicallyconstrainedstarmatter_dust", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:small_magnetohydrodynamicallyconstrainedstarmatter_dust", 200)
                .itemsIn(item("gtceu:small_eternity_dust", 1), item("kubejs:solar_light_splitter", 1))
                .fluidsIn(fluid("gtceu:mana", 10000),
                        fluid("gtceu:magnetohydrodynamicallyconstrainedstarmatter", 36),
                        fluid("gtceu:dimensionallytranscendentresidue", 1000))
                .itemsOut(item("gtceu:small_magnetohydrodynamicallyconstrainedstarmatter_dust", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "kubejs:draconium_dust", 400)
                .itemsIn(item("gtceu:netherrack_dust", 1), item("gtceu:endstone_dust", 1))
                .fluidsIn(fluid("gtceu:mana", 1000), fluid("gtceu:dragon_breath", 10))
                .itemsOut(item("kubejs:draconium_dust", 1))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:attuned_tengam_ingot", 400)
                .itemsIn(catalyst(item("kubejs:ingot_field_shape", 1)), item("gtceu:attuned_tengam_dust", 1))
                .fluidsIn(fluid("gtceu:mana", 1000))
                .itemsOut(item("gtceu:attuned_tengam_ingot", 1))
                .eu(31457280)
                .data("euTier", 11)
                .save(sink);
        recipe(type, "kubejs:dust_blizz", 200)
                .itemsIn(item("minecraft:blaze_powder", 1), item("gtceu:aluminium_sulfite_dust", 1), item("minecraft:snowball", 16))
                .fluidsIn(fluid("gtceu:mana", 1000), fluid("gtceu:ice", 1000))
                .itemsOut(item("kubejs:dust_blizz", 2))
                .eu(7864320)
                .data("euTier", 10)
                .save(sink);
        recipe(type, "gtceu:magmatter_ingot", 400)
                .itemsIn(catalyst(circuit(1)), catalyst(item("kubejs:ingot_field_shape", 1)), item("minecraft:netherite_ingot", 1))
                .fluidsIn(fluid("gtceu:mana", 100000), fluid("gtceu:magmatter", 100))
                .itemsOut(item("gtceu:magmatter_ingot", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
        recipe(type, "gtceu:magmatter_ingot_d", 200)
                .itemsIn(catalyst(item("kubejs:ingot_field_shape", 1)), item("gtceu:magmatter_dust", 1), item("minecraft:netherite_ingot", 1))
                .fluidsIn(fluid("gtceu:mana", 10000), fluid("gtceu:magmatter", 10))
                .itemsOut(item("gtceu:magmatter_ingot", 1))
                .eu(8053063680L)
                .data("euTier", 14)
                .save(sink);
    }
}
