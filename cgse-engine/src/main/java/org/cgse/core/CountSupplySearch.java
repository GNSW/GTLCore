// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Propose physical programs with some terminal inputs available for purchase.
 * A separate model of the original order must prove that the unmodified
 * inventory cannot suffice. A search failure or a price is never such a proof.
 */
final class CountSupplySearch<K> implements AutoCloseable {
    private enum Phase { LOAD, BOUNDS, DOMAIN, PROPOSE, REPLAY, DEBITS, SUPPORT, RESUME, CERTIFY, REFINE, DIRECT, COMPARE, PUBLISH, DONE }

    private final GraphCompiler<K> compiler;
    private final K target;
    private final long amount, started, allowance;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final boolean preserve;
    private final PlanningBudget budget;
    private final String failure;
    private final Set<K> supplied = new LinkedHashSet<>(), required = new LinkedHashSet<>();
    private final Map<K, CountFarkasProof.Price> prices = new LinkedHashMap<>();
    private RecipeCountModel<K> model;
    private CountSupplyBounds floors;
    private CountSupplyBounds.Support support;
    private CountFarkasProof dual;
    private CountDemandSearch<K> demand;
    private CountCyclicStockSearch<K> cyclic;
    private RefillWitnessCheck<K> replay;
    private RefillWitnessCheck.Fold<K> checkedFold;
    private RefillPublication<K> publication;
    private GraphPlan<K> candidate, checked;
    private BigInteger extra = BigInteger.ZERO;
    private Iterator<Map.Entry<K, CountFarkasProof.Price>> priceScan;
    private Phase phase = Phase.LOAD;
    private long work, memory, retained;
    private int index, attained, matched;
    private boolean blocked, fundedStockTried, alternativePrice, splitOnly, joint;
    private final List<K> protectedStock = new ArrayList<>();
    private K scarce, convertedOutput;
    private boolean triedDirect;
    private int aboveFloor;
    private Iterator<GraphRecipe<K>> sources, producers;
    private Iterator<K> inputs;
    private GraphRecipe<K> conversion, jointSource;

    CountSupplySearch(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock, Set<K> external,
                      boolean preserve, PlanningBudget budget, long started) {
        this.compiler = compiler;
        this.target = target;
        this.amount = amount;
        this.stock = stock;
        this.external = external;
        this.preserve = preserve;
        this.budget = budget;
        this.started = started;
        failure = budget.failureDetail();
        allowance = Math.min(4_194_304, budget.remainingWork() / 8);
    }

    void preferSplit() { splitOnly = true; }

    boolean acceptsBill() { return !splitOnly || tight() || joint; }
    boolean tightTransfer() { return blocked && joint; }

    boolean step() {
        if (phase == Phase.DONE) return true;
        long before = budget.threadWork();
        // When moved here, the existing funded stock search still owns its
        // original turn. Its work is charged to the order and it won't run
        // again after quantity analysis. All optional repairs share allowance.
        boolean fundedTurn = cyclic != null && fundedStockTried;
        try {
            budget.checkpoint();
            long left = allowance - work;
            if (left <= 0) return finish();
            return switch (phase) {
                case LOAD -> load(left);
                case BOUNDS -> {
                    boolean ready = floors.step();
                    // A producer-free deficit already excludes a funded
                    // order. Only a preview needs the other price floors.
                    blocked = floors.blocked();
                    if (ready || floors.circulating()) phase = Phase.DOMAIN;
                    yield false;
                }
                case DOMAIN -> domain(left);
                case PROPOSE -> propose(left);
                case REPLAY -> verify();
                case DEBITS -> checkDebits();
                case SUPPORT -> support(left);
                case RESUME -> resume(left);
                case CERTIFY -> certify(left);
                case REFINE -> refine(left);
                case DIRECT -> direct(left);
                case COMPARE -> compare();
                case PUBLISH -> {
                    if (!publication.step()) yield false;
                    checked = publication.result();
                    yield finish();
                }
                case DONE -> true;
            };
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
            budget.failureDetail(failure);
            return finish();
        } finally {
            if (!fundedTurn) work += budget.threadWork() - before;
        }
    }

    private boolean load(long left) {
        model = RecipeCountModel.forProofs(compiler, target, amount, stock, Map.of(), external, Set.of(), true, budget);
        if (model == null) return finish();
        long bytes = 1024L + 192L * external.size() + 352L * model.rowKeys.size();
        if (!budget.tryReserve(bytes)) return finish();
        memory += bytes;
        for (var key : external) {
            budget.compilationCheck();
            supplied.add(key);
            required.add(key);
        }
        floors = new CountSupplyBounds(model, budget,
                Math.min(left / 4, 128L * model.constraints.size()));
        phase = Phase.BOUNDS;
        return false;
    }

    /** The trial can use a cheap direct balance while this model is
     * suspended at the exact boundary between proof and proposal. */
    boolean preferBalance() {
        return phase == Phase.DOMAIN && !blocked && !floors.stockDominated() && !floors.hasMix() && !floors.circulating();
    }

    private boolean domain(long left) {
        if (splitOnly && !floors.hasMix()) return finish();
        for (int i = 0; i < 64 && index < model.rowKeys.size(); i++, index++) {
            budget.check();
            K key = model.rowKeys.get(index);
            if (target.equals(key) || !compiler.producers(key).isEmpty() || compiler.hasVerificationProducer(key)) continue;
            supplied.add(key);
            if (floors.shortage(index).signum() > 0 || floors.purchased(index).signum() > 0) required.add(key);
        }
        if (index < model.rowKeys.size()) return false;
        index = 0;
        if (supplied.size() == external.size()) return finish();
        boolean fullTrial = floors.stockDominated() || floors.hasMix();
        // When only part of the raw supply needs replenishing, keep the
        // other stock bounds while repairing the existing vector. This
        // restricted probe cannot prove anything about other purchases.
        boolean probe = blocked && !fullTrial && required.size() < supplied.size();
        if ((fullTrial || probe) && (!blocked || required.size() > external.size())) {
            fundedStockTried = !blocked;
            cyclic = new CountCyclicStockSearch<>(compiler, target, amount, stock, blocked ? required : external,
                    Map.of(), Set.of(), preserve, true, budget, started);
            cyclic.startAtFloors(model, floors, probe);
            if (blocked) cyclic.terminalBoundary(external);
            phase = Phase.PROPOSE;
            return false;
        }
        return proposeDemand(left);
    }

    private boolean proposeDemand(long left) {
        return proposeDemand(left, null);
    }

    private boolean proposeDemand(long left, GraphRecipe<K> omit) {
        demand = new CountDemandSearch<>(compiler, target, amount, stock, supplied, Map.of(), Set.of(),
                preserve, true, budget, started).terminalBoundary(external, Math.min(2_000_000, left));
        keepCorner = omit == null && !blocked && floors != null && floors.circulating();
        if (omit != null) demand.avoidConversion(omit);
        else if (model != null) demand.borrow(model);
        if (keepCorner) demand.keepCorner();
        phase = Phase.PROPOSE;
        return false;
    }

    private boolean keepCorner, checkingAlternative, deferredProof;
    private long candidateBytes, savedBytes;

    private void closeDemand() {
        if (demand != null) demand.close();
        demand = null;
        keepCorner = false;
    }

    private boolean propose(long left) {
        AllocationSearch.Candidate<K> assembly;
        if (cyclic != null) {
            if (!cyclic.step()) return false;
            candidate = cyclic.result();
            assembly = cyclic.assembly();
            cyclic.close();
            cyclic = null;
            if (candidate == null && deferredProof) {
                deferredProof = false;
                return resume(left);
            }
            if (candidate == null) return checked == null ? proposeDemand(left) : finish();
        } else {
            if (!demand.step()) return false;
            candidate = demand.result();
            if (candidate == null) {
                closeDemand();
                if (checkingAlternative) return assess();
                // Keeping all other stocked imports hard did not work.
                return scarce != null && !triedDirect ? beginDirect() : finish();
            }
            assembly = demand.assembly();
            if (!keepCorner) closeDemand();
        }
        long bytes = assembly.witnessBytes();
        if (!budget.tryReserve(bytes)) return finish();
        candidateBytes = bytes;
        retained += bytes;
        replay = new RefillWitnessCheck<>(compiler, stock, external, Map.of(), Set.of(), true, budget);
        replay.fromAssembly(assembly);
        phase = Phase.REPLAY;
        return false;
    }

    private boolean verify() {
        if (!replay.step(candidate)) return false;
        if (checkingAlternative && (!replay.accepted() || !improves())) {
            replay.reset();
            replay = null;
            budget.release(candidateBytes);
            retained -= candidateBytes;
            candidate = checked;
            return assess();
        }
        if (!replay.accepted()) return finish();
        if (checkingAlternative) {
            budget.release(savedBytes);
            retained -= savedBytes;
            checked = null;
        }
        // Keep at most one fold across repricing. The coordinator compares
        // it with the selected word and its physical bindings before reuse.
        if (checkedFold != null) {
            budget.release(checkedFold.bytes());
            retained -= checkedFold.bytes();
        }
        checkedFold = replay.takeFold();
        if (checkedFold != null) retained += checkedFold.bytes();
        replay.reset();
        replay = null;
        if (candidate.feasible()) {
            checked = candidate;
            return finish();
        }
        if (checked != null) {
            priceScan = prices.entrySet().iterator();
            phase = Phase.COMPARE;
            return false;
        }
        checked = candidate;
        savedBytes = candidateBytes;
        if (checkingAlternative) return assess();
        if (!blocked) phase = Phase.DEBITS;
        else phase = Phase.REFINE;
        return false;
    }

    private boolean improves() {
        var bill = candidate.missingExact();
        var old = checked.missingExact();
        boolean better = bill.size() < old.size();
        for (var entry : bill.entrySet()) {
            budget.check();
            int order = entry.getValue().compareTo(old.getOrDefault(entry.getKey(), BigInteger.ZERO));
            if (order > 0) return false;
            better |= order < 0;
        }
        return better;
    }

    private boolean assess() {
        if (!blocked && keepCorner && demand.compareFloor(checked.missingExact())) {
            keepCorner = false;
            checkingAlternative = true;
            phase = Phase.PROPOSE;
            return false;
        }
        closeDemand();
        checkingAlternative = false;
        if (!blocked && !triedDirect && canRetry()) return beginDirect();
        if (blocked) phase = Phase.REFINE;
        else {
            support = floors.support();
            phase = Phase.SUPPORT;
        }
        return false;
    }

    private Iterator<K> configurations;
    private final Set<K> paidStarts = new HashSet<>();

    // A returned token has zero net cost but the first physical push
    // still needs one copy. Only query terminal keys with no producer:
    // even a late first push cannot have more than the initial stock.
    // Never sum simultaneous-looking reads, since the same token can
    // be used again after each execution.
    private boolean checkDebits() {
        for (int i = 0; i < 64; i++) {
            budget.check();
            if (configurations != null && configurations.hasNext()) {
                K key = configurations.next();
                if (!supplied.contains(key) || external.contains(key)) continue;
                var gap = checked.missingExact().get(key);
                if (gap == null) continue;
                long debit = model.recipes.get(index - 1).inputs().get(key);
                var shortfall = BigInteger.valueOf(debit).subtract(PlanningInventory.exactAmount(stock, key));
                if (shortfall.signum() <= 0) continue;
                blocked = true;
                if (shortfall.equals(gap)) paidStarts.add(key);
            } else if (index < model.recipes.size()) {
                int v = index++;
                if (floors.required(v)) configurations = model.recipes.get(v).configurationInputs().keySet().iterator();
            } else {
                configurations = null;
                index = 0;
                return assess();
            }
        }
        return false;
    }

    private boolean support(long left) {
        if (support != null) {
            for (int i = 0; i < 64 && index < model.rowKeys.size(); i++, index++) {
                budget.check();
                if (checked.missingExact().containsKey(model.rowKeys.get(index))) support.include(index);
            }
            if (index < model.rowKeys.size() || !support.step()) return false;
            if (support.rows().isEmpty()) support = null;
        }
        index = 0;
        if (support == null) return resume(left);
        dual = new CountFarkasProof(model.recipes.size(), support.rows(), budget, left);
        phase = Phase.CERTIFY;
        return false;
    }

    private boolean resume(long left) {
        phase = Phase.RESUME;
        if (!floors.step()) return false;
        blocked = floors.blocked();
        if (blocked) phase = Phase.REFINE;
        else {
            dual = new CountFarkasProof(model.recipes.size(), model.constraints, budget, left);
            phase = Phase.CERTIFY;
        }
        return false;
    }

    private boolean certify(long left) {
        if (!dual.step()) return false;
        blocked = dual.blocked();
        if (blocked) phase = Phase.REFINE;
        else if (support != null) {
            // A second scarce ingredient outside the proposed bill may
            // close a substitute path. Retry with every row, same allowance.
            // A small restricted proof that could not exclude the order
            // leaves many more rows for a global proof. With propagation
            // complete, try the funded allocation first. If the bounds were
            // only paused, let them continue before committing that turn.
            if (!floors.circulating() && canRetry() && support.rows().size() * 2L < model.constraints.size()) {
                deferredProof = true;
                budget.note("count_supply", "defer_global_proof");
                return fundedRetry();
            }
            dual.close();
            dual = null;
            support = null;
            return resume(left);
        } else return fundedRetry();
        return false;
    }

    /** A priced terminal can still be obtainable from the current stock
     * via another allocation. Move the existing funded turn here if there
     * are competing sources and the raw cut has not been proved. */
    private boolean canRetry() {
        return !fundedStockTried && !splitOnly && compiler.mode() == GraphMode.FULL &&
                !stock.isEmpty() && floors.competingSources();
    }

    private boolean fundedRetry() {
        if (!canRetry()) return finish();
        dual.close();
        dual = null;
        support = null;
        fundedStockTried = true;
        cyclic = new CountCyclicStockSearch<>(compiler, target, amount, stock, external,
                Map.of(), Set.of(), preserve, true, budget, started);
        cyclic.borrow(model);
        phase = Phase.PROPOSE;
        return false;
    }

    /** Reprice once. Keep an input with existing stock hard if buying
     * more of it was simply a consequence of relaxing all raw inputs. */
    private boolean refine(long left) {
        for (int i = 0; i < 64 && index < model.rowKeys.size(); i++, index++) {
            budget.check();
            K key = model.rowKeys.get(index);
            var gap = checked.missingExact().get(key);
            if (dual != null && supplied.contains(key) && !external.contains(key)) {
                int row = support == null ? index : support.position(index);
                var price = row < 0 ? null : dual.price(row);
                if (price != null) {
                    prices.put(key, price);
                    if (gap == null) alternativePrice = true;
                }
            }
            if (gap == null) continue;
            if (gap.equals(floors.purchased(index))) matched++;
            var minimum = paidStarts.contains(key) ? gap : floors.shortage(index);
            if (minimum.equals(gap)) attained++;
            else if (minimum.signum() > 0 && minimum.compareTo(gap) < 0) {
                scarce = key;
                aboveFloor++;
            } else if (minimum.signum() == 0 && PlanningInventory.exactAmount(stock, key).signum() > 0 &&
                    supplied.remove(key)) protectedStock.add(key);
        }
        if (index < model.rowKeys.size()) return false;
        // All billed keys must coincide with the certificate, including
        // whole-lot rounding. This is a Pareto bound, not an individual
        // lower bound for every substitutable input.
        if (matched > 0 && matched == checked.missingExact().size() && matched == floors.tightPurchases()) {
            joint = true;
            return finish();
        }
        if (splitOnly || dual != null || aboveFloor != 1 || !floors.competingSources() || triedDirect)
            scarce = null;
        if (left < 32_768) return finish();
        if (protectedStock.isEmpty() || supplied.size() == external.size())
            return scarce != null ? beginDirect() : finish();
        // In the dual case, keeping the entire support hard would
        // recreate the verified contradiction.
        if (dual != null && !alternativePrice) return finish();
        releaseModel();
        return proposeDemand(left);
    }

    private boolean beginDirect() {
        triedDirect = true;
        sources = checked.recipes().values().iterator();
        phase = Phase.DIRECT;
        return false;
    }

    /** Producing X and Y together, then converting Y into more X, can
     * reduce the number of runs while consuming extra raw material. Try
     * direct production once on the same allowance. Never use failure of
     * the restricted proposal to rule out the original order. */
    private boolean direct(long left) {
        for (int i = 0; i < 64; i++) {
            if (left < 32_768) return endDirect();
            budget.check();
            if (inputs != null && inputs.hasNext()) {
                K input = inputs.next();
                if (RecipeCountModel.change(conversion, input) >= 0 || RecipeCountModel.change(jointSource, input) <= 0)
                    continue;
                clearScan();
                if (blocked) {
                    for (K key : protectedStock) { budget.check(); supplied.add(key); }
                    releaseModel();
                } else {
                    // As for a different rounding, continue the full proof
                    // even if this proposal cannot improve the first bill.
                    checkingAlternative = true;
                }
                budget.note("count_supply", "compare_direct_coproduct");
                return proposeDemand(left, conversion);
            }
            if (producers != null && producers.hasNext()) {
                jointSource = producers.next();
                if (jointSource.executionOutputs().size() > 1 && checked.recipes().containsKey(jointSource.id()) &&
                        RecipeCountModel.change(jointSource, convertedOutput) > 0)
                    inputs = conversion.inputs().keySet().iterator();
                continue;
            }
            if (!sources.hasNext()) return endDirect();
            conversion = sources.next();
            if (conversion.executionOutputs().size() != 1) continue;
            convertedOutput = conversion.executionOutputs().keySet().iterator().next();
            var options = compiler.producers(convertedOutput);
            if (options.size() > 1 && RecipeCountModel.change(conversion, convertedOutput) > 0)
                producers = options.iterator();
        }
        return false;
    }

    private void clearScan() {
        sources = producers = null;
        inputs = null;
        jointSource = null;
    }

    private boolean endDirect() {
        clearScan();
        return blocked ? finish() : assess();
    }

    /** For incomparable baskets keep both. Prefer the alternative only
     * when it buys the same keys and every purchase relative to the
     * opening stock is below the old ratio for the proven shortfall. */
    private boolean savesScarceInput() {
        if (scarce == null || !triedDirect || candidate.missingExact().size() != checked.missingExact().size())
            return false;
        var stockOfScarce = PlanningInventory.exactAmount(stock, scarce);
        if (stockOfScarce.signum() <= 0) return false;
        var shortfall = checked.missingExact().get(scarce);
        for (var purchase : candidate.missingExact().entrySet()) {
            budget.check();
            K key = purchase.getKey();
            if (!checked.missingExact().containsKey(key) || purchase.getValue().multiply(stockOfScarce)
                    .compareTo(shortfall.multiply(PlanningInventory.exactAmount(stock, key))) >= 0) return false;
        }
        return true;
    }

    private boolean compare() {
        for (int i = 0; i < 32 && priceScan.hasNext(); i++) {
            budget.check();
            var entry = priceScan.next();
            K key = entry.getKey();
            var price = entry.getValue();
            extra = extra.add(price.credit(candidate.missingExact().getOrDefault(key, BigInteger.ZERO)))
                    .subtract(price.credit(checked.missingExact().getOrDefault(key, BigInteger.ZERO)));
        }
        if (priceScan.hasNext()) return false;
        // With no unit conversions, never sum different materials. Prefer
        // fewer distinct imports or a smaller surplus over the same cut.
        // The existing frontier decides dominance and retains tradeoffs.
        publication = new RefillPublication<>(checked, candidate, budget);
        if (extra.signum() < 0 || extra.signum() == 0 &&
                (candidate.missingExact().size() < checked.missingExact().size() || savesScarceInput()))
            publication.preferProposal();
        attained = 0;
        phase = Phase.PUBLISH;
        return false;
    }

    private boolean finish() {
        phase = Phase.DONE;
        budget.note("count_supply", "verified=" + (checked != null) + "; blocked=" + blocked +
                "; tight=" + tight() + "; tight_transfer=" + tightTransfer() + "; work=" + work);
        return true;
    }

    boolean fundedStockTried() { return fundedStockTried; }
    boolean blocked() { return blocked; }
    boolean tight() { return blocked && checked != null && attained == checked.missingExact().size(); }
    GraphPlan<K> result() { return checked; }

    RefillWitnessCheck.Fold<K> fold() { return checkedFold; }

    long takeCharge() {
        if (checked == null) throw new IllegalStateException();
        long bytes = retained;
        retained = 0;
        return bytes;
    }

    private void releaseModel() {
        if (dual != null) { dual.close(); dual = null; }
        support = null;
        if (floors != null) { floors.close(); floors = null; }
        if (model != null) { model.close(); model = null; }
    }

    @Override public void close() {
        clearScan();
        releaseModel();
        if (publication != null) { publication.close(); publication = null; }
        if (cyclic != null) { cyclic.close(); cyclic = null; }
        if (demand != null) { demand.close(); demand = null; }
        if (replay != null) { replay.reset(); replay = null; }
        budget.release(memory + retained);
        memory = retained = 0;
    }
}
