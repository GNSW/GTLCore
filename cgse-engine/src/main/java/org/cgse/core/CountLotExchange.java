// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;

/**
 * A pooled balance may cover several turns together even though the next
 * deposit is locked until the current withdrawal. Try a different mix of
 * conversions between a common deposit and withdrawal. Use multiples of
 * their shared firing divisor so the mix can be split between turns.
 *
 * Keep the other counts and the entire raw bill fixed. Solve all exchanges
 * together, including shared inventories and competing slot selections.
 * This restriction only proposes a point. It supplies neither a cut nor
 * a bound on the original problem. A lifted point still needs the ordinary
 * balance, binding and physical order checks.
 */
final class CountLotExchange<K> implements AutoCloseable {
    private enum Phase {
        PERIOD, ALIGN, SCAN, SLOTS, GROUPS, INDEX, BINDINGS, BALANCE, GOAL, PREFER, SOLVE, LIFT, DONE
    }

    private static final class Ends {
        BigInteger runs = ZERO;
        boolean deposit, withdrawal;
    }

    private final List<BalancedFlow.Material<K>> rows, slots;
    private final Map<K, Long> stock;
    private final Map<K, BigInteger> credits;
    private final BigInteger amount;
    private final BigInteger[] point;
    private final PlanningBudget budget;
    private final Map<Set<Integer>, Ends> links = new LinkedHashMap<>();
    private final BitSet shared = new BitSet(), locked = new BitSet(), flexible = new BitSet();
    private BigInteger[] factor, lifted, aligned;
    private BigInteger unit = ONE, radius;
    private int support;
    private int[] index;
    private int at, size, routes, distinct;
    private long memory;
    private boolean diversify, changed;
    private Phase phase = Phase.SCAN;
    private CountDualTableau tableau;
    private final boolean restorePools;
    private CountLotMix mix;
    private long entries;
    private Iterator<Map.Entry<Integer, BigInteger>> arc;
    private Iterator<Map.Entry<Set<Integer>, Ends>> groups;
    private Iterator<Integer> members;
    private Set<Integer> inner;
    private BigInteger copies, balance;
    private boolean competing, privateChoice, touched, reverse;

    CountLotExchange(List<BalancedFlow.Material<K>> rows, List<BalancedFlow.Material<K>> slots,
                     Map<K, Long> stock, BigInteger amount, Map<K, BigInteger> credits,
                     BigInteger[] point, PlanningBudget budget) {
        this(rows, slots, stock, amount, credits, point, budget, false);
    }

    CountLotExchange(List<BalancedFlow.Material<K>> rows, List<BalancedFlow.Material<K>> slots,
                     Map<K, Long> stock, BigInteger amount, Map<K, BigInteger> credits,
                     BigInteger[] point, PlanningBudget budget, boolean restorePools) {
        this.restorePools = restorePools;
        this.rows = rows;
        this.slots = slots;
        this.stock = stock;
        this.amount = amount;
        this.credits = credits;
        this.point = point;
        this.budget = budget;
        if (reserve(1536L + 96L * point.length)) {
            factor = new BigInteger[point.length];
            index = new int[point.length];
        }
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) { phase = Phase.DONE; return false; }
        memory += bytes;
        return true;
    }

    // Only a suspended pricing point may realign boundaries. A proposal
    // made after a scheduling rejection must retain its bindings.
    void alignPeriod() {
        if (phase == Phase.SCAN && amount.compareTo(ONE) > 0) phase = Phase.PERIOD;
    }

    private BigInteger count(int i) {
        if (aligned != null) return aligned[i];
        return point[i] == null ? ZERO : point[i];
    }

    // A fractional split rounded down independently on each route can
    // change the GCD of two boundaries by orders of magnitude. Look for a
    // common divisor of the target and a firing count or a unit neighbour.
    // Prefer many copies of a short block (unit > amount / unit).
    private void period() {
        if (at == point.length) {
            at = 0;
            phase = Phase.SCAN;
            if (unit.multiply(unit).compareTo(amount) <= 0) return;
            radius = unit.sqrt();
            // With pools omitted, exact residues can be genuine payments
            // from inventory. Do not round when the neighbourhood would
            // catch every residue, including perfectly ordinary splits.
            if (restorePools && radius.shiftLeft(1).add(ONE).compareTo(unit) >= 0) return;
            long bytes = 64L + 96L * point.length;
            if (!budget.tryReserve(bytes)) return;
            memory += bytes;
            aligned = new BigInteger[point.length];
            phase = Phase.ALIGN;
            return;
        }
        var x = count(at++);
        if (x.signum() <= 0) return;
        var r = x.remainder(amount);
        if (r.signum() == 0) return;
        unit = unit.max(amount.gcd(r));
        if (!r.equals(ONE)) unit = unit.max(amount.gcd(r.subtract(ONE)));
        var next = r.add(ONE);
        if (next.compareTo(amount) < 0) unit = unit.max(amount.gcd(next));
    }

    // Require an exact majority before using any adjusted value. A
    // sublinear neighbourhood absorbs small propagated rounding errors
    // without moving an arbitrary split to the nearest whole block.
    // This is only a candidate, never an integrality cut. Every row
    // (including those outside the exchange) is checked below.
    private void align() {
        int i = at++;
        var x = point[i] == null ? ZERO : point[i];
        aligned[i] = x;
        if (x.signum() > 0) {
            var r = x.remainder(unit);
            if (r.signum() == 0) support++;
            else {
                support--;
                var up = unit.subtract(r);
                if (up.compareTo(radius) <= 0) aligned[i] = x.add(up);
                else if (r.compareTo(radius) <= 0) aligned[i] = x.subtract(r);
            }
        }
        if (at == point.length) {
            if (support <= 0) aligned = null;
            at = 0;
            phase = Phase.SCAN;
        }
    }

    boolean step() {
        for (int i = 0; i < 32 && phase != Phase.DONE; i++) {
            budget.check();
            switch (phase) {
                case PERIOD -> period();
                case ALIGN -> align();
                case SCAN -> scan();
                case SLOTS -> slot();
                case GROUPS -> group();
                case INDEX -> index();
                case BINDINGS -> bind();
                case BALANCE -> balance();
                case GOAL -> goal();
                case PREFER -> prefer();
                case SOLVE -> {
                    if (mix != null) {
                        if (!mix.step()) return false;
                        if (!mix.solved()) { phase = Phase.DONE; break; }
                    } else {
                        if (!tableau.step()) return false;
                        if (!tableau.attained()) { phase = Phase.DONE; break; }
                    }
                    at = 0;
                    lifted = new BigInteger[point.length];
                    phase = Phase.LIFT;
                }
                case LIFT -> lift();
                default -> throw new IllegalStateException();
            }
        }
        return phase == Phase.DONE;
    }

    private void scan() {
        if (at == rows.size()) { at = 0; phase = Phase.SLOTS; return; }
        var m = rows.get(at);
        int boundary = m.source >= 0 ? m.source : m.drain;
        if (arc == null) {
            entries += m.terms.size();
            if (m.key == null || m.index == 0 || m.raw || m.perPush) { at++; return; }
            if (boundary >= 0 && m.terms.size() >= 3 && count(boundary).signum() > 0 &&
                    m.available(stock).signum() == 0) {
                if (!reserve(320 + 96L * m.terms.size())) return;
                inner = new LinkedHashSet<>();
            } else if (m.drain != -2 || slots.isEmpty()) { at++; return; }
            arc = m.terms.entrySet().iterator();
        }
        if (arc.hasNext()) {
            var t = arc.next();
            int i = t.getKey();
            if (m.drain == -2 && t.getValue().signum() < 0) shared.set(i);
            if (inner != null && i != boundary && t.getValue().signum() != 0) inner.add(i);
            return;
        }
        if (inner != null && inner.size() >= 2) {
            var ends = links.computeIfAbsent(inner, k -> new Ends());
            ends.runs = ends.runs.gcd(count(boundary));
            if (m.source >= 0) ends.deposit = true;
            else ends.withdrawal = true;
        }
        inner = null;
        arc = null;
        at++;
    }

    // Only the positive selection arcs can move. Never move the consumer
    // itself, even if another material places it in a conversion group.
    private void slot() {
        if (at == slots.size()) {
            groups = links.entrySet().iterator();
            phase = Phase.GROUPS;
            return;
        }
        var m = slots.get(at);
        if (arc == null) {
            arc = m.terms.entrySet().iterator();
            entries += m.terms.size(); // mirrored slot equality
            competing = privateChoice = false;
        }
        if (arc.hasNext()) {
            var t = arc.next();
            int i = t.getKey();
            locked.set(i);
            if (t.getValue().signum() > 0) {
                if (!shared.get(i)) privateChoice = true;
                else if (count(i).signum() > 0) competing = true;
            }
        } else if (competing && privateChoice) {
            if (members == null) members = m.terms.keySet().iterator();
            if (members.hasNext()) {
                int i = members.next();
                if (m.terms.get(i).signum() > 0) flexible.set(i);
                return;
            }
            members = null;
            arc = null;
            at++;
        } else {
            arc = null;
            at++;
        }
    }

    private void group() {
        if (members != null) {
            if (!members.hasNext()) { members = null; return; }
            int i = members.next();
            if (!locked.get(i)) factor[i] = factor[i] == null ? copies : factor[i].gcd(copies);
        } else if (groups.hasNext()) {
            var entry = groups.next();
            var ends = entry.getValue();
            if (!ends.deposit || !ends.withdrawal) return;
            distinct++;
            copies = ends.runs;
            members = entry.getKey().iterator();
        } else {
            at = 0;
            phase = Phase.INDEX;
        }
    }

    private void index() {
        if (at == point.length) {
            routes = size;
            at = flexible.nextSetBit(0);
            phase = Phase.BINDINGS;
        } else {
            if (factor[at] != null) {
                index[at] = ++size;
                diversify |= count(at).signum() == 0;
            }
            at++;
        }
    }

    private void bind() {
        if (at >= 0) {
            index[at] = ++size;
            factor[at] = ONE;
            at = flexible.nextSetBit(at + 1);
            return;
        }
        int penalties = diversify ? routes : 0;
        if (size == 0 || size > Integer.MAX_VALUE - penalties) { phase = Phase.DONE; return; }
        budget.note("lot_exchange", "groups=" + distinct + "; columns=" + size);
        if (restorePools) {
            // The outer solve omitted shared stock rows. Restore every
            // balance together, on the smaller integer lot coordinates.
            // Include room for both sides of slots and private preferences.
            long n = (long) rows.size() + slots.size() + (size - routes);
            if (n > Integer.MAX_VALUE || budget.proofJournal() != null) { phase = Phase.DONE; return; }
            mix = CountLotMix.create(size, (int) n, entries + size - routes, budget);
            if (mix == null) { phase = Phase.DONE; return; }
            mix.preferActive(routes);
        } else {
            tableau = new CountDualTableau(size + penalties, budget);
            tableau.propagateBounds();
        }
        at = 0;
        phase = Phase.BALANCE;
    }

    private boolean shifted(int i) { return !restorePools && !diversify && index[i] <= routes; }

    // Accumulate constants and install variable coefficients on the
    // same pass. In particular, a shifted lot contributes the very same
    // product to both. Only synthetic slot equalities need a second side.
    private void balance() {
        if (at == rows.size()) { at = mix == null ? 0 : routes; phase = Phase.GOAL; return; }
        var m = rows.get(at);
        if (arc == null) {
            balance = at == 0 ? amount.negate() : m.key == null ? ZERO :
                    m.available(stock).add(credits.getOrDefault(m.key, ZERO));
            touched = reverse = false;
            arc = m.terms.entrySet().iterator();
        }
        if (arc.hasNext()) {
            var t = arc.next();
            int i = t.getKey();
            if (index[i] == 0) {
                if (!reverse) balance = balance.add(count(i).multiply(t.getValue()));
                return;
            }
            var a = t.getValue().multiply(factor[i]);
            if (a.signum() == 0) return;
            if (!touched) {
                if (mix != null) mix.begin(ZERO);
                else if (!tableau.begin(ZERO)) { phase = Phase.DONE; return; }
                touched = true;
            }
            if (reverse) a = a.negate();
            else if (shifted(i)) balance = balance.add(a);
            if (mix != null) mix.term(index[i] - 1, a);
            else if (!tableau.term(index[i] - 1, a)) phase = Phase.DONE;
            return;
        }
        if (touched) {
            if (mix != null) mix.end(balance);
            else if (!tableau.endExchange(balance)) { phase = Phase.DONE; return; }
            if (!reverse && m.key == null) {
                reverse = true;
                touched = false;
                balance = balance.negate();
                arc = m.terms.entrySet().iterator();
                return;
            }
        } else if (balance.signum() < 0 || m.key == null && balance.signum() != 0) phase = Phase.DONE;
        arc = null;
        at++;
    }

    // If all conversions were used, keep one lot of each and minimize
    // additional lots. Otherwise give each unused route a unit penalty
    // via y + penalty >= 1. The penalty never buys physical inventory.
    private void goal() {
        if (at == routes) { at = flexible.nextSetBit(0); phase = Phase.PREFER; return; }
        if (diversify) {
            if (!tableau.begin(ONE.negate()) || !tableau.term(at, ONE) || !tableau.purchase(size + at)) {
                phase = Phase.DONE;
                return;
            }
            tableau.end();
        } else if (!tableau.minimize(at)) phase = Phase.DONE;
        at++;
    }

    private void prefer() {
        if (at < 0) { phase = Phase.SOLVE; return; }
        if (shared.get(at)) {
            if (mix != null) {
                // Prefer the private alternative, preserving the shared
                // supplier. If it cannot pay, retry with all original rows.
                mix.begin(ZERO);
                mix.term(index[at] - 1, ONE.negate());
                mix.end();
            } else if (!tableau.minimize(index[at] - 1)) phase = Phase.DONE;
        }
        at = flexible.nextSetBit(at + 1);
    }

    private void lift() {
        int i = at++;
        if (index[i] == 0) lifted[i] = count(i);
        else {
            var y = mix == null ? tableau.count(index[i] - 1) : mix.count(index[i] - 1);
            lifted[i] = (shifted(i) ? y.add(ONE) : y).multiply(factor[i]);
        }
        if (!restorePools && !changed) changed = !lifted[i].equals(point[i] == null ? ZERO : point[i]);
        if (at == point.length) {
            phase = Phase.DONE;
            // An unchanged exchange after a scheduling rejection would
            // merely repeat the same trial. The relaxed pricing point,
            // however, has never been submitted with its pools restored.
            if (!restorePools && !changed) lifted = null;
            else budget.note("lot_exchange", mix == null ? "proposal; cuts=" + tableau.cuts()
                    : "proposal; restored pooled inventory");
        }
    }

    BigInteger[] result() { return phase == Phase.DONE ? lifted : null; }

    @Override public void close() {
        if (mix != null) mix.close();
        if (tableau != null) tableau.close();
        budget.release(memory);
        memory = 0;
    }
}
