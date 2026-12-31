// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/**
 * Separation over the original slot lists, without a column for each binding.
 * For each distinct price minimum one free variable (positive part minus negative
 * part) is bounded above by every alternative's net cost. The sum of the
 * slot minima must cover the outputs. A rational solution is only a proposal:
 * CapturedBounds checks all the resulting integer inequalities independently.
 */
final class CapturedPriceSearch<K> implements AutoCloseable {
    private final CapturedBounds.Order<K> order;
    private final PlanningBudget budget;
    private final Iterator<CapturedBounds.Rule<K>> rules;
    private final Map<K, BigInteger> bill;
    private final Map<K, Integer> keys = new LinkedHashMap<>();
    private final ArrayList<ExactLinearProgram.Constraint> rows = new ArrayList<>();
    private final int gross;
    private int columns;
    private Map<Set<Map<Integer, BigInteger>>, Minimum> minima = new HashMap<>();
    private long memory;
    private static final int FORM_BYTES = 1536;
    private int scratch;
    private CapturedBounds.Rule<K> rule;
    private Iterator<CapturedRecipe.Input<K>> slots;
    private Map<Integer, BigInteger> balance;
    private int common = -1;
    private final CapturedBounds<K>.Units units;

    private ExactLinearProgram lp;
    private CapturedBounds.Price<K> price = CapturedBounds.Price.empty();
    private boolean tight;
    private final boolean needStock;
    private final CapturedActivation<K> activation;
    private final Map<K, Integer> startup = new LinkedHashMap<>();

    private record Minimum(int positive, int negative) {
        void charge(Map<Integer, BigInteger> balance, BigInteger factor) {
            balance.merge(positive, factor.negate(), BigInteger::add);
            if (negative >= 0) balance.merge(negative, factor, BigInteger::add);
        }
    }

    CapturedPriceSearch(List<CapturedBounds.Rule<K>> rules, CapturedBounds.Order<K> order,
                        Map<K, BigInteger> bill, boolean needStock, PlanningBudget budget,
                        CapturedActivation<K> activation, CapturedBounds<K>.Units units) {
        this.units = units;
        this.activation = activation;
        this.order = order;
        this.budget = budget;
        this.rules = rules.iterator();
        this.bill = bill;
        this.needStock = needStock;
        // If net obligations already require the full delivery, their
        // weight dominates gross-output credit at every firing.
        gross = order.force() && (order.external().contains(order.target()) ||
                order.demand(order.target()).compareTo(BigInteger.valueOf(order.amount())) < 0) ? columns++ : -1;
        tight = !bill.isEmpty();
        for (K key : activation.deficits().keySet()) {
            budget.check();
            startup.put(key, columns++);
        }
    }

    boolean step() {
        if (slots != null) {
            if (slots.hasNext()) return !add(slots.next());
            constrain(rows, balance, ZERO);
            balance = null;
            slots = null;
            rule = null;
        }
        if (rules.hasNext()) return !begin(rules.next());
        if (minima != null) {
            minima = null;
            long bytes = (long) FORM_BYTES * scratch;
            budget.release(bytes);
            memory -= bytes;
        }
        if (lp == null) {
            separate();
            return false;
        }
        if (!lp.step()) return false;
        if (lp.result() == ExactLinearProgram.Result.OPTIMAL) {
            price = scale(lp.point());
        } else if (tight && needStock && lp.result() == ExactLinearProgram.Result.INFEASIBLE) {
            // A nonoptimal bill can still have an unfundable original order.
            lp.close();
            lp = null;
            tight = false;
            return false;
        }
        return true;
    }

    CapturedBounds.Price<K> price() { return price; }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }

    private boolean begin(CapturedBounds.Rule<K> next) {
        budget.check();
        for (var input : next.inputs()) if (input.candidates().isEmpty()) return true;
        if (!reserve(FORM_BYTES * (1L + next.inputs().size() + next.outputs().size()))) return false;
        rule = next;
        balance = new LinkedHashMap<>();
        for (var out : rule.outputs()) {
            budget.check();
            output(rule, balance, out.what(), BigInteger.valueOf(out.amount()));
        }
        slots = rule.inputs().iterator();
        return true;
    }

    // An alternative is a linear form in the actual material, turnover and
    // startup prices. The same physical slot need not have the same form on two
    // different rules. Intern the forms, never the displayed item identifiers.
    // For fixed prices all auxiliaries can be raised to their common minimum:
    // each use has a positive multiplicity. The lift copies that minimum to
    // every occurrence, multiplied by the common divisor removed below.
    private boolean add(CapturedRecipe.Input<K> input) {
        budget.check();
        BigInteger factor = BigInteger.valueOf(input.multiplier());
        if (input.candidates().size() == 1) {
            alternative(rule, balance, input.candidates().get(0), factor);
            return true;
        }
        var options = new LinkedHashSet<Map<Integer, BigInteger>>();
        boolean signed = false;
        for (var c : input.candidates()) {
            budget.check();
            var row = new LinkedHashMap<Integer, BigInteger>();
            alternative(rule, row, c, ONE);
            row.values().removeIf(ZERO::equals);
            for (var coefficient : row.values()) signed |= coefficient.signum() > 0;
            if (options.add(row) && options.size() > scratch) {
                if (!reserve(FORM_BYTES)) return false;
                scratch++;
            }
        }
        if (options.size() == 1) {
            for (var e : options.iterator().next().entrySet())
                balance.merge(e.getKey(), factor.multiply(e.getValue()), BigInteger::add);
            return true;
        }
        // Scaling a whole minimum by a common positive integer is exact.
        BigInteger unit = ZERO;
        for (var option : options) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            for (var n : option.values()) unit = unit.gcd(n);
            if (unit.equals(ONE)) break;
        }
        if (!unit.equals(ONE)) {
            factor = factor.multiply(unit);
            var scaled = new LinkedHashSet<Map<Integer, BigInteger>>();
            for (var option : options) {
                budget.check();
                var row = new LinkedHashMap<Integer, BigInteger>();
                for (var e : option.entrySet()) row.put(e.getKey(), e.getValue().divide(unit));
                scaled.add(row);
            }
            options = scaled;
        }
        var m = minima.get(options);
        if (m == null) {
            if (!reserve((long) FORM_BYTES * options.size())) return false;
            m = new Minimum(columns++, signed ? columns++ : -1);
            minima.put(options, m);
            for (var form : options) {
                budget.check();
                var row = new LinkedHashMap<>(form);
                row.put(m.positive, ONE);
                if (m.negative >= 0) row.put(m.negative, ONE.negate());
                constrain(rows, row, ZERO);
            }
        }
        m.charge(balance, factor);
        return true;
    }

    private void alternative(CapturedBounds.Rule<K> rule, Map<Integer, BigInteger> row, CapturedRecipe.Candidate<K> c, BigInteger n) {
        K key = c.stack().what();
        if (!c.configuration()) term(row, key, n.multiply(BigInteger.valueOf(c.stack().amount())).negate());
        if (c.remaining() != null) output(rule, row, c.remaining(), n);
        if (c.reusable() && gross >= 0 && order.target().equals(key))
            row.merge(gross, n.multiply(BigInteger.valueOf(c.stack().amount())), BigInteger::add);
    }

    private void output(CapturedBounds.Rule<K> rule, Map<Integer, BigInteger> row, K key, BigInteger n) {
        term(row, key, n);
        var price = startup.get(key);
        if (price != null && activation.credits(rule, key)) row.merge(price, n, BigInteger::add);
        if (gross >= 0 && order.target().equals(key)) row.merge(gross, n, BigInteger::add);
    }

    // A balanced raw material outside the bill occurs only as a debit.
    // Raising all such prices to their maximum preserves every rule and
    // leaves both separation objectives unchanged. The lift duplicates
    // that price onto every original key; the verifier has no aliases.
    private int column(K key) {
        if (bill.containsKey(key) || !units.rawBalanced(key)) return columns++;
        if (common < 0) common = columns++;
        return common;
    }

    private void term(Map<Integer, BigInteger> row, K key, BigInteger coefficient) {
        if (!order.external().contains(key))
            row.merge(keys.computeIfAbsent(key, this::column), coefficient, BigInteger::add);
    }

    private static void constrain(List<ExactLinearProgram.Constraint> rows,
                                  Map<Integer, BigInteger> terms, BigInteger upper) {
        terms.values().removeIf(BigInteger.ZERO::equals);
        if (!terms.isEmpty() || upper.signum() < 0)
            rows.add(new ExactLinearProgram.Constraint(terms, upper));
    }

    // Find gap > 0, or one separator proving that every unit decrement
    // of a paid bill violates the bound: gap - price(bill) + min(price) > 0.
    private void separate() {
        var model = new ArrayList<>(rows);
        var row = new LinkedHashMap<Integer, BigInteger>();
        term(row, order.target(), ZERO);
        for (K k : order.required().keySet()) { budget.check(); term(row, k, ZERO); }
        if (gross >= 0) row.put(gross, BigInteger.valueOf(-order.amount()));
        for (var e : keys.entrySet()) {
            budget.check();
            row.put(e.getValue(), order.demand(e.getKey()).negate());
        }
        for (var e : startup.entrySet()) {
            budget.check();
            row.put(e.getValue(), activation.deficits().get(e.getKey()).negate());
        }
        int width = columns;
        if (tight) {
            // On one axis, substitute the only marginal price directly.
            int minimum = bill.size() == 1 ? -1 : width++;
            if (minimum >= 0) row.put(minimum, ONE.negate());
            for (var e : bill.entrySet()) {
                budget.check();
                Integer index = keys.get(e.getKey());
                if (index == null) {
                    model.add(new ExactLinearProgram.Constraint(Map.of(), ONE.negate()));
                    break;
                }
                var amount = minimum < 0 ? e.getValue().subtract(ONE) : e.getValue();
                row.merge(index, amount, BigInteger::add);
                Integer credit = startup.get(e.getKey());
                if (credit != null) row.merge(credit, amount, BigInteger::add);
                if (minimum < 0) continue;
                model.add(new ExactLinearProgram.Constraint(credit == null ? Map.of(minimum, ONE, index, ONE.negate()) :
                        Map.of(minimum, ONE, index, ONE.negate(), credit, ONE.negate()), ZERO));
            }
        }
        constrain(model, row, ONE.negate());
        BigInteger[] objective = new BigInteger[width];
        Arrays.fill(objective, ZERO);
        lp = new ExactLinearProgram(width, model, objective, budget);
    }

    private CapturedBounds.Price<K> scale(ExactRational[] point) {
        BigInteger denominator = gross < 0 ? ONE : point[gross].denominator();
        for (var map : List.of(keys, startup)) for (int column : map.values()) {
            budget.check();
            var d = point[column].denominator();
            denominator = denominator.divide(denominator.gcd(d)).multiply(d);
            if (denominator.bitLength() > ExactRational.MAX_BITS) return CapturedBounds.Price.empty();
        }
        BigInteger g = gross < 0 ? ZERO : point[gross].numerator().multiply(denominator.divide(point[gross].denominator()));
        return new CapturedBounds.Price<>(weights(point, denominator, keys), g, weights(point, denominator, startup));
    }

    private Map<K, BigInteger> weights(ExactRational[] point, BigInteger denominator, Map<K, Integer> columns) {
        var weights = new LinkedHashMap<K, BigInteger>();
        for (var e : columns.entrySet()) {
            budget.check();
            var x = point[e.getValue()];
            if (x.signum() > 0) weights.put(e.getKey(), x.numerator().multiply(denominator.divide(x.denominator())));
        }
        return weights;
    }

    @Override
    public void close() {
        if (lp != null) lp.close();
        lp = null;
        budget.release(memory);
        memory = 0;
    }
}
