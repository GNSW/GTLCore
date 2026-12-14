package org.gtlcore.gtlcore.client.ae2.wireless;

import org.gtlcore.gtlcore.client.ae2.JeiTerminalSearchTarget;
import org.gtlcore.gtlcore.client.ae2.TerminalSearch;
import org.gtlcore.gtlcore.client.renderer.BlockHighlightHandler;
import org.gtlcore.gtlcore.integration.ae2.throughput.METhroughputMonitorPart;
import org.gtlcore.gtlcore.integration.ae2.throughput.ThroughputMonitorTerminalLayout;
import org.gtlcore.gtlcore.integration.ae2.throughput.ThroughputMonitorTerminalMenu;
import org.gtlcore.gtlcore.integration.ae2.throughput.ThroughputMonitorTerminalPart;
import org.gtlcore.gtlcore.integration.ae2.throughput.ThroughputMonitorUpdateInterval;
import org.gtlcore.gtlcore.integration.ae2.wireless.WirelessAePackets;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

import appeng.api.config.Settings;
import appeng.api.config.SortDir;
import appeng.api.config.SortOrder;
import appeng.api.stacks.AEKey;
import appeng.api.storage.AEKeyFilter;
import appeng.client.gui.AEBaseScreen;
import appeng.client.gui.Icon;
import appeng.client.gui.style.BackgroundGenerator;
import appeng.client.gui.style.ScreenStyle;
import appeng.client.gui.widgets.SettingToggleButton;
import appeng.core.localization.GuiText;
import appeng.items.storage.ViewCellItem;
import appeng.menu.SlotSemantics;
import appeng.util.prioritylist.IPartitionList;
import de.mari_023.ae2wtlib.wut.CycleTerminalButton;
import de.mari_023.ae2wtlib.wut.IUniversalTerminalCapable;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class ThroughputMonitorTerminalScreen extends AEBaseScreen<ThroughputMonitorTerminalMenu>
                                             implements IUniversalTerminalCapable, JeiTerminalSearchTarget {

    private static final int GROUP_ICON_X = ThroughputMonitorTerminalLayout.LIST_X + 19;
    private static final int GROUP_NAME_X = ThroughputMonitorTerminalLayout.LIST_X + 38;
    private static final int SOURCE_POSITION_X = ThroughputMonitorTerminalLayout.LIST_X + 22;
    private static final int ROW_RATE_RIGHT = ThroughputMonitorTerminalLayout.LIST_X +
            ThroughputMonitorTerminalLayout.LIST_CONTENT_WIDTH - 1;
    private static final int ROW_TEXT_GAP = 4;
    private static final int ROW_ICON_Y_OFFSET = 3;
    private static final int ROW_TEXT_Y_OFFSET = 7;
    private static final int ROW_SEPARATOR_X = ThroughputMonitorTerminalLayout.LIST_X + 18;
    private static final int ROW_SEPARATOR_WIDTH = ROW_RATE_RIGHT - ROW_SEPARATOR_X;
    private static final int SLOT_BACKGROUND_OFFSET = 1;
    private static final float VIEW_CELL_ICON_OPACITY = 0.4F;
    private static final int HIGHLIGHT_DURATION_MILLIS = 15_000;
    private static final Comparator<ThroughputMonitorTerminalMenu.Entry> ENTRY_NAME_ORDER = Comparator
            .comparing(
                    (ThroughputMonitorTerminalMenu.Entry entry) -> entry.key().getDisplayName().getString(),
                    String.CASE_INSENSITIVE_ORDER)
            .thenComparing(entry -> entry.key().getId().toString());
    private static final Comparator<ThroughputMonitorTerminalMenu.Entry> ENTRY_MOD_ORDER = Comparator
            .comparing(
                    (ThroughputMonitorTerminalMenu.Entry entry) -> entry.key().getId().getNamespace(),
                    String.CASE_INSENSITIVE_ORDER)
            .thenComparing(ENTRY_NAME_ORDER);
    private static final Comparator<ThroughputMonitorTerminalMenu.Entry> ENTRY_AMOUNT_ORDER = Comparator
            .comparingDouble(ThroughputMonitorTerminalScreen::normalizedActivity)
            .thenComparing(ENTRY_NAME_ORDER);

    private static SortOrder rememberedSortOrder = SortOrder.NAME;
    private static SortDir rememberedSortDirection = SortDir.ASCENDING;
    private static ThroughputMonitorUpdateInterval rememberedUpdateInterval = ThroughputMonitorUpdateInterval.SECOND;

    private final Set<AEKey> expandedKeys = new HashSet<>();
    private final List<ItemStack> currentViewCells = new ArrayList<>();
    private @Nullable IPartitionList viewCellFilter;
    private EditBox searchField;
    private final SettingToggleButton<SortOrder> sortByButton;
    private final SettingToggleButton<SortDir> sortDirectionButton;
    private Button updateIntervalButton;
    private SortOrder sortOrder = rememberedSortOrder;
    private SortDir sortDirection = rememberedSortDirection;
    private ThroughputMonitorUpdateInterval updateInterval = rememberedUpdateInterval;
    private List<ThroughputMonitorTerminalMenu.Entry> sortedEntriesSource = List.of();
    private List<ThroughputMonitorTerminalMenu.Entry> sortedEntries = List.of();
    private SortOrder sortedEntriesOrder;
    private SortDir sortedEntriesDirection;
    private int scrollOffset;
    private boolean draggingScrollbar;
    private boolean leftShiftDown;
    private boolean rightShiftDown;
    private List<ThroughputMonitorTerminalMenu.Entry> frozenEntries;
    private Map<AEKey, List<ThroughputMonitorTerminalMenu.SourceEntry>> frozenSources;

    public ThroughputMonitorTerminalScreen(ThroughputMonitorTerminalMenu menu, Inventory inventory,
                                           Component title, ScreenStyle style) {
        super(menu, inventory, title, style);
        this.sortByButton = new SettingToggleButton<>(
                Settings.SORT_BY,
                this.sortOrder,
                (button, backwards) -> setSortOrder(button.getNextValue(backwards)));
        addToLeftToolbar(this.sortByButton);
        this.sortDirectionButton = new SettingToggleButton<>(
                Settings.SORT_DIRECTION,
                this.sortDirection,
                (button, backwards) -> setSortDirection(button.getNextValue(backwards)));
        addToLeftToolbar(this.sortDirectionButton);
        if (menu.isUniversalTerminal()) {
            addToLeftToolbar(new CycleTerminalButton(ignored -> cycleTerminal()));
        }
    }

    @Override
    public void gtlcore$setJeiSearchText(String searchText) {
        TerminalSearch.setQuery(this.searchField, searchText);
    }

    @Override
    public List<SearchField> gtlcore$jeiSearchFields() {
        Rect2i area = new Rect2i(leftPos + ThroughputMonitorTerminalLayout.SEARCH_PANEL_X,
                topPos + ThroughputMonitorTerminalLayout.SEARCH_PANEL_Y,
                ThroughputMonitorTerminalLayout.SEARCH_PANEL_WIDTH, WirelessAeStyle.TEXT_FIELD_HEIGHT);
        return List.of(new SearchField(searchField, area, this::gtlcore$setJeiSearchText));
    }

    @Override
    protected void init() {
        super.init();
        this.searchField = new EditBox(
                this.font,
                this.leftPos + ThroughputMonitorTerminalLayout.SEARCH_X,
                this.topPos + ThroughputMonitorTerminalLayout.SEARCH_Y,
                ThroughputMonitorTerminalLayout.SEARCH_WIDTH,
                ThroughputMonitorTerminalLayout.SEARCH_HEIGHT,
                Component.translatable("field.gtlcore.throughput_monitor_terminal.search"));
        TerminalSearch.configure(this.searchField, Component.translatable("tooltip.gtlcore.throughput_monitor_terminal.search"),
                Items.IRON_INGOT.getDescription());
        this.searchField.setBordered(false);
        this.searchField.setTextColor(WirelessAeStyle.TEXT_FIELD_TEXT);
        this.searchField.setTextColorUneditable(WirelessAeStyle.TEXT_FIELD_UNEDITABLE);
        this.searchField.setHint(Component.translatable("field.gtlcore.throughput_monitor_terminal.search_hint"));
        this.searchField.setResponder(ignored -> this.scrollOffset = 0);
        this.addRenderableWidget(this.searchField);
        this.updateIntervalButton = WirelessAeStyle.button(
                this.leftPos + ThroughputMonitorTerminalLayout.UPDATE_INTERVAL_BUTTON_X,
                this.topPos + ThroughputMonitorTerminalLayout.UPDATE_INTERVAL_BUTTON_Y,
                ThroughputMonitorTerminalLayout.UPDATE_INTERVAL_BUTTON_WIDTH,
                ThroughputMonitorTerminalLayout.UPDATE_INTERVAL_BUTTON_HEIGHT,
                Component.literal(this.updateInterval.label()),
                ignored -> setUpdateInterval(this.updateInterval.next(false)));
        updateIntervalButtonTooltip();
        this.addRenderableWidget(this.updateIntervalButton);
        sendUpdateInterval();
        clampScrollOffset();
    }

    @Override
    public void storeState() {
        rememberedSortOrder = this.sortOrder;
        rememberedSortDirection = this.sortDirection;
        rememberedUpdateInterval = this.updateInterval;
    }

    @Override
    public void containerTick() {
        super.containerTick();
        this.searchField.tick();
        updateViewCellFilter();
        clampScrollOffset();
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (isShiftKey(keyCode)) {
            boolean wasUnlocked = !isSnapshotLocked();
            setShiftState(keyCode, true);
            if (wasUnlocked) {
                freezeSnapshot();
            }
            return true;
        }
        if (this.searchField.keyPressed(keyCode, scanCode, modifiers)) {
            return true;
        }
        if (this.searchField.isFocused() &&
                keyCode == this.minecraft.options.keyInventory.getKey().getValue()) {
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (isShiftKey(keyCode)) {
            setShiftState(keyCode, false);
            if (!isSnapshotLocked()) {
                this.frozenEntries = null;
                this.frozenSources = null;
            }
            return true;
        }
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    @Override
    public void render(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        renderMonitorTooltip(graphics, mouseX, mouseY);
    }

    @Override
    public void drawBG(@NotNull GuiGraphics graphics, int offsetX, int offsetY, int mouseX, int mouseY,
                       float partialTick) {
        super.drawBG(graphics, offsetX, offsetY, mouseX, mouseY, partialTick);
        WirelessAeStyle.drawTextField(
                graphics,
                this.leftPos + ThroughputMonitorTerminalLayout.SEARCH_PANEL_X,
                this.topPos + ThroughputMonitorTerminalLayout.SEARCH_PANEL_Y,
                ThroughputMonitorTerminalLayout.SEARCH_PANEL_WIDTH);
        WirelessAeStyle.drawInsetPanel(
                graphics,
                this.leftPos + ThroughputMonitorTerminalLayout.LIST_PANEL_X,
                this.topPos + ThroughputMonitorTerminalLayout.LIST_PANEL_Y,
                ThroughputMonitorTerminalLayout.LIST_PANEL_WIDTH,
                ThroughputMonitorTerminalLayout.LIST_PANEL_HEIGHT);
        drawViewCellSlotBackgrounds(graphics);
        drawPlayerInventorySlotBackgrounds(graphics);

        List<DisplayRow> rows = getDisplayRows();
        this.scrollOffset = WirelessAeStyle.clampScrollOffset(
                this.scrollOffset,
                rows.size(),
                ThroughputMonitorTerminalLayout.VISIBLE_ROWS);
        int drawnRows = Math.min(
                ThroughputMonitorTerminalLayout.VISIBLE_ROWS,
                Math.max(0, rows.size() - this.scrollOffset));
        for (int rowIndex = 0; rowIndex < drawnRows - 1; rowIndex++) {
            int separatorY = this.topPos + ThroughputMonitorTerminalLayout.LIST_Y +
                    (rowIndex + 1) * ThroughputMonitorTerminalLayout.LIST_ROW_HEIGHT - 2;
            WirelessAeStyle.drawSeparator(
                    graphics,
                    this.leftPos + ROW_SEPARATOR_X,
                    separatorY,
                    ROW_SEPARATOR_WIDTH);
        }

        WirelessAeStyle.drawAe2Scrollbar(
                graphics,
                this.leftPos + ThroughputMonitorTerminalLayout.SCROLLBAR_X,
                this.topPos + ThroughputMonitorTerminalLayout.SCROLLBAR_Y,
                ThroughputMonitorTerminalLayout.SCROLLBAR_HEIGHT,
                rows.size(),
                ThroughputMonitorTerminalLayout.VISIBLE_ROWS,
                this.scrollOffset);
    }

    private void drawPlayerInventorySlotBackgrounds(GuiGraphics graphics) {
        for (int row = 0; row < ThroughputMonitorTerminalLayout.INVENTORY_ROWS; row++) {
            for (int column = 0; column < ThroughputMonitorTerminalLayout.INVENTORY_COLUMNS; column++) {
                drawSlotBackground(
                        graphics,
                        ThroughputMonitorTerminalLayout.PLAYER_INVENTORY_X +
                                column * ThroughputMonitorTerminalLayout.SLOT_SIZE,
                        ThroughputMonitorTerminalLayout.PLAYER_INVENTORY_Y +
                                row * ThroughputMonitorTerminalLayout.SLOT_SIZE);
            }
        }
        for (int column = 0; column < ThroughputMonitorTerminalLayout.INVENTORY_COLUMNS; column++) {
            drawSlotBackground(
                    graphics,
                    ThroughputMonitorTerminalLayout.PLAYER_INVENTORY_X +
                            column * ThroughputMonitorTerminalLayout.SLOT_SIZE,
                    ThroughputMonitorTerminalLayout.PLAYER_HOTBAR_Y);
        }
    }

    private void drawViewCellSlotBackgrounds(GuiGraphics graphics) {
        BackgroundGenerator.draw(
                ThroughputMonitorTerminalLayout.VIEW_CELL_PANEL_WIDTH,
                ThroughputMonitorTerminalLayout.VIEW_CELL_PANEL_HEIGHT,
                graphics,
                this.leftPos + ThroughputMonitorTerminalLayout.VIEW_CELL_PANEL_X,
                this.topPos + ThroughputMonitorTerminalLayout.VIEW_CELL_PANEL_Y);
        for (int slotIndex = 0; slotIndex < ThroughputMonitorTerminalPart.VIEW_CELL_SLOT_COUNT; slotIndex++) {
            int slotY = ThroughputMonitorTerminalLayout.VIEW_CELL_Y +
                    slotIndex * ThroughputMonitorTerminalLayout.SLOT_SIZE;
            drawSlotBackground(graphics, ThroughputMonitorTerminalLayout.VIEW_CELL_X, slotY);
            Icon.BACKGROUND_VIEW_CELL.getBlitter()
                    .dest(
                            this.leftPos + ThroughputMonitorTerminalLayout.VIEW_CELL_X,
                            this.topPos + slotY)
                    .opacity(VIEW_CELL_ICON_OPACITY)
                    .blit(graphics);
        }
    }

    private void drawSlotBackground(GuiGraphics graphics, int slotX, int slotY) {
        Icon.SLOT_BACKGROUND.getBlitter().copy()
                .dest(
                        this.leftPos + slotX - SLOT_BACKGROUND_OFFSET,
                        this.topPos + slotY - SLOT_BACKGROUND_OFFSET)
                .blit(graphics);
    }

    @Override
    public void drawFG(@NotNull GuiGraphics graphics, int offsetX, int offsetY, int mouseX, int mouseY) {
        super.drawFG(graphics, offsetX, offsetY, mouseX, mouseY);
        graphics.drawString(
                this.font,
                this.title,
                ThroughputMonitorTerminalLayout.TITLE_X,
                ThroughputMonitorTerminalLayout.TITLE_Y,
                WirelessAeStyle.TEXT,
                false);
        graphics.drawString(
                this.font,
                this.playerInventoryTitle,
                ThroughputMonitorTerminalLayout.PLAYER_INVENTORY_LABEL_X,
                ThroughputMonitorTerminalLayout.PLAYER_INVENTORY_LABEL_Y,
                WirelessAeStyle.TEXT,
                false);

        List<DisplayRow> rows = getDisplayRows();
        int drawnRows = Math.min(
                ThroughputMonitorTerminalLayout.VISIBLE_ROWS,
                Math.max(0, rows.size() - this.scrollOffset));
        for (int rowIndex = 0; rowIndex < drawnRows; rowIndex++) {
            DisplayRow row = rows.get(this.scrollOffset + rowIndex);
            int rowY = ThroughputMonitorTerminalLayout.LIST_Y +
                    rowIndex * ThroughputMonitorTerminalLayout.LIST_ROW_HEIGHT;
            if (row.isSourceRow()) {
                drawSourceRow(graphics, row, rowY);
            } else {
                drawGroupRow(graphics, row, rowY, mouseX, mouseY);
            }
        }

        if (rows.isEmpty()) {
            WirelessAeStyle.drawTrimmedString(
                    graphics,
                    this.font,
                    Component.translatable("label.gtlcore.throughput_monitor_terminal.no_activity"),
                    ThroughputMonitorTerminalLayout.LIST_X + 2,
                    ThroughputMonitorTerminalLayout.LIST_Y + ROW_TEXT_Y_OFFSET,
                    ThroughputMonitorTerminalLayout.LIST_CONTENT_WIDTH - 4,
                    WirelessAeStyle.MUTED_TEXT);
        }
    }

    private void drawGroupRow(GuiGraphics graphics, DisplayRow row, int rowY, int mouseX, int mouseY) {
        ThroughputMonitorTerminalMenu.Entry entry = row.group().entry();
        boolean canExpand = entry.sourceCount() > 0;
        boolean expanded = this.expandedKeys.contains(entry.key());
        drawExpandButton(graphics, rowY + ROW_ICON_Y_OFFSET, canExpand, expanded, mouseX, mouseY);

        graphics.renderItem(entry.key().wrapForDisplayOrFilter(), GROUP_ICON_X, rowY + ROW_ICON_Y_OFFSET);
        Component rate = rateText(entry.key(), entry.insertedPerSecond(), entry.extractedPerSecond());
        int rateWidth = Math.min(this.font.width(rate), ROW_RATE_RIGHT - GROUP_NAME_X);
        int rateX = ROW_RATE_RIGHT - rateWidth;
        int nameWidth = Math.max(1, rateX - ROW_TEXT_GAP - GROUP_NAME_X);
        WirelessAeStyle.drawTrimmedString(
                graphics,
                this.font,
                entry.key().getDisplayName(),
                GROUP_NAME_X,
                rowY + ROW_TEXT_Y_OFFSET,
                nameWidth,
                WirelessAeStyle.TEXT);
        WirelessAeStyle.drawTrimmedString(
                graphics,
                this.font,
                rate,
                rateX,
                rowY + ROW_TEXT_Y_OFFSET,
                rateWidth,
                WirelessAeStyle.TEXT);
    }

    private void drawExpandButton(GuiGraphics graphics, int y, boolean active, boolean expanded,
                                  int mouseX, int mouseY) {
        if (!active) {
            return;
        }
        int screenX = this.leftPos + ThroughputMonitorTerminalLayout.EXPAND_BUTTON_X;
        int screenY = this.topPos + y;
        boolean hovered = isInsideRect(
                mouseX,
                mouseY,
                screenX,
                screenY,
                ThroughputMonitorTerminalLayout.EXPAND_BUTTON_SIZE,
                ThroughputMonitorTerminalLayout.EXPAND_BUTTON_SIZE);
        WirelessAeStyle.drawButtonBackground(
                graphics,
                ThroughputMonitorTerminalLayout.EXPAND_BUTTON_X,
                y,
                ThroughputMonitorTerminalLayout.EXPAND_BUTTON_SIZE,
                ThroughputMonitorTerminalLayout.EXPAND_BUTTON_SIZE,
                true,
                false,
                false,
                hovered);
        String symbol = expanded ? "-" : "+";
        graphics.drawString(
                this.font,
                symbol,
                ThroughputMonitorTerminalLayout.EXPAND_BUTTON_X +
                        (ThroughputMonitorTerminalLayout.EXPAND_BUTTON_SIZE - this.font.width(symbol)) / 2,
                y + (ThroughputMonitorTerminalLayout.EXPAND_BUTTON_SIZE - this.font.lineHeight) / 2,
                WirelessAeStyle.TEXT,
                false);
    }

    private void drawSourceRow(GuiGraphics graphics, DisplayRow row, int rowY) {
        ThroughputMonitorTerminalMenu.SourceEntry source = row.source();
        Component position = Component.translatable(
                "label.gtlcore.throughput_monitor_terminal.source",
                source.pos().getX(),
                source.pos().getY(),
                source.pos().getZ());
        Component rate = rateText(
                row.group().entry().key(),
                source.insertedPerSecond(),
                source.extractedPerSecond());
        int rateWidth = Math.min(this.font.width(rate), ROW_RATE_RIGHT - SOURCE_POSITION_X);
        int rateX = ROW_RATE_RIGHT - rateWidth;
        int positionWidth = Math.max(1, rateX - ROW_TEXT_GAP - SOURCE_POSITION_X);
        WirelessAeStyle.drawTrimmedString(
                graphics,
                this.font,
                position,
                SOURCE_POSITION_X,
                rowY + ROW_TEXT_Y_OFFSET,
                positionWidth,
                WirelessAeStyle.MUTED_TEXT);
        WirelessAeStyle.drawTrimmedString(
                graphics,
                this.font,
                rate,
                rateX,
                rowY + ROW_TEXT_Y_OFFSET,
                rateWidth,
                WirelessAeStyle.TEXT);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 1 && this.sortByButton.isMouseOver(mouseX, mouseY)) {
            setSortOrder(this.sortByButton.getNextValue(true));
            return true;
        }
        if (button == 1 && this.sortDirectionButton.isMouseOver(mouseX, mouseY)) {
            setSortDirection(this.sortDirectionButton.getNextValue(true));
            return true;
        }
        if (button == 1 && this.updateIntervalButton.isMouseOver(mouseX, mouseY)) {
            setUpdateInterval(this.updateInterval.next(true));
            return true;
        }
        if (button == 0 && handleScrollbarClick(mouseX, mouseY)) {
            return true;
        }
        if (button == 0 && handleRowClick(mouseX, mouseY)) {
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (this.draggingScrollbar) {
            updateScrollOffsetFromMouse(mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        this.draggingScrollbar = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (isInsideList(mouseX, mouseY) && scrollBy(delta)) {
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    private boolean handleRowClick(double mouseX, double mouseY) {
        DisplayRow row = rowAt(mouseX, mouseY);
        if (row == null) {
            return false;
        }
        if (!row.isSourceRow()) {
            if (isSnapshotLocked()) {
                return true;
            }
            int buttonX = this.leftPos + ThroughputMonitorTerminalLayout.EXPAND_BUTTON_X;
            if (!isInsideRect(
                    mouseX,
                    mouseY,
                    buttonX,
                    rowScreenY(mouseY),
                    ThroughputMonitorTerminalLayout.EXPAND_BUTTON_SIZE,
                    ThroughputMonitorTerminalLayout.EXPAND_BUTTON_SIZE)) {
                return false;
            }
            AEKey key = row.group().entry().key();
            if (row.group().entry().sourceCount() <= 0) {
                return true;
            }
            boolean expanding = !this.expandedKeys.remove(key);
            if (expanding) {
                this.expandedKeys.add(key);
            }
            WirelessAePackets.CHANNEL.sendToServer(
                    new WirelessAePackets.SetThroughputMonitorSourceTrackingPacket(
                            this.menu.containerId,
                            key,
                            expanding));
            clampScrollOffset();
            return true;
        }

        ThroughputMonitorTerminalMenu.SourceEntry source = row.source();
        ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, source.dimension());
        BlockHighlightHandler.highlight(
                source.pos(),
                source.side(),
                dimension,
                System.currentTimeMillis() + HIGHLIGHT_DURATION_MILLIS,
                new AABB(source.pos()));
        return true;
    }

    private boolean handleScrollbarClick(double mouseX, double mouseY) {
        List<DisplayRow> rows = getDisplayRows();
        if (!WirelessAeStyle.needsScrollbar(rows.size(), ThroughputMonitorTerminalLayout.VISIBLE_ROWS) ||
                !isInsideRect(
                        mouseX,
                        mouseY,
                        this.leftPos + ThroughputMonitorTerminalLayout.SCROLLBAR_X,
                        this.topPos + ThroughputMonitorTerminalLayout.SCROLLBAR_Y,
                        WirelessAeStyle.AE2_SCROLLBAR_WIDTH,
                        ThroughputMonitorTerminalLayout.SCROLLBAR_HEIGHT)) {
            return false;
        }
        this.draggingScrollbar = true;
        updateScrollOffsetFromMouse(mouseY);
        return true;
    }

    private void renderMonitorTooltip(GuiGraphics graphics, int mouseX, int mouseY) {
        if (this.hoveredSlot != null && !this.hoveredSlot.hasItem() &&
                this.menu.getSlots(SlotSemantics.VIEW_CELL).contains(this.hoveredSlot)) {
            graphics.renderTooltip(this.font, GuiText.TerminalViewCellsTooltip.text(), mouseX, mouseY);
            return;
        }
        DisplayRow row = rowAt(mouseX, mouseY);
        if (row == null) {
            return;
        }
        if (!row.isSourceRow()) {
            if (mouseX >= this.leftPos + ThroughputMonitorTerminalLayout.EXPAND_BUTTON_X &&
                    mouseX < this.leftPos + ThroughputMonitorTerminalLayout.EXPAND_BUTTON_X +
                            ThroughputMonitorTerminalLayout.EXPAND_BUTTON_SIZE) {
                String tooltipKey = row.group().entry().sourceCount() <= 0 ?
                        "tooltip.gtlcore.throughput_monitor_terminal.no_sources" :
                        (this.expandedKeys.contains(row.group().entry().key()) ?
                                "tooltip.gtlcore.throughput_monitor_terminal.collapse" :
                                "tooltip.gtlcore.throughput_monitor_terminal.expand");
                graphics.renderTooltip(this.font, Component.translatable(tooltipKey), mouseX, mouseY);
            } else if (mouseX >= this.leftPos + GROUP_ICON_X &&
                    mouseX < this.leftPos + GROUP_ICON_X + ThroughputMonitorTerminalLayout.EXPAND_BUTTON_SIZE) {
                        graphics.renderTooltip(
                                this.font,
                                row.group().entry().key().wrapForDisplayOrFilter(),
                                mouseX,
                                mouseY);
                    }
            return;
        }

        ThroughputMonitorTerminalMenu.SourceEntry source = row.source();
        List<Component> tooltip = List.of(
                row.group().entry().key().getDisplayName(),
                Component.translatable(
                        "tooltip.gtlcore.throughput_monitor_terminal.dimension",
                        source.dimension().toString()),
                Component.translatable(
                        "tooltip.gtlcore.throughput_monitor_terminal.position",
                        source.pos().getX(),
                        source.pos().getY(),
                        source.pos().getZ()),
                Component.translatable(
                        "tooltip.gtlcore.throughput_monitor_terminal.side",
                        directionText(source.side())),
                rateText(row.group().entry().key(), source.insertedPerSecond(), source.extractedPerSecond()),
                Component.translatable("tooltip.gtlcore.throughput_monitor_terminal.highlight"));
        graphics.renderComponentTooltip(this.font, tooltip, mouseX, mouseY);
    }

    private List<DisplayRow> getDisplayRows() {
        TerminalSearch query = TerminalSearch.parse(WirelessTerminalScreenSupport.normalizedQuery(this.searchField));
        List<DisplayRow> rows = new ArrayList<>();
        for (ThroughputMonitorTerminalMenu.Entry entry : getSortedVisibleEntries()) {
            if (this.viewCellFilter != null && !this.viewCellFilter.isListed(entry.key())) {
                continue;
            }
            boolean resourceMatches = resourceMatches(entry.key(), query);
            if (query.exact() && !resourceMatches) continue;
            List<ThroughputMonitorTerminalMenu.SourceEntry> sources = getVisibleSources(entry.key());
            if (!resourceMatches) {
                sources = sources.stream()
                        .filter(source -> sourceSearchText(source).contains(query.text()))
                        .toList();
            }
            if (!resourceMatches && sources.isEmpty()) {
                continue;
            }

            GroupView group = new GroupView(entry);
            rows.add(new DisplayRow(group, null));
            if (!this.expandedKeys.contains(entry.key())) {
                continue;
            }
            for (ThroughputMonitorTerminalMenu.SourceEntry source : sources) {
                rows.add(new DisplayRow(group, source));
            }
        }
        return rows;
    }

    private void updateViewCellFilter() {
        List<ItemStack> viewCells = this.menu.getViewCells();
        if (this.currentViewCells.equals(viewCells)) {
            return;
        }

        this.currentViewCells.clear();
        for (ItemStack viewCell : viewCells) {
            this.currentViewCells.add(viewCell.copy());
        }
        this.viewCellFilter = ViewCellItem.createFilter(AEKeyFilter.none(), this.currentViewCells);
        // ponytail: no scroll reset on refresh; clampScrollOffset keeps the offset valid if the list shrinks
    }

    private @Nullable DisplayRow rowAt(double mouseX, double mouseY) {
        if (!isInsideList(mouseX, mouseY)) {
            return null;
        }
        List<DisplayRow> rows = getDisplayRows();
        int visibleIndex = (int) ((mouseY - this.topPos - ThroughputMonitorTerminalLayout.LIST_Y) /
                ThroughputMonitorTerminalLayout.LIST_ROW_HEIGHT);
        int index = this.scrollOffset + visibleIndex;
        return index >= 0 && index < rows.size() ? rows.get(index) : null;
    }

    private boolean scrollBy(double delta) {
        List<DisplayRow> rows = getDisplayRows();
        int nextOffset = WirelessAeStyle.clampScrollOffset(
                this.scrollOffset - (int) Math.signum(delta),
                rows.size(),
                ThroughputMonitorTerminalLayout.VISIBLE_ROWS);
        if (nextOffset == this.scrollOffset) {
            return false;
        }
        this.scrollOffset = nextOffset;
        return true;
    }

    private void updateScrollOffsetFromMouse(double mouseY) {
        this.scrollOffset = WirelessAeStyle.ae2ScrollbarOffsetFromMouse(
                mouseY,
                this.topPos + ThroughputMonitorTerminalLayout.SCROLLBAR_Y,
                ThroughputMonitorTerminalLayout.SCROLLBAR_HEIGHT,
                getDisplayRows().size(),
                ThroughputMonitorTerminalLayout.VISIBLE_ROWS);
    }

    private void clampScrollOffset() {
        this.scrollOffset = WirelessAeStyle.clampScrollOffset(
                this.scrollOffset,
                getDisplayRows().size(),
                ThroughputMonitorTerminalLayout.VISIBLE_ROWS);
    }

    private boolean isInsideList(double mouseX, double mouseY) {
        return isInsideRect(
                mouseX,
                mouseY,
                this.leftPos + ThroughputMonitorTerminalLayout.LIST_X,
                this.topPos + ThroughputMonitorTerminalLayout.LIST_Y,
                ThroughputMonitorTerminalLayout.LIST_CONTENT_WIDTH,
                ThroughputMonitorTerminalLayout.LIST_HEIGHT);
    }

    private int rowScreenY(double mouseY) {
        int visibleIndex = (int) ((mouseY - this.topPos - ThroughputMonitorTerminalLayout.LIST_Y) /
                ThroughputMonitorTerminalLayout.LIST_ROW_HEIGHT);
        return this.topPos + ThroughputMonitorTerminalLayout.LIST_Y +
                visibleIndex * ThroughputMonitorTerminalLayout.LIST_ROW_HEIGHT + ROW_ICON_Y_OFFSET;
    }

    private static Component rateText(AEKey key, double insertedPerSecond, double extractedPerSecond) {
        return Component.translatable(
                "label.gtlcore.throughput_monitor_terminal.rate",
                "+" + METhroughputMonitorPart.formatThroughputAmount(key, Math.abs(insertedPerSecond)),
                "-" + METhroughputMonitorPart.formatThroughputAmount(key, Math.abs(extractedPerSecond)));
    }

    private static boolean resourceMatches(AEKey key, TerminalSearch query) {
        return (!query.exact() && query.text().isEmpty()) || query.matchesName(key.getDisplayName().getString()) ||
                (!query.exact() && UniversalSearch.contains(key.getId().toString(), query.text()));
    }

    private static String sourceSearchText(ThroughputMonitorTerminalMenu.SourceEntry source) {
        String side = source.side() == null ? "" : source.side().getName();
        return (source.dimension() + " " + source.pos().getX() + " " + source.pos().getY() + " " +
                source.pos().getZ() + " " + side).toLowerCase(Locale.ROOT);
    }

    private static Component directionText(@Nullable Direction side) {
        return side == null ?
                Component.translatable("tooltip.gtlcore.throughput_monitor_terminal.unknown_side") :
                Component.translatable("tooltip.gtlcore.throughput_monitor_terminal.direction." + side.getName());
    }

    private void freezeSnapshot() {
        this.frozenEntries = List.copyOf(this.menu.getEntries());
        Map<AEKey, List<ThroughputMonitorTerminalMenu.SourceEntry>> sources = new HashMap<>();
        for (ThroughputMonitorTerminalMenu.Entry entry : this.frozenEntries) {
            sources.put(entry.key(), List.copyOf(this.menu.getSourceEntries(entry.key())));
        }
        this.frozenSources = Map.copyOf(sources);
    }

    private List<ThroughputMonitorTerminalMenu.Entry> getVisibleEntries() {
        return this.frozenEntries == null ? this.menu.getEntries() : this.frozenEntries;
    }

    private List<ThroughputMonitorTerminalMenu.Entry> getSortedVisibleEntries() {
        List<ThroughputMonitorTerminalMenu.Entry> source = getVisibleEntries();
        if (source == this.sortedEntriesSource && this.sortOrder == this.sortedEntriesOrder &&
                this.sortDirection == this.sortedEntriesDirection) {
            return this.sortedEntries;
        }

        List<ThroughputMonitorTerminalMenu.Entry> entries = new ArrayList<>(source);
        Comparator<ThroughputMonitorTerminalMenu.Entry> comparator = switch (this.sortOrder) {
            case NAME -> ENTRY_NAME_ORDER;
            case AMOUNT -> ENTRY_AMOUNT_ORDER;
            case MOD -> ENTRY_MOD_ORDER;
        };
        if (this.sortDirection == SortDir.DESCENDING) {
            comparator = comparator.reversed();
        }
        entries.sort(comparator);
        this.sortedEntriesSource = source;
        this.sortedEntries = List.copyOf(entries);
        this.sortedEntriesOrder = this.sortOrder;
        this.sortedEntriesDirection = this.sortDirection;
        return this.sortedEntries;
    }

    private void setSortOrder(SortOrder sortOrder) {
        this.sortOrder = sortOrder;
        rememberedSortOrder = sortOrder;
        this.sortByButton.set(sortOrder);
        this.scrollOffset = 0;
    }

    private void setSortDirection(SortDir sortDirection) {
        this.sortDirection = sortDirection;
        rememberedSortDirection = sortDirection;
        this.sortDirectionButton.set(sortDirection);
        this.scrollOffset = 0;
    }

    private void setUpdateInterval(ThroughputMonitorUpdateInterval updateInterval) {
        this.updateInterval = updateInterval;
        rememberedUpdateInterval = updateInterval;
        this.updateIntervalButton.setMessage(Component.literal(updateInterval.label()));
        updateIntervalButtonTooltip();
        sendUpdateInterval();
    }

    private void updateIntervalButtonTooltip() {
        this.updateIntervalButton.setTooltip(Tooltip.create(Component.translatable(
                "tooltip.gtlcore.throughput_monitor_terminal.update_interval",
                this.updateInterval.label())));
    }

    private void sendUpdateInterval() {
        WirelessAePackets.CHANNEL.sendToServer(
                new WirelessAePackets.SetThroughputMonitorUpdateIntervalPacket(
                        this.menu.containerId,
                        this.updateInterval));
    }

    private static double normalizedActivity(ThroughputMonitorTerminalMenu.Entry entry) {
        double totalActivity = Math.abs(entry.insertedPerSecond()) + Math.abs(entry.extractedPerSecond());
        return totalActivity / entry.key().getAmountPerUnit();
    }

    private List<ThroughputMonitorTerminalMenu.SourceEntry> getVisibleSources(AEKey key) {
        return this.frozenSources == null ?
                this.menu.getSourceEntries(key) :
                this.frozenSources.getOrDefault(key, List.of());
    }

    private boolean isSnapshotLocked() {
        return this.leftShiftDown || this.rightShiftDown;
    }

    private void setShiftState(int keyCode, boolean pressed) {
        if (keyCode == GLFW.GLFW_KEY_LEFT_SHIFT) {
            this.leftShiftDown = pressed;
        } else if (keyCode == GLFW.GLFW_KEY_RIGHT_SHIFT) {
            this.rightShiftDown = pressed;
        }
    }

    private static boolean isShiftKey(int keyCode) {
        return keyCode == GLFW.GLFW_KEY_LEFT_SHIFT || keyCode == GLFW.GLFW_KEY_RIGHT_SHIFT;
    }

    private static boolean isInsideRect(double mouseX, double mouseY, int x, int y, int width, int height) {
        return mouseX >= x && mouseY >= y && mouseX < x + width && mouseY < y + height;
    }

    private record GroupView(ThroughputMonitorTerminalMenu.Entry entry) {}

    private record DisplayRow(GroupView group, @Nullable ThroughputMonitorTerminalMenu.SourceEntry source) {

        private boolean isSourceRow() {
            return source != null;
        }
    }
}
