package org.gtlcore.gtlcore.client.terminal;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.client.renderer.BlockHighlightHandler;
import org.gtlcore.gtlcore.common.item.GtlTerminalConfig;
import org.gtlcore.gtlcore.integration.ae2.TerminalAeNetworkInfo;
import org.gtlcore.gtlcore.integration.ae2.TerminalAeNetworkInfo.Hatch;
import org.gtlcore.gtlcore.network.GtlTerminalHotbarPackets;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.text.NumberFormat;
import java.util.Arrays;
import java.util.Locale;

@Mod.EventBusSubscriber(modid = GTLCore.MOD_ID, value = Dist.CLIENT)
public final class TerminalAeDetailScreen extends TerminalPanelScreen {

    private static final String LOCATE = "gtlcore_ae_locate";
    private static final int COLUMNS = 3;
    private static final int VISIBLE_ROWS = 4;
    private static final int VISIBLE_HATCHES = COLUMNS * VISIBLE_ROWS;
    private static final int GRID_Y = 87;
    private static final int GRID_HEIGHT = 180;
    private static final long HIGHLIGHT_MS = 15_000L;
    private static int nextRequestId;

    private final TerminalAeScreen parent;
    private final GlobalPos pos;
    private final NumberFormat numbers = NumberFormat.getNumberInstance(Locale.ROOT);
    private @Nullable TerminalAeNetworkInfo info;
    private int requestId;
    private boolean fetching;
    private boolean hatches;
    private int firstRow;
    private final AbstractButton[] cells = new AbstractButton[VISIBLE_HATCHES];
    private final HatchView[] views = new HatchView[TerminalAeNetworkInfo.PAGE_SIZE];
    private AbstractButton up, down;
    private Component range = Component.empty();
    private EditBox remark;
    private AbstractButton forgetButton;
    private String draft;

    TerminalAeDetailScreen(TerminalAeScreen parent, GlobalPos pos) {
        super("ae.details", "build_panel");
        this.parent = parent;
        this.pos = pos;
        numbers.setMaximumFractionDigits(1);
    }

    void receiveInfo(GlobalPos replyPos, int replyId, @Nullable TerminalAeNetworkInfo reply) {
        if (replyId != requestId || !pos.equals(replyPos)) return;
        info = reply;
        fetching = false;
        Arrays.fill(views, null);
        if (hatches) {
            firstRow = Math.min(firstRow, maxFirstRow());
            updateHatches();
        }
    }

    private GtlTerminalConfig config() {
        return GtlTerminalConfig.get(minecraft.player);
    }

    private Component name() {
        return TerminalAeScreen.name(config(), pos);
    }

    @Override
    protected void init() {
        super.init();
        button(30, 26, 54, 20, tr("back"), this::onClose);
        if (requestId == 0) refresh();
        if (hatches) {
            initHatches();
        } else {
            var forget = tr("ae.detail.forget");
            forgetButton = control(273, 26, 94, 20, forget, () -> parent.forget(pos), (g, x, y, hover) -> {
                frame(g, x, y, 94, 20, hover);
                center(g, forget, x + 47, y + 6, 88, hover ? 0xFFFFB6A1 : BRASS);
            }, () -> tr("ae.detail.forget_hint"));
            refreshState();
            button(374, 26, 80, 20, tr("ae.scan"), this::refresh);
            control(248, 112, 205, 39, tr("ae.detail.address"), () -> locateInChat(pos),
                    (g, x, y, hover) -> {
                        g.fill(x, y, x + 205, y + 39, hover ? 0x456CA9C0 : 0x30122536);
                        g.renderOutline(x, y, 205, 39, hover ? HIGHLIGHT : LINE);
                        drawText(g, tr("ae.detail.address"), x + 9, y + 6, ACCENT);
                        center(g, Component.literal(pos.pos().toShortString()), x + 50, y + 22, 85, HIGHLIGHT);
                        center(g, Component.literal(pos.dimension().location().toString()), x + 148, y + 22, 101, MUTED);
                    }, () -> tr("ae.detail.locate_hint"));
            remark = addRenderableWidget(new EditBox(font, screenX(140), screenY(161),
                    screenSize(242), screenSize(20), tr("ae.detail.remark")));
            remark.setMaxLength(GtlTerminalConfig.MAX_AE_NAME);
            remark.setValue(draft == null ? config().aeName(pos) : draft);
            remark.setResponder(value -> draft = value);
            button(392, 161, 61, 20, tr("ae.detail.save"), this::saveRemark);
            control(35, 235, 418, 29, tr("ae.detail.hatches"), () -> setHatches(true),
                    (g, x, y, hover) -> {
                        frame(g, x, y, 418, 29, hover);
                        drawText(g, tr("ae.detail.hatches"), x + 9, y + 10, hover ? HIGHLIGHT : TEXT);
                        var current = info;
                        String count = current == null ? "—" : Integer.toString(current.totalHatches());
                        center(g, Component.literal(count + "  ›"), x + 370, y + 10, 85, ACCENT);
                    }, null);
        }
    }

    void refreshState() {
        // Saving a remark can add a nearby network. Preserve the input caret on unrelated replies.
        if (!hatches && forgetButton != null) {
            forgetButton.visible = config().savedAeNetworks().contains(pos);
            forgetButton.active = forgetButton.visible;
        }
    }

    private void refresh() {
        if (fetching && info == null) return;
        // Zero is reserved for manual pairing. Ignore replies from earlier refreshes and screens.
        nextRequestId = nextRequestId == Integer.MAX_VALUE ? 1 : nextRequestId + 1;
        requestId = nextRequestId;
        info = null;
        firstRow = 0;
        fetching = GtlTerminalHotbarPackets.requestAeInfo(pos, requestId, 0);
    }

    private void saveRemark() {
        if (remark == null) return;
        String newName = remark.getValue().strip();
        GtlTerminalHotbarPackets.renameAe(pos, newName);
        remark.setValue(newName);
    }

    @Override
    public void tick() {
        super.tick();
        if (!hatches && remark != null) remark.tick();
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (!hatches && remark != null && remark.isFocused() &&
                (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
            saveRemark();
            return true;
        }
        if (hatches && (key == GLFW.GLFW_KEY_PAGE_UP || key == GLFW.GLFW_KEY_PAGE_DOWN)) {
            moveRows(key == GLFW.GLFW_KEY_PAGE_UP ? -VISIBLE_ROWS : VISIBLE_ROWS);
            return true;
        }
        if (hatches && (key == GLFW.GLFW_KEY_HOME || key == GLFW.GLFW_KEY_END)) {
            scrollTo(key == GLFW.GLFW_KEY_HOME ? 0 : maxFirstRow());
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    protected void drawPanel(GuiGraphics g) {
        drawText(g, tr(hatches ? "ae.detail.hatches" : "ae.details"), 99, 32, HIGHLIGHT);
        g.fill(30, 50, 455, 51, LINE);
        g.pose().pushPose();
        g.pose().translate(244, 59, 0);
        g.pose().scale(1.4f, 1.4f, 1);
        center(g, name(), 0, 0, 277, HIGHLIGHT);
        g.pose().popPose();
        if (hatches) {
            if (fetching && !cells[0].visible) center(g, tr("ae.detail.loading"), 244, 157, 380, MUTED);
            else if (info == null) center(g, tr("ae.detail.unavailable"), 244, 157, 380, MUTED);
            else if (info.totalHatches() == 0) center(g, tr("ae.detail.empty"), 244, 157, 380, MUTED);
            if (maxFirstRow() > 0) center(g, range, 244, 274, 390, MUTED);
            return;
        }

        boolean connected = config().ae() && pos.equals(config().boundAE());
        center(g, tr(connected ? "ae.detail.connected" : "ae.detail.disconnected"), 244, 82, 395,
                connected ? BRASS : MUTED);

        card(g, 35, 112, 205, 39);
        drawText(g, tr("ae.detail.channels"), 44, 118, ACCENT);
        String channels = info != null ? numbers.format(info.channels()) : "—";
        drawText(g, Component.literal(channels), 44, 134, TEXT);
        drawText(g, tr("ae.detail.remark"), 44, 167, ACCENT);

        card(g, 35, 192, 418, 35);
        drawText(g, tr("ae.detail.energy"), 44, 205, ACCENT);
        Component energy;
        if (info == null && fetching) energy = tr("ae.detail.loading");
        else if (info == null) energy = tr("ae.detail.unavailable");
        else if (info.creative()) energy = tr("ae.detail.infinite");
        else energy = Component.literal(numbers.format(info.stored()) + " / " + numbers.format(info.capacity()) + " AE");
        center(g, energy, 338, 205, 210, info == null ? MUTED : TEXT);
    }

    private static void card(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, 0x30122536);
        g.renderOutline(x, y, w, h, LINE);
    }

    private void setHatches(boolean next) {
        hatches = next;
        if (next) firstRow = 0;
        rebuildWidgets();
    }

    private int maxFirstRow() {
        return info == null ? 0 : Math.max(0, (info.totalHatches() - 1) / COLUMNS + 1 - VISIBLE_ROWS);
    }

    private void moveRows(int delta) {
        scrollTo(Math.max(0, Math.min(firstRow + delta, maxFirstRow())));
    }

    private void scrollTo(int next) {
        if (next != firstRow) {
            firstRow = next;
            updateHatches();
        }
    }

    private void initHatches() {
        for (int i = 0; i < cells.length; ++i) {
            int slot = i;
            int x = 35 + (i % COLUMNS) * 140;
            int y = GRID_Y + (i / COLUMNS) * 45;
            cells[i] = control(x, y, 134, 39, Component.empty(), () -> locateInChat(view(slot).pos()), (g, left, top, hover) -> {
                var view = view(slot);
                frame(g, left, top, 134, 39, hover);
                g.renderItem(view.icon(), left + 6, top + 11);
                center(g, view.coords(), left + 79, top + 8, 101, hover ? HIGHLIGHT : TEXT);
                center(g, view.dimension(), left + 79, top + 23, 101, MUTED);
            }, () -> Component.empty().append(view(slot).icon().getHoverName()).append("\n").append(tr("ae.detail.locate_hint")));
        }
        up = button(399, 26, 25, 20, Component.literal("↑"), () -> moveRows(-1));
        down = button(429, 26, 25, 20, Component.literal("↓"), () -> moveRows(1));
        updateHatches();
    }

    private void updateHatches() {
        int first = firstRow * COLUMNS;
        int total = info == null ? 0 : info.totalHatches();
        int end = first + Math.min(VISIBLE_HATCHES, total - first);
        up.visible = down.visible = total > VISIBLE_HATCHES;
        up.active = firstRow > 0;
        down.active = firstRow < maxFirstRow();
        range = Component.literal((first + 1) + "–" + end + " / " + total);
        boolean loaded = false;
        if (total > 0) {
            int start = info.offset();
            int limit = start + info.hatches().size();
            loaded = first >= start && end <= limit;
            // Fetch ahead in the direction of travel, keeping two screens behind for reversals.
            boolean before = start > 0 && first - start < VISIBLE_HATCHES;
            boolean after = limit < total && limit - end < VISIBLE_HATCHES;
            if (!fetching && (before || after)) {
                int offset = before ? end - (TerminalAeNetworkInfo.PAGE_SIZE - 2 * VISIBLE_HATCHES) : first - 2 * VISIBLE_HATCHES;
                fetching = GtlTerminalHotbarPackets.requestAeInfo(pos, requestId, Math.max(0, offset));
                if (!fetching) {
                    receiveInfo(pos, requestId, null);
                    return;
                }
            }
        }
        for (int i = 0; i < cells.length; ++i) {
            var cell = cells[i];
            cell.active = cell.visible = loaded && i < end - first;
            if (cell.visible) cell.setMessage(view(i).coords());
        }
    }

    private HatchView view(int slot) {
        int index = firstRow * COLUMNS + slot - info.offset();
        if (views[index] == null) views[index] = new HatchView(info.hatches().get(index));
        return views[index];
    }

    private record HatchView(GlobalPos pos, ItemStack icon, Component coords, Component dimension) {

        HatchView(Hatch hatch) {
            this(hatch.pos(), new ItemStack(hatch.block()), Component.literal(hatch.pos().pos().toShortString()),
                    Component.literal(hatch.pos().dimension().location().toString()));
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (hatches && inside(mouseX, mouseY, 35, GRID_Y, 418, GRID_HEIGHT) && delta != 0) {
            moveRows(delta > 0 ? -1 : 1);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public void onClose() {
        if (hatches) setHatches(false);
        else minecraft.setScreen(parent);
    }

    private void locateInChat(GlobalPos target) {
        BlockPos block = target.pos();
        String dim = target.dimension().location().toString();
        String command = "/" + LOCATE + " " + dim + " " + block.getX() + " " + block.getY() + " " + block.getZ();
        Component coordinates = Component.literal(block.toShortString()).withStyle(style -> style
                .withColor(ChatFormatting.AQUA)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, tr("ae.detail.locate_hint"))));
        minecraft.gui.getChat().addMessage(tr("ae.detail.located", dim, coordinates));
        mark(target);
    }

    private static boolean mark(GlobalPos target) {
        var mc = Minecraft.getInstance();
        if (mc.level == null) return false;
        if (!mc.level.dimension().equals(target.dimension())) {
            mc.gui.getChat().addMessage(tr("ae.detail.other_dimension", target.dimension().location().toString()));
            return false;
        }
        BlockHighlightHandler.highlight(target.pos(), target.dimension(), System.currentTimeMillis() + HIGHLIGHT_MS);
        return true;
    }

    @SubscribeEvent
    public static void registerLocateCommand(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal(LOCATE)
                .then(Commands.argument("dimension", ResourceLocationArgument.id())
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                        .then(Commands.argument("z", IntegerArgumentType.integer()).executes(ctx -> {
                                            var dimension = ResourceKey.create(Registries.DIMENSION,
                                                    ResourceLocationArgument.getId(ctx, "dimension"));
                                            var block = new BlockPos(IntegerArgumentType.getInteger(ctx, "x"),
                                                    IntegerArgumentType.getInteger(ctx, "y"),
                                                    IntegerArgumentType.getInteger(ctx, "z"));
                                            return mark(GlobalPos.of(dimension, block)) ? 1 : 0;
                                        }))))));
    }
}
