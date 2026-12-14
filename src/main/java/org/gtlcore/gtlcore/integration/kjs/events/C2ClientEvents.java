package org.gtlcore.gtlcore.integration.kjs.events;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Ingredient;

import dev.architectury.registry.client.keymappings.KeyMappingRegistry;
import dev.latvian.mods.kubejs.bindings.event.ClientEvents;
import dev.latvian.mods.kubejs.bindings.event.ItemEvents;
import dev.latvian.mods.kubejs.bindings.event.StartupEvents;
import dev.latvian.mods.kubejs.core.PlayerKJS;
import dev.latvian.mods.kubejs.item.ItemTooltipEventJS;
import dev.latvian.mods.kubejs.script.ScriptType;
import org.lwjgl.glfw.GLFW;

import java.util.List;

final class C2ClientEvents {

    private static final List<String> TOOLTIPS = List.of(
            "kubejs:basic_control_circuit", "kubejs:advanced_control_circuit", "kubejs:elite_control_circuit",
            "kubejs:ultimate_control_circuit", "kubejs:ultima_control_circuit", "kubejs:warped_ender_pearl",
            "kubejs:hyper_stable_self_healing_adhesive", "kubejs:black_body_naquadria_supersolid", "kubejs:command_wand",
            "kubejs:uruium_coil_block", "kubejs:essence_block", "kubejs:draconium_block_charged",
            "minecraft:crimson_stem", "minecraft:warped_stem", "minecraft:bone_block", "minecraft:moss_block",
            "minecraft:sculk", "gtceu:magmatter_block", "minecraft:command_block", "minecraft:chain_command_block",
            "minecraft:repeating_command_block", "ad_astra:oxygen_loader");

    private static KeyMapping speed;
    private static KeyMapping vision;
    private static KeyMapping pearl;
    private static KeyMapping vajra;

    private C2ClientEvents() {}

    static void register(ScriptType type) {
        if (type == ScriptType.STARTUP) {
            StartupEvents.INIT.listenJava(type, null, event -> {
                if (speed == null) {
                    speed = key("flyingspeed", GLFW.GLFW_KEY_X);
                    vision = key("nightvision", GLFW.GLFW_KEY_Z);
                    pearl = key("pearl", GLFW.GLFW_KEY_Y);
                    vajra = key("vajra", GLFW.GLFW_KEY_J);
                }
                return null;
            });
            return;
        }

        ClientEvents.TICK.listenJava(type, null, event -> {
            var player = Minecraft.getInstance().player;
            if (speed == null || player == null) return null;
            var sender = (PlayerKJS) player;
            if (speed.consumeClick()) sender.kjs$sendData(C2Events.SPEED);
            if (vision.consumeClick()) sender.kjs$sendData(C2Events.VISION);
            if (pearl.consumeClick()) sender.kjs$sendData(C2Events.PEARL);
            if (vajra.consumeClick()) sender.kjs$sendData(C2Events.VAJRA);
            return null;
        });
        ItemEvents.TOOLTIP.listenJava(type, null, event -> {
            var tooltips = (ItemTooltipEventJS) event;
            for (String name : TOOLTIPS) {
                var id = new ResourceLocation(name);
                var item = BuiltInRegistries.ITEM.getOptional(id);
                if (item.isEmpty()) continue;
                var ingredient = Ingredient.of(item.get());
                String key = "kubejs.tooltip." + id.getPath();
                if (id.getPath().equals("uruium_coil_block")) {
                    tooltips.add(ingredient, List.of(Component.translatable(key + ".0"), Component.translatable(key + ".1")));
                } else {
                    tooltips.add(ingredient, Component.translatable(key));
                }
            }
            return null;
        });
    }

    private static KeyMapping key(String name, int key) {
        var mapping = new KeyMapping("key.kubejs." + name, key, "key.keybinding.kubejs");
        KeyMappingRegistry.register(mapping);
        return mapping;
    }
}
