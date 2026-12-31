// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.LongConsumer;

/** BMC plus k-induction strengthened by a checked nonincreasing token-sum invariant. */
final class CountInduction<K> implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    record Problem(List<BigInteger> initial, List<BigInteger> goal,
                   List<List<BigInteger>> inputs, List<List<BigInteger>> outputs) {

        Problem {
            initial = List.copyOf(initial);
            goal = List.copyOf(goal);
            inputs = inputs.stream().map(List::copyOf).toList();
            outputs = outputs.stream().map(List::copyOf).toList();
        }
    }

    record Proof(Problem problem, int depth, boolean paddedStep,
                 CountProof.Certificate base, CountProof.Certificate induction) {}

    // A step certificate has (depth+1) markings, depth choices of one
    // action and depth vectors selecting an unmet goal at each predecessor.
    // CGPA-E padded both queries and encoded depth as a length bounded by 6.
    static int maximumDepth(Problem problem, boolean paddedStep) {
        return paddedStep ? 6 : maximumDepth(problem.initial().size(), problem.inputs().size());
    }

    private static int maximumDepth(int keys, int recipes) {
        if (keys <= 0 || keys > CountProof.MAX_VARIABLES) return 0;
        return (int) ((CountProof.MAX_VARIABLES - keys) / (2L * keys + recipes + 1));
    }

    private final List<GraphRecipe<K>> recipes;
    private final List<K> keys;
    private final List<BigInteger> initial, goal;
    private final List<List<BigInteger>> inputs = new ArrayList<>(), outputs = new ArrayList<>();
    private final PlanningBudget budget;
    private Problem problem;
    private long work, memory, proofMemory, encodingMemory, effectTerms;
    private int depth = 1;
    private boolean induction;
    private Encoding encoding;
    private CountLcg search;
    private CountProof.Certificate base;
    private Proof proof;
    private PlanStep witness;
    private BackwardCoverability.Result result;

    CountInduction(List<GraphRecipe<K>> recipes, List<K> keys, List<BigInteger> initial, List<BigInteger> goal,
                   PlanningBudget budget) {
        this.recipes = recipes;
        this.keys = keys;
        this.initial = initial;
        this.goal = goal;
        this.budget = budget;
        if (maximumDepth(keys.size(), recipes.size()) == 0 || initial.size() != keys.size() ||
                goal.size() != keys.size()) result = BackwardCoverability.Result.UNKNOWN;
    }

    // One original transition at a time. Charge the dense token references
    // and the nonzero quantities before they become part of the certificate.
    private boolean capture() {
        int n = keys.size();
        if (memory == 0) {
            long bytes = 512L + 24L * n + 64L * recipes.size();
            // Even an immediate base witness needs the dense problem, its
            // depth-one rows and LCG's index at the same time. This lower
            // bound ignores all nonzero inputs and transition effects.
            var first = shape();
            long minimum = bytes + recipes.size() * (192L + 16L * n) + first.bytes() +
                    CountLcg.workspaceBytes(first.variables(), first.rows(), first.terms());
            if (minimum > budget.availableBytes() || !budget.tryReserveSpare(bytes))
                return finish(BackwardCoverability.Result.UNKNOWN);
            memory = bytes;
            for (int i = 0; i < n; i++) {
                budget.check();
                if (initial.get(i).signum() < 0 || goal.get(i).signum() < 0)
                    return finish(BackwardCoverability.Result.UNKNOWN);
            }
        }
        if (inputs.size() == recipes.size()) {
            problem = new Problem(initial, goal, inputs, outputs);
            return false;
        }
        var rule = recipes.get(inputs.size());
        long bytes = 192L + 16L * n + 96L * (rule.inputs().size() + (long) rule.outputs().size());
        if (rule.batchSensitiveInputs() || !budget.tryReserveSpare(bytes)) return finish(BackwardCoverability.Result.UNKNOWN);
        memory += bytes;
        var before = new ArrayList<BigInteger>(n);
        var after = new ArrayList<BigInteger>(n);
        for (K key : keys) {
            budget.check();
            var in = BigInteger.valueOf(rule.inputs().getOrDefault(key, 0L));
            var out = BigInteger.valueOf(rule.outputs().getOrDefault(key, 0L));
            before.add(in);
            after.add(out);
            if (!in.equals(out)) effectTerms += 2;
            if (in.signum() != 0) effectTerms++;
        }
        if (!nonIncreasing(before, after, budget::charge)) return finish(BackwardCoverability.Result.UNKNOWN);
        inputs.add(List.copyOf(before));
        outputs.add(List.copyOf(after));
        return false;
    }

    private static boolean nonIncreasing(List<BigInteger> before, List<BigInteger> after, LongConsumer cost) {
        BigInteger delta = BigInteger.ZERO;
        for (int i = 0; i < before.size(); i++) {
            cost.accept(1);
            var in = before.get(i);
            var out = after.get(i);
            if (in.signum() < 0 || out.signum() < 0) return false;
            delta = delta.add(out.subtract(in));
        }
        return delta.signum() <= 0;
    }

    private record Shape(int variables, int rows, long terms) {
        long bytes() { return 1024L + 32L * variables + 224L * rows + 192L * terms; }
    }

    private Shape shape() {
        long n = keys.size(), choices = recipes.size() + 1L;
        long variables = n + depth * (n + choices + (induction ? n : 0));
        long rows = depth + 1L + depth * (2 + 3 * n + (induction ? 1 + n : 0)) + n;
        long terms = (depth + 2L) * n + depth * (2 * choices + 5 * n + effectTerms + (induction ? 3 * n : 0));
        return new Shape(Math.toIntExact(variables), Math.toIntExact(rows), terms);
    }

    boolean step() {
        if (result != null) return true;
        long before = budget.threadTicks();
        try {
            budget.check();
            if (problem == null) return capture();
            if (encoding == null) {
                if (depth > maximumDepth(problem, false)) return finish(BackwardCoverability.Result.UNKNOWN);
                long bytes = shape().bytes();
                if (!budget.tryReserveSpare(bytes)) return finish(BackwardCoverability.Result.UNKNOWN);
                encodingMemory = bytes;
                encoding = new Encoding(problem, depth, !induction, false, budget::charge);
            }
            if (search == null) {
                if (!encoding.step()) return false;
                search = new CountLcg(encoding.rows, encoding.low, encoding.high, budget, true);
            }
            if (!search.step()) return false;
            var assignment = search.counts();
            boolean closed = search.infeasible();
            if (!induction && assignment != null) {
                List<PlanStep> path = new ArrayList<>();
                var stock = new ArrayList<>(problem.initial());
                for (int t = 0; t < depth; t++) {
                    int selected = -1;
                    budget.charge(recipes.size() + 1L);
                    for (int r = 0; r <= recipes.size(); r++) if (assignment[encoding.start + t * (recipes.size() + 1) + r].signum() > 0) {
                        if (selected >= 0) throw new IllegalStateException("Multiple induction firings");
                        selected = r;
                    }
                    if (selected < 0) throw new IllegalStateException("Missing induction firing");
                    if (selected == recipes.size()) continue;
                    for (int k = 0; k < stock.size(); k++) {
                        budget.check();
                        if (stock.get(k).compareTo(problem.inputs().get(selected).get(k)) < 0) throw new IllegalStateException("Induction prefix unavailable");
                        stock.set(k, stock.get(k).subtract(problem.inputs().get(selected).get(k)).add(problem.outputs().get(selected).get(k)));
                    }
                    path.add(PlanStep.batch(recipes.get(selected).id(), BigInteger.ONE));
                }
                for (int k = 0; k < stock.size(); k++) if (stock.get(k).compareTo(problem.goal().get(k)) < 0) throw new IllegalStateException("Induction target unavailable");
                witness = new PlanStep.Sequence(path);
                return finish(BackwardCoverability.Result.WITNESS);
            }
            if (!closed && assignment == null) return finish(BackwardCoverability.Result.UNKNOWN);
            if (!induction) {
                base = search.certificate();
                if (base == null) return finish(BackwardCoverability.Result.UNKNOWN);
                releaseEncoding();
                long bytes = CountProof.ArchiveSize.MANUAL.certificate(base);
                if (!budget.tryReserveSpare(bytes)) return finish(BackwardCoverability.Result.UNKNOWN);
                proofMemory = bytes;
                induction = true;
            } else if (closed) {
                var candidate = new Proof(problem, depth, false, base, search.certificate());
                if (CountProof.replay(candidate, budget, CountInduction::verify) == CountProof.Verdict.VERIFIED) {
                    budget.exportProof(sink -> sink.add(candidate));
                    proof = candidate;
                    return finish(BackwardCoverability.Result.CLOSED);
                }
                return finish(BackwardCoverability.Result.UNKNOWN);
            } else {
                // A genuine cycle before the first goal yields step
                // counterexamples of arbitrary length by repeating the
                // cycle and taking suffixes. It need not be reachable.
                if (repeats(assignment)) return finish(BackwardCoverability.Result.UNKNOWN);
                depth++;
                induction = false;
                base = null;
                budget.release(proofMemory);
                proofMemory = 0;
                releaseEncoding();
            }
            return false;
        } finally {
            work += charges.add(budget, before);
        }
    }

    private boolean repeats(BigInteger[] assignment) {
        var trajectory = Arrays.asList(assignment);
        var seen = new HashSet<List<BigInteger>>();
        for (int t = 0; t < depth; t++) {
            budget.charge(keys.size());
            if (!seen.add(trajectory.subList(t * keys.size(), (t + 1) * keys.size()))) return true;
        }
        return false;
    }

    private void releaseEncoding() {
        if (search != null) search.close();
        search = null;
        encoding = null;
        budget.release(encodingMemory);
        encodingMemory = 0;
    }

    /** Generate the same ordered rows for the solver and the independent
     * scope check. During replay only the current group of rows is live. */
    private static final class Encoding {
        final Problem p;
        final boolean base;
        final LongConsumer charged;
        final int n, m, depth, start, safe;
        final BigInteger total;
        final BigInteger[] low, high;
        final List<ExactLinearProgram.Constraint> rows = new ArrayList<>();
        int sumTime, t, place = -1;

        Encoding(Problem p, int depth, boolean base, boolean paddedStep, LongConsumer charged) {
            this.p = p;
            this.base = base;
            this.depth = depth;
            this.charged = charged;
            n = p.initial().size();
            m = p.inputs().size();
            start = (depth + 1) * n;
            safe = start + depth * (m + 1);
            int variables = safe + (base ? 0 : depth * n);
            charged.accept(variables + n);
            total = p.initial().stream().reduce(BigInteger.ZERO, BigInteger::add);
            low = new BigInteger[variables];
            high = new BigInteger[variables];
            Arrays.fill(low, BigInteger.ZERO);
            Arrays.fill(high, BigInteger.ONE);
            Arrays.fill(high, 0, start, total);
            if (base) {
                // Padding covers all prefixes of length at most depth.
                for (int k = 0; k < n; k++) low[k] = high[k] = p.initial().get(k);
            } else if (!paddedStep) {
                // A shortest first hit never waits. Permit each actual
                // transition as soon as a nonzero effect is seen below.
                // Identity arcs and padding stay disabled in this query.
                Arrays.fill(high, start, safe, BigInteger.ZERO);
            }
        }

        boolean step() {
            if (sumTime <= depth) {
                charged.accept(n);
                var sum = new TreeMap<Integer, BigInteger>();
                for (int k = 0; k < n; k++) sum.put(sumTime * n + k, BigInteger.ONE);
                rows.add(new ExactLinearProgram.Constraint(sum, total));
                sumTime++;
            } else if (t == depth) {
                charged.accept(n);
                for (int k = 0; k < n; k++) rows.add(new ExactLinearProgram.Constraint(
                        Map.of(depth * n + k, BigInteger.ONE.negate()), p.goal().get(k).negate()));
                return true;
            } else if (place < 0) {
                charged.accept(m + 1L);
                var one = new TreeMap<Integer, BigInteger>();
                for (int r = 0; r <= m; r++) one.put(start + t * (m + 1) + r, BigInteger.ONE);
                equality(rows, one, BigInteger.ONE);
                place = 0;
            } else if (place < n) {
                int k = place++;
                charged.accept(1);
                var effect = new TreeMap<Integer, BigInteger>();
                var enabled = new TreeMap<Integer, BigInteger>();
                effect.put((t + 1) * n + k, BigInteger.ONE);
                effect.put(t * n + k, BigInteger.ONE.negate());
                enabled.put(t * n + k, BigInteger.ONE.negate());
                for (int r = 0; r < m; r++) {
                    charged.accept(1);
                    int id = start + t * (m + 1) + r;
                    BigInteger in = p.inputs().get(r).get(k), delta = in.subtract(p.outputs().get(r).get(k));
                    if (delta.signum() != 0) {
                        effect.put(id, delta);
                        high[id] = BigInteger.ONE;
                    }
                    if (in.signum() != 0) enabled.put(id, in);
                }
                equality(rows, effect, BigInteger.ZERO);
                rows.add(new ExactLinearProgram.Constraint(enabled, BigInteger.ZERO));
            } else {
                if (!base) belowGoal();
                place = -1;
                t++;
            }
            return false;
        }

        private void belowGoal() {
            charged.accept(n);
            var absent = new TreeMap<Integer, BigInteger>();
            for (int k = 0; k < n; k++) {
                int id = safe + t * n + k;
                if (p.goal().get(k).signum() == 0) {
                    high[id] = BigInteger.ZERO;
                    continue;
                }
                absent.put(id, BigInteger.ONE.negate());
                BigInteger limit = p.goal().get(k).subtract(BigInteger.ONE), bigM = total.subtract(limit).max(BigInteger.ZERO);
                var terms = new TreeMap<Integer, BigInteger>();
                terms.put(t * n + k, BigInteger.ONE);
                if (bigM.signum() > 0) terms.put(id, bigM);
                rows.add(new ExactLinearProgram.Constraint(terms, limit.add(bigM)));
            }
            rows.add(new ExactLinearProgram.Constraint(absent, BigInteger.ONE.negate()));
        }
    }

    private static void equality(List<ExactLinearProgram.Constraint> rows, Map<Integer, BigInteger> terms, BigInteger value) {
        rows.add(new ExactLinearProgram.Constraint(terms, value));
        var opposite = new TreeMap<Integer, BigInteger>();
        terms.forEach((id, v) -> opposite.put(id, v.negate()));
        rows.add(new ExactLinearProgram.Constraint(opposite, value.negate()));
    }

    static CountProof.Verdict verify(Proof proof, long maximumWork, LongConsumer charged) {
        if (maximumWork <= 0) return CountProof.Verdict.INCOMPLETE;
        if (proof == null || proof.depth() < 1 || proof.problem() == null ||
                proof.depth() > maximumDepth(proof.problem(), proof.paddedStep()) ||
                proof.base() == null || proof.induction() == null ||
                !proof.base().closed() || !proof.induction().closed()) return CountProof.Verdict.INVALID;
        var p = proof.problem();
        int n = p.initial().size(), m = p.inputs().size();
        if (n < 1 || p.goal().size() != n || m != p.outputs().size() ||
                proof.paddedStep() && (n > 12 || m > 16)) return CountProof.Verdict.INVALID;
        long[] left = { maximumWork };
        LongConsumer cost = units -> {
            CountProof.charge(left, units);
            charged.accept(units);
        };
        try {
            for (int k = 0; k < n; k++) {
                cost.accept(2);
                if (p.initial().get(k).signum() < 0 || p.goal().get(k).signum() < 0)
                    return CountProof.Verdict.INVALID;
            }
            for (int r = 0; r < m; r++) {
                var before = p.inputs().get(r);
                var after = p.outputs().get(r);
                cost.accept(1);
                if (before.size() != n || after.size() != n || !nonIncreasing(before, after, cost))
                    return CountProof.Verdict.INVALID;
            }
            var base = verifyPart(proof, true, left, cost);
            if (base != CountProof.Verdict.VERIFIED) return base;
            return verifyPart(proof, false, left, cost);
        } catch (CountProof.CheckLimit limit) {
            return CountProof.Verdict.INCOMPLETE;
        }
    }

    private static CountProof.Verdict verifyPart(Proof pair, boolean base, long[] left, LongConsumer cost) {
        var proof = base ? pair.base() : pair.induction();
        var model = new Encoding(pair.problem(), pair.depth(), base, pair.paddedStep(), cost);
        if (proof.variables() != model.low.length) return CountProof.Verdict.INVALID;
        var given = proof.axioms().iterator();
        boolean done;
        do {
            done = model.step();
            for (var row : model.rows) {
                cost.accept(1L + row.terms().size());
                if (!given.hasNext()) return CountProof.Verdict.INVALID;
                var actual = given.next();
                if (!row.upper().equals(actual.upper()) || !row.terms().equals(actual.terms()))
                    return CountProof.Verdict.INVALID;
            }
            model.rows.clear();
        } while (!done);
        for (int j = 0; j < model.low.length; j++) {
            cost.accept(2);
            if (!given.hasNext() || !given.next().equals(new CountProof.Row(Map.of(j, BigInteger.ONE.negate()),
                    model.low[j].negate())) || !given.hasNext() ||
                    !given.next().equals(new CountProof.Row(Map.of(j, BigInteger.ONE), model.high[j])))
                return CountProof.Verdict.INVALID;
        }
        if (given.hasNext()) return CountProof.Verdict.INVALID;
        return CountProof.verify(proof, left[0], cost);
    }

    private boolean finish(BackwardCoverability.Result value) {
        result = value;
        budget.note("count_k_induction", value + "; depth=" + depth + "; base_and_step=" + (proof != null) + "; work=" + work);
        return true;
    }

    BackwardCoverability.Result result() {
        return result;
    }

    PlanStep witness() {
        return witness;
    }

    Proof proof() {
        return proof;
    }

    @Override
    public void close() {
        releaseEncoding();
        budget.release(memory + proofMemory);
        memory = proofMemory = 0;
    }
}
