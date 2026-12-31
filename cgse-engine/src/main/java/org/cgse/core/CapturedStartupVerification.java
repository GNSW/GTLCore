// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Publication guard for a word produced by a restricted captured-domain arm.
 * The word's bindings do not describe all producers. Discover the full finite
 * ancestor graph before applying the startup necessary condition.
 * An unfinished check declines this proposal; it is never a negative proof.
 */
final class CapturedStartupVerification<K> implements AutoCloseable {
    private final List<CapturedCatalog.Entry<K>> entries;
    private final Map<K, List<Integer>> producers;
    private final GraphPlan<K> plan;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final PlanningBudget budget;
    private final SummaryComputation<K> computation;
    private record StateUse<K>(int entry, int slot, StateFamily<K> family) {}
    private final boolean stateFamilies;
    private final java.util.function.IntFunction<GraphRecipe<K>> fixed;
    private final Set<K> known = new LinkedHashSet<>();
    private final Set<K> ordinaryProducts = new LinkedHashSet<>();
    private final List<StateUse<K>> uses = new ArrayList<>();
    private final IdentityHashMap<StateFamily<K>, List<CapturedRecipe.Candidate<K>>> states = new IdentityHashMap<>();
    private final Map<K, List<Integer>> stateProducers = new LinkedHashMap<>();
    private final Map<Integer, Map<Integer, Set<CapturedRecipe.Candidate<K>>>> stateChoices = new LinkedHashMap<>();
    private Iterator<K> stockKeys;
    private Iterator<GraphRecipe<K>> wordRecipes;
    private Iterator<K> wordInputs, wordOutputs;
    private int scanningEntry, scanningInput, scanningCandidate, scanningOutput, use;
    private int afterExpansion;
    private Iterator<K> stateKeys;
    private StateFamily<K> activeFamily;
    private final Set<StateFamily<K>> slotFamilies = Collections.newSetFromMap(new IdentityHashMap<>());
    private Iterator<CapturedRecipe.Candidate<K>> applyingStates;
    private StateUse<K> applyingUse;
    private Iterator<StateFamily<K>> rootFamilies;
    private K checkedRoot;
    private boolean unknownReturn, checkedState;
    private CapturedWearBoundary<K> wearBoundary;
    private CapturedStateReturnClosure<K> stateClosure;
    private StateFamily<K> boundaryFamily;
    private final Set<StateFamily<K>> acyclicWear = Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<GraphRecipe<K>> available = new ArrayList<>();
    private final List<CapturedRecipe<K>> alternatives = new ArrayList<>();
    private CapturedStartupClosure<K> closure;
    private final Set<K> seen = new LinkedHashSet<>();
    private final Deque<K> pending = new ArrayDeque<>();
    private final List<K> consumed = new ArrayList<>();
    private int thresholdRoot, thresholdEntry, thresholdInput, thresholdCandidate;
    private BigInteger thresholdRecipe = BigInteger.ZERO, thresholdSlot = BigInteger.ZERO, thresholdFinal;
    private final Set<Integer> selected = new HashSet<>();
    private final List<CapturedRecipeDomain<K>> retained = new ArrayList<>();
    private SequenceSummary<K> summary;
    private Iterator<K> roots;
    private Set<K> otherKeys;
    private List<Integer> sources = List.of();
    private int source, phase;
    private CapturedRecipeDomain<K> domain;
    private CapturedCatalog.Entry<K> entry;
    private Iterator<K> dependencies;
    private SeedStartupGuard<K> guard;
    private long memory;
    private boolean done, accepted;
    private boolean accounted = true;
    private boolean targetChecked;
    private String reason = "unfinished";

    CapturedStartupVerification(List<CapturedCatalog.Entry<K>> entries, Map<K, List<Integer>> producers,
            GraphPlan<K> plan, Map<K, Long> stock, Set<K> external, PlanningBudget budget, boolean stateFamilies) {
        this(entries, producers, plan, stock, external, budget, stateFamilies, null);
    }

    CapturedStartupVerification(List<CapturedCatalog.Entry<K>> entries, Map<K, List<Integer>> producers,
            GraphPlan<K> plan, Map<K, Long> stock, Set<K> external, PlanningBudget budget, boolean stateFamilies,
            java.util.function.IntFunction<GraphRecipe<K>> fixed) {
        this.fixed = stateFamilies ? null : fixed;
        this.entries = entries; this.producers = producers; this.plan = plan;
        this.stock = stock; this.external = external; this.budget = budget;
        this.stateFamilies = stateFamilies;
        computation = SummaryComputation.borrowed(plan.steps(), plan.recipes(), budget);
        if (stateFamilies) { stockKeys = stock.keySet().iterator(); wordRecipes = plan.recipes().values().iterator(); phase = -2; }
        // A funded net delivery can deplete only opening keys. With
        // no dynamic returns the capture index includes every possible
        // producer. An empty intersection rules out a renewable loss.
        // Listed loans are a separate fact from that physical replay.
        if (!stateFamilies && plan.netPrefixVerified() && plan.loansListed()) {
            var opening = plan.initialExact().keySet();
            var made = producers.keySet();
            boolean indexed = made.size() < opening.size();
            roots = (indexed ? made : opening).iterator();
            otherKeys = indexed ? opening : made;
        }
        if (!plan.preserveSeeds()) { accepted = done = true; reason = "ordinary_order"; }
    }

    boolean step() {
        if (done) return true;
        budget.checkpoint();
        // This guard is a prerequisite for publication. Charge discovery
        // and replay to their respective request clocks as they run.
        try {
            if (phase == 7) {
                budget.compilationScan();
                inspectFixedSource();
                return done;
            }
            // SummaryComputation meters each frame and each physical port
            // itself. The yielding caller does not make another visit.
            if (otherKeys != null || phase != 0) budget.check();
            if (otherKeys != null) {
                if (!roots.hasNext()) {
                    accepted = done = true;
                    reason = "no_consumed_produced_inputs";
                } else if (otherKeys.contains(roots.next())) otherKeys = null;
            } else if (phase == -2) prepareStates();
            else if (phase == -1) expandStates();
            else if (phase == 0) {
                if (!computation.step()) return false;
                summary = computation.result(); roots = summary.required().keySet().iterator(); phase = 1;
            } else if (phase == 1) {
                if (roots.hasNext()) {
                    K key = roots.next();
                    // A borrowed starter with no net loss must appear in the
                    // seed vector, even if its stock already covered the loan.
                    if (!external.contains(key) && summary.delta(key).signum() >= 0 &&
                            summary.required(key).compareTo(BigInteger.valueOf(plan.seeds().getOrDefault(key, 0L))) > 0)
                        accounted = false;
                    if (SeedStartupGuard.spendsAfterDelivery(summary, key, plan.target(), plan.amount()) && !external.contains(key)) root(key);
                } else if (!targetChecked) {
                    targetChecked = true;
                    if (!external.contains(plan.target()) && SeedStartupGuard.spendsAfterDelivery(summary, plan.target(), plan.target(), plan.amount()))
                        root(plan.target());
                } else if (pending.isEmpty()) {
                    accepted = done = true; reason = "no_consumed_produced_inputs";
                } else phase = 4;
            } else if (phase == 2) expand();
            else if (phase == 4) checkRetained();
            else if (phase == 5) {
                if (!stateClosure.inspectContracts()) return false;
                if (!stateClosure.monotone() && !stateClosure.complete() && use < uses.size()) {
                    afterExpansion = 5;
                    phase = -1;
                    return false;
                }
                if (!stateClosure.step()) return false;
                if (!stateClosure.complete()) return decline("state_return_limit");
                thresholdRoot = thresholdEntry = thresholdInput = thresholdCandidate = 0;
                thresholdFinal = null; thresholdRecipe = thresholdSlot = BigInteger.ZERO;
                phase = stateClosure.monotone() ? 6 : 4;
            } else if (phase == 6) {
                if (stateClosure.inspectIsolation(ordinaryProducts)) phase = 4;
            } else if (closure != null) {
                if (!closure.step()) return false;
                accepted = closure.accepted(); done = true;
                reason = accepted ? "checked_slot_producers" : "unresolved_slot_startup";
            } else if (guard.step()) {
                accepted = guard.lost().isEmpty(); done = true;
                reason = accepted ? "checked_finite_producers" : "lost_startup";
            }
        } catch (PlanningBudget.Exhausted exhausted) {
            if (exhausted.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw exhausted;
            return decline("workspace_declined");
        } catch (ArithmeticException | ExactRational.PrecisionLimit unrepresentable) {
            return decline("unrepresentable_domain");
        }
        return done;
    }

    private void discover(K key) {
        if (seen.contains(key)) return;
        if (!reserve(128)) return;
        seen.add(key); pending.addLast(key);
    }

    private void root(K key) {
        if (seen.contains(key)) return;
        discover(key);
        if (done) return;
        consumed.add(key);
    }

    /**
     * A one-firing spare covers an implicit state entity, but cannot
     * certify a producer network. Several paid firings might have to
     * contribute to the same batch. Check those ancestors as a group.
     */
    private void requireAncestors() {
        if (stateFamilies && stateClosure == null) {
            stateClosure = new CapturedStateReturnClosure<>(states, budget);
            phase = 5;
        } else if (use < uses.size()) {
            afterExpansion = 2;
            phase = -1;
        } else phase = 2;
    }

    private void checkRetained() {
        if (thresholdRoot == consumed.size()) { accepted = done = true; reason = "retained_physical_startup"; return; }
        K key = consumed.get(thresholdRoot);
        if (thresholdFinal == null) {
            // Without any incoming production edge, strictly ordered wear
            // cannot restart an earlier tool state. In particular, two tools
            // with consecutive damage values are not a production cycle.
            if (stateClosure != null && stateClosure.isolatedWear(key)) { thresholdRoot++; return; }
            boolean produced = producers.containsKey(key) || stateProducers.containsKey(key) ||
                    stateFamilies && (stateClosure == null || stateClosure.returns(key));
            if (!produced) for (var family : states.keySet()) {
                budget.compilationCheck();
                if (family.accepts(key)) { produced = true; break; }
            }
            if (!produced) { thresholdRoot++; return; }
            if (!stateFamilies) {
                if (fixed == null) requireAncestors();
                else {
                    sources = producers.get(key);
                    source = 0;
                    phase = 7;
                }
                return;
            }
            thresholdFinal = summary.remaining(key, plan.target(), plan.amount(), stock, plan.seeds());
        }
        if (thresholdEntry == entries.size()) {
            thresholdRoot++; thresholdEntry = thresholdInput = thresholdCandidate = 0;
            thresholdFinal = null; return;
        }
        var recipe = entries.get(thresholdEntry).recipe();
        if (thresholdInput == recipe.inputs().size()) {
            if (thresholdRecipe.compareTo(thresholdFinal) > 0 ||
                    thresholdRecipe.signum() != 0 && producers.containsKey(key)) {
                requireAncestors();
                return;
            }
            thresholdEntry++; thresholdInput = thresholdCandidate = 0;
            thresholdRecipe = thresholdSlot = BigInteger.ZERO; return;
        }
        var input = recipe.inputs().get(thresholdInput);
        if (thresholdCandidate < input.candidates().size()) {
            var candidate = input.candidates().get(thresholdCandidate++);
            if (candidate.stack().what().equals(key) || candidate.family() != null && candidate.family().accepts(key))
                thresholdSlot = thresholdSlot.max(BigInteger.valueOf(candidate.stack().amount()).multiply(BigInteger.valueOf(input.multiplier())));
        } else {
            thresholdRecipe = thresholdRecipe.add(thresholdSlot); thresholdSlot = BigInteger.ZERO;
            thresholdInput++; thresholdCandidate = 0;
        }
    }

    // A concrete source entirely paid in raw materials can replenish
    // this debit even if it has cyclic alternatives. Visit exactly one
    // index/port per turn. Failure still requires the full ancestor check.
    private void inspectFixedSource() {
        if (dependencies != null) {
            if (dependencies.hasNext()) {
                K input = dependencies.next();
                if (producers.containsKey(input) && !external.contains(input)) dependencies = null;
            } else {
                dependencies = null;
                thresholdRoot++;
                phase = 4;
            }
        } else if (source < sources.size()) {
            var action = fixed.apply(sources.get(source++));
            if (action != null && action.configurationInputs().isEmpty() &&
                    action.outputs().getOrDefault(consumed.get(thresholdRoot), 0L) > 0)
                dependencies = action.inputs().keySet().iterator();
        } else requireAncestors();
    }

    private void remember(K key) {
        if (key == null || known.contains(key)) return;
            if (!reserve(96)) { decline("state_boundary_limit"); return; }
        known.add(key);
    }

    private void ordinaryProduct(K key) {
        if (key != null && !ordinaryProducts.contains(key) && reserve(64)) ordinaryProducts.add(key);
    }

    /** A declared callback that differs from the family's one-step contract
     * is an ordinary production edge, even if the key looks like a tool. */
    static <K> K ordinaryReturn(CapturedRecipe.Candidate<K> candidate) {
        var family = candidate.family();
        K after = candidate.remaining();
        if (family == null || after == null) return after;
        K before = candidate.stack().what();
        if (family.monotoneWearTerminals() != null && (!family.accepts(before) ||
                family.capacity(before) <= 0 || !after.equals(family.nominalAfterOne(before)))) return after;
        return null;
    }

    /** Only exact physical states enter this boundary. A family identifier is
     * never an equivalence relation between entities or transformation rules. */
    private void prepareStates() {
        if (stockKeys.hasNext()) { remember(stockKeys.next()); return; }
        if (wordInputs != null) {
            if (wordInputs.hasNext()) remember(wordInputs.next());
            else if (wordOutputs.hasNext()) remember(wordOutputs.next());
            else { wordInputs = null; wordOutputs = null; }
            return;
        }
        if (wordRecipes.hasNext()) {
            var recipe = wordRecipes.next(); wordInputs = recipe.inputs().keySet().iterator(); wordOutputs = recipe.outputs().keySet().iterator(); return;
        }
        if (scanningEntry == entries.size()) {
            // Check the consumed roots against the original family contracts
            // first. A certified isolated wear chain does not need a Cartesian
            // scan over every intermediate state and every fuzzy alternative.
            slotFamilies.clear();
            phase = 0;
            return;
        }
        var recipe = entries.get(scanningEntry).recipe();
        if (scanningOutput < recipe.outputs().size()) {
            var output = recipe.outputs().get(scanningOutput++).what();
            remember(output); ordinaryProduct(output); return;
        }
        if (scanningInput < recipe.inputs().size()) {
            var input = recipe.inputs().get(scanningInput);
            if (scanningCandidate < input.candidates().size()) {
                var candidate = input.candidates().get(scanningCandidate++);
                remember(candidate.stack().what()); remember(candidate.remaining());
                var family = candidate.family();
                ordinaryProduct(ordinaryReturn(candidate));
                if (family != null) {
                    if (candidate.stack().amount() != 1 || candidate.configuration() || candidate.reusable()) { decline("unsupported_state_rule"); return; }
                    if (!states.containsKey(family) && reserve(128)) states.put(family, new ArrayList<>());
                    if (slotFamilies.add(family) && reserve(128)) uses.add(new StateUse<>(scanningEntry, scanningInput, family));
                }
            } else { scanningInput++; scanningCandidate = 0; slotFamilies.clear(); }
        } else { scanningEntry++; scanningInput = scanningCandidate = scanningOutput = 0; }
    }

    private void expandStates() {
        if (applyingStates != null) {
            if (applyingStates.hasNext()) {
                var candidate = applyingStates.next();
                if (!reserve(128)) return;
                stateChoices.computeIfAbsent(applyingUse.entry(), ignored -> new LinkedHashMap<>())
                        .computeIfAbsent(applyingUse.slot(), ignored -> new LinkedHashSet<>()).add(candidate);
                K after = candidate.remaining();
                if (after != null && !after.equals(candidate.stack().what())) {
                    var indices = stateProducers.computeIfAbsent(after, ignored -> new ArrayList<>());
                    if (indices.isEmpty() || indices.get(indices.size() - 1) != applyingUse.entry()) indices.add(applyingUse.entry());
                }
            } else { applyingStates = null; applyingUse = null; }
            return;
        }
        if (activeFamily != null) {
            if (stateKeys.hasNext()) {
                K before = stateKeys.next();
                if (!activeFamily.accepts(before)) return;
                long capacity = activeFamily.capacity(before);
                if (capacity <= 0) return;
                K after = activeFamily.nominalAfterOne(before);
                if (!reserve(192)) return;
                states.get(activeFamily).add(new CapturedRecipe.Candidate<>(new CapturedRecipe.Amount<>(before, 1), after, false));
            } else { activeFamily = null; stateKeys = null; }
            return;
        }
        if (use == uses.size()) { phase = afterExpansion; return; }
        var value = uses.get(use);
        if (slotFamilies.add(value.family())) {
            activeFamily = value.family(); stateKeys = known.iterator(); return;
        }
        use++; applyingUse = value; applyingStates = states.get(value.family()).iterator();
    }

    private void expand() {
        if (dependencies != null) {
            if (dependencies.hasNext()) discover(dependencies.next());
            else dependencies = null;
        } else if (domain != null) {
            // NEXT handles all multi-choice ancestors as slot domains below.
            if (domain.hasNext()) {
                BigInteger ordinal = domain.coveredPrefix();
                var value = domain.next();
                if (!reserve(256L + 64L * (value.slots().size() + value.outputs().size()))) {
                    decline("port_limit"); return;
                }
                var recipe = new GraphRecipe<>(entry.id() + "#startup#" + ordinal, entry.binding(), value.slots(), value.outputs());
                available.add(recipe);
                dependencies = recipe.inputs().keySet().iterator();
            } else { domain = null; entry = null; }
        } else if (source < sources.size()) {
            int index = sources.get(source++);
            if (!selected.add(index)) return;
            if (!reserve(96)) return;
            // Fixed sources in this request already own their complete
            // physical binding. Keep the request's original memory charge.
            var bound = fixed == null ? null : fixed.apply(index);
            if (bound != null) {
                available.add(bound);
                dependencies = bound.inputs().keySet().iterator();
                return;
            }
            entry = entries.get(index);
            var captured = entry.recipe();
            if (stateChoices.containsKey(index)) {
                var inputs = new ArrayList<CapturedRecipe.Input<K>>();
                for (int slot = 0; slot < captured.inputs().size(); slot++) {
                    budget.compilationCheck(); var input = captured.inputs().get(slot);
                    var additions = stateChoices.get(index).getOrDefault(slot, Set.of());
                    if (!reserve(96L + 64L * (input.candidates().size() + (long) additions.size()))) return;
                    var candidates = new LinkedHashSet<>(input.candidates());
                    candidates.addAll(additions);
                    inputs.add(new CapturedRecipe.Input<>(input.multiplier(), List.copyOf(candidates), input.mode()));
                }
                captured = new CapturedRecipe<>(inputs, captured.outputs(), captured.external(), true);
            }
            if (captured.size() > 1) {
                // Discover even inaccessible choices. Omitting an alternative
                // producer here could classify a spent seed as raw supply.
                long edges = captured.outputs().size();
                for (var input : captured.inputs()) {
                    budget.check();
                    edges += input.candidates().size();
                }
                if (!reserve(256L + 96L * edges)) return;
                alternatives.add(captured);
                dependencies = captured.candidateDependencies();
                entry = null;
                return;
            }
            domain = captured.domain(budget); retained.add(domain);
        } else if (wearBoundary != null) {
            if (!wearBoundary.step()) return;
            boolean safe = wearBoundary.certified(); wearBoundary.close(); wearBoundary = null;
            if (!safe) { decline("open_state_feedback"); return; }
            acyclicWear.add(boundaryFamily); boundaryFamily = null;
        } else if (rootFamilies != null) {
            if (rootFamilies.hasNext()) {
                var family = rootFamilies.next();
                if (!family.accepts(checkedRoot)) return;
                checkedState = true;
                if (!acyclicWear.contains(family)) {
                    // A predecessor may exist between two captured durability
                    // states. Ordinary tool wear is allowed only with a
                    // separate no-entity-feedback certificate.
                    boundaryFamily = family; wearBoundary = new CapturedWearBoundary<>(entries, producers, family, stateClosure, budget);
                }
            } else {
                if (unknownReturn && !checkedState) { decline("unexpanded_state_return"); return; }
                rootFamilies = null; checkedRoot = null;
            }
        } else if (!pending.isEmpty()) {
            K key = pending.removeFirst();
            var finite = producers.getOrDefault(key, List.of());
            var dynamic = stateProducers.getOrDefault(key, List.of());
            if (dynamic.isEmpty()) sources = finite;
            else {
                if (!reserve(96L + 32L * (finite.size() + dynamic.size()))) return;
                var combined = new LinkedHashSet<>(finite); combined.addAll(dynamic); sources = List.copyOf(combined);
            }
            source = 0;
            if (stateFamilies) {
                checkedRoot = key; rootFamilies = states.keySet().iterator();
                unknownReturn = stateClosure.returns(key) && dynamic.isEmpty(); checkedState = false;
            }
        } else {
            // Concrete state returns already present in this word remain exact;
            // unused finite producers supplement rather than replace bindings.
            if (!reserve(64L * plan.recipes().size())) return;
            available.addAll(plan.recipes().values());
            if (alternatives.isEmpty()) {
                guard = new SeedStartupGuard<>(available, summary, stock, plan.seeds(), external,
                        plan.target(), plan.amount(), budget);
            } else {
                closure = new CapturedStartupClosure<>(alternatives, available, consumed, seen, plan, summary, stock, external, budget);
            }
            phase = 3;
        }
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) { decline("workspace_declined"); return false; }
        memory += bytes; return true;
    }

    private boolean decline(String why) { done = true; accepted = false; reason = why; return true; }
    boolean accepted() { return done && accepted; }
    boolean seedsAccounted() { return accepted() && (summary != null && accounted || plan.preserveSeeds() && otherKeys != null); }
    String reason() { return reason; }

    @Override public void close() {
        computation.close();
        if (guard != null) guard.close(); guard = null;
        if (closure != null) closure.close(); closure = null;
        alternatives.clear();
        if (wearBoundary != null) wearBoundary.close(); wearBoundary = null;
        if (stateClosure != null) stateClosure.close(); stateClosure = null;
        for (var value : retained) value.close(); retained.clear(); domain = null;
        budget.release(memory); memory = 0;
        available.clear(); seen.clear(); pending.clear(); selected.clear(); consumed.clear();
        known.clear(); ordinaryProducts.clear();
        uses.clear(); states.clear(); stateProducers.clear(); stateChoices.clear();
        slotFamilies.clear(); applyingStates = null; applyingUse = null;
        acyclicWear.clear(); boundaryFamily = null;
    }
}
