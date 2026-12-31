// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Exact integer substitutions shared by DP, Boolean search and rational relaxation. */
final class CountReduction implements AutoCloseable {

    record Equality(int eliminated, int retained, BigInteger multiplier, BigInteger offset,
                    ExactLinearProgram.Constraint first, ExactLinearProgram.Constraint second) {}

    private final List<ExactLinearProgram.Constraint> source;
    private final List<ExactLinearProgram.Constraint> inputRows;
    private final BigInteger[] inputLower, inputUpper;
    private final PlanningBudget budget;
    private final BigInteger[] sourceLower, sourceUpper;
    private final int[] root, nextAlias;
    private final BigInteger[] factor, offset;
    private final List<Equality> proof = new ArrayList<>();
    private final Map<ExactLinearProgram.RowKey, ExactLinearProgram.Constraint> known = new LinkedHashMap<>();
    private final int[] partners;
    private final BigInteger[] conserved;
    private BigInteger conservedUpper = BigInteger.ZERO;
    private List<ExactLinearProgram.Constraint> rows;
    private BigInteger[] lower, upper;
    private int[] representatives;
    private long memory;
    private Saturation saturation;
    private int cursor, saturatedPairs;
    private boolean complete, changed, saturated, implicationsDone, infeasible;
    private CountImplications implications;
    private CountResiduePresolve residues;
    private CountStride stride;
    private boolean retainStride;
    private CountHermite hermite;
    private CountHall hall;
    private CountBounds finalBounds;
    private boolean compiled, hermiteDone, hallDone, residuesDone, capacityStrengthening;
    private final boolean strengthening;

    CountReduction(List<ExactLinearProgram.Constraint> source, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget) {
        this(source, lower, upper, budget, false);
    }

    CountReduction(List<ExactLinearProgram.Constraint> source, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget, boolean strengthening) {
        this.strengthening = strengthening;
        this.source = new ArrayList<>(source);
        inputRows = List.copyOf(source);
        inputLower = lower.clone();
        inputUpper = upper.clone();
        this.sourceLower = lower.clone();
        this.sourceUpper = upper.clone();
        this.budget = budget;
        root = new int[lower.length];
        nextAlias = new int[lower.length];
        Arrays.fill(nextAlias, -1);
        factor = new BigInteger[lower.length];
        offset = new BigInteger[lower.length];
        partners = new int[lower.length];
        Arrays.fill(partners, -1);
        conserved = new BigInteger[lower.length];
        Arrays.fill(conserved, BigInteger.ZERO);
        for (int i = 0; i < lower.length; i++) {
            root[i] = lower[i].equals(upper[i]) ? -1 : i;
            factor[i] = BigInteger.ONE;
            offset[i] = root[i] < 0 ? lower[i] : BigInteger.ZERO;
            // Elimination must retain the domains of eliminated variables too.
            this.source.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE.negate()), lower[i].negate()));
            if (upper[i] != null) this.source.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE), upper[i]));
        }
        long entries = this.source.stream().mapToLong(row -> row.terms().size()).sum();
        long bytes = 1024 + 420L * lower.length + 200L * this.source.size() + 192L * entries;
        // The count-specific strengthening modules assume nonnegative counts.
        // Signed auxiliary models remain exact in their original coordinates.
        if (!CountBounds.supports(lower) || !budget.tryReserve(bytes)) identity();
        else memory = bytes;
    }

    /** Only the root owner with equivalent model views requests this extra representation. */
    void retainStrideView() {
        retainStride = true;
    }

    CountStride stride() {
        return stride;
    }

    /** The root can expose joint capacities before generic branch search. */
    void strengthenCapacities() {
        capacityStrengthening = true;
    }

    boolean infeasible() { return infeasible; }

    // A proved constant failure closes this domain independently of the
    // optional storage for other cuts. Preserve an explicit contradictory row
    // for consumers which inspect the compiled system directly.
    private boolean contradiction() {
        infeasible = true;
        var row = new ExactLinearProgram.Constraint(Map.of(), BigInteger.ONE.negate());
        if (compiled) rows.add(row);
        else {
            source.add(row);
            identity();
        }
        return complete = true;
    }

    private static boolean contradictory(List<ExactLinearProgram.Constraint> cuts) {
        for (var row : cuts) if (row.terms().isEmpty() && row.upper().signum() < 0) return true;
        return false;
    }

    boolean step() {
        if (complete) return true;
        budget.check();
        if (compiled) {
            if (!strengthening && !capacityStrengthening) {
                complete = true;
                return true;
            }
            if (!hallDone) {
                if (hall == null) hall = new CountHall(rows, lower, upper, budget);
                if (!hall.step()) return false;
                var extra = hall.cuts();
                if (contradictory(extra)) return contradiction();
                long bytes = 192L * extra.size() + 192L * extra.stream().mapToLong(r -> r.terms().size()).sum();
                if (!extra.isEmpty() && budget.tryReserve(bytes)) {
                    memory += bytes;
                    rows.addAll(extra);
                }
                hall.close();
                hall = null;
                hallDone = true;
            }
            if (!strengthening) {
                complete = true;
                return true;
            }
            if (!hermiteDone) {
                if (hermite == null) hermite = new CountHermite(rows, lower.length, budget);
                if (!hermite.step()) return false;
                var extra = hermite.cuts();
                boolean projected = hermite.projected();
                boolean impossible = contradictory(extra) ||
                        projected && !extra.isEmpty() && !hermite.intersect(lower, upper);
                // The cut list is independent of the elimination workspace.
                // Drop matrix storage before admitting the propagation queue.
                hermite.close();
                hermite = null;
                hermiteDone = true;
                if (impossible) return contradiction();
                long bytes = 192L * extra.size() + 192L * extra.stream().mapToLong(r -> r.terms().size()).sum();
                if (!extra.isEmpty() && budget.tryReserve(bytes)) {
                    memory += bytes;
                    rows.addAll(extra);
                    if (!projected) finalBounds = CountBounds.propagateInto(lower, upper, rows, budget);
                }
                if (!projected && !extra.isEmpty() && (finalBounds == null || finalBounds.declined())) {
                    // These unit cuts were verified before the optional
                    // storage/propagation attempt. Keep their endpoints.
                    for (var row : extra) {
                        budget.check();
                        if (row.terms().size() != 1) continue;
                        var term = row.terms().entrySet().iterator().next();
                        int i = term.getKey();
                        if (term.getValue().equals(BigInteger.ONE))
                            upper[i] = upper[i] == null ? row.upper() : upper[i].min(row.upper());
                        else if (term.getValue().equals(BigInteger.ONE.negate()))
                            lower[i] = lower[i].max(row.upper().negate());
                        if (upper[i] != null && lower[i].compareTo(upper[i]) > 0) return contradiction();
                    }
                }
            }
            if (finalBounds != null) {
                if (!finalBounds.step()) return false;
                if (finalBounds.blocked()) return contradiction();
                finalBounds.close();
                finalBounds = null;
            }
            complete = true;
            return true;
        }
        if (!residuesDone) {
            if (residues == null) residues = new CountResiduePresolve(source, sourceLower, sourceUpper, budget);
            if (!residues.step()) return false;
            var extra = residues.cuts();
            if (contradictory(extra)) return contradiction();
            long bytes = 384L * extra.size();
            if (!extra.isEmpty() && budget.tryReserve(bytes)) {
                memory += bytes;
                source.addAll(extra);
                var tightenedLower = residues.lower();
                var tightenedUpper = residues.upper();
                for (int i = 0; i < root.length; i++) {
                    budget.check();
                    sourceLower[i] = tightenedLower[i];
                    sourceUpper[i] = tightenedUpper[i];
                    if (sourceLower[i].equals(sourceUpper[i])) {
                        root[i] = -1;
                        offset[i] = sourceLower[i];
                    }
                }
            }
            if (retainStride) stride = CountStride.create(source, residues, budget);
            residues.close();
            residues = null;
            residuesDone = true;
        }
        if (!implicationsDone) {
            if (implications == null) implications = new CountImplications(source, sourceLower, sourceUpper, budget);
            if (!implications.step()) return false;
            if (implications.infeasible()) return contradiction();
            var extra = implications.cuts();
            if (!extra.isEmpty() && budget.tryReserve(384L * extra.size())) {
                memory += 384L * extra.size();
                source.addAll(extra);
            }
            implications.close();
            implications = null;
            implicationsDone = true;
        }
        if (!saturated) {
            saturated = true;
            beginSaturation(true);
        }
        if (saturation != null) {
            if (!saturation.step()) return false;
            if (saturation.initial) saturation.finishPairs();
            budget.release(saturation.bytes);
            memory -= saturation.bytes;
            saturation = null;
            return false;
        }
        if (cursor == source.size()) {
            if (changed) {
                changed = false;
                known.clear();
                cursor = 0;
                // Substitution can expose a shared capacity or cancel a
                // produced resource. Reuse those consequences before handing
                // the reduced model to another search strategy.
                beginSaturation(false);
                return false;
            }
            finish();
            return false;
        }
        var row = normalize(project(source.get(cursor++)));
        if (row.terms().isEmpty() && row.upper().signum() >= 0) return false;
        var identity = row.key();
        var same = known.get(identity);
        if (same != null && same.upper().compareTo(row.upper()) <= 0) return false;
        known.put(identity, row);
        if (row.terms().size() == 1 && row.upper().signum() == 0) {
            var term = row.terms().entrySet().iterator().next();
            if (term.getValue().signum() > 0) fixZero(term.getKey());
        }
        if (row.terms().size() != 2) return false;
        Map<Integer, BigInteger> opposite = new HashMap<>();
        row.terms().forEach((key, value) -> opposite.put(key, value.negate()));
        var other = known.get(new ExactLinearProgram.RowKey(opposite));
        if (other == null || !row.upper().equals(other.upper().negate())) return false;
        var ids = row.terms().keySet().stream().sorted().toList();
        int keep = ids.get(0), remove = ids.get(1);
        BigInteger a = row.terms().get(remove), b = row.terms().get(keep);
        // After GCD normalization a unit pivot gives an exact integer affine
        // map, including ratios such as x = 1000*y + c. Never round a rational
        // substitution: doing so would lose residue classes and feasible plans.
        if (!a.abs().equals(BigInteger.ONE)) {
            if (!b.abs().equals(BigInteger.ONE)) return false;
            int swap = remove;
            remove = keep;
            keep = swap;
            BigInteger coefficient = a;
            a = b;
            b = coefficient;
        }
        BigInteger direction = b.negate().divide(a);
        BigInteger shift = row.upper().divide(a);
        if (!safeSubstitution(remove, direction, shift)) return false;
        proof.add(new Equality(remove, keep, direction, shift, row, other));
        // Splice exactly the moved aliases into the retained class.
        int last = remove;
        for (int i = remove; i >= 0; i = nextAlias[i]) {
            budget.check();
            offset[i] = offset[i].add(shift.multiply(factor[i]));
            factor[i] = factor[i].multiply(direction);
            root[i] = keep;
            last = i;
        }
        nextAlias[last] = nextAlias[keep];
        nextAlias[keep] = remove;
        changed = true;
        return false;
    }

    private boolean safeSubstitution(int remove, BigInteger multiplier, BigInteger shift) {
        // Doubleton substitution cannot introduce extra nonzeros. It can grow
        // coefficients, however; keep the original model if composing a ratio
        // would amplify arithmetic excessively. Unit substitutions retain the
        // existing wide-domain path.
        if (multiplier.abs().equals(BigInteger.ONE)) return true;
        for (int i = remove; i >= 0; i = nextAlias[i]) {
            budget.check();
            if (factor[i].bitLength() + multiplier.bitLength() > 256 ||
                    offset[i].add(shift.multiply(factor[i])).bitLength() > Math.max(256, sourceLower[i].bitLength() + 32))
                return false;
        }
        return true;
    }

    /**
     * Refresh the sparse demand and capacity index after a substitution.
     * One visit projects a row or evaluates one interacting pair. The
     * original rows remain in force even if no scratch space is available.
     */
    private void beginSaturation(boolean initial) {
        long bytes = 512L + 48L * source.size();
        boolean coupled = false;
        for (var row : source) {
            budget.check();
            if (row.terms().size() >= 2) {
                coupled = true;
                bytes += 512L + 288L * row.terms().size();
            }
        }
        if (!coupled || !budget.tryReserve(bytes)) return;
        memory += bytes;
        saturation = new Saturation(initial, bytes);
    }

    private final class Saturation {
        private final boolean initial;
        private final long bytes;
        private final int end = source.size();
        private final List<ExactLinearProgram.Constraint> needs = new ArrayList<>(), relaxed = new ArrayList<>();
        private final List<ExactLinearProgram.Constraint> capacities = new ArrayList<>();
        private final Map<ExactLinearProgram.RowKey, Integer> capacityIds = new LinkedHashMap<>();
        private final Map<Integer, List<Integer>> resources = new HashMap<>(), positive = new HashMap<>(), negative = new HashMap<>();
        private final Set<ExactLinearProgram.Constraint> distinct = new HashSet<>();
        private final BitSet neighbours = new BitSet(), relevant = new BitSet(), both = new BitSet();
        private int index, first = -1, second = -1;

        Saturation(boolean initial, long bytes) {
            this.initial = initial;
            this.bytes = bytes;
        }

        boolean step() {
            if (index < end) {
                var original = source.get(index++);
                distinct.add(original);
                var row = normalize(project(original));
                if (initial) collect(row);
                index(row);
                return false;
            }
            if (second >= 0) {
                pair(second);
                second = neighbours.nextSetBit(second + 1);
                return false;
            }
            if (++first >= needs.size()) return true;
            prepare();
            second = neighbours.nextSetBit(first + 1);
            return false;
        }

        private void index(ExactLinearProgram.Constraint row) {
            if (row.terms().size() < 2) {
                if (!initial || row.terms().isEmpty() || row.upper().signum() >= 0) return;
                var term = row.terms().entrySet().iterator().next();
                if (term.getValue().signum() >= 0 || !binary(term.getKey())) return;
            }
            var losses = new LinkedHashMap<Integer, BigInteger>();
            var limit = row.upper();
            for (var term : row.terms().entrySet()) {
                budget.check();
                if (term.getValue().signum() < 0) losses.put(term.getKey(), term.getValue());
                else limit = limit.subtract(term.getValue().multiply(sourceLower[term.getKey()]));
            }
            if (losses.isEmpty()) {
                Integer id = capacityIds.putIfAbsent(row.key(), capacities.size());
                if (id == null) {
                    for (int k : row.terms().keySet())
                        resources.computeIfAbsent(k, unused -> new ArrayList<>()).add(capacities.size());
                    capacities.add(row);
                } else if (row.upper().compareTo(capacities.get(id).upper()) < 0) capacities.set(id, row);
                return;
            }
            // Replacing a positive term by its proved lower endpoint
            // gives a necessary inequality in the same coordinates.
            for (var term : row.terms().entrySet()) {
                var posting = term.getValue().signum() < 0 ? negative : positive;
                posting.computeIfAbsent(term.getKey(), unused -> new ArrayList<>()).add(needs.size());
            }
            needs.add(row);
            relaxed.add(losses.size() == row.terms().size() ? row :
                    normalize(new ExactLinearProgram.Constraint(losses, limit)));
        }

        private void include(List<Integer> postings, BitSet result) {
            if (postings != null) for (int id : postings) {
                budget.check();
                result.set(id);
            }
        }

        private void prepare() {
            neighbours.clear();
            relevant.clear();
            var row = needs.get(first);
            for (var term : row.terms().entrySet()) {
                budget.check();
                int k = term.getKey();
                if (term.getValue().signum() > 0) include(negative.get(k), neighbours);
                else {
                    include(positive.get(k), neighbours);
                    include(resources.get(k), relevant);
                    if (initial && partners[k] >= 0) include(negative.get(partners[k]), neighbours);
                }
            }
            for (int c = relevant.nextSetBit(0); c >= 0; c = relevant.nextSetBit(c + 1))
                for (int k : capacities.get(c).terms().keySet()) include(negative.get(k), neighbours);
            if (initial) {
                if (row.upper().signum() < 0 && row.terms().values().stream().allMatch(BigInteger.ONE.negate()::equals))
                    cover(row);
                var demand = relaxed.get(first);
                if (demand.upper().signum() < 0) forcePairs(demand);
            }
        }

        private void pair(int other) {
            var a = needs.get(first);
            var b = needs.get(other);
            both.clear();
            both.or(relevant);
            for (int k : relaxed.get(other).terms().keySet()) include(resources.get(k), both);
            if (a.terms().size() > 1 && b.terms().size() > 1) weighted(a, b);
            var x = relaxed.get(first);
            var y = relaxed.get(other);
            boolean exact = !both.isEmpty() && x.terms().size() > 1 && y.terms().size() > 1;
            boolean local = initial && x.upper().signum() < 0 && y.upper().signum() < 0;
            if (!exact && !local) return;
            Map<Integer, BigInteger> sum = new LinkedHashMap<>(x.terms());
            for (var term : y.terms().entrySet()) {
                budget.check();
                sum.merge(term.getKey(), term.getValue(), BigInteger::add);
            }
            var bound = x.upper().add(y.upper());
            if (local) forcePairs(new ExactLinearProgram.Constraint(sum, bound));
            if (exact) tightSum(x, y, sum, bound);
        }

        private boolean retain(ExactLinearProgram.Constraint consequence) {
            if (distinct.contains(consequence)) return false;
            long size = 200L + 192L * consequence.terms().size();
            if (!budget.tryReserve(size)) return false;
            memory += size;
            distinct.add(consequence);
            source.add(consequence);
            return true;
        }

        /** Cancel shared production, retaining every residual loss. */
        private void weighted(ExactLinearProgram.Constraint a, ExactLinearProgram.Constraint b) {
            BigInteger firstScale = BigInteger.ONE, secondScale = BigInteger.ONE;
            for (var term : a.terms().entrySet()) {
                budget.check();
                var other = b.terms().get(term.getKey());
                if (other == null || other.signum() == term.getValue().signum() || other.abs().equals(term.getValue().abs())) continue;
                var gcd = other.gcd(term.getValue());
                firstScale = other.abs().divide(gcd);
                secondScale = term.getValue().abs().divide(gcd);
                break;
            }
            // Individually normalized rows may use different units. Retain
            // the ordinary sum, then try a positive integer rescaling that
            // cancels a shared term. Both are necessary consequences.
            int variants = firstScale.equals(BigInteger.ONE) && secondScale.equals(BigInteger.ONE) ? 1 : 2;
            for (int variant = 0; variant < variants; variant++) {
                var firstFactor = variant == 0 ? BigInteger.ONE : firstScale;
                var secondFactor = variant == 0 ? BigInteger.ONE : secondScale;
                Map<Integer, BigInteger> terms = new LinkedHashMap<>();
                for (var term : a.terms().entrySet()) {
                    budget.check();
                    terms.put(term.getKey(), term.getValue().multiply(firstFactor));
                }
                for (var term : b.terms().entrySet()) {
                    budget.check();
                    terms.merge(term.getKey(), term.getValue().multiply(secondFactor), BigInteger::add);
                }
                BigInteger bound = a.upper().multiply(firstFactor).add(b.upper().multiply(secondFactor));
                for (int i = both.nextSetBit(0); i >= 0; i = both.nextSetBit(i + 1)) {
                    var cap = capacities.get(i);
                    BigInteger numerator = null, denominator = null;
                    int cancelled = 0;
                    boolean matches = true;
                    for (var term : cap.terms().entrySet()) {
                        budget.check();
                        BigInteger value = terms.getOrDefault(term.getKey(), BigInteger.ZERO);
                        if (value.signum() >= 0) continue;
                        cancelled++;
                        if (numerator == null) {
                            numerator = value.negate();
                            denominator = term.getValue();
                        } else if (!value.negate().multiply(denominator).equals(term.getValue().multiply(numerator))) {
                            matches = false;
                            break;
                        }
                    }
                    if (!matches || cancelled < 2) continue;
                    BigInteger gcd = numerator.gcd(denominator), multiply = denominator.divide(gcd), add = numerator.divide(gcd);
                    terms.replaceAll((id, value) -> value.multiply(multiply));
                    for (var term : cap.terms().entrySet()) {
                        budget.check();
                        terms.merge(term.getKey(), term.getValue().multiply(add), BigInteger::add);
                    }
                    terms.values().removeIf(v -> v.signum() == 0);
                    bound = bound.multiply(multiply).add(cap.upper().multiply(add));
                    if (bound.bitLength() > 256 || terms.values().stream().anyMatch(v -> v.bitLength() > 256)) break;
                }
                // Two mixed rows may cancel without any capacity row being used.
                // A cancelled coefficient proves nothing about that variable.
                terms.values().removeIf(value -> value.signum() == 0);
                if (terms.isEmpty() || terms.values().stream().anyMatch(v -> v.signum() < 0)) continue;
                if (bound.signum() > 0) {
                    BigInteger available = bound;
                    if (terms.values().stream().noneMatch(value -> value.compareTo(available) > 0)) continue;
                }
                // If one execution exceeds the capacity of this nonnegative
                // row sum, the loss count must be zero. Preserve the
                // balance for all other counts.
                var consequence = normalize(new ExactLinearProgram.Constraint(terms, bound));
                if (!retain(consequence)) continue;
                if (bound.signum() >= 0) for (var term : terms.entrySet())
                    if (term.getValue().compareTo(bound) > 0) fixZero(term.getKey());
                budget.note("count_weighted_cover", "necessary_loss_bound=" + consequence);
            }
        }

        /** Exact division is required before the three slacks are zero. */
        private void tightSum(ExactLinearProgram.Constraint first, ExactLinearProgram.Constraint second,
                              Map<Integer, BigInteger> sum, BigInteger bound) {
            BigInteger gcd = BigInteger.ZERO;
            for (var value : sum.values()) gcd = gcd.gcd(value);
            // Integer rounding may tighten the sum without making its
            // individual slacks zero. Only an exact division is usable.
            if (bound.remainder(gcd).signum() != 0) return;
            BigInteger divisor = gcd;
            Map<Integer, BigInteger> opposite = new LinkedHashMap<>();
            sum.forEach((id, value) -> opposite.put(id, value.divide(divisor).negate()));
            var index = capacityIds.get(new ExactLinearProgram.RowKey(opposite));
            if (index == null) return;
            var third = capacities.get(index);
            if (!third.upper().equals(bound.divide(gcd).negate())) return;
            for (var row : List.of(first, second, third)) {
                retain(row);
                Map<Integer, BigInteger> reverse = new LinkedHashMap<>();
                row.terms().forEach((id, value) -> reverse.put(id, value.negate()));
                var exact = new ExactLinearProgram.Constraint(reverse, row.upper().negate());
                retain(exact);
            }
        }

        private void forcePairs(ExactLinearProgram.Constraint row) {
            Map<Integer, BigInteger> minimums = new LinkedHashMap<>();
            BigInteger minimum = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.check();
                int id = term.getKey(), partner = partners[id];
                if (partner >= 0) {
                    int group = Math.min(id, partner);
                    if (minimums.containsKey(group)) continue;
                    BigInteger value = term.getValue().min(row.terms().getOrDefault(partner, BigInteger.ZERO));
                    minimums.put(group, value);
                    minimum = minimum.add(value);
                } else {
                    if (sourceUpper[id] == null) return;
                    minimum = minimum.add(term.getValue().multiply(sourceUpper[id]));
                }
            }
            BigInteger slack = row.upper().subtract(minimum);
            if (slack.signum() < 0) return; // Ordinary propagation handles contradictions.
            for (var group : minimums.entrySet()) if (group.getValue().negate().compareTo(slack) > 0) {
                int id = group.getKey();
                var equalityHalf = new ExactLinearProgram.Constraint(Map.of(id, BigInteger.ONE.negate(), partners[id], BigInteger.ONE.negate()), BigInteger.ONE.negate());
                if (retain(equalityHalf)) saturatedPairs++;
            }
        }

        /**
         * When a demanded cardinality exhausts a sum of resource capacities,
         * every contributing capacity is tight, including overlapping covers.
         */
        private void cover(ExactLinearProgram.Constraint need) {
            Map<Integer, BigInteger> total = new HashMap<>();
            List<ExactLinearProgram.Constraint> used = new ArrayList<>();
            for (int i = relevant.nextSetBit(0); i >= 0; i = relevant.nextSetBit(i + 1)) {
                var cap = capacities.get(i);
                if (!cap.upper().equals(BigInteger.ONE) || !cap.terms().values().stream().allMatch(BigInteger.ONE::equals)) continue;
                budget.check();
                if (cap.terms().size() >= need.terms().size() || !need.terms().keySet().containsAll(cap.terms().keySet())) continue;
                used.add(cap);
                for (int id : cap.terms().keySet()) {
                    budget.check();
                    total.merge(id, BigInteger.ONE, BigInteger::add);
                }
            }
            if (total.isEmpty()) return;
            BigInteger factor = total.values().stream().max(BigInteger::compareTo).orElseThrow();
            BigInteger capacity = BigInteger.valueOf(used.size());
            var padding = new LinkedHashMap<Integer, BigInteger>();
            boolean bounded = true;
            boolean uniform = total.size() == need.terms().size() && total.values().stream().allMatch(factor::equals);
            // A singleton resource is often represented only by a variable
            // bound. Complete the uneven cover with those proved bounds, not
            // an assumed at-most-one row for every uncovered coordinate.
            if (!uniform) for (int id : need.terms().keySet()) {
                budget.check();
                BigInteger missing = factor.subtract(total.getOrDefault(id, BigInteger.ZERO));
                if (missing.signum() == 0) continue;
                if (sourceUpper[id] == null) {
                    bounded = false;
                    break;
                }
                capacity = capacity.add(missing.multiply(sourceUpper[id]));
                padding.put(id, sourceUpper[id]);
            }
            if (!bounded || !factor.multiply(need.upper().negate()).equals(capacity)) return;
            for (var cap : used) {
                Map<Integer, BigInteger> terms = new LinkedHashMap<>();
                cap.terms().forEach((key, value) -> terms.put(key, value.negate()));
                var reverse = new ExactLinearProgram.Constraint(terms, BigInteger.ONE.negate());
                retain(reverse);
            }
            for (var bound : padding.entrySet()) {
                var reverse = new ExactLinearProgram.Constraint(Map.of(bound.getKey(), BigInteger.ONE.negate()), bound.getValue().negate());
                retain(reverse);
            }
            budget.note("count_cover", "saturated_capacities=" + used.size() + "; bound_rows=" + padding.size());
        }

        /**
         * A nonnegative sum of necessary rows can saturate disjoint at-most-one
         * pairs. Each pair attaining a strictly negative minimum must select one
         * source. Export that equality to every downstream solver, without fixing
         * any trial count or assuming the other coupled rows are independent.
         */
        private void collect(ExactLinearProgram.Constraint row) {
            if (row.upper().signum() < 0 && row.terms().values().stream().allMatch(v -> v.signum() < 0)) {
                conservedUpper = conservedUpper.add(row.upper());
                for (var term : row.terms().entrySet()) {
                    budget.check();
                    int id = term.getKey();
                    conserved[id] = conserved[id].add(term.getValue());
                }
            }
            if (row.terms().size() != 2 || !row.upper().equals(BigInteger.ONE)) return;
            var ids = row.terms().keySet().iterator();
            int a = ids.next(), b = ids.next();
            if (partners[a] >= 0 || partners[b] >= 0 || !binary(a) || !binary(b) ||
                    !row.terms().get(a).equals(BigInteger.ONE) || !row.terms().get(b).equals(BigInteger.ONE))
                return;
            partners[a] = b;
            partners[b] = a;
        }

        private void finishPairs() {
            BigInteger minimum = BigInteger.ZERO;
            for (int i = 0; i < root.length; i++) {
                budget.check();
                if (root[i] < 0 || partners[i] >= 0 && partners[i] < i) continue;
                if (partners[i] >= 0) minimum = minimum.add(conserved[i].min(conserved[partners[i]]).min(BigInteger.ZERO));
                else if (conserved[i].signum() != 0) {
                    if (sourceUpper[i] == null) return;
                    minimum = minimum.add(conserved[i].multiply(sourceUpper[i]));
                }
            }
            if (!minimum.equals(conservedUpper)) return;
            for (int i = 0; i < root.length; i++) if (partners[i] > i && conserved[i].min(conserved[partners[i]]).signum() < 0) {
                budget.check();
                if (retain(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE.negate(), partners[i], BigInteger.ONE.negate()),
                        BigInteger.ONE.negate()))) saturatedPairs++;
            }
        }
    }

    private boolean binary(int id) {
        return sourceLower[id].signum() == 0 && BigInteger.ONE.equals(sourceUpper[id]);
    }

    private void fixZero(int id) {
        if (root[id] != id || sourceLower[id].signum() != 0) return;
        sourceUpper[id] = BigInteger.ZERO;
        // Every alias uses this same representative; its constant offset is
        // retained when the shared representative becomes zero.
        for (int i = id; i >= 0; i = nextAlias[i]) {
            budget.check();
            root[i] = -1;
        }
        int partner = partners[id];
        partners[id] = -1;
        if (partner >= 0) partners[partner] = -1;
        changed = true;
    }

    private ExactLinearProgram.Constraint project(ExactLinearProgram.Constraint row) {
        Map<Integer, BigInteger> terms = new LinkedHashMap<>();
        BigInteger rhs = row.upper();
        for (var term : row.terms().entrySet()) {
            budget.check();
            int id = term.getKey();
            rhs = rhs.subtract(term.getValue().multiply(offset[id]));
            if (root[id] >= 0) terms.merge(root[id], term.getValue().multiply(factor[id]), BigInteger::add);
        }
        terms.values().removeIf(value -> value.signum() == 0);
        return new ExactLinearProgram.Constraint(terms, rhs);
    }

    static ExactLinearProgram.Constraint normalize(ExactLinearProgram.Constraint row) {
        if (row.hasZeroCoefficient()) {
            Map<Integer, BigInteger> sparse = new LinkedHashMap<>(row.terms());
            sparse.values().removeIf(value -> value.signum() == 0);
            row = new ExactLinearProgram.Constraint(sparse, row.upper());
        }
        BigInteger gcd = row.coefficientGcd();
        if (gcd.compareTo(BigInteger.ONE) <= 0) return row;
        Map<Integer, BigInteger> terms = new LinkedHashMap<>();
        BigInteger divisor = gcd;
        row.terms().forEach((key, value) -> terms.put(key, value.divide(divisor)));
        return new ExactLinearProgram.Constraint(terms, IntegerBounds.floor(row.upper(), divisor));
    }

    private void finish() {
        representatives = Arrays.stream(root).filter(id -> id >= 0).distinct().sorted().toArray();
        Map<Integer, Integer> ids = new HashMap<>();
        for (int i = 0; i < representatives.length; i++) ids.put(representatives[i], i);
        var screened = new CountEqualityPairs.Compiled();
        rows = screened;
        for (var row : known.values()) {
            Map<Integer, BigInteger> terms = new LinkedHashMap<>();
            row.terms().forEach((key, value) -> {
                Integer id = ids.get(key);
                if (terms.isEmpty() && row.terms().size() >= 2)
                    screened.lead(id, row.terms().size(), value.signum());
                terms.put(id, value);
            });
            rows.add(new ExactLinearProgram.Constraint(terms, row.upper()));
        }
        screened.seal();
        lower = new BigInteger[representatives.length];
        upper = new BigInteger[representatives.length];
        // Surviving coordinates are original variables. Preserve their exact
        // input domain, including signed auxiliary domains, before intersecting
        // the eliminated variables' affine bounds.
        for (int i = 0; i < lower.length; i++) lower[i] = sourceLower[representatives[i]];
        for (int i = 0; i < root.length; i++) if (root[i] >= 0) {
            int id = ids.get(root[i]);
            IntegerBounds.intersect(lower, upper, id, factor[i], offset[i], sourceLower[i], sourceUpper[i], budget);
        }
        compiled = true;
        budget.note("count_compile", "variables=" + root.length + "->" + representatives.length +
                "; rows=" + source.size() + "->" + rows.size() + "; equalities=" + proof.size() + "; saturated_pairs=" + saturatedPairs);
    }

    private void identity() {
        known.clear();
        proof.clear();
        for (int i = 0; i < root.length; i++) {
            root[i] = i;
            factor[i] = BigInteger.ONE;
            offset[i] = BigInteger.ZERO;
        }
        representatives = root.clone();
        rows = List.copyOf(source);
        lower = sourceLower.clone();
        upper = sourceUpper.clone();
        complete = true;
    }

    BigInteger[] expand(BigInteger[] values) {
        if (values == null) return null;
        BigInteger[] result = offset.clone();
        for (int i = 0; i < result.length; i++) if (root[i] >= 0)
            result[i] = result[i].add(values[Arrays.binarySearch(representatives, root[i])].multiply(factor[i]));
        return result;
    }

    boolean matchesScope(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high) {
        return inputRows.equals(rows) && Arrays.equals(inputLower, low) && Arrays.equals(inputUpper, high);
    }

    CountMapping substitution() {
        var expressions = new ArrayList<CountMapping.Expression>();
        for (int i = 0; i < root.length; i++) {
            budget.check();
            expressions.add(new CountMapping.Expression(root[i] < 0 ? Map.of() :
                    Map.of(Arrays.binarySearch(representatives, root[i]), factor[i]), offset[i]));
        }
        return new CountMapping(expressions);
    }

    ExactRational[] expand(ExactRational[] values) {
        if (values == null) return null;
        ExactRational[] result = new ExactRational[root.length];
        for (int i = 0; i < result.length; i++) {
            result[i] = ExactRational.of(offset[i]);
            if (root[i] >= 0) result[i] = result[i].add(values[Arrays.binarySearch(representatives, root[i])].multiply(ExactRational.of(factor[i])));
        }
        return result;
    }

    BigInteger[] objective(BigInteger[] original) {
        BigInteger[] result = new BigInteger[representatives.length];
        Arrays.fill(result, BigInteger.ZERO);
        for (int i = 0; i < root.length; i++) if (root[i] >= 0) {
            int id = Arrays.binarySearch(representatives, root[i]);
            result[id] = result[id].add(original[i].multiply(factor[i]));
        }
        return result;
    }

    /** Exact affine interval lower bound; correlations can only make it weaker. */
    BigInteger minimum(BigInteger[] coefficients) {
        Map<Integer, BigInteger> sparse = new LinkedHashMap<>();
        for (int i = 0; i < coefficients.length; i++) if (coefficients[i].signum() != 0) sparse.put(i, coefficients[i]);
        return minimum(sparse);
    }

    BigInteger minimum(Map<Integer, BigInteger> coefficients) {
        BigInteger result = BigInteger.ZERO;
        Map<Integer, BigInteger> projected = new HashMap<>();
        for (var term : coefficients.entrySet()) {
            budget.check();
            int i = term.getKey();
            result = result.add(term.getValue().multiply(offset[i]));
            if (root[i] >= 0) projected.merge(Arrays.binarySearch(representatives, root[i]), term.getValue().multiply(factor[i]), BigInteger::add);
        }
        for (var term : projected.entrySet()) if (term.getValue().signum() != 0) {
            int i = term.getKey();
            BigInteger value = term.getValue().signum() > 0 ? lower[i] : upper[i];
            if (value == null) return null;
            result = result.add(term.getValue().multiply(value));
        }
        return result;
    }

    boolean sameCoordinates(CountReduction other) {
        return other != null && Arrays.equals(root, other.root) && Arrays.equals(factor, other.factor) && Arrays.equals(offset, other.offset);
    }

    record Coordinates(List<Integer> roots, List<BigInteger> factors, List<BigInteger> offsets) {}

    Coordinates coordinates() {
        return new Coordinates(Arrays.stream(root).boxed().toList(), List.of(factor), List.of(offset));
    }

    List<ExactLinearProgram.Constraint> rows() {
        return rows;
    }

    BigInteger[] lower() {
        return lower.clone();
    }

    BigInteger[] upper() {
        return upper.clone();
    }

    List<Equality> proof() {
        return List.copyOf(proof);
    }

    /** A completed exact substitution with no remaining free coordinate
     * represents just its offset. No expansion or new search work is needed. */
    boolean fixes(BigInteger[] point) {
        return complete && !infeasible && representatives.length == 0 && Arrays.equals(offset, point);
    }

    int variables() {
        return representatives.length;
    }

    int[] representatives() {
        return representatives.clone();
    }

    @Override
    public void close() {
        if (stride != null) stride.close();
        stride = null;
        if (residues != null) residues.close();
        residues = null;
        if (hall != null) hall.close();
        hall = null;
        if (hermite != null) hermite.close();
        hermite = null;
        if (finalBounds != null) finalBounds.close();
        finalBounds = null;
        if (implications != null) implications.close();
        implications = null;
        budget.release(memory);
        memory = 0;
    }
}
