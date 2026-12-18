package org.gtlcore.gtlcore.client.ftbquests;

import org.gtlcore.gtlcore.mixin.mc.client.MultiLineEditBoxAccessor;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Restores click-to-position lost because AbstractScrollWidget consumes clicks inside the content area. */
class QuestTranslationTextBox extends MultiLineEditBox {

    QuestTranslationTextBox(Font font, int x, int y, int width, int height, Component hint, Component narration) {
        super(font, x, y, width, height, hint, narration);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!active || !visible) return false;
        if (button == 0 && withinContentAreaPoint(mouseX, mouseY)) {
            var access = (MultiLineEditBoxAccessor) (Object) this;
            access.gtlcore$getTextField().setSelecting(Screen.hasShiftDown());
            access.gtlcore$seekCursorScreen(mouseX, mouseY);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }
}
