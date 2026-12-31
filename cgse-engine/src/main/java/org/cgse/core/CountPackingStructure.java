// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Immutable analysis of one declared compiler view. Prices only propose exact row combinations.
 * Original rows remain authoritative. A capacity summary can only guide candidates. */
final class CountPackingStructure implements AutoCloseable {
    private static final int MAX_COLUMNS = 512, MAX_CAPACITIES = 32;
    final long entries;
    final List<ExactLinearProgram.Constraint> rows;
    final BigInteger[] lower, upper;
    final int[] columns, ranks;
    // Original capacity row ids before candidate-only aggregation.
    final int[] capacityRows;
    final int demandRow;
    final long[][] matrix;
    final long[] rhs, profit;
    // Null means literal Boolean columns. Other boxes use x = lower + span * z
    // for the LP only. The candidate generator moves by integral units of x.
    final long[] span;
    // Free-column order. A reversed entry decodes as upper - integer amount.
    final boolean[] reversed;
    final long target;
    private final PlanningBudget budget;
    private long memory;

    // This summary belongs only to the packing candidate. Neither the full
    // rows nor the columns used for final validation and cuts are replaced.
    private final Bundles bundles;

    private record Bundles(int[] axis, long[] divisor) {
        // A near pair can disagree by about one mean item even if every
        // term changes. This only proposes groups, never proves dominance.
        private static boolean near(long[] a, long b, long[] c, long d, PlanningBudget budget) {
            int n = a.length;
            budget.wordOperations(3, 2);
            if (Math.abs(b - d) * n > b + d) return false;
            long room = (b + d) / ((long) n * n);
            int j = 0;
            while (j < n && Math.abs(a[j] - c[j]) <= room) j++;
            budget.wordOperations(j + 1, 2 * j + 2);
            return j == n;
        }

        private static long primitive(long[] sum, long[] span, PlanningBudget budget) {
            // GCD in integer units of the original variables, even when
            // the LP stores a whole interval in one normalized column.
            long gcd = 0;
            int divisions = 0;
            for (int j = 0; j < sum.length; j++) {
                long a = span == null ? sum[j] : sum[j] / span[j];
                while (a != 0) {
                    long next = gcd % a;
                    gcd = a;
                    a = next;
                    divisions++;
                }
            }
            budget.wordOperations(divisions + (span == null ? 0 : sum.length), sum.length);
            return gcd;
        }

        private static long joint(List<long[]> rows, List<Long> bounds, long[] span,
                                  long mask, long[] sum, PlanningBudget budget) {
            // At most 32 nonnegative rows, each with L1 norm below 2^50.
            long rhs = 0;
            int n = sum.length, count = Long.bitCount(mask);
            Arrays.fill(sum, 0);
            budget.wordOperations(1, n + 2 * count);
            for (long left = mask; left != 0; left &= left - 1) {
                int k = Long.numberOfTrailingZeros(left);
                long[] part = rows.get(k);
                rhs += bounds.get(k);
                for (int j = 0; j < n; j++) sum[j] += part[j];
                budget.wordOperations(n + 1, 2 * n);
            }
            long gcd = primitive(sum, span, budget);
            if (gcd == 0 || gcd % count != 0) return 0;
            // Every integer solution obeys (sum rows)/gcd <= floor(rhs/gcd).
            // Multiplying this back by gcd/count and adding all positive
            // deviations bounds the original row throughout the box.
            long normalized = rhs / gcd;
            long base = (gcd / count) * normalized;
            for (long left = mask; left != 0; left &= left - 1) {
                int k = Long.numberOfTrailingZeros(left);
                long[] part = rows.get(k);
                long upper = base, bound = bounds.get(k);
                for (int j = 0; j < n; j++) upper += Math.max(0, part[j] - sum[j] / count);
                budget.wordOperations(3 * n, 2 * n);
                // Nonpositive excess gives exact equivalence. Otherwise
                // rounding the excess up in primitive units may cost at
                // most one mean item, and only in this candidate view.
                if (upper - bound > (gcd / count) * (normalized / n)) return 0;
            }
            int first = Long.numberOfTrailingZeros(mask);
            long[] target = rows.get(first);
            for (int j = 0; j < n; j++) target[j] = sum[j] / gcd;
            budget.wordOperations(n, 2 * n);
            bounds.set(first, normalized);
            return gcd;
        }

        static Bundles collect(List<long[]> rows, List<Long> bounds, long[] span, PlanningBudget budget) {
            int m = rows.size(), n = rows.get(0).length, next = 0;
            int[] axis = new int[m];
            long[] divisor = new long[m], sum = new long[n];
            long taken = 0, tried = 0;
            budget.wordOperations(m, 4 * m);
            for (int i = 0; i < m; i++) {
                long bit = 1L << i, group = bit;
                if ((taken & bit) != 0) continue;
                if ((tried & bit) == 0)
                    for (int k = i + 1; k < m; k++)
                        if ((tried & 1L << k) == 0 && near(rows.get(i), bounds.get(i), rows.get(k), bounds.get(k), budget))
                            group |= 1L << k;
                tried |= group; // each row pays for at most one collective check
                long scale = group == bit ? 0 : joint(rows, bounds, span, group, sum, budget);
                if (scale == 0) group = bit;
                taken |= group;
                for (long left = group; left != 0; left &= left - 1) axis[Long.numberOfTrailingZeros(left)] = next;
                rows.set(next, rows.get(i));
                bounds.set(next, bounds.get(i));
                divisor[next++] = Math.max(1, scale);
            }
            if (next == m) return null;
            rows.subList(next, m).clear();
            bounds.subList(next, m).clear();
            return new Bundles(axis, divisor);
        }
    }

    static CountPackingStructure create(CountModelViews.View view, CountModelViews.Domains domains,
                                   PlanningBudget budget) {
        return new CountPackingAdmission().resolve(view, domains, budget);
    }

    static boolean supports(CountModelViews.View view) {
        return fitsRows(view) && (supportsSize(view.lower().length) || supportsProjection(view));
    }

    static CountPackingStructure compile(CountModelViews.View view, CountModelViews.Domains domains,
                                         PlanningBudget budget, CountPackingAdmission admission) {
        int n = domains.size();
        if (n != view.lower().length) return null;
        // A row violated by the declared zero corner cannot be box-redundant.
        // Besides capacity rows there is one demand and, at most, a separate
        // gross demand implied by the net one. A tightened box may differ.
        if (domains.declaredLower(view) && view.shape().zeroCornerViolations() > MAX_CAPACITIES + 2) return null;
        // The view owns its sparse rows. Keep references, cloned bounds
        // and column maps here. Charge each retained dense row separately,
        // including sparse inputs with only one coefficient per row.
        long bytes = 1024L + 40L * n + 8L * view.rows().size();
        long scratch = 4096L + 96L * n;
        if (!admission.reserve(budget, bytes + scratch, 0)) return null;
        try {
            // This pair of private copies becomes the retained box on success.
            var low = domains.lower(); var high = domains.upper();
            if (high.length != n) return null;
            var ids = new ArrayList<Integer>();
            boolean shifted = false;
            long wide = 0, maxWords = 1;
            for (int i = 0; i < n; i++) {
                budget.check();
                if (low[i] == null || high[i] == null || low[i].signum() < 0 ||
                        low[i].compareTo(high[i]) > 0) return null;
                long limbs = words(high[i].bitLength());
                maxWords = Math.max(maxWords, limbs);
                if (!low[i].equals(high[i])) {
                    wide += 8 * (limbs - 1);
                    shifted |= high[i].compareTo(BigInteger.ONE) > 0;
                    if (ids.size() == MAX_COLUMNS) return null;
                    ids.add(i);
                }
            }
            if (ids.size() < 2) return null;
            // Lifted values may have a large common origin. Reserve only
            // the additional limbs of active coordinates and one row sum.
            long offsetBytes = wide + 48L * (maxWords - 1);
            if (offsetBytes != 0) {
                if (!admission.reserve(budget, offsetBytes, bytes + scratch)) return null;
                bytes += offsetBytes;
            }
            long[] span = shifted ? new long[ids.size()] : null;
            // Prefer the exact engines for boxes small enough to
            // enumerate in a single population epoch. Division avoids
            // overflow and keeps admission independent of the time slice.
            long epoch = CountPackingPopulation.EPOCH;
            if (shifted) for (int j = 0; j < ids.size(); j++) {
                int i = ids.get(j);
                budget.wordOperations(words(high[i].bitLength()), 0);
                var width = high[i].subtract(low[i]);
                if (width.bitLength() > 50) return null;
                span[j] = width.longValueExact();
                epoch /= 1 + span[j];
            }
            if (shifted && epoch != 0) return null;
            int[] map = new int[n]; Arrays.fill(map, -1);
            for (int i = 0; i < ids.size(); i++) map[ids.get(i)] = i;
            var packed = new ArrayList<long[]>();
            var bounds = new ArrayList<Long>();
            var sources = new ArrayList<Integer>();
            Directions directions = null;
            long pending = 0, reconsider = 0;
            boolean mixed = false;
            int grossRow = -1;
            long[] gross = null;
            long threshold = 0, support = 0;
            long rowBytes = 48L + 8L * ids.size();
            long[] vector = null;
            for (int rowId = 0; rowId < view.rows().size(); rowId++) {
                var row = view.rows().get(rowId);
                var bound = row.upper();
                if (words(bound.bitLength()) > maxWords) {
                    long extra = 48L * (words(bound.bitLength()) - maxWords);
                    if (!admission.reserve(budget, extra, bytes + scratch)) return null;
                    scratch += extra;
                    maxWords = words(bound.bitLength());
                }
                if (vector == null) vector = new long[ids.size()];
                else Arrays.fill(vector, 0);
                // At most 512 signed terms, each smaller than 2^50.
                long min = 0, max = 0, negative = 0;
                int folded = 0;
                for (var term : row.terms().entrySet()) {
                    budget.check();
                    int id = term.getKey(), column = map[id];
                    var a = term.getValue();
                    if (a.abs().bitLength() > 45) return null;
                    if (low[id].signum() != 0) {
                        budget.wordOperations(words(Math.max(bound.bitLength(), low[id].bitLength())), 0);
                        bound = bound.subtract(a.multiply(low[id]));
                    }
                    if (column < 0) continue;
                    if (span != null) {
                        budget.operation(PlanningBudget.Operation.INTEGER, a.bitLength());
                        a = a.multiply(BigInteger.valueOf(span[column]));
                        if (a.abs().bitLength() > 50) return null;
                    }
                    long coefficient = vector[column] = a.longValueExact();
                    if (coefficient > 0) max += coefficient;
                    else if (coefficient < 0) {
                        min += coefficient;
                        negative |= 1L << column;
                        folded++;
                    }
                }
                if (folded > 0) budget.wordOperations(2 * folded, 0);
                if (bound.compareTo(BigInteger.valueOf(max)) >= 0) continue;
                if (max - min >= 1L << 50 || bound.compareTo(BigInteger.valueOf(min)) < 0) return null;
                if (max == 0 && gross != null) {
                    long other = -bound.longValueExact();
                    // Domination requires support containment. Folding column
                    // numbers modulo 64 can hide a mismatch, never invent one.
                    budget.wordOperations(2, 0);
                    int direction = (support & ~negative) != 0 && (negative & ~support) != 0 ?
                            0 : compareDemand(gross, threshold, vector, other, budget);
                    if (direction < 0) continue;
                    if (direction > 0) {
                        budget.wordOperations(gross.length, gross.length);
                        for (int i = 0; i < gross.length; i++) gross[i] = -vector[i];
                        grossRow = rowId;
                        // Previously incomparable rows only need comparing
                        // again if the winning demand has changed since then.
                        reconsider = pending;
                        support = negative;
                        threshold = other;
                        continue;
                    }
                    // Two incomparable requirements may both follow from
                    // a later demand. Retain the undecided rows until the
                    // best candidate is known before orienting this suffix.
                    pending |= 1L << packed.size();
                }
                if (!admission.reserve(budget, rowBytes, bytes + scratch)) return null;
                bytes += rowBytes;
                // A forced-production view can contain a gross demand in
                // addition to the net production constraint. Keep it aside
                // until all signs are known, regardless of row order.
                if (max == 0 && gross == null) {
                    support = negative;
                    gross = vector;
                    budget.wordOperations(gross.length, gross.length);
                    for (int i = 0; i < gross.length; i++) gross[i] = -gross[i];
                    grossRow = rowId;
                    threshold = -bound.longValueExact();
                    vector = null;
                    continue;
                }
                if (packed.size() == MAX_CAPACITIES + 1) return null;
                if (directions == null && min < 0) {
                    long extra = 768L + 24L * ids.size();
                    if (!admission.reserve(budget, extra, bytes + scratch)) return null;
                    scratch += extra;
                    directions = new Directions(ids.size(), map);
                    for (int r = 0; r < packed.size(); r++)
                        if (!directions.add(r, packed.get(r), view.rows().get(sources.get(r)), bounds, budget)) return null;
                }
                bounds.add(bound.longValueExact());
                mixed |= min < 0 && max > 0;
                if (pending == 0 && directions != null && !directions.add(packed.size(), vector, row, bounds, budget)) return null;
                sources.add(rowId);
                packed.add(vector);
                vector = null;
            }
            if (pending != 0) {
                int first = Long.numberOfTrailingZeros(pending);
                // The already oriented prefix cannot contain pending rows.
                // Walk backwards so removal preserves every earlier index.
                while (pending != 0) {
                    int k = Long.SIZE - 1 - Long.numberOfLeadingZeros(pending);
                    pending ^= 1L << k;
                    if ((reconsider & 1L << k) != 0 &&
                            compareDemand(gross, threshold, packed.get(k), -bounds.get(k), budget) < 0) {
                        budget.wordOperations(0, 3 * (packed.size() - k));
                        packed.remove(k);
                        bounds.remove(k);
                        sources.remove(k);
                        bytes -= rowBytes;
                        scratch += rowBytes;
                    } else mixed = true;
                }
                if (!mixed) directions = null;
                else for (int r = first; r < packed.size(); r++)
                    if (!directions.add(r, packed.get(r), view.rows().get(sources.get(r)), bounds, budget)) return null;
            }
            boolean[] reversed = null;
            if (directions != null) {
                int declared = -1;
                if (gross != null && !directions.implies(packed, gross, threshold, budget)) {
                    if (packed.size() == MAX_CAPACITIES + 1) return null;
                    budget.wordOperations(gross.length, gross.length);
                    for (int i = 0; i < gross.length; i++) gross[i] = -gross[i];
                    bounds.add(-threshold);
                    if (!directions.add(packed.size(), gross, view.rows().get(grossRow), bounds, budget)) return null;
                    sources.add(grossRow);
                    declared = packed.size();
                    packed.add(gross);
                }
                int demand = directions.demand(declared, budget);
                if (demand < 0) return null;
                reversed = directions.reversed(demand, budget);
                gross = packed.remove(demand);
                grossRow = sources.remove(demand);
                threshold = directions.target[demand];
                bounds.remove(demand);
                // Complemented coordinates, even Boolean ones, belong
                // only to the candidate path with an explicit inverse.
                if (span == null) {
                    span = new long[ids.size()];
                    Arrays.fill(span, 1);
                    for (int j = 0; j < span.length; j++) epoch /= 2;
                    if (epoch != 0) return null;
                }
            }
            if (gross == null || packed.isEmpty() || packed.size() > MAX_CAPACITIES) return null;
            Bundles bundles = null;
            int m = packed.size(), free = ids.size();
            long retained = 160L + 16L * m;
            // One comparison per row pair, then at most one integer
            // combination, normalization and box certificate per row.
            long quote = (long) m * (m - 1) / 2 * (free + 3) + (long) m * (6 * free + 2 * Long.SIZE);
            if (m > 1 && budget.remainingWork() >= quote &&
                    budget.tryReserveSpare(retained + 24L + 8L * free)) {
                scratch += retained + 24L + 8L * free;
                bundles = Bundles.collect(packed, bounds, span, budget);
                if (bundles != null) {
                    // The original sparse rows and their identifiers stay
                    // live. Release only discarded dense coefficient arrays.
                    long kept = retained - (m - packed.size()) * 8L * free;
                    bytes += kept;
                    scratch -= kept;
                    budget.note("count_packing_bundle", "rows=" + m + "->" + packed.size());
                }
            }
            var result = new CountPackingStructure(view.rows(), low, high,
                    ids.stream().mapToInt(Integer::intValue).toArray(), packed.toArray(long[][]::new),
                    bounds.stream().mapToLong(Long::longValue).toArray(), gross, threshold,
                    sources.stream().mapToInt(Integer::intValue).toArray(), grossRow, span, reversed, budget, bytes, view.shape().terms(), bundles);
            bytes = 0;
            return result;
        } finally { budget.release(bytes + scratch); }
    }

    // For y >= 0, p*y >= t implies q*y >= u if every p_j/t <= q_j/u.
    // Keep the harder requirement in either order. Both thresholds are
    // positive after fixed substitutions. Each cross product fits 100 bits.
    private static int compareDemand(long[] p, long t, long[] negative, long u, PlanningBudget budget) {
        int direction = 0;
        for (int j = 0; j < p.length; j++) {
            long a = p[j], c = -negative[j];
            int cmp = Long.compare(Math.multiplyHigh(a, u), Math.multiplyHigh(c, t));
            if (cmp == 0) cmp = Long.compareUnsigned(a * u, c * t);
            if (cmp == 0) continue;
            if (direction != 0 && cmp != direction) {
                budget.wordOperations(6 * (j + 1), 2 * (j + 1));
                return 0;
            }
            direction = cmp;
        }
        budget.wordOperations(6 * p.length, 2 * p.length);
        return direction == 0 ? -1 : direction;
    }

    private static int words(int bits) {
        return (int) Math.max(1, (bits + 63L) / 64);
    }

    /** At most 32 resources plus one demand. For each column, the demand
     * must be a singleton sign on mixed incidences and cannot be one of
     * multiple incidences of the same sign. No sign pattern is enumerated. */
    private static final class Directions {
        final long[] positive, negative, target = new long[MAX_CAPACITIES + 1];
        long possible = -1L;
        int source = -1;
        long sourceBound;

        private final int[] columns;

        Directions(int n, int[] columns) {
            positive = new long[n];
            negative = new long[n];
            this.columns = columns;
        }

        boolean add(int r, long[] row, ExactLinearProgram.Constraint sourceRow,
                    List<Long> bounds, PlanningBudget budget) {
            long mask = 1L << r, min = 0, max = 0;
            // Shifting, scaling and complementing cannot introduce new
            // columns. A dense scan can still be cheaper after fixing many.
            int count = Math.min(row.length, sourceRow.terms().size());
            var sparse = count < row.length ? sourceRow.terms().keySet().iterator() : null;
            budget.wordOperations(3 * count, sparse == null ? count : 2 * count);
            for (int entry = 0; entry < count; entry++) {
                int i = sparse == null ? entry : columns[sparse.next()];
                if (i < 0) continue;
                long a = row[i];
                if (a == 0) continue;
                if (a < 0) { min += a; row[i] = -a; negative[i] |= mask; }
                else { max += a; positive[i] |= mask; }
                long p = positive[i], n = negative[i];
                if (p != 0 && n != 0) possible &= singleton(p) | singleton(n);
                else if (singleton(p | n) == 0) possible &= ~(p | n);
                if (possible == 0) return false;
            }
            long rhs = bounds.get(r);
            if (rhs < min || rhs >= max) return false;
            if (max > 0 && rhs < sourceBound) {
                source = r;
                sourceBound = rhs;
            }
            // The absolute row sum fits in 50 bits by the caller's check.
            bounds.set(r, rhs - min);
            target[r] = max - rhs;
            return true;
        }

        private static long singleton(long x) { return (x & (x - 1)) == 0 ? x : 0; }

        /** Try just one signed source a*z <= b on 0 <= z <= 1.
         * For -p*z <= -t require b + sum(max(-p-a,0)) <= -t.
         * This includes a net production target covering its gross output.
         * All source rows remain in accepts() and in the proof coordinates. */
        boolean implies(List<long[]> rows, long[] p, long t, PlanningBudget budget) {
            if (source < 0 || sourceBound > -t) return false;
            long room = -t - sourceBound, bit = 1L << source;
            long[] magnitude = rows.get(source);
            budget.wordOperations(2 * p.length, p.length);
            for (int i = 0; i < p.length; i++) {
                if ((negative[i] & bit) != 0 && magnitude[i] > p[i]) {
                    room -= magnitude[i] - p[i];
                    if (room < 0) return false;
                }
            }
            return true;
        }

        int demand(int declared, PlanningBudget budget) {
            // Prefer a negative capacity / positive demand incidence.
            long inverted = 0;
            budget.wordOperations(positive.length, positive.length);
            for (int i = 0; i < positive.length; i++)
                if (negative[i] != 0) inverted |= positive[i];
            long valid = possible & inverted;
            // A column supplying only capacities has zero profit. It still
            // admits a complement with an explicitly declared pure demand.
            if (valid == 0 && declared >= 0) valid = possible & (1L << declared);
            return valid == 0 ? -1 : Long.numberOfTrailingZeros(valid);
        }

        boolean[] reversed(int d, PlanningBudget budget) {
            var reverse = new boolean[positive.length];
            long bit = 1L << d;
            budget.wordOperations(2 * reverse.length, reverse.length);
            for (int j = 0; j < reverse.length; j++)
                reverse[j] = (positive[j] & bit) != 0 || (negative[j] & ~bit) != 0;
            return reverse;
        }
    }

    private CountPackingStructure(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                                  int[] columns, long[][] matrix, long[] rhs, long[] profit, long target,
                                  int[] capacityRows, int demandRow, long[] span, boolean[] reversed,
                                  PlanningBudget budget, long bytes, long entries, Bundles bundles) {
        this.bundles = bundles;
        this.entries = entries;
        this.rows = List.copyOf(rows); this.lower = lower; this.upper = upper;
        this.columns = columns; this.matrix = matrix; this.rhs = rhs; this.profit = profit; this.target = target;
        this.span = span;
        this.reversed = reversed;
        this.capacityRows = capacityRows; this.demandRow = demandRow;
        this.budget = budget; memory = bytes;
        ranks = rankColumns();
    }

    private static boolean fitsRows(CountModelViews.View view) {
        return view.rows().size() <= 2048 && view.shape().terms() <= 32768;
    }

    // Keep the raw indexing limits. The dense packing matrix contains
    // only free columns. Recheck its actual width while constructing it.
    static boolean supportsProjection(CountModelViews.View view) {
        int n = view.lower().length, free = view.shape().unfixed();
        return n > MAX_COLUMNS && free >= 2 && free <= MAX_COLUMNS && fitsRows(view) &&
                CountModelViews.representable(n, view.rows().size(), view.shape().terms());
    }

    static boolean supportsSize(int choices) {
        return choices >= 64 && choices <= MAX_COLUMNS;
    }

    static long priceWeight(double price) {
        return price > 0 && Double.isFinite(price) && price * 65536 <= 1e12 ? Math.round(price * 65536) : 0;
    }

    /** Prices choose nonnegative integer multipliers, never the validity of the
     * result. Reconstruct from unshifted original rows so fixed coordinates and
     * declared domains cannot become hidden premises of a shared explanation. */
    CountLpLearning.Cut explain(double[] prices) {
        if (prices.length != matrix.length) throw new IllegalArgumentException("Capacity price count");
        var parents = new TreeMap<Integer, BigInteger>();
        parents.put(demandRow, BigInteger.valueOf(65536));
        if (bundles != null) budget.wordOperations(capacityRows.length, 2 * capacityRows.length);
        for (int r = 0; r < capacityRows.length; r++) {
            int source = bundles == null ? r : bundles.axis[r];
            long weight = priceWeight(bundles == null ? prices[source] : prices[source] / bundles.divisor[source]);
            if (weight != 0) parents.put(capacityRows[r], BigInteger.valueOf(weight));
        }
        var terms = new TreeMap<Integer, BigInteger>(); var bound = BigInteger.ZERO;
        for (var parent : parents.entrySet()) {
            var row = rows.get(parent.getKey()); var weight = parent.getValue();
            budget.check(); bound = bound.add(row.upper().multiply(weight));
            for (var term : row.terms().entrySet()) {
                budget.operation(PlanningBudget.Operation.INTEGER, Math.max(term.getValue().bitLength(), weight.bitLength()));
                terms.merge(term.getKey(), term.getValue().multiply(weight), BigInteger::add);
            }
        }
        terms.values().removeIf(value -> value.signum() == 0);
        var gcd = BigInteger.ZERO;
        for (var a : terms.values()) { budget.check(); gcd = gcd.gcd(a); }
        var divisor = gcd.signum() == 0 ? BigInteger.ONE : gcd;
        terms.replaceAll((id, a) -> { budget.check(); return a.divide(divisor); });
        var qr = bound.divideAndRemainder(divisor);
        var upper = qr[1].signum() < 0 ? qr[0].subtract(BigInteger.ONE) : qr[0];
        return new CountLpLearning.Cut(new ExactLinearProgram.Constraint(terms, upper), parents, divisor);
    }

    /** Recompute against unscaled exact rows and the full original box,
     * including constants omitted from the LP and from the chromosome. */
    boolean accepts(BigInteger[] candidate) {
        if (candidate.length != lower.length) return false;
        for (int i = 0; i < candidate.length; i++) {
            budget.check();
            if (candidate[i].compareTo(lower[i]) < 0 || candidate[i].compareTo(upper[i]) > 0) return false;
        }
        for (var row : rows) {
            var sum = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                var x = candidate[term.getKey()];
                budget.wordOperations(words(Math.max(sum.bitLength(), x.bitLength())), 0);
                sum = sum.add(term.getValue().multiply(x));
            }
            if (sum.compareTo(row.upper()) > 0) return false;
        }
        return true;
    }

    private int[] rankColumns() {
        int n = columns.length, m = matrix.length;
        // Store the order of the rows, not a second copy of the
        // (capacity, coefficient) pairs for every column.
        var signatures = new byte[n][m];
        for (int i = 0; i < n; i++) {
            final int column = i;
            var order = new Integer[m]; for (int r = 0; r < m; r++) order[r] = r;
            Arrays.sort(order, (a, b) -> {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                int compared = Long.compare(rhs[a], rhs[b]);
                return compared != 0 ? compared : Long.compare(matrix[a][column], matrix[b][column]);
            });
            budget.wordOperations(0, m);
            for (int r = 0; r < m; r++) signatures[i][r] = order[r].byteValue();
        }
        var order = new Integer[n]; for (int i = 0; i < n; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            int compared = Long.compare(profit[b], profit[a]);
            if (compared != 0) return compared;
            for (int j = 0; j < m; j++) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                int l = signatures[a][j], r = signatures[b][j];
                compared = Long.compare(rhs[l], rhs[r]);
                if (compared != 0) return compared;
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                compared = Long.compare(matrix[l][a], matrix[r][b]);
                if (compared != 0) return compared;
            }
            return 0;
        });
        var ranks = new int[n]; for (int i = 0; i < n; i++) ranks[order[i]] = i;
        return ranks;
    }

    @Override public void close() { budget.release(memory); memory = 0; }
}
