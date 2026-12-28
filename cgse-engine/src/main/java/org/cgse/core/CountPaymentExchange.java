// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.IntFunction;

/** A single incumbent-bounded neighborhood. Neither the parent nor any
 * rejection here carries a stock-feasibility or optimality certificate. */
final class CountPaymentExchange<K> implements AutoCloseable {
    private static final class Row {
        final long[] a;
        final long allowance;
        long spare;
        Row(long[] a, long spare, long allowance) {
            this.a = a;
            this.spare = spare;
            this.allowance = allowance;
        }
    }

    private final RecipeCountModel<K> model;
    // The source is read only while the sole count branch is paused. Each
    // point is a fresh array, never a borrowed chromosome.
    private final IntFunction<BigInteger[]> parent;
    private final int parentCount;
    private final long effort;
    final GraphPlan<K> receipt;
    private final PlanningBudget budget;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private final List<Row> rows = new ArrayList<>();
    private final int n;
    private BigInteger[] values;
    private int[] present;
    private Integer[] order;
    private int rank;
    private long remaining;
    private int row, add, remove, end, winner = -1, drop;
    private long memory, witnessBytes, price = Long.MAX_VALUE;
    private CountSchedule<K> schedule;
    private AllocationSearch.Candidate<K> assembly;
    private RefillWitnessCheck<K> check;
    private final Map<String, GraphRecipe<K>> bindings = new LinkedHashMap<>();
    private final Set<K> payable = new LinkedHashSet<>();
    GraphPlan<K> result;

    CountPaymentExchange(RecipeCountModel<K> model, GraphPlan<K> receipt, PlanningBudget budget,
                         long effort, int parentCount, IntFunction<BigInteger[]> parent) {
        this.model = model;
        this.parent = parent;
        this.parentCount = parentCount;
        this.effort = effort;
        this.receipt = receipt;
        this.budget = budget;
        n = model.recipes.size();
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        return true;
    }

    /** Read the original row coordinates, never the view's rounded or
     * normalized resources. A move adds one absent column and optionally
     * removes one present column. Omit only constraints redundant over
     * the whole binary cube, not just one parent's residual stock. */
    private boolean readRow() {
        var source = model.constraints.get(row);
        if (source.upper().bitLength() > 61) return false;
        long upper = source.upper().longValue(), sum = 0, norm = 0, spare = upper;
        for (var e : source.terms().entrySet()) {
            budget.check();
            if (e.getValue().bitLength() > 61) return false;
            long value = e.getValue().longValue();
            norm += Math.abs(value);
            if (norm >= (1L << 61)) return false;
            sum += Math.max(0, value);
            if (values[e.getKey()].signum() != 0) spare -= value;
        }
        budget.wordOperations(source.terms().size(), 0);
        if (upper < sum) {
            if (!reserve(96L + 8L * n)) return false;
            K key = row < model.rowKeys.size() ? model.rowKeys.get(row) : null;
            var cap = key == null || !payable.contains(key) ? BigInteger.ZERO :
                    receipt.missingExact().getOrDefault(key, BigInteger.ZERO);
            if (cap.bitLength() > 63) return false;
            budget.wordOperations(0, n);
            var a = new long[n + 1];
            for (var e : source.terms().entrySet()) {
                budget.check();
                a[e.getKey()] = e.getValue().longValue();
            }
            Row bound = new Row(a, spare, cap.longValue());
            rows.add(bound);
            if (spare < 0 && cap.signum() == 0 && (rows.get(0).spare >= 0 || rows.get(0).allowance != 0))
                Collections.swap(rows, rows.size() - 1, 0);
        }
        row++;
        return true;
    }

    /** Sort once by the drop coefficient on a hard deficit. For each
     * insertion, failure on this row excludes the remaining drops. */
    private void index() {
        order = new Integer[n + 1];
        budget.wordOperations(0, n + 1);
        for (int i = 0; i <= n; i++) order[i] = i;
        var a = rows.get(0).a;
        Arrays.sort(order, (i, j) -> {
            budget.check();
            return Long.compare(a[j], a[i]);
        });
        reload();
        // A second parent may spend the probes saved by pruning the first.
        // Across the archive test at most one unpruned neighborhood's pairs.
        remaining = (long) end * (n + 1 - end);
    }

    private void reload() {
        add = remove = end = 0;
        budget.wordOperations(0, n + 1);
        for (var j : order) if (j == n || values[j].signum() != 0) present[end++] = j;
    }

    private boolean rotate() {
        var other = parent.apply(++rank);
        if (other.length != values.length) return false;
        for (int j = 0; j < n; j++) {
            budget.check();
            if (other[j].equals(values[j])) continue;
            if (!BigInteger.ONE.equals(other[j]) && other[j].signum() != 0) return false;
            budget.wordOperations(rows.size(), 0);
            boolean enter = other[j].signum() != 0;
            for (var bound : rows)
                bound.spare += enter ? -bound.a[j] : bound.a[j];
        }
        values = other;
        reload();
        return true;
    }

    /** Among bills inside the incumbent's componentwise box, prefer a
     * smaller total. This ranking is used only to select a proposal. */
    private boolean walk() {
        int arithmetic = 0, scans = 0;
        outer:
        while (remaining > 0 && add < n && price > 0 && arithmetic + scans < CountPortfolioPolicy.MIN_QUANTUM) {
            scans++;
            if (values[add].signum() != 0 || remove == end) {
                add++; remove = 0;
                continue;
            }
            remaining--;
            int out = present[remove++];
            long amount = 0;
            for (int i = 0; i < rows.size(); i++) {
                var bound = rows.get(i);
                arithmetic += 2;
                scans++;
                long gap = bound.a[add] - bound.a[out] - bound.spare;
                if (gap <= 0) continue;
                if (gap > bound.allowance || gap >= price - amount) {
                    if (i == 0) remove = end;
                    continue outer;
                }
                amount += gap;
                arithmetic += 2;
            }
            price = amount;
            winner = add;
            drop = out;
        }
        budget.wordOperations(arithmetic, scans);
        return remaining == 0 || add == n || price == 0;
    }

    private boolean improves(Map<K, BigInteger> bill) {
        var old = receipt.missingExact();
        boolean less = bill.size() < old.size();
        for (var e : bill.entrySet()) {
            budget.check();
            int order = e.getValue().compareTo(old.getOrDefault(e.getKey(), BigInteger.ZERO));
            if (order > 0 || !payable.contains(e.getKey())) return false;
            less |= order < 0;
        }
        return less;
    }

    boolean step(GraphCompiler<K> compiler, Map<K, Long> stock, Map<K, Long> mandatory,
                 Set<K> external, Set<String> excluded, boolean force, long started) {
        var parked = budget.parked(null);
        try (var visit = service.enter(budget)) {
            budget.checkpoint();
            if (check != null) {
                if (!check.step(assembly.plan, true)) return false;
                if (check.accepted()) result = assembly.plan;
                return true;
            }
            if (assembly != null) {
                if (!assembly.step()) return false;
                if (assembly.plan == null || !improves(assembly.plan.missingExact())) return true;
                // Transfer only the completed plan's actual share of this
                // workspace. Never buy a reservation after acceptance.
                long needed = assembly.witnessBytes();
                if (needed > witnessBytes && !reserve(needed - witnessBytes)) return true;
                witnessBytes = needed;
                check = new RefillWitnessCheck<>(compiler, stock, external, mandatory, excluded, force, budget);
                return false;
            }
            if (service.search() >= effort) return true;
            if (schedule != null) {
                if (!schedule.step()) return false;
                if (schedule.witness() == null) return true;
                assembly = new AllocationSearch.Candidate<>(schedule.witness(), bindings,
                        receipt.target(), receipt.amount(), stock, mandatory, external,
                        receipt.preserveSeeds(), force, true, budget, started, compiler.mode())
                        .countContract(compiler, excluded, mandatory, payable)
                        .fromSchedule(schedule.takeFold());
                return false;
            }
            if (values == null) {
                if (budget.remainingWork() < 2L * n + model.constraints.size() ||
                        !reserve(2048L + 64L * n + 96L * receipt.missingExact().size())) return true;
                values = parent.apply(0);
                if (values.length != n) return true;
                // Equality cannot improve the old bill inside its own box.
                price = 0;
                for (var item : receipt.missingExact().entrySet()) {
                    budget.check();
                    var key = item.getKey();
                    if (!receipt.target().equals(key) && !external.contains(key) && compiler.producers(key).isEmpty())
                        payable.add(key);
                    var value = item.getValue();
                    price = value.bitLength() > 63 || value.longValue() > Long.MAX_VALUE - price ?
                            Long.MAX_VALUE : price + value.longValue();
                }
                present = new int[n + 1];
                for (var count : values) {
                    budget.check();
                    if (!BigInteger.ONE.equals(count) && count.signum() != 0) return true;
                }
                return false;
            }
            if (row < model.constraints.size()) return !readRow();
            if (order == null) {
                if (rows.isEmpty()) return true;
                index();
                return false;
            }
            if (!walk()) return false;
            if (winner < 0) {
                if (remaining == 0 || rank + 1 == parentCount) return true;
                return !rotate();
            }
            // The order no longer needs the dense rows or sorted columns.
            long dense = 8L * n * rows.size();
            rows.clear();
            present = null;
            order = null;
            budget.release(dense);
            memory -= dense;
            witnessBytes = 1024L + 512L * end + 512L * model.keys.size();
            if (!reserve(witnessBytes + 384L * model.keys.size())) return true;
            values[winner] = BigInteger.ONE;
            if (drop != n) values[drop] = BigInteger.ZERO;
            for (int j = 0; j < n; j++) {
                budget.check();
                if (values[j].signum() != 0) {
                    GraphRecipe<K> recipe = model.recipes.get(j);
                    bindings.put(recipe.id(), recipe);
                }
            }
            var opening = new LinkedHashMap<K, BigInteger>();
            for (var key : model.keys) {
                budget.check();
                var have = PlanningInventory.exactAmount(stock, key);
                if (payable.contains(key)) have = have.add(receipt.missingExact().get(key));
                if (have.signum() > 0) opening.put(key, have);
            }
            var funded = new CountScheduleInput<>(model.recipes, model.keys,
                    PlanningInventory.exactSnapshot(opening), external, budget, model.goals);
            funded.graphMode = compiler.mode();
            schedule = CountSchedule.forFlow(funded, values, budget, false).retainWitnessForAssembly();
            return false;
        } catch (PlanningBudget.Exhausted capped) {
            if (capped.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw capped;
            return true;
        } finally {
            budget.parked(parked);
        }
    }

    long takeCharge() {
        long bytes = witnessBytes;
        memory -= bytes;
        witnessBytes = 0;
        return bytes;
    }

    @Override public void close() {
        if (check != null) check.reset();
        if (assembly != null) assembly.close();
        if (schedule != null) schedule.close();
        budget.release(memory);
        memory = 0;
    }
}
