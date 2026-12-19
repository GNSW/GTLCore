package org.gtlcore.gtlcore.integration.jei;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2IntLinkedOpenHashMap;
import mezz.jei.api.search.ISearchStorage;
import mezz.jei.api.search.ISearchStorageBuilder;
import mezz.jei.api.search.ISearchStorageBuilderFactory;
import mezz.jei.common.search.SearchStorageBuilderAdapter;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ForkJoinPool;
import java.util.function.Consumer;

/** Build independent PinIn suffix trees while JEI extracts names and tooltip strings. */
public final class GroupedSearchIndex<T> implements ISearchStorageBuilder<T>, ISearchStorage<T> {

    private static final int BATCH_SIZE = 256;

    private record Term(String text, int first) {}

    private static final class Shard {

        private final ISearchStorage<Integer> tree;
        private CompletableFuture<Void> pending = CompletableFuture.completedFuture(null);

        @SuppressWarnings("unchecked")
        private Shard(ISearchStorage<?> tree) {
            this.tree = (ISearchStorage<Integer>) tree;
        }

        private void append(List<Term> batch) {
            // Single writer per tree. Workers never see a JEI element or the mutable postings.
            pending = pending.thenRunAsync(() -> {
                for (Term term : batch) tree.put(term.text, term.first);
            }, ForkJoinPool.commonPool());
        }
    }

    private final List<Shard> shards = new ArrayList<>();
    private final ArrayList<T> elements = new ArrayList<>();
    private final IntArrayList next = new IntArrayList();
    private final String id;
    private ISearchStorageBuilderFactory factory;
    private Object2IntLinkedOpenHashMap<String> groups = new Object2IntLinkedOpenHashMap<>();
    private List<Term> batch = new ArrayList<>(BATCH_SIZE);
    private int cursor;
    private int parallelism = Math.max(1, Math.min(8, ForkJoinPool.getCommonPoolParallelism()));

    private GroupedSearchIndex(ISearchStorage<?> tree, ISearchStorageBuilderFactory factory, String id) {
        groups.defaultReturnValue(-1);
        shards.add(new Shard(tree));
        this.factory = factory;
        this.id = id;
    }

    public static <T> GroupedSearchIndex<T> create(ISearchStorage<?> emptyTree, ISearchStorageBuilderFactory factory, String id) {
        return new GroupedSearchIndex<>(emptyTree, factory, id);
    }

    @Override
    public void put(String key, T element) {
        int index = elements.size();
        elements.add(element);
        if (groups == null) {
            // JEI can add live entries after the initial build.
            next.add(-1);
            shards.get(0).tree.put(key, index);
            return;
        }
        int first = groups.putIfAbsent(key, index);
        if (first >= 0) {
            // Splice the duplicate immediately after its representative.
            next.add(next.set(first, index));
            return;
        }
        next.add(-1);
        batch.add(new Term(key, index));
        if (batch.size() == BATCH_SIZE) flush();
    }

    public void flush() {
        if (batch.isEmpty()) return;
        if (cursor == shards.size()) {
            // Create the trees on the caller thread. JECharacters tracks their
            // lifetime in a shared registry and applies its current settings.
            var tree = newTree();
            if (tree == null) {
                parallelism = shards.size();
                cursor = 0;
            } else {
                shards.add(new Shard(tree));
            }
        }
        shards.get(cursor).append(batch);
        cursor = (cursor + 1) % parallelism;
        batch = new ArrayList<>(BATCH_SIZE);
    }

    private ISearchStorage<?> newTree() {
        var builder = factory.create(id);
        if (builder.getClass() != SearchStorageBuilderAdapter.class) return null;
        ISearchStorage<?> tree = builder.build();
        if (tree.getClass() != shards.get(0).tree.getClass()) return null;
        for (Shard shard : shards) if (shard.tree == tree) return null;
        return tree;
    }

    @Override
    public ISearchStorage<T> build() {
        if (groups == null) return this;
        try {
            flush();
            CompletableFuture.allOf(shards.stream().map(s -> s.pending).toArray(CompletableFuture[]::new)).join();
        } catch (CompletionException failed) {
            // Do not publish a partial tree. Retry on the calling thread using
            // the original encounter order and propagate a second failure.
            var tree = newTree();
            if (tree == null) throw failed;
            shards.clear();
            var replacement = new Shard(tree);
            for (var entry : groups.object2IntEntrySet()) {
                replacement.tree.put(entry.getKey(), entry.getIntValue());
            }
            shards.add(replacement);
        } finally {
            groups = null;
            batch = null;
            factory = null;
        }
        return this;
    }

    @Override
    public void getSearchResults(String query, Consumer<Collection<T>> output) {
        var selected = new BitSet();
        for (Shard shard : shards) shard.tree.getSearchResults(query, hits -> mark(hits, selected));
        expand(selected, output);
    }

    @Override
    public void getAllElements(Consumer<Collection<T>> output) {
        var selected = new BitSet();
        for (Shard shard : shards) shard.tree.getAllElements(hits -> mark(hits, selected));
        expand(selected, output);
    }

    private void mark(Collection<Integer> hits, BitSet selected) {
        for (int hit : hits) {
            for (int i = hit; i >= 0; i = next.getInt(i)) selected.set(i);
        }
    }

    private void expand(BitSet selected, Consumer<Collection<T>> output) {
        var result = new ArrayList<T>(selected.cardinality());
        for (int i = selected.nextSetBit(0); i >= 0; i = selected.nextSetBit(i + 1)) {
            result.add(elements.get(i));
        }
        output.accept(result);
    }

    @Override
    public String statistics() {
        return String.join(", ", shards.stream().map(s -> s.tree.statistics()).toList());
    }
}
