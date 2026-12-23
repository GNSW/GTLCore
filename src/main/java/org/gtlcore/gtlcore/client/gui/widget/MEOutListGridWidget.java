package org.gtlcore.gtlcore.client.gui.widget;

import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEExtendedOutputPartMachineBase;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry;
import org.gtlcore.gtlcore.integration.ae2.MEFluidUnits;
import org.gtlcore.gtlcore.integration.jei.JeiMissingIngredientBookmarks;
import org.gtlcore.gtlcore.utils.NumberUtils;
import org.gtlcore.gtlcore.utils.datastructure.Int128;

import com.gregtechceu.gtceu.client.TooltipsHandler;

import com.lowdragmc.lowdraglib.gui.ingredient.IIngredientSlot;
import com.lowdragmc.lowdraglib.gui.util.DrawerHelper;
import com.lowdragmc.lowdraglib.gui.widget.Widget;
import com.lowdragmc.lowdraglib.side.fluid.FluidStack;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.TooltipFlag;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.shorts.Short2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.shorts.ShortArrayList;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public final class MEOutListGridWidget extends Widget implements IIngredientSlot {

    private static final int CONTENT_CHANGE_ID = 1;
    private static final int SAMPLE_INTERVAL = 5;
    private static final int ROW_H = 18;
    private static final int PANEL_Y = 16;
    private static final int VIEW_X = 3;
    private static final int VIEW_Y = 17;
    private static final int VIEW_W = 157;
    private static final int TRACK_Y = 18;
    private static final Comparator<Entry> ORDER = Comparator.comparing((Entry entry) -> entry.key instanceof AEFluidKey)
            .thenComparing(entry -> entry.amount, Comparator.reverseOrder())
            .thenComparing(entry -> entry.key, VirtualIngredientRegistry.deterministicPayloadComparator());

    private final MEExtendedOutputPartMachineBase machine;
    private final int viewHeight;
    private final int trackHeight;
    private Status status = Status.OFFLINE;

    // Server: what the client already has, and what the last sample found different.
    private final Object2ObjectOpenHashMap<AEKey, Entry> sent = new Object2ObjectOpenHashMap<>();
    private final ShortArrayList freeIds = new ShortArrayList();
    private final ShortArrayList removed = new ShortArrayList();
    private final List<Entry> added = new ArrayList<>();
    private final List<Entry> changed = new ArrayList<>();
    private int sampleTicks;

    // Client: the same entries by ID and in display order.
    private final Short2ObjectOpenHashMap<Entry> byId = new Short2ObjectOpenHashMap<>();
    private final List<Entry> entries = new ArrayList<>();
    private boolean hovering;
    private boolean sortPending;
    private int scrollOffset;
    /** Where the thumb was grabbed, negative while it is not dragged. */
    private double dragOffset = -1;

    public MEOutListGridWidget(int x, int y, int rows, MEExtendedOutputPartMachineBase machine) {
        super(x, y, 168, rows * ROW_H + 20);
        this.machine = machine;
        this.viewHeight = rows * ROW_H;
        this.trackHeight = viewHeight - 2;
    }

    // ========================================
    // Server: Sampling & Sync
    // ========================================

    @Override
    public void writeInitialData(FriendlyByteBuf buffer) {
        sent.clear();
        freeIds.clear();
        sampleTicks = 0;
        status = sample();
        buffer.writeEnum(status);
        writeEntries(buffer, added, true);
    }

    @Override
    public void detectAndSendChanges() {
        if (++sampleTicks < SAMPLE_INTERVAL) return;
        sampleTicks = 0;
        Status next = sample();
        if (next == status && removed.isEmpty() && added.isEmpty() && changed.isEmpty()) return;
        status = next;
        writeUpdateInfo(CONTENT_CHANGE_ID, buffer -> {
            buffer.writeEnum(status);
            buffer.writeVarInt(removed.size());
            for (short id : removed) buffer.writeShort(id);
            writeEntries(buffer, added, true);
            writeEntries(buffer, changed, false);
        });
    }

    private Status sample() {
        removed.clear();
        added.clear();
        changed.clear();
        machine.forEachPending(this::collect);
        for (var it = sent.values().iterator(); it.hasNext();) {
            Entry entry = it.next();
            if (!entry.seen) {
                it.remove();
                removed.add(entry.id);
                freeIds.add(entry.id);
            }
            entry.seen = false;
        }
        // Removals precede additions on the wire, so a released ID can be reused immediately.
        for (Entry entry : added) {
            entry.id = freeIds.isEmpty() ? (short) sent.size() : freeIds.popShort();
            sent.put(entry.key, entry);
        }

        if (!machine.isOnline()) return Status.OFFLINE;
        if (sent.isEmpty()) return Status.IDLE;
        return machine.isOutputBlocked() ? Status.STALLED : Status.EXPORTING;
    }

    private void collect(AEKey key, Int128 amount) {
        if (!(key instanceof AEItemKey || key instanceof AEFluidKey)) return;
        Entry entry = sent.get(key);
        if (entry == null) {
            added.add(new Entry(key, amount.getHigh(), amount.getLow()));
            return;
        }
        entry.seen = true;
        if (!entry.amount.equals(amount)) {
            entry.amount.set(amount);
            changed.add(entry);
        }
    }

    private static void writeEntries(FriendlyByteBuf buffer, List<Entry> entries, boolean withKeys) {
        buffer.writeVarInt(entries.size());
        for (Entry entry : entries) {
            buffer.writeShort(entry.id);
            if (withKeys) buffer.writeNbt(entry.key.toTagGeneric());
            buffer.writeVarLong(entry.amount.getHigh());
            buffer.writeVarLong(entry.amount.getLow());
        }
    }

    // ========================================
    // Client: Receiving & Ordering
    // ========================================

    @Override
    @OnlyIn(Dist.CLIENT)
    public void readInitialData(FriendlyByteBuf buffer) {
        byId.clear();
        entries.clear();
        hovering = false;
        sortPending = false;
        scrollOffset = 0;
        dragOffset = -1;
        status = buffer.readEnum(Status.class);
        readAdditions(buffer);
        entries.sort(ORDER);
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public void readUpdateInfo(int id, FriendlyByteBuf buffer) {
        if (id != CONTENT_CHANGE_ID) {
            super.readUpdateInfo(id, buffer);
            return;
        }
        boolean keepOrder = hovering && !entries.isEmpty();
        status = buffer.readEnum(Status.class);
        int removals = buffer.readVarInt();
        for (int i = 0; i < removals; i++) byId.remove(buffer.readShort());
        if (removals > 0) entries.removeIf(entry -> !byId.containsKey(entry.id));
        int additions = readAdditions(buffer);
        int updates = buffer.readVarInt();
        for (int i = 0; i < updates; i++) {
            Entry entry = byId.get(buffer.readShort());
            long high = buffer.readVarLong();
            long low = buffer.readVarLong();
            if (entry != null) entry.amount.set(high, low);
        }

        if (additions > 0 || updates > 0) {
            sortPending = keepOrder;
            if (!keepOrder) entries.sort(ORDER);
        }
        scrollOffset = Math.min(scrollOffset, maxScroll());
        if (maxScroll() == 0) dragOffset = -1;
    }

    private int readAdditions(FriendlyByteBuf buffer) {
        int count = buffer.readVarInt();
        for (int i = 0; i < count; i++) {
            short id = buffer.readShort();
            Entry entry = new Entry(AEKey.fromTagGeneric(buffer.readNbt()), buffer.readVarLong(), buffer.readVarLong());
            if (entry.key == null) continue;
            entry.id = id;
            byId.put(id, entry);
            entries.add(entry);
        }
        return count;
    }

    /** Rows must not move under the cursor, so sorting waits until it leaves the list. */
    private void updateHover(int mouseX, int mouseY) {
        hovering = inViewport(mouseX, mouseY);
        if (sortPending && !hovering) {
            entries.sort(ORDER);
            sortPending = false;
        }
    }

    // ========================================
    // Client: Viewport & Scrolling
    // ========================================

    private boolean inViewport(double mouseX, double mouseY) {
        return isMouseOver(getPositionX() + VIEW_X, getPositionY() + VIEW_Y, VIEW_W, viewHeight, mouseX, mouseY);
    }

    private int rowAt(double mouseX, double mouseY) {
        if (!inViewport(mouseX, mouseY)) return -1;
        int index = (int) (mouseY - getPositionY() - VIEW_Y + scrollOffset) / ROW_H;
        return index < entries.size() ? index : -1;
    }

    private int rowY(int index) {
        return getPositionY() + VIEW_Y + index * ROW_H - scrollOffset;
    }

    private int maxScroll() {
        return Math.max(0, entries.size() * ROW_H - viewHeight);
    }

    private boolean overTrack(double mouseX, double mouseY) {
        return isMouseOver(getPositionX() + 160, getPositionY() + TRACK_Y, 8, trackHeight, mouseX, mouseY);
    }

    private int thumbHeight() {
        return Math.max(12, Math.round((float) trackHeight * viewHeight / (entries.size() * ROW_H)));
    }

    private int thumbY() {
        return getPositionY() + TRACK_Y + Math.round((trackHeight - thumbHeight()) * (float) scrollOffset / maxScroll());
    }

    private void scrollTo(double mouseY) {
        double fraction = (mouseY - getPositionY() - TRACK_Y - dragOffset) / (trackHeight - thumbHeight());
        scrollOffset = (int) Math.round(Mth.clamp(fraction, 0.0, 1.0) * maxScroll());
    }

    @Override
    public boolean mouseWheelMove(double mouseX, double mouseY, double delta) {
        if (maxScroll() == 0 || mouseY < getPositionY() + PANEL_Y || !isMouseOverElement(mouseX, mouseY)) return false;
        scrollOffset = Mth.clamp(scrollOffset - (int) Math.round(delta * ROW_H), 0, maxScroll());
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0 || maxScroll() == 0 || !overTrack(mouseX, mouseY)) return false;
        double offset = mouseY - thumbY();
        boolean onThumb = offset >= 0 && offset < thumbHeight();
        dragOffset = onThumb ? offset : thumbHeight() / 2.0;
        if (!onThumb) scrollTo(mouseY);
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button != 0 || dragOffset < 0) return false;
        scrollTo(mouseY);
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button != 0 || dragOffset < 0) return false;
        dragOffset = -1;
        return true;
    }

    // ========================================
    // Client: Drawing, Tooltip & JEI
    // ========================================

    @Override
    @OnlyIn(Dist.CLIENT)
    public void drawInBackground(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
        updateHover(mouseX, mouseY);
        Font font = Minecraft.getInstance().font;
        int x = getPositionX();
        int y = getPositionY();
        int top = y + PANEL_Y;
        int right = x + getSizeWidth();
        int bottom = y + getSizeHeight();

        // Unified sunken panel with an integrated dark header bar.
        graphics.fill(x, y, right - 1, y + 1, 0xFF373737);
        graphics.fill(x, y, x + 1, bottom - 1, 0xFF373737);
        graphics.fill(x + 1, bottom - 1, right, bottom, 0xFFFFFFFF);
        graphics.fill(right - 1, y + 1, right, bottom, 0xFFFFFFFF);
        graphics.fill(x + 1, y + 1, right - 1, top - 1, 0xFF1F2125);
        graphics.fill(x + 1, top - 1, right - 1, top, 0xFF16181B);
        graphics.fill(x + 1, top, right - 1, bottom - 1, 0xFF282A2E);

        graphics.fill(x + 6, y + 6, x + 8, y + 10, status.glow);
        graphics.fill(x + 5, y + 7, x + 9, y + 9, status.glow);
        graphics.fill(x + 6, y + 7, x + 8, y + 9, status.core);
        graphics.drawString(font, status.label, x + 12, y + 4, status.text, false);
        Component types = Component.translatable("gui.gtlcore.me_output.types", entries.size());
        graphics.drawString(font, types, x + 157 - font.width(types), y + 4, 0xFF9299A1, false);

        // The scissor ignores the pose, and LDLib positions are already absolute.
        graphics.enableScissor(x + 1, top, right - 1, bottom - 1);
        try {
            int rowX = x + VIEW_X;
            int hovered = rowAt(mouseX, mouseY);
            int end = Math.min(entries.size(), (scrollOffset + viewHeight + ROW_H - 1) / ROW_H);
            for (int i = scrollOffset / ROW_H; i < end; i++) {
                int rowY = rowY(i);
                if (i == hovered || i % 2 == 1) {
                    graphics.fill(rowX, rowY, rowX + VIEW_W, rowY + ROW_H, i == hovered ? 0xFF3B424E : 0xFF2E3136);
                }
                drawEntry(graphics, font, entries.get(i), rowX, rowY);
            }
        } finally {
            graphics.disableScissor();
        }

        if (maxScroll() > 0) {
            int thumbY = thumbY();
            boolean active = dragOffset >= 0 || overTrack(mouseX, mouseY);
            graphics.fill(x + 163, y + TRACK_Y, x + 165, y + TRACK_Y + trackHeight, 0x22FFFFFF);
            graphics.fill(x + 163, thumbY, x + 165, thumbY + thumbHeight(), active ? 0xFFFFFFFF : 0xCCFFFFFF);
        }
    }

    @OnlyIn(Dist.CLIENT)
    private static void drawEntry(GuiGraphics graphics, Font font, Entry entry, int x, int y) {
        String amount;
        int color;
        if (entry.key instanceof AEFluidKey fluid) {
            graphics.fill(x + 1, y + 1, x + 17, y + 17, 0xFF1C1E22);
            FluidStack stack = FluidStack.create(fluid.getFluid(), 1000L, fluid.getTag());
            DrawerHelper.drawFluidForGui(graphics, stack, 1000L, x + 2, y + 2, 14, 14);
            amount = MEFluidUnits.formatDisplayAmount(entry.amount.toDouble());
            color = 0xFF7FD6FF;
        } else {
            DrawerHelper.drawItemStack(graphics, ((AEItemKey) entry.key).toStack(), x + 1, y + 1, -1, null);
            amount = NumberUtils.formatDouble(entry.amount.toDouble());
            color = 0xFFFFFFFF;
        }
        int amountWidth = font.width(amount);
        graphics.drawString(font, amount, x + 154 - amountWidth, y + 5, color, false);

        String name = entry.key.getDisplayName().getString();
        int maxNameWidth = VIEW_W - 21 - amountWidth - 9;
        if (font.width(name) > maxNameWidth) {
            name = font.plainSubstrByWidth(name, maxNameWidth - font.width("…")) + "…";
        }
        graphics.drawString(font, name, x + 21, y + 5, 0xFFE8EAED, false);
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public void drawInForeground(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
        int index = rowAt(mouseX, mouseY);
        if (index < 0) return;
        Entry entry = entries.get(index);
        String amount = entry.amount.toFormattedString();
        Minecraft mc = Minecraft.getInstance();
        List<Component> tips = new ArrayList<>();
        if (entry.key instanceof AEItemKey item) {
            tips.addAll(item.toStack().getTooltipLines(mc.player, TooltipFlag.NORMAL));
            tips.add(Component.literal("× " + amount).withStyle(ChatFormatting.GRAY));
        } else if (entry.key instanceof AEFluidKey fluid) {
            tips.add(fluid.getDisplayName());
            tips.add(Component.literal(amount + " mB").withStyle(ChatFormatting.GRAY));
            TooltipsHandler.appendFluidTooltips(fluid.getFluid(), entry.amount.longValue(), tips::add, TooltipFlag.NORMAL);
        }
        graphics.renderTooltip(mc.font, tips, Optional.empty(), mouseX, mouseY);
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public Object getXEIIngredientOverMouse(double mouseX, double mouseY) {
        int index = rowAt(mouseX, mouseY);
        if (index < 0) return null;
        int viewX = getPositionX() + VIEW_X;
        var viewport = new Rect2i(viewX, getPositionY() + VIEW_Y, VIEW_W, viewHeight);
        var visibleRow = new Rect2i(viewX, rowY(index), VIEW_W, ROW_H).intersect(viewport);
        return JeiMissingIngredientBookmarks.createClickableIngredient(entries.get(index).key, visibleRow).orElse(null);
    }

    private enum Status {

        OFFLINE("offline", 0xFFFF8A90, 0xFFFF7B82, 0xFF9E2F36),
        IDLE("idle", 0xFF9AA2AA, 0xFFB0B8C0, 0xFF555D66),
        EXPORTING("exporting", 0xFF6EE7A0, 0xFF5CE08B, 0xFF237A46),
        STALLED("stalled", 0xFFFFCF70, 0xFFF6B83B, 0xFF9E6A11);

        final Component label;
        final int text;
        final int core;
        final int glow;

        Status(String name, int text, int core, int glow) {
            this.label = Component.translatable("gui.gtlcore.me_output." + name);
            this.text = text;
            this.core = core;
            this.glow = glow;
        }
    }

    private static final class Entry {

        final AEKey key;
        final Int128 amount;
        short id;
        boolean seen;

        Entry(AEKey key, long high, long low) {
            this.key = key;
            this.amount = new Int128(high, low);
        }
    }
}
