// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Exact lazy Cartesian domain. Ordinals are stable within one immutable capture.
 * No live callback, inventory filtering, or Cartesian product is retained here.
 * The owner retains emitted values until close(), which releases their logical
 * reservation along with the domain metadata.
 */
public final class CapturedRecipeDomain<K> implements AutoCloseable {

    private static final BigInteger ONE = BigInteger.ONE;
    private final CapturedRecipe<K> recipe;
    private final PlanningBudget budget;
    private final BigInteger[] choices;
    private BigInteger size = ONE, next = BigInteger.ZERO;
    private long memory, compositionScratch;
    private boolean closed;

    CapturedRecipeDomain(CapturedRecipe<K> recipe, PlanningBudget budget) {
        this.recipe = recipe;
        this.budget = budget;
        try {
            budget.checkpoint();
            reserve(128L + 64L * recipe.inputs().size());
            choices = new BigInteger[recipe.inputs().size()];
            long productBytes = 0;
            for (int slot = 0; slot < choices.length; slot++) {
                budget.compilationCheck();
                var input = recipe.inputs().get(slot);
                if (input.multiplier() <= 0) throw new IllegalArgumentException("Non-positive input multiplier");
                int n = input.candidates().size();
                // A single candidate has one allocation even for a mixed
                // stack. It changes neither the product nor its storage.
                if (n == 1) { choices[slot] = ONE; continue; }
                long bits = mixed(input) ? compositionBits(n, input.multiplier()) : 32;
                // Both the per-slot cardinality and the Cartesian product remain
                // live. Long MIXED cardinalities no longer fit in slot metadata.
                reserve(integerBytes(bits));
                long scratch = mixed(input) ? 256L + 6L * integerBytes(bits + 64) : 0;
                compositionScratch = Math.max(compositionScratch, scratch);
                reserve(scratch);
                try {
                    choices[slot] = mixed(input) ? compositions(n, input.multiplier()) : BigInteger.valueOf(n);
                } finally { release(scratch); }
                // Retain one growing product, not the sum of all obsolete
                // intermediate products (quadratic space for a wide recipe).
                long nextBytes = 64L + (size.bitLength() + (long) choices[slot].bitLength() + 7L) / 8;
                reserve(nextBytes);
                long productScratch = 256L + 8L * integerBytes(size.bitLength() + (long) choices[slot].bitLength() + 64);
                reserve(productScratch);
                try { size = size.multiply(choices[slot]); }
                finally { release(productScratch); }
                budget.release(productBytes);
                memory -= productBytes;
                productBytes = nextBytes;
            }
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    // Search gets a one-way encoding view. Only capture owners and physical
    // verification have a cursor or can resolve an arbitrary ordinal.
    final class Encoder implements AutoCloseable {
        BigInteger ordinal(List<Map<Integer, Long>> allocation) {
            return CapturedRecipeDomain.this.ordinal(allocation);
        }
        BigInteger payable(Function<K, BigInteger> capacity) {
            return CapturedRecipeDomain.this.payable(capacity);
        }
        long resolvedBytes(long slots) { return CapturedRecipeDomain.this.resolvedBytes(slots); }
        long resolveScratch() { return CapturedRecipeDomain.this.resolveScratch(); }
        @Override public void close() { CapturedRecipeDomain.this.close(); }
    }

    Encoder encoder() { return new Encoder(); }

    public BigInteger size() { return size; }

    /** Captured alternatives may themselves have been cut off by the host. */
    public boolean captureComplete() { return !recipe.captureBounded(); }

    public BigInteger coveredPrefix() { return next; }

    public boolean hasNext() { return !closed && next.compareTo(size) < 0; }

    /** Advance only after obtaining the immutable binding for this exact domain. */
    void useSingleton() {
        if (closed || next.signum() != 0 || !size.equals(ONE)) throw new IllegalStateException("Not a fresh singleton");
        next = ONE;
    }

    public CapturedRecipe.Resolved<K> next() {
        if (!hasNext()) throw new NoSuchElementException();
        var result = resolve(next);
        next = next.add(ONE);
        return result;
    }

    /**
     * Select one firing against a private inventory. Null capacity denotes
     * unlimited supply. Failure of this probe is inconclusive. In
     * particular no return, including a reusable read, funds a sibling slot.
     * The original slot coordinates are retained even for mixed stacks.
     */
    BigInteger payable(Function<K, BigInteger> capacity) {
        if (closed) throw new IllegalStateException("Closed candidate domain");
        long scratch = 256L + 192L * choices.length;
        reserve(scratch);
        try {
            var left = new LinkedHashMap<K, BigInteger>();
            var allocation = new ArrayList<Map<Integer, Long>>(choices.length);
            for (var input : recipe.inputs()) {
                budget.check();
                long need = input.multiplier();
                boolean shared = false;
                var selected = new LinkedHashMap<Integer, Long>();
                for (int i = 0; i < input.candidates().size() && need > 0; i++) {
                    budget.check();
                    var stack = input.candidates().get(i).stack();
                    if (stack.amount() <= 0) return null;
                    K key = stack.what();
                    var have = left.get(key);
                    if (have != null) shared = true;
                    else have = capacity.apply(key);
                    var unit = BigInteger.valueOf(stack.amount());
                    if (have != null && have.compareTo(unit) < 0) continue;
                    long take = have == null ? need : have.divide(unit).min(BigInteger.valueOf(need)).longValueExact();
                    if (take <= 0 || take < need && !mixed(input)) continue;
                    reserve(256);
                    scratch += 256;
                    selected.put(i, take);
                    if (have != null) left.put(key, have.subtract(unit.multiply(BigInteger.valueOf(take))));
                    need -= take;
                }
                if (need != 0) {
                    if (!shared) return null;
                    try (var match = rematch((key, maximum) -> capacity.apply(key))) {
                        while (!match.step()) budget.checkpoint();
                        return match.result();
                    }
                }
                allocation.add(selected);
            }
            return ordinal(allocation);
        } finally { release(scratch); }
    }

    CapturedInputAllocation<K> rematch(BiFunction<K, BigInteger, BigInteger> capacity) {
        return CapturedInputAllocation.rematch(recipe, this, capacity, budget);
    }

    /**
     * Starting from one assigned word, substitute each input key wherever
     * it can replace a constrained slot. Pure stacks occupy the first n
     * ranks even for mixed rows. Adding digit offsets therefore covers one
     * or two endpoints per key without building a product or disturbing other slots.
     * This is a proposal cursor, never a domain-coverage statement.
     */
    final class Endpoints implements AutoCloseable {
        private final BigInteger base;
        private final java.util.function.Predicate<K> constrained;
        private final Map<K, Long> stock;
        private final Map<K, BigInteger> unspent = new LinkedHashMap<>();
        private final Map<K, Point> points = new LinkedHashMap<>();
        private boolean funded;
        private BigInteger pending;

        private final class Point {
            int changed = -1;
            BigInteger whole = base, deficit = base;
        }
        private BigInteger remaining, rank, stride = ONE;
        private int slot = choices.length - 1, index;
        private long reserved;
        private Iterator<Point> values;

        Endpoints(BigInteger base, Map<K, Long> stock, java.util.function.Predicate<K> constrained) {
            remaining = this.base = base;
            this.stock = stock;
            this.constrained = constrained;
            reserved = 384L + 8L * integerBytes(size.bitLength() + 1L);
            reserve(reserved);
        }

        boolean collecting() { return slot >= 0; }

        void step() {
            budget.compilationCheck();
            var row = recipe.inputs().get(slot);
            var candidates = row.candidates();
            if (rank == null) {
                var qr = remaining.divideAndRemainder(choices[slot]);
                remaining = qr[0];
                rank = qr[1];
                funded = false;
                if (rank.compareTo(BigInteger.valueOf(candidates.size())) < 0) {
                    var used = candidates.get(rank.intValue()).stack();
                    K key = used.what();
                    if (candidates.size() == 1 || !constrained.test(key)) index = candidates.size();
                    // If the base spends a stack more than once, retain both
                    // endpoints: substitute all uses, or just unpaid slots.
                    if (stock.getOrDefault(key, 0L) > 0 && choices.length > 1) {
                        var available = unspent.get(key);
                        if (available == null) {
                            reserve(192);
                            reserved += 192;
                            available = PlanningInventory.exactAmount(stock, key);
                        }
                        var amount = BigInteger.valueOf(used.amount()).multiply(BigInteger.valueOf(row.multiplier()));
                        funded = available.compareTo(amount) >= 0;
                        unspent.put(key, funded ? available.subtract(amount) : available);
                    }
                }
            }
            if (index == candidates.size()) {
                stride = stride.multiply(choices[slot--]);
                index = 0;
                rank = null;
                return;
            }
            int choice = index++;
            var stack = candidates.get(choice).stack();
            if (stack.amount() > Long.MAX_VALUE / row.multiplier()) return;
            K key = stack.what();
            var digit = BigInteger.valueOf(choice);
            if (digit.equals(rank)) return;
            var point = points.get(key);
            if (point == null) {
                long bytes = 192L + 2L * integerBytes(size.bitLength());
                reserve(bytes);
                reserved += bytes;
                points.put(key, point = new Point());
            }
            if (point.changed == slot) return;
            point.changed = slot;
            var delta = stride.multiply(digit.subtract(rank));
            point.whole = point.whole.add(delta);
            if (!funded) point.deficit = point.deficit.add(delta);
        }

        BigInteger next() {
            if (pending != null) {
                var next = pending;
                pending = null;
                return next;
            }
            if (values == null) values = points.values().iterator();
            if (!values.hasNext()) return null;
            var point = values.next();
            if (point.deficit.equals(base) || point.deficit.equals(point.whole)) return point.whole;
            pending = point.whole;
            return point.deficit;
        }

        @Override public void close() {
            release(reserved);
            reserved = 0;
        }
    }

    /** Restore an independently solved slot allocation to its canonical variant. */
    BigInteger ordinal(List<Map<Integer, Long>> allocation) {
        if (closed) throw new IllegalStateException("Closed candidate domain");
        if (allocation.size() != choices.length) throw new IllegalArgumentException("Slot count differs");
        long terms = 0;
        for (var slot : allocation) { budget.compilationCheck(); terms += slot.size(); }
        long scratch = compositionScratch + 6L * integerBytes(size.bitLength() + 64L) + 128L * terms;
        reserve(scratch);
        try {
            return ordinalReserved(allocation);
        } finally { release(scratch); }
    }

    private BigInteger ordinalReserved(List<Map<Integer, Long>> allocation) {
        BigInteger ordinal = BigInteger.ZERO;
        for (int slot = 0; slot < choices.length; slot++) {
            budget.compilationCheck();
            var input = recipe.inputs().get(slot);
            var selected = allocation.get(slot);
            long copies = 0;
            int candidate = 0;
            for (var e : selected.entrySet()) {
                budget.compilationCheck();
                candidate = e.getKey();
                if (candidate < 0 || candidate >= input.candidates().size() || e.getValue() <= 0)
                    throw new IllegalArgumentException("Invalid slot allocation");
                copies = Math.addExact(copies, e.getValue());
            }
            if (copies != input.multiplier() || (!mixed(input) && selected.size() != 1))
                throw new IllegalArgumentException("Illegal mixing or multiplicity");
            if (choices[slot] != ONE) {
                var index = selected.size() == 1 ? BigInteger.valueOf(candidate)
                        : rank(input, new TreeMap<>(selected));
                ordinal = ordinal.multiply(choices[slot]).add(index);
            }
        }
        return ordinal;
    }

    private BigInteger rank(CapturedRecipe.Input<K> input, TreeMap<Integer, Long> selected) {
        if (selected.size() == 1) return BigInteger.valueOf(selected.firstKey());
        int n = input.candidates().size(), start = 0;
        long left = input.multiplier();
        boolean first = true;
        var rank = BigInteger.valueOf(n);
        for (var e : selected.entrySet()) {
            long minimumTail = first ? 1 : 0;
            for (int at = start; at < e.getKey(); at++)
                rank = rank.add(tails(n - at - 1, minimumTail, left - 1));
            rank = rank.add(tails(n - e.getKey() - 1, minimumTail, left - e.getValue() - 1));
            start = e.getKey() + 1;
            left -= e.getValue();
            first = false;
        }
        return rank;
    }

    /**
     * Fixed physical self-edges cannot survive any ordering. Remove those
     * choices per slot before expanding the product, retaining the ORIGINAL
     * ordinals for binding, replay and coverage. A reusable logical return is
     * absent from recipe.outputs(). Other return/slot interactions still pass
     * through concrete resolution and the all-ports domain check.
     */
    final class AcyclicSlots {
        private final int[][] allowed;
        private final BigInteger[] radices;
        private BigInteger count = ONE;

        private AcyclicSlots() {
            reserve(128L + choices.length * 32L + integerBytes(size.bitLength()));
            allowed = new int[choices.length][];
            radices = choices.clone();
            var physical = new HashSet<K>();
            long scratch = 96L * recipe.outputs().size() + compositionScratch + 6L * integerBytes(size.bitLength() + 64L);
            reserve(scratch);
            try {
                for (var output : recipe.outputs()) {
                    budget.compilationCheck();
                    physical.add(output.what());
                }
                for (int slot = 0; slot < choices.length; slot++) {
                    var input = recipe.inputs().get(slot);
                    int kept = 0;
                    for (var option : input.candidates()) {
                        budget.compilationCheck();
                        if (!physical.contains(option.stack().what())) kept++;
                    }
                    if (kept == 0) {
                        // One representative retains evidence of the excluded
                        // producer for diagnostics. It cannot enter the DAG.
                        count = ONE;
                        return;
                    }
                    if (kept != input.candidates().size()) {
                        reserve(48L + 4L * kept + integerBytes(choices[slot].bitLength()));
                        var indexes = allowed[slot] = new int[kept];
                        int position = 0;
                        for (int i = 0; i < input.candidates().size(); i++) {
                            budget.compilationCheck();
                            if (!physical.contains(input.candidates().get(i).stack().what())) indexes[position++] = i;
                        }
                        radices[slot] = mixed(input) ? compositions(kept, input.multiplier()) : BigInteger.valueOf(kept);
                    }
                    count = count.multiply(radices[slot]);
                }
            } finally { release(scratch); }
        }

        BigInteger size() { return count; }

        BigInteger original(BigInteger position) {
            long scratch = compositionScratch + 8L * integerBytes(size.bitLength() + 64L);
            reserve(scratch);
            try {
                BigInteger ordinal = BigInteger.ZERO, stride = ONE;
                for (int slot = choices.length - 1; slot >= 0; slot--) {
                    budget.compilationCheck();
                    var qr = position.divideAndRemainder(radices[slot]);
                    position = qr[0];
                    var choice = qr[1];
                    int[] indexes = allowed[slot];
                    if (indexes != null) {
                        if (choice.compareTo(BigInteger.valueOf(indexes.length)) < 0)
                            choice = BigInteger.valueOf(indexes[choice.intValueExact()]);
                        else {
                            var input = recipe.inputs().get(slot);
                            long bytes = 112L * Math.min(input.multiplier(), indexes.length);
                            reserve(bytes);
                            try {
                                var selected = new TreeMap<Integer, Long>();
                                unrankMixed(indexes.length, input.multiplier(), choice, (i, copies) -> selected.put(indexes[i], copies));
                                choice = rank(input, selected);
                            } finally { release(bytes); }
                        }
                    }
                    ordinal = ordinal.add(choice.multiply(stride));
                    stride = stride.multiply(choices[slot]);
                }
                return ordinal;
            } finally { release(scratch); }
        }
    }

    AcyclicSlots acyclicSlots() {
        if (size.compareTo(ONE) <= 0) return null;
        long before = memory;
        var projection = new AcyclicSlots();
        if (!projection.size().equals(size)) return projection;
        release(memory - before);
        return null;
    }

    /**
     * Exchange the last differing slot of two valid bindings. The digit is
     * the entire slot (including a mixed composition), never a single item.
     * With fewer than two differing slots the exchange would just permute
     * the firings. Neither lookup changes the covered prefix.
     */
    BigInteger exchangeShift(BigInteger a, BigInteger b) {
        if (size.bitLength() > 4096) return BigInteger.ZERO;
        BigInteger stride = ONE;
        for (int i = choices.length - 1; i >= 0 && !a.equals(b); i--) {
            budget.compilationCheck();
            var left = a.divideAndRemainder(choices[i]);
            var right = b.divideAndRemainder(choices[i]);
            if (!left[1].equals(right[1])) return left[0].equals(right[0]) ? BigInteger.ZERO :
                    right[1].subtract(left[1]).multiply(stride);
            stride = stride.multiply(choices[i]);
            a = left[0]; b = right[0];
        }
        return BigInteger.ZERO;
    }

    /** Random access does not claim coverage of the skipped ordinals. */
    public CapturedRecipe.Resolved<K> resolve(BigInteger ordinal) {
        return resolve(ordinal, CapturedRecipe.Resolved::new);
    }

    // Bind the fresh slot/output builders directly. The public recipe
    // constructor already validates and freezes its physical inputs.
    GraphRecipe<K> bind(BigInteger ordinal, String id, String binding) {
        return resolve(ordinal, (slots, outputs) -> new GraphRecipe<>(id, binding, slots, outputs));
    }

    private <T> T resolve(BigInteger ordinal, BiFunction<List<GraphRecipe.Slot<K>>, Map<K, Long>, T> build) {
        if (closed) throw new IllegalStateException("Closed candidate domain");
        if (ordinal.signum() < 0 || ordinal.compareTo(size) >= 0) throw new IndexOutOfBoundsException(ordinal.toString());
        budget.compilationCheck();
        long scratch = resolveScratch();
        reserve(scratch);
        try {
            return resolveReserved(ordinal, build);
        } finally { release(scratch); }
    }

    long resolveScratch() {
        return compositionScratch + 6L * integerBytes(size.bitLength() + 64L) + 64L * choices.length;
    }

    /** Stack-scoped resolution only. No other retained domain allocation may
     * intervene before the caller takes ownership of the reservation. */
    long markResolved() {
        if (closed) throw new IllegalStateException("Closed candidate domain");
        return memory;
    }

    /** Transfer without temporarily releasing the shared planning account.
     * The recipient releases exactly the returned bytes at end of use. */
    long transferResolved(long mark) {
        if (closed) throw new IllegalStateException("Closed candidate domain");
        if (mark <= 0 || mark > memory) throw new IllegalArgumentException("Invalid resolution mark");
        long bytes = memory - mark;
        memory = mark;
        return bytes;
    }

    long resolvedBytes() {
        long maxSlots = 0;
        for (var input : recipe.inputs()) maxSlots += mixed(input) ? Math.min(input.multiplier(), input.candidates().size()) : 1;
        return resolvedBytes(maxSlots);
    }

    long resolvedBytes(long maxSlots) {
        // Includes resolved slots/returns, GraphRecipe's aggregate maps, and index references.
        return 512L + 256L * (maxSlots + recipe.outputs().size()) + 16L * choices.length;
    }

    private <T> T resolveReserved(BigInteger ordinal, BiFunction<List<GraphRecipe.Slot<K>>, Map<K, Long>, T> build) {
        long mark = memory;
        reserve(resolvedBytes(choices.length));
        try {
            BigInteger[] selected = ordinal.signum() == 0 ? null : new BigInteger[choices.length];
            for (int slot = choices.length - 1; slot >= 0 && ordinal.signum() > 0; slot--) {
                budget.compilationCheck();
                if (choices[slot] == ONE) continue;
                BigInteger[] qr = ordinal.divideAndRemainder(choices[slot]);
                selected[slot] = qr[1];
                ordinal = qr[0];
            }
            var slots = new ArrayList<GraphRecipe.Slot<K>>(choices.length);
            var outputs = new LinkedHashMap<K, Long>();
            for (var output : recipe.outputs()) {
                budget.compilationCheck();
                outputs.merge(output.what(), output.amount(), CheckedAmounts::add);
            }
            for (int slot = 0; slot < choices.length; slot++) {
                var input = recipe.inputs().get(slot);
                var candidates = input.candidates();
                BigInteger rank = selected == null || selected[slot] == null ? BigInteger.ZERO : selected[slot];
                if (rank.compareTo(BigInteger.valueOf(candidates.size())) < 0) {
                    add(slots, outputs, slot, candidates.get(rank.intValueExact()), input.multiplier());
                } else {
                    int index = slot;
                    unrankMixed(candidates.size(), input.multiplier(), rank,
                            (at, copies) -> add(slots, outputs, index, candidates.get(at), copies));
                }
            }
            return build.apply(slots, outputs);
        } catch (RuntimeException | Error failure) {
            release(memory - mark);
            throw failure;
        }
    }

    private void add(List<GraphRecipe.Slot<K>> slots, LinkedHashMap<K, Long> outputs, int slot,
                     CapturedRecipe.Candidate<K> candidate, long copies) {
        budget.compilationCheck();
        long amount = CheckedAmounts.multiply(candidate.stack().amount(), copies);
        if (slots.size() >= choices.length) reserve(256L);
        slots.add(new GraphRecipe.Slot<>(candidate.stack().what(), amount, slot, candidate.configuration(), candidate.reusable()));
        if (candidate.reusable()) outputs.merge(candidate.stack().what(), amount, CheckedAmounts::add);
        if (candidate.remaining() != null) outputs.merge(candidate.remaining(), copies, CheckedAmounts::add);
    }

    private interface Selection { void add(int at, long copies); }

    /** Singles precede the descending-copy DFS of mixed weak compositions. */
    private void unrankMixed(int n, long left, BigInteger rank, Selection selection) {
        rank = rank.subtract(BigInteger.valueOf(n));
        int start = 0;
        boolean first = true;
        while (left > 0) {
            boolean found = false;
            for (int at = start; at < n && !found; at++) {
                budget.compilationCheck();
                int remaining = n - at - 1;
                long minimumTail = first ? 1 : 0;
                BigInteger block = tails(remaining, minimumTail, left - 1);
                if (rank.compareTo(block) >= 0) { rank = rank.subtract(block); continue; }
                long low = minimumTail, high = left - 1;
                while (low < high) {
                    budget.compilationCheck();
                    long middle = low + (high - low) / 2;
                    if (rank.compareTo(tails(remaining, minimumTail, middle)) < 0) high = middle;
                    else low = middle + 1;
                }
                rank = rank.subtract(tails(remaining, minimumTail, low - 1));
                selection.add(at, left - low);
                left = low;
                start = at + 1;
                first = false;
                found = true;
            }
            if (!found) throw new IllegalStateException("Invalid mixed candidate rank");
        }
    }

    private boolean mixed(CapturedRecipe.Input<K> input) {
        return recipe.mixed(input) && input.candidates().size() > 1;
    }

    /** Sum weak-composition blocks over a tail-copy interval, never over each copy. */
    private BigInteger tails(int candidates, long from, long through) {
        budget.compilationCheck();
        if (through < from) return BigInteger.ZERO;
        if (candidates == 0) return from == 0 ? ONE : BigInteger.ZERO;
        BigInteger total = compositions(candidates + 1, through);
        return from == 0 ? total : total.subtract(compositions(candidates + 1, from - 1));
    }

    private BigInteger compositions(int candidates, long copies) {
        if (copies == 0) return ONE;
        if (candidates == 0) return BigInteger.ZERO;
        BigInteger count = ONE;
        long terms = Math.min(copies, candidates - 1L);
        BigInteger base = BigInteger.valueOf(copies).add(BigInteger.valueOf(candidates - 1L - terms));
        for (int k = 1; k <= terms; k++) {
            budget.compilationCheck();
            count = count.multiply(base.add(BigInteger.valueOf(k))).divide(BigInteger.valueOf(k));
        }
        return count;
    }

    /** Binomial numerator bound, computed without allocating a large integer first. */
    private static long compositionBits(int candidates, long copies) {
        long terms = Math.min(copies, Math.max(0, candidates - 1L));
        int topBits = Math.max(64 - Long.numberOfLeadingZeros(copies),
                32 - Integer.numberOfLeadingZeros(Math.max(0, candidates - 1))) + 1;
        return Math.max(1, terms * topBits);
    }

    private static long integerBytes(long bits) { return 64L + (bits + 7L) / 8; }

    private void reserve(long bytes) {
        budget.reserve(bytes);
        memory += bytes;
    }

    private void release(long bytes) {
        budget.release(bytes);
        memory -= bytes;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        budget.release(memory);
        memory = 0;
    }
}
