package org.gtlcore.gtlcore.network;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.client.terminal.GtlTerminalClient;

import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.function.Supplier;

public final class GtlTerminalPackets {

    private static final String VERSION = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            GTLCore.id("terminal_status"), () -> VERSION,
            GtlTerminalPackets::acceptsVersion, GtlTerminalPackets::acceptsVersion);
    // Accessed on the server thread. Disconnected players need no explicit cleanup.
    private static final Map<ServerPlayer, Integer> LAST_RESPONSE = new WeakHashMap<>();

    private GtlTerminalPackets() {}

    private static boolean acceptsVersion(String version) {
        return VERSION.equals(version) || NetworkRegistry.ABSENT.equals(version);
    }

    public static void register() {
        CHANNEL.registerMessage(0, Request.class, (packet, buffer) -> {}, buffer -> new Request(),
                GtlTerminalPackets::onRequest, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1, Status.class, Status::encode, Status::decode,
                GtlTerminalPackets::onStatus, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    public static boolean requestStatus(Connection connection) {
        if (!CHANNEL.isRemotePresent(connection)) return false;
        CHANNEL.sendToServer(new Request());
        return true;
    }

    private static void onRequest(Request packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player == null) return;
            int tick = player.server.getTickCount();
            Integer previous = LAST_RESPONSE.get(player);
            if (previous != null && tick - previous < 5) return;
            LAST_RESPONSE.put(player, tick);
            ServerLevel overworld = player.server.overworld();
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), Status.capture(overworld));
        });
        context.setPacketHandled(true);
    }

    private static void onStatus(Status status, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> GtlTerminalClient.receiveStatus(status)));
        context.setPacketHandled(true);
    }

    private record Request() {}

    public record Status(long day, int weather) {

        public static Status capture(Level level) {
            long day = Math.max(1L, Math.floorDiv(level.getDayTime(), 24000L) + 1L);
            int weather = level.isThundering() ? 2 : level.isRaining() ? 1 : 0;
            return new Status(day, weather);
        }

        private void encode(FriendlyByteBuf buffer) {
            buffer.writeVarLong(day);
            buffer.writeByte(weather);
        }

        private static Status decode(FriendlyByteBuf buffer) {
            return new Status(buffer.readVarLong(), buffer.readUnsignedByte());
        }
    }
}
