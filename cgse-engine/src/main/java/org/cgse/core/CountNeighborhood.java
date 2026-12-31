// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Relaxation-enforced neighborhoods, following SCIP's RENS heuristic. Integral
 * LP coordinates are initially fixed, fractional ones get floor/ceil domains.
 * Later neighborhoods release connected coordinates. Only verified witnesses
 * escape; failure of a restricted neighborhood proves nothing about the order.
 */
final class CountNeighborhood implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final ExactRational[] point;
    private final PlanningBudget budget;
    private final List<Integer> release = new ArrayList<>();
    private final List<Integer> relax = new ArrayList<>();
    private CountCdcl search;
    private CountLcg relaxedSearch;
    private CountFeasibilityPump pump;
    private CountDomainSearch incumbentSearch;
    private ExactLinearProgram.Constraint improvement;
    private BigInteger[] incumbent, operationCosts;
    private int incumbentAttempt;
    private long memory, work;
    private int attempt;
    private int relaxedAttempt;
    private BigInteger[] counts;
    private boolean complete;
    private boolean wideDomains;
    private AnytimeQueue portfolio;
    private AnytimeQueue.Ticket binaryArm, relaxedArm, pumpArm;
    private BitSet failureRegion;
    private final List<Integer> repairMoves = new ArrayList<>();
    private int repairMove;
    private CountLcg failureSearch;
    private CountRepairDomains repair;

    /** Candidate-only neighborhoods of a failed executable ordering, in the caller's coordinates. */
    CountNeighborhood failureRegion(BitSet region) {
        if (complete) return this;
        long before = budget.threadTicks();
        try {
            failureRegion = (BitSet) region.clone();
            failureRegion.clear(lower.length, Math.max(lower.length, failureRegion.length()));
            // New seed suppliers first, then decreasing/increasing used sources.
            for (int pass = 0; pass < 2; pass++) for (int i = failureRegion.nextSetBit(0); i >= 0; i = failureRegion.nextSetBit(i + 1)) {
                budget.check();
                if (!point[i].integral()) throw new IllegalArgumentException("Nonintegral failed schedule");
                BigInteger value = point[i].numerator();
                if ((value.signum() == 0) != (pass == 0)) continue;
                if (value.compareTo(lower[i]) > 0) repairMoves.add(-i - 1);
                if (upper[i] == null || value.compareTo(upper[i]) < 0) repairMoves.add(i + 1);
            }
            return this;
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        } finally {
            work += charges.add(budget, before);
        }
    }

    /** The proposed count vector failed downstream; keep the other local moves available. */
    void rejectFailureCandidate() {
        if (failureRegion == null || counts == null) throw new IllegalStateException("No failure-region candidate");
        counts = null;
        complete = false;
    }

    private void initializePortfolio() {
        portfolio = new AnytimeQueue(budget);
        binaryArm = portfolio.add(CountCdcl.class);
        if (wideDomains) relaxedArm = portfolio.add(CountLcg.class);
        pumpArm = portfolio.add(CountFeasibilityPump.class);
    }

    CountNeighborhood incumbent(BigInteger[] values, BigInteger[] costs) {
        if (!complete && values != null && values.length == lower.length) {
            improvement = null;
            incumbent = values.clone();
            operationCosts = costs.clone();
        }
        return this;
    }

    CountNeighborhood(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                      ExactRational[] point, PlanningBudget budget) {
        this.rows = rows;
        this.lower = lower;
        this.upper = upper;
        this.point = point;
        this.budget = budget;
        if (point == null) {
            complete = true;
            return;
        }
        // Includes the three optional scheduling arms and their retained observations.
        long bytes = 2048L + 384L * lower.length + 16L * rows.size();
        if (!budget.tryReserve(bytes)) {
            complete = true;
            return;
        }
        memory = bytes;
    }

    // Only the leading coordinates can be released in these neighborhoods.
    // Insert them as we scan, without sorting the full variable space.
    private final class Ranking {
        private final long[] connections = new long[lower.length];
        private final Comparator<Integer> score = Comparator.<Integer>comparingLong(i -> -connections[i]);
        private final Comparator<Integer> fixed = score.thenComparingInt(i -> i);
        private final Comparator<Integer> loose = score.thenComparingInt(i -> point[i].integral() ? 1 : 0)
                .thenComparingInt(i -> i);
        private int row, variable;
        private Iterator<Integer> terms;
        private boolean fractional, adding;

        private void retain(List<Integer> order, Comparator<Integer> comparator, int id, int width) {
            int position = ~Collections.binarySearch(order, id, comparator);
            if (position >= width) return;
            order.add(position, id);
            if (order.size() > width) order.remove(width);
        }

        boolean step() {
            do {
                budget.check();
                if (row < rows.size()) {
                    var ids = rows.get(row).terms().keySet();
                    if (terms == null) terms = ids.iterator();
                    if (terms.hasNext()) {
                        int id = terms.next();
                        if (adding) connections[id] += fractional ? 4 : 1;
                        else fractional |= !point[id].integral();
                    }
                    if (!terms.hasNext()) {
                        if (adding || ids.isEmpty()) {
                            row++;
                            terms = null;
                            fractional = adding = false;
                        } else {
                            adding = true;
                            terms = ids.iterator();
                        }
                    }
                } else if (variable < lower.length) {
                    int i = variable++;
                    if (lower[i].equals(upper[i])) continue;
                    retain(relax, loose, i, 32);
                    wideDomains |= upper[i] == null || upper[i].subtract(lower[i]).compareTo(BigInteger.ONE) > 0;
                    if (point[i].integral()) retain(release, fixed, i, 24);
                } else return true;
            } while (!budget.yieldRequested());
            return false;
        }
    }

    private Ranking ranking;

    boolean step() {
        if (complete) return true;
        long before = budget.threadTicks();
        try {
            if (failureRegion == null && portfolio == null) {
                if (ranking == null) ranking = new Ranking();
                if (!ranking.step()) return false;
                ranking = null;
                initializePortfolio();
            }
            budget.check();
            if (failureRegion != null) return repairFailure();
            if (incumbent != null && incumbentAttempt < 3) return improveIncumbent();
            var ticket = portfolio.select();
            if (ticket == null) return finish("neighborhoods_unresolved");
            try (var turn = ticket.begin()) {
                if (ticket == binaryArm) stepBinary(turn);
                else if (ticket == relaxedArm) relaxDomains(turn);
                else stepPump(turn);
                return complete;
            }
        } finally { work += charges.add(budget, before); }
    }

    private boolean repairFailure() {
        if (failureSearch == null && repair == null) {
            if (repairMove >= repairMoves.size())
                return finish("failure_region_unresolved; moves=" + repairMove);
            BigInteger[] low = lower.clone(), high = upper.clone();
            BitSet fixed = new BitSet(low.length);
            for (int i = 0; i < low.length; i++) {
                budget.check();
                if (point[i].numerator().compareTo(low[i]) < 0 || high[i] != null && point[i].numerator().compareTo(high[i]) > 0)
                    return finish("point_outside_domain");
                if (!failureRegion.get(i)) {
                    low[i] = high[i] = point[i].numerator();
                    fixed.set(i);
                }
            }
            int move = repairMoves.get(repairMove++), id = Math.abs(move) - 1;
            // This speculative bound guarantees a DIFFERENT candidate, without
            // learning an exclusion for the old vector or the original request.
            if (move > 0) low[id] = point[id].numerator().add(BigInteger.ONE);
            else high[id] = point[id].numerator().subtract(BigInteger.ONE);
            repair = new CountRepairDomains(rows, lower, upper, low, high, fixed, budget);
        }
        if (repair != null) {
            if (!repair.step()) return false;
            var low = repair.lower;
            var high = repair.upper;
            repair.close();
            repair = null;
            failureSearch = new CountLcg(rows, low, high, budget);
        }
        if (!failureSearch.step()) return false;
        counts = failureSearch.counts();
        failureSearch.close();
        failureSearch = null;
        if (counts != null) {
            return finish("failure_region_candidate; released=" + failureRegion.cardinality() + "; move=" + repairMove);
        }
        // A restricted UNSAT or cutoff has no negative meaning outside this move.
        return false;
    }

    private void stepBinary(AnytimeQueue.Turn turn) {
        if (search == null) {
            BigInteger[] low = lower.clone(), high = upper.clone();
            Set<Integer> free = new HashSet<>(release.subList(0, Math.min(release.size(), attempt * 8)));
            for (int i = 0; i < low.length; i++) {
                budget.check();
                BigInteger l = point[i].floor(), h = point[i].ceil();
                if (point[i].integral() && free.contains(i)) {
                    boolean canUp = upper[i] == null || h.compareTo(upper[i]) < 0;
                    boolean canDown = l.compareTo(lower[i]) > 0;
                    if (canUp && (!canDown || attempt % 2 == 1)) h = h.add(BigInteger.ONE);
                    else if (canDown) l = l.subtract(BigInteger.ONE);
                }
                low[i] = l.max(lower[i]);
                high[i] = upper[i] == null ? h : h.min(upper[i]);
                if (high[i].compareTo(low[i]) < 0) {
                    finish("point_outside_domain");
                    return;
                }
            }
            search = new CountCdcl(rows, low, high, budget);
        }
        if (!search.step()) return;
        counts = search.counts();
        if (counts != null || search.infeasible()) turn.progress();
        search.close();
        search = null;
        attempt++;
        if (attempt == 4) binaryArm.finish();
        if (counts != null) finish("verified_witness");
    }

    private void stepPump(AnytimeQueue.Turn turn) {
        if (pump == null) pump = new CountFeasibilityPump(rows, lower, upper, point, budget);
        if (!pump.step()) return;
        counts = pump.counts();
        pump.close();
        pump = null;
        pumpArm.finish();
        if (counts != null) {
            turn.progress();
            finish("verified_pump_witness");
        }
    }

    private boolean relaxDomains(AnytimeQueue.Turn turn) {
        // Floor/ceil boxes can contain NO integer solution even when one is
        // only a few steps away. This retained portfolio member releases
        // selected connected coordinates to their actual domains.
        // This includes fractional coordinates, not only integral LP values.
        if (relaxedAttempt >= 2 || !wideDomains) {
            relaxedArm.finish();
            return false;
        }
        if (relaxedSearch == null) {
            BigInteger[] low = lower.clone(), high = upper.clone();
            BitSet free = new BitSet(low.length);
            int size = Math.min(relax.size(), relaxedAttempt == 0 ? 8 : 32);
            for (int i = 0; i < size; i++) free.set(relax.get(i));
            for (int i = 0; i < low.length; i++) {
                budget.check();
                if (free.get(i)) continue;
                low[i] = lower[i].max(point[i].floor());
                high[i] = upper[i] == null ? point[i].ceil() : upper[i].min(point[i].ceil());
                if (high[i].compareTo(low[i]) < 0) return finish("point_outside_domain");
            }
            relaxedSearch = new CountLcg(rows, low, high, budget);
        }
        if (!relaxedSearch.step()) return false;
        counts = relaxedSearch.counts();
        if (counts != null || relaxedSearch.infeasible()) turn.progress();
        if (counts != null) return finish("verified_relaxed_neighborhood; stage=" + relaxedAttempt);
        relaxedAttempt++;
        relaxedSearch.close();
        relaxedSearch = null;
        if (relaxedAttempt >= 2 || relax.size() <= 8) relaxedArm.finish();
        // Failure concerns only this neighborhood. No contradiction escapes.
        return false;
    }

    private boolean improveIncumbent() {
        if (incumbentSearch == null) {
            var constraints = new ArrayList<>(rows);
            var objective = improvement == null ? new LinkedHashMap<Integer, BigInteger>() : null;
            BigInteger bound = BigInteger.ONE.negate();
            BigInteger minimum = BigInteger.ZERO;
            BigInteger[] low = lower.clone(), high = upper.clone();
            Set<Integer> free = new HashSet<>(release.subList(0, Math.min(8, release.size())));
            for (int i = 0; i < low.length; i++) {
                budget.check();
                if (objective != null && operationCosts[i].signum() != 0) {
                    objective.put(i, operationCosts[i]);
                    bound = bound.add(operationCosts[i].multiply(incumbent[i]));
                }
                // Open-ended counts get a local, explicitly speculative domain.
                if (high[i] == null) high[i] = low[i].max(incumbent[i]).add(BigInteger.valueOf(32));
                boolean fix = incumbentAttempt == 0 ? point[i].integral() && point[i].numerator().equals(incumbent[i]) : incumbentAttempt == 1 && !free.contains(i);
                if (fix && incumbent[i].compareTo(low[i]) >= 0 && incumbent[i].compareTo(high[i]) <= 0) low[i] = high[i] = incumbent[i];
                var c = operationCosts[i];
                var base = c.signum() < 0 ? high[i] : low[i];
                if (base.signum() != 0) minimum = minimum.add(c.multiply(base));
            }
            // A strict improvement can spend at most slack above the
            // cheapest corner. Tighten each individual range before expanding
            // its integer values to threshold literals. The budget is local
            // to this neighborhood, including any fixed coordinates.
            if (improvement == null) improvement = new ExactLinearProgram.Constraint(objective, bound);
            var slack = improvement.upper().subtract(minimum);
            if (slack.signum() < 0) {
                incumbentAttempt++;
                return false;
            }
            for (int i = 0; i < low.length; i++) {
                budget.check();
                var c = operationCosts[i];
                if (c.signum() == 0 || low[i].equals(high[i])) continue;
                if (c.abs().compareTo(slack) > 0) {
                    if (c.signum() > 0) high[i] = low[i];
                    else low[i] = high[i];
                } else if (high[i].subtract(low[i]).compareTo(BigInteger.ONE) > 0) {
                    var extent = slack.divide(c.abs());
                    if (c.signum() > 0) high[i] = high[i].min(low[i].add(extent));
                    else low[i] = low[i].max(high[i].subtract(extent));
                }
            }
            constraints.add(improvement);
            // The strict bound accepts any improving witness. In the last
            // neighborhood no column is fixed to the incumbent. Each optional
            // distance literal can then be satisfied by paying its full weight:
            // existentially eliminating all of them leaves exactly the hard rows.
            incumbentSearch = new CountDomainSearch(constraints, low, high, budget);
        }
        if (!incumbentSearch.step()) return false;
        counts = incumbentSearch.counts();
        incumbentSearch.close();
        incumbentSearch = null;
        incumbentAttempt++;
        if (counts != null) return finish("verified_incumbent_neighborhood; stage=" + incumbentAttempt);
        // UNSAT concerns only the bounded neighborhood, never the order.
        return false;
    }

    private boolean finish(String detail) {
        complete = true;
        budget.note("count_neighborhood", detail + "; attempts=" + attempt + "; work=" + work + "; original_domain_retained");
        return true;
    }

    BigInteger[] counts() {
        return counts == null ? null : counts.clone();
    }

    @Override
    public void close() {
        ranking = null;
        if (repair != null) repair.close();
        repair = null;
        if (failureSearch != null) failureSearch.close();
        failureSearch = null;
        if (incumbentSearch != null) incumbentSearch.close();
        incumbentSearch = null;
        if (search != null) search.close();
        if (relaxedSearch != null) relaxedSearch.close();
        relaxedSearch = null;
        if (pump != null) pump.close();
        pump = null;
        search = null;
        budget.release(memory);
        memory = 0;
    }
}
