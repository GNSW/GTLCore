// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Small quantity subproblem portfolio. A stopped backend is never an infeasibility proof. */
final class CountQuickSolve implements AutoCloseable {

    private final PlanningBudget budget;
    private final List<ExactLinearProgram.Constraint> rows;
    private final int variables;
    private final boolean factor;
    private CountBounds bounds;
    private BigInteger[] initialLower, initialUpper;
    private CountReduction reduction;
    private CountPartition partition;
    private CountComponents components;
    private CountSeparator separator;
    private CountNetwork network;
    private CountMeetInMiddle matching;
    private CountBoolean binary;
    private CountDomainSearch domainSearch;
    private CountDecisionDiagram diagram;
    private ExactLinearProgram linear;
    private CountRepairPortfolio repair;
    private CountDiophantine diophantine;
    private CountStructureSearch structural;
    private boolean structureAttempted;
    private CountCongruence congruence;
    private boolean congruenceAttempted;
    private CountLpSearch lpScout;
    private AnytimeQueue portfolio;
    private AnytimeQueue.Ticket ordinary, lp, equation, table, domains, rounding, booleans, sums, parts, buckets;
    private boolean ordinaryStarted, originalBoolean;
    private BigInteger[] counts;
    private int phase;
    private boolean complete, infeasible;
    private boolean trial;
    private long memory;
    private final CountMapping.Archive learned;

    /**
     * Restricted exact-demand trials. Share one row index, and never expose
     * their conflicts or negative conclusions outside the selected face.
     */
    static final class SourceFaces implements AutoCloseable {
        private final PlanningBudget budget;
        private final List<ExactLinearProgram.Constraint> rows;
        private final BigInteger[] lower, upper;
        private final Map<Set<Integer>, BigInteger> known = new HashMap<>();
        private final BitSet used = new BitSet();
        private final List<ExactLinearProgram.Constraint> extra = new ArrayList<>();
        private int row;
        private boolean indexed, upperFace;
        private long memory;
        private CountQuickSolve solving;

        SourceFaces(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                    BigInteger[] upper, PlanningBudget budget) {
            this.rows = rows;
            this.lower = lower;
            this.upper = upper;
            this.budget = budget;
        }

        boolean step() {
            if (solving != null) {
                if (!solving.step()) return false;
                if (solving.counts() != null || upperFace) return true;
                solving.close();
                solving = null;
                upperFace = true;
                used.clear();
                row = 0;
                return false;
            }
            if (memory == 0) {
                long bytes = 1024L + 112L * rows.size() + 144L * lower.length;
                if (!budget.tryReserveSpare(bytes)) return true;
                memory = bytes;
                boolean eligible = false;
                for (int j = 0; j < upper.length; j++) {
                    budget.wordOperations(0, 1);
                    if (wide(j)) { eligible = true; break; }
                }
                if (!eligible) return true;
            }
            if (row < rows.size()) {
                var next = rows.get(row++);
                if (next.terms().size() < 2) return false;
                if (indexed) restrict(next);
                else {
                    for (var v : next.terms().values()) {
                        budget.wordOperations(0, 1);
                        if (!v.equals(BigInteger.ONE)) return false;
                    }
                    known.merge(next.terms().keySet(), next.upper(), BigInteger::min);
                }
                return false;
            }
            if (!indexed) {
                indexed = true;
                row = 0;
                return false;
            }
            if (extra.isEmpty()) return true;
            var candidate = new ArrayList<>(rows);
            candidate.addAll(extra);
            extra.clear();
            solving = new CountQuickSolve(candidate, lower, upper, budget);
            solving.trial = true;
            return false;
        }

        private boolean wide(int id) {
            return upper[id] == null || upper[id].subtract(lower[id]).compareTo(BigInteger.ONE) > 0;
        }

        private void restrict(ExactLinearProgram.Constraint source) {
            if (source.upper().signum() >= 0) return;
            boolean wide = false;
            for (var e : source.terms().entrySet()) {
                budget.wordOperations(0, 1);
                if (!e.getValue().equals(BigInteger.ONE.negate()) || used.get(e.getKey())) return;
                wide |= wide(e.getKey());
            }
            if (!wide) return;
            var keys = source.terms().keySet();
            BigInteger existing = known.get(keys), bound = source.upper().negate();
            if (existing != null && existing.compareTo(bound) <= 0) return;
            if (upperFace) {
                if (existing == null) return;
                extra.add(new ExactLinearProgram.Constraint(source.terms(), existing.negate()));
            } else {
                Map<Integer, BigInteger> reverse = new LinkedHashMap<>();
                keys.forEach(id -> reverse.put(id, BigInteger.ONE));
                extra.add(new ExactLinearProgram.Constraint(reverse, bound));
            }
            keys.forEach(used::set);
        }

        BigInteger[] counts() { return solving == null ? null : solving.counts(); }

        @Override public void close() {
            if (solving != null) solving.close();
            solving = null;
            budget.release(memory);
            memory = 0;
        }
    }

    CountQuickSolve(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget) {
        this(rows, lower, upper, budget, false);
    }

    CountQuickSolve(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget, boolean saturate) {
        this(rows, lower, upper, budget, saturate, true);
    }

    CountQuickSolve(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget, boolean saturate, boolean factor) {
        this.factor = factor;
        learned = new CountMapping.Archive(budget);
        this.budget = budget;
        variables = lower.length;
        long bytes = 1024 + 384L * variables + 16L * rows.size();
        if (!CountBounds.supports(lower) || !budget.tryReserve(bytes)) {
            this.rows = List.of();
            complete = true;
            return;
        }
        memory = bytes;
        this.rows = new ArrayList<>(rows);
        initialLower = lower.clone();
        initialUpper = upper.clone();
        for (int i = 0; i < variables; i++) {
            this.rows.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE.negate()), lower[i].negate()));
            if (upper[i] != null) this.rows.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE), upper[i]));
        }
        try {
            if (saturate) saturate(rows, lower, upper);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    static boolean unitCapacity(ExactLinearProgram.Constraint row, BigInteger[] lower, BigInteger[] upper) {
        if (!row.upper().equals(BigInteger.ONE) || row.terms().size() < 2) return false;
        for (var e : row.terms().entrySet()) {
            int j = e.getKey();
            if (!e.getValue().equals(BigInteger.ONE) || lower[j].signum() != 0 || !BigInteger.ONE.equals(upper[j]))
                return false;
        }
        return true;
    }

    private void saturate(List<ExactLinearProgram.Constraint> source, BigInteger[] lower, BigInteger[] upper) {
        // Disjoint groups use at most one entry per variable, even in a
        // model with many parallel demand rows. Keep their original order.
        BitSet taken = new BitSet();
        var missing = new LinkedHashSet<Set<Integer>>();
        for (var row : source) {
            budget.check();
            if (!unitCapacity(row, lower, upper)) continue;
            var ids = row.terms().keySet();
            if (ids.stream().anyMatch(taken::get)) continue;
            ids.forEach(taken::set);
            missing.add(ids);
        }
        if (missing.isEmpty()) return;
        // A demand already present at the same or a stronger bound does
        // not restrict this subproblem. Do not discard its proofs.
        var negative = BigInteger.ONE.negate();
        for (var row : source) {
            budget.wordOperations(0, 1);
            if (row.upper().signum() >= 0 || row.terms().size() < 2) continue;
            budget.wordOperations(0, row.terms().size());
            if (row.terms().values().stream().allMatch(negative::equals))
                missing.remove(row.terms().keySet());
            if (missing.isEmpty()) return;
        }
        trial = true;
        for (var ids : missing) {
            Map<Integer, BigInteger> reverse = new LinkedHashMap<>();
            for (int id : ids) reverse.put(id, negative);
            rows.add(new ExactLinearProgram.Constraint(reverse, negative));
        }
    }

    boolean step() {
        if (complete) return true;
        budget.check();
        if (portfolio == null) {
            portfolio = new AnytimeQueue(budget);
            ordinary = portfolio.add(CountQuickSolve.class);
            // Preserve an inexpensive unit-clause route in the original
            // coordinates while common reduction prepares its competitors.
            if (CountBoolean.preferred(rows, initialLower, initialUpper, budget)) {
                originalBoolean = true;
                booleans = portfolio.add(CountBoolean.class);
                binary = new CountBoolean(rows, initialLower, initialUpper, budget);
            }
        }
        var ticket = portfolio.select();
        if (ticket == null) return complete = true;
        try (var turn = ticket.begin(); var facts = budget.retained(learned);
                var retained = repair == null ? null : budget.retained(repair)) {
            if (ticket == equation) {
                if (!diophantine.step()) return false;
                ticket.finish();
                var value = diophantine.counts();
                diophantine.close();
                diophantine = null;
                return value != null && finish(value, false);
            }
            if (ticket == buckets) {
                if (!separator.step()) return false;
                ticket.finish();
                var value = separator.counts();
                boolean impossible = separator.infeasible();
                separator.close();
                separator = null;
                return (value != null || impossible) && finish(value, impossible);
            }
            if (ticket == parts) {
                if (!components.step()) return false;
                var value = components.counts();
                boolean impossible = components.infeasible();
                if (value == null && !trial && !impossible &&
                        !learned.collect(components, components::learnedConflicts, this::pullback)) return false;
                ticket.finish();
                components.close();
                components = null;
                return (value != null || impossible) && finish(value, impossible);
            }
            if (ticket == booleans) {
                if (!binary.step()) return false;
                var value = binary.counts();
                boolean impossible = binary.infeasible();
                if (value == null && !trial && !impossible && !originalBoolean &&
                        !learned.collect(binary, binary::learnedConflicts, this::pullback)) return false;
                ticket.finish();
                binary.close();
                binary = null;
                if (value == null && !impossible) return false;
                if (!originalBoolean) return finish(value, impossible);
                counts = value;
                infeasible = impossible && !trial;
                return complete = true;
            }
            if (ticket == sums) {
                if (!partition.step()) return false;
                ticket.finish();
                var value = partition.counts();
                partition.close();
                partition = null;
                return value != null && finish(value, false);
            }
            if (ticket == rounding) {
                if (!repair.step()) return false;
                ticket.finish();
                var value = repair.counts();
                repair.close();
                repair = null;
                return value != null && finish(value, false);
            }
            if (ticket == lp) {
                if (!lpScout.step()) return false;
                ticket.finish();
                var value = lpScout.counts();
                boolean impossible = lpScout.infeasible();
                lpScout.close();
                lpScout = null;
                // LP restores the original coordinates of this subproblem.
                // Expanding this point through reduction again is invalid.
                if (value == null && !impossible) return false;
                counts = value;
                infeasible = impossible && !trial;
                return complete = true;
            }
            if (ticket == table) {
                if (!matching.step()) return false;
                ticket.finish();
                var value = matching.counts();
                boolean impossible = matching.infeasible();
                matching.close();
                matching = null;
                return (value != null || impossible) && finish(value, impossible);
            }
            if (ticket == domains) {
                if (!domainSearch.step()) return false;
                var value = domainSearch.counts();
                boolean impossible = domainSearch.infeasible();
                if (value == null && !trial && !impossible &&
                        !learned.collect(domainSearch, domainSearch::learnedConflicts, this::pullback)) return false;
                ticket.finish();
                domainSearch.close();
                domainSearch = null;
                return (value != null || impossible) && finish(value, impossible);
            }
            return advance();
        }
    }

    private boolean advance() {
        if (phase == 0) {
            if (bounds == null) bounds = CountBounds.propagateInto(initialLower, initialUpper, rows, budget);
            if (!bounds.step()) return false;
            if (bounds.blocked()) return finish(null, true);
            reduction = new CountReduction(rows, initialLower, initialUpper, budget);
            initialLower = initialUpper = null;
            bounds.close();
            bounds = null;
            phase++;
        }
        if (phase == 1) {
            if (!reduction.step()) return false;
            if (reduction.infeasible()) return finish(null, true);
            if (!congruenceAttempted) {
                if (congruence == null) congruence = new CountCongruence(reduction.rows(), reduction.variables(), budget);
                if (!congruence.step()) return false;
                boolean impossible = congruence.infeasible();
                congruence.close();
                congruence = null;
                congruenceAttempted = true;
                if (impossible) return finish(null, true);
            }
            if (!ordinaryStarted) {
                ordinaryStarted = true;
                lpScout = CountLpSearch.create(reduction, variables, budget);
                if (lpScout != null) lp = portfolio.add(CountLpSearch.class);
                // A wide coordinate can keep enumerating slices indefinitely.
                // Register it as a peer so it cannot gate the other services.
                diophantine = new CountDiophantine(reduction.rows(), reduction.lower(), reduction.upper(), budget);
                equation = portfolio.add(CountDiophantine.class);
                return false;
            }
            if (!structureAttempted) {
                if (structural == null) structural = new CountStructureSearch(reduction.rows(), reduction.lower(), reduction.upper(), budget);
                if (!structural.step()) return false;
                var value = structural.counts();
                boolean impossible = structural.infeasible();
                structural.close();
                structural = null;
                structureAttempted = true;
                if (value != null || impossible) return finish(value, impossible);
            }
            if (factor) {
                parts = portfolio.add(CountComponents.class);
                components = new CountComponents(reduction.rows(), reduction.lower(), reduction.upper(), budget);
            }
            if (CountBoolean.admits(reduction.lower(), reduction.upper(), budget)) {
                if (!originalBoolean) {
                    booleans = portfolio.add(CountBoolean.class);
                    binary = new CountBoolean(reduction.rows(), reduction.lower(), reduction.upper(), budget);
                }
                sums = portfolio.add(CountPartition.class);
                partition = new CountPartition(reduction.rows(), reduction.lower(), reduction.upper(), budget);
            }
            separator = new CountSeparator(reduction.rows(), reduction.lower(), reduction.upper(), budget);
            buckets = portfolio.add(CountSeparator.class);
            network = new CountNetwork(reduction.rows(), reduction.lower(), reduction.upper(), budget);
            phase = 9;
        }
        if (phase == 9) {
            if (!network.step()) return false;
            var value = network.counts();
            boolean impossible = network.infeasible();
            network.close();
            network = null;
            if (value != null || impossible) return finish(value, impossible);
            boolean weighted = reduction.rows().stream().flatMap(row -> row.terms().values().stream()).anyMatch(v -> v.abs().compareTo(BigInteger.ONE) > 0);
            if (weighted) {
                matching = new CountMeetInMiddle(reduction.rows(), reduction.lower(), reduction.upper(), budget);
                table = portfolio.add(CountMeetInMiddle.class);
            }
            phase = 4;
            return false;
        }
        if (phase == 4) {
            BigInteger[] objective = new BigInteger[reduction.variables()];
            Arrays.fill(objective, BigInteger.ONE.negate());
            linear = new ExactLinearProgram(objective.length, reduction.rows(), objective, budget);
            phase++;
        }
        if (phase == 5) {
            if (!linear.step()) return false;
            var status = linear.result();
            var point = linear.point();
            linear.close();
            linear = null;
            if (status == ExactLinearProgram.Result.INFEASIBLE) return finish(null, true);
            if (status != ExactLinearProgram.Result.OPTIMAL) {
                phase = 7;
                return false;
            }
            var integral = ExactLinearProgram.integralPoint(point);
            if (integral != null) return finish(integral, false);
            repair = new CountRepairPortfolio(reduction.rows(), reduction.lower(), reduction.upper(), point, null, budget);
            rounding = portfolio.add(CountRepairPortfolio.class);
            phase = 7;
        }
        if (phase == 7) {
            domainSearch = new CountDomainSearch(reduction.rows(), reduction.lower(), reduction.upper(), budget);
            domains = portfolio.add(CountDomainSearch.class);
            diagram = new CountDecisionDiagram(reduction.rows(), reduction.lower(), reduction.upper(), budget);
            phase = 10;
            return false;
        }
        if (phase == 10) {
            if (!diagram.step()) return false;
            var value = diagram.counts();
            boolean impossible = diagram.infeasible();
            diagram.close();
            diagram = null;
            ordinary.finish();
            return (value != null || impossible) && finish(value, impossible);
        }
        throw new IllegalStateException("Unknown quick count phase");
    }

    private CountMapping pullback() {
        return CountMapping.representatives(reduction.representatives());
    }

    private boolean finish(BigInteger[] value, boolean impossible) {
        counts = value == null ? null : reduction.expand(value);
        infeasible = impossible && !trial;
        complete = true;
        return true;
    }

    BigInteger[] counts() {
        return counts;
    }

    boolean finiteProbing() {
        return matching != null && matching.probing();
    }

    boolean infeasible() {
        return infeasible;
    }

    List<CountConflict> learnedConflicts() {
        return learned.snapshot();
    }

    @Override
    public void close() {
        initialLower = initialUpper = null;
        if (structural != null) structural.close();
        structural = null;
        if (diophantine != null) diophantine.close();
        if (bounds != null) bounds.close();
        if (reduction != null) reduction.close();
        if (partition != null) partition.close();
        if (components != null) components.close();
        if (separator != null) separator.close();
        if (network != null) network.close();
        if (matching != null) matching.close();
        if (binary != null) binary.close();
        if (domainSearch != null) domainSearch.close();
        if (diagram != null) diagram.close();
        if (linear != null) linear.close();
        if (repair != null) repair.close();
        if (congruence != null) congruence.close();
        if (lpScout != null) lpScout.close();
        lpScout = null;
        learned.close();
        budget.release(memory);
        memory = 0;
    }
}
