package org.gtlcore.gtlcore.mixin.jei;

import org.gtlcore.gtlcore.client.gui.BlueprintBrowserPanel;

import net.minecraft.client.gui.screens.Screen;

import mezz.jei.gui.input.ClientInputHandler;
import mezz.jei.gui.input.UserInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 蓝图全屏预览期间屏蔽 JEI 的输入。
 * <p>
 * JEI 的物品列表占着屏幕右侧，全屏预览时它的输入区域（物品格子、开关按钮、搜索框）会吃掉落右上角
 * 「退出全屏」与右下角「关闭」上的点击，导致按钮没反应。全屏预览期间这里统一让 JEI 不处理输入，
 * 退出全屏后自动恢复。
 * </p>
 */
@Mixin(value = ClientInputHandler.class, remap = false)
public class ClientInputHandlerMixin {

    @Inject(method = "onGuiMouseClicked", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtlcore$blockMouseClicked(Screen screen, UserInput input, CallbackInfoReturnable<Boolean> cir) {
        if (BlueprintBrowserPanel.isFullscreenPreviewOpen()) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "onGuiMouseReleased", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtlcore$blockMouseReleased(Screen screen, UserInput input, CallbackInfoReturnable<Boolean> cir) {
        if (BlueprintBrowserPanel.isFullscreenPreviewOpen()) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "onGuiMouseScroll", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtlcore$blockMouseScroll(double mouseX, double mouseY, double delta,
                                          CallbackInfoReturnable<Boolean> cir) {
        if (BlueprintBrowserPanel.isFullscreenPreviewOpen()) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "onGuiMouseDragged", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtlcore$blockMouseDragged(Screen screen, double mouseX, double mouseY, int button, double dragX,
                                           double dragY, CallbackInfoReturnable<Boolean> cir) {
        if (BlueprintBrowserPanel.isFullscreenPreviewOpen()) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "onKeyboardKeyPressedPre", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtlcore$blockKeyPressedPre(Screen screen, UserInput input, CallbackInfoReturnable<Boolean> cir) {
        if (BlueprintBrowserPanel.isFullscreenPreviewOpen()) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "onKeyboardKeyPressedPost", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtlcore$blockKeyPressedPost(Screen screen, UserInput input, CallbackInfoReturnable<Boolean> cir) {
        if (BlueprintBrowserPanel.isFullscreenPreviewOpen()) {
            cir.setReturnValue(false);
        }
    }
}
