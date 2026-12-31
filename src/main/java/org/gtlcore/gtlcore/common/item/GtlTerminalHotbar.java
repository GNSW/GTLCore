package org.gtlcore.gtlcore.common.item;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** The bound terminal has no container slot or serialized inventory index. */
public interface GtlTerminalHotbar {

    int TERMINAL = 0;
    int SLOT_COUNT = 10;

    boolean gtlcore$isTerminalSelected();

    void gtlcore$setTerminalSelected(boolean selected);

    ItemStack gtlcore$getTerminalStack();

    static GtlTerminalHotbar of(Inventory inventory) {
        return (GtlTerminalHotbar) inventory;
    }

    static int nextSlot(int slot, double scroll) {
        return Math.floorMod(slot - (int) Math.signum(scroll), SLOT_COUNT);
    }
}
