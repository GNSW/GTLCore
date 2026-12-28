// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Lazy bound-literal generation for mathematical integer domains. Bounds are
 * created by propagation or a split, never by enumerating a long domain. Each
 * implication records its antecedents at that trail prefix; first-UIP analysis
 * resolves those explanations into a reusable forbidden conjunction.
 */
final class CountLcg implements AutoCloseable {

    private record Literal(int variable, boolean minimum, BigInteger value) {

        Literal opposite() {
            return new Literal(variable, !minimum, value.add(minimum ? BigInteger.ONE.negate() : BigInteger.ONE));
        }

        ExactLinearProgram.Constraint row() {
            return new ExactLinearProgram.Constraint(Map.of(variable, minimum ? BigInteger.ONE.negate() : BigInteger.ONE),
                    minimum ? value.negate() : value);
        }
    }

    /** Stable row identity and coefficient on a variable propagation edge. */
    private record Incidence(int row, BigInteger coefficient) {}

    private record LinearReason(ExactLinearProgram.Constraint row, int except, BigInteger slack, int prefix, int rowId) {}

    /** Interior deletions carry flattened, pre-update bound explanations.
     * They belong only to the private support candidate, never a proof export. */
    private record Hole(int variable, int removed, int level, List<Literal> reason, long bytes) {}

    private static final class ExplainedLiteral {

        final Literal literal;
        final int source;
        int heapIndex;

        ExplainedLiteral(Literal literal, int source, int heapIndex) {
            this.literal = literal;
            this.source = source;
            this.heapIndex = heapIndex;
        }
    }

    /** Sources are stable during one analysis; no trail change crosses this cache. */
    private final class ConflictFrontier {

        final Map<Integer, ExplainedLiteral> terms = new LinkedHashMap<>();
        final List<ExplainedLiteral> latest = new ArrayList<>();

        void addAll(Collection<Literal> literals) {
            for (Literal literal : literals) {
                charge();
                if (rootTrue(literal)) continue;
                int key = boundKey(literal.variable, literal.minimum);
                ExplainedLiteral old = terms.get(key);
                if (old != null && (literal.minimum ? literal.value.compareTo(old.literal.value) <= 0 :
                        literal.value.compareTo(old.literal.value) >= 0)) continue;
                var explained = new ExplainedLiteral(literal, source(literal), old == null ? latest.size() : old.heapIndex);
                terms.put(key, explained);
                if (old == null) latest.add(explained);
                else latest.set(old.heapIndex, explained);
                // A stronger bound can only move its earliest implication later
                // on the unchanged trail. Preserve insertion order separately
                // for the learned clause and its subsequent watched literals.
                siftUp(explained);
            }
        }

        private void siftUp(ExplainedLiteral value) {
            int position = value.heapIndex;
            while (position > 0) {
                charge();
                int parent = (position - 1) >>> 1;
                ExplainedLiteral before = latest.get(parent);
                if (before.source >= value.source) break;
                latest.set(position, before);
                before.heapIndex = position;
                position = parent;
            }
            latest.set(position, value);
            value.heapIndex = position;
        }

        int highestLevel() {
            charge();
            return latest.isEmpty() ? 0 : trail.get(latest.get(0).source).level;
        }

        boolean asserting() {
            charge();
            if (latest.size() <= 1) return true;
            int second = latest.size() > 2 && latest.get(2).source > latest.get(1).source ? 2 : 1;
            return trail.get(latest.get(second).source).level < trail.get(latest.get(0).source).level;
        }

        int removeLatest() {
            charge();
            ExplainedLiteral removed = latest.get(0);
            terms.remove(boundKey(removed.literal.variable, removed.literal.minimum));
            ExplainedLiteral value = latest.remove(latest.size() - 1);
            if (latest.isEmpty()) return removed.source;
            int position = 0;
            while (2 * position + 1 < latest.size()) {
                charge();
                int child = 2 * position + 1;
                if (child + 1 < latest.size() && latest.get(child + 1).source > latest.get(child).source) child++;
                ExplainedLiteral after = latest.get(child);
                if (value.source >= after.source) break;
                latest.set(position, after);
                after.heapIndex = position;
                position = child;
            }
            latest.set(position, value);
            value.heapIndex = position;
            return removed.source;
        }

        List<Literal> literals() {
            return terms.values().stream().map(value -> value.literal).toList();
        }
    }

    private static final class Change {

        final Literal literal;
        final BigInteger old;
        final int level;
        final LinearReason linear;
        List<Literal> reason;
        long bytes;

        Change(Literal literal, BigInteger old, int level, List<Literal> reason, LinearReason linear, long bytes) {
            this.literal = literal;
            this.old = old;
            this.level = level;
            this.reason = reason;
            this.linear = linear;
            this.bytes = bytes;
        }
    }

    private static final class Stop extends RuntimeException {

        Stop() {
            super(null, null, false, false);
        }
    }

    private static final class Nogood {

        final List<Literal> terms;
        final int lbd;
        long used;
        final Watch first = new Watch(this), second = new Watch(this);
        Nogood pendingPrevious, pendingNext;
        boolean pending;

        Nogood(List<Literal> terms, int lbd, long used) {
            this.terms = terms;
            this.lbd = lbd;
            this.used = used;
        }
    }

    /** Intrusive subscriptions avoid allocating a new list entry when a watch moves. */
    private static final class Watch {

        final Nogood clause;
        int term = -1;
        Watch previous, next;

        Watch(Nogood clause) { this.clause = clause; }
    }

    private static final class RowActivity {

        boolean valid;
        boolean finiteLong = true;

        BigInteger minimum = BigInteger.ZERO;
        // A null arbitrary-precision value denotes the exact primitive sum.
        // The row estimate already covers this scalar; no extra cache grows.
        long minimumLong;
        BigInteger maximumChange = BigInteger.ZERO;
        int infinities, infiniteXor;
        int[] booleanOrder;

        BigInteger minimum() {
            return minimum == null ? BigInteger.valueOf(minimumLong) : minimum;
        }

        void add(BigInteger coefficient, BigInteger delta) {
            if (minimum == null && (finiteLong || coefficient.bitLength() <= 63 && delta.bitLength() <= 63)) {
                // Static finite boxes already bound both operands. Rows
                // with initially open bounds need the dynamic check above.
                // The product and the accumulated sum still need checks:
                // individually small terms can overflow, including on undo.
                try {
                    long change = Math.multiplyExact(coefficient.longValue(), delta.longValue());
                    minimumLong = Math.addExact(minimumLong, change);
                    return;
                } catch (ArithmeticException overflow) {
                    // Promote before updating, retaining the exact old sum.
                }
            }
            minimum = minimum().add(coefficient.multiply(delta));
        }
    }

    private final PlanningBudget budget;
    // Borrowed only by CountSupportedSearch; its consequences never leave that
    // candidate owner as proof rows, root bounds or learned clauses.
    private CountEqualitySupport equalitySupport;
    private int[] domainMasks, domainFull;
    private Hole[][] holeReasons;
    private List<Hole> holeTrail;
    private BitSet holePending;
    private long holesRemoved, holesRestored;
    private List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] rootLow, rootHigh, low, high;
    private final BigInteger[] levelZeroLow, levelZeroHigh;
    private long rootVersion, minimizationWork, minimized;
    private CountModelViews.View rootOwner;
    private int firstInteger = -1;
    private boolean minimizationEnabled;
    private final double[] activity;
    private RowActivity[] rowActivity;
    private final List<List<Incidence>> incident = new ArrayList<>();
    private final List<List<Integer>> boundTrail = new ArrayList<>();
    private final Deque<Integer> queue = new ArrayDeque<>();
    private final BitSet queued = new BitSet();
    private final List<Change> trail = new ArrayList<>();
    private final List<Nogood> clauses = new ArrayList<>();
    private final Watch[] watches;
    private Nogood pendingClause, lastPendingClause;
    private final List<CountConflict> learned = new ArrayList<>(), proofSteps = new ArrayList<>();
    private static final int MAX_IMPORTED_CONFLICTS = 64;
    private final Set<CountConflict> imported = new LinkedHashSet<>();
    private final Set<ExactLinearProgram.Constraint> importedRows = new LinkedHashSet<>();
    private final List<CountLpLearning.Cut> sharedRows = new ArrayList<>();
    private boolean shareRows;
    private long allowance;
    private final boolean admissionWorkLimited, admissionMemoryLimited;
    private List<Literal> conflict;
    private BigInteger[] counts;
    private int level, decisions, conflicts, jumps, restarts, nextRestart = 64;
    private long work, workTicks, memory, rootProgress, learnedProgress, relaxedReasons, lazyReasons, explainedReasons;
    private double increment = 1;
    private boolean complete, infeasible, paused, differenceChecked;
    private final boolean retainProof, ownCertificate;
    private final CountProof.Source proofSource;
    private CountProof.Certificate certificate;
    private CountProof.Certificate differenceProof;
    private boolean lockBranching;
    private int lowFirstStart, lowFirstColumns;
    private boolean flowBranching;
    private int deficitRow = -1;
    private List<Integer> zeroPreferences = List.of();
    private int nextPreference;
    private boolean cycleRestart;
    private CountLockBranch.Session lockScores;
    private boolean lockVisited;
    private BigInteger[] savedValues;
    private boolean finiteHintTried;
    private long finiteHintDeferredAllowance = -1, finiteHintPreparationWork, finiteHintPreparationTicks;
    private double[] finiteHint;
    private CountLpHint.Session finiteHintSession;
    private long finiteHintNextWork;
    private boolean retainFiniteHint;
    private int fixedPeak;
    private boolean learnedRelaxation;
    private boolean integerRelaxation;
    private int relaxationFocus = -1;
    private int originalRows, relaxationDecisions = -1, relaxationConflicts = -1;
    private long relaxationCalls, relaxationCuts, relaxationMisses, relaxationNumericalWork;
    private boolean awaitingRelaxation;
    private double[] relaxationPoint;
    private ExactLinearProgram.Constraint relaxationPreference;
    private Set<ExactLinearProgram.Constraint> relaxationKnown;
    private final List<CountProof.Combination> derivedRows = new ArrayList<>();
    private final Set<ExactLinearProgram.Constraint> cycleRows = new HashSet<>();
    private int cycleDecisions = -1, cycleConflicts = -1;
    private static final int PROPAGATION_STALL = 128;
    private long cycleNext, cycleWork, cycleStallStart;
    private int propagationDecisions = -1, propagationConflicts = -1;
    private long propagationStart;
    private CountLpLearning.Session lpSession;
    private CountIntegerLpLearning integerLpSession;
    private CountLcgReliability reliability;
    private CountLcgRowPool rowPool;
    private int pendingVariable = -1, pendingLevel, pendingTrail;
    private boolean pendingUp;
    private double pendingPoint;

    private void observeDecision(boolean cutoff) {
        if (reliability == null || pendingVariable < 0) return;
        if (pendingLevel == level) reliability.observe(pendingVariable, pendingUp, pendingPoint,
                Math.max(0, trail.size() - pendingTrail - 1), cutoff);
        pendingVariable = -1;
    }

    private void wakeRow(int id) {
        invalidateRow(id);
        enqueue(id);
    }

    private void invalidateRow(int id) {
        if (rowActivity[id] != null) rowActivity[id].valid = false;
    }

    /** Opt-in Boolean LP explanations; ordinary lazy-bound searches retain their old path. */
    CountLcg learnedRelaxation() {
        try {
            return enableLearnedRelaxation(false);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    CountLcg integerRelaxation() {
        return integerRelaxation(-1);
    }

    CountLcg integerRelaxation(int focus) {
        if (!learnedRelaxation) relaxationFocus = focus;
        try {
            return enableLearnedRelaxation(true);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private CountLcg enableLearnedRelaxation(boolean integers) {
        if (learnedRelaxation || !importedRows.isEmpty() || !cycleRows.isEmpty() || complete || low.length < 2 ||
                !integers && !CountLpLearning.supports(low.length, rows.size())) return this;
        for (int i = 0; !integers && i < low.length; i++) {
            charge();
            if (!IntegerBounds.binary(low[i], high[i])) return this;
        }
        long perCut = 256L + 128L * Math.min(CountLpLearning.MAX_COLUMNS, low.length);
        int capacity = (int) Math.min(2048, Math.min(budget.availableBytes() / 16 / perCut,
                budget.remainingWork() / Math.max(1, 8L * low.length)));
        if (capacity < 16) return this;
        long bytes = 256L + 16L * low.length + 80L * rows.size() + 8L * capacity;
        if (!budget.tryReserve(bytes)) return this;
        memory += bytes;
        rows = new ArrayList<>(rows);
        relaxationKnown = new HashSet<>(rows);
        originalRows = rows.size();
        rowActivity = Arrays.copyOf(rowActivity, rows.size() + capacity);
        learnedRelaxation = true;
        integerRelaxation = integers;
        if (integers) integerLpSession = new CountIntegerLpLearning();
        else lpSession = new CountLpLearning.Session(false, true);
        if (!integers) reliability = new CountLcgReliability(low.length, budget, this::charge, this::integerCost);
        rowPool = new CountLcgRowPool(originalRows, rowActivity.length, low.length, budget, this::charge);
        return this;
    }

    boolean learnedRelaxationEnabled() {
        return learnedRelaxation;
    }

    void shareRows() {
        shareRows = true;
    }

    List<CountLpLearning.Cut> sharedRows() {
        return List.copyOf(sharedRows);
    }

    /** The auxiliary portfolio arm uses shorter integer clauses; other arms retain their ordering. */
    CountLcg minimizeIntegerConflicts() {
        if (minimizationEnabled || firstInteger < 0) return this;
        // Only this arm needs to distinguish [a,a+1] from a wider interval.
        // The first nontrivial coordinate was seen during indexing.
        try {
            for (int i = firstInteger; i < rootLow.length; i++) {
                if (i != firstInteger) charge();
                if (rootHigh[i] == null) {
                    minimizationEnabled = true;
                    break;
                }
                if (rootLow[i].equals(rootHigh[i]) || rootLow[i].signum() == 0 && BigInteger.ONE.equals(rootHigh[i])) continue;
                integerCost(rootLow[i], BigInteger.ONE);
                if (!rootLow[i].add(BigInteger.ONE).equals(rootHigh[i])) {
                    minimizationEnabled = true;
                    break;
                }
            }
            firstInteger = -1;
            return this;
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    /** A complementary root arm may retain its numerical direction proposal. */
    CountLcg retainedFiniteHint() {
        retainFiniteHint = true;
        return this;
    }

    /** After a propagation stall, try omitting neutral conversions before
     * assigning substitutions. These are reversible decisions, never cuts. */
    void preferZeroOnStall(List<Integer> columns) {
        zeroPreferences = columns;
    }

    /** Search finite prefix domains from below before applying activity or rounding hints. */
    CountLcg lowFirstColumns(int count) {
        return lowFirstRange(0, count);
    }

    /** Prefer the specified half-open column range, leaving earlier recipe
     * counts free to increase when that reduces a bounded supply credit. */
    CountLcg lowFirstRange(int start, int end) {
        if (complete) return this; // Workspace refusal retains no variable arrays.
        if (start < 0 || end < start || end > low.length) throw new IllegalArgumentException("Invalid priority column range");
        lowFirstStart = start;
        lowFirstColumns = end;
        return this;
    }

    /** An independent rounding arm; the default search keeps its old ordering. */
    CountLcg lockBranching() {
        if (lockBranching || complete && !paused) return this;
        long bytes = 128L + 32L * low.length;
        try {
            if (!budget.tryReserve(bytes)) return this;
            memory += bytes;
            savedValues = new BigInteger[low.length];
            // Locks already describe the active row structure. Do not count
            // the constructor's static row degrees again: redundant bounds
            // would then change this arm's initial ordering.
            Arrays.fill(activity, 0);
            lockBranching = true;
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
        return this;
    }

    CountLcg(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
             PlanningBudget budget, long maximumWork) {
        this(rows, lower, upper, budget, maximumWork, false);
    }

    CountLcg(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
             PlanningBudget budget, long maximumWork, boolean retainProof) {
        this(rows, lower, upper, budget, maximumWork, retainProof, Purpose.COUNT, null);
    }

    CountLcg(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
             PlanningBudget budget, long maximumWork, CountProof.Source source, boolean originalVisit) {
        this(rows, lower, upper, budget, maximumWork, false, originalVisit ? Purpose.ORIGINAL : Purpose.ALTERNATIVE, source);
    }

    // Only the owning search may bind a covering domain. Proposals and
    // conditional subproblems keep their roots private.
    CountLcg(CountModelViews.View view, CountModelViews.Domains scope, PlanningBudget budget,
             long maximumWork, CountProof.Source source, boolean originalVisit) {
        this(view.rows(), scope, budget, maximumWork, false,
                originalVisit ? Purpose.ORIGINAL : Purpose.ALTERNATIVE, source);
        if (scope.covers(view)) rootOwner = view;
    }

    static long workspaceBytes(int variables, int rows, long terms) {
        return 2112 + 552L * variables + 112L * terms + 256L * rows;
    }

    // One indexing scan, then a first root pass (queue visits, activity
    // and width products on word-sized endpoints). Admission only. Actual
    // charges include precision, revisits, explanations and final checks.
    static long rootVisit(int variables, int rows, long terms) {
        long scans = variables + 2L * rows + 2L * terms + 1;
        return PlanningBudget.units(scans * PlanningBudget.Operation.SCAN.ticks +
                2L * terms * PlanningBudget.Operation.INTEGER.ticks);
    }

    static long searchAllowance(PlanningBudget budget) {
        return budget.remainingWork() / 8;
    }

    // Keep the small-domain admission rules of capturedFlow even when
    // trying the ordinary relaxation before a supplier commitment.
    void relaxBeforeSupply() {
        flowBranching = false;
    }

    // A physical proposal can contain slot restrictions or activation guards
    // that are not consequences of a count matrix. Its sole export is a
    // candidate for the independent physical verifier, never a count proof.
    private enum Purpose { COUNT, ORIGINAL, ALTERNATIVE, PROPOSAL, FLOW_PROPOSAL }

    static CountLcg proposal(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                             PlanningBudget budget, long maximumWork, boolean flow) {
        return new CountLcg(rows, lower, upper, budget, maximumWork, false,
                flow ? Purpose.FLOW_PROPOSAL : Purpose.PROPOSAL, null);
    }

    private CountLcg(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                     PlanningBudget budget, long maximumWork, boolean retainProof, Purpose purpose,
                     CountProof.Source source) {
        this(rows, new CountModelViews.Domains(lower, upper, 0), budget, maximumWork, retainProof, purpose, source);
    }

    private CountLcg(List<ExactLinearProgram.Constraint> rows, CountModelViews.Domains box,
                     PlanningBudget budget, long maximumWork, boolean retainProof, Purpose purpose,
                     CountProof.Source source) {
        this.rows = rows;
        originalRows = rows.size();
        this.budget = budget;
        this.flowBranching = purpose == Purpose.FLOW_PROPOSAL;
        var journal = purpose == Purpose.PROPOSAL || flowBranching ? null : budget.proofJournal();
        this.ownCertificate = retainProof;
        this.retainProof = retainProof || journal != null;
        if (source != null && source.journal() != journal) source = null;
        allowance = Math.min(maximumWork, searchAllowance(budget));
        long terms = rows.stream().mapToLong(r -> r.terms().size()).sum();
        // Preserve the ordinary quota for all secondary/alternative arms.
        // A sparse first visit can pause just after indexing. Only a
        // retained original view can rely on its already funded handoff.
        boolean ordinary = CountModelViews.admissible(box.size(), rows.size(), terms, budget);
        long visit = rootVisit(box.size(), rows.size(), terms);
        boolean sparse = !ordinary && (purpose == Purpose.COUNT || purpose == Purpose.ORIGINAL) &&
                maximumWork >= visit && CountModelViews.fitsSparseRoot(box.size(), rows.size(), terms, budget.remainingWork());
        boolean fits = flowBranching && allowance > box.size() + (long) rows.size() + terms ||
                purpose == Purpose.ORIGINAL && (sparse || visit <= allowance);
        admissionWorkLimited = !fits && allowance < 1024;
        boolean admitted = !admissionWorkLimited && (ordinary || sparse);
        long bytes = admitted ? workspaceBytes(box.size(), rows.size(), terms) : 0;
        admissionMemoryLimited = admitted && !budget.tryReserve(bytes);
        admitted &= !admissionMemoryLimited;
        memory = admitted ? bytes : 0;
        try {
            rootLow = admitted ? box.lower() : new BigInteger[0];
            rootHigh = admitted ? box.upper() : new BigInteger[0];
            low = rootLow.clone();
            high = rootHigh.clone();
            levelZeroLow = rootLow.clone();
            levelZeroHigh = rootHigh.clone();
            activity = new double[low.length];
            rowActivity = new RowActivity[admitted ? rows.size() : 0];
            watches = new Watch[low.length];
            if (!admitted) {
                proofSource = null;
                complete = true;
                return;
            }
            for (int i = 0; i < box.size(); i++) {
                charge();
                // Only nonnegative counts can use the root catalog dictionary.
                if (source != null && rootLow[i].signum() < 0) source = null;
                incident.add(new ArrayList<>());
                incident.add(new ArrayList<>());
                boundTrail.add(new ArrayList<>());
                boundTrail.add(new ArrayList<>());
                if (rootHigh[i] != null && rootLow[i].compareTo(rootHigh[i]) > 0) conflict = List.of();
                if (firstInteger < 0 && (rootHigh[i] == null || !rootLow[i].equals(rootHigh[i]) &&
                        !(rootLow[i].signum() == 0 && BigInteger.ONE.equals(rootHigh[i])))) firstInteger = i;
            }
            proofSource = source;
            for (int r = 0; r < rows.size(); r++) {
                charge();
                for (var term : rows.get(r).terms().entrySet()) {
                    charge();
                    if (term.getValue().signum() == 0) continue;
                    int id = term.getKey();
                    incident.get(boundKey(id, term.getValue().signum() > 0)).add(new Incidence(r, term.getValue()));
                    activity[id] += 1.0 / rows.get(r).terms().size();
                }
                enqueue(r);
            }
        } catch (RuntimeException | Error failure) {
            budget.release(memory);
            memory = 0;
            throw failure;
        }
    }

    boolean step() {
        if (complete) return true;
        // A root conflict closes the model during propagation. Publishing it
        // needs neither another service turn nor conflict-analysis workspace.
        if (!rootConflict() && advance()) return true;
        if (!rootConflict()) return false;
        conflicts++;
        infeasible = true;
        return finish("proven_infeasible");
    }

    private boolean rootConflict() {
        return conflict != null && (level == 0 || conflict.isEmpty());
    }

    private boolean advance() {
        // Yield only between atomic propagation/analysis operations. Throwing
        // from charge() used to lose a dequeued row or half of an explanation.
        // A suspended search retains its queue, trail, activities and clauses.
        if (work >= allowance) {
            paused = true;
            return finish("local_pause");
        }
        try {
            if (awaitingRelaxation) {
                // A fixed point has already been checked. Rechecking it on
                // every grant can consume the entire grant indefinitely.
                // A newly learned fact must still propagate first.
                awaitingRelaxation = false;
                if (queue.isEmpty() && conflict == null && pendingClause == null &&
                        (holePending == null || holePending.isEmpty()) && visitRelaxation())
                    return counts != null ? finish("verified_lp_rounding") : paused || complete;
            }
            charge();
            if (!differenceChecked) {
                differenceChecked = true;
                long mark = nestedMark();
                try {
                    differenceProof = CountDifference.contradiction(retainProof ? rows.subList(0, originalRows) : rows,
                            rootLow, rootHigh, budget, allowance - work);
                } finally { finishNested(mark); }
                if (differenceProof != null) {
                    infeasible = true;
                    return finish("difference_cycle");
                }
            }
            if (conflict != null) {
                observeDecision(true);
                analyze();
                return complete;
            }
            if (holePending != null && !holePending.isEmpty()) {
                int variable = holePending.nextSetBit(0);
                holePending.clear(variable);
                trimHoles(variable);
                return false;
            }
            if (!queue.isEmpty()) {
                if (compileMonotoneCycles() || cutPropagationCycle()) return false;
                if (splitLongPropagation()) return false;
                int id = queue.removeFirst();
                queued.clear(id);
                if (rowPool == null || rowPool.active(id)) {
                    long before = work;
                    int beforeTrail = trail.size();
                    propagate(id);
                    if (conflict == null && equalitySupport != null) propagateSupport(id);
                    if (rowPool != null) rowPool.observed(id, trail.size() - beforeTrail + (conflict == null ? 0 : low.length), work - before, decisions);
                }
                return false;
            }
            if (pendingClause != null) {
                Nogood clause = pendingClause;
                unschedule(clause);
                propagate(clause);
                return false;
            }
            observeDecision(false);
            // Propagation can finish a witness at a restart boundary.
            // Validate the current point before undoing the trail.
            boolean restart = conflicts >= nextRestart && level > 0;
            if (!restart && rowPool != null) {
                rowPool.maintain(decisions, this::invalidateRow, this::wakeRow);
                if (!queue.isEmpty()) return false;
            }
            if (satisfies(low)) {
                counts = low.clone();
                return finish("verified_witness");
            }
            if (restart) {
                backtrack(0);
                if (rowPool != null) rowPool.restart(decisions, this::wakeRow);
                restarts++;
                nextRestart = conflicts + Math.min(2048, 64 << Math.min(5, Integer.numberOfTrailingZeros(restarts + 1)));
                return false;
            }
            for (int i = lowFirstStart; i < lowFirstColumns; i++) {
                charge();
                if (high[i] == null || low[i].equals(high[i])) continue;
                level++;
                decisions++;
                tighten(new Literal(i, false, low[i].add(high[i]).shiftRight(1)), null);
                return false;
            }
            while (cycleRestart && nextPreference < zeroPreferences.size()) {
                charge();
                int id = zeroPreferences.get(nextPreference++);
                if (low[id].signum() != 0 || high[id] != null) continue;
                level++;
                decisions++;
                tighten(new Literal(id, false, BigInteger.ZERO), null);
                return false;
            }
            if (flowBranching && conflicts == 0 && branchSupply()) return false;
            if (learnedRelaxation && (newRelaxation() || pendingRelaxation()) && visitRelaxation())
                return counts != null ? finish("verified_lp_rounding") : paused || complete;
            finiteHint();
            if (counts != null) return finish("verified_lp_rounding");
            CountLockBranch.Decision preferred = null;
            if (lockBranching) {
                // A rounding dive can approach a witness without conflicts.
                // Report only its best completed propagation depth; revisiting
                // the same domains after a restart earns no repeated reward.
                int fixed = 0;
                for (int i = 0; i < low.length; i++) {
                    charge();
                    if (low[i].equals(high[i])) fixed++;
                }
                fixedPeak = Math.max(fixedPeak, fixed);
                long mark = nestedMark();
                try {
                    // Keep the first, often sufficient, rounding decision cheap.
                    // Longer dives retain row/column scores across propagation,
                    // restarts and local scheduler handoffs.
                    if (!lockVisited) {
                        lockVisited = true;
                        preferred = CountLockBranch.choose(rows, low, high, activity, budget);
                    } else {
                        if (lockScores == null) lockScores = new CountLockBranch.Session(low.length, budget);
                        preferred = lockScores.choose(rows, low, high, activity);
                    }
                } finally {
                    finishNested(mark);
                }
            }
            int best = preferred == null ? -1 : preferred.variable();
            if (best < 0) for (int i = 0; i < low.length; i++) {
                charge();
                if (!low[i].equals(high[i]) && (best < 0 || activity[i] > activity[best])) best = i;
            }
            if (relaxationPoint != null) {
                int candidate = -1;
                double score = -1;
                for (int i = 0; i < low.length; i++) if (!low[i].equals(high[i])) {
                    charge();
                    double value = relaxationPoint[i];
                    double fraction = Math.min(Math.abs(value - Math.floor(value)), Math.abs(Math.ceil(value) - value));
                    double merit = fraction * (1 + activity[i]);
                    if (fraction > 1e-6 && merit > score) {
                        candidate = i;
                        score = merit;
                    }
                }
                if (candidate >= 0) best = candidate;
                if (candidate >= 0 && reliability != null) {
                    reliability.probe(candidate, relaxationPoint[candidate], decisions, work,
                            rows.subList(0, originalRows), low, high);
                    int baseline = candidate;
                    double adjusted = score;
                    for (int i = 0; i < low.length; i++) if (!low[i].equals(high[i])) {
                        charge();
                        double value = relaxationPoint[i];
                        double fraction = Math.min(Math.abs(value - Math.floor(value)), Math.abs(Math.ceil(value) - value));
                        double merit = fraction * (1 + activity[i]) * reliability.factor(i, baseline, relaxationPoint);
                        if (fraction > 1e-6 && merit > adjusted) {
                            best = i;
                            adjusted = merit;
                        }
                    }
                    reliability.chosen(best, baseline);
                }
            }
            if (best < 0) throw new IllegalStateException("Fixed integer assignment was not propagated");
            BigInteger middle = high[best] == null ? low[best].add(low[best].abs().max(BigInteger.ONE)) :
                    low[best].add(high[best].subtract(low[best]).shiftRight(1));
            if (domainMasks != null && domainMasks[best] != domainFull[best]) {
                // Split between allowed values, without visiting an excluded
                // singleton. The complementary bound remains a normal LCG
                // decision; trimming its endpoint has an explicit explanation.
                int remaining = currentMask(best);
                int skip = (Integer.bitCount(remaining) - 1) / 2;
                while (skip-- > 0) { charge(); remaining &= remaining - 1; }
                middle = rootLow[best].add(BigInteger.valueOf(Integer.numberOfTrailingZeros(remaining)));
            }
            level++;
            decisions++;
            boolean up = preferred != null && preferred.up();
            if (finiteHint != null) {
                charge();
                if (Double.isFinite(finiteHint[best]) && finiteHint[best] >= low[best].doubleValue() &&
                        (high[best] == null || finiteHint[best] <= high[best].doubleValue()))
                    up = finiteHint[best] > middle.doubleValue();
            }
            if (savedValues != null && savedValues[best] != null) up = savedValues[best].compareTo(middle) > 0;
            if (relaxationPoint != null && Double.isFinite(relaxationPoint[best]))
                up = integerRelaxation ? relaxationPoint[best] > middle.doubleValue() : relaxationPoint[best] >= 0.5;
            if (reliability != null) {
                pendingVariable = best;
                pendingLevel = level;
                pendingTrail = trail.size();
                pendingUp = up;
                pendingPoint = relaxationPoint == null ? 0.5 : relaxationPoint[best];
            }
            tighten(up ? new Literal(best, true, middle.add(BigInteger.ONE)) : new Literal(best, false, middle), null);
            return false;
        } catch (Stop stopped) {
            return finish("workspace_limit");
        }
    }

    /**
     * Bound propagation can walk forever around an unbounded integer cycle.
     * Combine recently active original rows instead of spending the remaining
     * budget increasing those bounds one batch at a time. Current domains only
     * select a useful consequence; every admitted row is an unconditional,
     * exactly replayable positive combination of original model rows.
     */
    private boolean cutPropagationCycle() {
        if (cycleDecisions != decisions || cycleConflicts != conflicts) {
            cycleDecisions = decisions;
            cycleConflicts = conflicts;
            cycleNext = lazyReasons + PROPAGATION_STALL;
            cycleStallStart = lazyReasons;
        }
        if (lazyReasons < cycleNext || cycleRows.size() >= 64 || cycleWork >= 32768 ||
                learnedRelaxation && rows.size() >= rowActivity.length)
            return false;
        cycleNext = lazyReasons + 256;
        // Repeatedly raising an unbounded exchange can make both sides
        // chase each other. Restart once with the original root domains,
        // preserving every learned clause and the ordinary conflict path.
        if (level > 0 && !cycleRestart && !zeroPreferences.isEmpty()) {
            for (int id : zeroPreferences) {
                charge();
                if (high[id] != null || low[id].equals(levelZeroLow[id])) continue;
                cycleRestart = true;
                backtrack(0);
                restarts++;
                budget.note("count_flow_restart", "rising_conversion=" + id);
                return true;
            }
        }
        long scratch = 32768;
        if (scratch > budget.availableBytes() / 8 || !budget.tryReserve(scratch)) return false;
        long started = work;
        try {
            var recent = new ArrayList<Integer>();
            for (int i = trail.size() - 1, end = Math.max(0, trail.size() - 64); i >= end && recent.size() < 8; i--) {
                charge();
                LinearReason reason = trail.get(i).linear;
                if (reason == null || reason.rowId >= originalRows || recent.contains(reason.rowId)) continue;
                var row = rows.get(reason.rowId);
                if (row.terms().size() >= 2 && row.terms().size() <= 16 && row.upper().bitLength() <= 2048 &&
                        row.terms().values().stream().allMatch(v -> v.bitLength() <= 2048))
                    recent.add(reason.rowId);
            }
            int paired = Math.min(8, recent.size());
            for (int a = 0; a < paired; a++) for (int b = a + 1; b < paired; b++) {
                int first = recent.get(a), second = recent.get(b);
                var left = rows.get(first);
                var right = rows.get(second);
                for (var pivot : left.terms().entrySet()) {
                    charge();
                    if (work - started >= 4096) return false;
                    BigInteger other = right.terms().get(pivot.getKey());
                    if (other == null || pivot.getValue().signum() * other.signum() >= 0) continue;
                    BigInteger gcd = pivot.getValue().gcd(other);
                    BigInteger lm = other.abs().divide(gcd), rm = pivot.getValue().abs().divide(gcd);
                    var terms = new TreeMap<Integer, BigInteger>();
                    for (var term : left.terms().entrySet()) {
                        charge();
                        integerCost(term.getValue(), lm);
                        terms.put(term.getKey(), term.getValue().multiply(lm));
                    }
                    for (var term : right.terms().entrySet()) {
                        charge();
                        integerCost(term.getValue(), rm);
                        terms.merge(term.getKey(), term.getValue().multiply(rm), BigInteger::add);
                    }
                    terms.values().removeIf(value -> value.signum() == 0);
                    if (terms.size() >= Math.max(left.terms().size(), right.terms().size())) continue;
                    BigInteger upper = left.upper().multiply(lm).add(right.upper().multiply(rm));
                    BigInteger divisor = BigInteger.ZERO;
                    boolean admitted = upper.bitLength() <= 2048;
                    for (var value : terms.values()) {
                        charge();
                        admitted &= value.bitLength() <= 2048;
                        divisor = divisor.gcd(value);
                    }
                    if (!admitted) continue;
                    if (divisor.signum() == 0) divisor = BigInteger.ONE;
                    BigInteger scale = divisor;
                    terms.replaceAll((id, value) -> value.divide(scale));
                    upper = IntegerBounds.floor(upper, divisor);
                    BigInteger minimum = BigInteger.ZERO;
                    for (var term : terms.entrySet()) {
                        charge();
                        BigInteger bound = term.getValue().signum() > 0 ? low[term.getKey()] : high[term.getKey()];
                        if (bound == null) {
                            admitted = false;
                            break;
                        }
                        integerCost(term.getValue(), bound);
                        minimum = minimum.add(term.getValue().multiply(bound));
                    }
                    if (!admitted || minimum.compareTo(upper) <= 0) continue;
                    var row = new ExactLinearProgram.Constraint(terms, upper);
                    if (cycleRows.contains(row)) continue;
                    var cut = new CountLpLearning.Cut(row, Map.of(first, lm, second, rm), divisor);
                    return admitCycleCut(cut);
                }
            }
            long chainBytes = 524288;
            if (low.length > 256 || lazyReasons - cycleStallStart < 1024 || recent.size() < 3 || work - started >= 4096 ||
                    chainBytes > budget.availableBytes() / 8 || !budget.tryReserve(chainBytes))
                return false;
            try {
                var cut = CountCycleElimination.find(rows, recent, low, high, this::charge, () -> work - started >= 4096);
                return cut != null && !cycleRows.contains(cut.row()) && materialPropagationJump(cut.row()) && admitCycleCut(cut);
            } finally { budget.release(chainBytes); }
        } finally {
            cycleWork += work - started;
            budget.release(scratch);
        }
    }

    private boolean monotoneCyclesTried;
    private boolean compileMonotoneCycles() {
        // The bounded compiler complements a medium sparse kernel. Scanning
        // full catalog-sized portfolios here can displace their existing
        // retained arms without reducing the remaining execution problem.
        if (monotoneCyclesTried || low.length <= 256 || low.length > 512 || lazyReasons < 8192) return false;
        monotoneCyclesTried = true;
        long terms = 0;
        for (int i = 0; i < originalRows; i++) { charge(); terms += rows.get(i).terms().size(); }
        // Includes bounded 2048-bit coefficients and original-row ancestry
        // for retained cuts as well as the component's elimination scratch.
        long bytes = (6L << 20) + 512L * (terms + low.length + originalRows);
        if (bytes > budget.availableBytes() / 4 || !budget.tryReserve(bytes)) return false;
        long started = work; int accepted = 0;
        try {
            var cuts = CountMonotoneCycles.compile(rows.subList(0, originalRows), low.length, this::charge,
                    () -> work - started >= 65536);
            for (var cut : cuts) {
                charge(); if (cycleRows.contains(cut.row()) || cycleRows.size() >= 64) continue;
                if (materialPropagationJump(cut.row()) && admitCycleCut(cut)) accepted++;
            }
        } finally { budget.release(bytes); }
        budget.note("count_monotone_cycles", "cuts=" + accepted + "; work=" + (work - started));
        return accepted > 0;
    }

    /** Keep the ordinary trajectory unless a compiled loop closes a conflict
     * or skips a substantial stretch of repeated bound propagation. */
    private boolean materialPropagationJump(ExactLinearProgram.Constraint row) {
        BigInteger minimum = BigInteger.ZERO; int infinite = 0;
        for (var term : row.terms().entrySet()) {
            charge(); BigInteger endpoint = term.getValue().signum() > 0 ? low[term.getKey()] : high[term.getKey()];
            if (endpoint == null) infinite++;
            else { integerCost(endpoint, term.getValue()); minimum = minimum.add(endpoint.multiply(term.getValue())); }
        }
        if (infinite == 0 && minimum.compareTo(row.upper()) > 0) return true;
        for (var term : row.terms().entrySet()) {
            charge(); int id = term.getKey(); BigInteger coefficient = term.getValue();
            BigInteger endpoint = coefficient.signum() > 0 ? low[id] : high[id];
            if (infinite > (endpoint == null ? 1 : 0)) continue;
            BigInteger other = endpoint == null ? minimum : minimum.subtract(endpoint.multiply(coefficient));
            if (coefficient.signum() < 0) {
                BigInteger next = IntegerBounds.floor(row.upper().subtract(other), coefficient.negate()).negate();
                if (next.compareTo(low[id].add(low[id].abs().max(BigInteger.valueOf(16)))) >= 0) return true;
            } else if (high[id] != null) {
                BigInteger next = IntegerBounds.floor(row.upper().subtract(other), coefficient);
                if (next.compareTo(high[id].subtract(high[id].subtract(low[id]).shiftRight(1).max(BigInteger.valueOf(16)))) <= 0) return true;
            }
        }
        return false;
    }

    /** A propagation queue need not reach a fixed point before a sound split.
     * Large feedback systems can otherwise allocate millions of successively
     * stronger reasons without making another search decision. Keep the queue,
     * split a recently changing finite domain, and let ordinary conflict
     * analysis prove or reject that branch. No stalled row becomes a nogood. */
    private boolean splitLongPropagation() {
        if (low.length <= 256) return false;
        if (propagationDecisions != decisions || propagationConflicts != conflicts) {
            propagationDecisions = decisions; propagationConflicts = conflicts;
            propagationStart = lazyReasons;
        }
        if (lazyReasons - propagationStart < 8192) return false;
        propagationStart = lazyReasons;
        // Keep dense, still-wide frontiers on their existing trajectory. This
        // complement targets a small active kernel left inside a large model.
        int live = 0;
        for (int i = 0; i < low.length; i++) {
            charge();
            if (!low[i].equals(high[i]) && ++live > 32) return false;
        }
        int best = -1, width = -1;
        boolean up = false;
        for (int at = trail.size() - 1, end = Math.max(0, trail.size() - 128); at >= end; at--) {
            charge();
            int id = trail.get(at).literal.variable;
            if (high[id] == null || high[id].equals(low[id])) continue;
            int bits = high[id].subtract(low[id]).bitLength();
            if (bits > width) { best = id; width = bits; up = trail.get(at).literal.minimum; }
        }
        if (best < 0) return false;
        observeDecision(false);
        BigInteger middle = low[best].add(high[best].subtract(low[best]).shiftRight(1));
        level++; decisions++;
        tighten(up ? new Literal(best, true, middle.add(BigInteger.ONE)) : new Literal(best, false, middle), null);
        budget.note("count_propagation_split", "variable=" + best + "; width_bits=" + width + "; pending_rows=" + queue.size());
        return true;
    }

    private boolean admitCycleCut(CountLpLearning.Cut cut) {
        var row = cut.row();
        boolean copy = cycleRows.isEmpty() && importedRows.isEmpty() && !learnedRelaxation;
        int capacity = rows.size() >= rowActivity.length ? rows.size() + 16 : rowActivity.length;
        long bytes = 2048L + 1024L * row.terms().size() + (copy ? 16L * rows.size() : 0) +
                8L * (capacity - rowActivity.length);
        for (var multiplier : cut.parents().values()) { charge(); bytes += 128L + (multiplier.bitLength() + 7L) / 8; }
        if (bytes > budget.availableBytes() / 8 || !budget.tryReserve(bytes)) return false;
        memory += bytes;
        if (copy) rows = new ArrayList<>(rows);
        if (capacity != rowActivity.length) rowActivity = Arrays.copyOf(rowActivity, capacity);
        int id = rows.size();
        rows.add(row);
        cycleRows.add(row);
        if (relaxationKnown != null) relaxationKnown.add(row);
        if (rowPool != null) rowPool.added(id, decisions);
        for (var term : row.terms().entrySet()) {
            charge();
            incident.get(boundKey(term.getKey(), term.getValue().signum() > 0)).add(new Incidence(id, term.getValue()));
        }
        if (retainProof) derivedRows.add(new CountProof.Combination(cut.parents(), cut.divisor(), CountProof.row(row)));
        if (shareRows && sharedRows.size() < 64) sharedRows.add(cut);
        enqueue(id);
        return true;
    }

    // A proposal can suggest which half of a domain to try first. It
    // cannot alter either bound or supply a conflict explanation.
    void guide(double[] estimate) {
        if (complete || estimate.length != low.length) return;
        finiteHint = estimate;
        finiteHintTried = true;
    }

    private void finiteHint() {
        if (finiteHintTried || learnedRelaxation || lockBranching || allowance <= finiteHintDeferredAllowance) return;
        if (finiteHintSession != null && finiteHintSession.pending() && work < finiteHintNextWork) return;
        long remaining = 262144 - finiteHintPreparationWork;
        long maximumWork = Math.min(Math.max(0, allowance - work), Math.min(remaining, budget.remainingWork() / 16));
        if (maximumWork < 1024) {
            // A pause must not permanently disable an unattempted heuristic.
            // Retry only after resume changes the local allowance; exhausted
            // lifetime/global budgets cannot improve on a later decision.
            finiteHintTried = remaining < 1024 || budget.remainingWork() / 16 < 1024;
            if (finiteHintTried && finiteHintSession != null) finiteHintSession.close();
            finiteHintDeferredAllowance = allowance;
            return;
        }
        long preparationStarted = budget.threadSearchTicks();
        finiteHintTried = true;
        if (low.length < 2 || low.length > 256 || rows.size() > 1024) return;
        if (low.length <= 128) {
            boolean beyondBoolean = false;
            for (var endpoint : high) {
                charge();
                if (endpoint == null || endpoint.compareTo(BigInteger.ONE) > 0) {
                    beyondBoolean = true;
                    break;
                }
            }
            // The existing Boolean LP arm already covers this domain/size.
            if (!beyondBoolean) return;
        }
        long before = budget.threadSearchTicks(), oldTicks = workTicks;
        var attempt = new CountLpHint.Attempt();
        long grant = Math.min(Math.max(0, allowance - work), Math.min(remaining - PlanningBudget.units(before - preparationStarted), budget.remainingWork() / 16));
        // The ordinary search keeps its inexpensive trajectory. A complementary
        // root arm retains large cold hints across visits, without blocking its
        // integer decisions or treating the old point as a later domain fact.
        if (retainFiniteHint && low.length > 128 && finiteHintSession == null) finiteHintSession = new CountLpHint.Session();
        try (var result = finiteHintSession == null ? CountLpHint.solve(rows, low, high, budget, grant, attempt) :
                finiteHintSession.pending() ? finiteHintSession.resume(grant, attempt) :
                        finiteHintSession.start(rows, low, high, budget, grant, attempt)) {
            if (attempt.outcome == CountLpHint.Outcome.WORK_LIMIT) {
                finiteHintTried = false;
                finiteHintDeferredAllowance = allowance;
            }
            budget.note("finite_hint", "n=" + low.length + "; rows=" + rows.size() + "; point=" + (result != null && result.point != null) + "; work=" + budget.searchSince(before));
            if (result != null && result.point != null) {
                long bytes = 64L + 88L * low.length;
                if (budget.tryReserve(bytes)) {
                    try {
                        if (acceptRounding(result.point, null)) {
                            memory += bytes;
                            bytes = 0;
                            return;
                        }
                    } finally {
                        if (bytes != 0) budget.release(bytes);
                    }
                }
                bytes = 64L + 8L * low.length;
                if (budget.tryReserve(bytes)) {
                    memory += bytes;
                    finiteHint = result.point.clone();
                }
            }
        } finally {
            long end = budget.threadSearchTicks();
            long spent = PlanningBudget.units(end - before);
            finiteHintPreparationTicks += end - preparationStarted;
            finiteHintPreparationWork = PlanningBudget.units(finiteHintPreparationTicks);
            finishNested(before - oldTicks);
            // Charge cold hints against useful integer-search time as well as
            // their lifetime cap. A scheduler granting many small visits must
            // not spend every new visit advancing the optional LP.
            if (finiteHintSession != null && finiteHintSession.pending())
                finiteHintNextWork = work + Math.max(1024, spent);
        }
    }

    private boolean newRelaxation() {
        return relaxationDecisions != decisions || relaxationConflicts != conflicts;
    }

    long relaxationMinimum() {
        if (pendingRelaxation()) {
            return integerRelaxation ? integerLpSession.continuationWork() : lpSession.continuationWork();
        }
        // A short visit before an LP starts must not skip that relaxation.
        return lpSession != null && newRelaxation() ? CountLpLearning.MIN_VISIT : 0;
    }

    // The root owns the initial sample. Branching or a conflict
    // starts a new relaxation, even if its last pivot has to wait.
    boolean pendingRootRelaxation() {
        return relaxationDecisions == 0 && relaxationConflicts == 0 && pendingRelaxation();
    }

    boolean pendingRelaxation() {
        return learnedRelaxation && (integerRelaxation ? integerLpSession.pending() : lpSession.pending());
    }

    private long relaxationRoom() {
        if (integerRelaxation) return Math.min(65536, budget.remainingWork() / 8);
        // Pivots can resume at a policy quantum. A pending exact lift can
        // request a larger contiguous visit from the same paid allowance.
        return Math.min(Math.max(CountPortfolioPolicy.MAX_QUANTUM, lpSession.continuationWork()),
                budget.remainingWork() / 4);
    }

    /** A numerical result can only propose an exact row combination or a checked integer point. */
    private boolean visitRelaxation() {
        long needed = relaxationMinimum();
        long room = relaxationRoom();
        if (needed > room) {
            if (pendingRelaxation()) {
                if (integerRelaxation) integerLpSession.abandonPending();
                else lpSession.close();
            }
            return false;
        }
        if (allowance - work < needed && needed != 0) {
            budget.checkpoint();
            awaitingRelaxation = true;
            return paused = true;
        }
        long grant = Math.min(room, Math.max(0, allowance - work));
        if (integerRelaxation && grant < CountIntegerLpLearning.MIN_VISIT) return false;
        relaxationDecisions = decisions;
        relaxationConflicts = conflicts;
        long mark = nestedMark();
        try (var result = integerRelaxation ? integerLpSession.solve(rows.subList(0, originalRows), low, high,
                relaxationFocus, budget, grant) :
                lpSession.solve(rows.subList(0, originalRows), low, high, budget, grant)) {
            relaxationCalls++;
            if (result == null) {
                relaxationMisses++;
                // Finish the exact same cold numerical problem on the next
                // visit before branching changes its bounds. A pause is neither
                // numerical infeasibility nor an integer-search conclusion.
                awaitingRelaxation = pendingRelaxation();
                return awaitingRelaxation;
            }
            relaxationNumericalWork += result.numericalWork;
            relaxationPoint = result.point;
            relaxationPreference = null;
            if (result.numericalInfeasible && result.cut == null) relaxationMisses++;
            if (result.cut != null && rows.size() < rowActivity.length && !relaxationKnown.contains(result.cut.row())) {
                var cut = result.cut.row();
                long coefficientBytes = cut.terms().values().stream().mapToLong(value -> 32L + (value.bitLength() + 7L) / 8).sum();
                long bytes = 384L + 208L * cut.terms().size() + coefficientBytes + (cut.upper().bitLength() + 7L) / 8;
                if (retainProof) bytes += 256L + 192L * result.cut.parents().size() + 192L * cut.terms().size() + coefficientBytes +
                        result.cut.parents().values().stream().mapToLong(value -> 32L + (value.bitLength() + 7L) / 8).sum();
                reserve(bytes);
                int id = rows.size();
                rows.add(cut);
                relaxationPreference = cut;
                if (rowPool != null) rowPool.added(id, decisions);
                relaxationKnown.add(cut);
                relaxationCuts++;
                for (var term : cut.terms().entrySet()) {
                    charge();
                    incident.get(boundKey(term.getKey(), term.getValue().signum() > 0)).add(new Incidence(id, term.getValue()));
                }
                if (retainProof) derivedRows.add(new CountProof.Combination(result.cut.parents(), result.cut.divisor(), CountProof.row(cut)));
                if (shareRows && sharedRows.size() < 64) {
                    long retained = 128L + 128L * result.cut.parents().size() +
                            result.cut.parents().values().stream().mapToLong(value -> 32L + (value.bitLength() + 7L) / 8).sum();
                    if (retained <= budget.availableBytes() / 8 && budget.tryReserve(retained)) {
                        memory += retained;
                        sharedRows.add(result.cut);
                    }
                }
                enqueue(id);
                return true;
            }
            return relaxationPoint != null && acceptRounding(relaxationPoint, result.integerPoint);
        } finally {
            // Calls back into charge() already update workTicks; use the total
            // actual delta once rather than charging those nested calls twice.
            finishNested(mark);
        }
    }

    // Both a numerical hint and a learned relaxation can return a completed
    // candidate. An old hint may span several visits: check current bounds
    // and every row and imported exclusion before publishing the result.
    private boolean acceptRounding(double[] point, BigInteger[] exact) {
        var rounded = new BigInteger[low.length];
        for (int i = 0; i < rounded.length; i++) {
            charge();
            if (integerRelaxation) {
                rounded[i] = exact != null && exact[i] != null ? exact[i] : low[i];
            } else {
                if (!Double.isFinite(point[i])) return false;
                long n = Math.round(point[i]);
                rounded[i] = learnedRelaxation ? (n <= 0 ? BigInteger.ZERO : BigInteger.ONE) : BigInteger.valueOf(n);
            }
            BigInteger lo = learnedRelaxation ? rootLow[i] : low[i];
            BigInteger hi = learnedRelaxation ? rootHigh[i] : high[i];
            if (rounded[i].compareTo(lo) < 0 || hi != null && rounded[i].compareTo(hi) > 0) return false;
        }
        if (!satisfies(rounded)) return false;
        counts = rounded;
        return true;
    }

    private RowActivity activity(int rowId) {
        RowActivity cached = rowActivity[rowId];
        if (cached != null && cached.valid) return cached;
        boolean first = cached == null;
        if (first) cached = new RowActivity();
        cached.minimum = BigInteger.ZERO;
        cached.infinities = cached.infiniteXor = 0;
        var row = rows.get(rowId);
        for (var term : row.terms().entrySet()) {
            charge();
            BigInteger a = term.getValue();
            if (a.signum() == 0) continue;
            int id = term.getKey();
            BigInteger endpoint = a.signum() > 0 ? low[id] : high[id];
            if (endpoint == null) {
                cached.infiniteXor ^= id;
                cached.infinities++;
            } else {
                integerCost(a, endpoint);
                cached.minimum = cached.minimum.add(a.multiply(endpoint));
            }
            // The original domain bounds every later domain, including after
            // a restart. Coefficients and root domains are immutable: reuse
            // this maximum when a sleeping row's current activity is rebuilt.
            if (first && rootHigh[id] == null) cached.maximumChange = null;
            else if (first && cached.maximumChange != null) {
                BigInteger width = rootHigh[id].subtract(rootLow[id]);
                integerCost(a, width);
                cached.maximumChange = cached.maximumChange.max(a.abs().multiply(width));
            }
            if (first && cached.finiteLong)
                cached.finiteLong = rootHigh[id] != null && a.abs().bitLength() <= 63 &&
                        rootLow[id].bitLength() <= 63 && rootHigh[id].bitLength() <= 63 &&
                        rootHigh[id].subtract(rootLow[id]).bitLength() <= 63;
        }
        if (learnedRelaxation && !integerRelaxation && rowId >= originalRows && cached.booleanOrder == null) {
            reserve(64L + 4L * row.terms().size());
            cached.booleanOrder = row.terms().keySet().stream().sorted((a, b) -> {
                charge();
                return row.terms().get(b).abs().compareTo(row.terms().get(a).abs());
            }).mapToInt(Integer::intValue).toArray();
        }
        if (cached.minimum.bitLength() <= 63) {
            cached.minimumLong = cached.minimum.longValue();
            cached.minimum = null;
        }
        cached.valid = true;
        rowActivity[rowId] = cached;
        return cached;
    }

    private void updateEndpoint(int variable, boolean minimum, BigInteger old, BigInteger next) {
        BigInteger delta = null;
        for (var occurrence : incident.get(boundKey(variable, minimum))) {
            int rowId = occurrence.row;
            charge();
            if (rowPool != null && !rowPool.active(rowId)) continue;
            RowActivity cached = rowActivity[rowId];
            if (cached != null && cached.valid) {
                BigInteger a = occurrence.coefficient;
                // The endpoint change is shared by every incident row. Build
                // it lazily, since sleeping or uninitialized rows need no sum.
                if (delta == null) delta = old == null ? next : next == null ? old.negate() : next.subtract(old);
                if (old == null || next == null) {
                    cached.infiniteXor ^= variable;
                    cached.infinities += next == null ? 1 : -1;
                }
                integerCost(a, delta);
                cached.add(a, delta);
                // Carry a newly finite ceiling back through a supply chain
                // before a feedback loop at the other end can send a new
                // lower bound through the same chain on every iteration.
                // At the root each endpoint can become finite only once.
                if (level == 0 && old == null && cached.infinities == 0 && !queued.get(rowId)) {
                    queued.set(rowId);
                    queue.addFirst(rowId);
                    continue;
                }
            }
            enqueue(rowId);
        }
    }

    CountLcg supportEqualities(CountEqualitySupport support) {
        if (retainProof || differenceChecked || equalitySupport != null) throw new IllegalStateException("Support requires a fresh private candidate search");
        equalitySupport = Objects.requireNonNull(support);
        return this;
    }

    void expandEqualityDomains() {
        if (domainMasks == null) throw new IllegalStateException("Expansion requires private equality domains");
        long mark = nestedMark();
        try { equalitySupport.expandDomains(this::enqueue); }
        finally {
            finishNested(mark);
        }
    }

    static long domainBytes(int variables) { return 512L + 512L * variables; }

    boolean supportDomains() {
        if (equalitySupport == null || differenceChecked || domainMasks != null)
            throw new IllegalStateException("Domains require a fresh private support search");
        // Include retained ArrayList capacity after undo as well as the
        // per-value reason pointers; popping a trail does not shrink its array.
        long bytes = domainBytes(low.length);
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        domainMasks = new int[low.length];
        domainFull = new int[low.length];
        holeReasons = new Hole[low.length][];
        holeTrail = new ArrayList<>();
        holePending = new BitSet(low.length);
        for (int i = 0; i < low.length; i++) {
            charge();
            if (high[i] == null) continue;
            BigInteger width = high[i].subtract(low[i]);
            if (width.signum() < 0 || width.compareTo(BigInteger.valueOf(15)) > 0) continue;
            domainFull[i] = domainMasks[i] = (1 << (width.intValue() + 1)) - 1;
            holeReasons[i] = new Hole[16];
        }
        return true;
    }

    private void propagateSupport(int rowId) {
        long mark = nestedMark();
        CountEqualitySupport.Result result;
        try { result = equalitySupport.propagate(rowId, low, high, domainMasks); }
        finally {
            finishNested(mark);
        }
        if (result == null) return;
        List<Literal> why;
        if (domainMasks != null) why = supportReason(result.variables());
        else {
            why = new ArrayList<>();
            // A hull-only DP uses just this box. A masked DP must additionally
            // explain every prior deletion it consumed, even with equal bounds.
            for (int i : result.variables()) {
                charge();
                why.add(new Literal(i, true, low[i]));
                why.add(new Literal(i, false, high[i]));
            }
        }
        if (result.empty()) { conflict = why; return; }
        for (int k = 0; k < result.variables().length && conflict == null; k++) {
            int i = result.variables()[k];
            if (domainMasks != null) {
                // Endpoints already live on the ordinary bound trail. Store
                // only the extra interior deletions, avoiding duplicate reasons
                // and wakeups for values excluded by the supported hull.
                int first = result.lower()[k].subtract(rootLow[i]).intValueExact();
                int last = result.upper()[k].subtract(rootLow[i]).intValueExact();
                int hull = ((1 << (last - first + 1)) - 1) << first;
                removeHoles(i, result.supports()[k] | ~hull, why);
            }
            tighten(new Literal(i, true, result.lower()[k]), why);
            tighten(new Literal(i, false, result.upper()[k]), why);
        }
    }

    private List<Literal> supportReason(int[] variables) {
        long bytes = 256L + 512L * low.length;
        reserve(bytes);
        try {
            var strongest = new LinkedHashMap<Integer, Literal>();
            for (int variable : variables) {
                mergeSupportReason(strongest, new Literal(variable, true, low[variable]));
                mergeSupportReason(strongest, new Literal(variable, false, high[variable]));
                int seen = 0;
                for (Hole hole : holeReasons[variable]) {
                    charge();
                    if (hole == null || (seen & hole.removed) != 0) continue;
                    seen |= hole.removed;
                    for (Literal literal : hole.reason) mergeSupportReason(strongest, literal);
                }
            }
            var result = new ArrayList<Literal>();
            for (Literal literal : strongest.values()) {
                charge();
                result.add(literal);
            }
            return result;
        } finally {
            memory -= bytes;
            budget.release(bytes);
        }
    }

    private void mergeSupportReason(Map<Integer, Literal> strongest, Literal literal) {
        charge();
        if (rootTrue(literal)) return;
        int key = boundKey(literal.variable, literal.minimum);
        Literal old = strongest.get(key);
        if (old == null || (literal.minimum ? literal.value.compareTo(old.value) > 0 : literal.value.compareTo(old.value) < 0))
            strongest.put(key, literal);
    }

    private void removeHoles(int variable, int allowed, List<Literal> reason) {
        int removed = domainMasks[variable] & ~allowed;
        if (removed == 0) return;
        long bytes = 192L + 256L * reason.size();
        reserve(bytes);
        var hole = new Hole(variable, removed, level, List.copyOf(reason), bytes);
        holeTrail.add(hole);
        for (int bits = removed; bits != 0; bits &= bits - 1) {
            charge();
            holeReasons[variable][Integer.numberOfTrailingZeros(bits)] = hole;
        }
        domainMasks[variable] &= allowed;
        holesRemoved += Integer.bitCount(removed);
        wakeHoles(variable);
    }

    private void wakeHoles(int variable) {
        holePending.set(variable);
        // Interior changes affect BOTH signs of paired equations even when
        // neither endpoint moves. Cached interval row activities remain valid.
        for (int key = 2 * variable; key < 2 * variable + 2; key++)
            for (Incidence edge : incident.get(key)) { charge(); enqueue(edge.row); }
    }

    private int currentMask(int variable) {
        charge();
        int first = low[variable].subtract(rootLow[variable]).intValueExact();
        int last = high[variable].subtract(rootLow[variable]).intValueExact();
        return domainMasks[variable] & (((1 << (last - first + 1)) - 1) << first);
    }

    private void trimHoles(int variable) {
        if (domainMasks[variable] == domainFull[variable]) return;
        int remaining = currentMask(variable);
        int first = Integer.numberOfTrailingZeros(remaining), last = 31 - Integer.numberOfLeadingZeros(remaining);
        BigInteger minimum = rootLow[variable].add(BigInteger.valueOf(first));
        BigInteger maximum = rootLow[variable].add(BigInteger.valueOf(last));
        if (remaining != 0 && minimum.equals(low[variable]) && maximum.equals(high[variable])) return;
        var why = supportReason(new int[] {variable});
        if (remaining == 0) { conflict = why; return; }
        tighten(new Literal(variable, true, minimum), why);
        tighten(new Literal(variable, false, maximum), why);
    }

    private static boolean covers(BigInteger room, BigInteger coefficient, BigInteger lo, BigInteger hi) {
        if (lo.equals(hi)) return true;
        if (lo.bitLength() <= 63 && hi.bitLength() <= 63) {
            // The distance fits *unsigned* long, including MIN..MAX.
            // width <= 2^bits and |a| <= 2^bitLength(a), even for a < 0.
            long width = hi.longValue() - lo.longValue();
            int bits = Long.SIZE - Long.numberOfLeadingZeros(width - 1);
            if (room.bitLength() - bits > coefficient.bitLength()) return true;
        }
        return room.compareTo(coefficient.abs().multiply(hi.subtract(lo))) >= 0;
    }

    private void propagate(int rowId) {
        var row = rows.get(rowId);
        RowActivity cached = activity(rowId);
        BigInteger sum = cached.minimum();
        int infinities = cached.infinities, infinite = cached.infiniteXor;
        if (infinities == 0 && sum.compareTo(row.upper()) > 0) {
            if (integerRelaxation && rowId < originalRows) relaxationFocus = rowId;
            conflict = antecedents(row, -1, sum.subtract(row.upper()).subtract(BigInteger.ONE), trail.size());
            return;
        }
        if (infinities > 1) return;
        BigInteger residual = row.upper().subtract(sum);
        // No variable can cross its opposite domain endpoint while the row
        // has at least this much slack. In particular, wide sparse rows need
        // not scan all their terms after every unrelated integer split.
        if (infinities == 0 && cached.maximumChange != null &&
                residual.compareTo(cached.maximumChange) >= 0)
            return;
        if (infinities == 0 && cached.booleanOrder != null) {
            BigInteger maximumChange = BigInteger.ZERO;
            for (int id : cached.booleanOrder) {
                charge();
                if (!low[id].equals(high[id])) {
                    maximumChange = row.terms().get(id).abs();
                    break;
                }
            }
            // Every unfixed domain in this mode is [0,1]. Re-read it after
            // backtracking: a bound can tighten only if its exact one-step
            // contribution exceeds the row's remaining slack.
            if (residual.compareTo(maximumChange) >= 0) return;
        }
        // Propagate using a frozen set of bounds; new implications are placed
        // on the queue, so none of their explanations can refer to themselves.
        int prefix = trail.size();
        long available = infinities == 0 && residual.bitLength() <= 63 ? residual.longValue() : -1;
        List<Literal> candidates = null;
        List<LinearReason> explanations = null;
        // The row has stable iteration and constant-time lookup. Reuse
        // its boxed keys instead of wrapping each immutable map entry.
        for (Integer column : row.terms().keySet()) {
            charge();
            int id = column;
            if (low[id].equals(high[id])) continue;
            BigInteger a = row.terms().get(column);
            if (a.signum() == 0 || infinities == 1 && id != infinite) continue;
            BigInteger first = low[id], last = high[id], value, slack;
            // A variable may have had no upper bound at the root. Recheck
            // these endpoints on every visit, including after backtracking.
            if (available >= 0 && (cached.finiteLong || cached.maximumChange == null &&
                    a.bitLength() <= 63 && a.longValue() != Long.MIN_VALUE &&
                    first.bitLength() <= 63 && (last == null || last.bitLength() <= 63))) {
                long magnitude = Math.abs(a.longValue()), distance = available / magnitude;
                // Both endpoints fit but their difference can need 64 unsigned
                // bits. A strict tightening stays inside the current box.
                if (last != null && Long.compareUnsigned(distance, last.longValue() - first.longValue()) >= 0)
                    continue;
                if (last == null) {
                    // For a finite activity this sign must be positive.
                    value = first.add(BigInteger.valueOf(distance));
                } else {
                    value = BigInteger.valueOf(a.signum() > 0 ? first.longValue() + distance :
                            last.longValue() - distance);
                }
                // a * (floor(r/a) + 1) - r - 1 = a - 1 - (r mod a).
                slack = BigInteger.valueOf(magnitude - 1 - available % magnitude);
            } else {
                if (infinities == 0 && last != null && covers(residual, a, first, last)) continue;
                BigInteger magnitude = a.abs();
                BigInteger distance = IntegerBounds.floor(residual, magnitude);
                value = a.signum() > 0 ? first.add(distance) : last == null ? distance.negate() : last.subtract(distance);
                if (infinities != 0 && value.compareTo(first) <= 0) continue;
                slack = magnitude.multiply(distance.add(BigInteger.ONE)).subtract(residual).subtract(BigInteger.ONE);
            }
            if (candidates == null) {
                candidates = new ArrayList<>();
                explanations = new ArrayList<>();
            }
            candidates.add(new Literal(id, a.signum() < 0, value));
            explanations.add(new LinearReason(row, id, slack, prefix, rowId));
        }
        if (candidates != null)
            for (int i = 0; i < candidates.size() && conflict == null; i++)
                tighten(candidates.get(i), null, explanations.get(i));
    }

    private List<Literal> antecedents(ExactLinearProgram.Constraint row, int except, BigInteger slack, int prefix) {
        return antecedents(row, except, slack, prefix, Long.MAX_VALUE);
    }

    private List<Literal> antecedents(ExactLinearProgram.Constraint row, int except, BigInteger slack, int prefix, long until) {
        var result = new ArrayList<Literal>();
        for (Integer column : row.terms().keySet()) {
            if (work >= until) return null;
            charge();
            int id = column;
            if (id == except) continue;
            BigInteger a = row.terms().get(column);
            if (a.signum() == 0) continue;
            boolean minimum = a.signum() > 0;
            var bound = endpoint(id, minimum, prefix);
            BigInteger value = bound == null ? (minimum ? rootLow[id] : rootHigh[id]) : bound.value;
            if (value == null) throw new IllegalStateException("Infinite implication endpoint");
            BigInteger root = minimum ? levelZeroLow[id] : levelZeroHigh[id];
            if (root != null && (minimum ? root.compareTo(value) >= 0 : root.compareTo(value) <= 0)) continue;
            if (slack.signum() > 0) {
                // A change smaller than one coefficient cannot weaken this
                // literal. Reaching the root retires it without allocating it.
                BigInteger magnitude = a.abs();
                if (slack.compareTo(magnitude) >= 0) {
                    BigInteger distance = CheckedAmounts.quotient(slack, magnitude);
                    BigInteger gap = root == null ? null : minimum ? value.subtract(root) : root.subtract(value);
                    if (gap != null) distance = distance.min(gap);
                    integerCost(distance, magnitude);
                    slack = slack.subtract(distance.multiply(magnitude));
                    relaxedReasons++;
                    if (distance.equals(gap)) continue;
                    value = minimum ? value.subtract(distance) : value.add(distance);
                }
            }
            // Trail entries never change. A relaxed bound needs its own
            // literal, otherwise retain the exact frozen endpoint.
            result.add(bound != null && bound.value == value ? bound : new Literal(id, minimum, value));
        }
        return result;
    }

    private Literal endpoint(int variable, boolean minimum, int prefix) {
        // A row's implications all use the same frozen trail prefix. Reading
        // live bounds during conflict analysis could introduce a later bound,
        // including the very implication whose reason is being explained.
        List<Integer> indices = boundTrail.get(boundKey(variable, minimum));
        int size = indices.size();
        if (size == 0) return null;
        if (indices.get(size - 1) < prefix) return trail.get(indices.get(size - 1)).literal;
        int left = 0, right = size;
        while (left < right) {
            charge();
            int middle = (left + right) >>> 1;
            if (indices.get(middle) < prefix) left = middle + 1;
            else right = middle;
        }
        return left == 0 ? null : trail.get(indices.get(left - 1)).literal;
    }

    private List<Literal> explain(LinearReason linear) {
        explainedReasons++;
        return antecedents(linear.row, linear.except, linear.slack, linear.prefix);
    }

    private List<Literal> reason(Change change) {
        if (change.reason == null && change.linear != null) {
            List<Literal> reason = explain(change.linear);
            long bytes = 96L * reason.size();
            reserve(bytes);
            change.bytes += bytes;
            change.reason = List.copyOf(reason);
        }
        return change.reason;
    }

    private void propagate(Nogood clause) {
        // A forbidden conjunction is inactive while two terms are not true.
        // Test its existing watches first; unrelated bounds never enqueue it.
        int first = -1, second = -1;
        if (clause.first.term >= 0) {
            charge();
            if (truth(clause.terms.get(clause.first.term)) != 1) first = clause.first.term;
        }
        if (clause.second.term >= 0) {
            charge();
            if (truth(clause.terms.get(clause.second.term)) != 1) {
                if (first < 0) first = clause.second.term;
                else second = clause.second.term;
            }
        }
        if (second >= 0) return;
        for (int i = 0; i < clause.terms.size() && second < 0; i++) {
            if (i == clause.first.term || i == clause.second.term) continue;
            charge();
            if (truth(clause.terms.get(i)) != 1) {
                if (first < 0) first = i;
                else second = i;
            }
        }
        // With fewer than two non-true terms, retain a true anchor as the
        // second watch. Undo events also wake watches: general integer bounds
        // can change a false term into an unknown one on backtrack.
        watch(clause.first, first >= 0 ? first : clause.terms.isEmpty() ? -1 : 0);
        watch(clause.second, second >= 0 ? second : clause.terms.size() < 2 ? -1 : first <= 0 ? 1 : 0);
        if (second >= 0) return;
        clause.used = conflicts;
        if (first < 0) {
            conflict = clause.terms;
            return;
        }
        Literal remaining = clause.terms.get(first);
        if (truth(remaining) == 0) return;
        var why = new ArrayList<>(clause.terms);
        why.remove(first);
        tighten(remaining.opposite(), why);
    }

    private void watch(Watch watch, int term) {
        if (watch.term == term) return;
        charge();
        if (watch.term >= 0) {
            int variable = watch.clause.terms.get(watch.term).variable;
            if (watch.previous == null) watches[variable] = watch.next;
            else watch.previous.next = watch.next;
            if (watch.next != null) watch.next.previous = watch.previous;
        }
        watch.term = term;
        watch.previous = watch.next = null;
        if (term >= 0) {
            int variable = watch.clause.terms.get(term).variable;
            watch.next = watches[variable];
            if (watch.next != null) watch.next.previous = watch;
            watches[variable] = watch;
        }
    }

    private void changed(int variable) {
        for (Watch watch = watches[variable]; watch != null; watch = watch.next) {
            charge();
            schedule(watch.clause);
        }
    }

    private void schedule(Nogood clause) {
        if (clause.pending) return;
        clause.pending = true;
        clause.pendingPrevious = lastPendingClause;
        if (lastPendingClause == null) pendingClause = clause;
        else lastPendingClause.pendingNext = clause;
        lastPendingClause = clause;
    }

    private void unschedule(Nogood clause) {
        if (!clause.pending) return;
        if (clause.pendingPrevious == null) pendingClause = clause.pendingNext;
        else clause.pendingPrevious.pendingNext = clause.pendingNext;
        if (clause.pendingNext == null) lastPendingClause = clause.pendingPrevious;
        else clause.pendingNext.pendingPrevious = clause.pendingPrevious;
        clause.pending = false;
        clause.pendingPrevious = clause.pendingNext = null;
    }

    private void addClause(List<Literal> terms, int lbd) {
        Nogood clause = new Nogood(List.copyOf(terms), lbd, conflicts);
        clauses.add(clause);
        schedule(clause);
    }

    private void tighten(Literal literal, List<Literal> reason) {
        tighten(literal, reason, null);
    }

    // The base trail estimate covers a machine-sized integer. Growing bounds
    // and their lazy explanations keep the extra magnitude words live too.
    private static long extraMagnitudeBytes(BigInteger value) {
        return 8L * (Math.max(0, value.bitLength() - 1) / 64);
    }

    private void tighten(Literal literal, List<Literal> reason, LinearReason linear) {
        charge();
        if (truth(literal) == 1) return;
        if (truth(literal) == 0) {
            if (linear != null) reason = explain(linear);
            if (reason == null) throw new IllegalStateException("Contradictory integer split");
            var why = new ArrayList<>(reason);
            why.add(literal.opposite());
            conflict = why;
            return;
        }
        long bytes = 192L + extraMagnitudeBytes(literal.value) + 96L * (reason == null ? 0 : reason.size())
                + (linear == null ? 0 : 128L + extraMagnitudeBytes(linear.slack));
        reserve(bytes);
        BigInteger old = literal.minimum ? low[literal.variable] : high[literal.variable];
        trail.add(new Change(literal, old, level, reason == null ? null : List.copyOf(reason), linear, bytes));
        if (linear != null) {
            lazyReasons++;
            if (rowPool != null) rowPool.pin(linear.rowId);
        }
        boundTrail.get(boundKey(literal.variable, literal.minimum)).add(trail.size() - 1);
        if (level == 0) {
            rootVersion++;
            BigInteger beforeLow = levelZeroLow[literal.variable], beforeHigh = levelZeroHigh[literal.variable];
            if (literal.minimum) levelZeroLow[literal.variable] = literal.value;
            else levelZeroHigh[literal.variable] = literal.value;
            BigInteger afterLow = levelZeroLow[literal.variable], afterHigh = levelZeroHigh[literal.variable];
            // Count multiplicative domain shrinkage, not every +1 in a huge
            // feedback domain. Otherwise a stalled propagation loop looks
            // permanently productive to the portfolio scheduler.
            if (beforeHigh != null) rootProgress += Math.max(0,
                    beforeHigh.subtract(beforeLow).bitLength() - afterHigh.subtract(afterLow).bitLength());
            else if (afterHigh != null) rootProgress++;
            else rootProgress += Math.max(0, afterLow.abs().bitLength() - beforeLow.abs().bitLength());
        }
        if (literal.minimum) low[literal.variable] = literal.value;
        else high[literal.variable] = literal.value;
        // Only the endpoint contributing to a row's minimum can strengthen
        // propagation. Waking both directions used to rescan unrelated rows.
        updateEndpoint(literal.variable, literal.minimum, old, literal.value);
        changed(literal.variable);
        if (domainMasks != null && domainMasks[literal.variable] != domainFull[literal.variable])
            holePending.set(literal.variable);
    }

    private void analyze() {
        // At most one strongest literal per variable and bound direction. The
        // cache is request-private and never consulted after a backjump/restart.
        long bytes = 256L + 384L * low.length;
        reserve(bytes);
        try {
            analyze(new ConflictFrontier());
        } finally {
            memory -= bytes;
            budget.release(bytes);
        }
    }

    private void analyze(ConflictFrontier frontier) {
        conflicts++;
        frontier.addAll(conflict);
        int highest;
        while (true) {
            highest = frontier.highestLevel();
            if (highest == 0 || frontier.asserting()) break;
            // Trail levels are monotone and each source changes one bound.
            // With one strongest literal per direction, only this one frontier
            // entry can originate at the latest implication being resolved.
            int last = frontier.removeLatest();
            Change change = trail.get(last);
            List<Literal> reason = reason(change);
            if (reason == null) throw new IllegalStateException("Integer conflict has multiple unresolved decisions");
            frontier.addAll(reason);
        }
        if (highest == 0) {
            infeasible = true;
            finish("proven_infeasible");
            return;
        }
        // Keep complementary primary/Boolean search orderings. The auxiliary
        // integer arm checks implication strength as well as literal identity.
        if (minimizationEnabled) minimize(frontier, highest);
        int back = 0;
        BitSet levels = new BitSet();
        for (ExplainedLiteral explained : frontier.terms.values()) {
            charge();
            Literal literal = explained.literal;
            int at = trail.get(explained.source).level;
            levels.set(at);
            if (at != highest) back = Math.max(back, at);
            activity[literal.variable] += increment;
        }
        List<Literal> literals = frontier.literals();
        remember(literals);
        reserve(320L + 96L * literals.size());
        addClause(literals, levels.cardinality());
        learnedProgress++;
        if (back + 1 < level) jumps++;
        backtrack(back);
        conflict = null;
        increment /= 0.95;
        if (increment > 1e80) {
            for (int i = 0; i < activity.length; i++) activity[i] *= 1e-80;
            increment *= 1e-80;
        }
        if (clauses.size() > 512 && conflicts % 64 == 0) {
            // Reasons are immutable antecedent lists, not pointers into this pool.
            var discard = clauses.stream().filter(c -> c.lbd > 2).sorted(Comparator.comparingLong(c -> c.used)).limit(clauses.size() / 4).toList();
            for (Nogood clause : discard) {
                clauses.remove(clause);
                watch(clause.first, -1);
                watch(clause.second, -1);
                unschedule(clause);
                long bytes = 320L + 96L * clause.terms.size();
                memory -= bytes;
                budget.release(bytes);
            }
        }
    }

    /**
     * Remove a bound only if the remaining conjunction directly implies it
     * through its frozen reason. Unlike Boolean variable marks, a retained bound
     * must entail the exact requested direction AND strength. Only a finished
     * walk can remove a literal; decisions, cutoffs and memory refusals keep it.
     */
    private void minimize(ConflictFrontier frontier, int highest) {
        if (frontier.terms.size() < 3) return;
        long available = Math.min(2048, work / 32 - minimizationWork);
        if (available < 32) return;
        long bytes = 512L + 16L * frontier.terms.size();
        if (!budget.tryReserve(bytes)) return;
        long started = work;
        try {
            var entries = new ArrayList<>(frontier.terms.values());
            for (int at = entries.size() - 1; at >= 0 && work - started < available; at--) {
                charge();
                ExplainedLiteral candidate = entries.get(at);
                if (trail.get(candidate.source).level == highest) continue;
                long quantum = Math.max(0, Math.min(256, available - (work - started)));
                long until = quantum > Long.MAX_VALUE - work ? Long.MAX_VALUE : work + quantum;
                List<Literal> reason = minimizationReason(trail.get(candidate.source), until);
                if (reason == null || reason.size() > 256) continue;
                boolean redundant = true;
                for (int index = reason.size() - 1; index >= 0; index--) {
                    if (work >= until) {
                        redundant = false;
                        break;
                    }
                    charge();
                    Literal required = reason.get(index);
                    if (rootTrue(required)) continue;
                    int key = boundKey(required.variable, required.minimum);
                    ExplainedLiteral retained = frontier.terms.get(key);
                    if (retained != null && retained != candidate && (required.minimum ?
                            retained.literal.value.compareTo(required.value) >= 0 :
                            retained.literal.value.compareTo(required.value) <= 0)) continue;
                    redundant = false;
                    break;
                }
                if (redundant) {
                    // Commit only a complete scan. A later candidate can use
                    // already retained antecedents, never a removed bound.
                    if (work >= until) continue;
                    charge();
                    // The heap served first-UIP resolution; only the ordered
                    // map is consulted for the final clause and backjump now.
                    frontier.terms.remove(boundKey(candidate.literal.variable, candidate.literal.minimum));
                    minimized++;
                }
            }
        } finally {
            minimizationWork += work - started;
            budget.release(bytes);
        }
    }

    /** Optional explanation allocation must not terminate an otherwise viable search. */
    private List<Literal> minimizationReason(Change change, long until) {
        if (work >= until) return null;
        if (change.reason != null || change.linear == null) return change.reason;
        var linear = change.linear;
        int size = linear.row.terms().size();
        if (size > 256) return null;
        long bytes = 96L * size;
        if (!budget.tryReserve(bytes)) return null;
        try {
            explainedReasons++;
            var result = antecedents(linear.row, linear.except, linear.slack, linear.prefix, until);
            if (result == null) return null;
            change.reason = List.copyOf(result);
            long retained = 96L * result.size();
            change.bytes += retained;
            memory += retained;
            bytes -= retained;
            return change.reason;
        } finally {
            budget.release(bytes);
        }
    }

    private int source(Literal literal) {
        // Bounds tighten monotonically along each live trail. Find the first
        // implication that entailed even a relaxed literal, not the latest one
        // (which could create a circular explanation).
        List<Integer> indices = boundTrail.get(boundKey(literal.variable, literal.minimum));
        int left = 0, right = indices.size();
        while (left < right) {
            charge();
            int middle = (left + right) >>> 1;
            Literal candidate = trail.get(indices.get(middle)).literal;
            boolean implies = literal.minimum ? candidate.value.compareTo(literal.value) >= 0 : candidate.value.compareTo(literal.value) <= 0;
            if (implies) right = middle;
            else left = middle + 1;
        }
        if (left < indices.size()) return indices.get(left);
        throw new IllegalStateException("Lost integer implication antecedent");
    }

    private static int boundKey(int variable, boolean minimum) {
        return variable * 2 + (minimum ? 1 : 0);
    }

    private void backtrack(int to) {
        while (!trail.isEmpty() && trail.get(trail.size() - 1).level > to) {
            charge();
            Change change = trail.remove(trail.size() - 1);
            if (rowPool != null && change.linear != null) rowPool.unpin(change.linear.rowId);
            if (savedValues != null && low[change.literal.variable].equals(high[change.literal.variable])) savedValues[change.literal.variable] = low[change.literal.variable];
            var indices = boundTrail.get(boundKey(change.literal.variable, change.literal.minimum));
            indices.remove(indices.size() - 1);
            if (change.literal.minimum) low[change.literal.variable] = change.old;
            else high[change.literal.variable] = change.old;
            updateEndpoint(change.literal.variable, change.literal.minimum, change.literal.value, change.old);
            changed(change.literal.variable);
            if (domainMasks != null && domainMasks[change.literal.variable] != domainFull[change.literal.variable])
                holePending.set(change.literal.variable);
            memory -= change.bytes;
            budget.release(change.bytes);
        }
        if (holeTrail != null) while (!holeTrail.isEmpty() && holeTrail.get(holeTrail.size() - 1).level > to) {
            charge();
            Hole hole = holeTrail.remove(holeTrail.size() - 1);
            domainMasks[hole.variable] |= hole.removed;
            for (int bits = hole.removed; bits != 0; bits &= bits - 1) {
                charge();
                holeReasons[hole.variable][Integer.numberOfTrailingZeros(bits)] = null;
            }
            holesRestored += Integer.bitCount(hole.removed);
            wakeHoles(hole.variable);
            memory -= hole.bytes;
            budget.release(hole.bytes);
        }
        level = to;
    }

    private boolean rootTrue(Literal literal) {
        // Level-zero consequences survive every backtrack. Do not copy their
        // literals into each subsequent reason. Certificates still use the
        // ORIGINAL domains and independently reconstruct these consequences.
        return literal.minimum ? levelZeroLow[literal.variable].compareTo(literal.value) >= 0 :
                levelZeroHigh[literal.variable] != null && levelZeroHigh[literal.variable].compareTo(literal.value) <= 0;
    }

    private int truth(Literal literal) {
        int id = literal.variable;
        if (literal.minimum) {
            if (low[id].compareTo(literal.value) >= 0) return 1;
            if (high[id] != null && high[id].compareTo(literal.value) < 0) return 0;
        } else {
            if (high[id] != null && high[id].compareTo(literal.value) <= 0) return 1;
            if (low[id].compareTo(literal.value) > 0) return 0;
        }
        return -1;
    }

    /**
     * At the all-lower point only a negative term can cover a violated
     * row. On the first descent, try fixing one such supplier at its
     * current contribution. This exposes forced quantities on the other
     * suppliers without bisecting every unrelated count. This is an
     * ordinary decision with a complementary branch, never a learned cut.
     * After conflict the existing activity search owns the next decision.
     */
    private boolean branchSupply() {
        if (deficitRow < 0) return false;
        int best = -1;
        for (var term : rows.get(deficitRow).terms().entrySet()) {
            charge();
            int id = term.getKey();
            if (term.getValue().signum() < 0 && !low[id].equals(high[id]) &&
                    (best < 0 || activity[id] > activity[best])) best = id;
        }
        if (best < 0) return false;
        level++;
        decisions++;
        tighten(new Literal(best, false, low[best]), null);
        return true;
    }

    private boolean satisfies(BigInteger[] value) {
        // Recheck the last deficit first. A successful point must still
        // traverse every original row and every imported exclusion.
        boolean focus = flowBranching && value == low;
        int index = focus && deficitRow >= 0 ? deficitRow : 0;
        if (focus) deficitRow = -1;
        for (int n = 0; n < rows.size(); n++) {
            if (index == rows.size()) index = 0;
            var row = rows.get(index++);
            long small = 0;
            BigInteger sum = null;
            for (var term : row.terms().entrySet()) {
                charge();
                BigInteger coefficient = term.getValue(), count = value[term.getKey()];
                integerCost(coefficient, count);
                // Keep the exact dot product in a machine word while it fits.
                // Promote the accumulated prefix once on overflow; never
                // truncate large counts or repeat already charged terms.
                if (sum == null) {
                    if (coefficient.bitLength() <= 63 && count.bitLength() <= 63) {
                        long a = coefficient.longValue(), b = count.longValue();
                        long product = a * b, total = small + product;
                        if (Math.multiplyHigh(a, b) == product >> 63 && ((small ^ total) & (product ^ total)) >= 0) {
                            small = total;
                            continue;
                        }
                    }
                    sum = BigInteger.valueOf(small);
                }
                sum = sum.add(coefficient.multiply(count));
            }
            boolean violates = sum == null && row.upper().bitLength() <= 63 ? small > row.upper().longValue() :
                    (sum == null ? BigInteger.valueOf(small) : sum).compareTo(row.upper()) > 0;
            if (violates) {
                if (focus) deficitRow = index - 1;
                return false;
            }
        }
        // Covering relaxations may admit assignments that original-model
        // nogoods exclude. Checking rows alone would accept such a low point
        // before its unresolved bound literals had forced a decision.
        for (var clause : imported) {
            boolean forbidden = true;
            for (var row : clause.assumptions()) {
                charge();
                var term = row.terms().entrySet().iterator().next();
                if (term.getValue().multiply(value[term.getKey()]).compareTo(row.upper()) > 0) {
                    forbidden = false;
                    break;
                }
            }
            if (forbidden) return false;
        }
        return true;
    }

    private void remember(List<Literal> literals) {
        if (learned.size() >= 128 && !retainProof) return;
        // The checker already proves the final contradiction from the
        // preceding clauses. A copy of the empty clause is an optional hint.
        if (literals.isEmpty()) {
            if (!budget.tryReserve(128)) return;
            memory += 128;
        } else reserve(128L + 144L * literals.size());
        var clause = new CountConflict(literals.stream().map(Literal::row).toList());
        if (learned.size() < 128) learned.add(clause);
        if (retainProof) proofSteps.add(clause);
    }

    private void enqueue(int row) {
        if (rowPool != null && !rowPool.active(row)) return;
        if (!queued.get(row)) {
            queued.set(row);
            queue.addLast(row);
        }
    }

    // Subtract the service already attributed to this arm from the
    // worker's raw tick position. Nested callbacks may charge the arm
    // directly, so replace its counter on return instead of adding twice.
    private long nestedMark() { return budget.threadSearchTicks() - workTicks; }

    private void finishNested(long mark) {
        workTicks = budget.threadSearchTicks() - mark;
        work = PlanningBudget.units(workTicks);
    }

    private void charge() {
        workTicks += budget.operation(PlanningBudget.Operation.SCAN, 0);
        work = PlanningBudget.units(workTicks);
    }

    private void integerCost(BigInteger a, BigInteger b) {
        workTicks += budget.operation(PlanningBudget.Operation.INTEGER, Math.max(a.bitLength(), b.bitLength()));
        work = PlanningBudget.units(workTicks);
    }

    // Distinct from workspace refusal, a propagation limit and a proof.
    /** Constructor handoff only. A declined arm has no indexed domain. */
    boolean indexed() { return memory != 0; }
    boolean admissionMemoryLimited() { return admissionMemoryLimited; }

    boolean admissionWorkLimited() { return admissionWorkLimited; }

    boolean paused() {
        return paused;
    }

    /** A hint to try a different physical witness, never a conflict or a cutoff. */
    boolean stalledFlow() {
        return paused || conflicts > 0 && decisions >= low.length ||
                lazyReasons - cycleStallStart >= PROPAGATION_STALL;
    }

    /** A physical probe shares this slice. Its operations have already been
     * debited from the request, so only adjust the local handoff point. */
    void shareFlowWork(long spent) {
        allowance = Math.max(0, allowance - spent);
    }

    // A parent sharing this turn with other strategies supplies its
    // remaining room, not another grant. Never add unused credits twice.
    boolean stepWithin(long room) {
        if (complete && !paused) return true;
        if (room <= 0) throw new IllegalArgumentException("Empty turn");
        allowance = work + Math.min(room, Long.MAX_VALUE - work);
        if (paused) reopen();
        return step();
    }

    void resume(long quantum) {
        if (!paused || quantum <= 0) throw new IllegalStateException("Integer search is not paused");
        allowance = CountPortfolioPolicy.extendTurn(allowance, work, quantum, budget.requireSearchRoom());
        reopen();
    }

    private void reopen() {
        paused = false;
        complete = false;
        certificate = null;
    }

    /** Only distinct, exactly certified LP consequences count toward continued sampling. */
    long cutProgress() { return relaxationCuts; }

    /** Borrowed until the next step; a proximity owner snapshots the chosen coordinates. */
    double[] relaxationPoint() { return relaxationPoint; }
    ExactLinearProgram.Constraint relaxationPreference() { return relaxationPreference; }

    /** A detached neighborhood may offer a witness, never a negative or a branch bound. */
    boolean offerCandidate(BigInteger[] value) {
        if (complete && !paused || value == null || value.length != rootLow.length) return false;
        for (int i = 0; i < value.length; i++) {
            charge();
            if (value[i] == null || value[i].compareTo(rootLow[i]) < 0 ||
                    rootHigh[i] != null && value[i].compareTo(rootHigh[i]) > 0) return false;
        }
        if (!satisfies(value)) return false;
        counts = value.clone();
        finish("verified_lp_proximity");
        return true;
    }

    /** Search feedback, never a proof or a reason to exclude a model. */
    long progress() {
        return rootProgress + learnedProgress + fixedPeak;
    }

    long rootVersion() {
        return rootVersion;
    }

    /** Level zero is a stable trail prefix. Backtracking only pops higher levels. */
    boolean publishRoots(CountModelViews models, CountModelViews.View view, long after) {
        if (view == null || view != rootOwner) return false;
        if (after < 0 || after > rootVersion) throw new IllegalArgumentException("Invalid root cursor");
        return models.publishBounds(view, levelZeroLow, levelZeroHigh, this, (int) after);
    }

    int rootColumn(int event) {
        var change = trail.get(event);
        if (change.level != 0) throw new IllegalStateException("Branch-local root event");
        return change.literal.variable;
    }

    private void reserve(long bytes) {
        if (!budget.tryReserve(bytes)) throw new Stop();
        memory += bytes;
    }

    private List<ExactLinearProgram.Constraint> proofScope() {
        var scope = new ArrayList<>(rows.subList(0, originalRows));
        for (int i = 0; i < low.length; i++) {
            scope.add(new Literal(i, true, rootLow[i]).row());
            if (rootHigh[i] != null) scope.add(new Literal(i, false, rootHigh[i]).row());
        }
        return scope;
    }

    private void archive(String detail) {
        budget.exportProof(sink -> {
            if (differenceProof != null) sink.add(differenceProof);
            else if (certificate != null) sink.add(certificate);
            else if (sink.prepare(originalRows + 2L * low.length, 128L + 64L * originalRows + 768L * low.length))
                sink.addCertificate("lcg:" + detail, low.length, proofScope(), proofSteps,
                        null, infeasible, derivedRows, proofSource);
        });
    }

    private boolean finish(String detail) {
        if (!complete && retainProof) {
            // An internal proof consumer needs the actual object, even without
            // a journal. A diagnostic sink never needs a copy on each pause.
            if (ownCertificate) certificate = differenceProof != null ? differenceProof :
                    CountProof.certificate("lcg:" + detail, low.length, proofScope(), proofSteps, null, infeasible, derivedRows);
            if (!paused) archive(detail);
        }
        complete = true;
        budget.note("count_lcg", detail + "; decisions=" + decisions + "; conflicts=" + conflicts + "; backjumps=" + jumps +
                "; restarts=" + restarts + "; minimized=" + minimized + "; minimization_work=" + minimizationWork +
                "; relaxed_reasons=" + relaxedReasons + "; lazy_reasons=" + lazyReasons +
                "; explained_reasons=" + explainedReasons + "; work=" + work);
        if (learnedRelaxation) budget.note(integerRelaxation ? "count_integer_lp_learning" : "count_lp_learning", "calls=" + relaxationCalls + "; cuts=" + relaxationCuts +
                "; proposal_misses=" + relaxationMisses + "; numerical_work=" + relaxationNumericalWork);
        if (!cycleRows.isEmpty()) budget.note("count_lcg_cycles", "cuts=" + cycleRows.size() + "; work=" + cycleWork);
        if (reliability != null) budget.note("count_lcg_reliability", reliability.diagnostic());
        if (rowPool != null) budget.note("count_lcg_pool", rowPool.diagnostic());
        return true;
    }

    BigInteger[] counts() {
        return counts == null ? null : counts.clone();
    }

    boolean infeasible() {
        return infeasible;
    }

    CountProof.Certificate certificate() {
        return certificate;
    }

    /** The clause guards must outlive changes to the shared view. */
    CountModelViews.Domains conflictScope(long version) {
        return new CountModelViews.Domains(rootLow, rootHigh, version);
    }

    List<CountConflict> learnedConflicts() {
        return List.copyOf(learned);
    }

    boolean acceptsLiveBounds() {
        return !retainProof && memory > 0 && !complete && imported.size() < MAX_IMPORTED_CONFLICTS;
    }

    /** A decision can disappear. Simplify against level zero only.
     * Undo will wake the unary nogood just like other learned clauses. */
    boolean learnBound(CountModelViews.Endpoint endpoint, CountFactCursor cursor) {
        if (!acceptsLiveBounds() || budget.proofJournal() != null) return false;
        Literal forced = new Literal(endpoint.variable(), endpoint.minimum(), endpoint.value());
        if (rootTrue(forced)) return false;
        return learn(new CountConflict(List.of(forced.opposite().row())), cursor);
    }

    /** Import only a proved, scoped conjunction. Decision bounds must remain literal guards. */
    boolean learn(CountConflict value) {
        return learn(value, null);
    }

    boolean learn(CountConflict value, CountFactCursor cursor) {
        if (complete && !paused || imported.size() >= MAX_IMPORTED_CONFLICTS || imported.contains(value) || value.assumptions().size() > 16) return false;
        List<Literal> literals = new ArrayList<>();
        for (var row : value.assumptions()) {
            charge();
            if (row.terms().size() != 1) return false;
            var term = row.terms().entrySet().iterator().next();
            int id = term.getKey();
            if (id < 0 || id >= low.length || !term.getValue().abs().equals(BigInteger.ONE)) return false;
            boolean minimum = term.getValue().signum() < 0;
            var literal = new Literal(id, minimum, minimum ? row.upper().negate() : row.upper());
            // Only permanent level-zero facts may simplify an imported
            // clause; current decisions can disappear on the next backjump.
            if (rootTrue(literal.opposite())) return false;
            if (!rootTrue(literal)) literals.add(literal);
        }
        if (retainProof && !checkImportedClause(value.assumptions().stream().map(CountProof::row).toList())) return false;
        long bytes = 448L + 512L * value.assumptions().size();
        if (cursor == null ? bytes > budget.availableBytes() / 8 || !budget.tryReserve(bytes) :
                !cursor.reserve(budget, bytes, 8)) return false;
        memory += bytes;
        imported.add(value);
        if (retainProof) proofSteps.add(value);
        addClause(literals, 0);
        return true;
    }

    /** Imported explanations are independently replayed from the original axioms, never trusted as new axioms. */
    private boolean checkImportedClause(List<CountProof.Row> clause) {
        if (Arrays.stream(rootLow).anyMatch(value -> value.signum() < 0)) return false;
        var scope = new ArrayList<>(rows.subList(0, originalRows).stream().map(CountProof::row).toList());
        for (int i = 0; i < rootLow.length; i++) {
            scope.add(CountProof.row(new Literal(i, true, rootLow[i]).row()));
            if (rootHigh[i] != null) scope.add(CountProof.row(new Literal(i, false, rootHigh[i]).row()));
        }
        long mark = nestedMark();
        try {
            var proof = CountAffineConflictProof.clause(rootLow.length, scope, clause);
            return CountProof.verify(proof, Math.min(16384, budget.remainingWork() / 32), budget::charge)
                    == CountProof.Verdict.VERIFIED;
        } finally { finishNested(mark); }
    }

    /** Only the owner's certified, unconditional original-model consequences may enter here. */
    boolean learn(ExactLinearProgram.Constraint row) {
        return learn(row, null);
    }

    boolean learn(ExactLinearProgram.Constraint row, CountFactCursor cursor) {
        if (complete && !paused || importedRows.size() >= 64 || row.terms().size() > 512 ||
                row.upper().bitLength() > 2048 || importedRows.contains(row) || rows.contains(row))
            return false;
        if (row.terms().size() > 64 && importedRows.stream().filter(value -> value.terms().size() > 64).count() >= 4)
            return false;
        if (learnedRelaxation && rows.size() >= rowActivity.length) return false;
        CountConflict explanation = null;
        if (retainProof) {
            var negative = CountAffineProof.opposite(CountProof.row(row));
            if (!checkImportedClause(List.of(negative))) return false;
            explanation = new CountConflict(List.of(new ExactLinearProgram.Constraint(negative.terms(), negative.upper())));
        }
        for (var term : row.terms().entrySet()) {
            charge();
            if (term.getKey() < 0 || term.getKey() >= low.length || term.getValue().bitLength() > 2048) return false;
        }
        long bytes = 512L + 512L * row.terms().size();
        if (importedRows.isEmpty() && !learnedRelaxation) bytes += 16L * rows.size();
        int capacity = rows.size() >= rowActivity.length ? rows.size() + 16 : rowActivity.length;
        bytes += 32L + 8L * (capacity - rowActivity.length);
        if (cursor == null ? bytes > budget.availableBytes() / 8 || !budget.tryReserve(bytes) :
                !cursor.reserve(budget, bytes, 8)) return false;
        memory += bytes;
        if (importedRows.isEmpty() && !learnedRelaxation) rows = new ArrayList<>(rows);
        int id = rows.size();
        if (capacity != rowActivity.length) rowActivity = Arrays.copyOf(rowActivity, capacity);
        rows.add(row);
        importedRows.add(row);
        if (explanation != null) proofSteps.add(explanation);
        if (relaxationKnown != null) relaxationKnown.add(row);
        if (rowPool != null) rowPool.added(id, decisions);
        for (var term : row.terms().entrySet()) {
            charge();
            if (term.getValue().signum() != 0)
                incident.get(boundKey(term.getKey(), term.getValue().signum() > 0)).add(new Incidence(id, term.getValue()));
        }
        enqueue(id);
        return true;
    }

    @Override
    public void close() {
        // Hand off independently checkable exclusions once, e.g. when a
        // sibling finds a witness while this scope is paused. This is an
        // open certificate, never a contradiction or a root candidate.
        if (memory != 0 && paused && retainProof && !proofSteps.isEmpty()) archive("partial");
        equalitySupport = null;
        if (domainMasks != null) budget.note("count_equality_domains", "removed=" + holesRemoved + "; restored=" + holesRestored + "; private_candidate_scope");
        domainMasks = null; domainFull = null; holeReasons = null; holeTrail = null; holePending = null;
        finiteHint = null;
        if (finiteHintSession != null) finiteHintSession.close();
        if (lockScores != null) lockScores.close();
        if (lpSession != null) lpSession.close();
        if (integerLpSession != null) integerLpSession.close();
        if (reliability != null) reliability.close();
        if (rowPool != null) rowPool.close();
        budget.release(memory);
        memory = 0;
    }
}
