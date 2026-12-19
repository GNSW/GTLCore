package org.gtlcore.gtlcore.client.ae2.wireless;

import org.gtlcore.gtlcore.integration.ae2.pattern.PatternProviderTargets;
import org.gtlcore.gtlcore.integration.ae2.pattern.PatternQuickUploadMetadata;
import org.gtlcore.gtlcore.integration.ae2.pattern.PatternQuickUploadRecipeTypeResolver;

import com.gregtechceu.gtceu.api.registry.GTRegistries;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import appeng.core.definitions.AEBlocks;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

abstract class PatternListScreen<T> extends Screen {

    protected static final int WIDTH = 264;
    protected static final int PADDING = 8;
    protected static final int INNER = WIDTH - PADDING * 2;
    private static final int LIST_TOP = 54;
    private static final int SEARCH_TOP = 36;
    private static final int ICON_SIZE = 16;
    private static final int TEXT_GAP = 3;
    private static final int GAP = 2;
    private static final int SCROLL_WIDTH = WirelessAeStyle.AE2_SCROLLBAR_WIDTH;
    private static final int MAX_ROWS = 6;

    protected record Row<T>(T value, Component name, Component detail, ResourceLocation type, ItemStack icon) {

        boolean hasType() {
            return !PatternProviderTargets.MANUAL.equals(type);
        }

        boolean matches(String key) {
            return UniversalSearch.contains(name.getString() + " " + detail.getString(), key) ||
                    hasType() && UniversalSearch.contains(type.toString(), key);
        }
    }

    protected static ItemStack recipeIcon(ResourceLocation id) {
        if (PatternQuickUploadRecipeTypeResolver.isMolecularRecipeTypeId(id)) return AEBlocks.MOLECULAR_ASSEMBLER.stack(1);
        var machine = PatternQuickUploadMetadata.recipeMachine(id);
        if (machine != null) {
            var stack = machine.asStack();
            if (!stack.isEmpty()) return stack;
        }
        var type = GTRegistries.RECIPE_TYPES.get(id);
        if (type != null && type.getIconSupplier() != null) {
            var icon = type.getIconSupplier().get();
            if (!icon.isEmpty()) return icon;
        }
        return AEBlocks.PATTERN_PROVIDER.stack(1);
    }

    private final boolean twoLines;
    private int rowHeight;
    private final List<Row<T>> rows;
    private final int footer;
    private List<Row<T>> filtered;
    private EditBox search;
    private int offset;
    private int visible;
    private int rowWidth;
    private boolean dragging;
    protected int left;
    protected int top;
    protected int bottom;

    PatternListScreen(Component title, List<Row<T>> rows, int footer) {
        super(title);
        this.twoLines = rows.stream().anyMatch(row -> !row.detail().getString().isEmpty());
        this.rows = rows;
        this.footer = footer;
    }

    protected abstract Component subtitle();

    protected abstract void choose(T value);

    protected boolean selected(T value) {
        return false;
    }

    @Override
    protected void init() {
        rowHeight = Math.max(ICON_SIZE, twoLines ? font.lineHeight * 2 + TEXT_GAP : font.lineHeight) + TEXT_GAP * 2 + GAP;
        visible = Math.max(1, Math.min(MAX_ROWS, (height - LIST_TOP - footer - PADDING * 2) / rowHeight));
        int panelHeight = LIST_TOP + visible * rowHeight + footer + PADDING;
        top = (height - panelHeight) / 2;
        bottom = top + panelHeight;
        left = (width - WIDTH) / 2;
        String query = search == null ? "" : search.getValue();
        int pad = WirelessAeStyle.AE2_TEXT_FIELD_PADDING;
        var hint = Component.translatable("gui.gtlcore.provider.search");
        search = addRenderableWidget(new EditBox(font, left + PADDING + pad, top + SEARCH_TOP + pad,
                WirelessAeStyle.ae2TextFieldTextWidth(font, INNER), WirelessAeStyle.AE2_TEXT_FIELD_HEIGHT - pad * 2, hint));
        search.setBordered(false);
        search.setTextColor(WirelessAeStyle.TEXT_FIELD_TEXT);
        search.setHint(hint);
        search.setMaxLength(net.minecraft.network.FriendlyByteBuf.MAX_STRING_LENGTH);
        search.setValue(query);
        search.setResponder(this::filter);
        filter(query);
        setInitialFocus(search);
        dragging = false;
    }

    private void filter(String query) {
        String key = query.strip().toLowerCase(Locale.ROOT);
        filtered = key.isEmpty() ? rows : rows.stream().filter(row -> row.matches(key)).toList();
        offset = 0;
        rowWidth = INNER - (filtered.size() > visible ? SCROLL_WIDTH + GAP * 2 : 0);
    }

    @Override
    public void tick() {
        search.tick();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        WirelessAeStyle.drawAe2Panel(graphics, left, top, WIDTH, bottom - top);
        WirelessAeStyle.drawAe2TextField(graphics, left + PADDING, top + SEARCH_TOP, INNER, true, search.isFocused());
        int x = left + PADDING;
        int y = top + LIST_TOP;
        String count = Integer.toString(filtered.size());
        graphics.drawString(font, count, x + INNER - font.width(count), top + PADDING, WirelessAeStyle.MUTED_TEXT, false);
        graphics.drawString(font, title, x, top + PADDING, WirelessAeStyle.TEXT, false);
        WirelessAeStyle.drawTrimmedString(graphics, font, subtitle(), x, top + 21, INNER, WirelessAeStyle.MUTED_TEXT);
        if (filtered.isEmpty()) {
            graphics.drawCenteredString(font, Component.translatable("gui.gtlcore.provider.empty"), width / 2, y + PADDING, WirelessAeStyle.TEXT);
        }
        int hovered = rowAt(mouseX, mouseY);
        for (int i = 0; i < visible && i + offset < filtered.size(); i++) {
            var row = filtered.get(i + offset);
            int rowY = y + i * rowHeight;
            boolean checked = selected(row.value());
            WirelessAeStyle.drawButtonBackground(graphics, x, rowY, rowWidth, rowHeight - GAP, true, checked, false, hovered == i + offset);
            int centerY = rowY + (rowHeight - GAP) / 2;
            graphics.renderItem(row.icon(), x + PADDING, centerY - ICON_SIZE / 2);
            int textX = x + PADDING + ICON_SIZE + PADDING;
            int textWidth = rowWidth - (textX - x) - PADDING - (checked ? ICON_SIZE : 0);
            int textY = twoLines ? rowY + TEXT_GAP : centerY - font.lineHeight / 2;
            WirelessAeStyle.drawTrimmedString(graphics, font, row.name(), textX, textY, textWidth, WirelessAeStyle.TEXT);
            if (twoLines) {
                WirelessAeStyle.drawTrimmedString(graphics, font, row.detail(), textX, textY + font.lineHeight + TEXT_GAP,
                        textWidth, WirelessAeStyle.MUTED_TEXT);
            }
        }
        WirelessAeStyle.drawAe2Scrollbar(graphics, x + INNER - SCROLL_WIDTH, y, visible * rowHeight - GAP, filtered.size(), visible, offset);
        super.render(graphics, mouseX, mouseY, partialTick);
        if (hovered >= 0) {
            var row = filtered.get(hovered);
            List<Component> tooltip = new ArrayList<>();
            tooltip.add(row.name());
            if (twoLines) tooltip.add(row.detail());
            if (row.hasType()) tooltip.add(Component.literal(row.type().toString()).withStyle(ChatFormatting.GRAY));
            graphics.renderComponentTooltip(font, tooltip, mouseX, mouseY);
        }
    }

    private int rowAt(double x, double y) {
        double dy = y - top - LIST_TOP;
        if (x < left + PADDING || x >= left + PADDING + rowWidth || dy < 0 || dy >= visible * rowHeight ||
                dy % rowHeight >= rowHeight - GAP)
            return -1;
        int index = offset + (int) dy / rowHeight;
        return index < filtered.size() ? index : -1;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (button == 1 && search.isMouseOver(x, y)) {
            search.setValue("");
            setFocused(search);
            return true;
        }
        if (button == 0) {
            if (x < left || x >= left + WIDTH || y < top || y >= bottom) {
                onClose();
                return true;
            }
            int index = rowAt(x, y);
            if (index >= 0) {
                choose(filtered.get(index).value());
                return true;
            }
            if (filtered.size() > visible && x >= left + PADDING + INNER - SCROLL_WIDTH && x < left + PADDING + INNER &&
                    y >= top + LIST_TOP && y < top + LIST_TOP + visible * rowHeight) {
                dragging = true;
                scrollTo(y);
                return true;
            }
        }
        return super.mouseClicked(x, y, button);
    }

    private void scrollTo(double y) {
        offset = WirelessAeStyle.ae2ScrollbarOffsetFromMouse(y, top + LIST_TOP, visible * rowHeight - GAP, filtered.size(), visible);
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (!dragging) return super.mouseDragged(x, y, button, dx, dy);
        scrollTo(y);
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        dragging = false;
        return super.mouseReleased(x, y, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double delta) {
        offset = WirelessAeStyle.clampScrollOffset(offset - (int) Math.signum(delta), filtered.size(), visible);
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
