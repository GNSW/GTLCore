package org.gtlcore.gtlcore.mixin.ldlib.gui.widget;

import com.lowdragmc.lowdraglib.gui.widget.Widget;

import net.minecraft.client.renderer.Rect2i;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Mixin(value = Widget.class, remap = false)
public abstract class HiddenWidgetExtraAreasMixin {

    @Inject(method = "getGuiExtraAreas", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtlcore$ignoreHiddenArea(Rect2i guiRect, List<Rect2i> list,
                                          CallbackInfoReturnable<List<Rect2i>> cir) {
        if (!((Widget) (Object) this).isVisible()) {
            cir.setReturnValue(list);
        }
    }
}
