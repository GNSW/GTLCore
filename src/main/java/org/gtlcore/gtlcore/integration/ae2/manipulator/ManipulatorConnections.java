package org.gtlcore.gtlcore.integration.ae2.manipulator;

import org.gtlcore.gtlcore.common.item.manipulator.ManipulatorGeometry;
import org.gtlcore.gtlcore.common.item.manipulator.ManipulatorSettings;
import org.gtlcore.gtlcore.common.item.manipulator.ManipulatorTask;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEPatternBufferPartMachineBase;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEPatternBufferProxyPartMachine;
import org.gtlcore.gtlcore.integration.ae2.wireless.WirelessAeNetworkRuntime;
import org.gtlcore.gtlcore.integration.ae2.wireless.WirelessAeSavedData;
import org.gtlcore.gtlcore.integration.ae2.wireless.WirelessNetworkCoreBlock;
import org.gtlcore.gtlcore.integration.ae2.wireless.WirelessNetworkCoreBlockEntity;

import com.gregtechceu.gtceu.api.machine.MetaMachine;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import appeng.api.parts.IPartHost;
import appeng.me.service.P2PService;
import appeng.parts.p2p.P2PTunnelPart;
import appeng.util.SettingsFrom;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Resolves identities after all affected block entities and nodes have been created. */
public final class ManipulatorConnections {

    private ManipulatorConnections() {}

    public static void initializeCore(ServerLevel level, BlockPos pos, ServerPlayer player) {
        if (level.getBlockEntity(pos) instanceof WirelessNetworkCoreBlockEntity core) {
            core.setOwner(player);
            UUID frequency = core.getFrequency();
            WirelessAeSavedData.get(level.getServer()).setCore(frequency, GlobalPos.of(level.dimension(), pos));
            // Removing the MOVE source disconnects this frequency after the target's onLoad.
            WirelessAeNetworkRuntime.requestReconnect(frequency);
        }
    }

    public static void captureWireless(ServerLevel level, BlockPos pos, CompoundTag snapshot) {
        var saved = WirelessAeSavedData.get(level.getServer());
        ListTag bindings = new ListTag();
        for (int index = 0; index <= Direction.values().length; index++) {
            Direction side = index == Direction.values().length ? null : Direction.values()[index];
            var member = WirelessAeSavedData.MemberKey.of(level.dimension(), pos, side);
            UUID frequency = saved.getExactMemberNetwork(member);
            if (frequency == null) continue;
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Frequency", frequency);
            if (member.side() != null) entry.putInt("Side", member.side().ordinal());
            var core = saved.getCore(frequency);
            if (core != null) {
                entry.putString("CoreDimension", core.dimension().location().toString());
                entry.putLong("CorePos", core.pos().asLong());
            }
            bindings.add(entry);
        }
        if (!bindings.isEmpty()) snapshot.put("Wireless", bindings);
        if (level.getBlockEntity(pos) instanceof WirelessNetworkCoreBlockEntity core) {
            snapshot.putUUID("CoreFrequency", core.getFrequency());
        }
    }

    /** Each call processes one operation, under the same task budget as block placement. */
    public static boolean finish(ManipulatorTask task, ManipulatorTask.Operation op, ServerPlayer player, int phase) {
        ServerLevel level = player.serverLevel();
        if (!level.hasChunkAt(op.target())) return waitForChunk(task, op.target());
        var s = task.settings;
        var snapshot = op.snapshot().data();
        // Rebind within the per-operation undo frame, after all destinations have been placed.
        if (phase == 0 && snapshot.contains("ProxySource")) {
            if (!(MetaMachine.getMachine(level, op.target()) instanceof MEPatternBufferProxyPartMachine proxy)) return conflict(task, op.target());
            BlockPos target = op.snapshot().proxyBufferTarget(s, op.target());
            if (!level.hasChunkAt(target)) return waitForChunk(task, target);
            if (task.skipped(target) || !(MetaMachine.getMachine(level, target) instanceof MEPatternBufferPartMachineBase)) {
                target = op.snapshot().proxyBufferSource();
                if (!level.hasChunkAt(target)) return waitForChunk(task, target);
                if (!(MetaMachine.getMachine(level, target) instanceof MEPatternBufferPartMachineBase)) return conflict(task, target);
            }
            if (!target.equals(proxy.getBufferPos())) proxy.setBuffer(target);
            return true;
        }
        if (phase == 0 && op.state().getBlock() instanceof WirelessNetworkCoreBlock) {
            if (!(level.getBlockEntity(op.target()) instanceof WirelessNetworkCoreBlockEntity)) return conflict(task, op.target());
            initializeCore(level, op.target(), player);
            return true;
        }
        boolean copyParts = s.mode == ManipulatorSettings.Mode.COPY && snapshot.contains("Parts");
        boolean wireless = phase == 1 && snapshot.contains("Wireless");
        boolean moveBuffer = phase == 1 && s.mode == ManipulatorSettings.Mode.MOVE && snapshot.contains("BufferProxies");
        if (!copyParts && !wireless && !moveBuffer) return true;
        if (!level.getBlockState(op.target()).is(op.state().getBlock())) return conflict(task, op.target());

        // A wait retries the whole operation. Resolve every dependency before changing any binding.
        List<Runnable> changes = new ArrayList<>();
        if (copyParts) {
            if (!(level.getBlockEntity(op.target()) instanceof IPartHost host)) return conflict(task, op.target());
            for (Tag t : snapshot.getList("Parts", Tag.TAG_COMPOUND)) {
                CompoundTag part = (CompoundTag) t;
                if (!part.contains("InputGroup") || part.getBoolean("Output") != (phase == 1)) continue;
                if (!(host.getPart(side(part, s)) instanceof P2PTunnelPart<?> tunnel)) return conflict(task, op.target());
                String key = group(op, part, task);
                if (phase == 0) {
                    var node = tunnel.getGridNode();
                    if (node == null) {
                        task.status("mm.status.network");
                        return false;
                    }
                    var service = P2PService.get(node.getGrid());
                    changes.add(() -> {
                        service.updateFreq(tunnel, service.newFrequency());
                        CompoundTag configuration = new CompoundTag();
                        tunnel.exportSettings(SettingsFrom.MEMORY_CARD, configuration);
                        task.p2pBindings.put(key, configuration);
                    });
                } else {
                    CompoundTag configuration = task.p2pBindings.getOrDefault(key, part.getCompound("Configuration"));
                    changes.add(() -> tunnel.importSettings(SettingsFrom.MEMORY_CARD, configuration, player));
                }
            }
        }
        if (wireless && !prepareWireless(task, op, level, changes)) return false;
        if (moveBuffer) {
            for (long position : snapshot.getLongArray("BufferProxies")) {
                BlockPos pos = BlockPos.of(position);
                BlockPos relative = pos.subtract(s.min());
                if (inside(relative, s.size())) pos = ManipulatorGeometry.target(relative, 0, s);
                if (task.skipped(pos)) continue;
                if (!level.hasChunkAt(pos)) return waitForChunk(task, pos);
                if (!(MetaMachine.getMachine(level, pos) instanceof MEPatternBufferProxyPartMachine proxy)) return conflict(task, pos);
                changes.add(() -> proxy.setBuffer(op.target()));
            }
        }
        changes.forEach(Runnable::run);
        return true;
    }

    private static boolean prepareWireless(ManipulatorTask task, ManipulatorTask.Operation op, ServerLevel level, List<Runnable> changes) {
        var s = task.settings;
        var saved = WirelessAeSavedData.get(level.getServer());
        for (Tag t : op.snapshot().data().getList("Wireless", Tag.TAG_COMPOUND)) {
            CompoundTag binding = (CompoundTag) t;
            UUID original = binding.getUUID("Frequency");
            BlockPos sourceCore = BlockPos.of(binding.getLong("CorePos"));
            BlockPos relative = sourceCore.subtract(s.min());
            boolean internal = binding.getString("CoreDimension").equals(s.dimension) && inside(relative, s.size());
            UUID frequency;
            if (internal) {
                BlockPos corePos = ManipulatorGeometry.target(relative, array(op, task), s);
                if (task.skipped(corePos)) return conflict(task, corePos);
                if (!level.hasChunkAt(corePos)) return waitForChunk(task, corePos);
                if (!(level.getBlockEntity(corePos) instanceof WirelessNetworkCoreBlockEntity core)) return conflict(task, corePos);
                frequency = core.getFrequency();
            } else {
                if (s.mode != ManipulatorSettings.Mode.MOVE && saved.getCore(original) == null) continue;
                frequency = original;
            }
            Direction sourceSide = binding.contains("Side") ? Direction.values()[binding.getInt("Side")] : null;
            Direction side = sourceSide == null ? null : ManipulatorGeometry.direction(sourceSide, s);
            var member = WirelessAeSavedData.MemberKey.of(level.dimension(), op.target(), side);
            changes.add(() -> {
                saved.addMember(frequency, member);
                WirelessAeNetworkRuntime.connectMemberNow(level.getServer(), frequency, member);
                if (s.mode == ManipulatorSettings.Mode.MOVE) saved.removeMember(original, WirelessAeSavedData.MemberKey.of(level.dimension(), op.source(), sourceSide));
            });
        }
        return true;
    }

    private static boolean waitForChunk(ManipulatorTask task, BlockPos pos) {
        task.failure = pos;
        task.status("mm.status.chunks");
        return false;
    }

    private static boolean conflict(ManipulatorTask task, BlockPos pos) {
        task.failure = pos;
        task.paused = true;
        task.status("mm.error.conflict");
        return false;
    }

    private static Direction side(CompoundTag tag, ManipulatorSettings settings) {
        return tag.getInt("Side") == Direction.values().length ? null : ManipulatorGeometry.direction(Direction.values()[tag.getInt("Side")], settings);
    }

    private static String group(ManipulatorTask.Operation op, CompoundTag part, ManipulatorTask task) {
        return array(op, task) + ":" + part.getString("InputGroup");
    }

    private static int array(ManipulatorTask.Operation op, ManipulatorTask task) {
        BlockPos original = ManipulatorGeometry.target(op.source().subtract(task.settings.min()), 0, task.settings);
        BlockPos extent = ManipulatorGeometry.extent(task.settings);
        int x = task.settings.repeat[0] == 1 ? 0 : (op.target().getX() - original.getX()) / (extent.getX() + task.settings.spacing[0]);
        int y = task.settings.repeat[1] == 1 ? 0 : (op.target().getY() - original.getY()) / (extent.getY() + task.settings.spacing[1]);
        int z = task.settings.repeat[2] == 1 ? 0 : (op.target().getZ() - original.getZ()) / (extent.getZ() + task.settings.spacing[2]);
        return x + task.settings.repeat[0] * (y + task.settings.repeat[1] * z);
    }

    private static boolean inside(BlockPos p, BlockPos size) {
        return p.getX() >= 0 && p.getX() < size.getX() && p.getY() >= 0 && p.getY() < size.getY() && p.getZ() >= 0 && p.getZ() < size.getZ();
    }
}
