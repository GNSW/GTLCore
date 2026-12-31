// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Immutable analysis of one declared compiler view. Prices only propose exact row combinations.
 * Original rows remain authoritative. A capacity summary can only guide candidates. */
final class CountPackingStructure implements AutoCloseable {
    // The propagation and exchange kernels encode one bit per active
    // row, including the demand. Cuts and distance rows are optional.
    private static final int MAX_CAPACITIES = Long.SIZE - 1;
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
            // Caller checked the exact right-hand side interval.
            budget.wordOperations(2, 0);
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
            // Fewer than 64 rows with L1 norm below 2^50 sum to less than 2^56.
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
            long excess = Long.MIN_VALUE;
            for (long left = mask; left != 0; left &= left - 1) {
                int k = Long.numberOfTrailingZeros(left);
                long[] part = rows.get(k);
                long deviation = 0, bound = bounds.get(k);
                // Let C = sum/gcd in primitive units. If this capacity
                // dominates k*C, nonnegativity gives C*x <= floor(b/k).
                // C*x is integral even for shifted boxes: primitive()
                // divides coefficients of x, before multiplication by span.
                long kappa = Long.MAX_VALUE;
                for (int j = 0; j < n; j++) {
                    deviation += Math.max(0, part[j] - sum[j] / count);
                    if (sum[j] != 0) kappa = Math.min(kappa, part[j] / (sum[j] / gcd));
                }
                if (kappa > 0) normalized = Math.min(normalized, bound / kappa);
                budget.wordOperations(6 * n, 2 * n);
                // Nonpositive excess gives exact equivalence. Otherwise
                // rounding the excess up in primitive units may cost at
                // most one mean item, and only in this candidate view.
                excess = Math.max(excess, deviation - bound);
            }
            long scale = gcd / count;
            if (scale * normalized + excess > scale * (normalized / n)) return 0;
            int first = Long.numberOfTrailingZeros(mask);
            long[] target = rows.get(first);
            for (int j = 0; j < n; j++) target[j] = sum[j] / gcd;
            budget.wordOperations(n, 2 * n);
            bounds.set(first, normalized);
            return gcd;
        }

        static final class Scan {
            private final int[] axis;
            private final long[] divisor, sum;
            private long taken, tried;
            private int cursor, next;

            Scan(int rows, int columns, PlanningBudget budget) {
                axis = new int[rows];
                divisor = new long[rows];
                sum = new long[columns];
                budget.wordOperations(rows, 4 * rows);
            }

            boolean step(List<long[]> rows, List<Long> bounds, long[] span, PlanningBudget budget) {
                if (cursor == rows.size()) return true;
                int i = cursor++, m = rows.size();
                long bit = 1L << i, group = bit;
                if ((taken & bit) != 0) return false;
                if ((tried & bit) == 0 && i + 1 < m) {
                    // |b-d| <= (b+d)/n iff d lies in this integer interval.
                    // Its largest admissible d bounds all coordinate radii.
                    // Screen with one column before comparing whole vectors.
                    int n = sum.length;
                    long b = bounds.get(i), lo = b - 2 * b / (n + 1L), hi = b + 2 * b / (n - 1L);
                    long room = (b + hi) / ((long) n * n);
                    long low = rows.get(i)[0] - room, high = rows.get(i)[0] + room;
                    budget.wordOperations(10, 5 * (m - i - 1));
                    for (int k = i + 1; k < m; k++) {
                        if ((tried & 1L << k) != 0) continue;
                        long d = bounds.get(k);
                        if (d < lo || d > hi || rows.get(k)[0] < low || rows.get(k)[0] > high) continue;
                        if (near(rows.get(i), b, rows.get(k), d, budget)) group |= 1L << k;
                    }
                }
                tried |= group; // each row pays for at most one collective check
                long scale = group == bit ? 0 : joint(rows, bounds, span, group, sum, budget);
                if (scale == 0) group = bit;
                taken |= group;
                for (long left = group; left != 0; left &= left - 1) axis[Long.numberOfTrailingZeros(left)] = next;
                rows.set(next, rows.get(i));
                bounds.set(next, bounds.get(i));
                divisor[next++] = Math.max(1, scale);
                return false;
            }

            Bundles finish(List<long[]> rows, List<Long> bounds) {
                if (next == rows.size()) return null;
                rows.subList(next, rows.size()).clear();
                bounds.subList(next, bounds.size()).clear();
                return new Bundles(axis, divisor);
            }
        }
    }

    /** The sparse capture is immutable. Temporary projection memory and
     * its cursor belong to the same offer until publication or refusal. */
    static final class Builder implements AutoCloseable {
        private final CountModelViews.View view;
        private final CountModelViews.Domains domains;
        private final PlanningBudget budget;
        private final CountPackingAdmission admission;
        private final ArrayList<Integer> ids = new ArrayList<>(), sources = new ArrayList<>();
        private final ArrayList<long[]> packed = new ArrayList<>();
        private final ArrayList<Long> bounds = new ArrayList<>();
        private BigInteger[] low, high;
        private int[] map;
        private long[] span, vector, gross;
        private Set<Integer> previous;
        private int cursor, grossRow = -1;
        private long maxWords = 1, wide, rowBytes, bytes, scratch;
        private long pending, reconsider, threshold, support;
        private boolean shifted, mixed;
        private long[] occupancy;
        private int earlier, later = 1;
        private boolean comparing;
        private Directions directions;
        private boolean oriented;
        private boolean[] reversed;
        private Bundles.Scan scan;

        Builder(CountModelViews.View view, CountModelViews.Domains domains,
                PlanningBudget budget, CountPackingAdmission admission) {
            this.view = view;
            this.domains = domains;
            this.budget = budget;
            this.admission = admission;
        }

        // Yield between coordinates and between rows. No row is published
        // until its offsets and the cost/benefit orientation are complete.
        boolean step() {
            if (low == null && !open()) return true;
            do {
                if (map == null && cursor < low.length) {
                    int i = cursor++;
                    budget.check();
                    if (low[i] == null || high[i] == null || low[i].signum() < 0 ||
                            low[i].compareTo(high[i]) > 0) return true;
                    long limbs = words(high[i].bitLength());
                    maxWords = Math.max(maxWords, limbs);
                    if (!low[i].equals(high[i])) {
                        wide += 8 * (limbs - 1);
                        shifted |= high[i].compareTo(BigInteger.ONE) > 0;
                        ids.add(i);
                    }
                } else if (map == null) {
                    if (!coordinates()) return true;
                    cursor = 0;
                } else if (directions == null && (comparing || packed.size() == Long.SIZE)) {
                    // Check one pair per resumable visit at mask pressure.
                    if (!compact()) return true;
                } else if (cursor < view.rows().size()) {
                    if (!collect(cursor++)) return true;
                } else if (!oriented) {
                    if (!orient()) return true;
                    oriented = true;
                } else if (scan == null || scan.step(packed, bounds, span, budget)) {
                    admission.publish(finish());
                    return true;
                }
            } while (!budget.yieldRequested());
            return false;
        }

        private boolean open() {
            int n = domains.size();
            if (n != view.lower().length || n < 2) return false;
            long owned = 1024L + 40L * n + 8L * view.rows().size();
            long temporary = 4096L + 128L * n;
            if (!admission.reserve(budget, owned + temporary, 0)) return false;
            bytes = owned;
            scratch = temporary;
            if (view.rows().size() >= Long.SIZE) occupancy = new long[Long.SIZE];
            low = domains.lower();
            high = domains.upper();
            return high.length == n;
        }

        private boolean coordinates() {
            if (ids.size() < 2) return false;
            // Lifted values may have a large common origin. Reserve only
            // the additional limbs of active coordinates and one row sum.
            long offsetBytes = wide + 48L * (maxWords - 1);
            if (offsetBytes != 0) {
                if (!admission.reserve(budget, offsetBytes, bytes + scratch)) return false;
                bytes += offsetBytes;
            }
            span = shifted ? new long[ids.size()] : null;
            if (shifted) for (int j = 0; j < ids.size(); j++) {
                int i = ids.get(j);
                budget.wordOperations(words(high[i].bitLength()), 0);
                var width = high[i].subtract(low[i]);
                if (width.bitLength() > 50) return false;
                span[j] = width.longValueExact();
            }
            map = new int[low.length]; Arrays.fill(map, -1);
            for (int i = 0; i < ids.size(); i++) map[ids.get(i)] = i;
            rowBytes = 48L + 8L * ids.size();
            return true;
        }

        private boolean collect(int rowId) {
            var row = view.rows().get(rowId);
            var bound = row.upper();
            if (words(bound.bitLength()) > maxWords) {
                long extra = 48L * (words(bound.bitLength()) - maxWords);
                if (!admission.reserve(budget, extra, bytes + scratch)) return false;
                scratch += extra;
                maxWords = words(bound.bitLength());
            }
            // Long lists of sparse box bounds often simplify away. Reuse
            // their scratch row by clearing just the preceding incidence.
            if (vector == null) vector = new long[ids.size()];
            else if (previous.size() < vector.length) {
                budget.wordOperations(0, previous.size());
                for (int id : previous) if (map[id] >= 0) vector[map[id]] = 0;
            } else {
                budget.wordOperations(0, vector.length);
                Arrays.fill(vector, 0);
            }
            previous = row.terms().keySet();
            // Check the accumulated row range before any long addition can overflow.
            long min = 0, max = 0, negative = 0, positive = 0;
            int folded = 0;
            for (var term : row.terms().entrySet()) {
                budget.check();
                int id = term.getKey(), column = map[id];
                var a = term.getValue();
                if (low[id].signum() != 0) {
                    budget.wordOperations(words(Math.max(bound.bitLength(), low[id].bitLength())), 0);
                    bound = bound.subtract(a.multiply(low[id]));
                }
                if (column < 0) continue;
                if (span != null) {
                    budget.operation(PlanningBudget.Operation.INTEGER, a.bitLength());
                    a = a.multiply(BigInteger.valueOf(span[column]));
                }
                if (a.abs().bitLength() > 50) return false;
                long coefficient = vector[column] = a.longValueExact();
                if (coefficient > 0) { max += coefficient; positive |= 1L << column; }
                else if (coefficient < 0) {
                    min += coefficient;
                    negative |= 1L << column;
                    folded++;
                }
                if (max - min >= 1L << 50) return false;
            }
            if (folded > 0) budget.wordOperations(2 * folded, 0);
            if (bound.compareTo(BigInteger.valueOf(max)) >= 0) return true;
            if (bound.compareTo(BigInteger.valueOf(min)) < 0) return false;
            if (max == 0 && gross != null) {
                long other = -bound.longValueExact();
                // Domination requires support containment. Folding column
                // numbers modulo 64 can hide a mismatch, never invent one.
                budget.wordOperations(2, 0);
                int direction = (support & ~negative) != 0 && (negative & ~support) != 0 ?
                        0 : compare(gross, threshold, vector, other, false, budget);
                if (direction < 0) return true;
                if (direction > 0) {
                    budget.wordOperations(gross.length, gross.length);
                    for (int i = 0; i < gross.length; i++) gross[i] = -vector[i];
                    grossRow = rowId;
                    // Previously incomparable rows only need comparing
                    // again if the winning demand has changed since then.
                    reconsider = pending;
                    support = negative;
                    threshold = other;
                    return true;
                }
                // Two incomparable requirements may both follow from
                // a later demand. Retain the undecided rows until the
                // best candidate is known before orienting this suffix.
                if (packed.size() == Long.SIZE) return false;
                pending |= 1L << packed.size();
            }
            if (!admission.reserve(budget, rowBytes, bytes + scratch)) return false;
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
                return true;
            }
            if (packed.size() == Long.SIZE) return false;
            if (occupancy != null) occupancy[packed.size()] = positive;
            if (directions == null && min < 0) {
                long extra = 768L + 24L * ids.size();
                if (!admission.reserve(budget, extra, bytes + scratch)) return false;
                scratch += extra;
                directions = new Directions(ids.size(), map);
                for (int r = 0; r < packed.size(); r++)
                    if (!directions.add(r, packed.get(r), view.rows().get(sources.get(r)), bounds, budget)) return false;
            }
            bounds.add(bound.longValueExact());
            mixed |= min < 0 && max > 0;
            if (pending == 0 && directions != null && !directions.add(packed.size(), vector, row, bounds, budget)) return false;
            sources.add(rowId);
            packed.add(vector);
            vector = null;
            return true;
        }

        // On a nonnegative box, p*x <= t implies q*x <= u whenever
        // p_j/t >= q_j/u on every coordinate. Drop only the implied row
        // from the proposal. Keep the exact surviving source (including
        // its scale) for price explanations and replay every original row.
        private boolean compact() {
            if (later == packed.size()) {
                comparing = false;
                return later < Long.SIZE;
            }
            comparing = true;
            budget.wordOperations(2, 2);
            long left = occupancy[earlier], right = occupancy[later];
            int order = (left & ~right) != 0 && (right & ~left) != 0 ? 0 :
                    compare(packed.get(earlier), bounds.get(earlier),
                            packed.get(later), bounds.get(later), true, budget);
            if (order != 0) {
                int remove = order < 0 ? later : earlier;
                packed.remove(remove); bounds.remove(remove); sources.remove(remove);
                int tail = packed.size() - remove;
                budget.wordOperations(0, 4 * tail);
                System.arraycopy(occupancy, remove + 1, occupancy, remove, tail);
                budget.release(rowBytes);
                bytes -= rowBytes;
                if (remove == later) earlier = 0;
                else later--;
            } else earlier++;
            if (earlier == later) { earlier = 0; later++; }
            return true;
        }

        private boolean orient() {
            if (pending != 0) {
                int first = Long.numberOfTrailingZeros(pending);
                // The already oriented prefix cannot contain pending rows.
                // Walk backwards so removal preserves every earlier index.
                while (pending != 0) {
                    int k = Long.SIZE - 1 - Long.numberOfLeadingZeros(pending);
                    pending ^= 1L << k;
                    if ((reconsider & 1L << k) != 0 &&
                            compare(gross, threshold, packed.get(k), -bounds.get(k), false, budget) < 0) {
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
                    if (!directions.add(r, packed.get(r), view.rows().get(sources.get(r)), bounds, budget)) return false;
            }
            if (directions != null) {
                int declared = -1;
                if (gross != null && !directions.implies(packed, gross, threshold, budget)) {
                    if (packed.size() == MAX_CAPACITIES + 1) return false;
                    budget.wordOperations(gross.length, gross.length);
                    for (int i = 0; i < gross.length; i++) gross[i] = -gross[i];
                    bounds.add(-threshold);
                    if (!directions.add(packed.size(), gross, view.rows().get(grossRow), bounds, budget)) return false;
                    sources.add(grossRow);
                    declared = packed.size();
                    packed.add(gross);
                }
                int demand = directions.demand(declared, budget);
                if (demand < 0) return false;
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
                }
            }
            if (gross == null || packed.isEmpty() || packed.size() > MAX_CAPACITIES) return false;
            int m = packed.size(), free = ids.size();
            long temporary = bundleBytes(m) + 24L + 8L * free;
            if (m > 1 && budget.tryReserveSpare(temporary)) {
                scratch += temporary;
                scan = new Bundles.Scan(m, free, budget);
            }
            return true;
        }

        private static long bundleBytes(int rows) { return 160L + 16L * rows; }

        private CountPackingStructure finish() {
            int m = packed.size();
            Bundles bundles = scan == null ? null : scan.finish(packed, bounds);
            if (bundles != null) {
                // The original sparse rows and their identifiers stay
                // live. Release only discarded dense coefficient arrays.
                long kept = bundleBytes(m) - (m - packed.size()) * 8L * ids.size();
                bytes += kept;
                scratch -= kept;
                budget.note("count_packing_bundle", "rows=" + m + "->" + packed.size());
            }
            var result = new CountPackingStructure(view.rows(), low, high,
                    ids.stream().mapToInt(Integer::intValue).toArray(), packed.toArray(long[][]::new),
                    bounds.stream().mapToLong(Long::longValue).toArray(), gross, threshold,
                    sources.stream().mapToInt(Integer::intValue).toArray(), grossRow, span, reversed, budget, bytes, view.shape().terms(), bundles);
            bytes = 0;
            return result;
        }

        @Override public void close() {
            budget.release(bytes + scratch);
            bytes = scratch = 0;
        }
    }

    // Sign of the tighter row on nonnegative coordinates (negative keeps
    // p). Compare demands p*y >= t and -q*y >= u, or capacities p*y <= t
    // and q*y <= u. Each scaled product fits in 100 bits. At zero capacity
    // a positive coefficient forces its column to zero, independent of scale.
    private static int compare(long[] p, long t, long[] q, long u, boolean capacity, PlanningBudget budget) {
        int direction = 0;
        for (int j = 0; j < p.length; j++) {
            long a = p[j], c = capacity ? q[j] : -q[j];
            int cmp;
            if (t == 0 || u == 0)
                cmp = Integer.compare(a == 0 ? 0 : t == 0 ? 2 : 1, c == 0 ? 0 : u == 0 ? 2 : 1);
            else {
                cmp = Long.compare(Math.multiplyHigh(a, u), Math.multiplyHigh(c, t));
                if (cmp == 0) cmp = Long.compareUnsigned(a * u, c * t);
            }
            if (cmp == 0) continue;
            if (direction != 0 && cmp != direction) {
                budget.wordOperations(6 * (j + 1), 2 * (j + 1));
                return 0;
            }
            direction = cmp;
        }
        budget.wordOperations(6 * p.length, 2 * p.length);
        return direction == 0 ? -1 : capacity ? -direction : direction;
    }

    private static int words(int bits) {
        return (int) Math.max(1, (bits + 63L) / 64);
    }

    /** One word of support per sign and column. For each column the demand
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
        // Capacity order is shared. Only ties in both profit and bounds
        // need a column-specific sort of the coefficient sequence.
        var rows = new Integer[m];
        for (int r = 0; r < m; r++) rows[r] = r;
        Arrays.sort(rows, (a, b) -> {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            return Long.compare(rhs[a], rhs[b]);
        });
        boolean tied = false;
        for (int r = 1; r < m; r++) tied |= rhs[rows[r - 1]] == rhs[rows[r]];
        budget.wordOperations(0, 2 * m + n);
        var signatures = tied ? new byte[n][] : null;
        var order = new Integer[n]; for (int i = 0; i < n; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            int compared = Long.compare(profit[b], profit[a]);
            if (compared != 0) return compared;
            if (signatures != null) {
                if (signatures[a] == null) signatures[a] = signature(rows, a);
                if (signatures[b] == null) signatures[b] = signature(rows, b);
            }
            for (int j = 0; j < m; j++) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                int l = signatures == null ? rows[j] : signatures[a][j];
                int r = signatures == null ? rows[j] : signatures[b][j];
                compared = Long.compare(matrix[l][a], matrix[r][b]);
                if (compared != 0) return compared;
            }
            return 0;
        });
        var ranks = new int[n]; for (int i = 0; i < n; i++) ranks[order[i]] = i;
        return ranks;
    }

    private byte[] signature(Integer[] rows, int column) {
        var order = rows.clone();
        var result = new byte[rows.length];
        budget.wordOperations(0, 3 * rows.length);
        for (int start = 0, end; start < order.length; start = end) {
            end = start + 1;
            while (end < order.length && rhs[rows[end]] == rhs[rows[start]]) end++;
            if (end != start + 1) Arrays.sort(order, start, end, (a, b) -> {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                return Long.compare(matrix[a][column], matrix[b][column]);
            });
        }
        for (int r = 0; r < order.length; r++) result[r] = order[r].byteValue();
        return result;
    }

    @Override public void close() { budget.release(memory); memory = 0; }
}
