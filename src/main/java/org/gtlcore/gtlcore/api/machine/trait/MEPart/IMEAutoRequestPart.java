package org.gtlcore.gtlcore.api.machine.trait.MEPart;

import org.gtlcore.gtlcore.common.machine.multiblock.part.TagFilterMEStockBusPartMachine;
import org.gtlcore.gtlcore.common.machine.multiblock.part.TagFilterMEStockHatchPartMachine;
import org.gtlcore.gtlcore.utils.NumberUtils;

import com.gregtechceu.gtceu.api.gui.fancy.ConfiguratorPanel;
import com.gregtechceu.gtceu.api.gui.fancy.IFancyConfiguratorButton;
import com.gregtechceu.gtceu.integration.ae2.machine.MEInputBusPartMachine;
import com.gregtechceu.gtceu.integration.ae2.machine.MEInputHatchPartMachine;
import com.gregtechceu.gtceu.integration.ae2.machine.feature.multiblock.IMEStockingPart;
import com.gregtechceu.gtceu.integration.ae2.slot.ExportOnlyAESlot;

import com.lowdragmc.lowdraglib.gui.texture.ItemStackTexture;

import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;

import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import com.almostreliable.merequester.Registration;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public interface IMEAutoRequestPart {

    static boolean gtlcore$isAutoRequestSupported(IMEAutoRequestPart part) {
        // 库存仓继承普通输入仓，但不能自动下单；只放行普通总线、普通输入仓和 ME 输入总成。
        return (part instanceof MEInputBusPartMachine || part instanceof MEInputHatchPartMachine) &&
                !(part instanceof IMEStockingPart) &&
                !(part instanceof TagFilterMEStockBusPartMachine) &&
                !(part instanceof TagFilterMEStockHatchPartMachine);
    }

    default boolean gtlcore$syncsAutoRequestFromBus() {
        return gtlcore$isAutoRequestSupported(this);
    }

    default boolean gtlcore$isAutoRequestEnabled() {
        return false;
    }

    default void gtlcore$setAutoRequestEnabled(boolean enabled) {}

    @Nullable
    default MEAutoRequestManager gtlcore$getAutoRequestManager() {
        return null;
    }

    default void gtlcore$tickAutoRequest(Level level, IGrid grid, IActionSource source, Object2LongMap<AEKey> missing) {
        MEAutoRequestManager manager = this.gtlcore$getAutoRequestManager();
        if (manager == null) return;
        if (!this.gtlcore$isAutoRequestEnabled()) {
            manager.cancelPending();
            return;
        }
        manager.tick(level, grid, source, missing);
    }

    static void gtlcore$addMissing(Object2LongOpenHashMap<AEKey> missing, @Nullable GenericStack stack) {
        if (stack == null || stack.amount() <= 0) return;
        AEKey key = stack.what();
        missing.put(key, NumberUtils.saturatedAdd(missing.getLong(key), stack.amount()));
    }

    static void gtlcore$tickAutoRequest(IMEAutoRequestPart part, Level level, IGrid grid, IActionSource source,
                                        ExportOnlyAESlot[]... inventories) {
        if (!gtlcore$isAutoRequestSupported(part)) {
            if (part.gtlcore$isAutoRequestEnabled()) {
                part.gtlcore$setAutoRequestEnabled(false);
            }
            return;
        }
        Object2LongOpenHashMap<AEKey> missing = new Object2LongOpenHashMap<>();
        if (part.gtlcore$isAutoRequestEnabled()) {
            for (ExportOnlyAESlot[] inventory : inventories) {
                for (ExportOnlyAESlot slot : inventory) {
                    gtlcore$addMissing(missing, slot.requestStack());
                }
            }
        }
        part.gtlcore$tickAutoRequest(level, grid, source, missing);
    }

    static void attachAutoRequestConfigurator(ConfiguratorPanel panel, IMEAutoRequestPart part) {
        if (!gtlcore$isAutoRequestSupported(part)) return;
        var disabledIcon = new ItemStackTexture(Registration.REQUESTER.stack()).setColor(0xFF777777);
        var enabledIcon = new ItemStackTexture(Registration.REQUESTER.stack());
        var button = new IFancyConfiguratorButton.Toggle(disabledIcon, enabledIcon,
                part::gtlcore$isAutoRequestEnabled,
                (clickData, pressed) -> part.gtlcore$setAutoRequestEnabled(pressed));
        button.setTooltipsSupplier(pressed -> List.of(Component.translatable(
                pressed ? "tooltip.gtlcore.me_auto_request.enabled" : "tooltip.gtlcore.me_auto_request.disabled")));
        panel.attachConfigurators(button);
    }
}
