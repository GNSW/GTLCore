package org.gtlcore.gtlcore.client.ae2;

import org.gtlcore.gtlcore.client.ae2.wireless.UniversalSearch;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import appeng.api.crafting.IPatternDetails;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.GenericStack;
import appeng.client.gui.widgets.AETextField;

import java.util.ArrayList;
import java.util.List;

public record TerminalSearch(String text, boolean exact) {

    private static final String PREFIX = "=";
    private static final int SEARCH_MAX_LENGTH = 80 + PREFIX.length();

    public static TerminalSearch parse(String query) {
        String trimmed = query.strip();
        return trimmed.startsWith(PREFIX) ?
                new TerminalSearch(trimmed.substring(PREFIX.length()).strip(), true) :
                new TerminalSearch(trimmed, false);
    }

    public static String exactQuery(String name) {
        return PREFIX + name;
    }

    public static void setQuery(EditBox field, String query) {
        if (query.length() > SEARCH_MAX_LENGTH) field.setMaxLength(query.length());
        field.setValue(query);
    }

    public boolean sameName(String name) {
        return UniversalSearch.sameName(name, text);
    }

    public boolean matchesName(String name) {
        return exact ? sameName(name) : UniversalSearch.contains(name, text);
    }

    public boolean matchesPattern(ItemStack stack, boolean output) {
        if (stack.isEmpty() || text.isEmpty()) return false;
        IPatternDetails pattern = PatternDetailsHelper.decodePattern(stack, Minecraft.getInstance().level);
        if (pattern == null) return false;
        if (output) return matchesAny(pattern.getOutputs());
        for (var input : pattern.getInputs()) {
            if (matchesAny(input.getPossibleInputs())) return true;
        }
        return false;
    }

    private boolean matchesAny(GenericStack[] stacks) {
        for (GenericStack stack : stacks) {
            if (stack != null && sameName(stack.what().getDisplayName().getString())) return true;
        }
        return false;
    }

    public static void configure(EditBox field, Component description, Component example) {
        field.setMaxLength(SEARCH_MAX_LENGTH);
        field.setTooltip(Tooltip.create(description.copy().append("\n").append(exactHelp())
                .append("\n").append(Component.translatable("tooltip.gtlcore.terminal_search.example", PREFIX, example))
                .append("\n").append(jeiHelp())));
    }

    public static void configure(AETextField field) {
        field.setMaxLength(SEARCH_MAX_LENGTH);
        field.setPlaceholder(Component.translatable("field.gtlcore.terminal_search.hint"));
        field.setTooltipMessage(withHelp(field.getTooltipMessage()));
    }

    public static List<Component> withHelp(List<Component> existing) {
        List<Component> lines = new ArrayList<>(existing);
        lines.add(exactHelp());
        lines.add(jeiHelp());
        return lines;
    }

    private static Component exactHelp() {
        return Component.translatable(UniversalSearch.supportsExactPinyin() ?
                "tooltip.gtlcore.terminal_search.exact_pinyin" : "tooltip.gtlcore.terminal_search.exact", PREFIX);
    }

    private static Component jeiHelp() {
        return Component.translatable("tooltip.gtlcore.terminal_search.jei");
    }
}
