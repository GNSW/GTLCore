package org.gtlcore.gtlcore.mixin.mc.client;

import org.gtlcore.gtlcore.client.terminal.GtlTerminalHotbarClient;
import org.gtlcore.gtlcore.common.item.GtlTerminalHotbar;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Gui.class)
public abstract class TerminalHotbarGuiMixin {

    @Shadow
    @Final
    protected Minecraft minecraft;
    @Shadow
    protected int screenWidth;
    @Shadow
    protected int screenHeight;

    @Shadow
    private Player getCameraPlayer() {
        throw new AssertionError();
    }

    @Shadow
    private void renderSlot(GuiGraphics graphics, int x, int y, float partialTick, Player player, ItemStack stack, int seed) {}

    @Unique
    private boolean gtlcore$renderTerminalSlot() {
        return GtlTerminalHotbarClient.available(minecraft) && getCameraPlayer() == minecraft.player;
    }

    // Expand the bar by ten pixels on each side, including its offhand and attack indicators.
    @ModifyConstant(method = "renderHotbar", constant = @Constant(intValue = 91))
    private int gtlcore$expandHotbar(int halfWidth) {
        return gtlcore$renderTerminalSlot() ? halfWidth + 10 : halfWidth;
    }

    @ModifyConstant(method = "renderHotbar", constant = @Constant(intValue = 90))
    private int gtlcore$moveNormalStacks(int offset) {
        return gtlcore$renderTerminalSlot() ? offset - 10 : offset;
    }

    @ModifyExpressionValue(method = "renderHotbar",
                           at = @At(value = "FIELD",
                                    target = "Lnet/minecraft/world/entity/player/Inventory;selected:I"))
    private int gtlcore$getHighlightedSlot(int selected) {
        if (!gtlcore$renderTerminalSlot()) return selected;
        return GtlTerminalHotbar.of(minecraft.player.getInventory()).gtlcore$isTerminalSelected() ? 0 : selected + 1;
    }

    @WrapOperation(method = "renderHotbar",
                   at = @At(value = "INVOKE",
                            target = "Lnet/minecraft/client/gui/GuiGraphics;blit(Lnet/minecraft/resources/ResourceLocation;IIIIII)V",
                            ordinal = 0))
    private void gtlcore$drawHotbar(GuiGraphics graphics, ResourceLocation texture, int x, int y,
                                    int u, int v, int width, int height, Operation<Void> original) {
        if (!gtlcore$renderTerminalSlot()) {
            original.call(graphics, texture, x, y, u, v, width, height);
            return;
        }
        // Keep the two end caps and insert one repeat of the vanilla slot.
        original.call(graphics, texture, x, y, u, v, 21, height);
        original.call(graphics, texture, x + 21, y, u + 21, v, 20, height);
        original.call(graphics, texture, x + 41, y, u + 21, v, width - 21, height);
        graphics.renderOutline(x + 2, y + 2, 18, 18, 0xA2A8C8D5);
        graphics.flush();
    }

    @Inject(method = "renderHotbar",
            at = @At(value = "INVOKE",
                     target = "Lcom/mojang/blaze3d/vertex/PoseStack;popPose()V",
                     ordinal = 0,
                     shift = At.Shift.AFTER))
    private void gtlcore$drawTerminal(float partialTick, GuiGraphics graphics, CallbackInfo ci) {
        if (!gtlcore$renderTerminalSlot()) return;
        Player player = minecraft.player;
        var terminal = GtlTerminalHotbar.of(player.getInventory()).gtlcore$getTerminalStack();
        renderSlot(graphics, screenWidth / 2 - 98, screenHeight - 19, partialTick, player, terminal, 10);
    }
}
