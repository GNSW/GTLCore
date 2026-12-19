package org.gtlcore.gtlcore.integration.kjs.world;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagLoader.EntryWithSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

record C2Tags(Map<ResourceLocation, List<EntryWithSource>> tags, Registry<?> registry) {

    private static final String SOURCE = "GTLCore C2";

    static void apply(Map<ResourceLocation, List<EntryWithSource>> tags, Registry<?> registry) {
        if (registry == BuiltInRegistries.ITEM) {
            new C2Tags(tags, registry).items();
        } else if (registry == BuiltInRegistries.FLUID) {
            new C2Tags(tags, registry).fluids();
        } else if (registry == BuiltInRegistries.BLOCK) {
            new C2Tags(tags, registry).layerTargets();
        }
    }

    private void layerTargets() {
        var target = C2World.LAYER_TARGETS.location();
        entries(target).add(new EntryWithSource(TagEntry.tag(BlockTags.STONE_ORE_REPLACEABLES.location()), SOURCE));
        // The two legacy IDs never matched a block in c2. Do not expand them to netherrack or end_stone.
        add(target, "minecraft:nerherstone", "minecraft:endstone");
        for (var stone : C2World.STONES) addElement(target, stone);
    }

    private List<EntryWithSource> entries(ResourceLocation tag) {
        return tags.computeIfAbsent(tag, ignored -> new ArrayList<>());
    }

    private void addElement(ResourceLocation tag, ResourceLocation id) {
        if (registry.containsKey(id)) entries(tag).add(new EntryWithSource(TagEntry.element(id), SOURCE));
    }

    private void add(ResourceLocation tag, String... elements) {
        for (String element : elements) addElement(tag, new ResourceLocation(element));
    }

    private void remove(ResourceLocation tag, String element) {
        var entries = tags.get(tag);
        if (entries == null) return;
        var id = new ResourceLocation(element);
        entries.removeIf(value -> !value.entry().isTag() && id.equals(value.entry().getId()));
    }

    private void removeAllTagsFrom(String... elements) {
        var removed = Set.of(C2World.ids(elements));
        for (var entries : tags.values()) {
            entries.removeIf(value -> !value.entry().isTag() && removed.contains(value.entry().getId()));
        }
    }

    private void items() {
        removeAllTagsFrom(
                "ae2:certus_quartz_crystal", "ae2:certus_quartz_dust", "ae2:ender_dust", "appflux:redstone_crystal",
                "ad_astra:iron_plate", "ad_astra:iron_rod", "ad_astra:steel_ingot", "ad_astra:steel_nugget",
                "ad_astra:steel_plate", "ad_astra:steel_rod", "ad_astra:steel_block", "minecraft:coal_ore",
                "minecraft:deepslate_coal_ore", "minecraft:iron_ore", "minecraft:deepslate_iron_ore",
                "minecraft:copper_ore", "minecraft:deepslate_copper_ore", "minecraft:gold_ore",
                "minecraft:deepslate_gold_ore", "minecraft:redstone_ore", "minecraft:deepslate_redstone_ore",
                "minecraft:emerald_ore", "minecraft:deepslate_emerald_ore", "minecraft:lapis_ore",
                "minecraft:deepslate_lapis_ore", "minecraft:diamond_ore", "minecraft:deepslate_diamond_ore",
                "minecraft:nether_gold_ore", "minecraft:nether_quartz_ore");
        remove(new ResourceLocation("minecraft:planks"), "gtceu:treated_wood_planks");
        add(new ResourceLocation("gtceu:circuits/ulv"), "kubejs:basic_control_circuit");
        add(new ResourceLocation("gtceu:circuits/lv"), "kubejs:advanced_control_circuit");
        add(new ResourceLocation("gtceu:circuits/mv"), "kubejs:elite_control_circuit");
        add(new ResourceLocation("gtceu:circuits/hv"), "kubejs:ultimate_control_circuit");
        add(new ResourceLocation("gtceu:circuits/ev"), "kubejs:ultima_control_circuit");
        add(new ResourceLocation("gtceu:circuits/zpm"), "kubejs:bioware_processor");
        add(new ResourceLocation("gtceu:circuits/uv"), "kubejs:optical_processor", "kubejs:bioware_assembly");
        add(new ResourceLocation("gtceu:circuits/uhv"), "kubejs:exotic_processor", "kubejs:optical_assembly", "kubejs:bioware_computer");
        add(new ResourceLocation("gtceu:circuits/uev"),
                "kubejs:cosmic_processor", "kubejs:exotic_assembly", "kubejs:optical_computer",
                "kubejs:bioware_mainframe");
        add(new ResourceLocation("gtceu:circuits/uiv"),
                "kubejs:supracausal_processor", "kubejs:cosmic_assembly", "kubejs:exotic_computer",
                "kubejs:optical_mainframe");
        add(new ResourceLocation("gtceu:circuits/uxv"),
                "kubejs:supracausal_assembly", "kubejs:cosmi_computer", "kubejs:exotic_mainframe",
                "kubejs:cosmic_computer");
        add(new ResourceLocation("gtceu:circuits/opv"), "kubejs:supracausal_computer", "kubejs:cosmic_mainframe");
        add(new ResourceLocation("gtceu:circuits/max"), "kubejs:supracausal_mainframe");

        String[] armor = {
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
            add(protection, armor);
        }
    }

    private void fluids() {
        remove(new ResourceLocation("forge:oxygen"), "ad_astra:oxygen");
        remove(new ResourceLocation("forge:hydrogen"), "ad_astra:hydrogen");
        remove(new ResourceLocation("forge:oil"), "ad_astra:oil");
    }
}
