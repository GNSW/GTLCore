// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Sparse pseudo-Boolean witness search after integer bounds. Propagation keeps
 * exact weighted rows; conflicts explain themselves in terms of decisions and
 * backjump over unrelated choices. A width-one variable is represented
 * by its offset, including in learned literals and independently replayed cuts.
 * Any wider count pinned to its lower end is a trial, never a full proof.
 */
final class CountBoolean implements CountContinuation.WithProof {

    private record Row(int[] variables, BigInteger[] coefficients, BigInteger upper, Integer cardinality, boolean cover) {

        Row(int[] variables, BigInteger[] coefficients, BigInteger upper) {
            this(variables, coefficients, upper, cardinality(coefficients, upper),
                    upper.equals(BigInteger.ONE.negate()) && Arrays.stream(coefficients).allMatch(BigInteger.ONE.negate()::equals));
        }

        private static Integer cardinality(BigInteger[] coefficients, BigInteger upper) {
            int negative = 0;
            for (BigInteger coefficient : coefficients) {
                if (!coefficient.abs().equals(BigInteger.ONE)) return null;
                if (coefficient.signum() < 0) negative++;
            }
            return upper.add(BigInteger.valueOf(negative)).max(BigInteger.ONE.negate())
                    .min(BigInteger.valueOf(coefficients.length + 1L)).intValueExact();
        }
    }

    private final List<ExactLinearProgram.Constraint> original;
    private final List<Row> rows = new ArrayList<>();
    private final List<List<Integer>> affected = new ArrayList<>();
    private final Deque<Integer> queue = new ArrayDeque<>();
    private final BitSet queued = new BitSet();
    private final List<Integer> trail = new ArrayList<>();
    private final PlanningBudget budget;
    private BigInteger[] originalLower, originalUpper;
    private boolean[] active;
    private int[] values, levels;
    private BitSet[] reasons;
    private double[] activity, polarity, positiveActivity, negativeActivity;
    private long memory, work;
    private int rowIndex, level, decisions, conflicts, pinned;
    private boolean complete, infeasible;
    private BigInteger[] counts;
    private int cardinalityRows;
    private CountConflict blockedFace;

    /** Unit-weight Boolean rows need propagation before expensive integer factoring. */
    static boolean preferred(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                             BigInteger[] upper, PlanningBudget budget) {
        int choices = 0;
        for (int i = 0; i < lower.length; i++) {
            budget.check();
            if (lower[i].equals(upper[i])) continue;
            if (!choice(lower[i], upper[i])) return false;
            choices++;
        }
        if (choices == 0) return false;
        for (var row : rows) for (var entry : row.terms().entrySet()) {
            budget.check();
            int id = entry.getKey();
            if (!lower[id].equals(upper[id]) && entry.getValue().abs().compareTo(BigInteger.ONE) > 0) return false;
        }
        return true;
    }

    static boolean choice(BigInteger low, BigInteger high) {
        return high != null && (low.signum() == 0 ? high.equals(BigInteger.ONE) : high.subtract(low).equals(BigInteger.ONE));
    }

    /** Wider positive production counts may be pinned to their mandatory
     * amount to generate a candidate. Keep every width-one count live. */
    static boolean admits(BigInteger[] lower, BigInteger[] upper, PlanningBudget budget) {
        boolean any = false;
        for (int i = 0; i < lower.length; i++) {
            budget.wordOperations(0, 1);
            if (lower[i].equals(upper[i])) continue;
            if (choice(lower[i], upper[i])) any = true;
            else if (upper[i] == null || lower[i].signum() <= 0 || lower[i].compareTo(upper[i]) > 0) return false;
        }
        return any;
    }

    CountBoolean(List<ExactLinearProgram.Constraint> constraints, BigInteger[] lower,
                 BigInteger[] upper, PlanningBudget budget) {
        this.budget = budget;
        // A decision literal is 2*variable+polarity, an index into BitSet.
        if (lower.length > Integer.MAX_VALUE / 2 || !admits(lower, upper, budget) ||
                !reserve(constraints, lower.length)) {
            original = constraints;
            complete = true;
            return;
        }
        // The owner can append cuts while this cursor is running. Freeze
        // the row references so its proof and propagation see one domain.
        original = List.copyOf(constraints);
        originalLower = lower.clone();
        originalUpper = upper.clone();
        active = new boolean[lower.length];
        values = new int[lower.length];
        levels = new int[lower.length];
        reasons = new BitSet[lower.length];
        activity = new double[lower.length];
        polarity = new double[lower.length];
        positiveActivity = new double[lower.length];
        negativeActivity = new double[lower.length];
        Arrays.fill(values, -1);
        for (int i = 0; i < lower.length; i++) {
            affected.add(new ArrayList<>());
            active[i] = choice(lower[i], upper[i]);
            if (!active[i] && !lower[i].equals(upper[i])) pinned++;
        }
    }

    private boolean reserve(List<ExactLinearProgram.Constraint> constraints, int columns) {
        long bytes = 1024L + 192L * constraints.size() + 256L * columns;
        for (var row : constraints) {
            budget.wordOperations(0, 1);
            if ((Long.MAX_VALUE - bytes) / 128 < row.terms().size()) return false;
            bytes += 128L * row.terms().size();
        }
        if (!budget.tryReserveSpare(bytes)) return false;
        memory = bytes;
        return true;
    }

    boolean admitted() { return memory > 0; }

    public boolean step() {
        if (complete) return true;
        charge();
        if (rowIndex < original.size()) {
            var row = original.get(rowIndex++);
            var variables = new ArrayList<Integer>();
            var coefficients = new ArrayList<BigInteger>();
            BigInteger upper = row.upper();
            for (var term : row.terms().entrySet()) {
                charge();
                int id = term.getKey();
                if (originalLower[id].signum() != 0) upper = upper.subtract(term.getValue().multiply(originalLower[id]));
                if (active[id] && term.getValue().signum() != 0) {
                    variables.add(id);
                    coefficients.add(term.getValue());
                    // Complementary sources remain one decision after compiling
                    // them. Score its strongest literal, not their summed degree.
                    if (term.getValue().signum() > 0) positiveActivity[id] += 1.0 / Math.max(1, row.terms().size());
                    else negativeActivity[id] += 1.0 / Math.max(1, row.terms().size());
                    activity[id] = Math.max(positiveActivity[id], negativeActivity[id]);
                    polarity[id] -= term.getValue().signum() / (double) Math.max(1, row.terms().size());
                }
            }
            add(new Row(variables.stream().mapToInt(Integer::intValue).toArray(),
                    coefficients.toArray(BigInteger[]::new), upper));
            return false;
        }
        if (!queue.isEmpty()) {
            int id = queue.removeFirst();
            queued.clear(id);
            propagate(rows.get(id));
            return complete;
        }
        int next = -1;
        for (int i = 0; i < values.length; i++) {
            charge();
            if (active[i] && values[i] < 0 && (next < 0 || activity[i] > activity[next])) next = i;
        }
        int required = -1, smallest = Integer.MAX_VALUE;
        for (Row row : rows) {
            // Branch on the most constrained unmet positive clause. This is
            // also the exact-cover choice exposed by saturated resource rows.
            budget.wordOperations(0, 1);
            if (!row.cover())
                continue;
            int live = 0, candidate = -1;
            boolean satisfied = false;
            for (int id : row.variables()) {
                charge();
                if (values[id] == 1) {
                    satisfied = true;
                    break;
                }
                if (values[id] < 0) {
                    live++;
                    if (candidate < 0 || activity[id] > activity[candidate] || activity[id] == activity[candidate] && id < candidate) candidate = id;
                }
            }
            // Equal domain sizes still differ in how strongly they constrain
            // the rest of the model. Taking the first row here discarded the
            // conflict/activity score and made shared-resource contradictions
            // depend on the input recipe order.
            if (!satisfied && candidate >= 0 && (live < smallest || live == smallest &&
                    (required < 0 || activity[candidate] > activity[required] ||
                            activity[candidate] == activity[required] && candidate < required))) {
                smallest = live;
                required = candidate;
            }
        }
        if (required >= 0) next = required;
        if (next >= 0) {
            level++;
            decisions++;
            int value = required >= 0 || polarity[next] >= 0 ? 1 : 0;
            BitSet reason = new BitSet();
            reason.set(2 * next + value);
            assign(next, value, reason);
            return complete;
        }
        BigInteger[] candidate = originalLower.clone();
        for (int i = 0; i < candidate.length; i++) if (values[i] == 1) candidate[i] = originalUpper[i];
        // Check the untouched model, including every coupled resource row.
        for (var row : original) {
            BigInteger sum = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                charge();
                sum = sum.add(term.getValue().multiply(candidate[term.getKey()]));
            }
            if (sum.compareTo(row.upper()) > 0) throw new IllegalStateException("Boolean count witness violates original row");
        }
        counts = candidate;
        return finish("witness");
    }

    private void propagate(Row row) {
        if (row.cardinality() != null) {
            propagateCardinality(row);
            return;
        }
        BigInteger minimum = BigInteger.ZERO;
        BitSet explanation = new BitSet();
        for (int i = 0; i < row.variables().length; i++) {
            charge();
            int id = row.variables()[i], value = values[id];
            BigInteger coefficient = row.coefficients()[i];
            minimum = minimum.add(value < 0 ? coefficient.min(BigInteger.ZERO) : coefficient.multiply(BigInteger.valueOf(value)));
            // Only assignments raising the optimistic minimum need explaining.
            if (value >= 0 && value == (coefficient.signum() > 0 ? 1 : 0)) explanation.or(reasons[id]);
        }
        BigInteger slack = row.upper().subtract(minimum);
        if (slack.signum() < 0) {
            learn(conflictReason(row));
            return;
        }
        for (int i = 0; i < row.variables().length; i++) {
            charge();
            int id = row.variables()[i];
            BigInteger coefficient = row.coefficients()[i];
            if (values[id] < 0 && coefficient.abs().compareTo(slack) > 0 &&
                    !assign(id, coefficient.signum() > 0 ? 0 : 1, explanation)) return;
        }
    }

    private void propagateCardinality(Row row) {
        int trueCount = 0;
        BitSet explanation = new BitSet();
        for (int i = 0; i < row.variables().length; i++) {
            charge();
            int id = row.variables()[i];
            if (values[id] == (row.coefficients()[i].signum() > 0 ? 1 : 0)) {
                trueCount++;
                explanation.or(reasons[id]);
            }
        }
        if (trueCount > row.cardinality()) {
            learn(conflictReason(row));
            return;
        }
        if (trueCount != row.cardinality()) return;
        for (int i = 0; i < row.variables().length; i++) {
            charge();
            int id = row.variables()[i];
            if (values[id] < 0 && !assign(id, row.coefficients()[i].signum() > 0 ? 0 : 1, explanation)) return;
        }
    }

    /** A subset of expensive assignments already suffices to violate this row. */
    private BitSet conflictReason(Row row) {
        BigInteger minimum = BigInteger.ZERO;
        List<Integer> expensive = new ArrayList<>();
        for (int i = 0; i < row.variables().length; i++) {
            charge();
            BigInteger coefficient = row.coefficients()[i];
            minimum = minimum.add(coefficient.min(BigInteger.ZERO));
            if (values[row.variables()[i]] == (coefficient.signum() > 0 ? 1 : 0)) expensive.add(i);
        }
        expensive.sort(Comparator.<Integer, BigInteger>comparing(i -> row.coefficients()[i].abs()).reversed()
                .thenComparingInt(i -> reasons[row.variables()[i]].cardinality()));
        BitSet reason = new BitSet();
        for (int i : expensive) {
            if (minimum.compareTo(row.upper()) > 0) break;
            charge();
            minimum = minimum.add(row.coefficients()[i].abs());
            reason.or(reasons[row.variables()[i]]);
        }
        return reason;
    }

    private boolean assign(int variable, int value, BitSet explanation) {
        // Base workspace covers the trail and reference arrays. Allocate only
        // the words retained by this assignment until its backjump.
        long bytes = 8L * ((explanation.length() + 63L) >>> 6);
        if (bytes != 0 && !budget.tryReserveSpare(bytes)) {
            finish("reason_memory");
            return false;
        }
        memory += bytes;
        values[variable] = value;
        levels[variable] = level;
        reasons[variable] = (BitSet) explanation.clone();
        trail.add(variable);
        budget.wordOperations(0, affected.get(variable).size());
        affected.get(variable).forEach(this::enqueue);
        return true;
    }

    private void learn(BitSet explanation) {
        conflicts++;
        if (explanation.isEmpty()) {
            // The empty explanation closes the searched Boolean domain. Only
            // a full domain (no trial-fixed positive counts) closes this branch
            // of the original integer model as well.
            infeasible = pinned == 0;
            if (!infeasible && budget.tryReserveSpare(128L + 576L * pinned)) {
                memory += 128L + 576L * pinned;
                blockedFace = new CountConflict(guards());
            }
            finish(infeasible ? "proven_infeasible" : "candidate_face_blocked");
            return;
        }
        long bytes = 192L + 128L * explanation.cardinality();
        if (rows.size() == Integer.MAX_VALUE - 8 || !budget.tryReserveSpare(bytes)) {
            finish("memory_limit");
            return;
        }
        memory += bytes;
        int highest = 0, previous = 0, ones = 0, index = 0;
        int[] variables = new int[explanation.cardinality()];
        BigInteger[] coefficients = new BigInteger[variables.length];
        for (int bit = explanation.nextSetBit(0); bit >= 0; bit = explanation.nextSetBit(bit + 1)) {
            charge();
            int id = bit / 2, at = levels[id];
            if (at > highest) {
                previous = highest;
                highest = at;
            } else if (at > previous) previous = at;
            variables[index] = id;
            coefficients[index++] = (bit & 1) == 1 ? BigInteger.ONE : BigInteger.ONE.negate();
            ones += bit & 1;
            activity[id] += 1;
        }
        // Explanations contain decisions only, hence at most one per level.
        // Keep unrelated earlier decisions; the learned row forces the last
        // relevant choice in the opposite direction after the backjump.
        level = previous;
        while (!trail.isEmpty() && levels[trail.get(trail.size() - 1)] > level) {
            int id = trail.remove(trail.size() - 1);
            values[id] = -1;
            levels[id] = 0;
            long released = 8L * ((reasons[id].length() + 63L) >>> 6);
            memory -= released;
            budget.release(released);
            reasons[id] = null;
            affected.get(id).forEach(this::enqueue);
        }
        add(new Row(variables, coefficients, BigInteger.valueOf(ones - 1L)));
    }

    private void add(Row row) {
        int id = rows.size();
        if (row.cardinality() != null) cardinalityRows++;
        rows.add(row);
        for (int variable : row.variables()) affected.get(variable).add(id);
        enqueue(id);
    }

    private void enqueue(int row) {
        if (!queued.get(row)) {
            queued.set(row);
            queue.addLast(row);
        }
    }

    private void charge() {
        budget.check();
        work++;
    }

    private List<ExactLinearProgram.Constraint> guards() {
        var guards = new ArrayList<ExactLinearProgram.Constraint>(2 * pinned);
        if (pinned != 0) for (int i = 0; i < values.length; i++) {
            if (!active[i] && !originalLower[i].equals(originalUpper[i])) {
                guards.add(CountConflict.bound(i, originalLower[i], false));
                guards.add(CountConflict.bound(i, originalLower[i], true));
            }
        }
        return guards;
    }

    /** Learned rows are already the compact journal. Decode them in original
     * coordinates only when an archive actually wants the certificate. */
    private void export(CountProof.Export sink, String detail) {
        int learned = rows.size() - original.size();
        long scopeRows = original.size() + 2L * values.length;
        if (learned < 0 || scopeRows > Integer.MAX_VALUE ||
                !sink.prepareCertificate(values.length, (int) scopeRows, learned, scopeRows + learned)) return;
        long literals = 2L * pinned * learned;
        for (int i = original.size(); i < rows.size(); i++) literals += rows.get(i).variables().length;
        if (!sink.prepare(literals, 352L * literals)) return;
        var scope = new ArrayList<>(original);
        for (int i = 0; i < values.length; i++) {
            scope.add(CountConflict.bound(i, originalLower[i], true));
            scope.add(CountConflict.bound(i, originalUpper[i], false));
        }
        var proof = new ArrayList<CountConflict>(learned);
        var guards = guards();
        for (int i = original.size(); i < rows.size(); i++) {
            budget.checkpoint();
            var row = rows.get(i);
            var premises = new ArrayList<>(guards);
            for (int j = 0; j < row.variables().length; j++) {
                int id = row.variables()[j];
                boolean one = row.coefficients()[j].signum() > 0;
                premises.add(CountConflict.bound(id, one ? originalUpper[id] : originalLower[id], one));
            }
            proof.add(new CountConflict(premises));
        }
        sink.addCertificate("boolean_domain:" + detail, values.length, scope, proof, null, infeasible);
    }

    private boolean finish(String detail) {
        complete = true;
        budget.exportProof(sink -> export(sink, detail));
        budget.note("count_boolean", detail + "; variables=" + values.length + "; rows=" + original.size() +
                "; cardinality_rows=" + cardinalityRows +
                "; trial_counts=" + pinned + "; decisions=" + decisions + "; learned=" + conflicts + "; work=" + work);
        return true;
    }

    public BigInteger[] counts() {
        return counts == null ? null : counts.clone();
    }

    List<CountConflict> learnedConflicts() {
        // Individual nogoods only describe this internal face. When it
        // closes, its full guard subsumes every one of them.
        return blockedFace == null ? List.of() : List.of(blockedFace);
    }

    @Override
    public boolean infeasible() {
        return complete && infeasible;
    }

    public long work() { return work; }
    public long progress() { return conflicts; }
    public boolean matches(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high) {
        return original.equals(rows) && Arrays.equals(originalLower, low) && Arrays.equals(originalUpper, high);
    }

    @Override
    public void close() {
        complete = true;
        budget.release(memory);
        memory = 0;
    }
}
