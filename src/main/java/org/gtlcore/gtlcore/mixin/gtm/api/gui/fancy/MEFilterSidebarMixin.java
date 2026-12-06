package org.gtlcore.gtlcore.mixin.gtm.api.gui.fancy;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.client.gui.MEStorageConfiguratorTabLayout;
import org.gtlcore.gtlcore.common.machine.multiblock.part.TagFilterMEStockBusPartMachine;
import org.gtlcore.gtlcore.common.machine.multiblock.part.TagFilterMEStockHatchPartMachine;
import org.gtlcore.gtlcore.common.machine.multiblock.part.assembly.FilteredAssemblyPartMachine;

import com.gregtechceu.gtceu.api.gui.fancy.ConfiguratorPanel;
import com.gregtechceu.gtceu.api.gui.fancy.FancyMachineUIWidget;
import com.gregtechceu.gtceu.api.gui.fancy.IFancyUIProvider;
import com.gregtechceu.gtceu.api.gui.fancy.VerticalTabsWidget;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 标签过滤 ME 库存输入总线、输入仓以及机器过滤 ME 库存输入总成的设置侧栏与部件导航错开，避免按钮重叠。
 * <p>
 * 这几类页面设置按钮多，需要多列排布；而 GTCEu 默认把设置面板放在部件导航同一列（两者只差 6 像素），按钮会压在导航页签上。
 * 这里先启用多列排布，再把整个设置面板列移到部件导航左侧，保证两列不共享横向空间。没有导航（如页签切换界面）时保持原位置。
 */
@Mixin(value = FancyMachineUIWidget.class, remap = false)
public abstract class MEFilterSidebarMixin {

    @Unique
    private static final int PANEL_GAP = 2;

    @Unique
    private static final Set<Class<?>> REPORTED = Collections.newSetFromMap(new WeakHashMap<>());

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
        ConfiguratorPanel panel = ui.getConfiguratorPanel();
        if (nav.getMainTab() == null || !nav.isVisible() || panel.getTabs().isEmpty()) {
            return;
        }

        // 多列排布时额外的列往面板左侧展开，所以只需让面板本身（第一列）离开导航列，其余列自然更靠左。
        int targetX = nav.getSelfPositionX() - panel.getTabSize() - PANEL_GAP;
        if (panel.getSelfPositionX() == targetX) {
            return;
        }
        panel.setSelfPositionX(targetX);
        if (REPORTED.add(page.getClass())) {
            GTLCore.LOGGER.info("[GTL GUI] {} 设置侧栏与部件导航错开：导航X={} 面板X={} 页签数={} 子页签数={}",
                    page.getClass().getSimpleName(), nav.getSelfPositionX(), targetX, panel.getTabs().size(),
                    nav.getSubTabs().size());
        }
    }
}
