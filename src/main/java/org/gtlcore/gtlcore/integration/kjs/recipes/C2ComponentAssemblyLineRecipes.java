package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import java.util.function.Consumer;

import static org.gtlcore.gtlcore.integration.kjs.recipes.C2MachineRecipe.*;

final class C2ComponentAssemblyLineRecipes {

    private C2ComponentAssemblyLineRecipes() {}

    static void register(Consumer<GTRecipeBuilder> sink) {
        part1(sink);
        part2(sink);
        part3(sink);
        part4(sink);
        part5(sink);
    }

    private static void part1(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:component_assembly_line");
        recipe(type, "gtceu:lv_electric_motor_ic", 96)
                .itemsIn(item("gtceu:tin_hex_cable", 6),
                        item("gtceu:copper_hex_wire", 12),
                        item("gtceu:long_iron_rod", 48),
                        item("gtceu:magnetic_iron_rod", 48))
                .itemsOut(item("gtceu:lv_electric_motor", 64))
                .eu(30)
                .data("euTier", 1)
                .data("CATier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:lv_electric_motor_sc", 96)
                .itemsIn(item("gtceu:tin_hex_cable", 6),
                        item("gtceu:copper_hex_wire", 12),
                        item("gtceu:long_steel_rod", 48),
                        item("gtceu:magnetic_steel_rod", 48))
                .itemsOut(item("gtceu:lv_electric_motor", 64))
                .eu(30)
                .data("euTier", 1)
                .data("CATier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:lv_electric_motor_sac", 96)
                .itemsIn(item("gtceu:tin_hex_cable", 6),
                        item("gtceu:annealed_copper_hex_wire", 12),
                        item("gtceu:long_steel_rod", 48),
                        item("gtceu:magnetic_steel_rod", 48))
                .itemsOut(item("gtceu:lv_electric_motor", 64))
                .eu(30)
                .data("euTier", 1)
                .data("CATier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:lv_electric_motor_iac", 96)
                .itemsIn(item("gtceu:tin_hex_cable", 6),
                        item("gtceu:annealed_copper_hex_wire", 12),
                        item("gtceu:long_iron_rod", 48),
                        item("gtceu:magnetic_iron_rod", 48))
                .itemsOut(item("gtceu:lv_electric_motor", 64))
                .eu(30)
                .data("euTier", 1)
                .data("CATier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:lv_electric_pump_sr", 96)
                .itemsIn(item("gtceu:tin_rotor", 48),
                        item("gtceu:tin_screw", 48),
                        item("gtceu:bronze_normal_fluid_pipe", 48),
                        item("gtceu:lv_electric_motor", 48),
                        item("gtceu:tin_hex_cable", 3))
                .fluidsIn(fluid("gtceu:silicone_rubber", 3456))
                .itemsOut(item("gtceu:lv_electric_pump", 64))
                .eu(30)
                .data("euTier", 1)
                .data("CATier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:lv_electric_pump_sbr", 96)
                .itemsIn(item("gtceu:tin_rotor", 48),
                        item("gtceu:tin_screw", 48),
                        item("gtceu:bronze_normal_fluid_pipe", 48),
                        item("gtceu:lv_electric_motor", 48),
                        item("gtceu:tin_hex_cable", 3))
                .fluidsIn(fluid("gtceu:styrene_butadiene_rubber", 3456))
                .itemsOut(item("gtceu:lv_electric_pump", 64))
                .eu(30)
                .data("euTier", 1)
                .data("CATier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:lv_electric_pump_rubber", 96)
                .itemsIn(item("gtceu:tin_rotor", 48),
                        item("gtceu:tin_screw", 48),
                        item("gtceu:bronze_normal_fluid_pipe", 48),
                        item("gtceu:lv_electric_motor", 48),
                        item("gtceu:tin_hex_cable", 3))
                .fluidsIn(fluid("gtceu:rubber", 3456))
                .itemsOut(item("gtceu:lv_electric_pump", 64))
                .eu(30)
                .data("euTier", 1)
                .data("CATier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:lv_conveyor_module_rubber", 96)
                .itemsIn(item("gtceu:rubber_plate", 288), item("gtceu:lv_electric_motor", 96), item("gtceu:tin_hex_cable", 3))
                .itemsOut(item("gtceu:lv_conveyor_module", 64))
                .eu(30)
                .data("euTier", 1)
                .data("CATier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:lv_conveyor_module_sbr", 96)
                .itemsIn(item("gtceu:styrene_butadiene_rubber_plate", 288), item("gtceu:lv_electric_motor", 96), item("gtceu:tin_hex_cable", 3))
                .itemsOut(item("gtceu:lv_conveyor_module", 64))
                .eu(30)
                .data("euTier", 1)
                .data("CATier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:lv_conveyor_module_sr", 96)
                .itemsIn(item("gtceu:silicone_rubber_plate", 288), item("gtceu:lv_electric_motor", 96), item("gtceu:tin_hex_cable", 3))
                .itemsOut(item("gtceu:lv_conveyor_module", 64))
                .eu(30)
                .data("euTier", 1)
                .data("CATier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:lv_electric_piston", 96)
                .itemsIn(item("gtceu:lv_electric_motor", 48),
                        item("gtceu:long_steel_rod", 48),
                        item("gtceu:dense_steel_plate", 16),
                        item("gtceu:steel_gear", 12),
                        item("gtceu:tin_hex_cable", 6))
                .itemsOut(item("gtceu:lv_electric_piston", 64))
                .eu(30)
                .data("euTier", 1)
                .data("CATier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:lv_robot_arm", 96)
                .itemsIn(item("gtceu:lv_electric_motor", 96),
                        item("gtceu:lv_electric_piston", 48),
                        item("gtceu:long_steel_rod", 48),
                        tag("gtceu:circuits/lv", 48),
                        item("gtceu:tin_hex_cable", 9))
                .itemsOut(item("gtceu:lv_robot_arm", 64))
                .eu(30)
                .data("euTier", 1)
                .data("CATier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:lv_field_generator", 96)
                .itemsIn(tag("gtceu:circuits/lv", 96), item("gtceu:steel_plate", 96), item("minecraft:ender_pearl", 48))
                .fluidsIn(fluid("gtceu:manganese_phosphide", 55296))
                .itemsOut(item("gtceu:lv_field_generator", 64))
                .eu(30)
                .data("euTier", 1)
                .data("CATier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:lv_emitter", 96)
                .itemsIn(tag("gtceu:circuits/lv", 96), item("gtceu:quartzite_gem", 48), item("gtceu:tin_hex_cable", 6))
                .fluidsIn(fluid("gtceu:brass", 13824))
                .itemsOut(item("gtceu:lv_emitter", 64))
                .eu(30)
                .data("euTier", 1)
                .data("CATier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:lv_sensor", 96)
                .itemsIn(tag("gtceu:circuits/lv", 48),
                        item("gtceu:quartzite_gem", 48),
                        item("gtceu:long_brass_rod", 24),
                        item("gtceu:dense_steel_plate", 21))
                .itemsOut(item("gtceu:lv_sensor", 64))
                .eu(30)
                .data("euTier", 1)
                .data("CATier", 1.0D)
                .save(sink);
        recipe(type, "gtceu:mv_electric_motor_ac", 96)
                .itemsIn(item("gtceu:long_aluminium_rod", 48),
                        item("gtceu:cupronickel_hex_wire", 24),
                        item("gtceu:magnetic_steel_rod", 48),
                        item("gtceu:copper_hex_cable", 6))
                .itemsOut(item("gtceu:mv_electric_motor", 64))
                .eu(120)
                .data("euTier", 2)
                .data("CATier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:mv_electric_motor_c", 96)
                .itemsIn(item("gtceu:long_aluminium_rod", 48),
                        item("gtceu:cupronickel_hex_wire", 24),
                        item("gtceu:magnetic_steel_rod", 48),
                        item("gtceu:annealed_copper_hex_cable", 6))
                .itemsOut(item("gtceu:mv_electric_motor", 64))
                .eu(120)
                .data("euTier", 2)
                .data("CATier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:mv_electric_pump_sr", 96)
                .itemsIn(item("gtceu:bronze_rotor", 48),
                        item("gtceu:bronze_screw", 48),
                        item("gtceu:steel_normal_fluid_pipe", 48),
                        item("gtceu:mv_electric_motor", 48),
                        item("gtceu:copper_hex_cable", 3))
                .fluidsIn(fluid("gtceu:silicone_rubber", 3456))
                .itemsOut(item("gtceu:mv_electric_pump", 64))
                .eu(120)
                .data("euTier", 2)
                .data("CATier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:mv_electric_pump_sbr", 96)
                .itemsIn(item("gtceu:bronze_rotor", 48),
                        item("gtceu:bronze_screw", 48),
                        item("gtceu:steel_normal_fluid_pipe", 48),
                        item("gtceu:mv_electric_motor", 48),
                        item("gtceu:copper_hex_cable", 3))
                .fluidsIn(fluid("gtceu:styrene_butadiene_rubber", 3456))
                .itemsOut(item("gtceu:mv_electric_pump", 64))
                .eu(120)
                .data("euTier", 2)
                .data("CATier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:mv_electric_pump_rubber", 96)
                .itemsIn(item("gtceu:bronze_rotor", 48),
                        item("gtceu:bronze_screw", 48),
                        item("gtceu:steel_normal_fluid_pipe", 48),
                        item("gtceu:mv_electric_motor", 48),
                        item("gtceu:copper_hex_cable", 3))
                .fluidsIn(fluid("gtceu:rubber", 3456))
                .itemsOut(item("gtceu:mv_electric_pump", 64))
                .eu(120)
                .data("euTier", 2)
                .data("CATier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:mv_conveyor_module_rubber", 96)
                .itemsIn(item("gtceu:rubber_plate", 288), item("gtceu:mv_electric_motor", 96), item("gtceu:copper_hex_cable", 3))
                .itemsOut(item("gtceu:mv_conveyor_module", 64))
                .eu(120)
                .data("euTier", 2)
                .data("CATier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:mv_conveyor_module_sbr", 96)
                .itemsIn(item("gtceu:styrene_butadiene_rubber_plate", 288), item("gtceu:mv_electric_motor", 96), item("gtceu:copper_hex_cable", 3))
                .itemsOut(item("gtceu:mv_conveyor_module", 64))
                .eu(120)
                .data("euTier", 2)
                .data("CATier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:mv_conveyor_module_sr", 96)
                .itemsIn(item("gtceu:silicone_rubber_plate", 288), item("gtceu:mv_electric_motor", 96), item("gtceu:copper_hex_cable", 3))
                .itemsOut(item("gtceu:mv_conveyor_module", 64))
                .eu(120)
                .data("euTier", 2)
                .data("CATier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:mv_electric_piston", 96)
                .itemsIn(item("gtceu:double_aluminium_plate", 72),
                        item("gtceu:mv_electric_motor", 48),
                        item("gtceu:long_aluminium_rod", 48),
                        item("gtceu:aluminium_gear", 12),
                        item("gtceu:copper_hex_cable", 6))
                .itemsOut(item("gtceu:mv_electric_piston", 64))
                .eu(120)
                .data("euTier", 2)
                .data("CATier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:mv_robot_arm", 96)
                .itemsIn(item("gtceu:mv_electric_motor", 96),
                        item("gtceu:mv_electric_piston", 48),
                        item("gtceu:long_aluminium_rod", 48),
                        tag("gtceu:circuits/mv", 48),
                        item("gtceu:copper_hex_cable", 9))
                .itemsOut(item("gtceu:mv_robot_arm", 64))
                .eu(120)
                .data("euTier", 2)
                .data("CATier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:mv_field_generator", 96)
                .itemsIn(tag("gtceu:circuits/mv", 96), item("gtceu:aluminium_plate", 96), item("minecraft:ender_eye", 48))
                .fluidsIn(fluid("gtceu:magnesium_diboride", 55296))
                .itemsOut(item("gtceu:mv_field_generator", 64))
                .eu(120)
                .data("euTier", 2)
                .data("CATier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:mv_emitter", 96)
                .itemsIn(tag("gtceu:circuits/mv", 96), item("gtceu:flawless_emerald_gem", 48), item("gtceu:copper_hex_cable", 6))
                .fluidsIn(fluid("gtceu:electrum", 13824))
                .itemsOut(item("gtceu:mv_emitter", 64))
                .eu(120)
                .data("euTier", 2)
                .data("CATier", 2.0D)
                .save(sink);
        recipe(type, "gtceu:mv_sensor", 96)
                .itemsIn(item("gtceu:double_aluminium_plate", 96),
                        tag("gtceu:circuits/mv", 48),
                        item("gtceu:flawless_emerald_gem", 48),
                        item("gtceu:long_electrum_rod", 24))
                .itemsOut(item("gtceu:mv_sensor", 64))
                .eu(120)
                .data("euTier", 2)
                .data("CATier", 2.0D)
                .save(sink);
    }

    private static void part2(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:component_assembly_line");
        recipe(type, "gtceu:hv_electric_motor", 96)
                .itemsIn(item("gtceu:long_stainless_steel_rod", 48),
                        item("gtceu:electrum_hex_wire", 24),
                        item("gtceu:magnetic_steel_rod", 48),
                        item("gtceu:silver_hex_cable", 12))
                .itemsOut(item("gtceu:hv_electric_motor", 64))
                .eu(480)
                .data("euTier", 3)
                .data("CATier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:hv_electric_pump_sr", 96)
                .itemsIn(item("gtceu:steel_rotor", 48),
                        item("gtceu:steel_screw", 48),
                        item("gtceu:stainless_steel_normal_fluid_pipe", 48),
                        item("gtceu:hv_electric_motor", 48),
                        item("gtceu:gold_hex_cable", 3))
                .fluidsIn(fluid("gtceu:silicone_rubber", 3456))
                .itemsOut(item("gtceu:hv_electric_pump", 64))
                .eu(480)
                .data("euTier", 3)
                .data("CATier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:hv_electric_pump_sbr", 96)
                .itemsIn(item("gtceu:steel_rotor", 48),
                        item("gtceu:steel_screw", 48),
                        item("gtceu:stainless_steel_normal_fluid_pipe", 48),
                        item("gtceu:hv_electric_motor", 48),
                        item("gtceu:gold_hex_cable", 3))
                .fluidsIn(fluid("gtceu:styrene_butadiene_rubber", 3456))
                .itemsOut(item("gtceu:hv_electric_pump", 64))
                .eu(480)
                .data("euTier", 3)
                .data("CATier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:hv_electric_pump_rubber", 96)
                .itemsIn(item("gtceu:steel_rotor", 48),
                        item("gtceu:steel_screw", 48),
                        item("gtceu:stainless_steel_normal_fluid_pipe", 48),
                        item("gtceu:hv_electric_motor", 48),
                        item("gtceu:gold_hex_cable", 3))
                .fluidsIn(fluid("gtceu:rubber", 3456))
                .itemsOut(item("gtceu:hv_electric_pump", 64))
                .eu(480)
                .data("euTier", 3)
                .data("CATier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:hv_conveyor_module_rubber", 96)
                .itemsIn(item("gtceu:rubber_plate", 288), item("gtceu:hv_electric_motor", 96), item("gtceu:gold_hex_cable", 3))
                .itemsOut(item("gtceu:hv_conveyor_module", 64))
                .eu(480)
                .data("euTier", 3)
                .data("CATier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:hv_conveyor_module_sbr", 96)
                .itemsIn(item("gtceu:styrene_butadiene_rubber_plate", 288), item("gtceu:hv_electric_motor", 96), item("gtceu:gold_hex_cable", 3))
                .itemsOut(item("gtceu:hv_conveyor_module", 64))
                .eu(480)
                .data("euTier", 3)
                .data("CATier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:hv_conveyor_module_sr", 96)
                .itemsIn(item("gtceu:silicone_rubber_plate", 288), item("gtceu:hv_electric_motor", 96), item("gtceu:gold_hex_cable", 3))
                .itemsOut(item("gtceu:hv_conveyor_module", 64))
                .eu(480)
                .data("euTier", 3)
                .data("CATier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:hv_electric_piston", 96)
                .itemsIn(item("gtceu:double_stainless_steel_plate", 72),
                        item("gtceu:hv_electric_motor", 48),
                        item("gtceu:long_stainless_steel_rod", 48),
                        item("gtceu:stainless_steel_gear", 12),
                        item("gtceu:gold_hex_cable", 6))
                .itemsOut(item("gtceu:hv_electric_piston", 64))
                .eu(480)
                .data("euTier", 3)
                .data("CATier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:hv_robot_arm", 96)
                .itemsIn(item("gtceu:hv_electric_motor", 96),
                        item("gtceu:hv_electric_piston", 48),
                        item("gtceu:long_stainless_steel_rod", 48),
                        tag("gtceu:circuits/hv", 48),
                        item("gtceu:gold_hex_cable", 9))
                .itemsOut(item("gtceu:hv_robot_arm", 64))
                .eu(480)
                .data("euTier", 3)
                .data("CATier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:hv_field_generator", 96)
                .itemsIn(tag("gtceu:circuits/hv", 96), item("gtceu:stainless_steel_plate", 96), item("gtceu:quantum_eye", 48))
                .fluidsIn(fluid("gtceu:mercury_barium_calcium_cuprate", 55296))
                .itemsOut(item("gtceu:hv_field_generator", 64))
                .eu(480)
                .data("euTier", 3)
                .data("CATier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:hv_emitter", 96)
                .itemsIn(tag("gtceu:circuits/hv", 96), item("minecraft:ender_eye", 48), item("gtceu:gold_hex_cable", 6))
                .fluidsIn(fluid("gtceu:chromium", 13824))
                .itemsOut(item("gtceu:hv_emitter", 64))
                .eu(480)
                .data("euTier", 3)
                .data("CATier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:hv_sensor", 96)
                .itemsIn(item("gtceu:double_stainless_steel_plate", 96),
                        tag("gtceu:circuits/hv", 48),
                        item("minecraft:ender_eye", 48),
                        item("gtceu:chromium_rod", 48))
                .itemsOut(item("gtceu:hv_sensor", 64))
                .eu(480)
                .data("euTier", 3)
                .data("CATier", 3.0D)
                .save(sink);
        recipe(type, "gtceu:ev_electric_motor", 96)
                .itemsIn(item("gtceu:long_titanium_rod", 48),
                        item("gtceu:kanthal_hex_wire", 24),
                        item("gtceu:magnetic_neodymium_rod", 48),
                        item("gtceu:aluminium_hex_cable", 12))
                .itemsOut(item("gtceu:ev_electric_motor", 64))
                .eu(1920)
                .data("euTier", 4)
                .data("CATier", 4.0D)
                .save(sink);
        recipe(type, "gtceu:ev_electric_pump_sr", 96)
                .itemsIn(item("gtceu:stainless_steel_rotor", 48),
                        item("gtceu:stainless_steel_screw", 48),
                        item("gtceu:titanium_normal_fluid_pipe", 48),
                        item("gtceu:ev_electric_motor", 48),
                        item("gtceu:aluminium_hex_cable", 3))
                .fluidsIn(fluid("gtceu:silicone_rubber", 3456))
                .itemsOut(item("gtceu:ev_electric_pump", 64))
                .eu(1920)
                .data("euTier", 4)
                .data("CATier", 4.0D)
                .save(sink);
        recipe(type, "gtceu:ev_electric_pump_sbr", 96)
                .itemsIn(item("gtceu:stainless_steel_rotor", 48),
                        item("gtceu:stainless_steel_screw", 48),
                        item("gtceu:titanium_normal_fluid_pipe", 48),
                        item("gtceu:ev_electric_motor", 48),
                        item("gtceu:aluminium_hex_cable", 3))
                .fluidsIn(fluid("gtceu:styrene_butadiene_rubber", 3456))
                .itemsOut(item("gtceu:ev_electric_pump", 64))
                .eu(1920)
                .data("euTier", 4)
                .data("CATier", 4.0D)
                .save(sink);
        recipe(type, "gtceu:ev_electric_pump_rubber", 96)
                .itemsIn(item("gtceu:stainless_steel_rotor", 48),
                        item("gtceu:stainless_steel_screw", 48),
                        item("gtceu:titanium_normal_fluid_pipe", 48),
                        item("gtceu:ev_electric_motor", 48),
                        item("gtceu:aluminium_hex_cable", 3))
                .fluidsIn(fluid("gtceu:rubber", 3456))
                .itemsOut(item("gtceu:ev_electric_pump", 64))
                .eu(1920)
                .data("euTier", 4)
                .data("CATier", 4.0D)
                .save(sink);
        recipe(type, "gtceu:ev_conveyor_module_rubber", 96)
                .itemsIn(item("gtceu:rubber_plate", 288), item("gtceu:ev_electric_motor", 96), item("gtceu:aluminium_hex_cable", 3))
                .itemsOut(item("gtceu:ev_conveyor_module", 64))
                .eu(1920)
                .data("euTier", 4)
                .data("CATier", 4.0D)
                .save(sink);
        recipe(type, "gtceu:ev_conveyor_module_sbr", 96)
                .itemsIn(item("gtceu:styrene_butadiene_rubber_plate", 288), item("gtceu:ev_electric_motor", 96), item("gtceu:aluminium_hex_cable", 3))
                .itemsOut(item("gtceu:ev_conveyor_module", 64))
                .eu(1920)
                .data("euTier", 4)
                .data("CATier", 4.0D)
                .save(sink);
        recipe(type, "gtceu:ev_conveyor_module_sr", 96)
                .itemsIn(item("gtceu:silicone_rubber_plate", 288), item("gtceu:ev_electric_motor", 96), item("gtceu:aluminium_hex_cable", 3))
                .itemsOut(item("gtceu:ev_conveyor_module", 64))
                .eu(1920)
                .data("euTier", 4)
                .data("CATier", 4.0D)
                .save(sink);
        recipe(type, "gtceu:ev_electric_piston", 96)
                .itemsIn(item("gtceu:double_titanium_plate", 72),
                        item("gtceu:ev_electric_motor", 48),
                        item("gtceu:long_titanium_rod", 48),
                        item("gtceu:titanium_gear", 12),
                        item("gtceu:aluminium_hex_cable", 6))
                .itemsOut(item("gtceu:ev_electric_piston", 64))
                .eu(1920)
                .data("euTier", 4)
                .data("CATier", 4.0D)
                .save(sink);
        recipe(type, "gtceu:ev_robot_arm", 96)
                .itemsIn(item("gtceu:ev_electric_motor", 96),
                        item("gtceu:ev_electric_piston", 48),
                        item("gtceu:long_titanium_rod", 48),
                        tag("gtceu:circuits/ev", 48),
                        item("gtceu:aluminium_hex_cable", 9))
                .itemsOut(item("gtceu:ev_robot_arm", 64))
                .eu(1920)
                .data("euTier", 4)
                .data("CATier", 4.0D)
                .save(sink);
        recipe(type, "gtceu:ev_field_generator", 96)
                .itemsIn(tag("gtceu:circuits/ev", 96), item("gtceu:double_titanium_plate", 96), item("minecraft:nether_star", 48))
                .fluidsIn(fluid("gtceu:uranium_triplatinum", 55296))
                .itemsOut(item("gtceu:ev_field_generator", 64))
                .eu(1920)
                .data("euTier", 4)
                .data("CATier", 4.0D)
                .save(sink);
        recipe(type, "gtceu:ev_emitter", 96)
                .itemsIn(tag("gtceu:circuits/ev", 96), item("gtceu:quantum_eye", 48), item("gtceu:aluminium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:platinum", 13824))
                .itemsOut(item("gtceu:ev_emitter", 64))
                .eu(1920)
                .data("euTier", 4)
                .data("CATier", 4.0D)
                .save(sink);
        recipe(type, "gtceu:ev_sensor", 96)
                .itemsIn(item("gtceu:double_titanium_plate", 96),
                        tag("gtceu:circuits/ev", 48),
                        item("gtceu:quantum_eye", 48),
                        item("gtceu:long_platinum_rod", 24))
                .itemsOut(item("gtceu:ev_sensor", 64))
                .eu(1920)
                .data("euTier", 4)
                .data("CATier", 4.0D)
                .save(sink);
        recipe(type, "gtceu:iv_electric_motor", 96)
                .itemsIn(item("gtceu:long_tungsten_steel_rod", 48),
                        item("gtceu:graphene_hex_wire", 24),
                        item("gtceu:magnetic_neodymium_rod", 48),
                        item("gtceu:tungsten_hex_cable", 12))
                .itemsOut(item("gtceu:iv_electric_motor", 64))
                .eu(7680)
                .data("euTier", 5)
                .data("CATier", 5.0D)
                .save(sink);
        recipe(type, "gtceu:iv_electric_pump_sr", 96)
                .itemsIn(item("gtceu:tungsten_steel_rotor", 48),
                        item("gtceu:tungsten_steel_screw", 48),
                        item("gtceu:tungsten_steel_normal_fluid_pipe", 48),
                        item("gtceu:iv_electric_motor", 48),
                        item("gtceu:tungsten_hex_cable", 3))
                .fluidsIn(fluid("gtceu:silicone_rubber", 3456))
                .itemsOut(item("gtceu:iv_electric_pump", 64))
                .eu(7680)
                .data("euTier", 5)
                .data("CATier", 5.0D)
                .save(sink);
        recipe(type, "gtceu:iv_electric_pump_sbr", 96)
                .itemsIn(item("gtceu:tungsten_steel_rotor", 48),
                        item("gtceu:tungsten_steel_screw", 48),
                        item("gtceu:tungsten_steel_normal_fluid_pipe", 48),
                        item("gtceu:iv_electric_motor", 48),
                        item("gtceu:tungsten_hex_cable", 3))
                .fluidsIn(fluid("gtceu:styrene_butadiene_rubber", 3456))
                .itemsOut(item("gtceu:iv_electric_pump", 64))
                .eu(7680)
                .data("euTier", 5)
                .data("CATier", 5.0D)
                .save(sink);
        recipe(type, "gtceu:iv_conveyor_module_sbr", 96)
                .itemsIn(item("gtceu:styrene_butadiene_rubber_plate", 288), item("gtceu:iv_electric_motor", 96), item("gtceu:tungsten_hex_cable", 3))
                .itemsOut(item("gtceu:iv_conveyor_module", 64))
                .eu(7680)
                .data("euTier", 5)
                .data("CATier", 5.0D)
                .save(sink);
    }

    private static void part3(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:component_assembly_line");
        recipe(type, "gtceu:iv_conveyor_module_sr", 96)
                .itemsIn(item("gtceu:silicone_rubber_plate", 288), item("gtceu:iv_electric_motor", 96), item("gtceu:tungsten_hex_cable", 3))
                .itemsOut(item("gtceu:iv_conveyor_module", 64))
                .eu(7680)
                .data("euTier", 5)
                .data("CATier", 5.0D)
                .save(sink);
        recipe(type, "gtceu:iv_electric_piston", 96)
                .itemsIn(item("gtceu:iv_electric_motor", 48),
                        item("gtceu:long_tungsten_steel_rod", 48),
                        item("gtceu:dense_tungsten_steel_plate", 16),
                        item("gtceu:tungsten_steel_gear", 12),
                        item("gtceu:tungsten_hex_cable", 6))
                .itemsOut(item("gtceu:iv_electric_piston", 64))
                .eu(7680)
                .data("euTier", 5)
                .data("CATier", 5.0D)
                .save(sink);
        recipe(type, "gtceu:iv_robot_arm", 96)
                .itemsIn(item("gtceu:iv_electric_motor", 96),
                        item("gtceu:iv_electric_piston", 48),
                        item("gtceu:long_tungsten_steel_rod", 48),
                        tag("gtceu:circuits/iv", 48),
                        item("gtceu:tungsten_hex_cable", 9))
                .itemsOut(item("gtceu:iv_robot_arm", 64))
                .eu(7680)
                .data("euTier", 5)
                .data("CATier", 5.0D)
                .save(sink);
        recipe(type, "gtceu:iv_field_generator", 96)
                .itemsIn(tag("gtceu:circuits/iv", 96), item("gtceu:double_tungsten_steel_plate", 96), item("gtceu:quantum_star", 48))
                .fluidsIn(fluid("gtceu:samarium_iron_arsenic_oxide", 55296))
                .itemsOut(item("gtceu:iv_field_generator", 64))
                .eu(7680)
                .data("euTier", 5)
                .data("CATier", 5.0D)
                .save(sink);
        recipe(type, "gtceu:iv_emitter", 96)
                .itemsIn(tag("gtceu:circuits/iv", 96), item("gtceu:quantum_star", 48), item("gtceu:tungsten_hex_cable", 6))
                .fluidsIn(fluid("gtceu:iridium", 13824))
                .itemsOut(item("gtceu:iv_emitter", 64))
                .eu(7680)
                .data("euTier", 5)
                .data("CATier", 5.0D)
                .save(sink);
        recipe(type, "gtceu:iv_sensor", 96)
                .itemsIn(tag("gtceu:circuits/iv", 48),
                        item("gtceu:quantum_star", 48),
                        item("gtceu:long_iridium_rod", 24),
                        item("gtceu:dense_tungsten_steel_plate", 21))
                .itemsOut(item("gtceu:iv_sensor", 64))
                .eu(7680)
                .data("euTier", 5)
                .data("CATier", 5.0D)
                .save(sink);
        recipe(type, "gtceu:luv_electric_motor", 720)
                .itemsIn(catalyst(circuit(1)), item("gtceu:long_magnetic_samarium_rod", 48), item("gtceu:niobium_titanium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:soldering_alloy", 6912),
                        fluid("gtceu:lubricant", 12000),
                        fluid("gtceu:hsss", 20352),
                        fluid("gtceu:ruthenium", 36864),
                        fluid("gtceu:iridium", 18432))
                .itemsOut(item("gtceu:luv_electric_motor", 64))
                .eu(30720)
                .data("euTier", 6)
                .data("CATier", 6.0D)
                .save(sink);
        recipe(type, "gtceu:luv_electric_pump", 720)
                .itemsIn(catalyst(circuit(3)),
                        item("gtceu:double_hsss_plate", 48),
                        item("gtceu:luv_electric_motor", 48),
                        item("gtceu:niobium_titanium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:soldering_alloy", 6912),
                        fluid("gtceu:lubricant", 12000),
                        fluid("gtceu:silicone_rubber", 6912),
                        fluid("gtceu:niobium_titanium", 6912),
                        fluid("gtceu:hsss", 34560))
                .itemsOut(item("gtceu:luv_electric_pump", 64))
                .eu(30720)
                .data("euTier", 6)
                .data("CATier", 6.0D)
                .save(sink);
        recipe(type, "gtceu:luv_conveyor_module", 720)
                .itemsIn(catalyst(circuit(5)),
                        item("gtceu:luv_electric_motor", 96),
                        item("gtceu:double_hsss_plate", 48),
                        item("gtceu:niobium_titanium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:soldering_alloy", 6912),
                        fluid("gtceu:lubricant", 12000),
                        fluid("gtceu:styrene_butadiene_rubber", 55296),
                        fluid("gtceu:hsss", 22272))
                .itemsOut(item("gtceu:luv_conveyor_module", 64))
                .eu(30720)
                .data("euTier", 6)
                .data("CATier", 6.0D)
                .save(sink);
        recipe(type, "gtceu:luv_electric_piston", 720)
                .itemsIn(catalyst(circuit(2)),
                        item("gtceu:luv_electric_motor", 48),
                        item("gtceu:double_hsss_plate", 96),
                        item("gtceu:niobium_titanium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:soldering_alloy", 6912), fluid("gtceu:lubricant", 12000), fluid("gtceu:hsss", 74496))
                .itemsOut(item("gtceu:luv_electric_piston", 64))
                .eu(30720)
                .data("euTier", 6)
                .data("CATier", 6.0D)
                .save(sink);
        recipe(type, "gtceu:luv_robot_arm", 720)
                .itemsIn(catalyst(circuit(4)),
                        tag("gtceu:circuits/ev", 192),
                        tag("gtceu:circuits/iv", 96),
                        item("gtceu:luv_electric_motor", 96),
                        item("gtceu:luv_electric_piston", 48),
                        tag("gtceu:circuits/luv", 48),
                        item("gtceu:niobium_titanium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:soldering_alloy", 27648), fluid("gtceu:lubricant", 12000), fluid("gtceu:hsss", 76032))
                .itemsOut(item("gtceu:luv_robot_arm", 64))
                .eu(30720)
                .data("euTier", 6)
                .data("CATier", 6.0D)
                .save(sink);
        recipe(type, "gtceu:luv_field_generator", 720)
                .itemsIn(item("gtceu:double_hsss_plate", 144),
                        tag("gtceu:circuits/luv", 96),
                        item("gtceu:luv_emitter", 96),
                        item("gtceu:quantum_star", 48),
                        item("gtceu:hsss_frame", 48),
                        item("gtceu:niobium_titanium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:soldering_alloy", 27648), fluid("gtceu:indium_tin_barium_titanium_cuprate", 110592))
                .itemsOut(item("gtceu:luv_field_generator", 64))
                .eu(30720)
                .data("euTier", 6)
                .data("CATier", 6.0D)
                .save(sink);
        recipe(type, "gtceu:luv_emitter", 720)
                .itemsIn(catalyst(circuit(6)),
                        tag("gtceu:circuits/luv", 96),
                        item("gtceu:luv_electric_motor", 48),
                        item("gtceu:quantum_star", 48),
                        item("gtceu:hsss_frame", 48),
                        item("gtceu:niobium_titanium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:soldering_alloy", 13824),
                        fluid("gtceu:palladium", 165888),
                        fluid("gtceu:ruthenium", 18432),
                        fluid("gtceu:iridium", 9216))
                .itemsOut(item("gtceu:luv_emitter", 64))
                .eu(30720)
                .data("euTier", 6)
                .data("CATier", 6.0D)
                .save(sink);
        recipe(type, "gtceu:luv_sensor", 720)
                .itemsIn(catalyst(circuit(7)),
                        tag("gtceu:circuits/luv", 96),
                        item("gtceu:double_ruridit_plate", 96),
                        item("gtceu:luv_electric_motor", 48),
                        item("gtceu:quantum_star", 48),
                        item("gtceu:hsss_frame", 48),
                        item("gtceu:niobium_titanium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:soldering_alloy", 13824), fluid("gtceu:palladium", 165888))
                .itemsOut(item("gtceu:luv_sensor", 64))
                .eu(30720)
                .data("euTier", 6)
                .data("CATier", 6.0D)
                .save(sink);
        recipe(type, "gtceu:zpm_electric_motor", 720)
                .itemsIn(catalyst(circuit(1)), item("gtceu:long_magnetic_samarium_rod", 48), item("gtceu:vanadium_gallium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:soldering_alloy", 13824),
                        fluid("gtceu:lubricant", 24000),
                        fluid("gtceu:europium", 82944),
                        fluid("gtceu:osmiridium", 40704))
                .itemsOut(item("gtceu:zpm_electric_motor", 64))
                .eu(122880)
                .data("euTier", 7)
                .data("CATier", 7.0D)
                .save(sink);
        recipe(type, "gtceu:zpm_electric_pump", 720)
                .itemsIn(catalyst(circuit(3)),
                        item("gtceu:double_osmiridium_plate", 48),
                        item("gtceu:zpm_electric_motor", 48),
                        item("gtceu:vanadium_gallium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:soldering_alloy", 13824),
                        fluid("gtceu:lubricant", 24000),
                        fluid("gtceu:silicone_rubber", 13824),
                        fluid("gtceu:polybenzimidazole", 20736),
                        fluid("gtceu:osmiridium", 33792))
                .itemsOut(item("gtceu:zpm_electric_pump", 64))
                .eu(122880)
                .data("euTier", 7)
                .data("CATier", 7.0D)
                .save(sink);
        recipe(type, "gtceu:zpm_conveyor_module", 720)
                .itemsIn(catalyst(circuit(5)),
                        item("gtceu:zpm_electric_motor", 96),
                        item("gtceu:double_osmiridium_plate", 48),
                        item("gtceu:vanadium_gallium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:soldering_alloy", 13824),
                        fluid("gtceu:lubricant", 24000),
                        fluid("gtceu:styrene_butadiene_rubber", 110592),
                        fluid("gtceu:osmiridium", 22272))
                .itemsOut(item("gtceu:zpm_conveyor_module", 64))
                .eu(122880)
                .data("euTier", 7)
                .data("CATier", 7.0D)
                .save(sink);
        recipe(type, "gtceu:zpm_electric_piston", 720)
                .itemsIn(catalyst(circuit(2)),
                        item("gtceu:zpm_electric_motor", 48),
                        item("gtceu:double_osmiridium_plate", 96),
                        item("gtceu:vanadium_gallium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:soldering_alloy", 13824), fluid("gtceu:lubricant", 24000), fluid("gtceu:osmiridium", 74496))
                .itemsOut(item("gtceu:zpm_electric_piston", 64))
                .eu(122880)
                .data("euTier", 7)
                .data("CATier", 7.0D)
                .save(sink);
        recipe(type, "gtceu:zpm_robot_arm", 720)
                .itemsIn(catalyst(circuit(4)),
                        tag("gtceu:circuits/iv", 192),
                        tag("gtceu:circuits/luv", 96),
                        item("gtceu:zpm_electric_motor", 96),
                        item("gtceu:zpm_electric_piston", 48),
                        tag("gtceu:circuits/zpm", 48),
                        item("gtceu:vanadium_gallium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:soldering_alloy", 55296), fluid("gtceu:lubricant", 24000), fluid("gtceu:osmiridium", 76032))
                .itemsOut(item("gtceu:zpm_robot_arm", 64))
                .eu(122880)
                .data("euTier", 7)
                .data("CATier", 7.0D)
                .save(sink);
        recipe(type, "gtceu:zpm_field_generator", 720)
                .itemsIn(item("gtceu:double_naquadah_alloy_plate", 144),
                        tag("gtceu:circuits/zpm", 96),
                        item("gtceu:zpm_emitter", 96),
                        item("gtceu:quantum_star", 48),
                        item("gtceu:naquadah_alloy_frame", 48),
                        item("gtceu:vanadium_gallium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:soldering_alloy", 55296), fluid("gtceu:uranium_rhodium_dinaquadide", 110592))
                .itemsOut(item("gtceu:zpm_field_generator", 64))
                .eu(122880)
                .data("euTier", 7)
                .data("CATier", 7.0D)
                .save(sink);
        recipe(type, "gtceu:zpm_emitter", 720)
                .itemsIn(catalyst(circuit(6)),
                        tag("gtceu:circuits/zpm", 96),
                        item("gtceu:zpm_electric_motor", 48),
                        item("gtceu:quantum_star", 96),
                        item("gtceu:naquadah_alloy_frame", 48),
                        item("gtceu:vanadium_gallium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:soldering_alloy", 27648), fluid("gtceu:trinium", 165888), fluid("gtceu:osmiridium", 27648))
                .itemsOut(item("gtceu:zpm_emitter", 64))
                .eu(122880)
                .data("euTier", 7)
                .data("CATier", 7.0D)
                .save(sink);
        recipe(type, "gtceu:zpm_sensor", 720)
                .itemsIn(catalyst(circuit(7)),
                        tag("gtceu:circuits/zpm", 96),
                        item("gtceu:double_osmiridium_plate", 96),
                        item("gtceu:zpm_electric_motor", 48),
                        item("gtceu:quantum_star", 96),
                        item("gtceu:naquadah_alloy_frame", 48),
                        item("gtceu:vanadium_gallium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:soldering_alloy", 27648), fluid("gtceu:trinium", 165888))
                .itemsOut(item("gtceu:zpm_sensor", 64))
                .eu(122880)
                .data("euTier", 7)
                .data("CATier", 7.0D)
                .save(sink);
        recipe(type, "gtceu:uv_electric_motor", 720)
                .itemsIn(catalyst(circuit(1)), item("gtceu:yttrium_barium_cuprate_hex_cable", 6))
                .fluidsIn(fluid("gtceu:soldering_alloy", 27648),
                        fluid("gtceu:lubricant", 32000),
                        fluid("gtceu:americium", 110592),
                        fluid("gtceu:tritanium", 40704),
                        fluid("gtceu:naquadria", 27648),
                        fluid("gtceu:samarium", 6912))
                .itemsOut(item("gtceu:uv_electric_motor", 64))
                .eu(491520)
                .data("euTier", 8)
                .data("CATier", 8.0D)
                .save(sink);
        recipe(type, "gtceu:uv_electric_pump", 720)
                .itemsIn(catalyst(circuit(3)),
                        item("gtceu:naquadah_plate", 288),
                        item("gtceu:double_tritanium_plate", 48),
                        item("gtceu:uv_electric_motor", 48),
                        item("gtceu:yttrium_barium_cuprate_hex_cable", 6))
                .fluidsIn(fluid("gtceu:soldering_alloy", 27648),
                        fluid("gtceu:lubricant", 32000),
                        fluid("gtceu:silicone_rubber", 27648),
                        fluid("gtceu:tritanium", 6144),
                        fluid("gtceu:naquadria", 27648),
                        fluid("gtceu:naquadah_alloy", 27648))
                .itemsOut(item("gtceu:uv_electric_pump", 64))
                .eu(491520)
                .data("euTier", 8)
                .data("CATier", 8.0D)
                .save(sink);
        recipe(type, "gtceu:uv_conveyor_module", 720)
                .itemsIn(catalyst(circuit(5)),
                        item("gtceu:uv_electric_motor", 96),
                        item("gtceu:double_tritanium_plate", 48),
                        item("gtceu:yttrium_barium_cuprate_hex_cable", 6))
                .fluidsIn(fluid("gtceu:soldering_alloy", 27648),
                        fluid("gtceu:lubricant", 32000),
                        fluid("gtceu:styrene_butadiene_rubber", 165888),
                        fluid("gtceu:tritanium", 22272),
                        fluid("gtceu:naquadria", 27648))
                .itemsOut(item("gtceu:uv_conveyor_module", 64))
                .eu(491520)
                .data("euTier", 8)
                .data("CATier", 8.0D)
                .save(sink);
        recipe(type, "gtceu:uv_electric_piston", 720)
                .itemsIn(catalyst(circuit(2)),
                        item("gtceu:uv_electric_motor", 48),
                        item("gtceu:double_tritanium_plate", 96),
                        item("gtceu:yttrium_barium_cuprate_hex_cable", 6))
                .fluidsIn(fluid("gtceu:soldering_alloy", 27648),
                        fluid("gtceu:lubricant", 32000),
                        fluid("gtceu:tritanium", 33024),
                        fluid("gtceu:naquadah_alloy", 41472),
                        fluid("gtceu:naquadria", 27648))
                .itemsOut(item("gtceu:uv_electric_piston", 64))
                .eu(491520)
                .data("euTier", 8)
                .data("CATier", 8.0D)
                .save(sink);
        recipe(type, "gtceu:uv_robot_arm", 720)
                .itemsIn(catalyst(circuit(4)),
                        tag("gtceu:circuits/luv", 192),
                        tag("gtceu:circuits/zpm", 96),
                        item("gtceu:uv_electric_motor", 96),
                        item("gtceu:uv_electric_piston", 48),
                        tag("gtceu:circuits/uv", 48),
                        item("gtceu:yttrium_barium_cuprate_hex_cable", 12))
                .fluidsIn(fluid("gtceu:soldering_alloy", 82944),
                        fluid("gtceu:lubricant", 32000),
                        fluid("gtceu:tritanium", 76032),
                        fluid("gtceu:naquadria", 27648))
                .itemsOut(item("gtceu:uv_robot_arm", 64))
                .eu(491520)
                .data("euTier", 8)
                .data("CATier", 8.0D)
                .save(sink);
        recipe(type, "gtceu:uv_field_generator", 720)
                .itemsIn(item("gtceu:double_tritanium_plate", 144),
                        tag("gtceu:circuits/uv", 96),
                        item("gtceu:uv_emitter", 96),
                        item("gtceu:gravi_star", 48),
                        item("gtceu:tritanium_frame", 48),
                        item("gtceu:yttrium_barium_cuprate_hex_cable", 12))
                .fluidsIn(fluid("gtceu:soldering_alloy", 82944),
                        fluid("gtceu:enriched_naquadah_trinium_europium_duranide", 110592),
                        fluid("gtceu:naquadria", 27648))
                .itemsOut(item("gtceu:uv_field_generator", 64))
                .eu(491520)
                .data("euTier", 8)
                .data("CATier", 8.0D)
                .save(sink);
    }

    private static void part4(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:component_assembly_line");
        recipe(type, "gtceu:uv_emitter", 720)
                .itemsIn(catalyst(circuit(6)),
                        tag("gtceu:circuits/uv", 96),
                        item("gtceu:uv_electric_motor", 48),
                        item("gtceu:gravi_star", 48),
                        item("gtceu:tritanium_frame", 48),
                        item("gtceu:yttrium_barium_cuprate_hex_cable", 12))
                .fluidsIn(fluid("gtceu:soldering_alloy", 55296), fluid("gtceu:tritanium", 27648), fluid("gtceu:naquadria", 193536))
                .itemsOut(item("gtceu:uv_emitter", 64))
                .eu(491520)
                .data("euTier", 8)
                .data("CATier", 8.0D)
                .save(sink);
        recipe(type, "gtceu:uv_sensor", 720)
                .itemsIn(catalyst(circuit(7)),
                        tag("gtceu:circuits/uv", 96),
                        item("gtceu:double_tritanium_plate", 96),
                        item("gtceu:uv_electric_motor", 48),
                        item("gtceu:gravi_star", 48),
                        item("gtceu:tritanium_frame", 48),
                        item("gtceu:yttrium_barium_cuprate_hex_cable", 12))
                .fluidsIn(fluid("gtceu:soldering_alloy", 55296), fluid("gtceu:naquadria", 193536))
                .itemsOut(item("gtceu:uv_sensor", 64))
                .eu(491520)
                .data("euTier", 8)
                .data("CATier", 8.0D)
                .save(sink);
        recipe(type, "gtceu:uhv_electric_motor", 1200)
                .itemsIn(catalyst(circuit(1)), item("kubejs:magnetic_long_netherite_rod", 48), item("gtceu:europium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 24000),
                        fluid("gtceu:soldering_alloy", 48000),
                        fluid("gtceu:lubricant", 96000),
                        fluid("gtceu:abyssalalloy", 110592),
                        fluid("gtceu:highurabilityompoundteel", 27648),
                        fluid("gtceu:orichalcum", 40704))
                .itemsOut(item("gtceu:uhv_electric_motor", 64))
                .eu(1966080)
                .data("euTier", 9)
                .data("CATier", 9.0D)
                .save(sink);
        recipe(type, "gtceu:uhv_electric_pump", 1200)
                .itemsIn(catalyst(circuit(3)),
                        item("gtceu:double_orichalcum_plate", 48),
                        item("gtceu:uhv_electric_motor", 48),
                        item("gtceu:europium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 27648),
                        fluid("gtceu:soldering_alloy", 55296),
                        fluid("gtceu:lubricant", 96000),
                        fluid("gtceu:styrene_butadiene_rubber", 6912),
                        fluid("gtceu:orichalcum", 33792),
                        fluid("gtceu:highurabilityompoundteel", 27648),
                        fluid("gtceu:neutronium", 6912))
                .itemsOut(item("gtceu:uhv_electric_pump", 64))
                .eu(1966080)
                .data("euTier", 9)
                .data("CATier", 9.0D)
                .save(sink);
        recipe(type, "gtceu:uhv_conveyor_module", 1200)
                .itemsIn(catalyst(circuit(5)),
                        item("gtceu:uhv_electric_motor", 96),
                        item("gtceu:double_orichalcum_plate", 48),
                        item("gtceu:europium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 27648),
                        fluid("gtceu:lubricant", 96000),
                        fluid("gtceu:styrene_butadiene_rubber", 221184),
                        fluid("gtceu:orichalcum", 22272),
                        fluid("gtceu:highurabilityompoundteel", 27648),
                        fluid("gtceu:fluxed_electrum", 13824))
                .itemsOut(item("gtceu:uhv_conveyor_module", 64))
                .eu(1966080)
                .data("euTier", 9)
                .data("CATier", 9.0D)
                .save(sink);
        recipe(type, "gtceu:uhv_electric_piston", 1200)
                .itemsIn(catalyst(circuit(2)),
                        item("gtceu:uhv_electric_motor", 48),
                        item("gtceu:double_orichalcum_plate", 96),
                        item("gtceu:europium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 27648),
                        fluid("gtceu:soldering_alloy", 55296),
                        fluid("gtceu:lubricant", 96000),
                        fluid("gtceu:orichalcum", 74496),
                        fluid("gtceu:highurabilityompoundteel", 27648))
                .itemsOut(item("gtceu:uhv_electric_piston", 64))
                .eu(1966080)
                .data("euTier", 9)
                .data("CATier", 9.0D)
                .save(sink);
        recipe(type, "gtceu:uhv_robot_arm", 1200)
                .itemsIn(catalyst(circuit(4)),
                        tag("gtceu:circuits/zpm", 192),
                        tag("gtceu:circuits/uv", 96),
                        item("gtceu:uhv_electric_motor", 96),
                        item("gtceu:uhv_electric_piston", 48),
                        tag("gtceu:circuits/uhv", 48),
                        item("gtceu:europium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 27648),
                        fluid("gtceu:soldering_alloy", 55296),
                        fluid("gtceu:lubricant", 96000),
                        fluid("gtceu:orichalcum", 76032),
                        fluid("gtceu:highurabilityompoundteel", 27648))
                .itemsOut(item("gtceu:uhv_robot_arm", 64))
                .eu(1966080)
                .data("euTier", 9)
                .data("CATier", 9.0D)
                .save(sink);
        recipe(type, "gtceu:uhv_field_generator", 1200)
                .itemsIn(item("gtceu:double_neutronium_plate", 144),
                        tag("gtceu:circuits/uhv", 96),
                        item("gtceu:uhv_emitter", 96),
                        item("gtceu:gravi_star", 96),
                        item("gtceu:neutronium_frame", 48),
                        item("gtceu:europium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 55296),
                        fluid("gtceu:ruthenium_trinium_americium_neutronate", 110592),
                        fluid("gtceu:highurabilityompoundteel", 27648))
                .itemsOut(item("gtceu:uhv_field_generator", 64))
                .eu(1966080)
                .data("euTier", 9)
                .data("CATier", 9.0D)
                .save(sink);
        recipe(type, "gtceu:uhv_emitter", 1200)
                .itemsIn(catalyst(circuit(6)),
                        tag("gtceu:circuits/uhv", 96),
                        item("gtceu:uhv_electric_motor", 48),
                        item("gtceu:gravi_star", 96),
                        item("gtceu:neutronium_frame", 48),
                        item("gtceu:europium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 55296),
                        fluid("gtceu:soldering_alloy", 110592),
                        fluid("gtceu:orichalcum", 27648),
                        fluid("gtceu:abyssalalloy", 110492),
                        fluid("gtceu:fluxed_electrum", 110592),
                        fluid("gtceu:highurabilityompoundteel", 27648))
                .itemsOut(item("gtceu:uhv_emitter", 64))
                .eu(1966080)
                .data("euTier", 9)
                .data("CATier", 9.0D)
                .save(sink);
        recipe(type, "gtceu:uhv_sensor", 1200)
                .itemsIn(catalyst(circuit(7)),
                        tag("gtceu:circuits/uhv", 96),
                        item("gtceu:double_orichalcum_plate", 96),
                        item("gtceu:uhv_electric_motor", 48),
                        item("gtceu:gravi_star", 96),
                        item("gtceu:neutronium_frame", 48),
                        item("gtceu:europium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 55296),
                        fluid("gtceu:soldering_alloy", 11092),
                        fluid("gtceu:abyssalalloy", 110492),
                        fluid("gtceu:fluxed_electrum", 110592),
                        fluid("gtceu:highurabilityompoundteel", 27648))
                .itemsOut(item("gtceu:uhv_sensor", 64))
                .eu(1966080)
                .data("euTier", 9)
                .data("CATier", 9.0D)
                .save(sink);
        recipe(type, "gtceu:uev_electric_motor", 1200)
                .itemsIn(catalyst(circuit(1)), item("kubejs:magnetic_long_netherite_rod", 48), item("gtceu:mithril_hex_cable", 6))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 48000),
                        fluid("gtceu:soldering_alloy", 96000),
                        fluid("gtceu:lubricant", 192000),
                        fluid("gtceu:titansteel", 110592),
                        fluid("gtceu:bohrium", 27648),
                        fluid("gtceu:hastelloyx_78", 40704))
                .itemsOut(item("gtceu:uev_electric_motor", 64))
                .eu(7864320)
                .data("euTier", 10)
                .data("CATier", 10.0D)
                .save(sink);
        recipe(type, "gtceu:uev_electric_pump", 1200)
                .itemsIn(catalyst(circuit(3)),
                        item("gtceu:double_hastelloyx_78_plate", 48),
                        item("gtceu:uev_electric_motor", 48),
                        item("gtceu:mithril_hex_cable", 6))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 55296),
                        fluid("gtceu:soldering_alloy", 110592),
                        fluid("gtceu:lubricant", 192000),
                        fluid("gtceu:styrene_butadiene_rubber", 13824),
                        fluid("gtceu:hastelloyx_78", 33792),
                        fluid("gtceu:bohrium", 27648),
                        fluid("gtceu:neutronium", 6912))
                .itemsOut(item("gtceu:uev_electric_pump", 64))
                .eu(7864320)
                .data("euTier", 10)
                .data("CATier", 10.0D)
                .save(sink);
        recipe(type, "gtceu:uev_conveyor_module", 1200)
                .itemsIn(catalyst(circuit(5)),
                        item("gtceu:uev_electric_motor", 96),
                        item("gtceu:double_hastelloyx_78_plate", 48),
                        item("gtceu:mithril_hex_cable", 6))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 55296),
                        fluid("gtceu:lubricant", 192000),
                        fluid("gtceu:styrene_butadiene_rubber", 276480),
                        fluid("gtceu:hastelloyx_78", 22272),
                        fluid("gtceu:bohrium", 27648),
                        fluid("gtceu:dalisenite", 13824))
                .itemsOut(item("gtceu:uev_conveyor_module", 64))
                .eu(7864320)
                .data("euTier", 10)
                .data("CATier", 10.0D)
                .save(sink);
        recipe(type, "gtceu:uev_electric_piston", 1200)
                .itemsIn(catalyst(circuit(2)),
                        item("gtceu:uev_electric_motor", 48),
                        item("gtceu:double_hastelloyx_78_plate", 96),
                        item("gtceu:mithril_hex_cable", 6))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 55296),
                        fluid("gtceu:soldering_alloy", 110592),
                        fluid("gtceu:lubricant", 192000),
                        fluid("gtceu:hastelloyx_78", 74496),
                        fluid("gtceu:bohrium", 27648))
                .itemsOut(item("gtceu:uev_electric_piston", 64))
                .eu(7864320)
                .data("euTier", 10)
                .data("CATier", 10.0D)
                .save(sink);
        recipe(type, "gtceu:uev_robot_arm", 1200)
                .itemsIn(catalyst(circuit(4)),
                        tag("gtceu:circuits/uv", 192),
                        tag("gtceu:circuits/uhv", 96),
                        item("gtceu:uev_electric_motor", 96),
                        item("gtceu:uev_electric_piston", 48),
                        tag("gtceu:circuits/uev", 48),
                        item("gtceu:mithril_hex_cable", 12))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 55296),
                        fluid("gtceu:soldering_alloy", 110592),
                        fluid("gtceu:lubricant", 192000),
                        fluid("gtceu:hastelloyx_78", 76032),
                        fluid("gtceu:bohrium", 27648))
                .itemsOut(item("gtceu:uev_robot_arm", 64))
                .eu(7864320)
                .data("euTier", 10)
                .data("CATier", 10.0D)
                .save(sink);
        recipe(type, "gtceu:uev_field_generator", 1200)
                .itemsIn(item("gtceu:double_quantanium_plate", 144),
                        tag("gtceu:circuits/uev", 96),
                        item("gtceu:uev_emitter", 96),
                        item("gtceu:gravi_star", 192),
                        item("gtceu:quantanium_frame", 48),
                        item("gtceu:mithril_hex_cable", 12))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 110592),
                        fluid("gtceu:soldering_alloy", 221184),
                        fluid("gtceu:enderite", 110592),
                        fluid("gtceu:bohrium", 27648))
                .itemsOut(item("gtceu:uev_field_generator", 64))
                .eu(7864320)
                .data("euTier", 10)
                .data("CATier", 10.0D)
                .save(sink);
        recipe(type, "gtceu:uev_emitter", 1200)
                .itemsIn(catalyst(circuit(6)),
                        tag("gtceu:circuits/uev", 96),
                        item("gtceu:uev_electric_motor", 48),
                        item("gtceu:gravi_star", 192),
                        item("gtceu:quantanium_frame", 48),
                        item("gtceu:mithril_hex_cable", 12))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 110592),
                        fluid("gtceu:soldering_alloy", 221184),
                        fluid("gtceu:hastelloyx_78", 27648),
                        fluid("gtceu:titansteel", 110492),
                        fluid("gtceu:dalisenite", 110592),
                        fluid("gtceu:bohrium", 27648))
                .itemsOut(item("gtceu:uev_emitter", 64))
                .eu(7864320)
                .data("euTier", 10)
                .data("CATier", 10.0D)
                .save(sink);
        recipe(type, "gtceu:uev_sensor", 1200)
                .itemsIn(catalyst(circuit(7)),
                        tag("gtceu:circuits/uev", 96),
                        item("gtceu:double_hastelloyx_78_plate", 96),
                        item("gtceu:uev_electric_motor", 48),
                        item("gtceu:gravi_star", 192),
                        item("gtceu:quantanium_frame", 48),
                        item("gtceu:mithril_hex_cable", 12))
                .fluidsIn(fluid("gtceu:mutated_living_solder", 110592),
                        fluid("gtceu:soldering_alloy", 221184),
                        fluid("gtceu:titansteel", 110592),
                        fluid("gtceu:dalisenite", 110592),
                        fluid("gtceu:bohrium", 27648))
                .itemsOut(item("gtceu:uev_sensor", 64))
                .eu(7864320)
                .data("euTier", 10)
                .data("CATier", 10.0D)
                .save(sink);
        recipe(type, "gtceu:uiv_electric_motor", 1200)
                .itemsIn(catalyst(circuit(1)), item("gtceu:long_attuned_tengam_rod", 48), item("gtceu:neutronium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 96000),
                        fluid("gtceu:soldering_alloy", 192000),
                        fluid("gtceu:lubricant", 384000),
                        fluid("gtceu:adamantine", 110592),
                        fluid("gtceu:taranium", 27648),
                        fluid("gtceu:infuscolium", 40704))
                .itemsOut(item("gtceu:uiv_electric_motor", 64))
                .eu(31457280)
                .data("euTier", 11)
                .data("CATier", 11.0D)
                .save(sink);
        recipe(type, "gtceu:uiv_electric_pump", 1200)
                .itemsIn(catalyst(circuit(3)),
                        item("gtceu:double_infuscolium_plate", 48),
                        item("gtceu:uiv_electric_motor", 48),
                        item("gtceu:neutronium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 110592),
                        fluid("gtceu:soldering_alloy", 221184),
                        fluid("gtceu:lubricant", 384000),
                        fluid("gtceu:styrene_butadiene_rubber", 27648),
                        fluid("gtceu:infuscolium", 33792),
                        fluid("gtceu:taranium", 27648),
                        fluid("gtceu:neutronium", 6912))
                .itemsOut(item("gtceu:uiv_electric_pump", 64))
                .eu(31457280)
                .data("euTier", 11)
                .data("CATier", 11.0D)
                .save(sink);
        recipe(type, "gtceu:uiv_conveyor_module", 1200)
                .itemsIn(catalyst(circuit(5)),
                        item("gtceu:uiv_electric_motor", 96),
                        item("gtceu:double_infuscolium_plate", 48),
                        item("gtceu:neutronium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 110592),
                        fluid("gtceu:lubricant", 384000),
                        fluid("gtceu:styrene_butadiene_rubber", 387072),
                        fluid("gtceu:infuscolium", 22272),
                        fluid("gtceu:taranium", 27648),
                        fluid("gtceu:arceusalloy2b", 13824))
                .itemsOut(item("gtceu:uiv_conveyor_module", 64))
                .eu(31457280)
                .data("euTier", 11)
                .data("CATier", 11.0D)
                .save(sink);
        recipe(type, "gtceu:uiv_electric_piston", 1200)
                .itemsIn(catalyst(circuit(2)),
                        item("gtceu:uiv_electric_motor", 48),
                        item("gtceu:double_infuscolium_plate", 96),
                        item("gtceu:neutronium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 110592),
                        fluid("gtceu:soldering_alloy", 221184),
                        fluid("gtceu:lubricant", 384000),
                        fluid("gtceu:infuscolium", 74496),
                        fluid("gtceu:taranium", 27648))
                .itemsOut(item("gtceu:uiv_electric_piston", 64))
                .eu(31457280)
                .data("euTier", 11)
                .data("CATier", 11.0D)
                .save(sink);
        recipe(type, "gtceu:uiv_robot_arm", 1200)
                .itemsIn(catalyst(circuit(4)),
                        tag("gtceu:circuits/uhv", 192),
                        tag("gtceu:circuits/uev", 96),
                        item("gtceu:uiv_electric_motor", 96),
                        item("gtceu:uiv_electric_piston", 48),
                        tag("gtceu:circuits/uiv", 48),
                        item("gtceu:neutronium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 110592),
                        fluid("gtceu:soldering_alloy", 221184),
                        fluid("gtceu:lubricant", 384000),
                        fluid("gtceu:infuscolium", 76032),
                        fluid("gtceu:taranium", 27648))
                .itemsOut(item("gtceu:uiv_robot_arm", 64))
                .eu(31457280)
                .data("euTier", 11)
                .data("CATier", 11.0D)
                .save(sink);
        recipe(type, "gtceu:uiv_field_generator", 1200)
                .itemsIn(item("gtceu:double_adamantium_plate", 144),
                        tag("gtceu:circuits/uiv", 96),
                        item("gtceu:uiv_emitter", 96),
                        item("kubejs:unstable_star", 48),
                        item("gtceu:adamantium_frame", 48),
                        item("gtceu:neutronium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 221184),
                        fluid("gtceu:soldering_alloy", 442368),
                        fluid("gtceu:echoite", 110592),
                        fluid("gtceu:taranium", 27648))
                .itemsOut(item("gtceu:uiv_field_generator", 64))
                .eu(31457280)
                .data("euTier", 11)
                .data("CATier", 11.0D)
                .save(sink);
        recipe(type, "gtceu:uiv_emitter", 1200)
                .itemsIn(catalyst(circuit(6)),
                        tag("gtceu:circuits/uiv", 96),
                        item("gtceu:uiv_electric_motor", 48),
                        item("kubejs:unstable_star", 48),
                        item("gtceu:adamantium_frame", 48),
                        item("gtceu:neutronium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 221184),
                        fluid("gtceu:soldering_alloy", 442368),
                        fluid("gtceu:infuscolium", 27648),
                        fluid("gtceu:adamantine", 110492),
                        fluid("gtceu:arceusalloy2b", 110592),
                        fluid("gtceu:taranium", 27648))
                .itemsOut(item("gtceu:uiv_emitter", 64))
                .eu(31457280)
                .data("euTier", 11)
                .data("CATier", 11.0D)
                .save(sink);
        recipe(type, "gtceu:uiv_sensor", 1200)
                .itemsIn(catalyst(circuit(7)),
                        tag("gtceu:circuits/uiv", 96),
                        item("gtceu:double_infuscolium_plate", 96),
                        item("gtceu:uiv_electric_motor", 48),
                        item("kubejs:unstable_star", 48),
                        item("gtceu:adamantium_frame", 48),
                        item("gtceu:neutronium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 221184),
                        fluid("gtceu:soldering_alloy", 442368),
                        fluid("gtceu:adamantine", 110592),
                        fluid("gtceu:arceusalloy2b", 110592),
                        fluid("gtceu:taranium", 27648))
                .itemsOut(item("gtceu:uiv_sensor", 64))
                .eu(31457280)
                .data("euTier", 11)
                .data("CATier", 11.0D)
                .save(sink);
        recipe(type, "gtceu:uxv_electric_motor", 1200)
                .itemsIn(catalyst(circuit(1)), item("gtceu:long_attuned_tengam_rod", 48), item("gtceu:taranium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 192000),
                        fluid("gtceu:soldering_alloy", 384000),
                        fluid("gtceu:lubricant", 768000),
                        fluid("gtceu:naquadriatictaranium", 110592),
                        fluid("gtceu:astraltitanium", 27648),
                        fluid("gtceu:hastelloyk_243", 40704))
                .itemsOut(item("gtceu:uxv_electric_motor", 64))
                .eu(125829120)
                .data("euTier", 12)
                .data("CATier", 12.0D)
                .save(sink);
        recipe(type, "gtceu:uxv_electric_pump", 1200)
                .itemsIn(catalyst(circuit(3)),
                        item("gtceu:double_hastelloyk_243_plate", 48),
                        item("gtceu:uxv_electric_motor", 48),
                        item("gtceu:taranium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 221184),
                        fluid("gtceu:soldering_alloy", 442368),
                        fluid("gtceu:lubricant", 768000),
                        fluid("gtceu:styrene_butadiene_rubber", 55296),
                        fluid("gtceu:hastelloyk_243", 33792),
                        fluid("gtceu:astraltitanium", 27648),
                        fluid("gtceu:neutronium", 6912))
                .itemsOut(item("gtceu:uxv_electric_pump", 64))
                .eu(125829120)
                .data("euTier", 12)
                .data("CATier", 12.0D)
                .save(sink);
    }

    private static void part5(Consumer<GTRecipeBuilder> sink) {
        var type = machine("gtceu:component_assembly_line");
        recipe(type, "gtceu:uxv_conveyor_module", 1200)
                .itemsIn(catalyst(circuit(5)),
                        item("gtceu:uxv_electric_motor", 96),
                        item("gtceu:double_hastelloyk_243_plate", 48),
                        item("gtceu:taranium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 221184),
                        fluid("gtceu:lubricant", 768000),
                        fluid("gtceu:styrene_butadiene_rubber", 608256),
                        fluid("gtceu:hastelloyk_243", 22272),
                        fluid("gtceu:astraltitanium", 27648),
                        fluid("gtceu:titan_precision_steel", 13824))
                .itemsOut(item("gtceu:uxv_conveyor_module", 64))
                .eu(125829120)
                .data("euTier", 12)
                .data("CATier", 12.0D)
                .save(sink);
        recipe(type, "gtceu:uxv_electric_piston", 1200)
                .itemsIn(catalyst(circuit(2)),
                        item("gtceu:uxv_electric_motor", 48),
                        item("gtceu:double_hastelloyk_243_plate", 96),
                        item("gtceu:taranium_hex_cable", 6))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 221184),
                        fluid("gtceu:soldering_alloy", 442368),
                        fluid("gtceu:lubricant", 768000),
                        fluid("gtceu:hastelloyk_243", 74496),
                        fluid("gtceu:astraltitanium", 27648))
                .itemsOut(item("gtceu:uxv_electric_piston", 64))
                .eu(125829120)
                .data("euTier", 12)
                .data("CATier", 12.0D)
                .save(sink);
        recipe(type, "gtceu:uxv_robot_arm", 1200)
                .itemsIn(catalyst(circuit(4)),
                        tag("gtceu:circuits/uev", 192),
                        tag("gtceu:circuits/uiv", 96),
                        item("gtceu:uxv_electric_motor", 96),
                        item("gtceu:uxv_electric_piston", 48),
                        tag("gtceu:circuits/uxv", 48),
                        item("gtceu:taranium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 221184),
                        fluid("gtceu:soldering_alloy", 442368),
                        fluid("gtceu:lubricant", 768000),
                        fluid("gtceu:hastelloyk_243", 76032),
                        fluid("gtceu:astraltitanium", 27648))
                .itemsOut(item("gtceu:uxv_robot_arm", 64))
                .eu(125829120)
                .data("euTier", 12)
                .data("CATier", 12.0D)
                .save(sink);
        recipe(type, "gtceu:uxv_field_generator", 1200)
                .itemsIn(item("gtceu:double_vibranium_plate", 144),
                        tag("gtceu:circuits/uxv", 96),
                        item("gtceu:uxv_emitter", 96),
                        item("kubejs:unstable_star", 96),
                        item("gtceu:vibranium_frame", 48),
                        item("gtceu:taranium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 442368),
                        fluid("gtceu:soldering_alloy", 884736),
                        fluid("gtceu:legendarium", 110592),
                        fluid("gtceu:astraltitanium", 27648))
                .itemsOut(item("gtceu:uxv_field_generator", 64))
                .eu(125829120)
                .data("euTier", 12)
                .data("CATier", 12.0D)
                .save(sink);
        recipe(type, "gtceu:uxv_emitter", 1200)
                .itemsIn(catalyst(circuit(6)),
                        tag("gtceu:circuits/uxv", 96),
                        item("gtceu:uxv_electric_motor", 48),
                        item("kubejs:unstable_star", 96),
                        item("gtceu:vibranium_frame", 48),
                        item("gtceu:taranium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 442368),
                        fluid("gtceu:soldering_alloy", 884736),
                        fluid("gtceu:hastelloyk_243", 27648),
                        fluid("gtceu:naquadriatictaranium", 110492),
                        fluid("gtceu:titan_precision_steel", 110592),
                        fluid("gtceu:astraltitanium", 27648))
                .itemsOut(item("gtceu:uxv_emitter", 64))
                .eu(125829120)
                .data("euTier", 12)
                .data("CATier", 12.0D)
                .save(sink);
        recipe(type, "gtceu:uxv_sensor", 1200)
                .itemsIn(catalyst(circuit(7)),
                        tag("gtceu:circuits/uxv", 96),
                        item("gtceu:double_hastelloyk_243_plate", 96),
                        item("gtceu:uxv_electric_motor", 48),
                        item("kubejs:unstable_star", 96),
                        item("gtceu:vibranium_frame", 48),
                        item("gtceu:taranium_hex_cable", 12))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 442368),
                        fluid("gtceu:soldering_alloy", 884736),
                        fluid("gtceu:naquadriatictaranium", 110592),
                        fluid("gtceu:titan_precision_steel", 110592),
                        fluid("gtceu:astraltitanium", 27648))
                .itemsOut(item("gtceu:uxv_sensor", 64))
                .eu(125829120)
                .data("euTier", 12)
                .data("CATier", 12.0D)
                .save(sink);
        recipe(type, "gtceu:opv_electric_motor", 1200)
                .itemsIn(catalyst(circuit(1)), item("gtceu:long_attuned_tengam_rod", 48), item("gtceu:crystalmatrix_hex_cable", 6))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 384000),
                        fluid("gtceu:soldering_alloy", 768000),
                        fluid("gtceu:lubricant", 1536000),
                        fluid("gtceu:starmetal", 110592),
                        fluid("gtceu:celestialtungsten", 27648),
                        fluid("gtceu:vibramantium", 40704))
                .itemsOut(item("gtceu:opv_electric_motor", 64))
                .eu(503316480)
                .data("euTier", 13)
                .data("CATier", 13.0D)
                .save(sink);
        recipe(type, "gtceu:opv_electric_pump", 1200)
                .itemsIn(catalyst(circuit(3)),
                        item("gtceu:double_vibramantium_plate", 48),
                        item("gtceu:opv_electric_motor", 48),
                        item("gtceu:crystalmatrix_hex_cable", 6))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 442368),
                        fluid("gtceu:soldering_alloy", 884736),
                        fluid("gtceu:lubricant", 1536000),
                        fluid("gtceu:styrene_butadiene_rubber", 110592),
                        fluid("gtceu:vibramantium", 33792),
                        fluid("gtceu:celestialtungsten", 27648),
                        fluid("gtceu:neutronium", 6912))
                .itemsOut(item("gtceu:opv_electric_pump", 64))
                .eu(503316480)
                .data("euTier", 13)
                .data("CATier", 13.0D)
                .save(sink);
        recipe(type, "gtceu:opv_conveyor_module", 1200)
                .itemsIn(catalyst(circuit(5)),
                        item("gtceu:opv_electric_motor", 96),
                        item("gtceu:double_vibramantium_plate", 48),
                        item("gtceu:crystalmatrix_hex_cable", 6))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 442368),
                        fluid("gtceu:lubricant", 1536000),
                        fluid("gtceu:styrene_butadiene_rubber", 1050624),
                        fluid("gtceu:vibramantium", 22272),
                        fluid("gtceu:celestialtungsten", 27648),
                        fluid("gtceu:hikarium", 13824))
                .itemsOut(item("gtceu:opv_conveyor_module", 64))
                .eu(503316480)
                .data("euTier", 13)
                .data("CATier", 13.0D)
                .save(sink);
        recipe(type, "gtceu:opv_electric_piston", 1200)
                .itemsIn(catalyst(circuit(2)),
                        item("gtceu:opv_electric_motor", 48),
                        item("gtceu:double_vibramantium_plate", 96),
                        item("gtceu:crystalmatrix_hex_cable", 6))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 442368),
                        fluid("gtceu:soldering_alloy", 884736),
                        fluid("gtceu:lubricant", 1536000),
                        fluid("gtceu:vibramantium", 74496),
                        fluid("gtceu:celestialtungsten", 27648))
                .itemsOut(item("gtceu:opv_electric_piston", 64))
                .eu(503316480)
                .data("euTier", 13)
                .data("CATier", 13.0D)
                .save(sink);
        recipe(type, "gtceu:opv_robot_arm", 1200)
                .itemsIn(catalyst(circuit(4)),
                        tag("gtceu:circuits/uiv", 192),
                        tag("gtceu:circuits/uxv", 96),
                        item("gtceu:opv_electric_motor", 96),
                        item("gtceu:opv_electric_piston", 48),
                        tag("gtceu:circuits/opv", 48),
                        item("gtceu:crystalmatrix_hex_cable", 12))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 442368),
                        fluid("gtceu:soldering_alloy", 884736),
                        fluid("gtceu:lubricant", 1536000),
                        fluid("gtceu:vibramantium", 76032),
                        fluid("gtceu:celestialtungsten", 27648))
                .itemsOut(item("gtceu:opv_robot_arm", 64))
                .eu(503316480)
                .data("euTier", 13)
                .data("CATier", 13.0D)
                .save(sink);
        recipe(type, "gtceu:opv_field_generator", 1200)
                .itemsIn(item("gtceu:double_draconium_plate", 144),
                        tag("gtceu:circuits/opv", 96),
                        item("gtceu:opv_emitter", 96),
                        item("kubejs:unstable_star", 192),
                        item("gtceu:draconium_frame", 48),
                        item("gtceu:crystalmatrix_hex_cable", 12))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 884736),
                        fluid("gtceu:soldering_alloy", 1769472),
                        fluid("gtceu:draconiumawakened", 110592),
                        fluid("gtceu:celestialtungsten", 27648))
                .itemsOut(item("gtceu:opv_field_generator", 64))
                .eu(503316480)
                .data("euTier", 13)
                .data("CATier", 13.0D)
                .save(sink);
        recipe(type, "gtceu:opv_emitter", 1200)
                .itemsIn(catalyst(circuit(6)),
                        tag("gtceu:circuits/opv", 96),
                        item("gtceu:opv_electric_motor", 48),
                        item("kubejs:unstable_star", 192),
                        item("gtceu:draconium_frame", 48),
                        item("gtceu:crystalmatrix_hex_cable", 12))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 884736),
                        fluid("gtceu:soldering_alloy", 1769472),
                        fluid("gtceu:vibramantium", 27648),
                        fluid("gtceu:starmetal", 110492),
                        fluid("gtceu:hikarium", 110592),
                        fluid("gtceu:celestialtungsten", 27648))
                .itemsOut(item("gtceu:opv_emitter", 64))
                .eu(503316480)
                .data("euTier", 13)
                .data("CATier", 13.0D)
                .save(sink);
        recipe(type, "gtceu:opv_sensor", 1200)
                .itemsIn(catalyst(circuit(7)),
                        tag("gtceu:circuits/opv", 96),
                        item("gtceu:double_vibramantium_plate", 96),
                        item("gtceu:opv_electric_motor", 48),
                        item("kubejs:unstable_star", 192),
                        item("gtceu:draconium_frame", 48),
                        item("gtceu:crystalmatrix_hex_cable", 12))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 884736),
                        fluid("gtceu:soldering_alloy", 1769472),
                        fluid("gtceu:starmetal", 110592),
                        fluid("gtceu:hikarium", 110592),
                        fluid("gtceu:celestialtungsten", 27648))
                .itemsOut(item("gtceu:opv_sensor", 64))
                .eu(503316480)
                .data("euTier", 13)
                .data("CATier", 13.0D)
                .save(sink);
        recipe(type, "gtlcore:max_electric_motor", 1200)
                .itemsIn(catalyst(circuit(1)), item("gtceu:long_magmatter_rod", 48), item("gtceu:cosmicneutronium_hex_cable", 48))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 768000),
                        fluid("gtceu:soldering_alloy", 1536000),
                        fluid("gtceu:lubricant", 3072000),
                        fluid("gtceu:black_dwarf_mtter", 110592),
                        fluid("gtceu:white_dwarf_mtter", 110592),
                        fluid("gtceu:infinity", 27648),
                        fluid("gtceu:transcendentmetal", 81408))
                .itemsOut(item("gtlcore:max_electric_motor", 64))
                .eu(2013265920)
                .data("euTier", 14)
                .data("CATier", 14.0D)
                .save(sink);
        recipe(type, "gtlcore:max_electric_pump", 1200)
                .itemsIn(catalyst(circuit(3)),
                        item("gtceu:double_transcendentmetal_plate", 96),
                        item("gtlcore:max_electric_motor", 48),
                        item("gtceu:cosmicneutronium_hex_cable", 48))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 884736),
                        fluid("gtceu:soldering_alloy", 1769472),
                        fluid("gtceu:lubricant", 3072000),
                        fluid("gtceu:styrene_butadiene_rubber", 110592),
                        fluid("gtceu:transcendentmetal", 33792),
                        fluid("gtceu:black_dwarf_mtter", 110592),
                        fluid("gtceu:white_dwarf_mtter", 110592),
                        fluid("gtceu:infinity", 41472),
                        fluid("gtceu:neutronium", 442368))
                .itemsOut(item("gtlcore:max_electric_pump", 64))
                .eu(2013265920)
                .data("euTier", 14)
                .data("CATier", 14.0D)
                .save(sink);
        recipe(type, "gtlcore:max_conveyor_module", 1200)
                .itemsIn(catalyst(circuit(5)),
                        item("gtlcore:max_electric_motor", 96),
                        item("gtceu:double_transcendentmetal_plate", 96),
                        item("gtceu:cosmicneutronium_hex_cable", 48))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 884736),
                        fluid("gtceu:lubricant", 3072000),
                        fluid("gtceu:styrene_butadiene_rubber", 1050624),
                        fluid("gtceu:transcendentmetal", 44544),
                        fluid("gtceu:black_dwarf_mtter", 110592),
                        fluid("gtceu:white_dwarf_mtter", 110592),
                        fluid("gtceu:infinity", 27648))
                .itemsOut(item("gtlcore:max_conveyor_module", 64))
                .eu(2013265920)
                .data("euTier", 14)
                .data("CATier", 14.0D)
                .save(sink);
        recipe(type, "gtlcore:max_electric_piston", 1200)
                .itemsIn(catalyst(circuit(2)),
                        item("gtlcore:max_electric_motor", 48),
                        item("gtceu:double_transcendentmetal_plate", 192),
                        item("gtceu:cosmicneutronium_hex_cable", 48))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 884736),
                        fluid("gtceu:soldering_alloy", 1769472),
                        fluid("gtceu:lubricant", 3072000),
                        fluid("gtceu:transcendentmetal", 148992),
                        fluid("gtceu:infinity", 27648))
                .itemsOut(item("gtlcore:max_electric_piston", 64))
                .eu(2013265920)
                .data("euTier", 14)
                .data("CATier", 14.0D)
                .save(sink);
        recipe(type, "gtlcore:max_robot_arm", 1200)
                .itemsIn(catalyst(circuit(4)),
                        tag("gtceu:circuits/uxv", 192),
                        tag("gtceu:circuits/opv", 96),
                        item("gtlcore:max_electric_motor", 192),
                        item("gtlcore:max_electric_piston", 48),
                        tag("gtceu:circuits/max", 48),
                        item("gtceu:cosmicneutronium_hex_cable", 96))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 884736),
                        fluid("gtceu:soldering_alloy", 1769472),
                        fluid("gtceu:lubricant", 3072000),
                        fluid("gtceu:transcendentmetal", 152064),
                        fluid("gtceu:infinity", 27648))
                .itemsOut(item("gtlcore:max_robot_arm", 64))
                .eu(2013265920)
                .data("euTier", 14)
                .data("CATier", 14.0D)
                .save(sink);
        recipe(type, "gtlcore:max_field_generator", 1200)
                .itemsIn(item("gtceu:double_chaos_plate", 288),
                        tag("gtceu:circuits/max", 96),
                        item("gtlcore:max_emitter", 96),
                        item("kubejs:nuclear_star", 192),
                        item("gtceu:infinity_frame", 48),
                        item("gtceu:fine_cosmic_wire", 3072),
                        item("gtceu:cosmicneutronium_hex_cable", 96))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 1769472),
                        fluid("gtceu:soldering_alloy", 3538944),
                        fluid("gtceu:black_dwarf_mtter", 110592),
                        fluid("gtceu:white_dwarf_mtter", 110592),
                        fluid("gtceu:shirabon", 110592),
                        fluid("gtceu:infinity", 27648))
                .itemsOut(item("gtlcore:max_field_generator", 64))
                .eu(2013265920)
                .data("euTier", 14)
                .data("CATier", 14.0D)
                .save(sink);
        recipe(type, "gtlcore:max_emitter", 1200)
                .itemsIn(catalyst(circuit(6)),
                        tag("gtceu:circuits/max", 96),
                        item("gtlcore:max_electric_motor", 48),
                        item("kubejs:nuclear_star", 192),
                        item("gtceu:infinity_frame", 48),
                        item("gtceu:cosmic_foil", 3072),
                        item("gtceu:cosmicneutronium_hex_cable", 96))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 1769472),
                        fluid("gtceu:soldering_alloy", 3538944),
                        fluid("gtceu:transcendentmetal", 55296),
                        fluid("gtceu:black_dwarf_mtter", 110592),
                        fluid("gtceu:white_dwarf_mtter", 110592),
                        fluid("gtceu:shirabon", 110592),
                        fluid("gtceu:infinity", 27648))
                .itemsOut(item("gtlcore:max_emitter", 64))
                .eu(2013265920)
                .data("euTier", 14)
                .data("CATier", 14.0D)
                .save(sink);
        recipe(type, "gtlcore:max_sensor", 1200)
                .itemsIn(catalyst(circuit(7)),
                        tag("gtceu:circuits/max", 96),
                        item("gtceu:transcendentmetal_plate", 192),
                        item("gtlcore:max_electric_motor", 48),
                        item("kubejs:nuclear_star", 192),
                        item("gtceu:infinity_frame", 48),
                        item("gtceu:cosmicneutronium_hex_cable", 96))
                .fluidsIn(fluid("gtceu:super_mutated_living_solder", 1769472),
                        fluid("gtceu:soldering_alloy", 3538944),
                        fluid("gtceu:black_dwarf_mtter", 110592),
                        fluid("gtceu:white_dwarf_mtter", 110592),
                        fluid("gtceu:shirabon", 110592),
                        fluid("gtceu:infinity", 27648))
                .itemsOut(item("gtlcore:max_sensor", 64))
                .eu(2013265920)
                .data("euTier", 14)
                .data("CATier", 14.0D)
                .save(sink);
    }
}
