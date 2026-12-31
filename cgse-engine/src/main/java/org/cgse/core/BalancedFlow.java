// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;
import static org.cgse.core.CountStockReachability.Deferral;

/**
 * A positive count proposal for coupled co-products. Ask whether internal
 * stocks can finish where they started. Stock used as a catalyst is still
 * required physically, and a failed balance does not exclude consumption of
 * existing intermediates, excess production or an alternative source mix.
 *
 * A substitution slot is one internal row: every firing consumes one token,
 * and each allowed binding produces one. This preserves sharing without
 * constructing combinations. Physical recipes are restored only for the
 * resulting nonzero flows.
 */
final class BalancedFlow<K> implements AutoCloseable {
    private enum Phase {
        DISCOVER, INVENTORY, LINKS, ROW, SOLVE, CHECK, PRICE, RECOVER, REACHABLE, PROJECT, FOLD, RETURNS, STOCK, SIMPLEX,
        PAYMENT, SURPLUS, ROUND, POINT, EXPAND, SLOTS, TRAP, MINIMUM, RESCALE, CREDITS, EXCHANGE, CERTIFY, DESCENT, TERMINAL, DONE
    }

    static final class Material<K> {
        final K key; // null only for an internal slot token
        final Map<Integer, BigInteger> terms = new LinkedHashMap<>();
        Map<Integer, BigInteger> support = terms;
        int index = -1, purchase = -1, surplus = -1, periodSurplus = -1;
        // Computed on the reachable incidence only. Negative means
        // absent (-1) or shared (-2), never a unique endpoint.
        int source = -1, drain = -1;
        boolean raw, perPush, projected, fundedRow;
        private int consumers;
        private long unit;
        private BigInteger largestReturn = ZERO, finalReserve = ZERO;
        BigInteger purchaseFloor;
        BigInteger stockUnit = ONE, leastRefund, mostRefund = ZERO;
        BigInteger requiredPeak = ZERO;
        Map<Integer, BigInteger> refunds;
        boolean paysRefund, competingLots, retainLot;
        int curve = -1;

        BigInteger refund(int action) { return refunds == null ? ZERO : refunds.getOrDefault(action, ZERO); }

        // After contraction or curve pricing a column may stand for
        // different physical firings. Only use its net incidence then.
        boolean physicalReturns() { return refunds != null && terms == support && curve < 0; }

        // The tableau stores surplus above the final reserve, in units
        // of the row gcd. Last-debit checks compare actual quantities.
        BigInteger ending(CountDualTableau tableau) {
            var n = tableau.count(surplus);
            if (n.signum() == 0) return finalReserve;
            if (!stockUnit.equals(ONE)) n = n.multiply(stockUnit);
            return finalReserve.signum() == 0 ? n : n.add(finalReserve);
        }

        Material(K key) { this.key = key; }

        // Observe gross amounts before terms on the same recipe cancel.
        // In particular, consuming 6 and returning 10 has unit 2, not 4.
        void observeLot(long amount) {
            unit = CheckedAmounts.commonUnit(unit, amount);
        }

        // For an internal stock s = q*g + r, every admissible prefix
        // changes s by a multiple of g. No firing can borrow r < g.
        // Keep exact quantities on targets, purchases and per-push inputs.
        // Never alter the snapshot used for physical replay.
        BigInteger available(Map<K, Long> stock) {
            var held = PlanningInventory.exactAmount(stock, key);
            if (unit <= 1 || index <= 0 || raw || perPush || held.signum() <= 0) return held;
            if (held.bitLength() < Long.SIZE) {
                long n = held.longValue();
                return valueOf(n - n % unit);
            }
            return held.subtract(held.mod(valueOf(unit)));
        }

        BigInteger lotUnit() { return valueOf(Math.max(1L, unit)); }

        boolean pool() { return fundedRow && source == -2 && drain == -2; }

        // A single gross lot shared by a producer and a consumer can be
        // their circulating token. Its ordering and any net loss are checked
        // when lifting the exchange back into the complete physical model.
        boolean workingStock(Map<K, Long> stock) {
            return pool() || fundedRow && source != -1 && drain != -1 && unit > 0 &&
                    available(stock).equals(valueOf(unit));
        }

        void term(int column, BigInteger change) {
            terms.merge(column, change, BigInteger::add);
        }
    }

    private static final class Slot {
        final int first, choices;
        CapturedFeedProjection.Payment<?> direct;
        int selected, generation, lead;
        BigInteger available;

        Slot(int first, int choices) {
            this.first = first;
            this.choices = choices;
        }

        // Rotate just this slot's uncontracted columns. Discovery and
        // recovery keep the original order and mixed-radix binding ranks.
        int column(int ordinal) {
            return first + (ordinal == lead ? 0 : ordinal < lead ? ordinal + 1 : ordinal);
        }
    }

    private static final class Action<K> {
        final int column, entry;
        final GraphRecipe<K> recipe;
        final List<Slot> slots = new ArrayList<>();

        Action(int column, int entry, GraphRecipe<K> recipe) {
            this.column = column;
            this.entry = entry;
            this.recipe = recipe;
        }
    }

    private final GraphCompiler<K> compiler;
    private final List<CapturedCatalog.Entry<K>> entries;
    private final Map<K, List<Integer>> producers;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final K target;
    private final BigInteger amount;
    private final boolean preview;
    private final PlanningBudget budget;
    private final long allowance;
    private CapturedFlowAllocation<K> sharedSearch;
    private boolean paused, resumedTableau;
    private final Set<Object> admitted = new HashSet<>();
    private final List<Action<K>> actions = new ArrayList<>();
    private final Map<K, Material<K>> materials = new HashMap<>();
    private final List<Material<K>> order = new ArrayList<>();
    private final List<Material<K>> choices = new ArrayList<>();
    private final List<Material<K>> funded = new ArrayList<>();
    private BitSet refundable;
    private record Pending<K>(Action<K> parent, int index, CapturedRecipe.Input<K> port,
                              CapturedFeedProjection.Payment<K> payment) {}
    private final Set<K> contracted = new HashSet<>();
    private final ArrayDeque<Pending<K>> grants = new ArrayDeque<>();
    private CapturedFeedProjection<K> feed;
    private int pendingFeed;
    private boolean resolveGrants, overlap, alternatives;
    private final Map<K, BigInteger> gaps = new LinkedHashMap<>();
    private final List<CapturedFlowAllocation.Variant> variants = new ArrayList<>();
    private final Map<String, BigInteger> counts = new LinkedHashMap<>();
    private final List<GraphRecipe<K>> active = new ArrayList<>();
    private final Map<Integer, CountLotProjection.Quota> projected = new HashMap<>();
    private final Map<String, CountLotProjection.Quota> quotas = new HashMap<>();

    private Phase phase = Phase.DISCOVER;
    private long memory, work;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private int at, producer, columns, slot, choice, output;
    private boolean coupled, success, backEdge;
    private Action<K> action;
    private Material<K> token;
    private Slot pricing;
    private Iterator<Map.Entry<K, Long>> inputs, outputs;
    private Iterator<Map.Entry<Integer, BigInteger>> terms;
    private CountBalance balance;
    private CountDualTableau tableau;
    private CountLotExchange<K> exchange;
    private BitSet pricingSupport;
    private boolean split, join, pricingExchange, exchanged, exchangeTried;
    private Deferral deferral = Deferral.NONE;
    private boolean unpricedStock, disputedBill;
    private BitSet leftovers;
    private CountPeriodScale<K> scale;
    private static final long SCALE_BYTES = 768;
    private boolean periodTried;
    private int generation;
    private long bindingMemory;
    private CountStockTrap trap;
    private CountStockReachability<K> closure;
    private CountStockFolding<K> folding;
    private CountLotProjection<K> projection;
    private CountLinkedLots<K> links;
    private boolean tryLinks;
    private long linkUntil, probeStarted, deferredWork;
    private int cuts;
    private boolean stockReduced, deferred;
    private List<Material<K>> returned;
    private CountSeedFloor<K> seedFloor;
    private boolean preserve, checkStartup;
    private CountReturnCurve<K> returns;
    private TreeMap<BigInteger, BigInteger> paidLoss;
    private BigInteger restored;
    private boolean bulkOutput;
    private int activeSources;
    private long lossBytes;
    private int commonInput = -1;
    private int purchases, nextPurchase, terminals, prepaid;
    private long stockPairs;
    private boolean closedTrial, surplusRows, spendStock;
    private Iterator<Map.Entry<K, BigInteger>> debts;
    private boolean minimizing;
    private BigInteger[] point;
    private int[] owner;
    private BigInteger value, rank, copies;
    private Price price;
    private boolean needsCertificate;
    private CountCreditProof<K> certificate;
    private Material<K> verifying;

    BalancedFlow(GraphCompiler<K> compiler, List<CapturedCatalog.Entry<K>> entries, Map<K, List<Integer>> producers,
                 K target, long amount, Map<K, Long> stock, Set<K> external, boolean preview, PlanningBudget budget) {
        this.compiler = compiler;
        this.entries = entries;
        this.producers = producers;
        this.target = target;
        this.amount = valueOf(amount);
        this.stock = stock;
        this.external = external;
        this.preview = preview;
        this.budget = budget;
        allowance = budget.remainingWork() / 8;
        try {
            if (external.contains(target) || !reserve(2048)) phase = Phase.DONE;
            else material(target, true);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private CountStockRepair<K> repair;
    private boolean repairTried, rounded, restarted;
    private Set<K> purchaseDomain;

    // A completed bill defines a local improvement problem. Allow buying
    // its intermediates too, even if they have indexed producers. This
    // restricted solve can supply a word, never an infeasibility proof.
    private CountTerminalBalance<K> terminal;
    private List<Material<K>> sorted;
    private int visited;
    private boolean jointInputs;
    boolean jointBill() { return unpaid != null; }
    private BigInteger unpaid;
    private CountBillDescent<K> descent;
    private GraphPlan<K> incumbent;

    void improve(GraphPlan<K> plan) {
        purchaseDomain = plan.missingExact().keySet();
        incumbent = plan;
    }

    // A conditional witness already identifies its physical columns. Work on
    // that face directly while the independent full-model search is pending.
    private boolean trimWitness;

    void trimWitness() { trimWitness = true; }

    private void startDescent() {
        descent = new CountBillDescent<>(order, stock, amount, columns,
                i -> actions.get(i).recipe.id(), incumbent, budget);
        if (trimWitness) descent.priceRawInputs();
        phase = Phase.DESCENT;
    }

    // The paired-demand path can reuse these rows after a count scout.
    // Reaching a local exploration limit says nothing about feasibility.
    boolean preferCounts() {
        return restarted || tryPaired && phase == Phase.SIMPLEX && work >= allowance &&
                tableau.zeroCreditPrice();
    }

    boolean needsExchange() {
        return restarted || phase == Phase.SIMPLEX && tableau.preferExchange(work, allowance - work);
    }


    boolean reversing() { return descent != null; }

    void preserve(boolean value) { preserve = value && CountSeedFloor.applicable(compiler); }
    boolean success() { return success; }

    boolean paused() { return paused; }

    void resume(CapturedFlowAllocation<K> owner) {
        if (!paused || sharedSearch != null) throw new IllegalStateException();
        sharedSearch = owner;
        owner.startSymbolicSearch();
        paused = false;
        if (phase == Phase.SIMPLEX && resumedTableau && purchases > 0 && cuts == 0 && tableau.stalledAtZeroCredit()) {
            // Period recovery already failed and there is no learned physical
            // separator to lose. Restart on the zero-credit face, retaining
            // the original projections, refunds and symbolic work window.
            purchases = 0;
            rebuildStock();
        } else if (phase == Phase.SIMPLEX && returns != null && !resumedTableau) {
            // Leave the original rows a turn when even the relaxation
            // still has a backlog of both primal and integral repairs.
            if (tableau.unsettledBasis()) {
                owner.preferRelaxation();
                phase = Phase.DONE;
            }
        }
    }
    Map<K, BigInteger> gaps() { return gaps; }
    List<CapturedFlowAllocation.Variant> variants() { return variants; }
    Map<String, BigInteger> counts() { return counts; }
    List<GraphRecipe<K>> active() { return active; }
    Map<String, CountLotProjection.Quota> quotas() { return quotas; }

    // Exchange and scaling can publish exactly the same ordered symbolic
    // bindings. A captured trial retries them with a non-increasing work
    // allowance. Suppress only that replay here, never a count vector in
    // another search or a fixed-domain caller's request for a new order.
    private record Attempt<K>(List<CapturedFlowAllocation.Variant> bindings, Map<K, BigInteger> gaps,
                              Map<Integer, CountLotProjection.Quota> quotas, boolean balanced, long bytes) {}
    private Attempt<K> previous;

    private boolean balancedFirst() { return sharedSearch != null && sharedSearch.relaxFirst(); }

    private long elements() { return (long) variants.size() + gaps.size() + projected.size(); }

    private void remember() {
        if (compiler != null) return;
        if (previous != null) {
            budget.release(previous.bytes);
            memory -= previous.bytes;
            previous = null;
        }
        long n = elements();
        long bytes = 384L + bindingMemory + 144L * n;
        if (!budget.tryReserve(bytes)) return;
        memory += bytes;
        budget.charge(n);
        previous = new Attempt<>(List.copyOf(variants), new LinkedHashMap<>(gaps), new HashMap<>(projected),
                balancedFirst(), bytes);
    }

    private boolean alreadyScheduled() {
        if (previous == null || previous.balanced != balancedFirst() ||
                previous.bindings.size() != variants.size()) return false;
        budget.charge(elements());
        return previous.bindings.equals(variants) && previous.gaps.equals(gaps) && previous.quotas.equals(projected);
    }

    private boolean relaxingStock() { return deferral != Deferral.NONE; }

    private boolean defer(Material<K> m) {
        return switch (deferral) {
            case NONE -> false;
            case POOLS, RECURRING_POOLS -> m.pool();
            case WORKING -> m.workingStock(stock);
        };
    }

    private boolean periodic() {
        return coupled && purchaseDomain == null && !amount.equals(ONE) &&
                columns < Integer.MAX_VALUE;
    }

    // The physical checker has released its trial. Resume the suspended
    // dictionary if there is one, or try a periodic block after a rejection.
    boolean rescale() {
        if (!success) return false;
        remember();
        return nextPoint();
    }

    private boolean nextPoint() {
        if (links != null) return false;
        if (rounded) {
            // Physical rejection. Rebuild the original inequalities once
            // from the still-live incidence. Retaining the full simplex
            // through scheduling would displace the witness itself.
            rounded = false;
            rebuildStock();
            return true;
        }
        if (closedTrial) {
            // An exact material balance need not be schedulable. Keep
            // the original inventory inequalities available on rejection.
            closedTrial = false;
            resetPoint();
            allowSurplus();
            return true;
        }
        if (pricingExchange) return resumePricing();
        if (!exchangeTried && split && join && purchaseDomain == null && coupled) {
            exchangeTried = true;
            startExchange();
            return true;
        }
        return retryPeriod();
    }

    private boolean retryPeriod() {
        if (!periodic()) return false;
        if (scale != null && tableau != null) return resumeTableau();
        return !periodTried && beginScale();
    }

    // Try the inexpensive exchange on the first feasible LP basis and
    // again at the ordinary period checkpoint. The dictionary stays
    // suspended until the binding and physical order have been checked.
    private void credit() {
        if (at == order.size()) { unpack(); return; }
        var m = order.get(at++);
        if (m.purchase < 0) return;
        var credit = tableau.fixedCredit(m.purchase);
        // A componentwise lower bound from the relaxed stock rows still
        // holds when those rows are restored. Recenter a whole-lot supply
        // before integer cuts, so pricing can start with its residual bill.
        if (credit != null && credit.signum() > 0 && relaxingStock() && tableau.cuts() == 0) {
            budget.operation(PlanningBudget.Operation.INTEGER, credit.bitLength());
            if (m.available(stock).add(credit).remainder(amount).signum() == 0) m.purchaseFloor = credit;
        }
        if (credit == null) {
            // A negative reduced coefficient is inconclusive. Other tight
            // balances can make that direction impossible. Try the proposed
            // amount, then prove it separately on the lifted integer mix.
            credit = tableau.count(m.purchase);
            if (credit.signum() == 0) { resumePricing(); return; }
            needsCertificate = true;
        }
        if (credit.signum() > 0) gaps.put(m.key, credit);
    }

    private void startExchange() {
        success = false;
        exchange = new CountLotExchange<>(order, choices, stock, amount, gaps, point, budget, relaxingStock());
        if (pricingExchange)
            exchange.alignPeriod(!tableau.periodPending(), relaxingStock() ? null : this::fractionalColumn);
        else exchange.previousSupport(pricingSupport);
        phase = Phase.EXCHANGE;
    }

    // The suspended dictionary is read only. A bill that changes on
    // lifting, a failed dual check or a rejected physical order can never
    // change its basis, credits or cuts. Price one raw at a time, allowing
    // all other purchases to be free.
    private boolean certify() {
        if (certificate == null) {
            if (!debts.hasNext()) { startRecovery(); return false; }
            var debt = debts.next();
            var m = materials.get(debt.getKey());
            if (inventoryPoint) {
                certificate = CountCreditProof.withInventory(order, m.index, stock, amount,
                        debt.getValue(), point, budget);
            } else if (links != null || tableau.fixedCredit(m.purchase) == null) {
                verifying = m;
                certificate = new CountCreditProof<>(order, m.index, stock, amount, debt.getValue(), point, budget);
            }
            return false;
        }
        boolean solving = certificate.solving();
        if (!certificate.done()) certificate.advance();
        if (certificate.done()) {
            // Keep the cheap terminal-only proof first. A lifted lot may
            // also have spent intermediate stock that carries value.
            if (!certificate.proved() && leftovers != null && verifying != null) {
                certificate.close();
                certificate = priceWithStock(verifying);
                verifying = null;
                return solving;
            }
            boolean proved = certificate.proved();
            certificate.close();
            certificate = null;
            if (!proved) {
                if (inventoryPoint) discardInventoryPoint();
                else phase = Phase.DONE;
            }
        }
        return solving;
    }

    private CountCreditProof<K> priceWithStock(Material<K> m) {
        var check = CountCreditProof.withInventory(order, m.index, stock, amount, gaps.get(m.key), point, budget);
        check.tightSupport(leftovers);
        return check;
    }

    private boolean resumePricing() {
        // A tentative joint bill on the relaxed pools can couple several
        // scarce inputs. Restore those rows in supply order as for a
        // recurring order. A joint bill only influences row order.
        boolean bySupply = deferral == Deferral.RECURRING_POOLS ||
                deferral == Deferral.POOLS && needsCertificate && gaps.size() > 1;
        if (certificate != null) { certificate.close(); certificate = null; }
        needsCertificate = false;
        pricingExchange = exchanged = false;
        resetPoint();
        point = null;
        gaps.clear();
        phase = Phase.SIMPLEX;
        if (relaxingStock()) {
            // Only the independent purchase floors survive. Rebuild from
            // the same folded rows with all omitted pools, no old cuts or
            // stock ids.
            if (compiler != null && tryLinks) deferredWork = activeWork() - probeStarted;
            deferral = Deferral.NONE;
            rebuildStock();
            if (bySupply) tableau.rankBySupply();
        } else if (!tableau.periodPending()) beginScale();
        return true;
    }

    private boolean beginScale() {
        if (!budget.tryReserve(SCALE_BYTES)) return false;
        memory += SCALE_BYTES;
        scale = new CountPeriodScale<>(order, columns, stock, amount, gaps, counts, variants, budget, tableau);
        exchanged = false;
        phase = Phase.RESCALE;
        success = false;
        return true;
    }

    // Reuse the signed balances checked below. Credit is always proved
    // against the exact opening, including partial lots, not rounded stock.
    private void trackSurplus() {
        if (leftovers == null) {
            long bytes = 64L + (order.size() + 7L) / 8;
            if (budget.tryReserve(bytes)) {
                memory += bytes;
                leftovers = new BitSet(order.size());
            }
        } else leftovers.clear();
    }

    private void resetPoint() {
        variants.clear();
        counts.clear();
        active.clear();
        projected.clear();
        quotas.clear();
        if (bindingMemory > 0) {
            budget.release(bindingMemory);
            memory -= bindingMemory;
            bindingMemory = 0;
        }
        success = deferred = stockReduced = false;
        action = null;
        terms = null;
        at = 0;
    }

    private boolean resumeTableau() {
        resumedTableau = true;
        scale.close();
        scale = null;
        exchanged = false;
        budget.release(SCALE_BYTES);
        memory -= SCALE_BYTES;
        resetPoint();
        gaps.clear();
        point = null;
        phase = Phase.SIMPLEX;
        return true;
    }

    void resolved(int entry, String id) {
        var quota = projected.get(entry);
        if (quota != null) quotas.put(id, quota);
    }

    private boolean reserve(long bytes) {
        if (phase == Phase.DONE || !budget.tryReserve(bytes)) {
            phase = Phase.DONE;
            return false;
        }
        memory += bytes;
        return true;
    }

    int discoveredRecipes() { return actions.size(); }

    // Use the incidence already scanned for a cheap dispatch hint. The
    // allocator checks the actual domain after linear contractions.
    boolean stockSearchUseful() {
        int width = StockLanes.width(materials.size());
        if (!gaps.isEmpty() || actions.isEmpty() || width == 0) return false;
        var goal = materials.get(target);
        if (goal == null || amount.divide(goal.lotUnit()).bitLength() > width) return false;
        for (var row : materials.values()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (!external.contains(row.key) && PlanningInventory.exactAmount(stock, row.key)
                    .divide(row.lotUnit()).bitLength() > width) return false;
        }
        return true;
    }

    boolean hasAlternatives() { return alternatives; }

    private boolean tryPaired;

    CountPairedDemand<K> paired() {
        return tryPaired ? new CountPairedDemand<>(order, materials, i -> actions.get(i).recipe,
                columns, stock, amount, preview, budget) : null;
    }

    // A continuation can be parked for a physical schedule, or resume on
    // another worker. Only local slices belong to the balance trial.
    private long activeWork() {
        return service.search();
    }

    boolean step() {
        try (var turn = service.enter(budget)) {
            for (int op = 0; op < 32 && phase != Phase.DONE; op++) {
                boolean maySearch = links != null ? linkedWorkRemaining() :
                        sharedSearch == null ? activeWork() < allowance :
                        sharedSearch.symbolicWorkRemaining();
                // Give the original equations their own opportunity after a
                // speculative pool relaxation. Charge that transfer to the
                // linked proposal. Both share a single upper work bound.
                if (!maySearch && tryLinks && deferredWork > 0 && linkedWorkRemaining())
                    maySearch = activeWork() - allowance < deferredWork;
                // After the scale trial, another pivot can consume the
                // whole stock search. Leave the original count model its
                // ordinary share. Never interrupt recovery of a live point.
                if (phase == Phase.SIMPLEX && resumedTableau && sharedSearch != null &&
                        sharedSearch.reserveCountSearch()) {
                    phase = Phase.DONE;
                    break;
                }
                // Even the projections and row construction can outlive the
                // initial probe. Hand the continuation to the existing symbolic
                // search ledger before losing that work, including pivot zero.
                if (!maySearch && links == null && compiler == null && sharedSearch == null && switch (phase) {
                    case ROW, SOLVE, PRICE, REACHABLE, PROJECT, FOLD, RETURNS, STOCK, SIMPLEX, MINIMUM, RESCALE, CREDITS, EXCHANGE, CERTIFY -> true;
                    default -> false;
                }) {
                    paused = true;
                    return true;
                }
                // A complete point can still be unpacked and checked. Keep
                // charging the main order for those passes. New cuts, pivots
                // and price searches still require local exploration credit.
                if (!maySearch && phase == Phase.TERMINAL && terminal != null &&
                        sharedSearch == null && budget.remainingWork() > allowance)
                    maySearch = terminal.advancing(activeWork());
                if (!maySearch && switch (phase) {
                    case INVENTORY -> !inventory.lifting();
                    case PAYMENT, SURPLUS, POINT, EXPAND, SLOTS, CHECK, TRAP, MINIMUM, RECOVER -> false;
                    default -> true;
                }) { phase = Phase.DONE; break; }
                budget.check();
                switch (phase) {
                    case DISCOVER -> discover();
                    case INVENTORY -> tryInventory();
                    case ROW -> row();
                    case SOLVE -> {
                        if (!balance.step()) return false;
                        point = balance.point();
                        if (point == null) { allowSurplus(); break; }
                        if (preview && (balance.usedReserve() || spendStock && probeClosed())) trackSurplus();
                        at = 0;
                        phase = Phase.CHECK;
                    }
                    case REACHABLE -> {
                        if (!closure.step()) return false;
                        tryLinks = purchaseDomain == null &&
                                closure.preferLinkedLots() && budget.claimLinkedFlow();
                        if (periodic())
                            deferral = closure.deferral(amount, !unpricedStock, compiler != null && !tryLinks);
                        closure.close();
                        closure = null;
                        projection = new CountLotProjection<>(order, columns, stock, budget);
                        phase = Phase.PROJECT;
                    }
                    case LINKS -> {
                        if (!links.step()) return false;
                        point = links.counts();
                        if (point == null) { phase = Phase.DONE; break; }
                        // No restricted price is a proof about the original inputs.
                        needsCertificate = true;
                        trackSurplus();
                        // The linked tableau prices aggregate private ports.
                        // Recover the same quotas as an ordinary pivot before
                        // validating the actual input debits and bindings.
                        if (projection == null) phase = Phase.CHECK;
                        else {
                            projection.rewind();
                            phase = Phase.EXPAND;
                        }
                    }
                    case PROJECT -> {
                        if (!projection.step()) return false;
                        if (projection.size() == 0) { projection.close(); projection = null; }
                        folding = new CountStockFolding<>(order, columns, stock, budget);
                        phase = Phase.FOLD;
                    }
                    case FOLD -> {
                        if (!folding.step()) return false;
                        if (folding.failed()) { phase = Phase.DONE; break; }
                        if (checkStartup) {
                            if (seedFloor == null) seedFloor = new CountSeedFloor<>(returned, stock, external, compiler, budget);
                            if (!seedFloor.step()) return false;
                            checkStartup = false;
                            seedFloor.close();
                            seedFloor = null;
                        }
                        if (compiler != null && tryLinks && relaxingStock()) probeStarted = activeWork();
                        startStock();
                    }
                    case RETURNS -> {
                        if (returns.compile(folding)) phase = Phase.STOCK;
                    }
                    case STOCK -> stockRow();
                    case TERMINAL -> {
                        if (terminal == null) { sortTerminal(); break; }
                        if (!terminal.step()) return false;
                        point = terminal.counts();
                        if (point != null) unpaid = terminal.priceBound();
                        terminal.close();
                        terminal = null;
                        if (point == null) { allowSurplus(); break; }
                        resetPoint();
                        phase = Phase.CHECK;
                    }
                    case DESCENT -> {
                        if (!descent.step()) return false;
                        point = descent.result();
                        if (point == null) { phase = Phase.DONE; break; }
                        resetPoint();
                        gaps.clear();
                        phase = Phase.CHECK;
                    }
                    case SIMPLEX -> {
                        // At an expensive cut or dense pivot an incumbent lets
                        // us trade on its active support. Use the same rows,
                        // the same work ledger and the remaining allowance.
                        if (incumbent != null && tableau.preferExchange(work, allowance - work)) {
                            tableau.close();
                            tableau = null;
                            startDescent();
                            break;
                        }
                        if (!tableau.step()) {
                            if (tableau.stalled()) {
                                if (cuts == 0) {
                                    // No physical cuts to lose. Keep all material
                                    // transformations, the same ledger and allowance.
                                    budget.note("stock_basis", "stalled; pivots=" + tableau.pivots() +
                                            "; cuts=" + tableau.cuts());
                                    restarted = true;
                                    rebuildStock();
                                }
                            } else if (tableau.atRepair()) beginRepair();
                            else if (tableau.atRelaxation()) {
                                if (split && join) {
                                    pricingExchange = true;
                                    at = 0;
                                    phase = Phase.CREDITS;
                                } else beginScale();
                            }
                            return false;
                        }
                        if (!tableau.attained()) {
                            // A dense pivot can request the handoff during step().
                            if (incumbent != null && tableau.preferExchange(work, allowance - work)) return false;
                            phase = Phase.DONE;
                            break;
                        }
                        if (trap != null) { trap.close(); trap = null; }
                        point = null;
                        at = 0;
                        deferred = false;
                        if (returns == null) phase = Phase.SURPLUS;
                        else { returns.begin(); phase = Phase.PAYMENT; }
                    }
                    case PAYMENT -> {
                        if (!returns.price(tableau, folding)) break;
                        if (tableau.attained()) phase = Phase.SURPLUS;
                        else {
                            cuts++;
                            gaps.clear();
                            stockReduced = false;
                            phase = Phase.SIMPLEX;
                        }
                    }
                    case SURPLUS -> checkSurplus();
                    case CREDITS -> credit();
                    case CERTIFY -> {
                        if (certify()) return false;
                    }
                    case EXCHANGE -> {
                        if (!exchange.step()) return false;
                        var proposal = exchange.result();
                        exchange.close();
                        exchange = null;
                        if (proposal == null) {
                            if (pricingExchange) resumePricing();
                            else if (!retryPeriod()) phase = Phase.DONE;
                        } else {
                            exchanged = true;
                            resetPoint();
                            point = proposal;
                            if (needsCertificate && (unpricedStock || !funded.isEmpty())) trackSurplus();
                            phase = Phase.CHECK;
                        }
                    }
                    case RESCALE -> {
                        if (!scale.step()) return false;
                        periodTried = scale.attempted();
                        if (!scale.found()) {
                            if (tableau != null) resumeTableau();
                            else phase = Phase.DONE;
                            break;
                        }
                        // The block has its own unprojected columns and
                        // surplus ids. Keep the prior transformations alive
                        // until the physical witness actually succeeds.
                        resetPoint();
                        if (tableau == null) {
                            if (projection != null) { projection.close(); projection = null; }
                            if (folding != null) { folding.close(); folding = null; }
                        }
                        unpack();
                    }
                    case POINT -> {
                        if (at < columns) {
                            if (scale != null) point[at] = scale.count(at);
                            else {
                                var x = folding == null ? tableau.count(at) : folding.count(tableau, at);
                                point[at] = returns != null && !pricingExchange && repair == null ? returns.lift(at, x) : x;
                            }
                            at++;
                        }
                        else {
                            at = 0;
                            if (scale == null && projection != null) {
                                projection.rewind();
                                phase = Phase.EXPAND;
                            } else if (pricingExchange) startExchange();
                            else phase = Phase.SLOTS;
                        }
                    }
                    case EXPAND -> {
                        if (!projection.expand(point)) return false;
                        if (pricingExchange) startExchange();
                        else phase = links != null ? Phase.CHECK : Phase.SLOTS;
                    }
                    case SLOTS -> trimChoices();
                    case ROUND -> {
                        repair.step();
                        if (!repair.done) break;
                        if (repair.repaired) {
                            at = 0;
                            phase = Phase.CHECK;
                        } else resumeSeparation();
                    }
                    case TRAP -> {
                        if (at < order.size()) trapRow();
                        else {
                            if (!trap.step()) return false;
                            if (trap.cuts().isEmpty()) {
                                trap.close();
                                trap = null;
                                if (point == null) unpack();
                                else finishCheck();
                            } else {
                                gaps.clear();
                                // No last debit can realize this point. With a compact
                                // inventory, leave the shared window to the original
                                // rows and stock walk before another projected pivot.
                                if (sharedSearch != null && stockSearchUseful()) {
                                    sharedSearch.preferRelaxation();
                                    phase = Phase.DONE;
                                    break;
                                }
                                tableau.requireTraps(trap.cuts());
                                cuts += trap.cuts().size();
                                stockReduced = false;
                                phase = Phase.SIMPLEX;
                            }
                        }
                    }
                    case MINIMUM -> {
                        if (minimizing) {
                            if (!tableau.step(maySearch)) return false;
                            if (!tableau.attained()) { phase = Phase.DONE; break; }
                            minimizing = false;
                        }
                        if (!debts.hasNext()) { startRecovery(); break; }
                        var debt = debts.next();
                        var id = materials.get(debt.getKey()).purchase;
                        if (id < 0) { phase = Phase.DONE; break; }
                        tableau.checkMinimum(id, debt.getValue());
                        minimizing = true;
                    }
                    case CHECK -> check();
                    case PRICE -> {
                        boolean solving = price.proof != null && price.proof.solving();
                        price.advance();
                        if (solving) return false; // One dictionary slice per advance.
                    }
                    case RECOVER -> recover();
                    default -> throw new IllegalStateException();
                }
            }
            if (phase == Phase.DONE && !success && repair != null) {
                resumeSeparation();
                return false;
            }
            if (phase == Phase.DONE && !success && (pricingExchange || relaxingStock() && tableau != null)) {
                if (exchange != null) { exchange.close(); exchange = null; }
                resumePricing();
                return false;
            }
            if (phase == Phase.DONE && !success && scale != null && tableau != null) {
                resumeTableau();
                return false;
            }
            if (phase == Phase.DONE && success && alreadyScheduled()) {
                budget.note("candidate_duplicate", "same_projection; negative_transfer=false");
                if (nextPoint()) return false;
                success = false;
                if (sharedSearch != null) sharedSearch.preferRelaxation();
            }
            if (phase == Phase.DONE && !success && tryLinks) {
                startLinkedLots();
            }
            return phase == Phase.DONE;
        } finally {
            work = activeWork();
        }
    }

    private boolean linkedWorkRemaining() {
        long now = budget.searchWork();
        if (linkUntil == 0) linkUntil = now + CapturedFlowAllocation.symbolicAllowance(budget);
        return now < linkUntil;
    }

    private void startLinkedLots() {
        // One final candidate on the same captured rows, after the
        // stock, exchange and scaling attempts have relinquished them.
        closeStock();
        resetPoint();
        gaps.clear();
        point = null;
        verifying = null;
        pricingExchange = exchanged = false;
        deferral = Deferral.NONE;
        tryLinks = false;
        links = new CountLinkedLots<>(order, stock, amount, columns, preview ? terminals : 0, budget);
        phase = Phase.LINKS;
    }

    private Material<K> material(K key, boolean demand) {
        var row = materials.get(key);
        if (row == null) {
            if (!reserve(416)) return null;
            row = new Material<>(key);
            materials.put(key, row);
        }
        if (demand && row.index < 0) {
            row.index = order.size();
            order.add(row);
        }
        return row;
    }

    // The balance workspace already includes the eventual point. The
    // split heuristic owns its temporary bands and exchange table only.
    private CountSplitRepair<K> inventory;
    private boolean inventoryPoint;

    private void tryInventory() {
        if (!inventory.step()) return;
        point = inventory.point();
        inventory.close();
        inventory = null;
        if (point == null) {
            beginBalance();
            return;
        }
        resetPoint();
        inventoryPoint = true;
        phase = Phase.CHECK;
    }

    // The estimate might not replay exactly, or its suggested purchases
    // may not be provably necessary. Leave the original rows available.
    private void discardInventoryPoint() {
        inventoryPoint = false;
        point = null;
        debts = null;
        verifying = null;
        gaps.clear();
        resetPoint();
        beginBalance();
    }

    private void discover() {
        if (resolveGrants) { resolveGrant(); return; }
        if (action != null) {
            if (compiler == null) capture(entries.get(action.entry).recipe());
            else if (inputs.hasNext()) {
                var e = inputs.next();
                input(e.getKey(), e.getValue(), action.column);
            } else if (outputs.hasNext()) {
                var e = outputs.next();
                output(e.getKey(), e.getValue());
            } else action = null;
            return;
        }
        if (at == order.size()) {
            if (!grants.isEmpty()) {
                resolveGrants = true;
                choice = 0;
                return;
            }
            // The capture may have suggested interchangeable suppliers
            // without co-products. If the complete market did not contract,
            // leave the original slot matching to the ordinary count search.
            if (compiler == null && !coupled && (overlap || contracted.isEmpty())) {
                phase = Phase.DONE;
                return;
            }
            if (order.get(0).raw || !reserve(192L * (columns + order.size()))) { phase = Phase.DONE; return; }
            // One final assembly fed by two mutually exclusive uses of
            // each raw. No projection or pairing of captured slots here.
            if (compiler != null && coupled && alternatives && terminals > 1 &&
                    purchaseDomain == null && returned == null && incumbent == null && prepaid == 0 &&
                    columns == 2L * terminals + 1) {
                inventory = CountSplitRepair.stock(order, stock, columns, amount, budget);
                if (inventory != null) {
                    phase = Phase.INVENTORY;
                    return;
                }
            }
            beginBalance();
            return;
        }
        var m = order.get(at);
        if (m.key == null) { at++; return; }
        if (compiler == null) {
            var sources = producers.getOrDefault(m.key, List.of());
            m.raw = sources.isEmpty();
            if (producer < sources.size()) {
                int index = sources.get(producer++);
                if (!admitted.add(index) || !reserve(320)) return;
                var rule = entries.get(index).recipe();
                if (rule.captureBounded()) { phase = Phase.DONE; return; }
                coupled |= rule.outputs().size() > 1;
                action = new Action<>(columns++, index, null);
                actions.add(action);
                slot = choice = output = 0;
                return;
            }
        } else {
            var sources = compiler.producers(m.key);
            alternatives |= sources.size() > 1;
            m.raw = sources.isEmpty();
            if (producer < sources.size()) {
                var recipe = sources.get(producer++);
                jointInputs |= recipe.inputs().size() > 1;
                if (!admitted.add(recipe.id()) || !reserve(320)) return;
                coupled |= recipe.outputs().size() > 1;
                action = new Action<>(columns++, -1, recipe);
                actions.add(action);
                inputs = recipe.inputs().entrySet().iterator();
                outputs = recipe.outputs().entrySet().iterator();
                return;
            }
        }
        if (purchaseDomain != null && m.index > 0) m.raw = purchaseDomain.contains(m.key);
        if (m.raw) terminals++;
        else if (m.index > 0 && (compiler == null || purchaseDomain == null) &&
                PlanningInventory.exactAmount(stock, m.key).signum() > 0) {
            m.fundedRow = true;
            if (compiler != null) prepaid++;
            else {
                int n = m.terms.size();
                if (n > 2 && stockPairs < Integer.MAX_VALUE) stockPairs += (long) n * (n - 1);
            }
        }
        if (m.raw && preview && !m.perPush) purchases++;
        producer = 0;
        at++;
    }

    private void beginBalance() {
        // Shared ingredients may be discovered before their last
        // consumer. Only a completed topological pass can justify
        // treating them as ordinary DAG balances.
        if (compiler != null && compiler.mode() == GraphMode.FULL &&
                compiler.catalog() == compiler.verificationCatalog() && !coupled &&
                order.size() - terminals > 1 && jointInputs && alternatives && purchaseDomain == null &&
                returned == null && terminals > 1 && CountDiophantine.supportsSize((long) columns + terminals, 2L * order.size() + 2)) {
            if (!backEdge) beginTerminal(order);
            else if (reserve(160L + 8L * order.size())) {
                sorted = new ArrayList<>(order.size());
                sorted.add(order.get(0));
                phase = Phase.TERMINAL;
            }
            return;
        }
        // Overdetermined systems often have unavoidable surplus.
        // With many competing inventories the stock simplex may
        // instead spend most pivots trying to consume working stock.
        // Probe the sparse zero-change face first in that case.
        if (purchaseDomain != null || !coupled || order.size() - terminals > columns && !probeClosed()) {
            allowSurplus();
            return;
        }
        // The system may contain dependent equations with excess
        // co-products. Keep the original sparse pivot order, but let
        // nonbinding material rows drop before starting a dictionary.
        surplusRows = periodic() && order.size() - terminals > columns;
        balance = new CountBalance(columns, budget);
        owner = new int[columns];
        at = 0;
        phase = Phase.ROW;
    }

    private void beginTerminal(List<Material<K>> ordered) {
        terminal = new CountTerminalBalance<>(ordered, stock, amount, columns, preview, budget);
        phase = Phase.TERMINAL;
    }

    // Kahn traversal over already collected producers. Only this pass
    // uses consumers. Keep the catalog row/column numbers of the checked
    // physical plan and the original order for the rest of the portfolio.
    private void sortTerminal() {
        if (visited == sorted.size()) {
            if (visited == order.size()) beginTerminal(sorted);
            else allowSurplus();
            sorted = null;
            return;
        }
        if (inputs != null && inputs.hasNext()) {
            var input = materials.get(inputs.next().getKey());
            if (input != null && --input.consumers == 0) sorted.add(input);
            return;
        }
        if (terms == null) terms = sorted.get(visited).terms.entrySet().iterator();
        if (terms.hasNext()) {
            var t = terms.next();
            if (t.getValue().signum() > 0)
                inputs = actions.get(t.getKey()).recipe.inputs().entrySet().iterator();
        } else {
            terms = null;
            visited++;
        }
    }

    private void output(K key, long n) {
        if (external.contains(key) || !reserve(176)) return;
        var m = material(key, false);
        if (m != null) {
            m.observeLot(n);
            // All fixed inputs have already been recorded. A flexible
            // input is paid by its own selection column, never this one.
            int j = action.column;
            var item = valueOf(n);
            boolean shared = m.index > 0 && m.terms.getOrDefault(j, ZERO).signum() < 0;
            term(m, j, item);
            if (!shared) return;
            // Equal net effects can hide different gross preconditions
            // even on a gain. Only a net debit needs the inverse pass.
            if (m.refunds == null) {
                if (!reserve(384)) return;
                m.refunds = new HashMap<>();
                if (returned == null) returned = new ArrayList<>();
                returned.add(m);
            }
            if (!reserve(144)) return;
            // A physical growth may require a restart lot. Keep the
            // original catalog for the upstream conversion check, never
            // the projected columns or the incumbent's parallel copies.
            if (preserve && !checkStartup && m.terms.get(j).signum() > 0 &&
                    stock.getOrDefault(key, 0L) > 0 && compiler.producers(key).size() == 1)
                checkStartup = true;
            m.refunds.merge(j, item, BigInteger::add);
            m.paysRefund |= m.terms.get(j).signum() < 0;
        }
    }

    // Later discoveries can raise the degree after visiting the key.
    private void term(Material<K> m, int column, BigInteger amount) {
        int before = m.terms.size();
        m.term(column, amount);
        if (compiler == null && m.fundedRow && before >= 2 && before < m.terms.size() && stockPairs < Integer.MAX_VALUE)
            stockPairs += before == 2 ? 6L : 2L * before;
    }

    private void input(K key, long n, int column) {
        // A target can itself start another recipe. Only speculate here
        // when we can retain a verified bill and check net production.
        if (purchaseDomain == null && key.equals(target)) { phase = Phase.DONE; return; }
        if (contracted.contains(key)) overlap = true;
        if (external.contains(key) || !reserve(176)) return;
        var m = material(key, true);
        if (m != null) {
            // Configuration stacks pay once per dispatch. Reusable
            // stacks can also be needed separately from consumable lots.
            m.observeLot(compiler != null && action.recipe.configurationInputs().containsKey(key) ? 1 : n);
            if (compiler != null) {
                if (m.index <= at) backEdge = true;
                m.consumers++;
            }
            term(m, column, valueOf(n).negate());
            // A consumed configuration can pay for an entire dispatch.
            // Keep its conservative quantity in the proposed plan but
            // never price it as an obligatory cost of every firing.
            if (compiler != null && action.recipe.configurationInputs().getOrDefault(key, 0L)
                    > action.recipe.reusableInputs().getOrDefault(key, 0L)) m.perPush = true;
        }
    }

    // Does a visible fixed demand repay this input at the producer's
    // exact exchange rate? This only orders pivots. It cannot establish
    // that the funds are uncommitted, nor that a cycle can start.
    private boolean repaid(CapturedRecipe<K> recipe, CapturedRecipe.Input<K> port) {
        var item = port.candidates().get(choice).stack();
        var wallet = materials.get(item.what());
        if (wallet == null || wallet.refunds != null || item.amount() <= 0 ||
                item.amount() > Long.MAX_VALUE / port.multiplier()) return false;
        var row = order.get(at);
        var debit = row.terms.entrySet().iterator().next();
        var credit = wallet.terms.get(debit.getKey());
        if (credit == null || credit.signum() <= 0 || debit.getValue().signum() >= 0) return false;
        var cost = valueOf(item.amount() * port.multiplier());
        // Keep the normal tie-break on unfunded loans and on surplus
        // which could serve a competing source of the same intermediate.
        var held = PlanningInventory.exactAmount(stock, item.what());
        int room = held.compareTo(credit);
        if (room < 0 || held.compareTo(cost) < 0 || room > 0 && producers.get(row.key).size() > 1) return false;
        return credit.multiply(valueOf(recipe.outputs().get(0).amount()))
                .equals(debit.getValue().negate().multiply(cost));
    }

    private void capture(CapturedRecipe<K> r) {
        if (slot == r.inputs().size()) {
            if (output == r.outputs().size()) { action = null; return; }
            var item = r.outputs().get(output++);
            output(item.what(), item.amount());
            return;
        }
        var port = r.inputs().get(slot);
        int n = port.candidates().size();
        if (pricing != null) {
            // One metered step per tested column. A probe never fixes a binding.
            if (repaid(r, port)) pricing.lead = choice;
            else if (++choice < n) return;
            choice = 0;
            pricing = null;
        } else if (choice == 0) {
            if (n == 0 || port.multiplier() <= 0 ||
                    n > 1 && port.multiplier() > 1 && r.mixed(port)) { phase = Phase.DONE; return; }
            if (n > 1) {
                boolean internal = !overlap && (feed != null || producers.containsKey(port.candidates().get(0).stack().what()));
                if (internal && project(port)) return;
                if (!openToken(action.column)) return;
                var selection = new Slot(columns, n);
                action.slots.add(selection);
                if (internal && periodic() && at > 0 && r.outputs().size() == 1 &&
                        r.outputs().get(0).what().equals(order.get(at).key) && order.get(at).terms.size() == 1) {
                    pricing = selection;
                    return;
                }
            }
        }
        var c = port.candidates().get(choice++);
        var item = c.stack();
        if (c.configuration() || c.reusable() || c.remaining() != null || c.family() != null ||
                item.amount() <= 0 || item.amount() > Long.MAX_VALUE / port.multiplier()) {
            phase = Phase.DONE;
            return;
        }
        if (n > 1) {
            var selection = action.slots.get(action.slots.size() - 1);
            select(item, port.multiplier(), selection.column(choice - 1));
        } else input(item.what(), item.amount() * port.multiplier(), action.column);
        if (choice == n) { slot++; choice = 0; }
    }

    private boolean openToken(int consumer) {
        if (!reserve(672)) return false;
        token = new Material<>(null);
        token.index = order.size();
        order.add(token);
        choices.add(token);
        token.term(consumer, ONE.negate());
        return true;
    }

    private void select(CapturedRecipe.Amount<K> item, long multiplier, int column) {
        if (!reserve(176)) return;
        token.term(columns++, ONE);
        input(item.what(), item.amount() * multiplier, column);
    }

    // A direct lot supplies an entire slot. Keep its mixed-radix
    // position even when neighbouring slots still have to split.
    private boolean project(CapturedRecipe.Input<K> port) {
        if (feed == null) {
            feed = new CapturedFeedProjection<>(entries, producers, stock, external, port, budget);
            pendingFeed = 0;
        }
        if (!feed.step()) return true;
        var direct = feed.result();
        if (direct != null && pendingFeed < feed.internal().size()) {
            var k = feed.internal().get(pendingFeed++);
            if (materials.containsKey(k)) {
                // An ordinary demand for this key was seen first.
                overlap = true;
                feed.close();
                feed = null;
                return false;
            }
            if (reserve(96)) contracted.add(k);
            return true;
        }
        feed.close();
        feed = null;
        if (direct == null) return false;
        if (!reserve(512)) return true;
        var fixed = new Slot(-1, port.candidates().size());
        fixed.direct = direct;
        fixed.selected = direct.option();
        grants.add(new Pending<>(action, action.slots.size(), port, direct));
        action.slots.add(fixed);
        slot++;
        return true;
    }

    // Commit only after ordinary discovery. With an additional consumer
    // of an internal key the relaxed purchases might double-count a lot.
    // Restore the original marginals in that case, retaining their ranks.
    private void resolveGrant() {
        var grant = grants.element();
        var parent = grant.parent();
        if (overlap) {
            var port = grant.port();
            int n = port.candidates().size();
            if (choice == 0) {
                if (!openToken(parent.column)) return;
                parent.slots.set(grant.index(), new Slot(columns, n));
            }
            select(port.candidates().get(choice++).stack(), port.multiplier(), columns);
            if (choice < n) return;
            choice = 0;
        } else {
            var direct = grant.payment();
            input(direct.feed(), direct.cost(), parent.column);
        }
        grants.removeFirst();
        resolveGrants = !grants.isEmpty();
    }

    private boolean probeClosed() {
        // A pivot on a shared inventory row can touch d*(d-1)
        // ordered pairs of columns. A simple chain has no alternatives.
        // Compare this pressure with the cost of visiting the columns
        // once. The captured model can also resume its original search.
        if (compiler == null) return stockPairs >= columns;

        // For fixed recipes a sole target column fixes one rate. When
        // unstocked rows alone can determine the others, first try keeping
        // working stock intact. This row count is only a cost heuristic.
        // Failure (including failed physical replay) restores inequalities.
        return prepaid > 0 && order.size() - terminals - prepaid >= columns &&
                order.get(0).terms.size() == 1;
    }

    private boolean acceptsSurplus(Material<K> m) {
        return surplusRows && m.index > 0 && m.key != null && !m.raw && !m.perPush;
    }

    // The first price sweep can charge just one output per firing.
    // Prefer an unstocked transfer with a single consumer. A short row
    // has fewer alternative producers to pay and a small receipt loses
    // less to integer division. The price check still tests every route.
    private static long priceCost(Material<?> m, int column) {
        if (m.consumers != 1 || m.fundedRow || m.perPush) return Long.MAX_VALUE;
        return (long) m.terms.size() * m.terms.get(column).bitLength();
    }

    private void row() {
        if (at == order.size()) { phase = Phase.SOLVE; return; }
        var m = order.get(at);
        if (terms == null) {
            // In the second sparse trial, an intermediate stock is a free
            // boundary. Prefer using up prepaid transfers between two
            // columns, preserving buffers at branches. Neither choice is
            // a bound. Check all original inequalities before recovery.
            var held = m.raw || spendStock && acceptsSurplus(m) ? m.available(stock) : ZERO;
            boolean flexible = !m.raw && held.signum() > 0;
            boolean spend = m.raw || flexible && m.terms.size() == 2;
            var rhs = spend ? held.negate() : at == 0 ? amount : ZERO;
            if (!balance.begin(m.raw || flexible, rhs, acceptsSurplus(m),
                    flexible && !spend ? held : null)) {
                phase = Phase.DONE;
                return;
            }
            terms = m.terms.entrySet().iterator();
        }
        if (terms.hasNext()) {
            var t = terms.next();
            if (t.getValue().signum() > 0) {
                int j = t.getKey();
                int first = owner[j];
                if (first == 0 || first > 1 && preview && compiler != null && probeClosed() &&
                        priceCost(m, j) < priceCost(order.get(first - 1), j)) owner[j] = at + 1;
            }
            // An opening different from a single return lot often represents
            // prepaid intermediates. Solving the zero-change equations first
            // would manufacture all of them again. Let the stock inequalities
            // consume that credit, without imposing a fixed ending balance.
            if (!probeClosed() && at > 0 && t.getValue().signum() > 0 && !m.raw && !m.perPush && m.key != null &&
                    stock.containsKey(m.key)) {
                var held = m.available(stock);
                if (held.signum() > 0 && !held.equals(t.getValue())) { allowSurplus(); return; }
            }
            if (!balance.add(t.getKey(), t.getValue())) phase = Phase.DONE;
        } else {
            balance.end();
            terms = null;
            at++;
        }
    }

    private void allowSurplus() {
        boolean unspent = balance != null && balance.unspentStock();
        boolean retry = balance != null && compiler == null && probeClosed() &&
                (!spendStock || phase == Phase.SOLVE && balance.demandConflict());
        // A candidate bill failed to establish a necessary purchase.
        // When looking for a zero-cost basis in a repeating order,
        // avoid adding already satisfied rounding rows to the dictionary.
        if (price != null && periodic()) disputedBill = true;
        // When even the sparse stock solution failed ordinary pricing,
        // keep stock rows available for the joint purchase objective.
        unpricedStock = price != null && spendStock && balance != null && !balance.usedReserve();
        leftovers = null;
        if (balance != null) { balance.close(); balance = null; }
        if (price != null) {
            price.close();
            long bytes = 224L * (order.size() + columns);
            budget.release(bytes);
            memory -= bytes;
        }
        price = null;
        gaps.clear();
        point = null;
        terms = null;
        at = 0;
        if (retry) {
            // Ownership depends only on the unchanged column order. Use
            // the same sparse solver before introducing purchase variables.
            balance = new CountBalance(columns, budget);
            // First try covering the demands. A conflict propagated from
            // that choice can retry in original order on the same ledger.
            // Only the first stock pass can mark a demand conflict.
            if (!spendStock) balance.preferFloors(unspent);
            spendStock = surplusRows = true;
            phase = Phase.ROW;
            return;
        }
        owner = null;
        if (columns > Integer.MAX_VALUE - purchases) { phase = Phase.DONE; return; }
        // At this point discovery is complete. A reverse stock proposal needs
        // concrete physical columns, not unbound capture slots or purchases.
        tryPaired = compiler != null && purchaseDomain == null &&
                coupled && alternatives && !probeClosed();
        if (trimWitness) {
            startDescent();
        } else if (coupled) {
            closure = new CountStockReachability<>(order, columns, stock, budget);
            phase = Phase.REACHABLE;
        } else if (compiler != null && purchaseDomain == null && backEdge &&
                purchases > 0 && alternatives && returned == null) {
            // Single-output conversions can hide an opening payment even
            // when no individual recipe returns one of its own inputs.
            folding = new CountStockFolding<>(order, columns, stock, budget);
            phase = Phase.FOLD;
        } else startStock();
    }

    private void rebuildStock() {
        resetPoint();
        gaps.clear();
        point = null;
        if (tableau != null) tableau.close();
        funded.clear();
        startStock();
    }

    private void startStock() {
        at = 0;
        terms = null;
        tableau = new CountDualTableau(columns + purchases, budget);
        if (disputedBill) tableau.periodStock(amount);
        if (compiler != null && purchases > 0) tableau.observePricedFill();
        if (compiler != null && purchaseDomain == null && projection == null && !repairTried)
            tableau.observeRepair();
        if (periodic() && !resumedTableau) tableau.observePeriod();
        nextPurchase = columns;
        commonInput = -1;
        phase = Phase.STOCK;
        if (returns == null && returned != null && folding != null && !relaxingStock() && budget.tryReserve(640)) {
            memory += 640;
            returns = new CountReturnCurve<>(order, returned, stock, columns, budget);
            phase = Phase.RETURNS;
        }
    }

    private void stockRow() {
        if (at == order.size()) {
            if (!coupled && folding != null && !folding.opening(tableau, amount)) {
                if (folding.failed()) phase = Phase.DONE;
                return;
            }
            if (choices.isEmpty() && !restarted)
                tableau.preferWidth(incumbent == null && !relaxingStock());
            if (split && join) tableau.observeExchange(relaxingStock());
            phase = Phase.SIMPLEX;
            return;
        }
        var m = order.get(at);
        if (terms == null) {
            split |= m.source >= 0 && m.drain == -2;
            join |= m.drain >= 0 && m.source == -2;
        }
        // A per-push configuration has no constant marginal consumption.
        // Relax its row, never include a per-firing cost in a lower bound.
        // For dense stock only, price the sparse outer problem first.
        // This drops inequalities, so a fixed purchase is still a lower
        // bound. Even an integral point must go through the full exchange
        // and the original material and physical checks before use.
        if (m.perPush || m.projected || defer(m)) { at++; return; }
        if (terms == null) {
            var rhs = at == 0 ? amount.negate() : m.key == null ? ZERO : m.available(stock);
            if (at > 0 && m.key != null && !m.raw && folding != null) {
                m.finalReserve = rhs.signum() > 0 ? folding.finalReserve(m, rhs) : ZERO;
                // After reaching a necessary stock level, either there is
                // a last loss (leaving at least its refund), or that stock
                // remains. Do not lift gross bounds through a folded row.
                if (m.leastRefund != null && m.leastRefund.signum() > 0)
                    m.finalReserve = m.finalReserve.max((m.physicalReturns() ?
                            rhs.max(m.requiredPeak) : rhs).min(m.leastRefund));
                if (m.retainLot && rhs.signum() > 0) {
                    long opening = compiler.producers(m.key).get(0).inputs().get(m.key);
                    m.finalReserve = m.finalReserve.max(rhs.min(valueOf(opening)));
                }
                rhs = rhs.subtract(m.finalReserve);
            }
            if (!tableau.begin(rhs)) { phase = Phase.DONE; return; }
            m.surplus = tableau.stockVariable();
            if (rhs.signum() > 0 && !m.raw) funded.add(m);
            m.purchase = -1;
            if (m.raw && purchases > 0) {
                m.purchase = nextPurchase++;
                if (!tableau.purchase(m.purchase, m.purchaseFloor)) { phase = Phase.DONE; return; }
            }
            terms = m.support.entrySet().iterator();
        }
        if (terms.hasNext()) {
            var t = terms.next();
            if (returns != null && returns.omitted(t.getKey())) return;
            if (m.purchase >= 0 && commonInput != -2 && t.getValue().signum() != 0) {
                if (t.getValue().signum() < 0 && commonInput == -1) commonInput = t.getKey();
                else if (t.getValue().signum() > 0 || commonInput != t.getKey()) commonInput = -2;
            }
            if (!tableau.term(t.getKey(), t.getValue())) phase = Phase.DONE;
            m.largestReturn = m.largestReturn.max(t.getValue());
        } else {
            m.stockUnit = tableau.stockUnit();
            tableau.end();
            terms = null;
            at++;
        }
    }

    private BigInteger count(int id) { return point[id] == null ? ZERO : point[id]; }

    // A surplus selection can be cancelled before execution. Mark every
    // column that could be refunded, even if this pairing would keep it.
    // A reduced stock with no refundable debit still needs a trap check.
    // In that case separate cuts before expanding and checking all lots.
    private void checkSurplus() {
        // A last receipt can also be unavoidable when opening stock is
        // zero. Check the support before lifting a potentially long word.
        if (returns != null && returns.mayBeTrapped()) { separate(); return; }
        if (funded.isEmpty()) { unpack(); return; }
        if (terms != null) {
            boolean collecting = at <= choices.size();
            if (terms.hasNext()) {
                var t = terms.next();
                if (collecting) {
                    if (t.getValue().signum() > 0) refundable.set(t.getKey());
                } else if (t.getValue().signum() < 0 && refundable.get(t.getKey())) {
                    terms = null;
                }
            } else {
                terms = null;
                if (!collecting) {
                    deferred = false;
                    separate();
                }
            }
            return;
        }
        if (at == 0 && refundable != null) refundable.clear();
        if (at < choices.size()) {
            var choice = choices.get(at++);
            if (tableau.count(choice.surplus).signum() > 0) {
                deferred = true;
                if (refundable == null) {
                    long bytes = 96 + (columns + 7L) / 8;
                    if (!budget.tryReserve(bytes)) { unpack(); return; }
                    memory += bytes;
                    refundable = new BitSet(columns);
                }
                terms = choice.terms.entrySet().iterator();
            }
        } else if (at - choices.size() < funded.size()) {
            var m = funded.get(at++ - choices.size());
            if (m.available(stock).compareTo(m.ending(tableau)) > 0) {
                if (deferred) terms = m.terms.entrySet().iterator();
                else separate();
            }
        } else unpack();
    }

    private void separate() {
        trap = new CountStockTrap(columns, budget);
        at = 0;
        phase = Phase.TRAP;
    }

    private void beginRepair() {
        repairTried = true;
        long bytes = CountStockRepair.bytes(order.size(), columns);
        if (!budget.tryReserve(bytes)) return;
        memory += bytes;
        unpack();
        repair = new CountStockRepair<>(materials, order.size(), point, j -> actions.get(j).recipe,
                this::fractionalColumn, this::wideCorrection);
    }

    private boolean fractionalColumn(int i) {
        return tableau.fractional(folding == null ? i : folding.column(i));
    }

    private void wideCorrection(int bits) {
        // A repair multiplies a firing count by a physical amount, or
        // divides by a lot. Only the count or balance can be wide.
        long words = (bits + 63L) >>> 6;
        budget.charge(words - 2);
        if (words > 4 && reserve(8 * words)) bindingMemory += 8 * words;
    }

    private void resumeSeparation() {
        releaseRepair();
        resetPoint();
        gaps.clear();
        point = null;
        phase = Phase.SIMPLEX;
    }

    private void releaseRepair() {
        long bytes = CountStockRepair.bytes(order.size(), columns);
        budget.release(bytes);
        memory -= bytes;
        repair = null;
    }

    private void unpack() {
        point = new BigInteger[columns];
        at = 0;
        phase = Phase.POINT;
    }

    // The stock relaxation allows unused slot selections. Such a column
    // consumes at most one ingredient and has no other output. Cancel
    // excess selections before computing any bill, even on an unused
    // alternative. The original equalities are checked below.
    private void trimChoices() {
        if (at == choices.size()) { at = 0; phase = Phase.CHECK; return; }
        var m = choices.get(at);
        if (terms == null) {
            value = scale == null ? tableau.count(m.surplus) : scale.count(m.periodSurplus);
            if (value.signum() == 0) { at++; return; }
            terms = m.terms.entrySet().iterator();
        }
        if (!terms.hasNext()) { phase = Phase.DONE; return; }
        var entry = terms.next();
        if (entry.getValue().signum() <= 0) return;
        int j = entry.getKey();
        var n = value.min(count(j));
        point[j] = count(j).subtract(n);
        value = value.subtract(n);
        if (value.signum() == 0) { terms = null; at++; }
    }

    private void check() {
        if (at == order.size()) {
            if (repair != null && !repair.repaired) phase = Phase.ROUND;
            else if (stockReduced && deferred) separate();
            else finishCheck();
            return;
        }
        var m = order.get(at);
        if (terms == null) {
            value = at == 0 ? amount.negate() : ZERO;
            bulkOutput = false;
            activeSources = 0;
            terms = m.terms.entrySet().iterator();
        }
        if (terms.hasNext()) {
            var t = terms.next();
            var change = t.getValue().multiply(count(t.getKey()));
            // Every raw proof sees the same integer point. Classify the
            // active suppliers once while validating the original rows.
            if (t.getValue().signum() > 0) {
                if (change.signum() > 0) activeSources++;
                if (!t.getValue().equals(ONE)) bulkOutput = true;
            }
            if (balance != null && m.paysRefund && !m.perPush && !m.raw && change.signum() < 0) {
                long bytes = 192L + (change.bitLength() >>> 3);
                if (!reserve(bytes)) return;
                lossBytes += bytes;
                if (paidLoss == null) paidLoss = new TreeMap<>((a, b) -> { budget.check(); return a.compareTo(b); });
                paidLoss.merge(m.refund(t.getKey()), change.negate(), BigInteger::add);
            }
            value = value.add(change);
            return;
        }
        m.competingLots = bulkOutput && activeSources > 1;
        if (leftovers != null && (balance != null || needsCertificate) && at > 0 &&
                !m.raw && !m.perPush && m.key != null && restored == null) {
            if (value.add(PlanningInventory.exactAmount(stock, m.key)).signum() > 0) leftovers.set(at);
        }
        if (repair != null && !repair.repaired) {
            repair.seed(m, at == 0 ? value : value.add(m.available(stock)));
            terms = null;
            at++;
        } else if (paidLoss != null) {
            // Undo all net debits by increasing refund. To end with
            // less than h after a debit returning h, the smaller refunds
            // together must explain the difference. An exact net point
            // violating this necessary condition still permits surplus.
            if (restored == null) restored = value.add(m.available(stock));
            var entry = paidLoss.pollFirstEntry();
            boolean shortfall = restored.compareTo(entry.getKey()) < 0;
            if (shortfall || paidLoss.isEmpty()) {
                paidLoss = null;
                restored = null;
                budget.release(lossBytes);
                memory -= lossBytes;
                lossBytes = 0;
                if (shortfall) allowSurplus();
            } else restored = restored.add(entry.getValue());
        } else {
            if (m.raw) {
                var gap = value.negate().subtract(m.available(stock));
                if (scale != null || exchanged) {
                    if (!gaps.getOrDefault(m.key, ZERO).equals(gap.max(ZERO))) phase = Phase.DONE;
                } else if (gap.signum() > 0) {
                    if (tableau != null && commonInput >= 0 &&
                            (m.purchase < 0 || gap.compareTo(tableau.count(m.purchase)) > 0)) commonInput = -2;
                    gaps.put(m.key, gap);
                    if (unpaid != null) unpaid = unpaid.subtract(gap);
                }
            } else if (inventoryPoint) {
                if (value.signum() < 0) { discardInventoryPoint(); return; }
            } else if (balance != null && acceptsSurplus(m)) {
                // Check the original equation with actual available
                // stock, even if the projected row looked redundant.
                if (value.signum() < 0 && value.add(m.available(stock)).signum() < 0) {
                    allowSurplus();
                    return;
                }
            } else if ((tableau != null || scale != null || exchanged || descent != null ||
                    links != null || unpaid != null) && m.key != null) {
                if (value.signum() < 0) {
                    var left = value.add(m.available(stock));
                    if (at == 0 || left.signum() < 0) phase = Phase.DONE;
                    else if (!m.perPush) stockReduced = true;
                }
            } else if (value.signum() != 0) phase = Phase.DONE;
            terms = null;
            at++;
        }
    }

    private void trapRow() {
        var m = order.get(at);
        boolean conditional = returns != null && returns.mayBeTrapped();
        if (terms == null) {
            if (at == 0 || m.raw || m.perPush || m.projected || m.surplus < 0) {
                at++;
                return;
            }
            value = m.key == null ? ZERO : m.ending(tableau);
            boolean reduced = m.key != null && m.available(stock).compareTo(value) > 0;
            if (!reduced && value.compareTo(m.largestReturn) >= 0 &&
                    (!conditional || value.compareTo(m.mostRefund) >= 0)) { at++; return; }
            if (!trap.begin(m.key == null ? -1 : m.surplus, reduced, value.signum() == 0)) {
                phase = Phase.DONE;
                return;
            }
            terms = m.support.entrySet().iterator();
        }
        if (terms.hasNext()) {
            var e = terms.next();
            int id = e.getKey();
            boolean receipt = conditional && m.physicalReturns() && m.refund(id).compareTo(value) > 0;
            if (e.getValue().signum() < 0) {
                boolean active = !conditional || tableau.count(id).signum() > 0;
                if (!trap.debit(id, active, receipt)) phase = Phase.DONE;
            } else if (receipt || e.getValue().compareTo(value) > 0) {
                if (!trap.arc(id, 1)) phase = Phase.DONE;
            }
        } else {
            terms = null;
            at++;
        }
    }

    private void finishCheck() {
        if (unpaid != null) {
            // The actual gap from the integer recipe counts must meet the
            // lower bound, independently of any payment columns proposed.
            if (unpaid.signum() != 0) { phase = Phase.DONE; return; }
            budget.note("terminal_cost", "tight");
            startRecovery();
            return;
        }
        if (repair != null) {
            if (gaps.isEmpty()) startRecovery();
            else phase = Phase.DONE;
        } else if (inventoryPoint && !gaps.isEmpty() && !preview) {
            discardInventoryPoint();
        } else if (needsCertificate || inventoryPoint && !gaps.isEmpty()) {
            if (links != null && !preview && !gaps.isEmpty()) { phase = Phase.DONE; return; }
            debts = gaps.entrySet().iterator();
            phase = Phase.CERTIFY;
        } else if (scale != null || exchanged || gaps.isEmpty() || purchaseDomain != null) startRecovery();
        else if (tableau != null) {
            // If every priced input depends monotonically on the
            // same firing count, reducing any one positive purchase
            // would also reduce the sum at the minimizing point.
            if (preview && commonInput >= 0) startRecovery();
            else if (purchases > 0) { debts = gaps.entrySet().iterator(); phase = Phase.MINIMUM; }
            else phase = Phase.DONE;
        } else if (!preview) allowSurplus();
        else if (reserve(224L * (order.size() + columns))) { price = new Price(); phase = Phase.PRICE; }
    }

    private void startRecovery() {
        if (scale != null) scale.close();
        else if (tableau != null && !pricingExchange) {
            if (repair != null) {
                releaseRepair();
                rounded = true;
            }
            budget.note("stock_balance", (rounded ? "rounded; " : "") + "pivots=" + tableau.pivots() +
                    "; cuts=" + tableau.cuts() + "; traps=" + cuts + "; private=" + (projection == null ? 0 : projection.size()));
            tableau.close();
            tableau = null;
        }
        if (balance != null) { closedTrial = probeClosed(); balance.close(); balance = null; }
        // The pricing trial can be rejected by physical recovery. Remember
        // which routes it already combined for the next exchange objective.
        if (pricingExchange && pricingSupport == null) {
            long bytes = 112L + (columns + 7L) / 8;
            if (budget.tryReserve(bytes)) {
                pricingSupport = new BitSet(columns);
                memory += bytes;
            }
        }
        generation++;
        at = 0;
        phase = Phase.RECOVER;
    }

    // Marginals of different slots are paired by splitting only at their
    // cumulative count boundaries. All proposed bindings still cross the
    // original domain resolver, inventory check and execution verifier.
    private void recover() {
        if (action == null) {
            if (at == (descent == null ? actions.size() : descent.active())) {
                success = !active.isEmpty() || !variants.isEmpty();
                phase = Phase.DONE;
                budget.note("flow_balance", "columns=" + columns + "; materials=" + order.size() +
                        "; credits=" + gaps.size());
                return;
            }
            // The inverse problem starts at the final inventory. Break
            // its ties in reverse first-use order of the original witness.
            var a = actions.get(descent == null ? at : descent.column(at));
            at++;
            value = count(a.column);
            if (pricingExchange && pricingSupport != null) pricingSupport.set(a.column, value.signum() > 0);
            if (value.signum() == 0) return;
            if (scale == null && !exchanged && descent == null && projection != null) {
                var quota = projection.quota(a.column);
                if (quota != null) {
                    if (!reserve(288)) return;
                    bindingMemory += 288;
                    if (compiler != null) quotas.put(a.recipe.id(), quota);
                    else projected.put(a.entry, quota);
                }
            }
            if (compiler != null) {
                active.add(a.recipe);
                counts.put(a.recipe.id(), value);
                return;
            }
            action = a;
            copies = value;
            rank = ZERO;
            slot = 0;
        } else if (slot >= 0 && slot < action.slots.size()) {
            var s = action.slots.get(slot);
            if (s.direct != null) {
                if (value.equals(count(action.column))) {
                    var grant = s.direct;
                    variants.add(new CapturedFlowAllocation.Variant(grant.entry(), ZERO, value.multiply(valueOf(grant.runs()))));
                }
                rank = rank.multiply(valueOf(s.choices)).add(valueOf(s.selected));
                slot++;
                return;
            }
            if (generation != s.generation) {
                s.selected = 0;
                s.generation = generation;
                s.available = null;
            }
            if (s.selected == s.choices) { phase = Phase.DONE; return; }
            // Retain the complete marginal for later rematching, even
            // when several bindings share this selection.
            if (s.available == null) s.available = count(s.column(s.selected));
            if (s.available.signum() == 0) { s.selected++; s.available = null; return; }
            copies = copies.min(s.available);
            rank = rank.multiply(valueOf(s.choices)).add(valueOf(s.selected));
            slot++;
        } else if (slot == action.slots.size()) {
            int bytes = 192 + (rank.bitLength() >>> 3);
            if (!reserve(bytes)) return;
            bindingMemory += bytes;
            variants.add(new CapturedFlowAllocation.Variant(action.entry, rank, copies));
            value = value.subtract(copies);
            if (value.signum() == 0) action = null;
            else slot = -1;
        } else {
            var s = action.slots.get(-slot - 1);
            if (s.direct == null) s.available = s.available.subtract(copies);
            slot--;
            if (-slot > action.slots.size()) { slot = 0; rank = ZERO; copies = value; }
        }
    }

    /**
     * Independent dual check for each proposed raw debt. Assign a column's
     * entire input value to at most one net output. Other net outputs in
     * that column must therefore keep price zero. Increasing a price is
     * legal only up to the least amount already paid by every producer.
     * This keeps all prices feasible during the monotone sweeps, including
     * cycles. The virtual producer of each slot pays for the chosen item,
     * so the bound applies to every physical binding of the slot.
     *
     * A strict shortfall at (credit - 1) proves the credit necessary even
     * with every other terminal free. The program still has to attain it.
     */
    private final class Price {
        private static final BigInteger UNIT = ONE.shiftLeft(128);
        private final Iterator<Map.Entry<K, BigInteger>> bills = gaps.entrySet().iterator();
        private final BigInteger[] prices = new BigInteger[order.size()];
        private final BigInteger[] paid = new BigInteger[columns];
        // Timestamp the touched entries: charging one debt must not
        // clear a table proportional to the entire order on each sweep.
        private final int[] issued = new int[order.size()], credited = new int[columns];
        private int epoch, updates;
        private CountCreditProof<K> proof;
        private K raw;
        private BigInteger floor, ceiling, shortfall, increase;
        // Revisit only outputs that received more purchasing power.
        private final BitSet dirty = new BitSet();

        void close() {
            if (proof != null) proof.close();
            proof = null;
        }

        void advance() {
            if (proof != null) {
                if (!proof.done()) proof.advance();
                if (proof.done()) {
                    boolean paid = proof.proved();
                    close();
                    if (paid) raw = null;
                    else allowSurplus();
                }
                return;
            }
            if (raw == null) {
                if (!bills.hasNext()) { startRecovery(); return; }
                var bill = bills.next();
                raw = bill.getKey();
                floor = bill.getValue().subtract(ONE).multiply(UNIT);
                ceiling = bill.getValue().add(PlanningInventory.exactAmount(stock, raw)).multiply(UNIT);
                shortfall = ZERO;
                epoch++;
                updates = 0;
                dirty.clear();
                at = materials.get(raw).index;
                return;
            }
            if (at < 0) {
                if (shortfall.compareTo(floor) > 0) { raw = null; return; }
                // Feedback can keep increasing a price by a tiny
                // amount per turn. After a full sweep's worth of
                // increases, switch to the simultaneous certificate
                // or restore the complete stock inequalities.
                at = updates >= order.size() ? -1 : dirty.length() - 1;
                if (at < 0) {
                    if (probeClosed()) {
                        var m = materials.get(raw);
                        proof = leftovers == null
                                ? new CountCreditProof<>(order, m.index, stock, amount, gaps.get(raw), point, budget)
                                : priceWithStock(m);
                    } else allowSurplus();
                    return;
                }
                dirty.clear(at);
            }
            var m = order.get(at);
            if (m.perPush) { at = -1; return; }
            if (terms == null) {
                value = m.raw ? UNIT : null;
                terms = m.terms.entrySet().iterator();
            }
            if (increase != null) {
                if (terms.hasNext()) {
                    var t = terms.next();
                    if (t.getValue().signum() < 0) {
                        int id = t.getKey();
                        var increment = t.getValue().negate().multiply(increase);
                        paid[id] = credited[id] == epoch ? paid[id].add(increment) : increment;
                        credited[id] = epoch;
                        if (owner[id] > 0) dirty.set(owner[id] - 1);
                    }
                } else { increase = null; terms = null; at = -1; }
                return;
            }
            if (terms.hasNext()) {
                var t = terms.next();
                if (t.getValue().signum() > 0) {
                    int id = t.getKey();
                    if (owner[id] != at + 1 || m.raw) { terms = null; at = -1; return; }
                    if (credited[id] != epoch) { terms = null; at = -1; return; }
                    value = (value == null ? ceiling : value).min(paid[id].divide(t.getValue()));
                }
                return;
            }
            var previous = issued[at] == epoch ? prices[at] : ZERO;
            if (value == null || value.compareTo(previous) <= 0) { terms = null; at = -1; return; }
            updates++;
            increase = value.subtract(previous);
            issued[at] = epoch;
            prices[at] = value;
            if (m.key != null) {
                var net = (at == 0 ? amount : ZERO).subtract(m.available(stock));
                shortfall = shortfall.add(net.multiply(increase));
            }
            terms = m.terms.entrySet().iterator();
        }
    }

    private void closeStock() {
        if (certificate != null) { certificate.close(); certificate = null; }
        if (scale != null) { scale.close(); scale = null; }
        if (exchange != null) { exchange.close(); exchange = null; }
        if (seedFloor != null) { seedFloor.close(); seedFloor = null; }
        if (closure != null) { closure.close(); closure = null; }
        if (returns != null) { returns.close(); returns = null; }
        if (folding != null) { folding.close(); folding = null; }
        if (trap != null) { trap.close(); trap = null; }
        if (tableau != null) { tableau.close(); tableau = null; }
    }

    @Override public void close() {
        closeStock();
        if (links != null) links.close();
        if (projection != null) { projection.close(); projection = null; }
        if (inventory != null) inventory.close();
        if (terminal != null) terminal.close();
        if (descent != null) descent.close();
        if (price != null) price.close();
        if (feed != null) feed.close();
        if (balance != null) balance.close();
        balance = null;
        previous = null;
        budget.release(memory);
        memory = 0;
    }
}
