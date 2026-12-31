// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Find a circulating input in the fixed or selected bindings of a cold flow. A return
 * may pass through several recipes and consume stocked side inputs. This only
 * proposes a one-firing advance: competing debits and the final balance still
 * have to survive scheduling, physical verification and billing.
 */
final class CapturedStartupPath<K> implements AutoCloseable {
    private static final class Link<K> {
        final GraphRecipe<K> recipe;
        final K missing;
        final BigInteger gap;
        Link<K> visitedBy;

        Link(GraphRecipe<K> recipe, K missing, BigInteger gap) {
            this.recipe = recipe;
            this.missing = missing;
            this.gap = gap;
        }
    }

    private final Iterator<GraphRecipe<K>> recipes;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final K target;
    private final PlanningBudget budget;
    private final Map<K, List<Link<K>>> consumers = new HashMap<>();
    private final ArrayDeque<Link<K>> productive = new ArrayDeque<>(), other = new ArrayDeque<>(), pending = new ArrayDeque<>();
    private final long memory;
    private GraphRecipe<K> reading;
    private Iterator<Map.Entry<K, Long>> inputs, outputs = Collections.emptyIterator();
    private Iterator<Link<K>> edges = Collections.emptyIterator();
    private K missing, returned;
    private boolean ambiguous;
    private BigInteger advance;
    private BigInteger gap, credit;
    private Link<K> anchor;
    private Map<K, BigInteger> loan = Map.of();
    private boolean done;

    CapturedStartupPath(Iterator<GraphRecipe<K>> recipes, int size, Map<K, Long> stock, Set<K> external,
                        K target, PlanningBudget budget) {
        this.recipes = recipes;
        this.stock = stock;
        this.external = external;
        this.target = target;
        this.budget = budget;
        long bytes = 1024L + 512L * size;
        memory = budget.tryReserve(bytes) ? bytes : 0;
        done = memory == 0;
    }

    boolean step() {
        for (int i = 0; i < 32 && !done; i++) {
            if (reading != null) {
                budget.compilationCheck();
                index(reading);
            } else if (recipes.hasNext()) {
                budget.compilationCheck();
                reading = recipes.next();
            } else {
                budget.check();
                walk();
            }
        }
        return done;
    }

    private void index(GraphRecipe<K> recipe) {
        if (inputs == null) {
            inputs = recipe.inputs().entrySet().iterator();
            missing = null;
            ambiguous = false;
        }
        if (inputs.hasNext()) {
            var input = inputs.next();
            K key = input.getKey();
            if (external.contains(key)) return;
            var need = BigInteger.valueOf(input.getValue()).subtract(PlanningInventory.exactAmount(stock, key));
            if (need.signum() <= 0) return;
            if (returned == null && !key.equals(target) &&
                    need.compareTo(BigInteger.valueOf(recipe.outputs().getOrDefault(key, 0L))) <= 0) {
                returned = key;
                advance = need;
            }
            if (missing == null && !key.equals(target)) {
                missing = key;
                gap = need;
                return;
            }
            // One arrival cannot activate two unpaid inputs or borrow the order.
            ambiguous = true;
            return;
        } else if (missing != null && !ambiguous) {
            var link = new Link<>(recipe, missing, gap);
            consumers.computeIfAbsent(missing, k -> new ArrayList<>()).add(link);
            // Start at the productive conversion, ahead of its washing stages.
            if (recipe.outputs().size() > 1) productive.addLast(link);
            else if (recipe.inputs().size() > 1) other.addLast(link);
        }
        inputs = null;
        reading = null;
    }

    private void walk() {
        if (edges.hasNext()) {
            var link = edges.next();
            if (link.visitedBy != anchor && credit.compareTo(link.gap) >= 0) {
                link.visitedBy = anchor;
                pending.addLast(link);
            }
        } else if (outputs.hasNext()) {
            var output = outputs.next();
            credit = BigInteger.valueOf(output.getValue());
            if (output.getKey().equals(anchor.missing) && credit.compareTo(anchor.gap) >= 0) {
                loan = Map.of(anchor.missing, anchor.gap);
                done = true;
            } else edges = consumers.getOrDefault(output.getKey(), List.of()).iterator();
        } else if (!pending.isEmpty()) {
            outputs = pending.removeFirst().recipe.outputs().entrySet().iterator();
        } else {
            anchor = productive.isEmpty() ? other.pollFirst() : productive.removeFirst();
            if (anchor == null) done = true;
            else {
                anchor.visitedBy = anchor;
                pending.addLast(anchor);
            }
        }
    }

    // A selected firing may have several short inputs. If it returns
    // the proposed advance itself, the other shortages can still be
    // supplied by upstream firings. This is only a proposal for replay,
    // never a claim about the unselected symbolic domain.
    Map<K, BigInteger> loan(boolean selected) {
        return loan.isEmpty() && selected && returned != null ? Map.of(returned, advance) : loan;
    }

    @Override public void close() {
        budget.release(memory);
    }
}
