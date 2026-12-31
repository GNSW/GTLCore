package org.gtlcore.gtlcore.integration.ae2.graph;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.crafting.inv.ListCraftingInventory;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import appeng.util.Platform;

import java.util.ArrayList;
import java.util.function.BiConsumer;

public record NativeGraphCpuHost(CraftingCPUCluster cluster, ListCraftingInventory orphanInventory,
                                 GraphCpuAccess access)
        implements GraphCpuHost {

    @Override
    public ICraftingCPU cpu() {
        return cluster;
    }

    @Override
    public IGrid grid() {
        return cluster.getGrid();
    }

    @Override
    public Level level() {
        return cluster.getLevel();
    }

    @Override
    public IActionSource source() {
        return cluster.getSrc();
    }

    @Override
    public boolean active() {
        return cluster.isActive();
    }

    @Override
    public long dispatchCapacity() {
        return (long) cluster.getCoProcessors() + 1;
    }

    @Override
    public BiConsumer<AEKey, Long> captureBreakReceiver() {
        // A reentrant break has already drained the native inventory by the
        // time pushPattern resolves. Use the same key-specific drops as AE.
        var world = level();
        if (world == null) return GraphCpuHost.super.captureBreakReceiver();
        var location = dropLocation(world);
        return (key, amount) -> {
            var drops = new ArrayList<ItemStack>();
            key.addDrops(amount, drops, world, location);
            Platform.spawnDrops(world, location, drops);
        };
    }

    // Resolve the position before AE dismantles the cluster. Avoid
    // spawning inside a remaining CPU block or loading a new chunk.
    private BlockPos dropLocation(Level world) {
        var blocks = cluster.getBlockEntities();
        var sides = Direction.values();
        while (blocks.hasNext()) {
            var pos = blocks.next().getBlockPos();
            if (!world.hasChunkAt(pos)) continue;
            if (world.isEmptyBlock(pos)) return pos.immutable();
            for (var side : sides) {
                var adjacent = pos.relative(side);
                if (world.hasChunkAt(adjacent) && world.isEmptyBlock(adjacent)) return adjacent;
            }
        }
        return cluster.getBoundsMin().immutable();
    }

    @Override
    public void dirty() {
        cluster.markDirty();
    }

    @Override
    public void changed(AEKey key) {
        access.gtlcore$postGraphChange(key);
    }

    @Override
    public void output(GenericStack stack) {
        cluster.updateOutput(stack);
    }
}
