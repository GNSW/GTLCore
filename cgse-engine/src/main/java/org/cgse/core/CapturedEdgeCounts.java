// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/**
 * One connected component of ordinary terminal substitutes. Quantities are
 * already per independent choice (copy or whole firing). Equal vectors are
 * exchangeable here, even when the original firing boundaries differ.
 * Optimize additional shortage only within this substitution component.
 * Negative balances from fixed inputs and reserves are already committed.
 */
final class CapturedEdgeCounts<K> implements AutoCloseable {
    private static final class Group<K> {
        final Map<K, BigInteger> prices;
        final List<CapturedStackMatching.Row<K>> members = new ArrayList<>();
        BigInteger need = ZERO;
        int offset;

        Group(Map<K, BigInteger> prices) { this.prices = prices; }
    }

    private final List<CapturedStackMatching.Row<K>> rows;
    private final Map<K, BigInteger> left;
    private final PlanningBudget budget;
    private final List<Group<K>> groups = new ArrayList<>();
    private final Map<K, BigInteger> available = new LinkedHashMap<>();
    private final long started, allowance;
    private long memory, retained;
    private String declined;
    private BigInteger lower = ZERO, upper, limit;
    private BigInteger[] best;
    private CountLcg solver;
    private int edges;
    private boolean modelReserved;
    private boolean commonUnit = true;

    CapturedEdgeCounts(List<CapturedStackMatching.Row<K>> rows, Map<K, BigInteger> left, PlanningBudget budget, long allowance) {
        this.rows = rows;
        this.left = left;
        this.budget = budget;
        started = budget.nodes();
        this.allowance = allowance;
    }

    boolean step() {
        if (best == null) {
            if (!prepare()) return true;
        } else if (solver != null) {
            if (!solver.step()) return false;
            var result = solver.counts();
            boolean excluded = solver.infeasible();
            solver.close();
            solver = null;
            if (result != null) {
                var gap = deficit(result);
                if (gap.compareTo(limit) > 0) throw new IllegalStateException("Invalid terminal shortage");
                best = result;
                upper = gap;
            } else if (excluded && commonUnit) lower = limit.add(ONE);
            else return restore(false);
        }
        if (upper.equals(lower)) return restore(true);
        long remaining = allowance - (budget.nodes() - started);
        if (remaining < 1024L + 8L * edges + 4L * available.size()) return restore(false);
        // Test the cheapest possible bill first (usually zero), then
        // bisect. An interrupted search keeps the constructive incumbent.
        limit = limit == null ? lower : lower.add(upper).shiftRight(1);
        if (!admit()) return restore(false);
        solve();
        return false;
    }

    private boolean prepare() {
        long n = 0;
        for (var row : rows) {
            budget.compilationCheck();
            n += row.choices.size();
        }
        long bytes = 1024L + 512L * rows.size() + 640L * n;
        if (!budget.tryReserve(bytes)) { declined = "storage"; return false; }
        memory = bytes;
        var pooled = new LinkedHashMap<Map<K, BigInteger>, Group<K>>();
        for (var row : rows) {
            var prices = new LinkedHashMap<K, BigInteger>();
            for (K key : row.choices) {
                budget.compilationCheck();
                prices.put(key, row.quantities == null ? row.size : row.quantities.get(key));
                available.putIfAbsent(key, left.get(key).max(ZERO));
            }
            var group = pooled.computeIfAbsent(prices, Group::new);
            group.members.add(row);
            group.need = group.need.add(row.need);
        }
        K first = available.keySet().iterator().next();
        for (K key : available.keySet()) {
            budget.compilationCheck();
            if (!budget.sameUnit(first, key)) { commonUnit = false; break; }
        }
        groups.addAll(pooled.values());
        for (var group : groups) {
            budget.compilationCheck();
            group.offset = edges;
            edges += group.prices.size();
            if (commonUnit) lower = lower.add(Collections.min(group.prices.values()).multiply(group.need));
        }
        if (commonUnit) for (var stock : available.values()) {
            budget.compilationCheck();
            lower = lower.subtract(stock);
        }
        lower = lower.max(ZERO);
        best = new BigInteger[edges];
        Arrays.fill(best, ZERO);
        // A complete compressed assignment is useful even if the integer
        // solver cannot admit the component. Prefer large stacks first.
        var spare = new HashMap<>(available);
        var order = new ArrayList<>(groups);
        if (commonUnit) order.sort((a, b) -> {
            budget.check();
            return b.prices.values().iterator().next().compareTo(a.prices.values().iterator().next());
        });
        for (var group : order) {
            var need = group.need;
            int i = group.offset, cheapest = i;
            BigInteger min = null;
            for (var e : group.prices.entrySet()) {
                budget.check();
                var price = e.getValue();
                if (min == null || commonUnit && price.compareTo(min) < 0) { min = price; cheapest = i; }
                var free = spare.get(e.getKey());
                if (free.equals(price.multiply(need))) {
                    best[i] = need;
                    spare.put(e.getKey(), ZERO);
                    need = ZERO;
                    break;
                }
                i++;
            }
            i = group.offset;
            for (var e : group.prices.entrySet()) {
                if (need.signum() == 0) break;
                budget.check();
                var free = spare.get(e.getKey());
                var take = free.divide(e.getValue()).min(need);
                best[i++] = take;
                spare.put(e.getKey(), free.subtract(e.getValue().multiply(take)));
                need = need.subtract(take);
            }
            best[cheapest] = best[cheapest].add(need);
        }
        upper = deficit(best);
        return true;
    }

    private boolean admit() {
        int refill = limit.signum() == 0 ? 0 : available.size();
        if (!CountModelViews.admissible(edges + refill, 2 * groups.size() + available.size() + 1,
                3L * edges + 2L * refill, budget)) return false;
        if (!modelReserved) {
            long bytes = 768L * edges + 384L * available.size();
            if (!budget.tryReserve(bytes)) return false;
            memory += bytes;
            modelReserved = true;
        }
        return true;
    }

    // Each key has exactly one stock row and, for a positive cap, one
    // refill column. No new firing or binding is created by this search.
    private void solve() {
        int refill = limit.signum() == 0 ? 0 : available.size();
        var low = new BigInteger[edges + refill];
        var high = new BigInteger[low.length];
        Arrays.fill(low, ZERO);
        var constraints = new ArrayList<ExactLinearProgram.Constraint>();
        var uses = new LinkedHashMap<K, Map<Integer, BigInteger>>();
        for (var group : groups) {
            var sum = new LinkedHashMap<Integer, BigInteger>();
            int i = group.offset;
            for (var e : group.prices.entrySet()) {
                budget.compilationCheck();
                uses.computeIfAbsent(e.getKey(), k -> new LinkedHashMap<>()).put(i, e.getValue());
                sum.put(i, ONE);
                high[i++] = group.need;
            }
            constraints.add(new ExactLinearProgram.Constraint(sum, group.need));
            sum.replaceAll((id, value) -> ONE.negate());
            constraints.add(new ExactLinearProgram.Constraint(sum, group.need.negate()));
        }
        var bill = new LinkedHashMap<Integer, BigInteger>();
        int id = edges;
        for (var e : uses.entrySet()) {
            budget.compilationCheck();
            if (refill > 0) {
                e.getValue().put(id, ONE.negate());
                bill.put(id, ONE);
                high[id++] = limit;
            }
            constraints.add(new ExactLinearProgram.Constraint(e.getValue(), available.get(e.getKey())));
        }
        if (refill > 0) constraints.add(new ExactLinearProgram.Constraint(bill, limit));
        solver = new CountLcg(constraints, low, high, budget, allowance - (budget.nodes() - started));
    }

    private BigInteger deficit(BigInteger[] values) {
        var balance = new HashMap<>(available);
        for (var group : groups) {
            int i = group.offset;
            var remaining = group.need;
            for (var e : group.prices.entrySet()) {
                budget.check();
                var take = values[i++];
                if (take.signum() < 0) throw new IllegalStateException("Negative terminal use");
                remaining = remaining.subtract(take);
                balance.put(e.getKey(), balance.get(e.getKey()).subtract(take.multiply(e.getValue())));
            }
            if (remaining.signum() != 0) throw new IllegalStateException("Invalid terminal count");
        }
        var total = ZERO;
        for (var free : balance.values()) {
            budget.check();
            if (free.signum() < 0) {
                // Without a shared unit the only comparable threshold is zero.
                if (!commonUnit) return ONE;
                total = total.subtract(free);
            }
        }
        return total;
    }

    private boolean restore(boolean optimal) {
        budget.note("terminal_counts", "groups=" + groups.size() + "; edges=" + edges +
                "; keys=" + available.size() + "; component_bound_closed=" + optimal);
        for (var group : groups) {
            int i = group.offset, member = 0;
            for (var e : group.prices.entrySet()) {
                budget.check();
                var count = best[i++];
                if (count.signum() == 0) continue;
                left.put(e.getKey(), left.get(e.getKey()).subtract(count.multiply(e.getValue())));
                while (count.signum() > 0) {
                    budget.check();
                    var row = group.members.get(member);
                    var take = count.min(row.need);
                    row.assigned.put(e.getKey(), take);
                    retained += 256;
                    row.need = row.need.subtract(take);
                    if (row.need.signum() == 0) member++;
                    count = count.subtract(take);
                }
            }
        }
        return true;
    }

    String declined() { return declined; }

    long transferAssignments() {
        memory -= retained;
        long result = retained;
        retained = 0;
        return result;
    }

    @Override public void close() {
        if (solver != null) solver.close();
        budget.release(memory);
        memory = 0;
    }
}
