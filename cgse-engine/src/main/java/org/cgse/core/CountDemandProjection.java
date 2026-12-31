// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;

/** Optional affine source projection. Every result is checked against the original
 * integer rows; an equality choice, floating point result or cutoff proves nothing. */
final class CountDemandProjection implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private record Edge(int row, BigInteger coefficient) {}
    private static final class Limit extends RuntimeException {}
    private final int variables;
    private final boolean repairPivots;
    private final List<ExactLinearProgram.Constraint> original;
    private List<ExactLinearProgram.Constraint> proposal;
    private final boolean roundingGuard;
    private final PlanningBudget budget;
    private long memory, work, projectionBase;
    private final List<List<Edge>> columns = new ArrayList<>();
    // While its only supplier has no ceiling, a material can tighten
    // just that supplier's lower bound. Keep the consumer side current
    // instead of summing all its inputs on each pass around a cycle.
    private int[] supplier, cause;
    private BigInteger[] demand;
    private long activityBytes;
    private double[] gain;
    private final ArrayDeque<Integer> queue = new ArrayDeque<>();
    private final BitSet queued = new BitSet();
    private BigInteger[] low, high, counts, debts, result;
    private int[] canonical, pivot, freeIndex;
    private final List<Integer> free = new ArrayList<>();
    private final List<ExactLinearProgram.Constraint> rows = new ArrayList<>();
    private final List<int[]> blocks = new ArrayList<>();
    private static final int TERM_BYTES = 768;
    private Map<Integer, Map<Integer, ExactRational>> expressions = new LinkedHashMap<>();
    private Map<Integer, Map<Integer, ExactRational>> retained;
    private List<List<Integer>> dependents;
    private final BitSet equalities = new BitSet();
    private final BitSet inCoupledBlock = new BitSet();
    private BitSet relaxedStock;
    private final BitSet nonnegative = new BitSet();
    private final LinkedHashMap<ExactLinearProgram.RowKey, BigInteger> projected = new LinkedHashMap<>();
    private final Map<ExactLinearProgram.RowKey, List<Integer>> projectedRoots = new LinkedHashMap<>();
    private final Map<Integer, ExactLinearProgram.Constraint> neutralRows = new HashMap<>();
    private List<ExactLinearProgram.Constraint> reduced;
    private BigInteger[] costs;
    private final CountNumericRelaxation.Projection numeric;
    private long entries;
    private CountDemandProjection roundingRetry;
    private CoupledBlock coupled;
    private CountDemandResidual residual;
    private BigInteger[] roundingSeed;
    private BigInteger[] floorSeed;
    private int projectedRows;
    private boolean comparing;
    private long roundingSeedMemory;
    private long neutralMemory;
    private int phase, block, cursor, validation;
    private long updates;
    private final CountDemandOrbit orbit;
    private static final int REPAIR_FEEDBACK = 10, RESUME_AFFINE = 11;
    private boolean useFixedStock;
    private long visitStart;
    private boolean done, stockPivoted;

    CountDemandProjection(int variables, List<ExactLinearProgram.Constraint> rows,
                          PlanningBudget budget) {
        this(variables, rows, budget, false);
    }

    CountDemandProjection(int variables, List<ExactLinearProgram.Constraint> rows,
                          PlanningBudget budget, boolean wideProjection) {
        this(variables, rows, budget, wideProjection, null);
    }

    private CountDemandProjection(int variables, List<ExactLinearProgram.Constraint> rows,
                                  PlanningBudget budget, boolean wideProjection, BitSet active) {
        repairPivots = wideProjection;
        numeric = new CountNumericRelaxation.Projection(budget, wideProjection);
        this.variables = variables; original = proposal = rows; roundingGuard = active != null;
        this.budget = budget;
        orbit = new CountDemandOrbit(budget);
        if (variables <= 0 || variables > Integer.MAX_VALUE - 8 || rows.size() > Integer.MAX_VALUE - 8) { done = true; return; }
        visitStart = budget.threadTicks();
        try {
            long terms = 0;
            for (var row : rows) {
                hit(); terms += row.terms().size(); bounded(row.upper());
            }
            long base = 4096L + 512L * variables + 256L * rows.size();
            if (terms > (Long.MAX_VALUE - base) / 128L) throw new Limit();
            reserve(base + 128L * terms);
            if (roundingGuard) {
                // This is a stricter proposal, never a new caller obligation.
                // Ceil restoration can add less than one run per active
                // consumer. Leave a few such runs of slack throughout the
                // chain, not just at the first exhausted raw input.
                reserve(256L * rows.size() + 128L * terms);
                var guarded = new ArrayList<ExactLinearProgram.Constraint>();
                for (var row : rows) {
                    BigInteger margin = BigInteger.ZERO;
                    for (var term : row.terms().entrySet()) {
                        hit();
                        if (term.getValue().signum() > 0 && active.get(term.getKey()))
                            margin = margin.add(term.getValue());
                    }
                    BigInteger upper = row.upper().subtract(margin.multiply(BigInteger.valueOf(4)));
                    bounded(upper);
                    guarded.add(new ExactLinearProgram.Constraint(row.terms(), upper));
                }
                rows = proposal = guarded;
            }
            // An activity can hold a sum of products of two 1024-bit
            // integers. This index is optional under a tight memory limit.
            long bytes = 128L + 352L * rows.size();
            if (budget.tryReserve(bytes)) {
                memory += bytes;
                activityBytes = bytes;
                demand = new BigInteger[rows.size()];
                supplier = new int[rows.size()];
                cause = new int[rows.size()];
            }
            low = new BigInteger[variables]; high = new BigInteger[variables]; Arrays.fill(low, BigInteger.ZERO);
            for (int i = 0; i < variables; i++) columns.add(new ArrayList<>());
            for (int r = 0; r < rows.size(); r++) {
                int producer = -1;
                for (var t : rows.get(r).terms().entrySet()) {
                    if (t.getValue().signum() < 0) producer = producer == -1 ? t.getKey() : -2;
                    hit(); bounded(t.getValue());
                    if (t.getKey() < 0 || t.getKey() >= variables) throw new Limit();
                    columns.get(t.getKey()).add(new Edge(r, t.getValue()));
                }
                if (demand != null) {
                    supplier[r] = producer;
                    if (producer >= 0) {
                        cause[r] = -1;
                        demand[r] = rows.get(r).upper().negate();
                        if (demand[r].signum() <= 0) continue;
                    }
                }
                enqueue(r);
            }
        } catch (Limit ignored) { done = true; }
        catch (RuntimeException | Error error) { close(); throw error; }
        finally { work += charges.add(budget, visitStart); }
    }

    /** Preserve hints within this funded search only. A priced refill
     * can prefer a different split, so it always reprices from scratch. */
    CountDemandProjection reuseStockChoices() {
        if (!done) relaxedStock = new BitSet(variables);
        return this;
    }

    boolean step() {
        if (done) return true;
        visitStart = budget.threadTicks(); String detail = budget.failureDetail();
        try {
            if (roundingRetry != null) {
                if (roundingRetry.step()) {
                    result = roundingRetry.result(); roundingRetry.close(); roundingRetry = null;
                    if (result != null || roundingSeed == null) done = true;
                    else {
                        residual = new CountDemandResidual(original, roundingSeed, budget);
                        budget.release(roundingSeedMemory); roundingSeedMemory = 0; roundingSeed = null;
                    }
                }
                return done;
            }
            if (residual != null) {
                if (residual.step()) { result = residual.result(); done = true; }
                return done;
            }
            if (phase == REPAIR_FEEDBACK) {
                repairFeedback();
                return false;
            }
            hit();
            switch (phase) {
                case 0 -> {
                    if (!queue.isEmpty() && !stalled()) propagateNext();
                    else {
                        queue.clear();
                        queued.clear();
                        if (feedback != null && !roundingGuard && feedback.jumped()) {
                            if (demand != null && boundColumns < variables - boundColumns) {
                                endpoint = new BigInteger[variables];
                                phase = 9;
                            } else {
                                discardActivity();
                                phase = 7;
                            }
                        } else if (repairPivots && !roundingGuard && stalled()) missedFeedbackPoint();
                        else resumeProjection();
                    }
                }
                case 1 -> {
                    if (coupled != null) {
                        if (coupled.step()) {
                            coupled.close();
                            coupled = null;
                        }
                    } else if (block < blocks.size()) eliminate(blocks.get(block++));
                    else {
                        retained = null;
                        cursor = 0;
                        phase = 2;
                    }
                }
                case 2 -> {
                    if (cursor < rows.size()) {
                        // The eliminated equalities already hold identically
                        // in the rational expressions. Substituting them again
                        // can build a wide intermediate just to obtain 0 <= 0.
                        int r = cursor++;
                        if (!equalities.get(r)) project(rows.get(r));
                    }
                    else { cursor = 0; phase = 3; }
                }
                case 3 -> {
                    if (cursor < variables) {
                        int v = cursor++;
                        if (canonical[v] == v && pivot[v] >= 0) {
                            var source = expressions.get(v);
                            if (nonnegative.get(v) || positiveExpression(source)) break;
                            var expression = new LinkedHashMap<Integer, ExactRational>();
                            add(expression, source, ExactRational.ONE.negate());
                            if (repairPivots && expression.size() == 1 &&
                                    expression.getOrDefault(-1, ExactRational.ZERO).signum() > 0) {
                                releasePivot(v);
                                return false;
                            }
                            constrain(expression, BigInteger.ZERO);
                        }
                    } else { finishProjection(); phase = 4; }
                }
                case 4 -> {
                    if (free.isEmpty()) { restore(new double[0]); phase = 5; break; }
                    var answer = numeric.solve(reduced, costs, entries);
                    if (answer == null) {
                        if (!numeric.pending()) throw new Limit();
                    } else if (answer.point() == null || answer.phaseOneInfeasible()) {
                        if (releaseNumericalAssumption(answer.dual())) return false;
                        throw new Limit();
                    }
                    else {
                        restore(answer.point());
                        numeric.close();
                        phase = 5;
                    }
                }
                case 5 -> {
                    if (sweep != null) {
                        if (sweep.step()) { validation = 0; phase = 6; }
                    } else if (tail != null && tail.preparing()) {
                        return false;
                    } else if (queued.isEmpty() && tail != null && tail.pending()) {
                        int row = tail.nextRow();
                        if (row >= 0) repair(row);
                    } else if (queued.isEmpty()) {
                        orbit.close();
                        validation = 0;
                        phase = 6;
                    } else if (!sweepTried && !mixed && free.isEmpty() && updates >= variables) {
                        sweepTried = true;
                        orbit.close();
                        long bytes = 2048L + 1040L * original.size() + 24L * variables;
                        if (budget.tryReserve(bytes)) {
                            memory += bytes;
                            sweep = new ForcedSweep();
                        }
                    } else if (repairOrder != null && !tailTried && updates >= variables) {
                        tailTried = true;
                        orbit.close();
                        long bytes = CountTailOrder.bytes(variables, original.size());
                        if (budget.tryReserve(bytes)) {
                            memory += bytes;
                            tail = new CountTailOrder(variables, original.size(),
                                    i -> supplier[i] < 0 ? CountTailOrder.SHARED : supplier[i],
                                    i -> original.get(i).terms().keySet());
                        }
                    } else {
                        int row = repairOrder == null ? pop() : repairOrder.next();
                        if (!defer(row)) repair(row);
                    }
                }
                case 6 -> {
                    if (validation < original.size()) {
                        if (!holds(original.get(validation), counts)) throw new Limit();
                        validation++;
                    }
                    if (validation == original.size()) {
                        result = counts; done = true;
                        budget.note("count_demand_projection", "verified; variables=" + variables +
                                (repairingFeedback ? "; repaired feedback" : adjusting ? "; adjusted" :
                                        "; projected=" + free.size() + "; rows=" + projectedRows) +
                                "; repairs=" + updates +
                                (sweep == null ? "" : "; rounds=" + sweep.rounds + "; jumps=" + sweep.jumps));
                    }
                }
                case 7 -> checkFeedbackPoint();
                case 9 -> checkResidualOrigin();
                case 8 -> { restoreFloor(); phase = 5; }
                case RESUME_AFFINE -> resumeProjection();
                default -> throw new IllegalStateException("projection phase");
            }
        } catch (Limit | ExactRational.PrecisionLimit ignored) {
            budget.failureDetail(detail);
            orbit.close();
            if (comparing || !retryRounding()) done = true;
        } finally { work += charges.add(budget, visitStart); }
        return done;
    }

    private CountLowerCycle feedback;
    private long propagated, lastActivation;
    private int boundColumns;
    private BigInteger[] endpoint;
    private boolean sharedOutputs;

    /**
     * Projection only uses the bounds to select a basis and seed the
     * candidate. Once a complete pass has failed to activate a new
     * producer or a finite ceiling, let elimination handle the remaining
     * feedback. A partially propagated bound stays valid. The replay
     * below still checks every original inequality.
     */
    private boolean stalled() {
        return feedback != null && propagated - lastActivation > proposal.size();
    }

    private void discardActivity() {
        if (activityBytes == 0) return;
        budget.release(activityBytes);
        memory -= activityBytes;
        activityBytes = 0;
        demand = null;
        supplier = cause = null;
    }

    private void propagateNext() {
        int id = pop();
        // A finite ceiling can also propagate back to consumers. Once
        // one is set we use the general two-sided row for all later visits.
        if (demand != null && supplier[id] >= 0 && high[supplier[id]] == null) {
            propagated++;
            var row = proposal.get(id);
            int v = supplier[id];
            if (feedback != null) {
                feedback.beginRow();
                if (cause[id] >= 0) feedback.observe(cause[id], false);
            }
            hit();
            var next = CheckedAmounts.ceilDiv(demand[id], row.terms().get(v).negate());
            if (next.compareTo(low[v]) > 0) tighten(id, v, false, next);
            return;
        }
        propagate(id);
    }

    /** Only dequeued activity events can use the incremental one-sided sum.
     *  General propagation always derives both ends from the current box. */
    private void propagate(int id) {
        propagated++;
        var row = proposal.get(id);
        BigInteger minimum = BigInteger.ZERO;
        int unknown = -1;
        if (feedback != null) feedback.beginRow();
        for (var term : row.terms().entrySet()) {
            hit();
            BigInteger a = term.getValue();
            if (a.signum() == 0) continue;
            int v = term.getKey();
            BigInteger x = a.signum() > 0 ? low[v] : high[v];
            if (feedback != null && x != null) feedback.observe(v, a.signum() < 0);
            if (x != null) minimum = CountBounds.addProduct(minimum, a, x);
            else if (unknown >= 0) return; // Every residual still contains an unbounded term.
            else unknown = v;
        }
        if (unknown >= 0) {
            if (minimum.compareTo(row.upper()) <= 0) return;
            hit();
            BigInteger next = CountBounds.lowerQuotient(row.upper().subtract(minimum), row.terms().get(unknown));
            if (next.compareTo(low[unknown]) <= 0) return;
            tighten(id, unknown, false, next);
            return;
        }
        if (minimum.compareTo(row.upper()) > 0) throw new Limit();
        BigInteger slack = row.upper().subtract(minimum);
        for (var t : row.terms().entrySet()) {
            hit();
            int v = t.getKey();
            BigInteger next = CountBounds.tightenedEnd(slack, t.getValue(), low[v], high[v]);
            if (next != null) tighten(id, v, t.getValue().signum() > 0, next);
        }
    }

    private void tighten(int id, int v, boolean upper, BigInteger next) {
        bounded(next);
        // Record causes from the first changed endpoint. Waiting for a
        // second visit leaves an empty history exactly when the inactivity
        // test is about to hand the rows off to matrix elimination.
        if (feedback == null) {
            long bytes = CountLowerCycle.bytes(variables);
            if (budget.tryReserve(bytes)) {
                memory += bytes;
                feedback = new CountLowerCycle(proposal, low, high, budget, this::hit, null);
            }
        }
        var previous = low[v];
        if (previous.signum() == 0 && high[v] == null) boundColumns++;
        if (upper ? high[v] == null : previous.signum() == 0) lastActivation = propagated;
        if (upper) high[v] = next;
        else low[v] = next;
        if (feedback != null) {
            // Reject only this optional projection, including any rounding
            // guard. No conflict is exported to the parent problem.
            if (feedback.update(v, upper, id, propagated)) throw new Limit();
            bounded(upper ? high[v] : low[v]);
        }
        // Use the final endpoint, including any jump across a feedback
        // cycle. The producer itself is excluded from the consumer sum.
        var delta = demand != null && !upper ? low[v].subtract(previous) : null;
        for (var edge : columns.get(v)) {
            hit();
            var a = edge.coefficient();
            if (upper ? a.signum() >= 0 : a.signum() <= 0) continue;
            int r = edge.row();
            if (delta != null && supplier[r] >= 0 && high[supplier[r]] == null) {
                demand[r] = CountBounds.addProduct(demand[r], a, delta);
                cause[r] = v;
                if (demand[r].signum() <= 0) continue;
            }
            enqueue(r);
        }
    }

    /**
     * A signed cycle can close against a mix of stock maxima and production
     * minima. Try the most recently tightened ends as a complete point. The
     * row replay is mandatory even if all the cycles projected exactly.
     * A failed guess leaves the affine search and rounding repair intact.
     */
    private void checkFeedbackPoint() {
        if (endpoint == null) {
            endpoint = new BigInteger[variables];
            for (int v = 0; v < variables; v++) {
                hit();
                endpoint[v] = feedback.preferred(v);
            }
        }
        if (validation < original.size()) {
            if (!holds(original.get(validation), endpoint)) {
                missedFeedbackPoint();
                return;
            }
            if (++validation < original.size()) return;
        }
        result = endpoint;
        done = true;
        budget.note("count_demand_projection", "verified; feedback point; variables=" + variables);
    }

    // Ranking signal for a physically checked payment, never a bound.
    boolean mixedSurplus() { return mixedSurplus; }

    private boolean holds(ExactLinearProgram.Constraint row, BigInteger[] point) {
        BigInteger total = BigInteger.ZERO, smallest = null;
        boolean shared = false;
        for (var term : row.terms().entrySet()) {
            hit();
            var x = point[term.getKey()];
            var unit = term.getValue();
            total = CountBounds.addProduct(total, unit, x);
            // A simultaneous debit repair can overfill a different row:
            // both a co-product and its conversion have already supplied it.
            if (adjusting && !mixedSurplus && unit.signum() < 0 && x.signum() > 0) {
                shared |= smallest != null;
                smallest = smallest == null ? unit : smallest.max(unit);
            }
        }
        mixedSurplus |= shared && total.compareTo(row.upper().add(smallest)) <= 0;
        return total.compareTo(row.upper()) <= 0;
    }

    /**
     * Substitute the propagated endpoints, leaving the columns still on
     * [0, infinity) free. Test the origin of that projection directly.
     * Scatter only the fixed nonzeros through the column index, so a
     * large stocked subnetwork does not require replaying every edge.
     * The proposal is unguarded here: columns correspond to original.
     * Reuse the empty work queue mask to mark residuals stored in demand.
     * Untouched rows keep their original bounds.
     */
    private void checkResidualOrigin() {
        if (cursor < variables) {
            int v = cursor++;
            var x = feedback.preferred(v);
            endpoint[v] = x;
            if (x.signum() == 0) return;
            for (var edge : columns.get(v)) {
                hit();
                int r = edge.row();
                if (!queued.get(r)) {
                    demand[r] = original.get(r).upper();
                    queued.set(r);
                }
                demand[r] = demand[r].subtract(edge.coefficient().multiply(x));
            }
            return;
        }
        if (validation < original.size()) {
            int r = validation++;
            var rhs = queued.get(r) ? demand[r] : original.get(r).upper();
            if (rhs.signum() < 0) {
                queued.clear();
                missedFeedbackPoint();
                return;
            }
            if (validation < original.size()) return;
        }
        discardActivity();
        result = endpoint;
        done = true;
        budget.note("count_demand_projection", "verified; feedback residual origin; variables=" + variables
                + "; projected=" + (variables - boundColumns) + "; rows=" + original.size());
    }

    private void resumeProjection() {
        discardActivity();
        validation = 0;
        prepareProjection();
        phase = 1;
    }

    // When feedback jumps or stalls, the forced chain can be nearly paid
    // except for competing sources. Try the ordinary integer repair on the
    // lower corner before compiling a second representation of every row.
    // Do not freeze upper endpoints or feed any choice into the LP bounds.
    private boolean repairingFeedback;

    private void missedFeedbackPoint() {
        endpoint = null;
        cursor = validation = 0;
        discardActivity();
        if (!repairPivots) { resumeProjection(); return; }
        // At most the cost already spent reaching this point, preserving
        // at least half of what remains for the original affine search.
        repairingFeedback = true;
        projectionBase = memory;
        phase = REPAIR_FEEDBACK;
    }

    private void repairFeedback() {
        try {
            hit();
            if (counts == null) {
                budget.note("count_demand_projection", "feedback repair");
                beginOriginalRepair(low);
            } else if (!queue.isEmpty()) repair(pop());
            else { orbit.close(); phase = 6; } // Recheck all original rows and side bounds.
        } catch (Limit ignored) {
            // A blocked payment is not a conflict, even for this proposal.
            leaveFeedbackRepair();
        }
    }

    private void leaveFeedbackRepair() {
        orbit.close();
        repairingFeedback = false;
        queue.clear(); queued.clear();
        counts = debts = null;
        canonical = supplier = null;
        gain = null; feedbackCost = null;
        mixed = false; updates = 0;
        budget.release(memory - projectionBase);
        memory = projectionBase;
        phase = RESUME_AFFINE;
    }

    private void prepareProjection() {
        canonical = new int[variables]; pivot = new int[variables]; Arrays.fill(pivot, -1);
        var signatures = new HashMap<List<Edge>, Integer>();
        for (int v = 0; v < variables; v++) {
            for (var ignored : columns.get(v)) hit();
            Integer first = signatures.putIfAbsent(columns.get(v), v); canonical[v] = first == null ? v : first;
        }
        var groupedLow = new BigInteger[variables]; Arrays.fill(groupedLow, BigInteger.ZERO);
        for (int v = 0; v < variables; v++) { hit(); groupedLow[canonical[v]] = groupedLow[canonical[v]].add(low[v]); }
        var produced = new int[variables];
        var distinct = new LinkedHashMap<ExactLinearProgram.RowKey, BigInteger>();
        for (var row : proposal) {
            var terms = new LinkedHashMap<Integer, BigInteger>();
            for (var t : row.terms().entrySet()) { hit(); terms.put(canonical[t.getKey()], t.getValue()); }
            // Forced gross production can repeat the target material row.
            // Count distinct obligations when identifying single-output
            // pivots; a duplicate row is not another physical coproduct.
            // A positive stock smaller than the row lattice spacing has
            // exactly the same integer balances as zero stock. In particular
            // it need not free a whole single-supplier chain in the LP.
            if (repairPivots && row.upper().signum() > 0 && belowSpacing(terms, row.upper()))
                row = new ExactLinearProgram.Constraint(row.terms(), BigInteger.ZERO);
            var shape = new ExactLinearProgram.RowKey(terms);
            BigInteger old = distinct.get(shape);
            if (old == null) { reserve(192L + 80L * terms.size()); distinct.put(shape, row.upper()); }
            else if (row.upper().compareTo(old) < 0) distinct.put(shape, row.upper());
        }
        for (var entry : distinct.entrySet()) {
            hit(); var terms = entry.getKey().terms();
            rows.add(new ExactLinearProgram.Constraint(terms, entry.getValue()));
            for (var t : terms.entrySet()) {
                if (t.getValue().signum() < 0 && ++produced[t.getKey()] > 1) sharedOutputs = true;
            }
        }
        ExactRational[] strength = new ExactRational[variables];
        for (int r = 0; r < rows.size(); r++) {
            int producer = -1; var row = rows.get(r); BigInteger other = BigInteger.ZERO;
            for (var t : row.terms().entrySet()) {
                hit();
                if (t.getValue().signum() < 0) { if (producer >= 0) { producer = -2; break; } producer = t.getKey(); }
            }
            if (producer < 0 || produced[producer] > 1 ||
                    groupedLow[producer].signum() == 0 && row.upper().signum() > 0) continue;
            for (var t : row.terms().entrySet()) {
                hit(); if (t.getKey() != producer) other = other.add(t.getValue().multiply(groupedLow[t.getKey()]));
            }
            var value = new ExactRational(other.subtract(row.upper()), row.terms().get(producer).negate());
            if (strength[producer] == null || value.compareTo(strength[producer]) > 0) {
                strength[producer] = value; pivot[producer] = r;
            }
        }
        projectionBase = memory;
        buildExpressions();
    }

    private boolean belowSpacing(Map<Integer, BigInteger> terms, BigInteger stock) {
        BigInteger spacing = BigInteger.ZERO;
        for (BigInteger coefficient : terms.values()) {
            hit();
            spacing = spacing.gcd(coefficient);
            if (spacing.compareTo(stock) <= 0) return false;
        }
        return spacing.signum() > 0;
    }

    private boolean positiveExpression(Map<Integer, ExactRational> source) {
        for (var coefficient : source.values()) {
            hit();
            if (coefficient.signum() < 0) return false;
        }
        return true;
    }

    private void buildExpressions() {
        if (dependents == null) {
            inCoupledBlock.clear();
            equalities.clear();
            nonnegative.clear();
            buildBlocks();
        }
        for (int v = 0; v < variables; v++) {
            hit(); if (canonical[v] != v || pivot[v] >= 0) continue;
            free.add(v); var expression = new LinkedHashMap<Integer, ExactRational>(); put(expression, v, ExactRational.ONE);
            expressions.put(v, expression);
        }
        // Compare the unprojected rectangle to the workspace already used
        // by this symbolic model. A larger rectangle warrants reducing
        // single-producer stock coordinates before projecting the LP.
        long rectangle = CountNumericRelaxation.workspaceBytes(free.size(), rows.size());
        if (repairPivots && !stockPivoted && !free.isEmpty() && rectangle > neutralBytes() &&
                stockPivots(rectangle > Math.min(projectionBase, budget.availableBytes()))) {
            buildExpressions();
            return;
        }
        freeIndex = new int[variables]; Arrays.fill(freeIndex, -1);
        for (int i = 0; i < free.size(); i++) freeIndex[free.get(i)] = i;
    }

    private long neutralBytes() { return 256L + 164L * variables; }

    private boolean stockPivots(boolean all) {
        // A reserve below the smallest consumption lot can still
        // introduce a free column in each layer. Try neutral production for
        // those rows first, using available stock at fixed demands. Only
        // apply this to larger reserves when projection memory dominates.
        // These assumptions are releasable; validation uses the original rows.
        stockPivoted = true;
        long bytes = neutralBytes();
        if (!budget.tryReserveSpare(bytes)) return false;
        neutralMemory = bytes;
        int[] produced = new int[variables];
        for (var row : rows) for (var term : row.terms().entrySet()) {
            hit(); if (term.getValue().signum() < 0) produced[term.getKey()]++;
        }
        int added = 0;
        for (int r = 0; r < rows.size(); r++) {
            var row = rows.get(r);
            if (row.upper().signum() <= 0) continue;
            int producer = -1;
            for (var term : row.terms().entrySet()) {
                hit();
                if (term.getValue().signum() < 0) {
                    if (producer >= 0) { producer = -2; break; }
                    producer = term.getKey();
                }
            }
            if (producer < 0 || produced[producer] != 1 || pivot[producer] >= 0) continue;
            if (!all) {
                boolean belowLot = false;
                for (var cost : row.terms().values()) {
                    hit();
                    if (cost.signum() > 0) {
                        belowLot = cost.compareTo(row.upper()) > 0;
                        if (!belowLot) break;
                    }
                }
                if (!belowLot) continue;
            }
            neutralRows.put(r, row);
            rows.set(r, new ExactLinearProgram.Constraint(row.terms(), BigInteger.ZERO));
            pivot[producer] = r;
            added++;
        }
        budget.note("count_demand_stock_projection", "optional_neutral_pivots=" + added + "; previous_free=" + free.size());
        if (added == 0) {
            budget.release(neutralMemory);
            neutralMemory = 0;
            return false;
        }
        if (!all || roundingGuard) useFixedStock = true;
        // Rounding changes the right-hand sides. Only keep previous choices
        // that are still optional here and fit in the original dimension.
        if (roundingGuard && relaxedStock != null) {
            for (int v = relaxedStock.nextSetBit(0); v >= 0 && free.size() - added < variables;
                 v = relaxedStock.nextSetBit(v + 1)) {
                hit();
                var originalRow = neutralRows.remove(pivot[v]);
                if (originalRow == null) continue;
                rows.set(pivot[v], originalRow);
                pivot[v] = -1;
                added--;
            }
        }
        dependents = null;
        free.clear(); blocks.clear(); expressions.clear(); projected.clear(); entries = 0; projectedRoots.clear(); freeIndex = null;
        budget.release(memory - projectionBase); memory = projectionBase;
        return true;
    }

    // Retain exactly the expressions whose defining equations cannot
    // reach the released pivot. Their keys are variable ids, independent
    // of the new compact indices of the free variables. Every old SCC is
    // either discarded in full or reusable in full. Deleting a pivot can
    // split a discarded SCC but cannot merge two retained ones.
    private long retainIndependent(BitSet changed) {
        if (dependents == null) return 0;
        long scratch = 128L + 12L * variables;
        if (!budget.tryReserve(scratch)) return 0;
        try {
            var affected = (BitSet) changed.clone();
            int[] stack = new int[variables];
            int n = 0;
            for (int v = changed.nextSetBit(0); v >= 0; v = changed.nextSetBit(v + 1)) stack[n++] = v;
            while (n > 0) {
                hit();
                for (int v : dependents.get(stack[--n])) {
                    hit();
                    if (!affected.get(v)) {
                        stack[n++] = v;
                        affected.set(v);
                    }
                }
            }
            long held = 0;
            for (var it = expressions.entrySet().iterator(); it.hasNext();) {
                hit();
                var e = it.next();
                int v = e.getKey();
                if (affected.get(v) || pivot[v] < 0) it.remove();
                else held += (long) TERM_BYTES * e.getValue().size();
            }
            retained = expressions;
            expressions = new LinkedHashMap<>();
            return held;
        } finally {
            budget.release(scratch);
        }
    }

    private void releasePivot(int variable) {
        var changed = new BitSet(variables);
        changed.set(variable);
        releasePivots(changed, false);
    }

    private void releasePivots(BitSet changed, boolean rebuild) {
        // Tight material equalities are a candidate choice. Integer lower
        // bounds can select a row whose fractional equality fixes a producer
        // below zero. Keep that row as an inequality and free its producer;
        // the original integer rows still decide whether any candidate is valid.
        // Each retry removes a pivot.
        int first = changed.nextSetBit(0);
        budget.note("count_demand_repivot", "released_optional_equality; variable=" + first + "; row=" +
                pivot[first] + "; released=" + changed.cardinality());
        for (int v = first; v >= 0; v = changed.nextSetBit(v + 1)) {
            hit();
            // Restore the stock allowance together with the inequality.
            equalities.clear(pivot[v]);
            nonnegative.clear(v);
            var neutral = neutralRows.remove(pivot[v]);
            if (neutral != null) {
                rows.set(pivot[v], neutral);
                if (!roundingGuard && relaxedStock != null) relaxedStock.set(v);
            }
            pivot[v] = -1;
        }
        // A change of stock policy can also affect independent expressions.
        long held = rebuild ? 0 : retainIndependent(changed);
        // Removing singleton components can only delete edges in the
        // condensation DAG. The same topological order remains valid.
        // Old reverse edges can over-invalidate but cannot hide a change.
        // Removing a member of a coupled block may split it, so rebuild.
        if (dependents == null || changed.intersects(inCoupledBlock)) {
            dependents = null;
            blocks.clear();
        }
        numeric.close();
        free.clear(); expressions.clear(); projected.clear(); entries = 0; projectedRoots.clear();
        reduced = null; costs = null;
        freeIndex = null;
        // Keep the original charge for every retained coefficient.
        budget.release(memory - projectionBase - held);
        memory = projectionBase + held;
        block = cursor = 0;
        phase = 1;
        buildExpressions();
    }

    /** Iterative Kosaraju; dependency edges are visited in reverse component order. */
    private void buildBlocks() {
        var edges = new ArrayList<List<Integer>>(); var reverse = new ArrayList<List<Integer>>();
        for (int v = 0; v < variables; v++) { edges.add(new ArrayList<>()); reverse.add(new ArrayList<>()); }
        for (int v = 0; v < variables; v++) {
            if (pivot[v] < 0) continue;
            equalities.set(pivot[v]);
            for (int k : rows.get(pivot[v]).terms().keySet()) {
                hit(); if (k != v && pivot[k] >= 0) { edges.get(v).add(k); reverse.get(k).add(v); }
            }
        }
        var seen = new BitSet(); var order = new ArrayList<Integer>();
        int[] stack = new int[variables], position = new int[variables];
        for (int first = 0; first < variables; first++) {
            if (pivot[first] < 0 || seen.get(first)) continue;
            int depth = 0; stack[0] = first; seen.set(first);
            while (depth >= 0) {
                hit(); int v = stack[depth]; var next = edges.get(v);
                if (position[v] < next.size()) { int k = next.get(position[v]++); if (!seen.get(k)) { seen.set(k); stack[++depth] = k; } }
                else { order.add(v); depth--; }
            }
        }
        seen.clear();
        for (int p = order.size() - 1; p >= 0; p--) {
            int first = order.get(p); if (seen.get(first)) continue;
            var members = new ArrayList<Integer>(); int size = 1; stack[0] = first; seen.set(first);
            while (size > 0) {
                hit(); int v = stack[--size]; members.add(v);
                for (int k : reverse.get(v)) { hit(); if (!seen.get(k)) { seen.set(k); stack[size++] = k; } }
            }
            if (members.size() > 1) for (int v : members) inCoupledBlock.set(v);
            members.sort(Integer::compare); blocks.add(members.stream().mapToInt(Integer::intValue).toArray());
        }
        Collections.reverse(blocks);
        if (repairPivots) dependents = reverse;
    }

    private void eliminate(int[] block) {
        if (pivot[block[0]] < 0) return; // removed singleton
        // A singleton pivot is the only negative coefficient of its
        // row. With a nonpositive RHS its value is a nonnegative sum of
        // already constrained components and a nonnegative constant.
        // Do not use this induction inside a coupled block.
        if (block.length == 1 && rows.get(pivot[block[0]]).upper().signum() <= 0)
            nonnegative.set(block[0]);
        if (retained != null && retained.containsKey(block[0])) {
            for (int v : block) {
                hit();
                expressions.put(v, Objects.requireNonNull(retained.remove(v)));
            }
            return;
        }
        if (block.length == 1) {
            int v = block[0];
            var row = rows.get(pivot[v]);
            var value = new LinkedHashMap<Integer, ExactRational>();
            put(value, -1, ExactRational.of(row.upper()));
            for (var t : row.terms().entrySet()) {
                hit();
                if (t.getKey() != v)
                    add(value, expressions.get(t.getKey()), ExactRational.of(t.getValue().negate()));
            }
            // An optional zero-net pivot at a known, constant demand can
            // spend its own stock without introducing a new LP dimension.
            // This supplier has no other net product. The proposed minimum
            // is max(0, demand - stock) / yield. Original integer rows and
            // the physical schedule still decide acceptance.
            if (useFixedStock && value.size() == 1 && value.containsKey(-1)) {
                var originalRow = neutralRows.get(pivot[v]);
                if (originalRow != null) {
                    hit();
                    var negativeNeed = value.get(-1).add(ExactRational.of(originalRow.upper()));
                    if (negativeNeed.signum() >= 0) value.clear();
                    else value.put(-1, negativeNeed);
                }
            }
            divide(value, ExactRational.of(row.terms().get(v)));
            expressions.put(v, value);
            return;
        }
        coupled = new CoupledBlock(block);
    }

    /**
     * Only eliminate members of this SCC. In particular a sparse ring
     * needs no square workspace, and a boundary term must never replace
     * an internal pivot. Substitute the boundary expressions once while
     * reading the triangular system backwards.
     */
    private final class CoupledBlock implements AutoCloseable {
        private final int[] members;
        private final CountBalance matrix;
        private final Map<Integer, ExactRational.LinearSum> sums = new LinkedHashMap<>();
        private int index, scratch;
        private Iterator<Map.Entry<Integer, BigInteger>> terms;
        private CountBalance.Equation equation;
        private boolean triangular;

        CoupledBlock(int[] members) {
            this.members = members;
            var unknown = new BitSet(variables);
            for (int v : members) { hit(); unknown.set(v); }
            matrix = new CountBalance(variables, budget, unknown);
        }

        boolean step() {
            if (!triangular) {
                if (index < members.length) {
                    var source = rows.get(pivot[members[index]]);
                    if (terms == null) {
                        if (!matrix.begin(false, source.upper())) throw new Limit();
                        terms = source.terms().entrySet().iterator();
                    }
                    for (int i = 0; i < 32 && terms.hasNext(); i++) {
                        hit();
                        var t = terms.next();
                        if (!matrix.add(t.getKey(), t.getValue())) throw new Limit();
                    }
                    if (!terms.hasNext()) {
                        terms = null;
                        matrix.end();
                        index++;
                    }
                    return false;
                }
                if (!matrix.step(32)) return false;
                triangular = true;
                index = 0;
                return false;
            }
            if (equation == null) {
                equation = matrix.takeEquation();
                if (equation == null) throw new Limit();
                terms = equation.terms().entrySet().iterator();
                if (equation.rhs().signum() != 0) sum(-1).add(equation.rhs(), ExactRational.ONE);
            }
            if (terms.hasNext()) {
                var t = terms.next();
                if (t.getKey() == equation.subject()) return false;
                var known = expressions.get(t.getKey());
                if (known == null) throw new Limit();
                var multiplier = t.getValue().negate();
                for (var part : known.entrySet()) {
                    hit();
                    sum(part.getKey()).add(multiplier, part.getValue());
                }
                return false;
            }
            var result = new LinkedHashMap<Integer, ExactRational>();
            var divisor = equation.terms().get(equation.subject());
            for (var t : sums.entrySet()) {
                hit();
                put(result, t.getKey(), t.getValue().divide(divisor));
            }
            expressions.put(equation.subject(), result);
            equation = null;
            sums.clear();
            return ++index == members.length;
        }

        private ExactRational.LinearSum sum(int key) {
            var value = sums.get(key);
            if (value != null) return value;
            if (sums.size() >= scratch) {
                reserve(TERM_BYTES);
                scratch++;
            }
            sums.put(key, value = new ExactRational.LinearSum());
            return value;
        }

        @Override public void close() {
            matrix.close();
            long released = (long) scratch * TERM_BYTES;
            memory -= released;
            budget.release(released);
        }
    }

    private void project(ExactLinearProgram.Constraint row) {
        var value = new LinkedHashMap<Integer, ExactRational>();
        for (var t : row.terms().entrySet()) { hit(); add(value, expressions.get(t.getKey()), ExactRational.of(t.getValue())); }
        // A raw capacity can contradict a stock-preserving equality before
        // the later nonnegative-pivot check. Relax that optional equality,
        // rather than rejecting a physically funded use of existing stock.
        int constants = value.containsKey(-1) ? 1 : 0;
        if (value.size() == constants && value.getOrDefault(-1, ExactRational.ZERO)
                .compareTo(ExactRational.of(row.upper())) > 0 && releaseNeutral(row.terms().keySet())) return;
        constrain(value, row.upper());
    }

    private boolean releaseNeutral(Collection<Integer> roots) {
        if (neutralRows.isEmpty()) return false;
        long bytes = 256L + 40L * variables;
        if (!budget.tryReserve(bytes)) throw new Limit();
        int variable;
        try {
            var changed = new BitSet(variables);
            nearestNeutral(roots, new BitSet(variables), new ArrayDeque<>(), changed, true);
            variable = changed.nextSetBit(0);
        } finally { budget.release(bytes); }
        if (variable < 0) return false;
        budget.note("count_demand_stock_release", "variable=" + variable + "; row=" + pivot[variable]);
        releasePivot(variable);
        return true;
    }

    // Follow each conflicting branch only as far as its first optional
    // inventory assumption. A shared ancestor is released once. Continuing
    // past that boundary would make an entire chain free at the same time.
    private void nearestNeutral(Collection<Integer> roots, BitSet seen, ArrayDeque<Integer> pending,
                                BitSet changed, boolean first) {
        for (int root : roots) {
            hit();
            if (!seen.get(root)) { seen.set(root); pending.addLast(root); }
        }
        while (!pending.isEmpty()) {
            hit();
            int v = pending.removeFirst(), r = pivot[v];
            if (r < 0) continue;
            if (neutralRows.containsKey(r)) {
                changed.set(v);
                if (first) return;
                continue;
            }
            for (int k : rows.get(r).terms().keySet()) {
                hit();
                if (!seen.get(k)) { seen.set(k); pending.addLast(k); }
            }
        }
    }

    private boolean releaseNumericalAssumption(double[] dual) {
        if (dual == null || dual.length != reduced.size() || neutralRows.isEmpty()) return false;
        // Release the nearest optional assumptions on each nonzero ray
        // branch. Each pass removes pivots, never adds them back. The ray
        // directs the relaxation but cannot rule out any original solution.
        long bytes = 512L + 40L * variables;
        if (!budget.tryReserve(bytes)) throw new Limit();
        try {
            var changed = new BitSet(variables);
            var seen = new BitSet(variables);
            var pending = new ArrayDeque<Integer>();
            for (int i = 0; i < dual.length; i++) {
                hit();
                if (!Double.isFinite(dual[i]) || dual[i] == 0) continue;
                var roots = projectedRoots.get(reduced.get(i).key());
                if (roots != null) nearestNeutral(roots, seen, pending, changed, false);
            }
            if (changed.isEmpty()) return false;
            budget.note("count_demand_stock_release", "numerical; pivots=" + changed.cardinality());
            boolean rebuild = !useFixedStock;
            useFixedStock = true;
            releasePivots(changed, rebuild);
            return true;
        } finally { budget.release(bytes); }
    }

    private void constrain(Map<Integer, ExactRational> terms, BigInteger upper) {
        var constant = terms.remove(-1); var bound = ExactRational.of(upper);
        if (constant != null) bound = bound.subtract(constant);
        if (terms.isEmpty()) { if (bound.signum() < 0) throw new Limit(); return; }
        BigInteger denominator = bound.denominator();
        for (var v : terms.values()) { hit(); denominator = lcm(denominator, v.denominator()); }
        Map<Integer, BigInteger> integers = new LinkedHashMap<>(); BigInteger common = BigInteger.ZERO;
        for (var t : terms.entrySet()) {
            hit(); BigInteger a = scaled(t.getValue(), denominator); bounded(a);
            integers.put(freeIndex[t.getKey()], a);
            if (!common.equals(BigInteger.ONE)) common = CheckedAmounts.gcd(common, a);
        }
        BigInteger b = scaled(bound, denominator);
        if (common.signum() == 0) throw new Limit();
        BigInteger divisor = common;
        if (!divisor.equals(BigInteger.ONE)) {
            integers.replaceAll((k, v) -> CheckedAmounts.quotient(v, divisor));
            b = CheckedAmounts.floorDiv(b, common);
        }
        bounded(b);
        var shape = new ExactLinearProgram.RowKey(integers);
        BigInteger old = projected.get(shape);
        // Keep one immutable coefficient map for both the row index
        // and the LP, including when a tighter RHS replaces the row.
        if (old == null) shape = new ExactLinearProgram.Constraint(integers, b).key();
        if (!neutralRows.isEmpty() && (old == null || b.compareTo(old) < 0)) {
            Collection<Integer> roots = phase == 2 ? rows.get(cursor - 1).terms().keySet() : List.of(cursor - 1);
            reserve(128L + 32L * roots.size());
            projectedRoots.put(shape, List.copyOf(roots));
        }
        if (old == null) {
            reserve(128L + 192L * integers.size());
            entries += integers.size();
            projected.put(shape, b);
        }
        else if (b.compareTo(old) < 0) projected.put(shape, b);
        if (!denseFits() && !sparseFits()) throw new Limit();
    }

    private boolean denseFits() {
        return CountNumericRelaxation.fitsDense(free.size(), projected.size(), budget.memoryLimitBytes());
    }

    private boolean sparseFits() {
        return CountSparseRelaxation.canStart(free.size(), projected.size(), entries, budget.memoryLimitBytes());
    }

    private void finishProjection() {
        reduced = projected.entrySet().stream().map(e -> new ExactLinearProgram.Constraint(e.getKey().terms(), e.getValue())).toList();
        var sum = new LinkedHashMap<Integer, ExactRational>();
        // The objective may have more support than an individual expression.
        for (var e : expressions.values()) for (var t : e.entrySet()) {
            hit(); if (t.getKey() < 0) continue;
            var old = sum.getOrDefault(t.getKey(), ExactRational.ZERO);
            if (!sum.containsKey(t.getKey())) reserve(768);
            sum.put(t.getKey(), old.subtract(t.getValue()));
        }
        BigInteger denominator = BigInteger.ONE;
        for (var value : sum.values()) { hit(); denominator = lcm(denominator, value.denominator()); }
        costs = new BigInteger[free.size()]; Arrays.fill(costs, BigInteger.ZERO);
        for (var t : sum.entrySet()) {
            hit();
            int index = freeIndex[t.getKey()];
            costs[index] = scaled(t.getValue(), denominator);
            bounded(costs[index]);
        }
        budget.note("count_demand_projection", "compiled; variables=" + variables + "; projected=" + free.size() + "; rows=" + reduced.size());
    }

    private void restore(double[] point) {
        if (point.length != free.size()) throw new Limit();
        var values = new ExactRational[point.length];
        for (int i = 0; i < point.length; i++) {
            hit(); if (!Double.isFinite(point[i])) throw new Limit();
            BigDecimal number = BigDecimal.valueOf(point[i]); int scale = number.scale();
            if (Math.abs(scale) > 256) throw new Limit();
            values[i] = scale >= 0 ? new ExactRational(number.unscaledValue(), BigInteger.TEN.pow(scale)) :
                    ExactRational.of(number.unscaledValue().multiply(BigInteger.TEN.pow(-scale)));
        }
        counts = new BigInteger[variables]; Arrays.fill(counts, BigInteger.ZERO);
        // Only a wide proposal gets a second corner. Collect the coordinates
        // that actually round in both directions after exact clipping.
        var rounded = !repairPivots || free.isEmpty() ? null : new BitSet(variables);
        for (var entry : expressions.entrySet()) {
            var sum = ExactRational.ZERO;
            for (var t : entry.getValue().entrySet()) {
                hit(); sum = sum.add(t.getKey() < 0 ? t.getValue() : t.getValue().multiply(values[freeIndex[t.getKey()]]));
            }
            hit(); int v = entry.getKey();
            BigInteger proposed = sum.signum() <= 0 ? BigInteger.ZERO : sum.ceil();
            if (rounded != null && !sum.denominator().equals(BigInteger.ONE) &&
                    proposed.compareTo(low[v]) > 0 && (high[v] == null || proposed.compareTo(high[v]) <= 0))
                rounded.set(v);
            // These bounds come from exact propagation of the original rows.
            // A numerical point just above an integer capacity must not seed
            // an irreversible overrun in the increment-only repair. Clipping
            // is only a candidate choice; every original row is still checked.
            proposed = proposed.max(low[v]);
            if (high[v] != null) proposed = proposed.min(high[v]);
            counts[v] = proposed; bounded(counts[v]);
        }
        // Materialization is complete. Neither repair needs the rational
        // expressions, the equality transform, or a second LP solve.
        projectedRows = reduced.size();
        reduced = null;
        costs = null;
        expressions.clear();
        projected.clear(); entries = 0;
        projectedRoots.clear();
        dependents = null;
        freeIndex = null;
        budget.release(memory - projectionBase);
        memory = projectionBase;
        if (rounded != null && !rounded.isEmpty()) {
            long bytes = 64L + 208L * variables;
            if (budget.tryReserve(bytes)) {
                memory += bytes;
                floorSeed = counts.clone();
                for (int v = rounded.nextSetBit(0); v >= 0; v = rounded.nextSetBit(v + 1)) {
                    hit();
                    floorSeed[v] = counts[v].subtract(BigInteger.ONE);
                }
            }
        }
        // A later retry can use this exact point after releasing all
        // projection storage. Keep its original 1024-bit count space paid.
        long bytes = 64L + 208L * variables;
        if (!roundingGuard && budget.tryReserveSpare(bytes)) {
            roundingSeedMemory = bytes;
            roundingSeed = counts.clone();
        }
        beginRepair();
    }

    /** Try an increment to a previously checked point after a goal changes.
     * No old bound, balance, row price or activation is assumed valid. */
    CountDemandProjection repairFrom(BigInteger[] seed) {
        if (done) return this;
        visitStart = budget.threadTicks();
        try {
            if (phase != 0 || seed.length != variables) throw new IllegalArgumentException("Invalid repair origin");
            adjusting = true;
            discardActivity();
            beginOriginalRepair(seed);
            phase = 5;
        } catch (Limit ignored) { done = true; }
        catch (RuntimeException | Error error) { close(); throw error; }
        finally { work += charges.add(budget, visitStart); }
        return this;
    }

    private void beginOriginalRepair(BigInteger[] seed) {
        counts = seed.clone();
        canonical = new int[variables];
        for (int i = 0; i < variables; i++) {
            hit();
            if (counts[i].signum() < 0) throw new Limit();
            bounded(counts[i]);
            canonical[i] = i;
        }
        beginRepair();
    }

    /** Once the first corner passes physical checks, its owner may
     * also ask for a cheaper bill. The first plan stays with the owner. */
    boolean compareFloor() {
        if (result == null || comparing) return false;
        if (repairingFeedback) {
            // The owner has retained this corner as a physical plan. The
            // affine alternative can still improve a non-empty supply bill.
            leaveFeedbackRepair();
        } else {
            if (floorSeed == null) return false;
            phase = 8;
        }
        result = null;
        done = false;
        comparing = true;
        return true;
    }

    private void restoreFloor() {
        // The rows and canonical producers do not change with the seed.
        if (tail != null) tail.rewind();
        counts = floorSeed;
        floorSeed = null;
        repairOrder = null;
        feedbackCost = null;
        sweep = null;
        sweepTried = false;
        beginRepair();
    }

    private void beginRepair() {
        orbit.close();
        debts = new BigInteger[original.size()]; queue.clear(); queued.clear();
        long indexBytes = 64L + 12L * original.size();
        if (phase == REPAIR_FEEDBACK) {
            if (!budget.tryReserveSpare(indexBytes)) throw new Limit();
            memory += indexBytes;
        } else reserve(indexBytes);
        supplier = new int[original.size()];
        gain = new double[original.size()];
        for (int r = 0; r < original.size(); r++) {
            var row = original.get(r); BigInteger value = row.upper().negate();
            // After substitution several producers may denote the same
            // column. Score only genuine choices. The normalization still
            // includes every coefficient of the original inequality.
            int producer = -1;
            double largest = 1;
            for (var t : row.terms().entrySet()) {
                hit();
                int v = t.getKey();
                var a = t.getValue();
                value = CountBounds.addProduct(value, a, counts[v]);
                if (a.signum() < 0) {
                    if (canonical[v] == v) producer = producer == -1 ? v : -2;
                    largest = Math.max(largest, -a.doubleValue());
                }
            }
            supplier[r] = producer;
            if (producer == -2) {
                // A forced sweep requires a unique supplier on every row,
                // even for a residual point with no affine coordinates.
                mixed = true;
            }
            gain[r] = largest;
            debts[r] = value; if (value.signum() > 0) enqueue(r);
        }
        if (!queue.isEmpty() && mixed) {
            long bytes = 256L + 12L * original.size();
            if (phase == REPAIR_FEEDBACK ? budget.tryReserveSpare(bytes) : budget.tryReserve(bytes)) {
                memory += bytes;
                feedbackCost = new CountRepairFeedback(original, supplier, debts, this::hit);
            }
        }
        if (!queue.isEmpty() && sharedOutputs && !free.isEmpty() && stalled()) repairOrder = new RepairOrder();
    }

    /**
     * A multi-output source can pay a second demand before it reaches
     * the alternatives queue. Accumulate the forced demands in SCC order,
     * then serve the free and shared suppliers. Defer earlier components
     * to the next pass so a tight feedback loop cannot starve other rows.
     */
    private final class RepairOrder {
        final int[] position, rowAt;
        int cursor;

        RepairOrder() {
            int n = original.size();
            reserve(256L + 8L * (variables + n + 2));
            position = new int[n];
            rowAt = new int[n];
            int[] rank = new int[variables];
            Arrays.fill(rank, blocks.size());
            int[] starts = new int[blocks.size() + 2];
            int group = 0;
            for (var component : blocks) {
                for (int v : component) { hit(); if (pivot[v] >= 0) rank[v] = group; }
                group++;
            }
            for (int r = 0; r < n; r++) {
                hit();
                position[r] = supplier[r] < 0 ? group + 1 : rank[supplier[r]];
                starts[position[r]]++;
            }
            int offset = 0;
            for (int i = 0; i < starts.length; i++) {
                hit();
                int count = starts[i];
                starts[i] = offset;
                offset += count;
            }
            for (int r = 0; r < n; r++) {
                hit();
                position[r] = starts[position[r]]++;
                rowAt[position[r]] = r;
            }
            queued.clear();
            while (!queue.isEmpty()) { hit(); queued.set(position[queue.removeFirst()]); }
        }

        int next() {
            int index = queued.nextSetBit(cursor);
            if (index < 0) index = queued.nextSetBit(0);
            queued.clear(index);
            cursor = index + 1;
            return rowAt[index];
        }
    }

    private CountTailOrder tail;
    private boolean tailTried;

    private boolean defer(int row) { return tail != null && tail.deferred(supplier[row]); }

    private RepairOrder repairOrder;
    private ForcedSweep sweep;
    private boolean sweepTried, adjusting, mixed, mixedSurplus;
    private CountRepairFeedback feedbackCost;

    /**
     * A closed block may need many rounds of unit repairs. With one
     * supplier per row, positive debt forces that supplier to increase.
     * Raise each such variable once, recording the debt just before its
     * move. A second identical sequence is forced while each recorded
     * debt stays positive. Across k repeats that debt is
     *
     *     recorded + k * (end - start)
     *
     * so the earliest zero gives an exact stopping point. This holds
     * for partial rounds too. Only the actual change is used to skip;
     * the full-round estimate below only orders the queue. All changes
     * belong to this rounded candidate, never to global lower bounds.
     */
    private final class ForcedSweep {
        int rounds, jumps;
        final BigInteger[] start = new BigInteger[debts.length];
        final BigInteger[] recorded = new BigInteger[debts.length];
        final BigInteger[] loss = new BigInteger[debts.length];
        final BigInteger[] priority = new BigInteger[debts.length];
        final BitSet moved = new BitSet(variables);
        final TreeSet<Integer> ready = new TreeSet<>(Comparator
                .<Integer, BigInteger>comparing(i -> priority[i], Comparator.nullsFirst(Comparator.reverseOrder()))
                .thenComparingInt(Integer::intValue));

        ForcedSweep() {
            queue.clear();
            queued.clear();
            for (int r = 0; r < debts.length; r++) {
                hit();
                if (supplier[r] == -2) throw new Limit();
                var delta = BigInteger.ZERO;
                for (var t : original.get(r).terms().entrySet()) {
                    hit();
                    int v = t.getKey();
                    if (canonical[v] == v) delta = delta.subtract(t.getValue());
                }
                loss[r] = delta;
                start[r] = debts[r];
                offer(r);
            }
        }

        private void offer(int r) {
            if (debts[r].signum() <= 0) return;
            if (supplier[r] < 0) throw new Limit();
            if (moved.get(supplier[r])) return;
            // A row losing no debt in a full round can lead indefinitely.
            // Prefer generous margins so later rows collect more demand.
            priority[r] = loss[r].signum() <= 0 ? null :
                    debts[r].subtract(BigInteger.ONE).divide(loss[r]);
            ready.add(r);
        }

        boolean step() {
            if (!ready.isEmpty()) {
                int r = ready.pollFirst(), v = supplier[r];
                if (moved.get(v)) return false;
                moved.set(v);
                recorded[r] = debts[r];
                for (var edge : columns.get(v)) {
                    hit();
                    int i = edge.row();
                    if (debts[i].signum() > 0) ready.remove(i);
                    debts[i] = debts[i].add(edge.coefficient());
                    offer(i);
                }
                return false;
            }
            if (moved.isEmpty()) return true;
            BigInteger extra = null;
            for (int i = 0; i < debts.length; i++) {
                hit();
                if (recorded[i] == null) continue;
                if (start[i].compareTo(debts[i]) > 0) {
                    var bound = recorded[i].subtract(BigInteger.ONE).divide(start[i].subtract(debts[i]));
                    extra = extra == null ? bound : extra.min(bound);
                }
                recorded[i] = null;
            }
            // An indefinitely repeatable forced sequence has no finite
            // completion above this point. Decline only this proposal.
            if (extra == null) throw new Limit();
            rounds++;
            if (extra.signum() > 0) jumps++;
            var stride = extra.add(BigInteger.ONE);
            for (int v = moved.nextSetBit(0); v >= 0; v = moved.nextSetBit(v + 1)) {
                hit();
                counts[v] = counts[v].add(stride);
                bounded(counts[v]);
                if (!roundingGuard && high[v] != null && counts[v].compareTo(high[v]) > 0) throw new Limit();
            }
            moved.clear();
            for (int i = 0; i < debts.length; i++) {
                hit();
                if (extra.signum() != 0 && debts[i] != start[i])
                    debts[i] = CountBounds.addProduct(debts[i], debts[i].subtract(start[i]), extra);
                start[i] = debts[i];
                offer(i);
            }
            return ready.isEmpty();
        }
    }

    private void repair(int row) {
        if (debts[row].signum() <= 0) return;
        updates++;
        if (orbit.repeats(row, debts, queue, queued)) throw new Limit();
        int best = -1, bestDebts = Integer.MAX_VALUE; double bestWeight = Double.POSITIVE_INFINITY;
        BigInteger runs = null;
        boolean bestReturns = false;
        if (supplier[row] >= 0) {
            hit();
            best = supplier[row];
            runs = CheckedAmounts.ceilDiv(debts[row], original.get(row).terms().get(best).negate());
        } else for (var source : original.get(row).terms().entrySet()) {
            hit();
            int v = source.getKey();
            if (source.getValue().signum() >= 0 || canonical[v] != v) continue;
            var output = source.getValue().negate();
            var extra = CheckedAmounts.ceilDiv(debts[row], output);
            int negative = 0;
            double weight = 0;
            boolean cyclicLoss = false;
            for (var e : columns.get(v)) {
                hit();
                BigInteger after = CountBounds.addProduct(debts[e.row()], e.coefficient(), extra);
                if (after.signum() <= 0) continue;
                orbit.read(e.row());
                if (++negative > bestDebts && !bestReturns) break;
                if (!cyclicLoss && feedbackCost != null && e.coefficient().signum() > 0)
                    cyclicLoss = feedbackCost.directLoss(row, output, e.row(), e.coefficient());
                weight += after.doubleValue() / gain[e.row()];
            }
            if (negative > bestDebts && !bestReturns) continue;
            if (!cyclicLoss && feedbackCost != null) cyclicLoss = feedbackCost.pathLoss(row, v, output, orbit);
            boolean cheaper = negative < bestDebts || negative == bestDebts &&
                    (weight < bestWeight || weight == bestWeight && (runs == null || extra.compareTo(runs) < 0));
            if (best < 0 || (bestReturns != cyclicLoss ? bestReturns : cheaper)) {
                best = v; runs = extra; bestDebts = negative; bestWeight = weight; bestReturns = cyclicLoss;
            }
        }
        if (best < 0) {
            if (floorSeed == null || supplier[row] != -1) throw new Limit();
            // Only increases are possible on this path. A row without
            // a producer cannot be repaired by any more increases. Keep
            // the same LP basis, restart from its other integer corner,
            // and let the ordinary repair restore actual batch demands.
            budget.note("count_demand_rounding", "retry_floor; exhausted_material_row=" + row);
            phase = 8;
            return;
        }
        counts[best] = counts[best].add(runs); bounded(counts[best]);
        for (var e : columns.get(best)) {
            hit(); debts[e.row()] = CountBounds.addProduct(debts[e.row()], e.coefficient(), runs);
            if (debts[e.row()].signum() > 0) {
                if (feedbackCost != null && e.coefficient().signum() > 0) feedbackCost.raised(e.row(), row, updates);
                if (!defer(e.row())) enqueue(e.row());
            }
        }
    }

    private void add(Map<Integer, ExactRational> target, Map<Integer, ExactRational> source, ExactRational factor) {
        if (source == null) throw new Limit();
        for (var t : source.entrySet()) { hit(); put(target, t.getKey(), target.getOrDefault(t.getKey(), ExactRational.ZERO).add(t.getValue().multiply(factor))); }
    }
    private void put(Map<Integer, ExactRational> target, int key, ExactRational value) {
        if (value.signum() == 0) { target.remove(key); return; }
        if (!target.containsKey(key)) reserve(TERM_BYTES);
        target.put(key, value);
    }
    private void divide(Map<Integer, ExactRational> row, ExactRational divisor) {
        for (var t : row.entrySet()) { hit(); t.setValue(t.getValue().divide(divisor)); }
    }
    private static BigInteger scaled(ExactRational value, BigInteger denominator) {
        var d = value.denominator();
        if (d.equals(denominator)) return value.numerator();
        var factor = CheckedAmounts.quotient(denominator, d);
        return value.numerator().equals(BigInteger.ONE) ? factor : value.numerator().multiply(factor);
    }

    private static BigInteger lcm(BigInteger a, BigInteger b) {
        BigInteger next;
        if (a.equals(b) || b.equals(BigInteger.ONE)) next = a;
        else if (a.equals(BigInteger.ONE)) next = b;
        else {
            var gcd = CheckedAmounts.gcd(a, b);
            next = gcd.equals(b) ? a : gcd.equals(a) ? b : CheckedAmounts.quotient(a, gcd).multiply(b);
        }
        bounded(next); return next;
    }
    private static void bounded(BigInteger value) { if (value.bitLength() > 1024) throw new Limit(); }
    private void enqueue(int row) {
        if (repairOrder != null) queued.set(repairOrder.position[row]);
        else if (!queued.get(row)) { queued.set(row); queue.addLast(row); }
    }
    private int pop() { int row = queue.removeFirst(); queued.clear(row); return row; }
    private void hit() {
        budget.check();
    }
    private void reserve(long bytes) { if (!budget.tryReserve(bytes)) throw new Limit(); memory += bytes; }
    BigInteger[] result() { return result; }
    long work() { return work; }

    private boolean retryRounding() {
        // Keep every previously successful candidate unchanged. Only a failed
        // integer restoration may try this interior point, once, with the
        // same account. Failure of the stricter rows proves nothing about the
        // original model; both repair and final validation still use original.
        if (adjusting || roundingGuard || roundingRetry != null || counts == null || phase < 5) return false;
        try {
            var active = new BitSet(variables);
            for (int v = 0; v < variables; v++) {
                hit(); if (counts[v].signum() > 0) active.set(v);
            }
            if (active.isEmpty()) return false;
            clearWorkspace();
            budget.note("count_demand_rounding", "retry_with_consumer_slack; active=" + active.cardinality());
            roundingRetry = new CountDemandProjection(variables, original, budget, repairPivots, active);
            roundingRetry.relaxedStock = relaxedStock;
            relaxedStock = null;
            return true;
        } catch (Limit | ExactRational.PrecisionLimit ignored) { return false; }
    }

    private void clearWorkspace() {
        orbit.close();
        if (coupled != null) { coupled.close(); coupled = null; }
        numeric.close(); budget.release(memory); memory = 0;
        columns.clear(); rows.clear(); blocks.clear(); queue.clear(); expressions.clear(); projected.clear(); entries = 0; projectedRoots.clear();
        retained = null;
        dependents = null;
        inCoupledBlock.clear();
        neutralRows.clear(); budget.release(neutralMemory); neutralMemory = 0;
        free.clear(); reduced = null; costs = null; canonical = pivot = freeIndex = null;
        feedback = null;
        repairingFeedback = false;
        tail = null;
        repairOrder = null;
        feedbackCost = null;
        sweep = null;
        demand = null;
        supplier = cause = null;
        activityBytes = 0;
        gain = null;
        floorSeed = null;
        low = high = debts = endpoint = counts = null; proposal = original;
    }

    @Override public void close() {
        if (roundingRetry != null) roundingRetry.close(); roundingRetry = null;
        if (residual != null) residual.close(); residual = null;
        budget.release(roundingSeedMemory); roundingSeedMemory = 0; roundingSeed = null;
        clearWorkspace(); done = true;
    }
}
