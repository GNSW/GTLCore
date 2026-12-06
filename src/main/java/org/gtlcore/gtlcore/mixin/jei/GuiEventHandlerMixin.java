package org.gtlcore.gtlcore.mixin.jei;

import org.gtlcore.gtlcore.client.gui.BlueprintBrowserPanel;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

import mezz.jei.gui.events.GuiEventHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 蓝图全屏预览期间跳过 JEI 的物品列表绘制。
 * <p>
 * JEI 的物品列表、书签/历史/物品列表开关三个按钮以及物品提示都是在
 * {@code ScreenEvent.Render.Post}（{@link GuiEventHandler#onDrawScreenPost}）里绘制的，
 * 比结构放置器界面本身更晚，因此会浮在全屏预览页上方。全屏预览打开时直接跳过这一轮绘制，
 * 退出全屏后自动恢复。
 * </p>
 */
@Mixin(value = GuiEventHandler.class, remap = false)
public class GuiEventHandlerMixin {

    @Inject(method = "onDrawScreenPost", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtlcore$hideOverlayInFullscreenPreview(Screen screen, GuiGraphics graphics, int mouseX, int mouseY,
                                                        CallbackInfo callbackInfo) {
        if (BlueprintBrowserPanel.isFullscreenPreviewOpen()) {
            callbackInfo.cancel();
        }
    }
}
