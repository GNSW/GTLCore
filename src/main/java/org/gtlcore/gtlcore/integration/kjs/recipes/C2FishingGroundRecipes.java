package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;
import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2FishingGroundRecipes {

    private C2FishingGroundRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:fishing_ground");
        recipe(type, "gtceu:fishing1", 200)
                .itemsIn(catalyst(item("minecraft:fishing_rod", 1)), catalyst(circuit(1)))
                .itemsOut(chance(item("minecraft:cod", 1), 5100, 10000, 0),
                        chance(item("minecraft:salmon", 1), 2130, 10000, 0),
                        chance(item("minecraft:tropical_fish", 1), 170, 10000, 0),
                        chance(item("minecraft:pufferfish", 1), 1110, 10000, 0),
                        chance(sized(net.minecraft.world.item.crafting.Ingredient.fromJson(object("type", "forge:nbt", "item", "minecraft:bow",
                                "count", 1, "nbt", "{Damage:100}")), 1), 80, 10000, 0),
                        chance(item("minecraft:experience_bottle", 1), 80, 10000, 0),
                        chance(item("minecraft:name_tag", 1), 80, 10000, 0),
                        chance(item("minecraft:nautilus_shell", 1), 80, 10000, 0),
                        chance(item("minecraft:saddle", 1), 80, 10000, 0),
                        chance(item("minecraft:lily_pad", 1), 170, 10000, 0),
                        chance(item("minecraft:bowl", 1), 100, 10000, 0),
                        chance(sized(net.minecraft.world.item.crafting.Ingredient.fromJson(object("type", "forge:nbt", "item",
                                "minecraft:fishing_rod", "count", 1, "nbt", "{Damage:30,Enchantments:[{id:\"minecraft:luck_of_the_sea\",lvl:2s},{id:\"minecraft:lure\",lvl:2s}],RepairCost:3}")), 1), 20, 10000, 0),
                        chance(item("minecraft:leather", 1), 100, 10000, 0),
                        chance(item("minecraft:rotten_flesh", 1), 100, 10000, 0),
                        chance(item("minecraft:stick", 1), 50, 10000, 0),
                        chance(item("minecraft:string", 1), 50, 10000, 0),
                        chance(item("minecraft:potion", 1), 100, 10000, 0),
                        chance(item("minecraft:bone", 1), 100, 10000, 0),
                        chance(item("gtceu:damascus_steel_nugget", 1), 5, 10000, 0),
                        chance(item("minecraft:ink_sac", 1), 10, 10000, 0),
                        chance(item("minecraft:tripwire_hook", 1), 100, 10000, 0),
                        chance(item("gtceu:ancient_gold_coin", 1), 2, 10000, 0),
                        chance(item("avaritia:neutron_pile", 1), 1, 10000, 0),
                        chance(item("kubejs:zero_point_module_fragments", 1), 1, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:fishing2", 200)
                .itemsIn(catalyst(item("minecraft:fishing_rod", 4)), catalyst(circuit(2)))
                .itemsOut(chance(item("minecraft:cod", 1), 5610, 10000, 0),
                        chance(item("minecraft:salmon", 1), 2343, 10000, 0),
                        chance(item("minecraft:tropical_fish", 1), 187, 10000, 0),
                        chance(item("minecraft:pufferfish", 1), 1221, 10000, 0),
                        chance(sized(net.minecraft.world.item.crafting.Ingredient.fromJson(object("type", "forge:nbt", "item", "minecraft:bow",
                                "count", 1, "nbt", "{Damage:100}")), 1), 88, 10000, 0),
                        chance(item("minecraft:experience_bottle", 1), 88, 10000, 0),
                        chance(item("minecraft:name_tag", 1), 88, 10000, 0),
                        chance(item("minecraft:nautilus_shell", 1), 88, 10000, 0),
                        chance(item("minecraft:saddle", 1), 88, 10000, 0),
                        chance(item("minecraft:lily_pad", 1), 187, 10000, 0),
                        chance(item("minecraft:bowl", 1), 110, 10000, 0),
                        chance(sized(net.minecraft.world.item.crafting.Ingredient.fromJson(object("type", "forge:nbt", "item",
                                "minecraft:fishing_rod", "count", 1, "nbt", "{Damage:30,Enchantments:[{id:\"minecraft:luck_of_the_sea\",lvl:2s},{id:\"minecraft:lure\",lvl:2s}],RepairCost:3}")), 1), 22, 10000, 0),
                        chance(item("minecraft:leather", 1), 110, 10000, 0),
                        chance(item("minecraft:rotten_flesh", 1), 110, 10000, 0),
                        chance(item("minecraft:stick", 1), 55, 10000, 0),
                        chance(item("minecraft:string", 1), 55, 10000, 0),
                        chance(item("minecraft:potion", 1), 110, 10000, 0),
                        chance(item("minecraft:bone", 1), 110, 10000, 0),
                        chance(item("gtceu:damascus_steel_nugget", 1), 5, 10000, 0),
                        chance(item("minecraft:ink_sac", 1), 11, 10000, 0),
                        chance(item("minecraft:tripwire_hook", 1), 110, 10000, 0),
                        chance(item("gtceu:ancient_gold_coin", 1), 2, 10000, 0),
                        chance(item("avaritia:neutron_pile", 1), 2, 10000, 0),
                        chance(item("kubejs:zero_point_module_fragments", 1), 1, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:fishing3", 200)
                .itemsIn(catalyst(item("minecraft:fishing_rod", 16)), catalyst(circuit(3)))
                .itemsOut(chance(item("minecraft:cod", 1), 6120, 10000, 0),
                        chance(item("minecraft:salmon", 1), 2556, 10000, 0),
                        chance(item("minecraft:tropical_fish", 1), 204, 10000, 0),
                        chance(item("minecraft:pufferfish", 1), 1332, 10000, 0),
                        chance(sized(net.minecraft.world.item.crafting.Ingredient.fromJson(object("type", "forge:nbt", "item", "minecraft:bow",
                                "count", 1, "nbt", "{Damage:100}")), 1), 96, 10000, 0),
                        chance(item("minecraft:experience_bottle", 1), 96, 10000, 0),
                        chance(item("minecraft:name_tag", 1), 96, 10000, 0),
                        chance(item("minecraft:nautilus_shell", 1), 96, 10000, 0),
                        chance(item("minecraft:saddle", 1), 96, 10000, 0),
                        chance(item("minecraft:lily_pad", 1), 204, 10000, 0),
                        chance(item("minecraft:bowl", 1), 120, 10000, 0),
                        chance(sized(net.minecraft.world.item.crafting.Ingredient.fromJson(object("type", "forge:nbt", "item",
                                "minecraft:fishing_rod", "count", 1, "nbt", "{Damage:30,Enchantments:[{id:\"minecraft:luck_of_the_sea\",lvl:2s},{id:\"minecraft:lure\",lvl:2s}],RepairCost:3}")), 1), 24, 10000, 0),
                        chance(item("minecraft:leather", 1), 120, 10000, 0),
                        chance(item("minecraft:rotten_flesh", 1), 120, 10000, 0),
                        chance(item("minecraft:stick", 1), 60, 10000, 0),
                        chance(item("minecraft:string", 1), 60, 10000, 0),
                        chance(item("minecraft:potion", 1), 120, 10000, 0),
                        chance(item("minecraft:bone", 1), 120, 10000, 0),
                        chance(item("gtceu:damascus_steel_nugget", 1), 6, 10000, 0),
                        chance(item("minecraft:ink_sac", 1), 12, 10000, 0),
                        chance(item("minecraft:tripwire_hook", 1), 120, 10000, 0),
                        chance(item("gtceu:ancient_gold_coin", 1), 2, 10000, 0),
                        chance(item("avaritia:neutron_pile", 1), 2, 10000, 0),
                        chance(item("kubejs:zero_point_module_fragments", 1), 1, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:fishing4", 200)
                .itemsIn(catalyst(item("minecraft:fishing_rod", 64)), catalyst(circuit(4)))
                .itemsOut(chance(item("minecraft:cod", 1), 9180, 10000, 0),
                        chance(item("minecraft:salmon", 1), 3834, 10000, 0),
                        chance(item("minecraft:tropical_fish", 1), 306, 10000, 0),
                        chance(item("minecraft:pufferfish", 1), 1998, 10000, 0),
                        chance(sized(net.minecraft.world.item.crafting.Ingredient.fromJson(object("type", "forge:nbt", "item", "minecraft:bow",
                                "count", 1, "nbt", "{Damage:100}")), 1), 144, 10000, 0),
                        chance(item("minecraft:experience_bottle", 1), 144, 10000, 0),
                        chance(item("minecraft:name_tag", 1), 144, 10000, 0),
                        chance(item("minecraft:nautilus_shell", 1), 144, 10000, 0),
                        chance(item("minecraft:saddle", 1), 144, 10000, 0),
                        chance(item("minecraft:lily_pad", 1), 306, 10000, 0),
                        chance(item("minecraft:bowl", 1), 180, 10000, 0),
                        chance(sized(net.minecraft.world.item.crafting.Ingredient.fromJson(object("type", "forge:nbt", "item",
                                "minecraft:fishing_rod", "count", 1, "nbt", "{Damage:30,Enchantments:[{id:\"minecraft:luck_of_the_sea\",lvl:2s},{id:\"minecraft:lure\",lvl:2s}],RepairCost:3}")), 1), 36, 10000, 0),
                        chance(item("minecraft:leather", 1), 180, 10000, 0),
                        chance(item("minecraft:rotten_flesh", 1), 180, 10000, 0),
                        chance(item("minecraft:stick", 1), 90, 10000, 0),
                        chance(item("minecraft:string", 1), 90, 10000, 0),
                        chance(item("minecraft:potion", 1), 180, 10000, 0),
                        chance(item("minecraft:bone", 1), 180, 10000, 0),
                        chance(item("gtceu:damascus_steel_nugget", 1), 9, 10000, 0),
                        chance(item("minecraft:ink_sac", 1), 18, 10000, 0),
                        chance(item("minecraft:tripwire_hook", 1), 180, 10000, 0),
                        chance(item("gtceu:ancient_gold_coin", 1), 4, 10000, 0),
                        chance(item("avaritia:neutron_pile", 1), 3, 10000, 0),
                        chance(item("kubejs:zero_point_module_fragments", 1), 2, 10000, 0))
                .eu(30)
                .data("euTier", 1)
                .save(sink);
        recipe(type, "gtceu:fishing_ground1", 2000)
                .itemsIn(catalyst(item("minecraft:cod", 64)), item("gtceu:tiny_meat_dust", 64))
                .itemsOut(item("minecraft:cod", 32))
                .eu(1)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "gtceu:fishing_ground2", 2000)
                .itemsIn(catalyst(item("minecraft:salmon", 64)), item("gtceu:tiny_meat_dust", 64))
                .itemsOut(item("minecraft:salmon", 32))
                .eu(1)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "gtceu:fishing_ground3", 2000)
                .itemsIn(catalyst(item("minecraft:tropical_fish", 64)), item("gtceu:tiny_meat_dust", 64))
                .itemsOut(item("minecraft:tropical_fish", 32))
                .eu(1)
                .data("euTier", 0)
                .save(sink);
        recipe(type, "gtceu:fishing_ground4", 2000)
                .itemsIn(catalyst(item("minecraft:pufferfish", 64)), item("gtceu:tiny_meat_dust", 64))
                .itemsOut(item("minecraft:pufferfish", 32))
                .eu(1)
                .data("euTier", 0)
                .save(sink);
    }
}
