// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;
import static org.cgse.core.PlanningBudget.Operation.INTEGER;
import static org.cgse.core.PlanningBudget.Operation.SCAN;

/**
 * Exact projection of linked two-count equalities at the root. Collect a
 * spanning forest. On the way up, each subtree permits an interval of one
 * arithmetic progression at its parent. On the way down, every count in the
 * tree becomes an affine function of the same integer parameter. A chord
 * or another resource bound can then fix the whole component in one step.
 *
 * All source inequalities stay in the model. Cross-component constraints
 * can invalidate a proposed point, so it must pass both the original rows
 * and the ordinary physical scheduler. A partial pass publishes nothing.
 */
final class CountRatioForest {
    private record Edge(int x, int y, BigInteger a, BigInteger b, BigInteger c) {}
    private record Form(int x, int y, BigInteger a, BigInteger b) {
        Form negate() { return new Form(x, y, a.negate(), b.negate()); }
    }

    /** Coordinates outside a tree and one root per tree determine all counts. */
    record Proposal(BigInteger[] counts, int[] independent) {}

    private enum Phase { INDEX, SPAN, JOIN, EXPAND, INTERSECT, RESTORE, COMPLETE }

    private final List<ExactLinearProgram.Constraint> rows;
    private final PlanningBudget budget;
    private final BigInteger[] lo, hi, step;
    private final BigInteger[] first, last;
    private final List<List<Edge>> graph;
    private final Map<Form, BigInteger> seen = new HashMap<>();
    private final int[] group, order;
    private final Edge[] parent;
    private Phase phase = Phase.INDEX;
    private int cursor, nodes, roots, left, edge, equations;
    private boolean blocked;
    private int sourceRows;
    private BitSet singletons;
    private final List<ExactLinearProgram.Constraint> coupled = new ArrayList<>();

    /** Only a witness owner may request the extra coordinates. Pick up
     * stand-alone producers in the same sweep, including those coupled
     * to a tree by a wider row. Consumption-only counts stay at their
     * propagated minimum for this proposal. */
    void enableCandidates(int sourceRows) {
        this.sourceRows = sourceRows;
        singletons = new BitSet(lo.length);
    }

    boolean hasEqualities() { return equations > 0; }

    static long bytes(int variables, int rows) {
        return 4096L + 1536L * variables + 512L * rows;
    }

    CountRatioForest(BigInteger[] lower, BigInteger[] upper, List<ExactLinearProgram.Constraint> rows,
                     PlanningBudget budget) {
        this.budget = budget;
        this.rows = rows;
        int n = lower.length;
        lo = lower.clone();
        hi = upper.clone();
        first = new BigInteger[n];
        last = new BigInteger[n];
        step = new BigInteger[n];
        Arrays.fill(step, ONE);
        group = new int[n];
        Arrays.fill(group, -1);
        order = new int[n];
        parent = new Edge[n];
        graph = new ArrayList<>(Collections.nCopies(n, null));
    }

    boolean blocked() { return blocked; }

    /** One row, adjacency entry or tree edge per scheduling visit. */
    boolean advance() {
        budget.checkpoint();
        switch (phase) {
            case INDEX -> {
                if (cursor < rows.size()) {
                    budget.operation(SCAN, 0);
                    var row = rows.get(cursor++);
                    if (row.terms().size() >= 2) {
                        if (cursor <= sourceRows) for (var term : row.terms().entrySet()) {
                            budget.operation(SCAN, 0);
                            int j = term.getKey();
                            if (hi[j] != null && !hi[j].equals(lo[j]) && term.getValue().signum() < 0)
                                singletons.set(j);
                        }
                        index(row);
                    }
                    if (blocked) return true;
                } else {
                    // Without any substitution, leave small-domain models
                    // to discrete propagation. Dense arithmetic pays when a
                    // count can take more values than there are variables.
                    if (equations == 0 && !wideDomain()) return true;
                    phase = Phase.SPAN;
                    cursor = 0;
                }
            }
            case SPAN -> span();
            case JOIN -> {
                if (cursor == 0) phase = Phase.EXPAND;
                else {
                    var link = parent[order[--cursor]];
                    if (link != null && !join(link)) return true;
                }
            }
            case EXPAND -> {
                if (cursor == nodes) {
                    phase = Phase.INTERSECT;
                    cursor = 0;
                } else {
                    int v = order[cursor++];
                    if (parent[v] == null) {
                        first[v] = ZERO;
                        if (hi[v] != null) last[v] = hi[v].subtract(lo[v]).divide(step[v]);
                        if (lo[v].equals(hi[v])) step[v] = ZERO;
                    } else if (!expand(parent[v])) return true;
                }
            }
            case INTERSECT -> {
                if (cursor == rows.size()) {
                    phase = Phase.RESTORE;
                    cursor = 0;
                } else if (!intersect(rows.get(cursor++))) return true;
            }
            case RESTORE -> {
                if (cursor == nodes) {
                    phase = Phase.COMPLETE;
                    return true;
                }
                if (!restore(order[cursor++])) return true;
            }
            case COMPLETE -> { return true; }
        }
        return false;
    }

    Proposal publish(BigInteger[] lower, BigInteger[] upper) {
        if (phase != Phase.COMPLETE) return null;
        budget.operations(SCAN, 0, lower.length);
        var point = lower.clone();
        int[] independent = new int[lower.length - nodes + roots];
        int n = 0;
        for (int v = 0; v < lower.length; v++) {
            if (parent[v] == null) independent[n++] = v;
            if (group[v] < 0) continue;
            lower[v] = lo[v];
            upper[v] = hi[v];
            point[v] = step[v].signum() < 0 ? hi[v] : lo[v];
        }
        budget.note("count_ratio_forest", "equations=" + equations + "; linked=" + nodes + "; independent=" + n);
        return new Proposal(point, independent);
    }

    /**
     * A delivery with a mandatory count can hide a ratio. Drop fixed
     * terms and mandatory consumption at their minimum. The resulting
     * inequality is necessary even if actual consumption is higher.
     * Only opposite inequalities with exactly matching limits give an
     * equality. CountBounds already normalized direct two-term rows.
     */
    private void index(ExactLinearProgram.Constraint row) {
        int x = -1, y = -1;
        BigInteger a = null, b = null, c = row.upper();
        for (var term : row.terms().entrySet()) {
            budget.operation(SCAN, 0);
            int v = term.getKey();
            var coefficient = term.getValue();
            if (row.terms().size() > 2 && (lo[v].equals(hi[v]) || lo[v].signum() > 0 && coefficient.signum() > 0)) {
                c = c.subtract(coefficient.multiply(lo[v]));
            } else if (x < 0) {
                x = v;
                a = coefficient;
            } else if (y < 0) {
                y = v;
                b = coefficient;
            } else return;
        }
        if (y < 0) return;
        if (row.terms().size() > 2) {
            var gcd = a.gcd(b);
            if (!gcd.equals(ONE)) {
                a = a.divide(gcd);
                b = b.divide(gcd);
                c = floor(c, gcd);
            }
        }
        var key = new Form(x, y, a, b);
        var reverse = seen.get(key.negate());
        if (reverse != null && reverse.negate().compareTo(c) > 0) {
            blocked = true;
            return;
        }
        if (reverse != null && reverse.negate().equals(c)) {
            append(new Edge(x, y, a, b, c));
            append(new Edge(y, x, b, a, c));
            equations++;
        }
        seen.merge(key, c, BigInteger::min);
    }

    private void append(Edge e) {
        if (graph.get(e.x) == null) graph.set(e.x, new ArrayList<>());
        graph.get(e.x).add(e);
    }

    private boolean wideDomain() {
        if (singletons == null) return false;
        BigInteger dimension = BigInteger.valueOf(lo.length);
        for (int i = singletons.nextSetBit(0); i >= 0; i = singletons.nextSetBit(i + 1)) {
            budget.operation(SCAN, 0);
            if (hi[i].subtract(lo[i]).compareTo(dimension) > 0) return true;
        }
        return false;
    }

    private void span() {
        if (left == nodes) {
            if (cursor == group.length) {
                if (singletons != null) {
                    for (int i = singletons.nextSetBit(0); i >= 0; i = singletons.nextSetBit(i + 1)) {
                        budget.operation(SCAN, 0);
                        if (group[i] >= 0) continue;
                        group[i] = i;
                        order[nodes++] = i;
                        roots++;
                    }
                }
                phase = Phase.JOIN;
                cursor = nodes;
                return;
            }
            budget.operation(SCAN, 0);
            int v = cursor++;
            if (graph.get(v) == null || group[v] >= 0) return;
            order[nodes++] = v;
            group[v] = v;
            roots++;
        }
        int v = order[left];
        if (edge == graph.get(v).size()) {
            left++;
            edge = 0;
            return;
        }
        Edge e = graph.get(v).get(edge++);
        budget.operation(SCAN, 0);
        if (group[e.y] < 0) {
            group[e.y] = group[v];
            parent[e.y] = e;
            order[nodes++] = e.y;
        }
    }

    private boolean impossible() {
        blocked = true;
        return false;
    }

    private static BigInteger floor(BigInteger value, BigInteger divisor) {
        return value.signum() < 0 ? CheckedAmounts.ceilDiv(value.negate(), divisor).negate() : value.divide(divisor);
    }

    private boolean join(Edge e) {
        int x = e.x, y = e.y;
        // The already processed children impose x = lo[x] + step[x]*k,
        // y = lo[y] + step[y]*l. Solve a*k + b*l = c in nonnegative integers.
        var a = e.a.multiply(step[x]);
        var b = e.b.multiply(step[y]);
        var c = e.c.subtract(e.a.multiply(lo[x])).subtract(e.b.multiply(lo[y]));
        int width = Math.max(Math.max(a.bitLength(), b.bitLength()), c.bitLength());
        budget.operations(INTEGER, width, 20);
        var gcd = a.gcd(b);
        var qr = c.divideAndRemainder(gcd);
        if (qr[1].signum() != 0) return impossible();
        var u = a.divide(gcd);
        var v = b.divide(gcd);
        var period = v.abs();
        var k = period.equals(ONE) ? ZERO : qr[0].multiply(u.modInverse(period)).mod(period);
        var l = qr[0].subtract(u.multiply(k)).divide(v);
        var x0 = lo[x].add(step[x].multiply(k));
        var y0 = lo[y].add(step[y].multiply(l));
        var dx = step[x].multiply(period);
        var dy = step[y].multiply(v.signum() < 0 ? u : u.negate());

        // x=x0+dx*t, y=y0+dy*t. The canonical k ensures t>=0 and dx>0.
        // Move forward only far enough to enter y's interval.
        if (dy.signum() < 0 && hi[y] != null && y0.compareTo(hi[y]) > 0 ||
                dy.signum() > 0 && y0.compareTo(lo[y]) < 0) {
            var distance = dy.signum() > 0 ? lo[y].subtract(y0) : y0.subtract(hi[y]);
            var shift = CheckedAmounts.ceilDiv(distance, dy.abs());
            x0 = x0.add(dx.multiply(shift));
            y0 = y0.add(dy.multiply(shift));
        }
        if (hi[x] != null && x0.compareTo(hi[x]) > 0 || hi[y] != null && y0.compareTo(hi[y]) > 0 ||
                y0.compareTo(lo[y]) < 0) return impossible();
        var end = hi[x] == null ? null : hi[x].subtract(x0).divide(dx);
        var limit = dy.signum() < 0 ? y0.subtract(lo[y]).divide(dy.negate()) :
                hi[y] == null ? null : hi[y].subtract(y0).divide(dy);
        if (limit != null) end = end == null ? limit : end.min(limit);
        lo[x] = x0;
        hi[x] = end == null ? null : x0.add(dx.multiply(end));
        step[x] = ZERO.equals(end) ? ONE : dx;
        // A precision stop discards this whole projection, including early
        // tightenings. It is never reported as an inconsistent equation.
        return supported(lo[x]) && supported(hi[x]) && supported(step[x]);
    }

    private boolean expand(Edge e) {
        // Parent counts are in one exact progression. Propagate its origin
        // and slope; both divisions must be exact, including a fixed parent.
        var origin = e.c.subtract(e.a.multiply(lo[e.x])).divideAndRemainder(e.b);
        var slope = step[e.x].multiply(e.a).negate().divideAndRemainder(e.b);
        budget.operations(INTEGER, Math.max(origin[0].bitLength(), slope[0].bitLength()), 6);
        if (origin[1].signum() != 0 || slope[1].signum() != 0) return false;
        lo[e.y] = origin[0];
        step[e.y] = slope[0];
        return supported(origin[0]) && supported(slope[0]);
    }

    /** Intersect all constraints on one parameter, including cycle closures. */
    private boolean intersect(ExactLinearProgram.Constraint row) {
        budget.operation(SCAN, 0);
        int root = -1;
        var slope = ZERO;
        var c = row.upper();
        for (var term : row.terms().entrySet()) {
            budget.operation(SCAN, 0);
            int v = term.getKey();
            var a = term.getValue();
            if (group[v] < 0) {
                // Use only a necessary minimum for independent variables.
                var end = a.signum() < 0 ? hi[v] : lo[v];
                if (end == null) return true;
                c = c.subtract(a.multiply(end));
            } else {
                c = c.subtract(a.multiply(lo[v]));
                if (step[v].signum() == 0) continue;
                if (root >= 0 && root != group[v]) {
                    // Aggregated propagation cuts can be redundant equalities.
                    // Use the source faces for numerical margin estimation.
                    if (cursor <= sourceRows) coupled.add(row);
                    return true;
                }
                root = group[v];
                slope = slope.add(a.multiply(step[v]));
            }
        }
        if (slope.signum() == 0) return c.signum() >= 0 || impossible();
        if (slope.signum() < 0) {
            if (c.signum() < 0) first[root] = first[root].max(CheckedAmounts.ceilDiv(c.negate(), slope.negate()));
        } else {
            var stop = floor(c, slope);
            last[root] = last[root] == null ? stop : last[root].min(stop);
        }
        return last[root] == null || first[root].compareTo(last[root]) <= 0 || impossible();
    }

    private boolean restore(int v) {
        int r = group[v];
        var base = lo[v];
        var from = base.add(step[v].multiply(first[r]));
        var to = step[v].signum() == 0 ? from : last[r] == null ? null : base.add(step[v].multiply(last[r]));
        budget.operations(INTEGER, step[v].bitLength(), 4);
        if (step[v].signum() < 0 && to == null) return false;
        lo[v] = step[v].signum() < 0 ? to : from;
        hi[v] = step[v].signum() < 0 ? from : to;
        return lo[v].signum() >= 0 && supported(lo[v]) && supported(hi[v]);
    }

    CountParameterSearch candidate(Proposal proposal) {
        if (coupled.isEmpty()) return null;
        budget.operations(SCAN, 0, group.length);
        int[] parameter = new int[group.length];
        Arrays.fill(parameter, -1);
        List<BigInteger> limits = new ArrayList<>();
        for (int i = 0; i < nodes; i++) {
            int v = order[i];
            if (parent[v] != null) parameter[v] = parameter[group[v]];
            else if (!first[v].equals(last[v])) {
                parameter[v] = limits.size();
                limits.add(last[v] == null ? null : last[v].subtract(first[v]));
            }
        }
        if (limits.isEmpty()) return null;
        return CountParameterSearch.create(coupled, proposal, parameter, step, limits.toArray(BigInteger[]::new), budget);
    }

    private static boolean supported(BigInteger value) {
        return value == null || value.bitLength() <= 2048;
    }
}
