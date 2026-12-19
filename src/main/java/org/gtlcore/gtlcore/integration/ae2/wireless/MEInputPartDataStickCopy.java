package org.gtlcore.gtlcore.integration.ae2.wireless;

import org.gtlcore.gtlcore.api.machine.trait.MEPart.IMEAutoRequestPart;

import com.gregtechceu.gtceu.api.machine.MetaMachine;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import java.util.UUID;

public final class MEInputPartDataStickCopy {

    private static final String AUTO_REQUEST = "GTLCoreAutoRequest";
    private static final String WIRELESS_COPIED = "GTLCoreWirelessCopied";
    private static final String WIRELESS_FREQUENCY = "GTLCoreWirelessFrequency";

    private MEInputPartDataStickCopy() {}

    public static void capture(MetaMachine machine, IMEAutoRequestPart part, CompoundTag config) {
        if (IMEAutoRequestPart.gtlcore$isAutoRequestSupported(part)) {
            config.putBoolean(AUTO_REQUEST, part.gtlcore$isAutoRequestEnabled());
        } else {
            config.remove(AUTO_REQUEST);
        }
        if (!(machine.getLevel() instanceof ServerLevel level)) return;
        WirelessAeSavedData saved = WirelessAeSavedData.get(level.getServer());
        UUID frequency = saved.getMemberNetwork(
                WirelessAeSavedData.MemberKey.of(level.dimension(), machine.getPos(), null));
        config.putBoolean(WIRELESS_COPIED, true);
        if (frequency == null) {
            config.remove(WIRELESS_FREQUENCY);
        } else {
            config.putUUID(WIRELESS_FREQUENCY, frequency);
        }
    }

    public static void apply(MetaMachine machine, IMEAutoRequestPart part, CompoundTag config, Player player) {
        if (IMEAutoRequestPart.gtlcore$isAutoRequestSupported(part) && config.contains(AUTO_REQUEST)) {
            part.gtlcore$setAutoRequestEnabled(config.getBoolean(AUTO_REQUEST));
        }
        if (!config.getBoolean(WIRELESS_COPIED) || !(player instanceof ServerPlayer serverPlayer)) return;
        if (!(machine.getLevel() instanceof ServerLevel level)) return;
        UUID frequency = config.hasUUID(WIRELESS_FREQUENCY) ? config.getUUID(WIRELESS_FREQUENCY) : null;
        WirelessAeNetworkRuntime.applyCopiedWirelessBinding(serverPlayer, level, machine.getPos(), frequency);
    }
}
