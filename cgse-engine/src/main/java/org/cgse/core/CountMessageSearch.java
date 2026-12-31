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
    static final long LIMIT = 40_000_000;
    static final int MAX_WIDTH = 15;
    static final int MAX_TERMS = 12;
    private static final int MAX_RANGE = 2048;
    private static final int PROPAGATE = 0, COLLECT = 1, FACTOR = 2, BELIEF = 3,
            SELECT = 4, VERIFY = 5, ROUND = 6, RESET = 7;
    private static final int ROOT_SWEEPS = 8;
    private static final double SEQUENTIAL_WEIGHT = .95;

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
            budget.charge(3L * n * n);
            int[] frequency = new int[n];
            for (int i = 0; i < n; i++)
                for (int weight : weights) if (Math.abs(weight) == Math.abs(weights[i])) frequency[i]++;
            int left = 0, right = n;
            while (left < right) {
                int best = 0, key = Integer.MAX_VALUE;
                for (int i = 0; i < n; i++) {
                    int magnitude = Math.abs(weights[i]);
                    if (frequency[i] > best || frequency[i] == best && magnitude < key) {
                        best = frequency[i];
                        key = magnitude;
                    }
                }
                boolean forward = left <= n - right;
                for (int i = 0; i < n; i++) if (Math.abs(weights[i]) == key) {
                    int at = forward ? left++ : --right;
                    ids[at] = variables[i];
                    coefficient[at] = weights[i];
                    frequency[i] = 0;
                }
            }
        }
    }

    private record Frame(int[] masks, int variable, int[] values, int next) {}

    private final List<ExactLinearProgram.Constraint> original;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final long[] scratch = new long[(MAX_RANGE >>> 6) + 1];
    private Factor[] factors;
    private CountMessageRounding rounding;
    private boolean sequential;
    private long initialSweeps;
    private final double[] previous = new double[MAX_WIDTH + 1];
    private double movement, correction, feedback;
    private int feedbackAt, attempts;
    private int[] widths, masks, values;
    private BigInteger[] proposal, counts;
    private double[][] belief, logs, incoming, prefix;
    private double[] adjoint, nextAdjoint, message;
    private List<Frame> stack;
    private long memory, work, allowance, sweeps, branches, failures;
    private int phase, cursor, collectPart, factorPart, term, value, sweepsLeft;
    private int verifyCursor, bestUnsatisfied = Integer.MAX_VALUE;
    private boolean changed, collectAfter, complete, paused;

    private CountMessageSearch(List<ExactLinearProgram.Constraint> rows, BigInteger[] low,
                               BigInteger[] high, PlanningBudget budget) {
        original = rows; lower = low.clone(); upper = high.clone(); this.budget = budget;
    }

    static long firstPass(CountModelViews.Shape shape) {
        // Quote a full-width sweep for scheduling. Per variable collect,
        // belief and normalization cost 1+3+2 passes. Per edge collect,
        // incoming, normalization and output cost 1+4+2+1. Reverse faces
        // can overestimate this, convolution can add work. No debit or bound.
        return (MAX_WIDTH + 1L) * (6L * shape.variables() + 8L * shape.terms());
    }

    // Prefer sum propagation after the first support scout if a majority
    // of rows has more value combinations than a full portfolio slice.
    // Creation still checks the equality core and every numerical bound.
    static boolean wideEqualities(CountModelViews.View view, PlanningBudget budget) {
        int needed = view.rows().size() / 2 + 1, left = view.rows().size();
        for (var row : view.rows()) {
            budget.check();
            if (left-- < needed || row.terms().isEmpty() || row.terms().size() > MAX_TERMS) return false;
            if (row.terms().size() == 1) {
                continue;
            }
            long combinations = 1;
            for (int i : row.terms().keySet()) {
                budget.check();
                if (view.upper()[i] == null || view.lower()[i] == null) return false;
                BigInteger width = view.upper()[i].subtract(view.lower()[i]);
                if (width.signum() < 0 || width.compareTo(BigInteger.valueOf(MAX_WIDTH)) > 0) return false;
                combinations *= 1 + width.intValue();
                if (combinations > CountPortfolioPolicy.MAX_QUANTUM) break;
            }
            if (combinations > CountPortfolioPolicy.MAX_QUANTUM && --needed == 0) return true;
        }
        return false;
    }

    static long workspaceBytes(int n, int rows, long terms) {
        return 1_048_576L + 4096L * n + 1024L * terms + 512L * rows + 8L * n * n;
    }

    /** Admission never depends on case identity, solution values or row names. */
    static CountMessageSearch create(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                                     BigInteger[] upper, PlanningBudget budget, long quantum) {
        return create(rows, lower, upper, budget, quantum, null);
    }

    static CountMessageSearch create(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                                     BigInteger[] upper, PlanningBudget budget, long quantum, Runnable blocked) {
        if (budget.proofJournal() != null || quantum < 1 || lower.length < 2 || lower.length > 512 ||
                upper.length != lower.length || rows.size() < 2 || rows.size() > 2048) return null;
        long terms = 0;
        for (var row : rows) { budget.check(); terms += row.terms().size(); }
        if (terms > 16384) return null;
        // Includes pairing maps, 1024-bit validation arithmetic, every DFS
        // frame and convolution scratch. Each term contributes at most 33
        // words and each factor has one additional bitset layer. A one-sided
        // row may own its whole factor, including both numerical message arrays.
        long bytes = workspaceBytes(lower.length, rows.size(), terms);
        if (!budget.tryReserve(bytes)) {
            if (blocked != null) blocked.run();
            return null;
        }
        CountMessageSearch result = null;
        long before = budget.threadTicks();
        try {
            result = new CountMessageSearch(rows, lower, upper, budget);
            result.memory = bytes;
            if (!result.prepare()) { result.close(); return null; }
            result.work = result.charges.add(budget, before);
            result.allowance = Math.min(LIMIT, result.work + Math.min(quantum, budget.remainingWork()));
            result.paused = true;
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
        for (int i = 0; i < n; i++) {
            budget.check();
            if (lower[i] == null || upper[i] == null || Math.max(lower[i].bitLength(), upper[i].bitLength()) > 1024) return false;
            BigInteger width = upper[i].subtract(lower[i]);
            if (width.signum() < 0 || width.compareTo(BigInteger.valueOf(MAX_WIDTH)) > 0) return false;
            widths[i] = width.intValue(); masks[i] = (1 << (widths[i] + 1)) - 1;
            belief[i] = new double[widths[i] + 1]; logs[i] = new double[widths[i] + 1];
            Arrays.fill(belief[i], 1.0 / belief[i].length);
        }
        if (!compileFactors()) return false;
        incoming = new double[MAX_TERMS][MAX_WIDTH + 1];
        prefix = new double[MAX_TERMS + 1][MAX_RANGE + 1];
        adjoint = new double[MAX_RANGE + 1]; nextAdjoint = new double[MAX_RANGE + 1];
        message = new double[MAX_WIDTH + 1]; stack = new ArrayList<>(n);
        long bytes = 8192L + 64L * n + 16L * factors.length;
        int coupled = 0, otherTerms = 0;
        budget.charge(factors.length);
        for (var factor : factors) {
            bytes += 4L * factor.ids.length;
            if (factor.ids.length > 1) coupled++;
            otherTerms += factor.ids.length - 1;
        }
        if (budget.tryReserve(bytes)) {
            memory += bytes;
            feedback = coupled == 0 ? 0 : (double) coupled / otherTerms;
            rounding = new CountMessageRounding(factors, n, MAX_TERMS, scratch.length, budget);
            // Dense short kernels already use exact affine elimination.
            // On coupled equalities try Gauss-Seidel messages first.
            // Mixed inequalities keep their staggered warmup.
            sequential = n > 48;
            for (var factor : factors) if (factor.warmup != 0) sequential = false;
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
            if (row.terms().isEmpty() || row.terms().size() > MAX_TERMS ||
                    row.upper().bitLength() > 1024) return false;
            BigInteger divisor = BigInteger.ZERO;
            for (var t : row.terms().entrySet()) {
                budget.check();
                if (t.getKey() < 0 || t.getKey() >= lower.length || t.getValue().signum() == 0 || t.getValue().bitLength() > 1024) return false;
                weighted |= t.getValue().abs().compareTo(BigInteger.ONE) > 0;
                divisor = divisor.gcd(t.getValue());
            }
            budget.charge(row.terms().size());
            var terms = row.terms();
            var limit = row.upper();
            if (!divisor.equals(BigInteger.ONE)) {
                var reduced = new LinkedHashMap<Integer, BigInteger>();
                for (var t : terms.entrySet()) reduced.put(t.getKey(), t.getValue().divide(divisor));
                terms = reduced;
                // BigInteger.divide truncates towards zero, not downwards.
                limit = limit.subtract(limit.mod(divisor)).divide(divisor);
            }
            bounds.merge(terms, limit, BigInteger::min);
            // Decline a pure inequality view before allocating any bitsets.
            if (!equality && terms.size() >= 2)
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
            if (append(fs, terms, minimum, limit)) continue;
            if (!limit.equals(minimum)) return false;
            var split = CountMessageSplit.find(terms, limit, lower, upper, MAX_RANGE, budget);
            if (split == null || !appendEquality(fs, split.quotient()) || !appendEquality(fs, split.remainder()))
                return false;
        }
        factors = fs.toArray(Factor[]::new);
        return true;
    }

    private boolean appendEquality(List<Factor> fs, ExactLinearProgram.Constraint row) {
        return append(fs, row.terms(), row.upper(), row.upper());
    }

    private boolean append(List<Factor> fs, Map<Integer, BigInteger> terms, BigInteger minimum, BigInteger limit) {
        int[] ids = new int[terms.size()], coefficients = new int[ids.length];
        BigInteger offset = BigInteger.ZERO;
        int k = 0, range = 0;
        for (var t : terms.entrySet()) {
            budget.charge(4);
            int i = t.getKey(); BigInteger a = t.getValue();
            if (a.abs().compareTo(BigInteger.valueOf(MAX_RANGE)) > 0) return false;
            ids[k] = i; coefficients[k++] = a.intValue();
            range += a.abs().intValue() * widths[i];
            if (range > MAX_RANGE) return false;
            offset = offset.add(a.multiply(a.signum() > 0 ? lower[i] : upper[i]));
        }
        var hi = limit.subtract(offset).min(BigInteger.valueOf(range));
        var lo = minimum == null ? BigInteger.ZERO : minimum.subtract(offset).max(BigInteger.ZERO);
        if (lo.compareTo(hi) > 0) return false;
        if (!limit.equals(minimum) && lo.signum() == 0 && hi.intValue() == range) return true;
        fs.add(new Factor(lo.intValue(), hi.intValue(), range, ids, coefficients, widths, budget));
        return true;
    }

    private static Map<Integer, BigInteger> opposite(Map<Integer, BigInteger> terms) {
        var result = new HashMap<Integer, BigInteger>();
        terms.forEach((i, a) -> result.put(i, a.negate()));
        return result;
    }

    @Override public boolean step() {
        if (complete || paused) return true;
        budget.checkpoint();
        if (work >= LIMIT) { close(); return true; }
        if (work >= allowance) return paused = true;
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

    private void propagate() {
        if (cursor == factors.length) {
            cursor = 0;
            if (changed) { changed = false; return; }
            beginCollect(false); return;
        }
        Factor f = factors[cursor++];
        int result = f.paths.filter(masks, scratch, budget);
        if (result < 0) reject();
        else if (result > 0) changed = true;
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
                cursor = 0; phase = collectAfter ? BELIEF : FACTOR; factorPart = 0; return;
            }
            Factor f = factors[cursor++];
            for (int k = 0; k < f.ids.length; k++) {
                budget.charge(f.messages[k].length);
                for (int v = 0; v < f.messages[k].length; v++) {
                    if (rounding == null)
                        f.logMessages[k][v] = StrictMath.log(Math.max(1e-100, f.messages[k][v]));
                    logs[f.ids[k]][v] += f.logMessages[k][v];
                }
            }
        }
    }

    /** A single convolution slice still visits at most 2049 live cells. */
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
        if (factorPart == 0) {
            // Root sweeps reuse the same exact supports. Branch-local
            // domain changes release their affected edge lists in filter().
            if (rounding != null && branches == 0 && sweeps == f.warmup) f.paths.cache(budget);
            term = value = 0; prefix[0][0] = 1; factorPart = 1;
        }
        if (factorPart == 1) {
            if (term == f.ids.length) {
                budget.charge(f.rhs - f.minimum + 1L);
                Arrays.fill(adjoint, f.minimum, f.rhs + 1, 1);
                term--; value = 0; factorPart = 3; return;
            }
            int i = f.ids[term]; double maximum = -1e100;
            budget.charge(4L * (widths[i] + 1)); Arrays.fill(incoming[term], 0);
            for (int v = 0; v <= widths[i]; v++) if ((masks[i] & (1 << v)) != 0)
                maximum = Math.max(maximum, (1 + correction) * logs[i][v] - f.logMessages[term][v]);
            for (int v = 0; v <= widths[i]; v++) if ((masks[i] & (1 << v)) != 0)
                incoming[term][v] = StrictMath.exp(Math.max(-700, (1 + correction) * logs[i][v] -
                        f.logMessages[term][v] - maximum));
            normalize(incoming[term], widths[i] + 1);
            if (term != 0 && term + 1 < f.ids.length) f.paths.clear(term + 1, prefix[term + 1], budget);
            value = 0; factorPart = 2; return;
        }
        if (factorPart == 2) {
            int i = f.ids[term];
            // The reverse pass consumes the last input distribution and the
            // terminal interval directly. It never reads the final prefix.
            if (term + 1 == f.ids.length || value > widths[i]) { term++; factorPart = 1; return; }
            if (term == 0) {
                // Only sum zero enters the first layer. Each supported value
                // writes its unique live cell. No other cells will be read.
                budget.charge(2L * Integer.bitCount(masks[i]));
                for (int bits = masks[i]; bits != 0; bits &= bits - 1) {
                    int v = Integer.numberOfTrailingZeros(bits);
                    prefix[1][f.paths.shift(0, v)] = incoming[0][v];
                }
                term++; factorPart = 1; return;
            }
            value = f.paths.advance(term, value, incoming[term], prefix[term], prefix[term + 1], null, null, budget);
            return;
        }
        if (factorPart == 3) {
            budget.charge(MAX_WIDTH + 1);
            Arrays.fill(message, 0);
            // At either singleton boundary a term value determines both
            // endpoints. An interval has more than one terminal sum and
            // still needs the ordinary reverse pass on its last term.
            if (term == 0 || term + 1 == f.ids.length && f.rhs == f.minimum) {
                int mask = masks[f.ids[term]];
                budget.charge((term == 0 ? 1L : 3L) * Integer.bitCount(mask));
                for (int bits = mask; bits != 0; bits &= bits - 1) {
                    int v = Integer.numberOfTrailingZeros(bits);
                    int d = f.paths.shift(term, v);
                    if (term == 0) message[v] = adjoint[d];
                    else {
                        message[v] = prefix[term][f.rhs - d];
                        nextAdjoint[f.rhs - d] = incoming[term][v];
                    }
                }
                value = MAX_WIDTH + 1; factorPart = 4; return;
            }
            f.paths.clear(term, nextAdjoint, budget);
            value = 0; factorPart = 4; return;
        }
        int i = f.ids[term];
        if (value <= widths[i]) {
            value = f.paths.advance(term, value, incoming[term], prefix[term], nextAdjoint, adjoint, message, budget);
            return;
        }
        normalize(message, widths[i] + 1); budget.charge(widths[i] + 1L);
        if (rounding != null) {
            // Geometric damping in log coordinates. Per-edge normalizers
            // cancel in both cavity and marginal normalization.
            budget.charge(widths[i] + 1L);
            double[] log = f.logMessages[term];
            // One edge changes the log marginal by exactly its message
            // difference. Later factors in this sweep see the change and
            // no second pass over all edges is necessary.
            boolean update = sequential && branches == 0;
            if (update) budget.charge(widths[i] + 1L);
            for (int v = 0; v <= widths[i]; v++) {
                double old = log[v], fresh = StrictMath.log(Math.max(1e-100, message[v]));
                if (update) {
                    log[v] = (1 - SEQUENTIAL_WEIGHT) * old + SEQUENTIAL_WEIGHT * fresh;
                    logs[i][v] += log[v] - old;
                } else log[v] = .35 * old + .65 * fresh;
            }
        } else {
            for (int v = 0; v <= widths[i]; v++) f.messages[term][v] = .35 * f.messages[term][v] + .65 * message[v];
        }
        double[] swap = adjoint; adjoint = nextAdjoint; nextAdjoint = swap;
        if (--term < 0) { cursor++; factorPart = 0; } else factorPart = 3;
    }

    private void normalize(double[] data, int length) {
        budget.charge(2L * length); double sum = 0;
        for (int v = 0; v < length; v++) sum += data[v];
        if (sum == 0 || !Double.isFinite(sum)) { Arrays.fill(data, 0, length, 1.0 / length); return; }
        for (int v = 0; v < length; v++) data[v] /= sum;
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
            normalize(belief[i], belief[i].length); values[i] = 0;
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
                if (movement >= 1 || sweeps - feedbackAt < ROOT_SWEEPS) sweepsLeft = 1;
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
        if (sequential && sweepsLeft == 0 && correction == 0) {
            sequential = false;
            initialSweeps = sweeps;
            sweeps = 0;
            cursor = factorPart = feedbackAt = 0;
            sweepsLeft = ROOT_SWEEPS;
            phase = RESET;
            return;
        }
        if (sweepsLeft <= 0) sequential = false;
        if (sweepsLeft > 0) {
            // Belief scoring reads the previous collection without changing
            // its domains or messages. A new branch still collects afresh.
            cursor = factorPart = 0;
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
        for (int i = 0; i < masks.length; i++) {
            budget.check(); if (Integer.bitCount(masks[i]) <= 1) continue;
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
        stack.add(new Frame(masks, selected, order, 0)); nextBranch();
    }

    private void reject() { failures++; nextBranch(); }

    private void nextBranch() {
        while (!stack.isEmpty()) {
            budget.check(); int last = stack.size() - 1; Frame f = stack.get(last);
            if (f.next == f.values.length) { stack.remove(last); continue; }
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
            var row = original.get(verifyCursor - lower.length);
            var sum = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.charge(2);
                sum = sum.add(term.getValue().multiply(proposal[term.getKey()]));
            }
            budget.check();
            valid = sum.compareTo(row.upper()) <= 0;
        }
        if (!valid) {
            proposal = null;
            reject();
        } else if (++verifyCursor == lower.length + original.size()) {
            bestUnsatisfied = 0;
            counts = proposal;
            proposal = null;
            close();
        }
    }

    @Override public boolean paused() { return paused; }
    @Override public void resume(long quantum) {
        if (!paused || complete) throw new IllegalStateException("Message search is not paused");
        allowance = Math.min(LIMIT, CountContinuation.deadline(work, quantum, budget)); paused = false;
    }
    long remainingAllowance() { return complete ? 0 : Math.max(0, LIMIT - work); }
    @Override public BigInteger[] counts() { return counts == null ? null : counts.clone(); }
    @Override public boolean matches(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high) {
        return original == rows && Arrays.equals(lower, low) && Arrays.equals(upper, high);
    }
    @Override public long work() { return work; }
    @Override public long progress() { return initialSweeps + sweeps; }
    @Override public void close() {
        complete = true; paused = false;
        if (memory == 0) return;
        budget.note("count_equality_messages", "sweeps=" + progress() + "; branches=" + branches + "; failures=" + failures +
                "; best_unsatisfied=" + bestUnsatisfied + "; witness=" + (counts != null) +
                "; rounding_attempts=" + attempts + "; feedback_sweep=" + feedbackAt);
        if (factors != null) for (Factor f : factors) f.paths.release(budget);
        factors = null; rounding = null; widths = masks = values = null; proposal = null;
        belief = logs = incoming = prefix = null; adjoint = nextAdjoint = message = null; stack = null;
        budget.release(memory); memory = 0;
    }
}
