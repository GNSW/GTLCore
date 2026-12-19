package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonElement;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes.*;

final class C2Catalog {

    private C2Catalog() {}

    static final Set<ResourceLocation> REMOVED = Set.of(
            new ResourceLocation("ad_astra:blasting/calorite_ingot_from_blasting_deepslate_calorite_ore"),
            new ResourceLocation("ad_astra:blasting/calorite_ingot_from_blasting_raw_calorite"),
            new ResourceLocation("ad_astra:blasting/calorite_ingot_from_blasting_venus_calorite_ore"),
            new ResourceLocation("ad_astra:blasting/desh_ingot_from_blasting_deepslate_desh_ore"),
            new ResourceLocation("ad_astra:blasting/desh_ingot_from_blasting_moon_desh_ore"),
            new ResourceLocation("ad_astra:blasting/desh_ingot_from_blasting_raw_desh"),
            new ResourceLocation("ad_astra:blasting/ice_shard_from_blasting_deepslate_ice_shard_ore"),
            new ResourceLocation("ad_astra:blasting/ice_shard_from_blasting_glacio_ice_shard_ore"),
            new ResourceLocation("ad_astra:blasting/ice_shard_from_blasting_mars_ice_shard_ore"),
            new ResourceLocation("ad_astra:blasting/ice_shard_from_blasting_moon_ice_shard_ore"),
            new ResourceLocation("ad_astra:blasting/ostrum_ingot_from_blasting_deepslate_ostrum_ore"),
            new ResourceLocation("ad_astra:blasting/ostrum_ingot_from_blasting_mars_ostrum_ore"),
            new ResourceLocation("ad_astra:blasting/ostrum_ingot_from_blasting_raw_ostrum"),
            new ResourceLocation("ad_astra:cable_duct"),
            new ResourceLocation("ad_astra:calorite_engine"),
            new ResourceLocation("ad_astra:calorite_tank"),
            new ResourceLocation("ad_astra:coal_generator"),
            new ResourceLocation("ad_astra:compressor"),
            new ResourceLocation("ad_astra:cryo_freezer"),
            new ResourceLocation("ad_astra:desh_cable"),
            new ResourceLocation("ad_astra:desh_engine"),
            new ResourceLocation("ad_astra:desh_tank"),
            new ResourceLocation("ad_astra:energizer"),
            new ResourceLocation("ad_astra:engine_frame"),
            new ResourceLocation("ad_astra:etrionic_blast_furnace"),
            new ResourceLocation("ad_astra:fan"),
            new ResourceLocation("ad_astra:fuel_refinery"),
            new ResourceLocation("ad_astra:nasa_workbench"),
            new ResourceLocation("ad_astra:ostrum_engine"),
            new ResourceLocation("ad_astra:ostrum_tank"),
            new ResourceLocation("ad_astra:rocket_fin"),
            new ResourceLocation("ad_astra:rocket_nose_cone"),
            new ResourceLocation("ad_astra:smelting/calorite_ingot_from_smelting_deepslate_calorite_ore"),
            new ResourceLocation("ad_astra:smelting/calorite_ingot_from_smelting_raw_calorite"),
            new ResourceLocation("ad_astra:smelting/calorite_ingot_from_smelting_venus_calorite_ore"),
            new ResourceLocation("ad_astra:smelting/desh_ingot_from_smelting_deepslate_desh_ore"),
            new ResourceLocation("ad_astra:smelting/desh_ingot_from_smelting_moon_desh_ore"),
            new ResourceLocation("ad_astra:smelting/desh_ingot_from_smelting_raw_desh"),
            new ResourceLocation("ad_astra:smelting/ice_shard_from_smelting_deepslate_ice_shard_ore"),
            new ResourceLocation("ad_astra:smelting/ice_shard_from_smelting_glacio_ice_shard_ore"),
            new ResourceLocation("ad_astra:smelting/ice_shard_from_smelting_mars_ice_shard_ore"),
            new ResourceLocation("ad_astra:smelting/ice_shard_from_smelting_moon_ice_shard_ore"),
            new ResourceLocation("ad_astra:smelting/ostrum_ingot_from_smelting_deepslate_ostrum_ore"),
            new ResourceLocation("ad_astra:smelting/ostrum_ingot_from_smelting_mars_ostrum_ore"),
            new ResourceLocation("ad_astra:smelting/ostrum_ingot_from_smelting_raw_ostrum"),
            new ResourceLocation("ad_astra:solar_panel"),
            new ResourceLocation("ad_astra:steel_block"),
            new ResourceLocation("ad_astra:steel_cable"),
            new ResourceLocation("ad_astra:steel_engine"),
            new ResourceLocation("ad_astra:steel_ingot"),
            new ResourceLocation("ad_astra:steel_tank"),
            new ResourceLocation("ad_astra:water_pump"),
            new ResourceLocation("ae2:materials/advancedcard"),
            new ResourceLocation("ae2:materials/annihilationcore"),
            new ResourceLocation("ae2:materials/basiccard"),
            new ResourceLocation("ae2:materials/formationcore"),
            new ResourceLocation("ae2:misc/deconstruction_certus_quartz_block"),
            new ResourceLocation("ae2:misc/fluixpearl"),
            new ResourceLocation("ae2:network/blocks/controller"),
            new ResourceLocation("ae2:network/crafting/cpu_crafting_unit"),
            new ResourceLocation("ae2:network/crafting/patterns_blank"),
            new ResourceLocation("ae2:network/parts/export_bus"),
            new ResourceLocation("ae2:network/parts/import_bus"),
            new ResourceLocation("ae2:network/wireless_part"),
            new ResourceLocation("avaritia:diamond_lattice"),
            new ResourceLocation("avaritia:extreme_crafting_table"),
            new ResourceLocation("expatternprovider:fishbig"),
            new ResourceLocation("expatternprovider:silicon_block"),
            new ResourceLocation("gtceu:centrifuge/rare_earth_separation"),
            new ResourceLocation("gtceu:chemical_reactor/acetic_acid_from_methanol"),
            new ResourceLocation("gtceu:chemical_reactor/calcite_from_quicklime"),
            new ResourceLocation("gtceu:chemical_reactor/calcium_hydroxide"),
            new ResourceLocation("gtceu:chemical_reactor/dimethylchlorosilane_from_chloromethane"),
            new ResourceLocation("gtceu:chemical_reactor/ethylene_from_ethanol"),
            new ResourceLocation("gtceu:chemical_reactor/formic_acid"),
            new ResourceLocation("gtceu:chemical_reactor/stem_cells"),
            new ResourceLocation("gtceu:chemical_reactor/styrene_from_ethylbenzene"),
            new ResourceLocation("gtceu:chemical_reactor/vinyl_chloride_from_ethane"),
            new ResourceLocation("gtceu:cutter/treated_planks"),
            new ResourceLocation("gtceu:cutter/treated_planks_16_water"),
            new ResourceLocation("gtceu:cutter/treated_planks_8_water"),
            new ResourceLocation("gtceu:cutter/treated_planks_distilled_water"),
            new ResourceLocation("gtceu:cutter/treated_planks_water"),
            new ResourceLocation("gtceu:electrolyzer/bone_meal_electrolysis"),
            new ResourceLocation("gtceu:electrolyzer/tungstic_acid_electrolysis"),
            new ResourceLocation("gtceu:extruder/nan_certificate"),
            new ResourceLocation("gtceu:forming_press/credit_cupronickel"),
            new ResourceLocation("gtceu:large_chemical_reactor/calcite_from_quicklime"),
            new ResourceLocation("gtceu:large_chemical_reactor/calcium_hydroxide"),
            new ResourceLocation("gtceu:large_chemical_reactor/dimethylchlorosilane_from_chloromethane"),
            new ResourceLocation("gtceu:large_chemical_reactor/ethylene_from_ethanol"),
            new ResourceLocation("gtceu:large_chemical_reactor/formic_acid"),
            new ResourceLocation("gtceu:large_chemical_reactor/stem_cells"),
            new ResourceLocation("gtceu:large_chemical_reactor/styrene_from_ethylbenzene"),
            new ResourceLocation("gtceu:large_chemical_reactor/vinyl_chloride_from_ethane"),
            new ResourceLocation("gtceu:mixer/rocket_fuel_from_dinitrogen_tetroxide"),
            new ResourceLocation("gtceu:shaped/maintenance_hatch_cleaning"),
            new ResourceLocation("gtceu:shaped/treated_planks_saw"),
            new ResourceLocation("gtceu:shapeless/treated_planks"),
            new ResourceLocation("minecraft:compressed_crafting_table"),
            new ResourceLocation("minecraft:crystal_matrix"),
            new ResourceLocation("minecraft:double_compressed_crafting_table"),
            new ResourceLocation("minecraft:ender_eye"),
            new ResourceLocation("minecraft:netherite_ingot"),
            new ResourceLocation("minecraft:netherite_scrap"),
            new ResourceLocation("minecraft:netherite_scrap_from_blasting"),
            new ResourceLocation("minecraft:neutron"),
            new ResourceLocation("minecraft:neutron_ingot_from_neutron_block"),
            new ResourceLocation("minecraft:neutron_ingot_from_nuggets"),
            new ResourceLocation("minecraft:neutron_nugget"),
            new ResourceLocation("minecraft:neutron_pile"),
            new ResourceLocation("minecraft:neutron_pile_from_ingots"));

    @FunctionalInterface
    interface MachineGroup {

        void collect(Consumer<GTRecipeBuilder> sink);
    }

    static final List<MachineGroup> MACHINES = List.of(
            C2WeatherControlRecipes::register,
            C2BlockConversionRecipes::register,
            C2SlaughterhouseRecipes::register,
            C2SpaceElevatorRecipes::register,
            C2DoorOfCreateRecipes::register,
            C2CreateAggregationRecipes::register,
            C2ElectricBlastFurnaceRecipes::register,
            C2ChemicalBathRecipes::register,
            C2CompressorRecipes::register,
            C2LightningProcessorRecipes::register,
            C2ExtractorRecipes::register,
            C2SpsCraftingRecipes::register,
            C2LavaFurnaceRecipes::register,
            C2DragonEggCopierRecipes::register,
            C2FermenterRecipes::register,
            C2AssemblerRecipes::register,
            C2MaceratorRecipes::register,
            C2ForgeHammerRecipes::register,
            C2AlloySmelterRecipes::register,
            C2MixerRecipes::register,
            C2CircuitAssemblerRecipes::register,
            C2AssemblyLineRecipes::register,
            C2SuprachronalAssemblyLineRecipes::register,
            C2LargeRecyclerRecipes::register,
            C2PackerRecipes::register,
            C2MassFabricatorRecipes::register,
            C2FormingPressRecipes::register,
            C2PolarizerRecipes::register,
            C2ChemicalReactorRecipes::register,
            C2AssemblerModuleRecipes::register,
            C2MagicManufacturerRecipes::register,
            C2DecayHastenerRecipes::register,
            C2CannerRecipes::register,
            C2BedrockDrillingRigRecipes::register,
            C2VacuumFreezerRecipes::register,
            C2MatterFabricatorRecipes::register,
            C2CentrifugeRecipes::register,
            C2FluidSolidifierRecipes::register,
            C2PrecisionAssemblerRecipes::register,
            C2DimensionallyTranscendentPlasmaForgeRecipes::register,
            C2StellarForgeRecipes::register,
            C2AnnihilateGeneratorRecipes::register,
            C2FusionReactorRecipes::register,
            C2LargeChemicalReactorRecipes::register,
            C2DistilleryRecipes::register,
            C2ArcFurnaceRecipes::register,
            C2DehydratorRecipes::register,
            C2DissolutionTreatmentRecipes::register,
            C2DigestionTreatmentRecipes::register,
            C2RareEarthCentrifugalRecipes::register,
            C2FluidHeaterRecipes::register,
            C2OreWasherRecipes::register,
            C2IncubatorRecipes::register,
            C2QftRecipes::register,
            C2DistillationTowerRecipes::register,
            C2CrackerRecipes::register,
            C2ElectrolyzerRecipes::register,
            C2PyrolyseOvenRecipes::register,
            C2BreweryRecipes::register,
            C2AutoclaveRecipes::register,
            C2LaserEngraverRecipes::register,
            C2PlasmaCondenserRecipes::register,
            C2LatheRecipes::register,
            C2CutterRecipes::register,
            C2WorldDataScannerRecipes::register,
            C2VoidFluidDrillingRigRecipes::register,
            C2VoidMinerRecipes::register,
            C2LargeVoidMinerRecipes::register,
            C2RandomOreRecipes::register,
            C2MinerModuleRecipes::register,
            C2DrillingModuleRecipes::register,
            C2GreenhouseRecipes::register,
            C2SuperParticleColliderRecipes::register,
            C2ElectromagneticSeparatorRecipes::register,
            C2CircuitAssemblyLineRecipes::register,
            C2SpaceProbeSurfaceReceptionRecipes::register,
            C2FishingGroundRecipes::register,
            C2GasCollectorRecipes::register,
            C2CosmosSimulationRecipes::register,
            C2PcbFactoryRecipes::register,
            C2LargeGasCollectorRecipes::register,
            C2PrecisionLaserEngraverRecipes::register,
            C2DimensionalFocusEngravingArrayRecipes::register,
            C2DimensionallyTranscendentMixerRecipes::register,
            C2NeutronCompressorRecipes::register,
            C2GravitationShockburstRecipes::register,
            C2UltimateMaterialForgeRecipes::register,
            C2ImplosionCompressorRecipes::register,
            C2ElectricImplosionCompressorRecipes::register,
            C2DysonSphereRecipes::register,
            C2PetrochemicalPlantRecipes::register,
            C2EvaporationRecipes::register,
            C2AggregationDeviceRecipes::register,
            C2NanoForgeRecipes::register,
            C2DistortRecipes::register,
            C2NeutronActivatorRecipes::register,
            C2PlasmaGeneratorRecipes::register,
            C2HeatExchangerRecipes::register,
            C2FissionReactorRecipes::register,
            C2FuelRefiningRecipes::register,
            C2AtomicEnergyExcitationRecipes::register,
            C2ComponentAssemblyLineRecipes::register,
            C2IsaMillRecipes::register,
            C2FlotatingBeneficiationRecipes::register,
            C2AlloyBlastSmelterRecipes::register,
            C2VacuumDryingRecipes::register,
            C2ExtruderRecipes::register,
            C2RocketEngineRecipes::register,
            C2DesulfurizerRecipes::register,
            C2FragmentWorldCollectionRecipes::register);

    static void registerCrafting(Map<ResourceLocation, JsonElement> recipes) {
        crafting1(recipes);
        crafting2(recipes);
        crafting3(recipes);
        crafting4(recipes);
        crafting5(recipes);
        crafting6(recipes);
    }

    private static void crafting1(Map<ResourceLocation, JsonElement> recipes) {
        crafting(recipes, "minecraft:kjs/warped_ender_pearl",
                object("type", "minecraft:crafting_shaped", "result", object("item", "kubejs:warped_ender_pearl", "count", 1), "pattern",
                        array("ABA", "BDB", "ABA"), "key", object("A", object("item", "minecraft:bone_meal"), "B", object("item", "minecraft:blaze_powder"),
                                "D", object("item", "minecraft:ender_pearl"))));
        crafting(recipes, "minecraft:kjs/command_wand",
                object("type", "minecraft:crafting_shaped", "result", object("item", "kubejs:command_wand", "count", 1), "pattern",
                        array("  A", " B ", "B  "), "key", object("A", object("item", "kubejs:command_block_core"), "B",
                                object("item", "gtceu:eternity_rod"))));
        crafting(recipes, "minecraft:kjs/time_twister_wireless",
                object("type", "minecraft:crafting_shaped", "result", object("item", "kubejs:time_twister_wireless", "count", 1), "pattern",
                        array("CDC", "BAB", "CDC"), "key", object("A", object("item", "kubejs:time_twister"), "D",
                                object("item", "gtmthings:wireless_energy_monitor"), "C", object("item", "gtmthings:lv_wireless_energy_receive_cover"), "B",
                                object("item", "minecraft:clock"))));
        crafting(recipes, "minecraft:kjs/avaritia_extreme_crafting_table",
                object("type", "minecraft:crafting_shaped", "result", object("item", "avaritia:extreme_crafting_table", "count", 1), "pattern",
                        array("ABA", "BCB", "ABA"), "key", object("A", object("item", "gtceu:exquisite_lapis_gem"), "B",
                                object("item", "avaritia:crystal_matrix"), "C", object("item", "avaritia:double_compressed_crafting_table"))));
        crafting(recipes, "minecraft:kjs/sculk_sensor",
                object("type", "minecraft:crafting_shaped", "result", object("item", "minecraft:sculk_sensor", "count", 1), "pattern",
                        array("ABA", "CDC", "ABA"), "key", object("A", object("item", "minecraft:echo_shard"), "B", object("item", "gtceu:echo_shard_dust"),
                                "C", object("item", "minecraft:note_block"), "D", object("item", "minecraft:comparator"))));
        crafting(recipes, "minecraft:kjs/sculk_shrieker",
                object("type", "minecraft:crafting_shaped", "result", object("item", "minecraft:sculk_shrieker", "count", 1), "pattern",
                        array("ABA", "BDB", "ABA"), "key", object("A", object("item", "kubejs:echobone"), "B", object("item", "gtceu:echo_shard_rod"), "D",
                                object("item", "minecraft:sculk_sensor"))));
        crafting(recipes, "minecraft:kjs/gtlcore_cfg_copy",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:cfg_copy", "count", 1), "ingredients",
                        array(object("item", "minecraft:writable_book"))));
        crafting(recipes, "minecraft:kjs/gtceu_advanced_multi_smelter",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtceu:advanced_multi_smelter", "count", 1), "ingredients",
                        array(object("item", "gtceu:multi_smelter"))));
        crafting(recipes, "minecraft:kjs/gtceu_suprachronal_assembly_line_module",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtceu:suprachronal_assembly_line_module", "count", 1),
                        "ingredients", array(object("item", "gtceu:suprachronal_assembly_line"))));
        crafting(recipes, "minecraft:kjs/gtceu_suprachronal_assembly_line",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtceu:suprachronal_assembly_line", "count", 1),
                        "ingredients", array(object("item", "gtceu:suprachronal_assembly_line_module"))));
        crafting(recipes, "minecraft:kjs/gtceu_spacetime_small_fluid_pipe",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtceu:spacetime_small_fluid_pipe", "count", 1),
                        "ingredients", array(object("item", "gtceu:spacetime_tiny_fluid_pipe"), object("item", "gtceu:spacetime_tiny_fluid_pipe"))));
        crafting(recipes, "minecraft:kjs/gtceu_spacetime_normal_fluid_pipe",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtceu:spacetime_normal_fluid_pipe", "count", 1),
                        "ingredients", array(object("item", "gtceu:spacetime_small_fluid_pipe"), object("item", "gtceu:spacetime_small_fluid_pipe"))));
        crafting(recipes, "minecraft:kjs/gtceu_spacetime_quadruple_fluid_pipe",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtceu:spacetime_quadruple_fluid_pipe", "count", 1),
                        "ingredients", array(object("item", "gtceu:spacetime_small_fluid_pipe"), object("item", "gtceu:spacetime_small_fluid_pipe"),
                                object("item", "gtceu:spacetime_small_fluid_pipe"), object("item", "gtceu:spacetime_small_fluid_pipe"))));
        crafting(recipes, "minecraft:kjs/gtceu_spacetime_nonuple_fluid_pipe",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtceu:spacetime_nonuple_fluid_pipe", "count", 1),
                        "ingredients", array(object("item", "gtceu:spacetime_small_fluid_pipe"), object("item", "gtceu:spacetime_small_fluid_pipe"),
                                object("item", "gtceu:spacetime_small_fluid_pipe"), object("item", "gtceu:spacetime_small_fluid_pipe"),
                                object("item", "gtceu:spacetime_small_fluid_pipe"), object("item", "gtceu:spacetime_small_fluid_pipe"),
                                object("item", "gtceu:spacetime_small_fluid_pipe"), object("item", "gtceu:spacetime_small_fluid_pipe"),
                                object("item", "gtceu:spacetime_small_fluid_pipe"))));
        crafting(recipes, "minecraft:kjs/gtceu_spacetime_large_fluid_pipe",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtceu:spacetime_large_fluid_pipe", "count", 1),
                        "ingredients", array(object("item", "gtceu:spacetime_normal_fluid_pipe"), object("item", "gtceu:spacetime_normal_fluid_pipe"))));
        crafting(recipes, "minecraft:kjs/gtceu_spacetime_huge_fluid_pipe",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtceu:spacetime_huge_fluid_pipe", "count", 1),
                        "ingredients", array(object("item", "gtceu:spacetime_large_fluid_pipe"), object("item", "gtceu:spacetime_large_fluid_pipe"))));
        crafting(recipes, "minecraft:kjs/gtlcore_primitive_robot_arm",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtlcore:primitive_robot_arm", "count", 64), "pattern",
                        array("AAA", "BEB", "CDE"), "key", object("A", object("item", "gtceu:potin_tiny_fluid_pipe"), "B",
                                object("item", "gtceu:bronze_gear"), "C", object("item", "kubejs:precision_steam_mechanism"), "D",
                                object("tag", "gtceu:circuits/ulv"), "E", object("item", "gtceu:bronze_rod"))));
        crafting(recipes, "minecraft:kjs/gtlcore_primitive_fluid_regulator",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtlcore:primitive_fluid_regulator", "count", 64), "pattern",
                        array("BAE", "DFA", "ECB"), "key", object("A", object("item", "gtceu:potin_tiny_fluid_pipe"), "B",
                                object("item", "gtceu:bronze_rotor"), "C", object("item", "kubejs:precision_steam_mechanism"), "D",
                                object("tag", "gtceu:circuits/ulv"), "E", object("item", "gtceu:bronze_bolt"), "F",
                                object("item", "gtceu:copper_normal_fluid_pipe"))));
        crafting(recipes, "minecraft:kjs/gtmthings_creative_laser_hatch",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtmthings:creative_laser_hatch", "count", 1), "pattern",
                        array("ABA", "BCB", "ABA"), "key", object("A", object("item", "minecraft:chain_command_block"), "B",
                                object("item", "kubejs:chaotic_energy_core"), "C", object("item", "gtmthings:max_4194304a_wireless_laser_target_hatch"))));
        crafting(recipes, "minecraft:kjs/gtmthings_creative_energy_hatch",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtmthings:creative_energy_hatch", "count", 1), "pattern",
                        array("ABA", "BCB", "ABA"), "key", object("A", object("item", "minecraft:chain_command_block"), "B",
                                object("item", "kubejs:chaotic_energy_core"), "C", object("item", "gtmthings:max_64a_wireless_energy_input_hatch"))));
        crafting(recipes, "minecraft:kjs/gtceu_large_steam_input_hatch",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:large_steam_input_hatch", "count", 1), "pattern",
                        array("ACA", "BDB", "ACA"), "key", object("A", object("item", "kubejs:precision_steam_mechanism"), "B",
                                object("item", "gtceu:stainless_steel_tiny_fluid_pipe"), "C", object("item", "gtceu:iron_rotor"), "D",
                                object("item", "gtceu:steam_input_hatch"))));
        crafting(recipes, "minecraft:kjs/reactor_core",
                object("type", "minecraft:crafting_shaped", "result", object("item", "kubejs:reactor_core", "count", 1), "pattern",
                        array("ACA", "CDC", "ACA"), "key", object("A", object("item", "gtceu:steel_plate"), "C", object("item", "gtceu:gold_plate"), "D",
                                object("item", "gtceu:pulsating_alloy_block"))));
        crafting(recipes, "minecraft:kjs/heart_of_the_sea",
                object("type", "minecraft:crafting_shaped", "result", object("item", "minecraft:heart_of_the_sea", "count", 1), "pattern",
                        array("ACA", "CDC", "ACA"), "key", object("A", object("item", "gtceu:quantum_star"), "C", object("item", "kubejs:glacio_spirit"),
                                "D", object("item", "kubejs:pellet_antimatter"))));
        crafting(recipes, "minecraft:kjs/gtceu_large_rock_crusher",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:large_rock_crusher", "count", 1), "pattern",
                        array("ABA", "CDC", "ABA"), "key", object("A", object("item", "gtceu:iv_electric_piston"), "B", object("tag", "gtceu:circuits/iv"),
                                "C", object("item", "gtceu:platinum_double_cable"), "D", object("item", "gtceu:iv_rock_crusher"))));
        crafting(recipes, "minecraft:kjs/gtceu_incubator",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:incubator", "count", 1), "pattern",
                        array("ABA", "CDC", "ABA"), "key", object("A", object("item", "gtceu:plascrete"), "B", object("item", "gtceu:hv_field_generator"),
                                "C", object("item", "gtceu:filter_casing"), "D", object("item", "gtceu:greenhouse"))));
        crafting(recipes, "minecraft:kjs/gtceu_block_conversion_room",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:block_conversion_room", "count", 1), "pattern",
                        array("ABA", "BDB", "ABA"), "key", object("A", object("item", "gtceu:quantum_eye"), "B", object("item", "gtceu:lv_field_generator"),
                                "D", object("item", "minecraft:netherite_block"))));
        crafting(recipes, "minecraft:kjs/gtceu_lava_furnace",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:lava_furnace", "count", 1), "pattern",
                        array("ABA", "CDC", "ABA"), "key", object("A", object("item", "gtceu:double_copper_plate"), "B",
                                object("item", "gtceu:double_wrought_iron_plate"), "C", object("item", "gtceu:tin_hex_cable"), "D",
                                object("item", "gtceu:steam_oven"))));
        crafting(recipes, "minecraft:kjs/gtceu_mega_alloy_blast_smelter",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:mega_alloy_blast_smelter", "count", 1), "pattern",
                        array("AFA", "CDC", "EBE"), "key", object("A", object("item", "gtceu:naquadah_alloy_spring"), "B",
                                object("item", "gtceu:enriched_naquadah_trinium_europium_duranide_hex_wire"), "C", object("item", "gtceu:zpm_field_generator"), "D",
                                object("item", "gtceu:alloy_blast_smelter"), "E", object("item", "gtceu:dense_darmstadtium_plate"), "F",
                                object("item", "gtceu:zpm_alloy_smelter"))));
        crafting(recipes, "minecraft:kjs/gtceu_mv_solar_panel",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:mv_solar_panel", "count", 1), "pattern",
                        array("ABA", "CDC", "E E"), "key", object("A", object("item", "gtceu:neutronium_wafer"), "B",
                                object("item", "gtceu:laminated_glass"), "C", object("tag", "gtceu:circuits/uv"), "D",
                                object("item", "gtceu:mithril_quadruple_wire"), "E", object("item", "gtceu:double_indium_gallium_phosphide_plate"))));
        crafting(recipes, "minecraft:kjs/gtceu_hv_solar_panel",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:hv_solar_panel", "count", 1), "pattern",
                        array("ABA", "CDC", "E E"), "key", object("A", object("item", "kubejs:rutherfordium_neutronium_wafer"), "B",
                                object("item", "gtceu:laminated_glass"), "C", object("tag", "gtceu:circuits/uev"), "D", object("item", "gtceu:mithril_hex_wire"),
                                "E", object("item", "gtceu:double_germaniumtungstennitride_plate"))));
        crafting(recipes, "minecraft:kjs/gtceu_ev_solar_panel",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:ev_solar_panel", "count", 1), "pattern",
                        array("ABA", "CDC", "E E"), "key", object("A", object("item", "kubejs:taranium_wafer"), "B",
                                object("item", "gtceu:laminated_glass"), "C", object("tag", "gtceu:circuits/uxv"), "D",
                                object("item", "gtceu:taranium_quadruple_wire"), "E", object("item", "gtceu:double_uruium_plate"))));
        crafting(recipes, "minecraft:kjs/gtceu_iv_solar_panel",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:iv_solar_panel", "count", 1), "pattern",
                        array("ABA", "CDC", "E E"), "key", object("A", object("item", "kubejs:pm_wafer"), "B", object("item", "gtceu:fusion_glass"), "C",
                                object("tag", "gtceu:circuits/max"), "D", object("item", "gtceu:taranium_hex_wire"), "E",
                                object("item", "gtceu:double_oganesson_plate"))));
        crafting(recipes, "minecraft:kjs/gtceu_max_neutron_compressor",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:max_neutron_compressor", "count", 1), "pattern",
                        array("ECE", "DAD", "BCB"), "key", object("A", object("item", "gtceu:max_machine_hull"), "B",
                                object("item", "gtceu:cosmicneutronium_single_cable"), "C", object("tag", "gtceu:circuits/max"), "D",
                                object("item", "gtlcore:max_electric_piston"), "E", object("item", "gtlcore:max_electric_pump"))));
        crafting(recipes, "minecraft:kjs/gtceu_uhv_parallel_hatch",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:uhv_parallel_hatch", "count", 1), "pattern",
                        array("DCE", "CAC", "BCB"), "key", object("A", object("item", "gtceu:uhv_machine_hull"), "B",
                                object("item", "gtceu:europium_double_cable"), "C", object("tag", "gtceu:circuits/uev"), "D", object("item", "gtceu:uhv_sensor"),
                                "E", object("item", "gtceu:uhv_emitter"))));
        crafting(recipes, "minecraft:kjs/gtceu_uev_parallel_hatch",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:uev_parallel_hatch", "count", 1), "pattern",
                        array("DCE", "CAC", "BCB"), "key", object("A", object("item", "gtceu:uev_machine_hull"), "B",
                                object("item", "gtceu:mithril_double_cable"), "C", object("tag", "gtceu:circuits/uiv"), "D", object("item", "gtceu:uev_sensor"),
                                "E", object("item", "gtceu:uev_emitter"))));
    }

    private static void crafting2(Map<ResourceLocation, JsonElement> recipes) {
        crafting(recipes, "minecraft:kjs/gtceu_uiv_parallel_hatch",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:uiv_parallel_hatch", "count", 1), "pattern",
                        array("DCE", "CAC", "BCB"), "key", object("A", object("item", "gtceu:uiv_machine_hull"), "B",
                                object("item", "gtceu:neutronium_double_cable"), "C", object("tag", "gtceu:circuits/uxv"), "D", object("item", "gtceu:uiv_sensor"),
                                "E", object("item", "gtceu:uiv_emitter"))));
        crafting(recipes, "minecraft:kjs/gtceu_uxv_parallel_hatch",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:uxv_parallel_hatch", "count", 1), "pattern",
                        array("DCE", "CAC", "BCB"), "key", object("A", object("item", "gtceu:uxv_machine_hull"), "B",
                                object("item", "gtceu:taranium_double_cable"), "C", object("tag", "gtceu:circuits/opv"), "D", object("item", "gtceu:uxv_sensor"),
                                "E", object("item", "gtceu:uxv_emitter"))));
        crafting(recipes, "minecraft:kjs/gtceu_opv_parallel_hatch",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:opv_parallel_hatch", "count", 1), "pattern",
                        array("DCE", "CAC", "BCB"), "key", object("A", object("item", "gtceu:opv_machine_hull"), "B",
                                object("item", "gtceu:crystalmatrix_double_cable"), "C", object("tag", "gtceu:circuits/max"), "D",
                                object("item", "gtceu:opv_sensor"), "E", object("item", "gtceu:opv_emitter"))));
        crafting(recipes, "minecraft:kjs/gtceu_max_parallel_hatch",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:max_parallel_hatch", "count", 1), "pattern",
                        array("DCE", "CAC", "BCB"), "key", object("A", object("item", "gtceu:max_machine_hull"), "B",
                                object("item", "gtceu:cosmicneutronium_double_cable"), "C", object("item", "kubejs:suprachronal_max"), "D",
                                object("item", "gtlcore:max_sensor"), "E", object("item", "gtlcore:max_emitter"))));
        crafting(recipes, "minecraft:kjs/gtceu_sterile_cleaning_maintenance_hatch",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:sterile_cleaning_maintenance_hatch", "count", 1),
                        "pattern", array("DED", "CAC", "DED"), "key",
                        object("A", object("item", "gtceu:zpm_machine_hull"), "C", object("item", "gtceu:zpm_robot_arm"), "D",
                                object("item", "gtceu:sterilizing_filter_casing"), "E", object("item", "gtceu:cleaning_maintenance_hatch"))));
        crafting(recipes, "minecraft:kjs/gtceu_cleaning_maintenance_hatch",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:cleaning_maintenance_hatch", "count", 1), "pattern",
                        array("DED", "CAC", "DED"), "key", object("A", object("item", "gtceu:hv_machine_hull"), "C", object("item", "gtceu:hv_emitter"),
                                "D", object("item", "gtceu:filter_casing"), "E", object("item", "gtceu:auto_maintenance_hatch"))));
        crafting(recipes, "minecraft:kjs/gtceu_law_cleaning_maintenance_hatch",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:law_cleaning_maintenance_hatch", "count", 1), "pattern",
                        array("DED", "CAC", "DED"), "key", object("A", object("item", "gtceu:uev_machine_hull"), "C", object("item", "gtceu:uev_robot_arm"),
                                "D", object("item", "gtlcore:law_filter_casing"), "E", object("item", "gtceu:sterile_cleaning_maintenance_hatch"))));
        crafting(recipes, "minecraft:kjs/gtceu_cleaning_configuration_maintenance_hatch",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:cleaning_configuration_maintenance_hatch", "count", 1),
                        "pattern", array("DCD", "CAC", "DCD"), "key",
                        object("A", object("item", "gtceu:auto_configuration_maintenance_hatch"), "C", object("tag", "gtceu:circuits/luv"), "D",
                                object("item", "gtceu:cleaning_maintenance_hatch"))));
        crafting(recipes, "minecraft:kjs/gtceu_sterile_configuration_cleaning_maintenance_hatch",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "gtceu:sterile_configuration_cleaning_maintenance_hatch", "count", 1), "pattern", array("DCD", "BAB", "DCD"), "key",
                        object("A", object("item", "gtceu:uhv_machine_hull"), "B", object("item", "gtceu:uhv_field_generator"), "C",
                                object("item", "gtceu:cleaning_configuration_maintenance_hatch"), "D", object("item", "gtceu:sterile_cleaning_maintenance_hatch"))));
        crafting(recipes, "minecraft:kjs/gtceu_law_configuration_cleaning_maintenance_hatch",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "gtceu:law_configuration_cleaning_maintenance_hatch", "count", 1), "pattern", array("DCD", "BAB", "DCD"), "key",
                        object("A", object("item", "gtceu:uxv_machine_hull"), "B", object("item", "gtceu:uxv_field_generator"), "C",
                                object("item", "gtceu:sterile_configuration_cleaning_maintenance_hatch"), "D",
                                object("item", "gtceu:law_cleaning_maintenance_hatch"))));
        crafting(recipes, "minecraft:kjs/gtceu_dragon_egg_copier",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:dragon_egg_copier", "count", 1), "pattern",
                        array("DED", "CAC", "DED"), "key", object("A", object("item", "minecraft:dragon_egg"), "C", object("item", "gtceu:uxv_robot_arm"),
                                "D", object("item", "gtlcore:dragon_strength_tritanium_casing"), "E", object("item", "gtceu:uxv_field_generator"))));
        crafting(recipes, "minecraft:kjs/gtceu_blaze_blast_furnace",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:blaze_blast_furnace", "count", 1), "pattern",
                        array("DCD", "CAC", "DCD"), "key", object("A", object("item", "gtceu:electric_blast_furnace"), "C",
                                object("item", "gtceu:iv_field_generator"), "D", object("item", "gtlcore:blaze_blast_furnace_casing"))));
        crafting(recipes, "minecraft:kjs/gtceu_large_cracker",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:large_cracker", "count", 1), "pattern",
                        array("DCD", "BAB", "DCD"), "key", object("A", object("item", "gtceu:cracker"), "B", object("item", "gtceu:naquadah_spring"), "C",
                                object("tag", "gtceu:circuits/uv"), "D", object("item", "gtceu:luv_field_generator"))));
        crafting(recipes, "minecraft:kjs/gtceu_large_greenhouse",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:large_greenhouse", "count", 1), "pattern",
                        array("DCD", "BAB", "DCD"), "key", object("A", object("item", "gtceu:greenhouse"), "B", object("item", "gtceu:ev_sensor"), "C",
                                object("tag", "gtceu:circuits/luv"), "D", object("item", "gtceu:ev_field_generator"))));
        crafting(recipes, "minecraft:kjs/gtlcore_law_filter_casing",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtlcore:law_filter_casing", "count", 1), "pattern",
                        array("BCB", "DAD", "BCB"), "key", object("A", object("item", "gtceu:mithril_frame"), "B", object("item", "gtceu:uev_emitter"), "C",
                                object("item", "gtceu:sterilizing_filter_casing"), "D", object("item", "gtceu:uev_muffler_hatch"))));
        crafting(recipes, "minecraft:kjs/gtceu_cold_ice_freezer",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:cold_ice_freezer", "count", 1), "pattern",
                        array("BCB", "CAC", "BCB"), "key", object("A", object("item", "gtceu:vacuum_freezer"), "B",
                                object("item", "gtlcore:cold_ice_casing"), "C", object("item", "gtceu:iv_emitter"))));
        crafting(recipes, "minecraft:kjs/gtceu_gravitation_shockburst",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:gravitation_shockburst", "count", 1), "pattern",
                        array("BCB", "CAC", "BCB"), "key", object("A", object("item", "kubejs:create_ultimate_battery"), "B",
                                object("item", "gtlcore:create_casing"), "C", object("item", "kubejs:suprachronal_mainframe_complex"))));
        crafting(recipes, "minecraft:kjs/gtceu_creative_data_access_hatch",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:creative_data_access_hatch", "count", 1), "pattern",
                        array("BCB", "CAC", "BCB"), "key", object("A", object("item", "gtceu:advanced_data_access_hatch"), "B",
                                object("item", "gtceu:double_chaos_plate"), "C", object("item", "minecraft:repeating_command_block"))));
        crafting(recipes, "minecraft:kjs/gtlcore_multi_functional_casing",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtlcore:multi_functional_casing", "count", 2), "pattern",
                        array("BCB", "DAD", "BCB"), "key", object("A", object("item", "gtceu:solid_machine_casing"), "B",
                                object("item", "gtceu:double_aluminium_plate"), "C", object("item", "gtceu:mv_electric_motor"), "D",
                                object("item", "gtceu:mv_electric_piston"))));
        crafting(recipes, "minecraft:kjs/gtceu_processing_plant",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:processing_plant", "count", 1), "pattern",
                        array("BCB", "DAD", "BEB"), "key", object("A", object("item", "gtlcore:multi_functional_casing"), "B",
                                object("item", "gtceu:aluminium_foil"), "C", object("item", "gtceu:mv_conveyor_module"), "D", object("item", "gtceu:mv_robot_arm"),
                                "E", object("item", "gtceu:mv_fluid_regulator"))));
        crafting(recipes, "minecraft:kjs/gtceu_steam_piston_hammer",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:steam_piston_hammer", "count", 1), "pattern",
                        array("BCB", "DAD", "BEB"), "key", object("A", object("item", "gtceu:lp_steam_forge_hammer"), "B",
                                object("item", "gtceu:bronze_plate"), "C", object("item", "gtceu:wrought_iron_ring"), "D", object("item", "gtceu:iron_spring"), "E",
                                object("item", "gtceu:double_wrought_iron_plate"))));
        crafting(recipes, "minecraft:kjs/gtceu_steam_pressor",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:steam_pressor", "count", 1), "pattern",
                        array("BCB", "DAD", "BEB"), "key", object("A", object("item", "gtceu:lp_steam_compressor"), "B",
                                object("item", "gtceu:bronze_plate"), "C", object("item", "gtceu:small_bronze_gear"), "D",
                                object("item", "gtceu:small_iron_spring"), "E", object("item", "gtceu:wrought_iron_gear"))));
        crafting(recipes, "minecraft:kjs/gtceu_steam_foundry",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:steam_foundry", "count", 1), "pattern",
                        array("BCB", "DAD", "BCB"), "key", object("A", object("item", "gtceu:lp_steam_alloy_smelter"), "B",
                                object("item", "gtceu:bronze_plate"), "C", object("item", "gtceu:potin_plate"), "D", object("item", "gtceu:long_tin_alloy_rod"))));
        crafting(recipes, "minecraft:kjs/gtceu_assemble_plant",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:assemble_plant", "count", 1), "pattern",
                        array("BCB", "DAF", "BEB"), "key", object("A", object("item", "gtlcore:multi_functional_casing"), "B",
                                object("item", "gtceu:aluminium_foil"), "C", object("item", "gtceu:mv_conveyor_module"), "D", object("item", "gtceu:mv_sensor"),
                                "E", object("item", "gtceu:mv_fluid_regulator"), "F", object("item", "gtceu:mv_emitter"))));
        crafting(recipes, "minecraft:kjs/gtceu_separated_plant",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:separated_plant", "count", 1), "pattern",
                        array("BCB", "DAF", "BEB"), "key", object("A", object("item", "gtlcore:multi_functional_casing"), "B",
                                object("item", "gtceu:aluminium_foil"), "C", object("item", "gtceu:mv_conveyor_module"), "D",
                                object("item", "gtceu:mv_electric_motor"), "E", object("item", "gtceu:mv_fluid_regulator"), "F",
                                object("item", "gtceu:mv_electric_pump"))));
        crafting(recipes, "minecraft:kjs/gtceu_mixed_plant",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:mixed_plant", "count", 1), "pattern",
                        array("BCB", "DAF", "BEB"), "key", object("A", object("item", "gtlcore:multi_functional_casing"), "B",
                                object("item", "gtceu:aluminium_foil"), "C", object("item", "gtceu:mv_conveyor_module"), "D",
                                object("item", "gtceu:mv_electric_piston"), "E", object("item", "gtceu:mv_fluid_regulator"), "F",
                                object("item", "gtceu:mv_electric_motor"))));
        crafting(recipes, "minecraft:kjs/gtceu_ev_rocket_engine",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:ev_rocket_engine", "count", 1), "pattern",
                        array("BCB", "DAD", "WEW"), "key", object("A", object("item", "gtceu:ev_machine_hull"), "B", object("item", "gtceu:lead_rotor"),
                                "C", object("tag", "gtceu:circuits/ev"), "D", object("item", "gtceu:ev_electric_motor"), "E",
                                object("item", "gtceu:ev_electric_pump"), "W", object("item", "gtceu:steel_double_cable"))));
        crafting(recipes, "minecraft:kjs/gtceu_iv_rocket_engine",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:iv_rocket_engine", "count", 1), "pattern",
                        array("BCB", "DAD", "WEW"), "key", object("A", object("item", "gtceu:iv_machine_hull"), "B", object("item", "gtceu:chromium_rotor"),
                                "C", object("tag", "gtceu:circuits/iv"), "D", object("item", "gtceu:iv_electric_motor"), "E",
                                object("item", "gtceu:iv_electric_pump"), "W", object("item", "gtceu:tungsten_steel_double_cable"))));
        crafting(recipes, "minecraft:kjs/gtceu_luv_rocket_engine",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:luv_rocket_engine", "count", 1), "pattern",
                        array("BCB", "DAD", "WEW"), "key", object("A", object("item", "gtceu:luv_machine_hull"), "B",
                                object("item", "gtceu:rhodium_plated_palladium_rotor"), "C", object("tag", "gtceu:circuits/luv"), "D",
                                object("item", "gtceu:luv_electric_motor"), "E", object("item", "gtceu:luv_electric_pump"), "W",
                                object("item", "gtceu:osmium_double_cable"))));
        crafting(recipes, "minecraft:kjs/gtceu_rocket_large_turbine",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:rocket_large_turbine", "count", 1), "pattern",
                        array("BCB", "DAD", "WPW"), "key", object("A", object("item", "gtceu:ev_rocket_engine"), "W",
                                object("item", "gtceu:black_steel_double_cable"), "C", object("tag", "gtceu:circuits/iv"), "D",
                                object("item", "gtceu:ev_electric_motor"), "B", object("item", "gtceu:ev_electric_piston"), "P",
                                object("item", "gtceu:dense_obsidian_plate"))));
        crafting(recipes, "minecraft:kjs/gtceu_iv_naquadah_reactor",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:iv_naquadah_reactor", "count", 1), "pattern",
                        array("BCB", "DAD", "WCW"), "key", object("A", object("item", "gtceu:iv_machine_hull"), "B", object("item", "gtceu:naquadah_rod"),
                                "C", object("tag", "gtceu:circuits/iv"), "D", object("item", "gtceu:iv_field_generator"), "W",
                                object("item", "gtceu:tungsten_quadruple_cable"))));
        crafting(recipes, "minecraft:kjs/gtceu_luv_naquadah_reactor",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:luv_naquadah_reactor", "count", 1), "pattern",
                        array("BCB", "DAD", "WCW"), "key", object("A", object("item", "gtceu:luv_machine_hull"), "B",
                                object("item", "gtceu:enriched_naquadah_rod"), "C", object("tag", "gtceu:circuits/luv"), "D",
                                object("item", "gtceu:luv_field_generator"), "W", object("item", "gtceu:niobium_nitride_quadruple_cable"))));
        crafting(recipes, "minecraft:kjs/gtceu_zpm_naquadah_reactor",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:zpm_naquadah_reactor", "count", 1), "pattern",
                        array("BCB", "DAD", "WCW"), "key", object("A", object("item", "gtceu:zpm_machine_hull"), "B", object("item", "gtceu:naquadria_rod"),
                                "C", object("tag", "gtceu:circuits/zpm"), "D", object("item", "gtceu:zpm_field_generator"), "W",
                                object("item", "gtceu:naquadah_quadruple_cable"))));
        crafting(recipes, "minecraft:kjs/gtceu_large_steam_macerator",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:large_steam_macerator", "count", 1), "pattern",
                        array("BCB", "DAD", "BCB"), "key", object("A", object("item", "gtceu:steam_grinder"), "B", object("item", "gtceu:bronze_block"),
                                "C", object("item", "gtceu:diamond_grinding_head"), "D", object("item", "kubejs:precision_steam_mechanism"))));
        crafting(recipes, "minecraft:kjs/gtceu_large_steam_centrifuge",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:large_steam_centrifuge", "count", 1), "pattern",
                        array("BCB", "DAD", "BCB"), "key", object("A", object("item", "gtceu:bronze_gearbox"), "B", object("item", "gtceu:bronze_block"),
                                "C", object("item", "kubejs:precision_steam_mechanism"), "D", object("item", "gtceu:small_iron_gear"))));
    }

    private static void crafting3(Map<ResourceLocation, JsonElement> recipes) {
        crafting(recipes, "minecraft:kjs/gtceu_large_steam_bath",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:large_steam_bath", "count", 1), "pattern",
                        array("ECE", "DAD", "BCB"), "key", object("A", object("item", "gtceu:steam_bath"), "B", object("item", "gtceu:bronze_block"), "C",
                                object("item", "kubejs:precision_steam_mechanism"), "D", object("item", "gtceu:stone_gear"), "E",
                                object("item", "gtceu:steel_foil"))));
        crafting(recipes, "minecraft:kjs/gtceu_large_steam_circuit_assembler",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:large_steam_circuit_assembler", "count", 1), "pattern",
                        array("BCB", "DAD", "BCB"), "key", object("A", object("item", "ae2:molecular_assembler"), "B", object("item", "gtceu:bronze_plate"),
                                "C", object("item", "minecraft:comparator"), "D", object("tag", "gtceu:circuits/ulv"))));
        crafting(recipes, "minecraft:kjs/gtceu_large_steam_mixer",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:large_steam_mixer", "count", 1), "pattern",
                        array("BCB", "DAD", "BCB"), "key", object("A", object("item", "gtceu:steam_mixer"), "B", object("item", "gtceu:bronze_plate"), "C",
                                object("item", "kubejs:precision_steam_mechanism"), "D", object("item", "gtceu:copper_huge_fluid_pipe"))));
        crafting(recipes, "minecraft:kjs/gtceu_large_steam_thermal_centrifuge",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:large_steam_thermal_centrifuge", "count", 1), "pattern",
                        array("BCB", "DAD", "BCB"), "key", object("A", object("item", "gtceu:bronze_pipe_casing"), "B",
                                object("item", "gtceu:bronze_plate"), "C", object("item", "kubejs:precision_steam_mechanism"), "D",
                                object("item", "gtceu:long_copper_rod"))));
        crafting(recipes, "minecraft:kjs/gtceu_large_steam_ore_washer",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:large_steam_ore_washer", "count", 1), "pattern",
                        array("BCB", "DAD", "BCB"), "key", object("A", object("item", "gtceu:steam_ore_washer"), "B", object("item", "gtceu:bronze_plate"),
                                "C", object("item", "gtceu:double_bronze_plate"), "D", object("item", "kubejs:precision_steam_mechanism"))));
        crafting(recipes, "minecraft:kjs/gtceu_steam_mixer",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:steam_mixer", "count", 1), "pattern",
                        array("ABA", "BCB", "DBD"), "key", object("A", object("item", "gtceu:bronze_normal_fluid_pipe"), "B",
                                object("item", "gtceu:bronze_plate"), "C", object("item", "gtceu:bronze_pipe_casing"), "D", object("item", "gtceu:bronze_gear"))));
        crafting(recipes, "minecraft:kjs/gtceu_steam_bath",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:steam_bath", "count", 1), "pattern",
                        array("ABA", "BCB", "DBD"), "key", object("A", object("item", "gtceu:bronze_rod"), "B", object("item", "gtceu:bronze_plate"), "C",
                                object("item", "gtceu:bronze_pipe_casing"), "D", object("item", "gtceu:bronze_gear"))));
        crafting(recipes, "minecraft:kjs/gtceu_steam_ore_washer",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:steam_ore_washer", "count", 1), "pattern",
                        array("ABA", "BCB", "DBD"), "key", object("A", object("item", "gtceu:bronze_rod"), "B", object("item", "gtceu:steel_plate"), "C",
                                object("item", "gtceu:bronze_pipe_casing"), "D", object("item", "gtceu:potin_gear"))));
        crafting(recipes, "minecraft:kjs/gtceu_weather_control",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:weather_control", "count", 1), "pattern",
                        array("BCB", "DAD", "BCB"), "key", object("A", object("item", "minecraft:amethyst_block"), "B",
                                object("item", "minecraft:lightning_rod"), "C", object("item", "gtceu:double_steel_plate"), "D",
                                object("item", "minecraft:daylight_detector"))));
        crafting(recipes, "minecraft:kjs/gtceu_large_pyrolyse_oven",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:large_pyrolyse_oven", "count", 1), "pattern",
                        array("BCB", "DAD", "BCB"), "key", object("A", object("item", "gtceu:pyrolyse_oven"), "B",
                                object("item", "gtceu:double_stainless_steel_plate"), "C", object("item", "gtceu:iv_field_generator"), "D",
                                object("item", "gtceu:vanadium_steel_huge_fluid_pipe"))));
        crafting(recipes, "minecraft:kjs/precision_steam_mechanism",
                object("type", "minecraft:crafting_shaped", "result", object("item", "kubejs:precision_steam_mechanism", "count", 1), "pattern",
                        array("ABA", "CDC", "EBE"), "key", object("A", object("item", "gtceu:bronze_rod"), "B", object("item", "gtceu:small_bronze_gear"),
                                "C", object("item", "gtceu:bronze_plate"), "D", object("item", "gtceu:small_copper_spring"), "E",
                                object("item", "gtceu:bronze_tiny_fluid_pipe"))));
        crafting(recipes, "minecraft:kjs/steam_assembly_block",
                object("type", "minecraft:crafting_shaped", "result", object("item", "kubejs:steam_assembly_block", "count", 1), "pattern",
                        array("ABA", "BCB", "ABA"), "key", object("A", object("item", "gtceu:bronze_normal_fluid_pipe"), "B",
                                object("item", "kubejs:precision_steam_mechanism"), "C", object("item", "gtceu:bronze_frame"))));
        crafting(recipes, "minecraft:kjs/gtceu_ev_lightning_rod",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:ev_lightning_rod", "count", 1), "pattern",
                        array("ABA", "BCB", "ABA"), "key", object("A", object("item", "gtceu:lapotron_crystal"), "B",
                                object("item", "gtceu:ev_transformer_16a"), "C", object("item", "gtceu:ev_machine_hull"))));
        crafting(recipes, "minecraft:kjs/gtceu_iv_lightning_rod",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:iv_lightning_rod", "count", 1), "pattern",
                        array("ABA", "BCB", "ABA"), "key", object("A", object("item", "gtceu:lapotronic_energy_orb"), "B",
                                object("item", "gtceu:iv_transformer_16a"), "C", object("item", "gtceu:iv_machine_hull"))));
        crafting(recipes, "minecraft:kjs/gtceu_luv_lightning_rod",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:luv_lightning_rod", "count", 1), "pattern",
                        array("ABA", "BCB", "ABA"), "key", object("A", object("item", "gtceu:lapotronic_energy_orb_cluster"), "B",
                                object("item", "gtceu:luv_transformer_16a"), "C", object("item", "gtceu:luv_machine_hull"))));
        crafting(recipes, "minecraft:kjs/gtceu_lv_semi_fluid",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:lv_semi_fluid", "count", 1), "pattern",
                        array("ADA", "BEB", "CFC"), "key", object("A", object("item", "gtceu:lv_electric_piston"), "B",
                                object("item", "gtceu:lv_electric_motor"), "C", object("item", "gtceu:potin_gear"), "D", object("tag", "gtceu:circuits/lv"), "E",
                                object("item", "gtceu:lv_machine_hull"), "F", object("item", "gtceu:cobalt_double_cable"))));
        crafting(recipes, "minecraft:kjs/gtceu_mv_semi_fluid",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:mv_semi_fluid", "count", 1), "pattern",
                        array("ADA", "BEB", "CFC"), "key", object("A", object("item", "gtceu:mv_electric_piston"), "B",
                                object("item", "gtceu:mv_electric_motor"), "C", object("item", "gtceu:eglin_steel_gear"), "D", object("tag", "gtceu:circuits/mv"),
                                "E", object("item", "gtceu:mv_machine_hull"), "F", object("item", "gtceu:annealed_copper_double_cable"))));
        crafting(recipes, "minecraft:kjs/gtceu_hv_semi_fluid",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:hv_semi_fluid", "count", 1), "pattern",
                        array("ADA", "BEB", "CFC"), "key", object("A", object("item", "gtceu:hv_electric_piston"), "B",
                                object("item", "gtceu:hv_electric_motor"), "C", object("item", "gtceu:chromium_gear"), "D", object("tag", "gtceu:circuits/hv"), "E",
                                object("item", "gtceu:hv_machine_hull"), "F", object("item", "gtceu:electrum_double_cable"))));
        crafting(recipes, "minecraft:kjs/gtceu_large_semi_fluid_generator",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:large_semi_fluid_generator", "count", 1), "pattern",
                        array("ADA", "BEB", "CFC"), "key", object("A", object("item", "gtceu:ev_electric_piston"), "B",
                                object("item", "gtceu:ev_electric_motor"), "C", object("item", "gtceu:inconel_792_gear"), "D", object("tag", "gtceu:circuits/ev"),
                                "E", object("item", "gtceu:ev_machine_hull"), "F", object("item", "gtceu:nichrome_double_cable"))));
        crafting(recipes, "minecraft:kjs/gtceu_gravity_hatch",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:gravity_hatch", "count", 1), "pattern",
                        array("CBC", "BAB", "DBD"), "key", object("A", object("item", "gtceu:uv_machine_hull"), "B", object("item", "gtceu:gravi_star"),
                                "C", object("item", "gtceu:uv_robot_arm"), "D", object("item", "gtceu:gravitation_engine_unit"))));
        crafting(recipes, "minecraft:kjs/gtceu_desulfurizer",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:desulfurizer", "count", 1), "pattern",
                        array("AEA", "CDC", "AEA"), "key", object("E", object("item", "gtceu:hv_electric_motor"), "C", object("tag", "gtceu:circuits/ev"),
                                "D", object("item", "gtceu:hv_machine_hull"), "A", object("item", "gtceu:hv_electric_pump"))));
        crafting(recipes, "minecraft:kjs/create_hpca_component",
                object("type", "minecraft:smithing_transform", "result", object("item", "kubejs:create_hpca_component", "count", 1), "template",
                        object("item", "kubejs:command_block_core"), "base", object("item", "gtlcore:super_computation_component"), "addition",
                        object("item", "kubejs:suprachronal_mainframe_complex")));
        crafting(recipes, "minecraft:kjs/gtceu_create_computation",
                object("type", "minecraft:smithing_transform", "result", object("item", "gtceu:create_computation", "count", 1), "template",
                        object("item", "kubejs:command_block_core"), "base", object("item", "gtceu:high_performance_computation_array"), "addition",
                        object("item", "kubejs:suprachronal_mainframe_complex")));
        crafting(recipes, "minecraft:kjs/space_fermium_helmet",
                object("type", "minecraft:smithing_transform", "result", object("item", "kubejs:space_fermium_helmet", "count", 1), "template",
                        object("item", "ad_astra:netherite_space_helmet"), "base", object("item", "kubejs:fermium_helmet"), "addition",
                        object("item", "ad_astra:oxygen_distributor")));
        crafting(recipes, "minecraft:kjs/space_fermium_chestplate",
                object("type", "minecraft:smithing_transform", "result", object("item", "kubejs:space_fermium_chestplate", "count", 1), "template",
                        object("item", "ad_astra:netherite_space_suit"), "base", object("item", "kubejs:fermium_chestplate"), "addition",
                        object("item", "ad_astra:oxygen_distributor")));
        crafting(recipes, "minecraft:kjs/space_fermium_leggings",
                object("type", "minecraft:smithing_transform", "result", object("item", "kubejs:space_fermium_leggings", "count", 1), "template",
                        object("item", "ad_astra:netherite_space_pants"), "base", object("item", "kubejs:fermium_leggings"), "addition",
                        object("item", "ad_astra:oxygen_distributor")));
        crafting(recipes, "minecraft:kjs/space_fermium_boots",
                object("type", "minecraft:smithing_transform", "result", object("item", "kubejs:space_fermium_boots", "count", 1), "template",
                        object("item", "ad_astra:netherite_space_boots"), "base", object("item", "kubejs:fermium_boots"), "addition",
                        object("item", "ad_astra:oxygen_distributor")));
        crafting(recipes, "minecraft:kjs/gtceu_uhv_circuit_assembler",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:uhv_circuit_assembler", "count", 1), "pattern",
                        array("ECF", "DAD", "BCB"), "key", object("A", object("item", "gtceu:uhv_machine_hull"), "B",
                                object("item", "gtceu:europium_single_cable"), "C", object("tag", "gtceu:circuits/uev"), "D",
                                object("item", "gtceu:uhv_conveyor_module"), "E", object("item", "gtceu:uhv_robot_arm"), "F", object("item", "gtceu:uhv_emitter"))));
        crafting(recipes, "minecraft:kjs/gtceu_uhv_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:uhv_scanner", "count", 1), "pattern",
                        array("CEC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:uhv_machine_hull"), "B",
                                object("item", "gtceu:europium_single_cable"), "D", object("item", "gtceu:uhv_sensor"), "C", object("tag", "gtceu:circuits/uhv"),
                                "E", object("item", "gtceu:uhv_emitter"))));
        crafting(recipes, "minecraft:kjs/gtceu_uev_circuit_assembler",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:uev_circuit_assembler", "count", 1), "pattern",
                        array("ECF", "DAD", "BCB"), "key", object("A", object("item", "gtceu:uev_machine_hull"), "B",
                                object("item", "gtceu:mithril_single_cable"), "C", object("tag", "gtceu:circuits/uiv"), "D",
                                object("item", "gtceu:uev_conveyor_module"), "E", object("item", "gtceu:uev_robot_arm"), "F", object("item", "gtceu:uev_emitter"))));
        crafting(recipes, "minecraft:kjs/gtceu_uev_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:uev_scanner", "count", 1), "pattern",
                        array("CEC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:uev_machine_hull"), "B",
                                object("item", "gtceu:mithril_single_cable"), "D", object("item", "gtceu:uev_sensor"), "C", object("tag", "gtceu:circuits/uev"),
                                "E", object("item", "gtceu:uev_emitter"))));
        crafting(recipes, "minecraft:kjs/gtceu_uiv_circuit_assembler",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:uiv_circuit_assembler", "count", 1), "pattern",
                        array("ECF", "DAD", "BCB"), "key", object("A", object("item", "gtceu:uiv_machine_hull"), "B",
                                object("item", "gtceu:neutronium_single_cable"), "C", object("tag", "gtceu:circuits/uxv"), "D",
                                object("item", "gtceu:uiv_conveyor_module"), "E", object("item", "gtceu:uiv_robot_arm"), "F", object("item", "gtceu:uiv_emitter"))));
        crafting(recipes, "minecraft:kjs/gtceu_uiv_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:uiv_scanner", "count", 1), "pattern",
                        array("CEC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:uiv_machine_hull"), "B",
                                object("item", "gtceu:neutronium_single_cable"), "D", object("item", "gtceu:uiv_sensor"), "C", object("tag", "gtceu:circuits/uiv"),
                                "E", object("item", "gtceu:uiv_emitter"))));
        crafting(recipes, "minecraft:kjs/gtceu_uxv_circuit_assembler",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:uxv_circuit_assembler", "count", 1), "pattern",
                        array("ECF", "DAD", "BCB"), "key", object("A", object("item", "gtceu:uxv_machine_hull"), "B",
                                object("item", "gtceu:taranium_single_cable"), "C", object("tag", "gtceu:circuits/opv"), "D",
                                object("item", "gtceu:uxv_conveyor_module"), "E", object("item", "gtceu:uxv_robot_arm"), "F", object("item", "gtceu:uxv_emitter"))));
        crafting(recipes, "minecraft:kjs/gtceu_uxv_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:uxv_scanner", "count", 1), "pattern",
                        array("CEC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:uxv_machine_hull"), "B",
                                object("item", "gtceu:taranium_single_cable"), "D", object("item", "gtceu:uxv_sensor"), "C", object("tag", "gtceu:circuits/uxv"),
                                "E", object("item", "gtceu:uxv_emitter"))));
    }

    private static void crafting4(Map<ResourceLocation, JsonElement> recipes) {
        crafting(recipes, "minecraft:kjs/gtceu_opv_circuit_assembler",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:opv_circuit_assembler", "count", 1), "pattern",
                        array("ECF", "DAD", "BCB"), "key", object("A", object("item", "gtceu:opv_machine_hull"), "B",
                                object("item", "gtceu:crystalmatrix_single_cable"), "C", object("tag", "gtceu:circuits/max"), "D",
                                object("item", "gtceu:opv_conveyor_module"), "E", object("item", "gtceu:opv_robot_arm"), "F", object("item", "gtceu:opv_emitter"))));
        crafting(recipes, "minecraft:kjs/gtceu_opv_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:opv_scanner", "count", 1), "pattern",
                        array("CEC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:opv_machine_hull"), "B",
                                object("item", "gtceu:crystalmatrix_single_cable"), "D", object("item", "gtceu:opv_sensor"), "C",
                                object("tag", "gtceu:circuits/opv"), "E", object("item", "gtceu:opv_emitter"))));
        crafting(recipes, "minecraft:kjs/gtceu_lv_world_data_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:lv_world_data_scanner", "count", 1), "pattern",
                        array("CDC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:lv_machine_hull"), "B",
                                object("item", "gtceu:tin_single_cable"), "C", object("item", "gtceu:lv_sensor"), "D", object("tag", "gtceu:circuits/lv"))));
        crafting(recipes, "minecraft:kjs/gtceu_mv_world_data_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:mv_world_data_scanner", "count", 1), "pattern",
                        array("CDC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:mv_machine_hull"), "B",
                                object("item", "gtceu:copper_single_cable"), "C", object("item", "gtceu:mv_sensor"), "D", object("tag", "gtceu:circuits/mv"))));
        crafting(recipes, "minecraft:kjs/gtceu_hv_world_data_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:hv_world_data_scanner", "count", 1), "pattern",
                        array("CDC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:hv_machine_hull"), "B",
                                object("item", "gtceu:gold_single_cable"), "C", object("item", "gtceu:hv_sensor"), "D", object("tag", "gtceu:circuits/hv"))));
        crafting(recipes, "minecraft:kjs/gtceu_ev_world_data_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:ev_world_data_scanner", "count", 1), "pattern",
                        array("CDC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:ev_machine_hull"), "B",
                                object("item", "gtceu:aluminium_single_cable"), "C", object("item", "gtceu:ev_sensor"), "D", object("tag", "gtceu:circuits/ev"))));
        crafting(recipes, "minecraft:kjs/gtceu_iv_world_data_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:iv_world_data_scanner", "count", 1), "pattern",
                        array("CDC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:iv_machine_hull"), "B",
                                object("item", "gtceu:platinum_single_cable"), "C", object("item", "gtceu:iv_sensor"), "D", object("tag", "gtceu:circuits/iv"))));
        crafting(recipes, "minecraft:kjs/gtceu_luv_world_data_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:luv_world_data_scanner", "count", 1), "pattern",
                        array("CDC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:luv_machine_hull"), "B",
                                object("item", "gtceu:niobium_titanium_single_cable"), "C", object("item", "gtceu:luv_sensor"), "D",
                                object("tag", "gtceu:circuits/luv"))));
        crafting(recipes, "minecraft:kjs/gtceu_zpm_world_data_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:zpm_world_data_scanner", "count", 1), "pattern",
                        array("CDC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:zpm_machine_hull"), "B",
                                object("item", "gtceu:vanadium_gallium_single_cable"), "C", object("item", "gtceu:zpm_sensor"), "D",
                                object("tag", "gtceu:circuits/zpm"))));
        crafting(recipes, "minecraft:kjs/gtceu_uv_world_data_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:uv_world_data_scanner", "count", 1), "pattern",
                        array("CDC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:uv_machine_hull"), "B",
                                object("item", "gtceu:yttrium_barium_cuprate_single_cable"), "C", object("item", "gtceu:uv_sensor"), "D",
                                object("tag", "gtceu:circuits/uv"))));
        crafting(recipes, "minecraft:kjs/gtceu_uhv_world_data_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:uhv_world_data_scanner", "count", 1), "pattern",
                        array("CDC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:uhv_machine_hull"), "B",
                                object("item", "gtceu:europium_single_cable"), "C", object("item", "gtceu:uhv_sensor"), "D", object("tag", "gtceu:circuits/uhv"))));
        crafting(recipes, "minecraft:kjs/gtceu_uev_world_data_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:uev_world_data_scanner", "count", 1), "pattern",
                        array("CDC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:uev_machine_hull"), "B",
                                object("item", "gtceu:mithril_single_cable"), "C", object("item", "gtceu:uev_sensor"), "D", object("tag", "gtceu:circuits/uev"))));
        crafting(recipes, "minecraft:kjs/gtceu_uiv_world_data_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:uiv_world_data_scanner", "count", 1), "pattern",
                        array("CDC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:uiv_machine_hull"), "B",
                                object("item", "gtceu:neutronium_single_cable"), "C", object("item", "gtceu:uiv_sensor"), "D", object("tag", "gtceu:circuits/uiv"))));
        crafting(recipes, "minecraft:kjs/gtceu_uxv_world_data_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:uxv_world_data_scanner", "count", 1), "pattern",
                        array("CDC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:uxv_machine_hull"), "B",
                                object("item", "gtceu:taranium_single_cable"), "C", object("item", "gtceu:uxv_sensor"), "D", object("tag", "gtceu:circuits/uxv"))));
        crafting(recipes, "minecraft:kjs/gtceu_opv_world_data_scanner",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:opv_world_data_scanner", "count", 1), "pattern",
                        array("CDC", "BAB", "CDC"), "key", object("A", object("item", "gtceu:opv_machine_hull"), "B",
                                object("item", "gtceu:crystalmatrix_single_cable"), "C", object("item", "gtceu:opv_sensor"), "D",
                                object("tag", "gtceu:circuits/opv"))));
        crafting(recipes, "minecraft:kjs/neutronium_pipe_casing",
                object("type", "minecraft:crafting_shaped", "result", object("item", "kubejs:neutronium_pipe_casing", "count", 2), "pattern",
                        array("CBC", "BAB", "CBC"), "key", object("A", object("item", "gtceu:neutronium_frame"), "B",
                                object("item", "gtceu:neutronium_normal_fluid_pipe"), "C", object("item", "gtceu:neutronium_plate"))));
        crafting(recipes, "minecraft:kjs/neutronium_gearbox",
                object("type", "minecraft:crafting_shaped", "result", object("item", "kubejs:neutronium_gearbox", "count", 2), "pattern",
                        array("CEC", "BAB", "CFC"), "key", object("A", object("item", "gtceu:neutronium_frame"), "B",
                                object("item", "gtceu:neutronium_gear"), "C", object("item", "gtceu:neutronium_plate"), "E", object("tag", "forge:tools/hammers"),
                                "F", object("tag", "forge:tools/wrench"))));
        crafting(recipes, "minecraft:kjs/gtlcore_advanced_assembly_line_unit",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtlcore:advanced_assembly_line_unit", "count", 1), "pattern",
                        array("CEC", "BAB", "CEC"), "key", object("A", object("item", "gtceu:assembly_line_unit"), "B", object("tag", "gtceu:circuits/uv"),
                                "C", object("item", "gtceu:hssg_plate"), "E", object("item", "gtceu:rhodium_gear"))));
        crafting(recipes, "minecraft:kjs/netherite_upgrade_smithing_template",
                object("type", "minecraft:crafting_shaped", "result", object("item", "minecraft:netherite_upgrade_smithing_template", "count", 1),
                        "pattern", array("ABA", "ACA", "AAA"), "key",
                        object("A", object("item", "minecraft:diamond"), "B", object("item", "minecraft:netherite_block"), "C",
                                object("item", "minecraft:netherrack"))));
        crafting(recipes, "minecraft:kjs/gtceu_greenhouse",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtceu:greenhouse", "count", 1), "pattern",
                        array("GGG", "CHC", "PUP"), "key", object("G", object("item", "gtceu:tempered_glass"), "C", object("tag", "gtceu:circuits/mv"), "H",
                                object("item", "gtceu:mv_machine_hull"), "P", object("item", "gtceu:mv_electric_piston"), "U",
                                object("item", "gtceu:mv_electric_pump"))));
        crafting(recipes, "minecraft:kjs/machine_casing_circuit_assembly_line",
                object("type", "minecraft:crafting_shaped", "result", object("item", "kubejs:machine_casing_circuit_assembly_line", "count", 1),
                        "pattern", array("ABA", "CDC", "ABA"), "key",
                        object("A", object("item", "gtceu:pikyonium_plate"), "B", object("item", "gtceu:hssg_gear"), "C",
                                object("item", "gtceu:luv_robot_arm"), "D", object("item", "gtceu:ruridit_frame"))));
        crafting(recipes, "minecraft:kjs/aggregatione_core",
                object("type", "minecraft:crafting_shaped", "result", object("item", "kubejs:aggregatione_core", "count", 1), "pattern",
                        array("ABA", "BDB", "ABA"), "key", object("A", object("item", "gtceu:attuned_tengam_ingot"), "B",
                                object("item", "kubejs:infused_obsidian"), "D", object("item", "kubejs:magic_core"))));
        crafting(recipes, "minecraft:kjs/stabilizer_core",
                object("type", "minecraft:crafting_shaped", "result", object("item", "kubejs:stabilizer_core", "count", 1), "pattern",
                        array("ABA", "BDB", "ABA"), "key", object("A", object("item", "gtceu:double_infuscolium_plate"), "B",
                                object("item", "gtceu:long_neutronium_rod"), "D", object("item", "kubejs:time_dilation_containment_unit"))));
        crafting(recipes, "minecraft:kjs/dragon_stabilizer_core",
                object("type", "minecraft:crafting_shaped", "result", object("item", "kubejs:dragon_stabilizer_core", "count", 1), "pattern",
                        array("ABA", "BDB", "ABA"), "key", object("A", object("item", "gtceu:double_draconium_plate"), "B",
                                object("item", "gtceu:long_cosmicneutronium_rod"), "D", object("item", "kubejs:stabilizer_core"))));
        crafting(recipes, "minecraft:kjs/gtlcore_item_infinity_cell",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:item_infinity_cell", "count", 1), "ingredients",
                        array(object("item", "ae2:item_cell_housing"), object("item", "gtlcore:infinite_cell_component"))));
        crafting(recipes, "minecraft:kjs/gtlcore_fluid_infinity_cell",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:fluid_infinity_cell", "count", 1), "ingredients",
                        array(object("item", "ae2:fluid_cell_housing"), object("item", "gtlcore:infinite_cell_component"))));
        crafting(recipes, "minecraft:kjs/gtlcore_pattern_modifier",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:pattern_modifier", "count", 1), "ingredients",
                        array(object("item", "expatternprovider:pattern_modifier"))));
        crafting(recipes, "minecraft:kjs/ae2_creative_energy_cell",
                object("type", "minecraft:crafting_shaped", "result", object("item", "ae2:creative_energy_cell", "count", 1), "pattern",
                        array("AAA", "ADA", "AAA"), "key", object("A", object("item", "ae2:dense_energy_cell"), "D",
                                object("item", "gtceu:hv_field_generator"))));
        crafting(recipes, "minecraft:kjs/ae2_crafting_unit",
                object("type", "minecraft:crafting_shaped", "result", object("item", "ae2:crafting_unit", "count", 1), "pattern",
                        array("PCP", "KMK", "PLP"), "key", object("P", object("item", "gtceu:aluminium_plate"), "C",
                                object("item", "ae2:calculation_processor"), "K", object("item", "ae2:fluix_glass_cable"), "M", object("tag", "gtceu:circuits/mv"),
                                "L", object("item", "ae2:logic_processor"))));
        crafting(recipes, "minecraft:kjs/ae2_advanced_card",
                object("type", "minecraft:crafting_shaped", "result", object("item", "ae2:advanced_card", "count", 2), "pattern",
                        array("WP ", "ACP", "SP "), "key", object("W", object("tag", "forge:fine_wires/red_alloy"), "P",
                                object("tag", "forge:plates/stainless_steel"), "A", object("item", "ae2:engineering_processor"), "C",
                                object("tag", "gtceu:circuits/hv"), "S", object("tag", "forge:fine_wires/silver"))));
        crafting(recipes, "minecraft:kjs/ae2_basic_card",
                object("type", "minecraft:crafting_shaped", "result", object("item", "ae2:basic_card", "count", 2), "pattern",
                        array("WP ", "ACP", "SP "), "key", object("W", object("tag", "forge:fine_wires/red_alloy"), "P",
                                object("tag", "forge:plates/aluminium"), "A", object("item", "ae2:engineering_processor"), "C", object("tag", "gtceu:circuits/mv"),
                                "S", object("tag", "forge:fine_wires/gold"))));
        crafting(recipes, "minecraft:kjs/ae2_annihilation_core",
                object("type", "minecraft:crafting_shaped", "result", object("item", "ae2:annihilation_core", "count", 1), "pattern", array("CPB"),
                        "key", object("C", object("tag", "gtceu:circuits/ulv"), "P", object("item", "ae2:logic_processor"), "B",
                                object("tag", "forge:dusts/nether_quartz"))));
        crafting(recipes, "minecraft:kjs/ae2_formation_core",
                object("type", "minecraft:crafting_shaped", "result", object("item", "ae2:formation_core", "count", 1), "pattern", array("CPB"),
                        "key", object("C", object("tag", "gtceu:circuits/ulv"), "P", object("item", "ae2:logic_processor"), "B",
                                object("tag", "forge:dusts/certus_quartz"))));
        crafting(recipes, "minecraft:kjs/ae2_wireless_receiver",
                object("type", "minecraft:crafting_shaped", "result", object("item", "ae2:wireless_receiver", "count", 1), "pattern",
                        array("CPC", "RSR", "   "), "key", object("C", object("tag", "gtceu:circuits/ev"), "P", object("item", "ae2:fluix_pearl"), "R",
                                object("tag", "forge:rods/titanium"), "S", object("item", "gtceu:hv_sensor"))));
        crafting(recipes, "minecraft:kjs/ae2_import_bus",
                object("type", "minecraft:crafting_shaped", "result", object("item", "ae2:import_bus", "count", 1), "pattern", array("IPC"), "key",
                        object("I", object("item", "ae2:annihilation_core"), "P", object("item", "gtceu:lv_robot_arm"), "C",
                                object("item", "ae2:fluix_glass_cable"))));
    }

    private static void crafting5(Map<ResourceLocation, JsonElement> recipes) {
        crafting(recipes, "minecraft:kjs/ae2_export_bus",
                object("type", "minecraft:crafting_shaped", "result", object("item", "ae2:export_bus", "count", 1), "pattern", array("IPC"), "key",
                        object("I", object("item", "ae2:formation_core"), "P", object("item", "gtceu:lv_robot_arm"), "C",
                                object("item", "ae2:fluix_glass_cable"))));
        crafting(recipes, "minecraft:kjs/gtlcore_1m_storage",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:1m_storage", "count", 1), "ingredients",
                        array(object("item", "ae2:crafting_unit"), object("item", "gtlcore:cell_component_1m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_item_storage_cell_1m",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:item_storage_cell_1m", "count", 1), "ingredients",
                        array(object("item", "ae2:item_cell_housing"), object("item", "gtlcore:cell_component_1m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_fluid_storage_cell_1m",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:fluid_storage_cell_1m", "count", 1), "ingredients",
                        array(object("item", "ae2:fluid_cell_housing"), object("item", "gtlcore:cell_component_1m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_item_storage_cell_1m_2",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtlcore:item_storage_cell_1m", "count", 1), "pattern",
                        array("ABA", "BDB", "CCC"), "key", object("A", object("item", "ae2:quartz_glass"), "B", object("item", "minecraft:redstone"), "C",
                                object("item", "minecraft:iron_ingot"), "D", object("item", "gtlcore:cell_component_1m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_fluid_storage_cell_1m_2",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtlcore:fluid_storage_cell_1m", "count", 1), "pattern",
                        array("ABA", "BDB", "CCC"), "key", object("A", object("item", "ae2:quartz_glass"), "B", object("item", "minecraft:redstone"), "C",
                                object("item", "minecraft:copper_ingot"), "D", object("item", "gtlcore:cell_component_1m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_4m_storage",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:4m_storage", "count", 1), "ingredients",
                        array(object("item", "ae2:crafting_unit"), object("item", "gtlcore:cell_component_4m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_item_storage_cell_4m",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:item_storage_cell_4m", "count", 1), "ingredients",
                        array(object("item", "ae2:item_cell_housing"), object("item", "gtlcore:cell_component_4m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_fluid_storage_cell_4m",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:fluid_storage_cell_4m", "count", 1), "ingredients",
                        array(object("item", "ae2:fluid_cell_housing"), object("item", "gtlcore:cell_component_4m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_item_storage_cell_4m_2",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtlcore:item_storage_cell_4m", "count", 1), "pattern",
                        array("ABA", "BDB", "CCC"), "key", object("A", object("item", "ae2:quartz_glass"), "B", object("item", "minecraft:redstone"), "C",
                                object("item", "minecraft:iron_ingot"), "D", object("item", "gtlcore:cell_component_4m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_fluid_storage_cell_4m_2",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtlcore:fluid_storage_cell_4m", "count", 1), "pattern",
                        array("ABA", "BDB", "CCC"), "key", object("A", object("item", "ae2:quartz_glass"), "B", object("item", "minecraft:redstone"), "C",
                                object("item", "minecraft:copper_ingot"), "D", object("item", "gtlcore:cell_component_4m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_16m_storage",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:16m_storage", "count", 1), "ingredients",
                        array(object("item", "ae2:crafting_unit"), object("item", "gtlcore:cell_component_16m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_item_storage_cell_16m",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:item_storage_cell_16m", "count", 1), "ingredients",
                        array(object("item", "ae2:item_cell_housing"), object("item", "gtlcore:cell_component_16m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_fluid_storage_cell_16m",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:fluid_storage_cell_16m", "count", 1),
                        "ingredients", array(object("item", "ae2:fluid_cell_housing"), object("item", "gtlcore:cell_component_16m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_item_storage_cell_16m_2",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtlcore:item_storage_cell_16m", "count", 1), "pattern",
                        array("ABA", "BDB", "CCC"), "key", object("A", object("item", "ae2:quartz_glass"), "B", object("item", "minecraft:redstone"), "C",
                                object("item", "minecraft:iron_ingot"), "D", object("item", "gtlcore:cell_component_16m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_fluid_storage_cell_16m_2",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtlcore:fluid_storage_cell_16m", "count", 1), "pattern",
                        array("ABA", "BDB", "CCC"), "key", object("A", object("item", "ae2:quartz_glass"), "B", object("item", "minecraft:redstone"), "C",
                                object("item", "minecraft:copper_ingot"), "D", object("item", "gtlcore:cell_component_16m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_64m_storage",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:64m_storage", "count", 1), "ingredients",
                        array(object("item", "ae2:crafting_unit"), object("item", "gtlcore:cell_component_64m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_item_storage_cell_64m",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:item_storage_cell_64m", "count", 1), "ingredients",
                        array(object("item", "ae2:item_cell_housing"), object("item", "gtlcore:cell_component_64m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_fluid_storage_cell_64m",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:fluid_storage_cell_64m", "count", 1),
                        "ingredients", array(object("item", "ae2:fluid_cell_housing"), object("item", "gtlcore:cell_component_64m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_item_storage_cell_64m_2",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtlcore:item_storage_cell_64m", "count", 1), "pattern",
                        array("ABA", "BDB", "CCC"), "key", object("A", object("item", "ae2:quartz_glass"), "B", object("item", "minecraft:redstone"), "C",
                                object("item", "minecraft:iron_ingot"), "D", object("item", "gtlcore:cell_component_64m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_fluid_storage_cell_64m_2",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtlcore:fluid_storage_cell_64m", "count", 1), "pattern",
                        array("ABA", "BDB", "CCC"), "key", object("A", object("item", "ae2:quartz_glass"), "B", object("item", "minecraft:redstone"), "C",
                                object("item", "minecraft:copper_ingot"), "D", object("item", "gtlcore:cell_component_64m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_256m_storage",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:256m_storage", "count", 1), "ingredients",
                        array(object("item", "ae2:crafting_unit"), object("item", "gtlcore:cell_component_256m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_item_storage_cell_256m",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:item_storage_cell_256m", "count", 1),
                        "ingredients", array(object("item", "ae2:item_cell_housing"), object("item", "gtlcore:cell_component_256m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_fluid_storage_cell_256m",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "gtlcore:fluid_storage_cell_256m", "count", 1),
                        "ingredients", array(object("item", "ae2:fluid_cell_housing"), object("item", "gtlcore:cell_component_256m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_item_storage_cell_256m_2",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtlcore:item_storage_cell_256m", "count", 1), "pattern",
                        array("ABA", "BDB", "CCC"), "key", object("A", object("item", "ae2:quartz_glass"), "B", object("item", "minecraft:redstone"), "C",
                                object("item", "minecraft:iron_ingot"), "D", object("item", "gtlcore:cell_component_256m"))));
        crafting(recipes, "minecraft:kjs/gtlcore_fluid_storage_cell_256m_2",
                object("type", "minecraft:crafting_shaped", "result", object("item", "gtlcore:fluid_storage_cell_256m", "count", 1), "pattern",
                        array("ABA", "BDB", "CCC"), "key", object("A", object("item", "ae2:quartz_glass"), "B", object("item", "minecraft:redstone"), "C",
                                object("item", "minecraft:copper_ingot"), "D", object("item", "gtlcore:cell_component_256m"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_20",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:0}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:0}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_21",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:1}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:1}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_22",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:2}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:2}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_23",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:3}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:3}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_24",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:4}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:4}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_25",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:5}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:5}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_26",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:6}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:6}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_27",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:7}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:7}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_28",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:8}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:8}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
    }

    private static void crafting6(Map<ResourceLocation, JsonElement> recipes) {
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_29",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:9}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:9}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_30",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:10}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:10}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_31",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:11}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:11}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_32",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:12}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:12}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_33",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:13}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:13}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:14}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:14}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_2",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:15}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:15}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_3",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:16}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:16}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_4",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:17}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:17}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_5",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:18}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:18}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_6",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:19}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:19}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_7",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:20}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:20}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_8",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:21}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:21}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_9",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:22}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:22}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_10",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:23}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:23}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_11",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:24}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:24}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_12",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:25}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:25}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_13",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:26}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:26}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_14",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:27}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:27}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_15",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:28}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:28}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_16",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:29}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:29}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_17",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:30}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:30}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_18",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:31}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:31}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/expatternprovider_infinity_cell_19",
                object("type", "minecraft:crafting_shaped", "result",
                        object("item", "expatternprovider:infinity_cell", "count", 1, "nbt",
                                "{record:{\"#c\":\"ae2:i\",id:\"gtceu:programmed_circuit\",tag:{Configuration:32}}}"),
                        "pattern", array("BAB", "ADA", "CCC"), "key",
                        object("A", object("type", "forge:partial_nbt", "item", "gtceu:programmed_circuit", "nbt", "{Configuration:32}"), "B",
                                object("item", "ae2:quartz_glass"), "C", object("item", "minecraft:diamond"), "D", object("item", "ae2:cell_component_16k"))));
        crafting(recipes, "minecraft:kjs/ad_astra_energizer",
                object("type", "minecraft:crafting_shapeless", "result", object("item", "ad_astra:energizer", "count", 1), "ingredients",
                        array(object("item", "gtceu:ulv_charger_4x"))));
        crafting(recipes, "minecraft:kjs/ad_astra_nasa_workbench",
                object("type", "minecraft:crafting_shaped", "result", object("item", "ad_astra:nasa_workbench", "count", 1), "pattern",
                        array("ABA", "CDC", "FEF"), "key", object("A", object("item", "gtceu:hv_robot_arm"), "B", object("item", "gtceu:hv_emitter"), "C",
                                object("item", "minecraft:redstone_torch"), "D", object("item", "avaritia:compressed_crafting_table"), "E",
                                object("item", "gtceu:steel_block"), "F", object("item", "gtceu:double_steel_plate"))));
        crafting(recipes, "ad_astra:kjs/dhzzlg1wx4l5h99m2twjqbn16",
                object("type", "ad_astra:nasa_workbench", "ingredients",
                        array(object("item", "ad_astra:rocket_nose_cone"), object("item", "ad_astra:iron_plate"), object("item", "ad_astra:iron_plate"),
                                object("item", "ad_astra:iron_plate"), object("item", "ad_astra:iron_plate"), object("item", "ad_astra:iron_plate"),
                                object("item", "ad_astra:iron_plate"), object("item", "ad_astra:rocket_fin"), object("item", "ad_astra:steel_tank"),
                                object("item", "ad_astra:steel_tank"), object("item", "ad_astra:rocket_fin"), object("item", "ad_astra:rocket_fin"),
                                object("item", "ad_astra:steel_engine"), object("item", "ad_astra:rocket_fin")),
                        "result",
                        object("count", 1, "id", "ad_astra:tier_1_rocket")));
        crafting(recipes, "ad_astra:kjs/eor53df2ct1ru7jqwj5e0mt2h",
                object("type", "ad_astra:nasa_workbench", "ingredients",
                        array(object("item", "ad_astra:rocket_nose_cone"), object("item", "ad_astra:steel_plate"), object("item", "ad_astra:steel_plate"),
                                object("item", "ad_astra:steel_plate"), object("item", "ad_astra:steel_plate"), object("item", "ad_astra:steel_plate"),
                                object("item", "ad_astra:steel_plate"), object("item", "ad_astra:rocket_fin"), object("item", "ad_astra:steel_tank"),
                                object("item", "ad_astra:steel_tank"), object("item", "ad_astra:rocket_fin"), object("item", "ad_astra:rocket_fin"),
                                object("item", "ad_astra:steel_engine"), object("item", "ad_astra:rocket_fin")),
                        "result",
                        object("count", 1, "id", "ad_astra:tier_2_rocket")));
        crafting(recipes, "ad_astra:kjs/5hcfkzdcz1wept8k78bjzjh2k",
                object("type", "ad_astra:nasa_workbench", "ingredients",
                        array(object("item", "ad_astra:rocket_nose_cone"), object("item", "ad_astra:steel_block"), object("item", "ad_astra:steel_block"),
                                object("item", "ad_astra:steel_block"), object("item", "ad_astra:steel_block"), object("item", "ad_astra:steel_block"),
                                object("item", "ad_astra:steel_block"), object("item", "ad_astra:rocket_fin"), object("item", "ad_astra:steel_tank"),
                                object("item", "ad_astra:steel_tank"), object("item", "ad_astra:rocket_fin"), object("item", "ad_astra:rocket_fin"),
                                object("item", "ad_astra:steel_engine"), object("item", "ad_astra:rocket_fin")),
                        "result",
                        object("count", 1, "id", "ad_astra:tier_3_rocket")));
        crafting(recipes, "ad_astra:kjs/6klyn7mof1iqyl22f8dpqpm18",
                object("type", "ad_astra:nasa_workbench", "ingredients",
                        array(object("item", "ad_astra:rocket_nose_cone"), object("item", "ad_astra:desh_plate"), object("item", "ad_astra:desh_plate"),
                                object("item", "ad_astra:desh_plate"), object("item", "ad_astra:desh_plate"), object("item", "ad_astra:desh_plate"),
                                object("item", "ad_astra:desh_plate"), object("item", "ad_astra:rocket_fin"), object("item", "ad_astra:desh_tank"),
                                object("item", "ad_astra:desh_tank"), object("item", "ad_astra:rocket_fin"), object("item", "ad_astra:rocket_fin"),
                                object("item", "ad_astra:desh_engine"), object("item", "ad_astra:rocket_fin")),
                        "result",
                        object("count", 1, "id", "ad_astra:tier_4_rocket")));
        crafting(recipes, "ad_astra:kjs/5ndq8egsiwgd7ly1eyhs86qg8",
                object("type", "ad_astra:nasa_workbench", "ingredients",
                        array(object("item", "ad_astra:rocket_nose_cone"), object("item", "ad_astra:ostrum_plate"), object("item", "ad_astra:ostrum_plate"),
                                object("item", "ad_astra:ostrum_plate"), object("item", "ad_astra:ostrum_plate"), object("item", "ad_astra:ostrum_plate"),
                                object("item", "ad_astra:ostrum_plate"), object("item", "ad_astra:rocket_fin"), object("item", "ad_astra:ostrum_tank"),
                                object("item", "ad_astra:ostrum_tank"), object("item", "ad_astra:rocket_fin"), object("item", "ad_astra:rocket_fin"),
                                object("item", "ad_astra:ostrum_engine"), object("item", "ad_astra:rocket_fin")),
                        "result",
                        object("count", 1, "id", "ad_astra_rocketed:tier_5_rocket")));
        crafting(recipes, "ad_astra:kjs/bnv49cn8s9g4dx7l3t7xyz567",
                object("type", "ad_astra:nasa_workbench", "ingredients",
                        array(object("item", "ad_astra:rocket_nose_cone"), object("item", "ad_astra:calorite_plate"),
                                object("item", "ad_astra:calorite_plate"), object("item", "ad_astra:calorite_plate"), object("item", "ad_astra:calorite_plate"),
                                object("item", "ad_astra:calorite_plate"), object("item", "ad_astra:calorite_plate"), object("item", "ad_astra:rocket_fin"),
                                object("item", "ad_astra:calorite_tank"), object("item", "ad_astra:calorite_tank"), object("item", "ad_astra:rocket_fin"),
                                object("item", "ad_astra:rocket_fin"), object("item", "ad_astra:calorite_engine"), object("item", "ad_astra:rocket_fin")),
                        "result",
                        object("count", 1, "id", "ad_astra_rocketed:tier_6_rocket")));
        crafting(recipes, "avaritia:kjs/dzk37bhw2aw7xdyo31j31d9aq",
                object("type", "avaritia:shaped_extreme_craft", "category", "misc", "pattern",
                        array("JJJJJJJJJ", "JKKKKKKKJ", "JKAACAAKJ", "JKABDBAKJ", "JKAEFGAKJ", "JKAHBIAKJ", "JKAAAAAKJ", "JKKKKKKKJ", "JJJJJJJJJ"), "key",
                        object("A", object("item", "kubejs:fishbig_fabric"), "B", object("item", "kubejs:fishbig_frame"), "C",
                                object("item", "kubejs:fishbig_hair"), "D", object("item", "kubejs:fishbig_hade"), "E", object("item", "kubejs:fishbig_lhand"), "F",
                                object("item", "kubejs:fishbig_body"), "G", object("item", "kubejs:fishbig_rhand"), "H", object("item", "kubejs:fishbig_lleg"), "I",
                                object("item", "kubejs:fishbig_rleg"), "J", object("item", "gtlcore:compressed_pufferfish"), "K",
                                object("item", "gtlcore:super_glue")),
                        "result", object("item", "expatternprovider:fishbig"), "show_notification", true));
    }
}
