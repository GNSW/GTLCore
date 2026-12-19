package org.gtlcore.gtlcore.integration.kjs.events;

import org.gtlcore.gtlcore.GTLCore;

import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

/** Clients send only a key action. The server resolves both the item and its state. */
enum C2Action {

    SPEED,
    VISION,
    SLOT,
    VAJRA_SPEED,
    PEARL,
    MAGNET;

    private static final String VERSION = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            GTLCore.id("c2_action"), () -> VERSION, VERSION::equals, VERSION::equals);

    static void register() {
        CHANNEL.messageBuilder(C2Action.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder((action, buffer) -> buffer.writeEnum(action))
                .decoder(buffer -> buffer.readEnum(C2Action.class))
                .consumerMainThread((action, context) -> {
                    var player = context.get().getSender();
                    if (player != null && player.isAlive() && !player.isSpectator()) action.handle(player);
                })
                .add();
    }

    void send() {
        CHANNEL.sendToServer(this);
    }

    private void handle(ServerPlayer player) {
        switch (this) {
            case SPEED -> C2Armor.changeSpeed(player);
            case VISION -> C2Armor.toggleVision(player);
            case SLOT -> C2Travel.changeSlot(player);
            case VAJRA_SPEED -> C2Tools.changeSpeed(player);
            case PEARL -> {
                if (C2Events.is(player.getMainHandItem(), C2Events.PEARL) || C2Events.is(player.getOffhandItem(), C2Events.PEARL)) {
                    C2Travel.pearl(player);
                }
            }
            case MAGNET -> {
                var stack = player.getMainHandItem();
                if (C2Events.is(stack, C2Events.VAJRA)) C2Tools.toggleMagnet(player, stack);
            }
        }
    }
}
