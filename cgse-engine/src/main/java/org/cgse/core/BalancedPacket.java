// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;

import static org.cgse.core.PlanningBudget.Operation.SCAN;

/**
 * Positive proposal for repeated co-production. For d deliveries of one
 * target lot, look for a word using each binding zero or one time. Unstocked
 * internal rows must balance exactly. Unused co-products can remain.
 * For each stocked row, require
 * net change >= -floor(opening/d). These are sufficient net balances, not
 * necessary conditions for the order. Prefix solvency, seed obligations and
 * the original demand are independently checked on the full repeated word.
 * No conflicts or negative conclusions escape this restricted search.
 */
final class BalancedPacket<K> implements AutoCloseable {
    private static final class Row {
        final List<Term> terms = new ArrayList<>();
        final List<Action> waiting = new ArrayList<>();
        Term offer;
        boolean queued, produces, consumes;
        // low/high bound the residual with every free term independently 0/1.
        long opening, available, low, high, max, balance;

        boolean exact() { return opening == 0 && consumes; }
        boolean satisfied() { return balance == 0 || !exact() && balance > 0; }
    }

    private static final class Action {
        final String id;
        final List<Term> terms = new ArrayList<>();
        int value = -1;
        boolean spends, refunds;
        double priority;
        Action(String id) { this.id = id; }
    }

    private record Term(Row row, Action action, long amount) {}

    private final PlanningBudget budget;
    private final Map<K, Long> stock;
    private final K target;
    private final long output, repeats;
    private final Iterator<GraphRecipe<K>> sources;
    private final Map<K, Row> materials = new LinkedHashMap<>();
    private final ArrayDeque<Row> work = new ArrayDeque<>();
    private final ArrayDeque<Action> trail = new ArrayDeque<>();
    private final ArrayDeque<Integer> marks = new ArrayDeque<>();
    private final ArrayDeque<Action> ready = new ArrayDeque<>();
    private final List<Action> delayed = new ArrayList<>();
    private final List<Action> actions = new ArrayList<>();
    private final List<PlanStep> order = new ArrayList<>();
    private int pending, scored, best, unsatisfied;
    private long score = -1;
    private boolean reverse, scheduling;
    private long memory;
    PlanStep proposal;
    final Map<String, GraphRecipe<K>> bindings = new LinkedHashMap<>();

    BalancedPacket(Iterator<GraphRecipe<K>> recipes, Map<K, Long> stock, K target,
                   long output, long repeats, PlanningBudget budget) {
        sources = recipes;
        this.stock = stock;
        this.target = target;
        this.output = output;
        this.repeats = repeats;
        this.budget = budget;
    }

    private void scan(int size) { budget.operations(SCAN, 0, size); }

    private boolean add(Action action, K key, long delta) {
        budget.check();
        Row row = materials.get(key);
        if (row == null) {
            row = new Row();
            row.opening = row.available = stock.getOrDefault(key, 0L);
            row.balance = row.low = row.high = target.equals(key) ? -output : row.opening / repeats;
            if (!row.satisfied()) unsatisfied++;
            materials.put(key, row);
            wake(row);
        }
        long amount = Math.abs(delta);
        // The endpoints use the actual weights. A row can combine several
        // unequal debits and credits even with a single use of each column.
        if (delta < 0) row.consumes = true;
        row.max = Math.max(row.max, amount);
        if (delta > 0) {
            if (row.high > Long.MAX_VALUE - delta) return false;
            row.high += delta;
            row.produces = true;
        } else {
            if (row.low < Long.MIN_VALUE - delta) return false;
            row.low += delta;
        }
        var term = new Term(row, action, delta);
        action.terms.add(term);
        row.terms.add(term);
        return true;
    }

    private void wake(Row row) {
        if (!row.queued) {
            row.queued = true;
            work.addLast(row);
        }
    }

    // Fixing a binary variable either raises the minimum by |a| or
    // lowers the maximum by |a|. Undo reverses just that endpoint.
    private void set(Action action, int value) {
        int old = action.value;
        scan(action.terms.size());
        for (var edge : action.terms) {
            Row row = edge.row;
            int fixed = value == -1 ? old : value;
            if (fixed == 1) {
                boolean before = row.satisfied();
                row.balance += value == -1 ? -edge.amount : edge.amount;
                if (before != row.satisfied()) unsatisfied += before ? 1 : -1;
            }
            long change = fixed == 1 ? edge.amount : -edge.amount;
            if (change > 0) row.low += value == -1 ? -change : change;
            else row.high += value == -1 ? -change : change;
            wake(row);
        }
        action.value = value;
        if (value != -1) trail.push(action);
    }

    private void propagate(Row row) {
        row.queued = false;
        if (row.high < 0 || row.exact() && row.low > 0) { reverse = true; return; }
        if (row.high >= row.max && (!row.exact() || row.low <= -row.max)) return;
        scan(row.terms.size());
        for (var e : row.terms) {
            if (e.action.value != -1) continue;
            if (Math.abs(e.amount) > row.high) {
                set(e.action, e.amount > 0 ? 1 : 0);
            } else if (row.exact() && row.low > -Math.abs(e.amount)) {
                set(e.action, e.amount < 0 ? 1 : 0);
            }
        }
    }

    boolean step() {
        if (sources.hasNext()) {
            var recipe = sources.next();
            if (recipe.hasInputReturns() || !recipe.configurationInputs().isEmpty()) return true;
            long ports = recipe.inputs().size() + (long) recipe.outputs().size();
            long bytes = 512L + 384L * ports;
            if (!budget.tryReserveSpare(bytes)) return true;
            memory += bytes;
            bindings.put(recipe.id(), recipe);
            var act = new Action(recipe.id());
            actions.add(act);
            for (var e : recipe.inputs().entrySet())
                if (!add(act, e.getKey(), -e.getValue())) return true;
            for (var e : recipe.outputs().entrySet())
                if (!add(act, e.getKey(), e.getValue())) return true;
            return false;
        }
        if (scheduling) return schedule();
        if (reverse) {
            if (marks.isEmpty()) return true;
            var action = trail.pop();
            set(action, -1);
            if (trail.size() == marks.peek()) {
                marks.pop();
                reverse = false;
                set(action, 0);
            }
            return false;
        }
        if (!work.isEmpty()) {
            propagate(work.removeFirst());
            return false;
        }
        // With free columns set to zero the selected rows may already
        // balance. Schedule that packet before adding optional suppliers.
        // A stocked carrier can otherwise be manufactured once per repeat.
        if (unsatisfied == 0) return beginSchedule();
        Action branch = null;
        scan(actions.size());
        for (var a : actions) if (a.value == -1) {
            if (a.priority == 0) {
                scan(a.terms.size());
                for (var e : a.terms) a.priority += 1.0 / e.row.terms.size();
            }
            if (branch == null || branch.priority < a.priority) branch = a;
        }
        if (branch == null) return true;
        marks.push(trail.size());
        set(branch, 1);
        return false;
    }

    private boolean beginSchedule() {
        scheduling = true;
        scan(actions.size());
        for (var a : actions) if (a.value == 1) {
            pending++;
            ready.addLast(a);
            scan(a.terms.size());
            for (var e : a.terms) if (e.row.opening > 0) {
                if (e.amount < 0 && e.row.produces) a.spends = true;
                if (e.amount > 0 && e.row.consumes) a.refunds = true;
            }
        }
        return false;
    }

    // The caller pays for the scan. Park a blocked action on one input.
    // A speculative dispatch changes neither stock nor the waiting lists.
    private boolean payable(Action a, Action trial) {
        for (var e : a.terms) if (e.amount < 0) {
            var offer = e.row.offer;
            long change = trial != null && offer != null && offer.action == trial ? offer.amount : 0;
            if (-e.amount - e.row.available <= change) continue;
            if (trial == null) e.row.waiting.add(a);
            return false;
        }
        return true;
    }

    // A join waiting on several co-products is parked exactly once.
    // Evaluate all credits and competing debits of the same offer together.
    private long enables(Action a) {
        scan(a.terms.size());
        for (var e : a.terms) e.row.offer = e;
        scan(a.terms.size());
        long score = 0;
        for (var e : a.terms) if (e.amount > 0 && !e.row.waiting.isEmpty()) {
            scan(e.row.waiting.size());
            for (var consumer : e.row.waiting) {
                scan(consumer.terms.size());
                // Compare immediately enabled refunds first, then other
                // joins. Each waiting action contributes at most once.
                if (payable(consumer, a)) score += consumer.refunds ? actions.size() + 1L : 1L;
            }
        }
        return score;
    }

    private boolean schedule() {
        Action a;
        if (!ready.isEmpty()) {
            a = ready.removeFirst();
            scan(a.terms.size());
            if (!payable(a, null)) return false;
            if (a.spends) {
                delayed.add(a);
                return false;
            }
        } else if (!delayed.isEmpty()) {
            // Release constrained working stock as early as possible.
            // A producer that completes a join can unlock a refund now.
            if (delayed.size() == 1) best = 0;
            else if (scored < delayed.size()) {
                long value = enables(delayed.get(scored));
                if (value > score) { best = scored; score = value; }
                scored++;
                return false;
            }
            scored = 0;
            score = -1;
            scan(delayed.size() - best);
            a = delayed.remove(best);
            scan(a.terms.size());
            if (!payable(a, null)) return false;
        } else return true;
        a.value = 2;
        scan(a.terms.size());
        for (var e : a.terms) {
            if (e.amount > 0 && e.row.available > Long.MAX_VALUE - e.amount) return true;
            e.row.available += e.amount;
            if (e.amount > 0 && !e.row.waiting.isEmpty()) {
                scan(e.row.waiting.size());
                ready.addAll(e.row.waiting);
                e.row.waiting.clear();
            }
        }
        order.add(new PlanStep.Batch(a.id, 1));
        if (--pending != 0) return false;
        scan(order.size());
        proposal = new PlanStep.Repeat(new PlanStep.Sequence(order), repeats);
        return true;
    }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
