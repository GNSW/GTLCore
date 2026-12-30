// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Branch on disagreements between independently priced binary covers.
 * Split a column's cost across all priced demands it covers. Even if
 * those demands share variables, their minima can be added because each
 * real selection pays at least that sum. The union of the individual
 * minimizers can violate a side constraint or overspend. Such a conflict is a
 * branching hint. Only an exact bound or an exhausted tree excludes a node.
 */
final class CountCoverSearch implements AutoCloseable {
    private record Term(int variable, int weight) {}
    private record Row(int id, Term[] terms, int limit, boolean exclusive) {}
    private record Link(Row row, int weight) {}
    private record Member(int group, long bit) {}
    private record Group(int row, int[] variables, CountCoverPrice solver) {}

    private final PlanningBudget budget;
    private final List<ExactLinearProgram.Constraint> original;
    private final BigInteger[] lower;
    private final List<Row> rows = new ArrayList<>();
    private final List<Row> covers = new ArrayList<>();
    private final List<Row> sideRows = new ArrayList<>();
    private final List<Group> groups = new ArrayList<>();
    private final List<List<Link>> incident = new ArrayList<>();
    private final List<List<Link>> side = new ArrayList<>();
    private final List<List<Member>> members = new ArrayList<>();
    private final int[] costs, removed, choices, start;
    private final BitSet free, taken, proposal;
    private Row price;
    private long[] masks, projected, excluded;
    private int[] uses, local;
    private int[] rhs, trial;
    private int input, depth, trail, cursor = -1;
    private int[] shared;
    private long priceLeft, memory, nodes, prunes;
    private boolean infeasible;
    private BigInteger[] counts;

    static CountCoverSearch create(List<ExactLinearProgram.Constraint> original, BigInteger[] low,
                                   BigInteger[] high, PlanningBudget budget) {
        if (!budget.nextEnabled() || budget.proofJournal() != null || original.size() < 3) return null;
        int n = low.length;
        for (int i = 0; i < n; i++) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            if (low[i] == null || high[i] == null || high[i].compareTo(low[i]) < 0 ||
                    high[i].subtract(low[i]).compareTo(BigInteger.ONE) > 0) return null;
        }
        long entries = 0;
        for (var row : original) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            entries += row.terms().size();
        }
        if (!CountModelViews.admissible(n, original.size(), entries, budget)) return null;
        long bytes = 4096L + 384L * n + 1024L * original.size() + 256L * entries;
        if (!budget.tryReserve(bytes)) return null;
        try {
            return new CountCoverSearch(original, low, high, budget, bytes);
        } catch (RuntimeException | Error failure) {
            budget.release(bytes);
            throw failure;
        }
    }

    private CountCoverSearch(List<ExactLinearProgram.Constraint> original, BigInteger[] low,
                             BigInteger[] high, PlanningBudget budget, long bytes) {
        this.budget = budget;
        this.original = original;
        lower = low;
        memory = bytes;
        int n = low.length;
        costs = new int[n];
        removed = new int[n];
        choices = new int[n];
        start = new int[n];
        free = new BitSet(n);
        taken = new BitSet(n);
        proposal = new BitSet(n);
        for (int i = 0; i < n; i++) {
            if (!low[i].equals(high[i])) free.set(i);
            incident.add(new ArrayList<>());
            members.add(new ArrayList<>());
        }
    }

    // Consume a row at a time. Declining a model leaves both result
    // fields empty so the normal integer portfolio can continue.
    private boolean index(ExactLinearProgram.Constraint source) {
        // Translate the box to zero/one decisions. This representation
        // requires monotone rows and exact signed int activities.
        BigInteger limit = source.upper();
        long total = 0;
        var terms = new ArrayList<Term>();
        int sign = 0, smallest = Integer.MAX_VALUE;
        budget.charge(1L + source.terms().size());
        for (var entry : source.terms().entrySet()) {
            int i = entry.getKey();
            BigInteger a = entry.getValue();
            limit = limit.subtract(a.multiply(lower[i]));
            if (!free.get(i) || a.signum() == 0) continue;
            if (a.abs().bitLength() > 31 || sign != 0 && a.signum() != sign) return false;
            sign = a.signum();
            int weight = a.intValue();
            total += Math.abs(weight);
            if (total > Integer.MAX_VALUE) return false;
            smallest = Math.min(smallest, Math.abs(weight));
            terms.add(new Term(i, weight));
        }
        if (limit.compareTo(BigInteger.valueOf(sign > 0 ? total : 0)) >= 0) return true;
        if (limit.compareTo(BigInteger.valueOf(sign < 0 ? -total : 0)) < 0) return false;
        int bound = limit.intValueExact();
        var row = new Row(rows.size(), terms.toArray(Term[]::new), bound, sign > 0 && 2L * smallest > bound);
        rows.add(row);
        for (var term : terms) incident.get(term.variable).add(new Link(row, term.weight));
        if (sign < 0) {
            // Wider rows remain exact side constraints. Only local
            // pricing represents all choices in a single machine word.
            if (terms.size() <= Long.SIZE) covers.add(row);
        } else if (!row.exclusive && (price == null || terms.size() > price.terms.length)) price = row;
        return true;
    }

    private boolean selectGroups() {
        if (price == null || covers.size() < 2) return false;
        for (var term : price.terms) costs[term.variable] = term.weight;

        // Keep a cover of the columns. A redundant support is still a
        // physical constraint and is checked when the minima are combined.
        uses = new int[lower.length];
        for (Row row : covers) {
            budget.operations(PlanningBudget.Operation.SCAN, 1, row.terms.length);
            for (Term term : row.terms) uses[term.variable]++;
        }
        covers.sort(Comparator.comparingInt(row -> row.terms.length));
        for (int r = covers.size() - 1; r >= 0; r--) {
            Row row = covers.get(r);
            budget.charge(row.terms.length);
            int privateTerms = 0;
            for (Term term : row.terms) if (uses[term.variable] == 1) privateTerms++;
            if (privateTerms == 0) {
                for (Term term : row.terms) uses[term.variable]--;
                covers.set(r, null);
            }
        }
        covers.removeIf(Objects::isNull);
        if (covers.size() < 2) return false;
        shared = free.stream().filter(i -> uses[i] > 1).toArray();
        local = new int[lower.length];
        excluded = new long[rows.size()];
        masks = new long[covers.size()];
        projected = new long[covers.size()];
        return true;
    }

    private void addGroup(Row row) {
        var columns = row.terms;
        int size = columns.length;
        budget.charge(size);
        // Pay the remainder once, in row order. A column used in
        // multiple groups is still a single global decision.
        for (var t : columns) {
            int i = t.variable;
            local[i] = costs[i] / uses[i] + (members.get(i).size() < costs[i] % uses[i] ? 1 : 0);
        }
        Arrays.sort(columns, (a, b) -> {
            budget.operation(PlanningBudget.Operation.INTEGER, 64);
            return Long.compare((long) local[a.variable] * -b.weight, (long) local[b.variable] * -a.weight);
        });
        int[] variables = new int[size], weights = new int[size], prices = new int[size];
        long[] conflicts = new long[size];
        int at = groups.size();
        for (int i = 0; i < size; i++) {
            var t = columns[i];
            variables[i] = t.variable;
            weights[i] = -t.weight;
            prices[i] = local[t.variable];
            members.get(t.variable).add(new Member(at, 1L << i));
            for (var link : incident.get(t.variable))
                if (link.row.exclusive) excluded[link.row.id] |= 1L << i;
        }
        var solver = new CountCoverPrice(weights, prices, conflicts, price.limit, budget);
        groups.add(new Group(row.id, variables, solver));
        masks[at] = -1L >>> (Long.SIZE - size);
        for (int i = 0; i < size; i++) {
            var links = incident.get(variables[i]);
            budget.operations(PlanningBudget.Operation.SCAN, 1, 3 * links.size());
            for (Link link : links) if (link.row.exclusive) conflicts[i] |= excluded[link.row.id];
        }
        for (int i : variables) for (Link link : incident.get(i)) excluded[link.row.id] = 0;
    }

    private void beginSearch() {
        // If the local choices agree, they pay every shared price in full.
        boolean[] priced = new boolean[rows.size()];
        priced[price.id] = true;
        for (var group : groups) priced[group.row] = true;
        for (var row : rows) if (!priced[row.id]) sideRows.add(row);
        for (var links : incident) {
            budget.operations(PlanningBudget.Operation.SCAN, 1, links.size());
            side.add(links.stream().filter(link -> !priced[link.row.id]).toList());
        }
        rhs = rows.stream().mapToInt(Row::limit).toArray();
        trial = new int[rhs.length];
        local = uses = null;
        excluded = null;
    }

    boolean step() {
        if (input < original.size()) return !index(original.get(input++));
        if (masks == null) return !selectGroups();
        if (groups.size() < covers.size()) {
            addGroup(covers.get(groups.size()));
            return false;
        }
        if (rhs == null) beginSearch();
        if (cursor < 0) {
            cursor = 0;
            nodes++;
            priceLeft = rhs[price.id];
        }
        while (cursor < groups.size()) {
            Group group = groups.get(cursor);
            int demand = -rhs[group.row];
            budget.operation(PlanningBudget.Operation.INTEGER, 32);
            if (demand <= 0) projected[cursor] = 0;
            else {
                var result = group.solver.solve(masks[cursor], demand);
                if (result == null) return false;
                if (result.cost() > priceLeft) {
                    prunes++;
                    return backtrack();
                }
                priceLeft -= result.cost();
                projected[cursor] = result.selected();
            }
            cursor++;
        }
        return combine();
    }

    private boolean combine() {
        // Split only when the independent minimizers disagree about a column.
        for (int i : shared) {
            var copies = members.get(i);
            budget.operations(PlanningBudget.Operation.SCAN, 1, copies.size());
            boolean selected = (projected[copies.get(0).group] & copies.get(0).bit) != 0;
            for (int j = 1; j < copies.size(); j++) {
                var copy = copies.get(j);
                if (selected != ((projected[copy.group] & copy.bit) != 0)) return branch(i);
            }
        }
        proposal.clear();
        budget.operations(PlanningBudget.Operation.SCAN, 1, trial.length);
        System.arraycopy(rhs, 0, trial, 0, trial.length);
        for (int j = 0; j < projected.length; j++) {
            var variables = groups.get(j).variables;
            for (long bits = projected[j]; bits != 0; bits &= bits - 1) {
                int i = variables[Long.numberOfTrailingZeros(bits)];
                if (proposal.get(i)) continue;
                proposal.set(i);
                var links = side.get(i);
                budget.operations(PlanningBudget.Operation.INTEGER, 32, links.size());
                for (Link link : links) {
                    int r = link.row.id;
                    trial[r] -= link.weight;
                    if (link.weight > 0 && trial[r] < 0) {
                        // Split a real decision, never learn an exclusion
                        // from this particular choice of row minimizers.
                        return branch(i);
                    }
                }
            }
        }
        for (Row row : sideRows) if (trial[row.id] < 0) {
            int best = -1;
            budget.operations(PlanningBudget.Operation.SCAN, 1, row.terms.length);
            for (var term : row.terms) {
                int i = term.variable;
                if (free.get(i) && !proposal.get(i) && (best < 0 || costs[i] < costs[best])) best = i;
            }
            // Even selecting every remaining contributor is insufficient.
            return best < 0 ? backtrack() : branch(best);
        }
        var candidate = lower.clone();
        budget.operations(PlanningBudget.Operation.SCAN, 1, candidate.length);
        for (int i = 0; i < candidate.length; i++)
            if (taken.get(i) || proposal.get(i)) candidate[i] = candidate[i].add(BigInteger.ONE);
        for (var row : original) {
            budget.charge(1L + row.terms().size());
            BigInteger total = BigInteger.ZERO;
            for (var t : row.terms().entrySet()) total = total.add(t.getValue().multiply(candidate[t.getKey()]));
            if (total.compareTo(row.upper()) > 0) throw new IllegalStateException("Invalid binary cover");
        }
        counts = candidate;
        return finish();
    }

    private void remove(int i) {
        if (!free.get(i)) return;
        free.clear(i);
        removed[trail++] = i;
        budget.operations(PlanningBudget.Operation.SCAN, 1, members.get(i).size());
        for (var member : members.get(i)) masks[member.group] &= ~member.bit;
    }

    // Explore inclusion first. The sibling excludes just the pivot and
    // restores the other choices ruled out by the inclusion.
    private boolean branch(int i) {
        cursor = -1;
        start[depth] = trail;
        choices[depth++] = i;
        remove(i);
        taken.set(i);
        boolean possible = true;
        var links = incident.get(i);
        budget.operations(PlanningBudget.Operation.INTEGER, 32, links.size());
        for (var link : links) {
            rhs[link.row.id] -= link.weight;
            if (link.weight > 0 && rhs[link.row.id] < 0) possible = false;
            if (link.row.exclusive) {
                budget.operations(PlanningBudget.Operation.SCAN, 1, link.row.terms.length);
                for (var t : link.row.terms) remove(t.variable);
            }
        }
        return !possible && backtrack();
    }

    private boolean backtrack() {
        cursor = -1;
        while (depth > 0) {
            budget.check();
            int frame = --depth;
            while (trail > start[frame]) {
                int j = removed[--trail];
                free.set(j);
                budget.operations(PlanningBudget.Operation.SCAN, 1, members.get(j).size());
                for (var member : members.get(j)) masks[member.group] |= member.bit;
            }
            int i = choices[frame];
            if (i < 0) continue;
            taken.clear(i);
            var links = incident.get(i);
            budget.operations(PlanningBudget.Operation.INTEGER, 32, links.size());
            for (var link : links) rhs[link.row.id] += link.weight;
            choices[depth++] = ~i;
            remove(i);
            return false;
        }
        infeasible = true;
        return finish();
    }

    private boolean finish() {
        budget.note("count_cover_search", "groups=" + groups.size() + "; shared=" + shared.length +
                "; nodes=" + nodes + "; price_prunes=" + prunes + "; infeasible=" + infeasible);
        return true;
    }

    BigInteger[] counts() { return counts; }
    boolean infeasible() { return infeasible; }

    @Override public void close() {
        for (var group : groups) group.solver.release();
        budget.release(memory);
        memory = 0;
    }
}
