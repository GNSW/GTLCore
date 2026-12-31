package org.gtlcore.gtlcore.api.event;

import org.gtlcore.gtlcore.common.item.TerminalBuildBehavior.AutoBuildSetting;

import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiController;

import net.minecraft.world.item.context.UseOnContext;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * Fired on the Forge event bus on the logical server after the terminal's permission checks.
 * An addon can adjust the settings for this use or cancel to handle its own controller.
 * Cancellation consumes the interaction and skips the default build or dismantle action.
 */
@Cancelable
public final class TerminalBuildEvent extends Event {

    private final UseOnContext context;
    private final IMultiController controller;
    private final AutoBuildSetting settings;

    public TerminalBuildEvent(UseOnContext context, IMultiController controller, AutoBuildSetting settings) {
        this.context = context;
        this.controller = controller;
        this.settings = settings;
    }

    public UseOnContext getContext() {
        return context;
    }

    public IMultiController getController() {
        return controller;
    }

    /** Changes affect only the pending operation, never the player's saved terminal preferences. */
    public AutoBuildSetting getSettings() {
        return settings;
    }
}
