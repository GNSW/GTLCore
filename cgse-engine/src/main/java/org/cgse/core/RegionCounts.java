// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Exact count propagation and compressed scheduling within one selected SCC. */
final class RegionCounts<K> implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private final List<GraphRecipe<K>> recipes;
    private final Map<K, BigInteger> demand, goals;
    private final Map<K, Long> stock;
    private Map<K, Long> seedCredits = Map.of();
    private final Set<K> external;
    private final boolean preserve, raisedTarget;
    private final PlanningBudget budget;
    private long work, stepStarted;
    private final Map<String, GraphRecipe<K>> byId = new LinkedHashMap<>();
    private final Map<K, Long> reserve = new LinkedHashMap<>();
    private RecipeCountModel<K> model;
    private RecipeCountModel.Region<K> building;
    private CountBounds bounds;
    private ReturnedStockBounds<K> returns;
    private Map<K, BigInteger> topUp = Map.of();
    private CountLcg alternatives;
    private CountFarkasProof separator;
    private AnytimeQueue proposals;
    private CountSchedule<K> schedule;
    private Turnover turnover;
    private AnytimeQueue orders;
    private CountProgram<K> countedProgram;
    private CountRecurrence<K> recurrence;
    private SummaryComputation<K> computation;
    private RegionSelection.Choice<K> result;
    private boolean complete;
    private int refinements;
    private BigInteger[] counts, upper;
    private PlanStep body;


    RegionCounts<K> seedCredits(Map<K, Long> credits) {
        if (model != null) throw new IllegalStateException("Region counts already started");
        seedCredits = credits;
        return this;
    }

    RegionCounts(List<GraphRecipe<K>> recipes, Map<K, BigInteger> demand, Map<K, Long> stock,
                 Set<K> external, K target, long amount, boolean force, boolean preserve, PlanningBudget budget) {
        long before = budget.threadTicks();
        this.recipes = recipes;
        this.demand = new LinkedHashMap<>(demand);
        this.goals = new LinkedHashMap<>(this.demand);
        if (force && recipes.stream().anyMatch(recipe -> recipe.outputs().containsKey(target)))
            this.goals.merge(target, PlanningInventory.exactAmount(stock, target).add(BigInteger.valueOf(amount)), BigInteger::max);
        raisedTarget = !Objects.equals(goals.get(target), this.demand.get(target));
        // The force-craft stock offset is a production floor, not another
        // delivery obligation. Seed refinement adds to the real demand only;
        // adding it to stock + amount repeatedly manufactures excess stock.
        this.stock = stock;
        this.external = external;
        this.preserve = preserve;
        this.budget = budget;
        recipes.forEach(recipe -> byId.put(recipe.id(), recipe));
        work = charges.add(budget, before);
    }

    boolean step() {
        stepStarted = budget.threadTicks();
        try {
            return advance();
        } finally {
            work += charges.add(budget, stepStarted);
        }
    }

    private long currentWork() {
        return work + charges.pending(budget, stepStarted);
    }

    private boolean advance() {
        budget.check();
        if (complete) return true;
        if (model == null) {
            if (building == null) building = new RecipeCountModel.Region<>(recipes, goals, stock, external, budget);
            if (!building.step()) return false;
            model = building.take();
            building.close();
            building = null;
            if (model == null) return finish("model_limit");
            if (upper == null) bounds = new CountBounds(recipes.size(), model.constraints, budget);
            else budget.note("region_returns", "trial_keys=" + topUp.size());
        }
        if (bounds != null) {
            if (!bounds.step()) return false;
            if (bounds.blocked()) {
                return finish("selected_counts_blocked");
            }
            if (refinements == 0) {
                if (returns == null) returns = new ReturnedStockBounds<>(model);
                if (!returns.step()) return false;
            }
            counts = bounds.lowerBounds();
            upper = bounds.upperBounds();
            if (returns != null) {
                topUp = returns.shortfalls(counts, upper);
                returns.close();
                returns = null;
            }
            bounds.close();
            bounds = null;
            if (!topUp.isEmpty()) {
                // A local cut is never a proof for the rest of the catalog.
                // Restore this count vector with the missing circulation in
                // hand. The enclosing graph computes the actual prefix bill.
                Map<K, BigInteger> trial = new LinkedHashMap<>();
                for (K key : model.keys) {
                    budget.check();
                    trial.put(key, PlanningInventory.exactAmount(stock, key).add(topUp.getOrDefault(key, BigInteger.ZERO)));
                }
                model.close();
                model = null;
                building = new RecipeCountModel.Region<>(recipes, goals, PlanningInventory.exactSnapshot(trial), external, budget);
                return false;
            }
        }
        if (upper != null) {
            var limits = upper;
            upper = null;
            for (var row : model.constraints) {
                BigInteger sum = BigInteger.ZERO;
                for (var term : row.terms().entrySet()) {
                    budget.check();
                    sum = sum.add(term.getValue().multiply(counts[term.getKey()]));
                }
                if (sum.compareTo(row.upper()) > 0) {
                    alternatives = new CountLcg(model.constraints, counts, limits, budget);
                    proposals = new AnytimeQueue(budget);
                    proposals.add(alternatives);
                    proposals.add(CountFarkasProof.class);
                    return false;
                }
            }
            recurrence = new CountRecurrence<>(model, counts, budget);
        }
        if (alternatives != null) {
            // Bound propagation can leave an unbounded region in which
            // every branch repeats the same joint material deficit.
            // Race its original-row certificate against integer search.
            // Only this selected projection (including any top-up) closes.
            var ticket = proposals.select();
            try (var turn = ticket.begin()) {
                if (ticket.key() == CountFarkasProof.class) {
                    if (separator == null) separator = new CountFarkasProof(recipes.size(), model.constraints, budget);
                    if (!separator.step()) return false;
                    if (separator.blocked()) return finish("selected_counts_blocked");
                    separator.close();
                    separator = null;
                    ticket.finish();
                    return false;
                }
                if (!alternatives.step()) return false;
                counts = alternatives.counts();
            }
            closeProposals();
            if (counts == null) return finish("count_alternatives_incomplete");
            // This selected-region solution is only a proposal. Preserve all
            // upstream boundary ports in its program and check startup/seed
            // requirements before the enclosing graph can accept it.
            recurrence = new CountRecurrence<>(model, counts, budget);
        }
        if (recurrence != null) {
            if (!recurrence.step()) return false;
            body = recurrence.witness();
            recurrence.close();
            recurrence = null;
            if (body != null) computation = SummaryComputation.borrowed(body, byId, budget);
            else countedProgram = new CountProgram<>(recipes, counts, budget);
        }
        if (countedProgram != null) {
            if (!countedProgram.step()) return false;
            SequenceSummary<K> summary = countedProgram.available() ? countedProgram.summary() : null;
            Map<K, Long> seeds = summary == null ? null : seedRequirements(summary);
            if (seeds != null) {
                result = new RegionSelection.Choice<>(countedProgram.program(), summary, BigInteger.ONE, seeds);
            }
            countedProgram.close();
            countedProgram = null;
            // Preserve the paid program while trying an alternative
            // firing vector and a bulk schedule for the original counts.
            tryTurnover();
        }
        if (turnover != null) {
            // Race two orders at their own resumable boundaries. A failed
            // schedule of the original counts cannot close the other order.
            var task = orders.select();
            try (var turn = task.begin()) {
                if (task.key() == turnover) {
                    if (!turnover.step()) return false;
                    if (turnover.choice != null) {
                        result = turnover.choice;
                        return finish("turnover");
                    }
                    turnover.close();
                    turnover = null;
                    orders = null;
                } else {
                    if (scheduleComplete()) task.finish();
                    return false;
                }
            }
        }
        if (computation == null) {
            if (!scheduleComplete()) return false;
            if (schedule.result() != CountSchedule.Result.WITNESS)
                return finish("schedule_" + schedule.result() + "; funded_preview=" + (result != null));
            body = schedule.witness();
            computation = SummaryComputation.borrowed(body, byId, budget);
        }
        if (!computation.step()) return false;
        SequenceSummary<K> summary = computation.result();
        boolean changed = false;
        Map<K, Long> seeds = seedRequirements(summary);
        if (seeds == null) return finish("seed_capacity");
        seeds.forEach((key, seed) -> reserve.merge(key, seed, Math::max));
        for (K key : reserve.keySet()) {
            BigInteger goal = demand.getOrDefault(key, BigInteger.ZERO).add(extraSeed(reserve, key));
            if (goal.compareTo(goals.getOrDefault(key, BigInteger.ZERO)) > 0 &&
                    PlanningInventory.exactAmount(stock, key).add(summary.delta(key)).compareTo(goal) < 0) {
                goals.merge(key, goal, BigInteger::max);
                changed = true;
            }
        }
        // Retain a concrete funded preview while refining its seed demand.
        // A later local limit must not discard an already verified program.
        result = new RegionSelection.Choice<>(body, summary, BigInteger.ONE, PlanningInventory.orderedCopy(reserve));
        if (changed) {
            refinements++;
            close();
            model = null;
            schedule = null;
            computation = null;
            return false;
        }
        return finish("witness");
    }

    private void closeProposals() {
        if (separator != null) separator.close();
        if (alternatives != null) alternatives.close();
        separator = null;
        alternatives = null;
        proposals = null;
    }

    private boolean scheduleComplete() {
        if (schedule == null) schedule = new CountSchedule<>(model, counts, budget, true);
        return schedule.result() != null || schedule.step();
    }

    private void tryTurnover() {
        if (!preserve || refinements != 0 || raisedTarget || !topUp.isEmpty() || stock.isEmpty()
                || model.graphMode != GraphMode.FULL || recipes.size() <= 1) return;
        // The region supplied set contains external. Extra inputs are
        // unpriced upstream debits and cannot be scaled with this vector.
        // A connected ratio forest needs at least n - 1 balance rows.
        int size = model.rowKeys.size();
        if (model.external.size() != external.size() || size < recipes.size() - 1 ||
                size != model.constraints.size() || !needsTurnover()) return;
        if (size > Integer.MAX_VALUE / 2) return;
        long bytes = CountRatioForest.bytes(recipes.size(), size * 2) + 512L * size;
        if (budget.tryReserveSpare(bytes)) {
            turnover = new Turnover(bytes);
            orders = new AnytimeQueue(budget);
            orders.add(turnover);
            orders.add(this);
        }
    }

    // Only try a different count vector when the counted program still
    // needs funding and at least one delivery relies more on production
    // than on stock. This tests one candidate, not global feasibility.
    private boolean needsTurnover() {
        boolean fresh = false, unpaid = result == null;
        for (int i = 0; i < model.rowKeys.size(); i++) {
            budget.check();
            var key = model.rowKeys.get(i);
            var held = PlanningInventory.exactAmount(stock, key);
            var debt = model.goal(key).subtract(held);
            fresh |= debt.compareTo(held) > 0;
            if (!unpaid) {
                unpaid = result.summary().required(key).compareTo(held) > 0 ||
                        result.summary().delta(key).compareTo(debt.add(extraSeed(result.seeds(), key))) < 0;
            }
            if (fresh && unpaid) return true;
        }
        return false;
    }

    private BigInteger extraSeed(Map<K, Long> seeds, K key) {
        return BigInteger.valueOf(Math.max(0, seeds.getOrDefault(key, 0L) - seedCredits.getOrDefault(key, 0L)));
    }

    /**
     * A private channel with one net producer and one net consumer can
     * carry its opening stock around a loop. A count vector that drains
     * it need not have a short period. Try balanced turnover by pairing
     * opposite rate inequalities, then price a physical primitive against
     * the original inventory. No demand or stock is scaled with the rates.
     * These rows form a local proposal only. A failed ratio or
     * physical schedule always leaves the original counts available.
     */
    private final class Turnover implements AutoCloseable {
        private final long bytes;
        private final List<ExactLinearProgram.Constraint> rows = new ArrayList<>();
        private final BigInteger[] lo = new BigInteger[counts.length], hi = new BigInteger[counts.length];
        private int pairs, row;
        private CountRatioForest forest;
        private CountSchedule<K> order;
        private SummaryComputation<K> replay;
        private RegionSelection.Choice<K> choice;

        Turnover(long bytes) {
            this.bytes = bytes;
        }

        boolean step() {
            if (replay != null) {
                if (!replay.step()) return false;
                return price(replay.result());
            }
            if (order != null) {
                if (!order.step()) return false;
                if (order.result() != CountSchedule.Result.WITNESS) return true;
                replay = SummaryComputation.borrowed(order.witness(), byId, budget);
                return false;
            }
            if (row < model.rowKeys.size()) {
                var goal = model.goal(model.rowKeys.get(row));
                var source = model.constraints.get(row++);
                rows.add(new ExactLinearProgram.Constraint(source.terms(), BigInteger.ZERO));
                if (goal.signum() == 0 && source.terms().size() == 2) {
                    var it = source.terms().values().iterator();
                    if (it.next().signum() * it.next().signum() < 0) {
                        var reverse = new ExactLinearProgram.RowBuilder();
                        source.terms().forEach((i, a) -> reverse.add(i, a.negate()));
                        rows.add(reverse.build(BigInteger.ZERO));
                        pairs++;
                    }
                }
                return false;
            }
            if (forest == null) {
                if (pairs < counts.length - 1) return true;
                Arrays.fill(lo, BigInteger.ZERO);
                lo[0] = BigInteger.ONE; // A connected nonzero ratio has every column positive.
                forest = new CountRatioForest(lo, hi, rows, budget);
            }
            if (!forest.advance()) return false;
            if (forest.blocked()) return true;
            var proposal = forest.publish(lo, hi);
            if (proposal == null || proposal.independent().length != 1) return true;
            var trial = proposal.counts();
            if (!CountBounds.supports(trial) || model.batchSensitive(trial)) return true;
            order = CountSchedule.forFlow(model, trial, budget, false);
            return false;
        }

        // With nonnegative net change the first copy has the tightest
        // prefix. Only the delivery and the extra restart reserve remain.
        private boolean price(SequenceSummary<K> summary) {
            var seeds = seedRequirements(summary);
            if (seeds == null) return true;
            var copies = BigInteger.ZERO;
            var delivered = BigInteger.ZERO;
            for (var key : model.rowKeys) {
                budget.check();
                var held = PlanningInventory.exactAmount(stock, key);
                if (summary.required(key).compareTo(held) > 0 || summary.delta(key).signum() < 0) return true;
                var debt = model.goal(key).subtract(held);
                var gap = debt.add(extraSeed(seeds, key));
                if (gap.signum() > 0) {
                    if (summary.delta(key).signum() == 0) return true;
                    var priced = CheckedAmounts.ceilDiv(gap, summary.delta(key));
                    copies = copies.max(priced);
                    if (debt.compareTo(held) > 0 && debt.compareTo(summary.delta(key)) > 0)
                        delivered = delivered.max(priced);
                }
            }
            // The price must be set by a repeated fresh delivery. A large
            // startup reserve on a stocked output cannot increase it.
            if (copies.signum() == 0 || !copies.equals(delivered)) return true;
            choice = new RegionSelection.Choice<>(order.witness(), summary, copies, seeds);
            return true;
        }

        @Override
        public void close() {
            if (replay != null) replay.close();
            if (order != null) order.close();
            budget.release(bytes);
        }
    }

    private boolean finish(String detail) {
        complete = true;
        budget.note("region_counts", detail + "; recipes=" + recipes.size() + "; work=" + currentWork());
        close();
        return true;
    }

    RegionSelection.Choice<K> result() {
        return result;
    }

    private Map<K, Long> seedRequirements(SequenceSummary<K> summary) {
        Map<K, Long> seeds = new LinkedHashMap<>();
        if (preserve) for (K key : model.keys) if (!model.external.contains(key) &&
                summary.delta(key).signum() >= 0 && summary.required(key).signum() > 0) {
                    budget.check();
                    if (summary.required(key).compareTo(ExactAmounts.LONG_MAX) > 0) return null;
                    seeds.put(key, summary.required(key).longValueExact());
                }
        return PlanningInventory.orderedCopy(seeds);
    }

    @Override
    public void close() {
        if (building != null) building.close();
        if (computation != null) computation.close();
        computation = null;
        if (recurrence != null) recurrence.close();
        if (bounds != null) bounds.close();
        if (returns != null) returns.close();
        closeProposals();
        if (turnover != null) { turnover.close(); turnover = null; }
        if (schedule != null) schedule.close();
        if (countedProgram != null) countedProgram.close();
        if (model != null) model.close();
    }
}
