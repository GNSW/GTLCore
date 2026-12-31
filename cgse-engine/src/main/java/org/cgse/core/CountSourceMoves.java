// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Preferences for the common backwards count projection. Scan catalogue
 * support once, irrespective of whether the previous word used one, both,
 * or neither of two producers. No product of choices, and no absence proof.
 */
final class CountSourceMoves<K> implements AutoCloseable {
    private enum Stage { CHECK, KEYS, PORTS, PRODUCERS, GOALS, DEMAND, ORDER, BOUNDS, LOTS, ANCHOR, TRIAL, SPLIT, DONE }

    private final class Group {
        final K key;
        final List<GraphRecipe<K>> choices = new ArrayList<>(), joint = new ArrayList<>();
        int raw, other, funded;
        boolean indirect, independent, endpoints, paidLot;

        Group(K key) { this.key = key; }

        void add(GraphRecipe<K> producer) {
            if (excluded.contains(producer.id()) || finiteBatchConfiguration(producer) ||
                    producer.outputs().getOrDefault(key, 0L) <= producer.inputs().getOrDefault(key, 0L)) return;
            var fixed = original.recipes().get(producer.id());
            if (fixed != null && !fixed.equals(producer)) return;
            reserve(48);
            choices.add(producer);
            if (producer.outputs().size() > 1) joint.add(producer);
            if (payment != null && RefillBatchCounts.ordinary(producer, key)) {
                var input = producer.inputs().entrySet().iterator().next();
                var available = PlanningInventory.exactAmount(stock, input.getKey());
                boolean fits = available.compareTo(BigInteger.valueOf(input.getValue())) >= 0;
                if (payment.equals(input.getKey())) {
                    raw++;
                    paidLot |= fits;
                } else {
                    other++;
                    if (displacing) {
                        var producers = compiler.producers(input.getKey());
                        independent |= available.signum() > 0 ||
                                producers.size() != 1 ||
                                !producers.get(0).inputs().containsKey(key);
                    }
                    if (fits) funded++;
                }
            }
        }

        boolean covered(GraphRecipe<K> choice) {
            var pinned = preferences.get(key);
            if (!endpoints) return choice == pinned;
            // A mixed witness can end on a source without ever trying
            // that source alone. Rebuild even the pinned endpoint to
            // recover stock left over after rounding complete lots.
            return pinned != null && choice != pinned && choice.inputs().keySet().equals(pinned.inputs().keySet()) &&
                    pinned.outputs().get(key) >= choice.outputs().get(key) &&
                    pinned.inputs().values().iterator().next() <= choice.inputs().values().iterator().next();
        }

        void ready() {
            if (choices.size() < 2) return;
            multiple = true;
            // A stock cover for a different purchase coordinate can
            // require several whole lots of the current input. Pricing
            // only the present bill misses that inverse query.
            if (raw > 0 && other > 0 && (exchange || paidLot || funded != 0)) {
                substitutions.add(this);
                // For an unsupplied return edge the only way to open
                // this coordinate from outside its own output is to
                // change the payment. A second source or any stock
                // keeps the independent producer trial live.
                if (displacing && order.singleInput() && raw == 1) {
                    if (!independent) return;
                    endpoints = key.equals(original.target());
                }
            }
            boolean split = raw > 1 && other > 0 || raw == 1 && funded > 1;
            stockChoice |= split;
            if (joint.size() >= 2) {
                pairs.add(this);
                combinations += (long) joint.size() * (joint.size() - 1);
            }
            if (indirect || joint.size() > 1) coupled = true;
            moves.add(this);
        }
    }

    private final GraphCompiler<K> compiler;
    private final GraphPlan<K> original;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final Set<String> excluded;
    private final boolean force, ignoreTargetStock;
    private final PlanningBudget budget;
    private final K payment;
    private final BigInteger credit;
    private final Set<K> seen = new HashSet<>();
    private final List<Group> moves = new ArrayList<>(), pairs = new ArrayList<>();
    private final Map<K, GraphRecipe<K>> preferences = new HashMap<>();
    private final Map<K, BigInteger> initial = new ReceiptAmounts<>(), deficits = new ReceiptAmounts<>();
    private Stage stage = Stage.CHECK;
    private GraphPlan<K> result, boundary, guide;
    private boolean multiple, guideComparison, opening;
    private long guideBytes, resultBytes;
    private PlanVerification<K> verification;
    private RefillProducerOrder<K> order;
    private final boolean borrowed;
    private Iterator<GraphRecipe<K>> recipes, producers;
    private Iterator<K> ports, inputs;
    private GraphRecipe<K> current;
    private PlanStep tail;
    private Group group;
    private boolean exchange, displacing;
    private final List<Group> substitutions = new ArrayList<>();
    private final Set<K> priced = new HashSet<>();
    // A candidate is offered before any local comparison. Only the
    // private direction of the next coordinate move depends on that
    // comparison. All pricing and retention belongs to PaymentBook.
    private GraphPlan<K> offered;
    GraphPlan<K> offered() { return offered; }
    CountPrefix<K> currentPrefix() { return attempt; }
    SequenceSummary<K> offeredSummary() { return attempt == null ? null : attempt.summary(); }
    private Iterator<Map.Entry<K, Long>> seeds;
    private Iterator<Map.Entry<K, BigInteger>> needs;
    private boolean ranked, outputs, stockChoice, coupled, heldProduct, normalize = true;
    private boolean revisiting, stockTried;
    private K changed;
    private GraphRecipe<K> prior;
    private int atGroup, at, jointGroup, first, second;
    private RefillPairCounts.Choice<K> pair;
    private CountPrefix<K> attempt;
    private CountSplitTrail splits;
    private RefillFrontier.Comparison<K> comparison;
    private long memory, combinations;
    private CountOpeningBounds<K> bounds;
    private Lots lots;
    private int row, tight;

    CountSourceMoves(GraphCompiler<K> compiler, GraphPlan<K> original, Map<K, Long> stock,
                     Set<K> external, Set<String> excluded, boolean force, boolean ignoreTargetStock,
                     PlanningBudget budget, RefillProducerOrder<K> shared) {
        this.compiler = compiler;
        this.original = this.result = original;
        this.stock = stock;
        this.external = external;
        this.excluded = excluded;
        this.force = force;
        this.ignoreTargetStock = ignoreTargetStock;
        this.budget = budget;
        order = shared;
        borrowed = ranked = shared != null;
        payment = original.missingExact().size() == 1 ? original.missingExact().keySet().iterator().next() : null;
        credit = force ? BigInteger.valueOf(original.amount()) : BigInteger.ZERO;
        recipes = original.recipes().values().iterator();
    }

    // A scalar bound settles neither the currency nor the opening
    // stock. Price the other inputs once each. On a single terminal
    // face also test replacing that payment, even for a non-unit lot.
    void exchangePayments() {
        displacing = borrowed && order.onlyTerminal(payment);
        exchange = displacing || PlanRetention.unitBill(original);
    }

    void exploreAllocations() { splits = new CountSplitTrail(budget); }

    boolean step() {
        boolean delivered = offered != null;
        offered = null;
        if (stage == Stage.DONE) return true;
        budget.checkpoint();
        if (delivered && attempt != null && comparison == null) return settle(false);
        if (attempt != null) return expand();
        if (verification != null) {
            if (!verification.step()) return false;
            // The old word can rely on a non-net forced production proof.
            // This restricted substitution only transfers net production.
            boolean canReplace = verification.verifiedDelta(original.target()).compareTo(credit) >= 0;
            verification.close();
            verification = null;
            if (!canReplace) return done();
            return false;
        }
        do {
            budget.check();
            switch (stage) {
                case CHECK -> {
                    if (recipes.hasNext()) {
                        if (finiteBatchConfiguration(recipes.next())) return done();
                    } else {
                        recipes = original.recipes().values().iterator(); stage = Stage.KEYS;
                    }
                }
                case KEYS -> {
                    if (recipes.hasNext()) {
                        current = recipes.next();
                        ports = current.inputs().keySet().iterator();
                        outputs = false; stage = Stage.PORTS;
                    } else {
                        if (!multiple && !opening) return done();
                        exchange |= !substitutions.isEmpty();
                        reserve(768);
                        seeds = original.seeds().entrySet().iterator();
                        stage = Stage.GOALS;
                        if (force && !original.netProductionVerified())
                            verification = PlanVerification.refill(original.fundedForVerification(), budget);
                        return false;
                    }
                }
                case PORTS -> {
                    if (!ports.hasNext()) {
                        if (outputs) stage = Stage.KEYS;
                        else {
                            ports = current.outputs().keySet().iterator();
                            outputs = true;
                        }
                        break;
                    }
                    var key = ports.next();
                    heldProduct |= outputs && stock.containsKey(key);
                    // A stocked carrier produced inside this word can be purchased
                    // instead of more of its feed, even with only one producer.
                    if (outputs && !borrowed && compiler.mode() == GraphMode.FULL &&
                            !key.equals(original.target()) && original.initialExact().containsKey(key) &&
                            stock.containsKey(key) && !external.contains(key)) opening = true;
                    if (external.contains(key) || compiler.producers(key).size() < 2 || !seen.add(key)) break;
                    reserve(352);
                    group = new Group(key);
                    producers = compiler.producers(key).iterator();
                    stage = Stage.PRODUCERS;
                }
                case PRODUCERS -> {
                    if (inputs != null && inputs.hasNext() && !group.indirect) {
                        var input = inputs.next();
                        group.indirect = !external.contains(input) && !compiler.producers(input).isEmpty();
                    } else if (producers.hasNext()) {
                        var r = producers.next();
                        group.add(r);
                        inputs = r.inputs().keySet().iterator();
                    } else {
                        group.ready();
                        inputs = null;
                        group = null;
                        stage = Stage.PORTS;
                    }
                }
                case GOALS -> {
                    reserve(256);
                    if (seeds.hasNext()) {
                        var goal = seeds.next();
                        initial.put(goal.getKey(), BigInteger.valueOf(goal.getValue()));
                    } else {
                        initial.merge(original.target(), BigInteger.valueOf(original.amount()), BigInteger::add);
                        needs = initial.entrySet().iterator();
                        stage = Stage.DEMAND;
                    }
                }
                case DEMAND -> {
                    if (needs.hasNext()) {
                        var e = needs.next();
                        var have = ignoreTargetStock && original.target().equals(e.getKey()) ?
                                BigInteger.ZERO : PlanningInventory.exactAmount(stock, e.getKey());
                        var missing = e.getValue().subtract(have);
                        if (missing.signum() > 0 && !external.contains(e.getKey())) deficits.put(e.getKey(), missing);
                    } else {
                        // This trial replaces the whole word. An empty suffix owns
                    // no bindings. Carrying the previous table into each split
                    // would charge changed sources twice and bias reclamation.
                    boundary = GraphPlan.ownedRefill(original, new PlanStep.Sequence(List.of()), Map.of(),
                                initial, deficits, original.result(), budget.nodes());
                        if (!ranked) order = new RefillProducerOrder<>(compiler, initial.keySet(), external, excluded, budget);
                        stage = ranked ? Stage.BOUNDS : Stage.ORDER;
                    }
                }
                case ORDER -> {
                    if (!order.step()) return false;
                    ranked = true;
                    if (!multiple) return done();
                    stage = Stage.BOUNDS;
                    return false;
                }
                case LOTS -> {
                if (!lots.step()) return false;
                if (lots.applies) {
                    if (splits == null) return done();
                    stage = Stage.SPLIT;
                } else {
                    budget.release(lots.bytes);
                    memory -= lots.bytes;
                    stage = Stage.TRIAL;
                }
                lots = null;
            }
            case BOUNDS -> {
                if (force && !heldProduct && original.seeds().isEmpty() &&
                        !coupled && moves.size() == 1 && !displacing && external.isEmpty()) {
                    var g = moves.get(0);
                    if (g.key.equals(original.target()) && RefillBatchCounts.ordinary(g.choices.get(0), g.key)) {
                        lots = new Lots(g.choices);
                        stage = Stage.LOTS;
                        break;
                    }
                }
                    // Amortize a linear pass only over a larger family of
                    // source trials. A scalar price never ends this search.
                    if (bounds == null) {
                        if (combinations <= compiler.catalog().size() || !order.terminalOnly() || heldProduct ||
                                displacing || splits != null || !original.seeds().isEmpty() || ignoreTargetStock || !force) {
                            stage = Stage.TRIAL;
                            break;
                        }
                        bounds = new CountOpeningBounds<>(compiler.catalog(), initial, original.initialExact(), external, budget);
                    }
                    if (!bounds.step()) return false;
                    if (!bounds.blocked() && row < bounds.size()) {
                        int r = row++;
                        K key = bounds.key(r);
                        // Changing the supply of an intermediate can relax
                        // a raw-material price. Other raw inputs cannot.
                        if (!order.produces(key) || !stock.containsKey(key)) {
                            if (original.initialExact().containsKey(key) && bounds.usedUp(r)) tight++;
                            break;
                        }
                        tight = -1;
                    }
                    boolean covered = !bounds.blocked() && tight == original.initialExact().size();
                    bounds.close();
                    bounds = null;
                    if (covered) return done();
                    stage = Stage.TRIAL;
                }
                // Hold the incumbent's final producer when changing its inputs.
                // Otherwise an incidental coproduct can make every upstream
                // preference invisible, even on a two-level network.
                case ANCHOR -> {
                    if (tail instanceof PlanStep.Sequence s && !s.children().isEmpty()) {
                        tail = s.children().get(s.children().size() - 1);
                    } else if (tail instanceof PlanStep.Repeat r) {
                        tail = r.body();
                    } else {
                        if (tail instanceof PlanStep.Batch b) {
                            var producer = original.recipes().get(b.recipe());
                            K goal = original.target();
                            if (producer != null && producer.outputs().getOrDefault(goal, 0L) >
                                    producer.inputs().getOrDefault(goal, 0L)) preferences.put(goal, producer);
                        }
                        tail = null;
                        stage = Stage.TRIAL;
                    }
                }
                case TRIAL -> {
                    if (result.feasible()) return done();
                    if (exchange) {
                        if (displacing && !anchored) {
                            anchored = true;
                            tail = original.steps();
                            stage = Stage.ANCHOR;
                            break;
                        }
                        if (atGroup == substitutions.size()) {
                            atGroup = at = 0;
                            exchange = false;
                            if (displacing) {
                                preferences.clear();
                                anchored = false;
                                // A single independent decision is already
                                // swept in full, including its pinned endpoint.
                                normalize = substitutions.isEmpty() || !(moves.isEmpty() ||
                                        moves.size() == 1 && moves.get(0).endpoints);
                            }
                            break;
                        }
                        var g = substitutions.get(atGroup);
                        if (at == g.choices.size()) { atGroup++; at = 0; break; }
                        var lot = g.choices.get(at++);
                        if (!RefillBatchCounts.ordinary(lot, g.key)) break;
                        var key = lot.inputs().keySet().iterator().next();
                        if (key.equals(payment) || external.contains(key) || priced.contains(key)) break;
                        reserve(96);
                        priced.add(key);
                        build();
                        attempt.refillInput(key);
                        if (displacing) attempt.displace(payment);
                    } else if (normalize) {
                        normalize = false;
                        build();
                    } else if (stockChoice && !stockTried) {
                        stockTried = stockTriedSpecial = true;
                        build();
                        attempt.refillInput(payment);
                    } else if (jointGroup < pairs.size()) {
                        var g = pairs.get(jointGroup);
                        if (second == first) second++;
                        if (second == g.joint.size()) {
                            second = 0;
                            if (++first == g.joint.size()) { jointGroup++; first = 0; }
                            break;
                        }
                        pair = new RefillPairCounts.Choice<>(g.key, g.joint.get(first), g.joint.get(second++));
                        build();
                    } else if (atGroup < moves.size()) {
                        if (!anchored) {
                            anchored = true;
                            if (compiler.producers(original.target()).size() > 1) {
                                tail = original.steps();
                                stage = Stage.ANCHOR;
                                break;
                            }
                        }
                        var g = moves.get(atGroup);
                        if (at == g.choices.size()) { atGroup++; at = 0; break; }
                        var preferred = g.choices.get(at++);
                        if (g.covered(preferred)) break;
                        changed = g.key;
                        prior = preferences.put(changed, preferred);
                        build();
                    } else if (splits != null) stage = Stage.SPLIT;
                    else return done();
                    return false;
                }
                case SPLIT -> {
                    if (!splits.advance()) return false;
                    if (splits.exhausted()) return done();
                    attempt = CountPrefix.sourceAlternative(compiler, boundary, stock, external, excluded,
                            force, ignoreTargetStock, budget, order, credit, Map.of());
                    attempt.distribute(splits);
                    return false;
                }
                default -> throw new IllegalStateException("Source cursor");
            }
        } while (budget.continueTurn());
        return false;
    }

    // Factor a sweep over independent terminal lots. For common yield
    // h and cost c[i], each exchange uses the same funded counts
    // f[i] = floor(stock[i] / c[i]). If sum(f) < ceil(target/h),
    // changing the payer moves ONLY the unfunded lots. This covers both
    // the inverse price trials and the partial forks of pinned trials.
    // The all-on-one endpoints and the general split cursor stay live.
    private final class Lots {
        final List<GraphRecipe<K>> rows;
        final List<PlanStep> shared = new ArrayList<>();
        final Map<K, BigInteger> price = new LinkedHashMap<>();
        final Map<String, GraphRecipe<K>> programs = new LinkedHashMap<>();
        final BigInteger needed;
        BigInteger gap;
        PlanStep funded;
        boolean applies, endpoints;
        long bytes;
        int pos;
        Iterator<Map.Entry<K, BigInteger>> copying;
        Map<K, BigInteger> opening;

        Lots(List<GraphRecipe<K>> rows) {
            this.rows = rows;
            needed = gap = CheckedAmounts.ceilDiv(credit, BigInteger.valueOf(rows.get(0).outputs().get(original.target())));
        }

        boolean step() {
            if (!applies) {
                if (pos < rows.size()) {
                    var r = rows.get(pos++);
                    if (!RefillBatchCounts.ordinary(r, original.target())) return true;
                    var in = r.inputs().entrySet().iterator().next();
                    if (!r.reusableInputs().isEmpty() || price.containsKey(in.getKey()) ||
                            !r.outputs().equals(rows.get(0).outputs()) || programs.put(r.id(), r) != null) return true;
                    if (!budget.tryReserveSpare(640)) return true;
                    bytes += 640;
                    memory += 640;
                    var cost = BigInteger.valueOf(in.getValue());
                    var free = PlanningInventory.exactAmount(stock, in.getKey()).divide(cost);
                    gap = gap.subtract(free);
                    if (gap.signum() <= 0) return true;
                    price.put(in.getKey(), cost.multiply(free));
                    if (free.signum() > 0) shared.add(PlanStep.batch(r.id(), free));
                    return false;
                }
                long scratch = 1024L + 256L * rows.size();
                if (!budget.tryReserveSpare(scratch)) return true;
                memory += scratch;
                applies = true;
                endpoints = shared.isEmpty();
                funded = FrozenPlanSteps.owned(shared);
                pos = 0;
            }
            if (pos == rows.size()) {
                if (endpoints) return true;
                endpoints = true;
                pos = 0;
            }
            var r = rows.get(pos);
            var in = r.inputs().entrySet().iterator().next();
            var key = in.getKey();
            if (opening == null) {
                opening = new ReceiptAmounts<>();
                if (!endpoints) copying = price.entrySet().iterator();
            }
            if (copying != null && copying.hasNext()) {
                var e = copying.next();
                if (e.getValue().signum() > 0) opening.put(e.getKey(), e.getValue());
                return false;
            }
            var runs = endpoints ? needed : gap;
            var units = opening.getOrDefault(key, BigInteger.ZERO).add(runs.multiply(BigInteger.valueOf(in.getValue())));
            opening.put(key, units);
            var bill = units.subtract(PlanningInventory.exactAmount(stock, key));
            var batch = PlanStep.batch(r.id(), runs);
            var word = endpoints ? batch : new PlanStep.Sequence(List.of(funded, batch));
            var shortage = new ReceiptAmounts<K, BigInteger>();
            shortage.put(key, bill);
            offered = GraphPlan.ownedRefill(original, word, endpoints ? Map.of(r.id(), r) : programs,
                    opening, shortage, original.result(), budget.nodes());
            // This is an independent move, never a checked incumbent or
            // a coupled guide. PaymentBook replays it before retention.
            opening = null;
            copying = null;
            pos++;
            return false;
        }
    }

    private void build() {
        var pins = exchange && substitutions.get(atGroup).key.equals(original.target()) ?
                Map.<K, GraphRecipe<K>>of() : preferences;
        attempt = pair == null ? CountPrefix.sourceAlternative(compiler, boundary, stock, external, excluded,
                force, ignoreTargetStock, budget, order, credit, pins) :
                CountPrefix.jointAlternative(compiler, boundary, stock, external, excluded,
                        force, ignoreTargetStock, budget, order, credit, pair);
        if (!canGuide() && !ignoreTargetStock && original.netPrefixVerified()) attempt.openingBound(original);
    }

    private boolean expand() {
        if (comparison == null) {
            if (!attempt.step()) return false;
            var offer = attempt.result();
            if (offer == null || force && attempt.prefixProduction().compareTo(credit) < 0) return settle(false);
            offered = offer;
            if (offer.feasible()) return settle(true);
            if (exchange || stage == Stage.SPLIT) return false;
            comparison = new RefillFrontier.Comparison<>(offer, result, budget);
            return false;
        }
        if (!comparison.step()) return false;
        boolean improved = comparison.improvesMissing();
        // A complementary stock split is an independent offer. It
        // cannot carry its partial binding as a whole-lot preference
        // into the next move unless it actually improved the incumbent.
        if (!improved && !revisiting && !guideComparison && canGuide()) {
            if (guide == null) return settle(false, true);
            comparison = new RefillFrontier.Comparison<>(attempt.result(), guide, budget);
            guideComparison = true;
            return false;
        }
        return settle(!guideComparison && improved, improved);
    }

    // Coordinate descent works in the space of regenerated prefixes. Its first
    // point may be worse than the mixed incumbent in other coordinates. Retain
    // one private guide while moves compose, without publishing a regression.
    private boolean canGuide() {
        return result == original && moves.size() > 1 && pair == null && !stockTriedSpecial;
    }
    private boolean anchored, conditionalAccepted, stockTriedSpecial;
    private boolean settle(boolean accept) { return settle(accept, accept); }
    private boolean settle(boolean accept, boolean keepChoice) {
        if (keepChoice) {
            budget.release(guideBytes);
            guide = null; guideBytes = 0;
            if (accept) {
                budget.release(resultBytes);
                result = attempt.result();
                resultBytes = attempt.takeResultCharge();
            } else {
                guide = attempt.result();
                guideBytes = attempt.takeResultCharge();
            }
        }
        guideComparison = false;
        boolean retry = !exchange && !result.feasible() && !revisiting && attempt.choiceFork();
        // The two-source trial reads neither choice before its
        // output is reached, and the partner only for an unfunded
        // cover. All unread suffixes replay exactly this same word.
        if (pair != null && !retry && !revisiting && !attempt.secondRead()) {
            if (attempt.firstRead()) second = pairs.get(jointGroup).joint.size();
            else { jointGroup++; first = second = 0; }
        }
        attempt.close(); attempt = null;
        comparison = null;
        if (retry) {
            conditionalAccepted = keepChoice;
            revisiting = true;
            build();
            attempt.alternate();
            return false;
        }
        stockTriedSpecial = false;
        if (changed != null && !keepChoice && !conditionalAccepted) {
            if (prior == null) preferences.remove(changed);
            else preferences.put(changed, prior);
        }
        pair = null; prior = null; changed = null;
        conditionalAccepted = revisiting = false;
        return result.feasible() && done();
    }

    private boolean done() { stage = Stage.DONE; return true; }
    GraphPlan<K> result() { return result; }
    boolean coupled() { return coupled; }
    RefillProducerOrder<K> completedOrder() { return ranked ? order : null; }
    long takeResultCharge() {
        long charge = resultBytes;
        resultBytes = 0;
        return charge;
    }
    private void reserve(long bytes) { budget.reserve(bytes); memory += bytes; }

    private boolean finiteBatchConfiguration(GraphRecipe<K> recipe) {
        if (!recipe.batchSensitiveInputs()) return false;
        for (var entry : recipe.configurationInputs().entrySet()) {
            budget.check();
            if (entry.getValue() > recipe.reusableInputs().getOrDefault(entry.getKey(), 0L) && !external.contains(entry.getKey()))
                return true;
        }
        return false;
    }

    @Override public void close() {
        if (bounds != null) { bounds.close(); bounds = null; }
        if (verification != null) { verification.close(); verification = null; }
        if (attempt != null) { attempt.close(); attempt = null; }
        if (splits != null) { splits.close(); splits = null; }
        if (order != null && !borrowed) order.close();
        order = null;
        budget.release(memory + resultBytes + guideBytes);
        memory = resultBytes = guideBytes = 0;
    }
}
