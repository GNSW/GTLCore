package org.gtlcore.gtlcore.integration.kjs.content;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Rarity;

import dev.latvian.mods.kubejs.item.ItemBuilder;
import dev.latvian.mods.kubejs.item.custom.ArmorItemBuilder;
import dev.latvian.mods.kubejs.registry.RegistryEventJS;

import java.util.List;

final class C2Items {

    private static final List<String> CIRCUITS = List.of("bioware", "optical", "exotic", "cosmic", "supracausal");
    private static final List<String> TIERS = List.of("ulv", "lv", "mv", "hv", "ev", "iv", "luv", "zpm",
            "uv", "uhv", "uev", "uiv", "uxv", "opv", "max");
    private static final List<String> VEINS = List.of(
            "apatite_vein", "banded_iron_vein", "bauxite_vein_end", "beryllium_vein", "cassiterite_vein",
            "certus_quartz", "coal_vein", "copper_tin_vein", "copper_vein", "diamond_vein", "galena_vein",
            "garnet_tin_vein", "garnet_vein", "iron_vein", "lapis_vein", "lubricant_vein", "magnetite_vein_end",
            "magnetite_vein_ow", "manganese_vein", "manganese_vein_ow", "mica_vein", "mineral_sand_vein",
            "molybdenum_vein", "monazite_vein", "naquadah_vein", "nether_quartz_vein", "nickel_vein",
            "oilsands_vein", "olivine_vein", "pitchblende_vein_end", "redstone_vein", "redstone_vein_ow",
            "saltpeter_vein", "salts_vein", "sapphire_vein", "scheelite_vein", "sheldonite_vein", "sulfur_vein",
            "tetrahedrite_vein", "topaz_vein");

    private C2Items() {}

    private static ItemBuilder item(RegistryEventJS<?> registry, String id) {
        return (ItemBuilder) registry.create(id);
    }

    private static void items(RegistryEventJS<?> registry, String... ids) {
        for (String id : ids) registry.create(id);
    }

    private static void circuits(RegistryEventJS<?> registry) {
        for (String circuit : CIRCUITS) {
            for (String part : List.of("processor", "assembly", "computer", "mainframe", "circuit_board", "printed_circuit_board")) {
                registry.create(circuit + "_" + part);
            }
            for (String part : List.of("capacitor", "diode", "resistor", "transistor", "inductor")) {
                registry.create("smd_" + part + "_" + circuit);
            }
        }
        for (String circuit : CIRCUITS.subList(1, CIRCUITS.size())) {
            items(registry, circuit + "_ram_wafer", circuit + "_ram_chip");
        }
        for (String tier : TIERS.subList(9, TIERS.size())) {
            registry.create(tier + "_voltage_coil");
        }
        for (String tier : TIERS) {
            registry.create("suprachronal_" + tier).tag(new ResourceLocation("gtceu", "circuits/" + tier));
        }
        for (String tier : TIERS.subList(0, 12)) {
            registry.create("circuit_resonatic_" + tier).tag(new ResourceLocation("gtceu", "circuits/" + tier));
        }
        for (String tier : TIERS) {
            item(registry, tier + "_universal_circuit")
                    .tooltip(Component.translatable("kubejs.tooltip.item.universal_circuit"))
                    .tag(new ResourceLocation("gtceu", "circuits/" + tier));
        }
    }

    private static void armor(RegistryEventJS<?> registry) {
        for (String tier : List.of(C2Content.STAR_MATTER, "fermium", "space_fermium")) {
            for (String slot : List.of("helmet", "chestplate", "leggings", "boots")) {
                var armor = (ArmorItemBuilder) registry.create(tier + "_" + slot, slot);
                armor.tier(ItemBuilder.toArmorMaterial(tier));
                if (tier.equals(C2Content.STAR_MATTER)) armor.tag(new ResourceLocation("gtceu", "ppe_armor"));
            }
        }
    }

    private static void reactors(RegistryEventJS<?> registry) {
        for (String fuel : List.of("uranium", "thorium", "mox", "naquadah")) {
            for (String prefix : List.of("reactor_", "depleted_reactor_")) {
                for (String size : List.of("simple", "dual", "quad")) {
                    registry.create(prefix + fuel + "_" + size);
                }
            }
        }
    }

    static void register(RegistryEventJS<?> registry) {
        circuits(registry);
        for (int i = 1; i <= 6; i++) registry.create("space_drone_mk" + i);
        for (String vein : VEINS) {
            // The original tag namespace is spelled "kubjes" in c2.
            item(registry, vein + "_essence").texture("kubejs:item/" + vein)
                    .tag(new ResourceLocation("kubjes", "vein_essence"));
        }

        registry.create("space_essence");
        registry.create("bedrock_destroyer", "pickaxe");
        items(registry,
                "lepton_trap_crystal", "charged_lepton_trap_crystal", "quantum_anomaly", "hassium_seed_crystal",
                "raw_imprinted_resonatic_circuit_board", "imprinted_resonatic_circuit_board",
                "rotating_transparent_surface", "electron_source", "essence", "essence_seed", "nuclear_star",
                "unstable_star");
        item(registry, "hyperdimensional_drone").unstackable();
        items(registry,
                "precision_circuit_assembly_robot_mk1", "precision_circuit_assembly_robot_mk2",
                "precision_circuit_assembly_robot_mk3", "precision_circuit_assembly_robot_mk4",
                "precision_circuit_assembly_robot_mk5", "scrap", "scrap_box", "nuclear_waste", "resonating_gem",
                "echobone", "netherite_rod", "long_netherite_rod", "magnetic_netherite_rod",
                "magnetic_long_netherite_rod");
        item(registry, "ingot_field_shape").texture("gtceu:item/ingot_casting_mold").unstackable();
        item(registry, "ball_field_shape").texture("gtceu:item/ball_casting_mold").unstackable();
        items(registry,
                "plasma_containment_cell", "rhenium_plasma_containment_cell",
                "actinium_superhydride_plasma_containment_cell");
        item(registry, "overworld_data").texture("gtceu:item/data_stick");
        item(registry, "nether_data").texture("gtceu:item/data_stick");
        item(registry, "end_data").texture("gtceu:item/data_stick");
        items(registry,
                "dragon_stem_cells", "dragon_cells", "bioware_boule", "bioware_chip", "bioware_processing_core",
                "biological_cells", "optical_soc", "optical_soc_containment_housing", "optical_slice",
                "optical_processing_core", "optical_wafer", "photon_carrying_wafer",
                "raw_photon_carrying_wafer", "exotic_processing_core", "cosmic_processing_core",
                "supracausal_processing_core");
        item(registry, "non_linear_optical_lens").texture("gtceu:item/yellow_glass_lens");
        items(registry,
                "periodically_poled_lithium_niobate_boule", "highly_reflective_mirror", "low_frequency_laser",
                "medium_frequency_laser", "high_frequency_laser", "red_halide_lamp", "green_halide_lamp",
                "blue_halide_lamp", "ballast", "empty_laser_cooling_container", "high_precision_crystal_soc",
                "bose_einstein_cooling_container", "laser_cooling_unit", "laser_diode", "magnetic_trap",
                "rydberg_spinorial_assembly", "x_ray_laser", "cryogenic_interface", "exotic_wafer",
                "exotic_chip", "x_ray_waveguide", "x_ray_mirror_plate", "cosmic_processing_unit_core",
                "ultrashort_pulse_laser", "diffractor_grating_mirror", "grating_lithography_mask",
                "lithography_mask", "photocoated_hassium_boule", "photocoated_hassium_wafer",
                "time_dilation_containment_unit", "neutron_plasma_containment_cell", "neutronium_sphere",
                "charged_triplet_neutronium_sphere", "triplet_neutronium_sphere",
                "contained_high_density_protonic_matter", "extremely_durable_plasma_cell",
                "dense_neutron_plasma_cell", "cosmic_neutron_plasma_cell",
                "crystalmatrix_plasma_containment_cell", "quantumchromodynamic_protective_plating",
                "draconiumawakened_plasma_containment_cell", "chaos_containment_unit",
                "cosmic_mesh_containment_unit", "microwormhole_generator", "graviton_transducer",
                "contained_reissner_nordstrom_singularity", "contained_kerr_newmann_singularity",
                "contained_kerr_singularity", "contained_exotic_matter", "macrowormhole_generator",
                "stabilized_wormhole_generator", "topological_manipulator_unit",
                "relativistic_spinorial_memory_system", "nuclear_clock", "scintillator", "scintillator_crystal",
                "manifold_oscillatory_power_cell", "recursively_folded_negative_space",
                "eigenfolded_kerr_manifold", "ctc_computational_unit_container", "ctc_computational_unit",
                "ctc_guidance_unit", "highly_dense_polymer_plate", "space_probe_mk1", "space_probe_mk2",
                "space_probe_mk3", "hypercube", "annihilation_constrainer");
        item(registry, "neutronium_antimatter_fuel_rod").texture("kubejs:item/antimatter_fuel_rod");
        item(registry, "draconium_antimatter_fuel_rod").texture("kubejs:item/antimatter_fuel_rod");
        item(registry, "cosmicneutronium_antimatter_fuel_rod").texture("kubejs:item/antimatter_fuel_rod");
        item(registry, "infinity_antimatter_fuel_rod").texture("kubejs:item/antimatter_fuel_rod");
        items(registry,
                "solar_light_splitter", "create_ultimate_battery", "suprachronal_mainframe_complex",
                "zero_point_module_fragments", "basic_control_circuit", "advanced_control_circuit",
                "elite_control_circuit", "ultimate_control_circuit", "ultima_control_circuit",
                "tcetieseaweedextract", "tcetiedandelions", "woven_kevlar", "kevlar_fiber", "infused_breath",
                "warped_ender_pearl", "chaos_shard", "cosmic_fabric", "draconic_core", "wyvern_core");
        item(registry, "awakened_core").glow(true);
        item(registry, "chaotic_core").glow(true);
        items(registry, "wyvern_energy_core");
        item(registry, "draconic_energy_core").glow(true);
        item(registry, "chaotic_energy_core").glow(true);
        items(registry, "draconium_dust", "dragon_heart");
        item(registry, "stabilizer_core").glow(true);
        item(registry, "dragon_stabilizer_core").glow(true);
        items(registry,
                "rutherfordium_neutronium_boule", "rutherfordium_neutronium_wafer", "taranium_boule",
                "taranium_wafer", "prepared_cosmic_soc_wafer", "cosmic_soc_wafer", "cosmic_soc");
        item(registry, "time_twister").maxDamage(2000).unstackable().glow(true);
        item(registry, "time_twister_wireless")
                .rarity(Rarity.EPIC).unstackable().glow(true).texture("kubejs:item/time_twister");
        items(registry,
                "nm_wafer", "nm_chip", "pm_wafer", "pm_chip", "fm_wafer", "fm_chip",
                "fullerene_polymer_matrix_soft_tubing", "fullerene_polymer_matrix_fine_tubing", "dust_blizz",
                "dust_cryotheum");
        armor(registry);
        items(registry,
                "reinforced_echo_shard", "bedrock_drill", "memory_foam_block", "graphene_iron_plate",
                "insulation_wire_assembly", "aerographene", "command_block_core", "chain_command_block_core",
                "repeating_command_block_core");
        item(registry, "command_wand").unstackable();
        items(registry,
                "two_way_foil", "hyper_stable_self_healing_adhesive", "black_body_naquadria_supersolid",
                "heartofthesmogus", "void_matter", "temporal_matter", "proto_matter", "omni_matter",
                "kinetic_matter", "essentia_matter", "dark_matter", "corporeal_matter", "amorphous_matter",
                "pellet_antimatter", "dyson_swarm_module", "glacio_spirit", "timepiece",
                "entangled_singularity", "cosmic_singularity", "spacetime_catalyst", "eternity_catalyst",
                "precision_steam_mechanism");
        for (int i = 0; i < 16; i++) registry.create("combined_singularity_" + i);
        items(registry, "inverter", "giga_chad", "reactor_fuel_rod", "tungsten_carbide_reactor_fuel_rod");
        reactors(registry);
        item(registry, "grindball_soapstone").unstackable().maxDamage(50);
        item(registry, "grindball_aluminium").unstackable().maxDamage(100);
        item(registry, "hui_circuit_1").tooltip(Component.translatable("kubejs.tooltip.item.hui_circuit_1"));
        item(registry, "hui_circuit_2").tooltip(Component.translatable("kubejs.tooltip.item.hui_circuit_2"));
        item(registry, "hui_circuit_3").tooltip(Component.translatable("kubejs.tooltip.item.rsa_module"));
        item(registry, "hui_circuit_4").tooltip(Component.translatable("kubejs.tooltip.item.mersenne_module"));
        item(registry, "hui_circuit_5").tooltip(Component.translatable("kubejs.tooltip.item.paradox_module"));
        items(registry,
                "special_ceramics", "fishbig_body", "fishbig_hade", "fishbig_hair", "fishbig_lhand",
                "fishbig_lleg", "fishbig_rhand", "fishbig_rleg", "fishbig_fabric", "fishbig_frame");
    }
}
