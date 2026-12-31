// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import org.cgse.core.ExactLinearProgram.Constraint;

import static java.math.BigInteger.*;

/**
 * Reuse the discovered incidences of a consumer-first DAG. Try to meet a
 * lower bound on the total amount of additional raw material. A missed
 * bound does not establish either infeasibility or optimality. The owner
 * rechecks the actual shortfall and reconstructs the physical order.
 */
final class CountTerminalBalance<K> implements AutoCloseable {
    private final PlanningBudget budget;
    private final List<BalancedFlow.Material<K>> materials;
    private final Map<K, Long> stock;
    private final BigInteger amount;
    private final boolean preview;
    private final int columns;
    private final List<Constraint> rows = new ArrayList<>();
    private final List<Integer> payments = new ArrayList<>();
    private int index, row;
    private long memory, entries, lotBytes;
    private CountTerminalPrices physical, rates;
    private boolean refined, prepared;
    private BigInteger debt, bill;
    private CountTerminalLots<K> lots;
    private CountBounds bounds;
    private CountDiophantine restricted, unrestricted;
    private AnytimeQueue queue;
    private AnytimeQueue.Ticket model;
    private CountJump jump;
    private BigInteger[] low, high, result;
    private int[] priority;
    private int left = -1, right = -1;
    private boolean middle;

    CountTerminalBalance(List<BalancedFlow.Material<K>> materials, Map<K, Long> stock, BigInteger amount,
                         int columns, boolean preview, PlanningBudget budget) {
        this.materials = materials;
        this.stock = stock;
        this.amount = amount;
        this.columns = columns;
        this.preview = preview;
        this.budget = budget;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }

    private boolean prepare() {
        if (physical == null) {
            if (!reserve(2048L + 512L * columns + 512L * materials.size())) return true;
            rates = physical = new CountTerminalPrices(materials.size(), columns, null);
            index = materials.size();
        }
        var m = materials.get(--index);
        budget.charge(m.terms.size());
        if (rates == physical) entries += m.terms.size();
        var due = rates != physical ? physical.demand[m.index]
                : m.index == 0 ? amount : PlanningInventory.exactAmount(stock, m.key).negate();
        if (!rates.price(m, due)) return true;
        if (index > 0) return false;
        if (!preview && rates.value().signum() > 0) return true;

        BigInteger[] next = null;
        if (rates == physical) next = physical.denominations(materials, budget);
        else if (!refined) {
            next = rates.refine(materials, budget);
            refined = true;
        }
        if (next != null) {
            index = materials.size();
            rates = new CountTerminalPrices(index, columns, next);
            return false;
        }
        if (!rates.balanced() || !rates.tightDomain()) rates = physical;
        budget.charge(materials.size());
        if (rates.tightDomain()) rates.priceLots(materials, physical.demand);
        if (rates.bill().compareTo(physical.value()) < 0) {
            rates = physical;
            if (rates.tightDomain()) rates.priceLots(materials, physical.demand);
        }
        debt = rates.value();
        bill = rates.bill();
        lotBytes = 768L + 320L * columns + 192L * materials.size() + 448L * entries;
        queue = new AnytimeQueue(budget);
        if (reserve(lotBytes)) {
            lots = new CountTerminalLots<>(materials, amount, columns, physical, rates, budget);
            queue.add(lots);
        }
        if (rates.tightDomain()) model = queue.add(rows);
        prepared = true;
        return false;
    }

    private void equation(BalancedFlow.Material<K> m) {
        var scale = rates.scale(m.index);
        var terms = m.terms;
        if (!scale.equals(ONE)) {
            var divided = new LinkedHashMap<Integer, BigInteger>();
            terms.forEach((i, n) -> divided.put(i, n.divide(scale)));
            terms = divided;
        }
        var inverse = new LinkedHashMap<Integer, BigInteger>();
        terms.forEach((i, n) -> inverse.put(i, n.negate()));
        var space = rates.room[m.index];
        var due = rates.demand[m.index];
        if (space.signum() > 0) payments.add(rows.size());
        rows.add(new Constraint(terms, due));
        rows.add(new Constraint(inverse, due.negate().add(space)));
    }

    boolean branching() { return lots != null && lots.branching(); }

    boolean step() {
        if (!prepared) return prepare();
        var choice = queue.select();
        if (choice == null) return true;
        try (var turn = choice.begin()) {
            if (choice.key() == lots) {
                if (!lots.step()) return false;
                if (!lots.skipped() && lots.counts() != null && (preview || lots.cost().signum() == 0)) {
                    result = lots.counts();
                    bill = lots.cost();
                    return true;
                }
                lots = null;
                budget.release(lotBytes);
                memory -= lotBytes;
                if (model != null) model.ready(true);
                choice.finish();
            } else if (choice.key() == rows) {
                if (preparePayments()) choice.finish();
            } else if (choice.key() == jump) {
                if (!jump.step()) return false;
                result = jump.counts();
                jump.close();
                jump = null;
                choice.finish();
            } else if (choice.key() == unrestricted) {
                if (!unrestricted.step()) return false;
                result = unrestricted.counts();
                unrestricted.close();
                unrestricted = null;
                choice.finish();
            } else if (restricted == null) {
                if (advance()) restricted = candidate(false);
                else choice.finish();
            } else if (restricted.step()) {
                result = restricted.counts();
                restricted.close();
                restricted = null;
            }
        }
        return result != null;
    }

    // The lot cursor and the exact payment model use the same owner.
    // Only a completed candidate can escape either search.
    private boolean preparePayments() {
        if (row == 0) {
            long bytes = 1280L * materials.size() + 416L * entries + 256L * columns;
            if (lots != null) {
                if (!budget.tryReserveSpare(bytes)) {
                    model.ready(false);
                    return false;
                }
                memory += bytes;
            } else if (!reserve(bytes)) return true;
            budget.charge(columns);
            for (int i = 0; i < columns; ++i) {
                if (rates.loss[i].signum() > 0) rows.add(new Constraint(Map.of(i, ONE), ZERO));
            }
        }
        if (row < materials.size()) {
            var m = materials.get(row++);
            budget.charge(m.terms.size());
            equation(m);
            return false;
        }
        if (high == null) {
            if (bounds == null) bounds = CountBounds.propagationOnly(columns, rows, budget);
            if (!bounds.step()) return false;
            if (bounds.blocked()) return true;
            low = bounds.lowerBounds();
            high = bounds.upperBounds();
            bounds.close();
            bounds = null;
            budget.charge(columns);
            if (Arrays.equals(low, high)) { result = low; return true; }
            for (var hi : high) if (hi == null) return true;
            priority = rank();
            if (!payments.isEmpty()) {
                jump = new CountJump(rows, low, high, budget, null);
                queue.add(jump);
                queue.add(payments);
            }
            // A single possible payment is already fixed by total debt.
            if (payments.size() != 1) {
                unrestricted = candidate(true);
                queue.add(unrestricted);
            }
        }
        return true;
    }
    // Estimated consumption pressure determines only the trial order.
    private int[] rank() {
        int[] rank = new int[payments.size()];
        if (payments.isEmpty()) return rank;
        double[] runs = new double[columns];
        for (var m : materials) if (!m.raw) {
            int producers = 0;
            double need = rates.demand[m.index].doubleValue();
            budget.charge(m.terms.size());
            for (var t : m.terms.entrySet()) {
                if (t.getValue().signum() < 0) need -= t.getValue().doubleValue() * runs[t.getKey()];
                else if (high[t.getKey()].signum() > 0) producers++;
            }
            if (producers > 0) for (var t : m.terms.entrySet()) if (t.getValue().signum() > 0) {
                int i = t.getKey();
                runs[i] = Math.max(low[i].doubleValue(),
                        Math.min(high[i].doubleValue(), need / producers / t.getValue().doubleValue()));
            }
        }
        double[] score = new double[rank.length];
        for (int i = 0; i < rank.length; i++) {
            var r = rows.get(payments.get(i));
            budget.charge(r.terms().size());
            double held = -r.upper().doubleValue(), use = 0;
            for (var t : r.terms().entrySet()) use -= t.getValue().doubleValue() * runs[t.getKey()];
            score[i] = (use - held) / (1 + held);
            int j = i;
            while (j > 0 && score[i] > score[rank[j - 1]]) {
                budget.check();
                rank[j] = rank[j - 1];
                j--;
            }
            rank[j] = i;
        }
        return rank;
    }

    // The restricted cursor first tries single deficits and then pairs.
    // It never holds up the independent all-terminal model.
    private boolean advance() {
        int size = priority.length;
        if (++right == size && size > 1 && debt.compareTo(ONE) > 0) {
            if (left + 2 < size) {
                if (left < 0) middle = !debt.testBit(0) && debt.compareTo(TWO) > 0;
                right = ++left + 1;
            } else if (middle) {
                middle = false;
                left = 0;
                right = 1;
            }
        }
        return right < size;
    }

    // Priced losses are excluded and the other balances imply exact total debt.
    private CountDiophantine candidate(boolean general) {
        int size = priority.length;
        var probe = rows;
        if (size > 0) {
            budget.charge(rows.size());
            probe = new ArrayList<>(rows);
            for (int i = 0; i < size; ++i) {
                int j = payments.get(i);
                var r = rows.get(j);
                var mirror = rows.get(j + 1);
                boolean selected = general || i == priority[right] || left >= 0 && i == priority[left];
                BigInteger min = !selected || general ? ZERO : middle ? debt.shiftRight(1) : left < 0 ? debt : ONE;
                BigInteger max = !selected ? ZERO : general || left < 0 ? debt : middle ? min : debt.subtract(ONE);
                var room = r.upper().add(mirror.upper());
                if (min.compareTo(room) > 0) return null;
                if (min.signum() > 0) probe.set(j, new Constraint(r.terms(), r.upper().subtract(min)));
                // If the opposite constraint follows from total debt,
                // omit the duplicate inequality in this probe.
                if (min.compareTo(max) < 0 && room.compareTo(max) >= 0) probe.set(j + 1, null);
                else if (max.compareTo(room) < 0)
                    probe.set(j + 1, new Constraint(mirror.terms(), max.subtract(r.upper())));
            }
            probe.removeIf(Objects::isNull);
        }
        return new CountDiophantine(probe, low, high, budget);
    }

    BigInteger[] counts() { return result; }
    BigInteger priceBound() { return bill; }

    @Override public void close() {
        if (jump != null) jump.close();
        if (bounds != null) bounds.close();
        if (restricted != null) restricted.close();
        if (unrestricted != null) unrestricted.close();
        budget.release(memory);
        memory = 0;
    }
}
