// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Shift and classify a disjoint allocation matrix once per offered domain.
 * The scalar table and multi-resource lattice share this temporary layout.
 * A group can be filled to capacity to propose counts, never to prove a
 * restriction. Both owners replay every original row before publication.
 */
final class CountAllocationLayout {
    record Input(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high) {}

    static final class Group {
        final int[] variables;
        final BigInteger capacity;
        Group(int[] variables, BigInteger capacity) {
            this.variables = variables;
            this.capacity = capacity;
        }
    }

    static final class Interval {
        BigInteger low = BigInteger.ZERO, high;
    }

    static final class Bin {
        final int[] variables;
        final Set<Integer> members;
        final Map<List<BigInteger>, Interval> dimensions = new LinkedHashMap<>();
        BigInteger[] target;
        Bin(int[] variables, Set<Integer> members) {
            this.variables = variables;
            this.members = members;
        }
    }

    static final class Declined extends RuntimeException {
        Declined() { super(null, null, false, false); }
    }

    final List<Group> groups = new ArrayList<>();
    final List<Bin> bins = new ArrayList<>();
    List<List<BigInteger>> dimensions;
    private final PlanningBudget budget;
    final long started;

    record Offer(CountContinuation search, long pendingBytes) {
        static final Offer DECLINED = new Offer(null, 0);
    }

    /** The original rows and coordinates are borrowed for this admission
     * only. The chosen continuation owns its domain and its memory claim. */
    static Offer offer(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high,
                       PlanningBudget budget) {
        if (low.length < 4 || low.length != high.length || rows.size() < 4) return Offer.DECLINED;
        long minimum = workspace(low.length, rows.size(), 0);
        if (minimum > budget.availableBytes()) return new Offer(null, minimum);
        long started = budget.threadTicks();
        long terms = 0;
        for (var row : rows) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            terms += row.terms().size();
        }
        long bytes = workspace(low.length, rows.size(), terms);
        if (!budget.tryReserveSpare(bytes)) return new Offer(null, bytes);
        CountContinuation result = null;
        try {
            var input = new Input(rows, low, high);
            var layout = new CountAllocationLayout(budget, started);
            layout.prepare(input);
            if (layout.dimensions.size() == 1) {
                result = new CountGroupedPartition(input, layout, budget, bytes);
            } else {
                // Two signed projections per dimension in a bin. The
                // vector layout retains those extra coordinates and rows.
                if (layout.dimensions.size() > Integer.MAX_VALUE / 2) return Offer.DECLINED;
                long more = 256L * low.length + 128L * terms;
                if (!budget.tryReserveSpare(more)) return new Offer(null, bytes + more);
                bytes += more;
                result = new CountVectorPartition(input, layout, budget, bytes);
            }
            return new Offer(result, 0);
        } catch (Declined ignored) {
            return Offer.DECLINED;
        } finally {
            if (result == null) budget.release(bytes);
        }
    }

    private static long workspace(int n, int rows, long entries) {
        if (entries > (Long.MAX_VALUE - 4096L - 256L * n - 192L * rows) / 384L) return Long.MAX_VALUE;
        return 4096L + 256L * n + 192L * rows + 256L * entries;
    }

    private CountAllocationLayout(PlanningBudget budget, long started) {
        this.budget = budget;
        this.started = started;
    }

    private void prepare(Input input) {
        var rows = input.rows();
        var lower = input.low();
        var upper = input.high();
        int unassigned = 0;
        for (int i = 0; i < lower.length; i++) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            if (upper[i] != null && upper[i].compareTo(lower[i]) < 0) throw new Declined();
            if (!lower[i].equals(upper[i])) unassigned++;
        }
        if (unassigned < 4) throw new Declined();
        var reduced = new ArrayList<ExactLinearProgram.Constraint>();
        int[] owner = new int[lower.length]; Arrays.fill(owner, -1);
        for (var row : rows) {
            prepareCheck();
            var rhs = row.upper(); var terms = new TreeMap<Integer, BigInteger>();
            for (var term : row.terms().entrySet()) {
                prepareCheck(); int id = term.getKey(); var a = term.getValue();
                if (id < 0 || id >= lower.length) throw new Declined();
                if (a.signum() != 0 && lower[id].signum() != 0) {
                    integer(a, lower[id], rhs); rhs = rhs.subtract(a.multiply(lower[id]));
                }
                if (a.signum() != 0 && !lower[id].equals(upper[id])) terms.put(id, a);
            }
            if (terms.isEmpty()) { if (rhs.signum() < 0) throw new Declined(); }
            else reduced.add(new ExactLinearProgram.Constraint(terms, rhs));
        }
        // In nonnegative coordinates a uniform capacity row bounds each
        // member by floor(rhs / a), even without a declared endpoint. Prefer
        // exact declared widths, then fill any holes from disjoint loose rows.
        var loose = new ArrayList<Group>();
        for (var row : reduced) {
            prepareCheck();
            if (row.terms().size() < 2) continue;
            var a = row.terms().values().iterator().next();
            if (a.signum() <= 0 || row.upper().signum() <= 0) continue;
            var capacity = row.upper().divide(a);
            if (capacity.signum() == 0) continue;
            boolean valid = true, exact = true;
            for (var term : row.terms().entrySet()) {
                prepareCheck(); int id = term.getKey();
                int cmp = upper[id] == null ? 1 : upper[id].subtract(lower[id]).compareTo(capacity);
                valid &= owner[id] < 0 && term.getValue().equals(a) && cmp >= 0;
                exact &= cmp == 0;
            }
            if (!valid) continue;
            var group = new Group(row.terms().keySet().stream().mapToInt(Integer::intValue).toArray(), capacity);
            if (exact) unassigned -= claim(group, owner);
            else loose.add(group);
        }
        pending: for (var group : loose) {
            if (unassigned == 0) break;
            for (int id : group.variables) {
                prepareCheck();
                if (owner[id] >= 0) continue pending;
            }
            unassigned -= claim(group, owner);
        }
        if (unassigned != 0 || groups.size() < 2) throw new Declined();
        var used = new BitSet(lower.length);
        var byFirst = new HashMap<Integer, Bin>();
        var singletons = new Interval[lower.length];
        for (var row : reduced) {
            prepareCheck();
            // A bin split does not use singleton rows, so a contradictory
            // side condition would reject every split after all bins had
            // been solved. Decline only this candidate generator.
            if (row.terms().size() == 1) {
                var term = row.terms().entrySet().iterator().next();
                int id = term.getKey();
                var side = singletons[id];
                if (side == null) {
                    side = singletons[id] = new Interval();
                    side.high = groups.get(owner[id]).capacity;
                }
                integer(term.getValue(), row.upper());
                if (term.getValue().signum() > 0)
                    side.high = side.high.min(IntegerBounds.floor(row.upper(), term.getValue()));
                else side.low = side.low.max(IntegerBounds.ceil(row.upper(), term.getValue()));
                if (side.low.compareTo(side.high) > 0) throw new Declined();
                continue;
            }
            int first = owner[row.terms().keySet().iterator().next()];
            var a = row.terms().values().iterator().next();
            boolean uniform = row.terms().size() == groups.get(first).variables.length;
            var gcd = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                prepareCheck(); uniform &= owner[term.getKey()] == first && term.getValue().equals(a);
                if (term.getValue().signum() != a.signum()) throw new Declined();
                integer(gcd, term.getValue()); gcd = gcd.gcd(term.getValue().abs());
            }
            if (uniform) continue;
            if (row.terms().size() < groups.size()) throw new Declined();
            var vector = new BigInteger[groups.size()]; var variables = new int[groups.size()];
            Arrays.fill(variables, -1);
            for (var term : row.terms().entrySet()) {
                prepareCheck(); int g = owner[term.getKey()];
                // In shifted coordinates each member can hold the full
                // group capacity. Equal columns in the same bin can put
                // all increments on the first member. Side conditions
                // are still checked on the original candidate.
                if (variables[g] >= 0) {
                    if (!term.getValue().equals(row.terms().get(variables[g]))) throw new Declined();
                    continue;
                }
                variables[g] = term.getKey(); vector[g] = term.getValue().abs().divide(gcd);
            }
            int firstId = row.terms().keySet().iterator().next();
            Bin target = byFirst.get(firstId);
            if (target != null && !target.members.equals(row.terms().keySet())) throw new Declined();
            if (target == null) {
                for (int id : variables) if (id < 0) throw new Declined();
                for (int id : row.terms().keySet()) {
                    if (used.get(id)) throw new Declined();
                    used.set(id);
                }
                target = new Bin(variables, row.terms().keySet());
                byFirst.put(firstId, target);
                bins.add(target);
            }
            var interval = target.dimensions.computeIfAbsent(List.of(vector), ignored -> new Interval());
            var bound = IntegerBounds.floor(row.upper(), gcd);
            if (a.signum() > 0) interval.high = interval.high == null ? bound : interval.high.min(bound);
            else interval.low = interval.low.max(bound.negate());
        }
        if (bins.size() < 2) throw new Declined();
        dimensions = new ArrayList<>(bins.get(0).dimensions.keySet());

        for (var target : bins) if (!target.dimensions.keySet().equals(bins.get(0).dimensions.keySet())) throw new Declined();
        for (var group : groups) {
            prepareCheck();
            for (int id : group.variables) if (!used.get(id)) throw new Declined();
        }
    }

    private int claim(Group group, int[] owner) {
        for (int id : group.variables) owner[id] = groups.size();
        groups.add(group);
        return group.variables.length;
    }

    void prepareCheck() {
        budget.check();
    }
    private void integer(BigInteger... values) {
        int bits = 1; for (var value : values) bits = Math.max(bits, value.bitLength());
        budget.operation(PlanningBudget.Operation.INTEGER, bits);
    }
}
