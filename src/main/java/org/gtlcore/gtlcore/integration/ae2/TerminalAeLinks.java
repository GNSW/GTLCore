package org.gtlcore.gtlcore.integration.ae2;

import org.gtlcore.gtlcore.api.pattern.AdvancedBlockPattern;
import org.gtlcore.gtlcore.common.item.GtlTerminalConfig;
import org.gtlcore.gtlcore.integration.ae2.wireless.CuriosCompat;

import net.minecraft.client.Minecraft;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.server.ServerLifecycleHooks;

import appeng.api.implementations.blockentities.IWirelessAccessPoint;
import appeng.api.networking.IGrid;
import appeng.blockentity.networking.WirelessAccessPointBlockEntity;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/** A temporary link for carried items. The item's own saved link is always the backup. */
public final class TerminalAeLinks {

    private TerminalAeLinks() {}

    /** Resolve a real access point even when the player chose a drive or cable during the scan. */
    public static boolean refresh(ServerPlayer player, GtlTerminalConfig config) {
        GlobalPos bound = config.boundAE();
        GlobalPos old = config.sharedAePoint();
        GlobalPos point = null;
        if (!config.aeEnabled()) return false;
        if (bound != null) {
            var level = player.server.getLevel(bound.dimension());
            // A temporarily unloaded network must not erase a saved preference or force-load chunks.
            if (level != null && !level.hasChunkAt(bound.pos())) return false;
            if (level != null && level.mayInteract(player, bound.pos())) {
                var entity = level.getBlockEntity(bound.pos());
                var node = AdvancedBlockPattern.getGridNode(entity);
                if (node != null && node.getGrid() != null) {
                    point = entity instanceof IWirelessAccessPoint ? bound : findPoint(node.getGrid(), old);
                }
            }
        }
        if (Objects.equals(old, point) && (point != null || !config.shareAeEnabled())) return false;
        config.setSharedAePoint(point);
        return true;
    }

    @Nullable
    private static GlobalPos findPoint(IGrid grid, @Nullable GlobalPos previous) {
        GlobalPos first = null;
        for (var access : grid.getMachines(WirelessAccessPointBlockEntity.class)) {
            var location = access.getLocation();
            GlobalPos point = GlobalPos.of(location.getLevel().dimension(), location.getPos());
            if (point.equals(previous)) return previous;
            if (first == null) first = point;
        }
        return first;
    }

    /** AE2 asks for the link without passing the owner. Match the live stack, never its slot or NBT. */
    @Nullable
    public static GlobalPos override(ItemStack stack) {
        if (stack.isEmpty()) return null;
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server != null && server.isSameThread()) {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                GlobalPos point = carriedLink(player, stack);
                if (point != null) return point;
            }
        } else if (FMLEnvironment.dist == Dist.CLIENT) {
            return Client.lookup(stack);
        }
        return null;
    }

    @Nullable
    private static GlobalPos carriedLink(Player player, ItemStack stack) {
        var config = GtlTerminalConfig.get(player);
        if (!config.shareAeEnabled() || !config.aeEnabled()) return null;
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); ++i) {
            if (inventory.getItem(i) == stack) return config.sharedAePoint();
        }
        for (var slot : CuriosCompat.getCurioSlots(player)) {
            if (slot.stack() == stack) return config.sharedAePoint();
        }
        return null;
    }

    private static final class Client {

        @Nullable
        private static GlobalPos lookup(ItemStack stack) {
            var minecraft = Minecraft.getInstance();
            return minecraft.isSameThread() && minecraft.player != null ? carriedLink(minecraft.player, stack) : null;
        }
    }
}
