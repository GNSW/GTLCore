package org.gtlcore.gtlcore.integration.kjs.events;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.FMLEnvironment;

import dev.latvian.mods.kubejs.bindings.event.*;
import dev.latvian.mods.kubejs.block.BlockBrokenEventJS;
import dev.latvian.mods.kubejs.block.BlockLeftClickedEventJS;
import dev.latvian.mods.kubejs.block.BlockRightClickedEventJS;
import dev.latvian.mods.kubejs.core.PlayerKJS;
import dev.latvian.mods.kubejs.entity.LivingEntityHurtEventJS;
import dev.latvian.mods.kubejs.event.EventHandler;
import dev.latvian.mods.kubejs.item.ItemClickedEventJS;
import dev.latvian.mods.kubejs.loot.EntityLootEventJS;
import dev.latvian.mods.kubejs.player.PlayerEventJS;
import dev.latvian.mods.kubejs.script.ScriptType;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static dev.latvian.mods.kubejs.script.ScriptType.SERVER;

/** Use the pack's existing event channels and persistent data, including on script manager reload. */
public final class C2Events {

    static final String SPEED = "global.flyingspeedKey.consumeClick";
    static final String VISION = "global.nightvisionKey.consumeClick";
    static final String PEARL = "global.pearlKey.consumeClick";
    static final String VAJRA = "global.vajraKey.consumeClick";
    static final String AGGREGATION_CORE = "kubejs:create_aggregatione_core";

    private C2Events() {}

    public static void register(ScriptType type) {
        if (type != SERVER) {
            if (FMLEnvironment.dist == Dist.CLIENT) C2ClientEvents.register(type);
            return;
        }

        rightClick("minecraft:crying_obsidian", (player, pos) -> C2Travel.obsidian(player, pos, true));
        rightClick("minecraft:obsidian", (player, pos) -> C2Travel.obsidian(player, pos, false));
        rightClick("kubejs:reactor_core", C2Travel::reactor);
        BlockEvents.BROKEN.listenJava(SERVER, AGGREGATION_CORE, event -> {
            var broken = (BlockBrokenEventJS) event;
            C2Tools.removeCommandBlock(broken.getEntity(), broken.getBlock().getPos().above());
            return null;
        });
        BlockEvents.LEFT_CLICKED.listenJava(SERVER, "minecraft:bedrock", event -> {
            var clicked = (BlockLeftClickedEventJS) event;
            if (clicked.getPlayer() instanceof ServerPlayer player && holds(player, "kubejs:bedrock_destroyer")) {
                player.level().removeBlock(clicked.getBlock().getPos(), false);
            }
            return null;
        });

        onItem(ItemEvents.RIGHT_CLICKED, "kubejs:time_twister", (player, event) -> C2Tools.twist(player, event, false));
        onItem(ItemEvents.RIGHT_CLICKED, "kubejs:time_twister_wireless", (player, event) -> C2Tools.twist(player, event, true));
        onItem(ItemEvents.RIGHT_CLICKED, "kubejs:command_wand", (player, event) -> C2Tools.commandWand(player));
        onItem(ItemEvents.FIRST_RIGHT_CLICKED, "kubejs:warped_ender_pearl", (player, event) -> C2Travel.pearl(player));
        onItem(ItemEvents.FIRST_LEFT_CLICKED, "gtceu:echoite_vajra", (player, event) -> C2Tools.toggleMagnet(player, event.getItem()));

        onPlayer(PlayerEvents.TICK, null, C2Armor::tick);
        onPlayer(PlayerEvents.LOGGED_IN, null, player -> {
            CompoundTag tag = data(player);
            if (!tag.contains("pearl")) tag.putInt("pearl", 0);
        });
        onPlayer(NetworkEvents.DATA_RECEIVED, SPEED, C2Armor::changeSpeed);
        onPlayer(NetworkEvents.DATA_RECEIVED, VISION, C2Armor::toggleVision);
        onPlayer(NetworkEvents.DATA_RECEIVED, PEARL, C2Travel::changeSlot);
        onPlayer(NetworkEvents.DATA_RECEIVED, VAJRA, C2Tools::changeSpeed);
        EntityEvents.HURT.listenJava(SERVER, "minecraft:player", event -> {
            var hurt = (LivingEntityHurtEventJS) event;
            if (hurt.getEntity() instanceof Player player && C2Armor.protects(player, hurt.getSource().type().msgId())) {
                return event.cancel();
            }
            return null;
        });
        EntityEvents.SPAWNED.listenJava(SERVER, "minecraft:bat", event -> event.cancel());
        ServerEvents.ENTITY_LOOT_TABLES.listenJava(SERVER, null, event -> {
            var loot = (EntityLootEventJS) event;
            BuiltInRegistries.ENTITY_TYPE.getOptional(new ResourceLocation("ad_astra", "glacian_ram"))
                    .ifPresent(ram -> loot.addEntity(ram, builder -> builder.addPool(pool -> {
                        pool.addItem(stack("kubejs:glacio_spirit")).weight(1);
                        pool.addItem(stack("ad_astra:ice_shard")).weight(9);
                    })));
            loot.addEntity(EntityType.VILLAGER, builder -> builder.addPool(pool -> {
                pool.addItem(stack("minecraft:end_crystal")).weight(1).killedByPlayer();
                pool.addItem(stack("gtceu:ulv_primitive_magic_energy")).weight(2).killedByPlayer();
                pool.addItem(stack("usclb:inkandquill")).weight(3);
            }));
            return null;
        });
    }

    private static void rightClick(String block, BiConsumer<ServerPlayer, BlockPos> listener) {
        BlockEvents.RIGHT_CLICKED.listenJava(SERVER, block, event -> {
            var clicked = (BlockRightClickedEventJS) event;
            if (clicked.getPlayer() instanceof ServerPlayer player) listener.accept(player, clicked.getBlock().getPos());
            return null;
        });
    }

    private static void onItem(EventHandler handler, String id, BiConsumer<ServerPlayer, ItemClickedEventJS> listener) {
        handler.listenJava(SERVER, id, event -> {
            var clicked = (ItemClickedEventJS) event;
            if (clicked.getPlayer() instanceof ServerPlayer player) listener.accept(player, clicked);
            return null;
        });
    }

    private static void onPlayer(EventHandler handler, String channel, Consumer<ServerPlayer> listener) {
        handler.listenJava(SERVER, channel, event -> {
            if (((PlayerEventJS) event).getPlayer() instanceof ServerPlayer player) listener.accept(player);
            return null;
        });
    }

    private static ItemStack stack(String name) {
        return new ItemStack(BuiltInRegistries.ITEM.get(new ResourceLocation(name)));
    }

    static boolean holds(Player player, String id) {
        return BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()).toString().equals(id);
    }

    static CompoundTag data(Player player) {
        return ((PlayerKJS) player).kjs$getPersistentData();
    }

    static void message(Player player, String text) {
        player.displayClientMessage(Component.literal(text), true);
    }
}
