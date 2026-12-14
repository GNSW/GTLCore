package org.gtlcore.gtlcore.integration.kjs.content;

import com.gregtechceu.gtceu.common.data.GTMaterials;
import com.gregtechceu.gtceu.integration.kjs.builders.block.CoilBlockBuilder;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.SoundType;

import dev.latvian.mods.kubejs.block.BlockBuilder;
import dev.latvian.mods.kubejs.block.MapColorHelper;
import dev.latvian.mods.kubejs.registry.RegistryEventJS;

import java.util.List;

final class C2Blocks {

    private static final ResourceLocation PICKAXE = new ResourceLocation("minecraft", "mineable/pickaxe");
    private static final ResourceLocation WRENCH = new ResourceLocation("forge", "mineable/wrench");
    private static final ResourceLocation AXE = new ResourceLocation("minecraft", "mineable/axe");

    private C2Blocks() {}

    private static BlockBuilder block(RegistryEventJS<?> registry, String id, String type, SoundType sound, String color) {
        return ((BlockBuilder) registry.create(id, type)).noValidSpawns(true).soundType(sound)
                .mapColor(MapColorHelper.of(color));
    }

    private static BlockBuilder metal(RegistryEventJS<?> registry, String id) {
        return block(registry, id, "basic", SoundType.METAL, "metal").tagBlock(PICKAXE).tagBlock(WRENCH);
    }

    private static void casings(RegistryEventJS<?> registry, String... ids) {
        for (String id : ids) metal(registry, id).requiresTool(true);
    }

    private static void coil(RegistryEventJS<?> registry, String material, int temperature, int discount, int level, int tier) {
        String id = material + "_coil_block";
        var coil = (CoilBlockBuilder) registry.create(id, "gtceu:coil");
        coil.texture(new ResourceLocation("kubejs", "block/" + id)).temperature(temperature)
                .energyDiscount(discount).level(level).tier(tier);
        if (!material.equals("uruium")) coil.coilMaterial(() -> GTMaterials.get(material));
        coil.tagBlock(PICKAXE).tagBlock(WRENCH).hardness(5).requiresTool(true)
                .soundType(SoundType.METAL).mapColor(MapColorHelper.of("metal")).noValidSpawns(true);
    }

    private static void faces(BlockBuilder builder, String top, String bottom, String side) {
        builder.texture("up", top).texture("down", bottom);
        for (String face : List.of("north", "south", "east", "west")) builder.texture(face, side);
    }

    private static void capped(BlockBuilder builder, String top, String side) {
        faces(builder.textureAll(top), top, top, side);
    }

    private static void column(BlockBuilder builder, String id) {
        String texture = "kubejs:block/" + id;
        faces(builder.texture("particle", texture + "_side"), texture + "_top", texture + "_top", texture + "_side");
    }

    static void register(RegistryEventJS<?> registry) {
        coil(registry, "abyssalalloy", 12600, 8, 16, 8);
        coil(registry, "titansteel", 14400, 8, 32, 8);
        coil(registry, "adamantine", 16200, 8, 32, 9);
        coil(registry, "naquadriatictaranium", 18900, 8, 64, 9);
        coil(registry, "starmetal", 21600, 8, 64, 9);
        coil(registry, "infinity", 36000, 8, 128, 9);
        coil(registry, "hypogen", 62000, 8, 256, 9);
        coil(registry, "eternity", 96000, 8, 512, 9);

        for (String id : List.of("titanstone", "plutostone", "iostone", "ganymedestone", "enceladusstone", "ceresstone")) {
            block(registry, id, "basic", SoundType.STONE, "stone").tagBlock(PICKAXE).requiresTool(true);
        }
        for (String id : List.of("titangrunt", "plutogrunt", "ioash", "ganymedegrunt", "ceresgrunt")) {
            block(registry, id, "basic", SoundType.SAND, "sand").tagBlock(new ResourceLocation("minecraft", "mineable/shovel"));
        }
        casings(registry, "naquadria_charge", "leptonic_charge", "quantum_chromodynamic_charge");
        metal(registry, "magic_core").requiresTool(true).lightLevel(2)
                .textureAll("gtceu:block/casings/magic/absorber/active/side");
        metal(registry, "annihilate_core").requiresTool(true).lightLevel(4);
        casings(registry, "neutronium_pipe_casing", "neutronium_gearbox", "laser_cooling_casing",
                "spacetime_compression_field_generator", "dimensional_bridge_casing");
        coil(registry, "uruium", 273, 1, 1, 1);
        casings(registry, "dimensional_stability_casing", "machine_casing_circuit_assembly_line");
        metal(registry, "high_strength_concrete").requiresTool(true).soundType(SoundType.STONE);
        capped(metal(registry, "space_elevator_internal_support").requiresTool(true),
                "gtlcore:block/structure", "kubejs:block/internal_support");
        capped(block(registry, "variation_wood", "basic", SoundType.WOOD, "wood"),
                "kubejs:block/variation_wood_top", "kubejs:block/variation_wood");

        casings(registry, "essence_block");
        metal(registry, "shining_obsidian").requiresTool(true).resistance(100).hardness(80).lightLevel(2);
        metal(registry, "ender_obsidian").requiresTool(true).resistance(100).hardness(80).lightLevel(12);
        casings(registry, "aggregatione_core");
        metal(registry, "infused_obsidian").requiresTool(true).resistance(100).hardness(100).lightLevel(12);
        metal(registry, "draconium_block_charged").requiresTool(true).resistance(100).hardness(100);
        casings(registry, "accelerated_pipeline");
        faces(metal(registry, "module_base").requiresTool(true).textureAll("gtlcore:block/structure"),
                "gtlcore:block/structure", "kubejs:block/high_strength_concrete", "kubejs:block/high_strength_concrete");
        casings(registry, "module_connector", "dimension_creation_casing", "machine_casing_grinding_head",
                "create_aggregatione_core", "command_block_broken", "chain_command_block_broken", "create_hpca_component");
        metal(registry, "force_field_glass").requiresTool(true).defaultTranslucent();
        casings(registry, "spacetime_assembly_line_unit", "spacetime_assembly_line_casing", "hollow_casing");
        capped(metal(registry, "molecular_coil"), "kubejs:block/molecular_coil_top", "kubejs:block/molecular_coil");
        casings(registry, "containment_field_generator");
        metal(registry, "dyson_control_casing").requiresTool(true).textureAll("gtlcore:block/space_elevator_mechanical_casing");
        casings(registry, "dyson_control_toroid", "dyson_deployment_casing", "dyson_deployment_core");
        for (String id : List.of("dyson_receiver_casing", "dyson_deployment_magnet")) {
            capped(metal(registry, id), "kubejs:block/" + id, "kubejs:block/" + id + "_side");
        }
        casings(registry, "reactor_core", "steam_assembly_block");

        column(block(registry, "barnarda_log", "basic", SoundType.WOOD, "wood").hardness(100).tagBlock(AXE), "barnarda_log");
        block(registry, "barnarda_leaves", "basic", SoundType.AZALEA_LEAVES, "leaves").hardness(100).defaultTranslucent()
                .tagBlock(new ResourceLocation("minecraft", "mineable/hoe")).requiresTool(true);
        block(registry, "barnarda_wood", "basic", SoundType.WOOD, "wood").hardness(100).tagBlock(AXE)
                .textureAll("kubejs:block/barnarda_log_side");
        for (String type : List.of("planks", "stairs", "slab", "fence", "fence_gate", "pressure_plate", "button")) {
            block(registry, "barnarda_" + type, type.equals("planks") ? "basic" : type, SoundType.WOOD, "wood")
                    .hardness(100).tagBlock(AXE);
        }
        column(metal(registry, "speeding_pipe"), "speeding_pipe");
        casings(registry, "restraint_device", "inconel_625_casing", "inconel_625_gearbox", "inconel_625_pipe",
                "hastelloy_n_75_casing", "hastelloy_n_75_gearbox", "hastelloy_n_75_pipe", "flotation_cell");
        column(metal(registry, "red_steel_casing").requiresTool(true), "red_steel_casing");
        block(registry, "diamond_compressed_block", "basic", SoundType.STONE, "stone").tagBlock(PICKAXE)
                .textureAll("minecraft:block/diamond_block");
    }
}
