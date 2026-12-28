package org.gtlcore.gtlcore.integration.ae2.graph;

import net.minecraft.world.level.Level;

import appeng.api.config.Actionable;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.crafting.inv.ListCraftingInventory;

import java.util.function.BiConsumer;

public interface GraphCpuHost {

    ICraftingCPU cpu();

    IGrid grid();

    Level level();

    IActionSource source();

    boolean active();

    /** Logical job-storage policy; physical material accounts still use checked longs. */
    default boolean unboundedJobStorage() {
        return false;
    }

    long dispatchCapacity();

    ListCraftingInventory orphanInventory();

    /** Capture the destruction destination while the old cluster is still accessible. */
    default BiConsumer<AEKey, Long> captureBreakReceiver() {
        var dest = orphanInventory();
        return (key, amount) -> dest.insert(key, amount, Actionable.MODULATE);
    }

    void dirty();

    void changed(AEKey key);

    void output(GenericStack stack);

    /** In-memory return routing only: also called during chunk loading. */
    default void requesting(AEKey key, boolean requested) {}
}
