// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * The material bounds are either zero, finite or open. A finite cap
 * can be eliminated by using stock + cap. An open raw material can be
 * eliminated by dropping its balance row from count selection.
 * A purchase is a proposal only. The charged vector is recomputed on
 * original stock, after recovering an order. This class owns no search
 * algorithm, continuation budget, proof journal or global bound.
 */
final class CountFunding<K> implements AutoCloseable {
    private final GraphCompiler<K> compiler;
    private final K target;
    private final long amount, started;
    private final Map<K, Long> stock, seeds;
    private final Set<K> external;
    private final Set<String> excluded;
    private final boolean preserve, force;
    private final PlanningBudget budget;
    private final Map<K, BigInteger> caps;
    private final Set<K> terminals;
    private Set<K> supplied;
    private Iterator<K> imports, prices;
    private Iterator<Map.Entry<K, BigInteger>> credit;
    private CountProposals<K> demand;
    private AnytimeQueue queue;
    private AnytimeQueue.Ticket proposalLane;
    private PlanningInventory.Changes<K> inputs;
    private IntegerCountSearch<K> counts;
    private RefillWitnessCheck<K> check;
    private Iterator<Map.Entry<K, BigInteger>> opening;
    private final Map<K, BigInteger> bill = new LinkedHashMap<>();
    private GraphPlan<K> word, proposal, result;
    private long memory, retained;
    private boolean complete;
    private int attained;
    private Map<K, Long> paid;
    private AllocationSearch.Candidate<K> hint;
    private Entry estimate;
    private Prefix prefix;

    CountFunding(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock, Map<K, Long> seeds,
                 Set<K> external, Set<String> excluded, boolean preserve, boolean force,
                 Map<K, BigInteger> caps, PlanningBudget budget, long started) {
        this(compiler, target, amount, stock, seeds, external, excluded, preserve, force, caps, Set.of(), budget, started);
        if (caps.isEmpty()) { paid = stock; startCounts(); return; }
        long bytes = 512L + 384L * caps.size();
        if (!budget.tryReserveSpare(bytes)) { complete = true; return; }
        memory = bytes;
        credit = caps.entrySet().iterator();
        inputs = new PlanningInventory.Changes<>(stock);
    }

    /** The same quantity rows and physical replay also handle unbounded
     * purchases. They disappear only from the proposal's flow constraints,
     * never from the recipe bindings or the inventory used for validation. */
    static <K> CountFunding<K> terminals(GraphCompiler<K> compiler, GraphPlan<K> prior, Map<K, Long> stock,
                                          Map<K, Long> mandatory, Set<K> external, Set<K> purchasable,
                                          Set<String> excluded, boolean force, PlanningBudget budget) {
        var job = new CountFunding<>(compiler, prior.target(), prior.amount(), stock, mandatory, external, excluded,
                prior.preserveSeeds(), force, Map.of(), purchasable, budget, System.nanoTime());
        job.beginTerminals();
        return job;
    }

    private void beginTerminals() {
        if (terminals.isEmpty()) { complete = true; return; }
        if (external.isEmpty() && !terminals.contains(target)) {
            supplied = terminals;
        } else {
            long bytes = 256L + 96L * (external.size() + (long) terminals.size());
            if (!budget.tryReserveSpare(bytes)) { complete = true; return; }
            memory = bytes;
            supplied = new LinkedHashSet<>();
            imports = external.iterator();
            prices = terminals.iterator();
        }
    }

    /** Hold the suffix fixed and try to finance one of its consumed inputs.
     * A coordinate projection neither authorizes purchases nor changes
     * the inventory against which the joined program is checked. */
    static <K> CountFunding<K> prefix(GraphCompiler<K> compiler, GraphPlan<K> suffix, K key, Map<K, Long> stock,
                                      Map<K, Long> mandatory, Set<K> external, Set<K> purchasable,
                                      Set<String> excluded, boolean force, PlanningBudget budget) {
        var job = new CountFunding<>(compiler, suffix.target(), suffix.amount(), stock, mandatory, external, excluded,
                suffix.preserveSeeds(), force, Map.of(), purchasable, budget, System.nanoTime());
        var need = suffix.initialExact().get(key);
        if (need == null || need.signum() <= 0 || need.compareTo(ExactAmounts.LONG_MAX) > 0 ||
                key.equals(job.target) || purchasable.contains(key) || external.contains(key)) {
            job.complete = true;
            return job;
        }
        long bytes = 512L + 256L * suffix.initialExact().size();
        if (!budget.tryReserveSpare(bytes)) { job.complete = true; return job; }
        job.prefix = job.new Prefix(suffix, key, need.longValueExact());
        job.beginTerminals();
        job.memory += bytes;
        return job;
    }

    private final class Prefix {
        final GraphPlan<K> suffix;
        final K key;
        final long units;
        final PlanningInventory.Changes<K> available = new PlanningInventory.Changes<>(stock);
        final Iterator<Map.Entry<K, BigInteger>> holdings;
        Iterator<GraphRecipe<K>> commands;
        final Map<String, GraphRecipe<K>> bindings = new LinkedHashMap<>();
        AllocationSearch.Candidate<K> joined;
        boolean tail;

        Prefix(GraphPlan<K> suffix, K key, long units) {
            this.suffix = suffix;
            this.key = key;
            this.units = units;
            holdings = suffix.initialExact().entrySet().iterator();
        }

        boolean prepare() {
            do {
                if (!holdings.hasNext()) {
                    demand = new CountProposals<>(compiler, key, units, available.finish(),
                            supplied, external, Map.of(), excluded, false, false, true, budget, started);
                    return true;
                }
                budget.compilationScan();
                var entry = holdings.next();
                K held = entry.getKey();
                if (!held.equals(key) && !supplied.contains(held)) {
                    var amount = PlanningInventory.exactAmount(stock, held);
                    if (amount.signum() > 0)
                        available.set(held, amount.subtract(entry.getValue()).max(BigInteger.ZERO));
                }
            } while (budget.continueTurn());
            return false;
        }

        boolean join(GraphPlan<K> head) {
            if (joined != null) return joined.step();
            if (commands == null) {
                long bytes = 512L + 176L * (head.recipes().size() + (long) suffix.recipes().size());
                if (!budget.tryReserveSpare(bytes)) return true;
                memory += bytes;
                commands = head.recipes().values().iterator();
            }
            do {
                if (commands.hasNext()) {
                    budget.check();
                    var recipe = commands.next();
                    var bound = bindings.putIfAbsent(recipe.id(), recipe);
                    if (bound != null && !bound.equals(recipe)) return true;
                } else if (!tail) {
                    tail = true;
                    commands = suffix.recipes().values().iterator();
                } else {
                    joined = new AllocationSearch.Candidate<>(
                            new PlanStep.Sequence(List.of(head.steps(), suffix.steps())), bindings, target, amount,
                            stock, suffix.seeds(), external, preserve, force, true, budget, started, compiler.mode())
                            .countContract(compiler, excluded, seeds, terminals);
                    return false;
                }
            } while (budget.continueTurn());
            return false;
        }
    }

    private CountFunding(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock, Map<K, Long> seeds,
                         Set<K> external, Set<String> excluded, boolean preserve, boolean force, Map<K, BigInteger> caps,
                         Set<K> terminals, PlanningBudget budget, long started) {
        this.compiler = compiler;
        this.target = target;
        this.amount = amount;
        this.stock = stock;
        this.seeds = seeds;
        this.external = external;
        this.excluded = excluded;
        this.preserve = preserve;
        this.force = force;
        this.caps = caps;
        this.terminals = terminals;
        this.budget = budget;
        this.started = started;
    }

    /**
     * Price a first mandatory firing against the current bill. Independent
     * estimates can spend the same unit twice, so these caps and the short
     * producer prefix are proposals only. Joint counts own the search.
     */
    static <K> CountFunding<K> entry(GraphCompiler<K> compiler, GraphPlan<K> prior, GraphRecipe<K> firing,
                                     Map<K, Long> stock, Set<K> external, Map<K, Long> mandatory,
                                     Set<String> excluded, boolean force, PlanningBudget budget) {
        var job = new CountFunding<>(compiler, prior.target(), prior.amount(), stock, mandatory, external,
                excluded, prior.preserveSeeds(), force, new LinkedHashMap<>(), Set.of(), budget, System.nanoTime());
        long bytes = 2048L + 864L * prior.missingExact().size();
        if (excluded.contains(firing.id()) || !budget.tryReserveSpare(bytes)) { job.complete = true; return job; }
        job.memory = bytes;
        job.estimate = job.new Entry(prior, firing);
        return job;
    }

    private final class Entry {
        final GraphRecipe<K> firing;
        final Iterator<Map.Entry<K, BigInteger>> debts;
        final Map<String, GraphRecipe<K>> bindings = new LinkedHashMap<>();
        final List<PlanStep> prefix = new ArrayList<>();
        Map.Entry<K, BigInteger> debt;
        Iterator<GraphRecipe<K>> producers;
        Iterator<Map.Entry<K, Long>> ports;
        GraphRecipe<K> selected, producer;
        final long runs;
        BigInteger need, gap, times, units;
        long unit, firstGain;
        boolean improving;

        Entry(GraphPlan<K> prior, GraphRecipe<K> firing) {
            this.firing = firing;
            debts = prior.missingExact().entrySet().iterator();
            long output = firing.executionOutputs().getOrDefault(target, 0L);
            runs = output == 0 ? 0 : 1 + (amount - 1) / output;
        }

        // Opening for an uninterrupted suffix, including its final promise.
        // This is a candidate projection, not a bound on a different schedule.
        BigInteger due(K key) {
            long start = firing.inputs().getOrDefault(key, 0L);
            long debit = start - firing.outputs().getOrDefault(key, 0L);
            var draw = BigInteger.valueOf(debit).multiply(BigInteger.valueOf(runs));
            var initial = BigInteger.valueOf(start);
            if (debit > 0) initial = initial.add(draw).subtract(BigInteger.valueOf(debit));
            return initial.max(draw.add(BigInteger.valueOf(seeds.getOrDefault(key, 0L))));
        }

        boolean step() {
            if (runs == 0) return true;
            do {
                budget.check();
                if (ports != null) {
                    if (times.signum() > 0 && ports.hasNext()) {
                        var port = ports.next();
                        K key = port.getKey();
                        if (external.contains(key)) continue;
                        long first = port.getValue();
                        long debit = first - producer.outputs().getOrDefault(key, 0L);
                            var held = PlanningInventory.exactAmount(stock, key);
                        var due = due(key);
                            // A returned tool can serve both stages. A spent input
                            // must still cover the firing and its final reserve.
                            if (held.compareTo(BigInteger.valueOf(first)) < 0 ||
                                debit >= 0 && held.compareTo(due) < 0) times = BigInteger.ZERO;
                            else if (debit > 0) {
                                var loss = BigInteger.valueOf(debit);
                                times = held.subtract(BigInteger.valueOf(first)).divide(loss).add(BigInteger.ONE)
                                    .min(held.subtract(due).divide(loss)).min(times);
                            }
                    } else {
                        var after = need.subtract(times.multiply(BigInteger.valueOf(unit))).max(BigInteger.ZERO);
                        if (after.compareTo(gap) < 0) {
                            gap = after;
                            units = times;
                            selected = producer;
                        }
                        ports = null;
                    }
                } else if (producers != null) {
                    K key = debt.getKey();
                    if (gap.signum() > 0 && producers.hasNext()) {
                        producer = producers.next();
                        if (excluded.contains(producer.id())) continue;
                        long debit = producer.inputs().getOrDefault(key, 0L);
                        long proportional = debit - producer.configurationInputs().getOrDefault(key, 0L);
                        if (producer.executionOutputs().getOrDefault(key, 0L) > proportional)
                            firstGain = firstGain < 0 ? debit : Math.min(firstGain, debit);
                        if (debit > 0) continue;
                        unit = producer.outputs().getOrDefault(key, 0L);
                        if (unit <= 0) continue;
                        times = need.subtract(BigInteger.ONE).divide(BigInteger.valueOf(unit)).add(BigInteger.ONE);
                        ports = producer.inputs().entrySet().iterator();
                    } else {
                        if (selected != null) {
                            prefix.add(PlanStep.batch(selected.id(), units));
                            bindings.put(selected.id(), selected);
                            selected = null;
                        }
                        // A different producer may start a cheaper cycle before
                        // the target firing. Reuse that opening as the price box
                        // for the joint count/schedule search.
                        if (firstGain > 0) {
                            var loan = BigInteger.valueOf(firstGain).subtract(PlanningInventory.exactAmount(stock, key));
                            gap = gap.min(loan.max(BigInteger.ZERO));
                        } else if (firstGain == 0 && gap.signum() > 0) {
                            // Replenishment may be possible between firings. Project
                            // the first one after the usable prefix, then let the
                            // integer and ordering searches check the entire order.
                            var first = BigInteger.valueOf(firing.inputs().getOrDefault(key, 0L));
                            gap = first.subtract(PlanningInventory.exactAmount(stock, key))
                                    .subtract(need.subtract(gap)).max(BigInteger.ZERO).min(gap);
                        }
                        int cmp = gap.compareTo(debt.getValue());
                        if (cmp > 0) return true;
                        if (gap.signum() > 0) caps.put(key, gap);
                        improving |= cmp < 0;
                        producers = null;
                    }
                } else if (debts.hasNext()) {
                    debt = debts.next();
                    K key = debt.getKey();
                    if (target.equals(key) || external.contains(key)) return true;
                    var held = PlanningInventory.exactAmount(stock, key);
                    if (!firing.inputs().containsKey(key) && held.signum() == 0) return true;
                    gap = need = due(key).subtract(held).max(BigInteger.ZERO);
                    firstGain = -1;
                    producers = compiler.producers(key).iterator();
                } else {
                    if (!improving) return true;
                    inputs = new PlanningInventory.Changes<>(stock);
                    credit = caps.entrySet().iterator();
                    return false;
                }
            } while (budget.continueTurn());
            return false;
        }

        void begin(Map<K, Long> paid) {
            if (!prefix.isEmpty()) {
                prefix.add(new PlanStep.Batch(firing.id(), runs));
                bindings.put(firing.id(), firing);
                hint = new AllocationSearch.Candidate<>(new PlanStep.Sequence(prefix), bindings, target, amount,
                        paid, seeds, external, preserve, force, false, budget, started)
                        .countContract(compiler, excluded, seeds, external);
            } else startCounts();
        }
    }

    private void startCounts() {
        queue = new AnytimeQueue(budget);
        proposalLane = queue.add("material projection");
        queue.add("integer tree");
    }

    boolean reordering() { return queue == null && demand != null && demand.reordering(); }

    private boolean solveBox() {
        var lane = queue.select();
        if (lane == null) return true;
        try (var turn = lane.begin()) {
            budget.dispatch();
            if (lane == proposalLane) {
                if (demand == null)
                    demand = new CountProposals<>(compiler, target, amount, paid, external, null,
                            seeds, excluded, preserve, force, true, budget, started);
                if (!demand.step()) return false;
                word = demand.result();
                if (word == null) { demand.close(); demand = null; }
            } else {
                if (counts == null)
                    counts = new IntegerCountSearch<>(compiler, target, amount, paid, seeds,
                            external, excluded, preserve, force, budget, started);
                boolean done = counts.step();
                word = counts.confirmedPlan();
                if (word == null && !done) return false;
                // Both lanes solve the same delivery from stock + caps with
                // identical reserves and exclusions. A closed count partition
                // ends only this box. An exhausted search has no such effect.
                if (word == null && counts.confirmedInfeasible()) return true;
                if (word == null) { counts.close(); counts = null; }
            }
            lane.finish();
            return word != null;
        }
    }

    boolean step() {
        if (complete) return true;
        // Only the active worker enters the projection. Never attach to
        // original-stock channels or export a projected negative result.
        var before = budget.failureDetail();
        try (var scope = budget.projection()) {
            budget.checkpoint();
            return complete = advance();
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
            budget.failureDetail(before);
            return complete = true;
        }
    }

    private boolean advance() {
        if (supplied != null) {
            if (imports != null) {
                do {
                    budget.check();
                    if (imports.hasNext()) supplied.add(imports.next());
                    else if (prices.hasNext()) {
                        K key = prices.next();
                        if (!target.equals(key)) supplied.add(key);
                    } else {
                        imports = prices = null;
                        break;
                    }
                } while (budget.continueTurn());
                return false;
            }
            if (prefix != null) {
                if (!prefix.prepare()) return false;
            } else demand = new CountProposals<>(compiler, target, amount, stock, supplied, external,
                    seeds, excluded, preserve, force, true, budget, started);
            supplied = null;
            return false;
        }
        if (demand != null && queue == null) {
            if (!demand.step()) return false;
            if (demand.result() == null) return true;
            var assembly = demand.assembly();
            if (prefix != null) {
                if (!prefix.join(demand.result())) return false;
                assembly = prefix.joined;
                if (assembly == null || assembly.plan == null) return true;
            }
            proposal = assembly.plan;
            long bytes = assembly.witnessBytes();
            if (!budget.tryReserveSpare(bytes)) return true;
            retained = bytes;
            check = new RefillWitnessCheck<>(compiler, stock, external, seeds, excluded, force, budget);
            check.fromAssembly(assembly);
            if (prefix != null) { prefix.joined.close(); prefix = null; }
            demand.close();
            demand = null;
            opening = proposal.missingExact().entrySet().iterator();
            return false;
        }
        if (check != null && opening != null) {
            do {
                if (!opening.hasNext()) { opening = null; break; }
                budget.check();
                var key = opening.next().getKey();
                if (target.equals(key) || !terminals.contains(key)) return true;
            } while (budget.continueTurn());
            return false;
        }
        if (estimate != null && inputs == null) return estimate.step();
        if (inputs != null) {
            do {
                budget.compilationScan();
                if (credit.hasNext()) {
                    var item = credit.next();
                    if (item.getValue().signum() <= 0 || external.contains(item.getKey())) return true;
                    inputs.add(item.getKey(), item.getValue());
                } else {
                    paid = inputs.finish();
                    inputs = null;
                    if (estimate == null) startCounts();
                    else { estimate.begin(paid); estimate = null; }
                    return false;
                }
            } while (budget.continueTurn());
            return false;
        }
        if (queue != null || hint != null) {
            GraphPlan<K> candidate;
            if (hint != null) {
                if (!hint.step()) return false;
                candidate = hint.plan;
                if (candidate == null || !candidate.feasible()) {
                    hint.close();
                    hint = null;
                    startCounts();
                    return false;
                }
            } else {
                if (!solveBox()) return false;
                candidate = word;
                queue = null;
                if (candidate == null || !candidate.feasible()) return true;
            }
            long bytes = 1024L + 512L * candidate.recipes().size() +
                    320L * (candidate.initialExact().size() + candidate.seeds().size() + caps.size());
            if (!budget.tryReserveSpare(bytes)) return true;
            retained = bytes;
            word = candidate;
            if (demand != null) { demand.close(); demand = null; }
            if (counts != null) { counts.close(); counts = null; }
            if (hint != null) { hint.close(); hint = null; }
            opening = word.initialExact().entrySet().iterator();
            return false;
        }
        if (opening != null) {
            do {
                if (!opening.hasNext()) {
                    proposal = GraphPlan.ownedRefill(word, word.steps(), word.recipes(), word.initialExact(),
                            bill, bill.isEmpty() ? GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL :
                                    GraphPlan.Result.MISSING_INPUT, budget.nodes());
                    check = new RefillWitnessCheck<>(compiler, stock, external, seeds, excluded, force, budget);
                    opening = null;
                    return false;
                }
                budget.check();
                var item = opening.next();
                K key = item.getKey();
                if (external.contains(key)) continue;
                var shortfall = item.getValue().subtract(PlanningInventory.exactAmount(stock, key));
                if (shortfall.signum() <= 0) continue;
                int comparison = shortfall.compareTo(caps.getOrDefault(key, BigInteger.ZERO));
                if (comparison > 0) return true;
                if (comparison == 0) attained++;
                bill.put(key, shortfall);
            } while (budget.continueTurn());
            return false;
        }
        if (!check.reprice(proposal)) return false;
        if (check.accepted()) {
            result = proposal;
            if (check.netProduction(result)) result.markNetProductionVerified();
        }
        return true;
    }

    GraphPlan<K> result() { return result; }

    boolean atCap() { return result != null && !caps.isEmpty() && attained == caps.size(); }

    long takeCharge() {
        if (result == null) throw new IllegalStateException();
        long bytes = retained;
        retained = 0;
        return bytes;
    }

    @Override public void close() {
        if (prefix != null && prefix.joined != null) prefix.joined.close();
        prefix = null;
        if (hint != null) { hint.close(); hint = null; }
        if (demand != null) { demand.close(); demand = null; }
        if (counts != null) {
            try (var scope = budget.projection()) { counts.close(); }
            counts = null;
        }
        if (check != null) check.reset();
        check = null;
        inputs = null;
        budget.release(memory + retained);
        memory = retained = 0;
        complete = true;
    }
}
