package org.gtlcore.gtlcore.mixin.mc.client;

import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.MultilineTextField;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(MultiLineEditBox.class)
public interface MultiLineEditBoxAccessor {

    @Accessor("textField")
    MultilineTextField gtlcore$getTextField();

    @Invoker("seekCursorScreen")
    void gtlcore$seekCursorScreen(double mouseX, double mouseY);
}
