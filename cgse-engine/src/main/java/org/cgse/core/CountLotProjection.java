// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;

/**
 * Eliminate private conversion networks between two boundary firings.
 * The input materials have one producer U. The output materials have
 * one consumer D. No other firing touches an internal material. An
 * independent port U -> D remains in the main model and implies
 *
 *     runs(U) >= runs(D) - h
 *
 * where h is the number of withdrawals covered by the opening balance
 * on that port. Solve the integral bills for h prefunded withdrawals and
 * for one regular withdrawal separately. Their concatenation can cover
 * any external counts obeying the link, with surplus allowed. In
 * particular a large pooled cover that cannot pay for a single turn
 * no longer determines the physical order.
 *
 * A shared port may have additional suppliers. The same expansion can
 * then be tried conditionally. The original port row remains in the
 * relaxation, including every alternative supplier. The projection
 * drops constraints from the relaxation only. Counts
 * are expanded and the complete inventory is checked again before any
 * candidate can be returned. No local failure rules out a global plan.
 */
final class CountLotProjection<K> implements AutoCloseable {
    private enum Phase {
        ASSIGN, GROUP, PICK, BEGIN, ROW, INSERT, BASIS, CHECK, SCALE, LOTS, COVER, MIX, SOLVE, SAVE, REUSE, DROP, DONE
    }
    private record Pair(int supply, int demand) {}

    record Quota(int lot, BigInteger first, BigInteger repeated) {
        BigInteger turn(BigInteger total, BigInteger left) {
            var paid = total.subtract(left).subtract(first);
            if (paid.signum() < 0) return ONE.negate();
            return repeated.signum() == 0 ? ZERO : paid.divide(repeated);
        }

        BigInteger limit(BigInteger runs, BigInteger total, BigInteger left) {
            var paid = total.subtract(left);
            if (paid.compareTo(first) < 0) return runs.min(first.subtract(paid));
            if (repeated.signum() == 0) return runs;
            var rest = left.remainder(repeated);
            return runs.min(rest.signum() == 0 ? repeated : rest);
        }
    }

    private static final class Group {
        final Pair boundary;
        final List<Integer> columns = new ArrayList<>();
        final List<Integer> rows = new ArrayList<>();
        BigInteger prepaid;
        long entries;
        int ordinal = -1;
        BigInteger[] opening, regular;

        Group(Pair boundary, BigInteger prepaid) {
            this.boundary = boundary;
            this.prepaid = prepaid;
        }
    }

    private final List<BalancedFlow.Material<K>> rows;
    private final Map<K, Long> stock;
    private final PlanningBudget budget;
    private final Map<Pair, Group> links = new LinkedHashMap<>();
    private final List<Group> projected = new ArrayList<>();
    private int[] from, to, id;
    private Group[] assigned;
    private BitSet supplies, demands;
    private final List<Group> alternatives = new ArrayList<>();
    private Iterator<Group> groups;
    private Group active;
    private CountDualTableau local;
    private CountLotBasis basis;
    private CountLotMix mix;
    private BatchCoverSearch cover;
    private BalancedFlow.Material<K> feed, output;
    private BigInteger available;
    private BigInteger remainder;
    private BigInteger multiple = ONE;
    private Phase phase = Phase.ASSIGN;
    private Iterator<Map.Entry<Integer, BigInteger>> terms;
    private int index, slot;
    private boolean opening, tightDemand;
    private long memory;

    CountLotProjection(List<BalancedFlow.Material<K>> rows, int columns,
                       Map<K, Long> stock, PlanningBudget budget) {
        this.rows = rows;
        this.stock = stock;
        this.budget = budget;
        if (!reserve(columns * 112L + 1152L + rows.size() * 448L + ((columns + 63L) >>> 6) * 16L)) return;
        supplies = new BitSet(columns);
        demands = new BitSet(columns);
        from = new int[columns];
        to = new int[columns];
        id = new int[columns];
        assigned = new Group[columns];
        Arrays.fill(from, -1);
        Arrays.fill(to, -1);
    }

    int size() { return projected.size(); }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) {
            phase = Phase.DONE;
            return false;
        }
        memory += bytes;
        return true;
    }

    boolean step() {
        for (int n = 0; n < 32 && phase != Phase.DONE; n++) {
            budget.check();
            switch (phase) {
                case ASSIGN -> assign();
                case GROUP -> group();
                case PICK -> pick();
                case BEGIN -> begin();
                case ROW -> row();
                case SCALE -> {
                    if (slot == active.rows.size() || multiple.equals(ONE)) startTable();
                    else multiple = multiple.gcd(balance(rows.get(active.rows.get(slot++))));
                }
                case INSERT -> {
                    if (!basis.insert()) return false;
                    if (basis.failed()) inequalities();
                    else { slot++; phase = Phase.ROW; }
                }
                case BASIS -> {
                    if (!basis.step()) return false;
                    if (basis.failed()) inequalities();
                    else { slot = 0; phase = Phase.CHECK; }
                }
                case CHECK -> check();
                case MIX -> {
                    if (!mix.step()) return false;
                    if (mix.solved()) {
                        slot = 0;
                        phase = Phase.CHECK;
                    } else startDual();
                }
                case LOTS -> lot();
                case COVER -> {
                    if (cover.step()) {
                        slot = 0;
                        if (cover.complete()) phase = Phase.SAVE;
                        else decline();
                    }
                }
                case SOLVE -> {
                    if (!local.step()) return false;
                    if (local.attained()) {
                        slot = 0;
                        phase = Phase.SAVE;
                    } else if (multiple.compareTo(ONE) > 0) {
                        // This phase needs an integral opening only in aggregate.
                        // Failure of a smaller packet cannot rule it out.
                        closeLocal();
                        multiple = ONE;
                        startTable();
                    } else decline();
                }
                case SAVE -> save();
                case REUSE -> reuse();
                case DROP -> {
                    if (slot < active.rows.size()) rows.get(active.rows.get(slot++)).projected = true;
                    else {
                        active.ordinal = projected.size();
                        projected.add(active);
                        phase = Phase.PICK;
                    }
                }
                default -> throw new IllegalStateException();
            }
        }
        return phase == Phase.DONE;
    }

    // -1 means unseen, -2 means absent or ambiguous.
    private static int merge(int a, int b) {
        return a == -1 || a == b ? b : -2;
    }

    private void assign() {
        if (index == rows.size()) { index = 0; phase = Phase.GROUP; return; }
        var m = rows.get(index);
        // Reachability has already identified both endpoints of a
        // private handoff. The size check excludes additional zero terms.
        if (handoff(m)) {
            from[m.drain] = merge(from[m.drain], m.source);
            to[m.source] = merge(to[m.source], m.drain);
            boundary(m, m.source, m.terms.get(m.source));
            index++;
            return;
        }
        if (terms == null) terms = m.terms.entrySet().iterator();
        if (!terms.hasNext()) {
            terms = null;
            index++;
            return;
        }
        var t = terms.next();
        int j = t.getKey();
        switch (t.getValue().signum()) {
            case -1 -> from[j] = merge(from[j], m.source < 0 ? -2 : m.source);
            case 1 -> {
                int drain = m.drain;
                to[j] = merge(to[j], drain < 0 ? -2 : drain);
                if (drain >= 0) boundary(m, j, t.getValue());
            }
            default -> from[j] = to[j] = -2;
        }
    }

    private boolean handoff(BalancedFlow.Material<K> m) {
        return m.source >= 0 && m.drain >= 0 && m.terms.size() == 2;
    }

    private void boundary(BalancedFlow.Material<K> m, int supply, BigInteger output) {
        var consumption = m.terms.get(m.drain).negate();
        if (output.compareTo(consumption) > 0) return;
        var limit = m.available(stock).divide(consumption);
        var key = new Pair(supply, m.drain);
        var group = links.get(key);
        if (group == null) {
            if (m.source >= 0 || reserve(352)) links.put(key, new Group(key, limit));
        } else group.prepaid = group.prepaid.min(limit);
    }

    private void group() {
        if (index == from.length) {
            index = 0;
            groups = alternatives.iterator();
            phase = groups.hasNext() ? Phase.PICK : Phase.DONE;
            return;
        }
        int j = index++;
        if (from[j] < 0 || to[j] < 0 || from[j] == to[j]) return;
        var g = links.get(new Pair(from[j], to[j]));
        if (g == null) return;
        assigned[j] = g;
        id[j] = g.columns.size();
        g.columns.add(j);
        if (g.columns.size() == 2) {
            alternatives.add(g);
            supplies.set(g.boundary.supply);
            demands.set(g.boundary.demand);
        }
    }

    private void indexRow(int column) {
        var group = assigned[column];
        if (group == null || group.columns.size() < 2) return;
        group.entries++;
        var ids = group.rows;
        if ((ids.isEmpty() || ids.get(ids.size() - 1) != index) && reserve(48)) ids.add(index);
    }

    private void pick() {
        if (index < rows.size()) {
            var m = rows.get(index);
            // A surviving internal column must have the same input
            // source and output drain at every nonzero incidence. Rows
            // outside both boundary sets therefore need no second scan.
            if ((m.source < 0 || !supplies.get(m.source)) && (m.drain < 0 || !demands.get(m.drain))) {
                index++;
                return;
            }
            if (handoff(m)) {
                indexRow(m.source);
                if (phase != Phase.DONE) indexRow(m.drain);
                index++;
                return;
            }
            if (terms == null) terms = m.terms.entrySet().iterator();
            if (terms.hasNext()) indexRow(terms.next().getKey());
            else { terms = null; index++; }
            return;
        }
        if (!groups.hasNext()) { phase = Phase.DONE; return; }
        active = groups.next();
        var pair = active.boundary;
        if (active.rows.isEmpty() || internal(pair.supply) || internal(pair.demand)) return;
        active.regular = new BigInteger[active.columns.size()];
        opening = active.prepaid.signum() > 0;
        if (opening) active.opening = new BigInteger[active.columns.size()];
        phase = Phase.BEGIN;
    }

    private boolean internal(int column) {
        var group = assigned[column];
        return group != null && group.columns.size() > 1;
    }

    private void begin() {
        slot = 0;
        tightDemand = false;
        multiple = ONE;
        if (active.rows.size() > 2 && active.rows.size() >= active.columns.size())
            basis = CountLotBasis.create(active.columns.size(), active.entries, budget);
        if (basis != null) phase = Phase.ROW;
        else inequalities();
    }

    private void inequalities() {
        slot = 0;
        if (basis != null) {
            basis.close();
            basis = null;
            // Where both sides can determine a complete mix, also try
            // meeting the output exactly with some input left unused.
            if (!tightDemand && active.rows.size() >= 2L * active.columns.size()) {
                tightDemand = true;
                basis = CountLotBasis.create(active.columns.size(), active.entries, budget);
                if (basis != null) { phase = Phase.ROW; return; }
            }
        }
        if (opening && active.rows.size() > 2 && active.prepaid.compareTo(ONE) > 0) {
            // If every balance is a multiple of m, a mix for RHS/m
            // expands to a valid integer mix for the whole opening.
            // The converse need not hold. Keep the original rows.
            multiple = active.prepaid;
            phase = Phase.SCALE;
        } else startTable();
    }

    private void startTable() {
        slot = 0;
        if (active.rows.size() > 2)
            mix = CountLotMix.create(active.columns.size(), active.rows.size(), active.entries, budget);
        if (mix != null) phase = Phase.ROW;
        else startDual();
    }

    private void startDual() {
        if (mix != null) { mix.close(); mix = null; }
        slot = 0;
        local = new CountDualTableau(active.columns.size(), budget);
        phase = Phase.ROW;
    }

    private BigInteger balance(BalancedFlow.Material<K> m) {
        var link = active.boundary;
        var use = m.terms.getOrDefault(link.demand, ZERO);
        return opening ? m.available(stock).add(use.multiply(active.prepaid)) :
                m.terms.getOrDefault(link.supply, ZERO).add(use);
    }

    private void row() {
        if (slot == active.rows.size()) {
            if (basis != null) {
                basis.solve(true);
                phase = Phase.BASIS;
                return;
            }
            phase = mix != null ? Phase.MIX : Phase.SOLVE;
            if (slot == 2) {
                var a = rows.get(active.rows.get(0));
                var b = rows.get(active.rows.get(1));
                boolean first = a.terms.getOrDefault(active.columns.get(0), ZERO).signum() < 0;
                feed = first ? a : b;
                output = first ? b : a;
                available = balance(feed);
                var need = balance(output).negate();
                if (available.signum() >= 0 && need.signum() > 0) {
                    if (!reserve(512L + active.columns.size() * 256L)) return;
                    cover = new BatchCoverSearch(need, budget, budget.availableBytes());
                    slot = 0;
                    phase = Phase.LOTS;
                }
            }
            return;
        }
        var m = rows.get(active.rows.get(slot));
        var link = active.boundary;
        if (terms == null) {
            if (basis != null) {
                // Spend a complete input lot first. Its outputs can exceed
                // the amount withdrawn, especially on co-product routes.
                var supply = balance(m);
                if (tightDemand ? supply.signum() > 0 : supply.signum() < 0) { slot++; return; }
                basis.begin(supply.negate());
            } else {
                var rhs = balance(m);
                if (!multiple.equals(ONE)) rhs = rhs.divide(multiple);
                if (mix != null) mix.begin(rhs);
                else if (!local.begin(rhs)) { phase = Phase.DONE; return; }
            }
            terms = m.terms.entrySet().iterator();
        }
        if (terms.hasNext()) {
            var t = terms.next();
            int j = t.getKey();
            if (j == link.supply || j == link.demand || t.getValue().signum() == 0) return;
            if (assigned[j] != active || m.projected) {
                // Not private. Keep every row in the global problem.
                terms = null;
                decline();
            } else if (basis != null) basis.term(id[j], t.getValue());
            else if (mix != null) mix.term(id[j], t.getValue());
            else if (!local.term(id[j], t.getValue())) phase = Phase.DONE;
        } else if (basis != null) {
            terms = null;
            phase = Phase.INSERT;
        } else {
            if (mix != null) mix.end();
            else local.end();
            terms = null;
            slot++;
        }
    }

    // Recheck both sides, including skipped rows and every supplier. No
    // row may be removed if it also touches an unaccounted firing.
    private void check() {
        if (slot == active.rows.size()) { slot = 0; phase = Phase.SAVE; return; }
        var m = rows.get(active.rows.get(slot));
        if (terms == null) {
            if (m.projected) { decline(); return; }
            remainder = balance(m);
            terms = m.terms.entrySet().iterator();
        }
        if (!terms.hasNext()) {
            terms = null;
            if (remainder.signum() < 0) {
                if (mix == null) inequalities();
                else if (mix.retry()) phase = Phase.MIX;
                else startDual();
            } else slot++;
            return;
        }
        var t = terms.next();
        int j = t.getKey();
        if (j == active.boundary.supply || j == active.boundary.demand || t.getValue().signum() == 0) return;
        if (assigned[j] != active) { terms = null; decline(); return; }
        remainder = remainder.add(t.getValue().multiply(scaledCount(id[j])));
    }

    // Two private rows often encode a single unbounded integer cover.
    // Use residue distances directly, even when all rates are equal.
    private void lot() {
        if (slot == active.columns.size()) { phase = Phase.COVER; return; }
        var j = active.columns.get(slot++);
        var cost = feed.terms.getOrDefault(j, ZERO).negate();
        var gain = output.terms.getOrDefault(j, ZERO);
        if (cost.signum() > 0 && gain.signum() > 0) cover.add(gain, cost);
        else {
            cover.close();
            cover = null;
            phase = Phase.SOLVE;
        }
    }

    private void decline() {
        closeLocal();
        phase = Phase.PICK;
    }

    private void closeLocal() {
        if (basis != null) { basis.close(); basis = null; }
        if (mix != null) { mix.close(); mix = null; }
        if (cover != null) { cover.close(); cover = null; }
        if (local != null) { local.close(); local = null; }
    }

    private BigInteger scaledCount(int column) {
        var count = mix != null ? mix.count(column) : basis != null ? basis.count(column) :
                cover != null ? cover.count(column) : local.count(column);
        return multiple.equals(ONE) ? count : count.multiply(multiple);
    }

    private void save() {
        if (slot < active.columns.size()) {
            var count = scaledCount(slot);
            if (cover != null) {
                available = available.add(count.multiply(feed.terms.get(active.columns.get(slot))));
                if (available.signum() < 0) { decline(); return; }
            }
            if (!reserve(96 + (count.bitLength() >>> 3))) return;
            (opening ? active.opening : active.regular)[slot++] = count;
            return;
        }
        closeLocal();
        slot = 0;
        phase = !opening ? Phase.DROP : multiple.equals(active.prepaid) ? Phase.REUSE : Phase.BEGIN;
        opening = false;
    }

    // For an opening constructed as h identical packets, stock + h*(use
    // + net(packet)) >= 0. If a regular firing supplies at least stock/h
    // in every coordinate, the same packet also pays for a regular turn.
    // An indivisible aggregate opening never reaches this phase.
    private void reuse() {
        if (slot < active.rows.size()) {
            var m = rows.get(active.rows.get(slot++));
            var supply = m.terms.getOrDefault(active.boundary.supply, ZERO);
            if (m.available(stock).compareTo(supply.multiply(multiple)) > 0)
                phase = Phase.BEGIN;
            return;
        }
        int j = slot - active.rows.size();
        if (j == active.columns.size()) {
            slot = 0;
            phase = Phase.DROP;
        } else {
            var count = active.opening[j];
            if (!multiple.equals(ONE)) {
                count = count.divide(multiple);
                if (!reserve(96 + (count.bitLength() >>> 3))) return;
            }
            active.regular[j] = count;
            slot++;
        }
    }

    boolean expand(BigInteger[] point) {
        while (index < projected.size()) {
            var g = projected.get(index);
            if (slot == g.columns.size()) { slot = 0; index++; continue; }
            budget.check();
            var count = point[g.boundary.demand];
            var result = count.subtract(g.prepaid).max(ZERO).multiply(g.regular[slot]);
            if (count.signum() > 0 && g.opening != null) result = result.add(g.opening[slot]);
            point[g.columns.get(slot++)] = result;
            return false;
        }
        return true;
    }

    Quota quota(int column) {
        var g = assigned[column];
        if (g == null || g.ordinal < 0) return null;
        int i = id[column];
        return new Quota(g.ordinal, g.opening == null ? ZERO : g.opening[i], g.regular[i]);
    }

    void rewind() { index = slot = 0; }

    @Override public void close() {
        closeLocal();
        budget.release(memory);
        memory = 0;
    }
}
