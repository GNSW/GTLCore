// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Searches execution with a restricted purchase boundary, then restores finite physical deficits. */
final class RefillPlanningSearch<K> implements AutoCloseable {
    private RefillPublication<K> comparing;
    private boolean preferCandidate;
    private boolean increasesSeedDeficit;
    private boolean retainTrades;
    private MissingMaterialExpansion<K> canonical;
    private RefillDeficitNormalization<K> canonicalDeficits;
    private final List<GraphPlan<K>> checkedOptions = new ArrayList<>();
    private RefillWitnessCheck<K> importPrior;
    private int priorAt = -1;
    private int priorStart;
    private GraphPlan<K> prior, shown, approved;
    private boolean rejectedPrior;
    private RefillPreviewSelection<K> canonicalSelection;
    private RefillRescheduling<K> rescheduling;
    private RefillPublication<K> replacement;
    private RefillOpening<K> opening;
    private long openingLimit;
    private boolean tightened, competingSources, compareOpening;

    RefillPlanningSearch<K> retainTrades(boolean enabled) { retainTrades = enabled; return this; }
    private final GraphCompiler<K> compiler;
    private final GraphPlan<K> original;
    private final RefillProducerOrder<K> order;
    private final Map<K, Long> stock, trialStock;
    private final Set<K> external;
    private final Set<String> excluded;
    private final boolean force, ignoreTargetStock;
    private final PlanningBudget budget;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private final long allowance;
    private final String failure;
    private final Set<K> terminal = new LinkedHashSet<>();
    private final Set<K> produced = new HashSet<>();
    private final Map<Integer, List<K>> components = new LinkedHashMap<>();
    private final List<K> boundaryKeys = new ArrayList<>();
    private Iterator<GraphRecipe<K>> recipes;
    private Iterator<Map.Entry<K, Long>> outputs;
    private GraphRecipe<K> producing;
    private Iterator<K> inputs, missing;
    private Iterator<List<K>> groups;
    private Set<K> supplied;
    private GraphPlanningWork<K> work;
    private GraphSupplyView<K> supplyView;
    private AllocationSearch.Candidate<K> restoring;
    private SequenceSummary<K> restoredSummary;
    private SeedStartupGuard<K> startup;
    private GraphPlan<K> result, proposal;
    private Map<K, BigInteger> deficits;
    private Iterator<Map.Entry<K, BigInteger>> funding;
    private int phase, trial, originalProduced, proposedProduced;
    private long memory, trialMemory, trialStarted, trialAllowance;
    private boolean done;
    private int coordinateTrials;
    private boolean coordinateTrial;
    private Map<K, Long> prefixStock;
    private GraphPlan<K> prefixGoal;
    private GraphStockViewWork<K> prefixSearch;
    private GraphSourceRanking<K> prefixRanking;
    private long prefixStarted, prefixAllowance;
    private boolean prefixProposal;
    private RefillTerminalSearch<K> terminalSearch;
    private boolean terminalTried;
    private Map<K, Long> requestedSeeds;

    RefillPlanningSearch<K> requestedSeeds(Map<K, Long> seeds) { requestedSeeds = seeds; return this; }

    RefillPlanningSearch(GraphCompiler<K> compiler, GraphPlan<K> original, RefillProducerOrder<K> order,
            Map<K, Long> stock, Set<K> external, Set<String> excluded, boolean force, boolean ignoreTargetStock,
            PlanningBudget budget) {
        this.compiler = compiler; this.original = result = original; this.order = order; this.stock = stock;
        requestedSeeds = original.seeds();
        this.external = external; this.excluded = excluded; this.force = force; this.ignoreTargetStock = ignoreTargetStock;
        this.budget = budget; failure = budget.failureDetail();
        // This is an optional quality pass over an already verified bill.
        // Scale it to the work that found that bill and the catalog size:
        // a full-catalog solve needs room even when the first bill was cheap.
        // Granting every small proven-infeasible order eight million more
        // operations overwhelms the fast state-closure proofs. Use a quarter
        // of completed work; large catalogs retain the full search allowance.
        long modelAllowance = Math.max(32768, 2048L * compiler.catalog().size());
        allowance = Math.min(Math.min(8_000_000, Math.max(modelAllowance, budget.nodes() / 4)), budget.remainingWork() / 2);
        trialStock = ignoreTargetStock && stock.containsKey(original.target()) ?
                PlanningInventory.withAmount(stock, original.target(), BigInteger.ZERO) : stock;
        recipes = compiler.catalog().iterator(); missing = original.missingExact().keySet().iterator();
    }

    boolean step() {
        if (done) return true;
        try (var visit = service.enter(budget)) {
            budget.checkpoint();
            if (replacement != null) {
                if (!terminalTried && service.work() >= allowance) return finish();
                if (!replacement.step()) return false;
                result = replacement.result();
                closeReplacement();
                if (terminalTried) return finish();
                if (tightened) {
                    // A single production lot can also be unlocked by one
                    // cheaper upstream loan. Keep the whole paid archive
                    // while comparing that alternative once.
                    if (compareOpening && result.missingExact().size() > 1 &&
                            (!force || result.netProductionVerified()) && checkedOptions(result)) {
                        compareOpening = false;
                        startCanonical();
                    }
                    return false;
                }
                rescheduling = new RefillRescheduling<>(result, stock, external, force, ignoreTargetStock,
                        compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), excluded, budget)
                        .graphMode(compiler.mode());
                return false;
            }
            if (terminalSearch != null) {
                if (!terminalSearch.step()) return false;
                var next = terminalSearch.result();
                if (next == null) { terminalSearch.close(); terminalSearch = null; return finish(); }
                // The restored and fully charged terminal plan is the new
                // primary even if there is no grant left to rank the old bill.
                memory += terminalSearch.takeResultCharge();
                if (next.feasible()) result = next;
                else merge(result, next, next);
                terminalSearch.close(); terminalSearch = null;
                if (next.feasible()) return finish();
                return false;
            }
            if (opening != null) {
                // A paid word may complete its independent replay under
                // the owner budget even when speculative search must stop.
                if (!opening.step(service.work() < openingLimit)) return false;
                var next = opening.result();
                if (next != null) {
                    memory += opening.takeCharge();
                    result = approved = next;
                    closeOpening();
                    checkedOptions.add(next);
                    if (next.feasible()) return finish();
                    tightened = true;
                    prior = original;
                    proposal = next;
                    priorStart = checkedOptions.size();
                    importPrior = new RefillWitnessCheck<>(compiler, trialStock, external, requestedSeeds, excluded, force, budget);
                    return false;
                }
                closeOpening();
                startCanonical();
                return false;
            }
            // Finishing a fixed word includes restoring the original input
            // bindings and pricing every debit. No new trial is admitted.
            boolean expired = service.work() >= allowance;
            if (expired && restoring == null && phase != 4 && work == null) return finish();
            if (rescheduling != null) {
                if (!rescheduling.step()) return false;
                result = rescheduling.result();
                rescheduling.close(); rescheduling = null;
                // Rebuilding a cyclic bill is only another verified candidate.
                // The original terminal-boundary solver must still get its turn.
                return false;
            }
            if (canonical != null || importPrior != null || canonicalSelection != null) return rebuild();
            if (prefixSearch != null) {
                if (service.work() - trialStarted >= trialAllowance) { endTrial(); return false; }
                if (service.work() - prefixStarted >= prefixAllowance) {
                    closePrefix(); beginPrefixFallback(); return false;
                }
                if (!prefixSearch.step()) return false;
                proposal = prefixSearch.result();
                closePrefix();
                if (proposal == null || !proposal.feasible()) {
                    proposal = null; beginPrefixFallback(); return false;
                }
                budget.note("refill_prefix", "stock_witness; work=" + (service.work() - prefixStarted));
                prefixProposal = true;
                restoreTrial();
                return false;
            }
            if (work != null) {
                boolean settle = expired || service.work() - trialStarted >= trialAllowance;
                proposal = settle ? work.verifiedWord() : null;
                if (proposal == null) {
                    if (settle && !work.checkingWord()) { endTrial(); return false; }
                    if (!work.step()) return false;
                    proposal = work.result();
                }
                if (!proposal.feasible()) { endTrial(); return false; }
                if (supplyView != null) {
                    restoreTrial();
                    return false;
                }
            }
            if (restoring != null) {
                if (!restoring.step()) return false;
                proposal = restoring.plan;
                if (compiler.mode() == GraphMode.FULL && proposal != null && proposal.feasible() && original.preserveSeeds()) {
                    restoredSummary = restoring.summary;
                    reserve(128L * (restoredSummary.required().size() + (long) restoredSummary.delta().size() + restoredSummary.peak().size()));
                }
                restoring.close(); restoring = null;
                if (proposal == null || !proposal.feasible()) {
                    if (prefixProposal && !expired) { proposal = null; beginPrefixFallback(); }
                    else endTrial();
                    return false;
                }
                prefixGoal = null; prefixProposal = false;
            }
            if (proposal != null && phase == 3) {
                // The solver has checked order, state and forced production.
                // Its external inputs are only a proposal: restore every finite
                // purchase against the original stock before publication.
                reserve(512L + 128L * (proposal.initialExact().size() + proposal.recipes().size()));
                deficits = new LinkedHashMap<>(); funding = proposal.initialExact().entrySet().iterator();
                proposedProduced = 0; increasesSeedDeficit = false; phase = 4;
                if (work != null) { work.close(); work = null; }
            }
            for (int i = 0; i < 64; i++) {
                budget.check();
                switch (phase) {
                    case 0 -> {
                        if (missing.hasNext()) {
                            K key = missing.next();
                            var node = order == null ? null : order.get(key);
                            // Returning a reusable item is not a producer of
                            // new stock and cannot justify another supply solve.
                            if (node != null && !node.sources.isEmpty()) {
                                originalProduced++;
                                if (node.cycle) {
                                    reserve(96);
                                    components.computeIfAbsent(node.componentId, ignored -> new ArrayList<>()).add(key);
                                    boundaryKeys.add(key);
                                }
                            }
                        } else if (originalProduced == 0) return finish();
                        else {
                            phase = 1;
                        }
                    }
                    case 1 -> {
                        // Returning a tool does not manufacture another tool.
                        // Index positive net outputs once, with bounded steps,
                        // including excluded sources so they are not mislabelled
                        // as true terminal materials.
                        if (outputs != null && outputs.hasNext()) {
                            var entry = outputs.next();
                            if (entry.getValue() > producing.inputs().getOrDefault(entry.getKey(), 0L)) {
                                if (produced.contains(entry.getKey())) {
                                    // Only competing sources reachable from this order justify
                                    // a full allocation search in place of fixed-cycle recovery.
                                    var node = order == null ? null : order.get(entry.getKey());
                                    if (node != null && node.sources.size() > 1) competingSources = true;
                                } else { reserve(64); produced.add(entry.getKey()); }
                            }
                        } else if (recipes.hasNext()) {
                            producing = recipes.next(); outputs = producing.outputs().entrySet().iterator();
                        } else {
                            producing = null; outputs = null; recipes = compiler.catalog().iterator(); phase = 5;
                            // The boundary traversal may not have visited keys
                            // of an alternative bill. Use the complete positive
                            // producer index for a comparison independent of
                            // traversal order and the remaining work slice.
                            if (startOpening() || startCanonical()) return false;
                        }
                    }
                    case 5 -> {
                        if (inputs != null && inputs.hasNext()) {
                            K key = inputs.next();
                            if (!external.contains(key) && !terminal.contains(key) && !produced.contains(key)) {
                                reserve(96); terminal.add(key);
                            }
                        } else if (recipes.hasNext()) inputs = recipes.next().inputs().keySet().iterator();
                        else {
                            recipes = null; inputs = null; phase = 2;
                            if (tightened) return finish();
                            refreshBoundaries();
                            // A broad coupled graph may be hard with every
                            // purchase removed at once. Relax one completed
                            // cyclic boundary at a time, retaining the other
                            // physical purchases and every verified incumbent.
                            coordinateTrials = compiler.catalog().size() > 192 && boundaryKeys.size() > 1 ? Math.min(8, boundaryKeys.size()) : 0;
                        }
                    }
                    case 2 -> {
                        if (trial >= 4 + coordinateTrials || trial > 0 && components.isEmpty()) return finish();
                        coordinateTrial = trial < coordinateTrials;
                        if (coordinateTrial && !result.missingExact().containsKey(boundaryKeys.get(trial))) { trial++; break; }
                        // Public orders have long-sized targets, while a word's
                        // exact prefix can exceed that. Keep the whole-word
                        // boundary search for those coordinates; never clamp.
                        if (coordinateTrial && result.initialExact().getOrDefault(boundaryKeys.get(trial), BigInteger.ZERO)
                                .compareTo(ExactAmounts.LONG_MAX) > 0) { trial++; break; }
                        trialMemory = memory;
                        reserve(128L + 64L * ((long) external.size() + terminal.size()));
                        supplied = new LinkedHashSet<>(external); supplied.addAll(terminal);
                        if (coordinateTrial) for (K key : result.missingExact().keySet()) {
                            budget.check();
                            if (!key.equals(boundaryKeys.get(trial))) { reserve(64); supplied.add(key); }
                        }
                        groups = components.values().iterator(); phase = 3;
                    }
                    case 3 -> {
                        int boundaryTrial = trial - coordinateTrials;
                        if (!coordinateTrial && boundaryTrial > 0 && groups.hasNext()) {
                            var choices = groups.next();
                            reserve(64); supplied.add(choices.get((boundaryTrial - 1) % choices.size()));
                        } else {
                            if (supplied.equals(external)) { endTrial(); break; }
                            trialStarted = service.work();
                            trialAllowance = Math.min(allowance - trialStarted,
                                    coordinateTrial ? Math.max(65536, Math.min(524288, allowance / (2L * coordinateTrials))) :
                                            boundaryTrial == 0 ? allowance * 3 / 4 : Math.max(4096, allowance / 4));
                            supplyView = new GraphSupplyView<>(compiler, supplied, budget);
                            if (coordinateTrial) {
                                K key = boundaryKeys.get(trial);
                                reserve(256L + 160L * (trialStock.size() + result.initialExact().size()));
                                var available = new LinkedHashMap<K, BigInteger>();
                                for (K held : trialStock.keySet()) { budget.check(); available.put(held, PlanningInventory.exactAmount(trialStock, held)); }
                                // The suffix is already a verified execution.
                                // Reserve its finite inputs, then solve only
                                // the purchase being replaced. Other supplied
                                // ports remain exact purchases on restoration.
                                for (var need : result.initialExact().entrySet()) {
                                    budget.check();
                                    if (!supplied.contains(need.getKey()) && !key.equals(need.getKey()))
                                        available.compute(need.getKey(), (ignored, have) ->
                                                (have == null ? BigInteger.ZERO : have).subtract(need.getValue()).max(BigInteger.ZERO));
                                }
                                prefixStock = PlanningInventory.exactSnapshot(available);
                                prefixGoal = new GraphPlan<K>(key, result.initialExact().get(key).longValueExact(), false,
                                        new PlanStep.Sequence(List.of()), Map.of(), Map.of(), Map.of(), Map.of(), GraphPlan.Result.UNKNOWN, 0, 0);
                                // A verified suffix already fixes the demand. Try a
                                // small stock-guided prefix before rebuilding its
                                // entire upstream cycle. Failure keeps the ordinary
                                // boundary solve. Both consume the unchanged whole
                                // quality-pass quota; its established main-search
                                // share is retained if this optional prefix fails.
                                prefixStarted = service.work();
                                prefixAllowance = Math.min(131072, trialAllowance / 2);
                                prefixSearch = new GraphStockViewWork<>(supplyView.compiler(), key, prefixGoal.amount(),
                                        prefixStock, supplied, Map.of(), excluded, false, false, CatalystPolicy.STOCK,
                                        budget, System.nanoTime(), 4, () -> {
                                            prefixRanking = GraphSourceRanking.createLocal(supplyView.compiler(), prefixStock,
                                                    supplied, key, false, budget, prefixAllowance);
                                            return prefixRanking;
                                        });
                            } else work = GraphPlanningWork.refillView(supplyView.compiler(), original, trialStock, supplied, excluded, force, budget);
                            budget.note("refill_boundary_search", "trial=" + trial + "; terminal_keys=" + terminal.size() +
                                    "; cycle_anchors=" + (supplied.size() - external.size() - terminal.size()) + "; allowance=" + trialAllowance +
                                    (coordinateTrial ? "; removing=" + boundaryKeys.get(trial) : ""));
                            return false;
                        }
                    }
                    case 4 -> {
                        if (funding.hasNext()) {
                            var entry = funding.next(); K key = entry.getKey();
                            if (external.contains(key)) break;
                            BigInteger have = ignoreTargetStock && original.target().equals(key) ? BigInteger.ZERO : PlanningInventory.exactAmount(stock, key);
                            BigInteger gap = entry.getValue().subtract(have);
                            if (gap.signum() > 0) {
                                if (!supplied.contains(key)) throw new IllegalStateException("Unfunded refill boundary witness");
                                deficits.put(key, gap);
                                if (produced.contains(key)) proposedProduced++;
                                if ((requestedSeeds.containsKey(key) || result.seeds().containsKey(key)) &&
                                        gap.compareTo(result.missingExact().getOrDefault(key, BigInteger.ZERO)) > 0)
                                    increasesSeedDeficit = true;
                            }
                        } else {
                            // Different keys have no common price. Prefer a
                            // terminal boundary on an incomparable trade, and
                            // compare possible improvements even when full.
                            int currentProduced = 0;
                            for (var key : result.missingExact().keySet()) {
                                budget.check();
                                if (produced.contains(key)) currentProduced++;
                            }
                            // Collapsing several final reserves onto one seed through a
                            // lossy chain can multiply its loan at every step. Keep the
                            // trade available without promoting it on key count alone.
                            boolean concentrated = !increasesSeedDeficit && proposedProduced < currentProduced &&
                                    deficits.size() <= result.missingExact().size();
                            boolean better = deficits.isEmpty() || concentrated || proposedProduced == 0 && currentProduced > 0;
                            if (better || retainTrades || deficits.size() <= result.missingExact().size()) {
                                var next = GraphPlan.ownedRefill(proposal, proposal.steps(), proposal.recipes(), proposal.initialExact(), deficits,
                                        deficits.isEmpty() ? GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL : original.result(), budget.nodes());
                                proposal = next; preferCandidate = better;
                                if (compiler.mode() == GraphMode.FULL && proposal.preserveSeeds()) {
                                    Collection<GraphRecipe<K>> available = compiler.verificationCatalog();
                                    if (!excluded.isEmpty()) {
                                        reserve(48L * available.size());
                                        var allowed = new ArrayList<GraphRecipe<K>>();
                                        for (var recipe : available) { budget.check(); if (!excluded.contains(recipe.id())) allowed.add(recipe); }
                                        available = allowed;
                                    }
                                    startup = new SeedStartupGuard<>(available, restoredSummary, trialStock, proposal.seeds(),
                                            external, proposal.target(), proposal.amount(), budget);
                                    phase = 7;
                                } else {
                                    beginComparison();
                                    phase = 6;
                                }
                                return false;
                            }
                            endTrial();
                        }
                    }
                    case 7 -> {
                        if (!startup.step()) return false;
                        boolean lost = !startup.lost().isEmpty();
                        startup.close(); startup = null;
                        // The trial's supplied cycle ports were infinite only
                        // while searching. Finite purchases cannot justify
                        // spending the last actual restart form at publication.
                        if (lost) { endTrial(); return false; }
                        beginComparison();
                        phase = 6; return false;
                    }
                    case 6 -> {
                        boolean published = comparing.step();
                        var selected = comparing.result();
                        // While still ranking, keep the full old archive until a
                        // new primary has actually been verified and selected.
                        if (published || selected.steps() != result.steps()) result = selected;
                        if (!published) return false;
                        comparing.close();
                        comparing = null;
                        if (result.steps() == proposal.steps()) {
                            budget.note("refill_boundary_search", "verified; missing_keys=" + deficits.size() +
                                    "; produced_boundaries=" + proposedProduced + "; original_missing=" + original.missingExact().size());
                            if (coordinateTrial && !result.feasible()) { trialMemory = memory; endTrial(); return false; }
                            return finish();
                        }
                        for (var option : result.alternatives()) {
                            if (option.steps() == proposal.steps()) trialMemory = memory;
                        }
                        endTrial();
                    }
                    default -> throw new IllegalStateException("Refill search phase " + phase);
                }
            }
            return false;
        } catch (PlanningBudget.Exhausted exhausted) { budget.failureDetail(failure); return finish(); }
    }

    private boolean startOpening() {
        // Attempt one finite entry payment inside the existing view allowance.
        // Never project an assumed startup quantity into a proof or a cache.
        if (!retainTrades || components.isEmpty() ||
                boundaryKeys.size() != original.missingExact().size() || compiler.mode() != GraphMode.FULL ||
                stock.containsKey(original.target()) || external.contains(original.target())) return false;
        var options = compiler.producers(original.target());
        if (options.size() != 1) return false;
        var entry = options.get(0);
        if (boundaryKeys.size() > entry.inputs().size() || excluded.contains(entry.id())) return false;
        compareOpening = entry.executionOutputs().getOrDefault(original.target(), 0L) >= original.amount();
        openingLimit = service.work() + (allowance - service.work()) / 4;
        opening = new RefillOpening<>(compiler, original, entry, trialStock, external, requestedSeeds, excluded,
                force, budget, competingSources);
        return true;
    }

    private void closeOpening() {
        if (opening != null) { opening.close(); opening = null; }
    }

    private boolean startCanonical() {
        if (!retainTrades || components.isEmpty()) return false;
        // This is a fresh production word. Only explicit final reserves
        // apply across words. FULL computes its own startup requirements.
        canonical = MissingMaterialExpansion.fromRequest(compiler, original.target(), original.amount(),
                stock, external, requestedSeeds, excluded, original.preserveSeeds(), force, budget)
                .refineSources(false).refineCycles(true).deferDiagnostics();
        return true;
    }

    private boolean rebuild() {
        if (canonicalSelection == null && importPrior == null) {
            if (canonicalDeficits == null) {
                if (!canonical.step()) return false;
                if (canonical.result() == null) return finish();
                canonicalDeficits = new RefillDeficitNormalization<>(canonical.result(), stock, external,
                        ignoreTargetStock, budget).recheckOptions(new RefillWitnessCheck<>(
                                compiler, trialStock, external, requestedSeeds, excluded, force, budget));
            }
            boolean archived;
            try {
                archived = canonicalDeficits.step();
            } finally {
                // A reservation for the next member or the finished
                // list can fail after a new verified prefix exists.
                publishCanonicalPrefix();
            }
            if (result.feasible()) return finish();
            if (!archived) return false;
            canonicalDeficits.close(); canonicalDeficits = null;
            if (proposal == null) return finish();
            if (tightened) {
                // Both opening and previous archive have already completed
                // reprice() against this very inventory, catalog and order.
                canonicalSelection = new RefillPreviewSelection<>(prior, proposal, budget, produced, stock);
            } else {
                priorStart = checkedOptions.size();
                importPrior = new RefillWitnessCheck<>(compiler, trialStock, external, requestedSeeds, excluded, force, budget);
            }
        }
        if (importPrior != null) {
            // Promotion can demote the primary into the alternative
            // list. It needs the very same receipt as an incoming option.
            var subject = priorAt < 0 ? prior : prior.alternatives().get(priorAt);
            if (!importPrior.reprice(subject)) return false;
            if (importPrior.accepted() && original.target().equals(subject.target()) &&
                    original.amount() == subject.amount() && original.preserveSeeds() == subject.preserveSeeds()) {
                checkedOptions.add(subject);
                // The original archive can still contain unexamined
                // rows. Only transfer the one word just approved.
                if (approved != null)
                    approved = RefillPublication.interrupted(approved, subject.alternatives().isEmpty() ?
                            subject : subject.withAlternatives(List.of()), budget);
            } else rejectedPrior = true;
            importPrior.reset();
            var admitted = checkedOptions.subList(priorStart, checkedOptions.size());
            if (rejectedPrior) result = admitted.isEmpty() ? proposal :
                    RefillPublication.interrupted(proposal, admitted.get(0)
                            .withAlternatives(admitted.subList(1, admitted.size())), budget);
            if (++priorAt < prior.alternatives().size()) return false;
            importPrior = null;
            if (admitted.isEmpty()) return finish();
            if (rejectedPrior) prior = admitted.get(0).withAlternatives(admitted.subList(1, admitted.size()));
            canonicalSelection = new RefillPreviewSelection<>(prior, proposal, budget,
                    produced, stock);
        }
        if (!canonicalSelection.step()) return false;
        // Preference orders the leaders only. A losing leader can
        // carry cheaper, independent trades under another supply.
        merge(prior, proposal, canonicalSelection.result());
        shown = prior = null;
        if (canonical != null) canonical.close();
        canonical = null; canonicalSelection = null; proposal = null;
        return false;
    }

    private void publishCanonicalPrefix() {
        var next = canonicalDeficits.result();
        if (next == null || next == shown) return;
        if (prior == null) {
            prior = result;
            memory += canonical.takeResultCharge();
        }
        memory += canonicalDeficits.takeResultCharge();
        shown = next;
        proposal = next.feasible() ? next : GraphPlan.ownedRefill(next, next.steps(), next.recipes(),
                next.initialExact(), next.missingExact(), original.result(), budget.nodes())
                .withMissingSourcesFrom(next).withAlternatives(next.alternatives());
        checkedOptions.clear();
        if (tightened) {
            checkedOptions.add(prior);
            checkedOptions.addAll(prior.alternatives());
        }
        if (!force || proposal.netProductionVerified()) {
            checkedOptions.add(proposal);
            approved = proposal;
        }
        checkedOptions.addAll(next.alternatives());
        // Keep previously published options on their own primary until
        // each has its own receipt. Do not use that provisional union to
        // approve a new binding, a price change or a manufacturing proof.
        if (next.feasible() && approved == proposal) result = proposal;
        else if (!next.feasible() && approved == proposal) {
            result = RefillPublication.interrupted(prior, proposal, budget);
            if (tightened) approved = result;
        }
    }

    private void merge(GraphPlan<K> previous, GraphPlan<K> offer, GraphPlan<K> winner) {
        replacement = RefillPublication.merge(previous, offer, winner, budget);
        result = replacement.result();
        approved = null;
        reserve(128L + 32L * (1L + previous.alternatives().size() + offer.alternatives().size()));
    }

    private void closeReplacement() {
        if (importPrior != null) { importPrior.reset(); importPrior = null; }
        if (replacement != null) { replacement.close(); replacement = null; }
    }

    private void beginComparison() {
        comparing = new RefillPublication<>(result, proposal, budget);
        comparing.recheck(new RefillWitnessCheck<>(compiler, trialStock, external, requestedSeeds, excluded, force, budget));
        if (preferCandidate) comparing.preferProposal();
        comparing.restorePrior();
    }

    private void refreshBoundaries() {
        // Canonical reconstruction or rescheduling may replace the bill. Old
        // keys must neither dilute live coordinate quotas nor become anchors.
        long bytes = 96L * boundaryKeys.size();
        boundaryKeys.clear(); components.clear();
        budget.release(bytes); memory -= bytes;
        for (K key : result.missingExact().keySet()) {
            budget.check();
            var node = order == null ? null : order.get(key);
            if (node != null && node.cycle && !node.sources.isEmpty()) {
                reserve(96); boundaryKeys.add(key);
                components.computeIfAbsent(node.componentId, ignored -> new ArrayList<>()).add(key);
            }
        }
    }

    private void closePrefix() {
        if (prefixSearch != null) { prefixSearch.close(); prefixSearch = null; }
        if (prefixRanking != null) { prefixRanking.close(); prefixRanking = null; }
    }

    private void beginPrefixFallback() {
        prefixProposal = false;
        trialAllowance = Math.min(trialAllowance + service.work() - prefixStarted,
                allowance - trialStarted);
        work = GraphPlanningWork.refillView(supplyView.compiler(), prefixGoal, prefixStock, supplied, excluded, false, budget);
        prefixGoal = null;
    }

    private void restoreTrial() {
        PlanStep word = coordinateTrial ? new PlanStep.Sequence(List.of(proposal.steps(), result.steps())) : proposal.steps();
        restoring = new AllocationSearch.Candidate<>(word, supplyView.originals(), original.target(), original.amount(),
                trialStock, result.seeds(), supplied, original.preserveSeeds(), force, true, budget, System.nanoTime(), compiler.mode())
                .startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), excluded);
        if (work != null) { work.close(); work = null; }
        if (!prefixProposal) prefixGoal = null;
    }

    private void endTrial() {
        closePrefix(); prefixGoal = null; prefixProposal = false;
        if (work != null) { work.close(); work = null; }
        if (restoring != null) { restoring.close(); restoring = null; }
        if (startup != null) { startup.close(); startup = null; }
        restoredSummary = null;
        if (supplyView != null) { supplyView.close(); supplyView = null; }
        proposal = null; funding = null; deficits = null; supplied = null; comparing = null; prefixStock = null;
        budget.release(memory - trialMemory); memory = trialMemory;
        trial++; phase = 2;
    }
    private boolean finish() {
        closeOpening();
        closePrefix();
        if (startup != null) { startup.close(); startup = null; }
        restoredSummary = null;
        if (work != null) { work.close(); work = null; }
        if (rescheduling != null) { result = rescheduling.result(); rescheduling.close(); rescheduling = null; }
        if (canonical != null) { canonical.close(); canonical = null; }
        if (canonicalDeficits != null) { canonicalDeficits.close(); canonicalDeficits = null; }
        canonicalSelection = null; closeReplacement();
        budget.failureDetail(failure);
        if (!terminalTried && phase >= 2 && compiler.catalog().size() > 512 && !terminal.isEmpty() &&
                result.missingExact().keySet().stream().anyMatch(key -> !external.contains(key) && !terminal.contains(key)) &&
                budget.claimTerminalProjection()) {
            terminalTried = true;
            if (restoring != null) { restoring.close(); restoring = null; }
            if (supplyView != null) { supplyView.close(); supplyView = null; }
            terminalSearch = new RefillTerminalSearch<>(compiler, result, trialStock, external, terminal, excluded, force, budget)
                    .requestedSeeds(requestedSeeds);
            return false;
        }
        done = true;
        return true;
    }
    // The caller can be interrupted without a further verification slice.
    // Export the admitted subset when an earlier view is still being priced.
    GraphPlan<K> publication() {
        var current = result();
        if (approved == null || current.feasible()) return current;
        // The primary supplied by this expansion is already in its own
        // request domain. It can carry a verified prefix before re-import.
        if (PlanRetention.sameWitness(original, current) &&
                (!force || current.netProductionVerified()) && checkedOptions(current)) return current;
        return approved;
    }

    boolean checkedOptions(GraphPlan<K> plan) {
        return PlanRetention.coversOptions(checkedOptions, plan);
    }

    GraphPlan<K> result() { return rescheduling == null ? result : rescheduling.result(); }
    private void reserve(long bytes) { budget.reserve(bytes); memory += bytes; }
    public void close() {
        closeOpening();
        if (comparing != null) { comparing.close(); comparing = null; }
        closePrefix(); prefixGoal = null;
        if (work != null) work.close(); work = null;
        if (restoring != null) { restoring.close(); restoring = null; }
        if (startup != null) { startup.close(); startup = null; }
        restoredSummary = null;
        if (supplyView != null) { supplyView.close(); supplyView = null; }
        if (canonical != null) canonical.close(); canonical = null; canonicalSelection = null;
        if (canonicalDeficits != null) { canonicalDeficits.close(); canonicalDeficits = null; }
        if (rescheduling != null) { rescheduling.close(); rescheduling = null; }
        if (terminalSearch != null) { terminalSearch.close(); terminalSearch = null; }
        closeReplacement();
        budget.release(memory); memory = 0;
    }
}
