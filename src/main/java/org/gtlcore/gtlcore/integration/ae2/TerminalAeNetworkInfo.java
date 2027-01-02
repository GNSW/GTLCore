package org.gtlcore.gtlcore.integration.ae2;

import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEExtendedOutputPartMachineBase;
import org.gtlcore.gtlcore.integration.terminal.TerminalAccess;

import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.integration.ae2.machine.MEBusPartMachine;
import com.gregtechceu.gtceu.integration.ae2.machine.MEHatchPartMachine;

import net.minecraft.core.GlobalPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

import appeng.api.networking.IGrid;
import appeng.blockentity.networking.CreativeEnergyCellBlockEntity;
import com.hepdd.gtmthings.common.block.machine.multiblock.part.appeng.MEOutputPartMachine;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Network statistics and a bounded window into the player's sorted hatch directory. */
public record TerminalAeNetworkInfo(int channels, double stored, double capacity, boolean creative,
                                    int totalHatches, int offset, List<Hatch> hatches) {

    public static final int PAGE_SIZE = 96;
    private static final Comparator<Hatch> HATCH_ORDER = Comparator
            .comparing((Hatch hatch) -> hatch.pos().dimension().location())
            .thenComparingInt(hatch -> hatch.pos().pos().getX())
            .thenComparingInt(hatch -> hatch.pos().pos().getY())
            .thenComparingInt(hatch -> hatch.pos().pos().getZ());

    public TerminalAeNetworkInfo {
        if (hatches.size() != windowSize(totalHatches, offset)) throw new IllegalArgumentException("Invalid AE hatch count");
        hatches = List.copyOf(hatches);
    }

    public static int windowSize(int total, int offset) {
        if (total < 0 || offset < 0 || offset > Math.max(0, total - PAGE_SIZE))
            throw new IllegalArgumentException("Invalid AE hatch window");
        return Math.min(total, PAGE_SIZE);
    }

    public static TerminalAeNetworkInfo from(IGrid grid, List<Hatch> directory, int requestedOffset) {
        var energy = grid.getEnergyService();
        boolean creative = !grid.getMachines(CreativeEnergyCellBlockEntity.class).isEmpty();
        int offset = Math.min(requestedOffset, Math.max(0, directory.size() - PAGE_SIZE));
        int size = windowSize(directory.size(), offset);
        return new TerminalAeNetworkInfo(grid.getPathingService().getUsedChannels(),
                energy.getStoredPower(), energy.getMaxStoredPower(), creative, directory.size(), offset,
                directory.subList(offset, offset + size));
    }

    /** A previously collected page can cross a dimension or a permission boundary. */
    public boolean canView(ServerPlayer player) {
        for (var hatch : hatches) {
            var level = player.server.getLevel(hatch.pos().dimension());
            var pos = hatch.pos().pos();
            if (!TerminalAccess.canInteract(player, level, pos)) return false;
        }
        return true;
    }

    public static List<Hatch> collectHatches(IGrid grid, ServerPlayer player) {
        List<Hatch> hatches = new ArrayList<>();
        Map<ResourceKey<Level>, LongOpenHashSet> visited = new HashMap<>();
        for (Class<?> type : grid.getMachineClasses()) {
            if (!isMEChamber(type)) continue;
            for (var node : grid.getMachineNodes(type)) {
                if (!(node.getOwner() instanceof MetaMachine machine) ||
                        !(machine.getLevel() instanceof ServerLevel level))
                    continue;
                var pos = machine.getPos();
                if (!visited.computeIfAbsent(level.dimension(), key -> new LongOpenHashSet()).add(pos.asLong())) continue;
                if (!TerminalAccess.canInteract(player, level, pos)) continue;
                hatches.add(new Hatch(GlobalPos.of(level.dimension(), pos.immutable()), machine.getDefinition().getBlock()));
            }
        }
        hatches.sort(HATCH_ORDER);
        return List.copyOf(hatches);
    }

    private static boolean isMEChamber(Class<?> type) {
        // Match the GT and GTL part types listed by the existing ME chamber terminal.
        return MEBusPartMachine.class.isAssignableFrom(type) ||
                MEHatchPartMachine.class.isAssignableFrom(type) ||
                MEOutputPartMachine.class.isAssignableFrom(type) ||
                MEExtendedOutputPartMachineBase.class.isAssignableFrom(type);
    }

    public record Hatch(GlobalPos pos, Block block) {}
}
