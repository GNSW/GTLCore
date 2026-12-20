package org.gtlcore.gtlcore.api.gui;

import org.gtlcore.gtlcore.common.machine.VirtualIngredientSupplyMachine;

import com.gregtechceu.gtceu.api.gui.GuiTextures;

import com.lowdragmc.lowdraglib.gui.util.DrawerHelper;
import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;
import com.lowdragmc.lowdraglib.side.fluid.FluidStack;
import com.lowdragmc.lowdraglib.utils.Position;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import io.netty.buffer.Unpooled;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Compact read-only paged viewer for the sealed virtual ingredients held by
 * {@link VirtualIngredientSupplyMachine}.
 * <p>
 * Each page shows up to 9x5 sealed payloads (items and fluids) and can be flipped with the mouse wheel or the footer
 * arrows. Data is pulled from the server on demand (one page per request) so the GUI stays lightweight and never
 * depends on the removed full browser sync machinery. Entries are informational only: sealing is irreversible.
 */
public class SealedVirtualIngredientListWidget extends WidgetGroup {

    private static final String KEY = "gui.gtlcore.virtual_supply.";

    private static final int WIDTH = 170;
    private static final int HEIGHT = 116;
    private static final int GRID_COLS = 9;
    private static final int GRID_ROWS = 5;
    private static final int PAGE_SIZE = GRID_COLS * GRID_ROWS;
    private static final int SLOT_SIZE = 18;
    private static final int GRID_X = 4;
    private static final int GRID_Y = 2;
    private static final int PAGE_ARROW_Y = 94;
    private static final int ARROW_W = 14;
    private static final int COUNT_Y = 105;

    private static final int UPDATE_PAGE = 41;
    private static final int ACTION_PAGE = 42;
    private static final int UPDATE_COUNTS = 43;

    /** Wire ceiling for one page payload; remaining slots reserve headroom so all 45 page slots always render. */
    private static final int MAX_PAGE_WIRE_BYTES = 256 * 1024;
    private static final int MAX_ENTRY_WIRE_BYTES = 128 * 1024;
    private static final int MIN_SLOT_WIRE_RESERVE = 128;

    private final VirtualIngredientSupplyMachine machine;

    // Server-side state.
    private int serverPage;
    private long serverRevision = Long.MIN_VALUE;
    private int serverSentPage = -1;
    private int serverSentSlotCount;
    private int serverSentItemCount;
    private int serverSentFluidCount;

    // Client-side snapshot of the currently displayed page.
    private int page;
    private int pageCount = 1;
    private int totalCount;
    private int itemCount;
    private int fluidCount;
    private List<AEKey> entries = List.of();

    public SealedVirtualIngredientListWidget(VirtualIngredientSupplyMachine machine) {
        super(13, 58, WIDTH, HEIGHT);
        this.machine = machine;
        setBackground(GuiTextures.BACKGROUND_INVERSE);
    }

    // ==================== Server <-> Client Sync ====================

    @Override
    public void writeInitialData(FriendlyByteBuf buffer) {
        super.writeInitialData(buffer);
        serverPage = 0;
        serverRevision = machine.getSealedRevision();
        writePagePayload(buffer, 0);
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public void readInitialData(FriendlyByteBuf buffer) {
        super.readInitialData(buffer);
        readPagePayload(buffer);
    }

    @Override
    public void detectAndSendChanges() {
        super.detectAndSendChanges();
        long revision = machine.getSealedRevision();
        if (revision != serverRevision) {
            serverRevision = revision;
            int total = machine.getSealedTotalCount();
            int items = machine.getSealedItemCount();
            int fluids = machine.getSealedFluidCount();
            int pageEnd = (serverPage + 1) * PAGE_SIZE;
            if (serverSentPage == serverPage &&
                    serverSentSlotCount == PAGE_SIZE &&
                    items >= serverSentItemCount &&
                    fluids >= serverSentFluidCount &&
                    (items == serverSentItemCount || serverSentItemCount >= pageEnd) &&
                    total >= pageEnd) {
                writeUpdateInfo(UPDATE_COUNTS, buffer -> writeCountsPayload(buffer, total, items, fluids));
            } else {
                writeUpdateInfo(UPDATE_PAGE, buffer -> writePagePayload(buffer, serverPage));
            }
        }
    }

    @Override
    public void handleClientAction(int id, FriendlyByteBuf buffer) {
        if (id == ACTION_PAGE) {
            serverPage = Math.max(0, buffer.readVarInt());
            serverRevision = machine.getSealedRevision();
            writeUpdateInfo(UPDATE_PAGE, buf -> writePagePayload(buf, serverPage));
        } else {
            super.handleClientAction(id, buffer);
        }
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public void readUpdateInfo(int id, FriendlyByteBuf buffer) {
        if (id == UPDATE_PAGE) {
            readPagePayload(buffer);
        } else if (id == UPDATE_COUNTS) {
            readCountsPayload(buffer);
        } else {
            super.readUpdateInfo(id, buffer);
        }
    }

    private void writePagePayload(FriendlyByteBuf buffer, int requestedPage) {
        int total = machine.getSealedTotalCount();
        int items = machine.getSealedItemCount();
        int fluids = machine.getSealedFluidCount();
        int pages = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
        int target = Math.max(0, Math.min(requestedPage, pages - 1));
        int start = target * PAGE_SIZE;

        List<AEKey> slice = new ArrayList<>(PAGE_SIZE);
        machine.copySealedPageInto(start, PAGE_SIZE, slice);

        serverPage = target;
        serverSentPage = target;
        serverSentSlotCount = slice.size();
        serverSentItemCount = items;
        serverSentFluidCount = fluids;

        FriendlyByteBuf scratch = new FriendlyByteBuf(Unpooled.buffer());
        try {
            int sliceSize = slice.size();
            for (int i = 0; i < sliceSize; i++) {
                int remainingReserve = (sliceSize - 1 - i) * MIN_SLOT_WIRE_RESERVE;
                int slotBudget = Math.min(MAX_ENTRY_WIRE_BYTES,
                        Math.max(MIN_SLOT_WIRE_RESERVE,
                                MAX_PAGE_WIRE_BYTES - scratch.writerIndex() - remainingReserve));
                writeBoundedKey(slice.get(i), scratch, slotBudget);
            }
            buffer.writeVarInt(target);
            buffer.writeVarInt(pages);
            buffer.writeVarInt(total);
            buffer.writeVarInt(items);
            buffer.writeVarInt(fluids);
            buffer.writeVarInt(sliceSize);
            buffer.writeBytes(scratch, 0, scratch.writerIndex());
        } finally {
            scratch.release();
        }
    }

    private void writeCountsPayload(FriendlyByteBuf buffer, int total, int items, int fluids) {
        int pages = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
        serverSentItemCount = items;
        serverSentFluidCount = fluids;
        buffer.writeVarInt(pages);
        buffer.writeVarInt(total);
        buffer.writeVarInt(items);
        buffer.writeVarInt(fluids);
    }

    private void readPagePayload(FriendlyByteBuf buffer) {
        page = buffer.readVarInt();
        pageCount = Math.max(1, buffer.readVarInt());
        totalCount = Math.max(0, buffer.readVarInt());
        itemCount = Math.max(0, buffer.readVarInt());
        fluidCount = Math.max(0, buffer.readVarInt());
        int count = Math.max(0, Math.min(buffer.readVarInt(), PAGE_SIZE));
        List<AEKey> loaded = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            GenericStack stack = GenericStack.readBuffer(buffer);
            if (stack != null && stack.what() != null) {
                loaded.add(stack.what());
            }
        }
        entries = loaded;
    }

    private void readCountsPayload(FriendlyByteBuf buffer) {
        pageCount = Math.max(1, buffer.readVarInt());
        totalCount = Math.max(0, buffer.readVarInt());
        itemCount = Math.max(0, buffer.readVarInt());
        fluidCount = Math.max(0, buffer.readVarInt());
    }

    private static void writeBoundedKey(@Nullable AEKey key, FriendlyByteBuf out, int maxWireBytes) {
        AEKey safeKey = key != null ? key : AEItemKey.of(Items.BARRIER);
        int mark = out.writerIndex();
        GenericStack.writeBuffer(new GenericStack(safeKey, 1), out);
        if (out.writerIndex() - mark > maxWireBytes) {
            out.writerIndex(mark);
            AEKey stripped = stripKeyTag(safeKey);
            GenericStack.writeBuffer(new GenericStack(stripped, 1), out);
            if (out.writerIndex() - mark > maxWireBytes) {
                out.writerIndex(mark);
                GenericStack.writeBuffer(new GenericStack(AEItemKey.of(Items.BARRIER), 1), out);
            }
        }
    }

    private static AEKey stripKeyTag(AEKey key) {
        if (key instanceof AEItemKey itemKey) {
            return AEItemKey.of(itemKey.getItem());
        }
        if (key instanceof AEFluidKey fluidKey) {
            return AEFluidKey.of(fluidKey.getFluid());
        }
        return key;
    }

    // ==================== Client Rendering ====================

    @Override
    @OnlyIn(Dist.CLIENT)
    public void drawInBackground(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
        super.drawInBackground(graphics, mouseX, mouseY, partialTicks);
        Position origin = getPosition();
        int ox = origin.x;
        int oy = origin.y;
        Font font = Minecraft.getInstance().font;

        if (totalCount <= 0) {
            String text = Component.translatable(KEY + "sealed.empty").getString();
            String clipped = font.plainSubstrByWidth(text, WIDTH - 12);
            graphics.drawString(font, clipped, ox + (WIDTH - font.width(clipped)) / 2, oy + HEIGHT / 2 - 9,
                    0xFFD1D5DB, false);
        } else {
            int hovered = entryIndexAt(mouseX, mouseY);
            for (int i = 0; i < entries.size() && i < PAGE_SIZE; i++) {
                int col = i % GRID_COLS;
                int row = i / GRID_COLS;
                int sx = ox + GRID_X + col * SLOT_SIZE;
                int sy = oy + GRID_Y + row * SLOT_SIZE;
                AEKey key = entries.get(i);
                if (key instanceof AEFluidKey fluidKey) {
                    GuiTextures.FLUID_SLOT.draw(graphics, mouseX, mouseY, sx, sy, SLOT_SIZE, SLOT_SIZE);
                    FluidStack fs = FluidStack.create(fluidKey.getFluid(), 1000L);
                    DrawerHelper.drawFluidForGui(graphics, fs, 1000L, sx + 1, sy + 1, 16, 16);
                    DrawerHelper.drawStringFixedCorner(graphics, "1B", sx + 17, sy + 17, 0xFFBEF4FF, true, 0.5f);
                } else if (key instanceof AEItemKey itemKey) {
                    GuiTextures.SLOT.draw(graphics, mouseX, mouseY, sx, sy, SLOT_SIZE, SLOT_SIZE);
                    DrawerHelper.drawItemStack(graphics, itemKey.toStack(1), sx + 1, sy + 1, -1, null);
                    DrawerHelper.drawStringFixedCorner(graphics, "∞", sx + 17, sy + 17, 0xFF7DF9FF, true, 0.5f);
                } else {
                    GuiTextures.SLOT.draw(graphics, mouseX, mouseY, sx, sy, SLOT_SIZE, SLOT_SIZE);
                }
                if (i == hovered) {
                    DrawerHelper.drawGradientRect(graphics, sx + 1, sy + 1, 16, 16, 0x55FFFFFF, 0x55FFFFFF);
                }
            }
        }

        drawFooter(graphics, font, ox, oy, mouseX, mouseY);
    }

    @OnlyIn(Dist.CLIENT)
    private void drawFooter(GuiGraphics graphics, Font font, int ox, int oy, int mouseX, int mouseY) {
        boolean canPrev = page > 0;
        boolean canNext = page + 1 < pageCount;
        int relX = mouseX - ox;
        int relY = mouseY - oy;
        boolean hoverPrev = relY >= PAGE_ARROW_Y && relY < PAGE_ARROW_Y + 10 && relX >= 0 && relX < ARROW_W;
        boolean hoverNext = relY >= PAGE_ARROW_Y && relY < PAGE_ARROW_Y + 10 && relX >= WIDTH - ARROW_W &&
                relX < WIDTH;
        int arrowColor = 0xFF9CA3AF;
        drawArrow(graphics, font, ox + 2, oy + PAGE_ARROW_Y, "<", canPrev, hoverPrev, arrowColor);
        drawArrow(graphics, font, ox + WIDTH - ARROW_W + 2, oy + PAGE_ARROW_Y, ">", canNext, hoverNext, arrowColor);

        String pageText = Component.translatable(KEY + "sealed.page", page + 1, pageCount).getString();
        String clippedPage = font.plainSubstrByWidth(pageText, WIDTH - ARROW_W * 2 - 6);
        graphics.drawString(font, clippedPage, ox + (WIDTH - font.width(clippedPage)) / 2, oy + PAGE_ARROW_Y + 1,
                0xFFE5E7EB, false);

        String countText = Component.translatable(KEY + "sealed.count", itemCount, fluidCount).getString();
        String clippedCount = font.plainSubstrByWidth(countText, WIDTH - 8);
        graphics.drawString(font, clippedCount, ox + (WIDTH - font.width(clippedCount)) / 2, oy + COUNT_Y,
                0xFF9CA3AF, false);
    }

    @OnlyIn(Dist.CLIENT)
    private static void drawArrow(GuiGraphics graphics, Font font, int x, int y, String glyph, boolean enabled,
                                  boolean hovered, int baseColor) {
        int color = enabled ? (hovered ? 0xFFFFFFFF : baseColor) : 0xFF4B5563;
        graphics.drawString(font, glyph, x + (ARROW_W - font.width(glyph)) / 2, y + 1, color, false);
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public void drawInForeground(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
        if (gui == null || gui.getModularUIGui() == null) {
            return;
        }
        int idx = entryIndexAt(mouseX, mouseY);
        if (idx >= 0) {
            AEKey key = entries.get(idx);
            List<Component> tips = new ArrayList<>();
            tips.add(key.getDisplayName().copy().withStyle(ChatFormatting.AQUA));
            tips.add(Component.translatable(KEY + (key instanceof AEFluidKey ? "sealed.tooltip.fluid" :
                    "sealed.tooltip.item")).withStyle(ChatFormatting.GRAY));
            tips.add(Component.translatable(KEY + "sealed.tooltip.unlimited").withStyle(ChatFormatting.GREEN));
            tips.add(Component.translatable(KEY + "sealed.tooltip.non_refundable").withStyle(ChatFormatting.DARK_GRAY));
            gui.getModularUIGui().setHoverTooltip(tips, ItemStack.EMPTY, null, null);
            return;
        }
        super.drawInForeground(graphics, mouseX, mouseY, partialTicks);
    }

    private int entryIndexAt(double mouseX, double mouseY) {
        Position origin = getPosition();
        int rx = (int) Math.floor(mouseX) - origin.x;
        int ry = (int) Math.floor(mouseY) - origin.y;
        if (rx < GRID_X || ry < GRID_Y) {
            return -1;
        }
        int col = (rx - GRID_X) / SLOT_SIZE;
        int row = (ry - GRID_Y) / SLOT_SIZE;
        if (col < 0 || col >= GRID_COLS || row < 0 || row >= GRID_ROWS) {
            return -1;
        }
        int idx = row * GRID_COLS + col;
        return idx < entries.size() ? idx : -1;
    }

    // ==================== Client Input ====================

    @Override
    @OnlyIn(Dist.CLIENT)
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            Position origin = getPosition();
            int rx = (int) mouseX - origin.x;
            int ry = (int) mouseY - origin.y;
            if (ry >= PAGE_ARROW_Y && ry < PAGE_ARROW_Y + 10) {
                if (rx >= 0 && rx < ARROW_W && page > 0) {
                    writeClientAction(ACTION_PAGE, buf -> buf.writeVarInt(page - 1));
                    return true;
                }
                if (rx >= WIDTH - ARROW_W && rx < WIDTH && page + 1 < pageCount) {
                    writeClientAction(ACTION_PAGE, buf -> buf.writeVarInt(page + 1));
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public boolean mouseWheelMove(double mouseX, double mouseY, double wheelDelta) {
        if (wheelDelta == 0 || pageCount <= 1 || !isMouseOverElement(mouseX, mouseY)) {
            return false;
        }
        int target = wheelDelta > 0 ? page - 1 : page + 1;
        if (target >= 0 && target < pageCount) {
            writeClientAction(ACTION_PAGE, buf -> buf.writeVarInt(target));
        }
        return true;
    }
}
