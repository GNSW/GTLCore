package org.gtlcore.gtlcore.client.preview;

import org.gtlcore.gtlcore.api.gui.PatternPreviewWidget;

import com.gregtechceu.gtceu.api.gui.GuiTextures;

import com.lowdragmc.lowdraglib.gui.texture.GuiTextureGroup;
import com.lowdragmc.lowdraglib.gui.widget.ButtonWidget;
import com.lowdragmc.lowdraglib.gui.widget.DraggableScrollableWidgetGroup;
import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import org.lwjgl.glfw.GLFW;

/** One entry per placed controller, even when several slots use the same machine type. */
final class PreviewModulePanel extends WidgetGroup {

    private static final int PADDING = 5;
    private static final int ROW = 20;
    private static final int SCROLLBAR = 8;
    private static final int CLOSE = 14;
    private final PatternPreviewWidget preview;
    private final ItemStack host;
    private final ButtonWidget close;
    private final ButtonWidget all;
    private final DraggableScrollableWidgetGroup list;
    private int page = -1;

    PreviewModulePanel(PatternPreviewWidget preview, ItemStack host, Runnable dismiss) {
        super(0, 0, 1, 1);
        this.preview = preview;
        this.host = host;
        setClientSideWidget();
        setBackground(GuiTextures.BACKGROUND);
        close = new ButtonWidget(0, PADDING, CLOSE, CLOSE, new GuiTextureGroup(GuiTextures.BUTTON, GuiTextures.CLOSE_ICON),
                click -> dismiss.run());
        addWidget(close);
        all = new ButtonWidget(PADDING, PADDING, 1, CLOSE, (graphics, mouseX, mouseY, x, y, width, height) -> {
            GuiTextures.BUTTON.draw(graphics, mouseX, mouseY, x, y, width, height);
            var font = Minecraft.getInstance().font;
            var label = Component.translatable(preview.allModulesSelected() ?
                    "gui.gtlcore.preview.host_only" : "gui.gtlcore.preview.select_all");
            graphics.drawString(font, font.plainSubstrByWidth(label.getString(), width - PADDING * 2),
                    (int) x + PADDING, (int) y + (height - font.lineHeight) / 2, ChatFormatting.DARK_GRAY.getColor(), false);
        }, click -> preview.selectAllModules());
        addWidget(all);
        list = new DraggableScrollableWidgetGroup(PADDING, PADDING * 2 + CLOSE, 1, 1);
        list.setYScrollBarWidth(SCROLLBAR);
        list.setYBarStyle(GuiTextures.SLIDER_BACKGROUND_VERTICAL, GuiTextures.BUTTON);
        addWidget(list);
    }

    void layout(int width, int availableHeight, int currentPage) {
        int height = Math.min(availableHeight, PADDING * 3 + CLOSE + ROW * (preview.moduleCount() + 1));
        if (page == currentPage && width == getSizeWidth() && height == getSizeHeight()) return;
        page = currentPage;
        setSize(width, height);
        close.setSelfPosition(width - PADDING - CLOSE, PADDING);
        all.setSize(width - PADDING * 3 - CLOSE, CLOSE);
        list.clearAllWidgets();
        list.setScrollYOffset(0);
        list.setSize(width - PADDING * 2, height - PADDING * 3 - CLOSE);
        addRow(0, host, Component.translatable("gui.gtlcore.preview.host"), host.getHoverName());
        for (int i = 0; i < preview.moduleCount(); i++) {
            var stack = preview.moduleDefinition(i).asStack();
            var offset = preview.moduleOffset(i);
            var label = Component.literal((i + 1) + " ").append(stack.getHoverName());
            addRow(i + 1, stack, label, Component.translatable("gui.gtlcore.preview.module_position",
                    offset.getX(), offset.getY(), offset.getZ()));
        }
    }

    private void addRow(int row, ItemStack stack, Component label, Component detail) {
        int slot = row - 1;
        var button = new ButtonWidget(0, row * ROW, list.getSizeWidth() - SCROLLBAR, ROW,
                (graphics, mouseX, mouseY, x, y, width, height) -> {
                    boolean checked = row == 0 ? preview.hostIncluded() : preview.moduleSelected(slot);
                    GuiTextures.BUTTON.draw(graphics, mouseX, mouseY, x, y, width, height);
                    if (checked) GuiTextures.SELECT_BOX.draw(graphics, mouseX, mouseY, x, y, ROW, ROW);
                    graphics.renderItem(stack, (int) x + 2, (int) y + 2);
                    var font = Minecraft.getInstance().font;
                    String text = (checked ? "[+] " : "[-] ") + label.getString();
                    graphics.drawString(font, font.plainSubstrByWidth(text, width - ROW - PADDING),
                            (int) x + ROW, (int) y + (height - font.lineHeight) / 2,
                            (checked ? ChatFormatting.DARK_GREEN : ChatFormatting.DARK_GRAY).getColor(), false);
                }, click -> {
                    boolean solo = click.button == GLFW.GLFW_MOUSE_BUTTON_RIGHT;
                    if (row == 0) preview.toggleHost(solo);
                    else preview.toggleModule(slot, solo);
                });
        button.setHoverTooltips(label, detail, Component.translatable("gui.gtlcore.preview.module_controls"));
        list.addWidget(button);
    }
}
