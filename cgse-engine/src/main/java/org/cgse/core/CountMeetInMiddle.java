// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Exact finite-domain matching. Every signature includes every remaining constraint. */
final class CountMeetInMiddle implements CountContinuation.WithProof {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private static final int MAX_STATES = 1_048_576;

    private static final class LocalLimit extends RuntimeException {

        LocalLimit() {
            super(null, null, false, false);
        }
    }

    /** A scalar interval, or a proved disjoint at-most/exactly-one group. */
    private static final class Domain {

        final int[] variables;
        final boolean group;
        int size;
        boolean zero;
        int[][] allocations;

        Domain(int[] variables, int size, boolean group, boolean zero) {
            this.variables = variables;
            this.size = size;
            this.group = group;
            this.zero = zero;
        }

        BigInteger value(Map<Integer, BigInteger> row, int option) {
            if (allocations != null) {
                BigInteger result = BigInteger.ZERO;
                for (int i = 0; i < variables.length; i++) result = result.add(row.getOrDefault(variables[i], BigInteger.ZERO).multiply(BigInteger.valueOf(allocations[option][i])));
                return result;
            }
            if (!group) return row.getOrDefault(variables[0], BigInteger.ZERO).multiply(BigInteger.valueOf(option));
            return zero && option == 0 ? BigInteger.ZERO : row.getOrDefault(variables[option - (zero ? 1 : 0)], BigInteger.ZERO);
        }

        void assign(BigInteger[] counts, int option) {
            if (allocations != null) {
                for (int i = 0; i < variables.length; i++) counts[variables[i]] = counts[variables[i]].add(BigInteger.valueOf(allocations[option][i]));
            } else if (!group) counts[variables[0]] = counts[variables[0]].add(BigInteger.valueOf(option));
            else if (!zero || option > 0) {
                int id = variables[option - (zero ? 1 : 0)];
                counts[id] = counts[id].add(BigInteger.ONE);
            }
        }
    }

    private record Entry(BigInteger[] values, int code) {}

    /** Immutable stored keys; query keys borrow a prefix only for the lookup. */
    private static final class LongSignature {

        final long[] values;
        final int hash;

        LongSignature(long[] values) {
            this.values = values;
            hash = Arrays.hashCode(values);
        }

        @Override
        public int hashCode() { return hash; }

        @Override
        public boolean equals(Object other) {
            return other instanceof LongSignature signature && Arrays.equals(values, signature.values);
        }
    }

    private final List<ExactLinearProgram.Constraint> original;
    private final Map<Map<Integer, BigInteger>, BigInteger> rows = new LinkedHashMap<>();
    private final Map<List<BigInteger>, Integer> left = new HashMap<>();
    private final Map<LongSignature, Integer> compactLeft = new HashMap<>();
    private final PlanningBudget budget;
    private final BigInteger[] lower, upper;
    private final List<Domain> domains = new ArrayList<>();
    private long allowance;
    private boolean costProbe;
    private BigInteger[][][] coefficients;
    private long[][][] compactCoefficients;
    private long[] compactGoalLow, compactGoalHigh, compactQuery;
    private BigInteger[] goalLow, goalHigh, sum, decoded, counts;
    private Enumeration enumeratingLeft, enumeratingRight;
    private ScalarTable scalar;
    private CountResidueJoin residueJoin;
    private CountSubsetLattice subsetLattice;
    private CountSubsetClosest closest;
    private long closestTurn;
    private int coefficientBits;
    private CountResidueJoin.Shape residueShape;
    private long[] residueValues;
    private long latticeProgress;
    private long entryBytes;
    private Entry[] ranged;
    private CountRangeIndex rangeIndex;
    private boolean rangeIndexAttempted, rangeIndexReady;
    private long rangeWork;
    private BigInteger[] queryLow, queryHigh;
    private int[] pointWidths;
    private int pointStates, pointCursor;
    private long memory, work, signatures, probes;
    private int phase, rowIndex, split, leftStates, rightStates, trials, rangeCursor = -1;
    private boolean complete, infeasible, equalities, packedCovers;

    // Generate and insert each complementary pair, then one lookup per right mask and
    // expected bucket length 1/4. Collisions are charged as they happen.
    private static long scalarWork(long left, long right) {
        long operations = left + right + right / 4;
        return operations + (operations + 15) / 16;
    }

    private static long scalarBytes(long left) {
        return 320 + 14 * left;
    }

    // A rank-one reduction takes roughly n^2 times the input bit length.
    // A full scalar table can decide the model when it fits. Beyond that
    // range the join estimate covers just one residue class. A larger
    // budget should not drop the closest-vector attempt in favor of that
    // partial search. Price its turn against the competing join, leaving
    // the remaining grant for the existing lattice and table strategies.
    private static long closestWork(int n, long span, long left, long right, PlanningBudget budget) {
        if (span <= left + right || CountSubsetClosest.bytes(n) > budget.availableBytes())
            return 0;
        var shape = CountResidueJoin.Shape.create(n, span);
        if (shape == null) return 0;
        long table = shape.work();
        if (left <= MAX_STATES && right <= MAX_STATES) {
            long scalar = scalarWork(left, right);
            if (scalar <= budget.remainingWork() / 3 * 2 && scalarBytes(left) <= budget.availableBytes() / 4) return 0;
            table = Math.min(scalar, table);
        }
        long estimate = 6L * n * n * (Long.SIZE - Long.numberOfLeadingZeros(span));
        return estimate < table ? table : 0;
    }

    /** Expected work for a bounded, weighted scalar-domain scout. */
    static long scoutWork(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                          BigInteger[] upper, PlanningBudget budget) {
        if (lower.length > 128 || rows.size() > 256) return 0;
        long bytes = 128L + 8L * lower.length + 64L * rows.size();
        if (!budget.tryReserve(bytes)) return 0;
        try {
            int[] sizes = new int[lower.length];
            int count = 0;
            for (int i = 0; i < lower.length; i++) {
                budget.check();
                if (upper[i] == null || lower[i].bitLength() > 1024 || upper[i].bitLength() > 1024) return 0;
                BigInteger size = upper[i].subtract(lower[i]).add(BigInteger.ONE);
                if (size.signum() <= 0 || size.compareTo(BigInteger.valueOf(MAX_STATES)) > 0) return 0;
                if (!size.equals(BigInteger.ONE)) sizes[count++] = size.intValueExact();
            }
            if (count == 0) return 0;
            Arrays.sort(sizes, 0, count);
            long left = 1, right = 1;
            for (int i = count - 1; i >= 0; i--) {
                budget.check();
                if (left <= right) left *= sizes[i];
                else right *= sizes[i];
                if ((left > MAX_STATES || right > MAX_STATES) && (count > 52 || sizes[count - 1] != 2)) return 0;
            }
            boolean weighted = false;
            int bits = 1, activeRows = 0, scalarWeightBits = 0;
            long terms = 0;
            Set<Map<Integer, BigInteger>> dimensionsSeen = new HashSet<>();
            for (var row : rows) {
                if (row.upper().bitLength() > 1024) return 0;
                BigInteger maximum = BigInteger.ZERO;
                boolean rowWeighted = false;
                for (var term : row.terms().entrySet()) {
                    budget.check();
                    terms++;
                    int id = term.getKey();
                    BigInteger coefficient = term.getValue();
                    if (coefficient.bitLength() > 1024) return 0;
                    maximum = maximum.add(coefficient.multiply(coefficient.signum() > 0 ? upper[id] : lower[id]));
                    if (lower[id].equals(upper[id])) continue;
                    int width = coefficient.abs().bitLength();
                    scalarWeightBits = Math.max(scalarWeightBits, width);
                    bits = Math.max(bits, width + upper[id].subtract(lower[id]).bitLength() + 7);
                    rowWeighted |= width > 1;
                }
                if (maximum.compareTo(row.upper()) > 0) {
                    weighted |= rowWeighted;
                    if (dimensionsSeen.contains(row.terms())) continue;
                    long temporary = 128L + 96L * row.terms().size();
                    if (!budget.tryReserve(temporary)) return 0;
                    try {
                        Map<Integer, BigInteger> opposite = new HashMap<>();
                        for (var term : row.terms().entrySet()) {
                            budget.check();
                            opposite.put(term.getKey(), term.getValue().negate());
                        }
                        // Opposite inequalities query the same signature
                        // dimension. Counting an equality twice can incorrectly
                        // exclude a small table in favor of a costly LP search.
                        if (!dimensionsSeen.contains(opposite)) activeRows++;
                        if (activeRows > 1 && (left > MAX_STATES || right > MAX_STATES)) return 0;
                        dimensionsSeen.add(row.terms());
                    } finally {
                        budget.release(temporary);
                    }
                }
            }
            if (!weighted) return 0;
            // A single exact row with two choices per coordinate has a much
            // cheaper representation than a multidimensional object table.
            // The matcher rechecks this certificate after normalization; this
            // estimate affects admission only, never a feasibility conclusion.
            // Small reachable ranges favor propagation/merged-state strategies.
            // This controls scout priority only; it never removes domain values.
            long scalarSpan = activeRows == 1 && sizes[count - 1] == 2 ? scalarSpan(rows, lower, upper, budget) : 0;
            long closest = closestWork(count, scalarSpan, left, right, budget);
            if (scalarSpan > left + right && (left > MAX_STATES || right > MAX_STATES)) {
                var shape = CountResidueJoin.Shape.create(count, scalarSpan);
                if (shape != null && shape.bytes() <= budget.availableBytes() / 4 && shape.work() <= budget.remainingWork() / 2) {
                    if (scalarWeightBits >= count) {
                        // Both attempts belong to the same scout. Charging a
                        // lattice attempt against a table-only estimate could
                        // end the scout before its original matcher ever ran.
                        long lattice = latticeWork(shape, budget.remainingWork());
                        return Math.min(budget.remainingWork() / 3 * 2,
                                closest + shape.work() + lattice + Math.max(262144, lattice / 4));
                    }
                    return Math.min(budget.remainingWork() / 3 * 2, closest + shape.work());
                }
            }
            if (closest > 0) return Math.min(budget.remainingWork() / 3 * 2, closest);
            if (left > MAX_STATES || right > MAX_STATES) return 0;
            if (scalarSpan > left + right) {
                // Complementary masks share one slot. Only masks with the
                // highest left bit clear need to be generated.
                long scalarBytes = scalarBytes(left);
                long scalarWork = Math.max(1024, scalarWork(left, right) + 8 * terms);
                if (scalarBytes <= budget.availableBytes() / 4 && scalarWork <= budget.remainingWork() / 3 * 2)
                    return scalarWork;
                var shape = CountResidueJoin.Shape.create(count, scalarSpan);
                if (useResidues(shape, scalarWork, budget)) return shape.work();
            }
            // No exponential work is admitted just because the variable count
            // is small. Include signature dimension, integer payload and both
            // tables' traversal; the later exact matcher retains its own caps.
            long dimensions = Math.max(1, activeRows);
            long estimatedBytes = left * (160 + dimensions * (80 + (bits + 31L) / 8));
            long estimatedWork = Math.max(1024, 8 * (left + right) * dimensions + 8 * terms);
            if (estimatedBytes > budget.availableBytes() / 4 || estimatedWork > budget.remainingWork() / 16) return 0;
            // Traversal and pruning costs vary with the signatures actually
            // reached. Keep bounded headroom for that estimation error rather
            // than discarding a nearly finished table at the predicted cost.
            return Math.min(budget.remainingWork() / 16, 2 * estimatedWork);
        } finally {
            budget.release(bytes);
        }
    }

    private static long latticeWork(CountResidueJoin.Shape shape, long remaining) {
        // Preserve most of the owner's grant for the existing exact matcher.
        // Division before multiplication also keeps oversized user caps safe.
        return Math.min(shape.work() / 2, remaining / 4);
    }

    // If the whole table does not fit a scout, a high-density equality
    // can still yield a witness by joining just one pair of residue classes.
    private static boolean useResidues(CountResidueJoin.Shape shape, long full, PlanningBudget budget) {
        return shape != null && shape.work() < full && shape.work() <= budget.remainingWork() / 2 &&
                shape.bytes() <= budget.availableBytes() / 4;
    }

    private static long scalarSpan(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                                   BigInteger[] upper, PlanningBudget budget) {
        Map<Integer, BigInteger> forward = null;
        BigInteger target = null, span = null;
        boolean reverse = false;
        BigInteger limit = BigInteger.valueOf(Long.MAX_VALUE / 4);
        for (var row : rows) {
            var terms = row.terms();
            BigInteger bound = row.upper(), mass = BigInteger.ZERO, maximum = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.check();
                int id = term.getKey();
                BigInteger value = term.getValue();
                bound = bound.subtract(value.multiply(lower[id]));
                if (lower[id].equals(upper[id]) || value.signum() == 0) continue;
                mass = mass.add(value.abs());
                maximum = maximum.add(value.max(BigInteger.ZERO));
            }
            if (maximum.compareTo(bound) <= 0) continue;
            if (mass.compareTo(limit) > 0 || bound.abs().compareTo(limit) > 0) return 0;
            if (forward == null) {
                forward = terms;
                target = bound;
                span = mass;
            } else if (!terms.equals(forward) || !bound.equals(target)) {
                if (!bound.equals(target.negate()) || terms.size() != forward.size()) return 0;
                for (var term : terms.entrySet()) {
                    budget.check();
                    if (!term.getValue().negate().equals(forward.get(term.getKey()))) return 0;
                }
                reverse = true;
            }
        }
        return reverse ? span.longValueExact() : 0;
    }

    CountMeetInMiddle(List<ExactLinearProgram.Constraint> original, BigInteger[] lower,
                      BigInteger[] upper, PlanningBudget budget) {
        this(original, lower, upper, budget, 12_000_000);
    }

    CountMeetInMiddle(List<ExactLinearProgram.Constraint> original, BigInteger[] lower,
                      BigInteger[] upper, PlanningBudget budget, long maxWork) {
        this.original = original;
        this.lower = lower.clone();
        this.upper = upper.clone();
        this.budget = budget;
        allowance = Math.min(maxWork, budget.remainingWork() / 3 * 2);
        long entries = original.stream().mapToLong(row -> row.terms().size()).sum();
        long bytes = 1024 + 192L * entries + 256L * original.size() + 256L * lower.length;
        if (allowance < 1024 || !budget.tryReserve(bytes)) complete = true;
        else memory = bytes;
    }

    public boolean step() {
        if (complete || paused) return true;
        budget.checkpoint();
        if (retaining && work >= allowance) {
            if (costProbe) return finish(false, "estimated_cost_probe_limit");
            return paused = true;
        }
        try {
            charge();
            if (closest != null) {
                long started = closest.work();
                boolean done;
                try { done = closest.step(); }
                finally { work += closest.work() - started; }
                if (!done && closest.work() < closestTurn) return false;
                long candidate = closest.candidate();
                latticeProgress += closest.progress();
                closest.close();
                closest = null;
                if (candidate < 0) return beginTables(leftStates > MAX_STATES || rightStates > MAX_STATES);
                decodeBinary(candidate);
                return false;
            }
            if (subsetLattice != null && phase == 1) {
                long started = subsetLattice.work();
                boolean done;
                try { done = subsetLattice.step(); }
                finally { work += subsetLattice.work() - started; }
                if (!done) return false;
                long candidate = subsetLattice.candidate();
                latticeProgress += subsetLattice.progress();
                subsetLattice.close();
                subsetLattice = null;
                if (candidate < 0) residueJoin = new CountResidueJoin(residueValues, compactGoalHigh[0], budget, residueShape);
                else decodeBinary(candidate);
                residueValues = null;
                return false;
            }
            if (residueJoin != null && phase == 1) {
                long started = residueJoin.work();
                boolean done;
                try { done = residueJoin.step(); }
                finally { work += residueJoin.work() - started; }
                if (!done) return false;
                long candidate = residueJoin.candidate();
                if (candidate < 0) return finish(false, "residue_candidate_exhausted");
                decodeBinary(candidate);
                return false;
            }
            if (scalar != null && (phase == 1 || phase == 2)) return scalar.step();
            switch (phase) {
                case 0 -> {
                    if (rowIndex == original.size()) return prepare();
                    var row = original.get(rowIndex++);
                    Map<Integer, BigInteger> terms = new TreeMap<>();
                    BigInteger bound = row.upper(), minimum = BigInteger.ZERO, maximum = BigInteger.ZERO;
                    for (var term : row.terms().entrySet()) {
                        charge();
                        int id = term.getKey();
                        bound = bound.subtract(term.getValue().multiply(lower[id]));
                        if (lower[id].equals(upper[id]) || term.getValue().signum() == 0) continue;
                        if (upper[id] == null) return finish(false, "unbounded_domain");
                        BigInteger width = upper[id].subtract(lower[id]);
                        if (width.signum() < 0) return finish(true, "empty_domain");
                        terms.put(id, term.getValue());
                        minimum = minimum.add(term.getValue().min(BigInteger.ZERO).multiply(width));
                        maximum = maximum.add(term.getValue().max(BigInteger.ZERO).multiply(width));
                    }
                    if (minimum.compareTo(bound) > 0) return finish(true, "bounds_infeasible");
                    if (maximum.compareTo(bound) <= 0) return false;
                    var normalized = CountReduction.normalize(new ExactLinearProgram.Constraint(terms, bound));
                    rows.merge(normalized.terms(), normalized.upper(), BigInteger::min);
                }
                case 1 -> {
                    if (!enumeratingLeft.step()) return false;
                    if (enumeratingLeft.done) {
                        if (!equalities && pointWidths == null) {
                            ranged = new Entry[left.size()];
                            int i = 0;
                            for (var entry : left.entrySet()) ranged[i++] = new Entry(entry.getKey().toArray(BigInteger[]::new), entry.getValue());
                            Arrays.sort(ranged, (a, b) -> {
                                charge();
                                return a.values()[0].compareTo(b.values()[0]);
                            });
                            left.clear();
                        }
                        phase = 2;
                    } else {
                        if (compactCoefficients != null) {
                            var query = new LongSignature(enumeratingLeft.compactValues);
                            if (!compactLeft.containsKey(query)) {
                                if (!budget.tryReserve(entryBytes)) return finish(false, "memory_limit");
                                memory += entryBytes;
                                compactLeft.put(new LongSignature(query.values.clone()), enumeratingLeft.code);
                                signatures++;
                            }
                        } else {
                            List<BigInteger> signature = List.of(enumeratingLeft.values.clone());
                            if (!left.containsKey(signature)) {
                                if (!budget.tryReserve(entryBytes)) return finish(false, "memory_limit");
                                memory += entryBytes;
                                left.put(signature, enumeratingLeft.code);
                                signatures++;
                            }
                        }
                        enumeratingLeft.consume();
                    }
                }
                case 2 -> {
                    if (ranged != null && !rangeIndexAttempted && rangeWork >= rangeIndexCost()) {
                        rangeIndexAttempted = true;
                        rangeIndex = CountRangeIndex.create(ranged.length, goalHigh.length,
                                i -> ranged[i].values(), budget, this::charge);
                        // The pending box is restarted over the same immutable
                        // table. No candidate is removed by switching indexes.
                        if (rangeIndex != null) rangeCursor = -1;
                    }
                    if (rangeIndex != null && !rangeIndexReady) {
                        rangeIndexReady = rangeIndex.buildStep();
                        return false;
                    }
                    if (!enumeratingRight.step()) return false;
                    if (enumeratingRight.done) return finish(true, "exhaustive_infeasible");
                    sum = enumeratingRight.values;
                    Integer matched;
                    if (compactCoefficients != null) {
                        int option = pointCursor;
                        for (int d = 0; d < compactQuery.length; d++) {
                            charge();
                            compactQuery[d] = (pointWidths == null ? compactGoalHigh[d] :
                                    compactGoalLow[d] + option % pointWidths[d]) - enumeratingRight.compactValues[d];
                            if (pointWidths != null) option /= pointWidths[d];
                        }
                        matched = compactLeft.get(new LongSignature(compactQuery));
                        if (pointWidths != null && matched == null && ++pointCursor < pointStates) return false;
                        pointCursor = 0;
                    } else if (equalities || pointWidths != null) {
                        BigInteger[] complement = new BigInteger[sum.length];
                        int option = pointCursor;
                        for (int d = 0; d < sum.length; d++) {
                            charge();
                            if (pointWidths == null) complement[d] = goalHigh[d].subtract(sum[d]);
                            else {
                                complement[d] = goalLow[d].add(BigInteger.valueOf(option % pointWidths[d])).subtract(sum[d]);
                                option /= pointWidths[d];
                            }
                        }
                        matched = left.get(List.of(complement));
                        if (pointWidths != null && matched == null && ++pointCursor < pointStates) return false;
                        pointCursor = 0;
                    } else {
                        if (rangeCursor < 0) beginRange();
                        // Yield between candidates; broad intervals obey the same
                        // scheduler slices and work accounting as exact matching.
                        if (rangeIndex != null) {
                            if (!rangeIndex.queryStep()) return false;
                            int id = rangeIndex.match();
                            matched = id < 0 ? null : ranged[id].code();
                        } else if (rangeCursor < ranged.length && (queryHigh[0] == null || ranged[rangeCursor].values()[0].compareTo(queryHigh[0]) <= 0)) {
                            long before = work;
                            Entry candidate = ranged[rangeCursor++];
                            boolean found = inside(candidate.values());
                            rangeWork += work - before + 1;
                            if (!found) return false;
                            matched = candidate.code();
                        } else matched = null;
                    }
                    if (matched != null) {
                        decoded = lower.clone();
                        decode(matched, 0, split);
                        decode(enumeratingRight.code, split, domains.size());
                        rowIndex = 0;
                        phase = 3;
                    } else {
                        rangeCursor = -1;
                        enumeratingRight.consume();
                        probes++;
                    }
                }
                case 3 -> {
                    if (rowIndex < original.size()) {
                        var row = original.get(rowIndex);
                        BigInteger total = BigInteger.ZERO;
                        for (var term : row.terms().entrySet()) {
                            charge();
                            total = total.add(term.getValue().multiply(decoded[term.getKey()]));
                        }
                        if (total.compareTo(row.upper()) > 0) throw new IllegalStateException("Finite-domain witness violates original row");
                        rowIndex++;
                    }
                    if (rowIndex == original.size()) {
                        counts = decoded;
                        return finish(false, "witness");
                    }
                }
                default -> throw new IllegalStateException("Invalid count matching phase");
            }
            return false;
        } catch (LocalLimit limit) {
            decoded = null;
            return finish(false, costProbe ? "estimated_cost_probe_limit" : "work_limit");
        }
    }

    private boolean prepare() {
        BitSet grouped = new BitSet();
        for (var row : rows.entrySet()) {
            if (row.getValue().signum() <= 0 || row.getValue().compareTo(BigInteger.valueOf(64)) > 0 || row.getKey().size() < 2 ||
                    row.getValue().compareTo(BigInteger.ONE) > 0 && row.getKey().size() > 8)
                continue;
            boolean eligible = true;
            for (var term : row.getKey().entrySet()) {
                charge();
                int id = term.getKey();
                if (grouped.get(id) || !term.getValue().equals(BigInteger.ONE) || upper[id] == null || upper[id].subtract(lower[id]).compareTo(row.getValue()) < 0) eligible = false;
            }
            if (!eligible) continue;
            Map<Integer, BigInteger> opposite = new TreeMap<>();
            row.getKey().forEach((id, value) -> opposite.put(id, value.negate()));
            boolean optional = !row.getValue().negate().equals(rows.get(opposite));
            int[] ids = row.getKey().keySet().stream().mapToInt(Integer::intValue).toArray();
            if (row.getValue().equals(BigInteger.ONE)) domains.add(new Domain(ids, ids.length + (optional ? 1 : 0), true, optional));
            else {
                int capacity = row.getValue().intValueExact();
                BigInteger reverse = rows.get(opposite);
                int minimum = reverse == null ? 0 : reverse.negate().max(BigInteger.ZERO).min(BigInteger.valueOf(capacity + 1L)).intValueExact();
                List<int[]> options = new ArrayList<>();
                if (!compositions(options, new int[ids.length], 0, capacity, minimum)) continue;
                if (options.isEmpty()) return finish(true, "group_domain_empty");
                Domain domain = new Domain(ids, options.size(), true, false);
                domain.allocations = options.toArray(int[][]::new);
                domains.add(domain);
            }
            for (int id : ids) grouped.set(id);
        }
        for (int id = 0; id < lower.length; id++) if (!grouped.get(id) && !lower[id].equals(upper[id])) {
            if (upper[id] == null) return finish(false, "unbounded_domain");
            BigInteger size = upper[id].subtract(lower[id]).add(BigInteger.ONE);
            if (size.signum() <= 0) return finish(true, "empty_domain");
            if (size.compareTo(BigInteger.valueOf(MAX_STATES)) > 0) return finish(false, "domain_limit");
            domains.add(new Domain(new int[] { id }, size.intValueExact(), false, false));
        }
        if (domains.size() > 128) return finish(false, "domain_limit");
        // An optional saturated face can supply a witness, but never a proof of
        // infeasibility for the full domain. Other strategies retain zero choices.
        if (!fits() || domains.size() >= 8 && domains.stream().anyMatch(domain -> domain.zero)) {
            for (Domain domain : domains) if (domain.zero) {
                domain.zero = false;
                domain.size--;
                trials++;
            }
        }
        boolean largeBinary = !fits();
        if (largeBinary && (domains.size() > 52 || rows.size() != 2 ||
                domains.stream().anyMatch(domain -> domain.size != 2))) return finish(false, "state_limit");
        List<Domain> a = new ArrayList<>(), b = new ArrayList<>();
        long na = 1, nb = 1;
        domains.sort(Comparator.comparingInt((Domain domain) -> domain.size).reversed());
        for (Domain domain : domains) {
            if (na <= nb) {
                a.add(domain);
                na *= domain.size;
            } else {
                b.add(domain);
                nb *= domain.size;
            }
        }
        domains.clear();
        domains.addAll(a);
        domains.addAll(b);
        split = a.size();
        leftStates = (int) na;
        rightStates = (int) nb;
        int width = domains.stream().mapToInt(domain -> domain.size).sum();
        long projectionBytes = 128L * width * rows.size();
        if (!budget.tryReserve(projectionBytes)) return finish(false, "projection_memory_limit");
        memory += projectionBytes;
        Map<List<BigInteger>, BigInteger> projected = new LinkedHashMap<>();
        for (var row : rows.entrySet()) {
            BigInteger bound = row.getValue(), minimum = BigInteger.ZERO, maximum = BigInteger.ZERO;
            BigInteger[] values = new BigInteger[width];
            int cursor = 0;
            for (Domain domain : domains) {
                BigInteger base = domain.value(row.getKey(), 0), lo = BigInteger.ZERO, hi = BigInteger.ZERO;
                bound = bound.subtract(base);
                for (int i = 0; i < domain.size; i++) {
                    charge();
                    BigInteger value = domain.value(row.getKey(), i).subtract(base);
                    values[cursor++] = value;
                    lo = lo.min(value);
                    hi = hi.max(value);
                }
                minimum = minimum.add(lo);
                maximum = maximum.add(hi);
            }
            if (minimum.compareTo(bound) > 0) return finish(true, "group_bounds_infeasible");
            if (maximum.compareTo(bound) <= 0) continue;
            BigInteger gcd = BigInteger.ZERO;
            for (BigInteger value : values) gcd = gcd.gcd(value);
            if (gcd.compareTo(BigInteger.ONE) > 0) {
                for (int i = 0; i < values.length; i++) values[i] = values[i].divide(gcd);
                BigInteger[] div = bound.divideAndRemainder(gcd);
                bound = div[1].signum() < 0 ? div[0].subtract(BigInteger.ONE) : div[0];
            }
            projected.merge(List.of(values), bound, BigInteger::min);
        }
        // A saturated sum of necessary rows forces each row to be tight.
        // Evaluate its true minimum over the compiled choices, including all
        // options in each group. This also exposes complementary multiway outputs.
        BigInteger[] total = new BigInteger[width];
        Arrays.fill(total, BigInteger.ZERO);
        BigInteger totalBound = BigInteger.ZERO;
        for (var row : projected.entrySet()) {
            totalBound = totalBound.add(row.getValue());
            for (int i = 0; i < width; i++) {
                charge();
                total[i] = total[i].add(row.getKey().get(i));
            }
        }
        BigInteger minimum = BigInteger.ZERO;
        int position = 0;
        for (Domain domain : domains) {
            BigInteger least = total[position];
            for (int i = 0; i < domain.size; i++) least = least.min(total[position++]);
            minimum = minimum.add(least);
        }
        if (minimum.compareTo(totalBound) > 0) return finish(true, "aggregate_infeasible");
        if (!projected.isEmpty() && minimum.equals(totalBound)) {
            for (var row : new ArrayList<>(projected.entrySet()))
                projected.merge(row.getKey().stream().map(BigInteger::negate).toList(), row.getValue().negate(), BigInteger::min);
        }
        List<List<BigInteger>> dimensions = new ArrayList<>();
        List<BigInteger> lows = new ArrayList<>(), highs = new ArrayList<>();
        Set<List<BigInteger>> included = new HashSet<>();
        for (var row : projected.entrySet()) {
            if (included.contains(row.getKey())) continue;
            var opposite = row.getKey().stream().map(BigInteger::negate).toList();
            BigInteger other = projected.get(opposite);
            dimensions.add(row.getKey());
            lows.add(other == null ? null : other.negate());
            highs.add(row.getValue());
            included.add(row.getKey());
            included.add(opposite);
        }
        if (dimensions.isEmpty()) {
            decoded = lower.clone();
            decode(0, 0, domains.size());
            rowIndex = 0;
            phase = 3;
            return false;
        }
        if (!largeBinary) packCovers(dimensions, lows, highs, width);
        int dims = dimensions.size(), bits = 1;
        if (dims > 128) return finish(false, "dimension_workspace_limit");
        for (var dimension : dimensions) for (BigInteger value : dimension) bits = Math.max(bits, value.abs().bitLength());
        entryBytes = 160L + dims * (80L + (bits + 31L) / 8);
        coefficientBits = bits;
        // Prefix snapshots retain each depth's partial sums. Restoring the
        // parent then needs no inverse BigInteger arithmetic on every row.
        long prefixBytes = (domains.size() + 2L) * (32L + dims * (88L + (bits + 31L) / 8));
        long bytes = 48L * dims * width + 256L * dims * domains.size() + prefixBytes;
        if (!budget.tryReserve(bytes)) return finish(false, "memory_limit");
        memory += bytes;
        coefficients = new BigInteger[domains.size()][][];
        int cursor = 0;
        for (int i = 0; i < domains.size(); i++) {
            coefficients[i] = new BigInteger[domains.get(i).size][dims];
            for (int option = 0; option < domains.get(i).size; option++, cursor++) for (int d = 0; d < dims; d++) coefficients[i][option][d] = dimensions.get(d).get(cursor);
        }
        goalLow = lows.toArray(BigInteger[]::new);
        goalHigh = highs.toArray(BigInteger[]::new);
        equalities = Arrays.equals(goalLow, goalHigh);
        if (largeBinary && (!equalities || dims != 1)) return finish(false, "residue_requires_scalar_equality");
        if (!equalities) preparePointRange();
        prepareCompact();
        if (retaining && !packedCovers && equalities && dims == 1 &&
                compactCoefficients != null && domains.stream().allMatch(domain -> domain.size == 2)) {
            long span = 0;
            for (var pair : compactCoefficients) {
                charge();
                span += Math.abs(pair[1][0]);
            }
            closestTurn = closestWork(domains.size(), span, leftStates, rightStates, budget);
            if (closestTurn > 0) {
                long[] weights = new long[domains.size()];
                for (int i = 0; i < weights.length; i++) weights[i] = compactCoefficients[i][1][0];
                closest = CountSubsetClosest.create(weights, compactGoalHigh[0], budget);
                if (closest != null) {
                    phase = 1;
                    return false;
                }
            }
        }
        return beginTables(largeBinary);
    }

    private void decodeBinary(long candidate) {
        decoded = lower.clone();
        decode((int) (candidate & ((1L << split) - 1)), 0, split);
        decode((int) (candidate >>> split), split, domains.size());
        rowIndex = 0;
        phase = 3;
    }

    private boolean beginTables(boolean largeBinary) {
        int dims = goalHigh.length;
        long estimatedBytes = entryBytes * leftStates;
        long estimatedWork = ((long) leftStates + rightStates) * dims;
        if (largeBinary) {
            if (compactCoefficients == null) return finish(false, "residue_arithmetic_limit");
            long[] values = new long[domains.size()];
            long span = 0;
            for (int i = 0; i < values.length; i++) {
                charge();
                values[i] = compactCoefficients[i][1][0];
                span += Math.abs(values[i]);
            }
            var shape = CountResidueJoin.Shape.create(values.length, span);
            if (shape == null) return finish(false, "residue_shape_limit");
            long started = budget.threadTicks();
            boolean lattice;
            try { lattice = CountSubsetLattice.eligible(values, budget); }
            finally { work += charges.add(budget, started); }
            if (lattice) {
                // Keep this numeric attempt within the existing matching grant.
                // Its decline/limit falls through to the retained exact matcher.
                residueValues = values;
                residueShape = shape;
                subsetLattice = new CountSubsetLattice(values, compactGoalHigh[0], budget,
                        latticeWork(shape, budget.remainingWork()));
            } else residueJoin = new CountResidueJoin(values, compactGoalHigh[0], budget, shape);
            phase = 1;
            return false;
        }
        if (!packedCovers && equalities && compactCoefficients != null && dims == 1 &&
                domains.stream().allMatch(domain -> domain.size == 2)) {
            long scalarBytes = scalarBytes(leftStates);
            long full = scalarWork(leftStates, rightStates);
            // A retained scout can return to the portfolio after a miss.
            // Keep the direct exact matcher exhaustive whenever it fits.
            if (retaining && (full > budget.remainingWork() / 3 * 2 || scalarBytes > budget.availableBytes() / 4)) {
                long[] values = new long[domains.size()];
                long span = 0;
                for (int i = 0; i < values.length; i++) {
                    charge();
                    values[i] = compactCoefficients[i][1][0];
                    span += Math.abs(values[i]);
                }
                var shape = CountResidueJoin.Shape.create(values.length, span);
                if (span > leftStates + rightStates && useResidues(shape, full, budget)) {
                    residueJoin = new CountResidueJoin(values, compactGoalHigh[0], budget, shape);
                    phase = 1;
                    return false;
                }
            }
            if (budget.tryReserve(scalarBytes)) {
                memory += scalarBytes;
                scalar = new ScalarTable();
                budget.note("count_match_scalar", "gray_binary; table_bytes=" + scalarBytes +
                        "; left=" + leftStates + "; right=" + rightStates + "; representatives=" + scalar.buildSize);
                phase = 1;
                return false;
            }
        }
        // Enumeration may prune or merge signatures, so retain a small scout
        // even when the unpruned table is too expensive. The scalar table above
        // has its own complete reservation and must not inherit this estimate
        // for object signatures (or turn a small continuation into a cutoff).
        if (estimatedBytes / 2 > budget.availableBytes() && estimatedWork > allowance) {
            allowance = Math.min(allowance, work + 65536);
            costProbe = true;
        }
        budget.note("count_match_admission", "left=" + leftStates + "; right=" + rightStates +
                "; dimensions=" + dims + "; coefficient_bits=" + coefficientBits + "; estimated_bytes=" + estimatedBytes +
                "; estimated_work=" + estimatedWork + "; allowance=" + allowance + "; scout=" + costProbe);
        sum = new BigInteger[dims];
        Arrays.fill(sum, BigInteger.ZERO);
        enumeratingLeft = new Enumeration(0, split, split, domains.size());
        enumeratingRight = new Enumeration(split, domains.size(), 0, split);
        phase = 1;
        return false;
    }

    /**
     * Combine unit-cover equalities into one signature. After shifting by
     * each domain's minimum (or reflecting at its maximum), every option
     * contributes a bit and each row requires exactly one set bit. Reject
     * overlap within a half before adding. The complementary half then
     * needs exactly allBits - mask, with neither carries nor borrows.
     */
    private void packCovers(List<List<BigInteger>> dimensions, List<BigInteger> lows,
                            List<BigInteger> highs, int width) {
        if (dimensions.size() < 2 || domains.isEmpty() || !lows.equals(highs)) return;
        // Keep the summed mass inside prepareCompact's signed-long bound.
        int maxBits = 61 - (Integer.SIZE - Integer.numberOfLeadingZeros(domains.size() - 1));
        long bytes = 256L + 80L * width + 8L * domains.size();
        if (!budget.tryReserve(bytes)) return;
        memory += bytes;
        long[] masks = new long[width];
        int[] minima = new int[domains.size()], maxima = new int[domains.size()];
        BitSet selected = new BitSet();
        int bits = 0;
        for (int d = 0; d < dimensions.size() && bits < maxBits; d++) {
            var row = dimensions.get(d);
            int min = 0, max = 0, pos = 0;
            // Option zero was normalized to zero in every domain.
            boolean unit = true;
            for (int i = 0; i < domains.size() && unit; i++) {
                int lo = 0, hi = 0;
                for (int j = 0; j < domains.get(i).size; j++) {
                    charge();
                    var value = row.get(pos++);
                    if (value.abs().bitLength() > 1) { unit = false; break; }
                    lo = Math.min(lo, value.signum());
                    hi = Math.max(hi, value.signum());
                }
                if (hi - lo > 1) unit = false;
                minima[i] = lo;
                maxima[i] = hi;
                min += lo;
                max += hi;
            }
            if (!unit) continue;
            boolean forward = highs.get(d).equals(BigInteger.valueOf(min + 1));
            if (!forward && !highs.get(d).equals(BigInteger.valueOf(max - 1))) continue;
            pos = 0;
            for (int i = 0; i < domains.size(); i++) {
                int base = forward ? minima[i] : maxima[i];
                for (int j = 0; j < domains.get(i).size; j++, pos++) {
                    charge();
                    if (row.get(pos).signum() != base) masks[pos] |= 1L << bits;
                }
            }
            selected.set(d);
            bits++;
        }
        if (bits < 2) {
            budget.release(bytes);
            memory -= bytes;
            return;
        }
        for (int d = selected.length() - 1; d >= 0; d = selected.previousSetBit(d - 1)) {
            dimensions.remove(d);
            lows.remove(d);
            highs.remove(d);
        }
        dimensions.add(0, Arrays.stream(masks).mapToObj(BigInteger::valueOf).toList());
        var target = BigInteger.valueOf((1L << bits) - 1);
        lows.add(0, target);
        highs.add(0, target);
        packedCovers = true;
        budget.note("count_match_covers", "bits=" + bits + "; dimensions=" + dimensions.size());
    }

    /**
     * One certified-long equality: one sum update per Gray-code assignment and
     * a primitive chained index. Occupancy is separate from the key, so zero
     * and negative sums are ordinary states. A stored code is interchangeable
     * only because ALL surviving constraints use this one signature.
     *
     * For a binary half of total weight L the complement of a mask for s
     * realizes L-s, including for signed weights. Store the mask for the
     * smaller sum, and flip it back when the query asks for the larger one.
     * The compact prefix bound also covers L-(target-right).
     */
    private final class ScalarTable {

        final int buildSize = leftStates >>> 1;
        final long[] keys = new long[buildSize];
        final int[] heads = new int[2 * leftStates];
        final int[] links = new int[buildSize];
        final int mask = leftStates - 1;
        final long leftTotal;
        final int probeSize;
        int cursor, code, slot, flip;
        long value, key;

        ScalarTable() {
            long left = 0, right = 0;
            for (int i = 0; i < domains.size(); i++) {
                charge();
                if (i < split) left += compactCoefficients[i][1][0];
                else right += compactCoefficients[i][1][0];
            }
            leftTotal = left;
            // At the midpoint of the full box every solution's global
            // complement is also a solution, so halve the probes too.
            probeSize = rightStates > 1 && left + right == 2 * compactGoalHigh[0]
                    ? rightStates >>> 1 : rightStates;
        }

        boolean step() {
            for (int quantum = 0; quantum < 16; quantum++) {
                if (slot != 0) {
                    // The sign of the link records which member realizes
                    // the canonical sum. Zero is the empty bucket.
                    charge();
                    int entry = Math.abs(slot) - 1;
                    if (keys[entry] == key) {
                        int left = slot < 0 ? entry ^ mask : entry;
                        decoded = lower.clone();
                        decode(left ^ flip, 0, split);
                        decode(code, split, domains.size());
                        rowIndex = 0;
                        phase = 3;
                        return false;
                    }
                    slot = links[entry];
                    continue;
                }
                if (cursor == (phase == 1 ? buildSize : probeSize)) {
                    if (phase == 2) return finish(true, "exhaustive_infeasible");
                    phase = 2;
                    cursor = code = 0;
                    value = 0;
                    return false;
                }
                charge();
                code = cursor ^ (cursor >>> 1);
                if (cursor != 0) {
                    int bit = Integer.numberOfTrailingZeros(cursor);
                    long coefficient = compactCoefficients[(phase == 1 ? 0 : split) + bit][1][0];
                    value += (code & (1 << bit)) == 0 ? -coefficient : coefficient;
                }
                key = phase == 1 ? value : compactGoalHigh[0] - value;
                long reflected = leftTotal - key;
                flip = reflected < key ? mask : 0;
                key = Math.min(key, reflected);
                long hash = key;
                hash = (hash ^ (hash >>> 33)) * 0xff51afd7ed558ccdL;
                hash = (hash ^ (hash >>> 33)) * 0xc4ceb9fe1a85ec53L;
                int bucket = (int) (hash ^ (hash >>> 33)) & (heads.length - 1);
                if (phase == 1) {
                    // Charge the insertion separately. Equal signatures
                    // are interchangeable, so avoid building long chains
                    // of identical sums when many weights repeat.
                    charge();
                    int head = heads[bucket];
                    if (head == 0 || keys[Math.abs(head) - 1] != key) {
                        keys[code] = key;
                        links[code] = head;
                        heads[bucket] = flip == 0 ? code + 1 : -(code + 1);
                        signatures++;
                    }
                } else {
                    slot = heads[bucket];
                    probes++;
                }
                cursor++;
            }
            // The last paid lookup may coincide with the end of the quantum.
            // A non-empty collision chain still has entries to inspect.
            return phase == 2 && cursor == probeSize && slot == 0 && finish(true, "exhaustive_infeasible");
        }
    }

    /**
     * Prove bounds on ALL prefixes, suffixes and complement intermediates before
     * selecting primitive arithmetic. Large coordinates keep the BigInteger
     * path; a successful primitive match still passes the original-row check.
     */
    private void prepareCompact() {
        if (!equalities && pointWidths == null) return;
        BigInteger limit = BigInteger.valueOf(Long.MAX_VALUE / 4);
        for (int d = 0; d < goalHigh.length; d++) {
            if (goalHigh[d].abs().compareTo(limit) > 0 || goalLow[d].abs().compareTo(limit) > 0) return;
            BigInteger mass = BigInteger.ZERO;
            for (var domain : coefficients) {
                BigInteger largest = BigInteger.ZERO;
                for (var option : domain) {
                    charge();
                    largest = largest.max(option[d].abs());
                }
                mass = mass.add(largest);
            }
            // |prefix|, |suffix| <= mass; |goal - prefix - suffix| <= 3*limit.
            if (mass.compareTo(limit) > 0) return;
        }
        long bytes = 128L + 48L * goalHigh.length;
        for (var domain : coefficients) bytes += 32L + domain.length * (32L + 8L * goalHigh.length);
        bytes += (domains.size() + 2L) * (96L + 24L * goalHigh.length);
        if (!budget.tryReserve(bytes)) return;
        memory += bytes;
        compactCoefficients = new long[coefficients.length][][];
        for (int i = 0; i < coefficients.length; i++) {
            compactCoefficients[i] = new long[coefficients[i].length][goalHigh.length];
            for (int option = 0; option < coefficients[i].length; option++) for (int d = 0; d < goalHigh.length; d++)
                compactCoefficients[i][option][d] = coefficients[i][option][d].longValueExact();
        }
        compactGoalLow = new long[goalHigh.length];
        compactGoalHigh = new long[goalHigh.length];
        compactQuery = new long[goalHigh.length];
        for (int d = 0; d < goalHigh.length; d++) {
            compactGoalLow[d] = goalLow[d].longValueExact();
            compactGoalHigh[d] = goalHigh[d].longValueExact();
        }
        entryBytes = 128L + 8L * goalHigh.length;
        budget.note("count_match_coordinates", "certified_long; dimensions=" + goalHigh.length + "; entry_bytes=" + entryBytes);
    }

    /** Complete small simplex domains; no per-count Boolean expansion. */
    private boolean compositions(List<int[]> options, int[] values, int position, int remaining, int minimum) {
        charge();
        if (position == values.length) {
            if (minimum > 0) return true;
            if (options.size() >= 4096) return false;
            long bytes = 48L + 4L * values.length;
            if (!budget.tryReserve(bytes)) throw new LocalLimit();
            memory += bytes;
            options.add(values.clone());
            return true;
        }
        for (int value = position == values.length - 1 ? Math.max(0, minimum) : 0; value <= remaining; value++) {
            values[position] = value;
            if (!compositions(options, values, position + 1, remaining - value, minimum - value)) return false;
        }
        return true;
    }

    /** Small integer boxes need a few hash lookups, not a sort of every left state. */
    private void preparePointRange() {
        int[] widths = new int[goalLow.length];
        int states = 1;
        for (int d = 0; d < widths.length; d++) {
            charge();
            if (goalLow[d] == null || goalHigh[d] == null) return;
            BigInteger width = goalHigh[d].subtract(goalLow[d]).add(BigInteger.ONE);
            if (width.signum() <= 0 || width.compareTo(BigInteger.valueOf(64 / states)) > 0) return;
            widths[d] = width.intValueExact();
            states *= widths[d];
        }
        pointWidths = widths;
        pointStates = states;
    }

    private boolean fits() {
        long a = 1, b = 1;
        for (Domain domain : domains.stream().sorted(Comparator.comparingInt((Domain d) -> d.size).reversed()).toList()) {
            if (a <= b) a *= domain.size;
            else b *= domain.size;
            if (a > MAX_STATES || b > MAX_STATES) return false;
        }
        return true;
    }

    /** Enumerate only prefixes whose optimistic suffix still intersects every row. */
    private final class Enumeration {

        final int start, size;
        final int[] next, chosen, strides;
        final BigInteger[][] low, high;
        final BigInteger[][] reachable;
        final BigInteger[][] prefixes;
        final long[][] compactLow, compactHigh, compactPrefixes;
        BigInteger[] values;
        long[] compactValues;
        int depth, code;
        boolean ready, done;

        Enumeration(int start, int end, int otherStart, int otherEnd) {
            this.start = start;
            size = end - start;
            next = new int[size + 1];
            chosen = new int[size];
            strides = new int[size];
            prefixes = compactCoefficients == null ? new BigInteger[size + 1][goalHigh.length] : null;
            values = prefixes == null ? new BigInteger[goalHigh.length] : prefixes[0];
            Arrays.fill(values, BigInteger.ZERO);
            low = new BigInteger[size + 1][values.length];
            high = new BigInteger[size + 1][values.length];
            reachable = new BigInteger[size + 1][values.length];
            Arrays.fill(low[size], BigInteger.ZERO);
            Arrays.fill(high[size], BigInteger.ZERO);
            for (int i = otherStart; i < otherEnd; i++) addRange(i, low[size], high[size]);
            for (int i = size - 1; i >= 0; i--) {
                low[i] = low[i + 1].clone();
                high[i] = high[i + 1].clone();
                addRange(start + i, low[i], high[i]);
            }
            if (equalities && domains.stream().allMatch(domain -> domain.size <= 16)) {
                for (int d = 0; d < values.length; d++) {
                    if (packedCovers && d == 0) continue;
                    BigInteger width = high[0][d].subtract(low[0][d]);
                    if (width.compareTo(BigInteger.valueOf(32768)) > 0) continue;
                    long bytes = (size + 1L) * (64 + (width.longValueExact() + 8) / 8);
                    if (!budget.tryReserve(bytes)) continue;
                    memory += bytes;
                    BigInteger set = BigInteger.ONE;
                    for (int i = otherStart; i < otherEnd; i++) set = extend(set, i, d);
                    reachable[size][d] = set;
                    for (int i = size - 1; i >= 0; i--) reachable[i][d] = extend(reachable[i + 1][d], start + i, d);
                }
            }
            if (compactCoefficients != null) {
                compactLow = new long[size + 1][values.length];
                compactHigh = new long[size + 1][values.length];
                compactPrefixes = new long[size + 1][values.length];
                compactValues = compactPrefixes[0];
                for (int i = 0; i <= size; i++) for (int d = 0; d < values.length; d++) {
                    compactLow[i][d] = low[i][d].longValueExact();
                    compactHigh[i][d] = high[i][d].longValueExact();
                }
            } else compactLow = compactHigh = compactPrefixes = null;
            int stride = 1;
            for (int i = 0; i < size; i++) {
                strides[i] = stride;
                stride *= domains.get(start + i).size;
            }
        }

        void addRange(int i, BigInteger[] lower, BigInteger[] upper) {
            for (int d = 0; d < values.length; d++) {
                BigInteger a = BigInteger.ZERO, b = BigInteger.ZERO;
                for (var option : coefficients[i]) {
                    charge();
                    a = a.min(option[d]);
                    b = b.max(option[d]);
                }
                lower[d] = lower[d].add(a);
                upper[d] = upper[d].add(b);
            }
        }

        /** Exact one-row suffix sums; their intersection remains an overapproximation. */
        BigInteger extend(BigInteger previous, int variable, int dimension) {
            BigInteger offset = BigInteger.ZERO;
            for (var option : coefficients[variable]) offset = offset.min(option[dimension]);
            BigInteger result = BigInteger.ZERO;
            Set<Integer> shifts = new HashSet<>();
            for (var option : coefficients[variable]) {
                charge();
                int shift = option[dimension].subtract(offset).intValueExact();
                if (shifts.add(shift)) result = result.or(previous.shiftLeft(shift));
            }
            return result;
        }

        boolean step() {
            if (done || ready) return true;
            if (compactCoefficients != null) return stepCompact();
            for (int quantum = 0; quantum < 16; quantum++) {
                charge();
                if (depth == size) {
                    ready = true;
                    return true;
                }
                if (next[depth] == domains.get(start + depth).size) {
                    if (depth == 0) {
                        done = true;
                        return true;
                    }
                    depth--;
                    undo();
                    continue;
                }
                int option = next[depth]++;
                chosen[depth] = option;
                boolean viable = true;
                BigInteger[] child = prefixes[depth + 1];
                for (int d = 0; d < values.length; d++) {
                    charge();
                    if (packedCovers && d == 0) {
                        BigInteger mask = coefficients[start + depth][option][d];
                        if (values[d].and(mask).signum() != 0) { viable = false; break; }
                        child[d] = values[d].or(mask);
                        continue;
                    }
                    child[d] = values[d].add(coefficients[start + depth][option][d]);
                    BigInteger suffix = reachable[depth + 1][d];
                    if (suffix != null) {
                        // For an equality, the exact suffix set already checks
                        // both range endpoints as well as the holes. Avoid a
                        // separate interval check and its BigInteger additions.
                        BigInteger needed = goalHigh[d].subtract(child[d]).subtract(low[depth + 1][d]);
                        if (needed.signum() < 0 || needed.bitLength() > 31 || !suffix.testBit(needed.intValue())) {
                            viable = false;
                            break;
                        }
                    } else if (goalHigh[d] != null && child[d].add(low[depth + 1][d]).compareTo(goalHigh[d]) > 0 ||
                            goalLow[d] != null && child[d].add(high[depth + 1][d]).compareTo(goalLow[d]) < 0) {
                        viable = false;
                        break;
                    }
                }
                if (viable) {
                    code += strides[depth] * option;
                    values = child;
                    depth++;
                    next[depth] = 0;
                }
            }
            return false;
        }

        private boolean stepCompact() {
            for (int quantum = 0; quantum < 16; quantum++) {
                charge();
                if (depth == size) {
                    ready = true;
                    return true;
                }
                if (next[depth] == domains.get(start + depth).size) {
                    if (depth == 0) {
                        done = true;
                        return true;
                    }
                    depth--;
                    undo();
                    continue;
                }
                int option = next[depth]++;
                chosen[depth] = option;
                boolean viable = true;
                long[] child = compactPrefixes[depth + 1];
                for (int d = 0; d < child.length; d++) {
                    charge();
                    if (packedCovers && d == 0) {
                        long mask = compactCoefficients[start + depth][option][d];
                        if ((compactValues[d] & mask) != 0) { viable = false; break; }
                        child[d] = compactValues[d] | mask;
                        continue;
                    }
                    child[d] = compactValues[d] + compactCoefficients[start + depth][option][d];
                    BigInteger suffix = reachable[depth + 1][d];
                    if (suffix != null) {
                        long needed = compactGoalHigh[d] - child[d] - compactLow[depth + 1][d];
                        if (needed < 0 || needed > Integer.MAX_VALUE || !suffix.testBit((int) needed)) {
                            viable = false;
                            break;
                        }
                    } else if (child[d] + compactLow[depth + 1][d] > compactGoalHigh[d] ||
                            child[d] + compactHigh[depth + 1][d] < compactGoalLow[d]) {
                        viable = false;
                        break;
                    }
                }
                if (viable) {
                    code += strides[depth] * option;
                    compactValues = child;
                    depth++;
                    next[depth] = 0;
                }
            }
            return false;
        }

        void consume() {
            ready = false;
            if (size == 0) done = true;
            else {
                depth--;
                undo();
            }
        }

        void undo() {
            charge();
            code -= strides[depth] * chosen[depth];
            if (compactCoefficients != null) compactValues = compactPrefixes[depth];
            else values = prefixes[depth];
        }
    }

    private void decode(int code, int start, int end) {
        for (int i = start; i < end; i++) {
            Domain domain = domains.get(i);
            domain.assign(decoded, code % domain.size);
            code /= domain.size;
        }
    }

    private long rangeIndexCost() {
        // Leave cheap first witnesses on the original path. Pay for an index
        // only after repeated scans cover the linear tree and correlation sample.
        // Spatial refinement has its own admission based on actual query work.
        int dimensions = goalHigh.length;
        return Math.max(4096L, ranged.length * (2L * dimensions + 12) +
                16L * dimensions * dimensions + 64L * dimensions);
    }

    private void beginRange() {
        queryLow = new BigInteger[sum.length];
        queryHigh = new BigInteger[sum.length];
        for (int d = 0; d < sum.length; d++) {
            charge();
            queryLow[d] = goalLow[d] == null ? null : goalLow[d].subtract(sum[d]);
            queryHigh[d] = goalHigh[d] == null ? null : goalHigh[d].subtract(sum[d]);
        }
        if (rangeIndex != null) {
            rangeIndex.begin(queryLow, queryHigh);
            rangeCursor = 0;
            return;
        }
        int lo = 0, hi = ranged.length;
        while (lo < hi) {
            charge();
            int mid = (lo + hi) >>> 1;
            if (queryLow[0] != null && ranged[mid].values()[0].compareTo(queryLow[0]) < 0) lo = mid + 1;
            else hi = mid;
        }
        rangeCursor = lo;
    }

    private boolean inside(BigInteger[] values) {
        for (int d = 0; d < values.length; d++) {
            charge();
            if (queryLow[d] != null && values[d].compareTo(queryLow[d]) < 0 || queryHigh[d] != null && values[d].compareTo(queryHigh[d]) > 0) return false;
        }
        return true;
    }

    private void charge() {
        budget.check();
        if (++work > allowance && !retaining) throw new LocalLimit();
    }

    private boolean finish(boolean impossible, String detail) {
        infeasible = impossible && trials == 0;
        complete = true;
        budget.note("count_match", detail + "; choices=" + domains.size() + "; dimensions=" + (goalHigh == null ? 0 : goalHigh.length) +
                "; left_states=" + leftStates + "; right_states=" + rightStates + "; trial_counts=" + trials +
                "; proven_infeasible=" + infeasible + "; range_index=" + (rangeIndex != null) + "; work=" + work);
        return true;
    }

    public BigInteger[] counts() {
        return complete && counts != null ? counts.clone() : null;
    }

    /** Setup is paid and probing, enumeration or original-row validation is live. */
    boolean probing() {
        if (closest != null && !complete) return closest.enumerating();
        if (subsetLattice != null && !complete && phase == 1) return subsetLattice.progress() > 0;
        if (residueJoin != null && !complete && phase == 1) return residueJoin.probing();
        return !complete && phase >= 2 && phase <= 3 && (equalities || pointWidths != null);
    }

    /** Scheduling estimate for an admitted equality table, never a proof bound. */
    long continuationWork() {
        if (complete || costProbe || !equalities || phase < 1 || phase > 2) return 0;
        if (closest != null) return Math.max(0, closestTurn - closest.work());
        if (subsetLattice != null) return subsetLattice.remainingWork();
        if (residueJoin != null) return residueJoin.continuationWork();
        // Signature generation and complement lookup both scale with the
        // projected table dimensions. Keep one small turn for prefix overhead.
        long estimate = 4L * ((long) leftStates + rightStates) * goalHigh.length;
        return Math.max(0, estimate - work) + 262144;
    }

    @Override
    public boolean infeasible() {
        return complete && infeasible;
    }

    private boolean retaining, paused;

    CountMeetInMiddle retained() { retaining = true; return this; }
    public boolean paused() { return paused; }
    public long work() { return work; }
    public long progress() {
        return signatures + probes + latticeProgress + (closest == null ? 0 : closest.progress()) +
                (subsetLattice == null ? 0 : subsetLattice.progress()) +
                (residueJoin == null ? 0 : residueJoin.progress());
    }
    public boolean matches(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high) {
        return original.equals(rows) && Arrays.equals(lower, low) && Arrays.equals(upper, high);
    }
    public void resume(long quantum) {
        if (!paused || complete) throw new IllegalStateException("CountMeetInMiddle is not paused");
        allowance = CountContinuation.deadline(work, quantum, budget);
        paused = false;
    }

    @Override
    public void close() {
        complete = true;
        paused = false;
        if (rangeIndex != null) rangeIndex.close();
        rangeIndex = null;
        left.clear();
        compactLeft.clear();
        scalar = null;
        if (residueJoin != null) residueJoin.close();
        residueJoin = null;
        if (closest != null) closest.close();
        closest = null;
        if (subsetLattice != null) subsetLattice.close();
        subsetLattice = null;
        decoded = null;
        residueValues = null;
        rows.clear();
        budget.release(memory);
        memory = 0;
    }
}
