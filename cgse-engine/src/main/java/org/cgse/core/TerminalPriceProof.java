// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;

/**
 * Try to certify each raw shortfall of a concrete program independently.
 * A nonnegative resource price that no recipe increases gives a lower
 * bound on the cost of the order. Give only one terminal a positive price,
 * so its bound still holds if all other raw materials are supplied for free.
 * Intermediate products already in stock count at their full prices.
 *
 * Visit products nearest the delivery first. Then spend input value on a
 * single such product per recipe in reverse order. This is a sparse proposal,
 * not an LP optimum. Every accepted price is rechecked against the entire
 * allowed catalog. A failed proposal says nothing about feasibility.
 */
final class TerminalPriceProof<K> implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    // Fixed-point rounding is always down. Limit the *proposal* precision
    // and magnitude, never the verification arithmetic or request quantities.
    private static final BigInteger UNIT = ONE.shiftLeft(128);
    private enum Phase { INDEX, NEXT, PRICE, RETURN, LOOP, REPRICE, CHECK, DONE }
    private final GraphCompiler<K> compiler;
    private final GraphPlan<K> plan;
    private final Map<K, Long> stock, required;
    private final Set<K> external;
    private final PlanningBudget budget;
    private final long allowance;
    private final List<K> order = new ArrayList<>();
    private final Map<K, Integer> id = new HashMap<>();
    private final Map<K, BigInteger> price = new LinkedHashMap<>();
    private Iterator<K> priced;
    private List<GraphRecipe<K>> tests = List.of();
    private final Iterator<Map.Entry<K, BigInteger>> bills;
    private Phase phase = Phase.INDEX;
    private int index, producer;
    private long work, memory;
    private K raw;
    private BigInteger ceiling, cost, gap, floor;
    private boolean minimum;
    private boolean returned;
    private long reserve;
    private Iterator<K> openings;
    private ClosedGain<K> loop;
    private Iterator<Map.Entry<K, ExactRational>> repricing;
    private BigInteger unit, factor, credit;

    TerminalPriceProof(GraphCompiler<K> compiler, GraphPlan<K> plan, Map<K, Long> stock, Map<K, Long> required,
                       Set<K> external, PlanningBudget budget) {
        this.compiler = compiler;
        this.plan = plan;
        this.stock = stock;
        this.required = required;
        this.external = external;
        this.budget = budget;
        bills = plan.missingExact().entrySet().iterator();
        allowance = budget.remainingWork() / 8;
        if (!bills.hasNext() || !budget.tryReserve(1024)) { phase = Phase.DONE; return; }
        memory = 1024;
        try {
            add(plan.target());
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private void add(K k) {
        if (external.contains(k) || id.containsKey(k)) return;
        if (!budget.tryReserve(448)) { phase = Phase.DONE; return; }
        memory += 448;
        id.put(k, order.size());
        order.add(k);
    }

    boolean step() {
        long start = budget.threadSearchTicks();
        try {
            for (int op = 0; phase != Phase.DONE && op < 32; op++) {
                // Once we have an adequate price, finish checking that
                // certificate under the ordinary order budget.
                if (phase != Phase.CHECK && phase != Phase.NEXT && work + charges.pendingSearch(budget, start) >= allowance) {
                    phase = Phase.DONE;
                    break;
                }
                budget.check();
                switch (phase) {
                    case INDEX -> index();
                    case NEXT -> next();
                    case PRICE -> price();
                    case RETURN -> returnedStock();
                    case LOOP -> findLoop();
                    case REPRICE -> reprice();
                    case CHECK -> check();
                    default -> throw new IllegalStateException();
                }
            }
            return phase == Phase.DONE;
        } finally {
            work += charges.addSearch(budget, start);
        }
    }

    private void index() {
        if (index == order.size()) { phase = Phase.NEXT; return; }
        K k = order.get(index);
        var sources = compiler.producers(k);
        if (producer == sources.size()) { index++; producer = 0; return; }
        var recipe = sources.get(producer++);
        if (RecipeCountModel.change(recipe, k) <= 0) return;
        for (K input : recipe.inputs().keySet()) {
            budget.check();
            if (RecipeCountModel.change(recipe, input) < 0) add(input);
            if (phase == Phase.DONE) return;
        }
    }

    private void next() {
        clearLoop();
        openings = null;
        if (!bills.hasNext()) { minimum = true; phase = Phase.DONE; return; }
        var entry = bills.next();
        raw = entry.getKey();
        if (!id.containsKey(raw)) { phase = Phase.DONE; return; }
        returned |= !compiler.producers(raw).isEmpty();
        // To publish a lower bound m, rule out even m - 1 units of extra stock.
        floor = entry.getValue().subtract(ONE).multiply(UNIT);
        ceiling = PlanningInventory.exactAmount(stock, raw).add(entry.getValue()).multiply(UNIT);
        gap = ZERO;
        price.clear();
        price.put(raw, UNIT);
        index = order.size() - 1;
        producer = 0;
        phase = Phase.PRICE;
    }

    private void price() {
        if (index < 0) {
            index = 0;
            if (gap.compareTo(floor) <= 0 && !compiler.producers(raw).isEmpty()) {
                // A net consumer can return a positive remainder. Check
                // even sinks outside the backward reachability cone.
                reserve = Long.MAX_VALUE;
                phase = Phase.RETURN;
            } else verifyPrice();
            return;
        }
        K k = order.get(index);
        var sources = compiler.producers(k);
        if (loop != null && loop.weights().containsKey(k)) {
            cost = null;
            producer = sources.size();
        }
        if (producer == 0) cost = null;
        if (producer < sources.size()) {
            var recipe = sources.get(producer++);
            long yield = RecipeCountModel.change(recipe, k);
            if (yield <= 0) return;
            if (k.equals(raw)) { phase = Phase.DONE; return; }
            if (index > 0 && recipe.outputs().size() > 1) for (K output : recipe.outputs().keySet()) {
                budget.check();
                if (id.getOrDefault(output, Integer.MAX_VALUE) < index && RecipeCountModel.change(recipe, output) > 0) {
                    cost = ZERO;
                    producer = sources.size();
                    return;
                }
            }
            BigInteger sum = ZERO;
            for (K input : recipe.inputs().keySet()) {
                budget.check();
                BigInteger value = price.get(input);
                if (value == null) continue;
                long used = -RecipeCountModel.change(recipe, input);
                if (used > 0) sum = sum.add(value.multiply(valueOf(used)));
            }
            var unit = sum.divide(valueOf(yield));
            cost = (cost == null ? ceiling : cost).min(unit);
            if (cost.signum() == 0) producer = sources.size();
            return;
        }
        if (cost != null && cost.signum() > 0) price.put(k, cost);
        if (price.containsKey(k)) {
            var goal = valueOf(required.getOrDefault(k, 0L));
            if (k.equals(plan.target())) goal = goal.add(valueOf(plan.amount()));
            gap = gap.add(goal.subtract(PlanningInventory.exactAmount(stock, k)).multiply(price.get(k)));
        }
        index--;
        producer = 0;
    }

    private void returnedStock() {
        if (index == compiler.catalog().size()) {
            // Test with m - 1 extra units. A cheaper plan would still be
            // executable with this opening stock, leaving any surplus unused.
            // Either it survives intact or the last debit leaves its return.
            // Do not count an explicit final amount twice.
            var kept = ceiling.divide(UNIT).subtract(ONE).min(valueOf(reserve));
            var extra = kept.subtract(valueOf(required.getOrDefault(raw, 0L)));
            if (extra.signum() > 0 && !plan.target().equals(raw)) gap = gap.add(extra.multiply(UNIT));
            verifyPrice();
            return;
        }
        var r = compiler.catalog().get(index++);
        long output = r.outputs().getOrDefault(raw, 0L);
        if (r.inputs().getOrDefault(raw, 0L) > output) {
            reserve = Math.min(reserve, output);
            if (reserve == 0) phase = Phase.DONE;
        }
    }

    // A single pass cannot transfer a value around a feedback path.
    // For a closed chain, pay for its net increase with the boundary
    // inputs of its growth operation. Recompute downstream prices once.
    // The original full-catalog inequalities still decide acceptance.
    private void findLoop() {
        if (loop == null) {
            if (!openings.hasNext()) { phase = Phase.DONE; return; }
            K key = openings.next();
            if (compiler.producers(key).size() != 1 || !id.containsKey(key)) return;
            loop = new ClosedGain<>(key, external, compiler::producers, budget).optional();
            return;
        }
        if (!loop.step()) return;
        var action = loop.growth();
        if (action != null) {
            BigInteger boundary = ZERO;
            for (var entry : action.inputs().entrySet()) {
                budget.check();
                if (!entry.getKey().equals(loop.root()))
                    boundary = boundary.add(valueOf(entry.getValue()).multiply(price.getOrDefault(entry.getKey(), ZERO)));
            }
            unit = boundary.multiply(loop.gain().denominator()).divide(loop.gain().numerator());
            if (unit.signum() > 0) {
                repricing = loop.weights().entrySet().iterator();
                credit = null;
                factor = ONE;
                phase = Phase.REPRICE;
                return;
            }
        }
        clearLoop();
    }

    private void reprice() {
        if (repricing.hasNext()) {
            var entry = repricing.next();
            K k = entry.getKey();
            if (!id.containsKey(k) || required.containsKey(k)) { phase = Phase.DONE; return; }
            var weight = entry.getValue();
            if (credit == null) {
                factor = factor.divide(CheckedAmounts.gcd(factor, weight.denominator())).multiply(weight.denominator());
                if (factor.compareTo(unit) > 0) { phase = Phase.DONE; return; }
                return;
            }
            var p = unit.multiply(weight.numerator()).divide(weight.denominator());
            price.put(k, p);
            credit = credit.add(p.multiply(PlanningInventory.exactAmount(stock, k)));
            return;
        }
        if (credit == null) {
            // A common denominator keeps the value of each transfer
            // exact. Rounding every price independently can create value.
            unit = unit.divide(factor).multiply(factor);
            credit = ZERO;
            repricing = loop.weights().entrySet().iterator();
            return;
        }
        gap = ZERO;
        // Before the first growth operation a full input lot must be
        // recoverable in the surviving forms. Without spending the initial
        // lot its value remains anyway. Count it once, after delivery.
        if (plan.preserveSeeds() && compiler.verificationCatalog() == compiler.catalog() &&
                credit.compareTo(unit.multiply(valueOf(loop.lot()))) >= 0)
            gap = unit.multiply(valueOf(loop.lot()));
        index = order.size() - 1;
        producer = 0;
        phase = Phase.PRICE;
    }

    private void clearLoop() {
        if (loop != null) loop.close();
        loop = null;
        repricing = null;
    }

    private void verifyPrice() {
        if (gap.compareTo(floor) <= 0 && openings == null && compiler.producers(raw).isEmpty()) {
            openings = plan.initialExact().keySet().iterator();
            phase = Phase.LOOP;
            return;
        }
        if (gap.compareTo(floor) <= 0) { phase = Phase.DONE; return; }
        phase = Phase.CHECK;
        priced = price.keySet().iterator();
        tests = List.of();
        index = 0;
    }

    private void check() {
        // Every recipe capable of increasing value must physically output
        // at least one positively priced key. Its complete producer list
        // covers even unselected sources. A reusable return cancels its
        // corresponding input, so it cannot be the only increase.
        if (index == tests.size()) {
            if (!priced.hasNext()) { phase = Phase.NEXT; return; }
            tests = compiler.producers(priced.next());
            index = 0;
            return;
        }
        var r = tests.get(index++);
        BigInteger value = ZERO;
        for (var port : r.outputs().entrySet()) {
            budget.check();
            BigInteger p = price.get(port.getKey());
            if (p != null) value = value.add(p.multiply(valueOf(port.getValue())));
        }
        if (value.signum() <= 0) return;
        for (var port : r.inputs().entrySet()) {
            budget.check();
            K key = port.getKey();
            BigInteger p = price.get(key);
            if (p == null) continue;
            long consumed = port.getValue() - r.configurationInputs().getOrDefault(key, 0L)
                    + r.reusableInputs().getOrDefault(key, 0L);
            value = value.subtract(p.multiply(valueOf(consumed)));
        }
        if (value.signum() > 0) phase = Phase.DONE;
    }

    boolean minimum() { return minimum; }
    boolean returned() { return returned; }
    @Override public void close() {
        clearLoop();
        budget.release(memory);
        memory = 0;
    }
}
