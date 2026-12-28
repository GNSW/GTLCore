// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import org.cgse.core.CountPackingSchedule.Projection;

/** Bounded-variable LP prices followed by retained, exact Boolean core enumeration.
 * Fixings outside each core are proposals only. Closing a core proves nothing globally. */
final class CountPackingCore implements CountContinuation {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    enum Phase { ENUMERATION, CONFLICT_REPAIR, DISTANCE_REPAIR, RESUMED_ENUMERATION }
    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final CountPackingStructure structure;
    private final boolean ownsStructure;
    private final long maximumWork, normalWork;
    private Phase phase = Phase.ENUMERATION;
    private final long learningLimit;
    private final int[] columns;
    private final long[][] matrix;
    private final long[] rhs, profit;
    private final long target;
    private final Relaxation lp;
    private long memory, work, until, nodes, relaxationSteps;
    private int[] ranked, free;
    private boolean[] seed;
    private int coreSize, fractional, compiledSize;
    private long[][] coreCoefficients;
    private long[] coreBounds;
    private long corePreferred;
    private boolean scouting, flexibleScout, flexiblePending, asymmetricScout, rotateAsymmetric;
    private long asymmetricStart, asymmetricWork, pressureLimit;
    private long scoutLimit, scoutAt, flexibleLimit, flexibleAt, flexibleAllowance;
    private long roundingStart, failedRoundingWork, stepStart = -1;
    private boolean scoutAttempted, wideScoutAttempted, wideScout;
    private boolean lpScout, pairingPending;
    private enum Price { NONE, INITIAL, FOLLOW_UP }
    private Price pending = Price.NONE;
    private CountPackingCenter center;
    private long priceLimit;
    private CountPackingSchedule.Ranked rankedWindow;
    private boolean expandedScout, expandedAttempted, deferredRounding;
    private Projection projection = Projection.NONE;
    private static final long ENUMERATION_LIMIT = 12_582_912;
    private static final long WIDE_WORK = 3_145_728;
    private static final long EXPANSION_MINIMUM = 2_097_152;
    private int expandedStage;
    private long expandedStart, expandedServiceAfter;
    private Frontier lpFace;
    private long lpAllowance;
    private long wideScoutAt, wideScoutStart, wideScoutWork, repairLimit;
    private Frontier scoutBase, enumerationBase;
    private record Frontier(CountPackingNeighborhood search, int[] free, int size, int compiledSize,
                            long[][] coefficients, long[] bounds, long preferred) {}
    private CountPackingNeighborhood search;
    private long forcedValues;
    private boolean complete, paused;
    private BigInteger[] counts;
    private CountLpLearning.Cut explanation;
    private long[] aggregate;
    private long aggregateBound;

    static CountPackingCore create(CountModelViews.View view, CountModelViews.Domains domains,
                                   PlanningBudget budget, long quantum) {
        var structure = CountPackingStructure.create(view, domains, budget);
        if (structure == null) return null;
        try {
            // This standalone entry has no portfolio to take the priced continuation.
            if (structure.span != null) return null;
            var result = create(structure, budget, quantum, true, null);
            if (result != null) structure = null;
            return result;
        } finally { if (structure != null) structure.close(); }
    }

    static CountPackingCore create(CountPackingStructure structure, PlanningBudget budget, long quantum) {
        return create(structure, budget, quantum, false, null);
    }

    static CountPackingCore create(CountPackingStructure structure, PlanningBudget budget, long quantum,
                                   boolean ownsStructure, CountPackingAdmission offer) {
        var cost = CountPackingAdmission.warm(structure);
        long available = budget.remainingWork(), normal = Math.min(ENUMERATION_LIMIT, available / 3);
        var admission = offer == null ? new CountPackingAdmission() : offer;
        if (!admission.ready(cost, available, normal, offer != null)) return null;
        long bytes = cost.bytes();
        if (!admission.reserve(budget, bytes, 0)) return null;
        long started = budget.threadSearchTicks();
        try {
            var result = new CountPackingCore(structure, budget, quantum, bytes, ownsStructure, available, normal);
            result.work = result.charges.addSearch(budget, started);
            bytes = 0;
            return result;
        } finally { budget.release(bytes); }
    }

    private CountPackingCore(CountPackingStructure structure, PlanningBudget budget, long quantum, long memory, boolean ownsStructure,
                             long available, long normal) {
        this.structure = structure; this.ownsStructure = ownsStructure;
        rows = structure.rows; lower = structure.lower; upper = structure.upper;
        columns = structure.columns; matrix = structure.matrix; rhs = structure.rhs;
        profit = structure.profit; target = structure.target;
        this.budget = budget; this.memory = memory;
        // Capture every ceiling once. Phase changes and worker handoffs consume
        // the same request budget and cannot replenish these local allowances.
        normalWork = normal;
        learningLimit = normalWork + Math.min(2_097_152, available / 16);
        maximumWork = normalWork + Math.min(8_388_608, available / 4);
        until = quantum;
        lp = new Relaxation(matrix, rhs, profit, budget);
    }

    @Override public boolean step() {
        if (complete || paused) return true;
        budget.checkpoint();
        if (work >= maximumWork) return finish("local_limit");
        if (work >= until) { paused = true; return true; }
        long before = budget.threadSearchTicks();
        stepStart = before;
        try {
            if (scouting && work >= scoutLimit && !nextCenter()) {
                boolean expand = !wideScout && !expandedScout;
                endScout();
                if (expand) beginExpandedScout();
            }
            // Other retained arms spend the same request account. Once this
            // enumeration has had half its fixed opportunity, do not wait for
            // its entire local ceiling if that would leave less than the
            // originally sized repair opportunity in the request. This moves
            // a phase boundary only. A live price pass can share this
            // interval but must still yield to external pressure.
            if (phase == Phase.ENUMERATION && (work >= Math.max(normalWork, priceLimit) ||
                    work >= normalWork / 2 && repairPressureDue())) {
                flexiblePending = false;
                // The request can shrink while an optional scout is live.
                // Restore the original face before constructing its PB repair.
                if (scouting) endScout();
                if (ranked == null || search == null) return finish("local_limit");
                // PB is a complementary search. Keep the paid DFS stack and
                // suffix index so an inconclusive repair need not start over.
                enumerationBase = parkSearch();
                phase = Phase.CONFLICT_REPAIR;
                // Early pressure must not turn the unused enumeration grant
                // into extra PB work. Choose this deadline once on entry.
                repairLimit = Math.min(learningLimit, work + learningLimit - normalWork);
                beginCore();
                // Give PB its initial sample before the larger exchange.
                wideScoutAt = work + Math.min(262144, (repairLimit - work) / 4);
            }
            // The scout uses the same total allowance, but its work must not
            // expire the saved PB frontier's own learning window.
            if (phase == Phase.CONFLICT_REPAIR && !scouting && work - wideScoutWork >= repairLimit) {
                if (enumerationBase != null) resumeEnumeration();
                else { phase = Phase.DISTANCE_REPAIR; beginCore(); }
            }
            if (!lp.done) {
                if (++relaxationSteps > 8192 || !lp.step()) return finish("numeric_declined");
                return false;
            }
            if (ranked == null && !prepare()) return finish("point_declined");
            if (structure.span != null) return finish("priced_box");
            if (center != null && search == null) return advanceCenter();
            if (search == null) beginCore();
            if (pending != Price.NONE && expandedAttempted && !scouting && !flexiblePending &&
                    startPricing()) return false;
            if (flexiblePending && phase == Phase.ENUMERATION && work >= flexibleAt) beginDeferredScout();
            if (!scoutAttempted && phase == Phase.ENUMERATION && work >= scoutAt && normalWork - work >= 262144)
                beginScout();
            if (!wideScoutAttempted && phase == Phase.CONFLICT_REPAIR && work >= wideScoutAt && maximumWork - work >= 524288)
                beginWideScout();
            // Try a complementary partition only after the paid PB and
            // LP opportunities. The original enumeration is parked as
            // before. No allowance, counter or proof scope is renewed.
            if (pairingPending && phase == Phase.RESUMED_ENUMERATION && !scouting)
                beginWideScout();

            // Whole-core propagation and the DFS stack survive each handoff.
            // Closing this core never exports its outside fixings as facts.
            nodes++;
            if (!search.step()) return false;
            if (search.feasible()) {
                long assignment = search.assignment();
                var candidate = lower.clone();
                for (int i = 0; i < columns.length; i++) candidate[columns[i]] = seed[i] ? BigInteger.ONE : BigInteger.ZERO;
                for (int i = 0; i < free.length; i++)
                    candidate[columns[free[i]]] = (assignment & (1L << i)) != 0 ? BigInteger.ONE : BigInteger.ZERO;
                if (structure.accepts(candidate)) { counts = candidate; return finish("verified_candidate"); }
                return finish("candidate_rejected");
            }
            if (scouting) {
                if (nextCenter()) return false;
                rememberLpScout();
                if (expandedScout) {
                    if (projection == Projection.ROUNDING && expandedStage < 2 && measuredWork() < scoutLimit) {
                        expandedStage++;
                        coreSize = 40; compiledSize = 0;
                        beginCore();
                    } else endScout();
                } else if (!scheduleFlexibleScout() && !beginAsymmetricScout()) {
                    boolean expand = !wideScout;
                    endScout();
                    if (expand) beginExpandedScout();
                }
                return false;
            }
            if (enumerationBase != null) {
                // A declined PB workspace is not a closed face. Resume the
                // original search; only a scoped proof can retire it early.
                if (!search.provedInfeasible()) { resumeEnumeration(); return false; }
                forcedValues += enumerationBase.search().forcedValues();
                enumerationBase.search().close(); enumerationBase = null;
            }
            if (coreSize >= Math.min(64, columns.length)) return finish("cores_closed");
            // Exact enumeration has already closed a core. It can expand
            // its own domain. Save extra reorderings for a stalled frontier.
            if (projection != Projection.UNIFORM && pending == Price.INITIAL) pending = Price.NONE;
            coreSize = Math.min(Math.min(64, columns.length), coreSize + 8);
            beginCore();
            return false;
        } finally { work += charges.addSearch(budget, before); stepStart = -1; }
    }

    private boolean repairPressureDue() {
        if (budget.remainingWork() > maximumWork - normalWork) return false;
        if (asymmetricWork == 0) return true;
        // Give the retained enumeration its displaced service before the
        // pressure-triggered PB handoff. Capture one owned-work deadline:
        // another arm's large batch cannot consume this opportunity, and a
        // repeated observation cannot renew it. The original normal/global
        // ceilings still apply, so this moves a boundary, not either cap.
        if (pressureLimit == 0) pressureLimit = Math.min(normalWork, work + asymmetricWork);
        return work >= pressureLimit;
    }

    private Frontier parkSearch() {
        var parked = new Frontier(search, free, coreSize, compiledSize, coreCoefficients, coreBounds, corePreferred);
        search = null;
        return parked;
    }

    private void restoreSearch(Frontier parked) {
        search = parked.search(); free = parked.free(); coreSize = parked.size(); compiledSize = parked.compiledSize();
        coreCoefficients = parked.coefficients(); coreBounds = parked.bounds(); corePreferred = parked.preferred();
    }

    private void resumeEnumeration() {
        if (search != null) {
            enumerationBase.search().reuse(search);
            forcedValues += search.forcedValues(); search.close();
        }
        restoreSearch(enumerationBase); enumerationBase = null;
        phase = Phase.RESUMED_ENUMERATION;
        budget.note("count_packing_core", "resume_enumeration; free=" + coreSize + "; work=" + work);
        beginLpScout();
    }

    private boolean prepare() {
        int n = columns.length;
        seed = new boolean[n];
        var ordering = new ArrayList<Integer>();
        for (int i = 0; i < n; i++) {
            budget.check(); double x = lp.point[i];
            if (!Double.isFinite(x) || x < -1e-6 || x > 1 + 1e-6 || !Double.isFinite(lp.cost[i])) return false;
            seed[i] = x >= 0.5;
            if (x > 1e-6 && x < 1 - 1e-6) fractional++;
            ordering.add(i);
        }
        // Fractional coordinates have zero reduced cost. Remaining coordinates
        // are released by price, not by their arbitrary original recipe index.
        ordering.sort((a, b) -> {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            double first = lp.point[a] > 1e-6 && lp.point[a] < 1 - 1e-6 ? -1 : Math.abs(lp.cost[a]);
            double second = lp.point[b] > 1e-6 && lp.point[b] < 1 - 1e-6 ? -1 : Math.abs(lp.cost[b]);
            int compared = Double.compare(first, second);
            return compared != 0 ? compared : Integer.compare(structure.ranks[a], structure.ranks[b]);
        });
        ranked = ordering.stream().mapToInt(Integer::intValue).toArray();
        // The normalized LP is reusable on integer boxes, the bit-set
        // enumeration and its rounding heuristics require literal bits.
        if (structure.span != null) return true;
        coreSize = Math.min(n, Math.max(16, fractional + 8));
        double[] prices = new double[matrix.length];
        for (int r = 0; r < prices.length; r++) prices[r] = lp.price(r);
        explanation = structure.explain(prices);
        // Shift the certified row into this compact view once. Its full-row
        // certificate remains available to other engines in the same model.
        var bound = explanation.row().upper(); var vector = new BigInteger[n];
        for (var term : explanation.row().terms().entrySet()) {
            budget.check(); bound = bound.subtract(term.getValue().multiply(lower[term.getKey()]));
        }
        var magnitude = bound.abs();
        for (int i = 0; i < n; i++) {
            budget.check(); vector[i] = explanation.row().terms().getOrDefault(columns[i], BigInteger.ZERO);
            magnitude = magnitude.add(vector[i].abs());
        }
        if (magnitude.bitLength() < 60) {
            aggregate = Arrays.stream(vector).mapToLong(BigInteger::longValueExact).toArray();
            aggregateBound = bound.longValueExact();
        }
        // Preserve the same bounded first sample at smaller request budgets.
        // Dividing this sample by the total allowance interrupted easy cores
        // earlier precisely when less work was available to recover them.
        // The normal phase ceiling still ends the sample if it is smaller.
        // Preserve the first third used by ordinary engines of the request before
        // preferring this optional completion. Observation cannot renew it.
        projection = CountPackingSchedule.projection(n, fractional, matrix.length);
        if (projection == Projection.RANKED ||
                projection == Projection.UNIFORM && CountPackingSchedule.canRank(n, fractional)) pending = Price.INITIAL;
        expandedServiceAfter = budget.searchWork();
        if (projection == Projection.ROUNDING)
            expandedServiceAfter += Math.min(ENUMERATION_LIMIT, budget.remainingWork() / 3);
        scoutAt = work + Math.min(262144, normalWork);
        return coreSize <= 64;
    }

    private void beginScout() {
        scoutAttempted = scouting = true;
        scoutBase = parkSearch();
        coreSize = Math.min(columns.length, Math.max(40, coreSize));
        compiledSize = 0;
        // This scout consumes the existing normal allowance. Neither a worker
        // handoff nor restoring the saved frontier renews any phase ceiling.
        // Admission already requires this minimum normal-phase remainder.
        // Leave room to query the exchange index after paying to build it.
        scoutLimit = Math.min(normalWork, work + Math.min(1_048_576, Math.max(262144, maximumWork / 16)));
        // Reserve one additional equal sample for LP rounding; unused first
        // sample work can carry forward inside this fixed shared ceiling.
        // Resuming either index cannot increase this work or the total cap.
        flexibleLimit = Math.min(normalWork, scoutLimit + (scoutLimit - work));
        beginCore();
    }

    private void beginWideScout() {
        boolean pairing = phase == Phase.RESUMED_ENUMERATION;
        wideScoutStart = measuredWork();
        // Keep the same deadline and parked frontier for either exchange.
        // A completed early ranked window leaves the complementary
        // ordinary exchange here. Never pay for the same index twice.
        long remaining = maximumWork - work;
        scoutLimit = work + Math.min(WIDE_WORK, pairing ? remaining : remaining / 2);
        if (pairing || !expandedAttempted || projection != Projection.RANKED) {
            long available = scoutLimit - measuredWork();
            rankedWindow = CountPackingSchedule.ranked(columns.length, fractional, matrix.length + 1,
                    pairing ? Math.min(available, budget.remainingWork()) : available, budget);
        }
        if (pairing) {
            pairingPending = false;
            if (rankedWindow == null) return;
            rankedWindow = rankedWindow.interlace();
        } else pairingPending = rankedWindow != null;
        wideScoutAttempted = scouting = wideScout = true;
        scoutBase = parkSearch();
        coreSize = rankedWindow != null ? Long.SIZE : Math.min(columns.length, Math.max(40, coreSize));
        compiledSize = 0;
        beginCore();
    }

    private void rememberLpScout() {
        if (!wideScout || phase != Phase.CONFLICT_REPAIR || lpScout || scoutLimit - measuredWork() < 262144) return;
        // The old exchange has completed without a witness. Retain its
        // projection and unused owned allowance, not its completed index.
        // PB still receives its original sample before this extra method.
        lpFace = new Frontier(null, free, coreSize, compiledSize, coreCoefficients, coreBounds, corePreferred);
        lpAllowance = scoutLimit - measuredWork();
    }

    private void beginLpScout() {
        if (lpFace == null || maximumWork - measuredWork() < 262144) return;
        scoutBase = parkSearch();
        restoreSearch(lpFace); lpFace = null;
        lpScout = scouting = wideScout = true;
        wideScoutStart = measuredWork();
        // Defer the unused service rather than extending it. This happens
        // once after the PB handoff, under the original local/request caps.
        scoutLimit = Math.min(maximumWork, measuredWork() + lpAllowance);
        beginCore();
        budget.note("count_packing_lp", "begin; remaining=" + (scoutLimit - measuredWork()));
    }

    private boolean beginFlexibleScout() {
        if (wideScout || flexibleScout || fractional == 0 || work >= scoutLimit) return false;
        // Fractional coordinates lead the ranking; alternating its positions
        // distributes them evenly. Refuse an oversized all-roundings domain
        // instead of silently omitting some of its assignments.
        int leftFree = fractional / 2, rightFree = fractional - leftFree;
        int cap = CountPackingExchange.combinations((coreSize + 1) / 2, 4, 0, budget);
        if (CountPackingExchange.combinations(coreSize / 2, 0, leftFree, budget) > cap ||
                CountPackingExchange.combinations(coreSize - coreSize / 2, 0, rightFree, budget) > cap) return false;
        roundingStart = measuredWork();
        flexibleScout = true; scoutLimit = flexibleLimit; compiledSize = 0; beginCore(); return true;
    }

    private boolean scheduleFlexibleScout() {
        if (wideScout || flexibleScout || fractional == 0 || work >= scoutLimit) return false;
        long mask = 0;
        for (int i = 0; i < free.length; i++) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (lp.point[free[i]] > 1e-6 && lp.point[free[i]] < 1 - 1e-6) mask |= 1L << i;
        }
        var analysis = CountPackingSchedule.analyze(coreCoefficients, coreBounds, matrix.length,
                corePreferred, mask, Math.min(1_048_576, normalWork - work), budget);
        budget.note("count_packing_schedule", "fractional=" + analysis.fractional() + "; coupled=" + analysis.coupled() +
                "; covered=" + analysis.covered() + "; roundings=" + analysis.roundings() +
                "; left_points=" + analysis.leftPoints() + "; right_points=" + analysis.rightPoints() +
                "; resume_work=" + analysis.resumeWork() + "; admitted=" + analysis.admitted());
        if (!analysis.admitted()) return false;
        if (analysis.resumeWork() == 0) return beginFlexibleScout();
        // Save one finite allowance, not an absolute deadline that expires
        // while the original frontier receives its structural preference.
        flexiblePending = true;
        flexibleAllowance = flexibleLimit - work;
        flexibleAt = work + analysis.resumeWork();
        return false;
    }

    private void beginDeferredScout() {
        flexiblePending = false;
        if (normalWork - work <= 0) return;
        scoutBase = parkSearch();
        scouting = true;
        coreSize = Math.min(columns.length, Math.max(40, coreSize));
        flexibleLimit = Math.min(normalWork, work + flexibleAllowance);
        scoutLimit = flexibleLimit;
        if (!beginFlexibleScout()) endScout();
    }
    private boolean beginAsymmetricScout() {
        if (wideScout || !flexibleScout || asymmetricScout || measuredWork() >= scoutLimit ||
                budget.remainingWork() < 262144 || coreSize > 40 || fractional > 10) return false;
        long flexible = 0;
        for (int i = 0; i < free.length; i++) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (lp.point[free[i]] > 1e-6 && lp.point[free[i]] < 1 - 1e-6) flexible |= 1L << i;
        }
        var expansion = CountPackingSchedule.expansion(free.length, flexible, budget);
        if (expansion == null || measuredWork() >= scoutLimit) return false;
        // The completed smaller neighborhood gets the first opportunity.
        // This complementary domain inherits its original absolute deadline;
        // neither a new table nor another worker buys a new scout allowance.
        asymmetricStart = measuredWork();
        asymmetricScout = true; rotateAsymmetric = expansion.rotate();
        compiledSize = 0;
        beginCore();
        budget.note("count_packing_asymmetric", "left_points=" + expansion.leftPoints() +
                "; right_points=" + expansion.rightPoints() + "; inherited_deadline=" + scoutLimit);
        return true;
    }

    // All overlapping projections draw from the original enumeration
    // interval. Leave at least half of the live request to other arms.
    private long expansionService() {
        return Math.min(Math.max(normalWork, priceLimit) - measuredWork(), budget.remainingWork() / 2);
    }

    // Keep the original LP order and first center intact. One new
    // ordering can put more weight on unused capacity. Its deadline
    // belongs to this frontier and includes construction of the index.
    private boolean startPricing() {
        int weight;
        if (pending == Price.INITIAL) {
            if (phase != Phase.ENUMERATION) return false;
            pending = Price.NONE;
            if (normalWork <= measuredWork() || budget.remainingWork() / 2 < EXPANSION_MINIMUM) return false;
            weight = 1;
            priceLimit = normalWork;
        } else if (phase == Phase.ENUMERATION && projection == Projection.UNIFORM) {
            // On a radius projection, use the tail before PB. Keep at
            // least a quarter of its original interval. The saved PB
            // deadline and both local and request ceilings still apply.
            weight = 2;
            priceLimit = learningLimit - (learningLimit - normalWork) / 4;
        } else if (phase == Phase.RESUMED_ENUMERATION) {
            // After the repair handoff, try a more distant ordering.
            weight = 3;
            priceLimit = maximumWork;
        } else return false;
        pending = Price.NONE;
        scoutBase = parkSearch();
        scouting = expandedScout = true;
        expandedStart = measuredWork();
        scoutLimit = expandedStart + Math.min(WIDE_WORK, expansionService());
        coreSize = Long.SIZE;
        compileCore();
        double[] prices = new double[coreBounds.length];
        for (int i = 0; i < matrix.length; i++) prices[i] = Math.max(0, lp.price(i));
        prices[matrix.length] = 1;
        center = CountPackingCenter.create(coreCoefficients, coreBounds, fractional, prices, budget, weight);
        if (center == null) endScout();
        else if (weight == 1) pending = Price.FOLLOW_UP;
        return true;
    }

    private boolean advanceCenter() {
        nodes++;
        if (!center.step()) return false;
        if (!center.ready() || !centerWindow(fractional) && !nextCenter()) endScout();
        return false;
    }

    private boolean nextCenter() {
        if (center == null || !center.ready()) return false;
        int width = center.freedom(fractional);
        if ((width + 1) / 2 == (fractional + 1) / 2) return false;
        long available = expansionService();
        if (available < EXPANSION_MINIMUM) return false;
        if (search != null) { search.close(); search = null; }
        scoutLimit = measuredWork() + Math.min(WIDE_WORK, available);
        boolean started = centerWindow(width);
        center.close(); center = null;
        return started;
    }

    private boolean centerWindow(int freedom) {
        rankedWindow = CountPackingSchedule.ranked(coreSize, freedom, coreBounds.length,
                scoutLimit - measuredWork(), budget);
        if (rankedWindow == null) return false;
        corePreferred = center.arrange(rankedWindow, free);
        long mask = (1L << rankedWindow.free()) - 1;
        beginCells(mask | (mask << 32));
        budget.note("count_packing_center", "freedom=" + freedom + "; points=" + rankedWindow.points() +
                "; work=" + work + "; weight=" + center.weight());
        return true;
    }

    private void beginExpandedScout() {
        if (expandedAttempted || projection == Projection.NONE) return;
        // If the earned DFS service alone would rule out admitting
        // this larger projection, keep the existing attempt first.
        long retained = flexiblePending ? Math.max(0, flexibleAt - measuredWork()) : 0;
        if (expansionService() - retained < EXPANSION_MINIMUM) return;
        expandedAttempted = true;
        if (projection == Projection.RANKED) {
            rankedWindow = CountPackingSchedule.ranked(columns.length, fractional, matrix.length + 1,
                    Math.min(WIDE_WORK, normalWork - measuredWork()), budget);
            if (rankedWindow == null) return;
        }
        if (projection == Projection.ROUNDING && !roundingsFit()) return;
        scoutBase = parkSearch();
        scouting = flexibleScout = expandedScout = true;
        coreSize = projection == Projection.UNIFORM && matrix.length > 5 ? 56 : Long.SIZE;
        compiledSize = 0;
        roundingStart = expandedStart = measuredWork();
        long window = projection == Projection.RANKED ? WIDE_WORK : 8_388_608;
        long available = expansionService();
        // Choose the switch point once from the cost ratio at full
        // service. A smaller request can truncate this interval but
        // cannot bring the switch forward and skip an affordable hit.
        if (projection == Projection.UNIFORM && pending == Price.INITIAL)
            window = Math.min(window, (ENUMERATION_LIMIT - expandedStart) * window / (window + WIDE_WORK));
        scoutLimit = expandedStart + Math.min(window, available);
        deferredRounding = flexiblePending;
        flexiblePending = false;
        beginCore();
        budget.note("count_packing_roundings", "expanded; projection=" + projection + "; deadline=" + scoutLimit);
    }

    private boolean roundingsFit() {
        int leftFree = fractional / 2, rightFree = fractional - leftFree;
        int legacy = CountPackingExchange.combinations(20, 4, 0, budget);
        int left = CountPackingExchange.combinations(20, 3, leftFree, budget);
        int right = CountPackingExchange.combinations(20, 3, rightFree, budget);
        return Math.min(left, right) > legacy && Math.max(left, right) <= 65536 &&
                CountPackingExchange.combinations(32, 2, leftFree, budget) <= 65536 &&
                CountPackingExchange.combinations(32, 2, rightFree, budget) <= 65536 &&
                CountPackingExchange.combinations(20, 4, leftFree, budget) <= 65536 &&
                CountPackingExchange.combinations(20, 2, rightFree, budget) <= 65536;
    }

    private void endScout() {
        if (center != null) { center.close(); center = null; }
        // A restricted miss is feedback about this attempt, never a proof.
        // Include the final atomic step, even when the frontier moved workers.
        if (expandedScout) {
            long spent = Math.max(0, measuredWork() - expandedStart);
            asymmetricWork += spent;
            flexiblePending = deferredRounding;
            if (deferredRounding) flexibleAt += spent;
            deferredRounding = false;
        }
        if (asymmetricScout) asymmetricWork += Math.max(0, measuredWork() - asymmetricStart);
        if (flexibleScout) failedRoundingWork += Math.max(0, measuredWork() - roundingStart);
        if (search != null) search.close();
        if (wideScout) wideScoutWork += Math.max(0, measuredWork() - wideScoutStart);
        rankedWindow = null;
        priceLimit = 0;
        lpScout = scouting = wideScout = flexibleScout = asymmetricScout = rotateAsymmetric = expandedScout = false;
        restoreSearch(scoutBase); scoutBase = null;
        budget.note("count_packing_core", "resume_original; free=" + coreSize + "; work=" + work);
    }

    private void beginCells(long flexible) {
        var weights = new long[coreBounds.length];
        for (int i = 0; i < matrix.length; i++) weights[i] = CountPackingStructure.priceWeight(lp.price(i));
        weights[matrix.length] = 65536;
        search = new CountPackingNeighborhood(coreCoefficients, coreBounds, corePreferred, budget, flexible, weights,
                fractional <= 6 ? 4 : 3, rankedWindow);
    }

    private void beginCore() {
        if (search != null) { forcedValues += search.forcedValues(); search.close(); search = null; }
        if (compiledSize != coreSize) compileCore();
        var coefficients = coreCoefficients;
        var residual = coreBounds;
        // Only the separate distance frontier carries a six-coordinate bound.
        if (phase == Phase.DISTANCE_REPAIR && !wideScout) {
            // A search hint, not a valid cut: sum |x - seed| <= radius.
            // The original face and the certified aggregate remain unchanged.
            coefficients = Arrays.copyOf(coefficients, coefficients.length + 1);
            residual = Arrays.copyOf(residual, residual.length + 1);
            var distance = new long[coreSize];
            for (int d = 0; d < coreSize; d++) {
                budget.check(); distance[d] = (corePreferred & (1L << d)) != 0 ? -1 : 1;
            }
            coefficients[coefficients.length - 1] = distance;
            residual[residual.length - 1] = 6 - Long.bitCount(corePreferred);
        }
        // The parent reserves the bounded 35-by-64 coefficients, threshold
        // masks, suffix maxima and retained activity stack together. PB owns
        // its separate, optional reconstruction and conflict-learning storage.
        long flexible = 0;
        if (flexibleScout || rankedWindow != null) for (int i = 0; i < free.length; i++) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (lp.point[free[i]] > 1e-6 && lp.point[free[i]] < 1 - 1e-6) flexible |= 1L << i;
        }
        if (rankedWindow != null || expandedScout && projection == Projection.UNIFORM) {
            // Balance both halves. For odd fractional rank also make the
            // cheapest nonfractional column in the left half free to flip.
            if ((fractional & 1) != 0) flexible |= 1L << (fractional / 2);
            beginCells(flexible);
            return;
        }
        var mode = expandedScout ? switch (expandedStage) {
            case 0 -> CountPackingNeighborhood.Mode.EXCHANGE_ROUNDING_TRANSFER;
            case 1 -> CountPackingNeighborhood.Mode.EXCHANGE_ROUNDING;
            default -> CountPackingNeighborhood.Mode.EXCHANGE_ROUNDING_TAIL;
        } : lpScout ? CountPackingNeighborhood.Mode.RELAXATION :
                asymmetricScout ? CountPackingNeighborhood.Mode.EXCHANGE_ASYMMETRIC : wideScout ? CountPackingNeighborhood.Mode.EXCHANGE_FOUR :
                scouting ? CountPackingNeighborhood.Mode.EXCHANGE :
                phase == Phase.CONFLICT_REPAIR ? CountPackingNeighborhood.Mode.LEARNING : CountPackingNeighborhood.Mode.PROPAGATION;
        search = new CountPackingNeighborhood(coefficients, residual, corePreferred, budget, mode, flexible);
        if (lpScout) search.warm(new CountPackingLpSearch.Root(coefficients, residual, budget,
                lp.tableau, lp.point, lp.cost, lp.basis, lp.scales, lp.objectiveScale, free, seed));
        budget.note("count_packing_core", "begin; variables=" + columns.length + "; capacities=" + matrix.length +
                "; fractional=" + fractional + "; free=" + coreSize + "; phase=" + phase + "; scout=" + scouting +
                "; flexible=" + flexibleScout + "; work=" + work);
    }

    /** Reuse this projection across repair tools; only a different free set
     * needs another substitution of the proposed exterior. */
    private void compileCore() {
        int n = columns.length, m = matrix.length;
        free = Arrays.copyOf(ranked, coreSize);
        // Branch on expensive deviations first; the preferred LP rounding is
        // visited first. Fractional choices remain available in both directions.
        // Sparse exchange enumerates cheap LP deviations first. DFS keeps its
        // expensive-first branching order; both restore to the original columns.
        if (flexibleScout || rankedWindow != null) {
            // Give each half both cheap and expensive deviations. Putting all
            // cheap choices in one half exhausts its radius while leaving the
            // other half's allowance unusable. Original DFS/scouts keep their order.
            int split = free.length / 2;
            // In the streamed half, open in the middle of the free block
            // so that the first subtrees mix rounded and ordinary edits.
            int shift = expandedScout && projection == Projection.UNIFORM ? (fractional + 1) / 4 : 0;
            for (int i = 0; i < split; i++) {
                budget.operations(PlanningBudget.Operation.SCAN, 0, 2);
                if (rankedWindow == null) {
                    free[i] = ranked[2 * i + 1];
                    free[split + i] = ranked[2 * ((i + shift) % split)];
                } else {
                    int left = rankedWindow.left(i);
                    free[i] = ranked[left];
                    free[split + i] = ranked[left ^ 1];
                }
            }
        } else if (!wideScout) for (int i = 0; i < free.length / 2; i++) { int x = free[i]; free[i] = free[free.length - 1 - i]; free[free.length - 1 - i] = x; }
        if (asymmetricScout && rotateAsymmetric) {
            var before = free.clone();
            int split = free.length / 2;
            for (int i = 0; i < free.length; i++) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                free[i] = before[(i + split) % free.length];
            }
        }
        var full = new ArrayList<long[]>(); var bounds = new ArrayList<Long>();
        for (int r = 0; r < m; r++) { full.add(matrix[r]); bounds.add(rhs[r]); }
        var demand = new long[n]; for (int i = 0; i < n; i++) demand[i] = -profit[i];
        full.add(demand); bounds.add(-target);
        // Each expanded exchange already checks every capacity and the demand.
        // Their nonnegative combination, rounded down on integer points, adds
        // no restriction. Keep its certificate for propagation and learning,
        // but avoid indexing that extra axis in the large rounding tables.
        if (!expandedScout && rankedWindow == null && aggregate != null) { full.add(aggregate); bounds.add(aggregateBound); }
        var coefficients = new long[full.size()][coreSize];
        var residual = new long[full.size()];
        boolean[] released = new boolean[n]; for (int id : free) released[id] = true;
        long preferred = 0;
        for (int d = 0; d < coreSize; d++) if (seed[free[d]]) preferred |= 1L << d;
        for (int r = 0; r < full.size(); r++) {
            residual[r] = bounds.get(r); long[] a = full.get(r);
            for (int i = 0; i < n; i++) { budget.check(); if (!released[i] && seed[i]) residual[r] -= a[i]; }
            for (int d = coreSize - 1; d >= 0; d--) {
                budget.check(); coefficients[r][d] = a[free[d]];
            }
        }
        coreCoefficients = coefficients; coreBounds = residual;
        corePreferred = preferred; compiledSize = coreSize;
    }

    CountPackingPopulation continuedPopulation() {
        if (ownsStructure || !complete || ranked == null || counts != null) return null;
        // Skip a redundant heuristic only after exhaustive failure on
        // the entire Boolean box. No negative result leaves this arm.
        if (!scouting && phase != Phase.DISTANCE_REPAIR && coreSize == columns.length &&
                search != null && search.provedInfeasible()) return null;
        return CountPackingPopulation.create(structure, lp, ranked, budget);
    }

    private boolean finish(String reason) {
        complete = true; paused = false;
        budget.note("count_packing_core", reason + "; free=" + coreSize + "; lp_steps=" + relaxationSteps + "; nodes=" + nodes +
                "; forced=" + (forcedValues + (search == null ? 0 : search.forcedValues())) + "; phase=" + phase + "; scout=" + scouting + "; work=" + work);
        return true;
    }
    @Override public boolean paused() { return paused; }
    @Override public void resume(long quantum) { until = CountContinuation.deadline(work, quantum, budget); paused = false; }
    @Override public BigInteger[] counts() { return counts; }
    List<CountLpLearning.Cut> sharedRows() { return explanation == null ? List.of() : List.of(explanation); }
    // Advisory only. Releasing an unserved tableau still forfeits its setup.
    long unservedBytes() { return !complete && progress() == 0 ? memory : 0; }

    CountPackingAdmission.State state() {
        if (complete) return CountPackingAdmission.State.ENDED;
        if (progress() == 0) return CountPackingAdmission.State.UNSERVED;
        return paused ? CountPackingAdmission.State.PAUSED : CountPackingAdmission.State.ACTIVE;
    }
    @Override public long work() { return work; }
    Phase phase() { return phase; }
    /** Existing early service is unchanged; a larger finite attempt can earn
     * completion only after the ordinary engines' captured initial window. */
    boolean initialOpportunity() {
        return phase == Phase.ENUMERATION && (!scoutAttempted || scouting && !flexibleScout ||
                expandedServiceReady() && (!expandedAttempted || expandedScout));
    }
    // One completed, owned scout; neither resuming nor observing adds work.
    long restoredScoutWork() { return wideScoutWork; }
    int completionEpoch() { return (phase == Phase.RESUMED_ENUMERATION ? 2 : phase.ordinal()) + (wideScoutWork > 0 ? 1 : 0) + (expandedAttempted && budget.searchWork() >= expandedServiceAfter ? 4 : 0); }
    long remainingAllowance() { return Math.max(0, maximumWork - work); }
    private boolean expandedServiceReady() {
        return projection != Projection.NONE &&
                budget.searchWork() >= expandedServiceAfter && (expandedScout || !expandedAttempted &&
                expansionService() >= EXPANSION_MINIMUM);
    }
    long roundingContinuationWork() {
        if (!expandedServiceReady()) return 0;
        if (expandedScout) return Math.max(0, scoutLimit - measuredWork());
        return scouting && !wideScout ? Math.max(0, flexibleLimit - measuredWork()) : 0;
    }
    long completionDeadline(long grant) { return charges.deadline(budget.searchTicks(), grant); }
    long expandedCompletionWork() { return memory != 0 && !complete && search != null && expandedScout ? roundingContinuationWork() : 0; }
    long failedRoundingWork() { return failedRoundingWork; }
    private long measuredWork() { return work + (stepStart == -1 ? 0 : charges.pendingSearch(budget, stepStart)); }
    // Completed numerical pivots/bound flips are retained progress too. Waiting
    // for the final LP point hid this frontier from the bounded completion grant.
    @Override public long progress() { return relaxationSteps + nodes; }
    @Override public boolean matches(List<ExactLinearProgram.Constraint> other, BigInteger[] low, BigInteger[] high) {
        return rows.equals(other) && Arrays.equals(lower, low) && Arrays.equals(upper, high);
    }
    @Override public void close() {
        if (center != null) { center.close(); center = null; }
        if (search != null) search.close();
        if (scoutBase != null) scoutBase.search().close();
        if (enumerationBase != null) enumerationBase.search().close();
        enumerationBase = null;
        scoutBase = null;
        lpFace = null;
        search = null;
        coreCoefficients = null; coreBounds = null;
        budget.release(memory); memory = 0;
        if (ownsStructure) structure.close();
    }

    /** Primal simplex with variable bounds; the tableau has capacity rows only. */
    static final class Relaxation {
        final double[][] tableau;
        final double[] point, cost;
        final double[] scales;
        final double objectiveScale;
        final int[] basis;
        final boolean[] basic;
        final int n, m;
        final PlanningBudget budget;
        boolean done;
        int degeneracies;

        Relaxation(long[][] a, long[] b, long[] c, PlanningBudget budget) {
            n = c.length; m = b.length; this.budget = budget;
            tableau = new double[m][n + m]; point = new double[n + m]; cost = new double[n + m];
            scales = new double[m];
            basis = new int[m]; basic = new boolean[n + m];
            objectiveScale = Math.max(1, Arrays.stream(c).max().orElse(1));
            for (int i = 0; i < n; i++) cost[i] = c[i] / objectiveScale;
            for (int r = 0; r < m; r++) {
                scales[r] = Math.max(1, Arrays.stream(a[r]).max().orElse(1));
                for (int i = 0; i < n; i++) tableau[r][i] = a[r][i] / scales[r];
                tableau[r][n + r] = 1; point[n + r] = b[r] / scales[r]; basis[r] = n + r; basic[n + r] = true;
            }
            budget.charge(CountPackingAdmission.table(n, m));
        }

        double price(int row) { return -cost[n + row] * objectiveScale / scales[row]; }

        boolean step() {
            int enter = -1; double gain = 1e-7;
            budget.charge((n + m + 3L) / 4);
            for (int i = 0; i < n + m; i++) if (!basic[i]) {
                double improvement = point[i] > 0.5 ? -cost[i] : cost[i];
                if (improvement > gain) { enter = i; gain = improvement; if (degeneracies > m + n) break; }
            }
            if (enter < 0) { done = true; return true; }
            double direction = point[enter] > 0.5 ? -1 : 1;
            double delta = enter < n ? 1 : Double.POSITIVE_INFINITY; int leave = -1;
            budget.charge(m);
            for (int r = 0; r < m; r++) {
                double a = tableau[r][enter] * direction, x = point[basis[r]];
                double step = a > 1e-10 ? x / a : a < -1e-10 && basis[r] < n ? (1 - x) / -a : Double.POSITIVE_INFINITY;
                if (step < delta - 1e-9 || Math.abs(step - delta) <= 1e-9 && leave >= 0 && basis[r] < basis[leave]) {
                    delta = Math.max(0, step); leave = r;
                }
            }
            if (!Double.isFinite(delta)) return false;
            if (delta < 1e-9) degeneracies++; else degeneracies = 0;
            for (int r = 0; r < m; r++) point[basis[r]] -= tableau[r][enter] * direction * delta;
            point[enter] += direction * delta;
            if (leave < 0) return true;
            int outgoing = basis[leave];
            point[outgoing] = outgoing < n && point[outgoing] > 0.5 ? 1 : 0;
            double pivot = tableau[leave][enter];
            if (!Double.isFinite(pivot) || Math.abs(pivot) < 1e-12) return false;
            // A complete pivot is the continuation boundary. Charge every row
            // before mutating it, with cancellation checks between rows.
            budget.charge((n + m + 3L) / 4);
            for (int i = 0; i < n + m; i++) tableau[leave][i] /= pivot;
            for (int r = 0; r < m; r++) if (r != leave) {
                budget.charge((n + m + 3L) / 4); double a = tableau[r][enter];
                for (int i = 0; i < n + m; i++) tableau[r][i] -= a * tableau[leave][i];
            }
            budget.charge((n + m + 3L) / 4); double a = cost[enter];
            for (int i = 0; i < n + m; i++) cost[i] -= a * tableau[leave][i];
            basic[outgoing] = false; basic[enter] = true; basis[leave] = enter;
            return true;
        }
    }
}
