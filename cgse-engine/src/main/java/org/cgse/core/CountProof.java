// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.io.*;
import java.math.BigInteger;
import java.nio.file.*;
import java.util.*;

/** Portable scoped integer certificates and an independent arithmetic checker. */
public final class CountProof {

    static final long MAX_ARCHIVE_MEMORY = 128L << 20;
    static final int MAX_VARIABLES = 16384;
    // CGPF records whether each induction step includes synthetic idle moves.
    private static final int INDUCTION_MODE = 0x43475046;

    private CountProof() {}

    /**
     * Compute shape and hash from the immutable coefficients exactly once.
     * A proof archive never supplies these fields. Local checks can inspect a
     * premise in one tick and charge coefficients as they actually use them.
     */
    private static final class Terms extends AbstractMap<Integer, BigInteger> {
        private final Map<Integer, BigInteger> entries;
        private final int last, bits, hash;

        Terms(Map<Integer, BigInteger> source) {
            this(source, false);
        }

        // Only the decoder may transfer a private sorted tree or a frozen
        // empty/singleton map. External inputs are always copied.
        private Terms(Map<Integer, BigInteger> source, boolean owned) {
            Map<Integer, BigInteger> sorted;
            if (owned) sorted = source;
            else if (source.isEmpty()) sorted = Map.of();
            else if (source.size() == 1) {
                var only = source.entrySet().iterator().next();
                sorted = Collections.singletonMap(Objects.requireNonNull(only.getKey()), only.getValue());
            } else sorted = new TreeMap<>(source);
            int max = -1, width = 0, digest = 0;
            for (var term : sorted.entrySet()) {
                int id = term.getKey();
                var v = term.getValue();
                digest += id ^ Objects.hashCode(v);
                max = id < 0 || v == null ? Integer.MAX_VALUE : Math.max(max, id);
                if (v != null) width = Math.max(width, v.bitLength());
            }
            entries = sorted instanceof TreeMap ? Collections.unmodifiableMap(sorted) : sorted;
            last = max;
            bits = width;
            hash = digest;
        }

        @Override public Set<Entry<Integer, BigInteger>> entrySet() { return entries.entrySet(); }
        @Override public BigInteger get(Object key) { return entries.get(key); }
        @Override public boolean containsKey(Object key) { return entries.containsKey(key); }
        @Override public int hashCode() { return hash; }
    }

    public record Row(Map<Integer, BigInteger> terms, BigInteger upper) {

        public Row {
            if (!(terms instanceof Terms)) terms = new Terms(terms);
        }

        boolean validFor(int columns, int bits) {
            var data = (Terms) terms;
            return upper != null && data.last < columns && data.bits <= bits && upper.bitLength() <= bits;
        }
    }

    public record Fraction(BigInteger numerator, BigInteger denominator) {

        public Fraction {
            if (denominator.signum() <= 0) throw new IllegalArgumentException("Nonpositive denominator");
        }

        Fraction add(Fraction other) {
            BigInteger n = numerator.multiply(other.denominator).add(other.numerator.multiply(denominator));
            BigInteger d = denominator.multiply(other.denominator), gcd = n.gcd(d);
            return new Fraction(n.divide(gcd), d.divide(gcd));
        }

        Fraction multiply(BigInteger value) {
            return new Fraction(numerator.multiply(value), denominator);
        }
    }

    /** Premises over nonnegative integer counts. Supply branch and domain assumptions explicitly.
     * Translate signed coordinates first, including learned rows and exclusions. The label alone
     * cannot establish a model binding or a whole-order conclusion. */
    public record Certificate(String scope, int variables, List<Row> axioms, List<List<Row>> forbidden,
                              List<Fraction> farkas, boolean closed, List<Combination> derived) {

        public Certificate(String scope, int variables, List<Row> axioms, List<List<Row>> forbidden,
                           List<Fraction> farkas, boolean closed) {
            this(scope, variables, axioms, forbidden, farkas, closed, List.of());
        }

        public Certificate {
            axioms = List.copyOf(axioms);
            forbidden = forbidden.stream().map(List::copyOf).toList();
            farkas = List.copyOf(farkas);
            derived = List.copyOf(derived);
        }
    }

    @FunctionalInterface
    interface Replay<P> {
        Verdict verify(P proof, long maximumWork, java.util.function.LongConsumer charged);
    }

    // Public replay has its own caller-provided ceiling. An in-request
    // implication is one atomic certificate: the verifier sees exactly the
    // request's current room and debits actual service, also on rejection.
    // An incomplete replay never licenses a cut.
    static <P> Verdict replay(P proof, PlanningBudget budget, Replay<P> checker) {
        return checker.verify(proof, budget.requireSearchRoom(), budget::charge);
    }

    public enum Verdict {
        VERIFIED,
        INVALID,
        INCOMPLETE
    }

    /** Parents index axioms followed by earlier consequences; no forward references. */
    public record Combination(Map<Integer, BigInteger> parents, BigInteger divisor, Row consequence) {

        public Combination {
            parents = Collections.unmodifiableMap(new TreeMap<>(parents));
        }
    }

    public record Derivation(String scope, int variables, List<Row> axioms, List<Combination> steps) {

        public Derivation {
            axioms = List.copyOf(axioms);
            steps = List.copyOf(steps);
        }
    }

    /** A lifted cover, checked by an independent profit-indexed knapsack DP. */
    public record Knapsack(String scope, int variables, Row source, List<BigInteger> lower, List<BigInteger> upper, Row consequence) {

        public Knapsack {
            lower = List.copyOf(lower);
            upper = Collections.unmodifiableList(new ArrayList<>(upper));
        }
    }

    /** Frontier overapproximations for a completely closed integer decision diagram. */
    public record Diagram(String scope, int variables, List<Row> axioms, List<BigInteger> lower, List<BigInteger> upper,
                          List<Integer> order, List<List<List<BigInteger>>> layers) {

        public Diagram {
            axioms = List.copyOf(axioms);
            lower = List.copyOf(lower);
            upper = List.copyOf(upper);
            order = List.copyOf(order);
            layers = layers.stream().map(layer -> layer.stream().map(List::copyOf).toList()).toList();
        }
    }

    /** Boolean lex leaders preserve at least the least assignment in every orbit. */
    public record Symmetry(String scope, int variables, List<Row> axioms, List<List<Integer>> permutations, List<Row> leaders) {

        public Symmetry {
            axioms = List.copyOf(axioms);
            permutations = permutations.stream().map(List::copyOf).toList();
            leaders = List.copyOf(leaders);
        }
    }

    static boolean supportsSymmetry(int variables, int axioms, int permutations) {
        return variables >= 1 && variables <= 192 && axioms <= 1024 && permutations <= 16;
    }

    public static Verdict verify(Symmetry proof, long maximumWork) {
        return verify(proof, maximumWork, ignored -> {});
    }

    static Verdict verify(Symmetry proof, long maximumWork, java.util.function.LongConsumer charged) {
        if (maximumWork <= 0) return Verdict.INCOMPLETE;
        if (proof == null) return Verdict.INVALID;
        int n = proof.variables;
        if (!supportsSymmetry(n, proof.axioms.size(), proof.permutations.size()) ||
                proof.permutations.size() != proof.leaders.size())
            return Verdict.INVALID;
        long[] work = { maximumWork };
        try {
            for (Row row : proof.axioms) if (!inspect(row, n, work)) return Verdict.INVALID;
            Set<Row> original = new HashSet<>(proof.axioms);
            for (int k = 0; k < proof.permutations.size(); k++) {
                var permutation = proof.permutations.get(k);
                if (permutation.size() != n || new HashSet<>(permutation).size() != n ||
                        permutation.stream().anyMatch(i -> i < 0 || i >= n))
                    return Verdict.INVALID;
                for (Row row : proof.axioms) {
                    Map<Integer, BigInteger> transformed = new TreeMap<>();
                    for (var e : row.terms.entrySet()) {
                        tick(work);
                        transformed.put(permutation.get(e.getKey()), e.getValue());
                    }
                    if (!original.contains(new Row(transformed, row.upper))) return Verdict.INVALID;
                }
                Map<Integer, BigInteger> terms = new TreeMap<>();
                BigInteger weight = BigInteger.ONE;
                for (int i = n - 1; i >= 0; i--) {
                    tick(work);
                    terms.merge(i, weight, BigInteger::add);
                    terms.merge(permutation.get(i), weight.negate(), BigInteger::add);
                    weight = weight.shiftLeft(1);
                }
                terms.values().removeIf(v -> v.signum() == 0);
                if (!proof.leaders.get(k).equals(new Row(terms, BigInteger.ZERO))) return Verdict.INVALID;
            }
            return Verdict.VERIFIED;
        } catch (CheckLimit limit) {
            return Verdict.INCOMPLETE;
        } finally {
            charged.accept(maximumWork - work[0]);
        }
    }

    public static Verdict verify(Diagram proof, long maximumWork) {
        if (maximumWork <= 0) return Verdict.INCOMPLETE;
        if (proof == null) return Verdict.INVALID;
        int columns = proof.variables, m = proof.axioms.size();
        if (columns < 0 || columns > 16384 || m > 512 || proof.lower.size() != columns || proof.upper.size() != columns ||
                proof.order.size() != columns || proof.layers.isEmpty() || proof.layers.size() > 129 ||
                proof.layers.size() > columns + 1 || proof.layers.get(0).size() != 1)
            return Verdict.INVALID;
        long[] work = { maximumWork };
        try {
            // The order may end with coordinates absent from the proof's
            // rows or fixed by the supplied box. Derive this fact afresh.
            var used = new BitSet(columns);
            for (Row row : proof.axioms) {
                if (!inspect(row, columns, work)) return Verdict.INVALID;
                for (int id : row.terms.keySet()) {
                    tick(work);
                    used.set(id);
                }
            }
            for (var layer : proof.layers) for (var state : layer) {
                charge(work, 1L + state.size());
                if (state.size() != m) return Verdict.INVALID;
            }
            int[] width = new int[columns];
            var seen = new BitSet(columns);
            int n = proof.layers.size() - 1;
            for (int at = 0; at < columns; at++) {
                tick(work);
                int id = proof.order.get(at);
                if (id < 0 || id >= columns || seen.get(id)) return Verdict.INVALID;
                seen.set(id);
                BigInteger span = proof.upper.get(id).subtract(proof.lower.get(id));
                if (span.signum() < 0) return Verdict.INVALID;
                if (!used.get(id) || span.signum() == 0) continue;
                if (span.compareTo(BigInteger.valueOf(64)) > 0) return Verdict.INVALID;
                n = Math.max(n, at + 1);
                width[id] = span.intValueExact();
            }
            if (n > 128) return Verdict.INVALID;
            BigInteger[][] suffixMin = new BigInteger[n + 1][m];
            Arrays.fill(suffixMin[n], BigInteger.ZERO);
            BigInteger[] maximum = new BigInteger[m];
            Arrays.fill(maximum, BigInteger.ZERO);
            for (int k = n - 1; k >= 0; k--) for (int r = 0; r < m; r++) {
                tick(work);
                int id = proof.order.get(k);
                BigInteger extent = proof.axioms.get(r).terms.getOrDefault(id, BigInteger.ZERO).multiply(BigInteger.valueOf(width[id]));
                suffixMin[k][r] = suffixMin[k + 1][r].add(extent.min(BigInteger.ZERO));
                if (extent.signum() > 0) maximum[r] = maximum[r].add(extent);
            }
            for (int r = 0; r < m; r++) {
                Row row = proof.axioms.get(r);
                BigInteger residual = row.upper;
                for (var term : row.terms.entrySet()) {
                    tick(work);
                    residual = residual.subtract(term.getValue().multiply(proof.lower.get(term.getKey())));
                }
                if (!residual.equals(proof.layers.get(0).get(0).get(r))) return Verdict.INVALID;
            }
            for (int k = 0; k + 1 < proof.layers.size(); k++) {
                int id = proof.order.get(k);
                // All edges of a layer have the same remaining domains.
                for (int r = 0; r < m; r++) {
                    tick(work);
                    BigInteger a = proof.axioms.get(r).terms.get(id);
                    if (a != null && a.signum() > 0) maximum[r] = maximum[r].subtract(a.multiply(BigInteger.valueOf(width[id])));
                }
                for (var state : proof.layers.get(k)) for (int value = 0; value <= width[id]; value++) {
                    List<BigInteger> successor = new ArrayList<>();
                    boolean blocked = false;
                    for (int r = 0; r < m; r++) {
                        tick(work);
                        BigInteger coefficient = proof.axioms.get(r).terms.getOrDefault(id, BigInteger.ZERO);
                        BigInteger capacity = state.get(r).subtract(coefficient.multiply(BigInteger.valueOf(value)));
                        if (capacity.compareTo(suffixMin[k + 1][r]) < 0) {
                            blocked = true;
                            break;
                        }
                            successor.add(capacity.min(maximum[r]));
                    }
                    if (blocked) continue;
                    boolean covered = false;
                    for (var next : proof.layers.get(k + 1)) {
                        boolean dominates = true;
                        for (int r = 0; r < m; r++) {
                            tick(work);
                            if (next.get(r).compareTo(successor.get(r)) < 0) {
                                dominates = false;
                                break;
                            }
                        }
                        if (dominates) {
                            covered = true;
                            break;
                        }
                    }
                    if (!covered) return Verdict.INVALID;
                }
            }
            var last = proof.layers.get(proof.layers.size() - 1);
            return last.isEmpty() || proof.layers.size() == n + 1 && last.stream().allMatch(state -> state.stream().anyMatch(v -> v.signum() < 0)) ?
                    Verdict.VERIFIED : Verdict.INVALID;
        } catch (CheckLimit limit) {
            return Verdict.INCOMPLETE;
        }
    }

    public static Verdict verify(Knapsack proof, long maximumWork) {
        if (maximumWork <= 0) return Verdict.INCOMPLETE;
        if (proof == null) return Verdict.INVALID;
        if (proof.variables < 0 || proof.variables > 16384 ||
                proof.lower.size() != proof.variables || proof.upper.size() != proof.variables ||
                !valid(proof.source, proof.variables) || !valid(proof.consequence, proof.variables))
            return Verdict.INVALID;
        long[] work = { maximumWork };
        try {
            BigInteger capacity = proof.source.upper, rhs = proof.consequence.upper;
            for (var term : proof.source.terms.entrySet()) {
                tick(work);
                int id = term.getKey();
                BigInteger low = proof.lower.get(id), high = proof.upper.get(id);
                if (low == null || high != null && high.compareTo(low) < 0) return Verdict.INVALID;
                BigInteger endpoint = term.getValue().signum() >= 0 ? low : high;
                if (endpoint == null) return Verdict.INVALID;
                capacity = capacity.subtract(term.getValue().multiply(endpoint));
            }
            if (capacity.signum() < 0) return Verdict.VERIFIED;
            List<BigInteger> weights = new ArrayList<>();
            List<Integer> profits = new ArrayList<>();
            int total = 0;
            for (var term : proof.consequence.terms.entrySet()) {
                tick(work);
                int id = term.getKey();
                BigInteger weight = proof.source.terms.get(id);
                if (weight == null || weight.signum() != term.getValue().signum() || proof.upper.get(id) == null ||
                        !proof.upper.get(id).subtract(proof.lower.get(id)).equals(BigInteger.ONE))
                    return Verdict.INVALID;
                BigInteger profit = term.getValue().abs();
                if (profit.bitLength() > 17 || total + profit.intValue() > 131072) return Verdict.INCOMPLETE;
                total += profit.intValue();
                profits.add(profit.intValue());
                weights.add(weight.abs());
                rhs = rhs.subtract(term.getValue().multiply(weight.signum() > 0 ? proof.lower.get(id) : proof.upper.get(id)));
            }
            BigInteger[] minimum = new BigInteger[total + 1];
            minimum[0] = BigInteger.ZERO;
            int used = 0;
            for (int i = 0; i < profits.size(); i++) {
                int profit = profits.get(i);
                for (int p = used; p >= 0; p--) {
                    tick(work);
                    if (minimum[p] == null) continue;
                    BigInteger value = minimum[p].add(weights.get(i));
                    if (minimum[p + profit] == null || value.compareTo(minimum[p + profit]) < 0) minimum[p + profit] = value;
                }
                used += profit;
            }
            for (int p = total; p >= 0; p--) {
                tick(work);
                if (minimum[p] != null && minimum[p].compareTo(capacity) <= 0)
                    return BigInteger.valueOf(p).compareTo(rhs) <= 0 ? Verdict.VERIFIED : Verdict.INVALID;
            }
            return Verdict.INVALID;
        } catch (CheckLimit limit) {
            return Verdict.INCOMPLETE;
        }
    }

    /** Exact nonnegative elimination and integral division, checked without the search kernel. */
    public static Verdict verify(Derivation proof, long maximumWork) {
        return verify(proof, maximumWork, ignored -> {});
    }

    static Verdict verify(Derivation proof, long maximumWork, java.util.function.LongConsumer charged) {
        if (maximumWork <= 0) return Verdict.INCOMPLETE;
        if (proof == null) return Verdict.INVALID;
        if (proof.variables < 0 || proof.variables > 16384) return Verdict.INVALID;
        long[] work = { maximumWork };
        try {
            for (Row row : proof.axioms) if (!inspect(row, proof.variables, work)) return Verdict.INVALID;
            List<Row> available = new ArrayList<>(proof.axioms);
            return derive(proof.variables, available, proof.steps, work) ? Verdict.VERIFIED : Verdict.INVALID;
        } catch (CheckLimit limit) {
            return Verdict.INCOMPLETE;
        } finally {
            charged.accept(maximumWork - work[0]);
        }
    }

    private static boolean derive(int variables, List<Row> available, List<Combination> steps, long[] work) {
        for (Combination step : steps) {
            if (step.divisor == null || step.divisor.signum() <= 0 || !inspect(step.consequence, variables, work)) return false;
            Map<Integer, BigInteger> sum = new TreeMap<>();
            BigInteger bound = BigInteger.ZERO;
            for (var parent : step.parents.entrySet()) {
                tick(work);
                if (parent.getKey() < 0 || parent.getKey() >= available.size() || parent.getValue() == null || parent.getValue().signum() < 0) return false;
                Row row = available.get(parent.getKey());
                bound = bound.add(parent.getValue().multiply(row.upper));
                for (var term : row.terms.entrySet()) {
                    tick(work);
                    sum.merge(term.getKey(), parent.getValue().multiply(term.getValue()), BigInteger::add);
                }
            }
            Map<Integer, BigInteger> divided = new TreeMap<>();
            for (var term : sum.entrySet()) {
                tick(work);
                var qr = term.getValue().divideAndRemainder(step.divisor);
                if (qr[1].signum() != 0) return false;
                if (qr[0].signum() != 0) divided.put(term.getKey(), qr[0]);
            }
            if (!new Row(divided, floor(bound, step.divisor)).equals(step.consequence)) return false;
            available.add(step.consequence);
        }
        return true;
    }

    /** Signed combinations require both directions of every used equality. */
    public record Divisibility(String scope, int variables, List<Row> axioms, List<BigInteger> multipliers) {

        public Divisibility {
            axioms = List.copyOf(axioms);
            multipliers = List.copyOf(multipliers);
        }
    }

    public enum RoundingKind {
        FLOOR,
        MIR,
        TABLEAU
    }

    /** Scoped rounding or an integer-tableau disjunction after an explicit lower-bound shift. */
    public record Rounding(String scope, int variables, List<Row> axioms, List<BigInteger> multipliers,
                           BigInteger divisor, List<BigInteger> lower, Row consequence, RoundingKind kind) {

        public Rounding(String scope, int variables, List<Row> axioms, List<BigInteger> multipliers,
                        BigInteger divisor, List<BigInteger> lower, Row consequence) {
            this(scope, variables, axioms, multipliers, divisor, lower, consequence, RoundingKind.FLOOR);
        }

        public Rounding(String scope, int variables, List<Row> axioms, List<BigInteger> multipliers,
                        BigInteger divisor, List<BigInteger> lower, Row consequence, boolean mixedInteger) {
            this(scope, variables, axioms, multipliers, divisor, lower, consequence, mixedInteger ? RoundingKind.MIR : RoundingKind.FLOOR);
        }

        public boolean mixedInteger() {
            return kind == RoundingKind.MIR;
        }

        public Rounding {
            axioms = List.copyOf(axioms);
            multipliers = List.copyOf(multipliers);
            lower = List.copyOf(lower);
        }
    }

    /** Each pair of distinct binary literals has an explicit conflicting row. */
    public record Clique(String scope, int variables, List<Row> axioms, List<BigInteger> lower,
                         List<BigInteger> upper, List<Integer> literals, List<Integer> witnesses, Row consequence) {

        public Clique {
            axioms = List.copyOf(axioms);
            lower = List.copyOf(lower);
            upper = Collections.unmodifiableList(new ArrayList<>(upper));
            literals = List.copyOf(literals);
            witnesses = List.copyOf(witnesses);
        }
    }

    static boolean supportsClique(int variables, int literals) {
        return variables >= 0 && variables <= 16384 && literals >= 2 && literals <= 256;
    }

    public static Verdict verify(Clique proof, long maximumWork) {
        return verify(proof, maximumWork, ignored -> {});
    }

    static Verdict verify(Clique proof, long maximumWork, java.util.function.LongConsumer charged) {
        if (maximumWork <= 0) return Verdict.INCOMPLETE;
        if (proof == null) return Verdict.INVALID;
        if (!supportsClique(proof.variables, proof.literals.size()) ||
                proof.lower.size() != proof.variables || proof.upper.size() != proof.variables ||
                proof.witnesses.size() != proof.literals.size() * (proof.literals.size() - 1) / 2)
            return Verdict.INVALID;
        long[] work = { maximumWork };
        try {
            for (Row row : proof.axioms) if (!inspect(row, proof.variables, work)) return Verdict.INVALID;
            Set<Row> known = new HashSet<>(proof.axioms);
            // A clique certificate only relies on the coordinates in its
            // literals and pair witnesses. Unrelated ambient variables need
            // no artificial Boolean bounds or domain axioms.
            BitSet support = new BitSet(proof.variables);
            for (int literal : proof.literals) {
                tick(work);
                if (literal < 0 || literal / 2 >= proof.variables) return Verdict.INVALID;
                support.set(literal / 2);
            }
            for (int index : proof.witnesses) {
                tick(work);
                if (index < 0 || index >= proof.axioms.size()) return Verdict.INVALID;
                for (int id : proof.axioms.get(index).terms.keySet()) { tick(work); support.set(id); }
            }
            for (int id = support.nextSetBit(0); id >= 0; id = support.nextSetBit(id + 1)) {
                tick(work);
                var low = proof.lower.get(id);
                var high = proof.upper.get(id);
                if (low == null || !known.contains(new Row(Map.of(id, BigInteger.ONE.negate()), low.negate())) ||
                        high != null && (!known.contains(new Row(Map.of(id, BigInteger.ONE), high)) || high.compareTo(low) < 0))
                    return Verdict.INVALID;
            }
            Map<Integer, BigInteger> terms = new TreeMap<>();
            BigInteger limit = BigInteger.ONE;
            for (int literal : proof.literals) {
                tick(work);
                int id = literal / 2;
                if (literal < 0 || id >= proof.variables || terms.containsKey(id) || proof.upper.get(id) == null ||
                        !proof.upper.get(id).subtract(proof.lower.get(id)).equals(BigInteger.ONE))
                    return Verdict.INVALID;
                terms.put(id, (literal & 1) == 1 ? BigInteger.ONE : BigInteger.ONE.negate());
                limit = (literal & 1) == 1 ? limit.add(proof.lower.get(id)) : limit.subtract(proof.upper.get(id));
            }
            if (!new Row(terms, limit).equals(proof.consequence)) return Verdict.INVALID;
            int cursor = 0;
            for (int i = 0; i < proof.literals.size(); i++) for (int j = i + 1; j < proof.literals.size(); j++) {
                tick(work);
                int index = proof.witnesses.get(cursor++);
                if (index < 0 || index >= proof.axioms.size()) return Verdict.INVALID;
                Row row = proof.axioms.get(index);
                BigInteger minimum = BigInteger.ZERO;
                int a = proof.literals.get(i), b = proof.literals.get(j);
                for (var term : row.terms.entrySet()) {
                    tick(work);
                    int id = term.getKey();
                    BigInteger endpoint = term.getValue().signum() >= 0 ? proof.lower.get(id) : proof.upper.get(id);
                    if (id == a / 2) endpoint = (a & 1) == 1 ? proof.upper.get(id) : proof.lower.get(id);
                    if (id == b / 2) endpoint = (b & 1) == 1 ? proof.upper.get(id) : proof.lower.get(id);
                    if (endpoint == null) return Verdict.INVALID;
                    minimum = minimum.add(term.getValue().multiply(endpoint));
                }
                if (minimum.compareTo(row.upper) <= 0) return Verdict.INVALID;
            }
            return Verdict.VERIFIED;
        } catch (CheckLimit limit) {
            return Verdict.INCOMPLETE;
        } finally {
            charged.accept(maximumWork - work[0]);
        }
    }

    public static Verdict verify(Rounding proof, long maximumWork) {
        return verify(proof, maximumWork, unused -> {});
    }

    static Verdict verify(Rounding proof, long maximumWork, java.util.function.LongConsumer charged) {
        if (maximumWork <= 0) return Verdict.INCOMPLETE;
        if (proof == null) return Verdict.INVALID;
        if (proof.variables < 0 || proof.variables > 16384 ||
                proof.axioms.size() != proof.multipliers.size() || proof.lower.size() != proof.variables ||
                proof.divisor == null || proof.divisor.signum() <= 0 || proof.kind == null || !valid(proof.consequence, proof.variables))
            return Verdict.INVALID;
        long[] work = { maximumWork };
        try {
            Set<Row> known = new HashSet<>();
            Map<Integer, BigInteger> sum = new TreeMap<>();
            BigInteger constant = BigInteger.ZERO;
            for (int i = 0; i < proof.axioms.size(); i++) {
                var row = proof.axioms.get(i);
                var weight = proof.multipliers.get(i);
                if (!inspect(row, proof.variables, work) || weight == null ||
                        weight.signum() < 0 && proof.kind != RoundingKind.TABLEAU) return Verdict.INVALID;
                known.add(row);
                if (weight.signum() == 0) continue;
                constant = constant.add(row.upper.multiply(weight));
                for (var term : row.terms.entrySet()) {
                    tick(work);
                    sum.merge(term.getKey(), term.getValue().multiply(weight), BigInteger::add);
                }
            }
            for (int id = 0; id < proof.variables; id++) {
                tick(work);
                BigInteger low = proof.lower.get(id);
                if (low == null || !known.contains(new Row(Map.of(id, BigInteger.ONE.negate()), low.negate()))) return Verdict.INVALID;
                constant = constant.subtract(sum.getOrDefault(id, BigInteger.ZERO).multiply(low));
            }
            BigInteger remainder = constant.mod(proof.divisor);
            if (proof.kind != RoundingKind.FLOOR && remainder.signum() == 0) return Verdict.INVALID;
            if (proof.kind == RoundingKind.TABLEAU) return verifyTableauRounding(proof, sum, remainder, work);
            BigInteger factor = proof.mixedInteger() ? proof.divisor.subtract(remainder) : BigInteger.ONE;
            BigInteger bound = floor(constant, proof.divisor).multiply(factor);
            Map<Integer, BigInteger> rounded = new TreeMap<>();
            for (var term : sum.entrySet()) {
                tick(work);
                BigInteger value = floor(term.getValue(), proof.divisor).multiply(factor);
                if (proof.mixedInteger()) value = value.add(term.getValue().mod(proof.divisor).subtract(remainder).max(BigInteger.ZERO));
                if (value.signum() != 0) rounded.put(term.getKey(), value);
                bound = bound.add(value.multiply(proof.lower.get(term.getKey())));
            }
            return new Row(rounded, bound).equals(proof.consequence) ? Verdict.VERIFIED : Verdict.INVALID;
        } catch (CheckLimit limit) {
            return Verdict.INCOMPLETE;
        } finally {
            charged.accept(maximumWork - work[0]);
        }
    }

    private static Verdict verifyTableauRounding(Rounding proof, Map<Integer, BigInteger> sum, BigInteger remainder, long[] work) {
        // Reconstruct the disjunction independently of the separator. Integral
        // counts and integral row slacks have nonnegative shifted coordinates.
        BigInteger d = proof.divisor, complement = d.subtract(remainder);
        BigInteger bound = remainder.multiply(complement).negate();
        Map<Integer, BigInteger> result = new TreeMap<>();
        for (var term : sum.entrySet()) {
            tick(work);
            BigInteger residue = term.getValue().mod(d);
            BigInteger value = residue.compareTo(remainder) <= 0 ? residue.multiply(complement) : remainder.multiply(d.subtract(residue));
            result.put(term.getKey(), value.negate());
        }
        for (int i = 0; i < proof.axioms.size(); i++) {
            tick(work);
            BigInteger residue = proof.multipliers.get(i).mod(d);
            BigInteger weight = residue.compareTo(remainder) <= 0 ? residue.multiply(complement) : remainder.multiply(d.subtract(residue));
            if (weight.signum() == 0) continue;
            Row row = proof.axioms.get(i);
            BigInteger rhs = row.upper;
            for (var term : row.terms.entrySet()) {
                tick(work);
                rhs = rhs.subtract(term.getValue().multiply(proof.lower.get(term.getKey())));
                result.merge(term.getKey(), term.getValue().multiply(weight), BigInteger::add);
            }
            bound = bound.add(weight.multiply(rhs));
        }
        result.values().removeIf(value -> value.signum() == 0);
        for (var term : result.entrySet()) {
            tick(work);
            bound = bound.add(term.getValue().multiply(proof.lower.get(term.getKey())));
        }
        return new Row(result, bound).equals(proof.consequence) ? Verdict.VERIFIED : Verdict.INVALID;
    }

    public static Verdict verify(Divisibility proof, long maximumWork) {
        return verify(proof, maximumWork, ignored -> {});
    }

    static Verdict verify(Divisibility proof, long maximumWork, java.util.function.LongConsumer charged) {
        if (maximumWork <= 0) return Verdict.INCOMPLETE;
        if (proof == null) return Verdict.INVALID;
        if (proof.variables < 0 || proof.variables > 16384 ||
                proof.axioms.size() != proof.multipliers.size())
            return Verdict.INVALID;
        long[] work = { maximumWork };
        try {
            for (var row : proof.axioms) if (!inspect(row, proof.variables, work)) return Verdict.INVALID;
            Set<Row> known = new HashSet<>(proof.axioms);
            Map<Integer, BigInteger> sum = new HashMap<>();
            BigInteger constant = BigInteger.ZERO;
            for (int i = 0; i < proof.axioms.size(); i++) {
                var row = proof.axioms.get(i);
                var weight = proof.multipliers.get(i);
                if (weight == null) return Verdict.INVALID;
                if (weight.signum() == 0) continue;
                Map<Integer, BigInteger> opposite = new HashMap<>();
                for (var term : row.terms.entrySet()) {
                    tick(work);
                    opposite.put(term.getKey(), term.getValue().negate());
                    sum.merge(term.getKey(), term.getValue().multiply(weight), BigInteger::add);
                }
                if (!known.contains(new Row(opposite, row.upper.negate()))) return Verdict.INVALID;
                constant = constant.add(row.upper.multiply(weight));
            }
            BigInteger gcd = BigInteger.ZERO;
            for (var value : sum.values()) {
                tick(work);
                gcd = gcd.gcd(value);
            }
            return (gcd.signum() == 0 ? constant.signum() != 0 : constant.remainder(gcd).signum() != 0) ?
                    Verdict.VERIFIED : Verdict.INVALID;
        } catch (CheckLimit limit) {
            return Verdict.INCOMPLETE;
        } finally {
            charged.accept(maximumWork - work[0]);
        }
    }

    // Solver-owned offers must be replayable. Manual Journal.add continues to
    // accept in-memory data and report wire-format errors at write time.
    static final int MAX_PROOFS = 8192;
    static final long MAX_EXPORT_SCANS = MAX_ARCHIVE_MEMORY / 16;
    private static final long MIN_ENTRY = 192;

    private static final class Declined extends RuntimeException {
        Declined() { super(null, null, false, false); }
    }

    /** Explicit provenance for one solver invocation. A journal swap invalidates this binding. */
    record Source(Journal journal, java.util.function.Function<Export, CountRootProof.Coordinates> identify) {
        Source(Journal journal, CountRootProof.Coordinates coordinates) {
            this(journal, ignored -> coordinates);
        }
    }

    /** One writer keeps the same journal identity through every checkpoint.
     * The monitor protects admission only. Sizing and caller checks run outside. */
    static final class Export {
        private final Journal journal;
        private final PlanningBudget budget;

        Export(Journal journal, PlanningBudget budget) {
            this.journal = journal;
            this.budget = budget;
        }

        void markIncomplete() { journal.markIncomplete(); }

        boolean prepare(long scans, long minimumBytes) {
            if (minimumBytes <= journal.exportRoom() && budget.tryProofScans(scans)) return true;
            markIncomplete();
            return false;
        }

        /** Preflight before allocating copied rows. Never check or derive a cut here. */
        boolean prepareCertificate(int variables, int rows, int conflicts, long scans) {
            if (variables <= 16384 && rows <= 65536 && conflicts <= MAX_PROOFS &&
                    journal.canRecordCertificate(MIN_ENTRY + 352L * rows + 96L * conflicts) &&
                    budget.tryProofScans(scans)) return true;
            markIncomplete();
            return false;
        }

        /** Bound each copy before materializing it. These methods never
         * contribute premises to a solver or change its decision. */
        private List<Row> copyRows(List<ExactLinearProgram.Constraint> rows, long[] room) {
            if (rows.size() > 65536 || 16L * rows.size() > room[0] ||
                    !budget.tryProofScans(rows.size())) throw new Declined();
            // A previous cheap rejection might still fit through shared
            // rows. Check references once before materializing any copies.
            if (352L * rows.size() > room[0]) {
                var staged = new ArrayList<ExactLinearProgram.Constraint>(rows.size());
                long left = room[0];
                ExactLinearProgram.Constraint last = null;
                for (var source : rows) {
                    int n = source.terms().size();
                    left -= source == last ? 16L : 352L + 176L * n;
                    if (n > 16384 || left < 0 || !budget.tryProofScans(1)) throw new Declined();
                    staged.add(last = source);
                }
                rows = staged;
            }
            List<Row> result = new ArrayList<>(rows.size());
            ExactLinearProgram.Constraint previous = null;
            for (var source : rows) {
                int terms = source.terms().size();
                room[0] -= source == previous ? 16L : 352L + 176L * terms;
                if (terms > 16384 || room[0] < 0 || !budget.tryProofScans(terms)) throw new Declined();
                result.add(source == previous ? result.get(result.size() - 1) : row(source));
                previous = source;
            }
            return result;
        }

        void addCertificate(String label, int variables, List<ExactLinearProgram.Constraint> rows,
                            List<CountConflict> conflicts, ExactRational[] weights, boolean closed) {
            addCertificate(label, variables, rows, conflicts, weights, closed, List.of());
        }

        void addCertificate(String label, int variables, List<ExactLinearProgram.Constraint> rows,
                            List<CountConflict> conflicts, ExactRational[] weights, boolean closed,
                            List<Combination> derived) {
            addCertificate(label, variables, rows, conflicts, weights, closed, derived, null);
        }

        void addCertificate(String label, int variables, List<ExactLinearProgram.Constraint> rows,
                            List<CountConflict> conflicts, ExactRational[] weights, boolean closed,
                            List<Combination> derived, Source source) {
            int fractions = weights == null ? 0 : weights.length;
            if (fractions > 65536 || derived.size() > MAX_PROOFS || !prepareCertificate(variables, rows.size(),
                    conflicts.size(), (long) fractions + conflicts.size() + derived.size())) {
                markIncomplete();
                return;
            }
            try {
                long[] room = {journal.exportRoom() - MIN_ENTRY - 96L * conflicts.size() - 224L * fractions};
                var axioms = copyRows(rows, room);
                List<List<Row>> forbidden = new ArrayList<>(conflicts.size());
                for (var conflict : conflicts) forbidden.add(copyRows(conflict.assumptions(), room));
                var proof = new Certificate(label, variables, axioms, forbidden,
                        weights == null ? List.of() : Arrays.stream(weights).map(w -> new Fraction(w.numerator(),
                                w.denominator())).toList(), closed, derived);
                record(journal.entries, proof, ArchiveSize::certificate, source);
            } catch (Declined declined) {
                markIncomplete();
            }
        }

        private <T> boolean record(List<T> entries, T proof, java.util.function.ToLongBiFunction<ArchiveSize, T> measure) {
            return record(entries, proof, measure, null);
        }

        private <T> boolean record(List<T> entries, T proof,
                                   java.util.function.ToLongBiFunction<ArchiveSize, T> measure, Source source) {
            long room;
            T prior;
            synchronized (journal) {
                room = journal.exportRoom();
                if (entries.size() >= MAX_PROOFS || room < MIN_ENTRY) {
                    journal.truncated = true;
                    return false;
                }
                prior = entries.isEmpty() ? null : entries.get(entries.size() - 1);
            }
            long bytes;
            // Entries are append-only. The snapshot remains owned even if
            // another writer publishes while this offer is being measured.
            var sizing = new ArchiveSize(budget, room, prior);
            try {
                bytes = ArchiveSize.add(32, measure.applyAsLong(sizing, proof));
            } catch (Declined declined) {
                markIncomplete();
                return false;
            }
            synchronized (journal) {
                if (entries.size() >= MAX_PROOFS || bytes > ProofArchive.MAX_FILE - 64 - journal.bytes ||
                        !journal.fits(bytes, sizing.shared)) {
                    journal.truncated = true;
                    return false;
                }
                entries.add(proof);
                journal.bytes += bytes;
                journal.retained += bytes - sizing.shared;
            }
            // Mapping is optional work. Never call the catalog, charge scans
            // or invoke a cancellation callback under the publication lock.
            if (source != null && source.journal == journal && proof instanceof Certificate leaf && leaf.closed) {
                var ids = source.identify.apply(this);
                if (ids != null) synchronized (journal) { journal.candidate(ids, leaf); }
            }
            return true;
        }

        boolean add(Certificate proof) { return record(journal.entries, proof, ArchiveSize::certificate); }
        boolean add(ExecutionProof.Certificate proof) { return record(journal.executions, proof, ArchiveSize::execution); }
        boolean add(Divisibility proof) { return record(journal.divisibility, proof, ArchiveSize::divisibility); }
        boolean add(Rounding proof) { return record(journal.rounding, proof, ArchiveSize::rounding); }
        boolean add(Clique proof) { return record(journal.cliques, proof, ArchiveSize::clique); }
        boolean add(Derivation proof) { return record(journal.derivations, proof, ArchiveSize::derivation); }
        boolean add(Knapsack proof) { return record(journal.knapsacks, proof, ArchiveSize::knapsack); }
        boolean add(Diagram proof) { return record(journal.diagrams, proof, ArchiveSize::diagram); }
        boolean add(Symmetry proof) { return record(journal.symmetries, proof, ArchiveSize::symmetry); }
        boolean add(CountInduction.Proof proof) { return record(journal.inductions, proof, ArchiveSize::induction); }
        boolean add(CountAffineProof.Certificate proof) { return record(journal.affine, proof, ArchiveSize::affineCut); }
        boolean add(CountAffineConflictProof.Certificate proof) { return record(journal.affineConflicts, proof, ArchiveSize::affineConflict); }
    }

    /** Opt-in diagnostic archive. Truncation is explicit and cannot be confused with a complete proof. */
    public static final class Journal {

        private final long maximumBytes;
        // Expanded payload protects independent replay. Retained accounting
        // can credit aliases, but keeps the wire cost of every occurrence.
        private long bytes, retained;
        private boolean truncated;
        private final List<Certificate> entries = new ArrayList<>();
        private final List<CountRootProof.Leaf> candidates = new ArrayList<>();
        private volatile CountRootProof.Leaf root;
        private final List<ExecutionProof.Certificate> executions = new ArrayList<>();
        private final List<Divisibility> divisibility = new ArrayList<>();
        private final List<Rounding> rounding = new ArrayList<>();
        private final List<Clique> cliques = new ArrayList<>();
        private final List<Derivation> derivations = new ArrayList<>();
        private final List<Knapsack> knapsacks = new ArrayList<>();
        private final List<Diagram> diagrams = new ArrayList<>();
        private final List<Symmetry> symmetries = new ArrayList<>();
        private final List<CountInduction.Proof> inductions = new ArrayList<>();
        private final List<CountAffineProof.Certificate> affine = new ArrayList<>();
        private final List<CountAffineConflictProof.Certificate> affineConflicts = new ArrayList<>();

        /**
         * Allowance for retained diagnostic entries. Shared immutable rows
         * still consume a reference and wire space on every occurrence.
         * Decode and file limits also apply to the expanded transcript.
         */
        public Journal(long maximumBytes) {
            if (maximumBytes <= 0) throw new IllegalArgumentException("Nonpositive proof archive size");
            this.maximumBytes = maximumBytes;
        }

        public synchronized void add(Certificate certificate) {
            var sizing = new ArchiveSize(null, 0, entries.isEmpty() ? null : entries.get(entries.size() - 1));
            long size = sizing.certificate(certificate);
            if (!retain(size, sizing.shared)) return;
            entries.add(certificate);
        }

        public synchronized List<Certificate> entries() {
            return List.copyOf(entries);
        }

        // Same admission lock and publication order as the local entries, including parallel writers.
        private void candidate(CountRootProof.Coordinates coordinates, Certificate proof) {
            if (coordinates.columns().size() != proof.variables) return;
            // The certificate was retained above. Bound the additional coordinate vector and leaf.
            long extra = 128L + 32L * proof.variables;
            if (extra + 32 > exportRoom() || !retain(extra)) {
                truncated = true;
                return;
            }
            candidates.add(new CountRootProof.Leaf(coordinates, proof));
        }

        /** The first independently verified root, or null pending a successful verify call. */
        public CountRootProof.Leaf root() {
            return root;
        }

        /** A self-contained root stays valid even if later diagnostic exports were truncated. */
        public void writeRoot(Path path) throws IOException {
            var established = root;
            if (established == null) throw new IOException("No verified count root");
            CountRootProof.write(path, established);
        }

        public synchronized List<ExecutionProof.Certificate> executions() {
            return List.copyOf(executions);
        }

        public synchronized List<Divisibility> divisibility() {
            return List.copyOf(divisibility);
        }

        public synchronized List<Rounding> rounding() {
            return List.copyOf(rounding);
        }

        public synchronized List<Clique> cliques() {
            return List.copyOf(cliques);
        }

        public synchronized List<Derivation> derivations() {
            return List.copyOf(derivations);
        }

        public synchronized List<CountAffineProof.Certificate> affine() {
            return List.copyOf(affine);
        }

        public synchronized List<CountAffineConflictProof.Certificate> affineConflicts() {
            return List.copyOf(affineConflicts);
        }

        synchronized boolean add(CountAffineConflictProof.Certificate proof) {
            if (!retain(CountAffineConflictProof.bytes(proof))) return false;
            affineConflicts.add(proof);
            return true;
        }

        synchronized boolean add(CountAffineProof.Certificate proof) {
            if (!retain(CountAffineProof.bytes(proof))) return false;
            affine.add(proof);
            return true;
        }

        public synchronized List<Knapsack> knapsacks() {
            return List.copyOf(knapsacks);
        }

        public synchronized List<Diagram> diagrams() {
            return List.copyOf(diagrams);
        }

        public synchronized List<Symmetry> symmetries() {
            return List.copyOf(symmetries);
        }

        synchronized List<CountInduction.Proof> inductions() {
            return List.copyOf(inductions);
        }

        synchronized void add(CountInduction.Proof proof) {
            if (!retain(ArchiveSize.MANUAL.induction(proof))) return;
            inductions.add(proof);
        }

        public synchronized void add(Symmetry proof) {
            if (!retain(ArchiveSize.MANUAL.symmetry(proof))) return;
            symmetries.add(proof);
        }

        public synchronized void add(Diagram proof) {
            if (!retain(ArchiveSize.MANUAL.diagram(proof))) return;
            diagrams.add(proof);
        }

        public synchronized void add(Knapsack proof) {
            if (!retain(ArchiveSize.MANUAL.knapsack(proof))) return;
            knapsacks.add(proof);
        }

        public synchronized void add(Derivation proof) {
            if (!retain(ArchiveSize.MANUAL.derivation(proof))) return;
            derivations.add(proof);
        }

        public synchronized void add(Clique proof) {
            if (!retain(ArchiveSize.MANUAL.clique(proof))) return;
            cliques.add(proof);
        }

        public synchronized void add(Rounding proof) {
            if (!retain(ArchiveSize.MANUAL.rounding(proof))) return;
            rounding.add(proof);
        }

        public synchronized void add(Divisibility proof) {
            if (!retain(ArchiveSize.MANUAL.divisibility(proof))) return;
            divisibility.add(proof);
        }

        // The retained-payload estimate bounds the encoded payload of each
        // automatic offer. Leave space for the version, flag and twelve counts.
        private synchronized long exportRoom() {
            return Math.min(maximumBytes - retained, ProofArchive.MAX_FILE - 64 - bytes);
        }

        boolean hasExportSpace() { return exportRoom() >= MIN_ENTRY; }

        synchronized boolean canRecordCertificate(long minimumBytes) {
            return entries.size() < MAX_PROOFS && minimumBytes <= exportRoom();
        }

        private boolean retain(long size) {
            return retain(size, 0);
        }

        private boolean fits(long size, long shared) {
            return size != Long.MAX_VALUE && shared >= 0 && shared <= size &&
                    size - shared <= maximumBytes - retained &&
                    size <= MAX_ARCHIVE_MEMORY - bytes;
        }

        private boolean retain(long size, long shared) {
            // Include the archive's growing entry array as well as its payload.
            size = ArchiveSize.add(size, 32);
            if (!fits(size, shared)) {
                truncated = true;
                return false;
            }
            bytes += size;
            retained += size - shared;
            return true;
        }

        public synchronized boolean truncated() {
            return truncated;
        }

        synchronized void markIncomplete() {
            truncated = true;
        }

        public synchronized void add(ExecutionProof.Certificate proof) {
            if (!retain(ArchiveSize.MANUAL.execution(proof))) return;
            executions.add(proof);
        }

        public synchronized void write(Path path) throws IOException {
            if (bytes > MAX_ARCHIVE_MEMORY) throw new IOException("Certificate exceeds replay memory");
            ProofArchive.write(path, output -> {
                int version = !symmetries.isEmpty() ? 0x43475039 : !diagrams.isEmpty() ? 0x43475038 : !knapsacks.isEmpty() ? 0x43475037 : !derivations.isEmpty() ? 0x43475036 : !cliques.isEmpty() ? 0x43475035 : rounding.isEmpty() ? 0x43475033 : 0x43475034;
                if (!inductions.isEmpty()) version = 0x43475041;
                if (rounding.stream().anyMatch(proof -> proof.kind != RoundingKind.FLOOR)) version = 0x43475042;
                if (entries.stream().anyMatch(proof -> !proof.derived.isEmpty()) ||
                        inductions.stream().anyMatch(proof -> !proof.base().derived.isEmpty() || !proof.induction().derived.isEmpty()))
                    version = 0x43475043;
                if (!affine.isEmpty()) version = 0x43475044;
                if (!affineConflicts.isEmpty()) version = 0x43475045;
            if (inductions.stream().anyMatch(proof -> !proof.paddedStep())) version = INDUCTION_MODE;
                output.writeInt(version);
                output.writeBoolean(truncated);
                output.writeInt(length(entries.size(), 8192));
                for (var proof : entries) certificate(output, proof, version);
                output.writeInt(length(executions.size(), 8192));
                for (var proof : executions) {
                    output.writeUTF(proof.scope());
                    output.writeInt(proof.kind().ordinal());
                    vectors(output, List.of(proof.initial(), proof.goal()));
                    vectors(output, proof.inputs());
                    vectors(output, proof.outputs());
                    vectors(output, proof.states());
                    output.writeInt(length(proof.marked().size(), 16384));
                    for (int id : new TreeSet<>(proof.marked())) output.writeInt(id);
                }
                output.writeInt(length(divisibility.size(), 8192));
                for (var proof : divisibility) {
                    output.writeUTF(proof.scope);
                    output.writeInt(length(proof.variables, 16384));
                    rows(output, proof.axioms);
                    output.writeInt(length(proof.multipliers.size(), 65536));
                    for (var value : proof.multipliers) integer(output, value);
                }
                if (version >= 0x43475034) {
                    output.writeInt(length(rounding.size(), 8192));
                    for (var proof : rounding) {
                        output.writeUTF(proof.scope);
                        output.writeInt(length(proof.variables, 16384));
                        rows(output, proof.axioms);
                        output.writeInt(length(proof.multipliers.size(), 65536));
                        for (var value : proof.multipliers) integer(output, value);
                        integer(output, proof.divisor);
                        output.writeInt(length(proof.lower.size(), 16384));
                        for (var value : proof.lower) integer(output, value);
                        rows(output, List.of(proof.consequence));
                        if (version >= 0x43475042) output.writeByte(proof.kind.ordinal());
                    }
                }
                if (version >= 0x43475035) {
                    output.writeInt(length(cliques.size(), 8192));
                    for (var proof : cliques) {
                        output.writeUTF(proof.scope);
                        output.writeInt(length(proof.variables, 16384));
                        rows(output, proof.axioms);
                        for (int id = 0; id < proof.variables; id++) {
                            integer(output, proof.lower.get(id));
                            output.writeBoolean(proof.upper.get(id) != null);
                            if (proof.upper.get(id) != null) integer(output, proof.upper.get(id));
                        }
                        output.writeInt(length(proof.literals.size(), 256));
                        for (int literal : proof.literals) output.writeInt(literal);
                        for (int witness : proof.witnesses) output.writeInt(witness);
                        rows(output, List.of(proof.consequence));
                    }
                }
                if (version >= 0x43475036) {
                    output.writeInt(length(derivations.size(), 8192));
                    for (var proof : derivations) {
                        output.writeUTF(proof.scope);
                        output.writeInt(length(proof.variables, 16384));
                        rows(output, proof.axioms);
                        output.writeInt(length(proof.steps.size(), 65536));
                        for (var step : proof.steps) {
                            output.writeInt(length(step.parents.size(), 65536));
                            for (var parent : step.parents.entrySet()) {
                                output.writeInt(parent.getKey());
                                integer(output, parent.getValue());
                            }
                            integer(output, step.divisor);
                            rows(output, List.of(step.consequence));
                        }
                    }
                }
                if (version >= 0x43475037) {
                    output.writeInt(length(knapsacks.size(), 8192));
                    for (var proof : knapsacks) {
                        output.writeUTF(proof.scope);
                        output.writeInt(length(proof.variables, 16384));
                        rows(output, List.of(proof.source, proof.consequence));
                        for (int id = 0; id < proof.variables; id++) {
                            integer(output, proof.lower.get(id));
                            output.writeBoolean(proof.upper.get(id) != null);
                            if (proof.upper.get(id) != null) integer(output, proof.upper.get(id));
                        }
                    }
                }
                if (version >= 0x43475038) {
                    output.writeInt(length(diagrams.size(), 8192));
                    for (var proof : diagrams) {
                        output.writeUTF(proof.scope);
                        output.writeInt(length(proof.variables, 16384));
                        rows(output, proof.axioms);
                        for (int id = 0; id < proof.variables; id++) {
                            integer(output, proof.lower.get(id));
                            integer(output, proof.upper.get(id));
                            output.writeInt(proof.order.get(id));
                        }
                        output.writeInt(length(proof.layers.size(), 129));
                        for (var layer : proof.layers) vectors(output, layer);
                    }
                }
                if (version >= 0x43475039) {
                    output.writeInt(length(symmetries.size(), 8192));
                    for (var proof : symmetries) {
                        output.writeUTF(proof.scope);
                        output.writeInt(length(proof.variables, 192));
                        rows(output, proof.axioms);
                        output.writeInt(length(proof.permutations.size(), 16));
                        for (var permutation : proof.permutations) for (int id : permutation) output.writeInt(id);
                        rows(output, proof.leaders);
                    }
                }
                if (version >= 0x43475041) {
                    output.writeInt(length(inductions.size(), 8192));
                    for (var proof : inductions) {
                        vectors(output, List.of(proof.problem().initial(), proof.problem().goal()));
                        vectors(output, proof.problem().inputs());
                        vectors(output, proof.problem().outputs());
                        if (version >= INDUCTION_MODE) output.writeBoolean(proof.paddedStep());
                        output.writeInt(length(proof.depth(), CountInduction.maximumDepth(proof.problem(), proof.paddedStep())));
                        certificate(output, proof.base(), version);
                        certificate(output, proof.induction(), version);
                    }
                }
                if (version >= 0x43475044) {
                    output.writeInt(length(affine.size(), 8192));
                    for (var proof : affine) CountAffineProof.write(output, proof);
                }
                if (version >= 0x43475045) {
                    output.writeInt(length(affineConflicts.size(), 8192));
                    for (var proof : affineConflicts) CountAffineConflictProof.write(output, proof);
                }
            });
        }
    }

    /** Conservative retained payload estimates; shared values may be counted more than once. */
    static final class ArchiveSize {
        static final ArchiveSize MANUAL = new ArchiveSize(null, 0, null);
        private static final BigInteger MINUS_ONE = BigInteger.valueOf(-1);
        private final PlanningBudget budget;
        private final List<Row> priorRows;
        private final List<Fraction> priorWeights;
        private long room, shared;
        private int constants;

        private ArchiveSize(PlanningBudget budget, long room, Object previous) {
            this.budget = budget;
            this.room = room;
            priorRows = previous instanceof Certificate p ? p.axioms :
                    previous instanceof Rounding p ? p.axioms : previous instanceof Clique p ? p.axioms :
                    previous instanceof Derivation p ? p.axioms : previous instanceof Divisibility p ? p.axioms : List.of();
            priorWeights = previous instanceof Certificate p ? p.farkas : null;
        }

        private void require(boolean supported) {
            if (budget != null && !supported) throw new Declined();
        }

        // Every visited collection slot occupies at least one retained
        // reference. Reject an impossible prefix before a large traversal.
        private void scan(int count, int maximum) {
            if (budget == null || count == 0) return;
            if (count > maximum || count > room / 16 || !budget.tryProofScans(count)) throw new Declined();
            room -= 16L * count;
        }

        static long add(long left, long right) {
            return left < 0 || right < 0 || left > Long.MAX_VALUE - right ? Long.MAX_VALUE : left + right;
        }

        static long multiply(long count, long bytes) {
            return count < 0 || bytes < 0 || bytes != 0 && count > Long.MAX_VALUE / bytes ?
                    Long.MAX_VALUE : count * bytes;
        }

        static long sum(long... values) {
            long result = 0;
            for (long value : values) result = add(result, value);
            return result;
        }

        long integer(BigInteger value) {
            return integer(value, false);
        }

        private long integer(BigInteger value, boolean alias) {
            // Include the integer object, its magnitude array and alignment.
            // One extra sign bit also covers negative powers of two, whose
            // bitLength is smaller than their unsigned magnitude length.
            if (value == null) return 0;
            int bits = value.bitLength();
            require(bits < 65536 * 8);
            long bytes = add(80, multiply(((long) bits + 32) / 32, 4));
            if (this != MANUAL) {
                int bit = value == BigInteger.ZERO ? 1 : value == BigInteger.ONE ? 2 :
                        value == MINUS_ONE ? 4 : value == BigInteger.TWO ? 8 : 0;
                if (alias || (constants & bit) != 0)
                    shared = add(shared, bytes - (5L + bits / 8));
                constants |= bit;
            }
            return bytes;
        }

        long text(String value) {
            if (budget == null) return value == null ? 0 : add(64, multiply(value.length(), 2));
            require(value != null && value.length() <= 65535 && value.length() <= room / 2);
            if (!budget.tryProofScans(value.length())) throw new Declined();
            int encoded = 0;
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                encoded += c >= 1 && c <= 127 ? 1 : c <= 2047 ? 2 : 3;
            }
            require(encoded <= 65535);
            return 64L + Math.max(2L * value.length(), encoded);
        }

        static long list(int count) {
            return add(96, multiply(count, 16));
        }

        static long map(int count) {
            // Tree/hash nodes, boxed indices, references, backing storage.
            return add(128, multiply(count, 96));
        }

        long indices(Collection<Integer> values) {
            scan(values.size(), 65536);
            return add(list(values.size()), multiply(values.size(), 32));
        }

        long vector(List<BigInteger> values) {
            scan(values.size(), 65536);
            long result = list(values.size());
            for (var value : values) result = add(result, integer(value));
            return result;
        }

        long vectors(List<List<BigInteger>> values) {
            scan(values.size(), 65536);
            long result = list(values.size());
            for (var value : values) {
                require(value.size() <= 16384);
                result = add(result, vector(value));
            }
            return result;
        }

        long row(Row row) {
            return row(row, false);
        }

        private long row(Row row, boolean alias) {
            scan(row.terms.size(), 16384);
            int n = row.terms.size();
            long result = add(128, map(n));
            if (alias) shared = add(shared, result - (4L + 4L * n));
            result = add(result, integer(row.upper, alias));
            for (var term : row.terms.entrySet()) result = add(result, integer(term.getValue(), alias));
            return result;
        }

        long rows(List<Row> rows) {
            scan(rows.size(), 65536);
            long result = list(rows.size());
            if (this != MANUAL && !rows.isEmpty() && rows == priorRows) shared = add(shared, result - 4);
            Row previous = null;
            int i = 0;
            for (var row : rows) {
                boolean alias = this != MANUAL && (row == previous || i < priorRows.size() && row == priorRows.get(i));
                result = add(result, row(row, alias));
                previous = row;
                i++;
            }
            return result;
        }

        long combination(Combination value) {
            scan(value.parents.size(), 65536);
            long result = sum(128, map(value.parents.size()), integer(value.divisor), row(value.consequence));
            for (var multiplier : value.parents.values()) result = add(result, integer(multiplier));
            return result;
        }

        long combinations(List<Combination> values) {
            scan(values.size(), 65536);
            long result = list(values.size());
            for (var value : values) result = add(result, combination(value));
            return result;
        }

        long certificate(Certificate value) {
            require(value.variables >= 0 && value.variables <= MAX_VARIABLES && value.derived.size() <= MAX_PROOFS);
            scan(value.forbidden.size(), MAX_PROOFS);
            scan(value.farkas.size(), 65536);
            long result = sum(128, text(value.scope), rows(value.axioms), list(value.forbidden.size()),
                    list(value.farkas.size()), combinations(value.derived));
            for (var clause : value.forbidden) result = add(result, rows(clause));
            boolean same = value.farkas == priorWeights && !value.farkas.isEmpty();
            if (same) shared = add(shared, list(value.farkas.size()) - 4 + 64L * value.farkas.size());
            for (var fraction : value.farkas)
                result = add(result, sum(64, integer(fraction.numerator, same), integer(fraction.denominator, same)));
            return result;
        }

        long derivation(Derivation value) {
            require(value.variables >= 0 && value.variables <= 16384);
            return sum(128, text(value.scope), rows(value.axioms), combinations(value.steps));
        }

        long divisibility(Divisibility value) {
            require(value.variables >= 0 && value.variables <= 16384);
            return sum(128, text(value.scope), rows(value.axioms), vector(value.multipliers));
        }

        long rounding(Rounding value) {
            require(value.variables >= 0 && value.variables <= 16384 && value.lower.size() <= 16384);
            return sum(128, text(value.scope), rows(value.axioms), vector(value.multipliers),
                    integer(value.divisor), vector(value.lower), row(value.consequence));
        }

        long clique(Clique value) {
            int n = value.literals.size();
            require(value.variables >= 0 && value.variables <= 16384 && value.lower.size() == value.variables &&
                    value.upper.size() == value.variables && n <= 256 && value.witnesses.size() == n * (n - 1) / 2);
            return sum(128, text(value.scope), rows(value.axioms), vector(value.lower), vector(value.upper),
                    indices(value.literals), indices(value.witnesses), row(value.consequence));
        }

        long knapsack(Knapsack value) {
            require(value.variables >= 0 && value.variables <= 16384 &&
                    value.lower.size() == value.variables && value.upper.size() == value.variables);
            return sum(128, text(value.scope), row(value.source), row(value.consequence),
                    vector(value.lower), vector(value.upper));
        }

        long diagram(Diagram value) {
            require(value.variables >= 0 && value.variables <= 16384 && value.order.size() == value.variables &&
                    value.lower.size() == value.variables && value.upper.size() == value.variables);
            scan(value.layers.size(), 129);
            long result = sum(128, text(value.scope), rows(value.axioms), vector(value.lower), vector(value.upper),
                    indices(value.order), list(value.layers.size()));
            for (var layer : value.layers) result = add(result, vectors(layer));
            return result;
        }

        long symmetry(Symmetry value) {
            require(value.variables >= 0 && value.variables <= 192);
            scan(value.permutations.size(), 16);
            long result = sum(128, text(value.scope), rows(value.axioms), rows(value.leaders), list(value.permutations.size()));
            for (var permutation : value.permutations) {
                require(permutation.size() == value.variables);
                result = add(result, indices(permutation));
            }
            return result;
        }

        long execution(ExecutionProof.Certificate value) {
            require(value.initial().size() <= 16384 && value.goal().size() <= 16384);
            scan(value.marked().size(), 16384);
            return sum(128, text(value.scope()), vector(value.initial()), vector(value.goal()),
                    vectors(value.inputs()), vectors(value.outputs()), vectors(value.states()), map(value.marked().size()));
        }

        long induction(CountInduction.Proof value) {
            require(value.depth() >= 0 && value.depth() <= CountInduction.maximumDepth(value.problem(), value.paddedStep()) &&
                    value.problem().initial().size() <= 16384 &&
                    value.problem().goal().size() <= 16384);
            var problem = value.problem();
            return sum(256, certificate(value.base()), certificate(value.induction()), vector(problem.initial()),
                    vector(problem.goal()), vectors(problem.inputs()), vectors(problem.outputs()));
        }

        long affineCut(CountAffineProof.Certificate value) {
            require(value.originalVariables() >= 0 && value.originalVariables() <= 1024 &&
                    value.source().variables() <= 1024 && value.targetVariables() >= 0 && value.targetVariables() <= 1024 &&
                    value.source().steps().size() <= 64);
            if (budget != null) for (var step : value.source().steps()) require(step.parents().size() <= 16384);
            return sum(512, rows(value.originalAxioms()), derivation(value.source()), rows(value.sourceMapping()),
                    row(value.originalCut()), rows(value.targetAxioms()), rows(value.targetMapping()), row(value.targetCut()));
        }

        long affineConflict(CountAffineConflictProof.Certificate value) {
            require(value.originalVariables() >= 0 && value.originalVariables() <= 1024 &&
                    value.targetVariables() >= 0 && value.targetVariables() <= 1024);
            return sum(512, rows(value.originalAxioms()), certificate(value.source()), rows(value.sourceMapping()),
                    rows(value.originalClause()), rows(value.targetAxioms()), rows(value.targetMapping()), rows(value.targetClause()));
        }
    }

    /** A cut a*x <= b excludes the integer half-space -a*x <= -b-1.
     * Lifted cuts have their own knapsack proof, never add them as axioms. */
    static void exportCuts(PlanningBudget budget, String label, List<ExactLinearProgram.Constraint> source,
                           BigInteger[] lower, BigInteger[] upper, List<ExactLinearProgram.Constraint> cuts,
                           Set<ExactLinearProgram.Constraint> lifted) {
        if (budget.proofJournal() == null) return;
        budget.exportProof(sink -> {
            if (!sink.prepareCertificate(lower.length, source.size(), 0,
                    source.size() + 2L * lower.length + cuts.size())) return;
            var scope = new ArrayList<>(source);
            for (int i = 0; i < lower.length; i++) {
                scope.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE.negate()), lower[i].negate()));
                if (upper[i] != null) scope.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE), upper[i]));
            }
            var forbidden = new ArrayList<CountConflict>();
            for (var cut : cuts) {
                if (lifted.contains(cut)) continue;
                if (forbidden.size() >= MAX_PROOFS || !sink.prepare(cut.terms().size(), 352L + 176L * cut.terms().size())) {
                    sink.markIncomplete();
                    return;
                }
                Map<Integer, BigInteger> opposite = new LinkedHashMap<>();
                cut.terms().forEach((id, coefficient) -> opposite.put(id, coefficient.negate()));
                forbidden.add(new CountConflict(List.of(new ExactLinearProgram.Constraint(opposite,
                        cut.upper().negate().subtract(BigInteger.ONE)))));
            }
            sink.addCertificate(label, lower.length, scope, forbidden, null, false);
        });
    }

    static Certificate certificate(String scope, int variables, List<ExactLinearProgram.Constraint> rows,
                                   List<CountConflict> conflicts, ExactRational[] weights, boolean closed) {
        return certificate(scope, variables, rows, conflicts, weights, closed, List.of());
    }

    static Certificate certificate(String scope, int variables, List<ExactLinearProgram.Constraint> rows,
                                   List<CountConflict> conflicts, ExactRational[] weights, boolean closed,
                                   List<Combination> derived) {
        return new Certificate(scope, variables, rows.stream().map(CountProof::row).toList(),
                conflicts.stream().map(c -> c.assumptions().stream().map(CountProof::row).toList()).toList(),
                weights == null ? List.of() : Arrays.stream(weights).map(w -> new Fraction(w.numerator(), w.denominator())).toList(), closed, derived);
    }

    static Row row(ExactLinearProgram.Constraint row) {
        return new Row(row.terms(), row.upper());
    }

    public record RootReplay(Verdict verdict, CountRootProof.Leaf evidence) {}

    public static Verdict verify(CountRootProof.Target expected, Journal journal, long maximumWork) {
        return replay(expected, journal, maximumWork).verdict();
    }

    /**
     * Replay a bounded prefix of explicitly bound candidates. The first checked
     * root stays available for default export. Each caller gets the evidence
     * for its own scope, even as other scopes are added to the same journal.
     * Unbound CGP entries are local evidence only.
     */
    public static RootReplay replay(CountRootProof.Target expected, Journal journal, long maximumWork) {
        if (expected == null || journal == null) return new RootReplay(Verdict.INVALID, null);
        if (maximumWork <= 0) return new RootReplay(Verdict.INCOMPLETE, null);
        CountRootProof.Leaf first;
        int count;
        synchronized (journal) {
            first = journal.root;
            count = journal.candidates.size();
        }
        long[] left = { maximumWork };
        for (int i = first == null ? 0 : -1; i < count; i++) {
            CountRootProof.Leaf candidate;
            if (i < 0) candidate = first;
            else {
                synchronized (journal) { candidate = journal.candidates.get(i); }
                if (candidate == first) continue;
            }
            var verdict = CountRootProof.verify(expected, candidate, left[0], spent -> left[0] -= spent);
            if (verdict == Verdict.INCOMPLETE) return new RootReplay(verdict, null);
            if (verdict == Verdict.VERIFIED) {
                synchronized (journal) {
                    if (journal.root == null) journal.root = candidate;
                }
                return new RootReplay(verdict, candidate);
            }
        }
        return new RootReplay(count == 0 ? Verdict.INCOMPLETE : Verdict.INVALID, null);
    }

    /** Read and independently verify a CGR1 root. The ordinary read(Path) accepts CGP journals. */
    public static Verdict read(Path path, CountRootProof.Target expected, long maximumWork) throws IOException {
        if (maximumWork <= 0) return Verdict.INCOMPLETE;
        try (var input = Decoder.open(path, maximumWork)) {
            var evidence = CountRootProof.decode(input);
            return CountRootProof.verify(expected, evidence, input.remainingWork());
        } catch (DecodeLimit exhausted) {
            return Verdict.INCOMPLETE;
        }
    }

    /** No planner, presolver, LP tableau or conflict-analysis routine is used here. */
    public static Verdict verify(Certificate proof, long maximumWork) {
        return verify(proof, maximumWork, unused -> {});
    }

    /** Debit each unbounded propagation loop at the row that consumes it.
     * Advancing the mark before the callback prevents a second debit when an
     * enclosing account refuses the operation or reports cancellation. */
    static final class ReplayMeter implements java.util.function.LongConsumer {
        private final long[] left;
        private final java.util.function.LongConsumer charged;
        private long mark;
        private final PlanningBudget optional;

        ReplayMeter(long[] left, java.util.function.LongConsumer charged) {
            this(left, charged, null);
        }

        private ReplayMeter(long[] left, java.util.function.LongConsumer charged, PlanningBudget optional) {
            this.left = left;
            this.charged = charged;
            this.optional = optional;
            this.mark = left[0];
        }

        @Override public void accept(long units) {
            charge(left, units);
            settle();
        }

        void settle() {
            long debit = mark - left[0];
            mark = left[0];
            if (debit != 0) charged.accept(debit);
        }
    }

    static Verdict verify(Certificate proof, long maximumWork, java.util.function.LongConsumer charged) {
        return verify(proof, maximumWork, charged, null);
    }

    /** A cross-view suggestion may be declined at a scheduling boundary.
     * Public replay and a solver's own proof never use this shortcut. */
    static Verdict verifyImport(Certificate proof, PlanningBudget budget) {
        return verify(proof, budget.requireSearchRoom(), budget::charge, budget);
    }

    private static Verdict verify(Certificate proof, long maximumWork, java.util.function.LongConsumer charged,
                                  PlanningBudget optional) {
        if (proof == null || proof.variables < 0 || proof.variables > MAX_VARIABLES) return Verdict.INVALID;
        if (maximumWork <= 0) return Verdict.INCOMPLETE;
        long[] work = { maximumWork };
        var meter = new ReplayMeter(work, charged, optional);
        try {
            // A pure dual contradiction can validate the input as it consumes
            // each coefficient. No preliminary scan, copy or second term charge.
            if (!proof.farkas.isEmpty() && proof.derived.isEmpty() && proof.forbidden.isEmpty())
                return dual(proof, proof.axioms, work);
            for (var row : proof.axioms)
                if (!inspect(row, proof.variables, work)) return Verdict.INVALID;
            for (var clause : proof.forbidden) {
                tick(work);
                for (var row : clause)
                    if (!inspect(row, proof.variables, work)) return Verdict.INVALID;
            }
            // Learned linear rows are consequences, never additional axioms.
            // Check their parent chain before allowing the clause checker to
            // use them, including in a closed infeasibility certificate.
            List<Row> available = new ArrayList<>(proof.axioms);
            if (!derive(proof.variables, available, proof.derived, work)) return Verdict.INVALID;
            int premises = available.size();
            List<List<Row>> established = new ArrayList<>();
            for (var clause : proof.forbidden) {
                int base = available.size();
                available.addAll(clause);
                // Most leaf exclusions follow directly from a material row.
                // Avoid scanning the entire accumulated clause archive for
                // each such tuple before even propagating its assumptions.
                if (!contradiction(proof.variables, available, List.of(), meter) &&
                        (established.isEmpty() || !contradiction(proof.variables, available, established, meter)))
                    return Verdict.INVALID;
                available.subList(base, available.size()).clear();
                // A verified single-row exclusion is an integer inequality.
                // Add its exact complement only after checking it, matching
                // the live prefix used by failed-bound replay.
                if (clause.size() == 1 && clause.get(0).terms.size() == 1) {
                    var denied = clause.get(0);
                    charge(work, 1L + denied.terms.size());
                    var opposite = new HashMap<Integer, BigInteger>();
                    denied.terms.forEach((id, value) -> opposite.put(id, value.negate()));
                    available.add(new Row(opposite, denied.upper.negate().subtract(BigInteger.ONE)));
                } else established.add(clause);
            }
            if (!proof.farkas.isEmpty()) return dual(proof, available.subList(0, premises), work);
            return !proof.closed || contradiction(proof.variables, available, established, meter) ? Verdict.VERIFIED : Verdict.INVALID;
        } catch (CheckLimit limit) {
            return Verdict.INCOMPLETE;
        } finally {
            meter.settle();
        }
    }

    private static Verdict dual(Certificate proof, List<Row> available, long[] work) {
        if (proof.farkas.size() != available.size()) return Verdict.INVALID;
        Fraction total = new Fraction(BigInteger.ZERO, BigInteger.ONE);
        Map<Integer, Fraction> columns = new HashMap<>();
        for (int i = 0; i < available.size(); i++) {
            tick(work);
            var weight = proof.farkas.get(i);
            if (weight.numerator == null || weight.numerator.signum() < 0) return Verdict.INVALID;
            var row = available.get(i);
            if (row.upper == null) return Verdict.INVALID;
            total = total.add(weight.multiply(row.upper));
            for (var term : row.terms.entrySet()) {
                tick(work);
                if (term.getKey() < 0 || term.getKey() >= proof.variables || term.getValue() == null)
                    return Verdict.INVALID;
                columns.merge(term.getKey(), weight.multiply(term.getValue()), Fraction::add);
            }
        }
        if (total.numerator.signum() >= 0 || columns.values().stream().anyMatch(v -> v.numerator.signum() < 0)) return Verdict.INVALID;
        return Verdict.VERIFIED;
    }

    private static boolean valid(Row row, int variables) {
        return row != null && row.validFor(variables, Integer.MAX_VALUE);
    }

    private static boolean inspect(Row row, int variables, long[] work) {
        tick(work);
        return valid(row, variables);
    }

    static void charge(long[] work, long amount) {
        if (amount > work[0]) throw new CheckLimit();
        work[0] -= amount;
    }
    private static boolean contradiction(int variables, List<Row> axioms, List<List<Row>> clauses, ReplayMeter meter) {
        var work = meter.left;
        meter.accept(1L + variables);
        var sweep = new Sweep(variables, meter);
        BigInteger[] low = sweep.box.low, high = sweep.box.high;
        for (;;) {
            List<Row> units = new ArrayList<>();
            for (var clause : clauses) {
                tick(work);
                Row pending = null;
                boolean ignored = false;
                for (var premise : clause) {
                    tick(work);
                    BigInteger min = endpoint(premise, low, high, false, work);
                    if (min != null && min.compareTo(premise.upper) > 0) {
                        ignored = true;
                        break;
                    }
                    BigInteger max = endpoint(premise, low, high, true, work);
                    if (max == null || max.compareTo(premise.upper) > 0) {
                        if (pending != null) {
                            ignored = true;
                            break;
                        }
                        pending = premise;
                    }
                }
                if (ignored) continue;
                if (pending == null) return true;
                charge(work, pending.terms.size());
                Map<Integer, BigInteger> opposite = new HashMap<>();
                pending.terms.forEach((key, value) -> opposite.put(key, value.negate()));
                units.add(new Row(opposite, pending.upper.negate().subtract(BigInteger.ONE)));
            }
            for (int i = 0; i < axioms.size() + units.size(); i++) {
                var row = i < axioms.size() ? axioms.get(i) : units.get(i - axioms.size());
                if (sweep.rejects(row.terms, row.upper)) return true;
            }
            if (sweep.inductive()) return true;
            // Tightening a cyclic box one unit at a time can monopolize
            // the entire request. Finish the pass that reaches new bounds.
            // If only known endpoints moved and another task is due,
            // decline the hint without adding the row or learning a fact.
            if (meter.optional != null && !sweep.extended && sweep.changed && meter.optional.yieldRequested())
                throw new CheckLimit();
            if (!sweep.advance()) return false;
        }
    }

    /**
     * A finite induction on the forced endpoint updates of a replay.
     * Write the endpoints as low and -high. Use observed positive
     * displacements d as a proposed translation. From bounds stronger
     * by k*d, the same row can tighten endpoint i by at least k*d[i] more
     * whenever the other terms gain at least |a[i]|*d[i] in the minimum.
     * Check this for every write, including intermediate writes. If every
     * translated endpoint also advances by d[i], replaying the fixed trace
     * takes k to k+1. No finite integer solution can meet all those bounds.
     */
    static final class Sweep implements Box.Changes {
        private final Box box;
        private final java.util.function.LongConsumer meter;
        private BigInteger[] direction, moved;
        private int pending, changes;
        private boolean supported, changed, extended;
        private Map<Integer, BigInteger> row;
        private BigInteger slope;

        Sweep(int variables, java.util.function.LongConsumer meter) {
            this.meter = meter;
            box = new Box(variables, meter);
            box.updates = this;
            direction = new BigInteger[2 * variables];
            moved = new BigInteger[2 * variables];
        }

        boolean rejects(Map<Integer, BigInteger> terms, BigInteger upper) {
            row = terms;
            slope = null;
            return box.rejects(terms, upper);
        }

        @Override public void tighten(int column, boolean lower) {
            int target = 2 * column + (lower ? 0 : 1);
            var old = moved[target];
            changed = true;
            if (old == null) { changes++; extended = true; }
            // A newly finite upper bound can suggest a direction for the
            // next pass. This pass alone cannot prove an induction on it.
            var delta = lower ? box.low[column].subtract(box.previous)
                    : box.previous == null ? BigInteger.ONE : box.previous.subtract(box.high[column]);
            moved[target] = old == null ? delta : delta.min(old);
            var shift = direction[target];
            if (supported && shift != null) {
                if (old == null && delta.compareTo(shift) >= 0) pending--;
                if (slope == null) {
                    meter.accept(row.size());
                    slope = BigInteger.ZERO;
                    for (var term : row.entrySet()) {
                        var c = term.getValue();
                        var gain = direction[2 * term.getKey() + (c.signum() < 0 ? 1 : 0)];
                        if (gain != null) slope = slope.add(gain.multiply(c.abs()));
                    }
                }
                // Solving for the target cancels its own opposite endpoint.
                if (direction[target ^ 1] != null) shift = shift.add(direction[target ^ 1]);
                if (slope.compareTo(shift.multiply(row.get(column).abs())) < 0) supported = false;
            }
        }

        boolean inductive() { return supported && pending == 0; }

        boolean advance() {
            if (!changed) return false;
            changed = false;
            // Depending on row order a feedback wave can span several
            // scans. Collect a new direction until a scan adds no endpoint.
            if (extended) { extended = false; return true; }
            meter.accept(1L + direction.length);
            var prior = direction;
            direction = moved; moved = prior;
            Arrays.fill(moved, null);
            pending = changes;
            changes = 0;
            supported = true;
            return true;
        }
    }

    /** Nonnegative integer interval propagation, with no implicit upper
     * bounds. The caller checks column identity and every row's scope. */
    static final class Box {
        private final BigInteger[] low, high;
        private final java.util.function.LongConsumer meter;
        interface Changes { void tighten(int column, boolean lower); }

        private BigInteger previous;
        boolean changed;
        Changes updates;

        Box(int variables, java.util.function.LongConsumer meter) {
            this.meter = meter;
            low = new BigInteger[variables];
            high = new BigInteger[variables];
            Arrays.fill(low, BigInteger.ZERO);
        }

        boolean required(int column) { return low[column].signum() > 0; }

        boolean rejects(Map<Integer, BigInteger> terms, BigInteger upper) {
            changed = false;
            meter.accept(1L + terms.size());
            BigInteger known = BigInteger.ZERO;
            int unknown = 0;
            for (var term : terms.entrySet()) {
                if (term.getValue().signum() == 0) continue;
                BigInteger bound = term.getValue().signum() > 0 ? low[term.getKey()] : high[term.getKey()];
                if (bound == null) unknown++;
                else known = known.add(bound.multiply(term.getValue()));
            }
            if (unknown == 0 && known.compareTo(upper) > 0) return true;
            meter.accept(terms.size());
            for (var term : terms.entrySet()) {
                int id = term.getKey();
                BigInteger coefficient = term.getValue();
                if (coefficient.signum() == 0) continue;
                BigInteger old = coefficient.signum() > 0 ? low[id] : high[id];
                if (unknown - (old == null ? 1 : 0) != 0) continue;
                BigInteger remainder = upper.subtract(known).add(old == null ? BigInteger.ZERO : old.multiply(coefficient));
                if (coefficient.signum() > 0) {
                    BigInteger bound = floor(remainder, coefficient);
                    if (high[id] == null || bound.compareTo(high[id]) < 0) {
                        previous = high[id];
                        high[id] = bound;
                        changed = true;
                        if (updates != null) updates.tighten(id, false);
                    }
                } else {
                    BigInteger bound = floor(remainder, coefficient.negate()).negate();
                    if (bound.compareTo(low[id]) > 0) {
                        previous = low[id];
                        low[id] = bound;
                        changed = true;
                        if (updates != null) updates.tighten(id, true);
                    }
                }
                if (high[id] != null && low[id].compareTo(high[id]) > 0) return true;
            }
            return false;
        }
    }
    private static BigInteger endpoint(Row row, BigInteger[] low, BigInteger[] high, boolean maximum, long[] work) {
        BigInteger result = BigInteger.ZERO;
        for (var term : row.terms.entrySet()) {
            tick(work);
            if (term.getValue().signum() == 0) continue;
            BigInteger bound = (term.getValue().signum() > 0) == maximum ? high[term.getKey()] : low[term.getKey()];
            if (bound == null) return null;
            result = result.add(bound.multiply(term.getValue()));
        }
        return result;
    }

    private static BigInteger floor(BigInteger numerator, BigInteger positive) {
        BigInteger[] result = numerator.divideAndRemainder(positive);
        return result[1].signum() < 0 ? result[0].subtract(BigInteger.ONE) : result[0];
    }

    static final class CheckLimit extends RuntimeException {

        CheckLimit() {
            super(null, null, false, false);
        }
    }

    private static void tick(long[] work) {
        if (work[0] == 0) throw new CheckLimit();
        work[0]--;
    }

    private static void integer(DataOutputStream out, BigInteger value) throws IOException {
        if (value.bitLength() >= 65536 * 8) throw new IOException("Oversized certificate integer");
        byte[] bytes = value.toByteArray();
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static final class DecodeLimit extends IOException {
        DecodeLimit() { super("Count proof decode work exhausted"); }
    }

    /** One work unit per encoded byte. The final EOF probe costs nothing. */
    private static final class Wire extends FilterInputStream {
        private long work, room = ProofArchive.MAX_FILE;

        Wire(InputStream source, long work) {
            super(new BufferedInputStream(source));
            this.work = work;
        }

        private void consume(int count) throws IOException {
            if (count > room) throw new IOException("Certificate archive too large");
            if (count > work) throw new DecodeLimit();
            room -= count;
            work -= count;
        }

        @Override public int read() throws IOException {
            int value = super.read();
            if (value >= 0) consume(1);
            return value;
        }

        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            int n = super.read(buffer, offset, (int) Math.min(length, Math.min(work, room) + 1));
            if (n > 0) consume(n);
            return n;
        }
    }

    /** Shared across nested certificates and both children of a root split. */
    static final class Decoder extends DataInputStream {
        private final Wire wire;
        private long memory;

        static Decoder open(Path path, long work) throws IOException {
            long size = Files.size(path);
            if (size > ProofArchive.MAX_FILE) throw new IOException("Certificate archive too large");
            if (size > work) throw new DecodeLimit();
            return new Decoder(Files.newInputStream(path), work, MAX_ARCHIVE_MEMORY);
        }

        Decoder(InputStream source, long work, long bytes) {
            super(new Wire(source, work));
            wire = (Wire) in;
            memory = bytes;
        }

        long remainingWork() { return wire.work; }

        void reserve(long bytes) throws IOException {
            if (bytes < 0 || bytes > memory) throw new IOException("Count proof exceeds replay memory");
            memory -= bytes;
        }
    }

    private static void reserve(DataInputStream input, long bytes) throws IOException {
        if (input instanceof Decoder decoder) decoder.reserve(bytes);
    }

    /** Charge collection storage before traversing the declared payload. */
    static int items(DataInputStream input, int maximum, long bytes) throws IOException {
        int count = length(input, maximum);
        reserve(input, count * bytes);
        return count;
    }

    private static boolean flag(DataInputStream input) throws IOException {
        int value = input.readUnsignedByte();
        if (value > 1) throw new IOException("Invalid count proof flag");
        return value != 0;
    }

    static String text(DataInputStream input) throws IOException {
        int n = input.readUnsignedShort();
        // Exactly the modified UTF encoding emitted by writeUTF, including C0 80 for NUL.
        byte[] buffer = new byte[n + 2];
        buffer[0] = (byte) (n >>> 8);
        buffer[1] = (byte) n;
        input.readFully(buffer, 2, n);
        for (int i = 2; i < buffer.length; i++) {
            int b = buffer[i] & 255;
            if (b == 0 || b == 0xc1 || b == 0xc0 && (i + 1 == buffer.length || (buffer[i + 1] & 255) != 0x80) ||
                    b == 0xe0 && (i + 1 == buffer.length || (buffer[i + 1] & 255) < 0xa0))
                throw new UTFDataFormatException("Non-canonical modified UTF");
        }
        String value = new DataInputStream(new ByteArrayInputStream(buffer)).readUTF();
        reserve(input, 64L + 2L * value.length());
        return value;
    }

    private static BigInteger integer(DataInputStream in) throws IOException {
        int size = length(in, 65536);
        if (size == 0) throw new IOException("Empty integer");
        reserve(in, 80L + 4L * ((size + 3) / 4));
        if (size == 1) return BigInteger.valueOf(in.readByte());
        byte[] bytes = new byte[size];
        in.readFully(bytes);
        if (size > 1 && (bytes[0] == 0 && bytes[1] >= 0 || bytes[0] == -1 && bytes[1] < 0))
            throw new IOException("Redundant count proof integer sign byte");
        return new BigInteger(bytes);
    }

    static int length(DataInputStream in, int max) throws IOException {
        return length(in.readInt(), max);
    }

    static int length(int length, int max) throws IOException {
        if (length < 0 || length > max) throw new IOException("Certificate size exceeds limit");
        return length;
    }

    static void rows(DataOutputStream out, List<Row> rows) throws IOException {
        out.writeInt(length(rows.size(), 65536));
        for (var row : rows) {
            out.writeInt(length(row.terms.size(), 16384));
            for (var term : row.terms.entrySet()) {
                out.writeInt(term.getKey());
                integer(out, term.getValue());
            }
            integer(out, row.upper);
        }
    }

    static List<Row> rows(DataInputStream in) throws IOException {
        return rows(in, -1);
    }

    static List<Row> rows(DataInputStream in, int expected) throws IOException {
        int size = items(in, 65536, 256);
        if (expected >= 0 && size != expected) throw new IOException("Unexpected proof row count");
        List<Row> rows = new ArrayList<>();
        for (int remaining = size; remaining > 0; remaining--) {
            int count = items(in, 16384, 96);
            Map<Integer, BigInteger> terms;
            if (count == 0) terms = Map.of();
            else if (count == 1) terms = Collections.singletonMap(in.readInt(), integer(in));
            else {
                var sorted = new TreeMap<Integer, BigInteger>();
                for (; count > 0; count--) {
                    int key = in.readInt();
                    if (sorted.put(key, integer(in)) != null) throw new IOException("Duplicate column");
                }
                terms = sorted;
            }
            rows.add(new Row(new Terms(terms, true), integer(in)));
        }
        return rows;
    }

    private static void vectors(DataOutputStream out, List<List<BigInteger>> vectors) throws IOException {
        out.writeInt(length(vectors.size(), 65536));
        for (var vector : vectors) {
            out.writeInt(length(vector.size(), 16384));
            for (var value : vector) integer(out, value);
        }
    }

    private static List<List<BigInteger>> vectors(DataInputStream in) throws IOException {
        List<List<BigInteger>> result = new ArrayList<>();
        for (int n = items(in, 65536, 96); n > 0; n--) {
            List<BigInteger> vector = new ArrayList<>();
            for (int m = items(in, 16384, 16); m > 0; m--) vector.add(integer(in));
            result.add(vector);
        }
        return result;
    }

    static void certificate(DataOutputStream output, Certificate proof, int version) throws IOException {
        output.writeUTF(proof.scope);
        output.writeInt(length(proof.variables, MAX_VARIABLES));
        rows(output, proof.axioms);
        output.writeInt(length(proof.forbidden.size(), 8192));
        for (var clause : proof.forbidden) rows(output, clause);
        output.writeInt(length(proof.farkas.size(), 65536));
        for (var weight : proof.farkas) {
            integer(output, weight.numerator);
            integer(output, weight.denominator);
        }
        output.writeBoolean(proof.closed);
        if (version >= 0x43475043) {
            output.writeInt(length(proof.derived.size(), 8192));
            for (var step : proof.derived) {
                output.writeInt(length(step.parents.size(), 65536));
                for (var parent : step.parents.entrySet()) {
                    output.writeInt(parent.getKey());
                    integer(output, parent.getValue());
                }
                integer(output, step.divisor);
                rows(output, List.of(step.consequence));
            }
        }
    }

    static Certificate certificate(DataInputStream input, int version) throws IOException {
        reserve(input, 320);
        String scope = text(input);
        int variables = length(input, MAX_VARIABLES);
        List<Row> axioms = rows(input);
        List<List<Row>> forbidden = new ArrayList<>();
        for (int n = items(input, 8192, 112); n > 0; n--) forbidden.add(rows(input));
        List<Fraction> weights = new ArrayList<>();
        for (int n = items(input, 65536, 80); n > 0; n--) {
            BigInteger numerator = integer(input), denominator = integer(input);
            if (denominator.signum() <= 0) throw new IOException("Invalid count proof denominator");
            weights.add(new Fraction(numerator, denominator));
        }
        boolean closed = flag(input);
        List<Combination> derived = new ArrayList<>();
        if (version >= 0x43475043) for (int count = items(input, 8192, 256); count > 0; count--) {
            Map<Integer, BigInteger> parents = new TreeMap<>();
            for (int n = items(input, 65536, 96); n > 0; n--) {
                int id = input.readInt();
                if (parents.put(id, integer(input)) != null) throw new IOException("Duplicate proof parent");
            }
            BigInteger divisor = integer(input);
            List<Row> consequence = rows(input, 1);
            derived.add(new Combination(parents, divisor, consequence.get(0)));
        }
        return new Certificate(scope, variables, axioms, forbidden, weights, closed, derived);
    }

    public static Journal read(Path path) throws IOException {
        Journal journal = new Journal(MAX_ARCHIVE_MEMORY);
        try (var input = Decoder.open(path, ProofArchive.MAX_FILE)) {
            int version = input.readInt();
            if ((version < 0x43475032 || version > 0x43475039) && (version < 0x43475041 || version > INDUCTION_MODE)) throw new IOException("Unsupported certificate format");
            boolean truncated = flag(input);
            for (int remaining = items(input, 8192, 160); remaining > 0; remaining--) journal.add(certificate(input, version));
            for (int n = items(input, 8192, 160); n > 0; n--) {
                String scope = text(input);
                int kind = length(input, ExecutionProof.Kind.values().length - 1);
                var boundaries = vectors(input);
                if (boundaries.size() != 2) throw new IOException("Invalid execution boundaries");
                var inputs = vectors(input);
                var outputs = vectors(input);
                var states = vectors(input);
                Set<Integer> marked = new LinkedHashSet<>();
                for (int m = items(input, 16384, 96); m > 0; m--)
                    if (!marked.add(input.readInt())) throw new IOException("Duplicate marked transition");
                journal.add(new ExecutionProof.Certificate(scope, ExecutionProof.Kind.values()[kind], boundaries.get(0), boundaries.get(1), inputs, outputs, states, marked));
            }
            if (version >= 0x43475033) for (int n = items(input, 8192, 160); n > 0; n--) {
                String scope = text(input);
                int variables = length(input, 16384);
                List<Row> axioms = rows(input);
                List<BigInteger> weights = new ArrayList<>();
                for (int m = items(input, 65536, 16); m > 0; m--) weights.add(integer(input));
                journal.add(new Divisibility(scope, variables, axioms, weights));
            }
            if (version >= 0x43475034) for (int n = items(input, 8192, 160); n > 0; n--) {
                String scope = text(input);
                int variables = length(input, 16384);
                List<Row> axioms = rows(input);
                List<BigInteger> weights = new ArrayList<>();
                for (int m = items(input, 65536, 16); m > 0; m--) weights.add(integer(input));
                BigInteger divisor = integer(input);
                List<BigInteger> low = new ArrayList<>();
                for (int m = items(input, 16384, 16); m > 0; m--) low.add(integer(input));
                List<Row> consequence = rows(input, 1);
                int kind = version >= 0x43475042 ? input.readUnsignedByte() : 0;
                if (kind >= RoundingKind.values().length) throw new IOException("Invalid rounding rule");
                journal.add(new Rounding(scope, variables, axioms, weights, divisor, low, consequence.get(0), RoundingKind.values()[kind]));
            }
            if (version >= 0x43475035) for (int n = items(input, 8192, 160); n > 0; n--) {
                String scope = text(input);
                int variables = length(input, 16384);
                List<Row> axioms = rows(input);
                List<BigInteger> low = new ArrayList<>(), high = new ArrayList<>();
                input.reserve(32L * variables);
                for (int id = 0; id < variables; id++) {
                    low.add(integer(input));
                    high.add(flag(input) ? integer(input) : null);
                }
                int size = length(input, 256);
                input.reserve(48L * (size + size * (size - 1) / 2));
                List<Integer> literals = new ArrayList<>(), witnesses = new ArrayList<>();
                for (int i = 0; i < size; i++) literals.add(input.readInt());
                for (int i = 0; i < size * (size - 1) / 2; i++) witnesses.add(input.readInt());
                List<Row> consequence = rows(input, 1);
                journal.add(new Clique(scope, variables, axioms, low, high, literals, witnesses, consequence.get(0)));
            }
            if (version >= 0x43475036) for (int n = items(input, 8192, 160); n > 0; n--) {
                String scope = text(input);
                int variables = length(input, 16384);
                List<Row> axioms = rows(input);
                List<Combination> steps = new ArrayList<>();
                for (int m = items(input, 65536, 256); m > 0; m--) {
                    Map<Integer, BigInteger> parents = new TreeMap<>();
                    for (int k = items(input, 65536, 96); k > 0; k--) {
                        int id = input.readInt();
                        if (parents.put(id, integer(input)) != null) throw new IOException("Duplicate derivation parent");
                    }
                    BigInteger divisor = integer(input);
                    List<Row> consequence = rows(input, 1);
                    steps.add(new Combination(parents, divisor, consequence.get(0)));
                }
                journal.add(new Derivation(scope, variables, axioms, steps));
            }
            if (version >= 0x43475037) for (int n = items(input, 8192, 160); n > 0; n--) {
                String scope = text(input);
                int variables = length(input, 16384);
                List<Row> rows = rows(input, 2);
                List<BigInteger> low = new ArrayList<>(), high = new ArrayList<>();
                input.reserve(32L * variables);
                for (int id = 0; id < variables; id++) {
                    low.add(integer(input));
                    high.add(flag(input) ? integer(input) : null);
                }
                journal.add(new Knapsack(scope, variables, rows.get(0), low, high, rows.get(1)));
            }
            if (version >= 0x43475038) for (int n = items(input, 8192, 160); n > 0; n--) {
                String scope = text(input);
                int variables = length(input, 16384);
                List<Row> axioms = rows(input);
                List<BigInteger> low = new ArrayList<>(), high = new ArrayList<>();
                List<Integer> order = new ArrayList<>();
                input.reserve(80L * variables);
                for (int id = 0; id < variables; id++) {
                    low.add(integer(input));
                    high.add(integer(input));
                    order.add(input.readInt());
                }
                List<List<List<BigInteger>>> layers = new ArrayList<>();
                for (int k = items(input, 129, 112); k > 0; k--) layers.add(vectors(input));
                journal.add(new Diagram(scope, variables, axioms, low, high, order, layers));
            }
            if (version >= 0x43475039) for (int n = items(input, 8192, 160); n > 0; n--) {
                String scope = text(input);
                int variables = length(input, 192);
                List<Row> axioms = rows(input);
                List<List<Integer>> permutations = new ArrayList<>();
                for (int k = items(input, 16, 112L + 48L * variables); k > 0; k--) {
                    List<Integer> permutation = new ArrayList<>();
                    for (int id = 0; id < variables; id++) permutation.add(input.readInt());
                    permutations.add(permutation);
                }
                journal.add(new Symmetry(scope, variables, axioms, permutations, rows(input)));
            }
            if (version >= 0x43475041) for (int n = items(input, 8192, 160); n > 0; n--) {
                var boundaries = vectors(input);
                if (boundaries.size() != 2) throw new IOException("Invalid induction boundaries");
                var problem = new CountInduction.Problem(boundaries.get(0), boundaries.get(1), vectors(input), vectors(input));
                boolean padded = version < INDUCTION_MODE || flag(input);
                int depth = length(input, CountInduction.maximumDepth(problem, padded));
                journal.add(new CountInduction.Proof(problem, depth, padded, certificate(input, version), certificate(input, version)));
            }
            if (version >= 0x43475044) for (int n = items(input, 8192, 160); n > 0; n--) journal.add(CountAffineProof.read(input));
            if (version >= 0x43475045) for (int n = items(input, 8192, 160); n > 0; n--) journal.add(CountAffineConflictProof.read(input));
            if (input.read() != -1) throw new IOException("Trailing certificate bytes");
            if (journal.truncated) throw new IOException("Count proof exceeds replay memory");
            journal.truncated = truncated;
        } catch (IllegalArgumentException | ArithmeticException | IndexOutOfBoundsException invalid) {
            throw new IOException("Invalid count proof archive", invalid);
        }
        return journal;
    }

    /** A checked transcript of local facts does not close the root model. */
    record LocalChecks(int verified, int invalid, int incomplete, boolean truncated) {}

    static LocalChecks checkEntries(Journal journal, long perEntryWork, PrintStream out) {
        int[] counts = new int[Verdict.values().length];
        for (var proof : journal.entries()) {
            Verdict result = verify(proof, perEntryWork);
            if (out != null) out.println(proof.scope + ": " + result + "; closed=" + proof.closed);
            counts[result.ordinal()]++;
        }
        for (var proof : journal.executions()) {
            Verdict result = ExecutionProof.verify(proof, perEntryWork);
            if (out != null) out.println(proof.scope() + ": " + result + "; kind=" + proof.kind());
            counts[result.ordinal()]++;
        }
        for (var proof : journal.divisibility()) {
            Verdict result = verify(proof, perEntryWork);
            if (out != null) out.println(proof.scope + ": " + result + "; integer_divisibility");
            counts[result.ordinal()]++;
        }
        for (var proof : journal.rounding()) {
            Verdict result = verify(proof, perEntryWork);
            if (out != null) out.println(proof.scope + ": " + result + "; integer_rounding");
            counts[result.ordinal()]++;
        }
        for (var proof : journal.cliques()) {
            Verdict result = verify(proof, perEntryWork);
            if (out != null) out.println(proof.scope + ": " + result + "; mutual_exclusion_clique");
            counts[result.ordinal()]++;
        }
        for (var proof : journal.derivations()) {
            Verdict result = verify(proof, perEntryWork);
            if (out != null) out.println(proof.scope + ": " + result + "; integer_derivation");
            counts[result.ordinal()]++;
        }
        for (var proof : journal.knapsacks()) {
            Verdict result = verify(proof, perEntryWork);
            if (out != null) out.println(proof.scope + ": " + result + "; lifted_cover");
            counts[result.ordinal()]++;
        }
        for (var proof : journal.diagrams()) {
            Verdict result = verify(proof, perEntryWork);
            if (out != null) out.println(proof.scope + ": " + result + "; decision_diagram");
            counts[result.ordinal()]++;
        }
        for (var proof : journal.symmetries()) {
            Verdict result = verify(proof, perEntryWork);
            if (out != null) out.println(proof.scope + ": " + result + "; Boolean_orbit_lex_leaders");
            counts[result.ordinal()]++;
        }
        for (var proof : journal.inductions()) {
            Verdict result = CountInduction.verify(proof, perEntryWork, unused -> {});
            if (out != null) out.println("token_sum_k_induction: " + result + "; depth=" + proof.depth());
            counts[result.ordinal()]++;
        }
        for (var proof : journal.affine()) {
            Verdict result = CountAffineProof.verify(proof, perEntryWork);
            if (out != null) out.println("affine_cut_transfer: " + result);
            counts[result.ordinal()]++;
        }
        for (var proof : journal.affineConflicts()) {
            Verdict result = CountAffineConflictProof.verify(proof, perEntryWork);
            if (out != null) out.println("affine_conflict_transfer: " + result);
            counts[result.ordinal()]++;
        }
        return new LocalChecks(counts[Verdict.VERIFIED.ordinal()], counts[Verdict.INVALID.ordinal()],
                counts[Verdict.INCOMPLETE.ordinal()], journal.truncated());
    }

    public static void main(String[] args) throws IOException {
        var checks = checkEntries(read(Path.of(args[0])), 20_000_000, System.out);
        if (checks.invalid() != 0 || checks.incomplete() != 0 || checks.truncated())
            throw new IllegalStateException("Incomplete or invalid proof archive");
    }
}
