// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Compressed scheduling of fixed integer counts, with exact small-multiset fallback. */
final class CountSchedule<K> implements AutoCloseable {

    enum Result {
        WITNESS,
        DEAD,
        UNKNOWN
    }

    private enum Order { STANDARD, FLOW, INDEXED }

    private final CountScheduleInput<K> model, owner;
    private final BigInteger[] fullCounts;
    private final int[] support;
    private final PlanningBudget budget;
    private final BigInteger[] original;
    private final boolean balancedFirst;
    private final Map<String, GraphRecipe<K>> recipes = new LinkedHashMap<>();
    private final List<SequenceSummary<K>> summaries = new ArrayList<>();
    private final Map<K, List<Integer>> consumers = new HashMap<>();
    private final Map<K, Map<Integer, BigInteger>> obligations = new HashMap<>();
    private long obligationBytes;
    private final Map<K, BigInteger> initialHeld = new LinkedHashMap<>();
    private final Map<K, BigInteger> held = new LinkedHashMap<>();
    private final List<PlanStep> program = new ArrayList<>(), pass = new ArrayList<>();
    private final Deque<State> pending = new ArrayDeque<>();
    private final Map<List<BigInteger>, List<BitSet>> seen = new HashMap<>();
    private PartialOrder<K> partialOrder;
    private long labels;
    private BigInteger[] remaining, used;
    private SummaryComputation<K> summarizing;
    private PlanStep passBody, witness;
    private boolean cannotRepeat, stalledOrder;
    private boolean hasActivationLoop;
    private int attempt, cursor, passes;
    private boolean exact, startupChecked, batchSensitive;
    private boolean limitedStart, recurrencePending;
    private int[] components;
    private int independentComponents;
    private long orderedAway;
    private Result result;
    private CountRecurrence<K> recurrence;
    private CountPeriodSchedule<K> period;
    private boolean periodTried;
    private boolean probedWindow, placedWindow, probing, pausedWindow;
    private enum SingleWord { EARLY, BLOCKED, AFTER_REPAIR }
    private SingleWord singleWord;
    private CountBoundedSchedule<K> bounded;
    private CountChainSchedule<K> chains;
    private boolean chainsTried;
    private boolean boundedTried;
    private int[] repairOrder;
    private int[] componentOrder;
    private CountScheduleReady<K> readyOrder;
    private Map<String, CountLotProjection.Quota> lotQuotas;

    CountSchedule<K> lotQuotas(Map<String, CountLotProjection.Quota> quotas) {
        if (!quotas.isEmpty()) this.lotQuotas = quotas;
        return this;
    }
    private CountScheduleTopology<K> topology;
    private boolean repairTried, repairingOrder, componentOrderTried;
    private boolean preferEnabled, reordered;
    private State exactMarking;
    private Expansion expanding;
    private List<SequenceSummary<K>> exactActions;
    private boolean reverseExact, reverseTried;
    private long memory, labelMemory, programMemory;
    private PlanStep.Batch[] lastBatch;
    private CountScheduleOrder<K> guidedOrder;
    private CountScheduleWord<K> word;
    private final BitSet fired;
    private boolean wordApplied, wordDisabled;
    private final BitSet visited = new BitSet();
    private boolean guidedTried, guiding;
    private boolean preferredOnly, unitRound;
    private long deferred, witnessBytes;
    private boolean declinedPause;
    private ReverseRepair reverseRepair;

    private enum WitnessSource {
        RECURRENCE,
        PERIOD,
        WINDOW,
        GREEDY,
        REVERSE_REPAIR,
        EXACT,
        BOUNDED,
        CHAINS
    }

    private WitnessSource witnessSource;
    private boolean rejectedWitness, retainWitness;

    // Only arithmetic on the exact word and original bindings transfers.
    // A period checks prefix inventory but does not independently count
    // the word. Never infer actual runs from the proposed integer vector.
    record Fold<K>(PlanStep word, Map<String, GraphRecipe<K>> bindings,
                   SequenceSummary<K> summary, PlanCountComputation counts) {
        long bytes() {
            return PlanVerification.Fold.bytesOf(summary) +
                    (counts == null ? 128L + 128L * bindings.size() : 384L + 448L * bindings.size());
        }
    }

    private final boolean foldForAssembly;
    private Fold<K> completed;

    // Relinquish this charge before the consumer attempts to retain
    // the arithmetic against its own workspace. Rejection drops it too.
    Fold<K> takeFold() {
        Fold<K> fold = completed;
        if (fold != null) {
            completed = null;
            memory -= fold.bytes();
            budget.release(fold.bytes());
        }
        return fold;
    }

    /** Completed physical scans, for an owning portfolio to interleave another
     * positive candidate without disposing this schedule's continuation. */
    int completedPasses() { return passes; }
    int emittedParts() { return program.size(); }
    boolean reconsiderOrder() { return attempt > 0 || stalledOrder; }

    CountSchedule(CountScheduleInput<K> model, BigInteger[] counts, PlanningBudget budget) {
        this(model, counts, budget, false);
    }

    CountSchedule(CountScheduleInput<K> model, BigInteger[] counts, PlanningBudget budget, boolean balancedFirst) {
        this(model, counts, budget, balancedFirst, Order.STANDARD);
    }

    static <K> CountSchedule<K> forFlow(CountScheduleInput<K> model, BigInteger[] counts, PlanningBudget budget,
                                        boolean balancedFirst) {
        return new CountSchedule<>(model, counts, budget, balancedFirst, Order.FLOW);
    }

    private record Support<K>(CountScheduleInput<K> model, BigInteger[] counts, int[] indices) {}

    // No valid word of a fixed multiset contains a zero-count action. Retain
    // the caller's coordinates for leases, failure feedback and exact counts.
    // Indexed hints keep their original order and membership arrays.
    private static <K> Support<K> project(CountScheduleInput<K> owner, BigInteger[] counts, int active,
                                          long ports, PlanningBudget budget) {
        long indices = 256L + 8L * counts.length + 32L * active;
        long extraKeys = Math.max(0, owner.goals.size() + ports - owner.keys.size());
        long cost = indices + CountScheduleInput.fixedBytes(active, owner.goals.size(), ports) + 128L * extraKeys;
        if (cost > 512L * (counts.length - active) || !budget.tryReserve(indices)) return null;
        CountScheduleInput<K> input = null;
        try {
            budget.operations(PlanningBudget.Operation.SCAN, 0, counts.length);
            var ids = new int[active];
            var rules = new ArrayList<GraphRecipe<K>>(active);
            var values = new BigInteger[active];
            for (int i = 0; i < counts.length; i++) if (counts[i].signum() != 0) {
                ids[rules.size()] = i;
                values[rules.size()] = counts[i];
                rules.add(owner.recipes.get(i));
            }
            input = CountScheduleInput.fixed(rules, owner.goals, owner.stock, owner.external, budget);
            if (input == null) return null;
            var view = new Support<>(input, values, ids);
            input.memory += indices;
            indices = 0;
            return view;
        } finally {
            if (indices != 0) {
                if (input != null) input.close();
                budget.release(indices);
            }
        }
    }

    private CountSchedule(CountScheduleInput<K> model, BigInteger[] counts, PlanningBudget budget,
                          boolean balancedFirst, Order order) {
        try (var costs = budget.trace(PlanningCostTrace.Stage.SCHEDULE)) {
            boolean ordered = order == Order.FLOW;
            this.owner = model;
            this.budget = budget;
            this.balancedFirst = balancedFirst;
            fired = model.graphMode == GraphMode.FULL ? new BitSet() : null;
            foldForAssembly = ordered && fired != null;
            fullCounts = counts.clone();
            long incidences = 0, inputs = 0, actions = 0, copies = 0;
            int least = Integer.MAX_VALUE;
            for (int i = 0; i < fullCounts.length; i++) {
                if (fullCounts[i].signum() == 0) continue;
                var rule = model.recipes.get(i);
                // Per-push effects belong only to bindings with actual runs.
                batchSensitive |= rule.batchSensitiveInputs();
                incidences += rule.inputs().size() + (long) rule.outputs().size();
                if (fired != null) {
                    actions++;
                    inputs += rule.inputs().size();
                    // A count wider than int cannot be a materialized window.
                    int count = fullCounts[i].bitLength() > 31 ? Integer.MAX_VALUE : fullCounts[i].intValue();
                    copies += count;
                    least = Math.min(least, count);
                }
                if (fullCounts[i].compareTo(BigInteger.ONE) > 0 && rule.inputs().size() == 1 &&
                        rule.outputs().size() == 1) {
                    var need = rule.inputs().entrySet().iterator().next();
                    hasActivationLoop |= rule.outputs().getOrDefault(need.getKey(), 0L) > need.getValue();
                }
            }
            var view = order == Order.INDEXED || fired == null || actions == 0 || actions == counts.length ? null :
                    project(model, fullCounts, (int) actions, incidences, budget);
            support = view == null ? null : view.indices();
            original = view == null ? fullCounts : view.counts();
            if (view != null) model = view.model();
            this.model = model;
            // Ordered flow recovery may finish in the whole-period scan.
            // Ordinary greedy summaries are not live until that scan yields.
            // A primitive count vector can still have a short physical word.
            // Compare its length to a scan of either side, then to a scan of
            // the whole incidence graph. Keep the cheap batch order first for
            // longer words. These estimates affect ordering only.
            if (fired != null) {
                if (copies <= Math.min(inputs, incidences - inputs)) singleWord = SingleWord.EARLY;
                else if (copies <= actions + incidences + model.keys.size()) singleWord = SingleWord.BLOCKED;
                else singleWord = SingleWord.AFTER_REPAIR;
            }
            deferred = 640L * incidences + 128L * model.keys.size();
            long bytes = 4096 + 512L * model.recipes.size();
            if (!ordered || fired == null || hasActivationLoop || original.length < 3) {
                bytes += deferred;
                deferred = 0;
            }
            try {
                if (!budget.tryReserve(bytes)) {
                    result = Result.UNKNOWN;
                    close();
                    return;
                }
                memory += bytes;
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
            if (deferred == 0) prepare();
            // The common repeat divides the least positive count. Even
            // with counts saturated above, ceil(copies / least) is a lower
            // bound on the length of a primitive word. Let the incidence
            // scan go first if even that many firings outnumber its ports.
            if (ordered) preferComponents(deferred > 0 && inputs > actions && incidences - inputs > actions &&
                    1 + (copies - 1) / least <= incidences);
        }
    }

    private void prepare() {
        try {
            SequenceSummary<K> inactive = SequenceSummary.empty();
            for (GraphRecipe<K> recipe : model.recipes) {
                if (original[summaries.size()].signum() == 0) {
                    summaries.add(inactive);
                    continue;
                }
                recipes.put(recipe.id(), recipe);
                SequenceSummary<K> summary = SequenceSummary.recipe(recipe);
                int index = summaries.size();
                summary.delta().forEach((key, amount) -> {
                    // A local schedule only observes recipe ports. Keeping
                    // the whole network inventory here made every order
                    // retry and exact-search state copy unrelated stock.
                    // Include returned/coproduct keys even if they are not
                    // constrained by the backward count-model closure.
                    BigInteger available = PlanningInventory.exactAmount(model.stock, key);
                    if (available.signum() != 0 && !initialHeld.containsKey(key))
                        initialHeld.put(key, available);
                    if (amount.signum() < 0 && !model.external.contains(key))
                        consumers.computeIfAbsent(key, unused -> new ArrayList<>()).add(index);
                });
                summaries.add(summary);
            }
            reset();
        } catch (RuntimeException | Error error) {
            close();
            throw error;
        }
    }

    /** Order the selected physical bindings, including only the active counts.
     * A failed order still leaves the ordinary schedule continuations intact. */
    CountSchedule<K> preferComponents() { return preferComponents(false); }

    private CountSchedule<K> preferComponents(boolean tryWindow) {
        if (result == null && model.graphMode == GraphMode.FULL && original.length > 1) {
            try {
                // One-key activation periods can be solved directly. A
                // dependency order adds no information within such a loop.
                if (hasActivationLoop) return this;
                // With both joins and co-products, the whole physical
                // window can settle the order before building a second
                // incidence graph. A miss or pause still gets the SCC scan.
                if (tryWindow && probeWindow(SingleWord.BLOCKED)) return this;
                topology = new CountScheduleTopology<>(model, original, budget, true).forOrdering();
            }
            catch (RuntimeException | Error failure) { close(); throw failure; }
        }
        return this;
    }

    /** One positive-only order requested by downstream state feedback.
     * Its owner retains the ordinary schedule continuation separately. */
    static <K> CountSchedule<K> preferred(CountScheduleInput<K> model, BigInteger[] counts,
                                        int[] order, PlanningBudget budget) {
        if (order.length != counts.length) throw new IllegalArgumentException("Incomplete recipe order");
        var seen = new BitSet(order.length);
        for (int index : order) {
            budget.check();
            if (index < 0 || index >= order.length || seen.get(index)) throw new IllegalArgumentException("Invalid recipe order");
            seen.set(index);
        }
        var work = new CountSchedule<>(model, counts, budget, false, Order.INDEXED);
        work.preferredOnly = true;
        work.startupChecked = true;
        work.repairingOrder = true;
        work.repairOrder = order.clone();
        return work;
    }

    /** Build a minimal turn first. Repetition, cumulative loss, the last
     * partial turn and all input checks use the ordinary count scheduler. */
    static <K> CountSchedule<K> unitRound(CountScheduleInput<K> model, BigInteger[] counts, PlanningBudget budget) {
        int[] order = new int[counts.length];
        for (int i = 0; i < order.length; i++) order[i] = i;
        var work = preferred(model, counts, order, budget);
        work.unitRound = true;
        return work.retainWitnessForAssembly();
    }

    long takeProgram() {
        if (result != Result.WITNESS || !retainWitness) throw new IllegalStateException("No retained program");
        long bytes = programMemory + witnessBytes;
        memory -= bytes;
        programMemory = witnessBytes = 0;
        return bytes;
    }

    /** Finish upstream components before exporting their startup stock. This
     * is an optional ordering of fixed counts, never an execution restriction. */
    static <K> CountSchedule<K> componentOrdered(CountScheduleInput<K> model, BigInteger[] counts,
                                                int[] components, PlanningBudget budget) {
        return ordered(model, counts, components, budget, false, null);
    }

    /** Independent candidate: share competing cyclic inputs instead of
     * exporting their entire available batch through the first enabled rule. */
    static <K> CountSchedule<K> componentBalanced(CountScheduleInput<K> model, BigInteger[] counts,
                                                 int[] components, PlanningBudget budget) {
        return ordered(model, counts, components, budget, true, null);
    }

    static <K> CountSchedule<K> componentOrdered(CountScheduleInput<K> model, BigInteger[] counts,
                                                  CountScheduleTopology<K> topology, PlanningBudget budget) {
        return ordered(model, counts, topology.membership(), budget, false, topology);
    }

    static <K> CountSchedule<K> componentBalanced(CountScheduleInput<K> model, BigInteger[] counts,
                                                  CountScheduleTopology<K> topology, PlanningBudget budget) {
        return ordered(model, counts, topology.membership(), budget, true, topology);
    }

    private static <K> CountSchedule<K> ordered(CountScheduleInput<K> model, BigInteger[] counts,
                                                int[] components, PlanningBudget budget,
                                                boolean balanced, CountScheduleTopology<K> topology) {
        long bytes = 64L * counts.length;
        if (!budget.tryReserve(bytes)) return new CountSchedule<>(model, counts, budget, true);
        try {
            var work = new CountSchedule<>(model, counts, budget, balanced, Order.INDEXED);
            work.preferredOnly = true;
            work.startupChecked = true;
            work.repairingOrder = true;
            if (work.result == null) {
                work.componentOrder = components;
                work.memory += bytes; bytes = 0;
                try {
                    // The readiness index already walks the groups in order. The
                    // sorted permutation is only consumed by the plain scan.
                    work.readyOrder = topology == null ?
                            new CountScheduleReady<>(work.summaries, components, model.external, counts, budget) :
                            new CountScheduleReady<>(work.summaries, topology, model.external, counts, budget);
                    if (!work.readyOrder.available()) {
                        work.readyOrder.close();
                        work.readyOrder = null;
                        final int[] ranks = topology == null ? components : topology.result();
                        work.componentOrder = ranks;
                        Integer[] indices = new Integer[counts.length];
                        for (int i = 0; i < indices.length; i++) { budget.check(); indices[i] = i; }
                        Arrays.sort(indices, (a, b) -> { budget.check(); return Integer.compare(ranks[a], ranks[b]); });
                        work.repairOrder = Arrays.stream(indices).mapToInt(Integer::intValue).toArray();
                    } else if (balanced && model.graphMode == GraphMode.FULL)
                        work.readyOrder.preferCompleteBatches();
                } catch (RuntimeException | Error failure) { work.close(); throw failure; }
            }
            return work;
        } finally { budget.release(bytes); }
    }

    boolean step() {
        try (var costs = budget.trace(PlanningCostTrace.Stage.SCHEDULE);
             var cache = partialOrder == null ? null : budget.retained(partialOrder)) {
            return stepMeasured();
        }
    }

    /** The first productive scan visits each selected action at most once.
     * Finishing it or checking an existing word does not start an order retry. */
    boolean deliveringOrder() {
        return checkingOrder() || passes == 0 && !pass.isEmpty() && !reconsiderOrder()
                && !repairingOrder && !guiding && !rejectedWitness;
    }

    boolean checkingOrder() {
        return period != null && !pausedWindow && period.checkingOrder();
    }

    private boolean stepMeasured() {
        if (result != null) return true;
        budget.check();
        if (reverseRepair != null) {
            do {
                if (reverseRepair.step()) return true;
                if (reverseRepair == null) return false;
                budget.check();
            } while (budget.continueTurn());
            return false;
        }
        if (period != null && !pausedWindow) {
            if (word != null && period.checkingOrder()) {
                word.close();
                word = null;
                wordDisabled = true;
            }
            if (!period.step()) {
                // A forced prefix may need many copies just to start the
                // next operation. Try the cheap batched scan before reserving
                // and placing the larger word. Keep the existing allowance.
                if (probing && passes == 0 && !declinedPause &&
                        (readyOrder != null || deferred > 0) && period.widening()) {
                    pausedWindow = true;
                    budget.note("count_schedule_window", "deferred_expansion");
                }
                return false;
            }
            boolean blocked = period.blockedEndpoint();
            witness = period.witness();
            boolean fromWindow = period.windowWitness();
            if (fromWindow && retainWitness) {
                witnessBytes = period.takeProgram();
                memory += witnessBytes;
            }
            var fold = retainWitness && foldForAssembly ? period.fold() : null;
            if (!retainWitness || !period.keepAfterProposal()) {
                period.close(); period = null;
            }
            if (blocked) return finish(Result.DEAD);
            if (fold != null && budget.tryReserve(fold.bytes())) {
                completed = fold;
                memory += fold.bytes();
            }
            if (probing) {
                probing = false;
                if (witness == null) return false;
            }
            if (witness != null) {
                witnessSource = fromWindow ? WitnessSource.WINDOW : WitnessSource.PERIOD;
                return finish(Result.WITNESS);
            }
            return nextAttempt();
        }
        if (chains != null) {
            if (!chains.step()) return false;
            witness = chains.witness();
            if (witness != null) { witnessSource = WitnessSource.CHAINS; return finish(Result.WITNESS); }
            chains.close();
            chains = null;
        }
        if (bounded != null) {
            if (!bounded.step()) return false;
            witness = bounded.witness();
            witnessSource = WitnessSource.BOUNDED;
            Result outcome = bounded.result();
            bounded.close();
            bounded = null;
            return finish(outcome);
        }
        if (deferred > 0 && topology == null) preferComponents();
        if (topology != null) {
            if (!topology.step()) return false;
            if (deferred > 0) {
                topology.seal();
                if (!pausedWindow && topology.available() && topology.largestGroup() > original.length / 2 && probeWindow())
                    return false;
                if (!budget.tryReserve(deferred)) {
                    // Keep the live probe if a concurrent greedy pass cannot
                    // fit. Once it ends, a blocked order can still try the pass
                    // after releasing the window and component maps.
                    if (pausedWindow) {
                        pausedWindow = false;
                        declinedPause = true;
                        return false;
                    }
                    topology.close();
                    topology = null;
                    if (!budget.tryReserve(deferred)) {
                        result = Result.UNKNOWN;
                        close();
                        return true;
                    }
                }
                memory += deferred;
                deferred = 0;
                prepare();
            }
            if (topology != null && topology.available()) {
                readyOrder = new CountScheduleReady<>(summaries, topology, model.external, original, budget);
                if (!readyOrder.available()) { readyOrder.close(); readyOrder = null; }
                else {
                    // A declined retry leaves the blocked marking for normal repair.
                    if (!program.isEmpty()) reset();
                    componentOrderTried = true;
                    readyOrder.lots(model.recipes, lotQuotas);
                }
            }
            // A whole-word probe indexes every action. Prefer it when a
            // single feedback component accounts for most of that work.
            // Multiple smaller components retain the cheap topological scan.
            boolean coupled = readyOrder != null && topology.largestGroup() > original.length / 2;
            if (topology != null) topology.close();
            topology = null;
            if (coupled && !pausedWindow && probeWindow()) return false;
        }
        if (!startupChecked && readyOrder == null) {
            startupChecked = true;
            if (blockedEndpoint(false)) return finish(Result.DEAD);
            if (model.graphMode == GraphMode.FULL && !batchSensitive && original.length >= 3) {
                // Any partially funded grant can force unit-by-unit
                // interleaving, even with several independent starters.
                // Leave full lots intact for the normal bulk scan.
                if (limitedStart) recurrence = new CountRecurrence<>(model, original, summaries, budget);
                else recurrencePending = true;
            }
        }
        if (recurrence != null) {
            if (!recurrence.step()) return false;
            witness = recurrence.witness();
            recurrence.close();
            recurrence = null;
            if (recurrencePending) {
                recurrencePending = false;
                if (witness == null) return nextAttempt();
            }
            if (witness != null) {
                witnessSource = WitnessSource.RECURRENCE;
                return finish(Result.WITNESS);
            }
        }
        if (exact) return exactStep();
        if (summarizing != null) {
            if (!summarizing.step()) return false;
            SequenceSummary<K> summary = summarizing.result();
            summarizing = null;
            BigInteger extra = null;
            for (int i = nextUsed(0); i < used.length; i = nextUsed(i + 1)) {
                BigInteger bound = remaining[i].divide(used[i]);
                extra = extra == null ? bound : extra.min(bound);
            }
            BigInteger countExtra = extra == null ? BigInteger.ZERO : extra;
            extra = limit(summary, countExtra);
            if (extra.signum() > 0) {
                apply(summary, extra);
                for (int i = nextUsed(0); i < used.length; i = nextUsed(i + 1))
                    consumeRepeat(i, used[i].multiply(extra));
            }
            if (!reserveProgram(extra)) return finish(Result.UNKNOWN);
            // The witnessed period can reference this pass again. Keep one
            // shared body so the codec stores its outgoing edges only once.
            if (extra.signum() == 0) program.add(passBody);
            else program.add(PlanStep.repeat(passBody, extra.add(BigInteger.ONE)));
            // One fixed scan order can split a resource-return cycle over
            // several passes. Join only witnessed passes, then check the full
            // prefix and remaining multiset before skipping any future work.
            if (extra.signum() == 0 && countExtra.signum() > 0 && !rejectedWitness && !wordDisabled) {
                if (word == null) word = new CountScheduleWord<>(summaries, original, budget, fired);
                var jump = word.observe(summary, used, remaining, held, model.external);
                if (jump != null) {
                    long bytes = 128L + 16L * jump.passes() + 16L * ((jump.copies().bitLength() + 62L) / 63);
                    if (!budget.tryReserve(bytes)) { word.close(); }
                    else {
                        memory += bytes; programMemory += bytes;
                        budget.operations(PlanningBudget.Operation.SCAN, 0, jump.passes());
                        apply(jump.summary(), jump.copies());
                        for (int i = word.nextActive(0); i < remaining.length; i = word.nextActive(i + 1)) {
                            budget.check();
                            consumeRepeat(i, jump.counts()[i].multiply(jump.copies()));
                        }
                        program.add(PlanStep.repeat(jump.body(program), jump.copies()));
                        wordApplied = true;
                        budget.note("count_schedule_word", "witnessed_passes=" + jump.passes() + "; extra_copies=" + jump.copies());
                        word.reset();
                    }
                }
            } else if (word != null) word.reset();
            // A completely discharged local period is one component of
            // this scan. Its repetitions cannot require a retry of the
            // preceding components, nor borrow a future action's quota.
            if (extra.signum() > 0 && groupedRepeat() && readyOrder.groupCompleted()) {
                clearPass();
                return false;
            }
            return finishPass();
        }
        if (cursor < model.recipes.size()) {
            int count = model.recipes.size(), orders = Math.min(4, count);
            int variant = attempt % (2 * orders), mode = attempt / (2 * orders);
            if (!balancedFirst && mode < 3) mode = (mode + 2) % 3;
            int rotation = variant % orders;
            int recipe = (cursor++ + rotation) % count;
            if (variant >= orders) recipe = count - 1 - recipe;
            if (repairingOrder && readyOrder == null && !preferredOnly) recipe = repairOrder[cursor - 1];
            if (readyOrder != null) {
                recipe = readyOrder.choose(held, remaining, visited);
                if (recipe < 0) { cursor = count; return false; }
                visited.set(recipe);
            } else if (preferredOnly) {
                // An activation/producer late in the order can enable an
                // earlier preferred rule. Reconsider ready rules immediately;
                // do not let later rules destroy its physical eligibility.
                int unavailable = -1;
                int component = Integer.MAX_VALUE;
                if (componentOrder != null) for (int index : repairOrder) {
                    budget.check();
                    if (remaining[index].signum() > 0) { component = componentOrder[index]; break; }
                }
                for (int index : repairOrder) {
                    budget.check();
                    if (visited.get(index)) continue;
                    if (componentOrder != null && (remaining[index].signum() == 0 || componentOrder[index] != component)) continue;
                    if (unavailable < 0) unavailable = index;
                    if (remaining[index].signum() > 0 && limit(summaries.get(index), remaining[index]).signum() > 0) {
                        unavailable = index; break;
                    }
                }
                if (unavailable < 0) { cursor = count; return false; }
                recipe = unavailable;
                visited.set(recipe);
            }
            if (guiding) {
                recipe = guidedOrder.choose(held, remaining, visited);
                if (recipe == CountScheduleOrder.PENDING) { cursor--; return false; }
                if (recipe < 0) { cursor = count; return false; }
                visited.set(recipe);
            }
            BigInteger runs = readyOrder != null ? readyOrder.availableRuns() :
                    limit(summaries.get(recipe), remaining[recipe]);
            if (readyOrder != null && !preferredOnly) {
                runs = readyOrder.periodLimit(runs, recipe, remaining, original);
            } else if (readyOrder != null && balancedFirst && fired != null) {
                runs = readyOrder.residualLot(runs, remaining[recipe]);
            }
            // Maximal batches can drain a shared cycle resource into one branch
            // before its competing producer runs. Try leaving some funded work
            // for that branch; only the resulting exact witness is accepted.
            if (unitRound && passes == 0) runs = runs.min(BigInteger.ONE);
            else if (mode == 0 && runs.signum() > 0) runs = share(recipe, runs);
            else if (mode == 1 && runs.signum() > 0) runs = runs.divide(BigInteger.TWO).max(BigInteger.ONE);
            else if (mode == 3) runs = runs.min(BigInteger.ONE);
            if (guiding && runs.signum() > 0) runs = guidedOrder.batch(recipe, runs, held, remaining);
            if (runs.signum() > 0) {
                if (!reserveProgram(runs)) return finish(Result.UNKNOWN);
                apply(summaries.get(recipe), runs, recipe);
                remaining[recipe] = remaining[recipe].subtract(runs);
                if (readyOrder != null) {
                    readyOrder.consumed(remaining[recipe]);
                    // A second copy must pay for every fired batch again.
                    if ((!preferredOnly || balancedFirst && fired != null) &&
                            remaining[recipe].compareTo(runs) < 0) cannotRepeat = true;
                }
                used[recipe] = used[recipe].add(runs);
                if (fired != null) fired.set(recipe);
                pass.add(batch(recipe, runs));
            }
            return false;
        }
        if (pass.isEmpty()) {
            if (done()) {
                witness = new PlanStep.Sequence(program);
                witnessSource = WitnessSource.GREEDY;
                return finish(Result.WITNESS);
            }
            if (wordApplied) return nextAttempt();
            if (readyOrder != null && !preferredOnly) {
                if (probeWindow(SingleWord.BLOCKED)) return false;
                return nextAttempt();
            }
            // A sink may have spent the only startup stock before an upstream
            // cycle could return it. Retry once in component order. Readiness
            // still checks every port and a failed order proves nothing.
            if (fired != null && batchSensitive && !componentOrderTried && !preferredOnly &&
                    !guiding && !repairTried && !rejectedWitness && !program.isEmpty()) {
                componentOrderTried = true;
                topology = CountScheduleTopology.batchOrder(model, original, budget);
                return false;
            }
            if (!guiding && !repairTried && prepareRepairOrder()) {
                repairingOrder = true;
                reset();
                if (fired != null && !preferredOnly && !batchSensitive && !rejectedWitness) {
                    long bytes = 512L + 48L * original.length + 320L * model.keys.size();
                    if (budget.tryReserve(bytes)) {
                        memory += bytes;
                        programMemory += bytes;
                        reverseRepair = new ReverseRepair();
                    }
                }
                return false;
            }
            return nextAttempt();
        }
        if (cannotRepeat) {
            // The first copy has already been applied action by action.
            // This pass cannot occur in any repeated word either.
            if (!reserveProgram(BigInteger.ZERO)) return finish(Result.UNKNOWN);
            // Keep the individual physical batches without another nested
            // repeat-of-one for the optimizer and verifier to walk.
            program.addAll(pass);
            if (word != null) word.reset();
            return finishPass();
        }
        passBody = new PlanStep.Sequence(pass);
        summarizing = SummaryComputation.borrowed(passBody, recipes, budget);
        return false;
    }

    private int nextUsed(int start) {
        if (fired != null) {
            int index = fired.nextSetBit(start);
            return index < 0 ? used.length : index;
        }
        while (start < used.length && used[start].signum() == 0) start++;
        return start;
    }

    private boolean groupedRepeat() {
        return componentOrder != null && readyOrder != null && fired != null;
    }

    private void consumeRepeat(int recipe, BigInteger actionCount) {
        remaining[recipe] = remaining[recipe].subtract(actionCount);
        if (groupedRepeat()) readyOrder.consumed(remaining[recipe]);
        if (!obligations.isEmpty()) {
            for (var e : summaries.get(recipe).delta().entrySet()) {
                budget.check();
                if (e.getValue().signum() >= 0) continue;
                var amounts = obligations.get(e.getKey());
                if (amounts != null) amounts.merge(shareGroup(recipe), e.getValue().multiply(actionCount), BigInteger::add);
            }
        }
    }

    private void clearPass() {
        cannotRepeat = false;
        passBody = null;
        pass.clear();
        if (fired != null) {
            for (int i = nextUsed(0); i < used.length; i = nextUsed(i + 1)) used[i] = BigInteger.ZERO;
            fired.clear();
        } else Arrays.fill(used, BigInteger.ZERO);
        cursor = 0;
        visited.clear();
    }

    private boolean finishPass() {
        clearPass();
        boolean stalled = readyOrder != null && readyOrder.nextPass();
        if (done()) {
            witness = new PlanStep.Sequence(program);
            witnessSource = WitnessSource.GREEDY;
            return finish(Result.WITNESS);
        }
        // A nonempty scan strictly decreased at least one remaining count.
        // Notify the owner of slow progress without discarding this prefix.
        passes++;
        if (stalled && !wordApplied) {
            stalledOrder = true;
            probeWindow();
        }
        return false;
    }

    // Suspend rather than reset the scan. On a failed probe both the
    // current marking and the complete ordinary search remain available.
    private boolean probeWindow() { return probeWindow(SingleWord.EARLY); }

    private boolean probeWindow(SingleWord opportunity) {
        if (pausedWindow) {
            pausedWindow = false;
            return true;
        }
        if (placedWindow || periodTried || fired == null || preferredOnly || original.length < 3) return false;
        // A pass that still paid a batch may be a long productive scan.
        // Only an empty ready pass promotes the BLOCKED class.
        boolean whole = singleWord == SingleWord.EARLY || singleWord == opportunity;
        if (probedWindow && !whole) return false;
        probedWindow = true;
        if (whole) singleWord = null;
        period = new CountPeriodSchedule<>(model, original, budget, false);
        if (!period.probeWindow(whole ? BigInteger.ONE : BigInteger.TWO)) {
            period.close();
            period = null;
            return false;
        }
        probing = placedWindow = true;
        return true;
    }

    private BigInteger limit(SequenceSummary<K> summary, BigInteger maximum) {
        if (maximum.signum() == 0) return maximum;
        // Every net loss is part of the prefix requirement. Output-only
        // ports cannot limit a batch. Avoid building a set per scan.
        for (var requirement : summary.required().entrySet()) {
            K key = requirement.getKey();
            if (model.external.contains(key)) continue;
            budget.check();
            BigInteger available = held.getOrDefault(key, BigInteger.ZERO);
            if (available.compareTo(requirement.getValue()) < 0) return BigInteger.ZERO;
            maximum = SequenceSummary.batchLimit(maximum, available, requirement.getValue(), summary.delta(key));
        }
        return maximum;
    }

    // Physical leaves are immutable. Share repeated firings of the same
    // size across passes without coalescing dispatches or changing order.
    // Index only once the program itself pays at least the array's size.
    private PlanStep batch(int recipe, BigInteger runs) {
        String id = model.recipes.get(recipe).id();
        if (runs.bitLength() > 63) return PlanStep.batch(id, runs);
        if (lastBatch == null && !program.isEmpty()) {
            long bytes = 24L + 8L * original.length;
            if (bytes <= programMemory && bytes <= budget.availableBytes() && budget.tryReserve(bytes)) {
                memory += bytes;
                programMemory += bytes;
                lastBatch = new PlanStep.Batch[original.length];
            }
        }
        var last = lastBatch == null ? null : lastBatch[recipe];
        if (last != null && last.runs() == runs.longValue()) return last;
        var step = new PlanStep.Batch(id, runs.longValueExact());
        if (lastBatch != null) lastBatch[recipe] = step;
        return step;
    }

    private boolean reserveProgram(BigInteger copies) {
        long bytes = 256L + 96L * (copies.bitLength() / 63);
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        programMemory += bytes;
        return true;
    }

    private BigInteger share(int recipe, BigInteger maximum) {
        // A single live recipe in the component already has its limit
        // from the full physical input check. No peer can claim its share.
        if (componentOrder != null && readyOrder != null && model.graphMode == GraphMode.FULL &&
                (readyOrder.soleConsumer() || readyOrder.orderedLot())) return maximum;
        for (var delta : summaries.get(recipe).delta().entrySet()) {
            if (delta.getValue().signum() >= 0) continue;
            List<Integer> peers = consumers.getOrDefault(delta.getKey(), List.of());
            if (peers.size() < 2) continue;
            BigInteger consumption = consumption(recipe, delta.getKey(), peers);
            if (consumption.signum() > 0) {
                var stock = held.getOrDefault(delta.getKey(), BigInteger.ZERO);
                var share = stock.multiply(remaining[recipe]).divide(consumption).max(BigInteger.ONE);
                maximum = readyOrder == null || initialHeld.containsKey(delta.getKey()) ? maximum.min(share) :
                        readyOrder.roundLimit(delta.getKey(), maximum, share, remaining[recipe], stock, consumption, delta.getValue());
            }
        }
        return maximum;
    }

    private int shareGroup(int recipe) {
        return componentOrder == null || model.graphMode != GraphMode.FULL ? 0 : componentOrder[recipe];
    }

    private BigInteger consumption(int recipe, K key, List<Integer> peers) {
        int group = shareGroup(recipe);
        var amounts = obligations.get(key);
        if (amounts != null) return amounts.getOrDefault(group, BigInteger.ZERO);
        long bytes = 224L + 128L * peers.size();
        if (budget.tryReserve(bytes)) {
            obligationBytes += bytes;
            memory += bytes;
            amounts = new HashMap<>();
            obligations.put(key, amounts);
        }
        var total = BigInteger.ZERO;
        for (int peer : peers) {
            budget.check();
            int id = shareGroup(peer);
            if (amounts == null && id != group || remaining[peer].signum() == 0) continue;
            BigInteger units = summaries.get(peer).delta(key).negate().multiply(remaining[peer]);
            if (amounts != null) amounts.merge(id, units, BigInteger::add);
            if (group == id) total = total.add(units);
        }
        return total;
    }

    private void clearObligations() {
        if (obligationBytes != 0) {
            obligations.clear();
            budget.release(obligationBytes);
            memory -= obligationBytes;
            obligationBytes = 0;
        }
    }

    private void apply(SequenceSummary<K> summary, BigInteger copies) {
        apply(summary, copies, -1);
    }

    private void apply(SequenceSummary<K> summary, BigInteger copies, int recipe) {
        for (var delta : summary.delta().entrySet()) if (!model.external.contains(delta.getKey())) {
            budget.check();
            var key = delta.getKey();
            var unit = delta.getValue();
            held.put(key, ExactAmounts.addProduct(held.getOrDefault(key, BigInteger.ZERO), unit, copies));
            if (recipe >= 0 && unit.signum() < 0 && !obligations.isEmpty()) {
                var amounts = obligations.get(key);
                if (amounts != null) amounts.merge(shareGroup(recipe), unit.multiply(copies), BigInteger::add);
            }
            if (readyOrder != null && delta.getValue().signum() > 0) readyOrder.changed(delta.getKey());
        }
    }

    private void reset() {
        clearObligations();
        if (word != null) word.reset();
        wordApplied = false;
        if (fired != null) fired.clear();
        remaining = original.clone();
        used = new BigInteger[original.length];
        Arrays.fill(used, BigInteger.ZERO);
        held.clear();
        held.putAll(initialHeld);
        program.clear();
        lastBatch = null;
        pass.clear();
        passBody = null;
        cannotRepeat = false;
        budget.release(programMemory);
        memory -= programMemory;
        programMemory = 0;
        passes = cursor = 0;
        visited.clear();
        if (readyOrder != null) readyOrder.reset();
    }

    private boolean done() {
        return Arrays.stream(remaining).allMatch(value -> value.signum() == 0);
    }

    // In a real word each first firing needs its gross inputs. Grant every
    // positive gain but ignore all competing losses. A limited first grant
    // below postpones only copies that require an additional receipt.
    // The resulting stock dominates every reachable prefix at closure.
    // Reversing a word swaps its ports and starts at its exact final stock.
    // Failure in either direction rules out just this physical multiset.
    private boolean blockedEndpoint(boolean reverse) {
        if (batchSensitive) return false;
        record Need(int recipe, BigInteger quantity) {}
        var byAmount = Comparator.comparing(Need::quantity);
        Map<K, PriorityQueue<Need>> waiting = new HashMap<>();
        int[] missing = new int[original.length];
        var ready = new ArrayDeque<Integer>();
        Map<K, BigInteger> upper = new HashMap<>(initialHeld);
        if (reverse) {
            for (int i = 0; i < original.length; i++) {
                if (original[i].signum() == 0) continue;
                for (var t : summaries.get(i).delta().entrySet()) {
                    budget.operation(PlanningBudget.Operation.SCAN, 0);
                    upper.merge(t.getKey(), t.getValue().multiply(original[i]), BigInteger::add);
                }
            }
        }
        int pending = 0;
        for (int i = 0; i < original.length; i++) {
            budget.check();
            if (original[i].signum() == 0) continue;
            var recipe = model.recipes.get(i);
            for (var input : (reverse ? recipe.outputs() : recipe.inputs()).entrySet()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                K key = input.getKey();
                if (model.external.contains(key) ||
                        upper.getOrDefault(key, BigInteger.ZERO).compareTo(BigInteger.valueOf(input.getValue())) >= 0) continue;
                waiting.computeIfAbsent(key, k -> new PriorityQueue<>(byAmount)).add(new Need(i, BigInteger.valueOf(input.getValue())));
                missing[i]++;
            }
            if (missing[i] == 0) ready.addLast(i);
            else pending++;
        }
        BigInteger[] residual = null;
        while (pending > 0 && !ready.isEmpty()) {
            int i = ready.removeFirst();
            var recipe = model.recipes.get(i);
            var debits = reverse ? recipe.outputs() : recipe.inputs();
            var credits = reverse ? recipe.inputs() : recipe.outputs();
            var grant = original[i];
            if (residual != null && residual[i] != null) grant = residual[i];
            else if (fired != null && !grant.equals(BigInteger.ONE)) {
                // With debit d and return r < d, firing n times needs at
                // least n*(d-r)+r receipts including the opening stock.
                // Observe one limiting port. On reaching its next threshold
                // freely credit the rest, even if still short elsewhere.
                // Thus every action enters the queue at most twice.
                K watch = null;
                BigInteger threshold = null;
                for (var input : debits.entrySet()) {
                    budget.operation(PlanningBudget.Operation.SCAN, 0);
                    K key = input.getKey();
                    if (model.external.contains(key)) continue;
                    long returned = credits.getOrDefault(key, 0L);
                    long loss = input.getValue() - returned;
                    if (loss <= 0) continue;
                    var tokens = upper.get(key);
                    var debit = BigInteger.valueOf(input.getValue());
                    var change = BigInteger.valueOf(-loss);
                    budget.operation(PlanningBudget.Operation.INTEGER, tokens.bitLength());
                    var copies = SequenceSummary.batchLimit(grant, tokens, debit, change);
                    if (copies.equals(grant)) continue;
                    grant = copies;
                    watch = key;
                    threshold = debit.subtract(copies.multiply(change));
                }
                if (watch != null) {
                    if (!reverse) limitedStart = true;
                    if (residual == null) residual = new BigInteger[original.length];
                    residual[i] = original[i].subtract(grant);
                    pending++;
                    missing[i]++;
                    waiting.computeIfAbsent(watch, k -> new PriorityQueue<>(byAmount)).add(new Need(i, threshold));
                }
            }
            for (var out : credits.entrySet()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                var queue = waiting.get(out.getKey());
                long gain = out.getValue() - debits.getOrDefault(out.getKey(), 0L);
                if (gain <= 0) continue;
                var amount = upper.merge(out.getKey(), BigInteger.valueOf(gain).multiply(grant), BigInteger::add);
                while (queue != null && !queue.isEmpty() && amount.compareTo(queue.peek().quantity()) >= 0) {
                    budget.operation(PlanningBudget.Operation.SCAN, 0);
                    int next = queue.remove().recipe();
                    if (--missing[next] == 0) {
                        pending--;
                        ready.addLast(next);
                    }
                }
            }
        }
        return pending > 0;
    }

    private boolean nextAttempt() {
        if (pausedWindow) {
            pausedWindow = false;
            return false;
        }
        if (readyOrder != null && !preferredOnly) {
            readyOrder.close();
            readyOrder = null;
            reset();
            return false;
        }
        if (wordApplied) {
            // An exact repeated word may change later greedy choices. Failure
            // or downstream rejection still owes the original, unskipped scan.
            wordDisabled = true;
            reset();
            return false;
        }
        if (preferredOnly) return finish(Result.UNKNOWN);
        if (recurrencePending) {
            recurrence = new CountRecurrence<>(model, original, summaries, budget);
            return false;
        }
        // A short-period candidate precedes general order retries only
        // when the physical scan and recurrence have both failed.
        if (!periodTried && model.graphMode == GraphMode.FULL) {
            if (fired != null && blockedEndpoint(true)) return finish(Result.DEAD);
            periodTried = true;
            period = new CountPeriodSchedule<>(model, original, budget, placedWindow);
            if (probedWindow && !placedWindow && singleWord != null) period.beforeComponents();
            return false;
        }
        if (!guidedTried && !smallMultiset()) {
            guidedTried = true;
            guidedOrder = new CountScheduleOrder<>(model, summaries, budget);
            if (guidedOrder.available()) {
                guiding = true;
                repairingOrder = false;
                reset();
                budget.note("count_schedule_order", "ready_unlock_and_return_pools; candidate_only");
                return false;
            }
        }
        guiding = false;
        if (guidedOrder != null) {
            guidedOrder.close();
            guidedOrder = null;
        }
        // A guided attempt is additional. It does not replace any of the old
        // rotations, batching modes or exact scheduling continuations.
        repairingOrder = false;
        boolean early = ++attempt < orderVariants();
        if (early && (rejectedWitness || attempt != 2 || !smallMultiset())) {
            reset();
            return false;
        }
        // Preserve established ordering/batching candidates before constructing
        // another witness that downstream assembly may need to reject.
        if (!chainsTried && !smallMultiset()) {
            chainsTried = true;
            chains = new CountChainSchedule<>(model, original, budget);
            return false;
        }
        // Only exhaustive exploration may turn a scheduling failure into a
        // counterexample. A greedy failure, depth cap, or memory cap never does.
        if (batchSensitive) return finish(Result.UNKNOWN);
        components = independentComponents();
        BitSet activeComponents = new BitSet();
        for (int i = 0; i < original.length; i++) if (original[i].signum() > 0) {
            activeComponents.set(components[i]);
        }
        independentComponents = activeComponents.cardinality();
        // Marking, bit sets and component/priority workspace. Pair rows are paid on demand.
        long bytes = 4096 + 64L * original.length;
        if (!budget.tryReserve(bytes)) {
            if (!early) return finish(Result.UNKNOWN);
            independentComponents = 0;
            reset();
            return false;
        }
        memory += bytes;
        partialOrder = new PartialOrder<>(summaries, budget);
        exactActions = summaries;
        preferEnabled = !smallMultiset();
        List<BigInteger> counts = List.copyOf(Arrays.asList(original));
        if (!remember(counts, new BitSet())) return finish(Result.UNKNOWN);
        pending.add(new State(counts, new BitSet(), null, -1));
        exact = true;
        return false;
    }

    /**
     * A forward prefix can spend a shared input on the wrong branch. Try
     * the other end of the same fixed multiset before the forward repair.
     * For a firing with input a, output b and gain g, its inverse requires
     * b and adds -g. Thus a legal reverse word starting at stock + sum(g*n)
     * runs forward from the original stock in reverse order. No counts or
     * bindings are changed. Only the forward proposal goes to verification.
     */
    private final class ReverseRepair {
        private final Map<K, BigInteger> outstanding = new HashMap<>();
        private final Integer[] order = new Integer[original.length];
        private int active, kept, last, previousLength;
        private boolean initialized;

        boolean step() {
            if (!initialized) {
                if (cursor < original.length) {
                    int i = cursor++;
                    if (original[i].signum() > 0) {
                        order[active++] = i;
                        move(i, original[i]);
                    }
                    return false;
                }
                for (var value : held.values()) {
                    budget.check();
                    if (value.signum() < 0) return decline();
                }
                // Settle smaller lots first, leaving the larger producers
                // available to absorb variation in later reverse passes.
                Arrays.sort(order, 0, active, (i, j) -> {
                    budget.check();
                    return original[i].compareTo(original[j]);
                });
                initialized = true;
                cursor = 0;
            }
            if (cursor == active) {
                if (kept == 0) {
                    reverseRepair = null;
                    Collections.reverse(program);
                    witness = new PlanStep.Sequence(program);
                    witnessSource = WitnessSource.REVERSE_REPAIR;
                    budget.note("count_schedule_repair", "reverse_sweep_witness");
                    return finish(Result.WITNESS);
                }
                if (last == program.size()) return decline();
                // Do not unroll a stationary word. Leave it to the existing
                // forward / period machinery, which can represent repeats.
                int length = program.size() - last;
                if (kept == active && length == previousLength && repeated(length)) return decline();
                previousLength = length;
                last = program.size();
                active = kept;
                cursor = kept = 0;
            }
            int i = order[cursor++];
            var runs = available(i);
            if (runs.signum() > 0) {
                if (!reserveProgram(runs)) return decline();
                move(i, runs.negate());
                remaining[i] = remaining[i].subtract(runs);
                program.add(PlanStep.batch(model.recipes.get(i).id(), runs));
            }
            if (remaining[i].signum() > 0) order[kept++] = i;
            return false;
        }

        private boolean repeated(int length) {
            for (int i = last; i < program.size(); i++) {
                budget.check();
                if (!program.get(i).equals(program.get(i - length))) return false;
            }
            return true;
        }

        private BigInteger available(int i) {
            var runs = remaining[i];
            for (var port : model.recipes.get(i).outputs().entrySet()) {
                budget.check();
                var key = port.getKey();
                if (model.external.contains(key)) continue;
                var stock = held.getOrDefault(key, BigInteger.ZERO);
                var debit = BigInteger.valueOf(port.getValue());
                if (stock.compareTo(debit) < 0) return BigInteger.ZERO;
                var gain = summaries.get(i).delta(key);
                if (gain.signum() <= 0 || runs.equals(BigInteger.ONE)) continue;
                runs = SequenceSummary.batchLimit(runs, stock, debit, gain.negate());
                // Divide contested stock in proportion to the pending net gains.
                var total = outstanding.get(key);
                if (stock.compareTo(total) < 0)
                    runs = runs.min(stock.multiply(remaining[i]).divide(total).max(BigInteger.ONE));
            }
            return runs;
        }

        private void move(int i, BigInteger count) {
            for (var item : summaries.get(i).delta().entrySet()) {
                budget.check();
                var key = item.getKey();
                var gain = item.getValue();
                if (model.external.contains(key) || gain.signum() == 0) continue;
                held.put(key, ExactAmounts.addProduct(held.getOrDefault(key, BigInteger.ZERO), gain, count));
                if (gain.signum() > 0)
                    outstanding.put(key, ExactAmounts.addProduct(outstanding.getOrDefault(key, BigInteger.ZERO), gain, count));
            }
        }

        private boolean decline() {
            reverseRepair = null;
            reset();
            return false;
        }
    }

    private boolean prepareRepairOrder() {
        repairTried = true;
        // A failed initial marking offers no consumed-resource feedback.
        if (program.isEmpty() || smallMultiset()) return false;
        BitSet preferred = traceSuppliers(false);
        if (preferred.isEmpty()) return false;
        repairOrder = new int[original.length];
        int at = 0;
        for (int i = 0; i < original.length; i++) if (preferred.get(i)) repairOrder[at++] = i;
        for (int i = 0; i < original.length; i++) if (!preferred.get(i)) repairOrder[at++] = i;
        boolean changed = false;
        int orders = Math.min(4, original.length), variant = attempt % (2 * orders);
        for (int i = 0; i < repairOrder.length; i++) {
            int previous = (i + variant % orders) % original.length;
            if (variant >= orders) previous = original.length - 1 - previous;
            changed |= repairOrder[i] != previous;
        }
        if (changed) budget.note("count_schedule_repair", "preferred_recipes=" + preferred.cardinality());
        return changed;
    }

    // Four batch policies, two directions and the starting rotations used
    // by the greedy scans. This comparison only changes exploration order.
    private int orderVariants() { return 8 * Math.min(4, original.length); }

    private long labelBytes() { return 160L + 48L * original.length; }

    private boolean smallMultiset() {
        if (batchSensitive) return false;
        // Compare the upper bound on distinct markings to the port
        // visits of the greedy policies at unit firing granularity. This
        // only orders proposals. Each actual label still buys its memory.
        long room = budget.availableBytes() / labelBytes(), states = 1, visits = 0;
        for (int i = 0; i < original.length; i++) if (original[i].signum() > 0) {
            budget.check();
            var count = original[i];
            if (count.bitLength() > 63 || count.longValue() >= room / states) return false;
            states *= count.longValue() + 1;
            var action = summaries.get(i);
            long ports = 1L + action.required().size() + action.delta().size();
            visits = count.longValue() > (room - visits) / ports ? room : visits + count.longValue() * ports;
        }
        return visits > 0 && (states - 1) / orderVariants() < visits;
    }

    /** Failure feedback uses the owner's original coordinates, including
     * zero-count columns that could supply an entirely unused opening chain.
     * Reordering a fixed multiset uses just its own active producers. Neither
     * closure is a cut or an inventory infeasibility proof. */
    BitSet failureRegion() {
        return reverseExact || remaining == null || summaries.size() != original.length
                ? new BitSet() : traceSuppliers(true);
    }

    private BitSet traceSuppliers(boolean repairCounts) {
        var view = repairCounts ? owner : model;
        BitSet region = new BitSet();
        long bytes = 1024L + 32L * view.recipes.size();
        for (int i = 0; i < view.recipes.size(); i++) {
            budget.check();
            if (!repairCounts && original[i].signum() == 0) continue;
            var recipe = view.recipes.get(i);
            // Inputs require a seen-key set and queue. Only outputs
            // allocate a producer list and recipe indices.
            long row = 96L * recipe.inputs().size() + 192L * recipe.outputs().size();
            if (bytes > Long.MAX_VALUE - row) return region;
            bytes += row;
        }
        if (!budget.tryReserve(bytes)) return region;
        try {
            Set<K> missing = new LinkedHashSet<>();
            for (int i = 0; i < remaining.length; i++) if (remaining[i].signum() > 0) {
                for (var input : summaries.get(i).required().entrySet()) {
                    budget.check();
                    if (!view.external.contains(input.getKey()) &&
                            held.getOrDefault(input.getKey(), BigInteger.ZERO).compareTo(input.getValue()) < 0) {
                        missing.add(input.getKey());
                        if (repairCounts) region.set(support == null ? i : support[i]);
                    }
                }
            }
            if (missing.isEmpty()) return region;
            var suppliers = new HashMap<K, List<Integer>>();
            // A returned catalyst is not a source for its own first use.
            for (int i = 0; i < view.recipes.size(); i++) {
                if (!repairCounts && original[i].signum() == 0) continue;
                var recipe = view.recipes.get(i);
                for (var output : recipe.outputs().entrySet()) {
                    budget.check();
                    K key = output.getKey();
                    if (!view.external.contains(key) && output.getValue() > recipe.inputs().getOrDefault(key, 0L))
                        suppliers.computeIfAbsent(key, unused -> new ArrayList<>(1)).add(i);
                }
            }
            BitSet traced = new BitSet();
            var pendingKeys = new ArrayDeque<>(missing);
            while (!pendingKeys.isEmpty()) for (int i : suppliers.getOrDefault(pendingKeys.removeFirst(), List.of())) {
                budget.check();
                if (traced.get(i)) continue;
                traced.set(i);
                region.set(i);
                for (K key : view.recipes.get(i).inputs().keySet()) {
                    budget.check();
                    if (!view.external.contains(key) && missing.add(key)) pendingKeys.addLast(key);
                }
            }
            return region;
        } finally {
            budget.release(bytes);
        }
    }

    private boolean exactStep() {
        if (expanding != null) return expandState();
        if (pending.isEmpty()) return finish(Result.DEAD);
        State state = pending.removeLast();
        if (state.counts.stream().allMatch(value -> value.signum() == 0)) {
            var path = new ArrayList<PlanStep>();
            for (State current = state; current.parent != null; current = current.parent)
                path.add(new PlanStep.Batch(model.recipes.get(current.recipe).id(), 1));
            if (!reverseExact) Collections.reverse(path);
            witness = new PlanStep.Sequence(path);
            witnessSource = WitnessSource.EXACT;
            return finish(Result.WITNESS);
        }
        // A direct child differs by exactly one firing in the current
        // direction. Other paths restart from the unique initial marking.
        var previous = exactMarking;
        exactMarking = null;
        if (previous != null && state.parent == previous) {
            apply(exactActions.get(state.recipe), BigInteger.ONE);
        } else {
            held.clear();
            held.putAll(initialHeld);
            budget.operations(PlanningBudget.Operation.SCAN, 0, original.length);
            for (int i = 0; i < original.length; i++) {
                var count = reverseExact ? state.counts.get(i) : original[i].subtract(state.counts.get(i));
                if (count.signum() != 0) apply(summaries.get(i), count);
            }
        }
        exactMarking = state;
        expanding = new Expansion(state);
        return expandState();
    }

    private boolean expandState() {
        if (!expanding.step()) return false;
        expanding = null;
        if (result != null) return finish(Result.UNKNOWN);
        return pending.isEmpty() && finish(Result.DEAD);
    }

    /** One marking owns its closure, ranking and sleeping alternatives
     * across turns. A suspended expansion is never an empty search queue. */
    private final class Expansion {
        final State state;
        final BitSet active = new BitSet(), available = new BitSet(), sleeping;
        final List<State> children = new ArrayList<>();
        final List<Integer> order = new ArrayList<>();
        PartialOrder<K>.Closure closure;
        int position, component = -1, scoring, next;
        long[] scores;
        boolean ready;

        Expansion(State state) {
            this.state = state;
            sleeping = (BitSet) state.sleeping.clone();
        }

        boolean step() {
            while (position < original.length) {
                int i = position++;
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                if (state.counts.get(i).signum() > 0) {
                    if (component < 0) component = components[i];
                    if (component != components[i]) orderedAway++;
                    else {
                        active.set(i);
                        if (limit(exactActions.get(i), BigInteger.ONE).signum() > 0) available.set(i);
                    }
                }
                if (budget.yieldRequested()) return false;
            }
            if (!ready) {
                if (closure == null) closure = partialOrder.new Closure(active, available,
                        key -> held.getOrDefault(key, BigInteger.ZERO), model.external);
                BitSet persistent = closure.step();
                if (persistent == null) return false;
                closure = null;
                persistent.andNot(sleeping);
                orderedAway += available.cardinality() - persistent.cardinality();
                for (int i = persistent.nextSetBit(0); i >= 0; i = persistent.nextSetBit(i + 1)) order.add(i);
                if (preferEnabled && order.size() > 1) scores = new long[original.length];
                ready = true;
            }
            if (scores != null) {
                while (scoring < order.size()) {
                    int i = order.get(scoring++);
                    scores[i] = enabledScore(i, state.counts, active);
                    if (scoring > 1 && scores[i] > scores[order.get(scoring - 2)]) reordered = true;
                    if (budget.yieldRequested()) return false;
                }
                order.sort((a, b) -> {
                    budget.operation(PlanningBudget.Operation.SCAN, 0);
                    return Long.compare(scores[b], scores[a]);
                });
                scores = null;
            }
            while (next < order.size()) {
                int i = order.get(next++);
                var counts = new ArrayList<>(state.counts);
                counts.set(i, counts.get(i).subtract(BigInteger.ONE));
                var frozen = List.copyOf(counts);
                BitSet childSleep = partialOrder.after(sleeping, i);
                sleeping.set(i);
                if (remember(frozen, childSleep)) children.add(new State(frozen, childSleep, state, i));
                if (result != null) return true;
                if (budget.yieldRequested() && next < order.size()) return false;
            }
            for (int i = children.size() - 1; i >= 0; i--) pending.addLast(children.get(i));
            return true;
        }
    }

    /** Prefer firings that keep the remaining startup requirements funded. No order is excluded. */
    private long enabledScore(int action, List<BigInteger> counts, BitSet active) {
        long score = 0;
        for (int other = active.nextSetBit(0); other >= 0; other = active.nextSetBit(other + 1)) {
            if (other == action && counts.get(other).equals(BigInteger.ONE)) continue;
            int support = 1024;
            for (var input : exactActions.get(other).required().entrySet()) {
                budget.check();
                if (model.external.contains(input.getKey())) continue;
                BigInteger amount = held.getOrDefault(input.getKey(), BigInteger.ZERO).add(exactActions.get(action).delta(input.getKey()));
                if (amount.compareTo(input.getValue()) < 0)
                    support = Math.min(support, amount.max(BigInteger.ZERO).multiply(BigInteger.valueOf(1024)).divide(input.getValue()).intValue());
            }
            score += support;
        }
        return score;
    }

    private boolean remember(List<BigInteger> counts, BitSet sleeping) {
        List<BitSet> previous = seen.get(counts);
        if (previous != null && previous.stream().anyMatch(old -> PartialOrder.subset(old, sleeping))) return false;
        long bytes = labelBytes();
        if (!budget.tryReserve(bytes)) {
            result = Result.UNKNOWN;
            return false;
        }
        memory += bytes;
        labelMemory += bytes;
        labels++;
        // A marking reached with MORE sleeping actions must not suppress a
        // later arrival that can explore additional orders.
        if (previous == null) seen.put(counts, previous = new ArrayList<>());
        previous.removeIf(old -> PartialOrder.subset(sleeping, old));
        previous.add((BitSet) sleeping.clone());
        return true;
    }

    private record State(List<BigInteger> counts, BitSet sleeping, State parent, int recipe) {}

    private int[] independentComponents() {
        int[] root = new int[original.length];
        for (int i = 0; i < root.length; i++) root[i] = i;
        Map<K, Integer> touched = new HashMap<>();
        for (int i = 0; i < original.length; i++) if (original[i].signum() > 0) {
            Set<K> keys = new HashSet<>(model.recipes.get(i).inputs().keySet());
            keys.addAll(model.recipes.get(i).outputs().keySet());
            for (K key : keys) {
                budget.check();
                Integer other = touched.putIfAbsent(key, i);
                if (other != null) {
                    int a = component(root, i), b = component(root, other);
                    root[Math.max(a, b)] = Math.min(a, b);
                }
            }
        }
        for (int i = 0; i < root.length; i++) root[i] = component(root, i);
        return root;
    }

    private static int component(int[] root, int id) {
        while (root[id] != id) {
            root[id] = root[root[id]];
            id = root[id];
        }
        return id;
    }

    PlanStep witness() {
        return witness;
    }

    Result result() {
        return result;
    }

    boolean resumableIn(CountScheduleInput<K> owner, PlanningBudget request) {
        return this.owner == owner && budget == request && !balancedFirst && !batchSensitive && result == null && memory != 0;
    }

    /** Exact original coordinates; the owner keeps the immutable model and request scope. */
    boolean sameCounts(BigInteger[] counts) {
        if (counts.length != fullCounts.length) return false;
        for (int i = 0; i < fullCounts.length; i++) {
            budget.check();
            if (!fullCounts[i].equals(counts[i])) return false;
        }
        return true;
    }

    /** The recipient owns the returned reservation. Only an exhausted
     * original multiset is excluded, never a face or a failed ordering. */
    long publishConflict(Collection<CountConflict> recipient) {
        if (result != Result.DEAD) return 0;
        long bytes = 256L + 768L * fullCounts.length;
        for (var count : fullCounts) {
            budget.check();
            bytes += (count.bitLength() + 7L) / 8;
        }
        if (!budget.tryReserve(bytes)) return 0;
        boolean retained = false;
        try {
            var fixed = new ArrayList<ExactLinearProgram.Constraint>();
            for (int i = 0; i < fullCounts.length; i++) {
                budget.check();
                fixed.add(CountConflict.bound(i, fullCounts[i], false));
                if (fullCounts[i].signum() > 0) fixed.add(CountConflict.bound(i, fullCounts[i], true));
            }
            retained = recipient.add(new CountConflict(fixed));
            return retained ? bytes : 0;
        } finally {
            if (!retained) budget.release(bytes);
        }
    }

    BigInteger[] counts() {
        budget.charge(fullCounts.length);
        return fullCounts.clone();
    }

    /** Assembly can reject an executable ordering without rejecting its count vector. */
    CountSchedule<K> retainWitnessForAssembly() {
        retainWitness = true;
        return this;
    }

    /** Assembly can reject an executable ordering without rejecting its count vector. */
    boolean retryAfterRejectedWitness() {
        if (result != Result.WITNESS || memory == 0) return false;
        takeFold();
        rejectedWitness = true;
        result = null;
        witness = null;
        budget.note("count_schedule_order", "assembly_rejected; same_counts_alternative_order");
        switch (witnessSource) {
            case RECURRENCE -> {
                // A deferred recurrence already consumed the first greedy attempt.
                if (limitedStart) reset();
                else nextAttempt();
            }
            case PERIOD, REVERSE_REPAIR -> reset();
            case WINDOW -> {
                // The whole-period proposal preempted either a ready
                // scan or a component search. Preserve its alternatives.
                placedWindow = true;
                memory -= witnessBytes;
                budget.release(witnessBytes);
                witnessBytes = 0;
                if (periodTried) period = new CountPeriodSchedule<>(model, original, budget, true);
            }
            case CHAINS -> {
                chains.close();
                chains = null;
                reset();
                nextAttempt();
            }
            case GREEDY -> nextAttempt();
            case EXACT -> {
                // Continue remaining prefixes. Marking/POR deduplication is
                // exact for executability, not for inferred seed requirements.
            }
            case BOUNDED -> finish(Result.UNKNOWN);
        }
        return result == null;
    }

    private boolean finish(Result value) {
        // Once any ordering was executable, exhausting other orderings must
        // not create a count-wide impossibility certificate. Seed/force checks
        // may distinguish prefixes collapsed by the scheduling state cache.
        if (value == Result.DEAD && rejectedWitness) value = Result.UNKNOWN;
        if (value == Result.UNKNOWN && exact && preferEnabled && reordered && !reverseExact) {
            // A refused label is a local memory failure. Retry with a fresh
            // sleep set under the unchanged request account.
            budget.note("count_schedule_order", "preferred_cutoff; labels=" + labels + "; original_order_retained");
            preferEnabled = false;
            if (restartExact()) return false;
        }
        if (value == Result.UNKNOWN && exact && !reverseTried && prepareReverse()) return false;
        if (value == Result.UNKNOWN && !boundedTried && !preferredOnly) {
            boundedTried = true;
            bounded = new CountBoundedSchedule<>(model, original, budget);
            if (bounded.result() == null) {
                result = null;
                return false;
            }
            bounded.close();
            bounded = null;
        }
        result = value;
        if (exact) budget.note("count_schedule_por", "components=" + independentComponents +
                "; states=" + seen.size() + "; sleep_labels=" + labels + "; independent_interleavings_skipped=" + orderedAway +
                "; reverse=" + reverseExact + "; result=" + value);
        // Assembly retains the schedule, but no completed candidate needs this
        // optional word workspace. A rejected acceleration retries without it.
        if (word != null) { word.close(); word = null; }
        // The caller may reject this prefix after exact seed/production
        // assembly. Keep its reservation until accepted, retried, or closed.
        if (value != Result.WITNESS || !retainWitness) close();
        return true;
    }

    private void clearLabels() {
        expanding = null;
        exactMarking = null;
        pending.clear();
        seen.clear();
        budget.release(labelMemory);
        memory -= labelMemory;
        labelMemory = 0;
        labels = 0;
    }

    private boolean restartExact() {
        clearLabels();
        result = null;
        List<BigInteger> counts = List.copyOf(Arrays.asList(original));
        if (!remember(counts, new BitSet())) return false;
        pending.add(new State(counts, new BitSet(), null, -1));
        return true;
    }

    private boolean prepareReverse() {
        reverseTried = true;
        // Reverse activation needs the released labels to buy its new rows.
        clearLabels();
        partialOrder.close();
        long incidences = summaries.stream().mapToLong(summary -> summary.required().size() + summary.delta().size()).sum();
        if (incidences > (Long.MAX_VALUE - 1024L) / 384L) return false;
        long bytes = 1024L + 384L * incidences;
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        var actions = new ArrayList<SequenceSummary<K>>();
        for (var summary : summaries) {
            Map<K, BigInteger> need = new LinkedHashMap<>(), delta = new LinkedHashMap<>(), peak = new LinkedHashMap<>();
            for (K key : summary.keys()) {
                budget.check();
                BigInteger change = summary.delta(key).negate();
                BigInteger required = summary.required(key).add(summary.delta(key));
                if (required.signum() > 0) need.put(key, required);
                delta.put(key, change);
                peak.put(key, change.max(BigInteger.ZERO));
            }
            actions.add(new SequenceSummary<>(need, delta, peak));
        }
        exactActions = actions;
        reverseExact = preferEnabled = true;
        partialOrder = new PartialOrder<>(actions, budget);
        budget.note("count_schedule_order", "reverse_fixed_multiset; original_prefix_verification_required");
        return restartExact();
    }

    @Override
    public void close() {
        if (partialOrder != null) partialOrder.close();
        partialOrder = null;
        expanding = null;
        pending.clear();
        seen.clear();
        exactMarking = null;
        completed = null;
        reverseRepair = null;
        if (topology != null) { topology.close(); topology = null; }
        if (period != null) { period.close(); period = null; }
        if (readyOrder != null) { readyOrder.close(); readyOrder = null; }
        if (word != null) { word.close(); word = null; }
        if (chains != null) { chains.close(); chains = null; }
        if (guidedOrder != null) {
            guidedOrder.close();
            guidedOrder = null;
        }
        if (bounded != null) {
            bounded.close();
            bounded = null;
        }
        if (summarizing != null) summarizing.close();
        summarizing = null;
        if (recurrence != null) {
            recurrence.close();
            recurrence = null;
        }
        if (support != null) model.close();
        lastBatch = null;
        budget.release(memory);
        memory = 0;
        labelMemory = 0;
        programMemory = 0;
    }
}
