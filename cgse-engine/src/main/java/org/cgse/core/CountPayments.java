// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;
import java.util.function.Consumer;

/**
 * Purchase decisions for the physical count portfolio. Each visit advances one
 * resumable strategy. The first word and later offers share an order, request
 * domain and paid archive. The archive never starts a solver.
 */
final class CountPayments<K> implements AutoCloseable {
    private enum Task { PREFIX, SEEDS, MIX, LOAN, SOURCES, BALANCE, PRUNE, PERIOD, TRANSFER, FUND, OPENINGS, ENTRY, MASKS, FRESH, ORDER }

    private final GraphCompiler<K> compiler;
    private final CountPrefix<K> prefix;
    private final GraphPlan<K> request;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final Set<String> excluded;
    private final boolean force, ignoreTarget;
    private final PlanningBudget budget;
    private final AnytimeQueue queue;
    private final Set<Trial> trials = new LinkedHashSet<>();
    private Trial awaiting;
    private Iterator<K> orderGaps;
    private boolean cyclic;
    private Iterator<K> outstanding;
    private Map<K, Long> mandatory, held;
    private PaymentBook<K> book;
    private SeedPortfolio<K> seeds;
    private GraphPlan<K> carry, consumed;
    private boolean seedScheduled;
    private RefillProducerOrder<K> order;
    private boolean ownOrder, ranked, initial, imported, active, closed;
    private final boolean feedback;
    private boolean minimum, defer, unchanged, unitMinimum;
    private boolean exploreAllocations, stockClosed;
    private RefillBoundaryDiagnostics<K> diagnostics;
    private GraphPlan<K> last, finished, initialResult;
    private Consumer<GraphPlan<K>> publish;
    private long memory;

    private CountPrefix<K> mixture, loan, fresh;
    private CountSourceMoves<K> sources;
    private CountOpenings<K> openings;
    private CountFunding<K> entry, funding;
    private BalanceTrial<K> balance;

    CountPayments(GraphCompiler<K> compiler, GraphPlan<K> previous, Map<K, Long> stock,
                  Set<K> external, Set<String> excluded, boolean force, boolean ignoreTarget, PlanningBudget budget) {
        this(compiler, new CountPrefix<>(compiler, previous, stock, external, excluded, force, ignoreTarget, budget),
                stock, external, excluded, force, ignoreTarget, budget);
    }

    private CountPayments(GraphCompiler<K> compiler, CountPrefix<K> prefix, Map<K, Long> stock,
                          Set<K> external, Set<String> excluded, boolean force, boolean ignoreTarget, PlanningBudget budget) {
        this.compiler = compiler;
        this.prefix = prefix;
        this.request = prefix.suffix();
        this.stock = stock;
        this.external = external;
        this.excluded = excluded;
        this.force = force;
        this.ignoreTarget = ignoreTarget;
        this.budget = budget;
        mandatory = request.seeds();
        queue = new AnytimeQueue(budget);
        feedback = compiler.mode() == GraphMode.FULL;
    }

    static <K> CountPayments<K> fromRequest(GraphCompiler<K> compiler, K target, long amount,
            Map<K, Long> stock, Set<K> external, Map<K, Long> seeds, Set<String> excluded,
            boolean preserve, boolean force, PlanningBudget budget) {
        var prefix = CountPrefix.fromRequest(compiler, target, amount, stock, external, seeds, excluded, preserve, force, budget);
        return new CountPayments<>(compiler, prefix, stock, external, excluded, force, false, budget);
    }

    static <K> boolean needed(GraphCompiler<K> compiler, GraphPlan<K> plan) {
        if (plan.feasible() || plan.missingExact().isEmpty()) return false;
        return !(plan.steps() instanceof PlanStep.Batch) || compiler.producers(plan.target()).size() > 1 ||
                CountPrefix.hasProducibleMissing(compiler, plan);
    }

    CountPayments<K> requestedSeeds(Map<K, Long> seeds) {
        mandatory = seeds;
        prefix.requestedSeeds(seeds);
        return this;
    }

    CountPayments<K> atMinimum() { minimum = true; return this; }
    CountPayments<K> exploreAllocations(boolean enabled) { exploreAllocations = enabled; return this; }
    CountPayments<K> publishTo(Consumer<GraphPlan<K>> subscriber) { publish = subscriber; return this; }
    CountPayments<K> deferDiagnostics() { defer = true; return this; }

    // Only a verified word for this request can enter the seed portfolio.
    // Its optimization is a peer of count, source and ordering moves. A
    // seed lower bound is local to its funding assumptions.
    void optimizeSeeds() {
        if (prefix.goalConstruction() || ignoreTarget) throw new IllegalStateException("Unpriced request");
        seeds = new SeedPortfolio<>(compiler, request, stock, mandatory, external, excluded, force, budget);
        seeds.publishTo(this::receiveSeeds);
    }

    void inherit(GraphPlan<K> previous) {
        if (previous != null && !done && !closed && diagnostics == null && !ignoreTarget && carry == null)
            carry = previous;
    }

    // One seed advance can improve a word and then close its last
    // interval. Each notification is the producer's cumulative archive.
    // Coalesce at this consumer only. The producer still publishes at
    // the exact paid boundary, and a later stop drains that prefix.
    private GraphPlan<K> seedArchive;

    private void receiveSeeds(GraphPlan<K> plan) {
        if (plan != null && (PlanRetention.sameWitness(plan, request) || seeds.productionVerifiedResult(plan))) {
            seedArchive = plan;
        }
    }

    boolean incorporated(GraphPlan<K> plan) {
        return consumed != null && !book.busy() && PlanRetention.sameArchive(consumed, plan);
    }

    void originalBlocked() { stockClosed = !ignoreTarget; }

    void retainUnchanged(boolean originalInfeasible) {
        unchanged = !prefix.goalConstruction() && !ignoreTarget;
        if (!unchanged) return;
        prefix.retainUnchanged();
        unitMinimum = originalInfeasible && prefix.terminalOriginal() &&
                request.netProductionVerified() && PlanRetention.unitBill(request);
    }

    CountPayments<K> reuseSuffix(GraphPlan<K> paid, SequenceSummary<K> summary) {
        prefix.reuseSuffix(paid, summary);
        return this;
    }

    boolean step() {
        if (done) return true;
        budget.checkpoint();
        try (var retained = book == null || diagnostics != null ? null : budget.retained(book)) {
            if (book == null) {
                held = ignoreTarget && stock.containsKey(request.target()) ?
                        PlanningInventory.withAmount(stock, request.target(), java.math.BigInteger.ZERO) : stock;
                book = new PaymentBook<>(compiler, request, held, external, mandatory, excluded, force, this::produced, budget);
            }
            if (book.complete()) return finish(book.result());
            if (book.busy()) { book.step(); return false; }
            if (initial && order != null && !ranked) {
                if (!(ranked = order.step())) return false;
                book.ranked(order);
            }
            if (awaiting != null) {
                var origin = awaiting;
                var checked = book.receipt();
                if (checked != null && !PlanRetention.sameWitness(checked, origin.base)) {
                    if (origin.kind == Task.SOURCES || origin.kind == Task.TRANSFER) {
                        if (!changedAllocation(origin, checked)) return false;
                    } else adjust(checked, origin.kind);
                }
                if (origin.kind == Task.LOAN) paymentMoves(checked == null ? origin.base : checked);
                if (origin.transfers != null) origin.transfers.reviewed(checked);
                // The book has reset its borrowed replay fold. The paid word can
                // outlive the builder. Keep the producer's charge, not its cursor.
                if (origin.refill != null) {
                    if (checked != null) memory += origin.refill.takeResultCharge();
                    retire(origin);
                }
                awaiting = null;
                orderGaps = null;
                return false;
            }
            if (!imported) {
                imported = true;
                if (!prefix.goalConstruction()) {
                    if (unchanged) book.restore();
                    else book.offer(request, false);
                    return false;
                }
            }
            if (carry != null) {
                book.offer(carry, true);
                consumed = carry;
                carry = null;
                return false;
            }
            if (!initial && seeds == null) return start();
            if (seeds != null && !seedScheduled) {
                add(Task.PREFIX, request);
                add(Task.SEEDS, request);
                seedScheduled = true;
            }
            if (initial && !active) {
                var paid = book.result();
                if (paid == null) return finish(null);
                schedule(paid);
                active = true;
            }
            var task = queue.select();
            if (task != null) {
                try (var turn = task.begin()) {
                    @SuppressWarnings("unchecked") var trial = (Trial) task.key();
                    var before = book.result();
                    if (trial.advance()) {
                        task.finish();
                        // A pending receipt may still borrow a prefix or packet.
                        // A changed pruning can own the returned program itself.
                        if (awaiting != trial && (trial.prune == null || trial.offered == null))
                            retire(trial);
                    }
                    if (book.result() != before) turn.progress();
                }
                return false;
            }
            return describe();
        } finally {
            var paid = result();
            if (publish != null && paid != null && paid != last && (finished != null || book != null && book.result() != null)) {
                last = paid;
                publish.accept(paid);
            }
        }
    }

    private boolean produced(K key) {
        if (order != null && ranked && order.get(key) != null) return order.produces(key);
        return !compiler.producers(key).isEmpty();
    }

    private boolean start() {
        if (minimum) {
            initialResult = request;
        } else {
            if (!prefix.step()) return false;
            initialResult = prefix.result();
            order = prefix.order();
            ranked = order != null;
            book.ranked(order);
            if (initialResult != null && (initialResult != request || !prefix.terminalOriginal())) {
                boolean trusted = prefix.summary() != null && (prefix.goalConstruction() || unchanged);
                book.offer(initialResult, trusted);
            }
        }
        initial = true;
        if (initialResult == null) {
            if (seeds == null) return finish(book.result());
            initialResult = request;
        }
        if (order == null && (minimum || !prefix.terminalOriginal())) {
            order = new RefillProducerOrder<>(compiler, initialResult.missingExact().keySet(), external, excluded, budget);
            ownOrder = true;
            order.manufacture(request.target());
        }
        return false;
    }

    private void indexOpenings(GraphPlan<K> paid) {
        cyclic = feedback && order != null && order.hasCycles();
        if (cyclic && !prefix.goalConstruction()) add(Task.FRESH, paid);
    }

    private void schedule(GraphPlan<K> paid) {
        indexOpenings(paid);
        if (minimum) {
            if (cyclic && paid.recipes().size() > 1) add(Task.PERIOD, paid);
            add(Task.SOURCES, paid);
            return;
        }
        if (prefix.pendingLoan()) add(Task.LOAN, initialResult);
        if (prefix.mixtureOpportunity()) add(Task.MIX, initialResult);
        add(Task.SOURCES, paid);
        if (unchanged && !PlanRetention.sameWitness(request, paid)) reorder(request);
        if (!prefix.pendingLoan()) paymentMoves(paid);
        else if (!PlanRetention.sameWitness(initialResult, paid)) adjust(paid, null);
    }

    // Keep both receipts. When a seed charge has a pending production
    // continuation, feed its verified outcome into opening repair once,
    // instead of solving the provisional debt again in every strategy.
    private void paymentMoves(GraphPlan<K> paid) {
        if (paid.feasible()) return;
        adjust(paid, null);
        if (order != null) add(Task.OPENINGS, paid);
    }

    // Payment changes, count changes and timetable changes are different
    // events. Start consumers from the verified word that generated the
    // event, even if it trades one input for another and isn't the leader.
    // An ordering never starts another source search or orders itself.
    private boolean feed, surplus, carrier;
    private boolean changedAllocation(Trial origin, GraphPlan<K> paid) {
        if (!feedback || paid.feasible() || origin.exchangeOnly && !book.addedChoice()) return true;
        var transfer = origin.transfers;
        var summary = transfer == null ? sources.offeredSummary() : transfer.proposal().summary;
        if (summary == null && (transfer != null || !cyclic || !book.addedChoice())) return true;
        if (orderGaps == null) {
            feed = surplus = carrier = false;
            orderGaps = paid.missingExact().keySet().iterator();
        }
        do {
            if (!orderGaps.hasNext()) {
                if (transfer == null) {
                    // A new source can expose a different carrier. Reuse
                    // the exchange moves, without repeating full reachability
                    // search on every receipt. Only new trades propagate.
                    if (carrier && book.addedChoice()) add(Task.TRANSFER, paid).exchangeOnly = true;
                    if (surplus && paid.recipes().size() > 1)
                        add(Task.ORDER, paid).prior = origin.base.recipes();
                } else if (feed) {
                    // Exchanging carriers can expose a new upstream payment.
                    // Reuse the prefix generator on this word, not on the leader.
                    add(Task.FUND, paid);
                } else {
                    // Even with no surplus a different count vector may work.
                    reorder(paid);
                    if (surplus && paid.recipes().size() > 1) add(Task.PERIOD, paid);
                }
                return true;
            }
            budget.check();
            var key = orderGaps.next();
            var node = order == null ? null : order.get(key);
            carrier |= node != null && node.cycle && !external.contains(key);
            if (summary == null) continue;
            feed |= node != null && !node.cycle && !node.sources.isEmpty();
            var floor = java.math.BigInteger.valueOf(mandatory.getOrDefault(key, 0L));
            if (key.equals(paid.target())) floor = floor.add(java.math.BigInteger.valueOf(paid.amount()));
            surplus |= summary.delta(key).add(paid.initialExact().get(key)).compareTo(floor) > 0;
        } while (budget.continueTurn());
        return false;
    }

    private void adjust(GraphPlan<K> paid, Task origin) {
        if (paid.feasible() || minimum && PlanRetention.sameWitness(paid, request)) return;
        if (origin == Task.MASKS || origin == Task.ENTRY || origin == Task.BALANCE ||
                origin == null || origin == Task.FRESH || origin == Task.MIX) {
            add(Task.PRUNE, paid);
        } else if (origin != Task.PRUNE) return;
        if (!feedback || !CountPrefix.hasProducibleMissing(compiler, paid)) return;
        if (paid.recipes().size() > 1) add(Task.ORDER, paid);
        if (!cyclic) return;
        add(Task.TRANSFER, paid);
        if (paid.recipes().size() > 1) add(Task.PERIOD, paid);
    }

    private void reorder(GraphPlan<K> plan) {
        // A producer outside the chosen support can give every material a
        // finite rank. The selected word may still borrow before it returns.
        if (feedback && !plan.feasible() && plan.recipes().size() > 1 &&
                CountPrefix.hasProducibleMissing(compiler, plan)) add(Task.ORDER, plan);
    }

    private Trial add(Task key, GraphPlan<K> plan) {
        budget.reserve(256);
        memory += 256;
        var trial = new Trial(key, plan);
        trials.add(trial);
        queue.add(trial);
        return trial;
    }

    private void retire(Trial trial) {
        trial.close();
        trials.remove(trial);
        budget.release(256);
        memory -= 256;
    }

    private final class Trial implements AutoCloseable {
        private final Task kind;
        private final GraphPlan<K> base;
        private GraphPlan<K> offered;
        private RefillWordPruning<K> prune;
        private CountTransfers<K> transfers;
        private boolean exchangeOnly;
        private CountPrefix<K> refill;
        private CountPeriodOrder<K> period;
        private AllocationSearch.Candidate<K> packet;
        private CountReordering<K> schedule;
        private Map<String, GraphRecipe<K>> prior;

        Trial(Task kind, GraphPlan<K> base) {
            this.kind = kind;
            this.base = RefillFrontier.flat(base);
        }

        private SequenceSummary<K> summary() {
            var known = prefix.summaryOf(base);
            return known != null || loan == null ? known : loan.summaryOf(base);
        }

        private boolean offer(CountPrefix<K> expansion) {
            offer(expansion.result(), true);
            if (awaiting == this) book.borrow(expansion);
            return true;
        }

        private boolean offer(GraphPlan<K> plan, boolean done) {
            if (plan == null || plan == base || plan == offered) return done;
            offered = plan;
            book.offer(plan, false);
            awaiting = this;
            return done;
        }

        private RefillEffort effort() {
            return RefillEffort.assess(stockClosed, exploreAllocations, book.result(), base);
        }

        boolean advance() {
            boolean done;
            switch (kind) {
                case PREFIX -> {
                    start();
                    return initial;
                }
                case SEEDS -> {
                    try {
                        return seeds.step();
                    } finally {
                        var archive = seedArchive;
                        seedArchive = null;
                        if (archive != null) book.offer(archive, true);
                    }
                }
                case SOURCES -> {
                    boolean atPriceBound = minimum || unitMinimum && retainsTerminal(base);
                            if (sources == null) {
                        sources = new CountSourceMoves<>(compiler, base, stock, external, excluded, force, ignoreTarget,
                                budget, order != null && order.get(request.target()) != null ? order : null);
                        if (atPriceBound) sources.exchangePayments();
                        if (exploreAllocations) sources.exploreAllocations();
                    }
                    done = sources.step();
                    if (done) {
                        if (order == null && (order = sources.completedOrder()) != null) indexOpenings(base);
                        if (!atPriceBound && sources.coupled() && feedback && force && excluded.isEmpty())
                            add(Task.BALANCE, sources.result());
                    }
                    offer(sources.offered(), done);
                    if (awaiting == this) {
                        book.borrow(sources.completedOrder());
                        book.borrow(sources.currentPrefix());
                    }
                    return done;
                }
                case BALANCE -> {
                    if (balance == null) {
                        balance = new BalanceTrial<>(compiler, base.target(), base.amount(), held, external,
                                base.preserveSeeds(), true, budget, System.nanoTime());
                        balance.improve(base, mandatory);
                    }
                    if (effort().stop(balance)) return true;
                    if (!balance.step()) return false;
                    return offer(balance.result(), true);
                }
                case MIX -> {
                    if (mixture == null) mixture = prefix.mixture();
                    return mixture.step() && offer(mixture);
                }
                case LOAN -> {
                    if (loan == null) loan = prefix.restart();
                    if (!loan.step()) return false;
                    offer(loan);
                    if (awaiting == null) paymentMoves(base);
                    return true;
                }
                case PRUNE -> {
                    if (prune == null) {
                        var catalogue = compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog();
                        prune = new RefillWordPruning<>(base, stock, external, force, ignoreTarget, budget,
                                summary())
                                .startupCatalog(catalogue, excluded).graphMode(compiler.mode());
                    }
                    done = prune.step();
                    return offer(prune.result(), done);
                }
                case PERIOD -> {
                    if (packet == null) {
                        if (period == null) period = new CountPeriodOrder<>(order, base.steps(), base.recipes(),
                                base.knownPatternTimes(), base.target(), held, base.missingExact().keySet(), budget);
                        if (!period.step()) return false;
                        if (period.result() == null) return true;
                        packet = new AllocationSearch.Candidate<>(period.result(), base.recipes(), base.target(),
                                base.amount(), held, mandatory, external, base.preserveSeeds(), force, true, budget,
                                System.nanoTime(), compiler.mode()).countContract(compiler, excluded, mandatory, null);
                        return false;
                    }
                    if (!packet.step()) return false;
                    offer(packet.plan, true);
                    book.borrow(packet);
                    return true;
                }
                case FUND -> {
                    if (refill == null)
                        refill = CountPrefix.alternative(compiler, base, held, external, excluded, force, false, budget, order);
                    return refill.step() && offer(refill);
                }
                case TRANSFER -> {
                    if (transfers == null) transfers = new CountTransfers<>(compiler, base, order,
                            held, mandatory, external, excluded, force, exploreAllocations, exchangeOnly, budget);
                    transfers.prioritize(effort());
                    if (transfers.step()) return true;
                    var assembly = transfers.proposal();
                    if (assembly != null) {
                        offer(assembly.plan, false);
                        book.borrow(assembly);
                    }
                    return false;
                }
                case ORDER -> {
                    if (schedule == null) {
                        schedule = new CountReordering<>(compiler, base, held, external, mandatory, excluded, force, budget);
                        schedule.summary(summary());
                        if (prior != null) schedule.include(prior, sources.completedOrder());
                    }
                    done = schedule.step();
                    offer(schedule.offered(), done);
                    if (schedule.offered() != null) book.borrow(schedule);
                    return done;
                }
                case OPENINGS -> {
                    if (openings == null) openings = new CountOpenings<>(order, base, external, budget);
                    if (!openings.index()) return false;
                    if (openings.produced()) add(Task.MASKS, base);
                    if (feedback && openings.hasCycles()) {
                        if (openings.allInCycles(base) && !held.containsKey(request.target()) && !external.contains(request.target()))
                            add(Task.ENTRY, base);
                    }
                    return true;
                }
                case ENTRY -> {
                    if (entry == null) {
                        var routes = compiler.producers(request.target());
                        if (routes.size() != 1 || excluded.contains(routes.get(0).id())) return true;
                        entry = CountFunding.entry(compiler, base, routes.get(0), held, external, mandatory, excluded, force, budget);
                    }
                    return entry.step() && offer(entry.result(), true);
                }
                case MASKS -> {
                    if (funding == null) {
                        if (!openings.next(book.result())) return false;
                        if (!openings.ready()) return true;
                        var cell = openings.coordinate();
                        funding = cell == null ?
                                CountFunding.terminals(compiler, book.result(), held, mandatory, external, openings.domain(),
                                        excluded, force, budget) :
                                CountFunding.prefix(compiler, book.result(), cell, held, mandatory, external, openings.domain(),
                                        excluded, force, budget);
                    }
                    if (effort() != RefillEffort.OPEN && funding.reordering()) {
                        funding.close();
                        funding = null;
                        openings.release();
                        return false;
                    }
                    if (!funding.step()) return false;
                    var plan = funding.result();
                    if (plan != null) memory += funding.takeCharge();
                    funding.close(); funding = null;
                    openings.release();
                    return offer(plan, false);
                }
                case FRESH -> {
                    if (fresh == null) {
                        fresh = CountPrefix.fromRequest(compiler, base.target(), base.amount(), held, external,
                                mandatory, excluded, base.preserveSeeds(), force, budget);
                        if (order.get(base.target()) != null) fresh.borrow(order);
                    }
                    if (!fresh.step()) return false;
                    return offer(fresh);
                }
            }
            throw new IllegalStateException("Unknown payment proposal");
        }

        @Override public void close() {
            if (transfers != null) transfers.close();
            if (refill != null) refill.close();
            if (packet != null) packet.close();
            if (period != null) period.close();
            if (schedule != null) schedule.close();
            if (prune != null) prune.close();
        }
    }


    private boolean describe() {
        var paid = book.result();
        if (paid == null || paid.feasible()) return finish(paid);
        if (order == null) return finish(PlanRetention.terminalResult(paid));
        // When policy selection defers full diagnostics, classify only
        // the winning bill. A terminal payment cannot close a frontier.
        if (defer) {
            if (outstanding == null) outstanding = paid.missingExact().keySet().iterator();
            while (outstanding.hasNext()) {
                budget.check();
                if (!compiler.producers(outstanding.next()).isEmpty()) return finish(paid);
                if (!budget.continueTurn()) return false;
            }
            return finish(PlanRetention.terminalResult(paid));
        }
        if (diagnostics == null) {
            diagnostics = new RefillBoundaryDiagnostics<>(paid, compiler, order, budget);
        }
        return diagnostics.step() && finish(diagnostics.result());
    }

    private boolean done;
    private boolean finish(GraphPlan<K> plan) {
        done = true;
        finished = plan;
        return true;
    }

    GraphPlan<K> result() {
        if (finished != null) return finished;
        if (diagnostics != null) return diagnostics.result();
        var active = book == null ? null : book.result();
        return active == null && unchanged ? request : active;
    }

    boolean retainsTerminal(GraphPlan<K> plan) {
        return prefix.terminalOriginal() && PlanRetention.sameWitness(request, plan) && PlanRetention.preview(plan);
    }

    boolean checkedOptions(GraphPlan<K> plan) {
        if (book == null || plan == null || book.result() == null) return false;
        // Only an issued bundle carries approval. Annotation may replace
        // the report objects, never the physical words or the inventory.
        return plan == finished || book.result().alternatives() == plan.alternatives()
                || diagnostics != null && plan.alternatives() == diagnostics.result().alternatives();
    }

    boolean rotatedOpening(GraphPlan<K> previous) {
        return minimum && cyclic && PlanRetention.sameWitness(request, previous)
                && result() != null && !PlanRetention.sameWitness(request, result());
    }

    boolean diagnosing() { return diagnostics != null; }

    RefillBoundaryDiagnostics.Pending<K> takeDiagnostics() {
        if (!done || !defer || order == null) return null;
        defer = false;
        return new RefillBoundaryDiagnostics.Pending<>(compiler, order, budget);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        if (diagnostics != null) diagnostics.close();
        if (book != null) book.close();
        if (seeds != null) seeds.close();
        if (balance != null) balance.close();
        if (entry != null) entry.close();
        if (funding != null) funding.close();
        if (openings != null) openings.close();
        if (fresh != null) fresh.close();
        trials.forEach(Trial::close);
        if (mixture != null) mixture.close();
        if (loan != null) loan.close();
        if (sources != null) sources.close();
        if (ownOrder) order.close();
        prefix.close();
        budget.release(memory);
    }
}
