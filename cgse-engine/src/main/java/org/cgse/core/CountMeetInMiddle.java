// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Exact finite-domain matching. Every signature includes every remaining constraint. */
final class CountMeetInMiddle implements CountContinuation.WithProof {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    // Mask strides, point addresses and the projection width use signed int.
    private static final int MAX_INDEX = Integer.MAX_VALUE - 8;

    private final class Domain {

        final int[] variables;
        final boolean group;
        int size;
        boolean zero;
        int capacity, minimum, mass, rank;
        int[] allocation;


        Domain(int[] variables, int size, boolean group, boolean zero) {
            this.variables = variables;
            this.size = size;
            this.group = group;
            this.zero = zero;
        }

        // The projected rows consume the same lexicographic sequence. Keep
        // just one composition, including when decoding a non-monotone mask.
        private void seek(int option) {
            int last = variables.length - 1;
            if (allocation == null || option < rank) {
                if (allocation == null) allocation = new int[variables.length];
                else Arrays.fill(allocation, 0);
                allocation[last] = mass = minimum;
                rank = 0;
            }
            while (rank < option) {
                charge();
                if (mass < capacity) {
                    allocation[last]++;
                    mass++;
                } else {
                    int i = last;
                    while (i > 0 && allocation[i] == 0) { charge(); i--; }
                    if (i == 0) throw new IllegalStateException("Composition rank outside projected domain");
                    mass -= allocation[i] - 1;
                    allocation[i] = 0;
                    allocation[i - 1]++;
                    allocation[last] = Math.max(0, minimum - mass);
                    mass += allocation[last];
                }
                rank++;
            }
        }

        BigInteger value(Map<Integer, BigInteger> row, int option) {
            if (capacity > 0) {
                seek(option);
                BigInteger result = BigInteger.ZERO;
                for (int i = 0; i < variables.length; i++) {
                    charge();
                    if (allocation[i] != 0)
                        result = result.add(row.getOrDefault(variables[i], BigInteger.ZERO).multiply(BigInteger.valueOf(allocation[i])));
                }
                return result;
            }
            if (!group) return row.getOrDefault(variables[0], BigInteger.ZERO).multiply(BigInteger.valueOf(option));
            return zero && option == 0 ? BigInteger.ZERO : row.getOrDefault(variables[option - (zero ? 1 : 0)], BigInteger.ZERO);
        }

        void assign(BigInteger[] counts, int option) {
            if (capacity > 0) {
                seek(option);
                for (int i = 0; i < variables.length; i++) {
                    charge();
                    counts[variables[i]] = counts[variables[i]].add(BigInteger.valueOf(allocation[i]));
                }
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
    private BigInteger[][][] coefficients;
    private long[][][] compactCoefficients;
    private long[] compactGoalLow, compactGoalHigh, compactQuery;
    private BigInteger[] goalLow, goalHigh, sum, decoded, counts;
    private Projection projection;
    private Enumeration enumeratingLeft, enumeratingRight;
    private ScalarTable scalar;
    private CountResidueJoin residueJoin;
    private CountSubsetLattice subsetLattice;
    private CountSubsetClosest closest;
    private AnytimeQueue alternatives;
    private int coefficientBits;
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

    // Scalar search can only index a bounded box. Group compression happens once,
    // during initialization: a large product of raw widths cannot rule it out.
    static boolean supports(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                            BigInteger[] upper, PlanningBudget budget) {
        for (BigInteger end : upper) {
            budget.check();
            if (end == null) return false;
        }
        // A weighted live row distinguishes the matching scout from unit flow.
        // This is a choice of peer, never an infeasibility test.
        for (var row : rows) {
            boolean weighted = false;
            BigInteger maximum = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.check();
                int id = term.getKey();
                BigInteger value = term.getValue();
                maximum = maximum.add(value.multiply(value.signum() > 0 ? upper[id] : lower[id]));
                weighted |= value.abs().bitLength() > 1 && !lower[id].equals(upper[id]);
            }
            if (weighted && maximum.compareTo(row.upper()) > 0) return true;
        }
        return false;
    }

    CountMeetInMiddle(List<ExactLinearProgram.Constraint> original, BigInteger[] lower,
                      BigInteger[] upper, PlanningBudget budget) {
        this.original = original;
        this.lower = lower.clone();
        this.upper = upper.clone();
        this.budget = budget;
        long entries = original.stream().mapToLong(row -> row.terms().size()).sum();
        long bytes = 1024 + 192L * entries + 256L * original.size() + 256L * lower.length;
        if (!budget.tryReserve(bytes)) complete = true;
        else memory = bytes;
    }

    public boolean step() {
        if (complete) return true;
        budget.checkpoint();
        if (projection != null) return projection.step();
        charge();
        if (phase != 3) {
            if (alternatives != null) return stepAlternatives();
            if (scalar != null) return scalar.step();
            if (residueJoin != null) return stepTable();
        }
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
    }

    private boolean prepare() {
        BitSet grouped = new BitSet();
        for (var row : rows.entrySet()) {
            if (row.getValue().signum() <= 0 || row.getValue().bitLength() > 31 || row.getKey().size() < 2)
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
                if (reverse != null && reverse.negate().compareTo(row.getValue()) > 0)
                    return finish(true, "group_domain_empty");
                int minimum = reverse == null ? 0 : reverse.negate().max(BigInteger.ZERO).intValueExact();
                int options = compositions(ids.length, capacity, minimum);
                if (options == 0) continue;
                Domain domain = new Domain(ids, options, true, false);
                domain.capacity = capacity;
                domain.minimum = minimum;
                domains.add(domain);
            }
            for (int id : ids) grouped.set(id);
        }
        for (int id = 0; id < lower.length; id++) if (!grouped.get(id) && !lower[id].equals(upper[id])) {
            if (upper[id] == null) return finish(false, "unbounded_domain");
            BigInteger size = upper[id].subtract(lower[id]).add(BigInteger.ONE);
            if (size.signum() <= 0) return finish(true, "empty_domain");
            if (size.compareTo(BigInteger.valueOf(MAX_INDEX)) > 0) return finish(false, "domain_limit");
            domains.add(new Domain(new int[] { id }, size.intValueExact(), false, false));
        }
        domains.sort(Comparator.comparingInt((Domain domain) -> domain.size).reversed());
        // Omitting the empty group option is a candidate-only restriction.
        // Preserve the complete domain whenever its addresses are representable.
        if (!fits()) {
            for (Domain domain : domains) if (domain.zero) {
                domain.zero = false;
                domain.size--;
                trials++;
            }
        }
        if (!fits()) return finish(false, "state_address_limit");
        List<Domain> a = new ArrayList<>(), b = new ArrayList<>();
        long na = 1, nb = 1;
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
        long options = domains.stream().mapToLong(domain -> domain.size).sum();
        if (options > MAX_INDEX || options > Long.MAX_VALUE / 128 / Math.max(1, rows.size()))
            return finish(false, "projection_address_limit");
        int width = (int) options;
        projection = new Projection(width);
        return false;
    }

    // A single grouped row can encode more choices than the complete original
    // matrix has terms. Keep its position across owner yields and materialize
    // only rows that still constrain this product of bounded simplexes.
    private final class Projection {
        final int width;
        final Iterator<Map.Entry<Map<Integer, BigInteger>, BigInteger>> source = rows.entrySet().iterator();
        final Map<List<BigInteger>, BigInteger> active = new LinkedHashMap<>();
        Map<Integer, BigInteger> row;
        BigInteger bound, base, gcd;
        BigInteger[] values;
        int group, option, cursor;

        Projection(int width) { this.width = width; }

        boolean step() {
            if (row == null) {
                if (!source.hasNext()) {
                    projection = null;
                    return dimensions(width, active);
                }
                var next = source.next();
                Map<Integer, BigInteger> terms = next.getKey();
                bound = next.getValue();
                BigInteger minimum = BigInteger.ZERO, maximum = BigInteger.ZERO;
                for (var domain : domains) {
                    BigInteger min = null, max = null;
                    for (int id : domain.variables) {
                        charge();
                        BigInteger a = terms.getOrDefault(id, BigInteger.ZERO);
                        min = min == null ? a : min.min(a);
                        max = max == null ? a : max.max(a);
                    }
                    // Each variable can receive the full group capacity. A
                    // linear extremum assigns the chosen total to one column.
                    int low = domain.capacity != 0 ? domain.minimum : domain.group && !domain.zero ? 1 : 0;
                    int high = domain.capacity != 0 ? domain.capacity : domain.group ? 1 : domain.size - 1;
                    minimum = minimum.add(min.multiply(BigInteger.valueOf(min.signum() < 0 ? high : low)));
                    maximum = maximum.add(max.multiply(BigInteger.valueOf(max.signum() > 0 ? high : low)));
                }
                if (minimum.compareTo(bound) > 0) return finish(true, "group_bounds_infeasible");
                if (maximum.compareTo(bound) <= 0) return false;
                long bytes = 128L * width;
                if (!budget.tryReserve(bytes)) return finish(false, "projection_memory_limit");
                memory += bytes;
                values = new BigInteger[width];
                group = option = cursor = 0;
                gcd = BigInteger.ZERO;
                row = terms;
            }
            while (group < domains.size()) {
                var domain = domains.get(group);
                if (option == 0) {
                    base = domain.value(row, 0);
                    bound = bound.subtract(base);
                }
                do {
                    charge();
                    BigInteger value = option == 0 ? BigInteger.ZERO : domain.value(row, option).subtract(base);
                    values[cursor++] = value;
                    if (!BigInteger.ONE.equals(gcd)) gcd = gcd.gcd(value);
                    option++;
                    if (option < domain.size && budget.yieldRequested()) return false;
                } while (option < domain.size);
                group++;
                option = 0;
                if (budget.yieldRequested()) return false;
            }
            if (gcd.compareTo(BigInteger.ONE) > 0) {
                for (int i = 0; i < values.length; i++) values[i] = values[i].divide(gcd);
                BigInteger[] div = bound.divideAndRemainder(gcd);
                bound = div[1].signum() < 0 ? div[0].subtract(BigInteger.ONE) : div[0];
            }
            var key = List.of(values);
            var previous = active.putIfAbsent(key, bound);
            if (previous != null) {
                if (bound.compareTo(previous) < 0) active.put(key, bound);
                memory -= 128L * width;
                budget.release(128L * width);
            }
            values = null;
            row = null;
            return false;
        }
    }

    private boolean dimensions(int width, Map<List<BigInteger>, BigInteger> projected) {
        long scratch = 48L * width;
        if (!projected.isEmpty()) {
            if (!budget.tryReserve(scratch)) return finish(false, "aggregate_memory_limit");
            memory += scratch;
        }
        if (projected.isEmpty()) return decodeFirst();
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
        packCovers(dimensions, lows, highs, width);
        int dims = dimensions.size(), bits = 1;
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
        if (!equalities) preparePointRange();
        prepareCompact();
        return beginTables();
    }

    private boolean decodeFirst() {
        decoded = lower.clone();
        decode(0, 0, domains.size());
        rowIndex = 0;
        phase = 3;
        return false;
    }

    private void decodeBinary(long candidate) {
        decoded = lower.clone();
        decode((int) (candidate & ((1L << split) - 1)), 0, split);
        decode((int) (candidate >>> split), split, domains.size());
        rowIndex = 0;
        phase = 3;
    }

    // The binary table can prove a negative. Closest-vector and residue joins
    // only propose masks, which still go through the full row check in phase 3.
    // Price the reduction against the actual table dimensions, then let live
    // alternatives share measured service. No child owns a private work limit.
    private boolean binaryTables() {
        int n = domains.size();
        long[] weights = new long[n];
        long span = 0;
        for (int i = 0; i < n; i++) {
            charge();
            weights[i] = compactCoefficients[i][1][0];
            span += Math.abs(weights[i]);
        }
        var shape = CountResidueJoin.Shape.create(n, span);
        long tableBytes = scalarBytes(leftStates);
        long tableCost = scalarWork(leftStates, rightStates);
        boolean addressable = leftStates <= MAX_INDEX / 2;
        boolean sparse = span > (long) leftStates + rightStates;
        boolean residue = shape != null && (!addressable || tableBytes > budget.availableBytes() ||
                shape.work() < tableCost && shape.bytes() < tableBytes);
        long estimate = (long) n * n * (Long.SIZE - Long.numberOfLeadingZeros(span));
        // Compare initial work at the same boundary. A row in the
        // exact index serves both a subset and its complement. If we
        // can fill that table sooner than prepare the heuristic, use it.
        if (trials == 0 && !residue && addressable && tableBytes <= budget.availableBytes() &&
                (leftStates >>> 1) <= estimate && startScalar()) return true;
        if (sparse && estimate < (residue ? shape.work() : tableCost)) {
            closest = CountSubsetClosest.create(weights, compactGoalHigh[0], budget);
            if (closest != null) {
                alternatives = new AnytimeQueue(budget);
                alternatives.add(closest);
            }
            long started = budget.threadTicks();
            boolean lattice;
            try { lattice = CountSubsetLattice.eligible(weights, budget); }
            finally { work += charges.add(budget, started); }
            if (lattice) {
                subsetLattice = new CountSubsetLattice(weights, compactGoalHigh[0], budget);
                if (alternatives == null) alternatives = new AnytimeQueue(budget);
                alternatives.add(subsetLattice);
            }
        }
        if (residue || !startScalar()) {
            if (shape != null) shape = shape.fit(budget.availableBytes());
            if (shape != null) residueJoin = new CountResidueJoin(weights, compactGoalHigh[0], budget, shape);
        }
        if (scalar == null && residueJoin == null) return alternatives != null;
        if (alternatives != null) alternatives.add(this);
        return true;
    }

    private boolean startScalar() {
        if (leftStates > MAX_INDEX / 2) return false;
        long bytes = scalarBytes(leftStates);
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        scalar = new ScalarTable();
        budget.note("count_match_scalar", "gray_binary; table_bytes=" + bytes +
                "; left=" + leftStates + "; right=" + rightStates + "; representatives=" + scalar.buildSize);
        return true;
    }

    private boolean stepAlternatives() {
        var choice = alternatives.select();
        if (choice == null) return finish(false, "binary_candidates_exhausted");
        try (var turn = choice.begin()) {
            if (choice.key() == this) {
                boolean done = stepTable();
                if (residueJoin == null && scalar == null) choice.finish();
                return done;
            }
            long mask;
            if (choice.key() == closest) {
                long start = closest.work();
                try { if (!closest.step()) return false; }
                finally { work += closest.work() - start; }
                mask = closest.candidate();
                latticeProgress += closest.progress();
                closest.close();
                closest = null;
            } else {
                long start = subsetLattice.work();
                try { if (!subsetLattice.step()) return false; }
                finally { work += subsetLattice.work() - start; }
                mask = subsetLattice.candidate();
                latticeProgress += subsetLattice.progress();
                subsetLattice.close();
                subsetLattice = null;
            }
            choice.finish();
            if (mask >= 0) decodeBinary(mask);
            else if (subsetLattice == null && closest == null && (scalar != null || residueJoin != null))
                alternatives = null;
            return false;
        }
    }

    private boolean stepTable() {
        if (scalar != null) return scalar.step();
        long start = residueJoin.work();
        try { if (!residueJoin.step()) return false; }
        finally { work += residueJoin.work() - start; }
        long mask = residueJoin.candidate();
        if (mask >= 0) decodeBinary(mask);
        else {
            latticeProgress += residueJoin.progress();
            residueJoin.close();
            residueJoin = null;
            // A missed residue bucket is not an infeasibility certificate. Reuse
            // its returned storage for an exhaustive table when representable.
            if (!startScalar() && alternatives == null) return finish(false, "residue_candidate_exhausted");
        }
        return false;
    }

    private boolean beginTables() {
        int dims = goalHigh.length;
        if (!packedCovers && equalities && compactCoefficients != null && dims == 1 &&
                domains.stream().allMatch(domain -> domain.size == 2) && binaryTables()) {
            phase = 1;
            return false;
        }
        budget.note("count_match_admission", "left=" + leftStates + "; right=" + rightStates +
                "; dimensions=" + dims + "; coefficient_bits=" + coefficientBits);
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
    // Stars and bars for total in [minimum, capacity]. Stop computing once
    // the count cannot be represented or even one projection cannot fit.
    private int compositions(int n, int capacity, int minimum) {
        long cap = Math.min(MAX_INDEX, budget.availableBytes() / 128 / Math.max(1, rows.size()));
        // All points at the upper boundary alone contribute C(capacity+n-1, n-1).
        BigInteger top = choose((long) capacity + n - 1, n - 1, cap);
        if (top == null) return 0;
        BigInteger total = top.multiply(BigInteger.valueOf((long) capacity + n)).divide(BigInteger.valueOf(n));
        if (minimum > 0)
            total = total.subtract(choose((long) minimum + n - 1, n, Long.MAX_VALUE));
        return total.compareTo(BigInteger.valueOf(cap)) > 0 ? 0 : total.intValueExact();
    }

    private BigInteger choose(long n, int k, long cap) {
        BigInteger size = BigInteger.ONE;
        for (int i = 1; i <= Math.min(n - k, k); i++) {
            charge();
            size = size.multiply(BigInteger.valueOf(n - i + 1)).divide(BigInteger.valueOf(i));
            if (size.compareTo(BigInteger.valueOf(cap)) > 0) return null;
        }
        return size;
    }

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
        for (Domain domain : domains) {
            if (a <= b) a *= domain.size;
            else b *= domain.size;
            if (a > MAX_INDEX || b > MAX_INDEX) return false;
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
        return CountRangeIndex.buildCost(ranged.length, goalHigh.length);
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
        work++;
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
        return !complete && (phase >= 2 && (equalities || pointWidths != null) ||
                closest != null && closest.enumerating() || subsetLattice != null && subsetLattice.progress() > 0 ||
                residueJoin != null && residueJoin.probing());
    }

    @Override
    public boolean infeasible() {
        return complete && infeasible;
    }

    public long work() { return work; }
    public long progress() {
        return signatures + probes + latticeProgress + (closest == null ? 0 : closest.progress()) +
                (subsetLattice == null ? 0 : subsetLattice.progress()) +
                (residueJoin == null ? 0 : residueJoin.progress());
    }
    public boolean matches(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high) {
        return original.equals(rows) && Arrays.equals(lower, low) && Arrays.equals(upper, high);
    }
    @Override
    public void close() {
        complete = true;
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
        alternatives = null;
        projection = null;
        rows.clear();
        budget.release(memory);
        memory = 0;
    }
}
