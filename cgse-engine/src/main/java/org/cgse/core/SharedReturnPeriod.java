// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;

/**
 * Fold an SCC of independent purchases with a common reclamation recipe.
 * Each purchase spends a material, releases some integral number of returns
 * and supplies private exit products. The return can never pay for its own
 * purchase. For two net losses a and b with refunds u >= v, doing a first
 * needs max(a+u, a+b+v), versus max(b+v, a+b+u) in the other order.
 * Thus decreasing refunds minimize the opening loan, including repetitions.
 *
 * Only a candidate. The caller folds the original word and propagates the
 * prefix and final requirements as usual, including any other input feeds.
 */
final class SharedReturnPeriod<K> {
    private record Purchase(String recipe, BigInteger runs, long returns, BigInteger loss) {}
    private final List<GraphRecipe<K>> recipes;
    private final Map<K, BigInteger> demand;
    private final Map<K, Long> stock;
    private final K returned, target;
    private final Set<K> consumed, external;
    private final boolean force;
    private final long amount;
    private final PlanningBudget budget;
    private final Set<K> exits = new HashSet<>();
    private final PriorityQueue<Purchase> purchases;
    private final Deque<Purchase> ordered = new ArrayDeque<>();
    private final List<PlanStep> word = new ArrayList<>();
    private GraphRecipe<K> reclaim;
    private K payment;
    private long perReturn, value;
    private BigInteger spent = ZERO, debit = ZERO, minimum = ZERO, remaining;
    private int cursor;
    private PlanStep result;

    SharedReturnPeriod(List<GraphRecipe<K>> recipes, Map<K, BigInteger> demand, Map<K, Long> stock,
                       K returned, K target, long amount, boolean force, Set<K> consumed,
                       Set<K> external, PlanningBudget budget) {
        this.recipes = recipes;
        this.demand = demand;
        this.stock = stock;
        this.returned = returned;
        this.target = target;
        this.amount = amount;
        this.force = force;
        this.consumed = consumed;
        this.external = external;
        this.budget = budget;
        purchases = new PriorityQueue<>((a, b) -> {
            budget.check();
            int order = Long.compare(b.returns, a.returns);
            return order != 0 ? order : a.recipe.compareTo(b.recipe);
        });
    }

    boolean step() {
        if (cursor < recipes.size()) {
            var recipe = recipes.get(cursor++);
            if (!recipe.inputs().containsKey(returned)) return false;
            if (reclaim != null || recipe.inputs().size() != 1 || recipe.outputs().size() != 1) return true;
            reclaim = recipe;
            payment = recipe.outputs().keySet().iterator().next();
            perReturn = recipe.inputs().get(returned);
            value = recipe.outputs().get(payment);
            return payment.equals(returned) || external.contains(payment) || external.contains(returned)
                    || target.equals(payment) || target.equals(returned);
        }
        if (reclaim == null) return true;
        if (cursor < 2 * recipes.size()) {
            var recipe = recipes.get(cursor++ - recipes.size());
            return recipe != reclaim && !purchase(recipe);
        }
        if (!purchases.isEmpty()) {
            var purchase = purchases.remove();
            debit = debit.add(purchase.loss);
            minimum = minimum.max(debit.add(valueOf(purchase.returns * value)));
            ordered.addLast(purchase);
            return false;
        }
        if (ordered.isEmpty()) {
            if (!word.isEmpty() && remaining.signum() == 0) result = new PlanStep.Sequence(word);
            return true;
        }
        if (remaining == null) {
            // Only redeem enough to fund the minimum opening and the final
            // balance. After the last necessary return, all purchases batch.
            var want = demand.getOrDefault(payment, ZERO);
            var opening = PlanningInventory.exactAmount(stock, payment);
            var credit = PlanningInventory.exactAmount(stock, returned)
                    .subtract(demand.getOrDefault(returned, ZERO));
            if (credit.signum() < 0) return true;
            var unit = valueOf(value);
            var free = credit.divide(valueOf(perReturn));
            var need = minimum.max(debit.add(want));
            var funded = opening.add(free.multiply(unit)).max(need);
            var extra = spent.add(want).subtract(funded).max(ZERO);
            remaining = CheckedAmounts.ceilDiv(extra, unit);
            // Redeem opening stock first, counting its contribution only once.
            var use = CheckedAmounts.ceilDiv(spent.add(want).subtract(opening).max(ZERO), unit).min(free);
            if (use.signum() > 0) word.add(PlanStep.batch(reclaim.id(), use));
        }
        emit(ordered.removeFirst());
        return false;
    }

    private boolean purchase(GraphRecipe<K> recipe) {
        long cost = recipe.inputs().getOrDefault(payment, 0L);
        long released = recipe.outputs().getOrDefault(returned, 0L);
        if (cost == 0 || released == 0 || released % perReturn != 0) return false;
        long count = released / perReturn;
        if (count > (cost - 1) / value) return false;
        var runs = ZERO;
        for (var port : recipe.outputs().entrySet()) {
            budget.check();
            K k = port.getKey();
            if (k.equals(returned)) continue;
            if (consumed.contains(k) || external.contains(k)) return false;
            var shortfall = demand.getOrDefault(k, ZERO).subtract(PlanningInventory.exactAmount(stock, k));
            if (force && target.equals(k)) shortfall = shortfall.max(valueOf(amount));
            if (shortfall.signum() <= 0) continue;
            if (!exits.add(k)) return false;
            runs = runs.max(CheckedAmounts.ceilDiv(shortfall, valueOf(port.getValue())));
        }
        if (runs.signum() == 0) return true;
        var payout = valueOf(value * count);
        var loss = valueOf(cost).subtract(payout).multiply(runs);
        purchases.add(new Purchase(recipe.id(), runs, count, loss));
        spent = spent.add(valueOf(cost).multiply(runs));
        return true;
    }

    private void emit(Purchase purchase) {
        var block = valueOf(purchase.returns);
        var full = purchase.runs.min(remaining.divide(block));
        if (full.signum() > 0) {
            PlanStep pair = new PlanStep.Sequence(List.of(new PlanStep.Batch(purchase.recipe, 1),
                    new PlanStep.Batch(reclaim.id(), purchase.returns)));
            word.add(PlanStep.repeat(pair, full));
            remaining = remaining.subtract(full.multiply(block));
        }
        var rest = purchase.runs.subtract(full);
        if (rest.signum() > 0 && remaining.signum() > 0) {
            word.add(new PlanStep.Batch(purchase.recipe, 1));
            word.add(PlanStep.batch(reclaim.id(), remaining));
            remaining = ZERO;
            rest = rest.subtract(ONE);
        }
        if (rest.signum() > 0) word.add(PlanStep.batch(purchase.recipe, rest));
    }

    PlanStep result() { return result; }
}
