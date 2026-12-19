package org.gtlcore.gtlcore.integration.kjs.events;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.loading.FMLEnvironment;

import dev.latvian.mods.kubejs.core.PlayerKJS;

public final class C2Events {

    static final String AGGREGATION_CORE = "kubejs:create_aggregatione_core";
    static final ResourceLocation PEARL = new ResourceLocation("kubejs", "warped_ender_pearl");
    static final ResourceLocation VAJRA = new ResourceLocation("gtceu", "echoite_vajra");
    private static final ResourceLocation REACTOR = new ResourceLocation("kubejs", "reactor_core");

    private C2Events() {}

    public static void register(IEventBus modBus) {
        C2Action.register();
        if (FMLEnvironment.dist == Dist.CLIENT) C2ClientEvents.register(modBus);
        var bus = MinecraftForge.EVENT_BUS;
        bus.addListener(C2Events::rightClickBlock);
        bus.addListener(C2Events::leftClickBlock);
        bus.addListener(C2Events::breakBlock);
        bus.addListener(C2Events::rightClickItem);
        bus.addListener(C2Events::playerTick);
        bus.addListener(C2Events::login);
        bus.addListener(C2Events::hurt);
        bus.addListener(C2Events::spawn);
    }

    private static void rightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.getCooldowns().isOnCooldown(event.getItemStack().getItem())) return;
        var pos = event.getPos();
        var state = player.level().getBlockState(pos);
        if (state.is(Blocks.CRYING_OBSIDIAN)) C2Travel.obsidian(player, pos, true);
        else if (state.is(Blocks.OBSIDIAN)) C2Travel.obsidian(player, pos, false);
        else if (REACTOR.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()))) C2Travel.reactor(player, pos);
    }

    private static void leftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getEntity() instanceof ServerPlayer player && player.level().getBlockState(event.getPos()).is(Blocks.BEDROCK) &&
                holds(player, "kubejs:bedrock_destroyer")) {
            player.level().removeBlock(event.getPos(), false);
        }
    }

    private static void breakBlock(BlockEvent.BreakEvent event) {
        if (event.getPlayer() instanceof ServerPlayer player &&
                BuiltInRegistries.BLOCK.getKey(event.getState().getBlock()).toString().equals(AGGREGATION_CORE)) {
            C2Tools.removeCommandBlock(player, event.getPos().above());
        }
    }

    private static void rightClickItem(PlayerInteractEvent.RightClickItem event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        var item = event.getItemStack().getItem();
        var id = BuiltInRegistries.ITEM.getKey(item);
        if (!id.getNamespace().equals("kubejs") || player.getCooldowns().isOnCooldown(item)) return;
        switch (id.getPath()) {
            case "time_twister" -> C2Tools.twist(player, item, false);
            case "time_twister_wireless" -> C2Tools.twist(player, item, true);
            case "command_wand" -> C2Tools.commandWand(player);
        }
    }

    private static void playerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase == TickEvent.Phase.END && event.player instanceof ServerPlayer player) C2Armor.tick(player);
    }

    private static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            CompoundTag tag = data(player);
            if (!tag.contains("pearl")) tag.putInt("pearl", 0);
        }
    }

    private static void hurt(LivingHurtEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && C2Armor.protects(player, event.getSource().type().msgId())) {
            event.setCanceled(true);
        }
    }

    private static void spawn(EntityJoinLevelEvent event) {
        if (!event.getLevel().isClientSide && event.getEntity().getType() == EntityType.BAT) event.setCanceled(true);
    }

    static boolean holds(Player player, String id) {
        return BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()).toString().equals(id);
    }

    static boolean is(ItemStack stack, ResourceLocation id) {
        return id.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    static CompoundTag data(Player player) {
        // Keep the original top-level KubeJSPersistentData shared with existing saves and hotfix scripts.
        return ((PlayerKJS) player).kjs$getPersistentData();
    }

    static void message(Player player, String key, Object... args) {
        player.displayClientMessage(Component.translatable(key, args), true);
    }
}
