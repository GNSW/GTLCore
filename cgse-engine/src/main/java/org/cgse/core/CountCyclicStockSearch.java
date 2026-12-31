// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Positive-only count proposal retaining funded cyclic stock while arranging
 * shared inputs. Optional terminal goals are never missing-material or UNSAT
 * evidence, and the resulting word is checked against the original request. */
final class CountCyclicStockSearch<K> implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private final GraphCompiler<K> compiler;
    private final K target;
    private final long amount, started;
    private final Map<K, Long> stock, seeds;
    private final Set<K> external;
    private Set<K> physicalSupply;
    private K pricedInput;
    private final Set<String> excluded;
    private final boolean preserve, force;
    private final PlanningBudget budget;
    private final Map<String, GraphRecipe<K>> recipes = new LinkedHashMap<>();
    private final Map<Integer, ExactLinearProgram.Constraint> originalRows = new LinkedHashMap<>();
    private final Map<K, BigInteger> originalGoals = new LinkedHashMap<>();
    private final BitSet recipeComponents = new BitSet();
    private RecipeCountModel<K> model;
    private MissingStockAnalysis<K> startup;
    private int startupCursor, unreachableCounts, openingRow;
    private Iterator<Map.Entry<Integer, BigInteger>> openingTerms;
    private boolean openingBlocked;
    private CountRefinedProjection<K> projection, originalProjection;
    private List<GraphRecipe<K>> sourceOrder;
    private CountSupplyBounds floors;
    private RecipeCountModel<K> parent;

    private CountSupplyBounds.Completion completion;
    private CountDemandProjection adjustment;
    private boolean fromFloors, schedulingRepair;
    private CountScheduleTopology<K> topology;
    private CountSchedule<K> schedule;
    private CountReverseSchedule<K> reverse;
    private AnytimeQueue directions;
    private AllocationSearch.Candidate<K> candidate;
    private BigInteger[] counts, originalCounts;
    private int[] originalComponents;
    private GraphPlan<K> result;
    private long work, memory;
    private Map<K, Long> startupLoans = Map.of();
    private Map<K, Long> startupSeeds;
    private long startupMemory;
    private int retainedRows;
    private int row, phase, retainedGoals;
    private boolean deferredReachability, floorProbe, mixedSurplus;
    private boolean tightened, originalTried, reverseTried, reverseCandidate, startupTried, done;
    private boolean projectionPending, projectionScheduled;

    CountCyclicStockSearch(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                           Set<K> external, Map<K, Long> seeds, Set<String> excluded,
                           boolean preserve, boolean force, PlanningBudget budget, long started) {
        this.compiler = compiler; this.target = target; this.amount = amount; this.stock = stock;
        this.external = external; this.seeds = seeds; this.excluded = excluded;
        this.preserve = preserve; this.force = force; this.budget = budget; this.started = started;
    }

    void borrow(RecipeCountModel<K> owner) {
        parent = owner;
    }

    /** The parent owns this immutable order and its paused lower bounds. */
    void startAtFloors(RecipeCountModel<K> owner, CountSupplyBounds bounds, boolean floorProbe) {
        startAtFloors(owner.recipes, bounds);
        parent = owner;
        this.floorProbe = floorProbe;
    }

    void startAtFloors(List<GraphRecipe<K>> order, CountSupplyBounds bounds) {
        sourceOrder = order;
        floors = bounds;
    }

    /** Use the proposed set of terminals, then verify the exact physical bill. */
    void terminalBoundary(Set<K> physicalSupply, K pricedInput) {
        this.physicalSupply = Objects.requireNonNull(physicalSupply);
        this.pricedInput = pricedInput;
    }

    // Never withdraw a paid attempt or skip an assembly already being checked.
    boolean pendingStockOnly() { return physicalSupply == null && candidate == null && result == null; }

    boolean exactDebitRow() { return pricedInput != null; }

    private AllocationSearch.Candidate<K> assemble(PlanStep word) {
        return new AllocationSearch.Candidate<>(word, recipes, target, amount, stock, activeSeeds(),
                physicalSupply == null ? external : physicalSupply, preserve, force, physicalSupply != null,
                budget, started, compiler.mode()).countContract(compiler, excluded, seeds, external);
    }

    boolean mixedSurplus() { return mixedSurplus; }

    // The parent has checked the recipe order. The completed adjustment
    // is read only while its physical schedule is suspended.
    BigInteger proposedRuns(int variable) { return counts[variable]; }

    AllocationSearch.Candidate<K> assembly() { return candidate; }

    boolean step() {
        if (done) return true;
        long before = budget.threadTicks();
        String detail = budget.failureDetail();
        try {
            budget.checkpoint();
            if (phase == 0) {
                model = parent != null ? parent.terminalView(external) :
                        RecipeCountModel.create(compiler, target, amount, stock, seeds, external, excluded, force, budget);
                if (model == null) return finish();
                // Only physical startup loans and actually tightened rows need
                // copies. A terminal stock check can borrow all other rows.
                long bytes = 4096L + 768L * model.recipes.size();
                if (!budget.tryReserve(bytes)) return finish();
                memory = bytes;
                for (var recipe : model.recipes) {
                    budget.check();
                    recipes.put(recipe.id(), recipe);
                    // The relaxed count row can omit a per-push debit entirely.
                    if (pricedInput != null && recipe.configurationInputs().containsKey(pricedInput))
                        pricedInput = null;
                }
                // Try to complete the parent's firing vector before building
                // a second reachability index. The terminal view preserves
                // recipe positions, which beginProjection checks again.
                if (floors != null && (floorProbe || floors.hasMix()) && sourceOrder.size() == model.recipes.size()) {
                    deferredReachability = true;
                    phase = 1;
                    return beginProjection();
                }
                startup = new MissingStockAnalysis<>(model);
                phase = 3;
                return false;
            }
            if (phase == 3) {
                if (!startup.stepReachability()) return false;
                if (startupCursor < model.recipes.size()) {
                    boolean inaccessible = startup.inaccessible(startupCursor);
                    if (inaccessible && unreachableCounts == 0) {
                        if (!checkOpenings()) return false;
                        if (openingBlocked) return finish();
                    }
                    budget.check(); int index = startupCursor++;
                    if (inaccessible) {
                        if (!budget.tryReserve(256)) return finish();
                        memory += 256;
                        // The model owns this row list; cached coefficient
                        // maps stay immutable. A self-returning credential has
                        // zero net demand but cannot start from absent stock.
                        model.constraints.add(new ExactLinearProgram.Constraint(
                                Map.of(index, BigInteger.ONE), BigInteger.ZERO));
                        unreachableCounts++;
                    }
                    return false;
                }
                startup.close(); startup = null;
                if (unreachableCounts > 0)
                    budget.note("count_cyclic_startup", "unreachable_recipes=" + unreachableCounts);
                phase = 1;
                return beginProjection();
            }
            if (completion != null) {
                if (!completion.step()) return false;
                var attempt = completion;
                completion = null;
                if (attempt.result() != null) return order(attempt.result());
                return adjust(attempt.seed());
            }
            if (adjustment != null) {
                if (!adjustment.step()) return false;
                var adjusted = adjustment.result();
                mixedSurplus = floorProbe && physicalSupply != null && adjusted != null && adjustment.mixedSurplus();
                adjustment.close();
                adjustment = null;
                if (adjusted == null) return fromFloors ? restartProjection() : project();
                return order(adjusted);
            }
            if (projection != null && projectionPending) {
                if (!projection.step()) return false;
                projectionPending = false;
                BigInteger[] proposed = projection.result();
                if (proposed == null) return tryOriginal();
                counts = proposed;
                if (originalCounts == null) originalCounts = counts;
                topology = new CountScheduleTopology<>(model, counts, budget, true);
                if (fromFloors || originalComponents != null) topology.forOrdering();
                return false;
            }
            if (topology != null && phase == 1) {
                if (!topology.step()) return false;
                if (!topology.available()) { topology.close(); topology = null; return tryOriginal(); }
                if (fromFloors) {
                    // The order and component labels stay live. Release
                    // dead Tarjan stacks before reserving ready queues.
                    topology.seal();
                    // Physical seed verification below decides what must be
                    // replenished. Restoring all intermediate stock is optional.
                    schedule = CountSchedule.componentBalanced(model, counts, topology, budget);
                    topology.close(); topology = null;
                } else if (originalComponents == null) {
                    originalComponents = topology.result();
                    for (int i = 0; i < counts.length; i++) {
                        budget.check();
                        if (counts[i].signum() > 0) recipeComponents.set(originalComponents[i]);
                    }
                    phase = 2;
                } else {
                    projectionScheduled = true;
                    schedule = CountSchedule.componentBalanced(model, counts, topology, budget);
                    topology.close(); topology = null;
                }
                return false;
            }
            if (phase == 2) {
                if (row < model.rowKeys.size()) { retainCyclicStock(row++); return false; }
                topology.close(); topology = null;
                phase = 1;
                if (originalRows.isEmpty()) return tryOriginal();
                tightened = true; retainedGoals = originalRows.size();
                budget.note("count_cyclic_stock", "optional_terminal_goals=" + retainedGoals);
                originalProjection = projection; projection = null;
                // Only the terminal rows changed. Try replenishing them
                // from this integer point before rebuilding the projection.
                // Rejection of either the point or its physical order leaves
                // the original projection and unmodified counts available.
                if (physicalSupply == null) {
                    budget.note("count_cyclic_stock", "restore_existing_balances");
                return adjust(originalCounts);
                }
                return project();
            }
            if (candidate != null) return checkWord();
            if (schedule != null || reverse != null) return advanceOrder();
            return finish();
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
            if (reverseCandidate && schedule != null || !reverseCandidate && reverse != null) {
                // A failed cursor or an unpaid assembly does not invalidate
                // a surviving proposal for the same physical counts.
                if (candidate != null) candidate.close();
                candidate = null;
                if (!reverseCandidate && schedule != null) {
                    schedule.close();
                    schedule = null;
                }
                reverseCandidate = false;
                directions = null;
                budget.failureDetail(detail);
                return false;
            }
            close(); budget.failureDetail(detail);
            return finish();
        } finally { work += charges.add(budget, before); }
    }

    /** In a row with negative RHS at least one negative coefficient must
     * have a positive run count. Check the original rows before installing
     * any local cuts. Inaccessible columns cannot fire even with optimistic
     * returns, so this also applies to a sibling using the same rows. */
    private boolean checkOpenings() {
        do {
            budget.check();
            if (openingTerms == null) {
                if (openingRow == model.constraints.size()) return true;
                var row = model.constraints.get(openingRow++);
                if (row.upper().signum() < 0) openingTerms = row.terms().entrySet().iterator();
            } else if (openingTerms.hasNext()) {
                var term = openingTerms.next();
                if (term.getValue().signum() < 0 && !startup.inaccessible(term.getKey())) openingTerms = null;
            } else {
                openingTerms = null;
                openingBlocked = true;
                return true;
            }
        } while (budget.continueTurn());
        return false;
    }

    boolean openingBlocked() { return openingBlocked; }

    private boolean checkWord() {
        if (!candidate.step()) return false;
        if (candidate.plan != null && (candidate.plan.feasible() || physicalSupply != null)) {
            result = candidate.plan;
            return finish();
        }
        rememberStartup();
        candidate.close(); candidate = null;
        if (reverseCandidate) return afterReverse();
        return tryReverse();
    }

    private boolean beginProjection() {
        if (floors == null || sourceOrder.size() != model.recipes.size()) return project();
        var seed = new BigInteger[sourceOrder.size()];
        for (int i = 0; i < seed.length; i++) {
            budget.check();
            if (!sourceOrder.get(i).id().equals(model.recipes.get(i).id())) return restartProjection();
            seed[i] = floors.proposal(i);
        }
        // A relaxed purchase domain changes the rows. Recompute every debt
        // on that model before attempting either physical order.
        fromFloors = true;
        if (deferredReachability) completion = floors.complete(parent, seed, external);
        if (completion != null) return false;
        return adjust(seed);
    }

    private boolean adjust(BigInteger[] seed) {
        adjustment = new CountDemandProjection(seed.length, model.constraints, budget).repairFrom(seed);
        return false;
    }

    private boolean order(BigInteger[] point) {
        counts = point;
        schedulingRepair = startupTried || (tightened && !originalTried);
        topology = new CountScheduleTopology<>(model, counts, budget, true).forOrdering();
        return false;
    }

    private boolean restartProjection() {
        restore();
        counts = null;
        fromFloors = schedulingRepair = startupTried = reverseTried = false;
        budget.release(startupMemory);
        startupMemory = 0;
        startupSeeds = null;
        startupLoans = Map.of();
        // A probe borrowed this particular split. Let the owner relax
        // the other imports before beginning a new projection from scratch.
        if (floorProbe) return finish();
        if (deferredReachability) {
            deferredReachability = false;
            floors = null;
            startup = new MissingStockAnalysis<>(model);
            phase = 3;
            return false;
        }
        return project();
    }

    private boolean project() {
        if (floorProbe) return finish();
        // Abundant stock leaves optional producers free during propagation.
        // Use a bounded wider projection here so a smaller order does not lose
        // this candidate solely because its exact lower bounds fix fewer runs.
        if (projection != null) projection.close();
        projection = new CountRefinedProjection<>(model, budget, true);
        if (physicalSupply == null) projection.reuseStockChoices();
        projectionPending = true; projectionScheduled = false;
        return false;
    }

    private void retainCyclicStock(int index) {
        budget.check();
        K key = model.rowKeys.get(index);
        int component = topology.component(key);
        if (component < 0 || !recipeComponents.get(component) || external.contains(key)) return;
        BigInteger available = PlanningInventory.exactAmount(stock, key);
        if (available.signum() <= 0) return;
        var constraint = model.constraints.get(index);
        BigInteger spent = BigInteger.ZERO;
        for (var term : constraint.terms().entrySet()) {
            budget.check(); spent = spent.add(term.getValue().multiply(counts[term.getKey()]));
        }
        if (spent.signum() <= 0) return;
        BigInteger goal = target.equals(key) ? available.add(BigInteger.valueOf(amount)) : available;
        BigInteger previous = model.goal(key);
        if (goal.compareTo(previous) <= 0 || goal.bitLength() > 1024) return;
        if (originalRows.size() == retainedRows) {
            if (!budget.tryReserve(768)) return;
            memory += 768;
            retainedRows++;
        }
        originalRows.put(index, constraint);
        originalGoals.put(key, model.goals.get(key));
        model.goals.put(key, goal);
        model.constraints.set(index, new ExactLinearProgram.Constraint(constraint.terms(),
                constraint.upper().subtract(goal.subtract(previous))));
    }

    private boolean tryOriginal() {
        if (fromFloors) {
            if (!startupTried && !startupLoans.isEmpty()) return completeStartup();
            return restartProjection();
        }
        if (schedulingRepair) {
            // Rejected topology or both physical orders. The original
            // projection still gets to change the entire mix of suppliers.
            schedulingRepair = false;
            reverseTried = false;
            return project();
        }
        if (originalTried) {
            if (projectionScheduled && projection != null && projection.reject()) {
                projectionPending = true; projectionScheduled = false; reverseTried = false;
                return false;
            }
            return completeStartup();
        }
        // Full-stock terminal goals are optional. Their failed candidate must
        // not spend the original count vector's physical scheduling turn on
        // extra refinement. Only refine after trying the original domain.
        if (originalCounts == null || originalComponents == null) return finish();
        originalTried = true;
        reverseTried = false;
        if (originalProjection != null) {
            if (projection != null) projection.close();
            projection = originalProjection; originalProjection = null;
        }
        restore();
        counts = originalCounts;
        phase = 1;
        projectionPending = false; projectionScheduled = true;
        schedule = CountSchedule.componentBalanced(model, counts, originalComponents, budget);
        return false;
    }

    private void rememberStartup() {
        if (startupTried || candidate.startupLoans.isEmpty()) return;
        long bytes = 256L + 384L * candidate.startupLoans.size() + 192L * seeds.size();
        bytes += 768L * Math.max(0, candidate.startupLoans.size() - retainedRows);
        if (!budget.tryReserve(bytes)) return;
        budget.release(startupMemory); startupMemory = bytes;
        startupLoans = new LinkedHashMap<>(candidate.startupLoans);
    }

    private boolean completeStartup() {
        // Full-stock retention is optional. If it fails, the original word
        // can still reveal a much smaller startup obligation. Try completing
        // that obligation only after both original orderings have had their
        // turn; do not replace a suspended physical scan with this proposal.
        if (startupTried || startupLoans.isEmpty()) return finish();
        startupTried = true;
        restore();
        startupSeeds = new LinkedHashMap<>(seeds);
        for (var loan : startupLoans.entrySet()) {
            int index = -1;
            for (int i = 0; i < model.rowKeys.size(); i++) {
                budget.check();
                if (model.rowKeys.get(i).equals(loan.getKey())) { index = i; break; }
            }
            if (index < 0) return fromFloors ? restartProjection() : finish();
            BigInteger goal = BigInteger.valueOf(loan.getValue());
            if (target.equals(loan.getKey())) goal = goal.add(BigInteger.valueOf(amount));
            BigInteger previous = model.goal(loan.getKey());
            if (goal.compareTo(previous) <= 0) continue;
            startupSeeds.merge(loan.getKey(), loan.getValue(), Math::max);
            var constraint = model.constraints.get(index);
            originalRows.put(index, constraint);
            originalGoals.put(loan.getKey(), model.goals.get(loan.getKey()));
            model.goals.put(loan.getKey(), goal);
            model.constraints.set(index, new ExactLinearProgram.Constraint(constraint.terms(),
                    constraint.upper().subtract(goal.subtract(previous))));
        }
        if (originalRows.isEmpty()) return fromFloors ? restartProjection() : finish();
        phase = 1; reverseTried = false;
        budget.note("count_cyclic_startup", "complete_minimum_loans; keys=" + originalRows.size());
        // Only the terminal conditions changed. Try paying these new
        // obligations from the previous counts before redoing elimination.
        // A repaired point still has to be ordered and physically checked.
        if (projection != null) { projection.close(); projection = null; }
        adjustment = new CountDemandProjection(counts.length, model.constraints, budget).repairFrom(counts);
        return false;
    }

    private Map<K, Long> activeSeeds() { return startupSeeds == null ? seeds : startupSeeds; }

    private boolean advanceOrder() {
        if (schedule == null || reverse != null && reverse.checkingOrder()) return stepReverse();
        // A stalled component is a scheduling signal, not a failed schedule.
        // Keep both cursors and charge their actual visits. A physical word
        // reaching assembly is checked before either direction can run again.
        if (!reverseTried && schedule.reconsiderOrder()) return tryReverse();
        if (reverse == null) return stepForward();
        var ticket = directions.select();
        try (var turn = ticket.begin()) {
            return ticket.key() == schedule ? stepForward() : stepReverse();
        }
    }

    private boolean stepForward() {
        if (!schedule.step()) return false;
        var word = schedule.witness();
        schedule.close();
        schedule = null;
        directions = null;
        if (word == null) return tryReverse();
        // The optional terminal stock was a proposal aid, not an extra
        // caller seed contract or a synthetic inventory credit.
        reverseCandidate = false;
        candidate = assemble(word);
        return false;
    }

    private boolean tryReverse() {
        if (reverse != null) return false;
        if (reverseTried) return afterReverse();
        reverseTried = true;
        reverse = new CountReverseSchedule<>(model, counts, budget);
        if (schedule != null) {
            directions = new AnytimeQueue(budget);
            directions.add(reverse);
            directions.add(schedule);
        }
        budget.note("count_cyclic_stock_reverse", schedule == null ? "forward_finished" : "shared_endpoints");
        return false;
    }

    private boolean stepReverse() {
        String detail = budget.failureDetail();
        PlanStep word;
        try {
            if (!reverse.step()) return false;
            word = reverse.witness();
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
            // This extra candidate cannot dispose a funded forward scan just
            // because its own workspace did not fit alongside that scan.
            reverse.close(); reverse = null;
            directions = null;
            budget.failureDetail(detail);
            return afterReverse();
        }
        var fold = reverse.fold();
        reverse.close(); reverse = null;
        directions = null;
        if (word == null) return afterReverse();
        reverseCandidate = true;
        candidate = assemble(word).fromSchedule(fold);
        return false;
    }

    private boolean afterReverse() {
        reverseCandidate = false;
        return schedule != null ? false : tryOriginal();
    }

    private void restore() {
        if (model == null) return;
        originalRows.forEach((index, constraint) -> model.constraints.set(index, constraint));
        originalGoals.forEach((key, goal) -> {
            if (goal == null) model.goals.remove(key); else model.goals.put(key, goal);
        });
        originalRows.clear(); originalGoals.clear();
    }

    private boolean finish() {
        done = true;
        budget.note("count_cyclic_stock", "witness=" + (result != null) + "; goals=" + retainedGoals +
                "; tightened=" + tightened + "; original_retry=" + originalTried +
                "; startup_retry=" + startupTried + "; work=" + work);
        return true;
    }

    GraphPlan<K> result() { return result; }

    @Override public void close() {
        if (adjustment != null) { adjustment.close(); adjustment = null; }
        if (startup != null) startup.close(); startup = null;
        openingTerms = null;
        if (candidate != null) candidate.close(); candidate = null;
        if (schedule != null) schedule.close(); schedule = null;
        if (reverse != null) reverse.close(); reverse = null;
        directions = null;
        if (projection != null) projection.close(); projection = null;
        if (originalProjection != null) originalProjection.close(); originalProjection = null;
        if (topology != null) topology.close(); topology = null;
        restore();
        if (model != null) model.close(); model = null;
        budget.release(memory + startupMemory); memory = startupMemory = 0;
        startupLoans = Map.of();
        startupSeeds = null;
        completion = null;
        parent = null;
        sourceOrder = null;
        floors = null;
    }
}
