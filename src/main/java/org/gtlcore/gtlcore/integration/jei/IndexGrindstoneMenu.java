package org.gtlcore.gtlcore.integration.jei;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.GrindstoneMenu;

/** A private menu for the JEI recipe enumeration. No screen, listeners or remote player. */
public final class IndexGrindstoneMenu extends GrindstoneMenu {

    public IndexGrindstoneMenu(Player player) {
        super(0, new Inventory(player));
    }

    @Override
    public void broadcastChanges() {
        // Preserve the normal result calculation and Forge hooks. No need to
        // diff the entire synthetic inventory after every input change.
    }
}
