package org.gtlcore.gtlcore.client.terminal;

import org.gtlcore.gtlcore.common.item.GtlTerminalConfig;
import org.gtlcore.gtlcore.network.GtlTerminalHotbarPackets;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

final class TerminalShortcutScreen extends TerminalPanelScreen {

    private static final int PAGE_SIZE = 5;
    private final GtlTerminalScreen home;
    private final int slot;
    private int page;

    TerminalShortcutScreen(GtlTerminalScreen home, int slot) {
        super("quick", "build_panel");
        this.home = home;
        this.slot = slot;
    }

    @Override
    protected void init() {
        super.init();
        button(31, 25, 50, 20, tr("back"), this::onClose);
        var apps = TerminalApps.all();
        if (apps.size() > PAGE_SIZE) {
            button(398, 25, 24, 20, Component.literal("<"), () -> changePage(-1)).active = page > 0;
            button(428, 25, 24, 20, Component.literal(">"), () -> changePage(1)).active = (page + 1) * PAGE_SIZE < apps.size();
        }
        for (int i = 0; i < PAGE_SIZE && page * PAGE_SIZE + i < apps.size(); ++i) {
            var app = apps.get(page * PAGE_SIZE + i);
            control(34, 61 + i * 35, 420, 31, app.label(), () -> assign(app.id()), (g, x, y, hover) -> {
                int current = GtlTerminalConfig.get(minecraft.player).slotOf(app.id());
                frame(g, x, y, 420, 31, hover || current == slot);
                app.draw(g, x + 9, y + 2, 27, hover);
                center(g, app.label(), x + 124, y + 12, 160, hover ? HIGHLIGHT : TEXT);
                Component action = current < 0 ? tr("quick.set") : current == slot ? tr("quick.activate") :
                        tr("quick.move", current + 1);
                center(g, action, x + 322, y + 12, 176, current == slot ? BRASS : ACCENT);
            }, app::hint);
        }
        button(169, 248, 150, 23, tr("quick.clear"), () -> assign(""));
    }

    private void changePage(int delta) {
        page += delta;
        rebuildWidgets();
    }

    private void assign(String id) {
        GtlTerminalHotbarPackets.assignShortcut(slot, id);
        onClose();
    }

    @Override
    protected void drawPanel(GuiGraphics g) {
        center(g, tr("quick.slot", slot + 1), 244, 31, 280, HIGHLIGHT);
        g.fill(31, 51, 457, 52, LINE);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(home);
    }
}
