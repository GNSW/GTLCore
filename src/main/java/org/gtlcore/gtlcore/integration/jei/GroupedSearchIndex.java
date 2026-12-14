package org.gtlcore.gtlcore.integration.jei;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import mezz.jei.api.search.ISearchStorage;
import mezz.jei.api.search.ISearchStorageBuilder;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** One PinIn suffix insertion per distinct string, retaining JEI's original insertion order. */
public final class GroupedSearchIndex<T> implements ISearchStorageBuilder<T>, ISearchStorage<T> {

    private static final class Matches {

        private final int first;
        private IntArrayList more;

        private Matches(int first) {
            this.first = first;
        }

        private void add(int index) {
            if (more == null) more = new IntArrayList(2);
            more.add(index);
        }
    }

    private final ISearchStorage<Matches> tree;
    private final ArrayList<T> elements = new ArrayList<>();
    private Map<String, Matches> groups = new HashMap<>();

    private GroupedSearchIndex(ISearchStorage<Matches> tree) {
        this.tree = tree;
    }

    @SuppressWarnings("unchecked")
    public static <T> GroupedSearchIndex<T> create(ISearchStorage<?> emptyTree) {
        return new GroupedSearchIndex<>((ISearchStorage<Matches>) emptyTree);
    }

    @Override
    public void put(String key, T element) {
        int index = elements.size();
        Matches matches = groups == null ? null : groups.get(key);
        if (matches == null) {
            matches = new Matches(index);
            tree.put(key, matches);
            if (groups != null) groups.put(key, matches);
        } else {
            matches.add(index);
        }
        elements.add(element);
    }

    @Override
    public ISearchStorage<T> build() {
        // Discard the full text keys. JEI can still add entries after initial construction.
        groups = null;
        return this;
    }

    @Override
    public void getSearchResults(String query, Consumer<Collection<T>> output) {
        tree.getSearchResults(query, hits -> expand(hits, output));
    }

    @Override
    public void getAllElements(Consumer<Collection<T>> output) {
        tree.getAllElements(hits -> expand(hits, output));
    }

    private void expand(Collection<Matches> hits, Consumer<Collection<T>> output) {
        var selected = new BitSet();
        for (Matches hit : hits) {
            selected.set(hit.first);
            if (hit.more != null) {
                for (int i = 0; i < hit.more.size(); i++) selected.set(hit.more.getInt(i));
            }
        }
        var result = new ArrayList<T>(selected.cardinality());
        for (int i = selected.nextSetBit(0); i >= 0; i = selected.nextSetBit(i + 1)) {
            result.add(elements.get(i));
        }
        output.accept(result);
    }

    @Override
    public String statistics() {
        return tree.statistics();
    }
}
