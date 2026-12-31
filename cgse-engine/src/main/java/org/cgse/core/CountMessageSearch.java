// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Sum-product messages order a private finite integer search. Floating values
 * are hints only: exact paths prune domains and original integer rows accept
 * witnesses. Failure, numerical degeneracy and local limits export no proof.
 */
final class CountMessageSearch implements CountContinuation {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    // Each value uses one bit. Sum arrays are indexed by signed ints;
    // leave a complete machine word for shifts and rounded word boundaries.
    private static final int MAX_WIDTH = Integer.SIZE - 1;
    private static final int MAX_RANGE = Integer.MAX_VALUE - Long.SIZE;
    private static final int PROPAGATE = 0, COLLECT = 1, FACTOR = 2, BELIEF = 3,
            SELECT = 4, VERIFY = 5, ROUND = 6, RESET = 7;
    private static final int ROOT_SWEEPS = 8;

    static final class Factor {
        final int minimum, rhs, range, warmup;
        final CountMessagePaths paths;
        final int[] ids, coefficient;
        final double[][] messages, logMessages;
        Factor(int minimum, int rhs, int span, int[] variables, int[] weights, int[] widths, PlanningBudget budget) {
            this.minimum = minimum;
            this.rhs = rhs;
            range = span;
            warmup = minimum == rhs ? 0 : (minimum == 0 || rhs == range ? 2 : 1) * ROOT_SWEEPS;
            ids = new int[variables.length];
            coefficient = new int[variables.length];
            orderTerms(variables, weights, budget);
            paths = new CountMessagePaths(ids, coefficient, widths, minimum, rhs);
            messages = new double[ids.length][];
            logMessages = new double[ids.length][];
            for (int k = 0; k < ids.length; k++) {
                messages[k] = new double[widths[ids[k]] + 1];
                logMessages[k] = new double[messages[k].length];
                Arrays.fill(messages[k], 1.0 / messages[k].length);
            }
        }

        // Equal-magnitude terms advance by a common stride. Until a different
        // weight is mixed in, an end with total width W has at most W+1 sums.
        // Put the largest groups on the shorter end of the two-sided pass.
        private void orderTerms(int[] variables, int[] weights, PlanningBudget budget) {
            int n = ids.length;
            budget.charge(2L * n);
            Map<Integer, List<Integer>> groups = new TreeMap<>();
            for (int i = 0; i < n; i++) {
                groups.computeIfAbsent(Math.abs(weights[i]), key -> new ArrayList<>()).add(i);
            }
            var order = new ArrayList<>(groups.values());
            budget.charge((long) n * (Integer.SIZE - Integer.numberOfLeadingZeros(order.size())));
            // Stable sort preserves ascending magnitude on equal multiplicity.
            order.sort(Comparator.<List<Integer>>comparingInt(List::size).reversed());
            int left = 0, right = n;
            for (var group : order) {
                boolean forward = left <= n - right;
                for (int i : group) {
                    int at = forward ? left++ : --right;
                    ids[at] = variables[i];
                    coefficient[at] = weights[i];
                }
            }
        }
    }

    private record Frame(int[] masks, int variable, int[] values, int next) {}

    private final List<ExactLinearProgram.Constraint> original;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private long[] scratch;
    private Factor[] factors;
    private CountMessageRounding rounding;
    private boolean sequential, relaxed;
    private long initialSweeps;
    private final double[] previous = new double[MAX_WIDTH + 1];
    private double movement, correction, feedback;
    private int feedbackAt, attempts;
    private int initialUnsatisfied, stale, rootChoices;
    private int[] widths, masks, values;
    private BigInteger[] proposal, counts;
    private double[][] belief, logs;
    private CountMessagePass pass;
    private List<Frame> stack;
    private long memory, work, needed, sweeps, branches, failures;
    private int phase, cursor, collectPart, sweepsLeft;
    private int verifyCursor, bestUnsatisfied = Integer.MAX_VALUE;
    private boolean changed, collectAfter, complete;

    private CountMessageSearch(List<ExactLinearProgram.Constraint> rows, BigInteger[] low,
                               BigInteger[] high, PlanningBudget budget) {
        original = rows; lower = low.clone(); upper = high.clone(); this.budget = budget;
    }

    private boolean reserve(long bytes) {
        if (bytes > Long.MAX_VALUE - memory) return false;
        if (!budget.tryReserveSpare(bytes)) {
            needed = Math.max(needed, memory + bytes);
            return false;
        }
        memory += bytes;
        return true;
    }

    static CountMessageSearch create(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                                     BigInteger[] upper, PlanningBudget budget) {
        return create(rows, lower, upper, budget, null);
    }

    static CountMessageSearch create(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                                     BigInteger[] upper, PlanningBudget budget,
                                     java.util.function.LongConsumer blocked) {
        // A proposal engine. The verifier, not its messages, validates each row.
        if (budget.proofJournal() != null || lower.length < 2 || upper.length != lower.length ||
                rows.size() < 2 || (long) rows.size() + lower.length > Integer.MAX_VALUE - 8) return null;
        long before = budget.threadTicks();
        // Pairing maps, input vectors, retained bounds and exact verification
        // scratch. Layer tables and DFS frames are acquired only when needed.
        long bytes = 2048L + 144L * lower.length + 192L * rows.size();
        for (int i = 0; i < lower.length; ++i) {
            budget.check();
            if (lower[i] == null || upper[i] == null) return null;
            long bits = Math.max(lower[i].bitLength(), upper[i].bitLength());
            if (bits > Long.SIZE) bytes += (bits + 7) / 8;
        }
        for (var row : rows) {
            budget.check();
            if (row.terms().size() > Integer.MAX_VALUE - 9) return null;
            long size = 256L * row.terms().size() + (row.upper().bitLength() + 7L) / 8;
            for (var a : row.terms().values()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                if (a.bitLength() > Long.SIZE) size += (a.bitLength() + 7L) / 4;
            }
            if (size > Long.MAX_VALUE - bytes) return null;
            bytes += size;
        }
        if (!budget.tryReserveSpare(bytes)) {
            if (blocked != null) blocked.accept(bytes);
            return null;
        }
        CountMessageSearch result = null;
        try {
            result = new CountMessageSearch(rows, lower, upper, budget);
            result.memory = bytes;
            if (!result.prepare()) {
                result.close();
                if (result.needed != 0 && blocked != null) blocked.accept(result.needed);
                return null;
            }
            result.work = result.charges.add(budget, before);
            return result;
        } catch (RuntimeException | Error failure) {
            if (result == null) budget.release(bytes); else result.close();
            throw failure;
        }
    }

    private boolean prepare() {
        int n = lower.length;
        widths = new int[n]; masks = new int[n]; values = new int[n];
        belief = new double[n][]; logs = new double[n][];
        long domainCells = 0;
        for (int i = 0; i < n; i++) {
            budget.check();
            BigInteger width = upper[i].subtract(lower[i]);
            if (width.signum() < 0 || width.compareTo(BigInteger.valueOf(MAX_WIDTH)) > 0) return false;
            widths[i] = width.intValue();
            masks[i] = -1 >>> (MAX_WIDTH - widths[i]);
            domainCells += widths[i] + 1;
        }
        if (!reserve(16L * domainCells)) return false;
        for (int i = 0; i < n; i++) {
            belief[i] = new double[widths[i] + 1]; logs[i] = new double[widths[i] + 1];
            Arrays.fill(belief[i], 1.0 / belief[i].length);
        }
        if (!compileFactors()) return false;
        int arity = 0, maxTarget = 0, maxValues = 0, coupled = 0;
        boolean equalitiesOnly = true;
        long moreTerms = 0, incident = 0;
        for (int width : widths) maxValues = Math.max(maxValues, width + 1);
        budget.charge(factors.length);
        for (var f : factors) {
            arity = Math.max(arity, f.ids.length);
            maxTarget = Math.max(maxTarget, f.rhs);
            incident += f.ids.length;
            if (f.ids.length > 1) coupled++;
            equalitiesOnly &= f.warmup == 0;
            moreTerms += f.ids.length - 1;
        }
        // Prefix depth may be large on a narrow row, and the largest
        // target may belong to a short row. Do not multiply those maxima.
        int words = (maxTarget >>> 6) + 1;
        // Include the pass cursor, one outgoing vector and the pending row spans.
        if (!reserve(320L + 8L * maxValues + (80L + 8L * maxValues) * arity + 16L * (maxTarget + 1) + 8L * words)) return false;
        int[] spans = new int[arity + 1];
        for (var f : factors) {
            budget.charge(f.ids.length);
            for (int i = 0; i <= f.ids.length; i++) spans[i] = Math.max(spans[i], f.rhs + 1);
        }
        long cells = 0;
        for (int span : spans) cells += span;
        if (cells > Long.MAX_VALUE / 8 || !reserve(8L * cells)) return false;
        scratch = new long[words];
        pass = new CountMessagePass(widths, spans, maxValues, budget);
        stack = new ArrayList<>();
        long roundingBytes = 512L + 64L * n + 16L * factors.length + 4L * incident +
                (arity + 1L) * (32L + 8L * words);
        if (reserve(roundingBytes)) {
            feedback = coupled == 0 ? 0 : (double) coupled / moreTerms;
            rounding = new CountMessageRounding(factors, n, arity, words, budget);
            // Pure equalities can immediately reuse each outgoing update.
            // Mixed rows retain a simultaneous prior during the staged warmup.
            sequential = equalitiesOnly;
        }
        sweepsLeft = ROOT_SWEEPS;
        budget.note("count_equality_messages", "variables=" + n + "; factors=" + factors.length + "; proposal_only");
        return true;
    }

    // Tighten parallel integer half-spaces before pairing opposite directions.
    // The first occurrence fixes row and term order. No slack coordinates are
    // introduced, so domain masks and returned counts stay in the input box.
    private boolean compileFactors() {
        var bounds = new LinkedHashMap<Map<Integer, BigInteger>, BigInteger>();
        boolean weighted = false, equality = false;
        for (var row : original) {
            budget.check();
            // Opposite faces need not look opposite until known terms
            // have been paid. Pair them in the free coordinates, keeping
            // the original box and rows for candidate verification.
            var limit = row.upper();
            Map<Integer, BigInteger> residual = null;
            BigInteger divisor = BigInteger.ZERO;
            for (var t : row.terms().entrySet()) {
                budget.check();
                if (t.getKey() < 0 || t.getKey() >= lower.length || t.getValue().signum() == 0) return false;
                budget.operation(PlanningBudget.Operation.INTEGER, t.getValue().bitLength());
                weighted |= t.getValue().abs().compareTo(BigInteger.ONE) > 0;
                int i = t.getKey();
                if (widths[i] == 0) {
                    if (residual == null) residual = new LinkedHashMap<>(row.terms());
                    residual.remove(i);
                    budget.operation(PlanningBudget.Operation.INTEGER,
                            Math.max(lower[i].bitLength(), limit.bitLength()));
                    limit = limit.subtract(t.getValue().multiply(lower[i]));
                } else divisor = divisor.gcd(t.getValue());
            }
            budget.charge(row.terms().size());
            var terms = residual == null ? row.terms() : residual;
            if (terms.isEmpty()) {
                if (limit.signum() < 0) return false;
                continue;
            }
            if (!divisor.equals(BigInteger.ONE)) {
                var reduced = new LinkedHashMap<Integer, BigInteger>();
                for (var t : terms.entrySet()) reduced.put(t.getKey(), t.getValue().divide(divisor));
                terms = reduced;
                // BigInteger.divide truncates towards zero, not downwards.
                limit = limit.subtract(limit.mod(divisor)).divide(divisor);
            }
            bounds.merge(terms, limit, BigInteger::min);
            // Decline a pure inequality view before allocating any bitsets.
            if (!equality)
                equality = limit.negate().equals(bounds.get(opposite(terms)));
        }
        if (!weighted || !equality) return false;
        var fs = new ArrayList<Factor>();
        for (var row : bounds.entrySet()) {
            if (row.getValue() == null) continue;
            var terms = row.getKey();
            budget.charge(terms.size());
            // Mark the reverse face consumed without changing iteration order.
            BigInteger reverse = bounds.replace(opposite(terms), null);
            var limit = row.getValue();
            var minimum = reverse == null ? null : reverse.negate();
            if (!append(fs, terms, minimum, limit, limit.equals(minimum))) return false;
        }
        factors = fs.toArray(Factor[]::new);
        return true;
    }

    private boolean split(List<Factor> fs, Map<Integer, BigInteger> terms, BigInteger limit) {
        var split = CountMessageSplit.find(terms, limit, lower, upper, MAX_RANGE, budget);
        if (split == null) return false;
        return appendSplit(fs, split);
    }

    private boolean appendSplit(List<Factor> fs, CountMessageSplit split) {
        var q = split.quotient();
        var r = split.remainder();
        return append(fs, q.terms(), q.upper(), q.upper(), false) &&
                append(fs, r.terms(), r.upper(), r.upper(), false);
    }

    private boolean append(List<Factor> fs, Map<Integer, BigInteger> terms,
                           BigInteger minimum, BigInteger limit, boolean canSplit) {
        int[] ids = new int[terms.size()], coefficients = new int[ids.length];
        BigInteger offset = BigInteger.ZERO;
        int k = 0, range = 0;
        long values = 0;
        for (var t : terms.entrySet()) {
            budget.charge(4);
            int i = t.getKey(); BigInteger a = t.getValue();
            if (widths[i] > 0 && (a.abs().bitLength() >= Integer.SIZE ||
                    (long) a.abs().intValue() * widths[i] > MAX_RANGE - range))
                return canSplit && split(fs, terms, limit);
            ids[k] = i;
            // A fixed coordinate contributes only to the exact offset.
            coefficients[k++] = widths[i] == 0 ? a.signum() : a.intValue();
            range += Math.abs(coefficients[k - 1]) * widths[i];
            values += widths[i] + 1;
            offset = offset.add(a.multiply(a.signum() > 0 ? lower[i] : upper[i]));
        }
        var hi = limit.subtract(offset).min(BigInteger.valueOf(range));
        var lo = minimum == null ? BigInteger.ZERO : minimum.subtract(offset).max(BigInteger.ZERO);
        if (lo.compareTo(hi) > 0) return false;
        if (!limit.equals(minimum) && lo.signum() == 0 && hi.intValue() == range) return true;
        int end = hi.intValue(), start = lo.intValue();
        // Reflect all positions if this reduces the prefix interval. A
        // crossing of the unsigned cache representation can still use the
        // live bitsets, or a certified quotient/remainder factorization.
        if (range - start < end) {
            end = range - start;
            start = range - hi.intValue();
            for (int i = 0; i < coefficients.length; i++) coefficients[i] = -coefficients[i];
        }
        long words = (end >>> 6) + 1L;
        // A layer can fit the edge cache but already exceed the live input
        // representation. Try exact no-carry factors before coarsening it.
        if (canSplit && (end > CountMessagePaths.CACHED_SUM || words > values)) {
            var split = CountMessageSplit.find(terms, limit, lower, upper, CountMessagePaths.CACHED_SUM, budget);
            if (split != null) return appendSplit(fs, split);
        }
        if (words > values) {
            // Translate each signed position to a nonnegative contribution t_i.
            // For a_i = u*q_i+r_i, m <= sum r_i*t_i <= M. Replacing [L,H]
            // by [ceil((L-M)/u),floor((H-m)/u)] therefore drops no legal tuple.
            // Bound a bitset layer by the live input values before activating
            // it as an indivisible propagation step. For a one-sided capacity
            // the cheaper unit-move projection is enough.
            long moves = values - ids.length;
            long cells = start > 0 ? values * Long.SIZE - moves : moves;
            budget.wordOperations(ids.length, ids.length);
            int unit = (int) (1 + (start > 0 ? end : end - 1) / cells);
            int positive = 0, negative = 0;
            relaxed = true;
            int size = 0;
            values = range = 0;
            for (int i = 0; i < ids.length; i++) {
                int magnitude = Math.abs(coefficients[i]);
                int rounded = magnitude / unit;
                int remainder = magnitude % unit;
                if (start != 0 && remainder > unit / 2) {
                    rounded++;
                    negative += (unit - remainder) * widths[ids[i]];
                } else positive += remainder * widths[ids[i]];
                int a = coefficients[i] > 0 ? rounded : -rounded;
                if (a == 0) continue;
                int id = ids[i];
                ids[size] = id;
                coefficients[size++] = a;
                values += widths[id] + 1;
                range += Math.abs(a) * widths[id];
            }
            start = start <= positive ? 0 : 1 + (start - positive - 1) / unit;
            end = (int) (((long) end + negative) / unit);
            if (start > end || start > range) return false;
            if (start == 0 && end >= range) return true;
            end = Math.min(end, range);
            ids = Arrays.copyOf(ids, size);
            coefficients = Arrays.copyOf(coefficients, size);
            words = (end >>> 6) + 1L;
        }
        long bytes = 576L + 160L * ids.length + 16L * values + 8L * (ids.length + 1) * words;
        if (!reserve(bytes)) return false;
        fs.add(new Factor(start, end, range, ids, coefficients, widths, budget));
        return true;
    }

    private static Map<Integer, BigInteger> opposite(Map<Integer, BigInteger> terms) {
        var result = new HashMap<Integer, BigInteger>();
        terms.forEach((i, a) -> result.put(i, a.negate()));
        return result;
    }

    @Override public boolean step() {
        if (complete) return true;
        budget.checkpoint();
        long before = budget.threadTicks();
        try {
            switch (phase) {
                case PROPAGATE -> propagate();
                case COLLECT -> collect();
                case FACTOR -> factor();
                case BELIEF -> belief();
                case SELECT -> select();
                case VERIFY -> verify();
                case ROUND -> round();
                case RESET -> resetMarginals();
                default -> throw new IllegalStateException("Unknown equality message phase");
            }
            return complete;
        } finally { work += charges.add(budget, before); }
    }

    // Carry a real improvement through the unbiased restart and one
    // decision per free root coordinate. Backtracking spends these same
    // opportunities. The original work account and turn length still apply.
    boolean improvingRoot() {
        return bestUnsatisfied < initialUnsatisfied && branches <= rootChoices;
    }

    private void propagate() {
        if (cursor == factors.length) {
            cursor = 0;
            if (determined()) propose(false);
            else if (changed) changed = false;
            else beginCollect(false);
            return;
        }
        Factor f = factors[cursor++];
        int result = f.paths.filter(masks, scratch, budget);
        if (result < 0) reject();
        else if (result > 0) changed = true;
    }

    // Exact supports can determine the point before the first
    // numerical sweep. Even a relaxed row must still pass verify().
    private boolean determined() {
        for (int i = 0; i < masks.length; i++) {
            budget.check();
            if (Integer.bitCount(masks[i]) != 1) return false;
            values[i] = Integer.numberOfTrailingZeros(masks[i]);
        }
        return true;
    }

    private void beginCollect(boolean after) {
        phase = COLLECT; collectAfter = after; cursor = collectPart = 0;
    }

    private void collect() {
        if (collectPart == 0) {
            if (cursor == lower.length) { cursor = 0; collectPart = 1; return; }
            int i = cursor++;
            budget.charge(logs[i].length);
            for (int v = 0; v < logs[i].length; v++) logs[i][v] = (masks[i] & (1 << v)) == 0 ? -1e100 : 0;
        } else {
            if (cursor == factors.length) {
                cursor = 0; phase = collectAfter ? BELIEF : FACTOR; return;
            }
            pass.collect(factors[cursor++], logs, rounding != null);
        }
    }

    /** One forward or backward convolution of a single factor. */
    private void factor() {
        if (cursor == factors.length) {
            if (sequential && branches == 0) { cursor = 0; phase = BELIEF; }
            else beginCollect(true);
            return;
        }
        Factor f = factors[cursor];
        // First let the equality core settle. Then introduce bands and
        // finally one-sided capacities. All rows already constrain exact
        // supports, joint rounding and verification from the first step.
        if (rounding != null && branches == 0 && sweeps < f.warmup) {
            budget.check();
            cursor++;
            return;
        }
        // The root can cache unchanged supports. Branch filters release
        // affected edge lists before the first convolution at a child.
        if (pass.idle() && rounding != null && branches == 0 && sweeps == f.warmup) f.paths.cache(budget);
        var damping = rounding == null ? CountMessagePass.Damping.PROBABILITY :
                sequential && branches == 0 ? CountMessagePass.Damping.SEQUENTIAL : CountMessagePass.Damping.LOGARITHMIC;
        if (pass.step(f, masks, logs, correction, damping) == 0) cursor++;
    }

    private void belief() {
        if (cursor < lower.length) {
            int i = cursor++; budget.charge(3L * belief[i].length); double max = -Double.MAX_VALUE;
            if (rounding != null && branches == 0) {
                if (i == 0) movement = 0;
                budget.charge(2L * belief[i].length);
                System.arraycopy(belief[i], 0, previous, 0, belief[i].length);
            }
            for (double log : logs[i]) max = Math.max(max, log);
            for (int v = 0; v < belief[i].length; v++) belief[i][v] = (masks[i] & (1 << v)) == 0 ? 0 : StrictMath.exp(Math.max(-700, logs[i][v] - max));
            pass.normalize(belief[i], belief[i].length); values[i] = 0;
            if (rounding != null && branches == 0)
                for (int v = 0; v < belief[i].length; v++) movement += .5 * Math.abs(previous[v] - belief[i][v]);
            for (int v = 1; v < belief[i].length; v++) if (belief[i][v] > belief[i][values[i]]) values[i] = v;
            return;
        }
        // Rounded independent marginals need not agree. They are candidates
        // only; even their exact factor score does not bypass original rows.
        int bad = 0;
        double alternatives = 0;
        for (Factor f : factors) {
            int sum = 0; budget.charge(f.ids.length);
            for (int k = 0; k < f.ids.length; k++) sum += f.paths.shift(k, values[f.ids[k]]);
            if (sum < f.minimum || sum > f.rhs) {
                bad++;
                if (rounding != null && branches == 0) {
                    budget.charge(f.ids.length);
                    for (int i : f.ids) alternatives += 1 - belief[i][values[i]];
                }
            }
        }
        if (rounding != null && branches == 0) {
            if (sweeps == 0) initialUnsatisfied = bad;
            stale = bad < bestUnsatisfied ? 0 : stale + 1;
        }
        sweeps++; bestUnsatisfied = Math.min(bestUnsatisfied, bad); sweepsLeft--;
        if (bad == 0) { propose(false); return; }
        if (rounding != null && branches == 0) {
            // Each violated row requires at least one changed value. If the
            // expected number of changes cannot even meet that bound, the
            // marginals are overconfident. Move on to ordinary branching.
            if (sweeps >= ROOT_SWEEPS && alternatives >= bad) {
                if (movement < 1 && feedbackAt == 0) {
                    // Total variation across all coordinates is below one
                    // variable. Share one extra marginal across the average
                    // number of other terms, then reassess after a warmup.
                    feedbackAt = (int) sweeps;
                    correction = feedback;
                }
                // One changed coordinate may temporarily violate adjacent rows.
                // Allow at most one stale sweep per remaining violation from
                // the best assignment, then leave oscillating beliefs to DFS.
                if (movement >= 1 && stale < bestUnsatisfied || feedbackAt != 0 && sweeps - feedbackAt < ROOT_SWEEPS)
                    sweepsLeft = 1;
            }
            if (sweeps % (ROOT_SWEEPS / 2) == 0 || sweeps == 1 && initialSweeps == 0 || sweepsLeft == 0) {
                rounding.begin(masks);
                attempts++;
                phase = ROUND;
                return;
            }
        }
        afterSweep();
    }

    private void round() {
        int status = rounding.step(belief, scratch);
        if (status > 0) propose(true);
        else if (status < 0) afterSweep();
    }

    private void propose(boolean rounded) {
        budget.charge(lower.length);
        proposal = new BigInteger[lower.length];
        for (int i = 0; i < lower.length; i++)
            proposal[i] = lower[i].add(BigInteger.valueOf(rounded ? rounding.value(i) : values[i]));
        phase = VERIFY;
        verifyCursor = 0;
    }

    // A stalled or overconfident numerical pass is never a conflict.
    // Retain only the exact masks and path supports, restart synchronous
    // updates from uniform priors, and charge each cleared vector.
    private void resetMarginals() {
        if (cursor < factors.length) {
            for (double[] log : factors[cursor++].logMessages) {
                budget.charge(log.length);
                Arrays.fill(log, 0);
            }
        } else if (cursor < factors.length + lower.length) {
            double[] prior = belief[cursor++ - factors.length];
            budget.charge(prior.length);
            Arrays.fill(prior, 1.0 / prior.length);
        } else beginCollect(false);
    }

    private void afterSweep() {
        // A sequential update may overshoot. Retry synchronously from the
        // same exact supports before committing a coordinate to a branch.
        if (sequential && branches == 0 && sweepsLeft == 0 && correction == 0) {
            sequential = false;
            bestUnsatisfied = Integer.MAX_VALUE;
            initialSweeps = sweeps;
            sweeps = 0;
            cursor = feedbackAt = 0;
            sweepsLeft = ROOT_SWEEPS;
            phase = RESET;
            return;
        }
        if (sweepsLeft <= 0) sequential = false;
        if (sweepsLeft > 0) {
            // Belief scoring reads the previous collection without changing
            // its domains or messages. A new branch still collects afresh.
            cursor = 0;
            phase = FACTOR;
        }
        else if (correction != 0) {
            // Reinforcement is useful for rounding but would bias the DFS.
            // Recollect the untouched uniform priors on the same exact root
            // domains. An unreinforced sweep can feed branching directly.
            rounding = null;
            correction = 0;
            sweepsLeft = ROOT_SWEEPS;
            beginCollect(false);
        }
        else phase = SELECT;
    }

    private void select() {
        int selected = -1; double best = Double.NEGATIVE_INFINITY;
        boolean firstProbe = branches == 0 && improvingRoot();
        for (int i = 0; i < masks.length; i++) {
            budget.check(); if (Integer.bitCount(masks[i]) <= 1) continue;
            if (firstProbe) rootChoices++;
            double score = 0; budget.charge(belief[i].length);
            for (double p : belief[i]) if (p > 0) score += p * StrictMath.log(p);
            if (score > best) { best = score; selected = i; }
        }
        if (selected < 0) { reject(); return; }
        int[] order = new int[Integer.bitCount(masks[selected])]; int size = 0;
        for (int v = 0; v <= widths[selected]; v++) if ((masks[selected] & (1 << v)) != 0) {
            int at = size++; budget.charge(order.length);
            while (at > 0 && belief[selected][v] > belief[selected][order[at - 1]]) { order[at] = order[at - 1]; at--; }
            order[at] = v;
        }
        if (!reserve(frameBytes(order))) {
            close();
            return;
        }
        stack.add(new Frame(masks, selected, order, 0)); nextBranch();
    }

    private long frameBytes(int[] order) {
        return 112L + 4L * (lower.length + (long) order.length);
    }

    private void reject() { failures++; nextBranch(); }

    private void nextBranch() {
        while (!stack.isEmpty()) {
            budget.check(); int last = stack.size() - 1; Frame f = stack.get(last);
            if (f.next == f.values.length) {
                stack.remove(last);
                long bytes = frameBytes(f.values);
                budget.release(bytes);
                memory -= bytes;
                continue;
            }
            stack.set(last, new Frame(f.masks, f.variable, f.values, f.next + 1));
            budget.charge(lower.length); masks = f.masks.clone(); masks[f.variable] = 1 << f.values[f.next];
            branches++; phase = PROPAGATE; cursor = 0; changed = false; sweepsLeft = 2; return;
        }
        close();
    }

    private void verify() {
        boolean valid;
        if (verifyCursor < lower.length) {
            budget.charge(2);
            var value = proposal[verifyCursor];
            valid = value.compareTo(lower[verifyCursor]) >= 0 && value.compareTo(upper[verifyCursor]) <= 0;
        } else {
            valid = CountBounds.holds(original.get(verifyCursor - lower.length), proposal, budget);
        }
        if (!valid) {
            proposal = null;
            // A rejected approximation is not a conflict. Branch on
            // undecided columns before returning to the previous frame.
            if (relaxed) phase = SELECT;
            else reject();
        } else if (++verifyCursor == lower.length + original.size()) {
            bestUnsatisfied = 0;
            counts = proposal;
            proposal = null;
            close();
        }
    }

    @Override public BigInteger[] counts() { return counts == null ? null : counts.clone(); }
    @Override public boolean matches(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high) {
        return original == rows && Arrays.equals(lower, low) && Arrays.equals(upper, high);
    }
    @Override public long work() { return work; }
    @Override public long progress() { return initialSweeps + sweeps; }
    @Override public void close() {
        complete = true;
        if (memory == 0) return;
        budget.note("count_equality_messages", "sweeps=" + progress() + "; branches=" + branches + "; failures=" + failures +
                "; best_unsatisfied=" + bestUnsatisfied + "; witness=" + (counts != null) +
                "; rounding_attempts=" + attempts + "; feedback_sweep=" + feedbackAt);
        if (factors != null) for (Factor f : factors) f.paths.release(budget);
        factors = null; rounding = null; widths = masks = values = null; proposal = null;
        belief = logs = null; pass = null; stack = null; scratch = null;
        budget.release(memory); memory = 0;
    }
}
