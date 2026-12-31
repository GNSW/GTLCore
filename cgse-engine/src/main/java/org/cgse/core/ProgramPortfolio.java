// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Search siblings for an already funded, published execution word. Each owns
 * a resumable transform, assembly and physical check. Only the coordinator
 * replaces the current parent. A worker can publish a checked improvement
 * before a sibling hits the order limit.
 */
final class ProgramPortfolio<K> implements AutoCloseable {
    private enum Move { FACTOR, TRIM, ORDER }
    private final PlanningBudget budget;
    private final GraphCompiler<K> compiler;
    private final PlanChannel<K> outcomes;
    private final Map<K, Long> stock, mandatory;
    private final Set<K> external;
    private final boolean force;
    private final long started;
    private final CatalystPolicy policy;
    private final AnytimeQueue queue;
    private final AnytimeQueue.Ticket primary;
    private final EnumMap<Move, Trial> trials = new EnumMap<>(Move.class);
    private final EnumSet<Move> applied = EnumSet.noneOf(Move.class);
    private GraphPlan<K> root, parent;
    private volatile GraphPlan<K> best;
    private Move winner;
    private ProgramIndex<K> index;
    private AnytimeQueue.Ticket indexing;
    private long size;
    private CompletableFuture<?> wave;
    private long retained;

    ProgramPortfolio(PlanningBudget budget, GraphCompiler<K> compiler, PlanChannel<K> outcomes,
                     Map<K, Long> stock, Set<K> external, Map<K, Long> mandatory,
                     boolean force, CatalystPolicy policy, long started) {
        this.budget = budget;
        this.compiler = compiler;
        this.outcomes = outcomes;
        this.stock = stock;
        this.external = external;
        this.mandatory = mandatory;
        this.force = force;
        this.policy = policy;
        this.started = started;
        queue = new AnytimeQueue(budget);
        primary = queue.add(this);
    }

    static boolean applicable(GraphPlan<?> plan) {
        if (!PlanRetention.usable(plan)) return false;
        // With each output first written exactly once before every use,
        // reverse flow already requires every firing, the word cannot repeat
        // a recipe and there is no feedback edge for a new order.
        if (plan.executionShape() != null && plan.executionShape().ordered()) return false;
        return !(plan.steps() instanceof PlanStep.Batch);
    }

    CompletableFuture<?> waitingFor() { return wave; }

    /** A proof of an objective on an old word must not move to a new one. */
    private static boolean certified(GraphPlan<?> plan) {
        return plan.seedOptimality() != null || plan.refillOptimality() != null;
    }

    GraphPlan<K> retained(GraphPlan<K> plan) {
        if (best == null || best == root || plan == null || PlanRetention.sameWitness(plan, best)) return plan;
        if (best.feasible() && !plan.feasible()) return best;
        if (plan == best || certified(plan) ||
                !PlanRetention.sameWitness(plan, root) && !PlanRetention.sameWitness(plan, parent)) return plan;
        return decorate(best, plan);
    }

    private GraphPlan<K> decorate(GraphPlan<K> plan, GraphPlan<K> source) {
        if (plan.feasible()) return plan;
        if (plan.missingExact().size() == source.missingExact().size()) plan = plan.withMissingSourcesFrom(source);
        if (!source.conditionalPreview() && outcomes.latest().originalInfeasible())
            plan = plan.reportedInDomain(source.result(), plan.searchNodes(), plan.planningNanos());
        if (!source.alternatives().isEmpty() && plan.alternatives() != source.alternatives())
            plan = plan.withAlternatives(source.alternatives());
        return plan;
    }

    /** Only call on a coordinator turn, after joining a previous wave. */
    void observe(GraphPlan<K> plan) {
        if (plan == null || plan == parent || plan == best || PlanRetention.sameWitness(best, plan)) return;
        if (PlanRetention.sameWitness(plan, root) && !certified(plan)) return;
        retireTrials();
        budget.release(retained);
        retained = 0;
        applied.clear();
        root = best = plan;
        beginGeneration();
    }

    private void beginGeneration() {
        parent = best;
        winner = null;
        if (!applicable(parent) || certified(parent)) return;
        index = new ProgramIndex<>(parent, budget);
        indexing = queue.add(index, PlanningBudget.WORK_SCALE, 0);
    }

    private void generate() {
        try (var turn = indexing.begin()) {
            if (index.step()) {
                size = index.size();
                if (index.trim()) add(Move.TRIM);
                if (index.factor()) add(Move.FACTOR);
                if (index.order() && compiler.mode() == GraphMode.FULL) add(Move.ORDER);
            } else if (!index.stopped()) return;
        }
        releaseIndex();
    }

    private void add(Move move) {
        if (!applied.contains(move)) trials.put(move, new Trial(move));
    }

    private void releaseIndex() {
        if (index == null) return;
        indexing.finish();
        index.close();
        index = null;
        indexing = null;
    }

    private void retireTrials() {
        releaseIndex();
        for (var trial : trials.values()) trial.close();
        trials.clear();
    }

    private void harvested() {
        trials.values().removeIf(trial -> trial.done);
        if (best != parent && trials.isEmpty()) {
            // A strict improvement supplies the next set of independent
            // siblings. Never cycle through inverse rewrites of one lineage.
            applied.add(winner);
            beginGeneration();
        }
    }

    /** Select one owner. Search borrows the same worker and fork
     * accounting as the order trials. Idle observation costs no turn. */
    boolean primary(PlanningScheduler.Slice slice, boolean searching) {
        if (wave != null) {
            if (!wave.isDone()) return false;
            var pending = wave;
            wave = null;
            pending.join();
            harvested();
        }
        if (idle()) return true;
        primary.ready(searching);
        var next = queue.select();
        if (next == primary) return true;
        if (next == null) return false;
        if (next == indexing) {
            generate();
            return false;
        }
        var first = trials.get((Move) next.key());
        if (slice != null && slice.parallelism() > 1 && trials.size() > 1) {
            primary.ready(false);
            var jobs = new ArrayList<Supplier<Boolean>>();
            jobs.add(first::visit);
            while (jobs.size() < slice.parallelism()) {
                var ticket = queue.select();
                if (ticket == null) break;
                jobs.add(trials.get((Move) ticket.key())::visit);
            }
            wave = slice.fork(PlanningBudget.Phase.SOLVE, jobs);
        } else {
            first.visit();
            harvested();
        }
        return false;
    }

    AnytimeQueue.Turn searchTurn() { return idle() ? null : primary.begin(); }

    boolean idle() { return index == null && trials.isEmpty() && wave == null; }

    private final class Trial implements AutoCloseable {
        private final Move move;
        private final AnytimeQueue.Ticket ticket;
        private final PlanTransform transform;
        private PlanAssembly<K> assembly;
        private GraphPlan<K> proposal, compared;
        private Iterator<Map.Entry<K, Long>> startup;
        private RefillFrontier.Comparison<K> comparison;
        private ProgramIndex<K> candidateIndex;
        private RefillWitnessCheck<K> check;
        private boolean done;
        private long memory;

        Trial(Move move) {
            this.move = move;
            var root = parent.steps();
            var recipes = parent.recipes();
            transform = switch (move) {
                case TRIM -> new PlanFlowPruning<>(root, recipes, budget);
                case FACTOR -> new PlanFactor(root, budget);
                case ORDER -> new PlanSourceCycles<>(root, recipes, budget, parent.target(), parent.amount(),
                        parent.seeds(), parent.preserveSeeds(), parent.knownPatternTimes(),
                        parent.feasible() ? size : Long.MAX_VALUE);
            };
            ticket = queue.add(move, Math.max(PlanningBudget.WORK_SCALE, size), 0);
        }

        boolean visit() {
            try (var turn = ticket.begin()) {
                do {
                    if (advance()) {
                        if (check != null && check.accepted()) turn.progress();
                        close();
                        return true;
                    }
                } while (budget.continueTurn());
                return false;
            } catch (PlanningBudget.Exhausted stop) {
                if (stop.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw stop;
                close();
                return true;
            }
        }

        private boolean advance() {
            if (assembly == null) {
                if (!transform.step()) return false;
                var word = transform.result();
                if (word == parent.steps()) return true;
                memory = transform.takeCharge();
                transform.close();
                var recipes = parent.recipes();
                var graph = new GraphCompiler.Compiled<>(recipes, Map.of(), List.of());
                assembly = new PlanAssembly<>(parent.target(), parent.amount(), parent.preserveSeeds(), word, recipes,
                        parent.seeds(), stock, external, graph, budget, started, policy, compiler.mode());
                assembly.startupCatalog(compiler.verificationCatalog(), Set.of());
                return false;
            }
            if (proposal == null) {
                if (!assembly.step()) return false;
                proposal = assembly.result();
                if (move == Move.ORDER && policy.parallelism() > 1 && parent.feasible() &&
                        parent.preserveSeeds() && !parent.seeds().isEmpty())
                    startup = parent.seeds().entrySet().iterator();
                return false;
            }
            if (startup != null && startup.hasNext()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                var seed = startup.next();
                var before = parent.initialExact().get(seed.getKey());
                var after = proposal.initialExact().get(seed.getKey());
                // Reordering the same runs can serialize a paid wave by using
                // future returns for all but its first slot. Protect only the
                // working portion of a retained seed still needed at startup.
                return before != null && after != null && after.compareTo(before) < 0 &&
                        after.compareTo(BigInteger.valueOf(seed.getValue())) < 0;
            }
            var current = best;
            if (compared != current) {
                compared = current;
                comparison = new RefillFrontier.Comparison<>(proposal, compared, budget);
            }
            if (!comparison.step()) return false;
            if (!comparison.leftDominates()) return true;
            if (compared != parent && comparison.rightDominates() && move != Move.TRIM) return true;
            if (check == null) {
                if (move != Move.TRIM && comparison.rightDominates()) {
                    if (candidateIndex == null) candidateIndex = new ProgramIndex<>(proposal, budget);
                    if (!candidateIndex.step()) return candidateIndex.stopped();
                    if (candidateIndex.size() >= size) return true;
                }
                check = new RefillWitnessCheck<>(compiler, stock, external, mandatory, Set.of(), force, budget);
                var fold = assembly.completedSummary();
                long bytes = PlanVerification.Fold.bytesOf(fold);
                if (!budget.tryReserveSpare(bytes)) return true;
                check.fromAssembly(proposal, new PlanVerification.Fold<>(proposal.steps(), proposal.recipes(), fold, bytes));
                return false;
            }
            if (!check.step(proposal)) return false;
            return !check.accepted() || accept(this);
        }

        @Override public void close() {
            if (done) return;
            done = true;
            ticket.finish();
            transform.close();
            if (assembly != null) assembly.close();
            if (candidateIndex != null) candidateIndex.close();
            if (check != null) check.reset();
            budget.release(memory);
            memory = 0;
        }
    }

    private synchronized boolean accept(Trial trial) {
        // Another worker may have published while replay was in progress.
        // Keep the paid replay. Resume just the ordering comparison.
        if (best != trial.compared) return false;
        var plan = trial.proposal;
        var status = plan.feasible() ? GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL :
                outcomes.latest().originalInfeasible() ? plan.result() : GraphPlan.Result.INCOMPLETE_MODEL;
        plan = plan.reportedInDomain(status, budget.nodes(), System.nanoTime() - started);
        plan = decorate(plan, parent);
        outcomes.selectArchive(plan, compiler.mode() == GraphMode.FULL);
        best = plan;
        retained += trial.memory;
        trial.memory = 0;
        winner = trial.move;
        return true;
    }

    @Override public void close() {
        retireTrials();
        primary.finish();
        budget.release(retained);
        retained = 0;
    }
}
