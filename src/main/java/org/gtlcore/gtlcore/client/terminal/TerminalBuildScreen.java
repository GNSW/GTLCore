package org.gtlcore.gtlcore.client.terminal;

import org.gtlcore.gtlcore.api.gui.BlockMapSelectorWidget;
import org.gtlcore.gtlcore.common.block.BlockMap;
import org.gtlcore.gtlcore.common.item.GtlTerminalConfig;
import org.gtlcore.gtlcore.common.item.TerminalShortcuts;
import org.gtlcore.gtlcore.network.GtlTerminalHotbarPackets;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

import org.lwjgl.glfw.GLFW;

import java.util.function.Predicate;

final class TerminalBuildScreen extends TerminalPanelScreen {

    private static final String[] TYPES = { "coil", "sc", "sepm", "cal" };
    private static final int PAGE_SIZE = 24;
    private static final int WARN = 0xFFFFB6A1;
    private final Screen home;
    private String type = TYPES[0];
    private int page;
    private AbstractButton count;
    private String input;
    private ItemStack[] icons;
    private int selectedTier;

    TerminalBuildScreen(Screen home) {
        super("build", "build_panel");
        this.home = home;
    }

    private GtlTerminalConfig config() {
        return GtlTerminalConfig.get(minecraft.player);
    }

    @Override
    protected void init() {
        super.init();
        button(30, 26, 49, 19, tr("back"), this::onClose);
        control(366, 24, 88, 21, tr("build.enable"),
                this::toggleBuild,
                (g, x, y, hover) -> {
                    boolean on = config().buildActive();
                    int ink = on ? BRASS : MUTED;
                    g.fill(x, y, x + 88, y + 21, hover ? 0x5074A9C3 : on ? 0x3862AFC5 : 0x30102232);
                    g.renderOutline(x, y, 88, 21, on ? ink : hover ? HIGHLIGHT : LINE);
                    Component label = tr(on ? "build.enabled" : "build.disabled");
                    center(g, label, x + 44, y + 7, 80, hover ? HIGHLIGHT : ink);
                }, () -> tr("build.enable_hint"));
        button(111, 81, 20, 20, Component.literal("-"), () -> step(-1));
        button(175, 81, 20, 20, Component.literal("+"), () -> step(1));
        count = control(133, 81, 40, 20, Component.translatable("gui.gtlcore.repeat_count"), () -> input = "",
                (g, x, y, hover) -> {
                    g.fill(x, y, x + 40, y + 20, 0x690A1B2B);
                    g.renderOutline(x, y, 40, 20, input != null ? BRASS : hover ? HIGHLIGHT : LINE);
                    String value = input == null ? Integer.toString(config().repeatCount()) : input + "_";
                    center(g, Component.literal(value), x + 20, y + 6, 38, TEXT);
                }, () -> tr("build.repeat_hint"));
        toggle(109, "no_hatch_mode", "NoHatchMode", GtlTerminalConfig::noHatch);
        toggle(135, "replace_mode", "ReplaceMode", GtlTerminalConfig::replace);
        toggle(161, "mirror_mode", "IsFlipped", GtlTerminalConfig::flipped);
        toggle(187, "dismantle_mode", "DismantleMode", GtlTerminalConfig::dismantle);

        for (int i = 0; i < TYPES.length; ++i) {
            String group = TYPES[i];
            Component label = BlockMapSelectorWidget.getBlock(group);
            control(235 + 112 * (i % 2), 80 + 23 * (i / 2), 107, 20, label, () -> {
                type = group;
                page = Math.max(0, config().tier(type)) / PAGE_SIZE;
                rebuildWidgets();
            }, (g, x, y, hover) -> {
                boolean active = type.equals(group);
                g.fill(x, y, x + 107, y + 20, hover ? 0x5274A9C3 : active ? 0x4970B5D4 : 0x21618EA4);
                if (active) g.fill(x, y + 19, x + 107, y + 20, HIGHLIGHT);
                center(g, label, x + 53, y + 6, 99, active || hover ? HIGHLIGHT : MUTED);
            }, null);
        }
        initGrid();
        button(400, 219, 54, 19, tr("build.reset"), () -> GtlTerminalHotbarPackets.update(type, -1));
    }

    private void toggleBuild() {
        var state = config();
        if (state.buildActive()) {
            GtlTerminalHotbarPackets.update("BuildEnabled", 0);
            return;
        }
        int slot = state.slotOf(TerminalShortcuts.BUILD);
        if (slot >= 0) {
            GtlTerminalHotbarPackets.selectShortcut(slot);
            return;
        }
        slot = state.selected() != TerminalShortcuts.NONE && state.shortcut(state.selected()).isEmpty() ?
                state.selected() : state.slotOf("");
        if (slot >= 0) GtlTerminalHotbarPackets.assignShortcut(slot, TerminalShortcuts.BUILD);
        else minecraft.player.displayClientMessage(tr("quick.full"), false);
    }

    private void toggle(int top, String translation, String key, Predicate<GtlTerminalConfig> enabled) {
        var label = Component.translatable("gui.gtlcore." + translation);
        boolean danger = key.equals("DismantleMode");
        control(30, top, 170, 20, label, () -> GtlTerminalHotbarPackets.update(key, enabled.test(config()) ? 0 : 1),
                (g, x, y, hover) -> {
                    boolean on = enabled.test(config());
                    int color = danger ? WARN : HIGHLIGHT;
                    if (hover) g.fill(x, y, x + 170, y + 20, 0x2565AACD);
                    drawText(g, label, x + 5, y + 6, danger && on ? WARN : hover ? HIGHLIGHT : TEXT);
                    g.fill(166, y + 3, 195, y + 17, on ? danger ? 0x66E97452 : 0x6562C9E7 : 0x65102535);
                    g.renderOutline(166, y + 3, 29, 14, on ? color : hover ? ACCENT : LINE);
                    int knob = on ? 182 : 169;
                    g.fill(knob, y + 6, knob + 10, y + 14, on ? color : MUTED);
                }, () -> Component.translatable("tooltip.gtlcore." + translation));
    }

    private Block[] blocks() {
        return BlockMap.tierBlockMap.get(type).get();
    }

    private int pages() {
        return Math.max(1, (blocks().length + PAGE_SIZE - 1) / PAGE_SIZE);
    }

    private void changePage(int delta) {
        page = Math.floorMod(page + delta, pages());
        rebuildWidgets();
    }

    private void initGrid() {
        Block[] choices = blocks();
        icons = new ItemStack[choices.length];
        for (int i = 0; i < choices.length; i++) icons[i] = choices[i].asItem().getDefaultInstance();
        if (pages() > 1) {
            button(393, 56, 16, 17, Component.literal("<"), () -> changePage(-1));
            button(438, 56, 16, 17, Component.literal(">"), () -> changePage(1));
        }
        for (int i = 0; i < PAGE_SIZE && page * PAGE_SIZE + i < choices.length; i++) {
            int tier = page * PAGE_SIZE + i;
            var stack = icons[tier];
            control(237 + 28 * (i % 8), 136 + 27 * (i / 8), 24, 24, stack.getHoverName(),
                    () -> GtlTerminalHotbarPackets.update(type, tier), (g, x, y, hover) -> {
                        boolean chosen = selectedTier == tier;
                        g.fill(x, y, x + 24, y + 24, hover ? 0x556EB6CD : chosen ? 0x4BAC8B57 : 0x59102232);
                        g.renderOutline(x, y, 24, 24, chosen ? BRASS : hover ? HIGHLIGHT : LINE);
                        g.renderItem(stack, x + 4, y + 4);
                    }, stack::getHoverName);
        }
    }

    @Override
    protected void drawPanel(GuiGraphics g) {
        var state = config();
        selectedTier = state.tier(type);
        buildIcon(g, 91, 22, 26);
        drawText(g, title, 123, 31, HIGHLIGHT);
        g.fill(30, 50, 455, 51, LINE);
        g.fill(216, 62, 217, 237, LINE);
        drawText(g, tr("build.options"), 35, 61, ACCENT);
        drawText(g, Component.translatable("gui.gtlcore.repeat_count"), 35, 87, TEXT);
        drawText(g, Component.translatable("gui.gtlcore.tier_blocks"), 236, 61, ACCENT);
        if (pages() > 1) {
            center(g, Component.literal((page + 1) + "/" + pages()), 423, 61, 26, ACCENT);
        }
        if (selectedTier >= 0 && selectedTier < icons.length) {
            center(g, icons[selectedTier].getHoverName(), 315, 224, 157, BRASS);
        } else {
            drawText(g, tr("build.auto"), 236, 224, MUTED);
        }
        g.fill(30, 246, 455, 247, LINE);
        var node = state.boundAE();
        String remark = node == null ? "" : state.aeName(node);
        Component binding = node == null ? tr("ae.not_connected") :
                tr(state.ae() ? "ae.connected_at" : "ae.saved_at", remark.isBlank() ? node.pos().toShortString() : remark);
        center(g, binding, 345, 260, 222, state.ae() ? ACCENT : MUTED);
        if (state.dismantle()) {
            center(g, tr("build.warning"), 120, 260, 184, WARN);
        } else {
            drawText(g, tr("build.use"), 35, 253, TEXT);
            drawText(g, tr("build.detect"), 35, 268, MUTED);
        }
    }

    private void commitInput() {
        if (input != null && !input.isEmpty()) setCount(Integer.parseInt(input));
        input = null;
    }

    private void step(int delta) {
        commitInput();
        setCount(config().repeatCount() + delta * (hasShiftDown() ? 10 : 1));
    }

    private void setCount(int value) {
        GtlTerminalHotbarPackets.update("RepeatCount", Mth.clamp(value, 0, 648));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (input != null && !count.isMouseOver(mouseX, mouseY)) commitInput();
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (inside(mouseX, mouseY, 30, 81, 170, 20)) {
            step((int) Math.signum(delta));
            return true;
        }
        if (inside(mouseX, mouseY, 235, 130, 222, 86) && pages() > 1) {
            commitInput();
            changePage(-(int) Math.signum(delta));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean charTyped(char character, int modifiers) {
        if (input == null) return super.charTyped(character, modifiers);
        if (character >= '0' && character <= '9' && input.length() < 3) input += character;
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (input != null) {
            switch (key) {
                case GLFW.GLFW_KEY_BACKSPACE -> {
                    if (!input.isEmpty()) input = input.substring(0, input.length() - 1);
                }
                case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> commitInput();
                case GLFW.GLFW_KEY_ESCAPE, GLFW.GLFW_KEY_TAB -> {
                    commitInput();
                    return super.keyPressed(key, scanCode, modifiers);
                }
                default -> {}
            }
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        commitInput();
        minecraft.setScreen(home);
    }
}
