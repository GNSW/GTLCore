package org.gtlcore.gtlcore.client.ae2.wireless;

import org.gtlcore.gtlcore.client.ae2.wireless.TagIngredientDrop.Choice;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;

/** A Forge GUI layer keeps the original menu, its edit box and its selection alive. */
final class TagChoiceScreen extends Screen {

    private static final int PADDING = 8;
    private static final int GAP = 4;
    private final List<Choice> choices;
    private final Consumer<Choice> select;
    private int left, top, rowHeight, rowWidth, visible, labelWidth, offset;
    private boolean dragging;

    TagChoiceScreen(List<Choice> choices, Consumer<Choice> select) {
        this(Component.translatable("gui.gtlcore.tag_drop.choose"), choices, select);
    }

    private TagChoiceScreen(Component title, List<Choice> choices, Consumer<Choice> select) {
        super(title);
        this.choices = choices;
        this.select = select;
    }

    static void notice(String key) {
        Minecraft.getInstance().pushGuiLayer(new TagChoiceScreen(Component.translatable(key), List.of(), null));
    }

    @Override
    protected void init() {
        rowHeight = font.lineHeight + GAP * 2;
        visible = Math.min(choices.size(), Math.max(1, (height - PADDING * 4) / rowHeight - 1));
        labelWidth = choices.stream().mapToInt(c -> font.width(c.group())).max().orElse(0) + PADDING;
        int textWidth = choices.stream().mapToInt(c -> font.width(c.value())).max().orElse(0);
        int content = Math.max(font.width(title), labelWidth + textWidth) + GAP * 2;
        rowWidth = Math.min(content, width - PADDING * 4 - scrollWidth());
        left = (width - rowWidth - scrollWidth()) / 2;
        top = (height - (visible + 1) * rowHeight) / 2;
        offset = WirelessAeStyle.clampScrollOffset(offset, choices.size(), visible);
        dragging = false;
    }

    private int scrollWidth() {
        return choices.size() > visible ? WirelessAeStyle.AE2_SCROLLBAR_WIDTH + GAP : 0;
    }

    private int rowAt(double x, double y) {
        double dy = y - top - rowHeight;
        if (x < left || x >= left + rowWidth || dy < 0 || dy >= visible * rowHeight) return -1;
        return offset + (int) dy / rowHeight;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        WirelessAeStyle.drawAe2Panel(graphics, left - PADDING, top - PADDING,
                rowWidth + scrollWidth() + PADDING * 2, (visible + 1) * rowHeight + PADDING * 2);
        WirelessAeStyle.drawTrimmedString(graphics, font, title, left + GAP, top + GAP, rowWidth - GAP * 2,
                choices.isEmpty() ? WirelessAeStyle.WARNING_TEXT : WirelessAeStyle.TEXT);
        int hovered = rowAt(mouseX, mouseY);
        int valueWidth = rowWidth - labelWidth - GAP * 2;
        for (int i = 0; i < visible; i++) {
            Choice choice = choices.get(offset + i);
            int y = top + (i + 1) * rowHeight;
            boolean hot = hovered == offset + i;
            if (hot) {
                WirelessAeStyle.drawAe2TextField(graphics, left, y + (rowHeight - WirelessAeStyle.AE2_TEXT_FIELD_HEIGHT) / 2,
                        rowWidth, true, true);
            }
            graphics.drawString(font, choice.group(), left + GAP, y + GAP,
                    hot ? WirelessAeStyle.TEXT_FIELD_TEXT : WirelessAeStyle.MUTED_TEXT, false);
            WirelessAeStyle.drawTrimmedString(graphics, font, Component.literal(choice.value()),
                    left + GAP + labelWidth, y + GAP, valueWidth, hot ? WirelessAeStyle.TEXT_FIELD_TEXT : WirelessAeStyle.TEXT);
        }
        WirelessAeStyle.drawAe2Scrollbar(graphics, left + rowWidth + GAP, top + rowHeight, visible * rowHeight,
                choices.size(), visible, offset);
        if (hovered >= 0 && font.width(choices.get(hovered).value()) > valueWidth) {
            graphics.renderTooltip(font, Component.literal(choices.get(hovered).value()), mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        int row = rowAt(x, y);
        if (button == 0 && row >= 0) {
            onClose();
            select.accept(choices.get(row));
        } else if (button == 0 && scrollWidth() > 0 && x >= left + rowWidth + GAP && x < left + rowWidth + scrollWidth() &&
                y >= top + rowHeight && y < top + (visible + 1) * rowHeight) {
                    dragging = true;
                    scrollTo(y);
                } else
            if (button == 1 || choices.isEmpty() || x < left - PADDING || x >= left + rowWidth + scrollWidth() + PADDING ||
                    y < top - PADDING || y >= top + (visible + 1) * rowHeight + PADDING) {
                        onClose();
                    }
        return true;
    }

    private void scrollTo(double y) {
        offset = WirelessAeStyle.ae2ScrollbarOffsetFromMouse(y, top + rowHeight, visible * rowHeight, choices.size(), visible);
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (dragging) scrollTo(y);
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        dragging = false;
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double delta) {
        offset = WirelessAeStyle.clampScrollOffset(offset - (int) Math.signum(delta), choices.size(), visible);
        return true;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        minecraft.popGuiLayer();
    }
}
