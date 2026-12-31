// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Improve the opening of a fixed, verified word. For each unpaid cyclic
 * coordinate, share one compiled component between bounded prefix recovery
 * and changes of carrier. A failed bound only closes the tighter box.
 * All words go back through normal assembly and the request's payment book.
 */
final class CountTransfers<K> implements AutoCloseable {
    private enum Phase { ROOT, DISCOVER, INPUTS, OUTPUTS, CYCLES, SUPPLY, SEARCH, JOIN, ASSEMBLE, DONE }
    private final GraphCompiler<K> compiler;
    private final GraphPlan<K> base;
    private final RefillProducerOrder<K> order;
    private final Map<K, Long> stock, mandatory;
    private final Set<K> external;
    private final Set<String> excluded;
    private final boolean force, explore;
    private boolean exchangeOnly;
    private final PlanningBudget budget;
    private final Iterator<K> roots;
    private Phase phase = Phase.ROOT;
    private K root;
    private int rank;
    private BigInteger missing;
    private Map<String, GraphRecipe<K>> recipes, bindings;
    private List<GraphRecipe<K>> transitions;
    private Deque<RefillProducerOrder<K>.Node> pending;
    private Set<K> visited, domain, trialExternal;
    private Iterator<RefillProducerOrder<K>.Source> sources;
    private Iterator<K> ports;
    private Iterator<GraphRecipe<K>> suffix;
    private GraphRecipe<K> recipe;
    private Map<K, BigInteger> supplied, goals;
    private BackwardCoverability<K> searching;
    private AnytimeQueue race;
    private AnytimeQueue.Ticket boundLane, recovery, exchange;
    private CountOpeningBounds<K> bounds;
    private CountTransferCycles<K> cycling;
    private PlanStep prefix;
    private AllocationSearch.Candidate<K> assembly;
    private boolean offered, trading, suffixOfBase;
    private RefillRepeatSizing<K> sizing;
    private BackwardCoverability.Action<K> action;
    private BigInteger endpoint, funded, interior;
    private int nextAction, corner;
    private long memory;

    CountTransfers(GraphCompiler<K> compiler, GraphPlan<K> base, RefillProducerOrder<K> order,
                   Map<K, Long> stock, Map<K, Long> mandatory, Set<K> external, Set<String> excluded,
                   boolean force, boolean explore, boolean exchangeOnly, PlanningBudget budget) {
        this.compiler = compiler;
        this.base = base;
        this.order = order;
        this.stock = stock;
        this.mandatory = mandatory;
        this.external = external;
        this.excluded = excluded;
        this.force = force;
        this.explore = explore;
        this.exchangeOnly = exchangeOnly;
        this.budget = budget;
        roots = base.missingExact().keySet().iterator();
    }

    AllocationSearch.Candidate<K> proposal() { return offered ? assembly : null; }

    // Resume the same predecessor search only after the attempted word
    // has been independently priced. An incomparable payment is visible,
    // but cannot tighten its box just by reducing the chosen coordinate.
    void reviewed(GraphPlan<K> paid) {
        if (!offered) throw new IllegalStateException("No pending transfer");
        offered = false;
        if (!trading) {
            if (paid != null && paid.steps() == assembly.witness) {
                var payment = paid.missingExact().getOrDefault(root, BigInteger.ZERO);
                if (searching.improveOpening(payment)) {
                    supplied.put(root, available(root).add(payment).subtract(BigInteger.ONE));
                    startBound();
                } else stopRecovery();
            } else if (!searching.resumeAfterRejection()) stopRecovery();
        }
        assembly.close();
        assembly = null;
        phase = Phase.SEARCH;
    }

    void prioritize(RefillEffort effort) {
        if (effort == RefillEffort.OPEN) return;
        if (effort != RefillEffort.EXCHANGE &&
                !(phase == Phase.SEARCH && recovery != null && race.readyPeers() == 1)) return;
        exchangeOnly = true;
        if (phase == Phase.SEARCH && searching != null) stopRecovery();
    }

    private void exchanges() {
        race = new AnytimeQueue(budget);
        exchange = race.add(cycling);
        phase = Phase.SEARCH;
    }

    boolean step() {
        budget.checkpoint();
        if (offered) throw new IllegalStateException("Unreviewed transfer");
        switch (phase) {
            case DONE -> { return true; }
            case CYCLES -> {
                if (!cycling.step()) return false;
                if (exchangeOnly) { exchanges(); return false; }
                reserve(1024L + 384L * domain.size());
                supplied = new LinkedHashMap<>();
                goals = new LinkedHashMap<>();
                trialExternal = new HashSet<>();
                ports = domain.iterator();
                phase = Phase.SUPPLY;
                return false;
            }
            case SEARCH -> {
                var lane = race.select();
                if (lane == null) {
                    endRoot();
                    return false;
                }
                try (var turn = lane.begin()) {
                    budget.dispatch();
                    if (lane == boundLane) {
                        if (bounds.step()) {
                            if (bounds.blocked()) stopRecovery();
                            else closeBounds();
                        }
                    } else if (lane == exchange) {
                        if (sizing != null) {
                            if (sizing.step()) {
                                funded = sizing.result();
                                sizing = null;
                            }
                        } else choose();
                    } else if (searching.step()) {
                        if (searching.result() != BackwardCoverability.Result.WITNESS) stopRecovery();
                        else join(searching.witness(), false);
                    }
                }
                return false;
            }
            case ASSEMBLE -> {
                if (!assembly.step()) return false;
                offered = true;
                if (assembly.plan == null) reviewed(null);
                return false;
            }
            default -> { }
        }
        do {
            budget.check();
            switch (phase) {
                case ROOT -> {
                    if (!roots.hasNext()) {
                        phase = Phase.DONE;
                        return true;
                    }
                    root = roots.next();
                    var node = order.get(root);
                    if (node == null || !node.cycle || external.contains(root)) break;
                    missing = base.missingExact().get(root);
                    rank = node.rank;
                    reserve(768);
                    recipes = new LinkedHashMap<>();
                    transitions = new ArrayList<>();
                    pending = new ArrayDeque<>();
                    visited = new HashSet<>();
                    domain = new LinkedHashSet<>();
                    pending.add(node);
                    visited.add(root);
                    phase = Phase.DISCOVER;
                }
                case DISCOVER -> {
                    if (sources != null && sources.hasNext()) {
                        recipe = sources.next().recipe;
                        if (recipes.containsKey(recipe.id()) || recipe.batchSensitiveInputs()) break;
                        var bound = base.recipes().get(recipe.id());
                        if (bound != null && !bound.equals(recipe)) break;
                        reserve(224L + 128L * (recipe.inputs().size() + (long) recipe.outputs().size()));
                        recipes.put(recipe.id(), recipe);
                        transitions.add(recipe);
                        ports = recipe.inputs().keySet().iterator();
                        phase = Phase.INPUTS;
                    } else if (!pending.isEmpty()) sources = pending.removeFirst().sources.iterator();
                    else if (recipes.isEmpty() || visited.size() < 2) endRoot();
                    else {
                        cycling = new CountTransferCycles<>(recipes, visited, root, budget);
                        phase = Phase.CYCLES;
                        return false;
                    }
                }
                case INPUTS, OUTPUTS -> {
                    if (ports.hasNext()) {
                        K key = ports.next();
                        domain.add(key);
                        if (phase == Phase.INPUTS) {
                            var node = order.get(key);
                            if (node != null && node.cycle && node.rank == rank && visited.add(key)) pending.addLast(node);
                        }
                    } else if (phase == Phase.INPUTS) {
                        ports = recipe.outputs().keySet().iterator();
                        phase = Phase.OUTPUTS;
                    } else phase = Phase.DISCOVER;
                }
                case SUPPLY -> {
                    if (exchangeOnly) { exchanges(); return false; }
                    if (ports.hasNext()) {
                        K key = ports.next();
                        BigInteger have = available(key).add(key.equals(root)
                                ? missing.subtract(BigInteger.ONE) : base.missingExact().getOrDefault(key, BigInteger.ZERO));
                        BigInteger need = base.initialExact().getOrDefault(key, BigInteger.ZERO);
                        if (force && key.equals(base.target())) need = need.max(have);
                        supplied.put(key, have);
                        goals.put(key, need);
                        if (external.contains(key) && !(force && key.equals(base.target()))) trialExternal.add(key);
                    } else {
                        searching = new BackwardCoverability<>(transitions, supplied, goals, trialExternal,
                                cycling.actions(), budget, true);
                        searching.priceOpening(root, available(root));
                        race = new AnytimeQueue(budget);
                        recovery = race.add(searching);
                        startBound();
                        exchange = race.add(cycling);
                        return false;
                    }
                }
                case JOIN -> {
                    if (suffix != null && suffix.hasNext()) {
                        var source = suffix.next();
                        bindings.putIfAbsent(source.id(), source);
                    } else {
                        if (suffixOfBase) {
                            suffixOfBase = false;
                            suffix = transitions.iterator();
                            break;
                        }
                        suffix = null;
                        assembly = new AllocationSearch.Candidate<>(new PlanStep.Sequence(List.of(prefix, base.steps())),
                                bindings, base.target(), base.amount(), stock, base.seeds(), external,
                                base.preserveSeeds(), force, true, budget, System.nanoTime(), compiler.mode())
                                .countContract(compiler, excluded, mandatory, null);
                        phase = Phase.ASSEMBLE;
                        return false;
                    }
                }
                default -> throw new IllegalStateException("Unexpected transfer state");
            }
        } while (budget.continueTurn());
        return false;
    }

    private BigInteger available(K key) { return PlanningInventory.exactAmount(stock, key); }

    private void join(PlanStep word, boolean trading) {
        prefix = word;
        this.trading = trading;
        if (bindings == null) {
            reserve(128L + 96L * (base.recipes().size() + (long) recipes.size()));
            bindings = new LinkedHashMap<>();
            suffixOfBase = true;
            suffix = base.recipes().values().iterator();
        }
        phase = Phase.JOIN;
    }

    // For a repeated physical prefix the exact opening for each key is
    // piecewise affine. Quote first activation, full coverage and the
    // current stock breakpoint before streaming interior repetitions.
    private void choose() {
        budget.check();
        if (action == null) {
            var cycles = cycling.actions();
            int primitive = nextAction - cycles.size();
            if (primitive == cycling.primitives().size()) {
                exchange.finish();
                return;
            }
            var move = primitive < 0 ? cycles.get(nextAction) : cycling.primitives().get(primitive);
            nextAction++;
            var summary = move.summary();
            var gain = summary.delta(root);
            var gap = base.initialExact().get(root).subtract(summary.required(root).max(available(root)));
            if (gain.signum() <= 0 || gap.signum() <= 0 || force && summary.delta(base.target()).signum() < 0) return;
            action = move;
            endpoint = CheckedAmounts.ceilDiv(gap, gain);
            sizing = new RefillRepeatSizing<>(summary, base, stock, external, force, false, budget);
            interior = BigInteger.ONE;
            corner = 0;
            return;
        }
        BigInteger runs;
        if (corner == 0) {
            corner++;
            runs = BigInteger.ONE;
        } else if (corner == 1) {
            corner++;
            if (endpoint.equals(BigInteger.ONE)) { action = null; return; }
            runs = endpoint;
        } else if (corner == 2) {
            corner++;
            if (funded.compareTo(BigInteger.ONE) <= 0 || funded.compareTo(endpoint) >= 0) return;
            runs = funded;
        } else if (corner == 3) {
            corner++;
            // The first unfunded repetition buys a different
            // resource. The funded corner alone misses that trade.
            runs = funded.add(BigInteger.ONE);
            if (runs.compareTo(BigInteger.ONE) <= 0 || runs.compareTo(endpoint) >= 0) return;
        } else {
            if (!explore || (interior = interior.add(BigInteger.ONE)).compareTo(endpoint) >= 0) {
                action = null;
                return;
            }
            if (interior.equals(funded) || interior.equals(funded.add(BigInteger.ONE))) return;
            runs = interior;
        }
        join(PlanStep.repeat(action.program(), runs), true);
    }

    private void startBound() {
        closeBounds();
        bounds = new CountOpeningBounds<>(transitions, goals, supplied, trialExternal, budget);
        boundLane = race.add(bounds);
        phase = Phase.SEARCH;
    }

    private void closeBounds() {
        if (boundLane != null) { boundLane.finish(); boundLane = null; }
        if (bounds != null) { bounds.close(); bounds = null; }
    }

    private void stopRecovery() {
        closeBounds();
        if (recovery != null) { recovery.finish(); recovery = null; }
        if (searching != null) { searching.close(); searching = null; }
    }

    private void endRoot() {
        stopRecovery();
        if (assembly != null) { assembly.close(); assembly = null; }
        if (cycling != null) { cycling.close(); cycling = null; }
        race = null;
        exchange = null;
        recipes = bindings = null;
        transitions = null;
        supplied = goals = null;
        sources = null;
        ports = null;
        suffix = null;
        pending = null;
        visited = domain = trialExternal = null;
        action = null;
        prefix = null;
        sizing = null;
        nextAction = 0;
        budget.release(memory);
        memory = 0;
        phase = Phase.ROOT;
    }

    private void reserve(long bytes) { budget.reserve(bytes); memory += bytes; }

    @Override public void close() {
        endRoot();
        phase = Phase.DONE;
    }
}
