package org.gtlcore.gtlcore.integration.kjs;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.utils.TextUtil;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/** Replaces the c2 startup tooltip event. Resolve translations and animated colours only on a match. */
@Mod.EventBusSubscriber(modid = GTLCore.MOD_ID, value = Dist.CLIENT)
public final class C2Tooltips {

    private static final Map<ResourceLocation, Consumer<List<Component>>> LINES = new HashMap<>();

    static {
        if (ModList.get().isLoaded("kubejs") && C2Pack.ENABLED) {
            String[] tiers = { "ULV", "LV", "MV", "HV", "EV", "IV", "LUV", "ZPM", "UV", "UHV", "UEV", "UIV", "UXV", "OPV", "MAX" };
            for (int i = 0; i < tiers.length; i++) {
                String tier = tiers[i];
                String suffix = tier.toLowerCase(java.util.Locale.ROOT);
                LINES.put(new ResourceLocation("kubejs", "suprachronal_" + suffix), lines -> {
                    lines.add(description(2));
                    lines.add(Component.literal(TextUtil.white_blue(text("tier_circuit", tier))));
                });
                if (i < 12) {
                    LINES.put(new ResourceLocation("kubejs", "circuit_resonatic_" + suffix),
                            lines -> lines.add(gray("§d" + text("tier_circuit", tier))));
                }
            }
            LINES.put(new ResourceLocation("gtceu", "dimensionally_transcendent_dirt_forge"),
                    lines -> lines.add(Component.literal(TextUtil.full_color(text("misc.3")))));
            LINES.put(new ResourceLocation("gtceu", "door_of_create"),
                    lines -> lines.add(Component.literal(TextUtil.white_blue(text("misc.4")))));
            unknown("create_ultimate_battery", 5);
            unknown("suprachronal_mainframe_complex", 6);
            circuit("supracausal_mainframe", 7, "max", TextUtil::full_color);
            circuit("supracausal_computer", 8, "opv", TextUtil::full_color);
            circuit("supracausal_assembly", 9, "uxv", TextUtil::full_color);
            circuit("supracausal_processor", 10, "uiv", TextUtil::full_color);
            circuit("cosmic_assembly", 11, "uiv", TextUtil::dark_purplish_red);
            circuit("cosmic_computer", 12, "uxv", TextUtil::dark_purplish_red);
            circuit("cosmic_mainframe", 13, "opv", TextUtil::dark_purplish_red);
            circuit("cosmic_processor", 14, "uev", TextUtil::dark_purplish_red);
            circuit("exotic_assembly", 15, "uev", TextUtil::purplish_red);
            circuit("exotic_computer", 16, "uiv", TextUtil::purplish_red);
            circuit("exotic_mainframe", 17, "uxv", TextUtil::purplish_red);
            circuit("exotic_processor", 18, "uhv", TextUtil::purplish_red);
            circuit("optical_assembly", 19, "uhv", TextUtil::golden);
            circuit("optical_computer", 20, "uev", TextUtil::golden);
            circuit("optical_mainframe", 21, "uiv", TextUtil::golden);
            circuit("optical_processor", 22, "uv", TextUtil::golden);
            circuit("bioware_assembly", 23, "uv", TextUtil::dark_green);
            circuit("bioware_computer", 24, "uhv", TextUtil::dark_green);
            circuit("bioware_mainframe", 25, "uev", TextUtil::dark_green);
            circuit("bioware_processor", 26, "zpm", TextUtil::dark_green);
        }
    }

    private C2Tooltips() {}

    private static void circuit(String id, int index, String tier, UnaryOperator<String> colour) {
        LINES.put(new ResourceLocation("kubejs", id), lines -> {
            lines.add(description(index));
            lines.add(Component.literal(colour.apply(text("tier." + tier))));
        });
    }

    private static void unknown(String id, int index) {
        LINES.put(new ResourceLocation("kubejs", id), lines -> {
            lines.add(description(index));
            lines.add(description(1));
            lines.add(Component.translatable("kubejs.tooltip.tier_prefix")
                    .append(Component.literal(TextUtil.white_blue(text("unknown")))));
        });
    }

    private static String text(String key, Object... args) {
        return Component.translatable("kubejs.tooltip." + key, args).getString();
    }

    private static Component description(int index) {
        return gray(text("misc." + index));
    }

    private static Component gray(String text) {
        return Component.literal("§7" + text);
    }

    @SubscribeEvent
    public static void onTooltip(ItemTooltipEvent event) {
        if (LINES.isEmpty()) return;
        var lines = LINES.get(BuiltInRegistries.ITEM.getKey(event.getItemStack().getItem()));
        if (lines != null) lines.accept(event.getToolTip());
    }
}
