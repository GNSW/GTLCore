// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * SAT/PB scheduling over the complete horizon of a fixed multiset. Prefix rows
 * encode original input availability, not merely the final state equation.
 * Refusing a horizon/workspace is UNKNOWN; only a complete multiset proof is DEAD.
 */
final class CountBoundedSchedule<K> implements AutoCloseable {

    private final CountScheduleInput<K> model;
    private final BigInteger[] counts;
    private final PlanningBudget budget;
    private final List<Integer> active = new ArrayList<>();
    private final List<ExactLinearProgram.Constraint> rows = new ArrayList<>();
    private CountCdcl search;
    private PlanStep witness;
    private CountSchedule.Result result;
    private int horizon, stage, cursor;
    private long memory, terms;
    private final Map<K, BigInteger> initial = new LinkedHashMap<>();
    private final List<Port> resources = new ArrayList<>();

    private static final class Port {
        final BigInteger stock;
        final Map<Integer, BigInteger> debit = new LinkedHashMap<>(), loss = new LinkedHashMap<>();
        BigInteger spent = BigInteger.ZERO;
        long returned;

        Port(BigInteger stock) { this.stock = stock; }

        void input(int column, long in, long out, BigInteger count) {
            debit.put(column, BigInteger.valueOf(in));
            if (in > out) spent = spent.add(count.multiply(BigInteger.valueOf(in - out)));
            returned = Math.max(returned, Math.min(in, out));
        }

        // Before any one firing, at most the other copies' positive losses
        // have been spent. Its own gross debit adds back min(input, output).
        boolean funded() { return stock.compareTo(spent.add(BigInteger.valueOf(returned))) >= 0; }
    }

    CountBoundedSchedule(CountScheduleInput<K> model, BigInteger[] counts, PlanningBudget budget) {
        this.model = model;
        this.counts = counts.clone();
        this.budget = budget;
        try {
            if (!prepare()) {
                close();
                result = CountSchedule.Result.UNKNOWN;
            }
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private boolean prepare() {
        long ports = 0;
        budget.operations(PlanningBudget.Operation.SCAN, 0, counts.length);
        for (int i = 0; i < counts.length; i++) if (counts[i].signum() != 0) {
            var recipe = model.recipes.get(i);
            if (recipe.batchSensitiveInputs() || counts[i].signum() < 0 ||
                    counts[i].compareTo(BigInteger.valueOf(Integer.MAX_VALUE - horizon)) > 0) return false;
            horizon += counts[i].intValueExact();
            ports += recipe.inputs().size() + (long) recipe.outputs().size();
            active.add(i);
        }
        long variables = (long) horizon * active.size();
        long rowCount = 2L * horizon + 2L * active.size();
        if (variables == 0 || variables > Integer.MAX_VALUE || rowCount > Integer.MAX_VALUE ||
                !CountCdcl.supportsShape((int) variables, (int) rowCount, 4L * variables)) return false;
        long area = 4096L + 8L * counts.length + 256L * variables + 512L * ports;
        if (!budget.tryReserve(area)) return false;
        memory = area;
        var byKey = new LinkedHashMap<K, Port>();
        for (int r = 0; r < active.size(); r++) {
            int id = active.get(r);
            var recipe = model.recipes.get(id);
            for (var input : recipe.inputs().entrySet()) {
                budget.check();
                K key = input.getKey();
                if (model.external.contains(key)) continue;
                var port = byKey.computeIfAbsent(key, k -> new Port(PlanningInventory.exactAmount(model.stock, k)));
                long in = input.getValue(), out = recipe.outputs().getOrDefault(key, 0L);
                port.input(r, in, out, counts[id]);
                if (in != out) port.loss.put(r, BigInteger.valueOf(in - out));
            }
        }
        for (int r = 0; r < active.size(); r++) {
            var recipe = model.recipes.get(active.get(r));
            for (var output : recipe.outputs().entrySet()) {
                budget.check();
                var port = byKey.get(output.getKey());
                if (port != null && !port.debit.containsKey(r))
                    port.loss.put(r, BigInteger.valueOf(-output.getValue()));
            }
        }
        for (var e : byKey.entrySet()) {
            var port = e.getValue();
            if (port.stock.signum() != 0) initial.put(e.getKey(), port.stock);
            if (!port.funded()) resources.add(port);
        }
        rowCount += (long) resources.size() * horizon;
        if (rowCount > Integer.MAX_VALUE) return false;
        // Every equality appears with both signs. Each net coefficient
        // occurs in exactly the later prefixes, never in its own firing.
        long entries = 4L * variables, prior = (long) horizon * (horizon - 1) / 2;
        for (Port port : resources)
            entries += (long) horizon * port.debit.size() + prior * port.loss.size();
        if (!CountCdcl.supportsShape((int) variables, (int) rowCount, entries) ||
                entries > (Long.MAX_VALUE - rowCount * 128) / 192) return false;
        long bytes = rowCount * 128 + entries * 192;
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }

    boolean step() {
        if (result != null) return true;
        budget.check();
        if (search != null) {
            if (!search.step()) return false;
            var assignment = search.counts();
            if (assignment == null) return finish(search.infeasible() ? CountSchedule.Result.DEAD : CountSchedule.Result.UNKNOWN);
            Map<K, BigInteger> held = new LinkedHashMap<>(initial);
            budget.operations(PlanningBudget.Operation.SCAN, 0, assignment.length);
            var used = new BigInteger[counts.length];
            Arrays.fill(used, BigInteger.ZERO);
            List<PlanStep> sequence = new ArrayList<>();
            for (int t = 0; t < horizon; t++) {
                int selected = -1;
                for (int r = 0; r < active.size(); r++) if (assignment[t * active.size() + r].signum() > 0) {
                    if (selected >= 0) throw new IllegalStateException("Multiple firings at one SAT schedule step");
                    selected = active.get(r);
                }
                if (selected < 0) throw new IllegalStateException("Empty SAT schedule step");
                var recipe = model.recipes.get(selected);
                for (var input : recipe.inputs().entrySet()) {
                    budget.check();
                    if (!model.external.contains(input.getKey()) && held.getOrDefault(input.getKey(), BigInteger.ZERO).compareTo(BigInteger.valueOf(input.getValue())) < 0)
                        throw new IllegalStateException("Unavailable SAT schedule input");
                }
                recipe.inputs().forEach((key, value) -> held.merge(key, BigInteger.valueOf(value).negate(), BigInteger::add));
                recipe.outputs().forEach((key, value) -> held.merge(key, BigInteger.valueOf(value), BigInteger::add));
                used[selected] = used[selected].add(BigInteger.ONE);
                sequence.add(PlanStep.batch(recipe.id(), BigInteger.ONE));
            }
            if (!Arrays.equals(used, counts)) throw new IllegalStateException("SAT schedule changed fixed counts");
            witness = new PlanStep.Sequence(sequence);
            return finish(CountSchedule.Result.WITNESS);
        }
        if (stage == 0) {
            if (cursor < horizon) {
                Map<Integer, BigInteger> exactlyOne = new LinkedHashMap<>();
                budget.operations(PlanningBudget.Operation.SCAN, 0, active.size());
                for (int r = 0; r < active.size(); r++) exactlyOne.put(cursor * active.size() + r, BigInteger.ONE);
                cursor++;
                equality(exactlyOne, BigInteger.ONE);
                return false;
            }
            stage++;
            cursor = 0;
        }
        if (stage == 1) {
            if (cursor < active.size()) {
                Map<Integer, BigInteger> occurrences = new LinkedHashMap<>();
                budget.operations(PlanningBudget.Operation.SCAN, 0, horizon);
                for (int t = 0; t < horizon; t++) occurrences.put(t * active.size() + cursor, BigInteger.ONE);
                equality(occurrences, counts[active.get(cursor++)]);
                return false;
            }
            stage++;
            cursor = 0;
        }
        if (cursor < resources.size() * horizon) {
            int time = cursor / resources.size();
            Port port = resources.get(cursor++ % resources.size());
            Map<Integer, BigInteger> prefix = new LinkedHashMap<>();
            if (!port.loss.isEmpty()) for (int t = 0; t < time; t++) append(prefix, t, port.loss);
            append(prefix, time, port.debit);
            add(prefix, port.stock);
            return false;
        }
        BigInteger[] low = new BigInteger[horizon * active.size()], high = new BigInteger[low.length];
        Arrays.fill(low, BigInteger.ZERO);
        Arrays.fill(high, BigInteger.ONE);
        search = new CountCdcl(rows, low, high, budget);
        return false;
    }

    private void append(Map<Integer, BigInteger> row, int time, Map<Integer, BigInteger> coefficients) {
        int offset = time * active.size();
        budget.operations(PlanningBudget.Operation.SCAN, 0, coefficients.size());
        for (var e : coefficients.entrySet()) row.put(offset + e.getKey(), e.getValue());
    }

    private void equality(Map<Integer, BigInteger> terms, BigInteger value) {
        add(terms, value);
        Map<Integer, BigInteger> opposite = new LinkedHashMap<>();
        terms.forEach((id, weight) -> opposite.put(id, weight.negate()));
        add(opposite, value.negate());
    }

    private void add(Map<Integer, BigInteger> coefficients, BigInteger value) {
        terms += coefficients.size();
        rows.add(new ExactLinearProgram.Constraint(coefficients, value));
    }

    private boolean finish(CountSchedule.Result outcome) {
        result = outcome;
        budget.note("count_bounded_schedule", outcome + "; complete_multiset_horizon=" + horizon + "; recipes=" + active.size() + "; terms=" + terms);
        return true;
    }

    PlanStep witness() {
        return witness;
    }

    CountSchedule.Result result() {
        return result;
    }

    @Override
    public void close() {
        if (search != null) {
            search.close();
            search = null;
        }
        budget.release(memory);
        memory = 0;
    }
}
