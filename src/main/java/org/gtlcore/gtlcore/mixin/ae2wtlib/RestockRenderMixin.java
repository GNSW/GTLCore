package org.gtlcore.gtlcore.mixin.ae2wtlib;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.item.ItemStack;

import de.mari_023.ae2wtlib.terminal.ItemWT;
import de.mari_023.ae2wtlib.wct.CraftingTerminalHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Both injections target HEAD. Run before AE2WTLib's RestockRender (priority 1000) formats the count.
@Mixin(value = GuiGraphics.class, priority = 900)
public abstract class RestockRenderMixin {

    @Inject(method = "renderItemDecorations(Lnet/minecraft/client/gui/Font;Lnet/minecraft/world/item/ItemStack;II)V",
            at = @At("HEAD"),
            cancellable = true)
    private void gtlcore$renderInfiniteRestock(Font font, ItemStack stack, int x, int y, CallbackInfo ci) {
        var player = Minecraft.getInstance().player;
        if (player == null || player.isCreative() || stack.getCount() <= 1) return;

        var handler = CraftingTerminalHandler.getCraftingTerminalHandler(player);
        // Creative cells report Long.MAX_VALUE. Adding the held stack makes the total negative.
        if (!handler.isRestockable(stack) || handler.getAccessibleAmount(stack) >= 0) return;
        if (!ItemWT.getBoolean(handler.getCraftingTerminal(), "restock") || !handler.inRange()) return;

        var graphics = (GuiGraphics) (Object) this;
        graphics.renderItemDecorations(font, stack, x, y, "");
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.translate(0, 0, 200);
            // The infinity glyph sits higher than digits on the same baseline.
            graphics.drawString(font, "∞", x + 16 - font.width("∞"), y + 9, 0xFFFFFF, true);
        } finally {
            pose.popPose();
        }
        ci.cancel();
    }
}
