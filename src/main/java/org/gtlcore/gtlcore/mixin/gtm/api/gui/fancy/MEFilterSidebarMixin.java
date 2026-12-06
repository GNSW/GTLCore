package org.gtlcore.gtlcore.mixin.gtm.api.gui.fancy;

import org.gtlcore.gtlcore.client.gui.MEStorageConfiguratorTabLayout;
import org.gtlcore.gtlcore.common.machine.multiblock.part.TagFilterMEStockBusPartMachine;
import org.gtlcore.gtlcore.common.machine.multiblock.part.TagFilterMEStockHatchPartMachine;
import org.gtlcore.gtlcore.common.machine.multiblock.part.assembly.FilteredAssemblyPartMachine;

import com.gregtechceu.gtceu.api.gui.fancy.ConfiguratorPanel;
import com.gregtechceu.gtceu.api.gui.fancy.ConfiguratorPanel.Tab;
import com.gregtechceu.gtceu.api.gui.fancy.FancyMachineUIWidget;
import com.gregtechceu.gtceu.api.gui.fancy.IFancyUIProvider;
import com.gregtechceu.gtceu.api.gui.fancy.VerticalTabsWidget;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 标签过滤 ME 库存输入总线、输入仓以及机器过滤 ME 库存输入总成的设置侧栏与部件导航错开，避免按钮重叠。
 * <p>
 * 这几类页面需要多列设置按钮，先启用多列排布，再把设置面板整体移到部件导航左侧；没有导航时保持原有位置。
 */
@Mixin(value = FancyMachineUIWidget.class, remap = false)
public abstract class MEFilterSidebarMixin {

    @Unique
    private static final int NAV_TAB_SLOT = 24;
    @Unique
    private static final int NAV_TOP_OFFSET = 8;
    @Unique
    private static final int PANEL_GAP = 2;

    @Unique
    private static boolean gtlcore$isFilterPage(IFancyUIProvider page) {
        return page instanceof TagFilterMEStockBusPartMachine || page instanceof TagFilterMEStockHatchPartMachine ||
                page instanceof FilteredAssemblyPartMachine;
    }

    @Inject(
            method = "setupFancyUI(Lcom/gregtechceu/gtceu/api/gui/fancy/IFancyUIProvider;Z)V",
            at = @At(
                     value = "INVOKE",
                     target = "Lcom/gregtechceu/gtceu/api/gui/fancy/IFancyUIProvider;attachConfigurators(Lcom/gregtechceu/gtceu/api/gui/fancy/ConfiguratorPanel;)V"))
    private void gtlcore$enableSettingsColumns(IFancyUIProvider page, boolean hasInventory, CallbackInfo ci) {
        if (gtlcore$isFilterPage(page)) {
            MEStorageConfiguratorTabLayout.setEnabled(((FancyMachineUIWidget) (Object) this).getConfiguratorPanel(), true);
        }
    }

    @Inject(method = "setupFancyUI(Lcom/gregtechceu/gtceu/api/gui/fancy/IFancyUIProvider;Z)V", at = @At("TAIL"))
    private void gtlcore$separateSettingsFromNavigation(IFancyUIProvider page, boolean hasInventory, CallbackInfo ci) {
        if (!gtlcore$isFilterPage(page)) {
            return;
        }
        FancyMachineUIWidget ui = (FancyMachineUIWidget) (Object) this;
        VerticalTabsWidget nav = ui.getSideTabsWidget();
        if (nav.getMainTab() == null || !nav.isVisible()) {
            return;
        }
        ConfiguratorPanel panel = ui.getConfiguratorPanel();
        int navTop = nav.getSelfPositionY() + NAV_TOP_OFFSET;
        int navBottom = navTop + NAV_TAB_SLOT * (1 + nav.getSubTabs().size());
        for (Tab tab : panel.getTabs()) {
            int tabTop = panel.getSelfPositionY() + tab.getSelfPositionY();
            int tabRight = panel.getSelfPositionX() + tab.getSelfPositionX() + panel.getTabSize();
            if (tabTop < navBottom && tabTop + panel.getTabSize() > navTop && tabRight > nav.getSelfPositionX()) {
                panel.setSelfPositionX(nav.getSelfPositionX() - panel.getTabSize() - PANEL_GAP);
                return;
            }
        }
    }
}
