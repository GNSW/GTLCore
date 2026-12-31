// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.AbstractList;
import java.util.List;
import java.util.Objects;
import java.util.RandomAccess;

/**
 * Persistent order of flat witnesses. A publication shares the previous prefix,
 * including the paid physical words, but never the mutable search cursor.
 * Joining disjoint prefixes and removing a dominated range copy only boundary
 * paths. Redaction is a view, including for publishers on the last work unit.
 */
final class ReceiptOptions<K> extends AbstractList<GraphPlan<K>> implements RandomAccess {
    private static final ReceiptOptions<?> EMPTY = new ReceiptOptions<>();

    private final ReceiptOptions<K> left, right;
    private final GraphPlan<K> value;
    private final int count, height;
    private final long bytes, largest, sample, minimum, tie, repeatedSupports;
    // Payload already funded by the producer of this sequence. Used only
    // within that producer's comparison. It conveys no budget ownership.
    private final long payload;
    private final java.math.BigInteger uniformTotal;
    private final int uniformKeys;
    private final long amountBits, supportBits;
    private enum Exposure {
        ORIGINAL, CONDITIONAL, RESTRICTED;
        Exposure compose(Exposure other) {
            if (this == RESTRICTED || other == RESTRICTED) return RESTRICTED;
            return this == CONDITIONAL ? this : other;
        }
    }
    private final Exposure exposure;

    private ReceiptOptions() {
        left = right = null;
        value = null;
        payload = minimum = tie = repeatedSupports = bytes = largest = sample = count = height = 0;
        uniformTotal = null;
        uniformKeys = -1;
        amountBits = supportBits = 0;
        exposure = Exposure.ORIGINAL;
    }

    private ReceiptOptions(GraphPlan<K> option) { this(option, 0); }

    private ReceiptOptions(GraphPlan<K> option, long payload) {
        this.payload = payload;
        if (!option.alternatives().isEmpty()) throw new IllegalArgumentException("Nested refill frontier");
        left = right = null;
        value = option;
        count = height = 1;
        // A result shell and index nodes, material maps and immutable binding
        // table. Recipes themselves belong to the shared catalogue.
        bytes = Math.max(payload, 640L + 192L * option.recipes().size()
                + 160L * ((long) option.missingExact().size() + option.initialExact().size() + option.seeds().size()));
        minimum = largest = bytes;
        repeatedSupports = 0;
        var indexed = option.missingExact() instanceof ReceiptAmounts<?, ?> a ? a : null;
        uniformTotal = indexed == null ? null : indexed.positiveTotal();
        uniformKeys = uniformTotal == null ? -1 : indexed.size();
        amountBits = indexed == null ? 0 : indexed.amountBit();
        // Put unindexed records in a single collision bucket too.
        // Every leaf then has exactly one bit for pressure sampling.
        supportBits = indexed == null ? 1 : indexed.supportBit();
        tie = sample = ReceiptAmounts.sample(option.missingExact()) ^ Long.rotateLeft(ReceiptAmounts.sample(option.initialExact()), 31);
        exposure = Exposure.ORIGINAL;
    }

    private ReceiptOptions(ReceiptOptions<K> first, ReceiptOptions<K> second) {
        left = first;
        right = second;
        value = null;
        count = Math.addExact(first.count, second.count);
        height = 1 + Math.max(first.height, second.height);
        bytes = Math.addExact(first.bytes, second.bytes);
        payload = Math.addExact(first.payload, second.payload);
        largest = Math.max(first.largest, second.largest);
        sample = first.larger(second) ? first.sample : second.sample;
        uniformTotal = Objects.equals(first.uniformTotal, second.uniformTotal) ? first.uniformTotal : null;
        uniformKeys = first.uniformKeys == second.uniformKeys ? first.uniformKeys : -1;
        amountBits = first.amountBits | second.amountBits;
        supportBits = first.supportBits | second.supportBits;
        repeatedSupports = first.repeatedSupports | second.repeatedSupports | (first.supportBits & second.supportBits);
        var cheapest = first.prefer(second, Long.MAX_VALUE, 0) ? first : second;
        minimum = cheapest.minimum;
        tie = cheapest.tie;
        exposure = Exposure.ORIGINAL;
    }

    private ReceiptOptions(ReceiptOptions<K> original, Exposure scope) {
        left = original.left;
        right = original.right;
        value = original.value;
        count = original.count;
        height = original.height;
        bytes = original.bytes;
        payload = original.payload;
        largest = original.largest;
        sample = original.sample;
        uniformTotal = original.uniformTotal;
        uniformKeys = original.uniformKeys;
        amountBits = original.amountBits;
        supportBits = original.supportBits;
        minimum = original.minimum;
        tie = original.tie;
        repeatedSupports = original.repeatedSupports;
        exposure = scope;
    }

    @SuppressWarnings("unchecked")
    static <K> ReceiptOptions<K> empty() { return (ReceiptOptions<K>) EMPTY; }

    static <K> ReceiptOptions<K> copy(List<GraphPlan<K>> source) {
        if (source instanceof ReceiptOptions<K> list) return list;
        return build(source.iterator(), source.size());
    }

    private static <K> ReceiptOptions<K> build(java.util.Iterator<GraphPlan<K>> values, int n) {
        if (n == 0) return empty();
        if (n == 1) return new ReceiptOptions<>(values.next());
        return new ReceiptOptions<>(build(values, n / 2), build(values, n - n / 2));
    }

    static <K> ReceiptOptions<K> restricted(List<GraphPlan<K>> source) {
        return copy(source).expose(Exposure.RESTRICTED);
    }

    static <K> ReceiptOptions<K> conditional(List<GraphPlan<K>> source) {
        return copy(source).expose(Exposure.CONDITIONAL);
    }

    private ReceiptOptions<K> expose(Exposure outer) {
        var view = exposure.compose(outer);
        return view == exposure || count == 0 ? this : new ReceiptOptions<>(this, view);
    }

    @Override public int size() { return count; }

    // No dominance on the interrupted path. Two owners often relay
    // overlapping ranges of the same persistent archive. Avoid counting
    // paid objects twice, even across repeated cross-publication.
    ReceiptOptions<K> overlay(ReceiptOptions<K> incoming, PlanningBudget budget) {
        if (incoming == this || incoming.isEmpty()) return this;
        if (isEmpty()) return incoming;
        if (exposure == Exposure.ORIGINAL && (incoming == left || incoming == right ||
                left != null && incoming.exposure == Exposure.ORIGINAL &&
                incoming.left == right && incoming.right == left)) return this;
        if (incoming.exposure == Exposure.ORIGINAL && (this == incoming.left || this == incoming.right))
            return incoming;
        if ((amountBits & incoming.amountBits) == 0 || (supportBits & incoming.supportBits) == 0 ||
                budget.yieldRequested()) return concat(incoming);
        // IdentityHashMap uses a power-of-two array of interleaved references.
        // Index only the smaller half and give the workspace back on yield.
        var small = count <= incoming.count ? this : incoming;
        var large = small == this ? incoming : this;
        long scratch = 128L + 64L * small.count;
        try {
            if (!budget.tryReserveSpare(scratch)) return concat(incoming);
            try {
                budget.dispatch();
                var index = new java.util.IdentityHashMap<GraphPlan<K>, Boolean>(small.count);
                if (small.index(index, budget)) {
                    var fresh = large.minus(index, budget);
                    return small == this ? concat(fresh) : fresh.concat(incoming);
                }
            } finally {
                budget.release(scratch);
            }
        } catch (PlanningBudget.Exhausted stopped) {
            // A deadline can interrupt the allocation itself. Both inputs
            // were approved already, so keep unresolved duplicates.
        }
        return concat(incoming);
    }

    private boolean index(java.util.IdentityHashMap<GraphPlan<K>, Boolean> index, PlanningBudget budget) {
        if (budget.yieldRequested()) return false;
        if (value == null) return first().index(index, budget) && last().index(index, budget);
        budget.dispatch();
        index.put(get(0), Boolean.TRUE);
        return true;
    }

    private ReceiptOptions<K> minus(java.util.IdentityHashMap<GraphPlan<K>, Boolean> index,
            PlanningBudget budget) {
        if (budget.yieldRequested()) return this;
        if (value != null) {
            budget.dispatch();
            return index.containsKey(get(0)) ? empty() : this;
        }
        var a = first();
        var b = last();
        var x = a.minus(index, budget);
        var y = b.minus(index, budget);
        return x == a && y == b ? this : x.concat(y);
    }

    // Signatures can exclude a subtree. The two matching bits can also
    // come from different leaves. A false hit on the left must not hide
    // a later equal receipt. Probe on the balanced rope, with no flat index.
    int matching(GraphPlan<?> plan, PlanningBudget budget, java.util.function.IntPredicate match) {
        if (!(plan.missingExact() instanceof ReceiptAmounts<?, ?> bill)) return -1;
        try {
            return matching(0, bill.amountBit(), bill.supportBit(), budget, match);
        } catch (PlanningBudget.Exhausted interrupted) {
            return -1; // the provisional union must keep the unchecked word
        }
    }

    private int matching(int offset, long amount, long keys, PlanningBudget budget,
            java.util.function.IntPredicate match) {
        if ((amountBits & amount) == 0 || (supportBits & keys) == 0) return -1;
        if (value != null) return match.test(offset) ? offset : -1;
        if ((left.amountBits & amount) != 0 && (left.supportBits & keys) != 0) {
            int found = left.matching(offset, amount, keys, budget, match);
            if (found >= 0 || budget.yieldRequested()) return found;
            if ((right.amountBits & amount) == 0 || (right.supportBits & keys) == 0) return -1;
            budget.dispatch();
        }
        return right.matching(offset + left.count, amount, keys, budget, match);
    }

    /**
     * Jump over one whole subtree of certified trades. Nonnegative vectors
     * ordered componentwise can have the same total only if equal. Positive
     * supports of equal size can nest only if identical. An absent signature
     * rules out equality, a hit (including a collision) proves nothing.
     * Inspect at most one root-to-leaf path per turn.
     */
    int skipTrades(int from, GraphPlan<K> offer, PlanningBudget budget) {
        if (!(offer.missingExact() instanceof ReceiptAmounts<?, ?> bill) || bill.positiveTotal() == null)
            return from;
        int base = 0;
        var node = this;
        while (true) {
            if (base == from) {
                budget.wordOperations(0, 1);
                if (node.uniformKeys == bill.size() && (node.supportBits & bill.supportBit()) == 0 ||
                        (node.amountBits & bill.amountBit()) == 0 && bill.positiveTotal().equals(node.uniformTotal))
                    return from + node.count;
            }
            if (node.value != null) return from;
            if (from < base + node.left.count) node = node.left;
            else {
                base += node.left.count;
                node = node.right;
            }
        }
    }

    @Override public GraphPlan<K> get(int index) {
        Objects.checkIndex(index, count);
        var node = this;
        var view = Exposure.ORIGINAL;
        while (node.value == null) {
            view = view.compose(node.exposure);
            if (index < node.left.count) node = node.left;
            else {
                index -= node.left.count;
                node = node.right;
            }
        }
        var plan = node.value;
        return switch (view.compose(node.exposure)) {
            case RESTRICTED -> plan.projectedChoice();
            case CONDITIONAL -> PlanRetention.preview(plan) && !plan.conditionalPreview()
                    ? plan.reportedInDomain(GraphPlan.Result.INCOMPLETE_MODEL, plan.searchNodes(), plan.planningNanos())
                    : plan;
            case ORIGINAL -> plan;
        };
    }

    ReceiptOptions<K> append(GraphPlan<K> option) { return concat(new ReceiptOptions<>(option)); }

    ReceiptOptions<K> append(GraphPlan<K> option, long reserved) {
        return concat(new ReceiptOptions<>(option, reserved));
    }

    long payload() { return payload; }

    private ReceiptOptions<K> first() { return left.expose(exposure); }
    private ReceiptOptions<K> last() { return right.expose(exposure); }

    ReceiptOptions<K> concat(ReceiptOptions<K> other) {
        if (count == 0) return other;
        if (other.count == 0) return this;
        if (height > other.height + 1) return balance(first(), last().concat(other));
        if (other.height > height + 1) return balance(concat(other.first()), other.last());
        return new ReceiptOptions<>(this, other);
    }

    private static <K> ReceiptOptions<K> balance(ReceiptOptions<K> a, ReceiptOptions<K> b) {
        if (a.height > b.height + 1) {
            var x = a.first();
            var y = a.last();
            if (x.height >= y.height) return new ReceiptOptions<>(x, new ReceiptOptions<>(y, b));
            return new ReceiptOptions<>(new ReceiptOptions<>(x, y.first()), new ReceiptOptions<>(y.last(), b));
        }
        if (b.height > a.height + 1) {
            var x = b.first();
            var y = b.last();
            if (x.height <= y.height) return new ReceiptOptions<>(new ReceiptOptions<>(a, x), y);
            return new ReceiptOptions<>(new ReceiptOptions<>(a, x.first()), new ReceiptOptions<>(x.last(), y));
        }
        return new ReceiptOptions<>(a, b);
    }

    ReceiptOptions<K> range(int from, int to) {
        Objects.checkFromToIndex(from, to, count);
        if (from == to) return empty();
        if (from == 0 && to == count) return this;
        if (to <= left.count) return first().range(from, to);
        if (from >= left.count) return last().range(from - left.count, to - left.count);
        return first().range(from, left.count).concat(last().range(0, to - left.count));
    }

    private boolean larger(ReceiptOptions<K> other) {
        return largest > other.largest || largest == other.largest && sample > other.sample;
    }

    // Only an actual allocation shortfall enters here. Group fingerprints
    // influence which optional records survive pressure, never comparison
    // or proof. Collisions may reduce diversity, so report every eviction.
    // Rank leaves, not entire ranges. The largest member of a range
    // can be its only rare one. Letting that entry nominate a sibling
    // would make AVL shape and discovery order bias eviction.
    private static final class Removal {
        int index = -1;
        long bytes, tie;
    }

    // Descend in descending (bytes, sample) order with subtree maxima.
    // Every promising subtree we must revisit instead of accepting its
    // maximum contains a protected singleton. There are at most Long.SIZE
    // such leaves. This bounds the walk even for a very large archive.
    private void choose(long need, long repeated, int start, Removal drop) {
        if (largest < need || repeated != 0 && (supportBits & repeated) == 0 ||
                largest < drop.bytes || largest == drop.bytes && sample <= drop.tie) return;
        if (value != null) {
            drop.index = start;
            drop.bytes = bytes;
            drop.tie = sample;
        } else if (left.larger(right)) {
            left.choose(need, repeated, start, drop);
            right.choose(need, repeated, start + left.count, drop);
        } else {
            right.choose(need, repeated, start + left.count, drop);
            left.choose(need, repeated, start, drop);
        }
    }

    private ReceiptOptions<K> shed(long need, long repeated) {
        var drop = new Removal();
        choose(need, repeated, 0, drop);
        if (drop.index < 0) choose(need, 0, 0, drop);
        return range(0, drop.index).concat(range(drop.index + 1, count));
    }

    private boolean prefer(ReceiptOptions<K> other, long room, long rare) {
        if (minimum > room || other.minimum > room) return minimum <= room;
        boolean a = (supportBits & rare) != 0, b = (other.supportBits & rare) != 0;
        if (a != b) return a;
        return minimum < other.minimum || minimum == other.minimum && tie < other.tie;
    }

    private ReceiptOptions<K> representative(long room, long rare) {
        var branch = this;
        while (branch.value == null)
            branch = branch.left.prefer(branch.right, room, rare) ? branch.first() : branch.last();
        return branch;
    }

    private ReceiptOptions<K> fitting(long room) {
        if (bytes <= room) return this;
        if (minimum > room) return empty();
        if (bytes - largest <= room) return shed(bytes - room, repeatedSupports);

        // Bulk import or reclamation. Keep whole fitting ranges. If both
        // sides are too large, protect a representative from one side
        // before descending into the other. No flat scan at interruption.
        long rare = supportBits & ~repeatedSupports;
        if (left.minimum + right.minimum > room) return representative(room, rare);
        if (left.bytes + right.minimum <= room)
            return first().concat(last().fitting(room - left.bytes));
        if (right.bytes + left.minimum <= room)
            return first().fitting(room - right.bytes).concat(last());
        if (left.prefer(right, room, rare)) {
            var anchor = first().representative(room - right.minimum, rare);
            return anchor.concat(last().fitting(room - anchor.bytes));
        }
        var anchor = last().representative(room - left.minimum, rare);
        return first().fitting(room - anchor.bytes).concat(anchor);
    }

    /** One account per growing archive. Borrowed input belongs to the caller.
     * The winning witness is mandatory and lives outside this optional account. */
    static final class Storage implements AutoCloseable {
        private final PlanningBudget budget;
        private long borrowed = -1, held;
        private boolean limited;

        Storage(PlanningBudget budget) { this.budget = budget; }

        <K> GraphPlan<K> reclaim(GraphPlan<K> plan, long request) {
            if (held == 0 || plan == null || plan.alternatives().isEmpty()) return plan;
            long need = Math.min(held, budget.shortage(request));
            if (need == 0) return plan;
            var all = copy(plan.alternatives());
            var keep = all.fitting(borrowed + (held - need));
            if (all == keep) return plan;
            long balance = Math.max(0, keep.bytes - borrowed);
            budget.release(held - balance);
            held = balance;
            if (!limited) budget.note("refill_archive", "memory_reclaimed");
            limited = true;
            return (plan.alternativesCompared() ? plan.comparedAlternatives(keep) : plan.withAlternatives(keep))
                    .withLimitedAlternatives();
        }

        <K> GraphPlan<K> retain(GraphPlan<K> incumbent, GraphPlan<K> next) {
            if (next == null) return null;
            if (borrowed == -1) borrowed = incumbent == null ? 0 : copy(incumbent.alternatives()).bytes;
            var options = copy(next.alternatives());
            long wanted = Math.max(0, options.bytes - borrowed);
            if (wanted > held && !budget.tryReserveSpare(wanted - held)) {
                long extra = Math.min(wanted - held, budget.availableBytes());
                var kept = options.fitting(borrowed + held + extra);
                long cost = kept.bytes - borrowed - held;
                if (cost > 0) {
                    if (budget.tryReserveSpare(cost)) held += cost;
                    else kept = options.fitting(borrowed + held);
                }
                if (!limited && kept != options) budget.note("refill_archive", "memory_limited");
                limited |= kept != options;
                next = next.alternativesCompared() ? next.comparedAlternatives(kept) : next.withAlternatives(kept);
                wanted = Math.max(0, kept.bytes - borrowed);
            }
            if (held > wanted) budget.release(held - wanted);
            held = wanted;
            return limited ? next.withLimitedAlternatives() : next;
        }

        @Override public void close() {
            budget.release(held);
            held = 0;
        }
    }
}
