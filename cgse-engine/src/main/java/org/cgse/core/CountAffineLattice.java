// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static org.cgse.core.CountLatticeBasis.bounded;
/**
 * Candidate-only integer affine elimination followed by exact LLL/nearest-plane repair.
 * No floating tolerances, native dependency, or negative conclusion escapes this strategy.
 */
final class CountAffineLattice implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final boolean lowerFirst;
    private BigInteger[] targetHint;
    private boolean interiorKernel;

    /** Only for an optional projected witness. Give its remaining work
     * to the shared-resource kernel after the first nearest trial. */
    CountAffineLattice interior(BigInteger[] target) {
        interiorKernel = true;
        targetHint = target;
        return this;
    }

    private final List<ExactLinearProgram.Constraint> equations = new ArrayList<>();
    private final Map<ExactLinearProgram.Constraint, ExactLinearProgram.Constraint> oppositeFaces = new HashMap<>();
    final CountLatticeBasis lattice;
    private BigInteger[] counts, repairPoint;
    private int equation, attempt, trialFaces, equationLimit, exactEquations, faceAttempt, exactEliminations;
    private long work, memory;
    private enum Phase { INDEX, INTERSECT, CONTRACT, REDUCE, ROUND, REPAIR, ALTERNATIVE }
    private Phase phase = Phase.INDEX;
    private boolean complete;
    private ExactLinearProgram.Constraint intersectRow;
    private BigInteger intersectRhs;
    private BigInteger[] intersectValues;
    private int intersectColumn;
    private boolean intersectTrial, intersectExpanded;
    private long checkpoints;
    private CountKernelSearch kernel;
    private boolean strengthened;
    private long alternative;
    private boolean enumerating;
    private AnytimeQueue recovery;
    private CountLatticeEnumeration enumeration;

    CountAffineLattice(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                       BigInteger[] upper, PlanningBudget budget) {
        this(rows, lower, upper, budget, false);
    }

    CountAffineLattice(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                       BigInteger[] upper, PlanningBudget budget, boolean lowerFirst) {
        this.rows = rows;
        this.lower = lower;
        this.upper = upper;
        this.budget = budget;
        lattice = new CountLatticeBasis(budget);
        this.lowerFirst = lowerFirst;
        complete = lower.length != upper.length;
    }

    boolean step() {
        if (complete) return true;
        budget.checkpoint();
        long before = budget.threadTicks();
        try {
            // The projection/enumeration owns its work. Forwarding a
            // child yield must not cost a search step or shift its next
            // deadline when the owner is resumed with smaller grants.
            if (phase != Phase.REPAIR) charge();
            if (phase == Phase.INDEX) {
                prepare();
            } else if (phase == Phase.INTERSECT) {
                if (equation < equationLimit) {
                    if (intersectRow == null) {
                        int index = equation;
                        if (index >= exactEquations) index = exactEquations + Math.floorMod(index - exactEquations + faceAttempt, trialFaces);
                        var row = equations.get(index);
                        if (faceAttempt % 2 != 0) row = oppositeFaces.getOrDefault(row, row);
                        beginIntersection(row, index >= exactEquations);
                    } else intersectStep();
                } else if (lattice.columns.size() <= 1) {
                    interval();
                    return finish();
                } else {
                    lattice.begin();
                    phase = Phase.REDUCE;
                }
            } else if (phase == Phase.REDUCE || phase == Phase.CONTRACT) {
                switch (lattice.step()) {
                    case DECLINED -> beginKernel();
                    case READY -> {
                        if (phase == Phase.CONTRACT) {
                            lattice.point = nearestPoint();
                            lattice.releaseFactors();
                            phase = Phase.INTERSECT;
                        } else phase = Phase.ROUND;
                    }
                    case REDUCING -> { }
                }
            } else if (phase == Phase.ROUND) {
                nearest();
                if (counts != null) return finish();
                if (interiorKernel) beginKernel();
                else if (++attempt == (lowerFirst ? 1 : 9)) {
                    if (!lowerFirst && !strengthened) {
                        // Preserve the cheap ordinary LLL/nearest attempts.
                        // Only their failure admits a stronger retained pass.
                        strengthened = true;
                        lattice.strengthen();
                        attempt = 0;
                        phase = Phase.REDUCE;
                    } else beginKernel();
                }
            } else if (phase == Phase.ALTERNATIVE) {
                nearest();
                alternative++; checkpoints++;
                if (counts != null || !hasAlternative()) return complete = true;
            } else if (recover()) return finish();
            return complete;
        } catch (CountLatticeBasis.LocalLimit | ExactRational.PrecisionLimit limit) {
            // Arithmetic/precision refusal is terminal, never a resumable
            // partially changed factorization or an infeasibility proof.
            return complete = true;
        } finally { work += charges.add(budget, before); }
    }

    private Map<ExactLinearProgram.RowKey, BigInteger> known;
    private Set<ExactLinearProgram.RowKey> used;
    private int scanning, scanned, free, weightedEquations;
    private boolean exactWeighted;

    // Scope is the caller's immutable model. Index a row at a time so a
    // large sparse instance can yield before we allocate a dense basis.
    private void prepare() {
        if (known == null) {
            long bytes = 256L + 224L * rows.size();
            if (!budget.tryReserve(bytes)) { complete = true; return; }
            memory = bytes;
            known = new HashMap<>();
            used = new HashSet<>();
        }
        if (scanning == 0) {
            if (scanned < lower.length) {
                int i = scanned++;
                if (upper[i] == null || lower[i].compareTo(upper[i]) > 0) complete = true;
                else if (!lower[i].equals(upper[i])) free++;
                return;
            }
            if (free == 0) { complete = true; return; }
            scanning++; scanned = 0;
        }
        if (scanned < rows.size()) {
            var row = rows.get(scanned++);
            if (scanning == 1) known.merge(row.key(), row.upper(), BigInteger::min);
            else indexEquation(row);
            return;
        }
        if (scanning == 2) {
            exactEquations = equations.size();
            exactWeighted = weightedEquations >= 2;
        }
        if (++scanning <= 4) { scanned = 0; return; }
        known = null; used = null;
        // This proposal targets coupled non-unit rows. Unit choices are
        // already represented directly by the grouped-domain engines.
        if (weightedEquations < 2) { complete = true; return; }
        long bytes;
        try {
            // Each basis coordinate is bounded to 512 bits. Reserve dense
            // reference and BigInteger storage plus scratch for transforms.
            // Gram factors are charged separately as rows are projected.
            long column = 192L * lower.length + 128L + 8L * ((lower.length + 63L) / 64);
            bytes = Math.addExact(8192L + 2048L * lower.length, Math.multiplyExact(column, free));
        } catch (ArithmeticException overflow) { complete = true; return; }
        if (!budget.tryReserve(bytes)) { complete = true; return; }
        memory += bytes;
        equationLimit = exactWeighted ? exactEquations : equations.size();
        reset();
    }

    private void indexEquation(ExactLinearProgram.Constraint row) {
        var terms = row.terms();
        if (terms.isEmpty()) {
            if (row.upper().signum() < 0) complete = true;
            return;
        }
        var key = row.key();
        if (used.contains(key)) return;
        boolean weighted = weighted(row);
        if (scanning > 2 && (terms.size() < 2 || !weighted)) return;
        if (scanning == 4) {
            for (var value : terms.values()) {
                charge();
                if (value.signum() >= 0) return;
            }
        } else {
            long bytes = 128L + 144L * terms.size();
            if (!budget.tryReserve(bytes)) { complete = true; return; }
            var opposite = new TreeMap<Integer, BigInteger>();
            try {
                for (var term : terms.entrySet()) {
                    charge();
                    opposite.put(term.getKey(), term.getValue().negate());
                }
                var reverseKey = new ExactLinearProgram.RowKey(opposite);
                var reverse = known.get(reverseKey);
                if (reverse == null) return;
                int gap = row.upper().compareTo(reverse.negate());
                if (gap < 0) { complete = true; return; }
                if (scanning == 2 ? gap != 0 : gap <= 0) return;
                if (scanning == 3)
                    oppositeFaces.put(row, new ExactLinearProgram.Constraint(opposite, reverse));
                used.add(reverseKey);
                memory += bytes;
                bytes = 0;
            } finally { budget.release(bytes); }
        }
        // Ranged and one-sided faces are only proposal restrictions.
        if (scanning > 2) trialFaces++;
        if (weighted) weightedEquations++;
        used.add(key);
        equations.add(row);
    }

    private static boolean weighted(ExactLinearProgram.Constraint row) {
        return row.terms().values().stream().anyMatch(v -> v.abs().compareTo(BigInteger.ONE) > 0);
    }

    private void reset() {
        closeRecovery();
        strengthened = false;
        lattice.reset(lower, upper);
        equation = attempt = exactEliminations = 0;
        intersectRow = null;
        intersectValues = null;
        repairPoint = null;
        phase = Phase.INTERSECT;
    }

    private void beginIntersection(ExactLinearProgram.Constraint row, boolean trial) {
        intersectRow = row;
        intersectTrial = trial;
        intersectExpanded = false;
        intersectRhs = row.upper().subtract(dot(row, lattice.point));
        var values = new BigInteger[lattice.columns.size()];
        // Intersect a sparse equation with the current basis. A zero
        // coordinate contributes nothing, including on a shifted box.
        var mask = new long[(lattice.point.length + 63) >>> 6];
        for (int i : row.terms().keySet()) {
            charge();
            mask[i >>> 6] |= 1L << (i & 63);
        }
        for (int j = 0; j < values.length; j++) {
            var support = lattice.supports.get(j);
            var vector = lattice.columns.get(j);
            BigInteger sum = BigInteger.ZERO;
            for (int w = 0; w < mask.length; w++) {
                charge();
                for (long bits = mask[w] & support[w]; bits != 0; bits &= bits - 1) {
                    charge();
                    int i = (w << 6) + Long.numberOfTrailingZeros(bits);
                    sum = bounded(sum.add(row.terms().get(i).multiply(vector[i])));
                }
            }
            values[j] = sum;
        }
        int first = -1;
        for (int j = 0; j < values.length; j++)
            if (values[j].signum() != 0 && (first < 0 || values[j].abs().compareTo(values[first].abs()) < 0)) first = j;
        if (first < 0) {
            intersectRow = null;
            equation++;
            checkpoints++;
            if (trial ? intersectRhs.signum() < 0 : intersectRhs.signum() != 0) finish();
            return;
        }
        lattice.swapBasis(first, 0);
        var old = values[0];
        values[0] = values[first];
        values[first] = old;
        intersectValues = values;
        intersectColumn = 1;
    }

    private void intersectStep() {
        var values = intersectValues;
        if (intersectColumn < values.length) {
            int j = intersectColumn++;
            if (values[j].signum() == 0) return;
            // A unimodular two-column transformation: [a b] U = [gcd(a,b) 0].
            var a = values[0];
            var b = values[j];
            var bezout = bezout(a, b);
            var g = bezout[0];
            // These exact quotients are shared by every coordinate of the
            // same unimodular column transformation.
            var reducedA = a.divide(g);
            var reducedB = b.divide(g);
            intersectExpanded |= lattice.transform(j, bezout, reducedA, reducedB);
            values[0] = g;
            values[j] = BigInteger.ZERO;
            return;
        }
        BigInteger rhs = intersectRhs;
        if (intersectTrial) {
            // Only values congruent to this prefix's integer lattice are
            // reachable. Use the nearest such value inside the inequality,
            // allowing surplus instead of requiring a possibly impossible face.
            var g = values[0].abs();
            rhs = rhs.subtract(rhs.mod(g));
        }
        var qr = rhs.divideAndRemainder(values[0]);
        if (qr[1].signum() != 0) {
            finish();
            return;
        }
        lattice.fixFirst(qr[0]);
        intersectRow = null;
        intersectValues = null;
        equation++;
        if (!intersectTrial) exactEliminations++;
        checkpoints++;
        // Exact Bezout substitutions can inflate an otherwise small integer
        // lattice before the final LLL stage. Reduce the intermediate basis
        // before these representatives exhaust the local precision allowance.
        if (intersectExpanded && lattice.columns.size() > 1) {
            lattice.begin();
            phase = Phase.CONTRACT;
        }
    }

    private BigInteger[] bezout(BigInteger a, BigInteger b) {
        BigInteger r = a.abs(), next = b.abs(), s = BigInteger.ONE, ns = BigInteger.ZERO,
                t = BigInteger.ZERO, nt = BigInteger.ONE;
        while (next.signum() != 0) {
            charge();
            var qr = r.divideAndRemainder(next);
            r = next;
            next = qr[1];
            var value = s.subtract(qr[0].multiply(ns));
            s = ns;
            ns = value;
            value = t.subtract(qr[0].multiply(nt));
            t = nt;
            nt = value;
        }
        return new BigInteger[] { r, a.signum() < 0 ? s.negate() : s, b.signum() < 0 ? t.negate() : t };
    }

    boolean recovering() { return recovery != null; }

    private void beginKernel() {
        phase = Phase.REPAIR;
        recovery = new AnytimeQueue(budget);
        if (enumerating) recovery.add(CountLatticeEnumeration.class);
        recovery.add(CountKernelSearch.class);
    }

    // These two candidate generators share the immutable reduced basis.
    // Keep their cursors and charge actual service. Neither one's failure
    // can rule out a point in the other's domain.
    private boolean recover() {
        var ticket = recovery.select();
        if (ticket == null) return true;
        try (var turn = ticket.begin()) {
            if (ticket.key() == CountLatticeEnumeration.class) {
                if (enumeration == null) {
                    enumeration = new CountLatticeEnumeration(rows, lower, upper, repairPoint, lattice.columns, lattice.mu, lattice.norms, budget);
                    budget.note("count_affine_enum", "start; variables=" + lower.length + "; kernel=" + lattice.columns.size());
                }
                if (!enumeration.step()) return false;
                counts = enumeration.counts();
                budget.note("count_affine_enum", "done; witness=" + (counts != null) + "; work=" + enumeration.work() +
                        "; nodes=" + enumeration.progress());
                checkpoints += enumeration.progress(); enumeration.close(); enumeration = null;
            } else {
                if (kernel == null) {
                    kernel = new CountKernelSearch(rows, lower, upper, repairPoint, lattice.columns, lattice.mu, lattice.norms, budget);
                    if (interiorKernel) kernel.tryInterior();
                }
                if (!kernel.step()) return false;
                counts = kernel.counts();
                checkpoints += kernel.progress(); kernel.close(); kernel = null;
            }
            ticket.finish();
            if (counts == null) return false;
            closeRecovery();
            return true;
        }
    }

    private void closeRecovery() {
        if (enumeration != null) {
            checkpoints += enumeration.progress();
            enumeration.close();
            enumeration = null;
        }
        if (kernel != null) {
            checkpoints += kernel.progress();
            kernel.close();
            kernel = null;
        }
        recovery = null;
    }

    CountAffineLattice enumerateBox() {
        enumerating = true; return this;
    }

    private void nearest() {
        var candidate = nearestPoint();
        if (valid(candidate)) counts = candidate;
        repairPoint = candidate;
    }

    private BigInteger[] nearestPoint() {
        var residual = new ExactRational[lattice.point.length];
        for (int i = 0; i < residual.length; i++) {
            charge();
            // The general arm keeps its midpoint/interior trials, then the
            // lower corner. A short conditional turn goes straight to that
            // corner and kernel repair. Targets never restrict feasible counts.
            int fraction = phase == Phase.ALTERNATIVE ? alternativeFraction(i) : lowerFirst ? 0 : attempt == 0 ? 8 : attempt == 8 ? 0 : 2 + Math.floorMod(i * 7 + attempt * 5, 13);
            var target = ExactRational.of(lower[i]).add(new ExactRational(upper[i].subtract(lower[i]).multiply(BigInteger.valueOf(fraction)), BigInteger.valueOf(16)));
            if (targetHint != null && phase == Phase.ROUND) target = ExactRational.of(targetHint[i]);
            residual[i] = target.subtract(ExactRational.of(lattice.point[i]));
        }
        return lattice.nearest(residual);
    }

    private int alternativeFraction(int coordinate) {
        long mixed = 0x9e3779b97f4a7c15L * (coordinate + 1L) + 0xbf58476d1ce4e5b9L * (alternative + 1L);
        mixed = (mixed ^ (mixed >>> 30)) * 0xbf58476d1ce4e5b9L;
        mixed = (mixed ^ (mixed >>> 27)) * 0x94d049bb133111ebL;
        return (int) Long.remainderUnsigned(mixed ^ (mixed >>> 31), 17);
    }

    /**
     * Reuse the exact basis after a caller rejects a partial allocation. The
     * rejection is not a constraint: these are additional checked witnesses of
     * this same scope, and exhausting their target points proves nothing.
     */
    boolean nextCandidate() {
        if (counts == null || memory == 0 || lattice.columns.size() < 2 || !lattice.projected() || !hasAlternative())
            return false;
        budget.checkpoint();
        counts = null;
        complete = false;
        phase = Phase.ALTERNATIVE;
        budget.note("count_affine_alternative", "basis_reused; next=" + alternative + "; variables=" + lower.length);
        return true;
    }

    /** Extra target points for a caller's separately bounded, deferred retry. */
    private boolean hasAlternative() {
        // Alternative targets sample a sixteenth-grid. One sweep per
        // independent reduced direction; no request-dependent cut-off.
        return alternative < 17L * lattice.columns.size();
    }

    private void interval() {
        if (lattice.columns.isEmpty()) {
            if (valid(lattice.point)) counts = lattice.point.clone();
            return;
        }
        BigInteger lo = null, hi = null;
        var constraints = new ArrayList<>(rows);
        for (int i = 0; i < lattice.point.length; i++) {
            constraints.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE), upper[i]));
            constraints.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE.negate()), lower[i].negate()));
        }
        for (var row : constraints) {
            BigInteger slope = dot(row, lattice.columns.get(0)), limit = row.upper().subtract(dot(row, lattice.point));
            if (slope.signum() == 0) {
                if (limit.signum() < 0) return;
            } else {
                var value = new ExactRational(limit, slope);
                if (slope.signum() > 0) hi = hi == null ? value.floor() : hi.min(value.floor());
                else lo = lo == null ? value.ceil() : lo.max(value.ceil());
            }
        }
        if (lo != null && hi != null && lo.compareTo(hi) > 0) return;
        BigInteger t = lo == null ? hi == null ? BigInteger.ZERO : hi.min(BigInteger.ZERO) : lo.max(BigInteger.ZERO);
        if (hi != null) t = t.min(hi);
        var candidate = lattice.point.clone();
        for (int i = 0; i < candidate.length; i++) {
            charge();
            candidate[i] = bounded(candidate[i].add(lattice.columns.get(0)[i].multiply(t)));
        }
        if (valid(candidate)) counts = candidate;
    }

    private boolean valid(BigInteger[] candidate) {
        for (int i = 0; i < candidate.length; i++) {
            charge();
            if (candidate[i].compareTo(lower[i]) < 0 || candidate[i].compareTo(upper[i]) > 0) return false;
        }
        for (var row : rows) if (dot(row, candidate).compareTo(row.upper()) > 0) return false;
        return true;
    }

    private BigInteger dot(ExactLinearProgram.Constraint row, BigInteger[] values) {
        BigInteger sum = BigInteger.ZERO;
        for (var term : row.terms().entrySet()) {
            charge();
            sum = bounded(sum.add(term.getValue().multiply(values[term.getKey()])));
        }
        return sum;
    }

    private void charge() {
        budget.check();
    }

    private boolean finish() {
        if (counts == null && equationLimit < equations.size() && memory > 0) {
            equationLimit = equations.size();
            reset();
            return false;
        }
        if (counts == null && trialFaces > 0 && memory > 0 && ++faceAttempt <= trialFaces) {
            reset();
            return false;
        }
        complete = true;
        if (!equations.isEmpty()) budget.note("count_affine_lattice", "witness=" + (counts != null) + "; variables=" + lower.length +
                "; equations=" + equations.size() + "; trial_faces=" + trialFaces + "; kernel=" + lattice.columns.size() + "; work=" + work);
        return true;
    }

    BigInteger[] counts() {
        return counts;
    }

    /** Scheduling evidence from two actual exact dimension reductions, not row count alone. */
    boolean hasCoupledElimination() {
        return exactEliminations >= 2;
    }
    // Only the first projection of actual equalities can unblock the
    // original coordinates. Trying tighter faces, alternative points or
    // a stronger reduction is speculative work, even before enumeration.
    boolean initialProjection() {
        return exactWeighted && equationLimit == exactEquations && !strengthened &&
                attempt == 0 && faceAttempt == 0 && !enumerating();
    }

    boolean enumerating() { return enumeration != null || kernel != null; }
    long progress() { return checkpoints + lattice.progress() + (kernel == null ? 0 : kernel.progress()) +
            (enumeration == null ? 0 : enumeration.progress()); }

    @Override
    public void close() {
        closeRecovery();
        known = null; used = null;
        lattice.close();
        equations.clear(); oppositeFaces.clear();
        repairPoint = intersectValues = null;
        budget.release(memory);
        memory = 0;
        complete = true;
    }
}
