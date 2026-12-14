package org.gtlcore.gtlcore.client.ae2.wireless;

import org.gtlcore.gtlcore.integration.ae2.pattern.PatternQuickUploadSelectionMenu;
import org.gtlcore.gtlcore.integration.ae2.wireless.WirelessAePackets;

import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import appeng.client.gui.me.items.PatternEncodingTermScreen;

import java.util.List;
import java.util.stream.IntStream;

public final class PatternQuickUploadSelectionOverlay extends PatternListScreen<Integer> {

    private static final int NOTICE_MAX_WIDTH = 320;
    private static final int NOTICE_HEIGHT = 34;
    private static final int NOTICE_SCREEN_MARGIN = 8;
    private static final int NOTICE_TEXT_INSET = 16;
    private static final int NOTICE_TITLE_Y = 5;
    private static final int NOTICE_DETAIL_Y = 18;
    private static final long NOTICE_DURATION_MILLIS = 6000L;
    private static final float OVERLAY_Z = 400.0F;

    private static Component duplicateTargetName = Component.empty();
    private static long duplicateNoticeExpiresAt;
    private final Component patternName;

    private PatternQuickUploadSelectionOverlay(ItemStack stack, List<PatternQuickUploadSelectionMenu.Entry> entries) {
        super(Component.translatable("screen.gtlcore.pattern_quick_upload_select"),
                IntStream.range(0, entries.size()).mapToObj(index -> {
                    var entry = entries.get(index);
                    var id = entry.recipeTypeId();
                    return new Row<>(index, targetLine(entry), entry.recipeTypeName(), id, recipeIcon(id));
                }).toList(), 0);
        patternName = Component.translatable("label.gtlcore.pattern_quick_upload_pattern", stack.getHoverName());
    }

    public static void open(ItemStack stack, List<PatternQuickUploadSelectionMenu.Entry> entries) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof PatternEncodingTermScreen<?>) {
            clearDuplicateNotice();
            mc.pushGuiLayer(new PatternQuickUploadSelectionOverlay(stack, entries));
        }
    }

    @Override
    protected Component subtitle() {
        return patternName;
    }

    @Override
    protected void choose(Integer index) {
        WirelessAePackets.CHANNEL.sendToServer(new WirelessAePackets.SelectPatternQuickUploadTargetPacket(index));
        onClose();
    }

    public static void showDuplicateNotice(Component targetName) {
        duplicateTargetName = targetName.copy();
        duplicateNoticeExpiresAt = Util.getMillis() + NOTICE_DURATION_MILLIS;
    }

    public static void renderDuplicateNotice(GuiGraphics graphics, int screenWidth) {
        if (!isDuplicateNoticeVisible()) {
            return;
        }
        int width = Math.min(NOTICE_MAX_WIDTH, Math.max(1, screenWidth - NOTICE_SCREEN_MARGIN * 2));
        int left = (screenWidth - width) / 2;
        int top = NOTICE_SCREEN_MARGIN;
        Font font = Minecraft.getInstance().font;
        Component title = Component.translatable("message.gtlcore.pattern_quick_upload_duplicate_title")
                .withStyle(ChatFormatting.BOLD);
        Component detail = Component.translatable(
                "message.gtlcore.pattern_quick_upload_duplicate_detail",
                duplicateTargetName);

        graphics.pose().pushPose();
        graphics.pose().translate(0.0F, 0.0F, OVERLAY_Z);
        try {
            WirelessAeStyle.drawButtonBackground(graphics, left, top, width, NOTICE_HEIGHT,
                    true, false, true, false);
            graphics.drawString(
                    font,
                    title,
                    left + (width - font.width(title)) / 2,
                    top + NOTICE_TITLE_Y,
                    WirelessAeStyle.WARNING_TEXT,
                    false);
            WirelessAeStyle.drawTrimmedString(
                    graphics,
                    font,
                    detail,
                    left + NOTICE_TEXT_INSET,
                    top + NOTICE_DETAIL_Y,
                    width - NOTICE_TEXT_INSET * 2,
                    WirelessAeStyle.TEXT);
        } finally {
            graphics.pose().popPose();
        }
    }

    private static boolean isDuplicateNoticeVisible() {
        if (duplicateTargetName.getString().isEmpty()) {
            return false;
        }
        if (Util.getMillis() >= duplicateNoticeExpiresAt) {
            clearDuplicateNotice();
            return false;
        }
        return true;
    }

    public static void clearDuplicateNotice() {
        duplicateTargetName = Component.empty();
        duplicateNoticeExpiresAt = 0L;
    }

    private static Component targetLine(PatternQuickUploadSelectionMenu.Entry entry) {
        if (!entry.showPosition()) {
            return Component.translatable(
                    "label.gtlcore.pattern_quick_upload_target_without_position",
                    entry.targetName(),
                    Component.literal(entry.levelKey().location().toString()));
        }
        return Component.translatable(
                "label.gtlcore.pattern_quick_upload_target",
                entry.targetName(),
                Component.literal(entry.levelKey().location().toString()),
                positionLine(entry.bufferPos()));
    }

    private static Component positionLine(BlockPos pos) {
        return Component.translatable(
                "label.gtlcore.pattern_quick_upload_position",
                pos.getX(),
                pos.getY(),
                pos.getZ());
    }
}
