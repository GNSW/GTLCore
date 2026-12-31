// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Sparse deficit propagation proposes counts; only a checked execution is returned.
 * A failed producer choice, open cycle or local limit is never an infeasibility proof. */
final class CountDemandSearch<K> implements AutoCloseable {
    private record Incidence(int row, BigInteger coefficient) {}

    private final GraphCompiler<K> compiler;
    private final K target;
    private final long amount, started;
    private long allowance;
    private final Map<K, Long> stock, seeds;
    private final Set<K> external;
    private final Set<String> excluded;
    private final boolean preserve, force;
    private final PlanningBudget budget;
    private final Map<String, GraphRecipe<K>> recipes = new LinkedHashMap<>();
    private final List<List<Incidence>> columns = new ArrayList<>();
    private final List<int[]> producers = new ArrayList<>();
    private final ArrayDeque<Integer> pending = new ArrayDeque<>();
    private final BitSet queued = new BitSet();
    private RecipeCountModel<K> model;
    private BigInteger[] counts, deficits;
    private CountSchedule<K> schedule;
    private AllocationSearch.Candidate<K> candidate;
    private CountDemandAllocation allocation;
    private Set<K> physicalSupply;
    private CountDemandTrim trimming;
    private CountSplitRepair<K> split;
    private boolean triedSplit;
    private BigInteger[] untrimmed;
    private CountBounds exactLower;
    private boolean validatingLower, tryingLower;
    private int lowerRow;
    private Iterator<Map.Entry<Integer, BigInteger>> lowerTerms;
    private BigInteger lowerTotal;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private long lowerStarted, lowerAllowance;
    private CountRefinedProjection<K> projection;
    private CountReverseSchedule<K> reverse;
    private CountScheduleTopology<K> topology;
    private boolean structuredSchedule;
    private boolean projectedCounts, reverseTried, structuralOnly, projectionPending;
    private boolean refinementTried, rejectInitial, scheduledCounts;
    private GraphPlan<K> result;
    private long work, attemptStarted, memory;
    private int attempt, phase;
    private boolean done;
    private Map<K, Long> startupSeeds;
    private final Map<K, BigInteger> oldStartupGoals = new LinkedHashMap<>();
    private final Map<Integer, ExactLinearProgram.Constraint> oldStartupRows = new LinkedHashMap<>();
    private long startupMemory;
    private CountDemandAllocation startupAllocation;
    private CountDemandProjection startupRepair;
    private CountRefinedProjection<K> startupProjection;
    private BigInteger[] startupCounts;
    private boolean startupStructured, startupProjected, startupReverse;
    private boolean startupProjectionPending, startupRefinementTried, startupRejectInitial;

    CountDemandSearch(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
            Set<K> external, Map<K, Long> seeds, Set<String> excluded, boolean preserve, boolean force,
            PlanningBudget budget, long started) {
        this.compiler = compiler; this.target = target; this.amount = amount; this.stock = stock;
        this.external = external; this.seeds = seeds; this.excluded = excluded;
        this.preserve = preserve; this.force = force; this.budget = budget; this.started = started;
        allowance = Math.min(2_000_000, budget.remainingWork() / 8);
    }

    /** A separately bounded terminal-boundary proposal, without repeating the
     * ordinary source portfolio. The caller retains its verified incumbent. */
    CountDemandSearch<K> structuralOnly(long maximumWork) {
        if (phase != 0) throw new IllegalStateException("Search already started");
        structuralOnly = true;
        allowance = Math.max(0, Math.min(maximumWork, budget.remainingWork()));
        return this;
    }

    /** Here the only extra external ports are pure imports. Keep the real
     * catalog and the original physical debits throughout scheduling. */
    CountDemandSearch<K> terminalBoundary(Set<K> physicalSupply, long maximumWork) {
        structuralOnly(maximumWork);
        this.physicalSupply = Objects.requireNonNull(physicalSupply);
        return this;
    }

    boolean step() { return advanceProposal(false); }

    boolean advanceProposal(boolean settleWord) {
        if (done) return true;
        String previous = budget.failureDetail();
        try (var turn = service.enter(budget)) {
            budget.checkpoint();
            // A terminal promotion can have a smaller turn than its caller.
            // Complete only this physical word. Do not retry, rescale or repair.
            if (work >= allowance && (!settleWord || candidate == null)) return finish();
            if (phase == 0) {
                if (!prepare()) return finish();
                if (structuralOnly) { phase = 1; return beginExactLower(); }
                reset(); phase = 1;
                return false;
            }
            if (split != null) {
                if (!split.step()) return false;
                boolean proposed = split.solved();
                split.close(); split = null;
                budget.note("count_demand_split", "found=" + proposed);
                if (!proposed) { counts = null; return beginProjection(); }
                lowerRow = 0; lowerTerms = null; validatingLower = true;
                // Use the original time account, and recheck all projected
                // rows from the beginning before building a firing word.
                lowerStarted = service.work();
                lowerAllowance = allowance - lowerStarted;
                return false;
            }
            if (exactLower != null || validatingLower) return stepExactLower();
            if (candidate != null) {
                if (!candidate.step()) return false;
                if (candidate.plan != null && (candidate.plan.feasible() || physicalSupply != null)) {
                    result = candidate.plan;
                    return finish();
                }
                if (work >= allowance) return finish();
                if (!tryingLower && completeStartup()) return false;
                return nextAttempt();
            }
            if (startupRepair != null) {
                if (!startupRepair.step()) return false;
                var adjusted = startupRepair.result();
                startupRepair.close();
                startupRepair = null;
                if (adjusted == null) return nextAttempt();
                counts = adjusted;
                scheduleVerifiedCounts();
                return false;
            }
            if (trimming != null) {
                if (!trimming.step()) return false;
                var reduced = trimming.result();
                if (reduced != counts) {
                    untrimmed = counts;
                    counts = reduced;
                }
                trimming.close(); trimming = null;
                if (existingBill != null && !canSave()) return finish();
                scheduleVerifiedCounts();
                return false;
            }
            if (projection != null && projectionPending) {
                if (!projection.step()) return false;
                if (rejectInitial) {
                    rejectInitial = false;
                    // This is the same vector whose original execution orders
                    // already failed. Start evidence separation, not a repeat
                    // of the original scheduling pass.
                    if (projection.reject()) return false;
                    projection.close(); projection = null;
                    projectionPending = false;
                    return nextAttempt();
                }
                projectionPending = false;
                BigInteger[] proposed = projection.result();
                if (proposed == null) {
                    projection.close(); projection = null;
                    return structuralOnly ? finish() : nextAttempt();
                }
                counts = proposed;
                projectedCounts |= projection.refined();
                if (physicalSupply != null) {
                    long remaining = Math.max(0, allowance - service.work());
                    trimming = new CountDemandTrim(model.constraints, counts, budget, remaining / 4);
                } else scheduleVerifiedCounts();
                return false;
            }
            if (reverse != null) {
                if (!reverse.step()) return false;
                var fold = reverse.fold();
                reverse.close(); reverse = null;
                if (fold == null) return nextAttempt();
                candidate = assemble(fold.word()).fromSchedule(fold);
                return false;
            }
            if (schedule != null) {
                if (!schedule.step()) return false;
                if (schedule.witness() == null) return nextAttempt();
                candidate = assemble(schedule.witness());
                return false;
            }
            if (topology != null) {
                if (!topology.step()) return false;
                structuredSchedule = topology.available();
                if (physicalSupply != null && structuredSchedule && topology.largestGroup() > 1 &&
                        projection != null && (counts == projection.result() || untrimmed == projection.result()) &&
                        projection.refineClosed(topology, counts)) {
                    topology.close(); topology = null;
                    structuredSchedule = false;
                    untrimmed = null;
                    projectionPending = true;
                    return false;
                }
                schedule = structuredSchedule ? CountSchedule.componentOrdered(model, counts, topology, budget) :
                        new CountSchedule<>(model, counts, budget, true);
                topology.close();
                topology = null;
                return false;
            }
            if (allocation != null) {
                if (!allocation.step()) return false;
                counts = allocation.result();
                if (counts == null) return finish();
                scheduleCounts();
                return false;
            }
            // Reserve half the shared scout quota for reversible allocation.
            // Two stalled feedback closures must not consume that strategy's
            // entire turn. Completed counts still reach physical verification.
            // Existing source search tries the preferred order, so scout its
            // opposite first; unused propagation quota remains available later.
            if (work - attemptStarted >= allowance / 4) return nextAttempt();
            for (int visit = 0; visit < 32; visit++) {
                budget.check();
                if (pending.isEmpty()) {
                    scheduleCounts();
                    return false;
                }
                int row = pending.removeFirst(); queued.clear(row);
                if (deficits[row].signum() <= 0) continue;
                int[] choices = producers.get(row);
                if (choices.length == 0) return nextAttempt();
                int recipe = choices[attempt == 0 ? choices.length - 1 : 0];
                BigInteger gain = model.constraints.get(row).terms().get(recipe).negate();
                BigInteger runs = CheckedAmounts.ceilDiv(deficits[row], gain);
                BigInteger next = counts[recipe].add(runs);
                // This bounds optional workspace, not the supported request amount.
                if (next.bitLength() > 1024) return nextAttempt();
                counts[recipe] = next;
                for (var incidence : columns.get(recipe)) {
                    budget.charge(1 + (runs.bitLength() + incidence.coefficient.bitLength()) / 64);
                    int id = incidence.row;
                    deficits[id] = deficits[id].add(incidence.coefficient.multiply(runs));
                    if (deficits[id].bitLength() > 2048) return nextAttempt();
                    if (deficits[id].signum() > 0 && !queued.get(id)) { queued.set(id); pending.addLast(id); }
                }
            }
            return false;
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
            if (exactLower != null || validatingLower) {
                if (exactLower != null) exactLower.close(); exactLower = null;
                validatingLower = false; lowerTerms = null; counts = null;
                budget.failureDetail(previous);
                budget.note("count_demand_lower", "memory_declined; resume_original_projection");
                return beginProjection();
            }
            close(); budget.failureDetail(previous);
            return finish();
        } finally { work = service.work(); }
    }

    private AllocationSearch.Candidate<K> assemble(PlanStep word) {
        return new AllocationSearch.Candidate<>(word, recipes, target, amount, stock, activeSeeds(),
                physicalSupply == null ? external : physicalSupply, preserve, force, physicalSupply != null,
                budget, started, compiler.mode()).countContract(compiler, excluded, seeds, external);
    }

    AllocationSearch.Candidate<K> assembly() { return candidate; }

    private String omittedConversion;
    private int omittedColumn = -1;

    /** Restrict this count proposal only. Seed recovery and the final
     * physical check both keep the original recipe domain. */
    void avoidConversion(GraphRecipe<K> conversion) {
        if (phase != 0 || physicalSupply == null || !excluded.isEmpty() || omittedConversion != null)
            throw new IllegalStateException("Expected a fresh terminal proposal");
        omittedConversion = conversion.id();
    }

    private boolean prepare() {
        if (allowance < 32768) return false;
        model = parent != null ? parent.terminalView(external) :
                RecipeCountModel.create(compiler, target, amount, stock, seeds, external, excluded, force, budget);
        if (model == null) return false;
        long terms = 0;
        for (var row : model.constraints) {
            budget.check(); terms += row.terms().size();
            if (row.upper().bitLength() > 1024) return false;
        }
        // Includes 1024-bit counts, 2048-bit deficits, incidence and producer indexes.
        long bytes = 4096L + (structuralOnly ? 0 : 640L * terms) + 512L * (model.recipes.size() + model.constraints.size());
        if (!budget.tryReserve(bytes)) return false;
        memory = bytes;
        var ids = new HashMap<String, Integer>();
        for (int i = 0; i < model.recipes.size(); i++) {
            budget.check(); var recipe = model.recipes.get(i);
            recipes.put(recipe.id(), recipe);
            if (recipe.id().equals(omittedConversion) && !omitColumn(i)) return false;
            if (!structuralOnly) { ids.put(recipe.id(), i); columns.add(new ArrayList<>()); }
        }
        if (structuralOnly) return true;
        for (int i = 0; i < model.constraints.size(); i++) {
            var row = model.constraints.get(i); var choices = new LinkedHashSet<Integer>();
            if (i < model.rowKeys.size()) for (var recipe : compiler.producers(model.rowKeys.get(i))) {
                budget.check(); Integer id = ids.get(recipe.id());
                if (id != null && row.terms().getOrDefault(id, BigInteger.ZERO).signum() < 0) choices.add(id);
            }
            for (var term : row.terms().entrySet()) {
                budget.check(); columns.get(term.getKey()).add(new Incidence(i, term.getValue()));
                // Also handles gross-production rows with no material key.
                if (term.getValue().signum() < 0) choices.add(term.getKey());
            }
            producers.add(choices.stream().mapToInt(Integer::intValue).toArray());
        }
        counts = new BigInteger[model.recipes.size()]; deficits = new BigInteger[model.constraints.size()];
        return true;
    }

    // Substitute zero in the terminal view's private row list. Indices
    // stay stable and untouched rows remain shared. A separate bound row
    // would push a full-width projection over its normal admission limit.
    private boolean omitColumn(int column) {
        model.rowTemplates = null;
        model.recoveryTemplates = null;
        omittedColumn = column;
        for (int index = 0; index < model.constraints.size(); index++) {
            budget.check();
            var source = model.constraints.get(index);
            if (!source.terms().containsKey(column)) continue;
            long bytes = CountRefinedProjection.projectedBytes(source);
            if (!budget.tryReserveSpare(bytes)) return false;
            memory += bytes;
            model.constraints.set(index, CountRefinedProjection.atZero(source, column, budget));
        }
        return true;
    }

    private void reset() {
        scheduledCounts = false; refinementTried = false;
        pending.clear(); queued.clear(); Arrays.fill(counts, BigInteger.ZERO);
        for (int i = 0; i < deficits.length; i++) {
            budget.check(); deficits[i] = model.constraints.get(i).upper().negate();
            if (deficits[i].signum() > 0) { queued.set(i); pending.addLast(i); }
        }
        attemptStarted = work;
    }

    private boolean nextAttempt() {
        if (candidate != null) candidate.close(); candidate = null;
        if (schedule != null) schedule.close(); schedule = null;
        // The retained untrimmed alternative belongs to the original goals.
        restoreStartup();
        if (untrimmed != null) {
            // A tight balance often loses forward ordering slack. Try the
            // final marking first, then restore the original counts before
            // separating any failed projection or learning a startup guard.
            if (!reverseTried) {
                reverseTried = true;
                reverse = new CountReverseSchedule<>(model, counts, budget, (allowance - work) / 2);
            } else {
                counts = untrimmed; untrimmed = null;
                scheduleVerifiedCounts();
            }
            return false;
        }
        if (tryingLower) {
            tryingLower = false;
            budget.note("count_demand_lower", "physical_candidate_rejected; resume_original_projection");
            return beginProjection();
        }
        if (projectedCounts && !reverseTried) {
            reverseTried = true;
            reverse = new CountReverseSchedule<>(model, counts, budget, Math.min(1_048_576, allowance - work));
            return false;
        }
        if (structuredSchedule) {
            structuredSchedule = false;
            schedule = new CountSchedule<>(model, counts, budget, true);
            return false;
        }
        if (projection != null && projection.reject()) {
            projectionPending = true; reverseTried = false;
            return false;
        }
        if (projection != null) projection.close(); projection = null;
        if (!refinementTried && scheduledCounts && allowance - work >= 32768) {
            refinementTried = true; rejectInitial = true; projectionPending = true;
            projection = new CountRefinedProjection<>(model, budget,
                    Math.max(0, allowance - work) * 3 / 4, 128, false, counts).omit(omittedColumn);
            return false;
        }
        if (projectedCounts) {
            projectedCounts = false;
            // A refined candidate may have originated in this reversible
            // allocator. Its untried original frontier still owns the next
            // turn; replacing it would both lose choices and leak its lease.
            if (allocation != null) return allocation.reject() ? false : finish();
            return structuralOnly ? finish() : beginAllocation();
        }
        if (allocation != null) return allocation.reject() ? false : finish();
        if (++attempt == 2) {
            return beginAllocation();
        }
        reset(); return false;
    }

    private Map<K, Long> activeSeeds() { return startupSeeds == null ? seeds : startupSeeds; }

    /** A discovered startup loan belongs to this word, not to all source
     * choices. Tighten only this local proposal and continue its exact count
     * propagation; a failed repair restores the original model and portfolio. */
    private boolean completeStartup() {
        if (compiler.mode() != GraphMode.FULL || startupSeeds != null || candidate.startupLoans.isEmpty() ||
                (structuralOnly && (physicalSupply == null || existingBill != null)) || allowance - work < 32768)
            return false;
        long bytes = 256L + 16L * counts.length + 192L * (seeds.size() + candidate.startupLoans.size());
        if (structuralOnly ? !budget.tryReserveSpare(bytes) : !budget.tryReserve(bytes)) return false;
        startupMemory = bytes;
        startupSeeds = new LinkedHashMap<>(seeds);
        for (var loan : candidate.startupLoans.entrySet()) {
            budget.check();
            int row = -1;
            for (int i = 0; i < model.rowKeys.size(); i++) {
                budget.check(); if (model.rowKeys.get(i).equals(loan.getKey())) { row = i; break; }
            }
            if (row < 0) { restoreStartup(); return false; }
            long value = Math.max(startupSeeds.getOrDefault(loan.getKey(), 0L), loan.getValue());
            BigInteger goal = BigInteger.valueOf(value);
            if (target.equals(loan.getKey())) goal = goal.add(BigInteger.valueOf(amount));
            BigInteger previous = model.goal(loan.getKey());
            if (goal.compareTo(previous) <= 0) continue;
            startupSeeds.put(loan.getKey(), value);
            oldStartupGoals.put(loan.getKey(), model.goals.get(loan.getKey()));
            model.goals.put(loan.getKey(), goal);
            var original = model.constraints.get(row);
            oldStartupRows.put(row, original);
            model.constraints.set(row, new ExactLinearProgram.Constraint(original.terms(),
                    original.upper().subtract(goal.subtract(previous))));
        }
        if (oldStartupRows.isEmpty()) { restoreStartup(); return false; }
        // Keep the original refiner and its untried alternatives separate
        // from these temporary startup goals, just like the allocator below.
        startupProjection = projection; projection = null;
        startupProjectionPending = projectionPending;
        startupRefinementTried = refinementTried; startupRejectInitial = rejectInitial;
        projectionPending = refinementTried = rejectInitial = false;
        candidate.close(); candidate = null;
        if (schedule != null) { schedule.close(); schedule = null; }
        startupAllocation = allocation; allocation = null;
        startupCounts = counts;
        startupStructured = structuredSchedule; startupProjected = projectedCounts; startupReverse = reverseTried;
        structuredSchedule = projectedCounts = reverseTried = false;
        if (structuralOnly) {
            // A terminal proposal has no incidence allocator. Increase the
            // checked point under its own goals, never weaken physical debits.
            startupRepair = new CountDemandProjection(counts.length, model.constraints, budget,
                    (allowance - work) / 8).repairFrom(counts);
            budget.note("count_startup", "terminal_counts; loans=" + oldStartupRows.size());
            return true;
        }
        counts = counts.clone();
        pending.clear(); queued.clear();
        for (int i = 0; i < model.constraints.size(); i++) {
            var row = model.constraints.get(i);
            BigInteger deficit = row.upper().negate();
            for (var term : row.terms().entrySet()) {
                budget.check(); deficit = deficit.add(term.getValue().multiply(counts[term.getKey()]));
            }
            deficits[i] = deficit;
            if (deficit.signum() > 0) { pending.addLast(i); queued.set(i); }
        }
        attemptStarted = work;
        budget.note("count_startup", "complete_existing_counts; loans=" + oldStartupRows.size());
        return true;
    }

    private void restoreStartup() {
        if (startupSeeds == null) return;
        if (startupRepair != null) startupRepair.close();
        startupRepair = null;
        oldStartupRows.forEach((row, constraint) -> model.constraints.set(row, constraint));
        oldStartupGoals.forEach((key, goal) -> {
            if (goal == null) model.goals.remove(key); else model.goals.put(key, goal);
        });
        if (startupCounts != null) {
            if (projection != null) projection.close();
            projection = startupProjection; startupProjection = null;
            projectionPending = startupProjectionPending;
            refinementTried = startupRefinementTried; rejectInitial = startupRejectInitial;
            counts = startupCounts; startupCounts = null;
            allocation = startupAllocation; startupAllocation = null;
            structuredSchedule = startupStructured; projectedCounts = startupProjected; reverseTried = startupReverse;
        }
        startupSeeds = null; oldStartupRows.clear(); oldStartupGoals.clear();
        budget.release(startupMemory); startupMemory = 0;
    }

    /** Exact bounds are already integer candidates. Prefer a fully checked
     * lower vector before passing huge quantities through double proposals.
     * A material balance is not an execution: rejection resumes the unchanged
     * numerical projection, with only this attempt's real work spent. */
    private boolean beginExactLower() {
        if (allowance - work < 33792) return beginProjection();
        lowerStarted = service.work();
        lowerAllowance = Math.min(8192, (allowance - work - 32768) / 4);
        validatingLower = true; // Also covers a constructor refused before assignment.
        exactLower = CountBounds.propagationOnly(model.recipes.size(), model.constraints, budget);
        return false;
    }

    private boolean stepExactLower() {
        if (exactLower != null) {
            if (service.work() - lowerStarted < lowerAllowance && !exactLower.step()) return false;
            boolean blocked = exactLower.blocked();
            counts = blocked ? null : exactLower.lowerBounds();
            exactLower.close(); exactLower = null;
            if (counts == null) return beginProjection();
            lowerRow = 0; lowerTerms = null; validatingLower = true;
        }
        // Validate original rows even if optional propagation stopped early.
        for (int visited = 0; visited < 32; visited++) {
            if (service.work() - lowerStarted >= lowerAllowance) {
                validatingLower = false; lowerTerms = null; counts = null;
                return beginProjection();
            }
            budget.check();
            if (lowerRow == model.constraints.size()) {
                validatingLower = false; tryingLower = true;
                budget.note("count_demand_lower", "original_rows_verified; physical_check_pending");
                scheduleCheckedCounts();
                return false;
            }
            var row = model.constraints.get(lowerRow);
            if (lowerTerms == null) {
                lowerTerms = row.terms().entrySet().iterator();
                lowerTotal = BigInteger.ZERO;
            }
            if (lowerTerms.hasNext()) {
                var term = lowerTerms.next();
                lowerTotal = lowerTotal.add(term.getValue().multiply(counts[term.getKey()]));
            } else {
                if (lowerTotal.compareTo(row.upper()) > 0) {
                    validatingLower = false; lowerTerms = null;
                    if (parent != null && !triedSplit && !keepCorner && existingBill == null) {
                        triedSplit = true;
                        split = CountSplitRepair.propose(parent, model, external, counts, budget);
                        if (split != null) return false;
                    }
                    counts = null;
                    budget.note("count_demand_lower", "original_rows_not_satisfied; resume_original_projection");
                    return beginProjection();
                }
                lowerRow++; lowerTerms = null;
            }
        }
        return false;
    }

    private RecipeCountModel<K> parent;
    private boolean keepCorner;

    void borrow(RecipeCountModel<K> proof) { parent = proof; }

    void keepCorner() { keepCorner = true; }

    private Map<K, BigInteger> existingBill;

    boolean compareFloor(Map<K, BigInteger> bill) {
        if (!keepCorner || projection == null || result == null || work >= allowance ||
                !projection.compareFloor()) return false;
        candidate.close();
        candidate = null;
        if (schedule != null) schedule.close();
        schedule = null;
        counts = untrimmed = null;
        result = null;
        existingBill = bill;
        structuredSchedule = reverseTried = scheduledCounts = done = false;
        projectionPending = true;
        return true;
    }

    // If the net debits alone require every unit of the first bill,
    // no physical ordering of these counts can strictly improve it.
    // Only the previously bought terminals matter for this test.
    private boolean canSave() {
        if (parent == null) return true;
        int paid = 0;
        for (int i = 0; i < parent.rowKeys.size(); i++) {
            budget.check();
            var needed = existingBill.get(parent.rowKeys.get(i));
            if (needed == null) continue;
            var row = parent.constraints.get(i);
            var amount = row.upper().negate();
            for (var entry : row.terms().entrySet()) {
                budget.check();
                amount = CountBounds.addProduct(amount, entry.getValue(), counts[entry.getKey()]);
            }
            if (amount.compareTo(needed) > 0) return false;
            if (amount.equals(needed)) paid++;
        }
        return paid < existingBill.size();
    }

    private boolean beginProjection() {
        // A blocked/unfinished exact proposal hands ownership back to the
        // projection even when there is too little work to start it. Never
        // re-enter lower-row validation with its discarded counts vector.
        validatingLower = false;
        lowerTerms = null;
        if (allowance - work < 32768) return finish();
        // Keep scheduling/physical verification room; numerical suggestions
        // cannot publish a count vector as if it were an execution.
        projection = new CountRefinedProjection<>(model, budget,
                Math.max(0, allowance - work) * 3 / 4, physicalSupply != null ? 512 : 128, physicalSupply != null)
                .omit(omittedColumn);
        if (keepCorner) projection.keepCorner();
        projectionPending = true; projectedCounts = true; refinementTried = true;
        return false;
    }

    private boolean beginAllocation() {
        if (allowance - work < 32768) return finish();
        allocation = new CountDemandAllocation(model.recipes.size(), model.constraints, producers, budget);
        return false;
    }

    private void scheduleCounts() {
        // Original counters get their ordinary executable attempts without
        // requiring optional refinement workspace or spending its allowance.
        if (projection != null) projection.close(); projection = null;
        projectionPending = refinementTried = rejectInitial = false;
        scheduleVerifiedCounts();
    }

    private void scheduleVerifiedCounts() {
        // Independently re-evaluate every original row for every strategy.
        for (var row : model.constraints) {
            BigInteger total = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.check(); total = total.add(counts[term.getKey()].multiply(term.getValue()));
            }
            if (total.compareTo(row.upper()) > 0) throw new IllegalStateException("Invalid deficit closure");
        }
        scheduleCheckedCounts();
    }

    private void scheduleCheckedCounts() {
        // The omitted coordinate has no incidence in any checked row.
        // Even a proposal from an auxiliary refinement must restore it as
        // zero before scheduling, which satisfies the original equations.
        if (omittedColumn >= 0) counts[omittedColumn] = BigInteger.ZERO;
        reverseTried = false;
        scheduledCounts = true;
        if (allocation == null && !projectedCounts) {
            schedule = new CountSchedule<>(model, counts, budget, true);
            if (tryingLower) schedule.preferComponents();
        } else topology = new CountScheduleTopology<>(model, counts, budget, physicalSupply != null).forOrdering();
    }

    private boolean finish() {
        done = true;
        budget.note("count_demand", "witness=" + (result != null) + "; attempts=" + (attempt + 1) + "; work=" + work);
        return true;
    }

    GraphPlan<K> result() { return result; }

    @Override public void close() {
        if (split != null) split.close(); split = null;
        if (trimming != null) trimming.close(); trimming = null;
        restoreStartup();
        if (exactLower != null) exactLower.close(); exactLower = null;
        lowerTerms = null; validatingLower = false;
        if (candidate != null) candidate.close(); candidate = null;
        if (schedule != null) schedule.close(); schedule = null;
        if (allocation != null) allocation.close(); allocation = null;
        if (projection != null) projection.close(); projection = null;
        if (reverse != null) reverse.close(); reverse = null;
        if (topology != null) topology.close(); topology = null;
        if (model != null) model.close(); model = null;
        parent = null;
        budget.release(memory); memory = 0;
    }
}
