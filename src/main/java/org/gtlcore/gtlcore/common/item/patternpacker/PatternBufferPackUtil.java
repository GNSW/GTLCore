package org.gtlcore.gtlcore.common.item.patternpacker;

import org.gtlcore.gtlcore.api.machine.trait.AECraft.IMECraftPatternContainer;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MECraftPatternContainerPartMachine;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEPatternBufferPartMachineBase;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEPatternBufferProxyPartMachine;
import org.gtlcore.gtlcore.integration.ae2.wireless.WirelessAeNetworkRuntime;
import org.gtlcore.gtlcore.integration.ae2.wireless.WirelessAeSavedData;

import com.gregtechceu.gtceu.api.block.IMachineBlock;
import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.integration.ae2.machine.MEPatternBufferPartMachine;
import com.gregtechceu.gtceu.integration.ae2.machine.feature.IGridConnectedMachine;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.registries.ForgeRegistries;

import appeng.api.inventories.InternalInventory;
import appeng.api.networking.IManagedGridNode;
import appeng.helpers.patternprovider.PatternContainer;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class PatternBufferPackUtil {

    private static final Set<ResourceLocation> ALLOWED_BLOCK_IDS = Set.of(
            new ResourceLocation("gtlcore", "me_mini_pattern_buffer"),
            new ResourceLocation("gtlcore", "me_extend_pattern_buffer"),
            new ResourceLocation("gtlcore", "me_recipe_pattern_buffer"),
            new ResourceLocation("gtlcore", "me_stocking_pattern_buffer"),
            new ResourceLocation("gtlcore", "me_final_pattern_buffer"),
            new ResourceLocation("gtlcore", "me_craft_pattern_container"),
            new ResourceLocation("gtlcore", "me_wildcard_pattern_buffer"),
            new ResourceLocation("gtlcore", "me_stocking_wildcard_pattern_buffer"),
            new ResourceLocation("gtceu", "me_pattern_buffer"));

    private PatternBufferPackUtil() {}

    public static boolean isPackableBlock(@Nullable Block block) {
        if (!(block instanceof IMachineBlock)) {
            return false;
        }
        ResourceLocation id = ForgeRegistries.BLOCKS.getKey(block);
        return id != null && ALLOWED_BLOCK_IDS.contains(id);
    }

    public static boolean isPackableMachine(@Nullable MetaMachine machine) {
        return machine instanceof MEPatternBufferPartMachineBase || machine instanceof MEPatternBufferPartMachine || machine instanceof IMECraftPatternContainer;
    }

    /**
     * Strips stale runtime binding and root coordinates from top-level Persistent BlockEntity tags
     * without touching nested pattern items or data tags.
     */
    public static void stripTopLevelStaleKeys(@Nullable CompoundTag root) {
        if (root == null) {
            return;
        }
        root.remove("x");
        root.remove("y");
        root.remove("z");
        stripMachineBindingKeys(root);
        if (root.contains("machine", Tag.TAG_COMPOUND)) {
            stripMachineBindingKeys(root.getCompound("machine"));
        }
    }

    private static void stripMachineBindingKeys(CompoundTag tag) {
        tag.remove("proxies");
        tag.remove("mainNode");
        tag.remove("nodeHolder");
        tag.remove("controllerPositions");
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
        return saved.getExactMemberNetwork(member);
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
        if (machine instanceof IGridConnectedMachine gridMachine && player != null) {
            IManagedGridNode mainNode = gridMachine.getMainNode();
            if (mainNode != null) {
                mainNode.setOwningPlayer(player);
            }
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
