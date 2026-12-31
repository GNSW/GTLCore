// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Optional final annotation. Never replans or changes a completed refill bill. */
final class RefillBoundaryDiagnostics<K> implements AutoCloseable {
    private final GraphCompiler<K> compiler;
    private final RefillProducerOrder<K> order;
    private final PlanningBudget budget;
    private final PlanningBudget.RefillAllowance allowance;
    private Iterator<K> keys;
    private final String retainedFailure;
    private Map<K, GraphPlan.MissingSource> sources = new LinkedHashMap<>();
    private GraphPlan<K> result, subject;
    private List<GraphPlan<K>> options;
    private int option = -1;
    private long memory;
    private boolean done;
    private boolean cyclic;
    private boolean classificationOnly, refresh;
    private RefillCycleView<K> cycleView;
    private List<RefillCycleView<K>> completedViews;

    RefillBoundaryDiagnostics(GraphPlan<K> plan, GraphCompiler<K> compiler, RefillProducerOrder<K> completedOrder,
                              PlanningBudget budget) {
        this(plan, compiler, completedOrder, budget, budget.refillAllowance());
    }

    private RefillBoundaryDiagnostics(GraphPlan<K> plan, GraphCompiler<K> compiler, RefillProducerOrder<K> completedOrder,
                                      PlanningBudget budget, PlanningBudget.RefillAllowance allowance) {
        this.allowance = allowance;
        this.result = subject = plan; this.compiler = compiler; this.order = completedOrder; this.budget = budget;
        keys = plan.missingExact().keySet().iterator(); retainedFailure = budget.failureDetail();
    }

    /** The winning policy can be an earlier one. Keep its own completed
     * source index charged, without retaining the trial's search frontier. */
    static final class Pending<K> implements AutoCloseable {
        private final GraphCompiler<K> compiler;
        private final RefillProducerOrder<K> order;
        private final PlanningBudget budget;
        private long bytes;

        Pending(GraphCompiler<K> compiler, RefillProducerOrder<K> order, PlanningBudget budget) {
            this.compiler = compiler;
            this.order = order;
            this.budget = budget;
            bytes = order.takeCharge();
        }

        RefillBoundaryDiagnostics<K> select(GraphPlan<K> selected) {
            var view = new RefillBoundaryDiagnostics<>(selected, compiler, order, budget, budget.new RefillAllowance());
            view.refresh = true;
            return view;
        }

        @Override public void close() { budget.release(bytes); bytes = 0; }
    }

    /** Policy comparison uses terminal-source facts even before a bill wins. */
    RefillBoundaryDiagnostics<K> classifyOnly() { classificationOnly = true; return this; }

    boolean step() {
        if (done) return true;
        try {
            budget.checkpoint();
            for (int i = 0; i < 64; i++) {
                if (!keys.hasNext()) {
                    if (classificationOnly) return finish(false);
                    if (!cyclic) return finish(true);
                    if (!allowance.path()) return finish(true);
                    if (cycleView == null) cycleView = new RefillCycleView<>(subject, order, budget, sources);
                    if (cycleView.advance()) return finish(true);
                    continue;
                }
                if (!allowance.boundary()) return finish(false);
                K key = keys.next();
                GraphPlan.MissingSource source;
                var node = order == null ? null : order.get(key);
                if (compiler.producers(key).isEmpty()) source = GraphPlan.MissingSource.TERMINAL_UNDER_CURRENT_COVERAGE;
                else if (node != null && node.excludedSource && !node.allowedSource) source = GraphPlan.MissingSource.EXCLUDED_SOURCES;
                else if (node != null && node.cycle) source = GraphPlan.MissingSource.CYCLE_BOUNDARY;
                else source = GraphPlan.MissingSource.UNEXPANDED_SOURCE;
                if (option >= 0 && source == GraphPlan.MissingSource.UNEXPANDED_SOURCE) {
                    // An option may already carry a boundary established by
                    // a different completed traversal in this same catalog.
                    var previous = subject.missingBoundary(key).source();
                    if (previous != GraphPlan.MissingSource.UNASSESSED) source = previous;
                }
                if (!budget.tryReserve(96)) return finish(false);
                memory += 96; sources.put(key, source);
                cyclic |= node != null && node.cycle && source == GraphPlan.MissingSource.CYCLE_BOUNDARY;
            }
            return false;
        } catch (PlanningBudget.Exhausted limit) {
            budget.failureDetail(retainedFailure);
            return finish(false);
        } catch (RuntimeException fault) {
            PlanRetention.secondaryFailure(budget, "refill_diagnostics", fault);
            return finish(false);
        }
    }

    private boolean finish(boolean more) {
        // A refill frontier can trade different missing keys. Annotate each
        // bill against its own selected bindings, after the primary has had
        // first use of the shared request quotas. Never copy its paths.
        // Pulling the last key does not mean its memory reservation
        // succeeded. A partial refresh must not replace prior labels.
        if (option < 0 && !refresh || sources.size() == subject.missingExact().size()) {
            if (!sources.isEmpty()) subject = subject.withMissingSources(GraphPlan.MissingSource.UNASSESSED, sources);
            if (cycleView != null && !cycleView.cycles().isEmpty()) subject = subject.withRefillCycles(cycleView.cycles());
            if (option < 0) result = subject;
            else options.set(option, subject);
        }
        if (more && !result.alternatives().isEmpty() && nextOption()) return false;
        if (options != null) result = result.withAlternatives(options);
        sources = null; done = true;
        return true;
    }

    private boolean nextOption() {
        if (options == null) {
            long bytes = 128L + 320L * result.alternatives().size();
            if (!budget.tryReserve(bytes)) return false;
            memory += bytes;
            options = new ArrayList<>(result.alternatives());
            completedViews = new ArrayList<>();
        }
        while (++option < options.size()) {
            var next = options.get(option);
            if (next.missingExact().isEmpty() || !next.refillCycles().isEmpty()) continue;
            // Retain accounting for earlier published paths until close.
            if (cycleView != null) { completedViews.add(cycleView); cycleView = null; }
            subject = next;
            keys = subject.missingExact().keySet().iterator();
            sources = new LinkedHashMap<>();
            cyclic = false;
            return true;
        }
        return false;
    }

    GraphPlan<K> result() {
        // nextOption commits only complete subjects. A limit in a later
        // alternate may still publish that immutable prefix.
        return done || options == null ? result : result.withAlternatives(options);
    }
    @Override public void close() {
        if (cycleView != null) { cycleView.close(); cycleView = null; }
        if (completedViews != null) { completedViews.forEach(RefillCycleView::close); completedViews = null; }
        sources = null; budget.release(memory); memory = 0;
    }
}
