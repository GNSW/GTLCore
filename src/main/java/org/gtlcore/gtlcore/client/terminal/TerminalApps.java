package org.gtlcore.gtlcore.client.terminal;

import org.gtlcore.gtlcore.common.data.machines.AdvancedMultiBlockMachineA;
import org.gtlcore.gtlcore.common.item.TerminalShortcuts;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import appeng.core.definitions.AEBlocks;
import com.google.common.base.Suppliers;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.gtlcore.gtlcore.client.terminal.TerminalPanelScreen.*;

/** Client-side icons and open actions. Register the matching ID in TerminalShortcuts on both sides first. */
public final class TerminalApps {

    private static final String WIKI_URL = "https://gtl.huijiwiki.com/wiki/%E9%A6%96%E9%A1%B5";
    private static final Map<String, App> APPS = new LinkedHashMap<>();

    static {
        register(new App(TerminalShortcuts.BUILD, tr("build"), tr("build.open"),
                itemIcon(() -> AdvancedMultiBlockMachineA.EYE_OF_HARMONY.asStack()),
                home -> Minecraft.getInstance().setScreen(new TerminalBuildScreen(home)), true));
        register(new App(TerminalShortcuts.AE, tr("ae.title"), tr("ae.open"),
                itemIcon(() -> AEBlocks.CONTROLLER.stack()),
                home -> new TerminalAeScreen(home).open(), true));
        register(new App(TerminalShortcuts.GAMES, tr("games.title"), tr("games.choose"),
                (g, hover) -> drawGamesIcon(g, 0, 0, hover),
                home -> Minecraft.getInstance().setScreen(new TerminalGamesScreen(home)), true));
        register(new App(TerminalShortcuts.WIKI, tr("wiki.title"), tr("wiki.open"),
                itemIcon(() -> new ItemStack(Items.KNOWLEDGE_BOOK)), TerminalApps::openWiki, true));
    }

    private TerminalApps() {}

    @FunctionalInterface
    public interface Icon {

        /** Draw in a local 44 by 44 square. */
        void draw(GuiGraphics graphics, boolean hover);
    }

    public record App(String id, Component label, Component hint, Icon icon, Consumer<GtlTerminalScreen> open,
                      boolean openInAir) {

        public App {
            Objects.requireNonNull(label);
            Objects.requireNonNull(hint);
            Objects.requireNonNull(icon);
            Objects.requireNonNull(open);
        }

        void draw(GuiGraphics g, float x, float y, int size, boolean hover) {
            g.pose().pushPose();
            g.pose().translate(x, y, 0);
            g.pose().scale(size / 44f, size / 44f, 1);
            icon.draw(g, hover);
            g.pose().popPose();
        }
    }

    /** Call on the client thread during setup. Home, picker and wheel share this list. */
    public static void register(App app) {
        if (!TerminalShortcuts.registered(app.id()) || APPS.putIfAbsent(app.id(), app) != null) {
            throw new IllegalArgumentException("Unknown or duplicate terminal app " + app.id());
        }
    }

    static List<App> all() {
        return List.copyOf(APPS.values());
    }

    @Nullable
    static App get(String id) {
        return APPS.get(id);
    }

    private static void drawGamesIcon(GuiGraphics g, int x, int y, boolean hover) {
        int ink = hover ? HIGHLIGHT : ACCENT;
        g.renderOutline(x + 4, y + 12, 36, 21, ink);
        g.fill(x + 6, y + 33, x + 13, y + 36, ink);
        g.fill(x + 31, y + 33, x + 38, y + 36, ink);
        g.fill(x + 9, y + 21, x + 20, y + 24, ink);
        g.fill(x + 13, y + 17, x + 16, y + 28, ink);
        g.fill(x + 25, y + 23, x + 29, y + 27, BRASS);
        g.fill(x + 31, y + 18, x + 35, y + 22, 0xFF77E0C6);
    }

    private static Icon itemIcon(Supplier<ItemStack> factory) {
        var stack = Suppliers.memoize(factory::get);
        return (g, hover) -> {
            g.pose().scale(44f / 16, 44f / 16, 1);
            g.renderItem(stack.get(), 0, 0);
        };
    }

    private static void openWiki(GtlTerminalScreen home) {
        if (Minecraft.getInstance().options.chatLinksPrompt().get()) {
            ConfirmLinkScreen.confirmLinkNow(WIKI_URL, home, true);
        } else {
            Util.getPlatform().openUri(WIKI_URL);
        }
    }
}
