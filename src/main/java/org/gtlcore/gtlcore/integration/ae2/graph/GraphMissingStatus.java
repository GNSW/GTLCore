package org.gtlcore.gtlcore.integration.ae2.graph;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

import org.cgse.core.GraphPlan;

import java.util.ArrayList;
import java.util.List;

/** The source catalog may contain cycles that the selected execution program never uses. */
public final class GraphMissingStatus {

    private GraphMissingStatus() {}

    public static List<Component> tooltip(int mask) {
        List<Component> lines = new ArrayList<>();
        for (var source : GraphPlan.MissingSource.values()) if ((mask & (1 << source.ordinal())) != 0) {
            String label = switch (source) {
                case CYCLE_BOUNDARY -> "cycle_source";
                case TERMINAL_UNDER_CURRENT_COVERAGE -> "terminal_refill";
                case EXCLUDED_SOURCES -> "excluded_refill";
                case UNEXPANDED_SOURCE -> "unexpanded_refill";
                case UNASSESSED -> "unassessed_refill";
            };
            lines.add(Component.translatable("gtlcore.ae.graph." + label).withStyle(ChatFormatting.GOLD));
        }
        return lines;
    }
}
