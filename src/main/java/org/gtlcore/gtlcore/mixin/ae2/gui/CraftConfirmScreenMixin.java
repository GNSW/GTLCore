package org.gtlcore.gtlcore.mixin.ae2.gui;

import org.gtlcore.gtlcore.client.ae2.graph.CraftingRingButton;
import org.gtlcore.gtlcore.client.ae2.graph.CraftingRingScreen;
import org.gtlcore.gtlcore.client.ae2.graph.GraphPlanningErrorScreen;
import org.gtlcore.gtlcore.integration.ae2.common.IConfirmStartMenu;
import org.gtlcore.gtlcore.integration.ae2.graph.GraphPlanMenu;
import org.gtlcore.gtlcore.integration.ae2.graph.GraphPlanSummaryView;
import org.gtlcore.gtlcore.integration.jei.JeiMissingIngredientBookmarks;

import com.lowdragmc.lowdraglib.LDLib;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.entity.player.Inventory;

import appeng.api.stacks.AEKey;
import appeng.client.gui.AEBaseScreen;
import appeng.client.gui.me.crafting.CraftConfirmScreen;
import appeng.client.gui.style.ScreenStyle;
import appeng.core.localization.GuiText;
import appeng.menu.me.crafting.CraftConfirmMenu;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(CraftConfirmScreen.class)
public abstract class CraftConfirmScreenMixin extends AEBaseScreen<CraftConfirmMenu> {

    @Shadow(remap = false)
    @Final
    private Button start;

    @Shadow(remap = false)
    @Final
    private Button selectCPU;

    @Unique
    private static final String GTLCORE$FAVORITE_MISSING_WIDGET_ID = "favoriteMissing";

    @Unique
    private Button gtlcore$favoriteMissing;
    @Unique
    private Button gtlcore$craftingRing;
    @Unique
    private boolean gtlcore$equipmentTooltip;

    protected CraftConfirmScreenMixin(CraftConfirmMenu menu, Inventory playerInventory,
                                      Component title, ScreenStyle style) {
        super(menu, playerInventory, title, style);
    }

    @Inject(method = "<init>", at = @At("TAIL"), remap = false)
    private void gtlcore$addFavoriteMissingButton(CraftConfirmMenu menu, Inventory playerInventory,
                                                  Component title, ScreenStyle style, CallbackInfo ci) {
        gtlcore$craftingRing = addToLeftToolbar(new CraftingRingButton(() -> switchToScreen(new CraftingRingScreen((CraftConfirmScreen) (Object) this))));
        gtlcore$craftingRing.visible = gtlcore$craftingRing.active = false;
        if (LDLib.isJeiLoaded()) {
            this.gtlcore$favoriteMissing = this.widgets.addButton(
                    GTLCORE$FAVORITE_MISSING_WIDGET_ID,
                    Component.translatable("gui.gtlcore.ae.favorite_missing"),
                    this::gtlcore$favoriteMissing);
            this.gtlcore$favoriteMissing.active = false;
        }
    }

    @Inject(method = "updateBeforeRender", at = @At("TAIL"), remap = false)
    private void gtlcore$updateFavoriteMissingButton(CallbackInfo ci) {
        var plan = this.menu.getPlan();
        gtlcore$craftingRing.visible = gtlcore$craftingRing.active = plan instanceof GraphPlanSummaryView view && view.gtlcore$graphPlanId() != null;
        if (plan instanceof GraphPlanSummaryView view && view.gtlcore$fallback())
            setTextContent("cpu_status", Component.translatable(plan.isSimulation() ?
                    "gtlcore.ae.graph.fallback_preview" : "gtlcore.ae.graph.fallback_plan"));
        else if (plan instanceof GraphPlanSummaryView view && view.gtlcore$conditionalPreview())
            setTextContent("cpu_status", Component.translatable("gtlcore.ae.graph.conditional_preview"));
        boolean missingCraft = plan != null && plan.isSimulation() &&
                ((IConfirmStartMenu) this.menu).gtlcore$isMissingCraftAvailable();
        if (plan != null && plan.isSimulation() && !this.menu.hasNoCPU()) {
            this.selectCPU.active = true;
        }
        this.start.setMessage(missingCraft ?
                Component.translatable("gui.gtlcore.ae.missing_craft") : GuiText.Start.text());
        if (missingCraft && !this.menu.hasNoCPU()) {
            this.start.active = true;
        }

        if (((IConfirmStartMenu) menu).gtlcore$isSubmitting()) {
            this.start.active = false;
            this.selectCPU.active = false;
            this.gtlcore$craftingRing.active = false;
            this.start.setMessage(Component.translatable("gtlcore.ae.graph.submitting"));
            setTextContent("cpu_status", Component.translatable("gtlcore.ae.graph.refreshing_submission"));
        }

        String warning = ((GraphPlanMenu) menu).gtlcore$providerWarning();
        if (!warning.isEmpty()) {
            this.start.active = false;
            this.start.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.Serializer.fromJson(warning)));
            gtlcore$equipmentTooltip = true;
            setTextContent("cpu_status", Component.translatable("gtlcore.ae.graph.provider_warning"));
        } else if (gtlcore$equipmentTooltip) {
            this.start.setTooltip(null);
            gtlcore$equipmentTooltip = false;
        }
        if (this.gtlcore$favoriteMissing != null)
            this.gtlcore$favoriteMissing.active = JeiMissingIngredientBookmarks.isAvailable() &&
                    !gtlcore$collectMissingKeys().isEmpty();
    }

    @Inject(method = "updateBeforeRender", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtlcore$showPlanningFailure(CallbackInfo ci) {
        String key = ((GraphPlanMenu) menu).gtlcore$planningFailure();
        if (key.isEmpty()) return;
        switchToScreen(new GraphPlanningErrorScreen((CraftConfirmScreen) (Object) this, key));
        ci.cancel();
    }

    @Unique
    private static final float GTLCORE_PROGRESS_SCALE = 0.75f;
    @Unique
    private String gtlcore$lastStatus = "";
    @Unique
    private Component gtlcore$statusText;
    @Unique
    private int gtlcore$titleWidth = Integer.MAX_VALUE;

    @ModifyArg(method = "updateBeforeRender",
               at = @At(value = "INVOKE",
                        ordinal = 0,
                        target = "Lappeng/client/gui/me/crafting/CraftConfirmScreen;setTextContent(Ljava/lang/String;Lnet/minecraft/network/chat/Component;)V"),
               index = 1,
               require = 0,
               remap = false)
    private Component gtlcore$measureTitle(Component title) {
        gtlcore$titleWidth = font.width(title);
        return title;
    }

    @Inject(method = "drawFG", at = @At("TAIL"), remap = false)
    private void gtlcore$drawProgress(GuiGraphics graphics, int offsetX, int offsetY, int mouseX, int mouseY, CallbackInfo ci) {
        var view = (GraphPlanMenu) menu;
        String version = view.gtlcore$engineVersion();
        if (version.isEmpty()) return;
        String status = menu.getPlan() == null ? view.gtlcore$planningStatus() : "";
        if (!status.equals(gtlcore$lastStatus)) {
            gtlcore$lastStatus = status;
            gtlcore$statusText = status.isEmpty() ? null : Component.Serializer.fromJson(status);
        }

        int right = Math.min(imageWidth - 8, width - offsetX - 4);
        int room = right - 14 - gtlcore$titleWidth;
        String label = "CGSE " + version;
        if (room > 0) {
            // Fit fields to the available space without changing the font scale or baseline between samples.
            String text = gtlcore$compactProgress(font, gtlcore$statusText, label, version, (int) (room / GTLCORE_PROGRESS_SCALE));
            int pixels = font.width(text);
            if (pixels > 0) {
                graphics.pose().pushPose();
                graphics.pose().translate(right, 8, 0);
                graphics.pose().scale(GTLCORE_PROGRESS_SCALE, GTLCORE_PROGRESS_SCALE, 1);
                graphics.drawString(font, text, -pixels, 0, 0x404040, false);
                graphics.pose().popPose();
            }
        }
        if (mouseY >= offsetY + 4 && mouseY < offsetY + 18 && mouseX >= offsetX + 6 && mouseX < offsetX + imageWidth - 6) {
            var tooltip = Component.literal(label);
            if (gtlcore$statusText != null) tooltip.append("\n").append(gtlcore$statusText);
            setTooltipForNextRenderPass(tooltip);
        }
    }

    @Unique
    private static String gtlcore$compactProgress(Font font, Component status, String label, String version, int room) {
        if (status != null && status.getContents() instanceof TranslatableContents rates &&
                "gtlcore.ae.graph.planning_rate".equals(rates.getKey()) && rates.getArgs().length == 7) {
            Object[] args = rates.getArgs();
            String elapsed = gtlcore$argument(args[2]) + "s";
            String counters = Component.translatable("gtlcore.ae.graph.planning_rates_short", args[3], args[4]).getString();
            String ratesWithTime = elapsed + " " + counters;
            String metrics = ratesWithTime + " " + gtlcore$argument(args[5]) + "MiB";
            String full = label + " " + metrics;
            if (font.width(full) <= room) return full;
            if (font.width(metrics) <= room) return metrics;
            if (font.width(ratesWithTime) <= room) return ratesWithTime;
            return font.width(counters) <= room ? counters : "";
        }
        if (font.width(label) <= room) return label;
        return font.width(version) <= room ? version : "";
    }

    @Unique
    private static String gtlcore$argument(Object value) {
        return value instanceof Component component ? component.getString() : String.valueOf(value);
    }

    @Unique
    private List<AEKey> gtlcore$collectMissingKeys() {
        // 菜单端带缓存，仅在计划或实时库存变化时重算
        return this.menu instanceof IConfirmStartMenu confirmMenu ? confirmMenu.gtlcore$getMissingNow() : List.of();
    }

    @Unique
    private void gtlcore$favoriteMissing() {
        var missingKeys = gtlcore$collectMissingKeys();
        var result = JeiMissingIngredientBookmarks.add(missingKeys);
        Component message = switch (result.status()) {
            case ADDED -> Component.translatable("message.gtlcore.ae.favorite_missing.added", result.added());
            case ALREADY_BOOKMARKED -> Component.translatable("message.gtlcore.ae.favorite_missing.already");
            case NOTHING_TO_ADD -> Component.translatable("message.gtlcore.ae.favorite_missing.nothing");
            case UNAVAILABLE -> Component.translatable("message.gtlcore.ae.favorite_missing.unavailable");
            case FAILED -> Component.translatable("message.gtlcore.ae.favorite_missing.failed");
        };
        var player = Minecraft.getInstance().player;
        if (player != null) {
            player.displayClientMessage(message, true);
        }
    }
}
