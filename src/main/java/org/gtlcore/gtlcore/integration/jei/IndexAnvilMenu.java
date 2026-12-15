package org.gtlcore.gtlcore.integration.jei;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AnvilMenu;

/** Keep the vanilla and Forge result calculation, without diffing a private dummy inventory. */
public final class IndexAnvilMenu extends AnvilMenu {

    public IndexAnvilMenu(Player player) {
        super(0, new Inventory(player));
    }

    @Override
    public void broadcastChanges() {
        // No listeners or remote slots during recipe enumeration.
    }
}
