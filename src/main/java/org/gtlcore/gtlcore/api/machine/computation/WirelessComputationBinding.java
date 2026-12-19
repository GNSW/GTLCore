package org.gtlcore.gtlcore.api.machine.computation;

import com.gregtechceu.gtceu.api.machine.MetaMachine;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import com.hepdd.gtmthings.common.block.machine.multiblock.part.computation.WirelessOpticalComputationHatchMachine;
import org.jetbrains.annotations.Nullable;

public final class WirelessComputationBinding {

    private WirelessComputationBinding() {}

    public static @Nullable WirelessOpticalComputationHatchMachine partner(WirelessOpticalComputationHatchMachine hatch) {
        BlockPos selfPos = hatch.getPos();
        BlockPos partnerPos = storedPartnerPos(hatch);
        if (partnerPos == null || partnerPos.equals(selfPos)) return null;
        Level level = hatch.getLevel();
        if (level == null) return null;
        if (!(MetaMachine.getMachine(level, partnerPos) instanceof WirelessOpticalComputationHatchMachine partner) ||
                partner.isTransmitter() == hatch.isTransmitter()) {
            return null;
        }
        return selfPos.equals(storedPartnerPos(partner)) ? partner : null;
    }

    public static @Nullable BlockPos boundPartnerPos(WirelessOpticalComputationHatchMachine hatch) {
        BlockPos partnerPos = storedPartnerPos(hatch);
        if (partnerPos == null || partnerPos.equals(hatch.getPos())) return null;
        Level level = hatch.getLevel();
        if (level == null) return null;
        // An unloaded partner cannot be checked; keep showing the stored link until its chunk loads.
        if (!level.hasChunkAt(partnerPos)) return partnerPos;
        return partner(hatch) == null ? null : partnerPos;
    }

    private static @Nullable BlockPos storedPartnerPos(WirelessOpticalComputationHatchMachine hatch) {
        return hatch.isTransmitter() ? hatch.getReceiverPos() : hatch.getTransmitterPos();
    }
}
