package org.gtlcore.gtlcore.integration.kjs.events;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.eventbus.api.IEventBus;

import com.mojang.blaze3d.platform.InputConstants;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class C2ClientEvents {

    private static final Map<ResourceLocation, List<Component>> TOOLTIPS = tooltips();

    private static KeyMapping speed;
    private static KeyMapping vision;
    private static KeyMapping pearl;
    private static KeyMapping vajra;

    private C2ClientEvents() {}

    static void register(IEventBus modBus) {
        modBus.addListener(C2ClientEvents::registerKeys);
        MinecraftForge.EVENT_BUS.addListener(C2ClientEvents::tick);
        MinecraftForge.EVENT_BUS.addListener(C2ClientEvents::livingTick);
        MinecraftForge.EVENT_BUS.addListener(C2ClientEvents::tooltip);
    }

    private static void registerKeys(RegisterKeyMappingsEvent event) {
        speed = key(event, "flyingspeed", InputConstants.KEY_X);
        vision = key(event, "nightvision", InputConstants.KEY_Z);
        pearl = key(event, "pearl", InputConstants.KEY_Y);
        vajra = key(event, "vajra", InputConstants.KEY_J);
    }

    private static KeyMapping key(RegisterKeyMappingsEvent event, String name, int key) {
        var mapping = new KeyMapping("key.kubejs." + name, key, "key.keybinding.kubejs");
        event.register(mapping);
        return mapping;
    }

    private static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || speed == null || Minecraft.getInstance().player == null) return;
        if (speed.consumeClick()) C2Action.SPEED.send();
        if (vision.consumeClick()) C2Action.VISION.send();
        if (pearl.consumeClick()) C2Action.SLOT.send();
        if (vajra.consumeClick()) C2Action.VAJRA_SPEED.send();
    }

    private static void livingTick(LivingEvent.LivingTickEvent event) {
        if (!(event.getEntity() instanceof LocalPlayer player)) return;
        int verticalInput = (player.input.jumping ? 1 : 0) - (player.input.shiftKeyDown ? 1 : 0);
        C2Armor.addVerticalFlightThrust(player, verticalInput);
        C2Armor.addStarBootsHorizontalThrust(player);
    }

    public static void firstAttack() {
        var player = Minecraft.getInstance().player;
        if (vajra != null && player != null && C2Events.is(player.getMainHandItem(), C2Events.VAJRA)) C2Action.MAGNET.send();
    }

    public static void firstUse() {
        var player = Minecraft.getInstance().player;
        if (pearl != null && player != null && (C2Events.is(player.getMainHandItem(), C2Events.PEARL) ||
                C2Events.is(player.getOffhandItem(), C2Events.PEARL))) {
            C2Action.PEARL.send();
        }
    }

    private static void tooltip(ItemTooltipEvent event) {
        var lines = TOOLTIPS.get(BuiltInRegistries.ITEM.getKey(event.getItemStack().getItem()));
        if (lines != null) event.getToolTip().addAll(lines);
    }

    private static Map<ResourceLocation, List<Component>> tooltips() {
        Map<ResourceLocation, List<Component>> result = new HashMap<>();
        for (var name : List.of(
                "kubejs:basic_control_circuit", "kubejs:advanced_control_circuit", "kubejs:elite_control_circuit",
                "kubejs:ultimate_control_circuit", "kubejs:ultima_control_circuit", "kubejs:warped_ender_pearl",
                "kubejs:hyper_stable_self_healing_adhesive", "kubejs:black_body_naquadria_supersolid", "kubejs:command_wand",
                "kubejs:uruium_coil_block", "kubejs:essence_block", "kubejs:draconium_block_charged",
                "minecraft:crimson_stem", "minecraft:warped_stem", "minecraft:bone_block", "minecraft:moss_block",
                "minecraft:sculk", "gtceu:magmatter_block", "minecraft:command_block", "minecraft:chain_command_block",
                "minecraft:repeating_command_block", "ad_astra:oxygen_loader")) {
            var id = new ResourceLocation(name);
            String key = "kubejs.tooltip." + id.getPath();
            result.put(id, id.getPath().equals("uruium_coil_block") ?
                    List.of(Component.translatable(key + ".0"), Component.translatable(key + ".1")) :
                    List.of(Component.translatable(key)));
        }
        return Map.copyOf(result);
    }
}
