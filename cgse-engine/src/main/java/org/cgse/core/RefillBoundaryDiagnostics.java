// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/** Optional final annotation. Never replans or changes a completed refill bill. */
final class RefillBoundaryDiagnostics<K> implements AutoCloseable {
    private final GraphCompiler<K> compiler;
    private final RefillProducerOrder<K> order;
    private final PlanningBudget budget;
    private Iterator<K> keys;
    private final String retainedFailure;
    private Map<K, GraphPlan.MissingSource> sources = new LinkedHashMap<>();
    private GraphPlan<K> result, subject;
    private ReceiptOptions<K> options;
    private int option = -1;
    private long memory;
    private boolean done;
    private boolean cyclic;
    private boolean refresh;
    private RefillCycleView<K> cycleView;

    RefillBoundaryDiagnostics(GraphPlan<K> plan, GraphCompiler<K> compiler, RefillProducerOrder<K> completedOrder,
                              PlanningBudget budget) {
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
            var view = new RefillBoundaryDiagnostics<>(selected, compiler, order, budget);
            view.refresh = true;
            return view;
        }

        @Override public void close() { budget.release(bytes); bytes = 0; }
    }

    boolean step() {
        if (done) return true;
        try {
            do {
                budget.refillVisit();
                if (subject == null) {
                    if (!nextOption()) return done = true;
                    continue;
                }
                if (!keys.hasNext()) {
                    if (!cyclic) return finish(true);
                    if (cycleView == null) cycleView = new RefillCycleView<>(subject, order, budget, sources);
                    if (cycleView.advance()) return finish(true);
                    continue;
                }
                K key = keys.next();
                GraphPlan.MissingSource source;
                var node = order == null ? null : order.get(key);
                if (compiler.producers(key).isEmpty()) {
                    // A cut dependency is not a terminal in the input catalogue.
                    // Use the immutable membership index, never re-enter search.
                    source = GraphPlan.MissingSource.TERMINAL_UNDER_CURRENT_COVERAGE;
                    if (compiler.mode() == GraphMode.ACYCLIC) {
                        if (!compiler.verificationProducerIndexAvailable()) source = GraphPlan.MissingSource.UNASSESSED;
                        else if (compiler.hasVerificationProducer(key)) source = GraphPlan.MissingSource.EXCLUDED_SOURCES;
                    }
                }
                else if (node != null && node.excludedSource && !node.allowedSource) source = GraphPlan.MissingSource.EXCLUDED_SOURCES;
                else if (node != null && node.cycle) source = GraphPlan.MissingSource.CYCLE_BOUNDARY;
                else source = GraphPlan.MissingSource.UNEXPANDED_SOURCE;
                if (option >= 0 && source == GraphPlan.MissingSource.UNEXPANDED_SOURCE) {
                    // An option may already carry a boundary established by
                    // a different completed traversal in this same catalog.
                    var previous = subject.missingBoundary(key).source();
                    if (previous != GraphPlan.MissingSource.UNASSESSED) source = previous;
                }
                if (!budget.tryReserveSpare(96)) return finish(false);
                memory += 96; sources.put(key, source);
                cyclic |= node != null && node.cycle && source == GraphPlan.MissingSource.CYCLE_BOUNDARY;
            } while (budget.continueTurn());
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
        // A classification applies to one bill and its selected bindings.
        // Pulling the last key does not mean its memory reservation
        // succeeded. A partial refresh must not replace prior labels.
        if (subject != null && (option < 0 && !refresh || sources.size() == subject.missingExact().size())) {
            if (!sources.isEmpty()) subject = subject.withMissingSources(GraphPlan.MissingSource.UNASSESSED, sources);
            if (cycleView != null && !cycleView.cycles().isEmpty()) subject = subject.withRefillCycles(cycleView.cycles());
            if (option < 0) result = subject;
            else {
                options = options.range(0, option).append(subject).concat(options.range(option + 1, options.size()));
                result = result.alternativesCompared() ? result.comparedAlternatives(options) : result.withAlternatives(options);
            }
        }
        if (cycleView != null) {
            memory += cycleView.takeCharge();
            cycleView.close();
            cycleView = null;
        }
        sources = null;
        if (more && !result.alternatives().isEmpty() && option + 1 < result.alternatives().size()) {
            subject = null;
            return false;
        }
        done = true;
        return true;
    }

    private boolean nextOption() {
        if (options == null) options = ReceiptOptions.copy(result.alternatives());
        if (++option >= options.size()) return false;
        var next = options.get(option);
        if (next.missingExact().isEmpty() || !next.refillCycles().isEmpty()) return true;
        if (!budget.tryReserveSpare(320)) return false;
        memory += 320;
        subject = next;
        keys = subject.missingExact().keySet().iterator();
        sources = new LinkedHashMap<>();
        cyclic = false;
        return true;
    }

    GraphPlan<K> result() { return result; }
    @Override public void close() {
        if (cycleView != null) { cycleView.close(); cycleView = null; }
        sources = null; budget.release(memory); memory = 0;
    }
}
