package org.gtlcore.gtlcore.integration.kjs.content;

import com.gregtechceu.gtceu.api.GTCEuAPI;
import com.gregtechceu.gtceu.api.block.SimpleCoilType;
import com.gregtechceu.gtceu.common.block.CoilBlock;
import com.gregtechceu.gtceu.common.data.GTMaterials;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.GlassBlock;
import net.minecraft.world.level.block.PressurePlateBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockBehaviour.Properties;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.level.block.state.properties.WoodType;
import net.minecraft.world.level.material.MapColor;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

final class C2Blocks {

    private final BiConsumer<String, Supplier<Block>> registry;

    private C2Blocks(BiConsumer<String, Supplier<Block>> registry) {
        this.registry = registry;
    }

    private static Properties block(SoundType sound, MapColor color) {
        return Properties.of().sound(sound).mapColor(color).strength(1.5f, 3).isValidSpawn((state, level, pos, type) -> false);
    }

    private static Properties metal() {
        return block(SoundType.METAL, MapColor.METAL);
    }

    private static Properties casing() {
        return metal().requiresCorrectToolForDrops();
    }

    private static Properties wood() {
        return block(SoundType.WOOD, MapColor.WOOD).destroyTime(100);
    }

    private static GlassBlock translucent(Properties properties) {
        return new GlassBlock(properties.noOcclusion().isSuffocating((state, level, pos) -> false)
                .isViewBlocking((state, level, pos) -> false).isRedstoneConductor((state, level, pos) -> false));
    }

    private void add(String name, Supplier<Block> factory) {
        registry.accept(name, factory);
    }

    private void casings(String... names) {
        for (String name : names) add(name, () -> new Block(casing()));
    }

    private void coil(String material, int temperature, int discount, int level, int tier) {
        String name = material + "_coil_block";
        add(name, () -> {
            var type = new SimpleCoilType(name, temperature, level, discount, tier,
                    () -> material.equals("uruium") ? null : GTMaterials.get(material), C2Content.id("block/" + name));
            var block = new CoilBlock(casing().destroyTime(5), type);
            GTCEuAPI.HEATING_COILS.put(type, () -> block);
            return block;
        });
    }

    static void register(BiConsumer<String, Supplier<Block>> registry) {
        new C2Blocks(registry).register();
    }

    private void register() {
        coil("abyssalalloy", 12600, 8, 16, 8);
        coil("titansteel", 14400, 8, 32, 8);
        coil("adamantine", 16200, 8, 32, 9);
        coil("naquadriatictaranium", 18900, 8, 64, 9);
        coil("starmetal", 21600, 8, 64, 9);
        coil("infinity", 36000, 8, 128, 9);
        coil("hypogen", 62000, 8, 256, 9);
        coil("eternity", 96000, 8, 512, 9);

        for (String name : List.of("titanstone", "plutostone", "iostone", "ganymedestone", "enceladusstone", "ceresstone")) {
            add(name, () -> new Block(block(SoundType.STONE, MapColor.STONE).requiresCorrectToolForDrops()));
        }
        for (String name : List.of("titangrunt", "plutogrunt", "ioash", "ganymedegrunt", "ceresgrunt")) {
            add(name, () -> new Block(block(SoundType.SAND, MapColor.SAND)));
        }
        casings("naquadria_charge", "leptonic_charge", "quantum_chromodynamic_charge");
        // c2's lightLevel values were multipliers of the standard light level.
        add("magic_core", () -> new Block(casing().lightLevel(state -> 2 * 15)));
        add("annihilate_core", () -> new Block(casing().lightLevel(state -> 4 * 15)));
        casings("neutronium_pipe_casing", "neutronium_gearbox", "laser_cooling_casing",
                "spacetime_compression_field_generator", "dimensional_bridge_casing");
        coil("uruium", 273, 1, 1, 1);
        casings("dimensional_stability_casing", "machine_casing_circuit_assembly_line");
        add("high_strength_concrete", () -> new Block(casing().sound(SoundType.STONE)));
        casings("space_elevator_internal_support");
        add("variation_wood", () -> new Block(block(SoundType.WOOD, MapColor.WOOD)));
        casings("essence_block");
        add("shining_obsidian", () -> new Block(casing().strength(80, 100).lightLevel(state -> 2 * 15)));
        add("ender_obsidian", () -> new Block(casing().strength(80, 100).lightLevel(state -> 12 * 15)));
        casings("aggregatione_core");
        add("infused_obsidian", () -> new Block(casing().strength(100, 100).lightLevel(state -> 12 * 15)));
        add("draconium_block_charged", () -> new Block(casing().strength(100, 100)));
        casings("accelerated_pipeline", "module_base", "module_connector", "dimension_creation_casing",
                "machine_casing_grinding_head", "create_aggregatione_core", "command_block_broken",
                "chain_command_block_broken", "create_hpca_component");
        add("force_field_glass", () -> translucent(casing()));
        casings("spacetime_assembly_line_unit", "spacetime_assembly_line_casing", "hollow_casing");
        add("molecular_coil", () -> new Block(metal()));
        casings("containment_field_generator", "dyson_control_casing", "dyson_control_toroid", "dyson_deployment_casing",
                "dyson_deployment_core");
        add("dyson_receiver_casing", () -> new Block(metal()));
        add("dyson_deployment_magnet", () -> new Block(metal()));
        casings("reactor_core", "steam_assembly_block");

        add("barnarda_log", () -> new Block(wood()));
        add("barnarda_leaves", () -> translucent(block(SoundType.AZALEA_LEAVES, MapColor.NONE)
                .destroyTime(100).requiresCorrectToolForDrops()));
        add("barnarda_wood", () -> new Block(wood()));
        add("barnarda_planks", () -> new Block(wood()));
        add("barnarda_stairs", () -> new StairBlock(Blocks.OAK_PLANKS::defaultBlockState, wood()));
        add("barnarda_slab", () -> new SlabBlock(wood()));
        add("barnarda_fence", () -> new FenceBlock(wood()));
        add("barnarda_fence_gate", () -> new FenceGateBlock(wood(), WoodType.OAK));
        add("barnarda_pressure_plate", () -> new PressurePlateBlock(PressurePlateBlock.Sensitivity.EVERYTHING,
                wood().noCollission(), BlockSetType.OAK));
        add("barnarda_button", () -> new ButtonBlock(wood().noCollission(), BlockSetType.OAK, 30, true));
        add("speeding_pipe", () -> new Block(metal()));
        casings("restraint_device", "inconel_625_casing", "inconel_625_gearbox", "inconel_625_pipe",
                "hastelloy_n_75_casing", "hastelloy_n_75_gearbox", "hastelloy_n_75_pipe", "flotation_cell",
                "red_steel_casing");
        add("diamond_compressed_block", () -> new Block(block(SoundType.STONE, MapColor.STONE)));
    }
}
