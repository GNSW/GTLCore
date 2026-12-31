// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Optional bounded 0/1 packing witness with an exact surrogate fractional bound. */
final class CountPacking implements AutoCloseable {

    private final PlanningBudget budget;
    private final List<ExactLinearProgram.Constraint> original;
    private final BigInteger[] lower, upper;
    private long memory, nodes;
    private final Map<Map<Integer, BigInteger>, BigInteger> capacities = new LinkedHashMap<>();
    private Map<Integer, BigInteger> demand;
    private int row, compiled, index;
    private Iterator<Map.Entry<Map<Integer, BigInteger>, BigInteger>> rows;
    private BigInteger total;
    private boolean complete;
    private int[] variables, order, stage;
    private boolean[] selected;
    private BigInteger[] profit, cost, capacity, earned, room, counts;
    private BigInteger[][] weights, remaining;
    private BigInteger goal;
    private double[][] approximate;
    private double[] prices, multipliers, bestMultipliers;
    private double bestPrice = Double.POSITIVE_INFINITY;
    private double previousPrice = Double.POSITIVE_INFINITY;
    private int round, coordinate, depth;
    private boolean priceChanged;

    CountPacking(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget) {
        this.budget = budget;
        this.original = rows;
        this.lower = lower;
        this.upper = upper;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        return true;
    }

    // Try x = lower + z, z in {0,1}. A negative result describes only
    // this face, even when the original domain happens to be Boolean.
    private boolean collect(ExactLinearProgram.Constraint source) {
        BigInteger rhs = source.upper(), maximum = BigInteger.ZERO;
        var terms = new LinkedHashMap<Integer, BigInteger>();
        int sign = 0;
        for (var term : source.terms().entrySet()) {
            budget.check();
            int id = term.getKey();
            var a = term.getValue();
            rhs = rhs.subtract(a.multiply(lower[id]));
            if (a.signum() == 0 || lower[id].equals(upper[id])) continue;
            terms.put(id, a);
            maximum = maximum.add(a.max(BigInteger.ZERO));
            if (sign == 0) sign = a.signum();
            else if (sign != a.signum()) sign = 2;
        }
        if (maximum.compareTo(rhs) <= 0) return true;
        if (sign == 0 || sign == 2 || sign > 0 && rhs.signum() < 0) return false;
        var normalized = CountReduction.normalize(new ExactLinearProgram.Constraint(terms, rhs));
        if (sign < 0) {
            if (demand != null && !demand.equals(normalized.terms())) return false;
            if (demand == null && !reserve(128L + 128L * terms.size())) return false;
            demand = normalized.terms();
            goal = goal == null ? normalized.upper().negate() : goal.max(normalized.upper().negate());
        } else {
            if (!capacities.containsKey(normalized.terms()) && !reserve(128L + 128L * terms.size())) return false;
            capacities.merge(normalized.terms(), normalized.upper(), BigInteger::min);
        }
        return true;
    }

    private boolean compile() {
        if (row < original.size()) {
            var next = original.get(row++);
            long bytes = 192L + 256L * next.terms().size();
            if (!budget.tryReserveSpare(bytes)) return complete = true;
            try {
                if (!collect(next)) complete = true;
            } finally { budget.release(bytes); }
            return complete;
        }
        if (rows == null) {
            if (demand == null) {
                if (valid(lower)) counts = lower.clone();
                return complete = true;
            }
            // Only positive-profit columns matter. Equal columns must stay
            // distinct: some targets require more than one identical item.
            int n = demand.size(), m = capacities.size();
            long fixed = 2048 + 512L * n + 160L * m;
            if (n == Integer.MAX_VALUE || (long) n * m > (Long.MAX_VALUE - fixed) / 96
                    || !reserve(fixed + 96L * n * m)) return complete = true;
            variables = new int[n];
            profit = new BigInteger[n];
            int j = 0;
            for (var e : demand.entrySet()) {
                budget.check();
                variables[j] = e.getKey();
                profit[j++] = e.getValue().negate();
            }
            weights = new BigInteger[m][];
            capacity = new BigInteger[m];
            approximate = new double[m][];
            rows = capacities.entrySet().iterator();
        }
        if (rows.hasNext()) {
            var next = rows.next();
            var weight = new BigInteger[variables.length];
            var estimates = new double[variables.length];
            BigInteger sum = BigInteger.ZERO;
            for (int i = 0; i < variables.length; i++) {
                budget.check();
                weight[i] = next.getKey().getOrDefault(variables[i], BigInteger.ZERO);
                sum = sum.add(weight[i]);
                estimates[i] = weight[i].doubleValue();
            }
            if (sum.compareTo(next.getValue()) > 0) {
                weights[compiled] = weight;
                approximate[compiled] = estimates;
                capacity[compiled++] = next.getValue();
            }
            return false;
        }
        rows = null;
        capacities.clear();
        demand = null;
        if (compiled == 0) {
            var value = lower.clone();
            for (int id : variables) value[id] = value[id].add(BigInteger.ONE);
            if (valid(value)) counts = value;
            return finish(counts == null ? "unresolved_candidate" : "witness");
        }
        weights = Arrays.copyOf(weights, compiled);
        approximate = Arrays.copyOf(approximate, compiled);
        capacity = Arrays.copyOf(capacity, compiled);
        prices = new double[variables.length];
        multipliers = new double[compiled];
        return false;
    }

    boolean step() {
        if (complete) return true;
        if (prices == null) return compile();
        // Try each cyclic order until a complete sweep no longer improves
        // the relaxation. These floating prices only guide an integer bound.
        if (round < 3) {
            int position = coordinate++;
            proposePrices(round == 0 ? position : round == 1 ? compiled - 1 - position :
                    (int) ((position + compiled / 2L) % compiled));
            if (coordinate == compiled) {
                coordinate = 0;
                budget.wordOperations(compiled, variables.length);
                double score = 0;
                for (int r = 0; r < compiled; r++) score += multipliers[r] * capacity[r].doubleValue();
                for (int j = 0; j < variables.length; j++) score += Math.max(0, profit[j].doubleValue() - prices[j]);
                if (Double.isFinite(score) && score < previousPrice && priceChanged) {
                    previousPrice = score;
                    if (score < bestPrice) {
                        bestPrice = score;
                        bestMultipliers = multipliers.clone();
                    }
                } else {
                    previousPrice = Double.POSITIVE_INFINITY;
                    Arrays.fill(multipliers, 0);
                    Arrays.fill(prices, 0);
                    if (++round == 3 && bestMultipliers != null) multipliers = bestMultipliers;
                }
                priceChanged = false;
            }
            return false;
        }
        if (order == null) {
            prepareSearch();
            return false;
        }
        if (depth < 0) return finish("exhausted_candidate");
        budget.check();
        if (stage[depth] == 0) {
            nodes++;
            if (earned[depth].compareTo(goal) >= 0) {
                BigInteger[] value = lower.clone();
                for (int i = 0; i < depth; i++) if (selected[i]) {
                    int id = variables[order[i]];
                    value[id] = value[id].add(BigInteger.ONE);
                }
                if (valid(value)) {
                    counts = value;
                    return finish("witness");
                }
                return finish("unresolved_candidate");
            }
            BigInteger maximum = earned[depth], available = room[depth];
            for (int i = depth; i < order.length; i++) {
                budget.check();
                int id = order[i];
                if (cost[id].compareTo(available) <= 0) {
                    available = available.subtract(cost[id]);
                    maximum = maximum.add(profit[id]);
                } else {
                    maximum = maximum.add(profit[id].multiply(available).divide(cost[id]));
                    break;
                }
            }
            if (maximum.compareTo(goal) < 0 || depth == order.length) {
                depth--;
                return false;
            }
            stage[depth] = 1;
        }
        int id = order[depth];
        if (stage[depth] == 1) {
            stage[depth] = 2;
            boolean fits = true;
            for (int r = 0; r < weights.length; r++) {
                budget.check();
                if (weights[r][id].compareTo(remaining[depth][r]) > 0) {
                    fits = false;
                    break;
                }
            }
            if (fits) {
                remaining[depth + 1] = new BigInteger[weights.length];
                for (int r = 0; r < weights.length; r++) {
                    budget.check();
                    remaining[depth + 1][r] = remaining[depth][r].subtract(weights[r][id]);
                }
                earned[depth + 1] = earned[depth].add(profit[id]);
                room[depth + 1] = room[depth].subtract(cost[id]);
                selected[depth] = true;
                stage[++depth] = 0;
                return false;
            }
        }
        if (stage[depth] == 2) {
            stage[depth] = 3;
            selected[depth] = false;
            remaining[depth + 1] = remaining[depth];
            earned[depth + 1] = earned[depth];
            room[depth + 1] = room[depth];
            stage[++depth] = 0;
        } else depth--;
        return false;
    }

    private void proposePrices(int r) {
        // Floating point proposes nonnegative resource weights only. Every
        // subsequent ordering, bound, branch and accepted vector is exact.
        List<Integer> choices = new ArrayList<>();
        double[] ratios = new double[variables.length];
        for (int j = 0; j < variables.length; j++) {
            budget.check();
            if (approximate[r][j] <= 0) continue;
            double residual = Math.max(0, profit[j].doubleValue() - prices[j] + multipliers[r] * approximate[r][j]);
            ratios[j] = residual / approximate[r][j];
            if (!Double.isFinite(ratios[j])) return;
            choices.add(j);
        }
        choices.sort((a, b) -> {
            budget.wordOperations(0, 1);
            return Double.compare(ratios[b], ratios[a]);
        });
        double used = 0, next = 0;
        for (int j : choices) {
            used += approximate[r][j];
            if (used >= capacity[r].doubleValue()) {
                next = ratios[j];
                break;
            }
        }
        // Tiny floating improvements can otherwise repeat for millions
        // of visits without changing the integral bound used by DFS.
        priceChanged |= weight(next) != weight(multipliers[r]);
        double change = next - multipliers[r];
        multipliers[r] = next;
        for (int j = 0; j < variables.length; j++) {
            budget.check();
            prices[j] += change * approximate[r][j];
        }
    }

    private static long weight(double multiplier) {
        return Math.max(0, Math.round(multiplier * 10000));
    }

    private void prepareSearch() {
        if (cost == null) {
            if (Arrays.stream(multipliers).noneMatch(d -> weight(d) > 0)) Arrays.fill(multipliers, 1);
            cost = new BigInteger[variables.length];
            Arrays.fill(cost, BigInteger.ZERO);
            total = BigInteger.ZERO;
        }
        if (index < compiled) {
            int r = index++;
            var multiplier = BigInteger.valueOf(weight(multipliers[r]));
            total = total.add(multiplier.multiply(capacity[r]));
            for (int j = 0; j < variables.length; j++) {
                budget.check();
                cost[j] = cost[j].add(multiplier.multiply(weights[r][j]));
            }
            return;
        }
        Integer[] sorted = new Integer[variables.length];
        Arrays.setAll(sorted, i -> i);
        Arrays.sort(sorted, (a, b) -> {
            budget.check();
            int comparison = profit[b].multiply(cost[a]).compareTo(profit[a].multiply(cost[b]));
            return comparison == 0 ? Integer.compare(a, b) : comparison;
        });
        order = Arrays.stream(sorted).mapToInt(Integer::intValue).toArray();
        stage = new int[order.length + 1];
        selected = new boolean[order.length];
        earned = new BigInteger[order.length + 1];
        room = new BigInteger[earned.length];
        remaining = new BigInteger[earned.length][];
        earned[0] = BigInteger.ZERO;
        room[0] = total;
        remaining[0] = capacity;
    }

    private boolean valid(BigInteger[] value) {
        for (int i = 0; i < value.length; i++)
            if (value[i].compareTo(lower[i]) < 0 || upper[i] != null && value[i].compareTo(upper[i]) > 0) return false;
        for (var row : original) {
            BigInteger total = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.check();
                total = total.add(term.getValue().multiply(value[term.getKey()]));
            }
            if (total.compareTo(row.upper()) > 0) return false;
        }
        return true;
    }

    private boolean finish(String reason) {
        complete = true;
        budget.note("count_packing", reason + "; nodes=" + nodes + "; original_domain_retained");
        return true;
    }

    BigInteger[] counts() {
        return counts;
    }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
    }
}
