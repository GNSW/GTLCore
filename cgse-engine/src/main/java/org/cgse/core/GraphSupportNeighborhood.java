// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;

/** Joint exact-count search over supports proposed by different demand views. */
final class GraphSupportNeighborhood<K> implements AutoCloseable {

    private final GraphCompiler<K> sourceCompiler;
    private final K target;
    private final long amount, started;
    private final Map<K, Long> stock, seeds;
    private final Set<K> external;
    private final Set<String> excluded;
    private final boolean preserve, force;
    private final PlanningBudget budget;
    private final Map<String, GraphRecipe<K>> pool = new LinkedHashMap<>();
    private final GraphResidualSources<K> residual;
    private IntegerCountSearch<K> search;
    private PlanChannel<K> owner;
    private PlanChannel.Scope parentScope;
    private boolean exactSearch, proved;
    private GraphPlan<K> result;
    private int searchedSize, proposals;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private long memory, until, expansionUntil;
    private boolean running, expanding, turnDeclined, expandedSupport, retrySearch;
    private boolean closed;

    GraphSupportNeighborhood(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock, Set<K> external,
                             Map<K, Long> seeds, Set<String> excluded, boolean preserve, boolean force, PlanningBudget budget, long started) {
        this.sourceCompiler = compiler;
        this.target = target;
        this.amount = amount;
        this.stock = PlanningInventory.snapshot(stock);
        this.external = Set.copyOf(external);
        this.excluded = Set.copyOf(excluded);
        this.seeds = PlanningInventory.seeds(seeds);
        this.preserve = preserve;
        this.force = force;
        this.budget = budget;
        this.started = started;
        residual = new GraphResidualSources<>(compiler, this.stock, this.external, this.excluded, pool, this::add, budget);
    }

    /** Attach once, before any view can supply a recipe or start a count search. */
    void forward(PlanChannel<K> owner, PlanChannel.Scope scope) {
        Objects.requireNonNull(scope);
        if (!closed && this.owner == owner && parentScope == scope && owner != null) return;
        if (this.owner != null || proposals != 0 || search != null || closed)
            throw new IllegalStateException("Support neighborhood already owned");
        if (owner.latest().requestedAmount() != amount)
            throw new IllegalArgumentException("Support belongs to another quantity");
        this.owner = owner;
        parentScope = scope;
    }

    void offer(GraphCompiler.Compiled<K> graph, GraphPlan<K> candidate) {
        offer(null, graph, candidate);
    }

    void offer(GraphCompiler<K> origin, GraphCompiler.Compiled<K> graph, GraphPlan<K> candidate) {
        if (origin != null && origin != sourceCompiler) throw new IllegalArgumentException("Foreign support compiler");
        if (closed || proved || candidate.feasible() || candidate.missingExact().isEmpty() || pool.size() >= 512) return;
        // Candidate counts identify the actually used support, even when the
        // selected source graph contains thousands of irrelevant recipes.
        var used = candidate.patternTimesExact();
        if (used.isEmpty() || used.size() > 256) {
            budget.note("support_neighborhood", "support_admission; used=" + used.size() + "; positive_only");
            return;
        }
        proposals++;
        for (String id : used.keySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            offerRecipe(origin, graph.recipes().get(id));
        }
        for (K key : candidate.missingExact().keySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            offerRecipe(origin, graph.selected().get(key));
            residual.offer(key);
        }
        // A missing raw input may have no producer. Reopen the outputs of its
        // consumers too: a co-producer can replace several individually cheap
        // routes that compete for the same limited inventory.
        for (String id : used.keySet()) {
            var recipe = graph.recipes().get(id);
            if (recipe != null) for (K key : recipe.executionOutputs().keySet()) residual.offer(key);
        }
    }

    private void offerRecipe(GraphCompiler<K> origin, GraphRecipe<K> recipe) {
        // Stock views borrow from this exact compiler. A detached compiled
        // graph must establish the same ownership before publishing a plan.
        if (origin == null && owner != null && recipe != null && !pool.containsKey(recipe.id())) {
            for (var source : sourceCompiler.producers(recipe.executionOutputs().keySet().iterator().next())) {
                budget.compilationCheck();
                if (source == recipe) {
                    add(recipe);
                    return;
                }
            }
            return;
        }
        add(recipe);
    }

    private boolean add(GraphRecipe<K> recipe) {
        if (recipe == null || pool.containsKey(recipe.id()) || pool.size() >= 512) return false;
        long bytes = 256L + 96L * (recipe.inputs().size() + (long) recipe.outputs().size());
        if (bytes > (4L << 20) - memory || !budget.tryReserve(bytes)) return false;
        memory += bytes;
        pool.put(recipe.id(), recipe);
        return true;
    }

    boolean beginTurn(long allowance) {
        if (closed || proved) return false;
        turnDeclined = allowance < 32768;
        boolean frontier = pool.size() < 512 && residual.pending();
        if (allowance < 32768 || proposals < 1 || pool.size() < 1 || running || result != null) return false;
        if ((pool.size() < 2 || proposals < 2 && !expandedSupport) && !frontier) return false;
        if (search != null && pool.size() >= searchedSize + Math.max(8, searchedSize / 4)) {
            releaseSearch();
        }
        if (search == null && pool.size() == searchedSize && !frontier && !retrySearch) return false;
        until = work() + allowance;
        expanding = search == null && frontier && !retrySearch;
        if (expanding) {
            residual.begin(Math.min(32, 512 - pool.size()));
            expansionUntil = work() + Math.min(65536, allowance / 2);
        }
        running = true;
        return true;
    }

    void rejectCandidate() {
        // The local count search already validates its witness. If the outer
        // validator cannot accept it, retain the support pool, not a stale
        // result to emit again. A larger support may start a fresh local turn.
        result = null;
    }

    boolean step() {
        try (var costs = budget.trace(PlanningCostTrace.Origin.SUPPORT_NEIGHBORHOOD, PlanningCostTrace.Stage.SEARCH)) {
            return stepMeasured();
        }
    }

    private boolean stepMeasured() {
        String previousFailure = budget.failureDetail();
        try (var visit = service.enter(budget)) {
            if (!running) return true;
            if (work() >= until) {
                if (finishProof()) return true;
                if (verifiedWitness() != null) finishWitness();
                running = false;
                return true;
            }
            if (expanding) {
                if (work() < expansionUntil && !residual.step()) return false;
                expanding = false;
                expandedSupport |= residual.added() > 0;
                budget.note("support_neighborhood", "residual_admission; added=" + residual.added() +
                        "; scanned=" + residual.scanned() + "; recipes=" + pool.size() + "; pending=" + residual.pending());
                // An empty scan is not a new support. Preserve the old cheap
                // path for a single recipe or a single unchanged proposal.
                if (pool.size() < 2 || proposals < 2 && !expandedSupport) { running = false; return true; }
                if (pool.size() == searchedSize) { running = false; return true; }
            }
            if (search == null) {
                retrySearch = false;
                searchedSize = pool.size();
                var recipes = List.copyOf(pool.values());
                for (var recipe : recipes) {
                    budget.operation(PlanningBudget.Operation.SCAN, 1);
                    for (K ignored : recipe.executionOutputs().keySet()) budget.operation(PlanningBudget.Operation.SCAN, 1);
                }
                // This compiler owns its arithmetic cuts and continuations.
                // The scope is frozen for this child even if offers later grow the pool.
                var compiler = new GraphCompiler<>(recipes, sourceCompiler.mode(), sourceCompiler.verificationCatalog());
                boolean exact = owner != null && coversOrder(compiler);
                search = new IntegerCountSearch<>(compiler, target, amount, stock, seeds, external, excluded,
                        preserve, force, budget, started);
                if (!search.admitted() && residual.releaseRankings() > 0) {
                    releaseSearch();
                    retrySearch = true;
                    budget.note("support_neighborhood", "declined_model_retry_without_rankings; recipes=" + pool.size());
                    return false;
                }
                if (owner != null && search.admitted()) {
                    search.forward(owner, exact ? PlanChannel.Scope.EXACT : PlanChannel.Scope.DELIVERY_ONLY);
                    exactSearch = exact;
                }
                search.scout(Math.max(1, until - work()));
                budget.note("support_neighborhood", "start; recipes=" + searchedSize + "; proposals=" + proposals);
            } else if (search.paused()) search.resume();
            boolean done = search.step();
            if (finishProof()) return true;
            if (!done) return false;
            result = search.result();
            if (!search.paused() || result != null) releaseSearch();
            running = false;
            budget.note("support_neighborhood", "handoff; witness=" + (result != null) + "; retained=" + (search != null));
            return true;
        } catch (PlanningBudget.Exhausted failure) {
            if (failure.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw failure;
            if (finishProof()) {
                budget.failureDetail(previousFailure);
                return true;
            }
            if (verifiedWitness() != null) {
                finishWitness();
                running = false;
                budget.failureDetail(previousFailure);
                return true;
            }
            releaseSearch();
            retrySearch = residual.releaseRankings() > 0;
            if (retrySearch) {
                // Retry the SAME admitted support before allocating any new
                // ranking window. Its previous work still consumes the request
                // and local quotas, including a handoff at the next step.
                budget.failureDetail(previousFailure);
                budget.note("support_neighborhood", "workspace_retry_without_rankings; recipes=" + pool.size());
                return false;
            }
            running = false;
            budget.failureDetail(previousFailure);
            budget.note("support_neighborhood", "workspace_declined; full_catalog_retained");
            return true;
        }
    }

    long work() { return service.search(); }

    private boolean coversOrder(GraphCompiler<K> local) {
        if (parentScope != PlanChannel.Scope.EXACT || sourceCompiler.mode() != GraphMode.FULL ||
                !excluded.isEmpty() || sourceCompiler.catalog() != sourceCompiler.verificationCatalog()) return false;
        // Both indexes contain only the original recipe objects. A subset
        // with equal producer counts at every reachable key is complete.
        // Check a conservative superset of countClosure's backward edges.
        if (!sameSources(local, target)) return false;
        for (K key : seeds.keySet()) if (!sameSources(local, key)) return false;
        for (var recipe : local.catalog())
            for (K key : recipe.inputs().keySet()) if (!sameSources(local, key)) return false;
        return true;
    }

    private boolean sameSources(GraphCompiler<K> local, K key) {
        budget.compilationCheck();
        return sourceCompiler.producers(key).size() == local.producers(key).size();
    }

    boolean confirmedInfeasible() {
        return proved || exactSearch && search != null && search.confirmedInfeasible();
    }

    private boolean finishProof() {
        if (!confirmedInfeasible()) return false;
        proved = true;
        releaseSearch();
        running = false;
        return true;
    }

    GraphPlan<K> result() {
        return result;
    }

    // The nested count engine returns only replayed positive witnesses.
    GraphPlan<K> verifiedWitness() {
        var plan = search == null ? result : search.confirmedPlan();
        return plan != null && plan.feasible() ? plan : null;
    }

    private void finishWitness() {
        result = verifiedWitness();
        releaseSearch();
    }

    private IntegerCountSearch<K> detachSearch() {
        var previous = search;
        search = null;
        exactSearch = false;
        return previous;
    }

    private void releaseSearch() {
        var previous = detachSearch();
        if (previous != null) previous.close();
    }

    IntegerCountSearch<K> takeFullSearch(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                                         Map<K, Long> seeds, Set<K> external, Set<String> excluded,
                                         boolean preserve, boolean force, PlanningBudget budget, long started,
                                         OrderProofs<K> proofs) {
        if (closed || proved || running || result != null || search == null ||
                owner != null && (sourceCompiler != compiler || !this.excluded.equals(excluded)) ||
                search.joinFullSearch(compiler, target, amount, stock, seeds, external, excluded,
                        preserve, force, budget, started, proofs) != IntegerCountSearch.Handoff.TRANSFERRED) return null;
        var result = detachSearch();
        close();
        return result;
    }

    boolean retained() {
        // A catalog cursor is not runnable work when the caller cannot grant
        // even the admission slice. Let the original planner use that budget;
        // repeatedly parking this optional view would otherwise starve it.
        return !closed && !proved && !turnDeclined && (search != null || retrySearch || pool.size() < 512 && residual.pending());
    }

    @Override
    public void close() {
        closed = true;
        releaseSearch();
        residual.close();
        pool.clear();
        budget.release(memory);
        memory = 0;
        running = false;
        retrySearch = false;
    }
}
