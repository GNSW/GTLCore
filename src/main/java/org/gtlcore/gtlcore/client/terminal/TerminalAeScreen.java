package org.gtlcore.gtlcore.client.terminal;

import org.gtlcore.gtlcore.common.item.GtlTerminalConfig;
import org.gtlcore.gtlcore.integration.ae2.TerminalAeNetworkInfo;
import org.gtlcore.gtlcore.network.GtlTerminalHotbarPackets;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

final class TerminalAeScreen extends TerminalPanelScreen {

    private static final int ROWS = 9;
    private static final int TOP = 77;
    private static final int PITCH = 19;
    private static final int LEFT = 31;
    private static final int RIGHT = 457;
    private static final int CYAN = 0xFF76E4DC;
    private static final int INK = 0xB00F2232;

    private final GtlTerminalScreen home;
    private final List<Row> rows = new ArrayList<>();
    private List<GlobalPos> scanned = List.of();
    private boolean folded, scanning, dragging;
    private int scroll;
    private GlobalPos pairing;
    private boolean checking, invalid;

    TerminalAeScreen(GtlTerminalScreen home) {
        super("ae.title", "build_panel");
        this.home = home;
    }

    private GtlTerminalConfig config() {
        return GtlTerminalConfig.get(minecraft.player);
    }

    private boolean expanded() {
        return config().aeEnabled() && !folded;
    }

    private void scan() {
        if (!expanded() || scanning) return;
        scanning = true;
        GtlTerminalHotbarPackets.scanAe();
    }

    void receiveScan(List<GlobalPos> result) {
        if (!scanning) return;
        scanning = false;
        scanned = List.copyOf(result);
        rebuildWidgets();
    }

    void refreshState() {
        if (!config().aeEnabled()) {
            scanning = false;
            pairing = null;
            folded = false;
            scroll = 0;
            scanned = List.of();
        }
        rebuildWidgets();
    }

    void pair(GlobalPos pos) {
        pairing = pos;
        checking = true;
        invalid = false;
        minecraft.setScreen(this);
        if (!GtlTerminalHotbarPackets.requestAeInfo(pos, 0, 0)) receivePairing(pos, null);
    }

    void receivePairing(GlobalPos pos, @Nullable TerminalAeNetworkInfo info) {
        if (checking && pos.equals(pairing)) {
            checking = false;
            invalid = info == null;
            rebuildWidgets();
        }
    }

    private void closePairing() {
        pairing = null;
        checking = false;
        rebuildWidgets();
    }

    private void toggleMaster() {
        boolean next = !config().aeEnabled();
        GtlTerminalHotbarPackets.update("AeEnabled", next ? 1 : 0);
        folded = false;
        refreshState();
        if (next) scan();
    }

    private void toggleFold() {
        if (!config().aeEnabled()) return;
        folded = !folded;
        rebuildWidgets();
        if (!folded) scan();
    }

    private boolean canShare() {
        return config().ae() && config().sharedAePoint() != null;
    }

    private void toggleShare() {
        if (canShare()) GtlTerminalHotbarPackets.update("ShareAeEnabled", config().shareAeEnabled() ? 0 : 1);
    }

    static Component name(GtlTerminalConfig state, GlobalPos pos) {
        return state.aeDisplayName(pos);
    }

    @Override
    protected void init() {
        super.init();
        dragging = false;
        button(31, 22, 49, 19, tr("back"), this::onClose);
        if (pairing != null) {
            if (!invalid && !checking) {
                button(249, 182, 93, 22, tr("ae.confirm"), () -> {
                    GtlTerminalHotbarPackets.connectAe(pairing);
                    closePairing();
                });
            }
            button(146, 182, 93, 22, tr("ae.cancel"), this::closePairing);
            return;
        }
        control(LEFT, 46, 371, 25, tr("ae.current"), this::toggleFold, this::drawCurrent,
                () -> tr(!config().aeEnabled() ? "ae.master_off" : folded ? "ae.expand" : "ae.collapse"));
        control(402, 46, 55, 25, tr("ae.master"), this::toggleMaster,
                (g, x, y, hover) -> slider(g, x + 9, y + 4, config().aeEnabled(), true, hover),
                () -> tr("ae.master_hint"));
        if (!expanded()) return;
        button(319, 22, 65, 19, tr("ae.manual"), () -> GtlTerminalClient.beginPairing(this));
        button(392, 22, 65, 19, tr("ae.scan"), () -> {
            scroll = 0;
            scan();
            rebuildWidgets();
        });
        control(LEFT, 253, RIGHT - LEFT, 25, tr("ae.share"), this::toggleShare, this::drawShare,
                () -> tr(canShare() ? "ae.share_hint" : "ae.share_unavailable"));
        buildList();
    }

    private void buildList() {
        var state = config();
        var saved = state.savedAeNetworks();
        var nearby = scanned.stream().filter(p -> !saved.contains(p)).toList();
        rows.clear();
        rows.add(new Row(tr("ae.saved", saved.size()), null, true));
        if (saved.isEmpty()) rows.add(new Row(tr("ae.none_saved"), null, false));
        for (var pos : saved) rows.add(new Row(name(state, pos), pos, false));
        rows.add(new Row(tr("ae.discovered", nearby.size()), null, true));
        if (nearby.isEmpty()) rows.add(new Row(tr(scanning ? "ae.scanning" : "ae.empty"), null, false));
        for (var pos : nearby) rows.add(new Row(name(state, pos), pos, false));
        scroll = Mth.clamp(scroll, 0, maxScroll());
        for (int i = 0; i < ROWS && i + scroll < rows.size(); ++i) {
            Row row = rows.get(i + scroll);
            GlobalPos pos = row.pos();
            if (pos == null) continue;
            int top = TOP + PITCH * i;
            var coord = pos.pos().toShortString();
            control(342, top + 1, 30, 17, tr("ae.details_row", coord), () -> {
                scanning = false;
                minecraft.setScreen(new TerminalAeDetailScreen(this, pos));
            }, (g, x, y, hover) -> {
                if (hover) frame(g, x, y, 30, 17, true);
                for (int j = 0; j < 3; j++) g.fill(x + 8 + j * 6, y + 7, x + 11 + j * 6, y + 10, hover ? HIGHLIGHT : ACCENT);
            }, () -> tr("ae.details"));
            boolean connected = pos.equals(state.boundAE());
            Component text = tr(connected ? "ae.disconnect" : "ae.connect");
            control(378, top + 1, 65, 17, connected ? text : tr("ae.connect_row", coord), () -> {
                if (connected) GtlTerminalHotbarPackets.disconnectAe();
                else {
                    scroll = 0;
                    GtlTerminalHotbarPackets.connectAe(pos);
                }
            }, (g, x, y, hover) -> {
                frame(g, x, y, 65, 17, hover);
                center(g, text, x + 32, y + 5, 58, connected ? BRASS : hover ? HIGHLIGHT : TEXT);
            }, () -> Component.literal(pos.dimension().location() + "  " + coord));
        }
    }

    private int maxScroll() {
        return Math.max(0, rows.size() - ROWS);
    }

    private void scrollTo(int index) {
        int next = Mth.clamp(index, 0, maxScroll());
        if (next == scroll) return;
        scroll = next;
        rebuildWidgets();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (pairing != null || !expanded() || !inside(mouseX, mouseY, LEFT, TOP, RIGHT - LEFT, ROWS * PITCH)) {
            return super.mouseScrolled(mouseX, mouseY, delta);
        }
        scrollTo(scroll - (int) Math.signum(delta));
        return true;
    }

    private void scrollBar(double mouseY) {
        float fraction = (float) (mouseY - screenY(TOP)) / screenSize(ROWS * PITCH);
        scrollTo(Math.round(fraction * rows.size() - ROWS / 2f));
        dragging = true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && pairing == null && expanded() && maxScroll() > 0 && inside(mouseX, mouseY, 447, TOP, 12, ROWS * PITCH)) {
            scrollBar(mouseY);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        if (dragging && button == 0) {
            scrollBar(mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        dragging = false;
        return super.mouseReleased(x, y, button);
    }

    private void drawCurrent(GuiGraphics g, int x, int y, boolean hover) {
        var state = config();
        int color = state.aeEnabled() ? hover ? HIGHLIGHT : ACCENT : MUTED;
        if (hover && state.aeEnabled()) g.fill(x, y, x + 371, y + 25, 0x244C96AB);
        for (int i = 0; i < 4; ++i) {
            if (expanded()) g.fill(x + 10 + i, y + 11 + i, x + 18 - i, y + 12 + i, color);
            else g.fill(x + 12 + i, y + 8 + i, x + 13 + i, y + 16 - i, color);
        }
        drawText(g, tr("ae.current"), x + 26, y + 9, color);
        var bound = state.boundAE();
        Component value = !state.aeEnabled() ? tr("ae.disabled") : bound == null ? tr("ae.not_connected") : name(state, bound);
        center(g, value, 281, y + 9, 216, state.ae() ? BRASS : MUTED);
    }

    private void drawShare(GuiGraphics g, int x, int y, boolean hover) {
        boolean available = canShare();
        boolean on = available && config().shareAeEnabled();
        g.fill(x, y, RIGHT, y + 25, available && hover ? 0xB1244657 : INK);
        g.renderOutline(x, y, RIGHT - x, 25, hover && available ? ACCENT : LINE);
        drawText(g, tr("ae.share"), x + 12, y + 8, available ? TEXT : MUTED);
        center(g, tr(!available ? "ae.unavailable" : on ? "ae.enabled" : "ae.disabled"), 368, y + 8, 66, on ? CYAN : MUTED);
        slider(g, 411, y + 4, on, available, hover);
    }

    private static void slider(GuiGraphics g, int x, int y, boolean enabled, boolean available, boolean hover) {
        int border = !available ? LINE : hover ? HIGHLIGHT : enabled ? CYAN : MUTED;
        int fill = enabled ? 0xFF246C75 : 0xFF132938;
        g.fill(x + 3, y, x + 34, y + 16, border);
        g.fill(x + 1, y + 1, x + 36, y + 15, border);
        g.fill(x, y + 3, x + 37, y + 13, border);
        g.fill(x + 3, y + 1, x + 34, y + 15, fill);
        g.fill(x + 2, y + 2, x + 35, y + 14, fill);
        g.fill(x + 1, y + 3, x + 36, y + 13, fill);
        int thumb = x + (enabled ? 23 : 3);
        int ink = !available ? 0xFF516675 : enabled ? CYAN : TEXT;
        g.fill(thumb + 2, y + 3, thumb + 9, y + 13, ink);
        g.fill(thumb, y + 5, thumb + 11, y + 11, ink);
        g.fill(thumb + 1, y + 4, thumb + 10, y + 12, ink);
    }

    @Override
    protected void drawPanel(GuiGraphics g) {
        drawText(g, title, 95, 28, HIGHLIGHT);
        if (pairing != null) {
            g.fill(105, 88, 383, 217, 0xED102639);
            g.renderOutline(105, 88, 278, 129, LINE);
            center(g, tr("ae.manual"), 244, 103, 240, BRASS);
            center(g, name(config(), pairing), 244, 126, 244, TEXT);
            center(g, Component.literal(pairing.dimension().location().toString()), 244, 141, 244, MUTED);
            center(g, tr(checking ? "ae.detail.loading" : invalid ? "ae.connect_failed" : "ae.question"), 244, 161, 254, ACCENT);
            return;
        }
        g.fill(LEFT, 46, RIGHT, 71, INK);
        g.renderOutline(LEFT, 46, RIGHT - LEFT, 25, LINE);
        if (!expanded()) return;
        var active = config().boundAE();
        g.fill(LEFT, TOP, 447, TOP + PITCH * ROWS, 0x86102131);
        for (int i = 0; i < ROWS && i + scroll < rows.size(); ++i) {
            Row row = rows.get(i + scroll);
            int y = TOP + i * PITCH;
            if (row.header()) {
                g.fill(LEFT, y, 447, y + PITCH - 1, 0xA4244759);
                drawText(g, row.label(), 43, y + 5, ACCENT);
                if (i + scroll != 0) center(g, tr("ae.range"), 372, y + 5, 132, MUTED);
            } else if (row.pos() == null) {
                center(g, row.label(), 240, y + 5, 380, MUTED);
            } else {
                boolean selected = row.pos().equals(active);
                if (selected) {
                    g.fill(LEFT, y, 447, y + PITCH - 1, 0x50266770);
                    g.fill(LEFT, y, LEFT + 3, y + PITCH - 1, CYAN);
                }
                g.fill(43, y + 7, 48, y + 12, selected ? CYAN : LINE);
                drawText(g, Component.literal(font.plainSubstrByWidth(row.label().getString(), 172)), 55, y + 5, selected ? BRASS : TEXT);
                center(g, Component.literal(row.pos().dimension().location().toString()), 282, y + 5, 100, MUTED);
                g.fill(LEFT + 8, y + PITCH - 1, 445, y + PITCH, LINE);
            }
        }
        if (maxScroll() > 0) {
            int track = PITCH * ROWS;
            int thumb = Math.max(8, track * ROWS / rows.size());
            int top = TOP + scroll * (track - thumb) / maxScroll();
            g.fill(451, TOP, 455, TOP + track, LINE);
            g.fill(451, top, 455, top + thumb, ACCENT);
        }
    }

    @Override
    public void onClose() {
        if (pairing != null) closePairing();
        else minecraft.setScreen(home);
    }

    void forget(GlobalPos pos) {
        GtlTerminalHotbarPackets.forgetAe(pos);
        scroll = 0;
        scanned = List.of();
        open();
    }

    void open() {
        Minecraft.getInstance().setScreen(this);
        scan();
    }

    private record Row(Component label, GlobalPos pos, boolean header) {}
}
