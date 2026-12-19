package org.gtlcore.gtlcore.api.gui;

import org.gtlcore.gtlcore.client.ae2.wireless.UniversalSearch;
import org.gtlcore.gtlcore.common.machine.VirtualIngredientSupplyMachine;
import org.gtlcore.gtlcore.common.machine.VirtualIngredientSupplyMachine.GuiSealOutcome;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.SealedChange;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.SealedEntrySync;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyMissingScanner.MissingEntry;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyMissingScanner.MissingSource;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyMissingScanner.MissingStatus;
import org.gtlcore.gtlcore.integration.jei.JeiMissingIngredientBookmarks;

import com.gregtechceu.gtceu.api.gui.GuiTextures;
import com.gregtechceu.gtceu.api.gui.UITemplate;

import com.lowdragmc.lowdraglib.LDLib;
import com.lowdragmc.lowdraglib.gui.ingredient.IIngredientSlot;
import com.lowdragmc.lowdraglib.gui.modular.ModularUI;
import com.lowdragmc.lowdraglib.gui.util.DrawerHelper;
import com.lowdragmc.lowdraglib.gui.widget.SlotWidget;
import com.lowdragmc.lowdraglib.gui.widget.TextFieldWidget;
import com.lowdragmc.lowdraglib.gui.widget.Widget;
import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;
import com.lowdragmc.lowdraglib.misc.ItemStackTransfer;
import com.lowdragmc.lowdraglib.side.fluid.FluidStack;
import com.lowdragmc.lowdraglib.side.item.IItemTransfer;
import com.lowdragmc.lowdraglib.utils.Position;
import com.lowdragmc.lowdraglib.utils.Size;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongPredicate;
import java.util.function.Predicate;

/**
 * Compact dual-tab LDLib browser UI for {@link VirtualIngredientSupplyMachine} (Variant A).
 * <p>
 * Provides an unlimited deduplicated Sealed view (9-column virtualized grid with CN/EN/pinyin search, item/fluid
 * filters, and Shift+Right-Click destroy), a color-coded Network Missing view (ME stock absorb, 1x craft, missing
 * pattern), a direct item/fluid-container seal intake slot, GRAPH-gated auto-bridge toggle, optional passive
 * auto-seed toggle, and a non-GRAPH safety banner.
 */
public class VirtualSupplyBrowserWidget extends WidgetGroup {

    private static final String PREFIX = "gui.gtlcore.virtual_supply.";

    // Panel geometry (196x252 fits comfortably on 1080p at GUI scales 2, 3, and 4)
    private static final int WIDTH = 196;
    private static final int HEIGHT = 252;
    private static final int BODY_HEIGHT = 168;
    private static final int INV_X = 17;
    private static final int INV_Y = 170;

    // Header & top controls
    private static final int HEADER_Y = 5;
    private static final int COUNT_CHIP_X = 113;
    private static final int COUNT_CHIP_W = 34;
    private static final int ME_PILL_X = 149;
    private static final int ME_PILL_W = 40;
    private static final int HEADER_CHIP_H = 11;

    private static final int INTAKE_X = 7;
    private static final int INTAKE_Y = 19;
    private static final int SEARCH_X = 28;
    private static final int SEARCH_Y = 20;
    private static final int SEARCH_W = 107;
    private static final int SEARCH_H = 16;
    private static final int CLEAR_X = 136;
    private static final int CLEAR_Y = 20;
    private static final int CLEAR_W = 11;
    private static final int CLEAR_H = 16;
    private static final int BRIDGE_BTN_X = 151;
    private static final int PASSIVE_BTN_X = 171;
    private static final int TOGGLE_BTN_Y = 19;
    private static final int TOGGLE_BTN_SIZE = 18;

    // Banner, tabs, filters, content well & bottom bulk actions
    private static final int BANNER_X = 7;
    private static final int BANNER_Y = 39;
    private static final int BANNER_W = 182;
    private static final int BANNER_H = 12;

    private static final int TAB_Y_NORMAL = 40;
    private static final int TAB_Y_BANNER = 53;
    private static final int TAB_H = 13;
    private static final int TAB_SEALED_X = 7;
    private static final int TAB_SEALED_W = 66;
    private static final int TAB_MISSING_X = 74;
    private static final int TAB_MISSING_W = 66;

    private static final int WELL_X = 7;
    private static final int WELL_W = 182;
    private static final int SEALED_WELL_BOTTOM = 166;
    private static final int MISSING_WELL_BOTTOM = 148;
    private static final int GRID_COLS = 9;
    private static final int SLOT_SIZE = 18;
    private static final int GRID_X = 11;
    private static final int SCROLLBAR_X = 177;
    private static final int SCROLLBAR_W = 6;
    private static final int MISSING_ROW_W = 162;
    private static final int MISSING_ROW_H = 18;

    private static final int BULK_Y = 150;
    private static final int BULK_H = 16;
    private static final int BULK_LEFT_X = 7;
    private static final int BULK_RIGHT_X = 100;
    private static final int BULK_W = 89;

    // Sync packet IDs
    private static final int UPDATE_SNAPSHOT = 10;
    private static final int UPDATE_FEEDBACK = 11;
    private static final int UPDATE_SEALED_DELTA = 12;
    private static final int UPDATE_MISSING_CHUNK = 13;

    private static final int MISSING_CHUNK_RESET = 1;
    private static final int MISSING_CHUNK_FINAL = 1 << 1;

    /** Sealed delta frame flag: start a staged full resync (client clears its staging mirror). */
    public static final int SEALED_FRAME_BEGIN = 1;
    /** Sealed delta frame flag: final frame of a batch; commits staged mirror or triggers view refresh. */
    public static final int SEALED_FRAME_FINAL = 1 << 1;

    /**
     * Explicit 256 KiB per-packet byte budget across initial open, sealed delta chunks, and missing-list chunks
     * (4x headroom below Minecraft 1.20.1 {@code ClientboundCustomPayloadPacket}'s 1,048,576-byte hard limit).
     */
    public static final int MAX_SYNC_PACKET_BYTES = 262_144;

    /** Per-chunk entry cap paired with {@link #MAX_SYNC_PACKET_BYTES}. */
    public static final int SEALED_PACKET_CHUNK_SIZE = 128;
    public static final int MISSING_PACKET_CHUNK_SIZE = 128;

    /**
     * Per-key wire ceiling (128 KiB). Registry entries and missing candidates are capped at 64 KiB NBT upstream; any
     * key whose serialized wire form exceeds this ceiling is rewritten with its NBT tag stripped instead of skipped.
     */
    public static final int MAX_ENTRY_WIRE_BYTES = 131_072;

    /** Reserved bytes for outer LDLib container/widget headers and trailing slot flags inside 256 KiB. */
    private static final int PACKET_FRAMING_RESERVE_BYTES = 1_024;
    /** Reserved bytes for this widget's own per-chunk flag/count VarInts. */
    private static final int CHUNK_HEADER_RESERVE_BYTES = 64;
    private static final int MAX_HEADER_FLUID_NBT_BYTES = 65_536;

    /** Contiguous index range {@code [start, end)} produced by {@link SyncPacketFramer#planByteBudgetedSlices}. */
    public record PacketSlice(int start, int end) {

        public int count() {
            return end - start;
        }
    }

    /** Net sealed-list delta relative to the client: sync ids to remove and entries to add. */
    public record SealedDelta(LongList removedIds, List<SealedEntrySync> added) {

        public boolean isEmpty() {
            return removedIds.isEmpty() && added.isEmpty();
        }
    }

    /**
     * Effective Missing-tab row mode. {@link MissingStatus#IN_ME_STOCK} takes precedence over {@code crafting} so real
     * ME stock arriving during a slow multi-step supplier craft can be absorbed immediately.
     */
    public enum MissingRowMode {

        ABSORB,
        CRAFTING,
        CRAFT,
        UNAVAILABLE;

        public static MissingRowMode resolve(MissingStatus status, boolean crafting) {
            if (status == MissingStatus.IN_ME_STOCK) {
                return ABSORB;
            }
            if (crafting) {
                return CRAFTING;
            }
            if (status == MissingStatus.CRAFTABLE) {
                return CRAFT;
            }
            return UNAVAILABLE;
        }
    }

    /**
     * Pure-Java packet byte-budget planner and {@code O(delta)} change-log coalescer used by all sync paths.
     */
    public static final class SyncPacketFramer {

        public static final int MAX_PACKET_BYTES = MAX_SYNC_PACKET_BYTES;

        private SyncPacketFramer() {}

        public static int payloadByteBudget() {
            return MAX_PACKET_BYTES - PACKET_FRAMING_RESERVE_BYTES;
        }

        public static int rowByteBudget() {
            return payloadByteBudget() - CHUNK_HEADER_RESERVE_BYTES;
        }

        public static int fitInlinePrefixCount(int[] entryBytes, int maxEntries, int availableBytes) {
            if (entryBytes == null || entryBytes.length == 0 || maxEntries <= 0 || availableBytes <= 0) {
                return 0;
            }
            int limit = Math.min(entryBytes.length, maxEntries);
            int used = 0;
            int count = 0;
            for (int i = 0; i < limit; i++) {
                int size = entryBytes[i];
                if (size < 0 || size > availableBytes - used) {
                    break;
                }
                used += size;
                count++;
            }
            return count;
        }

        public static List<PacketSlice> planByteBudgetedSlices(int[] entryBytes, int maxEntriesPerChunk,
                                                               int maxBytesPerChunk) {
            if (entryBytes == null || entryBytes.length == 0) {
                return List.of();
            }
            int capEntries = Math.max(1, maxEntriesPerChunk);
            int capBytes = Math.max(1, maxBytesPerChunk);
            List<PacketSlice> slices = new ArrayList<>();
            int chunkStart = 0;
            int chunkCount = 0;
            int chunkBytes = 0;
            for (int i = 0; i < entryBytes.length; i++) {
                int size = entryBytes[i];
                if (size < 0 || size > capBytes) {
                    throw new IllegalArgumentException(
                            "Serialized row size " + size + " exceeds chunk byte budget " + capBytes);
                }
                if (chunkCount > 0 && (chunkCount >= capEntries || size > capBytes - chunkBytes)) {
                    slices.add(new PacketSlice(chunkStart, i));
                    chunkStart = i;
                    chunkCount = 0;
                    chunkBytes = 0;
                }
                chunkCount++;
                chunkBytes += size;
                if (chunkCount >= capEntries || chunkBytes >= capBytes) {
                    slices.add(new PacketSlice(chunkStart, i + 1));
                    chunkStart = i + 1;
                    chunkCount = 0;
                    chunkBytes = 0;
                }
            }
            if (chunkCount > 0) {
                slices.add(new PacketSlice(chunkStart, entryBytes.length));
            }
            return slices;
        }

        /**
         * Coalesces an ordered registry change log into the net delta relative to the sync ids already on the client
         * in {@code O(delta)} time and memory, cancelling same-window add+remove pairs on the same {@code syncId}.
         */
        public static SealedDelta coalesceSealedChanges(List<SealedChange> changes, LongPredicate syncedOnClient) {
            Long2ObjectLinkedOpenHashMap<SealedEntrySync> netAdds = new Long2ObjectLinkedOpenHashMap<>();
            LongLinkedOpenHashSet netRemoves = new LongLinkedOpenHashSet();
            for (SealedChange change : changes) {
                long id = change.syncId();
                if (change.added()) {
                    if (!syncedOnClient.test(id) || netRemoves.contains(id)) {
                        netAdds.put(id, new SealedEntrySync(id, change.key()));
                    }
                } else if (netAdds.remove(id) == null && syncedOnClient.test(id)) {
                    netRemoves.add(id);
                }
            }
            return new SealedDelta(new LongArrayList(netRemoves), new ArrayList<>(netAdds.values()));
        }
    }

    /**
     * Client sealed-entry mirror keyed by server {@code syncId}. Two distinct server keys whose custom
     * {@code getShareTag()} collapses to an equal client key retain distinct {@code syncId}s, so removing one never
     * wipes its sibling.
     */
    public static final class SealedMirror<K> {

        private final Long2ObjectLinkedOpenHashMap<K> live = new Long2ObjectLinkedOpenHashMap<>();
        @Nullable
        private Long2ObjectLinkedOpenHashMap<K> staging;

        public void resetTo(LongList ids, List<K> keys, boolean complete) {
            Long2ObjectLinkedOpenHashMap<K> seeded = new Long2ObjectLinkedOpenHashMap<>();
            putAll(seeded, ids, keys);
            live.clear();
            live.putAll(seeded);
            staging = complete ? null : new Long2ObjectLinkedOpenHashMap<>(seeded);
        }

        public boolean applyFrame(int flags, LongList removedIds, LongList addedIds, List<K> addedKeys) {
            if ((flags & SEALED_FRAME_BEGIN) != 0) {
                staging = new Long2ObjectLinkedOpenHashMap<>();
            }
            Long2ObjectLinkedOpenHashMap<K> target = staging != null ? staging : live;
            for (int i = 0; i < removedIds.size(); i++) {
                target.remove(removedIds.getLong(i));
            }
            putAll(target, addedIds, addedKeys);
            if ((flags & SEALED_FRAME_FINAL) == 0) {
                return false;
            }
            if (staging != null) {
                live.clear();
                live.putAll(staging);
                staging = null;
            }
            return true;
        }

        public int project(List<K> outKeys, Predicate<? super K> isItem, Predicate<? super K> isFluid) {
            int items = 0;
            for (Long2ObjectMap.Entry<K> entry : live.long2ObjectEntrySet()) {
                K val = entry.getValue();
                if (isItem.test(val)) {
                    outKeys.add(val);
                    items++;
                }
            }
            for (Long2ObjectMap.Entry<K> entry : live.long2ObjectEntrySet()) {
                K val = entry.getValue();
                if (isFluid.test(val)) {
                    outKeys.add(val);
                }
            }
            return items;
        }

        private static <K> void putAll(Long2ObjectLinkedOpenHashMap<K> target, LongList ids, List<K> keys) {
            int n = Math.min(ids.size(), keys.size());
            for (int i = 0; i < n; i++) {
                K key = keys.get(i);
                if (key != null) {
                    target.put(ids.getLong(i), key);
                }
            }
        }
    }

    private static final int ACTION_TOGGLE_BRIDGE = 20;
    private static final int ACTION_TOGGLE_PASSIVE = 21;
    private static final int ACTION_DESTROY_SEALED = 22;
    private static final int ACTION_ABSORB_ONE = 23;
    private static final int ACTION_CRAFT_ONE = 24;
    private static final int ACTION_ABSORB_ALL = 25;
    private static final int ACTION_FULFILL_ALL = 26;

    // Status bit flags
    private static final int FLAG_ONLINE = 1;
    private static final int FLAG_GRAPH_ENGINE = 1 << 1;
    private static final int FLAG_SERVER_BRIDGE_CONFIG = 1 << 2;
    private static final int FLAG_AUTO_BRIDGE = 1 << 3;
    private static final int FLAG_PASSIVE_SEED = 1 << 4;
    private static final int FLAG_DYNAMIC_BRIDGE_ACTIVE = 1 << 5;
    private static final int FLAG_ELECTED_LEADER = 1 << 6;
    private static final int FLAG_PASSIVE_LEADER = 1 << 7;

    private static final int MISSING_POLL_TICKS = 10;
    private static final long FEEDBACK_DURATION_MS = 3500L;

    // Palette constants
    private static final int COL_TEXT_DARK = 0xFF3F3F3F;
    private static final int COL_TEXT_WHITE = 0xFFFFFFFF;
    private static final int COL_TEXT_MUTED = 0xFFBBBBBB;
    private static final int COL_GREEN = 0xFF3FD670;
    private static final int COL_BLUE = 0xFF55A8FF;
    private static final int COL_CYAN = 0xFF22D3EE;
    private static final int COL_AMBER = 0xFFF59E0B;
    private static final int COL_RED = 0xFFE5484D;
    private static final int COL_GRAY = 0xFF9CA3AF;

    private enum Tab {
        SEALED,
        MISSING
    }

    private enum SealedFilter {
        ALL,
        ITEMS,
        FLUIDS
    }

    private enum MissingFilter {
        ALL,
        IN_ME_STOCK,
        CRAFTABLE,
        UNAVAILABLE
    }

    private enum FeedbackKind {
        NONE,
        SEALED,
        ALREADY_SEALED,
        INSUFFICIENT_FLUID,
        INVALID,
        DESTROYED,
        ABSORBED,
        CRAFT_QUEUED,
        FULFILLED,
        NONE_ACTIONABLE,
        LOCKED_NON_GRAPH,
        SHIFT_DESTROY_HINT,
        UNAVAILABLE_HINT
    }

    private static final Comparator<MissingEntry> MISSING_ORDER = Comparator
            .comparingInt((MissingEntry e) -> statusOrder(e.status()))
            .thenComparing(e -> e.crafting() ? 0 : 1);

    private final VirtualIngredientSupplyMachine machine;
    private final Player player;
    private final ItemStackTransfer intakeTransfer;
    private final TextFieldWidget searchField;

    // Server-side diff tracking
    private final LongLinkedOpenHashSet serverSyncedSealedIds = new LongLinkedOpenHashSet();
    @Nullable
    private List<SealedEntrySync> serverPendingFullSealed;
    private int serverPendingFullSealedIndex;
    private boolean sealedInitialSyncPending = true;
    private long lastSealedRevision = Long.MIN_VALUE;
    private long lastMissingScanStamp = Long.MIN_VALUE;
    private int lastStatusFlags = Integer.MIN_VALUE;
    private int lastActiveCraftCount = -1;
    private FluidStack lastPartialFluid = FluidStack.empty();
    private List<MissingEntry> serverMissingCache = List.of();
    private int serverMissingSyncedCount;
    private boolean missingSyncPending = true;
    private int pollTicker;
    private boolean serverDirty = true;

    // Synced client snapshot state
    private final SealedMirror<AEKey> clientSealedMirror = new SealedMirror<>();
    private final List<MissingEntry> clientPendingMissing = new ArrayList<>();
    private List<AEKey> sealedEntries = List.of();
    private int sealedItemCount;
    private int sealedFluidCount;
    private List<MissingEntry> missingEntries = List.of();
    private int missingGreenCount;
    private int missingBlueCount;
    private int missingGrayCount;
    private int statusFlags;
    private int activeCraftCount;
    private FluidStack partialFluid = FluidStack.empty();

    // Client-only view state (only common Java types in fields for dedicated-server safety)
    private Tab activeTab = Tab.SEALED;
    private SealedFilter sealedFilter = SealedFilter.ALL;
    private MissingFilter missingFilter = MissingFilter.ALL;
    private String searchQuery = "";
    private List<AEKey> filteredSealed = List.of();
    private List<MissingEntry> filteredMissing = List.of();
    private int sealedScrollRow;
    private int missingScrollRow;
    private boolean draggingScrollbar;

    // Client transient feedback strip
    private FeedbackKind feedbackKind = FeedbackKind.NONE;
    private int feedbackArgA;
    private int feedbackArgB;
    @Nullable
    private AEKey feedbackKey;
    private long feedbackExpireMs;

    private VirtualSupplyBrowserWidget(VirtualIngredientSupplyMachine machine, Player player) {
        super(0, 0, WIDTH, BODY_HEIGHT);
        this.machine = machine;
        this.player = player;
        this.intakeTransfer = machine.createGuiIntakeTransfer(player, this::onServerIntakeOutcome);

        // Child 0: Client-side virtualized canvas drawn underneath slot & search field.
        addWidget(new BrowserCanvas().setClientSideWidget());

        // Child 1: Server-synced 1-slot intake seal widget (supports items, bound wrappers, and 1000 mB fluid
        // containers).
        addWidget(new IntakeSlotWidget(intakeTransfer, INTAKE_X, INTAKE_Y));

        // Child 2: Client-side live search box (CN / EN / JECharacters pinyin via UniversalSearch).
        this.searchField = new SearchFieldWidget(SEARCH_X, SEARCH_Y, SEARCH_W, SEARCH_H);
        this.searchField.setClientSideWidget();
        addWidget(this.searchField);
    }

    public static ModularUI createUI(VirtualIngredientSupplyMachine machine, Player entityPlayer) {
        ModularUI ui = new ModularUI(WIDTH, HEIGHT, machine, entityPlayer)
                .background(GuiTextures.BACKGROUND);
        VirtualSupplyBrowserWidget browser = new VirtualSupplyBrowserWidget(machine, entityPlayer);
        ui.widget(browser);
        ui.widget(UITemplate.bindPlayerInventory(entityPlayer.getInventory(), GuiTextures.SLOT, INV_X, INV_Y, true));
        ui.registerCloseListener(browser::onClose);
        return ui;
    }

    private void onClose() {
        if (player.level().isClientSide()) return;
        ItemStack leftover = intakeTransfer.getStackInSlot(0);
        if (!leftover.isEmpty()) {
            intakeTransfer.setStackInSlot(0, ItemStack.EMPTY);
            player.getInventory().placeItemBackInInventory(leftover);
        }
    }

    private void onServerIntakeOutcome(GuiSealOutcome outcome) {
        if (player.level().isClientSide() || outcome == null) return;
        FeedbackKind kind = switch (outcome.result()) {
            case SEALED -> FeedbackKind.SEALED;
            case ALREADY_SEALED -> FeedbackKind.ALREADY_SEALED;
            case INSUFFICIENT_FLUID -> FeedbackKind.INSUFFICIENT_FLUID;
            case INVALID -> FeedbackKind.INVALID;
        };
        serverDirty = true;
        sendFeedback(kind, 1, 0, outcome.sealedKey());
    }

    private void sendFeedback(FeedbackKind kind, int argA, int argB, @Nullable AEKey key) {
        writeUpdateInfo(UPDATE_FEEDBACK, buf -> {
            buf.writeEnum(kind);
            buf.writeVarInt(argA);
            buf.writeVarInt(argB);
            if (key != null) {
                buf.writeBoolean(true);
                writeBoundedKey(key, buf);
            } else {
                buf.writeBoolean(false);
            }
        });
    }

    private void sendAction(int id, Consumer<FriendlyByteBuf> writer) {
        writeClientAction(id, writer);
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        Position origin = getPosition();
        int rx = (int) mouseX - origin.x;
        int ry = (int) mouseY - origin.y;
        if (rx < SEARCH_X || ry < SEARCH_Y || rx >= SEARCH_X + SEARCH_W || ry >= SEARCH_Y + SEARCH_H) {
            searchField.setFocus(false);
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    // ==================== Server <-> Client Synchronization ====================

    @Override
    public void writeInitialData(FriendlyByteBuf buffer) {
        super.writeInitialData(buffer);
        refreshServerSnapshot(true);
        writeHeaderSnapshot(buffer);

        // 1. Inline sealed prefix bounded by BOTH SEALED_PACKET_CHUNK_SIZE (128) and MAX_SYNC_PACKET_BYTES (256 KiB).
        serverSyncedSealedIds.clear();
        List<SealedEntrySync> allSealed = machine.getAllSealedWithSyncIds();
        lastSealedRevision = machine.getSealedRevision();
        int sealedBudget = Math.max(0, SyncPacketFramer.rowByteBudget() - buffer.writerIndex());
        int inlineSealedCount = writeInlinePrefix(allSealed, SEALED_PACKET_CHUNK_SIZE, sealedBudget,
                VirtualSupplyBrowserWidget::writeSealedSyncEntry, buffer);
        for (int i = 0; i < inlineSealedCount; i++) {
            serverSyncedSealedIds.add(allSealed.get(i).syncId());
        }
        if (inlineSealedCount < allSealed.size()) {
            serverPendingFullSealed = allSealed;
            serverPendingFullSealedIndex = inlineSealedCount;
            sealedInitialSyncPending = true;
        } else {
            serverPendingFullSealed = null;
            serverPendingFullSealedIndex = 0;
            sealedInitialSyncPending = false;
        }

        // 2. Inline missing prefix sharing the same 256 KiB SPacketUIOpen budget; any remainder streams on tick 0.
        int missingBudget = Math.max(0, SyncPacketFramer.rowByteBudget() - buffer.writerIndex());
        int inlineMissingCount = writeInlinePrefix(serverMissingCache, MISSING_PACKET_CHUNK_SIZE, missingBudget,
                VirtualSupplyBrowserWidget::writeMissingEntry, buffer);
        serverMissingSyncedCount = inlineMissingCount;
        missingSyncPending = inlineMissingCount < serverMissingCache.size();
    }

    private static <T> int writeInlinePrefix(List<T> items, int maxEntries, int availableBytes,
                                             BiConsumer<T, FriendlyByteBuf> writer, FriendlyByteBuf target) {
        int total = items.size();
        int limit = Math.min(total, maxEntries);
        if (limit <= 0 || availableBytes <= 0) {
            target.writeBoolean(total == 0);
            target.writeVarInt(0);
            return 0;
        }
        FriendlyByteBuf scratch = new FriendlyByteBuf(Unpooled.buffer());
        try {
            int[] offsets = new int[limit];
            int[] lengths = new int[limit];
            int measured = 0;
            int sumBytes = 0;
            for (int i = 0; i < limit; i++) {
                int mark = scratch.writerIndex();
                writer.accept(items.get(i), scratch);
                int len = scratch.writerIndex() - mark;
                offsets[measured] = mark;
                lengths[measured] = len;
                measured++;
                sumBytes += len;
                if (sumBytes > availableBytes) {
                    break;
                }
            }
            int[] candidateLengths = measured == lengths.length ? lengths : Arrays.copyOf(lengths, measured);
            int fitCount = SyncPacketFramer.fitInlinePrefixCount(candidateLengths, maxEntries, availableBytes);
            target.writeBoolean(fitCount == total);
            target.writeVarInt(fitCount);
            if (fitCount > 0) {
                int last = fitCount - 1;
                int byteLen = offsets[last] + lengths[last];
                if (byteLen > 0) {
                    target.writeBytes(scratch, 0, byteLen);
                }
            }
            return fitCount;
        } finally {
            scratch.release();
        }
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public void readInitialData(FriendlyByteBuf buffer) {
        super.readInitialData(buffer);
        readHeaderSnapshot(buffer);

        boolean completeInlineSealed = buffer.readBoolean();
        int initialSealedCount = buffer.readVarInt();
        LongList initialIds = new LongArrayList(initialSealedCount);
        List<AEKey> initialKeys = new ArrayList<>(initialSealedCount);
        for (int i = 0; i < initialSealedCount; i++) {
            long syncId = buffer.readVarLong();
            AEKey key = readKeyOrNull(buffer);
            if (key != null) {
                initialIds.add(syncId);
                initialKeys.add(key);
            }
        }
        clientSealedMirror.resetTo(initialIds, initialKeys, completeInlineSealed);

        boolean completeInlineMissing = buffer.readBoolean();
        int initialMissingCount = buffer.readVarInt();
        clientPendingMissing.clear();
        for (int i = 0; i < initialMissingCount; i++) {
            MissingEntry entry = readMissingEntry(buffer);
            if (entry != null) {
                clientPendingMissing.add(entry);
            }
        }
        if (completeInlineMissing) {
            commitClientMissingList();
        } else {
            missingEntries = List.of();
            missingGreenCount = 0;
            missingBlueCount = 0;
            missingGrayCount = 0;
        }

        rebuildClientSealedList();
        rebuildClientFilters();
    }

    @Override
    public void detectAndSendChanges() {
        super.detectAndSendChanges();
        boolean pollMissing = (++pollTicker >= MISSING_POLL_TICKS);
        if (pollMissing) {
            pollTicker = 0;
        }

        long sealedRev = machine.getSealedRevision();
        int flags = computeStatusFlags();
        int crafts = machine.getActiveCraftCount();
        FluidStack partial = machine.getPartialFluid();

        boolean sealedChanged = sealedInitialSyncPending || sealedRev != lastSealedRevision;
        boolean headerChanged = serverDirty || flags != lastStatusFlags || crafts != lastActiveCraftCount ||
                !fluidStacksEqual(partial, lastPartialFluid);

        if (sealedChanged) {
            sendSealedDeltaSync(sealedRev);
        }

        boolean missingChanged = false;
        if (sealedChanged || headerChanged || pollMissing || missingSyncPending) {
            List<MissingEntry> entries = machine.getMissingEntries(false);
            long missingStamp = machine.getMissingScanStamp();
            missingChanged = missingStamp != lastMissingScanStamp || !entries.equals(serverMissingCache);
            if (headerChanged || missingChanged) {
                applyServerSnapshot(missingStamp, flags, crafts, partial, entries, missingChanged);
            }
        }

        if (headerChanged) {
            writeUpdateInfo(UPDATE_SNAPSHOT, this::writeHeaderSnapshot);
        }
        if (missingChanged || missingSyncPending) {
            sendPendingMissingChunks();
        }
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public void readUpdateInfo(int id, FriendlyByteBuf buffer) {
        if (id == UPDATE_SNAPSHOT) {
            readHeaderSnapshot(buffer);
        } else if (id == UPDATE_SEALED_DELTA) {
            readSealedDelta(buffer);
        } else if (id == UPDATE_MISSING_CHUNK) {
            readMissingChunk(buffer);
        } else if (id == UPDATE_FEEDBACK) {
            FeedbackKind kind = buffer.readEnum(FeedbackKind.class);
            int argA = buffer.readVarInt();
            int argB = buffer.readVarInt();
            AEKey key = null;
            if (buffer.readBoolean()) {
                GenericStack gs = GenericStack.readBuffer(buffer);
                if (gs != null) key = gs.what();
            }
            setClientFeedback(kind, argA, argB, key);
        } else {
            super.readUpdateInfo(id, buffer);
        }
    }

    @Override
    public void handleClientAction(int id, FriendlyByteBuf buffer) {
        switch (id) {
            case ACTION_TOGGLE_BRIDGE -> {
                boolean desired = buffer.readBoolean();
                if (!machine.isGraphEngineActive() || !machine.isServerAutoBridgeConfigEnabled()) {
                    sendFeedback(FeedbackKind.LOCKED_NON_GRAPH, 0, 0, null);
                } else {
                    machine.setAutoBridgeEnabled(desired);
                }
                serverDirty = true;
            }
            case ACTION_TOGGLE_PASSIVE -> {
                boolean desired = buffer.readBoolean();
                machine.setPassiveAutoSeedEnabled(desired);
                serverDirty = true;
            }
            case ACTION_DESTROY_SEALED -> {
                GenericStack gs = GenericStack.readBuffer(buffer);
                AEKey key = gs == null ? null : gs.what();
                if (key != null && machine.destroySealed(key)) {
                    sendFeedback(FeedbackKind.DESTROYED, 1, 0, key);
                }
                serverDirty = true;
            }
            case ACTION_ABSORB_ONE -> {
                GenericStack gs = GenericStack.readBuffer(buffer);
                AEKey key = gs == null ? null : gs.what();
                if (key != null && machine.absorbSingle(key)) {
                    sendFeedback(FeedbackKind.ABSORBED, 1, 0, key);
                } else {
                    sendFeedback(FeedbackKind.NONE_ACTIONABLE, 0, 0, key);
                }
                serverDirty = true;
            }
            case ACTION_CRAFT_ONE -> {
                GenericStack gs = GenericStack.readBuffer(buffer);
                AEKey key = gs == null ? null : gs.what();
                if (key != null && machine.requestCraftSingle(key)) {
                    sendFeedback(FeedbackKind.CRAFT_QUEUED, 1, 0, key);
                } else {
                    sendFeedback(FeedbackKind.NONE_ACTIONABLE, 0, 0, key);
                }
                serverDirty = true;
            }
            case ACTION_ABSORB_ALL -> {
                int absorbed = machine.absorbAllStock();
                if (absorbed > 0) {
                    sendFeedback(FeedbackKind.ABSORBED, absorbed, 0, null);
                } else {
                    sendFeedback(FeedbackKind.NONE_ACTIONABLE, 0, 0, null);
                }
                serverDirty = true;
            }
            case ACTION_FULFILL_ALL -> {
                int sealedBefore = machine.getSealedTotalCount();
                int totalStarted = machine.requestCraftAllCraftable();
                int absorbed = Math.max(0, machine.getSealedTotalCount() - sealedBefore);
                int queued = Math.max(0, totalStarted - absorbed);
                if (absorbed > 0 || queued > 0) {
                    sendFeedback(FeedbackKind.FULFILLED, absorbed, queued, null);
                } else {
                    sendFeedback(FeedbackKind.NONE_ACTIONABLE, 0, 0, null);
                }
                serverDirty = true;
            }
            default -> super.handleClientAction(id, buffer);
        }
    }

    private void refreshServerSnapshot(boolean forceMissingScan) {
        int flags = computeStatusFlags();
        int crafts = machine.getActiveCraftCount();
        FluidStack partial = machine.getPartialFluid();
        List<MissingEntry> entries = machine.getMissingEntries(forceMissingScan);
        long missingStamp = machine.getMissingScanStamp();
        applyServerSnapshot(missingStamp, flags, crafts, partial, entries, true);
    }

    private void applyServerSnapshot(long missingStamp, int flags, int crafts,
                                     FluidStack partial, List<MissingEntry> entries, boolean updateMissingCache) {
        this.lastMissingScanStamp = missingStamp;
        this.lastStatusFlags = flags;
        this.lastActiveCraftCount = crafts;
        this.lastPartialFluid = partial.isEmpty() ? FluidStack.empty() : partial.copy();
        if (updateMissingCache) {
            this.serverMissingCache = List.copyOf(entries);
            this.serverMissingSyncedCount = 0;
            this.missingSyncPending = true;
        }
        this.serverDirty = false;
    }

    private void sendSealedDeltaSync(long sealedRev) {
        if (sealedInitialSyncPending) {
            List<SealedChange> concurrentChanges = (sealedRev == lastSealedRevision) ? List.of() :
                    machine.getSealedChangesSince(lastSealedRevision);
            if (concurrentChanges == null || serverPendingFullSealed == null) {
                sendFullSealedResync(sealedRev);
                return;
            }
            List<SealedEntrySync> pending = serverPendingFullSealed;
            int fromIdx = Math.max(0, Math.min(serverPendingFullSealedIndex, pending.size()));
            serverPendingFullSealed = null;
            serverPendingFullSealedIndex = 0;
            sealedInitialSyncPending = false;
            if (fromIdx < pending.size()) {
                List<SealedEntrySync> remainder = pending.subList(fromIdx, pending.size());
                for (SealedEntrySync entry : remainder) {
                    serverSyncedSealedIds.add(entry.syncId());
                }
                emitSealedEntryChunks(remainder, false);
            } else {
                writeUpdateInfo(UPDATE_SEALED_DELTA, buf -> {
                    buf.writeVarInt(SEALED_FRAME_FINAL);
                    buf.writeVarInt(0);
                    buf.writeVarInt(0);
                });
            }
            if (!concurrentChanges.isEmpty()) {
                applyAndSendCoalescedSealedChanges(concurrentChanges, sealedRev);
            } else {
                lastSealedRevision = sealedRev;
            }
            return;
        }

        if (sealedRev == lastSealedRevision) {
            return;
        }
        List<SealedChange> changes = machine.getSealedChangesSince(lastSealedRevision);
        if (changes == null) {
            sendFullSealedResync(sealedRev);
            return;
        }
        applyAndSendCoalescedSealedChanges(changes, sealedRev);
    }

    private void sendFullSealedResync(long sealedRev) {
        List<SealedEntrySync> all = machine.getAllSealedWithSyncIds();
        serverSyncedSealedIds.clear();
        for (SealedEntrySync entry : all) {
            serverSyncedSealedIds.add(entry.syncId());
        }
        serverPendingFullSealed = null;
        serverPendingFullSealedIndex = 0;
        sealedInitialSyncPending = false;
        lastSealedRevision = sealedRev;

        if (all.isEmpty()) {
            writeUpdateInfo(UPDATE_SEALED_DELTA, buf -> {
                buf.writeVarInt(SEALED_FRAME_BEGIN | SEALED_FRAME_FINAL);
                buf.writeVarInt(0);
                buf.writeVarInt(0);
            });
            return;
        }
        emitSealedEntryChunks(all, true);
    }

    private void emitSealedEntryChunks(List<SealedEntrySync> entries, boolean beginStagedReset) {
        int budget = SyncPacketFramer.rowByteBudget();
        SerializedEntries addSer = serializeEntries(entries, VirtualSupplyBrowserWidget::writeSealedSyncEntry);
        try {
            List<PacketSlice> slices = SyncPacketFramer.planByteBudgetedSlices(
                    addSer.lengths, SEALED_PACKET_CHUNK_SIZE, budget);
            for (int s = 0; s < slices.size(); s++) {
                PacketSlice slice = slices.get(s);
                int frameFlags = 0;
                if (s == 0 && beginStagedReset) {
                    frameFlags |= SEALED_FRAME_BEGIN;
                }
                if (s == slices.size() - 1) {
                    frameFlags |= SEALED_FRAME_FINAL;
                }
                int flagsToSend = frameFlags;
                writeUpdateInfo(UPDATE_SEALED_DELTA, buf -> {
                    buf.writeVarInt(flagsToSend);
                    buf.writeVarInt(0);
                    buf.writeVarInt(slice.count());
                    addSer.writeSliceTo(slice, buf);
                });
            }
        } finally {
            addSer.release();
        }
    }

    private void applyAndSendCoalescedSealedChanges(List<SealedChange> changes, long sealedRev) {
        lastSealedRevision = sealedRev;
        if (changes.isEmpty()) {
            return;
        }
        SealedDelta delta = SyncPacketFramer.coalesceSealedChanges(changes, serverSyncedSealedIds::contains);
        if (delta.isEmpty()) {
            return;
        }
        LongList removedIds = delta.removedIds();
        for (int i = 0; i < removedIds.size(); i++) {
            serverSyncedSealedIds.remove(removedIds.getLong(i));
        }
        List<SealedEntrySync> added = delta.added();
        for (SealedEntrySync entry : added) {
            serverSyncedSealedIds.add(entry.syncId());
        }

        int budget = SyncPacketFramer.rowByteBudget();
        SerializedEntries remSer = serializeLongEntries(removedIds);
        SerializedEntries addSer = serializeEntries(added, VirtualSupplyBrowserWidget::writeSealedSyncEntry);
        try {
            if (remSer.count + addSer.count <= SEALED_PACKET_CHUNK_SIZE &&
                    remSer.totalBytes() + addSer.totalBytes() <= budget) {
                writeUpdateInfo(UPDATE_SEALED_DELTA, buf -> {
                    buf.writeVarInt(SEALED_FRAME_FINAL);
                    buf.writeVarInt(remSer.count);
                    remSer.writeFullTo(buf);
                    buf.writeVarInt(addSer.count);
                    addSer.writeFullTo(buf);
                });
                return;
            }
            List<PacketSlice> remSlices = SyncPacketFramer.planByteBudgetedSlices(
                    remSer.lengths, SEALED_PACKET_CHUNK_SIZE, budget);
            List<PacketSlice> addSlices = SyncPacketFramer.planByteBudgetedSlices(
                    addSer.lengths, SEALED_PACKET_CHUNK_SIZE, budget);
            for (int i = 0; i < remSlices.size(); i++) {
                PacketSlice slice = remSlices.get(i);
                int flags = (addSlices.isEmpty() && i == remSlices.size() - 1) ? SEALED_FRAME_FINAL : 0;
                writeUpdateInfo(UPDATE_SEALED_DELTA, buf -> {
                    buf.writeVarInt(flags);
                    buf.writeVarInt(slice.count());
                    remSer.writeSliceTo(slice, buf);
                    buf.writeVarInt(0);
                });
            }
            for (int i = 0; i < addSlices.size(); i++) {
                PacketSlice slice = addSlices.get(i);
                int flags = (i == addSlices.size() - 1) ? SEALED_FRAME_FINAL : 0;
                writeUpdateInfo(UPDATE_SEALED_DELTA, buf -> {
                    buf.writeVarInt(flags);
                    buf.writeVarInt(0);
                    buf.writeVarInt(slice.count());
                    addSer.writeSliceTo(slice, buf);
                });
            }
        } finally {
            remSer.release();
            addSer.release();
        }
    }

    private void sendPendingMissingChunks() {
        int total = serverMissingCache.size();
        if (total == 0) {
            writeUpdateInfo(UPDATE_MISSING_CHUNK, buf -> {
                buf.writeVarInt(MISSING_CHUNK_RESET | MISSING_CHUNK_FINAL);
                buf.writeVarInt(0);
            });
            serverMissingSyncedCount = 0;
            missingSyncPending = false;
            return;
        }

        int startIdx = Math.max(0, Math.min(serverMissingSyncedCount, total));
        boolean resetFirstChunk = (startIdx == 0);
        if (startIdx >= total) {
            writeUpdateInfo(UPDATE_MISSING_CHUNK, buf -> {
                buf.writeVarInt(MISSING_CHUNK_FINAL);
                buf.writeVarInt(0);
            });
            serverMissingSyncedCount = total;
            missingSyncPending = false;
            return;
        }

        SerializedEntries missSer = serializeEntries(serverMissingCache.subList(startIdx, total),
                VirtualSupplyBrowserWidget::writeMissingEntry);
        try {
            List<PacketSlice> slices = SyncPacketFramer.planByteBudgetedSlices(
                    missSer.lengths, MISSING_PACKET_CHUNK_SIZE, SyncPacketFramer.rowByteBudget());
            for (int s = 0; s < slices.size(); s++) {
                PacketSlice slice = slices.get(s);
                int chunkFlags = 0;
                if (s == 0 && resetFirstChunk) {
                    chunkFlags |= MISSING_CHUNK_RESET;
                }
                if (s == slices.size() - 1) {
                    chunkFlags |= MISSING_CHUNK_FINAL;
                }
                int flagsToSend = chunkFlags;
                writeUpdateInfo(UPDATE_MISSING_CHUNK, buf -> {
                    buf.writeVarInt(flagsToSend);
                    buf.writeVarInt(slice.count());
                    missSer.writeSliceTo(slice, buf);
                });
            }
        } finally {
            missSer.release();
        }
        serverMissingSyncedCount = total;
        missingSyncPending = false;
    }

    private static void writeSealedSyncEntry(SealedEntrySync entry, FriendlyByteBuf out) {
        out.writeVarLong(entry.syncId());
        writeBoundedKey(entry.key(), out);
    }

    private static void writeBoundedKey(@Nullable AEKey key, FriendlyByteBuf out) {
        AEKey safeKey = key != null ? key : AEItemKey.of(Items.BARRIER);
        int mark = out.writerIndex();
        GenericStack.writeBuffer(new GenericStack(safeKey, 1), out);
        if (out.writerIndex() - mark > MAX_ENTRY_WIRE_BYTES) {
            out.writerIndex(mark);
            AEKey stripped = stripKeyTag(safeKey);
            GenericStack.writeBuffer(new GenericStack(stripped, 1), out);
            if (out.writerIndex() - mark > MAX_ENTRY_WIRE_BYTES) {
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

    @Nullable
    private static AEKey readKeyOrNull(FriendlyByteBuf buffer) {
        GenericStack gs = GenericStack.readBuffer(buffer);
        return gs != null ? gs.what() : null;
    }

    private static void writeMissingEntry(MissingEntry entry, FriendlyByteBuf out) {
        writeBoundedKey(entry.key(), out);
        out.writeEnum(entry.status());
        out.writeEnum(entry.source());
        out.writeBoolean(entry.crafting());
    }

    @Nullable
    private static MissingEntry readMissingEntry(FriendlyByteBuf buffer) {
        AEKey key = readKeyOrNull(buffer);
        MissingStatus status = buffer.readEnum(MissingStatus.class);
        MissingSource source = buffer.readEnum(MissingSource.class);
        boolean crafting = buffer.readBoolean();
        if (key != null) {
            return new MissingEntry(key, status, source, crafting);
        }
        return null;
    }

    private static SerializedEntries serializeLongEntries(LongList values) {
        FriendlyByteBuf scratch = new FriendlyByteBuf(Unpooled.buffer());
        int n = values.size();
        if (n == 0) {
            return new SerializedEntries(scratch, new int[0], new int[0], 0);
        }
        int[] offsets = new int[n];
        int[] lengths = new int[n];
        for (int i = 0; i < n; i++) {
            int start = scratch.writerIndex();
            scratch.writeVarLong(values.getLong(i));
            offsets[i] = start;
            lengths[i] = scratch.writerIndex() - start;
        }
        return new SerializedEntries(scratch, offsets, lengths, n);
    }

    private static <T> SerializedEntries serializeEntries(List<T> items, BiConsumer<T, FriendlyByteBuf> writer) {
        FriendlyByteBuf scratch = new FriendlyByteBuf(Unpooled.buffer());
        int n = items.size();
        if (n == 0) {
            return new SerializedEntries(scratch, new int[0], new int[0], 0);
        }
        int[] offsets = new int[n];
        int[] lengths = new int[n];
        for (int i = 0; i < n; i++) {
            int start = scratch.writerIndex();
            writer.accept(items.get(i), scratch);
            offsets[i] = start;
            lengths[i] = scratch.writerIndex() - start;
        }
        return new SerializedEntries(scratch, offsets, lengths, n);
    }

    private static final class SerializedEntries {

        private final FriendlyByteBuf buf;
        private final int[] offsets;
        private final int[] lengths;
        private final int count;

        private SerializedEntries(FriendlyByteBuf buf, int[] offsets, int[] lengths, int count) {
            this.buf = buf;
            this.offsets = offsets;
            this.lengths = lengths;
            this.count = count;
        }

        private int totalBytes() {
            return buf.readableBytes();
        }

        private void writeFullTo(FriendlyByteBuf out) {
            int len = buf.readableBytes();
            if (len > 0) {
                out.writeBytes(buf, 0, len);
            }
        }

        private void writeSliceTo(PacketSlice slice, FriendlyByteBuf out) {
            if (slice.count() <= 0) return;
            int byteStart = offsets[slice.start()];
            int lastIdx = slice.end() - 1;
            int byteLen = (offsets[lastIdx] + lengths[lastIdx]) - byteStart;
            if (byteLen > 0) {
                out.writeBytes(buf, byteStart, byteLen);
            }
        }

        private void release() {
            buf.release();
        }
    }

    private int computeStatusFlags() {
        int flags = 0;
        if (machine.isOnline()) flags |= FLAG_ONLINE;
        if (machine.isGraphEngineActive()) flags |= FLAG_GRAPH_ENGINE;
        if (machine.isServerAutoBridgeConfigEnabled()) flags |= FLAG_SERVER_BRIDGE_CONFIG;
        if (machine.isAutoBridgeEnabled()) flags |= FLAG_AUTO_BRIDGE;
        if (machine.isPassiveAutoSeedEnabled()) flags |= FLAG_PASSIVE_SEED;
        if (machine.isDynamicBridgeActive()) flags |= FLAG_DYNAMIC_BRIDGE_ACTIVE;
        if (machine.isElectedLeader()) flags |= FLAG_ELECTED_LEADER;
        if (machine.isElectedPassiveLeader()) flags |= FLAG_PASSIVE_LEADER;
        return flags;
    }

    private void writeHeaderSnapshot(FriendlyByteBuf buffer) {
        buffer.writeVarInt(lastStatusFlags);
        buffer.writeVarInt(lastActiveCraftCount);
        if (!lastPartialFluid.isEmpty()) {
            int mark = buffer.writerIndex();
            buffer.writeBoolean(true);
            lastPartialFluid.writeToBuf(buffer);
            if (buffer.writerIndex() - mark > MAX_HEADER_FLUID_NBT_BYTES) {
                buffer.writerIndex(mark);
                buffer.writeBoolean(true);
                FluidStack.create(lastPartialFluid.getFluid(), lastPartialFluid.getAmount()).writeToBuf(buffer);
            }
        } else {
            buffer.writeBoolean(false);
        }
    }

    @OnlyIn(Dist.CLIENT)
    private void readHeaderSnapshot(FriendlyByteBuf buffer) {
        statusFlags = buffer.readVarInt();
        activeCraftCount = buffer.readVarInt();
        partialFluid = buffer.readBoolean() ? FluidStack.readFromBuf(buffer) : FluidStack.empty();
        clampScrollOffsets();
    }

    @OnlyIn(Dist.CLIENT)
    private void readMissingChunk(FriendlyByteBuf buffer) {
        int chunkFlags = buffer.readVarInt();
        if ((chunkFlags & MISSING_CHUNK_RESET) != 0) {
            clientPendingMissing.clear();
        }
        int count = buffer.readVarInt();
        for (int i = 0; i < count; i++) {
            MissingEntry entry = readMissingEntry(buffer);
            if (entry != null) {
                clientPendingMissing.add(entry);
            }
        }
        if ((chunkFlags & MISSING_CHUNK_FINAL) != 0) {
            commitClientMissingList();
            rebuildClientFilters();
        }
    }

    @OnlyIn(Dist.CLIENT)
    private void commitClientMissingList() {
        List<MissingEntry> committed = new ArrayList<>(clientPendingMissing);
        clientPendingMissing.clear();
        committed.sort(MISSING_ORDER);
        int green = 0;
        int blue = 0;
        int gray = 0;
        for (MissingEntry entry : committed) {
            switch (entry.status()) {
                case IN_ME_STOCK -> green++;
                case CRAFTABLE -> blue++;
                case UNAVAILABLE -> gray++;
            }
        }
        missingEntries = committed;
        missingGreenCount = green;
        missingBlueCount = blue;
        missingGrayCount = gray;
    }

    @OnlyIn(Dist.CLIENT)
    private void readSealedDelta(FriendlyByteBuf buffer) {
        int flags = buffer.readVarInt();
        int removedCount = buffer.readVarInt();
        LongList removedIds = new LongArrayList(removedCount);
        for (int i = 0; i < removedCount; i++) {
            removedIds.add(buffer.readVarLong());
        }
        int addedCount = buffer.readVarInt();
        LongList addedIds = new LongArrayList(addedCount);
        List<AEKey> addedKeys = new ArrayList<>(addedCount);
        for (int i = 0; i < addedCount; i++) {
            long syncId = buffer.readVarLong();
            AEKey key = readKeyOrNull(buffer);
            if (key != null) {
                addedIds.add(syncId);
                addedKeys.add(key);
            }
        }
        if (clientSealedMirror.applyFrame(flags, removedIds, addedIds, addedKeys)) {
            rebuildClientSealedList();
            rebuildClientFilters();
        }
    }

    @OnlyIn(Dist.CLIENT)
    private void rebuildClientSealedList() {
        List<AEKey> combined = new ArrayList<>();
        int items = clientSealedMirror.project(combined, k -> k instanceof AEItemKey, k -> k instanceof AEFluidKey);
        sealedEntries = combined;
        sealedItemCount = items;
        sealedFluidCount = combined.size() - items;
    }

    // ==================== Client Filter & Status Helpers ====================

    private boolean isOnlineFlag() {
        return (statusFlags & FLAG_ONLINE) != 0;
    }

    private boolean isGraphEngineFlag() {
        return (statusFlags & FLAG_GRAPH_ENGINE) != 0;
    }

    private boolean isServerBridgeConfigFlag() {
        return (statusFlags & FLAG_SERVER_BRIDGE_CONFIG) != 0;
    }

    private boolean isAutoBridgeFlag() {
        return (statusFlags & FLAG_AUTO_BRIDGE) != 0;
    }

    private boolean isPassiveSeedFlag() {
        return (statusFlags & FLAG_PASSIVE_SEED) != 0;
    }

    private boolean isDynamicBridgeActiveFlag() {
        return (statusFlags & FLAG_DYNAMIC_BRIDGE_ACTIVE) != 0;
    }

    private boolean isElectedLeaderFlag() {
        return (statusFlags & FLAG_ELECTED_LEADER) != 0;
    }

    private boolean isPassiveLeaderFlag() {
        return (statusFlags & FLAG_PASSIVE_LEADER) != 0;
    }

    private boolean isBridgeStandbyFlag() {
        return isOnlineFlag() && isGraphEngineFlag() && isServerBridgeConfigFlag() && isAutoBridgeFlag() &&
                !isElectedLeaderFlag();
    }

    private boolean isPassiveStandbyFlag() {
        return isOnlineFlag() && isPassiveSeedFlag() && !isPassiveLeaderFlag();
    }

    private boolean hasActiveFeedback() {
        return feedbackKind != FeedbackKind.NONE && System.currentTimeMillis() < feedbackExpireMs;
    }

    private boolean hasBanner() {
        return hasActiveFeedback() || !isOnlineFlag() || !isGraphEngineFlag() || !isServerBridgeConfigFlag() ||
                isBridgeStandbyFlag() || isPassiveStandbyFlag();
    }

    private int currentTabY() {
        return hasBanner() ? TAB_Y_BANNER : TAB_Y_NORMAL;
    }

    private int currentWellY() {
        return currentTabY() + TAB_H;
    }

    private int currentWellBottom() {
        return activeTab == Tab.SEALED ? SEALED_WELL_BOTTOM : MISSING_WELL_BOTTOM;
    }

    private void onSearchQueryChanged(String value) {
        String next = value == null ? "" : value;
        if (!next.equals(searchQuery)) {
            searchQuery = next;
            sealedScrollRow = 0;
            missingScrollRow = 0;
            if (isRemote()) {
                rebuildClientFilters();
            }
        }
    }

    @OnlyIn(Dist.CLIENT)
    private void setClientFeedback(FeedbackKind kind, int argA, int argB, @Nullable AEKey key) {
        this.feedbackKind = kind;
        this.feedbackArgA = argA;
        this.feedbackArgB = argB;
        this.feedbackKey = key;
        this.feedbackExpireMs = System.currentTimeMillis() + FEEDBACK_DURATION_MS;
    }

    @OnlyIn(Dist.CLIENT)
    private void rebuildClientFilters() {
        String query = searchQuery.strip();

        List<AEKey> nextSealed = new ArrayList<>(sealedEntries.size());
        for (AEKey key : sealedEntries) {
            if (sealedFilter == SealedFilter.ITEMS && !(key instanceof AEItemKey)) continue;
            if (sealedFilter == SealedFilter.FLUIDS && !(key instanceof AEFluidKey)) continue;
            if (!matchesKeyQuery(key, query)) continue;
            nextSealed.add(key);
        }
        filteredSealed = nextSealed;

        List<MissingEntry> nextMissing = new ArrayList<>(missingEntries.size());
        for (MissingEntry entry : missingEntries) {
            if (missingFilter == MissingFilter.IN_ME_STOCK && entry.status() != MissingStatus.IN_ME_STOCK) continue;
            if (missingFilter == MissingFilter.CRAFTABLE && entry.status() != MissingStatus.CRAFTABLE) continue;
            if (missingFilter == MissingFilter.UNAVAILABLE && entry.status() != MissingStatus.UNAVAILABLE) continue;
            if (!matchesKeyQuery(entry.key(), query)) continue;
            nextMissing.add(entry);
        }
        filteredMissing = nextMissing;
        clampScrollOffsets();
    }

    @OnlyIn(Dist.CLIENT)
    private static boolean matchesKeyQuery(AEKey key, String query) {
        if (query.isEmpty()) return true;
        String displayName = key.getDisplayName().getString();
        if (UniversalSearch.contains(displayName, query)) {
            return true;
        }
        String regId = registryIdOf(key);
        return regId.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT));
    }

    private void clampScrollOffsets() {
        int visibleSealed = sealedVisibleRows();
        int totalSealedRows = (filteredSealed.size() + GRID_COLS - 1) / GRID_COLS;
        int maxSealedScroll = Math.max(0, totalSealedRows - visibleSealed);
        sealedScrollRow = Math.max(0, Math.min(sealedScrollRow, maxSealedScroll));

        int visibleMissing = missingVisibleRows();
        int maxMissingScroll = Math.max(0, filteredMissing.size() - visibleMissing);
        missingScrollRow = Math.max(0, Math.min(missingScrollRow, maxMissingScroll));
    }

    private int sealedVisibleRows() {
        int innerH = (SEALED_WELL_BOTTOM - currentWellY()) - 4;
        return Math.max(1, innerH / SLOT_SIZE);
    }

    private int missingVisibleRows() {
        int innerH = (MISSING_WELL_BOTTOM - currentWellY()) - 4;
        return Math.max(1, innerH / MISSING_ROW_H);
    }

    private static int statusOrder(MissingStatus status) {
        return switch (status) {
            case IN_ME_STOCK -> 0;
            case CRAFTABLE -> 1;
            case UNAVAILABLE -> 2;
        };
    }

    private static String registryIdOf(AEKey key) {
        if (key instanceof AEItemKey itemKey) {
            return BuiltInRegistries.ITEM.getKey(itemKey.getItem()).toString();
        }
        if (key instanceof AEFluidKey fluidKey) {
            return BuiltInRegistries.FLUID.getKey(fluidKey.getFluid()).toString();
        }
        return key.getId().toString();
    }

    private static boolean fluidStacksEqual(FluidStack a, FluidStack b) {
        if (a.isEmpty() && b.isEmpty()) return true;
        if (a.isEmpty() != b.isEmpty()) return false;
        return a.getAmount() == b.getAmount() && a.isFluidEqual(b);
    }

    private static MutableComponent tr(String suffix, Object... args) {
        return Component.translatable(PREFIX + suffix, args);
    }

    // ==================== Sub-Widgets ====================

    private final class IntakeSlotWidget extends SlotWidget {

        private IntakeSlotWidget(ItemStackTransfer transfer, int x, int y) {
            super(transfer, 0, x, y, true, true);
            setBackgroundTexture(GuiTextures.SLOT);
        }

        @Override
        protected Slot createSlot(IItemTransfer itemHandler, int index) {
            // LDLib's default WidgetSlotItemTransfer.getMaxStackSize(ItemStack) clears slot 0, simulates insertItem,
            // and restores the old stack via setStackInSlot, which would re-enter seal logic during a read-only query.
            return new WidgetSlotItemTransfer(itemHandler, index, 0, 0) {

                @Override
                public int getMaxStackSize(@NotNull ItemStack stack) {
                    return 1;
                }
            };
        }

        @Override
        public boolean canMergeSlot(ItemStack stack) {
            return !isRemote() && !stack.isEmpty() && super.canMergeSlot(stack) && machine.canSealFromGuiStack(stack);
        }

        @Override
        @OnlyIn(Dist.CLIENT)
        public void drawInBackground(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
            super.drawInBackground(graphics, mouseX, mouseY, partialTicks);
            if (intakeTransfer.getStackInSlot(0).isEmpty()) {
                Position pos = getPosition();
                // Subtle cyan inner border + miniature down-funnel cue when empty.
                DrawerHelper.drawBorder(graphics, pos.x + 1, pos.y + 1, 16, 16, 0x7038BDF8, 1);
                DrawerHelper.drawSolidRect(graphics, pos.x + 5, pos.y + 4, 8, 2, 0x80BAE6FD);
                DrawerHelper.drawSolidRect(graphics, pos.x + 6, pos.y + 6, 6, 2, 0x807DD3FC);
                DrawerHelper.drawSolidRect(graphics, pos.x + 8, pos.y + 8, 2, 4, 0x9038BDF8);
                DrawerHelper.drawSolidRect(graphics, pos.x + 7, pos.y + 12, 4, 1, 0x80BAE6FD);
            }
        }

        @Override
        @OnlyIn(Dist.CLIENT)
        public void drawInForeground(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
            if (isMouseOverElement(mouseX, mouseY) && intakeTransfer.getStackInSlot(0).isEmpty() &&
                    gui != null && gui.getModularUIGui() != null) {
                List<Component> tips = new ArrayList<>();
                tips.add(tr("intake.title").withStyle(ChatFormatting.AQUA));
                tips.add(tr("intake.item_hint").withStyle(ChatFormatting.GRAY));
                tips.add(tr("intake.fluid_hint").withStyle(ChatFormatting.GRAY));
                tips.add(tr("intake.dedup_hint").withStyle(ChatFormatting.GREEN));
                if (!partialFluid.isEmpty()) {
                    tips.add(tr("intake.partial_fluid", partialFluid.getDisplayName(), partialFluid.getAmount())
                            .withStyle(ChatFormatting.YELLOW));
                }
                gui.getModularUIGui().setHoverTooltip(tips, ItemStack.EMPTY, null, null);
                return;
            }
            super.drawInForeground(graphics, mouseX, mouseY, partialTicks);
        }
    }

    private final class SearchFieldWidget extends TextFieldWidget {

        private SearchFieldWidget(int x, int y, int w, int h) {
            super(x, y, w, h, () -> searchQuery, VirtualSupplyBrowserWidget.this::onSearchQueryChanged);
            setMaxStringLength(96);
            setBordered(false);
            setTextColor(0xFFFFFFFF);
            setBackground(RecipePatternUiTextures.INPUT_BACKGROUND);
            setHoverTooltips(tr("search.hint"));
        }

        @Override
        @OnlyIn(Dist.CLIENT)
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (button == 1 && isMouseOverElement(mouseX, mouseY)) {
                // Unfocus before setCurrentString("") so TextFieldWidgetMixin.gtlcore$protectTypedText does not skip
                // EditBox.setValue("") when right-clicking an already-focused search box.
                setFocus(false);
                setCurrentString("");
                onSearchQueryChanged("");
                setFocus(true);
                return true;
            }
            return super.mouseClicked(mouseX, mouseY, button);
        }

        @Override
        @OnlyIn(Dist.CLIENT)
        public void drawInBackground(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
            super.drawInBackground(graphics, mouseX, mouseY, partialTicks);
            if (searchQuery.isEmpty() && !isFocus()) {
                Position pos = getPosition();
                Font font = Minecraft.getInstance().font;
                String placeholder = font.plainSubstrByWidth(tr("search.placeholder").getString(), SEARCH_W - 6);
                graphics.drawString(font, placeholder, pos.x + 3, pos.y + 4, 0xFF8A8A8A, false);
            }
        }
    }

    private final class BrowserCanvas extends Widget implements IIngredientSlot {

        private BrowserCanvas() {
            super(new Position(0, 0), new Size(WIDTH, BODY_HEIGHT));
        }

        @Override
        public Object getXEIIngredientOverMouse(double mouseX, double mouseY) {
            if (!LDLib.isClient() || !LDLib.isJeiLoaded()) return null;
            return getClientXeiIngredient(mouseX, mouseY);
        }

        @OnlyIn(Dist.CLIENT)
        private Object getClientXeiIngredient(double mouseX, double mouseY) {
            Position origin = getPosition();
            int rx = (int) mouseX - origin.x;
            int ry = (int) mouseY - origin.y;

            if (activeTab == Tab.SEALED) {
                int idx = sealedIndexAt(rx, ry);
                if (idx >= 0 && idx < filteredSealed.size()) {
                    int localIdx = idx - sealedScrollRow * GRID_COLS;
                    int col = localIdx % GRID_COLS;
                    int row = localIdx / GRID_COLS;
                    int sx = origin.x + GRID_X + col * SLOT_SIZE;
                    int sy = origin.y + currentWellY() + 2 + row * SLOT_SIZE;
                    return JeiMissingIngredientBookmarks
                            .createClickableIngredient(filteredSealed.get(idx), new Rect2i(sx, sy, SLOT_SIZE, SLOT_SIZE))
                            .orElse(null);
                }
            } else {
                int idx = missingIndexAt(rx, ry);
                if (idx >= 0 && idx < filteredMissing.size()) {
                    int row = idx - missingScrollRow;
                    int sx = origin.x + GRID_X;
                    int sy = origin.y + currentWellY() + 2 + row * MISSING_ROW_H;
                    return JeiMissingIngredientBookmarks
                            .createClickableIngredient(filteredMissing.get(idx).key(),
                                    new Rect2i(sx, sy, MISSING_ROW_W, MISSING_ROW_H))
                            .orElse(null);
                }
            }
            return null;
        }

        // -------------------- Client Rendering --------------------

        @Override
        @OnlyIn(Dist.CLIENT)
        public void drawInBackground(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
            Position origin = getPosition();
            int ox = origin.x;
            int oy = origin.y;
            int rx = mouseX - ox;
            int ry = mouseY - oy;
            Font font = Minecraft.getInstance().font;

            drawHeader(graphics, font, ox, oy);
            drawTopButtons(graphics, font, ox, oy, rx, ry);
            if (hasBanner()) {
                drawBanner(graphics, font, ox, oy);
            }
            drawTabsAndFilters(graphics, font, ox, oy, rx, ry);
            drawWellAndContent(graphics, font, ox, oy, mouseX, mouseY, rx, ry);
            if (activeTab == Tab.MISSING) {
                drawBulkButtons(graphics, font, ox, oy, rx, ry);
            }
        }

        @OnlyIn(Dist.CLIENT)
        private void drawHeader(GuiGraphics graphics, Font font, int ox, int oy) {
            String title = Component.translatable("block.gtceu.virtual_ingredient_supply_machine").getString();
            String clipped = font.plainSubstrByWidth(title, COUNT_CHIP_X - 10);
            graphics.drawString(font, clipped, ox + 7, oy + 7, COL_TEXT_DARK, false);

            // Sealed count chip (∞ N)
            drawRecessedBox(graphics, ox + COUNT_CHIP_X, oy + HEADER_Y, COUNT_CHIP_W, HEADER_CHIP_H, 0xFFA6A6A6);
            String countText = "∞ " + sealedEntries.size();
            String clippedCount = font.plainSubstrByWidth(countText, COUNT_CHIP_W - 4);
            int cx = ox + COUNT_CHIP_X + Math.max(2, (COUNT_CHIP_W - font.width(clippedCount)) / 2);
            graphics.drawString(font, clippedCount, cx, oy + HEADER_Y + 2, 0xFF1F2937, false);

            // ME Online / Offline pill
            boolean online = isOnlineFlag();
            drawRecessedBox(graphics, ox + ME_PILL_X, oy + HEADER_Y, ME_PILL_W, HEADER_CHIP_H, 0xFF333333);
            int ledCol = online ? COL_GREEN : COL_RED;
            DrawerHelper.drawSolidRect(graphics, ox + ME_PILL_X + 3, oy + HEADER_Y + 3, 5, 5, ledCol);
            DrawerHelper.drawBorder(graphics, ox + ME_PILL_X + 3, oy + HEADER_Y + 3, 5, 5, 0xFF000000, 1);
            String statusText = tr(online ? "status.online" : "status.offline").getString();
            String clippedStatus = font.plainSubstrByWidth(statusText, ME_PILL_W - 11);
            graphics.drawString(font, clippedStatus, ox + ME_PILL_X + 10, oy + HEADER_Y + 2,
                    online ? 0xFFDCFCE7 : 0xFFFECACA, false);
        }

        @OnlyIn(Dist.CLIENT)
        private void drawTopButtons(GuiGraphics graphics, Font font, int ox, int oy, int rx, int ry) {
            // Search clear button (×)
            boolean clearHover = inRect(rx, ry, CLEAR_X, CLEAR_Y, CLEAR_W, CLEAR_H);
            boolean hasQuery = !searchQuery.isEmpty();
            drawBevelButton(graphics, ox + CLEAR_X, oy + CLEAR_Y, CLEAR_W, CLEAR_H,
                    hasQuery ? (clearHover ? 0xFFD8DCE6 : 0xFFC6C6C6) : 0xFFAFAFAF, false);
            int xw = font.width("×");
            graphics.drawString(font, "×", ox + CLEAR_X + (CLEAR_W - xw) / 2, oy + CLEAR_Y + 4,
                    hasQuery ? 0xFF2B2B2B : 0xFF707070, false);

            // Auto-bridge toggle button (ICraftingProvider)
            boolean bridgeLocked = !isGraphEngineFlag() || !isServerBridgeConfigFlag();
            boolean bridgeActive = isDynamicBridgeActiveFlag();
            boolean bridgeHover = inRect(rx, ry, BRIDGE_BTN_X, TOGGLE_BTN_Y, TOGGLE_BTN_SIZE, TOGGLE_BTN_SIZE);
            int bridgeBg = bridgeLocked ? 0xFFDFCFA0 : (bridgeActive ? 0xFFB5D8BD : (isAutoBridgeFlag() ? 0xFFC4CEC7 : 0xFFC6C6C6));
            if (bridgeHover) bridgeBg = brighten(bridgeBg);
            drawBevelButton(graphics, ox + BRIDGE_BTN_X, oy + TOGGLE_BTN_Y, TOGGLE_BTN_SIZE, TOGGLE_BTN_SIZE,
                    bridgeBg, false);
            drawBridgeGlyph(graphics, ox + BRIDGE_BTN_X, oy + TOGGLE_BTN_Y, bridgeLocked);
            int bridgeLed = bridgeLocked ? COL_AMBER : (bridgeActive ? COL_GREEN : 0xFF6B7280);
            DrawerHelper.drawSolidRect(graphics, ox + BRIDGE_BTN_X + 13, oy + TOGGLE_BTN_Y + 2, 3, 3, bridgeLed);

            // Passive auto-seed toggle button (default OFF)
            boolean passiveOn = isPassiveSeedFlag();
            boolean passiveActive = passiveOn && isOnlineFlag() && isPassiveLeaderFlag();
            boolean passiveHover = inRect(rx, ry, PASSIVE_BTN_X, TOGGLE_BTN_Y, TOGGLE_BTN_SIZE, TOGGLE_BTN_SIZE);
            int passiveBg = passiveActive ? 0xFFB0D6E8 : (passiveOn ? 0xFFBCCDD6 : 0xFFC6C6C6);
            if (passiveHover) passiveBg = brighten(passiveBg);
            drawBevelButton(graphics, ox + PASSIVE_BTN_X, oy + TOGGLE_BTN_Y, TOGGLE_BTN_SIZE, TOGGLE_BTN_SIZE,
                    passiveBg, false);
            drawAutoSeedGlyph(graphics, ox + PASSIVE_BTN_X, oy + TOGGLE_BTN_Y, passiveActive);
            int passiveLed = passiveActive ? COL_CYAN : (passiveOn ? 0xFF60A5FA : 0xFF6B7280);
            DrawerHelper.drawSolidRect(graphics, ox + PASSIVE_BTN_X + 13, oy + TOGGLE_BTN_Y + 2, 3, 3, passiveLed);
        }

        @OnlyIn(Dist.CLIENT)
        private void drawBridgeGlyph(GuiGraphics graphics, int x, int y, boolean locked) {
            // Left node + connector + right node
            DrawerHelper.drawSolidRect(graphics, x + 3, y + 4, 5, 5, 0xFF1F2937);
            DrawerHelper.drawSolidRect(graphics, x + 4, y + 5, 3, 3, 0xFF38BDF8);
            DrawerHelper.drawSolidRect(graphics, x + 8, y + 8, 2, 2, 0xFFFACC15);
            DrawerHelper.drawSolidRect(graphics, x + 10, y + 9, 5, 5, 0xFF1F2937);
            DrawerHelper.drawSolidRect(graphics, x + 11, y + 10, 3, 3, locked ? COL_AMBER : COL_GREEN);
            if (locked) {
                // Small lock slash cue
                DrawerHelper.drawSolidRect(graphics, x + 3, y + 12, 5, 3, 0xFFB45309);
                DrawerHelper.drawSolidRect(graphics, x + 4, y + 10, 3, 2, 0xFFFDE68A);
            }
        }

        @OnlyIn(Dist.CLIENT)
        private void drawAutoSeedGlyph(GuiGraphics graphics, int x, int y, boolean active) {
            int ring = active ? 0xFF0E7490 : 0xFF4B5563;
            int spark = active ? 0xFFFACC15 : 0xFF9CA3AF;
            DrawerHelper.drawSolidRect(graphics, x + 5, y + 3, 8, 2, ring);
            DrawerHelper.drawSolidRect(graphics, x + 12, y + 5, 2, 5, ring);
            DrawerHelper.drawSolidRect(graphics, x + 5, y + 13, 8, 2, ring);
            DrawerHelper.drawSolidRect(graphics, x + 4, y + 8, 2, 5, ring);
            DrawerHelper.drawSolidRect(graphics, x + 8, y + 6, 2, 6, spark);
            DrawerHelper.drawSolidRect(graphics, x + 6, y + 8, 6, 2, spark);
        }

        @OnlyIn(Dist.CLIENT)
        private void drawBanner(GuiGraphics graphics, Font font, int ox, int oy) {
            int bg;
            int border;
            int textCol;
            String text;

            if (hasActiveFeedback()) {
                switch (feedbackKind) {
                    case SEALED, ABSORBED -> {
                        bg = 0xFF1E3F28;
                        border = COL_GREEN;
                        textCol = 0xFFDCFCE7;
                    }
                    case CRAFT_QUEUED, FULFILLED -> {
                        bg = 0xFF1A3154;
                        border = COL_BLUE;
                        textCol = 0xFFDBEAFE;
                    }
                    case DESTROYED, INVALID -> {
                        bg = 0xFF431616;
                        border = COL_RED;
                        textCol = 0xFFFECACA;
                    }
                    default -> {
                        bg = 0xFF3E2D09;
                        border = 0xFFD99B1E;
                        textCol = 0xFFFFEA8A;
                    }
                }
                text = formatFeedbackMessage().getString();
            } else if (!isOnlineFlag()) {
                bg = 0xFF431616;
                border = COL_RED;
                textCol = 0xFFFECACA;
                text = tr("banner.offline").getString();
            } else if (!isGraphEngineFlag()) {
                bg = 0xFF3E2D09;
                border = 0xFFD99B1E;
                textCol = 0xFFFFEA8A;
                text = tr("banner.non_graph").getString();
            } else if (!isServerBridgeConfigFlag()) {
                bg = 0xFF3E2D09;
                border = 0xFFD99B1E;
                textCol = 0xFFFFEA8A;
                text = tr("banner.config_disabled").getString();
            } else {
                bg = 0xFF283241;
                border = 0xFF64748B;
                textCol = 0xFFE2E8F0;
                text = tr("banner.standby").getString();
            }

            int bx = ox + BANNER_X;
            int by = oy + BANNER_Y;
            DrawerHelper.drawSolidRect(graphics, bx, by, BANNER_W, BANNER_H, bg);
            DrawerHelper.drawBorder(graphics, bx, by, BANNER_W, BANNER_H, border, 1);
            String clipped = font.plainSubstrByWidth(text, BANNER_W - 6);
            graphics.drawString(font, clipped, bx + 3, by + 2, textCol, false);
        }

        @OnlyIn(Dist.CLIENT)
        private void drawTabsAndFilters(GuiGraphics graphics, Font font, int ox, int oy, int rx, int ry) {
            int tabY = currentTabY();

            // Tab 1: Sealed
            boolean sealedActive = activeTab == Tab.SEALED;
            boolean sealedHover = inRect(rx, ry, TAB_SEALED_X, tabY, TAB_SEALED_W, TAB_H);
            drawTab(graphics, ox + TAB_SEALED_X, oy + tabY, TAB_SEALED_W, TAB_H, sealedActive, sealedHover);
            String sealedLabel = tr("tab.sealed", sealedEntries.size()).getString();
            String sealedClip = font.plainSubstrByWidth(sealedLabel, TAB_SEALED_W - 6);
            graphics.drawString(font, sealedClip,
                    ox + TAB_SEALED_X + (TAB_SEALED_W - font.width(sealedClip)) / 2,
                    oy + tabY + 3, sealedActive ? COL_TEXT_WHITE : COL_TEXT_DARK, sealedActive);

            // Tab 2: Missing
            boolean missingActive = activeTab == Tab.MISSING;
            boolean missingHover = inRect(rx, ry, TAB_MISSING_X, tabY, TAB_MISSING_W, TAB_H);
            drawTab(graphics, ox + TAB_MISSING_X, oy + tabY, TAB_MISSING_W, TAB_H, missingActive, missingHover);
            String missingLabel = tr("tab.missing", missingEntries.size()).getString();
            String missingClip = font.plainSubstrByWidth(missingLabel, TAB_MISSING_W - 8);
            int missingTextCol = missingActive ? COL_TEXT_WHITE : COL_TEXT_DARK;
            graphics.drawString(font, missingClip,
                    ox + TAB_MISSING_X + (TAB_MISSING_W - font.width(missingClip)) / 2,
                    oy + tabY + 3, missingTextCol, missingActive);
            if (!missingEntries.isEmpty()) {
                int dotCol = missingGreenCount > 0 ? COL_GREEN : (missingBlueCount > 0 ? COL_BLUE : COL_GRAY);
                DrawerHelper.drawSolidRect(graphics, ox + TAB_MISSING_X + TAB_MISSING_W - 6, oy + tabY + 3, 3, 3,
                        dotCol);
            }

            // Right-aligned compact filter pills
            int fy = tabY + 1;
            if (activeTab == Tab.SEALED) {
                drawFilterChip(graphics, font, ox, oy, rx, ry, 143, fy, 15, tr("filter.all").getString(),
                        sealedFilter == SealedFilter.ALL, COL_TEXT_DARK);
                drawFilterChip(graphics, font, ox, oy, rx, ry, 159, fy, 15, tr("filter.item").getString(),
                        sealedFilter == SealedFilter.ITEMS, COL_TEXT_DARK);
                drawFilterChip(graphics, font, ox, oy, rx, ry, 175, fy, 14, tr("filter.fluid").getString(),
                        sealedFilter == SealedFilter.FLUIDS, 0xFF0E7490);
            } else {
                drawFilterChip(graphics, font, ox, oy, rx, ry, 142, fy, 11, tr("filter.all").getString(),
                        missingFilter == MissingFilter.ALL, COL_TEXT_DARK);
                drawFilterChip(graphics, font, ox, oy, rx, ry, 154, fy, 11, tr("filter.stock").getString(),
                        missingFilter == MissingFilter.IN_ME_STOCK, 0xFF166534);
                drawFilterChip(graphics, font, ox, oy, rx, ry, 166, fy, 11, tr("filter.craft").getString(),
                        missingFilter == MissingFilter.CRAFTABLE, 0xFF1D4ED8);
                drawFilterChip(graphics, font, ox, oy, rx, ry, 178, fy, 11, tr("filter.unavailable").getString(),
                        missingFilter == MissingFilter.UNAVAILABLE, 0xFF4B5563);
            }
        }

        @OnlyIn(Dist.CLIENT)
        private void drawFilterChip(GuiGraphics graphics, Font font, int ox, int oy, int rx, int ry,
                                    int x, int y, int w, String label, boolean active, int inactiveColor) {
            boolean hover = inRect(rx, ry, x, y, w, 11);
            int bg = active ? 0xFF4E6B87 : (hover ? 0xFFD0D0D0 : 0xFFB8B8B8);
            drawBevelButton(graphics, ox + x, oy + y, w, 11, bg, active);
            String clip = font.plainSubstrByWidth(label, w - 2);
            int tx = ox + x + Math.max(1, (w - font.width(clip)) / 2);
            graphics.drawString(font, clip, tx, oy + y + 2, active ? COL_TEXT_WHITE : inactiveColor, active);
        }

        @OnlyIn(Dist.CLIENT)
        private void drawWellAndContent(GuiGraphics graphics, Font font, int ox, int oy,
                                        int mouseX, int mouseY, int rx, int ry) {
            int wellY = currentWellY();
            int wellH = currentWellBottom() - wellY;

            // Main recessed well
            GuiTextures.BACKGROUND_INVERSE.draw(graphics, mouseX, mouseY, ox + WELL_X, oy + wellY, WELL_W, wellH);

            if (activeTab == Tab.SEALED) {
                drawSealedGrid(graphics, font, ox, oy, mouseX, mouseY, rx, ry, wellY, wellH);
            } else {
                drawMissingList(graphics, font, ox, oy, rx, ry, wellY, wellH);
            }
        }

        @OnlyIn(Dist.CLIENT)
        private void drawSealedGrid(GuiGraphics graphics, Font font, int ox, int oy,
                                    int mouseX, int mouseY, int rx, int ry, int wellY, int wellH) {
            int visibleRows = sealedVisibleRows();
            int startY = oy + wellY + 2;
            int totalRows = (filteredSealed.size() + GRID_COLS - 1) / GRID_COLS;
            int maxScroll = Math.max(0, totalRows - visibleRows);
            sealedScrollRow = Math.max(0, Math.min(sealedScrollRow, maxScroll));

            if (filteredSealed.isEmpty()) {
                String msg = tr(sealedEntries.isEmpty() ? "empty.sealed" : "empty.search").getString();
                String clip = font.plainSubstrByWidth(msg, WELL_W - 14);
                graphics.drawString(font, clip, ox + WELL_X + (WELL_W - font.width(clip)) / 2,
                        oy + wellY + wellH / 2 - 4, 0xFFD1D5DB, true);
            } else {
                for (int row = 0; row < visibleRows; row++) {
                    for (int col = 0; col < GRID_COLS; col++) {
                        int sx = ox + GRID_X + col * SLOT_SIZE;
                        int sy = startY + row * SLOT_SIZE;
                        int idx = (sealedScrollRow + row) * GRID_COLS + col;
                        AEKey key = idx < filteredSealed.size() ? filteredSealed.get(idx) : null;

                        if (key instanceof AEFluidKey fluidKey) {
                            GuiTextures.FLUID_SLOT.draw(graphics, mouseX, mouseY, sx, sy, SLOT_SIZE, SLOT_SIZE);
                            FluidStack fs = FluidStack.create(fluidKey.getFluid(), 1000L);
                            DrawerHelper.drawFluidForGui(graphics, fs, 1000L, sx + 1, sy + 1, 16, 16);
                            DrawerHelper.drawStringFixedCorner(graphics, "1B", sx + 17, sy + 17, 0xFFBEF4FF, true,
                                    0.5f);
                        } else if (key instanceof AEItemKey itemKey) {
                            GuiTextures.SLOT.draw(graphics, mouseX, mouseY, sx, sy, SLOT_SIZE, SLOT_SIZE);
                            DrawerHelper.drawItemStack(graphics, itemKey.toStack(1), sx + 1, sy + 1, -1, null);
                            DrawerHelper.drawStringFixedCorner(graphics, "∞", sx + 17, sy + 17, 0xFF7DF9FF, true, 0.5f);
                        } else {
                            GuiTextures.SLOT.draw(graphics, mouseX, mouseY, sx, sy, SLOT_SIZE, SLOT_SIZE);
                        }

                        if (key != null && inRect(rx, ry, GRID_X + col * SLOT_SIZE, wellY + 2 + row * SLOT_SIZE,
                                SLOT_SIZE, SLOT_SIZE)) {
                            DrawerHelper.drawGradientRect(graphics, sx + 1, sy + 1, 16, 16, 0x55FFFFFF, 0x55FFFFFF);
                        }
                    }
                }
            }

            drawScrollbar(graphics, ox + SCROLLBAR_X, startY, SCROLLBAR_W, visibleRows * SLOT_SIZE,
                    sealedScrollRow, maxScroll, visibleRows, Math.max(totalRows, visibleRows));
        }

        @OnlyIn(Dist.CLIENT)
        private void drawMissingList(GuiGraphics graphics, Font font, int ox, int oy,
                                     int rx, int ry, int wellY, int wellH) {
            int visibleRows = missingVisibleRows();
            int startY = oy + wellY + 2;
            int totalRows = filteredMissing.size();
            int maxScroll = Math.max(0, totalRows - visibleRows);
            missingScrollRow = Math.max(0, Math.min(missingScrollRow, maxScroll));

            if (filteredMissing.isEmpty()) {
                String msg;
                int col;
                if (!isOnlineFlag()) {
                    msg = tr("empty.offline").getString();
                    col = 0xFFFECACA;
                } else if (missingEntries.isEmpty()) {
                    msg = tr("empty.missing_clear").getString();
                    col = 0xFF86EFAC;
                } else {
                    msg = tr("empty.search").getString();
                    col = 0xFFD1D5DB;
                }
                String clip = font.plainSubstrByWidth(msg, WELL_W - 14);
                graphics.drawString(font, clip, ox + WELL_X + (WELL_W - font.width(clip)) / 2,
                        oy + wellY + wellH / 2 - 4, col, true);
            } else {
                boolean online = isOnlineFlag();
                for (int i = 0; i < visibleRows; i++) {
                    int idx = missingScrollRow + i;
                    if (idx >= filteredMissing.size()) break;
                    MissingEntry entry = filteredMissing.get(idx);
                    int rowLocalY = wellY + 2 + i * MISSING_ROW_H;
                    int rowX = ox + GRID_X;
                    int rowY = oy + rowLocalY;
                    boolean hover = inRect(rx, ry, GRID_X, rowLocalY, MISSING_ROW_W, MISSING_ROW_H);

                    int rowBg = hover ? 0xFF666E78 : (i % 2 == 0 ? 0xFF595959 : 0xFF515151);
                    DrawerHelper.drawSolidRect(graphics, rowX, rowY, MISSING_ROW_W, MISSING_ROW_H - 1, rowBg);
                    DrawerHelper.drawSolidRect(graphics, rowX, rowY + MISSING_ROW_H - 1, MISSING_ROW_W, 1, 0xFF3A3A3A);

                    // Left status stripe
                    int stripeCol = switch (entry.status()) {
                        case IN_ME_STOCK -> COL_GREEN;
                        case CRAFTABLE -> entry.crafting() ? COL_CYAN : COL_BLUE;
                        case UNAVAILABLE -> COL_GRAY;
                    };
                    DrawerHelper.drawSolidRect(graphics, rowX, rowY, 3, MISSING_ROW_H - 1, stripeCol);

                    // 16x16 icon
                    if (entry.key() instanceof AEItemKey itemKey) {
                        DrawerHelper.drawItemStack(graphics, itemKey.toStack(1), rowX + 4, rowY + 1, -1, null);
                    } else if (entry.key() instanceof AEFluidKey fluidKey) {
                        FluidStack fs = FluidStack.create(fluidKey.getFluid(), 1000L);
                        DrawerHelper.drawFluidForGui(graphics, fs, 1000L, rowX + 4, rowY + 1, 16, 16);
                    }

                    // Right action pill
                    int pillW = 34;
                    int pillX = rowX + MISSING_ROW_W - pillW - 2;
                    int pillY = rowY + 2;
                    int pillBg;
                    String pillText;
                    MissingRowMode rowMode = MissingRowMode.resolve(entry.status(), entry.crafting());
                    switch (rowMode) {
                        case ABSORB -> {
                            pillBg = online ? 0xFF237A3E : 0xFF4B5563;
                            pillText = tr("row.absorb").getString();
                        }
                        case CRAFTING -> {
                            pillBg = 0xFF0E7490;
                            pillText = tr("row.crafting").getString();
                        }
                        case CRAFT -> {
                            pillBg = online ? 0xFF2563EB : 0xFF4B5563;
                            pillText = tr("row.craft").getString();
                        }
                        case UNAVAILABLE -> {
                            pillBg = 0xFF525861;
                            pillText = tr("row.unavailable").getString();
                        }
                        default -> throw new IllegalStateException();
                    }
                    DrawerHelper.drawSolidRect(graphics, pillX, pillY, pillW, 13, pillBg);
                    DrawerHelper.drawBorder(graphics, pillX, pillY, pillW, 13, 0x60000000, 1);
                    String pillClip = font.plainSubstrByWidth(pillText, pillW - 2);
                    graphics.drawString(font, pillClip, pillX + (pillW - font.width(pillClip)) / 2, pillY + 3,
                            online || rowMode == MissingRowMode.CRAFTING ? COL_TEXT_WHITE : 0xFFD1D5DB, false);

                    // Compact source tag before action pill
                    String srcTag = switch (entry.source()) {
                        case PATTERN -> tr("source.pattern_short").getString();
                        case RECIPE_BUFFER -> tr("source.buffer_short").getString();
                        case BOTH -> tr("source.both_short").getString();
                    };
                    int srcW = Math.min(26, font.width(srcTag) + 4);
                    int srcX = pillX - srcW - 2;
                    int srcBg = entry.source() == MissingSource.PATTERN ? 0xFF3E444D : 0xFF4C2A6E;
                    DrawerHelper.drawSolidRect(graphics, srcX, rowY + 3, srcW, 11, srcBg);
                    String srcClip = font.plainSubstrByWidth(srcTag, srcW - 2);
                    graphics.drawString(font, srcClip, srcX + (srcW - font.width(srcClip)) / 2, rowY + 5,
                            entry.source() == MissingSource.PATTERN ? 0xFFCBD5E1 : 0xFFE9D5FF, false);

                    // Item / Fluid name
                    int nameX = rowX + 22;
                    int maxNameW = Math.max(16, srcX - nameX - 2);
                    String displayName = entry.key().getDisplayName().getString();
                    String nameClip = font.plainSubstrByWidth(displayName, maxNameW);
                    graphics.drawString(font, nameClip, nameX, rowY + 5,
                            online ? COL_TEXT_WHITE : COL_TEXT_MUTED, true);
                }
            }

            drawScrollbar(graphics, ox + SCROLLBAR_X, startY, SCROLLBAR_W, visibleRows * MISSING_ROW_H,
                    missingScrollRow, maxScroll, visibleRows, Math.max(totalRows, visibleRows));
        }

        @OnlyIn(Dist.CLIENT)
        private void drawBulkButtons(GuiGraphics graphics, Font font, int ox, int oy, int rx, int ry) {
            boolean online = isOnlineFlag();
            boolean canAbsorb = online && missingGreenCount > 0;
            boolean canFulfill = online && (missingGreenCount + missingBlueCount) > 0;

            boolean leftHover = inRect(rx, ry, BULK_LEFT_X, BULK_Y, BULK_W, BULK_H);
            int leftBg = canAbsorb ? (leftHover ? 0xFFC5E5CB : 0xFFB4D8BC) : 0xFFA4A4A4;
            drawBevelButton(graphics, ox + BULK_LEFT_X, oy + BULK_Y, BULK_W, BULK_H, leftBg, false);
            String leftLabel = tr("btn.absorb_all", missingGreenCount).getString();
            String leftClip = font.plainSubstrByWidth(leftLabel, BULK_W - 6);
            graphics.drawString(font, leftClip, ox + BULK_LEFT_X + (BULK_W - font.width(leftClip)) / 2,
                    oy + BULK_Y + 4, canAbsorb ? 0xFF143D1D : 0xFF666666, false);

            boolean rightHover = inRect(rx, ry, BULK_RIGHT_X, BULK_Y, BULK_W, BULK_H);
            int rightBg = canFulfill ? (rightHover ? 0xFFC8DCF5 : 0xFFB6CCE8) : 0xFFA4A4A4;
            drawBevelButton(graphics, ox + BULK_RIGHT_X, oy + BULK_Y, BULK_W, BULK_H, rightBg, false);
            int actionable = missingGreenCount + missingBlueCount;
            String rightLabel = activeCraftCount > 0 ? tr("btn.fulfill_all_active", actionable, activeCraftCount).getString() : tr("btn.fulfill_all", actionable).getString();
            String rightClip = font.plainSubstrByWidth(rightLabel, BULK_W - 6);
            graphics.drawString(font, rightClip, ox + BULK_RIGHT_X + (BULK_W - font.width(rightClip)) / 2,
                    oy + BULK_Y + 4, canFulfill ? 0xFF12305A : 0xFF666666, false);
        }

        @OnlyIn(Dist.CLIENT)
        private void drawScrollbar(GuiGraphics graphics, int x, int y, int w, int h,
                                   int scroll, int maxScroll, int visibleRows, int totalRows) {
            DrawerHelper.drawSolidRect(graphics, x, y, w, h, 0xFF3A3A3A);
            DrawerHelper.drawBorder(graphics, x, y, w, h, 0xFF242424, 1);
            if (maxScroll <= 0) {
                DrawerHelper.drawSolidRect(graphics, x + 1, y + 1, w - 2, Math.max(4, h - 2), 0xFF777777);
                return;
            }
            int trackH = Math.max(1, h - 2);
            int thumbH = Math.max(10, (int) ((long) trackH * visibleRows / Math.max(1, totalRows)));
            int thumbY = y + 1 + (int) ((long) (trackH - thumbH) * scroll / maxScroll);
            drawBevelButton(graphics, x + 1, thumbY, w - 2, thumbH, 0xFFC0C0C0, false);
        }

        // -------------------- Client Foreground Tooltips --------------------

        @Override
        @OnlyIn(Dist.CLIENT)
        public void drawInForeground(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
            if (gui == null || gui.getModularUIGui() == null) return;
            Position origin = getPosition();
            int rx = mouseX - origin.x;
            int ry = mouseY - origin.y;

            List<Component> tips = collectHoverTooltip(rx, ry);
            if (tips != null && !tips.isEmpty()) {
                gui.getModularUIGui().setHoverTooltip(tips, ItemStack.EMPTY, null, null);
            }
        }

        @OnlyIn(Dist.CLIENT)
        @Nullable
        private List<Component> collectHoverTooltip(int rx, int ry) {
            // Header badges
            if (inRect(rx, ry, COUNT_CHIP_X, HEADER_Y, COUNT_CHIP_W, HEADER_CHIP_H)) {
                List<Component> tips = new ArrayList<>();
                tips.add(tr("tooltip.capacity.title").withStyle(ChatFormatting.AQUA));
                tips.add(tr("tooltip.capacity.counts", sealedItemCount, sealedFluidCount).withStyle(ChatFormatting.GRAY));
                tips.add(tr("tooltip.capacity.preserve").withStyle(ChatFormatting.DARK_GRAY));
                if (!partialFluid.isEmpty()) {
                    tips.add(tr("intake.partial_fluid", partialFluid.getDisplayName(), partialFluid.getAmount())
                            .withStyle(ChatFormatting.YELLOW));
                }
                return tips;
            }
            if (inRect(rx, ry, ME_PILL_X, HEADER_Y, ME_PILL_W, HEADER_CHIP_H)) {
                List<Component> tips = new ArrayList<>();
                tips.add(tr(isOnlineFlag() ? "tooltip.me.online" : "tooltip.me.offline")
                        .withStyle(isOnlineFlag() ? ChatFormatting.GREEN : ChatFormatting.RED));
                if (isOnlineFlag()) {
                    if (isElectedLeaderFlag() || isPassiveLeaderFlag()) {
                        tips.add(tr("tooltip.me.leader").withStyle(ChatFormatting.AQUA));
                    } else if (isBridgeStandbyFlag() || isPassiveStandbyFlag()) {
                        tips.add(tr("tooltip.me.standby").withStyle(ChatFormatting.GRAY));
                    }
                }
                return tips;
            }

            // Clear search button
            if (inRect(rx, ry, CLEAR_X, CLEAR_Y, CLEAR_W, CLEAR_H)) {
                return List.of(tr("search.clear").withStyle(ChatFormatting.GRAY));
            }

            // Auto-bridge toggle
            if (inRect(rx, ry, BRIDGE_BTN_X, TOGGLE_BTN_Y, TOGGLE_BTN_SIZE, TOGGLE_BTN_SIZE)) {
                List<Component> tips = new ArrayList<>();
                if (!isGraphEngineFlag()) {
                    tips.add(tr("tooltip.bridge.locked_non_graph").withStyle(ChatFormatting.GOLD));
                    tips.add(tr("tooltip.bridge.non_graph_reason").withStyle(ChatFormatting.RED));
                    tips.add(tr("tooltip.bridge.non_graph_fallback").withStyle(ChatFormatting.YELLOW));
                } else if (!isServerBridgeConfigFlag()) {
                    tips.add(tr("tooltip.bridge.locked_config").withStyle(ChatFormatting.GOLD));
                    tips.add(tr("tooltip.bridge.non_graph_fallback").withStyle(ChatFormatting.YELLOW));
                } else {
                    tips.add(tr(isAutoBridgeFlag() ? "tooltip.bridge.title_on" : "tooltip.bridge.title_off")
                            .withStyle(isAutoBridgeFlag() ? ChatFormatting.GREEN : ChatFormatting.GRAY));
                    tips.add(tr("tooltip.bridge.desc").withStyle(ChatFormatting.AQUA));
                    tips.add(tr("tooltip.bridge.synergy").withStyle(ChatFormatting.LIGHT_PURPLE));
                    if (isBridgeStandbyFlag()) {
                        tips.add(tr("tooltip.me.standby").withStyle(ChatFormatting.YELLOW));
                    }
                    tips.add(tr("tooltip.click_toggle").withStyle(ChatFormatting.YELLOW));
                }
                return tips;
            }

            // Passive auto-seed toggle
            if (inRect(rx, ry, PASSIVE_BTN_X, TOGGLE_BTN_Y, TOGGLE_BTN_SIZE, TOGGLE_BTN_SIZE)) {
                List<Component> tips = new ArrayList<>();
                tips.add(tr(isPassiveSeedFlag() ? "tooltip.passive.title_on" : "tooltip.passive.title_off")
                        .withStyle(isPassiveSeedFlag() ? ChatFormatting.AQUA : ChatFormatting.GRAY));
                tips.add(tr("tooltip.passive.desc").withStyle(ChatFormatting.GRAY));
                tips.add(tr("tooltip.passive.warn").withStyle(ChatFormatting.GOLD));
                if (isPassiveStandbyFlag()) {
                    tips.add(tr("tooltip.me.standby").withStyle(ChatFormatting.YELLOW));
                }
                tips.add(tr("tooltip.click_toggle").withStyle(ChatFormatting.YELLOW));
                return tips;
            }

            // Banner tooltip
            if (hasBanner() && inRect(rx, ry, BANNER_X, BANNER_Y, BANNER_W, BANNER_H)) {
                if (hasActiveFeedback()) {
                    return List.of(formatFeedbackMessage().withStyle(ChatFormatting.WHITE));
                }
                if (!isOnlineFlag()) {
                    return List.of(tr("banner.offline").withStyle(ChatFormatting.RED),
                            tr("tooltip.me.offline_hint").withStyle(ChatFormatting.GRAY));
                }
                if (!isGraphEngineFlag()) {
                    return List.of(tr("tooltip.bridge.locked_non_graph").withStyle(ChatFormatting.GOLD),
                            tr("tooltip.bridge.non_graph_reason").withStyle(ChatFormatting.RED),
                            tr("tooltip.bridge.non_graph_fallback").withStyle(ChatFormatting.YELLOW));
                }
                if (!isServerBridgeConfigFlag()) {
                    return List.of(tr("tooltip.bridge.locked_config").withStyle(ChatFormatting.GOLD),
                            tr("tooltip.bridge.non_graph_fallback").withStyle(ChatFormatting.YELLOW));
                }
                return List.of(tr("banner.standby").withStyle(ChatFormatting.AQUA),
                        tr("tooltip.me.standby").withStyle(ChatFormatting.GRAY));
            }

            // Tab tooltips
            int tabY = currentTabY();
            if (inRect(rx, ry, TAB_MISSING_X, tabY, TAB_MISSING_W, TAB_H)) {
                return List.of(
                        tr("tab.missing", missingEntries.size()).withStyle(ChatFormatting.WHITE),
                        tr("tooltip.missing.summary", missingGreenCount, missingBlueCount, missingGrayCount)
                                .withStyle(ChatFormatting.GRAY));
            }

            // Content well tooltips
            if (activeTab == Tab.SEALED) {
                int idx = sealedIndexAt(rx, ry);
                if (idx >= 0 && idx < filteredSealed.size()) {
                    AEKey key = filteredSealed.get(idx);
                    List<Component> tips = new ArrayList<>();
                    tips.add(key.getDisplayName().copy().withStyle(ChatFormatting.AQUA));
                    tips.add(tr(key instanceof AEFluidKey ? "tooltip.sealed.fluid" : "tooltip.sealed.item")
                            .withStyle(ChatFormatting.GRAY));
                    tips.add(tr("tooltip.sealed.unlimited").withStyle(ChatFormatting.GREEN));
                    tips.add(tr("tooltip.sealed.non_refundable").withStyle(ChatFormatting.DARK_GRAY));
                    tips.add(tr("tooltip.sealed.destroy_hint").withStyle(ChatFormatting.RED));
                    tips.add(Component.literal(registryIdOf(key)).withStyle(ChatFormatting.DARK_GRAY));
                    return tips;
                }
            } else {
                int idx = missingIndexAt(rx, ry);
                if (idx >= 0 && idx < filteredMissing.size()) {
                    MissingEntry entry = filteredMissing.get(idx);
                    List<Component> tips = new ArrayList<>();
                    tips.add(entry.key().getDisplayName().copy().withStyle(ChatFormatting.WHITE));
                    tips.add(tr("tooltip.missing.source", sourceComponent(entry.source()))
                            .withStyle(ChatFormatting.LIGHT_PURPLE));
                    tips.add(tr(entry.key() instanceof AEFluidKey ? "tooltip.missing.cost_fluid" : "tooltip.missing.cost_item").withStyle(ChatFormatting.GRAY));
                    switch (MissingRowMode.resolve(entry.status(), entry.crafting())) {
                        case ABSORB -> {
                            tips.add(tr("tooltip.missing.status_stock").withStyle(ChatFormatting.GREEN));
                            if (entry.crafting()) {
                                tips.add(tr("tooltip.missing.crafting").withStyle(ChatFormatting.AQUA));
                            }
                            tips.add(tr("tooltip.missing.click_absorb").withStyle(ChatFormatting.YELLOW));
                        }
                        case CRAFTING -> tips.add(tr("tooltip.missing.crafting").withStyle(ChatFormatting.AQUA));
                        case CRAFT -> {
                            tips.add(tr("tooltip.missing.status_craftable").withStyle(ChatFormatting.BLUE));
                            tips.add(tr("tooltip.missing.click_craft").withStyle(ChatFormatting.YELLOW));
                        }
                        case UNAVAILABLE -> {
                            tips.add(tr("tooltip.missing.status_unavailable").withStyle(ChatFormatting.GRAY));
                            tips.add(tr("tooltip.missing.unavailable_hint").withStyle(ChatFormatting.GOLD));
                        }
                    }
                    tips.add(Component.literal(registryIdOf(entry.key())).withStyle(ChatFormatting.DARK_GRAY));
                    return tips;
                }

                // Bottom bulk buttons tooltips
                if (inRect(rx, ry, BULK_LEFT_X, BULK_Y, BULK_W, BULK_H)) {
                    return List.of(
                            tr("btn.absorb_all", missingGreenCount).withStyle(ChatFormatting.GREEN),
                            tr("tooltip.btn.absorb_all_desc").withStyle(ChatFormatting.GRAY));
                }
                if (inRect(rx, ry, BULK_RIGHT_X, BULK_Y, BULK_W, BULK_H)) {
                    List<Component> tips = new ArrayList<>();
                    tips.add(tr("btn.fulfill_all", missingGreenCount + missingBlueCount)
                            .withStyle(ChatFormatting.BLUE));
                    tips.add(tr("tooltip.btn.fulfill_all_desc", missingGreenCount, missingBlueCount)
                            .withStyle(ChatFormatting.GRAY));
                    if (activeCraftCount > 0) {
                        tips.add(tr("tooltip.btn.active_crafts", activeCraftCount).withStyle(ChatFormatting.AQUA));
                    }
                    return tips;
                }
            }
            return null;
        }

        // -------------------- Client Input Handling --------------------

        @Override
        @OnlyIn(Dist.CLIENT)
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            Position origin = getPosition();
            int rx = (int) mouseX - origin.x;
            int ry = (int) mouseY - origin.y;

            if (!inRect(rx, ry, 0, 0, WIDTH, BODY_HEIGHT)) {
                return false;
            }

            // Unfocus search box when clicking anywhere else on the browser canvas.
            if (!inRect(rx, ry, SEARCH_X, SEARCH_Y, SEARCH_W, SEARCH_H)) {
                searchField.setFocus(false);
            }

            // Clear search button
            if (button == 0 && inRect(rx, ry, CLEAR_X, CLEAR_Y, CLEAR_W, CLEAR_H)) {
                searchField.setFocus(false);
                searchField.setCurrentString("");
                onSearchQueryChanged("");
                return true;
            }

            // Toggle buttons
            if (button == 0 && inRect(rx, ry, BRIDGE_BTN_X, TOGGLE_BTN_Y, TOGGLE_BTN_SIZE, TOGGLE_BTN_SIZE)) {
                if (!isGraphEngineFlag() || !isServerBridgeConfigFlag()) {
                    setClientFeedback(FeedbackKind.LOCKED_NON_GRAPH, 0, 0, null);
                } else {
                    boolean next = !isAutoBridgeFlag();
                    sendAction(ACTION_TOGGLE_BRIDGE, buf -> buf.writeBoolean(next));
                }
                return true;
            }
            if (button == 0 && inRect(rx, ry, PASSIVE_BTN_X, TOGGLE_BTN_Y, TOGGLE_BTN_SIZE, TOGGLE_BTN_SIZE)) {
                boolean next = !isPassiveSeedFlag();
                sendAction(ACTION_TOGGLE_PASSIVE, buf -> buf.writeBoolean(next));
                return true;
            }

            // Tabs & filters
            int tabY = currentTabY();
            if (button == 0 && inRect(rx, ry, TAB_SEALED_X, tabY, TAB_SEALED_W, TAB_H)) {
                activeTab = Tab.SEALED;
                clampScrollOffsets();
                return true;
            }
            if (button == 0 && inRect(rx, ry, TAB_MISSING_X, tabY, TAB_MISSING_W, TAB_H)) {
                activeTab = Tab.MISSING;
                clampScrollOffsets();
                return true;
            }

            int fy = tabY + 1;
            if (button == 0 && ry >= fy && ry < fy + 11) {
                if (activeTab == Tab.SEALED) {
                    if (rx >= 143 && rx < 158) {
                        setSealedFilter(SealedFilter.ALL);
                        return true;
                    }
                    if (rx >= 159 && rx < 174) {
                        setSealedFilter(SealedFilter.ITEMS);
                        return true;
                    }
                    if (rx >= 175 && rx < 189) {
                        setSealedFilter(SealedFilter.FLUIDS);
                        return true;
                    }
                } else {
                    if (rx >= 142 && rx < 153) {
                        setMissingFilter(MissingFilter.ALL);
                        return true;
                    }
                    if (rx >= 154 && rx < 165) {
                        setMissingFilter(MissingFilter.IN_ME_STOCK);
                        return true;
                    }
                    if (rx >= 166 && rx < 177) {
                        setMissingFilter(MissingFilter.CRAFTABLE);
                        return true;
                    }
                    if (rx >= 178 && rx < 189) {
                        setMissingFilter(MissingFilter.UNAVAILABLE);
                        return true;
                    }
                }
            }

            // Scrollbar click/drag start
            int wellY = currentWellY();
            int wellBottom = currentWellBottom();
            if (button == 0 && inRect(rx, ry, SCROLLBAR_X, wellY + 2, SCROLLBAR_W, wellBottom - wellY - 4)) {
                draggingScrollbar = true;
                updateScrollFromMouseY(ry);
                return true;
            }

            // Sealed grid click (Shift + Right-Click destroys sealed entry)
            if (activeTab == Tab.SEALED) {
                int idx = sealedIndexAt(rx, ry);
                if (idx >= 0 && idx < filteredSealed.size() && button == 1) {
                    AEKey key = filteredSealed.get(idx);
                    if (Screen.hasShiftDown()) {
                        sendAction(ACTION_DESTROY_SEALED, buf -> writeBoundedKey(key, buf));
                    } else {
                        setClientFeedback(FeedbackKind.SHIFT_DESTROY_HINT, 0, 0, key);
                    }
                    return true;
                }
            } else {
                // Missing list row click
                if (button == 0) {
                    int idx = missingIndexAt(rx, ry);
                    if (idx >= 0 && idx < filteredMissing.size()) {
                        MissingEntry entry = filteredMissing.get(idx);
                        if (!isOnlineFlag()) {
                            return true;
                        }
                        switch (MissingRowMode.resolve(entry.status(), entry.crafting())) {
                            case ABSORB -> sendAction(ACTION_ABSORB_ONE, buf -> writeBoundedKey(entry.key(), buf));
                            case CRAFTING -> {}
                            case CRAFT -> sendAction(ACTION_CRAFT_ONE, buf -> writeBoundedKey(entry.key(), buf));
                            case UNAVAILABLE -> setClientFeedback(FeedbackKind.UNAVAILABLE_HINT, 0, 0, entry.key());
                        }
                        return true;
                    }

                    // Bottom bulk action buttons
                    if (inRect(rx, ry, BULK_LEFT_X, BULK_Y, BULK_W, BULK_H)) {
                        if (isOnlineFlag() && missingGreenCount > 0) {
                            sendAction(ACTION_ABSORB_ALL, buf -> {});
                        }
                        return true;
                    }
                    if (inRect(rx, ry, BULK_RIGHT_X, BULK_Y, BULK_W, BULK_H)) {
                        if (isOnlineFlag() && (missingGreenCount + missingBlueCount) > 0) {
                            sendAction(ACTION_FULFILL_ALL, buf -> {});
                        }
                        return true;
                    }
                }
            }

            return false;
        }

        @Override
        @OnlyIn(Dist.CLIENT)
        public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
            if (draggingScrollbar) {
                int ry = (int) mouseY - getPosition().y;
                updateScrollFromMouseY(ry);
                return true;
            }
            return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
        }

        @Override
        @OnlyIn(Dist.CLIENT)
        public boolean mouseReleased(double mouseX, double mouseY, int button) {
            if (draggingScrollbar) {
                draggingScrollbar = false;
                return true;
            }
            return super.mouseReleased(mouseX, mouseY, button);
        }

        @Override
        @OnlyIn(Dist.CLIENT)
        public boolean mouseWheelMove(double mouseX, double mouseY, double wheelDelta) {
            Position origin = getPosition();
            int rx = (int) mouseX - origin.x;
            int ry = (int) mouseY - origin.y;
            int wellY = currentWellY();
            int wellBottom = currentWellBottom();
            if (!inRect(rx, ry, WELL_X, wellY, WELL_W, wellBottom - wellY)) {
                return false;
            }
            int delta = wheelDelta > 0 ? -1 : 1;
            if (activeTab == Tab.SEALED) {
                sealedScrollRow += delta;
            } else {
                missingScrollRow += delta;
            }
            clampScrollOffsets();
            return true;
        }

        @OnlyIn(Dist.CLIENT)
        private void setSealedFilter(SealedFilter filter) {
            if (sealedFilter != filter) {
                sealedFilter = filter;
                sealedScrollRow = 0;
                rebuildClientFilters();
            }
        }

        @OnlyIn(Dist.CLIENT)
        private void setMissingFilter(MissingFilter filter) {
            if (missingFilter != filter) {
                missingFilter = filter;
                missingScrollRow = 0;
                rebuildClientFilters();
            }
        }

        @OnlyIn(Dist.CLIENT)
        private void updateScrollFromMouseY(int ry) {
            int trackTop = currentWellY() + 2;
            int trackH;
            int maxScroll;
            if (activeTab == Tab.SEALED) {
                int visible = sealedVisibleRows();
                trackH = Math.max(1, visible * SLOT_SIZE);
                int totalRows = (filteredSealed.size() + GRID_COLS - 1) / GRID_COLS;
                maxScroll = Math.max(0, totalRows - visible);
                double ratio = Math.max(0.0, Math.min(1.0, (double) (ry - trackTop) / trackH));
                sealedScrollRow = (int) Math.round(ratio * maxScroll);
            } else {
                int visible = missingVisibleRows();
                trackH = Math.max(1, visible * MISSING_ROW_H);
                maxScroll = Math.max(0, filteredMissing.size() - visible);
                double ratio = Math.max(0.0, Math.min(1.0, (double) (ry - trackTop) / trackH));
                missingScrollRow = (int) Math.round(ratio * maxScroll);
            }
            clampScrollOffsets();
        }

        private int sealedIndexAt(int rx, int ry) {
            int startY = currentWellY() + 2;
            int visibleRows = sealedVisibleRows();
            if (!inRect(rx, ry, GRID_X, startY, GRID_COLS * SLOT_SIZE, visibleRows * SLOT_SIZE)) {
                return -1;
            }
            int col = (rx - GRID_X) / SLOT_SIZE;
            int row = (ry - startY) / SLOT_SIZE;
            return (sealedScrollRow + row) * GRID_COLS + col;
        }

        private int missingIndexAt(int rx, int ry) {
            int startY = currentWellY() + 2;
            int visibleRows = missingVisibleRows();
            if (!inRect(rx, ry, GRID_X, startY, MISSING_ROW_W, visibleRows * MISSING_ROW_H)) {
                return -1;
            }
            int row = (ry - startY) / MISSING_ROW_H;
            return missingScrollRow + row;
        }

        @OnlyIn(Dist.CLIENT)
        private MutableComponent formatFeedbackMessage() {
            Component name = feedbackKey != null ? feedbackKey.getDisplayName() : Component.empty();
            return switch (feedbackKind) {
                case SEALED -> tr("feedback.sealed", name);
                case ALREADY_SEALED -> tr("feedback.already_sealed", name);
                case INSUFFICIENT_FLUID -> tr("feedback.insufficient_fluid");
                case INVALID -> tr("feedback.invalid");
                case DESTROYED -> tr("feedback.destroyed", name);
                case ABSORBED -> feedbackKey != null ? tr("feedback.absorbed_one", name) : tr("feedback.absorbed_many", feedbackArgA);
                case CRAFT_QUEUED -> tr("feedback.craft_one", name);
                case FULFILLED -> tr("feedback.fulfilled", feedbackArgA, feedbackArgB);
                case NONE_ACTIONABLE -> tr("feedback.none_actionable");
                case LOCKED_NON_GRAPH -> tr("feedback.locked_non_graph");
                case SHIFT_DESTROY_HINT -> tr("feedback.shift_destroy_hint");
                case UNAVAILABLE_HINT -> tr("feedback.unavailable_hint", name);
                case NONE -> Component.empty();
            };
        }

        private Component sourceComponent(MissingSource source) {
            return switch (source) {
                case PATTERN -> tr("source.pattern");
                case RECIPE_BUFFER -> tr("source.buffer");
                case BOTH -> tr("source.both");
            };
        }

        // -------------------- Crisp Pixel-Bevel Drawing Primitives --------------------

        @OnlyIn(Dist.CLIENT)
        private static void drawRecessedBox(GuiGraphics g, int x, int y, int w, int h, int bg) {
            DrawerHelper.drawSolidRect(g, x, y, w, h, bg);
            DrawerHelper.drawSolidRect(g, x, y, w, 1, 0xFF373737);
            DrawerHelper.drawSolidRect(g, x, y, 1, h, 0xFF373737);
            DrawerHelper.drawSolidRect(g, x, y + h - 1, w, 1, 0xFFFFFFFF);
            DrawerHelper.drawSolidRect(g, x + w - 1, y, 1, h, 0xFFFFFFFF);
        }

        @OnlyIn(Dist.CLIENT)
        private static void drawBevelButton(GuiGraphics g, int x, int y, int w, int h, int bg, boolean pressed) {
            DrawerHelper.drawSolidRect(g, x, y, w, h, bg);
            int topLeft = pressed ? 0xFF555555 : 0xFFFFFFFF;
            int botRight = pressed ? 0xFFFFFFFF : 0xFF555555;
            DrawerHelper.drawSolidRect(g, x, y, w, 1, topLeft);
            DrawerHelper.drawSolidRect(g, x, y, 1, h, topLeft);
            DrawerHelper.drawSolidRect(g, x, y + h - 1, w, 1, botRight);
            DrawerHelper.drawSolidRect(g, x + w - 1, y, 1, h, botRight);
        }

        @OnlyIn(Dist.CLIENT)
        private static void drawTab(GuiGraphics g, int x, int y, int w, int h, boolean active, boolean hover) {
            int bg = active ? 0xFF6B6B6B : (hover ? 0xFFB8B8B8 : 0xFFA2A2A2);
            DrawerHelper.drawSolidRect(g, x, y, w, h, bg);
            int topLeft = active ? 0xFF373737 : 0xFFD8D8D8;
            int rightCol = active ? 0xFFFFFFFF : 0xFF555555;
            DrawerHelper.drawSolidRect(g, x, y, w, 1, topLeft);
            DrawerHelper.drawSolidRect(g, x, y, 1, h, topLeft);
            DrawerHelper.drawSolidRect(g, x + w - 1, y, 1, h, rightCol);
            if (!active) {
                DrawerHelper.drawSolidRect(g, x, y + h - 1, w, 1, 0xFF373737);
            }
        }

        private static boolean inRect(int px, int py, int x, int y, int w, int h) {
            return px >= x && py >= y && px < x + w && py < y + h;
        }

        private static int brighten(int argb) {
            int a = argb & 0xFF000000;
            int r = Math.min(255, ((argb >>> 16) & 0xFF) + 16);
            int g = Math.min(255, ((argb >>> 8) & 0xFF) + 16);
            int b = Math.min(255, (argb & 0xFF) + 16);
            return a | (r << 16) | (g << 8) | b;
        }
    }
}
