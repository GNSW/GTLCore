// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import org.cgse.core.CountAllocationLayout.Bin;
import org.cgse.core.CountAllocationLayout.Declined;
import org.cgse.core.CountAllocationLayout.Group;

/**
 * Candidate decomposition of interchangeable allocations with several conserved
 * quantities. Each bin reuses exact affine/kernel search and reconsiders finite
 * matching after previous allocations shrink the domain. A failed bin says
 * nothing about another decomposition.
 */
final class CountVectorPartition implements CountContinuation {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final List<Group> groups;
    private final List<Bin> bins;
    private final List<List<BigInteger>> dimensions;
    private BigInteger[] remaining, candidate, counts;
    private int[] order;
    private CountAffineLattice affine;
    private CountAffineLattice alternatives;
    private enum Strategy { AFFINE, MATCH, RELAXED, CENTERED }
    private AnytimeQueue choices;
    private boolean repairsDeferred;
    record Residual(int destination, List<BigInteger> capacities) {
        Residual { capacities = List.copyOf(capacities); }
        Residual(int destination, BigInteger[] remaining) { this(destination, List.of(remaining)); }
    }
    private final Set<Residual> rejectedResiduals = new HashSet<>();
    private Residual residualKey;
    private CountMeetInMiddle matching;
    private CountVectorNeighborhood relaxed, centered;
    private List<ExactLinearProgram.Constraint> projected;
    private BigInteger[] binLower, binUpper;
    private long memory, work, completedProgress;
    private int bin, verified;
    private long attempt;
    private boolean complete, verifying;

    CountVectorPartition(CountAllocationLayout.Input input, CountAllocationLayout layout, PlanningBudget budget,
                         long bytes) {
        rows = List.copyOf(input.rows());
        lower = input.low().clone();
        upper = input.high().clone();
        this.budget = budget;
        memory = bytes;
        groups = layout.groups;
        bins = layout.bins;
        dimensions = layout.dimensions;
        prepare(layout);
        work = charges.add(budget, layout.started);
        budget.note("count_vector_partition", "admitted; groups=" + groups.size() +
                "; bins=" + bins.size() + "; dimensions=" + dimensions.size());
    }

    boolean initial() { return !complete && attempt == 0; }

    private void prepare(CountAllocationLayout layout) {
        // Use the same dimension order for grouping, targets and the rows
        // intersected by each residual basis. Sorting columns alone still
        // left affine elimination sensitive to the input row permutation.
        var spread = new IdentityHashMap<List<BigInteger>, BigInteger>();
        for (var vector : dimensions) {
            BigInteger greatest = BigInteger.ZERO;
            for (var x : vector) {
                layout.prepareCheck(); greatest = greatest.max(x);
            }
            spread.put(vector, greatest);
        }
        dimensions.sort((x, y) -> spread.get(y).compareTo(spread.get(x)));
        for (var target : bins) target.target = new BigInteger[dimensions.size()];
        var totals = new BigInteger[dimensions.size()];
        for (int d = 0; d < dimensions.size(); d++) {
            var vector = dimensions.get(d); var total = BigInteger.ZERO;
            for (int g = 0; g < groups.size(); g++) {
                layout.prepareCheck(); integer(total, vector.get(g)); total = total.add(vector.get(g).multiply(groups.get(g).capacity));
            }
            totals[d] = total;
            for (var target : bins) {
                var own = target.dimensions.get(vector); var lo = own.low;
                var hi = own.high == null ? total : own.high.min(total);
                var otherLow = BigInteger.ZERO; var otherHigh = BigInteger.ZERO;
                for (var other : bins) if (other != target) {
                    layout.prepareCheck(); var interval = other.dimensions.get(vector);
                    otherLow = otherLow.add(interval.low); otherHigh = otherHigh.add(interval.high == null ? total : interval.high);
                }
                lo = lo.max(total.subtract(otherHigh)); hi = hi.min(total.subtract(otherLow));
                // Exact targets avoid treating arbitrary slack endpoints as
                // the only feasible allocation. Saturation itself stays local.
                if (!lo.equals(hi) || lo.signum() < 0) throw new Declined();
                target.target[d] = lo;
            }
        }
        // Spend the smallest resource shares first. More quantities
        // remain available for the exact residual searches. Comparing
        // relative loads is invariant under a change of each row's units.
        var pressure = new java.util.IdentityHashMap<Bin, Integer>();
        for (var target : bins) {
            int peak = 0;
            for (int i = 1; i < dimensions.size(); i++) {
                layout.prepareCheck();
                integer(target.target[i], totals[peak], target.target[peak], totals[i]);
                if (target.target[i].multiply(totals[peak]).compareTo(target.target[peak].multiply(totals[i])) > 0) peak = i;
            }
            pressure.put(target, peak);
        }
        bins.sort((x, y) -> {
            layout.prepareCheck();
            int i = pressure.get(x), j = pressure.get(y);
            integer(x.target[i], totals[j], y.target[j], totals[i]);
            return x.target[i].multiply(totals[j]).compareTo(y.target[j].multiply(totals[i]));
        });
        var sorted = new Integer[groups.size()]; for (int g = 0; g < sorted.length; g++) sorted[g] = g;
        Arrays.sort(sorted, (a, b) -> {
            layout.prepareCheck();
            for (var vector : dimensions) { int cmp = vector.get(a).compareTo(vector.get(b)); if (cmp != 0) return cmp; }
            return groups.get(a).capacity.compareTo(groups.get(b).capacity);
        });
        order = Arrays.stream(sorted).mapToInt(Integer::intValue).toArray();
        restart();
    }

    @Override public boolean step() {
        if (complete) return true;
        budget.checkpoint();
        long before = budget.threadTicks();
        try {
            budget.check();
            if (verifying) {
                var row = rows.get(verified); var total = BigInteger.ZERO;
                for (var term : row.terms().entrySet()) {
                    budget.check(); integer(total, term.getValue(), candidate[term.getKey()]);
                    total = total.add(term.getValue().multiply(candidate[term.getKey()]));
                }
                if (total.compareTo(row.upper()) > 0) {
                    retry();
                    return complete;
                }
                if (++verified < rows.size()) return false;
                counts = candidate;
                return finish("verified_candidate");
            }
            if (bin == bins.size() - 1) {
                var target = currentBin();
                for (int g = 0; g < groups.size(); g++) { budget.check(); candidate[target.variables[g]] = lower[target.variables[g]].add(remaining[g]); }
                verifying = true; return false;
            }
            if (choices == null) {
                residualKey = bin > 0 ? residualKey() : null;
                if (residualKey != null && rejectedResiduals.contains(residualKey)) {
                    budget.note("count_vector_residual", "exact_conflict_reused; bin=" + bin);
                    retry(); return complete;
                }
                beginBin(); return false;
            }
            var ticket = choices.select();
            if (ticket == null) { closeBin(); retry(); return complete; }
            var strategy = (Strategy) ticket.key();
            BigInteger[] found;
            try (var turn = ticket.begin()) {
                if (strategy == Strategy.MATCH) {
                    if (matching == null) matching = new CountMeetInMiddle(projected, binLower, binUpper, budget);
                    if (!matching.step()) return false;
                    found = matching.counts();
                    boolean impossible = matching.infeasible();
                    if (impossible) {
                        if (bin == 0) { closeBin(); return finish("unreachable_bin"); }
                        // Local to the exact remaining capacities, target and
                        // immutable column weights. Never a proof for other bins.
                        if (residualKey != null && !rejectedResiduals.contains(residualKey)) {
                        long bytes = 192L + 8L * groups.size();
                        for (var capacity : remaining) {
                            budget.operation(PlanningBudget.Operation.SCAN, 1);
                            bytes += 64L + ((capacity.bitLength() + 7L) >>> 3);
                        }
                            if (budget.tryReserveSpare(bytes)) { memory += bytes; rejectedResiduals.add(residualKey); }
                        }
                        closeBin(); retry(); return complete;
                    }
                } else if (strategy == Strategy.AFFINE) {
                    // When the compact neighborhood already saves space
                    // over the full basis, let it compete from the first visit.
                    if (repairsDeferred && !affine.recovering()) turn.focus();
                    if (!affine.step()) {
                        if (affine.recovering()) offerRepairs();
                        return false;
                    }
                    found = affine.counts();
                    if (found == null) offerRepairs();
                } else {
                    if (strategy == Strategy.RELAXED && relaxed == null)
                        relaxed = CountVectorNeighborhood.create(projected, binLower, binUpper, budget);
                    if (strategy == Strategy.CENTERED && centered == null) {
                        centered = CountVectorNeighborhood.centered(projected, binLower, binUpper, budget);
                    }
                    var search = strategy == Strategy.RELAXED ? relaxed : centered;
                    if (search != null && !search.step()) return false;
                    found = search == null ? null : search.counts();
                }
                ticket.finish();
            }
            if (found == null) {
                if (strategy == Strategy.MATCH) { completedProgress += matching.progress(); matching.close(); matching = null; }
                if (strategy == Strategy.AFFINE) { completedProgress += affine.progress(); affine.close(); affine = null; }
                if (strategy == Strategy.CENTERED && centered != null) { completedProgress += centered.progress(); centered.close(); centered = null; }
                if (strategy == Strategy.RELAXED && relaxed != null) { completedProgress += relaxed.progress(); relaxed.close(); relaxed = null; }
                return false;
            }
            if (bin == 0 && affine != null) {
                // Keep a paid-for first-bin basis, even when another peer
                // proposed this candidate. Resume it if a later bin blocks.
                alternatives = affine;
                affine = null;
            }
            closeBin();
            var target = currentBin();
            for (int i = 0; i < order.length; i++) {
                budget.check(); int g = groupAt(i);
                if (found[i].signum() < 0 || found[i].compareTo(remaining[g]) > 0) throw new IllegalStateException("Allocation outside multiplicity");
                candidate[target.variables[g]] = lower[target.variables[g]].add(found[i]); remaining[g] = remaining[g].subtract(found[i]);
            }
            bin++; completedProgress++; return false;
        } finally {
            work += charges.add(budget, before);
        }
    }

    private Bin currentBin() { return bins.get((int) ((bin + attempt) % bins.size())); }
    private int groupAt(int i) { return order[(int) ((i + attempt / bins.size()) % order.length)]; }
    private void beginBin() {
        projected = new ArrayList<>(); var target = currentBin();
        var lo = new BigInteger[order.length]; var hi = new BigInteger[order.length]; Arrays.fill(lo, BigInteger.ZERO);
        for (int i = 0; i < order.length; i++) { budget.check(); hi[i] = remaining[groupAt(i)]; }
        for (int d = 0; d < dimensions.size(); d++) for (int sign = 1; sign >= -1; sign -= 2) {
            var terms = new TreeMap<Integer, BigInteger>();
            for (int i = 0; i < order.length; i++) {
                budget.check(); var a = dimensions.get(d).get(groupAt(i)); terms.put(i, sign > 0 ? a : a.negate());
            }
            projected.add(new ExactLinearProgram.Constraint(terms, sign > 0 ? target.target[d] : target.target[d].negate()));
        }
        binLower = lo; binUpper = hi;
        choices = new AnytimeQueue(budget);
        if (CountMeetInMiddle.supports(projected, lo, hi, budget)) choices.add(Strategy.MATCH);
        int active = 0;
        for (var end : hi) if (end.signum() > 0) active++;
        repairsDeferred = active >= 2;
        if (CountVectorNeighborhood.savesBasisSpace(active, (long) projected.size() * order.length)) offerRepairs();
        affine = new CountAffineLattice(projected, lo, hi, budget).enumerateBox();
        choices.add(Strategy.AFFINE);
        // A half-box target can exhaust a shared capacity too early.
        // Prefer an interior split only when every live bin could take
        // a positive share of every group. Bounds remain unchanged.
        if (bins.size() - bin > 2) {
            var shares = BigInteger.valueOf(bins.size() - bin);
            var center = new BigInteger[hi.length];
            for (int i = 0; i < hi.length; i++) {
                if (hi[i].compareTo(shares) < 0) { center = null; break; }
                integer(hi[i], shares);
                center[i] = hi[i].divide(shares);
            }
            if (center != null) affine.interior(center);
        }
    }

    private void offerRepairs() {
        if (!repairsDeferred) return;
        choices.add(Strategy.CENTERED);
        choices.add(Strategy.RELAXED);
        repairsDeferred = false;
    }

    private void retry() {
        if (alternatives != null) {
            if (alternatives.counts() == null || alternatives.nextCandidate()) {
                restart();
                affine = alternatives;
                alternatives = null;
                choices = new AnytimeQueue(budget);
                choices.add(Strategy.AFFINE);
                return;
            }
            completedProgress += alternatives.progress();
            alternatives.close(); alternatives = null;
        }
        if (++attempt >= (long) groups.size() * bins.size()) { finish("decompositions_unresolved"); return; }
        restart();
    }
    private Residual residualKey() {
        // Keep exact, immutable source multiplicities in original group
        // order. A rejection is specific to this bin and this stock.
        budget.charge(remaining.length);
        return new Residual((int) ((bin + attempt) % bins.size()), remaining);
    }

    private void restart() {
        // Every accepted allocation writes all representatives. Fixed
        // coordinates and their unused aliases stay at the lower bound.
        if (candidate == null) candidate = lower.clone();
        remaining = new BigInteger[groups.size()];
        for (int g = 0; g < groups.size(); g++) { budget.check(); remaining[g] = groups.get(g).capacity; }
        bin = 0; verifying = false; verified = 0;
        residualKey = null;
    }
    private void integer(BigInteger... values) {
        int bits = 1; for (var value : values) bits = Math.max(bits, value.bitLength());
        budget.operation(PlanningBudget.Operation.INTEGER, bits);
    }
    private boolean finish(String reason) {
        complete = true;
        budget.note("count_vector_partition", reason + "; groups=" + groups.size() + "; bins=" + bins.size() +
                "; completed_bins=" + bin + "; attempts=" + (attempt + 1) + "; work=" + work);
        return true;
    }
    @Override public BigInteger[] counts() { return counts == null ? null : counts.clone(); }
    @Override public long work() { return work; }
    @Override public long progress() {
        long progress = completedProgress + (matching == null ? 0 : matching.progress()) +
                (affine == null ? 0 : affine.progress()) + (alternatives == null ? 0 : alternatives.progress());
        if (relaxed != null) progress += relaxed.progress();
        if (centered != null) progress += centered.progress();
        return progress;
    }
    @Override public boolean matches(List<ExactLinearProgram.Constraint> other, BigInteger[] low, BigInteger[] high) {
        return rows.equals(other) && Arrays.equals(lower, low) && Arrays.equals(upper, high);
    }
    @Override public void close() {
        closeBin();
        if (alternatives != null) { completedProgress += alternatives.progress(); alternatives.close(); alternatives = null; }
        rejectedResiduals.clear(); residualKey = null;
        budget.release(memory); memory = 0;
    }
    private void closeBin() {
        choices = null;
        if (matching != null) { completedProgress += matching.progress(); matching.close(); matching = null; }
        if (affine != null) { completedProgress += affine.progress(); affine.close(); affine = null; }
        if (centered != null) { completedProgress += centered.progress(); centered.close(); centered = null; }
        if (relaxed != null) { completedProgress += relaxed.progress(); relaxed.close(); relaxed = null; }
        projected = null; binLower = binUpper = null;
        repairsDeferred = false;
    }
}
