package org.gtlcore.gtlcore.client.ae2.graph;

import org.gtlcore.gtlcore.client.ae2.wireless.UniversalSearch;

import appeng.api.stacks.AEKey;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.cgse.core.PlanTopology;

import java.util.BitSet;
import java.util.List;

/** One query over the visible resources in topology order. Resolve localized names on the client thread. */
final class GraphItemSearch {

    private final String query;
    private final List<PlanTopology.Node<AEKey>> nodes;
    private final BitSet filter;
    private final int[] original;
    private final BitSet found = new BitSet();
    private final IntArrayList matches = new IntArrayList();
    private int cursor, selected;

    GraphItemSearch(String query, List<PlanTopology.Node<AEKey>> nodes, BitSet filter) {
        this(query, nodes, filter, null);
    }

    GraphItemSearch(String query, List<PlanTopology.Node<AEKey>> nodes, BitSet filter, int[] original) {
        this.query = query.strip();
        this.nodes = nodes;
        this.filter = filter;
        this.original = original;
    }

    boolean hasQuery(String value) {
        return query.equals(value.strip());
    }

    /** Returns true once, when the first match becomes available. */
    boolean advance() {
        if (cursor >= nodes.size()) return false;
        boolean empty = matches.isEmpty();
        long start = System.nanoTime();
        for (int i = 0; i < 1024 && cursor < nodes.size(); i++) {
            if (i > 0 && (i & 15) == 0 && System.nanoTime() - start >= 750_000L) break;
            var node = nodes.get(cursor++);
            var key = node.resource();
            if (key == null || found.get(node.id()) || filter != null && !filter.get(original == null ? node.id() : original[node.id()])) continue;
            if (UniversalSearch.contains(key.getId().toString(), query) || UniversalSearch.contains(key.getDisplayName().getString(), query)) {
                found.set(node.id());
                matches.add(node.id());
            }
        }
        return empty && !matches.isEmpty();
    }

    int current() {
        return matches.isEmpty() ? -1 : matches.getInt(selected);
    }

    int move(int direction) {
        if (!matches.isEmpty()) selected = Math.floorMod(selected + direction, matches.size());
        return current();
    }

    String status() {
        boolean pending = cursor < nodes.size();
        if (matches.isEmpty()) return pending ? "…" : "0/0";
        return (selected + 1) + "/" + matches.size() + (pending ? "+" : "");
    }
}
