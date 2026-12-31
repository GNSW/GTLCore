// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import org.cgse.core.CountAllocationLayout.Declined;
import org.cgse.core.CountAllocationLayout.Group;
import org.cgse.core.CountAllocationLayout.Input;

/**
 * Candidate-only decomposition of bounded interchangeable allocations into
 * scalar subset sums. Every bin uses the same item weights and shares the
 * remaining item multiplicities. Closing one chosen decomposition is never a
 * proof about the original model. The complete candidate is checked exactly.
 */
final class CountGroupedPartition implements CountContinuation {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private static final class Bin {
        final BigInteger low, high;
        final int[] variables;
        Bin(int[] variables, CountAllocationLayout.Interval range) {
            this.variables = variables;
            low = range.low;
            high = range.high;
        }
    }
    private record Chunk(int group, int quantity, int weight) {}
    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private boolean scalarUsed;
    private final List<Group> groups;
    private final List<Bin> bins = new ArrayList<>();
    private final List<Chunk> chunks = new ArrayList<>();
    private BigInteger[] weights, candidate, counts;
    private BigInteger[] left;
    private int[] parent, used, itemOrder;
    private CountDiophantine scalar;
    private int[] scalarOrder;
    private long scalarMemory;
    private CountSubsetSums sums;
    private BigInteger scalarLow, scalarHigh;
    private long memory, work, signatures;
    private int bin, attempt, chunk, verifyRow;
    private boolean complete, complement, verifying;

    CountGroupedPartition(Input input, CountAllocationLayout layout, PlanningBudget budget, long bytes) {
        this.rows = List.copyOf(input.rows());
        lower = input.low().clone(); upper = input.high().clone();
        this.budget = budget;
        memory = bytes;
        work = budget.workSince(layout.started);
        groups = layout.groups;
        var dimension = layout.dimensions.get(0);
        weights = dimension.toArray(BigInteger[]::new);
        for (var bin : layout.bins) bins.add(new Bin(bin.variables, bin.dimensions.get(dimension)));
        prepare();
    }

    private void prepare() {
        // Predecessor choice must depend on the allocation structure, rather
        // than the order in which recipes or material rows were discovered.
        var order = new Integer[groups.size()];
        for (int g = 0; g < order.length; g++) { charge(); order[g] = g; }
        Arrays.sort(order, (a, b) -> {
            charge(); integer(weights[a], weights[b]);
            int cmp = weights[a].compareTo(weights[b]);
            return cmp != 0 ? cmp : groups.get(a).capacity.compareTo(groups.get(b).capacity);
        });
        itemOrder = Arrays.stream(order).mapToInt(Integer::intValue).toArray();
        bins.sort((a, b) -> {
            charge(); integer(a.low, b.low);
            int cmp = a.low.compareTo(b.low);
            if (cmp != 0) return cmp;
            if (a.high == null || b.high == null) return a.high == b.high ? 0 : a.high == null ? 1 : -1;
            integer(a.high, b.high);
            return a.high.compareTo(b.high);
        });
        left = new BigInteger[groups.size()]; used = new int[groups.size()];
        restart();
    }

    @Override public boolean step() {
        if (complete) return true;
        budget.checkpoint();
        try {
            charge();
            if (verifying) {
                var row = rows.get(verifyRow);
                var sum = BigInteger.ZERO;
                for (var term : row.terms().entrySet()) {
                    charge();
                    integer(term.getValue(), candidate[term.getKey()], sum);
                    sum = sum.add(term.getValue().multiply(candidate[term.getKey()]));
                }
                if (sum.compareTo(row.upper()) > 0) {
                    retry();
                    return complete;
                }
                if (++verifyRow < rows.size()) return false;
                counts = candidate;
                return finish("verified_candidate");
            }
            if (scalar != null) { stepScalar(); return complete; }
            if (sums == null) { beginBin(); return complete; }
            if (sums.refused()) {
                clearTable();
                beginScalar(scalarLow, scalarHigh);
                return complete;
            }
            if (sums.selected() >= 0) { recover(); return complete; }
            if (chunk == chunks.size()) { retry(); return complete; }
            long before = budget.threadTicks();
            signatures += sums.step(chunk, chunks.get(chunk).weight);
            work += charges.add(budget, before);
            if (sums.shifted()) chunk++;
            return false;
        } catch (Declined ignored) { return finish("range_declined"); }
    }

    private void beginBin() {
        Bin target = bins.get((bin + attempt) % bins.size());
        if (bin == bins.size() - 1) {
            for (int g = 0; g < groups.size(); g++) {
                charge();
                candidate[target.variables[g]] = lower[target.variables[g]].add(left[g]);
            }
            verifying = true; verifyRow = 0;
            return;
        }
        var total = BigInteger.ZERO;
        for (int g = 0; g < groups.size(); g++) {
            charge();
            integer(total, weights[g]);
            total = total.add(weights[g].multiply(left[g]));
        }
        var lo = target.low;
        var hi = target.high == null ? total : target.high.min(total);
        var otherLow = BigInteger.ZERO; var otherHigh = BigInteger.ZERO;
        for (int k = bin + 1; k < bins.size(); k++) {
            charge();
            Bin next = bins.get((k + attempt) % bins.size());
            otherLow = otherLow.add(next.low);
            otherHigh = otherHigh.add(next.high == null ? total : next.high);
        }
        lo = lo.max(total.subtract(otherHigh)); hi = hi.min(total.subtract(otherLow));
        if (lo.compareTo(hi) > 0) { retry(); return; }
        // The dense sum table and predecessor indexes are int based.
        // Wide amounts or a larger table than the available memory use
        // the same one-bin interval in the integer kernel.
        var originalLo = lo;
        var originalHi = hi;
        complement = total.subtract(lo).compareTo(hi) < 0;
        if (complement) { lo = total.subtract(originalHi); hi = total.subtract(originalLo); }
        if (hi.compareTo(BigInteger.valueOf(Integer.MAX_VALUE - 1)) > 0) {
            beginScalar(originalLo, originalHi);
            return;
        }
        int floor = lo.intValueExact(), cap = hi.intValueExact();
        chunks.clear();
        for (int i = 0; i < groups.size(); i++) {
            // Explore bin order before changing predecessor order as well.
            // Rotating both together repeatedly misses distinct allocations.
            int g = itemOrder[(i + attempt / bins.size()) % groups.size()];
            if (left[g].bitLength() > 31) {
                beginScalar(originalLo, originalHi);
                return;
            }
            int remaining = left[g].intValueExact();
            for (int size = 1; remaining > 0; size *= 2) {
                charge();
                int take = Math.min(size, remaining); remaining -= take;
                var weight = weights[g].multiply(BigInteger.valueOf(take));
                if (weight.compareTo(BigInteger.valueOf(cap)) <= 0) chunks.add(new Chunk(g, take, weight.intValueExact()));
            }
        }
        scalarLow = originalLo;
        scalarHigh = originalHi;
        sums = new CountSubsetSums(chunks.size(), floor, cap, budget);
        chunk = 0;
    }

    private void recover() {
        Arrays.fill(used, 0);
        for (int sum = sums.selected(); sum > 0;) {
            charge();
            int id = sums.predecessor(sum);
            if (id < 0 || id >= chunks.size()) throw new IllegalStateException("Invalid grouped partition predecessor");
            Chunk item = chunks.get(id);
            used[item.group] += item.quantity;
            sum -= item.weight;
        }
        Bin target = bins.get((bin + attempt) % bins.size());
        for (int g = 0; g < groups.size(); g++) {
            charge();
            int remaining = left[g].intValueExact();
            int value = complement ? remaining - used[g] : used[g];
            if (value < 0 || value > remaining) throw new IllegalStateException("Reused partition stock");
            candidate[target.variables[g]] = lower[target.variables[g]].add(BigInteger.valueOf(value));
            left[g] = left[g].subtract(BigInteger.valueOf(value));
        }
        clearTable(); bin++;
    }

    private void beginScalar(BigInteger lo, BigInteger hi) {
        scalarUsed = true;
        chunks.clear();
        long bytes = 2048L + 1024L * groups.size();
        if (!budget.tryReserve(bytes)) throw new Declined();
        scalarMemory = bytes;
        scalarOrder = new int[groups.size()];
        var low = new BigInteger[groups.size()];
        var high = new BigInteger[groups.size()];
        var positive = new LinkedHashMap<Integer, BigInteger>();
        var negative = new LinkedHashMap<Integer, BigInteger>();
        for (int i = 0; i < groups.size(); i++) {
            charge();
            int g = itemOrder[(i + attempt / bins.size()) % groups.size()];
            scalarOrder[i] = g;
            low[i] = BigInteger.ZERO; high[i] = left[g];
            positive.put(i, weights[g]); negative.put(i, weights[g].negate());
        }
        // The interval includes all other bins' remaining demands. This trial
        // still chooses only one distribution; failure is never a global cut.
        scalar = new CountDiophantine(List.of(new ExactLinearProgram.Constraint(positive, hi),
                new ExactLinearProgram.Constraint(negative, lo.negate())), low, high, budget);
    }

    private void stepScalar() {
        long before = budget.threadTicks(), previousWork = work;
        try {
            if (!scalar.step()) return;
            var values = scalar.counts();
            if (values == null) { retry(); return; }
            Bin target = bins.get((bin + attempt) % bins.size());
            for (int i = 0; i < values.length; i++) {
                budget.check();
                int g = scalarOrder[i];
                if (values[i].signum() < 0 || values[i].compareTo(left[g]) > 0)
                    throw new IllegalStateException("Reused scalar allocation stock");
                candidate[target.variables[g]] = lower[target.variables[g]].add(values[i]);
                left[g] = left[g].subtract(values[i]);
            }
            signatures++;
            clearTable(); bin++;
        } finally { work = previousWork + charges.add(budget, before); }
    }

    private void retry() {
        clearTable();
        // Distinct rotations of destination and predecessor order.
        if (++attempt >= bins.size() * groups.size()) { finish("decompositions_unresolved"); return; }
        restart();
    }
    private void restart() {
        candidate = lower.clone();
        for (int i = 0; i < left.length; i++) { charge(); left[i] = groups.get(i).capacity; }
        bin = 0; verifying = false;
    }
    private boolean finish(String reason) {
        complete = true;
        candidate = null;
        budget.note("count_grouped_partition", reason + "; groups=" + groups.size() + "; bins=" + bins.size() +
                "; attempts=" + Math.min(bins.size() * groups.size(), attempt + 1) + "; scalar=" + scalarUsed + "; work=" + work);
        clearTable();
        return true;
    }
    private void charge() {
        budget.check(); work++;
    }
    private void integer(BigInteger... values) {
        int bits = 0;
        for (var value : values) bits = Math.max(bits, value.bitLength());
        long units = Math.max(1, (bits + 63L) / 64);
        budget.charge(units); work += units;
    }
    private void clearTable() {
        if (scalar != null) { scalar.close(); scalar = null; }
        scalarOrder = null;
        budget.release(scalarMemory); scalarMemory = 0;
        if (sums != null) sums.close();
        sums = null;
        chunks.clear();
    }
    @Override public BigInteger[] counts() { return complete && counts != null ? counts.clone() : null; }
    @Override public boolean matches(List<ExactLinearProgram.Constraint> other, BigInteger[] low, BigInteger[] high) {
        return rows.equals(other) && Arrays.equals(lower, low) && Arrays.equals(upper, high);
    }
    @Override public long work() { return work; }
    @Override public long progress() { return signatures; }
    @Override public void close() { clearTable(); budget.release(memory); memory = 0; }
}
