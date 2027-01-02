package org.gtlcore.gtlcore.client.terminal;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.common.item.GtlTerminalConfig;
import org.gtlcore.gtlcore.common.item.GtlTerminalItem;
import org.gtlcore.gtlcore.integration.ae2.TerminalAeNetworkInfo;
import org.gtlcore.gtlcore.network.GtlTerminalPackets;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;

import dev.ftb.mods.ftblibrary.ui.CustomClickEvent;

import java.util.List;

@Mod.EventBusSubscriber(modid = GTLCore.MOD_ID, value = Dist.CLIENT)
public final class GtlTerminalClient {

    private static TerminalAeScreen pairing;
    private static LocalPlayer pairingPlayer;
    private static int pairingTime;

    static void beginPairing(TerminalAeScreen screen) {
        var mc = Minecraft.getInstance();
        pairing = screen;
        pairingPlayer = mc.player;
        pairingTime = 600;
        mc.setScreen(null);
        mc.player.displayClientMessage(TerminalPanelScreen.tr("ae.manual_hint"), true);
    }

    private static void endPairing() {
        pairing = null;
        pairingPlayer = null;
    }

    @SubscribeEvent
    public static void pairingTick(TickEvent.ClientTickEvent event) {
        if (pairing == null || event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.player != pairingPlayer || mc.screen != null ||
                !(mc.player.getMainHandItem().getItem() instanceof GtlTerminalItem) ||
                !GtlTerminalConfig.get(mc.player).aeEnabled() || --pairingTime <= 0) {
            endPairing();
        } else if (pairingTime % 30 == 0) {
            mc.player.displayClientMessage(TerminalPanelScreen.tr("ae.manual_hint"), true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onPairingClick(InputEvent.InteractionKeyMappingTriggered event) {
        if (pairing == null || !event.isUseItem() || event.getHand() != InteractionHand.MAIN_HAND) return;
        var mc = Minecraft.getInstance();
        if (mc.player != pairingPlayer || mc.level == null || mc.screen != null ||
                !(mc.player.getMainHandItem().getItem() instanceof GtlTerminalItem))
            return;
        event.setCanceled(true);
        event.setSwingHand(false);
        var screen = pairing;
        endPairing();
        if (mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            screen.pair(GlobalPos.of(mc.level.dimension(), hit.getBlockPos()));
        } else {
            screen.open();
        }
    }

    public static void receiveTerminalState() {
        var screen = Minecraft.getInstance().screen;
        if (screen instanceof TerminalAeScreen list) list.refreshState();
        else if (screen instanceof TerminalAeDetailScreen details) details.refreshState();
    }

    public static void receiveAeInfo(GlobalPos pos, int requestId, TerminalAeNetworkInfo info) {
        var screen = Minecraft.getInstance().screen;
        if (screen instanceof TerminalAeDetailScreen details) details.receiveInfo(pos, requestId, info);
        else if (requestId == 0 && screen instanceof TerminalAeScreen list) list.receivePairing(pos, info);
    }

    private static final String QUEST_FILE = "dev.ftb.mods.ftbquests.client.ClientQuestFile";
    private static final ResourceLocation TEAM_GUI = new ResourceLocation("ftbteams", "open_gui");
    private static final GtlTerminalPackets.Status UNKNOWN = new GtlTerminalPackets.Status(-1, -1);
    private static GtlTerminalPackets.Status status = UNKNOWN;
    private static boolean loggedQuestError;

    private GtlTerminalClient() {}

    public static boolean openInAir() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || minecraft.hitResult == null ||
                minecraft.hitResult.getType() != HitResult.Type.MISS)
            return false;

        status = minecraft.level != null && minecraft.level.dimension() == Level.OVERWORLD ?
                GtlTerminalPackets.Status.capture(minecraft.level) : UNKNOWN;
        var home = new GtlTerminalScreen();
        var config = GtlTerminalConfig.get(minecraft.player);
        var app = TerminalApps.get(config.shortcut(config.selected()));
        if (app != null && app.openInAir() && !minecraft.player.isShiftKeyDown()) app.open().accept(home);
        else minecraft.setScreen(home);
        refreshStatus();
        return true;
    }

    static void refreshStatus() {
        Minecraft minecraft = Minecraft.getInstance();
        ClientPacketListener connection = minecraft.getConnection();
        if (connection != null && GtlTerminalPackets.requestStatus(connection.getConnection())) return;

        status = minecraft.level != null && minecraft.level.dimension() == Level.OVERWORLD ?
                GtlTerminalPackets.Status.capture(minecraft.level) : UNKNOWN;
    }

    public static void receiveStatus(GtlTerminalPackets.Status update) {
        if (Minecraft.getInstance().screen instanceof GtlTerminalScreen) status = update;
    }

    static long day() {
        return status.day();
    }

    static int weather() {
        return status.weather();
    }

    public static void receiveAeScan(List<GlobalPos> nodes) {
        if (Minecraft.getInstance().screen instanceof TerminalAeScreen screen) screen.receiveScan(nodes);
    }

    static void openSettings(GtlTerminalScreen parent) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen == parent) minecraft.setScreen(new TerminalSettingsScreen(parent));
    }

    static void openTeam(Screen parent) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != parent || minecraft.getConnection() == null) return;
        if (!ModList.get().isLoaded("ftbteams") || !ModList.get().isLoaded("ftblibrary")) {
            showShortcutMessage(minecraft, "team", "missing");
            return;
        }

        // Dispatch the same event as the FTB Teams sidebar.
        if (!CustomClickEvent.EVENT.invoker().act(new CustomClickEvent(TEAM_GUI)).isTrue()) {
            showShortcutMessage(minecraft, "team", "unavailable");
        }
    }

    static void openQuests(Screen parent) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != parent) return;
        if (!ModList.get().isLoaded("ftbquests")) {
            showShortcutMessage(minecraft, "quests", "missing");
            return;
        }

        try {
            // Use the same entry point as the FTB Quests key binding and let it handle locked quest books.
            Class.forName(QUEST_FILE).getMethod("openGui").invoke(null);
        } catch (ReflectiveOperationException | LinkageError error) {
            if (!loggedQuestError) {
                GTLCore.LOGGER.warn("Unable to open the FTB Quests book from the GTL Terminal", error);
                loggedQuestError = true;
            }
            showShortcutMessage(minecraft, "quests", "unavailable");
        }
    }

    private static void showShortcutMessage(Minecraft minecraft, String shortcut, String status) {
        String key = "gtlcore.terminal." + shortcut;
        SystemToast.addOrUpdate(minecraft.getToasts(), SystemToast.SystemToastIds.PERIODIC_NOTIFICATION,
                Component.translatable(key), Component.translatable(key + "." + status));
    }
}
