// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static org.cgse.core.CapturedProof.Claim.*;

/**
 * Optional continuation, owned by one frozen FULL request and one word.
 * The physical result is visible before this starts. Each successful claim
 * can be committed independently of more expensive or interrupted rounds.
 */
final class CapturedCertification<K> implements AutoCloseable {
    private enum Phase { READ, STOCK, TYPES, UNITS, SEEDS, SEED_UNITS, PRICE, CHECK, INVOICE, DONE }

    // Only facts observable on a checked physical word can shape a proof.
    // Archived words have the same data and need no compiler or continuation.
    private record Word<K>(Map<K, BigInteger> initial, Map<K, Long> seeds, boolean preserve,
                           Map<String, GraphRecipe<K>> recipes) {
        static <K> Word<K> from(GraphPlan<K> plan) {
            return PlanRetention.usable(plan)
                    ? new Word<>(plan.initialExact(), plan.seeds(), plan.preserveSeeds(), plan.recipes()) : null;
        }
    }

    private final CapturedBounds.Order<K> order;
    private GraphPlan<K> live;
    private Word<K> word;
    private boolean early;
    private Map<K, BigInteger> bill;
    private final PlanningBudget budget;
    private final int sourceSize;
    private final java.util.function.IntFunction<CapturedBounds.Rule<K>> source;
    private final List<CapturedBounds.Rule<K>> rules = new ArrayList<>();
    private final CapturedBounds<K> bounds;
    private final EnumSet<CapturedProof.Claim> claims = EnumSet.noneOf(CapturedProof.Claim.class);
    private CapturedBounds.Facts<K> paid = CapturedBounds.Facts.empty();
    private CapturedBounds.Price<K> price = CapturedBounds.Price.empty();
    private CapturedPriceSearch<K> separation;
    private Set<K> protectedKeys;
    private Iterator<K> keys;
    private Iterator<CapturedBounds.Price<K>> priorPrices;
    private Phase phase = Phase.READ;
    private Phase afterSeeds;
    private boolean checkedStartup;
    // A stronger quantity bound need not imply a previously certified
    // support bound. Never replace a cut that another obligation used.
    private final List<CapturedBounds.Price<K>> checked = new ArrayList<>();
    // Each bound is independent. Replacing the latest price must not
    // forget keys justified by a different price on the same invoice.
    private final Set<K> needed = new HashSet<>(), tight = new HashSet<>();
    private final Set<K> triedType = new HashSet<>(), triedUnit = new HashSet<>();
    private record Margin<K>(CapturedBounds.LotCut<K> cut, BigInteger excess) {}
    private final List<Margin<K>> margins = new ArrayList<>();
    private CapturedBounds.LotCut<K> cut;
    private BigInteger linear;
    private CapturedBounds.Floor<K> floor;
    private CapturedBounds<K>.Units.Lots lots;
    private CapturedBounds<K>.Units units;
    private boolean direct, triedDirect, triedSupport, residual, propagated, pricedStacks, quoted;
    private CapturedWordPrice<K> quote;
    private final Set<K> materials = new HashSet<>();
    private long memory, pendingPriceBytes;
    private int at;

    CapturedCertification(List<CapturedCatalog.Entry<K>> entries, CapturedBounds.Order<K> order,
                          GraphPlan<K> plan, PlanningBudget budget) {
        this(order, budget, entries.size(), index -> {
            var recipe = entries.get(index).recipe();
            return recipe.captureBounded() ? null : new CapturedBounds.Rule<>(recipe);
        });
        early = plan == null;
        bind(plan);
    }

    // A loan of the delivery key changes the stock coordinate fixed by
    // both objectives. Keep its physical preview with the publisher, but
    // give the proof search just the original-stock query, as on resume.
    private void bind(GraphPlan<K> plan) {
        bill = plan == null ? Map.of() : CapturedProof.refillBill(plan.missingExact(), order.target());
        live = plan != null && (plan.feasible() || !bill.isEmpty()) ? plan : null;
        word = Word.from(live);
    }

    // The caller has replayed this immutable certificate against an independent target.
    static CapturedCertification<Integer> resume(CapturedProof.Admission input, PlanningBudget budget) {
        var base = input.proof();
        var req = base.request();
        var patterns = base.snapshot().patterns();
        var order = new CapturedBounds.Order<>(req.target(), req.amount(), req.stock(), req.external(),
                req.requiredSeeds(), req.forceCraft());
        var continuation = new CapturedCertification<>(order, budget, patterns.size(), i -> {
            var pattern = patterns.get(i);
            return pattern.complete() ? new CapturedBounds.Rule<>(pattern.inputs(), pattern.outputs(), pattern.external()) : null;
        });
        var prior = base.evidence();
        continuation.bill = CapturedProof.refillBill(prior.bill(), req.target());
        continuation.claims.addAll(prior.claims());
        // A target loan admits only a stock query. Do not treat this
        // conditional execution as a funded word when its bill is hidden.
        if (prior.conditional() != null && continuation.bill.isEmpty()) return continuation;
        var witness = base.witness() != null ? base.witness() : prior.conditional();
        if (witness != null)
            continuation.word = new Word<>(witness.initial(), witness.seeds(), req.preserve(), witness.recipes());
        continuation.checkedStartup = input.accounted();
        // Admission has already checked all inequalities. A bound can
        // separate a whole set of purchases without forcing a single key.
        // Defer this optional inference to the continuation's own budget.
        if (prior.bill().size() > 1 && !prior.valuations().isEmpty() && !prior.claims().contains(REFILL_TYPES))
            continuation.priorPrices = prior.valuations().stream().map(CapturedProof.Valuation::price).iterator();
        continuation.needed.addAll(input.needed());
        continuation.tight.addAll(input.tight());
        return continuation;
    }

    private CapturedCertification(CapturedBounds.Order<K> order, PlanningBudget budget, int sourceSize,
                                  java.util.function.IntFunction<CapturedBounds.Rule<K>> source) {
        this.source = source;
        this.sourceSize = sourceSize;
        this.order = order;
        this.budget = budget;
        bounds = new CapturedBounds<>(rules, order, budget::check, n -> {
            if (n.bitLength() > Long.SIZE) budget.charge((n.bitLength() - 1L) / Long.SIZE);
        });
    }

    CapturedBounds.Facts<K> paid() { return paid; }

    // The entire stock model is already indexed, before attachment to a
    // specific word. An optimistic closure that still fails after removing
    // one purchased unit proves tightness for this exact one-key bill.
    private Map<K, BigInteger> tightBill;
    boolean tightSingle(Map<K, BigInteger> payment) {
        if (!early || rules.size() != sourceSize || !paid.has(ORIGINAL_INFEASIBLE) ||
                payment.size() != 1) return false;
        var key = payment.keySet().iterator().next();
        if (order.target().equals(key) || order.external().contains(key) ||
                !bounds.blocked(payment, key, null)) return false;
        tightBill = payment;
        return true;
    }

    Set<K> startupKeys() {
        return checkedStartup && protectedKeys != null && bounds.requiredSeedsCovered(word.seeds()) ? protectedKeys : null;
    }

    // A checked original-stock cut precedes the bill. Its slope can certify
    // quantities on the later physical word without repeating compilation.
    void attach(GraphPlan<K> verified, CapturedBounds.Facts<K> facts) {
        if (!early || !paid.has(ORIGINAL_INFEASIBLE) || verified.feasible())
            throw new PlanChannel.Conflict();
        paid = facts;
        claims.addAll(facts.claims());
        early = false;
        bind(verified);
        if (bill.isEmpty()) { phase = Phase.DONE; return; }
        if (tightBill != null && tightBill.equals(bill)) tight.addAll(bill.keySet());
        keys = bill.keySet().iterator();
        phase = price.present() ? Phase.INVOICE : Phase.TYPES;
    }

    private boolean reserve(long bytes) {
        if (bytes < 0 || !budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }

    // The proof model borrows immutable candidate lists. Maps and wide
    // amounts are allocated by key; only sparse incidence needs edge space.
    private boolean admit(K key) {
        if (materials.contains(key)) return true;
        if (!reserve(896)) return false;
        materials.add(key);
        return true;
    }

    // Share only the primary word whose prefix was inspected. An archive
    // substitution or a different bill cannot inherit this evidence.
    void startup(GraphPlan<K> accounted) {
        checkedStartup = PlanRetention.sameWitness(accounted, live);
    }

    // Even an attached word whose quantity bounds follow from an earlier
    // inventory separator can have independent seed obligations.
    private Phase seedsThen(Phase next) {
        if (afterSeeds != null || word == null || !word.preserve() ||
                claims.contains(SEED_TYPES) && claims.contains(SEED_PARETO)) return next;
        afterSeeds = next;
        return Phase.SEEDS;
    }

    private CapturedCountProjection<K> counts;
    private CapturedCountProjection<K>.Check question;
    private CapturedProof.Claim checking;
    private K subject;
    private final ArrayList<Integer> derivation = new ArrayList<>();
    private final List<CapturedProof.Projection<K>> proved = new ArrayList<>();
    private boolean projecting, rowReserved, invoiceProbe;
    private long projectionStorage;

    private boolean keepProjection(long bytes) {
        if (!reserve(bytes)) return false;
        projectionStorage += bytes;
        return true;
    }

    boolean step() {
        if (projecting) {
            if (!countStep()) return false;
            if (!invoiceProbe || claims.contains(REFILL_PARETO)) return true;
            // The interval check is incomplete. Preserve published cuts and
            // give the untouched remaining account to the price search.
            discardPartial();
            counts = null;
            question = null;
            derivation.trimToSize();
            budget.release(projectionStorage);
            memory -= projectionStorage;
            projecting = false;
            at = 0;
            return false;
        }
        if (!ordinaryStep()) return false;
        if (invoiceProbe) return true;
        // Spend no search quota on this relaxation while the stock frontier
        // still needs it. A funded word closes the stock question directly.
        if (early || phase == Phase.READ || rules.size() != sourceSize ||
                word != null && bill.isEmpty() || claims.contains(ORIGINAL_INFEASIBLE) &&
                (bill.isEmpty() || claims.containsAll(List.of(REFILL_TYPES, REFILL_PARETO)))) return true;
        // Return the current receipt before the next optional workspace
        // reservation. That reservation can observe a deadline or a cancellation.
        projecting = true;
        return false;
    }

    private boolean countStep() {
        if (counts == null) {
            if (!keepProjection(1024)) return true;
            counts = new CapturedCountProjection<>(order, budget::charge, this::keepProjection, true);
            at = 0;
        }
        if (at < rules.size()) return !counts.add(rules.get(at++));
        if (checking == null) {
            counts.seal();
            counts.index();
            if (claims.contains(ORIGINAL_INFEASIBLE)) return nextChallenge();
            checking = ORIGINAL_INFEASIBLE;
            question = counts.new Check(Map.of(), null, null);
            return false;
        }
        if (question == null) {
            if (checking == REFILL_PARETO && invoiceProbe && !checkedBindings && live != null && word != null) {
                if (!inspectDebits()) return false;
                checkedBindings = true;
                releaseDebits();
            }
            subject = keys.next();
            boolean support = checking == REFILL_TYPES;
            if (!covers(subject, support)) {
                question = support ? counts.new Check(Map.of(), null, subject) : counts.new Check(bill, subject, null);
            } else if ((support ? needed : tight).size() == bill.size()) {
                claims.add(checking);
                publish();
                return nextChallenge();
            }
            return false;
        }
        // Do not discover a contradiction and then ask for space to keep it.
        if (!rowReserved && !reserve(64)) return true;
        rowReserved = true;
        boolean finished = question.step();
        if (question.blocked || question.tightening) {
            rowReserved = false;
            derivation.add(question.rowIndex);
        }
        if (!finished) return false;
        boolean blocked = question.blocked;
        question = null;
        if (blocked) {
            proved.add(new CapturedProof.Projection<>(checking, subject, derivation, counts.pooled()));
            derivation.clear();
            if (checking != ORIGINAL_INFEASIBLE) {
                var covered = checking == REFILL_TYPES ? needed : tight;
                covered.add(subject);
                if (covered.size() < bill.size()) return false;
            }
            claims.add(checking);
            publish();
        } else {
            if (checking != REFILL_TYPES) return true;
            // No global support claim. Keep all previously published cuts,
            // but never attach a partial support derivation to a unit claim.
            discardPartial();
        }
        return nextChallenge();
    }

    private void discardPartial() {
        // The two membership sets also feed price checks. An incomplete
        // projection must not grant credit after its row trace is gone.
        int keep = paid.projections().size();
        while (proved.size() > keep) {
            budget.check();
            var cut = proved.remove(proved.size() - 1);
            (cut.claim() == REFILL_TYPES ? needed : tight).remove(cut.key());
            projectionStorage += 64L * cut.rows().size();
        }
        projectionStorage += 64L * derivation.size();
        derivation.clear();
    }

    private boolean nextChallenge() {
        if (bill.isEmpty() || checking == REFILL_PARETO) return true;
        if (checking != REFILL_TYPES && !claims.contains(REFILL_TYPES)) checking = REFILL_TYPES;
        else if (!claims.contains(REFILL_PARETO)) checking = REFILL_PARETO;
        else return true;
        keys = bill.keySet().iterator();
        return false;
    }

    // A price, a first-use bound and an integer projection may justify
    // different entries of the same invoice. After the first gap, resume
    // from the untested keys. A failed stock closure stays failed for this
    // key, but a later price can still cover it.
    private boolean covers(K key, boolean support) {
        var covered = support ? needed : tight;
        if (covered.contains(key)) return true;
        for (var m : margins) {
            if (support ? bounds.forces(m.cut().price(), key) :
                    units.marginal(m.cut(), key, bill).compareTo(m.excess()) > 0)
                return covered.add(key);
        }
        if (!(support ? triedType : triedUnit).add(key)) return false;
        if (!(support ? bounds.blocked(Map.of(), null, key) : bounds.blocked(bill, key, null))) return false;
        return covered.add(key);
    }

    // When the full model does not fit, its partial index proves nothing.
    // Reuse the base workspace to check all original gates with zero output.
    // Never attach another word or infer objective bounds from a partial index.
    private CapturedBounds<K>.Opening opening;

    private boolean declineIndex() {
        if (early || word != null || !bill.isEmpty() || !claims.isEmpty()) return true;
        var zero = bounds.new Opening();
        if (!zero.shortfall()) return true;
        opening = zero;
        at = 0;
        return false;
    }

    private boolean ordinaryStep() {
        switch (phase) {
            case READ -> {
                if (opening == null && rules.isEmpty()) {
                    if (!reserve(1024 + 192L * (bill.size() + order.required().size() + (word == null ? 0L : word.seeds().size())))) return true;
                    for (K key : bill.keySet()) {
                        budget.check();
                        if (order.target().equals(key) || order.external().contains(key)) return true;
                    }
                }
                int index = opening == null ? rules.size() : at;
                if (index < sourceSize) {
                    if (index < rules.size()) {
                        if (!opening.blocked(rules.get(index))) return true;
                        at++;
                        break;
                    }
                    // Admit immutable inputs to the proof index under the
                    // catalogue account. The mathematical closure, including
                    // an opening-only check, still pays for its own arithmetic.
                    var recipe = source.apply(index);
                    if (recipe == null) return true;
                    if (opening == null && !reserve(640 + 48L * CapturedRecipe.structuralSize(
                            recipe.inputs(), recipe.outputs()))) return declineIndex();
                    budget.compilationCheck();
                    for (var input : recipe.inputs()) {
                        budget.compilationCheck();
                        if (input.multiplier() <= 0) return true;
                        for (var c : input.candidates()) {
                            budget.compilationCheck();
                            if (c.stack().amount() <= 0 || c.reusable() && !c.configuration()) return true;
                            if (opening == null && (!admit(c.stack().what()) ||
                                    c.remaining() != null && !admit(c.remaining()))) return declineIndex();
                        }
                    }
                    for (var output : recipe.outputs()) {
                        budget.compilationCheck();
                        if (output.amount() < 0) return true;
                        if (opening == null && !admit(output.what())) return declineIndex();
                    }
                    if (opening == null) rules.add(recipe);
                    else {
                        if (!opening.blocked(recipe)) return true;
                        at++;
                    }
                    break;
                }
                if (opening != null) {
                    claims.add(ORIGINAL_INFEASIBLE);
                    phase = Phase.DONE;
                } else if (word != null && bill.isEmpty()) phase = seedsThen(Phase.DONE);
                else if (!claims.contains(ORIGINAL_INFEASIBLE)) phase = Phase.STOCK;
                else if (bill.isEmpty()) phase = Phase.DONE;
                else {
                    keys = bill.keySet().iterator();
                    phase = !claims.contains(REFILL_TYPES) ? Phase.TYPES :
                            !claims.contains(REFILL_PARETO) ? Phase.UNITS : seedsThen(Phase.DONE);
                }
            }
            case STOCK -> {
                var result = bounds.stockBound(bill);
                if (result == CapturedBounds.ClosureResult.TIGHT) {
                    claims.add(ORIGINAL_INFEASIBLE);
                    claims.add(REFILL_TYPES);
                    claims.add(REFILL_PARETO);
                    phase = seedsThen(Phase.DONE);
                } else if (result == CapturedBounds.ClosureResult.BLOCKED) {
                    claims.add(ORIGINAL_INFEASIBLE);
                    if (bill.isEmpty()) phase = Phase.DONE;
                    else {
                        keys = bill.keySet().iterator();
                        phase = Phase.TYPES;
                    }
                } else phase = seedsThen(Phase.PRICE);
            }
            case TYPES -> {
                if (bill.size() > 1 && !triedSupport) {
                    triedSupport = true;
                    if (units == null) units = bounds.new Units();
                    int minimum = units.distinctRawDeficits();
                    if (minimum >= bill.size()) {
                        claims.add(REFILL_TYPES);
                        phase = Phase.UNITS;
                    }
                    if (minimum + 1 != bill.size()) priorPrices = null;
                    break;
                }
                if (priorPrices != null && priorPrices.hasNext()) {
                    if (units.supportFloor(priorPrices.next()) >= bill.size()) {
                        claims.add(REFILL_TYPES);
                        phase = Phase.UNITS;
                    }
                    break;
                }
                if (bill.size() > 1 && keys.hasNext()) {
                    if (!covers(keys.next(), true)) {
                        keys = bill.keySet().iterator();
                        phase = Phase.UNITS;
                        break;
                    }
                    if (needed.size() < bill.size()) break;
                }
                claims.add(REFILL_TYPES);
                keys = bill.keySet().iterator();
                phase = Phase.UNITS;
            }
            case UNITS -> {
                if (keys.hasNext()) {
                    if (!covers(keys.next(), false)) {
                        phase = seedsThen(price.present() && !direct ? Phase.DONE : Phase.PRICE);
                        direct = false;
                        at = 0;
                        break;
                    }
                    if (tight.size() < bill.size()) break;
                }
                claims.add(REFILL_PARETO);
                phase = seedsThen(Phase.DONE);
            }
            case SEEDS -> {
                phase = afterSeeds;
                if (checkedStartup || returnsCovered()) {
                    protectedKeys = bounds.catalysts();
                    // Checked startup already counted every nondecreasing
                    // prefix loan. Extra parallel funding is not a seed.
                    if (!(checkedStartup ? bounds.requiredSeedsCovered(word.seeds()) :
                            bounds.coversSeeds(protectedKeys, word.seeds(), word.initial()))) break;
                    if (bounds.smallerSupportBlocked(protectedKeys, word.seeds())) claims.add(SEED_TYPES);
                    keys = word.seeds().keySet().iterator();
                    phase = Phase.SEED_UNITS;
                }
            }
            case SEED_UNITS -> {
                if (keys.hasNext()) {
                    K key = keys.next();
                    if (word.seeds().get(key) > order.required().getOrDefault(key, 0L)
                            && !bounds.needsSeed(protectedKeys, word.seeds(), key, null)) {
                        phase = afterSeeds;
                        break;
                    }
                    if (keys.hasNext()) break;
                }
                claims.add(SEED_PARETO);
                phase = afterSeeds;
            }
            case PRICE -> {
                if (!triedDirect) {
                    triedDirect = true;
                    if (units == null) units = bounds.new Units();
                    price = units.direct(bill);
                    if (price.present()) {
                        direct = true;
                        phase = Phase.CHECK;
                        break;
                    }
                }
                if (!residual && triedSupport && !claims.contains(REFILL_TYPES) &&
                        units.distinctRawDeficits() == bill.size() - 1) {
                    residual = true;
                    price = units.propagate(true);
                    if (price.present() && !checked.contains(price)) {
                        direct = true;
                        phase = Phase.CHECK;
                        break;
                    }
                }
                if (!propagated && (sourceSize > 1 || !bill.isEmpty() && units.alternatives() &&
                        !claims.contains(ORIGINAL_INFEASIBLE))) {
                    propagated = true;
                    price = units.propagate();
                    if (price.present() && !checked.contains(price)) {
                        direct = true;
                        phase = Phase.CHECK;
                        break;
                    }
                }
                // A direct price can miss whole rows not touching this bill.
                // Try all raw roots before challenging the invoice by counts.
                if (!pricedStacks && !bill.isEmpty() && units.alternatives() &&
                        !claims.contains(ORIGINAL_INFEASIBLE)) {
                    pricedStacks = true;
                    long extra = 512L + 512L * materials.size();
                    if (reserve(extra)) {
                        pendingPriceBytes = extra;
                        price = units.cheapestStacks();
                        if (price.present()) {
                            direct = true;
                            phase = Phase.CHECK;
                            break;
                        }
                        releasePendingPrice();
                    }
                }
                if (!quoted && word != null && !bill.isEmpty() && units.alternatives() &&
                        !claims.contains(ORIGINAL_INFEASIBLE)) {
                    quoted = true;
                    long extra = 512L + 512L * materials.size();
                    if (reserve(extra)) {
                        pendingPriceBytes = extra;
                        quote = new CapturedWordPrice<>(rules, word.recipes().values(), units, budget);
                    }
                }
                if (quote != null) {
                    if (!quote.step()) break;
                    price = quote.result();
                    quote.close();
                    quote = null;
                    if (price.present() && !checked.contains(price)) {
                        direct = true;
                        linear = bounds.deficit(price);
                        var gap = units.gap(price, linear);
                        if (gap.signum() <= 0) {
                            long bytes = 1024L + 1024L * units.rawKeys().size();
                            if (!budget.tryReserveSpare(bytes)) return declinePrice();
                            memory += bytes;
                            pendingPriceBytes += bytes;
                            lots = units.new Lots();
                        }
                        cut = new CapturedBounds.LotCut<>(price, gap, Map.of());
                        phase = Phase.CHECK;
                        break;
                    }
                    releasePendingPrice();
                }
                // Before any physical receipt run only the incidence passes.
                // An LP must not take over the stock frontier's opportunity.
                if (early) return true;
                // Challenge a checked invoice with sparse integer bounds
                // before building a price LP. These checks include stock
                // and support. A tight price only targets the unpaid units.
                if (!invoiceProbe && !bill.isEmpty() && !claims.contains(REFILL_PARETO)) {
                    invoiceProbe = projecting = true;
                    break;
                }
                if (separation == null) {
                    var activation = bounds.activation();
                    boolean stock = !claims.contains(ORIGINAL_INFEASIBLE);
                    if (!stock && fractionalSaving && activation.deficits().isEmpty()) return true;
                    separation = new CapturedPriceSearch<>(rules, order, bill, stock, budget, activation, units);
                }
                if (!separation.step()) break;
                price = separation.price();
                separation.close();
                separation = null;
                if (!price.present()) return true;
                phase = Phase.CHECK;
            }
            case CHECK -> {
                if (at < rules.size()) {
                    if (!bounds.admits(price, rules.get(at), lots)) return declinePrice();
                    at++;
                    break;
                }
                if (cut == null) {
                    linear = bounds.deficit(price);
                    cut = new CapturedBounds.LotCut<>(price, units.gap(price, linear), Map.of());
                }
                if (lots != null) {
                    cut = lots.finish(price, cut.gap());
                    lots = null;
                }
                if (cut.gap().signum() <= 0) return declinePrice();
                // This cut already separates the original stock. Publish it
                // before even inspecting a possibly very large invoice.
                if (checked.isEmpty() && linear.signum() > 0) floor = new CapturedBounds.Floor<>(price, linear);
                if (!checked.contains(price)) checked.add(price);
                pendingPriceBytes = 0; // The accepted valuation stays with this proof.
                claims.add(ORIGINAL_INFEASIBLE);
                phase = bill.isEmpty() ? Phase.DONE : Phase.INVOICE;
            }
            case INVOICE -> {
                var excess = units.excess(cut, bill);
                if (excess.signum() < 0) throw new PlanChannel.Conflict();
                margins.add(new Margin<>(cut, excess));
                cut = null;
                if (bill.size() > 1 && !claims.contains(REFILL_TYPES) && units.supportFloor(price) >= bill.size())
                    claims.add(REFILL_TYPES);
                keys = bill.keySet().iterator();
                phase = claims.contains(REFILL_TYPES) ? Phase.UNITS : Phase.TYPES;
            }
            case DONE -> { return true; }
        }
        publish();
        return phase == Phase.DONE;
    }

    private Iterator<String> bindings;
    private Map<K, Long> firstDebit;
    private boolean checkedBindings, fractionalSaving;
    private long bindingBytes;

    private void releaseDebits() {
        firstDebit = null;
        bindings = null;
        budget.release(bindingBytes);
        memory -= bindingBytes;
        bindingBytes = 0;
    }

    // This pass can skip optional separations, never establish a cut.
    // Only the live, checked word can supply this optional index.
    private boolean inspectDebits() {
        if (firstDebit == null) {
            var support = live.activeBindings();
            long bytes = 512L + 192L * bill.size();
            if (support == null || !budget.tryReserveSpare(bytes)) return true;
            memory += bytes;
            bindingBytes = bytes;
            firstDebit = new HashMap<>();
            bindings = support.iterator();
        }
        if (!bindings.hasNext() || fractionalSaving && triedUnit.size() == bill.size()) return true;
        budget.check();
        var recipe = word.recipes().get(bindings.next());
        long q = 0;
        for (var input : recipe.inputs().entrySet()) {
            budget.check();
            K key = input.getKey();
            if (!bill.containsKey(key)) continue;
            long debit = input.getValue() - recipe.configurationInputs().getOrDefault(key, 0L);
            if (debit <= 0) continue;
            q = Math.max(q, debit);
            // Closure caps each rule separately. Different fixed raw
            // debits prove that neither rule spends the entire supply.
            // Skip only that gate test, retaining the integer challenge.
            if (!units.alternatives() && units.rawKeys().contains(key)) {
                var prior = firstDebit.putIfAbsent(key, debit);
                if (prior != null && prior != debit) triedUnit.add(key);
            }
        }
        // Without startup prices the final LP must exclude EVERY one-unit
        // cut. Reducing this firing by 1/q saves a unit, with untouched
        // stock covering all lost outputs. This settles no integer claim.
        if (fractionalSaving || q == 0 || recipe.outputs().containsKey(order.target())) return false;
        for (var output : recipe.executionOutputs().entrySet()) {
            budget.check();
            K key = output.getKey();
            if (order.external().contains(key)) continue;
            long lost = 1 + (output.getValue() - 1) / q;
            var initial = word.initial().getOrDefault(key, BigInteger.ZERO);
            if (PlanningInventory.exactAmount(order.stock(), key).compareTo(initial.add(BigInteger.valueOf(lost))) < 0)
                return false;
        }
        fractionalSaving = true;
        return false;
    }

    private void publish() {
        if (claims.size() != paid.claims().size() || checked.size() != paid.prices().size()) {
            paid = new CapturedBounds.Facts<>(claims, checked, proved, floor).funded(bill);
            claims.addAll(paid.claims());
        }
    }

    private void releasePendingPrice() {
        if (pendingPriceBytes == 0) return;
        budget.release(pendingPriceBytes);
        memory -= pendingPriceBytes;
        pendingPriceBytes = 0;
    }

    private boolean declinePrice() {
        cut = null;
        lots = null;
        if (!direct) return true;
        releasePendingPrice();
        direct = false;
        at = 0;
        price = CapturedBounds.Price.empty();
        phase = Phase.PRICE;
        return false;
    }

    // A lower bound over the whole catalogue cannot justify omitting a
    // returned input from the chosen word. Its initial amount upper-bounds
    // the prefix need. Decline the seed claim if that test is inconclusive.
    private boolean returnsCovered() {
        for (var recipe : word.recipes().values()) for (K key : recipe.outputs().keySet()) {
            budget.check();
            if (!order.external().contains(key) && word.initial().getOrDefault(key, BigInteger.ZERO)
                    .compareTo(BigInteger.valueOf(word.seeds().getOrDefault(key, 0L))) > 0) return false;
        }
        return true;
    }

    @Override
    public void close() {
        if (bindingBytes != 0) releaseDebits();
        if (quote != null) quote.close();
        if (separation != null) separation.close();
        separation = null;
        budget.release(memory);
        memory = 0;
    }
}
