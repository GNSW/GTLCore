// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;

/**
 * Integral slot marginals shared by captured bindings and restoration of
 * omitted stock rows. Each column pays exactly one slot and debits at most
 * one material. A missed allocation has no negative meaning.
 */
final class CountSlotSupply implements AutoCloseable {
    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] limit, cost, point, available, need, rate;
    private final int[] slot, stock, options;
    private final List<Integer> suppliers = new ArrayList<>();
    private final PlanningBudget budget;
    private boolean uniform = true;

    private CapturedFiringMatch<Integer> matching;
    private java.util.function.BooleanSupplier flow;
    private boolean solved;
    private long memory;
    private java.util.function.LongSupplier grant;

    private long remaining() {
        return grant == null ? Long.MAX_VALUE - budget.nodes() : grant.getAsLong();
    }

    private static final class Exhausted extends RuntimeException {
        private Exhausted() { super(null, null, false, false); }
    }

    private void check() {
        if (grant != null && remaining() <= 0) throw new Exhausted();
        budget.check();
    }

    private void charge(long units) {
        if (units > remaining()) throw new Exhausted();
        budget.charge(units);
    }

    static CountSlotSupply create(List<ExactLinearProgram.Constraint> rows, int n, BigInteger[] limit,
                                  PlanningBudget budget) {
        long bytes = 1536L + 256L * n + 256L * rows.size();
        if (!budget.tryReserve(bytes)) return null;
        var allocation = new CountSlotSupply(rows, n, limit, budget);
        allocation.memory = bytes;
        return allocation;
    }

    // Keep the residual graph, including partial augmentations, across slices.
    boolean step() {
        if (flow == null) {
            if (!compile() || !open()) return true;
            if (!uniform) {
                solved = solve() && verify();
                return true;
            }
            if (!match()) return true;
        }
        if (!flow.getAsBoolean()) return false;
        solved = matching.fill(point) && verify();
        return true;
    }

    BigInteger[] counts() { return solved ? point : null; }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }

    private CountSlotSupply(List<ExactLinearProgram.Constraint> rows, int n, BigInteger[] limit, PlanningBudget budget) {
        this.rows = rows;
        this.limit = limit;
        this.budget = budget;
        slot = new int[n]; stock = new int[n];
        Arrays.fill(slot, -1); Arrays.fill(stock, -1);
        cost = new BigInteger[n]; point = new BigInteger[n];
        options = new int[rows.size()];
        available = new BigInteger[rows.size()];
        need = new BigInteger[rows.size()];
        rate = new BigInteger[rows.size()];
    }

    // Both owners supply +/- unit slot rows and positive resource rows.
    // Read the covering side for each slot. A resource row identical to
    // or looser than its slot upper bound cannot restrict this allocation.
    private boolean compile() {
        for (int r = 0; r < rows.size(); r++) {
            check();
            var row = rows.get(r);
            if (row.terms().isEmpty() || row.terms().values().iterator().next().signum() > 0) continue;
            if (row.upper().signum() > 0) return false;
            for (var e : row.terms().entrySet()) {
                check();
                int j = e.getKey();
                if (slot[j] >= 0 || !e.getValue().equals(ONE.negate())) return false;
                slot[j] = r;
            }
        }
        for (int r = 0; r < rows.size(); r++) {
            check();
            var row = rows.get(r);
            if (row.terms().isEmpty()) continue;
            var first = row.terms().entrySet().iterator().next();
            int s = slot[first.getKey()];
            if (s == r) continue;
            if (s < 0 || row.upper().signum() < 0) return false;
            boolean redundant = row.upper().compareTo(rows.get(s).upper().negate()) >= 0;
            boolean equal = true;
            for (var e : row.terms().entrySet()) {
                check();
                int k = slot[e.getKey()];
                if (k < 0 || e.getValue().signum() <= 0) return false;
                redundant &= k == s && e.getValue().equals(ONE);
                equal &= e.getValue().equals(first.getValue());
            }
            if (redundant) continue;
            for (var e : row.terms().entrySet()) {
                check();
                int j = e.getKey();
                if (stock[j] >= 0) return false;
                stock[j] = r;
                cost[j] = e.getValue();
            }
            if (row.terms().size() > 1) {
                suppliers.add(r);
                uniform &= equal;
            }
        }
        return true;
    }

    private boolean solve() {
        suppliers.sort(Comparator.comparingInt(r -> rows.get(r).terms().size()));
        if (settle(false)) return true;
        Collections.reverse(suppliers);
        suppliers.sort(Comparator.comparingInt(r -> rows.get(r).terms().size()));
        return open() && settle(true);
    }

    private boolean open() {
        Arrays.fill(options, 0);
        Arrays.fill(rate, null);
        Arrays.fill(point, ZERO);
        for (int r = 0; r < rows.size(); r++) {
            check();
            available[r] = rows.get(r).upper();
            need[r] = available[r].negate().max(ZERO);
        }
        for (int j = 0; j < slot.length; j++) {
            check();
            int s = slot[j], r = stock[j];
            if (s < 0) return false;
            if (r >= 0 && rows.get(r).terms().size() > 1) options[s]++;
            else take(j, need[s]);
        }
        return true;
    }

    private void take(int j, BigInteger requested) {
        int s = slot[j], r = stock[j];
        var q = need[s].min(requested);
        if (limit != null) q = q.min(limit[j].subtract(point[j]));
        if (r >= 0) q = q.min(available[r].divide(cost[j]));
        if (q.signum() <= 0) return;
        point[j] = point[j].add(q);
        need[s] = need[s].subtract(q);
        if (r >= 0) available[r] = available[r].subtract(q.multiply(cost[j]));
    }

    // Equal price per source gives an ordinary capacitated flow.
    private boolean match() {
        long bytes = 1536L + 576L * slot.length + 512L * rows.size();
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        matching = new CapturedFiringMatch<>(budget);
        for (int s = 0; s < rows.size(); s++) {
            check();
            if (need[s].signum() == 0) continue;
            if (options[s] == 0) return false;
            matching.slot(need[s]);
            for (int j : rows.get(s).terms().keySet()) {
                check();
                int r = stock[j];
                if (r >= 0 && rows.get(r).terms().size() > 1)
                    matching.edge(r, cost[j], j, limit == null ? need[s] : need[s].min(limit[j]));
            }
        }
        flow = matching.startFill(r -> available[r]);
        return true;
    }

    // Price a copy by the cost it would save at the last remaining
    // supplier. With two suppliers this is continuous knapsack ordering.
    private boolean settle(boolean share) {
        for (int r : suppliers) {
            check();
            for (var e : rows.get(r).terms().entrySet()) {
                check();
                rate[slot[e.getKey()]] = e.getValue();
            }
        }
        for (int r : suppliers) {
            check();
            var edges = new ArrayList<>(rows.get(r).terms().keySet());
            var demand = ZERO;
            for (int j : edges) {
                check();
                int s = slot[j];
                if (--options[s] == 0) {
                    take(j, need[s]);
                    if (need[s].signum() != 0) return false;
                } else if (share) demand = demand.add(cost[j].multiply(portion(s)));
            }
            if (demand.signum() > 0) {
                var total = available[r];
                for (int j : edges) {
                    check();
                    int s = slot[j];
                    if (options[s] > 0) take(j, portion(s).multiply(total).divide(demand));
                }
            }
            if (!share) edges.sort(this::compare);
            int pivot = -1;
            for (int j : edges) {
                check();
                int s = slot[j];
                if (options[s] == 0) continue;
                take(j, need[s]);
                if (pivot < 0 || point[pivot].min(need[slot[pivot]]).compareTo(point[j].min(need[s])) < 0)
                    pivot = j;
            }
            if (pivot >= 0 && available[r].signum() > 0) adjust(r, pivot, edges);
        }
        for (int i : slot) if (need[i].signum() > 0) return false;
        return true;
    }

    private BigInteger portion(int s) {
        return need[s].divide(valueOf(1L + options[s]));
    }

    private int compare(int i, int j) {
        check();
        int rank = rate[slot[j]].multiply(cost[i]).compareTo(rate[slot[i]].multiply(cost[j]));
        return rank != 0 ? rank : cost[j].compareTo(cost[i]);
    }

    // Two tied columns can move in opposite directions to spend the
    // integer remainder. Never move a slot already closed at this source.
    private void adjust(int r, int i, List<Integer> edges) {
        for (int j : edges) {
            check();
            int a = slot[i], b = slot[j];
            if (a == b || options[b] == 0 || !rate[a].multiply(cost[j]).equals(rate[b].multiply(cost[i]))) continue;
            charge(24);
            var hi = point[i].add(need[a]);
            var hj = point[j].add(need[b]);
            var step = CountEquationPeel.closest(i, j, cost[i], cost[j], point[i], point[j],
                    limit == null ? hi : hi.min(limit[i]), limit == null ? hj : hj.min(limit[j]), available[r]);
            if (step == null) continue;
            point[i] = point[i].add(step.dx());
            point[j] = point[j].add(step.dy());
            need[a] = need[a].subtract(step.dx());
            need[b] = need[b].subtract(step.dy());
            available[r] = ZERO;
            return;
        }
    }

    private static final int SWEEPS = 3;

    // Before any actual transfers the proposal must index two incidences,
    // scale and round its seed, then scan the edges for its residuals,
    // spanning tree (both directions) and closing totals.
    static long transferFloor(int edges, int positions, int suppliers) {
        long seed = 2L * edges + SWEEPS * (2L * edges + positions + suppliers);
        return 2L * edges + seed + 4L * edges + 2L * suppliers;
    }

    // Each slot has a common weight on all its candidate edges. Transfers
    // preserve the sum of the stock residuals, including any spare units.
    static BigInteger[] known(List<ExactLinearProgram.Constraint> rows, int positions, int n,
                              BigInteger slack, PlanningBudget budget, java.util.function.LongSupplier grant) {
        long service = grant.getAsLong();
        if (service < 2L * n) return null;
        try (var a = create(rows, n, null, budget)) {
            if (a == null) return null;
            a.grant = grant;
            for (int i = 1; i < 2 * positions; i += 2) {
                for (int j : rows.get(i).terms().keySet()) {
                    a.check();
                    a.slot[j] = i;
                }
            }
            for (int i = 2 * positions; i < rows.size(); i++) {
                var row = rows.get(i);
                for (var e : row.terms().entrySet()) {
                    a.check();
                    a.stock[e.getKey()] = i;
                    a.cost[e.getKey()] = e.getValue();
                }
                if (row.terms().size() > 1) a.suppliers.add(i);
            }
            if ((slack.signum() == 0 || service >= transferFloor(n, positions, rows.size() - 2 * positions))
                    && a.recenter(positions, slack)) return a.point;
            return a.open() && a.solve() ? a.point : null;
        } catch (Exhausted stop) {
            return null;
        }
    }

    private boolean recenter(int positions, BigInteger slack) {
        var seed = initial(positions);
        if (seed == null) return false;
        int[] to = new int[slot.length];
        boolean[] closed = new boolean[rows.size()];
        var order = new ArrayList<Integer>();
        for (int j = 0; j < slot.length; j++) {
            check();
            int r = stock[j];
            if (r < 0 || slot[j] < 0) return false;
            if (available[r] == null) {
                available[r] = rows.get(r).upper();
                order.add(r);
            }
            point[j] = seed[j];
            available[r] = available[r].subtract(point[j].multiply(cost[j]));
        }
        var total = new BigInteger[rows.size()];
        for (int s = 1; s < 2 * positions; s += 2) total[s] = rows.get(s).upper().negate();
        // Grow from the best-connected supplier. Each visited slot keeps
        // an edge back to the earlier supplier that reached it. Prefer a
        // frontier whose prices already have gcd one; it can absorb more
        // residues while the other suppliers are fixed in reverse order.
        var parent = new int[rows.size()];
        Arrays.fill(parent, -1);
        int[] cut = new int[rows.size()];
        var divisor = new BigInteger[rows.size()];
        Arrays.fill(divisor, ZERO);
        var placed = new boolean[rows.size()];
        int[] head = new int[4 * positions + 1], next = new int[slot.length];
        Arrays.fill(head, -1);
        // Keep separate maxima. Otherwise each newly reached unit-gcd
        // vertex can rescan an empty interval of size 2 * positions.
        int unit = 0, other = 0, offset = 2 * positions;
        int root = order.get(order.size() - 1);
        for (int r : order) {
            check();
            if (rows.get(r).terms().size() > rows.get(root).terms().size()) root = r;
        }
        for (int k = order.size() - 1; k >= 0; k--) {
            int r = root;
            while (placed[r]) {
                check();
                while (unit > 0 && head[offset + unit] < 0) unit--;
                if (unit == 0) while (other > 0 && head[other] < 0) other--;
                int rank = unit == 0 ? other : offset + unit;
                if (rank == 0) return false;
                int edge = head[rank];
                head[rank] = next[edge];
                r = stock[edge];
            }
            order.set(k, r);
            placed[r] = true;
            for (int j : rows.get(r).terms().keySet()) {
                check();
                if (parent[slot[j]] >= 0) continue;
                parent[slot[j]] = j;
                for (int h : rows.get(slot[j]).terms().keySet()) {
                    check();
                    int t = stock[h];
                    if (placed[t]) continue;
                    divisor[t] = divisor[t].gcd(cost[h]);
                    int priority = rows.get(t).terms().size() + ++cut[t];
                    if (divisor[t].equals(ONE)) {
                        unit = Math.max(unit, priority);
                        priority += offset;
                    } else other = Math.max(other, priority);
                    next[h] = head[priority];
                    head[priority] = h;
                }
            }
        }
        for (int r : order) {
            check();
            if (remaining() <= 0) return false;
            closed[r] = true;
            var residual = available[r];
            boolean loose = slack.signum() > 0 && residual.signum() != 0;
            var gcd = ZERO;
            var excess = residual;
            for (int j : rows.get(r).terms().keySet()) {
                check();
                int s = slot[j];
                total[s] = total[s].subtract(point[j]);
                if (loose && parent[s] != j && (point[j].signum() != 0 || total[s].signum() != 0)) {
                    if (!gcd.equals(ONE)) {
                        charge(1);
                        gcd = gcd.gcd(cost[j]);
                    }
                    if (excess.signum() > 0) {
                        charge(1);
                        excess = excess.subtract(total[s].multiply(cost[j]));
                    }
                }
            }
            if (residual.signum() == 0) continue;
            if (slack.signum() > 0) {
                // Open exchanges preserve the residue modulo their gcd.
                // Reserve only the capacity that cannot be filled, either
                // by congruence or because too few copies remain open.
                charge(1);
                var loss = gcd.signum() == 0 || excess.signum() > 0 ? excess : residual.mod(gcd);
                if (loss.signum() < 0 || loss.compareTo(slack) > 0) return false;
                slack = slack.subtract(loss);
                residual = residual.subtract(loss);
                available[r] = residual;
                if (residual.signum() == 0) continue;
            }
            var moves = new ArrayList<Integer>();
            for (int j : rows.get(r).terms().keySet()) {
                check();
                int k = parent[slot[j]];
                if (k == j) continue;
                if (k < 0 || point[j].signum() == 0 && total[slot[j]].signum() == 0) continue;
                to[j] = k;
                moves.add(j);
                var qr = residual.divideAndRemainder(cost[j]);
                if (qr[1].signum() == 0 && qr[0].compareTo(total[slot[j]]) <= 0 && qr[0].negate().compareTo(point[j]) <= 0) {
                    move(total, closed, j, k, qr[0]);
                    break;
                }
            }
            if (available[r].signum() == 0) continue;
            boolean found = false;
            for (int b = 1; b < moves.size() && !found; b++) {
                int j = moves.get(b);
                for (int a = 0; a < b; a++) {
                    charge(24);
                    int i = moves.get(a);
                    var step = CountEquationPeel.closest(i, j, cost[i], cost[j], point[i], point[j],
                         point[i].add(total[slot[i]]), point[j].add(total[slot[j]]), residual);
                    if (step == null) continue;
                    move(total, closed, i, to[i], step.dx());
                    move(total, closed, j, to[j], step.dy());
                    found = true;
                    break;
                }
            }
            if (!found && (moves.size() <= 2 || !combine(total, closed, moves, to, residual) &&
                    !combineWide(total, closed, moves, to, residual))) return false;
        }
        return slack.signum() == 0;
    }

    // Bounded subset sums by binary splitting. Backtrack near the current
    // point so later suppliers see the smallest possible local disruptions.
    private boolean combine(BigInteger[] total, boolean[] closed, List<Integer> moves, int[] to,
                            BigInteger residual) {
        var target = residual;
        var span = ZERO;
        long effort = 0;
        for (int j : moves) {
            check();
            var count = total[slot[j]].add(point[j]);
            span = span.add(count.multiply(cost[j]));
            if (span.bitLength() > 30) return false;
            target = target.add(point[j].multiply(cost[j]));
            long words = 1L + (span.intValue() >>> 6);
            effort += (2 * words + 1) * count.bitLength();
        }
        if (target.signum() < 0 || target.compareTo(span) > 0 || effort > remaining()) return false;
        long bytes = (256L + span.intValue() / 8) * (moves.size() + 4L);
        if (!budget.tryReserve(bytes)) return false;
        try {
            var reachable = new BigInteger[moves.size()];
            var bits = ONE;
            int targetValue = target.intValue();
            for (int at = 0; at < moves.size(); at++) {
                int j = moves.get(at);
                reachable[at] = bits;
                int left = total[slot[j]].add(point[j]).intValue();
                int scale = cost[j].intValue();
                for (int k = 1; left > 0; k *= 2) {
                    int block = Math.min(k, left);
                    left -= block;
                    int shift = scale * block;
                    charge(1 + 2L * (1L + ((bits.bitLength() + shift) >>> 6)));
                    bits = bits.or(bits.shiftLeft(shift));
                }
            }
            if (!bits.testBit(targetValue)) return false;
            for (int at = moves.size() - 1; at >= 0; at--) {
                int j = moves.get(at);
                int limit = total[slot[j]].add(point[j]).intValue(), want = point[j].intValue();
                int scale = cost[j].intValue();
                for (int step = 0; ; step++) {
                    check();
                    int q = want + ((step & 1) == 0 ? step / 2 : -((step + 1) / 2));
                    if (q < 0 || q > limit || targetValue < q * scale || !reachable[at].testBit(targetValue - q * scale))
                        continue;
                    if (q != want) move(total, closed, j, to[j], valueOf(q - want));
                    targetValue -= q * scale;
                    break;
                }
            }
            return true;
        } finally { budget.release(bytes); }
    }

    // When counts are too large for a bit vector, relax each prefix to
    // a multiple of its gcd. The following steps must still realize it.
    private boolean combineWide(BigInteger[] total, boolean[] closed, List<Integer> moves, int[] to,
                                BigInteger residual) {
        if (remaining() < 26L * moves.size()) return false;
        var divisor = new BigInteger[moves.size()];
        var pay = new BigInteger[moves.size()];
        var used = ZERO;
        var free = ZERO;
        for (int i = 0; i < moves.size(); i++) {
            check();
            int j = moves.get(i);
            divisor[i] = i == 0 ? cost[j] : divisor[i - 1].gcd(cost[j]);
            used = used.add(cost[j].multiply(point[j]));
            free = free.add(cost[j].multiply(total[slot[j]]));
        }
        if (residual.mod(divisor[divisor.length-1]).signum() != 0) return false;
        for (int i = moves.size() - 1; i > 0; i--) {
            charge(24);
            int j = moves.get(i);
            var g = divisor[i - 1];
            var left = total[slot[j]];
            used = used.subtract(cost[j].multiply(point[j]));
            free = free.subtract(cost[j].multiply(left));
            var proposed = CountEquationPeel.closest(j, -1, cost[j], g, point[j], used.divide(g),
                    point[j].add(left), used.add(free).divide(g), residual);
            if (proposed == null) return false;
            pay[i] = proposed.dx();
            residual = proposed.dy().multiply(g);
        }
        pay[0] = residual.divide(divisor[0]);
        for (int i = 0; i < moves.size(); i++) {
            check();
            int j = moves.get(i);
            if (pay[i].signum() != 0) move(total, closed, j, to[j], pay[i]);
        }
        return true;
    }

    // Borrow copies only from suppliers not yet settled. A negative move
    // returns copies to the recorded parent, preserving the slot equality.
    private void move(BigInteger[] total, boolean[] closed, int i, int k, BigInteger pay) {
        total[slot[i]] = total[slot[i]].subtract(pay);
        if (pay.compareTo(point[k]) <= 0) {
            transfer(i, k, pay);
            return;
        }
        for (int t : rows.get(slot[i]).terms().keySet()) {
            check();
            if (closed[stock[t]]) continue;
            var q = point[t].min(pay);
            transfer(i, t, q);
            pay = pay.subtract(q);
            if (pay.signum() == 0) return;
        }
        throw new IllegalStateException("Missing unsettled copies");
    }

    private void transfer(int i, int j, BigInteger dx) {
        point[i] = point[i].add(dx);
        point[j] = point[j].subtract(dx);
        available[stock[i]] = available[stock[i]].subtract(dx.multiply(cost[i]));
        available[stock[j]] = available[stock[j]].add(dx.multiply(cost[j]));
    }

    // Project slot and supplier totals alternately. Only positive column
    // factors are needed, one per source item. All rounded counts are
    // corrected and checked against the original integer prices.
    private BigInteger[] initial(int positions) {
        double[] scale = new double[rows.size()], sum = new double[rows.size()], demand = new double[rows.size()];
        for (int j = 0; j < slot.length; j++) {
            check();
            int s = slot[j], r = stock[j];
            if (r < 0) return null;
            var group = rows.get(s);
            demand[s] = group.upper().negate().doubleValue() * cost[j].doubleValue();
            scale[s] = demand[s] / group.terms().size();
            demand[r] = rows.get(r).upper().doubleValue();
        }
        for (int sweep = 0; sweep < SWEEPS; sweep++) {
            Arrays.fill(sum, 0);
            for (int j = 0; j < slot.length; j++) {
                check();
                sum[stock[j]] += scale[slot[j]];
            }
            for (int r = 2 * positions; r < rows.size(); r++) {
                check();
                scale[r] = demand[r] / sum[r];
            }
            for (int j = 0; j < slot.length; j++) {
                check();
                sum[slot[j]] += scale[stock[j]];
            }
            for (int s = 1; s < 2 * positions; s += 2) {
                check();
                scale[s] = demand[s] / sum[s];
            }
        }
        var result = new BigInteger[slot.length];
        for (int s = 1; s < 2 * positions; s += 2) {
            var total = rows.get(s).upper().negate();
            var left = total;
            int k = 0;
            for (int j : rows.get(s).terms().keySet()) {
                check();
                double amount = total.doubleValue() * (scale[stock[j]] / sum[s]);
                if (!Double.isFinite(amount) || amount >= Long.MAX_VALUE) return null;
                result[j] = ++k == rows.get(s).terms().size() ? left : left.min(valueOf(Math.round(amount)));
                left = left.subtract(result[j]);
            }
        }
        return result;
    }

    private boolean verify() {
        for (int j = 0; j < point.length; j++) {
            check();
            if (point[j].signum() < 0 || limit != null && point[j].compareTo(limit[j]) > 0) return false;
        }
        for (var row : rows) {
            check();
            var sum = ZERO;
            for (var e : row.terms().entrySet()) {
                check();
                sum = sum.add(point[e.getKey()].multiply(e.getValue()));
            }
            if (sum.compareTo(row.upper()) > 0) return false;
        }
        return true;
    }
}
