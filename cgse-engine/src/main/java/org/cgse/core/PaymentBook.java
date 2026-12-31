// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;
import java.util.function.Predicate;

/**
 * One archive for the original domain and all of its priced projections.
 * It owns no search. Imported words enter individually, after inventory,
 * binding, startup and delivery checks against the same request. Ranking is
 * interruptible and cannot withdraw a completed physical receipt.
 */
final class PaymentBook<K> implements AutoCloseable, PlanningBudget.Reclaimable {
    private final GraphPlan<K> request;
    private final PlanningBudget budget;
    private final RefillWitnessCheck<K> check;
    private final RefillPreviewSelection.Reference<K> reference;
    private final boolean force;
    private final ReceiptOptions.Storage storage;
    private GraphPlan<K> current, accepted, candidate, bundle, receipt;
    private RefillPreviewSelection<K> ranking;
    private RefillFrontier.Relation price;
    private RefillFrontier<K> merge;
    private boolean verify, addedChoice;
    private int option;

    PaymentBook(GraphCompiler<K> compiler, GraphPlan<K> request, Map<K, Long> stock,
                Set<K> external, Map<K, Long> mandatory, Set<String> excluded,
                boolean force, Predicate<K> produces, PlanningBudget budget) {
        this.request = request;
        reference = new RefillPreviewSelection.Reference<>(compiler, produces, stock, mandatory,
                request.missingExact(), budget);
        this.force = force;
        this.budget = budget;
        storage = new ReceiptOptions.Storage(budget);
        check = new RefillWitnessCheck<>(compiler, stock, external, mandatory, excluded, force, budget);
    }

    /** Trusted offers were assembled and replayed for this exact request.
     * A replay stamp alone does not allow import across domains. */
    void offer(GraphPlan<K> plan, boolean trusted) {
        if (busy()) throw new IllegalStateException("Pending receipt");
        receipt = null;
        addedChoice = false;
        if (plan == null || plan == current || complete()) return;
        bundle = plan;
        option = -1;
        verify = !trusted;
        next();
    }

    // Reuse the entire immutable archive already verified by the owner
    // in this request. A rebase must go through offer and recheck.
    void restore() {
        if (current != null || busy()) throw new IllegalStateException("Archive already open");
        current = request;
    }

    private void next() {
        candidate = null;
        while (option < bundle.alternatives().size() && !complete()) {
            var item = option < 0 ? bundle : bundle.alternatives().get(option);
            if (!verify && PlanRetention.sameWitness(current, item))
                current = PlanRetention.join(current, item);
            if (item.amount() == request.amount() && request.target().equals(item.target())
                    && item.preserveSeeds() == request.preserveSeeds() && PlanRetention.usable(item)
                    && !PlanRetention.sameWitness(current, item)) {
                candidate = RefillFrontier.flat(item);
                if (verify) check.compareOpening(current == null ? null : RefillFrontier.flat(current));
                else commit(false);
                return;
            }
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            option++;
        }
        bundle = null;
    }

    boolean busy() { return bundle != null; }
    // Prefix owners live through this review. The fold stays charged
    // to its producer and is not transferable to any other attempt.
    void borrow(CountPrefix<K> prefix) {
        if (candidate == null || prefix == null) return;
        var summary = prefix.summaryOf(candidate);
        if (summary != null)
            check.fromAssembly(candidate, new PlanVerification.Fold<>(candidate.steps(), candidate.recipes(), summary, 0));
    }

    void borrow(RefillProducerOrder<K> order) { check.borrow(order); }
    void borrow(CountReordering<K> order) {
        if (candidate != null && candidate == order.offered()) order.share(check);
    }
    void borrow(AllocationSearch.Candidate<K> assembly) {
        if (candidate != null && candidate == assembly.plan) check.fromAssembly(assembly);
    }
    void ranked(RefillProducerOrder<K> order) { reference.ranked(order); }
    GraphPlan<K> receipt() { return receipt; }
    // Admission is an event, not an instruction to re-expand the archive.
    boolean addedChoice() { return addedChoice; }
    boolean complete() { return current != null && current.feasible(); }
    GraphPlan<K> result() { return accepted != null ? accepted : current; }

    @Override public void trim(long request, PlanningBudget.Pressure level) {
        // Neither a running comparison nor a provisional commit may lose
        // its input. Reprice only refers to the flat leader.
        if (level != PlanningBudget.Pressure.CACHE && merge == null && ranking == null && accepted == null)
            current = storage.reclaim(current, request);
    }

    private void commit(boolean checked) {
        // A successful replay proves a conditional payment only.
        // New assemblies do not get to enlarge the request proof domain.
        if (request.conditionalPreview() && !candidate.feasible() &&
                (!candidate.conditionalPreview() || candidate.seedOptimality() != null))
            candidate = candidate.reported(GraphPlan.Result.INCOMPLETE_MODEL,
                    candidate.searchNodes(), candidate.planningNanos());
        if (option < 0) receipt = candidate;
        if (current == null || candidate.feasible()) {
            if (option < 0) addedChoice = true;
            current = candidate;
            candidate = null;
            return;
        }
        price = checked ? check.relation(current, candidate) : null;
        if (price != null && price.dominated()) {
            candidate = null;
            return;
        }
        boolean promote = price != null && price.improvesMissing();
        accepted = price != null ? price.provisional(current, candidate, promote, budget)
                : RefillPublication.interrupted(current, candidate, budget);
        // Equal bills can still differ in their productive support. Only
        // strict dominance makes a comparison of representatives redundant.
        if (!promote && (price == null || price.leftBetter() == price.rightBetter())) {
            ranking = new RefillPreviewSelection<>(current, candidate, budget, reference);
        } else sweep(promote);
    }

    private void sweep(boolean promote) {
        merge = RefillFrontier.trade(current, candidate, promote, budget);
        merge.priced(price);
    }

    void step() {
        if (merge != null) {
            if (!merge.step()) return;
            if (option < 0) addedChoice = merge.result() != current;
            current = storage.retain(current, merge.result());
            accepted = null; candidate = null; merge = null;
        } else if (ranking != null) {
            if (!ranking.step()) return;
            boolean promote = ranking.result() == candidate;
            sweep(promote);
            if (promote && accepted != current) accepted = price != null
                    ? price.provisional(current, candidate, true, budget)
                    : RefillPublication.combine(candidate, current, budget);
            ranking = null;
            return;
        } else if (candidate != null) {
            try {
                if (!(bundle == request ? check.importWord(candidate) : check.reprice(candidate))) return;
            } catch (PlanningBudget.Exhausted stop) {
                // An interrupted import has no authority over the prefix.
                // A new memory grant can retry only this outstanding word.
                if (bundle == request && stop.limit() == PlanningBudget.Limit.MEMORY_LIMIT) {
                    check.reset();
                    check.compareOpening(current == null ? null : RefillFrontier.flat(current));
                }
                throw stop;
            }
            if (check.accepted() && (!force || current == null || !current.netProductionVerified()
                    || check.netProduction(candidate))) {
                if (check.netProduction(candidate)) candidate.markNetProductionVerified();
                candidate = check.priced();
                commit(true);
            }
            check.reset();
            if (merge != null || ranking != null) return;
        }
        option++;
        next();
    }

    @Override public void close() {
        check.reset();
        storage.close();
    }
}
