package org.gtlcore.gtlcore.common.item.patternpacker;

import org.gtlcore.gtlcore.api.machine.trait.AECraft.IMECraftPatternContainer;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MECraftPatternContainerPartMachine;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEPatternBufferPartMachineBase;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEPatternBufferProxyPartMachine;
import org.gtlcore.gtlcore.integration.ae2.wireless.WirelessAeNetworkRuntime;
import org.gtlcore.gtlcore.integration.ae2.wireless.WirelessAeSavedData;

import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.integration.ae2.machine.MEPatternBufferPartMachine;
import com.gregtechceu.gtceu.integration.ae2.machine.feature.IGridConnectedMachine;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import appeng.api.inventories.InternalInventory;
import appeng.api.networking.IManagedGridNode;
import appeng.helpers.patternprovider.PatternContainer;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class PatternBufferPackUtil {

    private PatternBufferPackUtil() {}

    public static boolean isPackableMachine(@Nullable MetaMachine machine) {
        return machine instanceof MEPatternBufferPartMachineBase || machine instanceof MEPatternBufferPartMachine || machine instanceof IMECraftPatternContainer;
    }

    public static Runnable captureProxyReleaser(@Nullable MetaMachine machine) {
        if (machine instanceof MEPatternBufferPartMachineBase gtlBuffer) {
            List<MEPatternBufferProxyPartMachine> gtlProxies = List.copyOf(gtlBuffer.getProxies());
            return () -> {
                for (MEPatternBufferProxyPartMachine proxy : gtlProxies) {
                    if (proxy != null && !proxy.isInValid()) {
                        proxy.setBuffer(null);
                    }
                }
            };
        }
        if (machine instanceof MEPatternBufferPartMachine gtBuffer) {
            List<com.gregtechceu.gtceu.integration.ae2.machine.MEPatternBufferProxyPartMachine> gtProxies = List
                    .copyOf(gtBuffer.getProxies());
            return () -> {
                for (var proxy : gtProxies) {
                    if (proxy != null && !proxy.isInValid()) {
                        proxy.setBuffer(null);
                    }
                }
            };
        }
        return () -> {};
    }

    /** 打包前记下绑到该缓冲区的镜像坐标；打包会把它们解除绑定，放置后按新坐标重连。 */
    public static long[] captureBoundProxyPositions(@Nullable MetaMachine machine) {
        Set<BlockPos> positions = new LinkedHashSet<>();
        if (machine instanceof MEPatternBufferPartMachineBase gtlBuffer) {
            positions.addAll(gtlBuffer.getBoundProxyPositions());
        } else if (machine instanceof MEPatternBufferPartMachine gtBuffer) {
            for (var proxy : gtBuffer.getProxies()) {
                if (proxy != null) positions.add(proxy.getPos());
            }
        }
        return positions.stream().mapToLong(BlockPos::asLong).toArray();
    }

    public static void rebindBoundProxies(ServerLevel level, BlockPos pos, long[] proxyPositions) {
        for (long packed : proxyPositions) {
            BlockPos proxyPos = BlockPos.of(packed);
            if (!level.hasChunkAt(proxyPos)) {
                continue;
            }
            MetaMachine machine = MetaMachine.getMachine(level, proxyPos);
            if (machine instanceof MEPatternBufferProxyPartMachine gtlProxy) {
                gtlProxy.setBuffer(pos);
            } else if (machine instanceof com.gregtechceu.gtceu.integration.ae2.machine.MEPatternBufferProxyPartMachine gtProxy) {
                gtProxy.setBuffer(pos);
            }
        }
    }

    public static int countPatterns(@Nullable MetaMachine machine, CompoundTag fullTag) {
        if (machine instanceof PatternContainer container) {
            InternalInventory inv = container.getTerminalPatternInventory();
            if (inv != null) {
                int count = 0;
                for (int i = 0; i < inv.size(); i++) {
                    if (!inv.getStackInSlot(i).isEmpty()) {
                        count++;
                    }
                }
                return count;
            }
        }
        if (machine instanceof MECraftPatternContainerPartMachine craftContainer) {
            return IMECraftPatternContainer.sumNonEmpty(craftContainer.getPatternInventory());
        }
        return findPatternInventoryCount(fullTag);
    }

    public static String extractCustomName(@Nullable MetaMachine machine, CompoundTag fullTag) {
        if (machine instanceof MEPatternBufferPartMachineBase gtlBuffer) {
            String name = gtlBuffer.getCustomName();
            if (name != null && !name.isBlank()) {
                return name.trim();
            }
        }
        String fromTag = findCustomNameInTag(fullTag);
        return fromTag != null ? fromTag : "";
    }

    @Nullable
    public static UUID captureWirelessFrequency(ServerLevel level, BlockPos pos) {
        MinecraftServer server = level.getServer();
        WirelessAeSavedData saved = WirelessAeSavedData.get(server);
        WirelessAeSavedData.MemberKey member = WirelessAeSavedData.MemberKey.of(level.dimension(), pos, null);
        // getMemberNetwork 带位置级回退，成员 key 的方向/索引对不上时仍能按坐标命中
        return saved.getMemberNetwork(member);
    }

    /**
     * 与物操移动同源的恢复：快照里的 Wireless 由 ManipulatorConnections.captureWireless 写入，
     * 每条带 Frequency 和可选的 Side，这里按原样加回成员并请求重连。
     */
    public static boolean restoreWireless(ServerLevel level, BlockPos pos, CompoundTag snapshotData) {
        if (!(snapshotData.get("Wireless") instanceof ListTag bindings) || bindings.isEmpty()) {
            return false;
        }
        MinecraftServer server = level.getServer();
        WirelessAeSavedData saved = WirelessAeSavedData.get(server);
        List<UUID> pendingFrequencies = new ArrayList<>();
        List<WirelessAeSavedData.MemberKey> pendingMembers = new ArrayList<>();
        for (Tag tag : bindings) {
            if (!(tag instanceof CompoundTag binding) || !binding.hasUUID("Frequency")) {
                continue;
            }
            UUID frequency = binding.getUUID("Frequency");
            GlobalPos core = saved.getCore(frequency);
            if (core == null) {
                continue;
            }
            Direction side = null;
            if (binding.contains("Side")) {
                int ordinal = binding.getInt("Side");
                if (ordinal >= 0 && ordinal < Direction.values().length) {
                    side = Direction.values()[ordinal];
                }
            }
            WirelessAeSavedData.MemberKey member = WirelessAeSavedData.MemberKey.of(level.dimension(), pos, side);
            pendingFrequencies.add(frequency);
            pendingMembers.add(member);
        }
        if (pendingMembers.isEmpty()) {
            return false;
        }
        // 放置同一 tick 内还会发生一次 clearMemberBinding（触发源未查明，实测在 useOn 返回前），
        // 当 tick 加的成员会被它删掉，所以加成员也延后；顺带让 GridNodeHolder 的节点就绪，
        // 否则当 tick 直接连必然 TARGET_MISSING
        List<UUID> frequencies = List.copyOf(pendingFrequencies);
        List<WirelessAeSavedData.MemberKey> members = List.copyOf(pendingMembers);
        server.execute(() -> {
            for (int index = 0; index < members.size(); index++) {
                saved.addMember(frequencies.get(index), members.get(index));
                WirelessAeNetworkRuntime.connectMemberNow(server, frequencies.get(index), members.get(index));
            }
            for (UUID frequency : frequencies) {
                WirelessAeNetworkRuntime.requestReconnect(frequency);
            }
        });
        return true;
    }

    public static void restoreWirelessFrequency(ServerLevel level, BlockPos pos, @Nullable UUID frequency) {
        if (frequency == null) {
            return;
        }
        MinecraftServer server = level.getServer();
        WirelessAeSavedData saved = WirelessAeSavedData.get(server);
        if (saved.getCore(frequency) == null) {
            return;
        }
        WirelessAeSavedData.MemberKey member = WirelessAeSavedData.MemberKey.of(level.dimension(), pos, null);
        saved.addMember(frequency, member);
        WirelessAeNetworkRuntime.connectMemberNow(server, frequency, member);
        WirelessAeNetworkRuntime.requestReconnect(frequency);
    }

    public static void onRestored(@Nullable MetaMachine machine, @Nullable ServerPlayer player) {
        if (!(machine instanceof IGridConnectedMachine gridMachine)) {
            return;
        }
        IManagedGridNode mainNode = gridMachine.getMainNode();
        if (mainNode == null) {
            return;
        }
        if (player != null) {
            mainNode.setOwningPlayer(player);
        }
        // 放置朝向的 setFrontFacing 会触发 onRotated 把连接面重置为正面，剪线钳设的全向标志必须在这里重放
        boolean allFacing = machine.getHolder().self().getPersistentData().getBoolean("isAllFacing");
        if (allFacing) {
            mainNode.setExposedOnSides(EnumSet.allOf(Direction.class));
            return;
        }
        Direction facing = machine.getFrontFacing();
        if (facing != null) {
            mainNode.setExposedOnSides(EnumSet.of(facing));
        }
    }

    private static int findPatternInventoryCount(@Nullable CompoundTag tag) {
        if (tag == null) {
            return 0;
        }
        if (tag.contains("patternInventory", Tag.TAG_COMPOUND)) {
            CompoundTag inv = tag.getCompound("patternInventory");
            if (inv.contains("Items", Tag.TAG_LIST)) {
                return inv.getList("Items", Tag.TAG_COMPOUND).size();
            }
        }
        for (String key : tag.getAllKeys()) {
            Tag child = tag.get(key);
            if (child instanceof CompoundTag nested) {
                int sub = findPatternInventoryCount(nested);
                if (sub > 0) {
                    return sub;
                }
            }
        }
        return 0;
    }

    @Nullable
    private static String findCustomNameInTag(@Nullable CompoundTag tag) {
        if (tag == null) {
            return null;
        }
        if (tag.contains("customName", Tag.TAG_STRING)) {
            String name = tag.getString("customName").trim();
            if (!name.isEmpty()) {
                return name;
            }
        }
        for (String key : tag.getAllKeys()) {
            Tag child = tag.get(key);
            if (child instanceof CompoundTag nested) {
                String found = findCustomNameInTag(nested);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
