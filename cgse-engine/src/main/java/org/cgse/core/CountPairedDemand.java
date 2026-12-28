// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import org.cgse.core.CountPairLots.Column;
import org.cgse.core.CountPairLots.Mix;

import java.math.BigInteger;
import java.util.*;
import java.util.function.IntFunction;

import static java.math.BigInteger.ZERO;
import static java.math.BigInteger.valueOf;
import static org.cgse.core.PlanningBudget.Operation.INTEGER;

/**
 * Try to fund two outstanding materials together before separating their
 * individual balances. Keep a suffix of the physical word. Prepending q
 * firings with debit a and net gain g needs max(a+(q-1)*max(0,-g), need-q*g).
 * This also accounts for returning the same key. The search is incomplete:
 * it commits a row once, tries sparse supports, and never proves infeasibility.
 */
final class CountPairedDemand<K> implements AutoCloseable {
    private final List<BalancedFlow.Material<K>> order;
    private final Map<K, BalancedFlow.Material<K>> materials;
    private final IntFunction<GraphRecipe<K>> recipes;
    private final PlanningBudget budget;
    private final BitSet open = new BitSet(), committed = new BitSet();
    private final Deque<Frame> path = new ArrayDeque<>();
    private final List<Change> undo = new ArrayList<>();
    private final List<PlanStep> suffix = new ArrayList<>();
    private final BigInteger[] need, stock, point;
    private record Change(int row, BigInteger before) {}
    private boolean descend = true;
    private long branches;
    private long memory;
    private int initialized;
    private PlanStep witness;
    private final BigInteger target;
    private final boolean preview;
    private final Map<K, Long> available;
    private final Map<K, BigInteger> bill = new LinkedHashMap<>();
    private Iterator<Map.Entry<K, BigInteger>> debts;
    private CountCreditProof<K> proof;
    private boolean triedPricing, shortageProved, partialBound;
    private Map.Entry<K, BigInteger> nextDebt;

    CountPairedDemand(List<BalancedFlow.Material<K>> rows, Map<K, BalancedFlow.Material<K>> materials,
                      IntFunction<GraphRecipe<K>> recipes, int columns, Map<K, Long> available,
                      BigInteger amount, boolean preview, PlanningBudget budget) {
        this.available = available;
        this.target = amount;
        this.preview = preview;
        this.order = rows;
        this.materials = materials;
        this.recipes = recipes;
        this.budget = budget;
        // Rows close at most once along a path. The supplier cursors are
        // bounded by their incidences; the undo log contains one entry per
        // affected column/row pair. Do not materialize combinations.
        long arcs = 0;
        for (var row : rows) { budget.check(); arcs += row.terms.size(); }
        long bytes = 3072L + 1248L * rows.size() + 176L * columns + 208L * arcs;
        if (!budget.tryReserve(bytes)) {
            stock = need = point = null;
            return;
        }
        memory = bytes;
        need = new BigInteger[rows.size()];
        stock = new BigInteger[rows.size()];
        point = new BigInteger[columns];
    }

    private void update(int i, BigInteger v) {
        need[i] = v;
        if (!order.get(i).raw) open.set(i, v.compareTo(stock[i]) > 0);
    }

    private void prepend(int id, BigInteger q) {
        if (id < 0) return;
        var recipe = recipes.apply(id);
        point[id] = q;
        suffix.add(PlanStep.batch(recipe.id(), q));
        for (var item : recipe.inputs().entrySet()) apply(id, q, item.getKey(), item.getValue());
        for (var key : recipe.outputs().keySet()) if (!recipe.inputs().containsKey(key)) apply(id, q, key, 0L);
    }

    private void apply(int id, BigInteger q, K key, long debit) {
        budget.check();
        var m = materials.get(key);
        if (m == null || m.index < 0) return;
        var g = m.terms.getOrDefault(id, ZERO);
        var old = need[m.index];
        var amount = valueOf(debit);
        if (g.signum() < 0) {
            // max(a + (q-1)*loss, old + q*loss) = max(a-loss,old) + q*loss.
            amount = ExactAmounts.addProduct(amount.add(g).max(old), g.negate(), q);
        } else amount = amount.max(ExactAmounts.addProduct(old, g.negate(), q));
        if (amount.equals(old)) return;
        undo.add(new Change(m.index, old));
        update(m.index, amount);
    }

    private final class Frame {
        final int x, y;
        final int mark = undo.size(), start = suffix.size();
        Column debt;
        boolean reached, shifted;
        private boolean joint = true;
        final List<Column> suppliers = new ArrayList<>();
        int width = 1, i, j = 1, k = 2; // one, two, then three positive columns
        Mix last;
        Mix tried, retry;
        int rotations;

        Frame(int x, int y) {
            this.x = x;
            this.y = y;
            debt = new Column(-1, need[x].subtract(stock[x]), y < 0 ? ZERO : need[y].subtract(stock[y]));
            gather(order.get(x), false);
            if (y >= 0) gather(order.get(y), true);
            var gx = ZERO;
            var gy = ZERO;
            for (var supplier : suppliers) {
                budget.check();
                if (!gx.equals(BigInteger.ONE)) gx = gx.gcd(supplier.x());
                if (!gy.equals(BigInteger.ONE)) gy = gy.gcd(supplier.y());
                if (gx.equals(BigInteger.ONE) && (y < 0 || gy.equals(BigInteger.ONE))) break;
            }
            if (gx.signum() == 0 || debt.x().mod(gx).signum() != 0 ||
                    y >= 0 && (gy.signum() == 0 || debt.y().mod(gy).signum() != 0)) suppliers.clear();
        }

        void gather(BalancedFlow.Material<K> row, boolean second) {
            for (var t : row.terms.entrySet()) {
                budget.check();
                if (t.getValue().signum() <= 0) continue;
                int id = t.getKey();
                var a = order.get(x).terms.getOrDefault(id, ZERO);
                var b = y < 0 ? ZERO : order.get(y).terms.getOrDefault(id, ZERO);
                if (point[id] != null || a.signum() < 0 || b.signum() < 0 || second && a.signum() > 0 ||
                        recipes.apply(id).batchSensitiveInputs()) continue;
                joint &= a.signum() > 0 && b.signum() > 0;
                suppliers.add(new Column(id, a, b));
            }
        }

        void restore() {
            if (tried == null) return;
            if (shifted) {
                for (var column : suppliers) {
                    budget.check();
                    point[column.id()] = null;
                }
            } else {
                point[tried.first()] = null;
                if (tried.second() >= 0) point[tried.second()] = null;
                if (tried.third() >= 0) point[tried.third()] = null;
            }
            while (undo.size() > mark) {
                budget.check();
                var old = undo.remove(undo.size() - 1);
                update(old.row, old.before);
            }
            suffix.subList(start, suffix.size()).clear();
            tried = null;
        }

        void use(Mix mix) {
            reached = true;
            tried = mix;
            if (shifted) {
                for (var column : suppliers) {
                    prepend(column.id(), BigInteger.ONE.add(mix.extra(column.id())));
                }
            } else {
                prepend(mix.first(), mix.x());
                prepend(mix.second(), mix.y());
                prepend(mix.third(), mix.z());
            }
        }

        boolean exhausted() {
            if (last != null || rotations > 0) return false;
            if (width <= 3 && width <= suppliers.size() && (y >= 0 || width == 1)) return false;
            if (reached || shifted || !joint || suppliers.size() <= 3) return true;
            // A sparse correction after one turn of every source also
            // represents mixtures with more than three positive counts.
            var dx = debt.x();
            var dy = debt.y();
            for (var c : suppliers) {
                budget.check();
                dx = dx.subtract(c.x());
                dy = dy.subtract(c.y());
                if (dx.signum() < 0 || dy.signum() < 0) return true;
            }
            if ((dx.signum() == 0) != (dy.signum() == 0)) return true;
            debt = new Column(-1, dx, dy);
            shifted = true;
            width = 1; i = 0; j = 1; k = 2;
            return false;
        }

        Mix rotate(Mix m) {
            if (m.third() < 0) return new Mix(m.second(), m.y(), m.first(), m.x(), -1, ZERO);
            return new Mix(m.second(), m.y(), m.third(), m.z(), m.first(), m.x());
        }

        boolean returns(Mix m) {
            return m.second() >= 0 && (recipes.apply(m.first()).hasInputReturns() ||
                    recipes.apply(m.second()).hasInputReturns() ||
                    m.third() >= 0 && recipes.apply(m.third()).hasInputReturns());
        }

        Mix next() {
            if (rotations > 0) {
                rotations--;
                return retry = rotate(retry);
            }
            if (debt.x().signum() == 0 && debt.y().signum() == 0) {
                width = 4;
                return Mix.EMPTY;
            }
            var mix = sourceMix();
            // A returned input can change the required startup stock when
            // it is the last batch. Rotate this support before replacing it.
            if (!shifted && mix != null && returns(mix)) {
                rotations = mix.third() < 0 ? 1 : 2;
                retry = mix;
            }
            return mix;
        }

        Mix sourceMix() {
            if (last != null) {
                var mix = last;
                last = null;
                return mix;
            }
            int n = suppliers.size();
            int bits = Math.max(debt.x().bitLength(), debt.y().bitLength()) + 64;
            if (width == 1) {
                var a = suppliers.get(i++);
                if (i == n) { i = 0; width++; }
                if (a.x().signum() == 0 || y >= 0 && a.y().signum() == 0) return null;
                budget.operations(INTEGER, bits, 3);
                var qr = debt.x().divideAndRemainder(a.x());
                if (qr[1].signum() != 0 || !a.y().multiply(qr[0]).equals(debt.y())) return null;
                return new Mix(a.id(), qr[0], -1, ZERO, -1, ZERO);
            }
            var c = width == 3 ? suppliers.get(k) : null;
            budget.operations(INTEGER, bits, c == null ? 10 : 24);
            var ends = CountPairLots.fit(suppliers.get(i), suppliers.get(j), c, debt);
            if (ends != null && ends.last() != null) {
                budget.operations(INTEGER, bits, 8);
                last = ends.last();
            }
            if (width == 2 || ++k == n) {
                if (++j == n - width + 2) {
                    if (++i == n - width + 1) { width++; i = 0; }
                    j = i + 1;
                }
                k = j + 1;
            }
            return ends == null ? null : ends.first();
        }
    }

    boolean step() {
        if (memory == 0) return true;
        if (initialized < order.size()) {
            var m = order.get(initialized++);
            stock[m.index] = m.index == 0 ? ZERO : PlanningInventory.exactAmount(available, m.key);
            update(m.index, m.index == 0 ? target : ZERO);
            return false;
        }
        if (debts != null) return certify();
        if (descend) {
            descend = false;
            if (!committed.intersects(open)) {
                if (!open.isEmpty()) chooseRows();
                else if (eligible()) {
                    if (bill.isEmpty()) return finish();
                    triedPricing = true;
                    debts = bill.entrySet().iterator();
                    return false;
                }
            }
        }
        if (path.isEmpty()) return true;
        var frame = path.peek();
        frame.restore();
        if (frame.exhausted()) {
            path.pop();
            committed.clear(frame.x);
            if (frame.y >= 0) committed.clear(frame.y);
        } else {
            var mix = frame.next();
            if (mix != null) {
                frame.use(mix);
                descend = true;
            }
        }
        return false;
    }

    private void chooseRows() {
        int x = -1, y = -1;
        for (int i = open.nextSetBit(0); i >= 0; i = open.nextSetBit(i + 1)) {
            budget.check();
            int cost = order.get(i).terms.size();
            if (x < 0 || cost < order.get(x).terms.size()) { y = x; x = i; }
            else if (y < 0 || cost < order.get(y).terms.size()) y = i;
        }
        path.push(new Frame(x, y));
        branches++;
        committed.set(x);
        if (y >= 0) committed.set(y);
    }

    private boolean eligible() {
        bill.clear();
        for (var m : order) {
            budget.check();
            if (!m.raw || need[m.index].compareTo(stock[m.index]) <= 0) continue;
            if (!preview || triedPricing || m.perPush) return false;
            bill.put(m.key, need[m.index].subtract(stock[m.index]));
        }
        return true;
    }

    // Try to price one complete bill. If any component fails, a unit
    // lower bound on even one raw still proves stock is insufficient.
    // Otherwise resume the suffix search for a funded solution.
    private boolean certify() {
        if (proof == null) {
            if (nextDebt == null) {
                if (!debts.hasNext()) {
                    debts = null;
                    return shortageProved && finish();
                }
                nextDebt = debts.next();
            }
            BigInteger lower = partialBound ? BigInteger.ONE : nextDebt.getValue();
            proof = CountCreditProof.withInventory(order, materials.get(nextDebt.getKey()).index,
                    available, target, lower, point, budget);
        }
        if (!proof.done()) proof.advance();
        if (!proof.done()) return false;
        boolean valid = proof.proved();
        proof.close();
        proof = null;
        shortageProved |= valid;
        if (valid || partialBound || nextDebt.getValue().equals(BigInteger.ONE)) nextDebt = null;
        if (!valid) partialBound = true;
        return shortageProved && partialBound && finish();
    }

    private boolean finish() {
        Collections.reverse(suffix);
        witness = new PlanStep.Sequence(suffix);
        budget.note("paired_demand", "batches=" + suffix.size() + "; branches=" + branches + "; paid=" + bill.size());
        return true;
    }

    boolean tight() { return !partialBound; }
    PlanStep witness() { return witness; }
    void bindings(Map<String, GraphRecipe<K>> bindings) {
        for (int i = 0; i < point.length; i++) {
            budget.check();
            if (point[i] != null) {
                var recipe = recipes.apply(i);
                bindings.put(recipe.id(), recipe);
            }
        }
    }

    Map<K, BigInteger> gaps() { return bill; }

    @Override public void close() {
        if (proof != null) proof.close();
        budget.release(memory);
        memory = 0;
    }
}
