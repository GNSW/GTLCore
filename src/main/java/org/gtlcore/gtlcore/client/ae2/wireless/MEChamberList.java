package org.gtlcore.gtlcore.client.ae2.wireless;

import org.gtlcore.gtlcore.client.ae2.TerminalSearch;
import org.gtlcore.gtlcore.integration.ae2.chamber.MEChamberManagerTerminalMenu.Entry;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

final class MEChamberList {

    private static final Component UNFORMED = Component.translatable("label.gtlcore.me_chamber_manager_terminal.unformed");
    private static final Comparator<Entry> ENTRY_ORDER = Comparator
            .comparing((Entry entry) -> entry.name().getString(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(entry -> entry.address().dimension().toString())
            .thenComparingInt(entry -> entry.address().pos().getX())
            .thenComparingInt(entry -> entry.address().pos().getY())
            .thenComparingInt(entry -> entry.address().pos().getZ());

    sealed interface Row permits GroupRow, ChamberRow {}

    record ChamberRow(Entry entry) implements Row {}

    record GroupKey(Component controller, @Nullable Item chamberType) {}

    record GroupRow(GroupKey key, Component name, int count, List<? extends Row> children) implements Row {

        boolean isController() {
            return key.chamberType() == null;
        }

        boolean isUnformed() {
            return isController() && key.controller().equals(UNFORMED);
        }
    }

    private record ControllerAddress(ResourceLocation dimension, BlockPos pos) {}

    private final Set<GroupKey> expanded = new HashSet<>();
    private final Set<GroupKey> collapsedSearchResults = new HashSet<>();
    private List<Entry> source;
    private String search = "";
    private boolean grouped = true;
    private List<GroupRow> controllers = List.of();
    private List<Row> rows = List.of();

    boolean isGrouped() {
        return grouped;
    }

    void setGrouped(boolean grouped) {
        this.grouped = grouped;
        source = null;
    }

    void toggle(GroupRow row) {
        Set<GroupKey> overrides = search.isEmpty() ? expanded : collapsedSearchResults;
        if (!overrides.remove(row.key())) overrides.add(row.key());
        updateVisibleRows();
    }

    boolean isExpanded(GroupRow group) {
        return search.isEmpty() ? expanded.contains(group.key()) : !collapsedSearchResults.contains(group.key());
    }

    List<Row> rows(List<Entry> entries, String query) {
        if (source == entries && search.equals(query)) return rows;
        if (!search.equals(query)) collapsedSearchResults.clear();
        search = query;
        source = entries;
        TerminalSearch filter = TerminalSearch.parse(query);
        // Many chambers share a name. Resolve full-name Pinyin once per name, including during sorting.
        Map<String, Boolean> exactNames = new HashMap<>();
        Predicate<Component> exactName = name -> exactNames.computeIfAbsent(name.getString(), filter::sameName);
        Comparator<Entry> order = search.isEmpty() ? ENTRY_ORDER : Comparator
                .comparing((Entry entry) -> !exactName.test(entry.name()))
                .thenComparing(ENTRY_ORDER);
        List<Entry> matches = entries.stream()
                .filter(entry -> filter.exact() ? exactName.test(entry.name()) || exactName.test(controllerName(entry)) :
                        matches(entry, filter.text()))
                .sorted(order).toList();
        if (grouped) {
            Map<Component, List<Entry>> byController = new HashMap<>();
            Set<Component> exactMatches = new HashSet<>();
            for (Entry entry : matches) {
                Component name = controllerName(entry);
                byController.computeIfAbsent(name, ignored -> new ArrayList<>()).add(entry);
                if (!search.isEmpty() && (exactName.test(name) || exactName.test(entry.name()))) {
                    exactMatches.add(name);
                }
            }
            controllers = byController.keySet().stream()
                    .sorted(Comparator.comparing((Component name) -> !exactMatches.contains(name))
                            .thenComparing(Component::getString, String.CASE_INSENSITIVE_ORDER))
                    .map(name -> controllerGroup(name, byController.get(name)))
                    .toList();
            updateVisibleRows();
        } else {
            controllers = List.of();
            rows = matches.stream().<Row>map(ChamberRow::new).toList();
        }
        return rows;
    }

    private static GroupRow controllerGroup(Component name, List<Entry> entries) {
        int count = name.equals(UNFORMED) ? entries.size() : (int) entries.stream()
                .map(entry -> new ControllerAddress(entry.address().dimension(), entry.controllerPos()))
                .distinct().count();
        Map<Item, List<Entry>> types = new LinkedHashMap<>();
        for (Entry entry : entries) {
            types.computeIfAbsent(entry.icon().getItem(), ignored -> new ArrayList<>()).add(entry);
        }
        List<GroupRow> groups = new ArrayList<>();
        types.forEach((type, chambers) -> groups.add(new GroupRow(new GroupKey(name, type),
                chambers.get(0).name(), chambers.size(), chambers.stream().map(ChamberRow::new).toList())));
        return new GroupRow(new GroupKey(name, null), name, count, groups);
    }

    private void updateVisibleRows() {
        List<Row> visible = new ArrayList<>();
        appendVisible(visible, controllers);
        rows = List.copyOf(visible);
    }

    private void appendVisible(List<Row> visible, List<? extends Row> children) {
        for (Row row : children) {
            visible.add(row);
            if (row instanceof GroupRow group && isExpanded(group)) appendVisible(visible, group.children());
        }
    }

    private static Component controllerName(Entry entry) {
        return entry.controllerName() == null ? UNFORMED : entry.controllerName();
    }

    private static boolean matches(Entry entry, String query) {
        return query.isEmpty() || UniversalSearch.contains(entry.name().getString(), query) ||
                UniversalSearch.contains(controllerName(entry).getString(), query) ||
                UniversalSearch.contains(entry.address().pos().toShortString(), query);
    }
}
