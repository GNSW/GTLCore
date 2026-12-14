package org.gtlcore.gtlcore.integration.kjs.world;

import net.minecraft.resources.ResourceLocation;

import dev.latvian.mods.kubejs.server.tag.TagEventJS;

final class C2Tags {

    private C2Tags() {}

    static void items(TagEventJS event) {
        event.removeAllTagsFrom(
                "ae2:certus_quartz_crystal", "ae2:certus_quartz_dust", "ae2:ender_dust", "appflux:redstone_crystal",
                "ad_astra:iron_plate", "ad_astra:iron_rod", "ad_astra:steel_ingot", "ad_astra:steel_nugget",
                "ad_astra:steel_plate", "ad_astra:steel_rod", "ad_astra:steel_block", "minecraft:coal_ore",
                "minecraft:deepslate_coal_ore", "minecraft:iron_ore", "minecraft:deepslate_iron_ore",
                "minecraft:copper_ore", "minecraft:deepslate_copper_ore", "minecraft:gold_ore",
                "minecraft:deepslate_gold_ore", "minecraft:redstone_ore", "minecraft:deepslate_redstone_ore",
                "minecraft:emerald_ore", "minecraft:deepslate_emerald_ore", "minecraft:lapis_ore",
                "minecraft:deepslate_lapis_ore", "minecraft:diamond_ore", "minecraft:deepslate_diamond_ore",
                "minecraft:nether_gold_ore", "minecraft:nether_quartz_ore");
        event.remove(new ResourceLocation("minecraft:planks"), "gtceu:treated_wood_planks");
        event.add(new ResourceLocation("gtceu:circuits/ulv"), "kubejs:basic_control_circuit");
        event.add(new ResourceLocation("gtceu:circuits/lv"), "kubejs:advanced_control_circuit");
        event.add(new ResourceLocation("gtceu:circuits/mv"), "kubejs:elite_control_circuit");
        event.add(new ResourceLocation("gtceu:circuits/hv"), "kubejs:ultimate_control_circuit");
        event.add(new ResourceLocation("gtceu:circuits/ev"), "kubejs:ultima_control_circuit");
        event.add(new ResourceLocation("gtceu:circuits/zpm"), "kubejs:bioware_processor");
        event.add(new ResourceLocation("gtceu:circuits/uv"), "kubejs:optical_processor", "kubejs:bioware_assembly");
        event.add(new ResourceLocation("gtceu:circuits/uhv"), "kubejs:exotic_processor", "kubejs:optical_assembly", "kubejs:bioware_computer");
        event.add(new ResourceLocation("gtceu:circuits/uev"),
                "kubejs:cosmic_processor", "kubejs:exotic_assembly", "kubejs:optical_computer",
                "kubejs:bioware_mainframe");
        event.add(new ResourceLocation("gtceu:circuits/uiv"),
                "kubejs:supracausal_processor", "kubejs:cosmic_assembly", "kubejs:exotic_computer",
                "kubejs:optical_mainframe");
        event.add(new ResourceLocation("gtceu:circuits/uxv"),
                "kubejs:supracausal_assembly", "kubejs:cosmi_computer", "kubejs:exotic_mainframe",
                "kubejs:cosmic_computer");
        event.add(new ResourceLocation("gtceu:circuits/opv"), "kubejs:supracausal_computer", "kubejs:cosmic_mainframe");
        event.add(new ResourceLocation("gtceu:circuits/max"), "kubejs:supracausal_mainframe");

        Object[] armor = {
                "gtceu:quarktech_chestplate", "gtceu:quarktech_leggings", "gtceu:quarktech_boots",
                "gtceu:advanced_quarktech_chestplate", "gtceu:quarktech_helmet", "avaritia:infinity_helmet",
                "avaritia:infinity_chestplate", "avaritia:infinity_pants", "avaritia:infinity_boots",
                "kubejs:space_fermium_helmet", "kubejs:space_fermium_chestplate", "kubejs:space_fermium_leggings",
                "kubejs:space_fermium_boots", "kubejs:magnetohydrodynamicallyconstrainedstarmatter_helmet",
                "kubejs:magnetohydrodynamicallyconstrainedstarmatter_chestplate",
                "kubejs:magnetohydrodynamicallyconstrainedstarmatter_leggings",
                "kubejs:magnetohydrodynamicallyconstrainedstarmatter_boots"
        };
        for (ResourceLocation protection : C2World.ids(
                "ad_astra:netherite_space_suit_items", "ad_astra:freeze_resistant_armor", "ad_astra:heat_resistant_armor",
                "ad_astra:space_suit_items")) {
            event.add(protection, armor);
        }
    }

    static void fluids(TagEventJS event) {
        event.remove(new ResourceLocation("forge:oxygen"), "ad_astra:oxygen");
        event.remove(new ResourceLocation("forge:hydrogen"), "ad_astra:hydrogen");
        event.remove(new ResourceLocation("forge:oil"), "ad_astra:oil");
    }
}
