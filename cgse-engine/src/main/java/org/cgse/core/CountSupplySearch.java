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
final class CountSupplySearch<K> implements AutoCloseable, PlanningBudget.Parked {
    private static final long TERMINAL_BYTES = 352;
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private enum Phase { LOAD, SEEDS, BOUNDS, DOMAIN, LOTS, PROPOSE, REPLAY, DESCENT, RESIDUAL, DEBITS, SUPPORT, RESUME, CERTIFY, REFINE, DIRECT, COMPARE, PUBLISH, DONE }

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
    private static final long DEMAND_WINDOW = 2_000_000L;
    private boolean paymentTurn;
    private CountCyclicStockSearch<K> cyclic;
    private RefillWitnessCheck<K> replay;
    private BalanceTrial<K> descent, neighbor;
    private CountSeedFloor<K> seeds;
    private CountBounds residual;
    private final Map<K, BigInteger> credits = new LinkedHashMap<>();
    private boolean fundedBeforeProof, bulkShortfall, outsideLots;
    private Map<K, BigInteger> relaxed;
    private int row;
    private long lotBytes;
    private PlanVerification.Fold<K> checkedFold;
    private RefillPublication<K> publication;
    private GraphPlan<K> candidate, checked, archive;
    private BigInteger extra = BigInteger.ZERO;
    private Iterator<Map.Entry<K, CountFarkasProof.Price>> priceScan;
    private Phase phase = Phase.LOAD;
    private long work, memory, retained;
    private boolean readmitted;
    private int index, attained, matched;
    private boolean blocked, fundedStockTried, alternativePrice, splitOnly, joint;
    private final List<K> protectedStock = new ArrayList<>();
    private K scarce, convertedOutput, pairedFloor;
    private boolean triedDirect, mixedSurplus;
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
        long before = budget.threadTicks();
        // When moved here, the existing funded stock search still owns its
        // original turn. Its work is charged to the order and it won't run
        // again after quantity analysis. All optional repairs share allowance.
        boolean fundedTurn = cyclic != null && fundedStockTried;
        try {
            budget.checkpoint();
            long left = allowance - work;
            if (left <= 0) {
                // The child charges its transferred remainder once. If a
                // firing word exists, settle it before any further search.
                if (paymentTurn && phase == Phase.PROPOSE && demand.assembly() == null) return propose(0);
                return settle();
            }
            return switch (phase) {
                case LOAD -> load(left);
                case SEEDS -> seedFloors(left);
                case BOUNDS -> {
                    boolean ready = advanceBounds();
                    if (ready && blocked) floors.discardSupport();
                    // A producer-free deficit already excludes a funded
                    // order. Only a preview needs the other price floors.
                    if (ready || floors.circulating()) phase = Phase.DOMAIN;
                    yield false;
                }
                case DOMAIN -> domain(left);
                case LOTS -> lots(left);
                case RESIDUAL -> propagate();
                case PROPOSE -> propose(left);
                case REPLAY -> verify();
                case DESCENT -> descend(false);
                case DEBITS -> checkDebits();
                case SUPPORT -> support(left);
                case RESUME -> resume(left);
                case CERTIFY -> certify(left);
                case REFINE -> refine(left);
                case DIRECT -> direct(left);
                case COMPARE -> compare();
                case PUBLISH -> {
                    if (!publication.step()) yield false;
                    checked = archive = publication.result();
                    yield finish();
                }
                case DONE -> true;
            };
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
            budget.failureDetail(failure);
            return retryMix();
        } finally {
            if (!fundedTurn) work += charges.add(budget, before);
        }
    }

    // The probe quota admits searches. If an actual firing word
    // already exists at that boundary, complete only that assembly
    // and replay on the same request account. No new ordering, startup
    // repair, or purchase search may be admitted from this path.
    private boolean settle() {
        // A retained bill does not invalidate a later fixed firing word.
        // Only the in-progress polish and strict comparison may complete.
        if (descent != null) {
            if (phase == Phase.REPLAY) return verify();
            if (phase == Phase.DESCENT && descent.assembly() != null) return descend(true);
        }
        // A price-free comparison can finish certifying the verified
        // bill against its mandatory debits. Zero admits no new trial.
        // An alternative reaches replay only after strict componentwise improvement.
        if (checked != null && !checkingAlternative)
            return blocked && phase == Phase.REFINE && dual == null ? refine(0) : finish();
        if (!blocked && !readmitted && !checkingAlternative) return finish();
        if (phase == Phase.REPLAY) return verify();
        if (phase != Phase.PROPOSE) return finish();
        var word = cyclic != null ? cyclic.assembly() : demand.assembly();
        if (word == null) return finish();
        if (!word.step()) return false;
        candidate = word.plan;
        if (candidate == null || !candidate.feasible() && !word.preview) return finish();
        if (cyclic != null) { cyclic.close(); cyclic = null; }
        else closeDemand();
        return replay(word);
    }

    private boolean load(long left) {
        model = RecipeCountModel.forProofs(compiler, target, amount, stock, Map.of(), external, Set.of(), true, budget);
        if (model == null) return finish();
        long bytes = 1024L + 192L * external.size() + TERMINAL_BYTES * model.rowKeys.size();
        // The parked view may have surrendered only its derived model.
        // Reuse the same domain reservation and external sets on reload.
        if (bytes > memory && !budget.tryReserve(bytes - memory)) return finish();
        boolean fresh = memory == 0;
        memory = Math.max(memory, bytes);
        if (fresh) {
            for (var key : external) {
                budget.compilationCheck();
                supplied.add(key);
                required.add(key);
            }
        }
        if (preserve && !splitOnly && !stock.isEmpty() && compiler.mode() == GraphMode.FULL) {
            seeds = new CountSeedFloor<>(model, compiler, budget);
            phase = Phase.SEEDS;
            return false;
        }
        return seedFloors(left);
    }

    private boolean seedFloors(long left) {
        if (seeds != null) {
            if (!seeds.step()) return false;
            seeds.close();
            seeds = null;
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

    // Only before the first terminal scan. There is no bill, proof, split,
    // or paused propagation to retain. Rebuilding uses the same cumulative
    // allowance if the direct trial fails, never a fresh local budget.
    @Override public boolean releaseFor(long shortage) {
        if (index != 0 || !preferBalance() || checked != null) return false;
        long vacant = TERMINAL_BYTES * model.rowKeys.size();
        if (shortage > model.memory + floors.retainedBytes() + vacant) return false;
        releaseModel();
        budget.release(vacant);
        memory -= vacant;
        readmitted = true;
        phase = Phase.LOAD;
        return true;
    }

    private boolean domain(long left) {
        if (splitOnly && !floors.hasMix()) return finish();
        for (int i = 0; i < 64 && index < model.rowKeys.size(); i++, index++) {
            budget.check();
            K key = model.rowKeys.get(index);
            if (target.equals(key) || !compiler.producers(key).isEmpty() || compiler.hasVerificationProducer(key)) continue;
            supplied.add(key);
            if (!splitOnly && compiler.mode() == GraphMode.FULL &&
                    !external.contains(key) && !floors.hasMix() && !floors.stockDominated()) credit(index, key);
            boolean unavoidable = floors.shortage(index).signum() > 0;
            // All external keys were inserted at load. Remember the row,
            // not the catalog id: the physical model omits external rows.
            if ((unavoidable || floors.purchased(index).signum() > 0) && required.add(key))
                purchaseRow = index;
            // Lots only relax terminal inputs that already have stock. Their
            // rows have no producers, so changing them cannot reduce a propagated
            // floor on another raw input. A routing purchase alone is not a floor.
            if (unavoidable && !external.contains(key) && !credits.containsKey(key)) outsideLots = true;
        }
        if (index < model.rowKeys.size()) return false;
        index = 0;
        if (supplied.size() == external.size()) return finish();
        // No later pass adds an intermediate key. Prices, retained stock
        // and debit checks all range over these terminals or a subset.
        long unused = TERMINAL_BYTES * Math.max(0, model.rowKeys.size() - supplied.size());
        memory -= unused;
        budget.release(unused);
        boolean fullTrial = floors.stockDominated() || floors.hasMix();
        // When only part of the raw supply needs replenishing, keep the
        // other stock bounds while repairing the existing vector. This
        // restricted probe cannot prove anything about other purchases.
        // Only a parked preflight evicted by a competing direct
        // balance gets a second chance to use its recomputed floors.
        // Keep the original external set and every raw stock bound.
        boolean probe = !fullTrial && floors.groupedFloors() != null &&
                (blocked ? required.size() < supplied.size() : readmitted);
        if ((fullTrial || probe) && (!blocked || required.size() > external.size())) {
            // This one paid retry has now left the parked state.
            // Drop only the optional support heuristic, not the floors.
            if (!blocked && probe) floors.retireSeparator();
            fundedStockTried = !blocked && !probe;
            cyclic = new CountCyclicStockSearch<>(compiler, target, amount, stock, blocked ? required : external,
                    Map.of(), Set.of(), preserve, true, budget, started);
            cyclic.startAtFloors(model, floors, probe);
            if (blocked) cyclic.terminalBoundary(external,
                    required.size() == external.size() + 1 ? model.rowKeys.get(purchaseRow) : null);
            phase = Phase.PROPOSE;
            return false;
        }
        return proposeDemand(left);
    }

    // A terminal row has net debit in g Z. Give the proposal one new
    // lot, or the mandatory shortage if larger, rounded onto that lattice.
    // No credit is ever applied to the physical order or to a proof.
    private void credit(int r, K key) {
        var have = PlanningInventory.exactAmount(stock, key);
        if (have.signum() == 0) return;
        var row = model.constraints.get(r);
        budget.charge(1L + row.terms().size() / 4);
        var g = row.coefficientGcd();
        if (g.signum() <= 0 || !budget.tryReserve(192)) return;
        memory += 192;
        if (floors.shortage(r).compareTo(g) > 0) bulkShortfall = true;
        else if (floors.shortage(r).signum() > 0 && row.terms().size() == 2) pairedFloor = key;
        var needed = have.add(floors.shortage(r).max(g));
        credits.put(key, CheckedAmounts.ceilDiv(needed, g).multiply(g).subtract(have));
    }

    private boolean withinLots(GraphPlan<K> plan) {
        for (var item : plan.missingExact().entrySet()) {
            budget.check();
            if (item.getValue().compareTo(credits.getOrDefault(item.getKey(), BigInteger.ZERO)) > 0) return false;
        }
        return true;
    }

    // Reach the next lattice point in every stocked terminal's debit row.
    // This proposes an order, never a floor or a proof. Keep the first bill
    // while trying it, and resume ordinary repricing if the trial stalls.
    private boolean startLots(long left) {
        long bytes = 512L + 384L * model.rowKeys.size();
        if (!budget.tryReserve(bytes)) return resumePricing(left);
        lotBytes = bytes;
        relaxed = new LinkedHashMap<>();
        phase = Phase.LOTS;
        return false;
    }

    private boolean lots(long left) {
        if (neighbor == null) {
            for (int i = 0; i < 64 && row < model.rowKeys.size(); i++, row++) {
                budget.check();
                K key = model.rowKeys.get(row);
                var have = PlanningInventory.exactAmount(stock, key);
                if (have.signum() <= 0) continue;
                var credit = credits.getOrDefault(key, BigInteger.ZERO);
            if (credit.signum() > 0 && !checked.missingExact().containsKey(key) && have.compareTo(credit) > 0) {
                // Keep the expensive inputs at their initial lot cap.
                // Give unquoted inputs headroom halfway (in log scale)
                // between that cap and their stock. This scales with
                // units and admits small multi-lot substitutions.
                credit = have.multiply(credit).sqrt().max(credit);
                credits.put(key, credit);
            }
            relaxed.put(key, have.add(credit));
            }
            if (row < model.rowKeys.size()) return false;
            neighbor = new BalanceTrial<>(compiler, target, amount, PlanningInventory.exactSnapshot(relaxed),
                    external, preserve, true, budget, started);
            neighbor.priceAgainst(stock);
            relaxed = null;
        }
        if (!neighbor.step()) {
            if (neighbor.needsExchange()) return resumePricing(left);
            return false;
        }
        candidate = neighbor.result();
        if (candidate == null || !withinLots(candidate)) return resumePricing(left);
        var assembly = neighbor.assembly();
        closeLots();
        return replay(assembly);
    }

    private void closeLots() {
        if (neighbor != null) { neighbor.close(); neighbor = null; }
        relaxed = null;
        budget.release(lotBytes);
        lotBytes = 0;
    }

    private boolean resumePricing(long left) {
        closeLots();
        return finishRefinement(left);
    }

    private boolean proposeDemand(long left) {
        return proposeDemand(left, supplied, null);
    }

    private boolean proposeDemand(long left, Set<K> terminals, GraphRecipe<K> omit) {
        demand = new CountDemandSearch<>(compiler, target, amount, stock, terminals, Map.of(), Set.of(),
                preserve, true, budget, started).terminalBoundary(external, Math.min(DEMAND_WINDOW, left));
        keepCorner = !checkingAlternative && !blocked && floors != null && floors.circulating();
        if (omit != null) demand.avoidConversion(omit);
        if (model != null) demand.borrow(model);
        if (keepCorner) demand.keepCorner();
        phase = Phase.PROPOSE;
        return false;
    }

    private boolean keepCorner, checkingAlternative, deferredProof;
    private long candidateBytes, savedBytes;

    private void closeDemand() {
        paymentTurn = false;
        if (demand != null) demand.close();
        demand = null;
        keepCorner = false;
    }

    private CountCyclicStockSearch<K> deferred;
    private boolean mixCompared, projectionPending;
    private int purchaseRow;
    private Iterator<Map.Entry<Integer, BigInteger>> mixTerms;
    private BigInteger balance;

    // A spare co-product need not cost another lot of the scarce input.
    // Evaluate its original row while the adjusted counts are suspended.
    // Equality changes proposal order only. Startup loans, scheduling and
    // physical replay can still fail or leave a bill above the floor.
    private boolean compareMix(long left) {
        if (mixTerms == null) {
            budget.check();
            var minimum = floors.shortage(purchaseRow);
            if (!cyclic.exactDebitRow() || minimum.signum() <= 0) return projectMix(left);
            var original = model.constraints.get(purchaseRow);
            balance = original.upper().add(minimum).negate();
            mixTerms = original.terms().entrySet().iterator();
        }
        for (int i = 0; i < 64 && mixTerms.hasNext(); i++) {
            budget.check();
            var term = mixTerms.next();
            balance = CountBounds.addProduct(balance, term.getValue(), cyclic.proposedRuns(term.getKey()));
        }
        if (mixTerms.hasNext()) return false;
        if (balance.signum() != 0) return projectMix(left);
        mixTerms = null;
        balance = null;
        projectionPending = true;
        return false;
    }

    private boolean projectMix(long left) {
        mixTerms = null;
        balance = null;
        deferred = cyclic;
        cyclic = null;
        return proposeDemand(left, required, null);
    }

    // Retry the other ordering once if the first could not be replayed.
    // A successful first bill stays published during normal refinement.
    private boolean retryMix() {
        if (deferred == null && (!projectionPending || work >= allowance)) return finish();
        if (replay != null) {
            replay.reset(); replay = null;
            budget.release(candidateBytes);
            retained -= candidateBytes;
        }
        closeDemand();
        candidate = null;
        if (projectionPending) {
            projectionPending = false;
            if (cyclic != null) { cyclic.close(); cyclic = null; }
            return proposeDemand(allowance - work, required, null);
        }
        cyclic = deferred;
        deferred = null;
        phase = Phase.PROPOSE;
        return false;
    }

    private boolean propose(long left) {
        AllocationSearch.Candidate<K> assembly;
        if (cyclic != null) {
            if (mixTerms != null) return compareMix(left);
            if (!cyclic.step()) {
                // A joint projection may improve a mixed-source surplus.
                // A rejected proposal can still try the other ordering.
                if (!mixCompared && blocked && bulkShortfall && left > DEMAND_WINDOW &&
                        required.size() == external.size() + 1 && cyclic.mixedSurplus() &&
                        checked == null && floors.competingSources()) {
                    mixCompared = true;
                    return compareMix(left);
                }
                return false;
            }
            candidate = cyclic.result();
            if (projectionPending && candidate == null) return retryMix();
            mixedSurplus = candidate != null && cyclic.mixedSurplus();
            assembly = cyclic.assembly();
            long remainder = cyclic.unspentPaymentWork();
            cyclic.close();
            cyclic = null;
            if (candidate == null && fundedBeforeProof) {
                fundedBeforeProof = false;
                return beginDirect();
            }
            if (candidate == null && deferredProof) {
                deferredProof = false;
                return resume(left);
            }
            if (candidate == null) {
                if (checked != null) return finish();
                // Only a complete stock cut retires the funded branch. Its
                // first terminal proposal may use the same service window,
                // never the sum of the two local allowances.
                long transfer = Math.min(DEMAND_WINDOW, remainder);
                paymentTurn = blocked && !splitOnly && transfer > left;
                return proposeDemand(paymentTurn ? transfer : left);
            }
        } else {
            if (!demand.advanceProposal(checkingAlternative)) return false;
            candidate = demand.result();
            if (candidate == null) {
                if (deferred != null) return retryMix();
                closeDemand();
                if (checkingAlternative && blocked && mixedSurplus) {
                    // A restricted projection can decline while the shared
                    // row model is live. Retain the ordinary attempt and its
                    // final alternative, which can release that model first.
                    checkingAlternative = mixedSurplus = triedDirect = false;
                    return proposeDemand(left, required, null);
                }
                if (checkingAlternative) return assess();
                // Keeping all other stocked imports hard did not work.
                return scarce != null && !triedDirect ? beginDirect() : finish();
            }
            assembly = demand.assembly();
            if (!keepCorner) closeDemand();
        }
        return replay(assembly);
    }

    private boolean replay(AllocationSearch.Candidate<K> assembly) {
        // An alternative must dominate the retained bill to merit replay.
        // Do not spend a second charged pass after the physical check succeeds.
        if (checkingAlternative && !improves()) {
            candidate = checked;
            return assess();
        }
        long bytes = assembly.witnessBytes();
        if (!budget.tryReserve(bytes)) return retryMix();
        candidateBytes = bytes;
        retained += bytes;
        replay = new RefillWitnessCheck<>(compiler, stock, external, Map.of(), Set.of(), true, budget);
        if (checked != null && !checkingAlternative && descent == null) replay.compareOpening(checked);
        replay.fromAssembly(assembly);
        phase = Phase.REPLAY;
        return false;
    }

    // Recomputing a physical order can lower the required circulating
    // reserves. Revisit its paid columns only after a strict componentwise
    // decrease, always using the newly verified seed obligations.
    private boolean descend(boolean settling) {
        if (descent == null) {
            descent = new BalanceTrial<>(compiler, target, amount, stock, external, preserve, true, budget, started);
            descent.trimWitness(checked);
        }
        if (!(settling ? descent.settleAssembly() : descent.step())) return false;
        if (descent.result() == null) return settling ? finish() : resumeDebits();
        candidate = descent.result();
        return replay(descent.assembly());
    }

    private boolean resumeDebits() {
        descent.close();
        descent = null;
        if (blocked) phase = Phase.REFINE;
        else if (floors.groupedFloors() != null) {
            residual = CountBounds.groupedPropagation(floors.groupedFloors(), model.constraints, budget);
            phase = Phase.RESIDUAL;
        } else phase = Phase.DEBITS;
        return false;
    }

    private boolean propagate() {
        if (!residual.step()) return false;
        blocked |= residual.blocked();
        residual.close();
        residual = null;
        phase = blocked ? Phase.REFINE : Phase.DEBITS;
        return false;
    }

    private boolean verify() {
        if (!replay.step(candidate, true)) return false;
        boolean polishing = descent != null;
        if ((checkingAlternative || polishing) && !replay.accepted()) {
            replay.reset();
            replay = null;
            budget.release(candidateBytes);
            retained -= candidateBytes;
            candidate = checked;
            if (polishing && work >= allowance) return finish();
            return polishing ? resumeDebits() : assess();
        }
        if (!replay.accepted()) return retryMix();
        projectionPending = false;
        boolean projectedMix = deferred != null;
        if (projectedMix) { deferred.close(); deferred = null; }
        // This replay certifies a single physical word. Publish it before
        // retiring the old assembly or starting price/lot comparisons.
        if (!candidate.alternatives().isEmpty()) candidate = candidate.withAlternatives(List.of());
        boolean replaces = checkingAlternative || polishing || candidate.feasible();
        boolean compare = checked != null && !replaces;
        if (compare) {
            publication = new RefillPublication<>(checked, candidate, budget);
            checked = archive = replay.differentOpening(checked) ?
                    checked.withAlternatives(List.of(candidate)) :
                    RefillPublication.interrupted(checked, candidate, budget);
        } else {
            checked = candidate;
            archive = null;
            if (replaces) {
                budget.release(savedBytes);
                retained -= savedBytes;
            }
            savedBytes = candidateBytes;
        }
        if (polishing) {
            descent.close();
            descent = null;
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
        if (candidate.feasible()) return finish();
        if (compare) {
            priceScan = prices.entrySet().iterator();
            phase = Phase.COMPARE;
            return false;
        }
        if (checkingAlternative) {
            // The accepted word gets its own check against the original floors.
            if (blocked) index = attained = matched = aboveFloor = 0;
            return assess();
        }
        // The verified alternative can now fund an ordinary strict
        // descent. All other bills keep the previous repricing policy.
        if (blocked && !projectedMix && (bulkShortfall ||
                checked.missingExact().size() <= required.size() - external.size() && !abovePairedLot()))
            phase = Phase.REFINE;
        else if (compiler.mode() == GraphMode.FULL && !splitOnly &&
                floors.competingSources() && !stock.isEmpty()) phase = Phase.DESCENT;
        else phase = Phase.DEBITS;
        return false;
    }

    // Paying the minimum number of distinct inputs need not minimize
    // quantity. A verified one-key overdraft can still be reduced through
    // its two consumers. The old bill stays published during strict descent.
    private boolean abovePairedLot() {
        if (pairedFloor == null || floors == null || required.size() != external.size() + 1 ||
                checked.missingExact().size() != 1) return false;
        return checked.missingExact().getOrDefault(pairedFloor, BigInteger.ZERO)
                .compareTo(credits.get(pairedFloor)) > 0;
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
        if (!blocked && work >= allowance) return finish();
        if (!blocked && keepCorner && demand.compareFloor(checked.missingExact())) {
            keepCorner = false;
            checkingAlternative = true;
            phase = Phase.PROPOSE;
            return false;
        }
        closeDemand();
        checkingAlternative = false;
        if (!blocked && !triedDirect && canRetry()) {
            // A nearby funded allocation may already be executable. Move its
            // existing turn before the direct-conversion and dual searches,
            // retaining both continuations on failure.
            if (!credits.isEmpty() && withinLots(checked)) {
                fundedBeforeProof = true;
                return fundedRetry();
            }
            return beginDirect();
        }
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

    private boolean advanceBounds() {
        try {
            return floors.step();
        } finally {
            // Propagation may prove a shortage before processing an unrelated
            // row in the same slice. Nothing about its unfinished prices is final.
            blocked |= floors.blocked();
        }
    }

    private boolean resume(long left) {
        phase = Phase.RESUME;
        if (!advanceBounds()) return false;
        if (blocked) phase = Phase.REFINE;
        else {
            dual = new CountFarkasProof(model.recipes.size(), model.constraints, budget, left);
            phase = Phase.CERTIFY;
        }
        return false;
    }

    private boolean certify(long left) {
        if (!dual.step()) return false;
        blocked |= dual.blocked();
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
        if (dual != null) dual.close();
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
        // A monotone repair may have bought a whole spare lot through
        // two competing routes. Reprice the constrained terminal domain
        // jointly, retaining the physically verified incumbent throughout.
        if (mixedSurplus && aboveFloor > 0) {
            // A repair paying a conversion and its co-product together can
            // overdraw the only input still above its proven floor. Reserve
            // the other half for the original mixed-source trial.
            if (scarce != null && protectedStock.isEmpty() && left / 2 >= 32_768) return beginDirect();
            mixedSurplus = false;
            return proposeDemand(left, required, null);
        }
        // For deficits larger than a lot, first fix overdrawn
        // mandatory supplies through the usual pricing search.
        if (!outsideLots && (!bulkShortfall || aboveFloor == 0) && !tight() && dual == null &&
                !credits.isEmpty() && !withinLots(checked)) return startLots(left);
        return finishRefinement(left);
    }

    private boolean finishRefinement(long left) {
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
            if (left < 32_768) return endDirect(left);
            budget.check();
            if (inputs != null && inputs.hasNext()) {
                K input = inputs.next();
                if (RecipeCountModel.change(conversion, input) >= 0 || RecipeCountModel.change(jointSource, input) <= 0)
                    continue;
                clearScan();
                if (blocked && mixedSurplus) {
                    // One alternative, strictly compared with the earned bill.
                    // On failure the original constrained demand is still live.
                    checkingAlternative = true;
                    return proposeDemand(left / 2, supplied, conversion);
                }
                if (blocked) {
                    for (K key : protectedStock) { budget.check(); supplied.add(key); }
                    releaseModel();
                } else {
                    // As for a different rounding, continue the full proof
                    // even if this proposal cannot improve the first bill.
                    checkingAlternative = true;
                }
                budget.note("count_supply", "compare_direct_coproduct");
                return proposeDemand(left, supplied, conversion);
            }
            if (producers != null && producers.hasNext()) {
                jointSource = producers.next();
                if (jointSource.executionOutputs().size() > 1 && checked.recipes().containsKey(jointSource.id()) &&
                        RecipeCountModel.change(jointSource, convertedOutput) > 0)
                    inputs = conversion.inputs().keySet().iterator();
                continue;
            }
            if (!sources.hasNext()) return endDirect(left);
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

    private boolean endDirect(long left) {
        clearScan();
        if (blocked && mixedSurplus) return assess();
        if (blocked) return finish();
        // A proposal which can buy every raw ingredient may choose an
        // expensive branch just to save a few runs. Restore the stock
        // constraints on its entire bill together, leaving other choices
        // open. Keep the original proposal and proof on failure.
        if (left >= 32_768 && canRetry() && !credits.isEmpty() && !withinLots(checked)) {
            var bill = checked.missingExact().keySet();
            if (supplied.size() - external.size() <= bill.size()) return assess();
            for (var key : bill) {
                budget.check();
                if (!credits.containsKey(key)) return assess();
            }
            long bytes = 128L + 96L * supplied.size();
            if (!budget.tryReserve(bytes)) return assess();
            memory += bytes;
            var remaining = new LinkedHashSet<K>();
            for (var key : supplied) {
                budget.check();
                if (!bill.contains(key)) remaining.add(key);
            }
            checkingAlternative = true;
            return proposeDemand(left, remaining, null);
        }
        return assess();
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
        boolean near = !credits.isEmpty() && withinLots(candidate);
        boolean local = !credits.isEmpty() && withinLots(checked);
        if (extra.signum() < 0 || extra.signum() == 0 && (near != local ? near :
                candidate.missingExact().size() < checked.missingExact().size() || savesScarceInput()))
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

    boolean checkedOptions(GraphPlan<K> plan) {
        return PlanRetention.sameArchive(archive, plan);
    }

    PlanVerification.Fold<K> fold() { return checkedFold; }

    // The owner may retain the first verified physical word while we
    // continue improving it. Fold, model and later alternatives stay here.
    long takeOpeningCharge() {
        if (checked == null || checked.feasible() || !checked.alternatives().isEmpty() ||
                savedBytes <= 0 || savedBytes > retained) return 0;
        long bytes = savedBytes;
        savedBytes = 0;
        retained -= bytes;
        return bytes;
    }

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
        mixTerms = null;
        balance = null;
        clearScan();
        if (seeds != null) { seeds.close(); seeds = null; }
        closeLots();
        if (residual != null) { residual.close(); residual = null; }
        releaseModel();
        if (descent != null) { descent.close(); descent = null; }
        if (publication != null) { publication.close(); publication = null; }
        if (deferred != null) { deferred.close(); deferred = null; }
        if (cyclic != null) { cyclic.close(); cyclic = null; }
        if (demand != null) { demand.close(); demand = null; }
        if (replay != null) { replay.reset(); replay = null; }
        budget.release(memory + retained);
        memory = retained = 0;
    }
}
