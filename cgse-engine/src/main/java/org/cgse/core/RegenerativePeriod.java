// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Cut the output arcs of one firing and replenish its nonterminal
 * inputs in reverse topological order. A forward pass moves already
 * affordable batches ahead of that firing. Every moved batch is deducted
 * from the tail, so the exact same word can be proposed for every round.
 * An inconsistent rate, missing supplier or residual loop is a failed
 * proposal, never a cut. Real debits and prefix minima are checked later.
 */
final class RegenerativePeriod<K> implements AutoCloseable {
    private enum Pass { ORDER, PRICE, FRONT, BACK, ASSEMBLE }
    // All products of one physical firing share one batch count. They
    // have separate demands and separate credits before the anchor.
    private static final class Product<K> {
        final Lot<K> source;
        final long gain;
        final Product<K> next;
        long demand, ready;

        Product(Lot<K> source, K key, long ready) {
            this.source = source;
            gain = source.recipe.outputs().get(key) - source.recipe.inputs().getOrDefault(key, 0L);
            this.ready = ready;
            next = source.products;
            source.products = this;
        }
    }

    private static final class Lot<K> {
        final GraphRecipe<K> recipe;
        Iterator<Map.Entry<K, Long>> ports;
        Product<K> products;
        long runs, front;
        boolean sorted;

        Lot(GraphRecipe<K> recipe) {
            this.recipe = recipe;
            ports = recipe.inputs().entrySet().iterator();
        }
    }

    private final GraphCompiler<K> compiler;
    private final GraphCompiler.Compiled<K> graph;
    private final K target;
    private final long amount;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final boolean preserve, preview;
    private final PlanningBudget budget;
    private final long started;
    private final Lot<K> root;
    private final Map<K, Product<K>> selected = new HashMap<>();
    private final Map<String, Lot<K>> lots = new HashMap<>();
    private Product<K> credit;
    private final ArrayDeque<Lot<K>> stack = new ArrayDeque<>();
    private final ArrayList<Lot<K>> order = new ArrayList<>();
    private final ArrayList<PlanStep> body = new ArrayList<>();
    private final Map<String, GraphRecipe<K>> bindings = new LinkedHashMap<>();
    private Pass pass = Pass.ORDER;
    private long bytes = 2048, repeats, trailing;
    private boolean paired;
    private int cursor;
    private boolean paying;
    private AllocationSearch.Candidate<K> assembly;
    private RefillWitnessCheck<K> check;
    private GraphPlan<K> result;

    static <K> RegenerativePeriod<K> tryBegin(GraphCompiler<K> compiler, GraphCompiler.Compiled<K> graph,
            GraphRecipe<K> anchor, K target, long amount, Map<K, Long> stock, Set<K> external,
            boolean preserve, boolean preview, PlanningBudget budget, long started) {
        if (anchor == null || anchor.executionOutputs().getOrDefault(target, 0L) <= 1 ||
                !budget.tryReserveSpare(2048)) return null;
        try {
            return new RegenerativePeriod<>(compiler, graph, anchor, target, amount, stock, external,
                    preserve, preview, budget, started);
        } catch (RuntimeException | Error fault) {
            budget.release(2048);
            throw fault;
        }
    }

    private RegenerativePeriod(GraphCompiler<K> compiler, GraphCompiler.Compiled<K> graph, GraphRecipe<K> anchor,
            K target, long amount, Map<K, Long> stock, Set<K> external, boolean preserve,
            boolean preview, PlanningBudget budget, long started) {
        this.compiler = compiler;
        this.graph = graph;
        this.target = target;
        this.amount = amount;
        this.stock = stock;
        this.external = external;
        this.preserve = preserve;
        this.preview = preview;
        this.budget = budget;
        this.started = started;
        root = new Lot<>(anchor);
        root.runs = 1;
        lots.put(anchor.id(), root);
        selected.put(target, new Product<>(root, target, stock.getOrDefault(target, 0L)));
        stack.push(root);
    }

    private boolean visit() {
        var top = stack.peek();
        if (!top.ports.hasNext()) {
            top.sorted = true;
            top.ports = null;
            order.add(stack.pop());
            if (stack.isEmpty()) {
                cursor = order.size() - 1;
                pass = Pass.PRICE;
            }
            return true;
        }
        var port = top.ports.next();
        K key = port.getKey();
        if (target.equals(key) || external.contains(key) ||
                port.getValue() <= top.recipe.outputs().getOrDefault(key, 0L)) return true;
        var known = selected.get(key);
        if (known != null) return known.source.sorted;
        var supplier = graph.selected().get(key);
        if (supplier == null) {
            var options = compiler.producers(key);
            if (options.isEmpty()) return true;
            supplier = options.get(0);
        }
        if (supplier.outputs().getOrDefault(key, 0L) <= supplier.inputs().getOrDefault(key, 0L)) return true;
        var nested = lots.get(supplier.id());
        if (nested != null && !nested.sorted) return false;
        long charge = nested == null ? 704 : 144;
        if (!budget.tryReserveSpare(charge)) return false;
        bytes += charge;
        if (nested == null) {
            nested = new Lot<>(supplier);
            lots.put(supplier.id(), nested);
            stack.push(nested);
        }
        selected.put(key, new Product<>(nested, key,
                stock.getOrDefault(key, 0L) - root.recipe.inputs().getOrDefault(key, 0L)));
        return true;
    }

    private boolean price() {
        var lot = order.get(cursor);
        if (lot.ports == null) {
            var recipe = lot.recipe;
            lot.ports = recipe.inputs().entrySet().iterator();
            bindings.put(recipe.id(), recipe);
        }
        if (lot.ports.hasNext()) {
            var port = lot.ports.next();
            var next = selected.get(port.getKey());
            if (next == null) return true;
            long debit = port.getValue() - lot.recipe.outputs().getOrDefault(port.getKey(), 0L);
            if (debit <= 0) return true;
            if (lot == root) {
                // The suffix spends only inputs fully replenished by a
                // period. Keep one gross opening for the next order when
                // preserving startup stock. This is a proposal, not a bound.
                long held = stock.getOrDefault(port.getKey(), 0L);
                long spare = held < port.getValue() ? 0 :
                        (held - port.getValue()) / debit + (preserve ? 0 : 1);
                trailing = paired ? Math.min(trailing, spare) : spare;
                paired = true;
            }
            if (lot.runs > (Long.MAX_VALUE - next.demand) / debit) return false;
            next.demand += debit * lot.runs;
            if (next.source != root)
                next.source.runs = Math.max(next.source.runs, 1 + (next.demand - 1) / next.gain);
        } else {
            lot.ports = null;
            if (--cursor >= 0) return true;
            long direct = root.recipe.outputs().get(target);
            long batches = 1 + (amount - 1) / direct;
            if (trailing >= batches) {
                var word = new PlanStep.Batch(root.recipe.id(), batches);
                assemble(word, Map.of(root.recipe.id(), root.recipe));
                return true;
            }
            long gain = direct - root.products.demand;
            if (gain <= 0 || root.products.demand == 0) return false;
            // The comparison above proves that this multiplication fits.
            repeats = 1 + (amount - 1 - trailing * direct) / gain;
            cursor = 0;
            pass = Pass.FRONT;
        }
        return true;
    }

    private void assemble(PlanStep word, Map<String, GraphRecipe<K>> used) {
        assembly = new AllocationSearch.Candidate<>(word, used, target, amount, stock,
                Map.of(), external, preserve, true, preview, budget, started)
                .startupCatalog(compiler.verificationCatalog(), Set.of());
        pass = Pass.ASSEMBLE;
    }

    private void advance() {
        var lot = order.get(cursor);
        if (lot == root) {
            body.add(new PlanStep.Batch(root.recipe.id(), 1));
            cursor = 0;
            pass = Pass.BACK;
            return;
        }
        if (credit != null) {
            // Saturate only the scheduling hint. The exact replay includes
            // every coproduct, even if no consumer selected this source.
            long room = Long.MAX_VALUE - Math.max(0, credit.ready);
            credit.ready += lot.front > room / credit.gain ? room : credit.gain * lot.front;
            credit = credit.next;
            if (credit == null) cursor++;
            return;
        }
        if (lot.ports == null) {
            lot.front = lot.runs;
            lot.ports = lot.recipe.inputs().entrySet().iterator();
        }
        // First cap the proposed lot by every input. Charge that final
        // count only, so a sibling can use any unspent shared intermediate.
        if (lot.front != 0 && lot.ports.hasNext()) {
            var port = lot.ports.next();
            K key = port.getKey();
            if (external.contains(key)) return;
            var source = selected.get(key);
            long held = source != null ? source.ready :
                    stock.getOrDefault(key, 0L) - root.recipe.inputs().getOrDefault(key, 0L);
            long debit = port.getValue() - lot.recipe.outputs().getOrDefault(key, 0L);
            if (paying) {
                if (source != null && debit > 0) source.ready -= debit * lot.front;
            } else if (held < port.getValue()) lot.front = 0;
            else if (debit > 0) lot.front = Math.min(lot.front, 1 + (held - port.getValue()) / debit);
            return;
        }
        if (!paying && lot.front > 0) {
            paying = true;
            lot.ports = lot.recipe.inputs().entrySet().iterator();
            body.add(new PlanStep.Batch(lot.recipe.id(), lot.front));
            return;
        }
        if (paying) credit = lot.products;
        else cursor++;
        paying = false;
    }

    boolean step() {
        if (check != null) {
            if (!check.reprice(assembly.plan)) return false;
            if (check.accepted()) {
                result = assembly.plan;
                if (check.netProduction(result)) result.markNetProductionVerified();
            }
            return true;
        }
        for (int i = 0; i < 32; i++) {
            budget.check();
            switch (pass) {
                case ORDER -> { if (!visit()) return true; }
                case PRICE -> { if (!price()) return true; }
                case FRONT -> advance();
                case BACK -> {
                    var lot = order.get(cursor++);
                    if (lot == root) {
                        PlanStep word = FrozenPlanSteps.owned(body);
                        if (repeats > 1) word = new PlanStep.Repeat(word, repeats);
                        if (trailing > 0) word = new PlanStep.Sequence(List.of(word,
                                new PlanStep.Batch(root.recipe.id(), trailing)));
                        assemble(word, bindings);
                        return false;
                    }
                    if (lot.runs > lot.front) body.add(new PlanStep.Batch(lot.recipe.id(), lot.runs - lot.front));
                }
                case ASSEMBLE -> {
                    if (!assembly.step()) return false;
                    var plan = assembly.plan;
                    if (plan == null || !plan.feasible() && (!preview || plan.missingExact().size() != 1 ||
                            !plan.missingExact().containsValue(BigInteger.ONE))) return true;
                    check = new RefillWitnessCheck<>(compiler, stock, external, Map.of(), Set.of(), true, budget);
                    check.fromAssembly(assembly);
                    return false;
                }
            }
        }
        return false;
    }

    GraphPlan<K> result() { return result; }
    AllocationSearch.Candidate<K> assembly() { return assembly; }

    @Override
    public void close() {
        if (check != null) check.reset();
        if (assembly != null) assembly.close();
        budget.release(bytes);
        bytes = 0;
    }
}
