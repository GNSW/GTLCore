// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.ZERO;

/**
 * Minimize purchases from one terminal at a fixed stock of another.
 * Every group needs at least N runs and has nonnegative tariffs. At
 * minimum spend in the reserve currency, start on the cheapest endpoint
 * per group. Sweep the segments of the lower convex hull in descending
 * order of their savings / additional spend. This is optimal on the
 * fractional relaxation by the exchange argument. The first fractional
 * segment gives a supporting price for the whole residual order.
 *
 * The rounded quantities are only a proposal. At fixed minimum reserve
 * purchase, a bill attaining the ceiling of the fractional minimum is
 * Pareto tight, even if other integer optima exist.
 */
final class CountSupplyEnvelope {
    private static final class Group {
        Option anchor;
    }
    private record Option(int column, BigInteger debit, BigInteger spend, Group group) {}
    private record Shift(Option old, Option replacement, BigInteger gain, BigInteger cost,
                         BigInteger lots, Shift next) {}

    private final java.util.function.LongPredicate reserveBytes;
    private BigInteger[] assigned;
    private final List<Option> offers = new ArrayList<>();
    private Group group;
    private Correction correction;
    private final Deque<Option> hull = new ArrayDeque<>();
    private final PriorityQueue<Shift> queue;
    private final PriorityQueue<Option> options;
    private BigInteger lots, debt = ZERO, reserve = ZERO;
    private Option pending, tip, origin;
    private BigInteger debitUnit = ZERO, spendUnit = ZERO;
    private Shift head;
    private int primary = -1, secondary = -1;
    private boolean failed, exact, blocked;

    CountSupplyEnvelope(int variables, PlanningBudget budget, java.util.function.LongPredicate reserveBytes) {
        this.reserveBytes = reserveBytes;
        assigned = new BigInteger[variables];
        options = new PriorityQueue<>((a, b) -> {
            budget.check();
            int c = a.spend.compareTo(b.spend);
            if (c == 0) c = a.debit.compareTo(b.debit);
            return c == 0 ? Integer.compare(a.column, b.column) : c;
        });
        queue = new PriorityQueue<>((a, b) -> {
            budget.check();
            int c = b.gain.multiply(a.cost).compareTo(a.gain.multiply(b.cost));
            return c == 0 ? Integer.compare(a.replacement.column, b.replacement.column) : c;
        });
    }

    void price(int first, int second, BigInteger a, BigInteger b) {
        primary = first;
        secondary = second;
        debt = a;
        reserve = b;
    }

    void group(BigInteger required) { lots = required; group = new Group(); }
    void add(int column, BigInteger debit, BigInteger spend) {
        var option = new Option(column, debit, spend, group);
        // One alternative per group as the origin. Every feasible
        // substitution changes each coordinate by a multiple of its gcd.
        if (options.isEmpty()) origin = option;
        else {
            if (!debitUnit.equals(BigInteger.ONE)) debitUnit = debitUnit.gcd(debit.subtract(origin.debit));
            if (!spendUnit.equals(BigInteger.ONE)) spendUnit = spendUnit.gcd(spend.subtract(origin.spend));
        }
        offers.add(option);
        options.add(option);
    }

    boolean build() {
        if (pending == null) pending = options.poll();
        if (pending != null) {
            Option left = hull.peekLast();
            if (left != null) {
                if (pending.debit.compareTo(left.debit) >= 0) {
                    pending = null;
                    return false;
                }
                if (hull.size() > 1) {
                    hull.removeLast();
                    Option previous = hull.getLast();
                    if (!convex(previous, left, pending)) return false;
                    hull.addLast(left);
                }
            }
            hull.addLast(pending);
            pending = null;
            return false;
        }
        if (hull.isEmpty()) { failed = true; return true; }
        Option end = hull.removeLast();
        if (tip != null) {
            head = new Shift(end, tip, end.debit.subtract(tip.debit),
                    tip.spend.subtract(end.spend), lots, head);
        }
        if (!hull.isEmpty()) { tip = end; return false; }
        debt = CountBounds.addProduct(debt, end.debit, lots);
        reserve = CountBounds.addProduct(reserve, end.spend, lots);
        end.group.anchor = end;
        assigned[end.column] = lots;
        if (head != null) queue.add(head);
        head = null;
        tip = null;
        return true;
    }

    private static boolean convex(Option a, Option b, Option c) {
        var before = a.debit.subtract(b.debit).multiply(c.spend.subtract(b.spend));
        var after = b.debit.subtract(c.debit).multiply(b.spend.subtract(a.spend));
        return before.compareTo(after) > 0;
    }

    boolean step(long allowance) {
        if (correction != null) return correction.step();
        if (queue.isEmpty() || reserve.signum() >= 0 || debt.signum() <= 0) {
            exact = true;
            blocked = reserve.signum() > 0 || debt.signum() > 0;
            return true;
        }
        var move = queue.remove();
        var runs = reserve.negate().divide(move.cost).min(move.lots);
        if (runs.signum() != 0) {
            assigned[move.old.column] = move.lots.subtract(runs);
            assigned[move.replacement.column] = runs;
            reserve = CountBounds.addProduct(reserve, move.cost, runs);
            debt = debt.subtract(move.gain.multiply(runs));
        }
        if (runs.equals(move.lots)) {
            move.old.group.anchor = move.replacement;
            if (move.next != null) queue.add(move.next);
            return false;
        }
        // Fractional saving on the last segment. For all smaller slopes
        // it is an upper bound as well. Purchases are integral.
        var limit = reserve.negate().divide(spendUnit);
        var step = move.cost.divide(spendUnit);
        var benefit = move.gain.divide(debitUnit);
        var best = debt.subtract(limit.multiply(benefit).divide(step).multiply(debitUnit));
        blocked = best.signum() > 0;
        exact = debt.signum() <= 0 || debt.equals(best);
        if (!exact && step.bitLength() < 31) {
            long m = step.longValue();
            long steps = 12 + offers.size() + (2 * m + 6) * m;
            if (steps <= allowance && reserveBytes.test(1024L + 24L * assigned.length + 640L * m)) {
                correction = new Correction(move, step, benefit, limit);
                return false;
            }
        }
        return true;
    }

    /**
     * At the fractional pivot a saving of q costs m reserve units. The
     * current endpoint is cheapest in every group at price q/m. Replacing
     * a lot by any other option with changes (x,y) therefore has loss
     * m*x + q*y >= 0. Allow unused reserve as a move (0,1).
     *
     * Drop the inventory of lots, keep only reserve modulo m. A shortest
     * path to the remaining capacity gives a rigorous upper bound on the
     * attainable saving. Reconstruct actual quantities (including signed
     * pivot shifts) before claiming that the bound is attained.
     */
    private final class Correction {
        private final Shift pivot;
        private final BigInteger modulus, saving;
        private final int m, goal;
        private final Option[] replace;
        private final BigInteger[] spend, loss, dist;
        private final int[] via;
        private final BitSet seen = new BitSet();
        private int i, selected = -1, at = -1;
        private BigInteger[] trial;
        private BigInteger spent = ZERO, unused = ZERO, attainable;

        Correction(Shift pivot, BigInteger step, BigInteger benefit, BigInteger limit) {
            this.pivot = pivot;
            modulus = step;
            saving = benefit;
            m = modulus.intValueExact();
            goal = limit.intValueExact();
            replace = new Option[m];
            spend = new BigInteger[m];
            loss = new BigInteger[m];
            dist = new BigInteger[m];
            via = new int[m];
            spend[1] = BigInteger.ONE;
            loss[1] = saving;
            dist[0] = ZERO;
        }

        boolean step() {
            if (trial != null) return lift();
            if (i < offers.size()) {
                add(offers.get(i++));
            } else if (at < 0) {
                if (i < offers.size() + m) {
                    int v = i++ - offers.size();
                    if (!seen.get(v) && dist[v] != null &&
                            (selected < 0 || dist[v].compareTo(dist[selected]) < 0)) selected = v;
                } else if (selected == goal) {
                    attainable = saving.multiply(BigInteger.valueOf(goal)).subtract(dist[goal]).divide(modulus).multiply(debitUnit);
                    blocked |= debt.compareTo(attainable) > 0;
                    if (attainable.signum() == 0) { exact = true; return true; }
                    trial = assigned.clone();
                    at = goal;
                } else {
                    at = selected;
                    seen.set(at);
                    i = offers.size();
                }
            } else if (i < offers.size() + m) {
                int d = i++ - offers.size();
                if (loss[d] != null) {
                    int v = (at + d) % m;
                    var next = dist[at].add(loss[d]);
                    if (dist[v] == null || next.compareTo(dist[v]) < 0) {
                        dist[v] = next;
                        via[v] = d;
                    }
                }
            } else {
                at = selected = -1;
                i = offers.size();
            }
            return false;
        }

        private void add(Option other) {
            Option base = other.group.anchor;
            var delta = other.spend.subtract(base.spend).divide(spendUnit);
            int d = delta.mod(modulus).intValue();
            if (d == 0) return;
            var cost = other.debit.subtract(base.debit).divide(debitUnit).multiply(modulus).add(delta.multiply(saving));
            if (cost.signum() < 0) throw new IllegalStateException("Invalid support price");
            if (loss[d] == null || cost.compareTo(loss[d]) < 0) {
                loss[d] = cost;
                spend[d] = delta;
                replace[d] = other;
            }
        }

        private boolean lift() {
            if (at != 0) {
                int d = via[at];
                spent = spent.add(spend[d]);
                var move = replace[d];
                if (move == null) unused = unused.add(BigInteger.ONE);
                else {
                    adjust(move.group.anchor, BigInteger.ONE.negate());
                    adjust(move, BigInteger.ONE);
                }
                at = (at - d + m) % m;
                return false;
            }
            var times = BigInteger.valueOf(goal).subtract(spent).divide(modulus);
            adjust(pivot.old, times.negate());
            adjust(pivot.replacement, times);
            if (negative == 0) {
                assigned = trial;
                debt = debt.subtract(attainable);
                reserve = reserve.remainder(spendUnit).subtract(unused.multiply(spendUnit));
                exact = true;
            }
            return true;
        }

        private int negative;
        private void adjust(Option option, BigInteger amount) {
            var current = trial[option.column];
            if (current == null) current = ZERO;
            if (current.signum() < 0) negative--;
            var next = current.add(amount);
            if (next.signum() < 0) negative++;
            trial[option.column] = next;
        }
    }

    boolean failed() { return failed; }
    boolean blocked() { return blocked; }
    BigInteger assigned(int v) { return assigned[v]; }
    BigInteger purchased(int r) {
        if (!exact) return ZERO;
        return r == primary ? debt.max(ZERO) : r == secondary ? reserve.max(ZERO) : ZERO;
    }
    int tightPurchases() {
        return exact ? (debt.signum() > 0 ? 1 : 0) + (reserve.signum() > 0 ? 1 : 0) : 0;
    }
}
