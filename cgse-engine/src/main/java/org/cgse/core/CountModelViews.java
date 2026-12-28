// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.UnaryOperator;

/**
 * Immutable integer model plus optional equivalent search representations.
 * Light compilation keeps recipe coordinates; elimination carries its inverse.
 * All candidates are checked against the original rows and domains. Execution
 * and seed verification still happen separately on the original recipes.
 */
final class CountModelViews implements AutoCloseable {
    private static final BigInteger MINUS_ONE = BigInteger.ONE.negate();

    /** Count coverage only. Every positive candidate still needs original execution validation. */
    enum Semantics {

        EQUIVALENT,
        RELAXATION,
        RESTRICTED,
        HINT;

        boolean transfersProof() {
            return this == EQUIVALENT || this == RELAXATION;
        }
    }

    record Shape(int variables, long terms, int coefficientBits, int unfixed, boolean vectorAllocation, int resourceRow,
                 boolean singleResource, boolean weightedPair, boolean messageRows, int zeroCornerViolations,
                 boolean pricedTables, boolean transport) {

        Shape(int variables, long terms, int coefficientBits, int unfixed, boolean vectorAllocation,
              int resourceRow, boolean singleResource) {
            this(variables, terms, coefficientBits, unfixed, vectorAllocation, resourceRow, singleResource, true, true, 0, false, false);
        }

        Shape(int variables, long terms, int coefficientBits, int unfixed) {
            // A manually supplied cost estimate has not ruled out this shape.
            this(variables, terms, coefficientBits, unfixed, true);
        }

        Shape(int variables, long terms, int coefficientBits, int unfixed, boolean vectorAllocation) {
            this(variables, terms, coefficientBits, unfixed, vectorAllocation, -1, false);
        }

        long cost() {
            return Math.max(1, terms + 4L * unfixed) * Math.max(1, (coefficientBits + 63L) / 64);
        }
    }

    record View(String name, List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                Shape shape, UnaryOperator<BigInteger[]> inverse, Semantics semantics, CountMapping substitution) {

        BigInteger[] restore(BigInteger[] counts) {
            return inverse == null ? counts : inverse.apply(counts);
        }
    }

    private final PlanningBudget budget;
    private final View original;
    private View reduced;
    private final List<View> views = new ArrayList<>();
    private final List<View> auxiliaryViews = new ArrayList<>();
    private final Map<View, CountPackingAdmission> packingStructures = new IdentityHashMap<>();
    private boolean lightAttempted;
    private long memory;
    private BigInteger[] sharedLower, sharedUpper;
    private BitSet boundSides;
    private int prepaidSides;
    private long waitingBytes;
    private InitialBounds initialStride, initialReduced;
    private CountReduction waitingView;
    private long registrationBytes, registrationWork;

    private static final class InitialBounds {
        final View view;
        int next;
        InitialBounds(View view) { this.view = view; }
    }
    private Domains directSnapshot;
    private long factVersion;
    private long[] updated;
    private int fixedColumns, finiteGains;

    /** A new finite upper bound can make an entire row admissible. */
    int finiteGains() { return finiteGains; }

    int viewCount() { return views.size(); }

    /** Newly fixed original coordinates. Intersections can only tighten. */
    int fixedColumns() { return fixedColumns; }
    private CountViewConflicts conflicts;
    private CountViewCuts cuts;
    private RecipeCountModel<?> templateModel;

    void retainTemplates(RecipeCountModel<?> model) { templateModel = model; }

    /**
     * The exact model owns the column dictionary. Reduced or projected views
     * may use identical numeric rows in different coordinates. They can export
     * local clauses but cannot borrow this dictionary. All tightened bounds,
     * branch guards and other rows must still match the verifier's target.
     */
    CountProof.Source source(View view) {
        return view == original ? source(templateModel, view.lower, budget) : null;
    }

    static CountProof.Source source(RecipeCountModel<?> model, BigInteger[] lower, PlanningBudget budget) {
        var journal = budget.proofJournal();
        if (journal == null || model == null || model.verificationRecipes == null ||
                model.recipes.size() != lower.length) return null;
        return new CountProof.Source(journal, export -> {
            int n = model.recipes.size();
            var catalog = model.verificationRecipes;
            if (!export.prepare(catalog.size() + 3L * n, 128L + 128L * n)) return null;
            var columns = new IdentityHashMap<GraphRecipe<?>, Integer>();
            for (int i = 0; i < n; i++)
                if (lower[i].signum() < 0 || columns.put(model.recipes.get(i), i) != null) return null;
            var ids = new Integer[n];
            int filled = 0, ordinal = 0;
            for (var recipe : catalog) {
                Integer column = columns.get(recipe);
                if (column != null) {
                    if (ids[column] != null) return null;
                    ids[column] = ordinal;
                    filled++;
                }
                ordinal++;
            }
            return filled == n ? new CountRootProof.Coordinates(model.graphMode, List.of(ids)) : null;
        });
    }

    // Direct snapshots may share either axioms or the current fact arrays.
    // Keep those arrays private, including when passing a box to a new arm.
    static final class Domains {
        private final BigInteger[] lower, upper;
        private final long version;
        private final View origin;

        Domains(BigInteger[] lower, BigInteger[] upper, long version) {
            this(lower, upper, version, null);
        }

        private Domains(BigInteger[] lower, BigInteger[] upper, long version, View origin) {
            this.lower = lower;
            this.upper = upper;
            this.version = version;
            this.origin = origin;
        }

        int size() { return lower.length; }
        boolean declaredLower(View view) { return lower == view.lower; }
        BigInteger lower(int i) { return lower[i]; }
        BigInteger upper(int i) { return upper[i]; }
        BigInteger[] lower() { return lower.clone(); }
        BigInteger[] upper() { return upper.clone(); }
        long version() { return version; }

        // Branch-local scopes may guard clauses but cannot publish root facts.
        // A version number is a delivery cursor, not a provenance check.
        boolean covers(View view) {
            if (lower == view.lower && upper == view.upper || origin == view) return true;
            return origin != null && origin.substitution == null && view.substitution == null &&
                    origin.lower == view.lower && origin.upper == view.upper;
        }
    }

    private CountModelViews(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high,
                            PlanningBudget budget, long bytes) {
        this.budget = budget;
        memory = bytes;
        original = new View("original", List.copyOf(rows), low.clone(), high.clone(), shape(rows, low, high, budget), null, Semantics.EQUIVALENT, null);
        views.add(original);
    }

    static CountModelViews create(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high,
                                  PlanningBudget budget) {
        long terms = rows.stream().mapToLong(r -> r.terms().size()).sum();
        long bytes = 1024L + 32L * low.length + 16L * rows.size();
        if (!admissible(low.length, rows.size(), terms, budget)) {
            // Include shape collection and the possible Boolean domain
            // scan before paying the first visit and the original checks.
            long scan = CountCdcl.supportsShape(low.length, rows.size(), terms) ? low.length : 0;
            long remaining = budget.remainingWork() - terms - scan;
            if (!fitsSparseRoot(low.length, rows.size(), terms, remaining) ||
                    bytes + CountLcg.workspaceBytes(low.length, rows.size(), terms) > budget.availableBytes()) return null;
        }
        if (!budget.tryReserve(bytes)) return null;
        try {
            return new CountModelViews(rows, low, high, budget, bytes);
        } catch (RuntimeException | Error failure) {
            budget.release(bytes);
            throw failure;
        }
    }

    /** Optional search admission, never an infeasibility test. */
    static boolean admissible(int variables, int rows, long terms, PlanningBudget budget) {
        // Permit large sparse models when their actual indexing work fits.
        // Outer limits bound Java allocations even with an enormous caller
        // budget; each representation separately reserves its real workspace.
        return representable(variables, rows, terms) && 4L * variables + rows + terms <= budget.remainingWork();
    }

    static boolean representable(int variables, int rows, long terms) {
        return variables <= 8192 && rows <= 32768 && terms <= 1_048_576;
    }

    static boolean fitsSparseRoot(int variables, int rows, long terms, long remaining) {
        if (!representable(variables, rows, terms)) return false;
        long first = CountLcg.rootVisit(variables, rows, terms);
        // Leave the original-coordinate checks funded. The view owner
        // offers up to one quarter; the lazy solver can pause inside it.
        return first <= remaining / 4 && first + variables + terms <= remaining;
    }

    List<View> available() {
        return List.copyOf(views);
    }

    View original() {
        return original;
    }

    /** Actual input of the existing reduced-model specialists, even after view deduplication. */
    View reduced() {
        return reduced;
    }

    boolean compiledAlternatives() { return lightAttempted || reduced != null; }

    /** Demand-driven auxiliary analysis; scoped to the immutable declared view.
     * Learned bounds need not reshape a candidate neighborhood on every handoff.
     * A new inventory/request gets a new owner and recomputes its shifted rows. */
    CountPackingAdmission packingOffer(View view) {
        if (!views.contains(view)) throw new IllegalArgumentException("Foreign packing view");
        return packingStructures.computeIfAbsent(view, ignored -> new CountPackingAdmission());
    }

    CountPackingStructure packingStructure(View view) {
        return packingOffer(view).resolve(view, new Domains(view.lower, view.upper, 0), budget);
    }

    /** Integer-equivalent row simplification without changing variable coordinates. */
    void compileLight() {
        if (lightAttempted) return;
        lightAttempted = true;
        long bytes = 1024L + 256L * original.rows.size() + 192L * original.shape.terms;
        if (!budget.tryReserve(bytes)) return;
        memory += bytes;
        Map<Map<Integer, BigInteger>, ExactLinearProgram.Constraint> unique = new LinkedHashMap<>();
        for (var row : original.rows) {
            var normalized = simplify(row);
            if (normalized == null) continue;
            var previous = unique.get(normalized.terms());
            if (previous == null || normalized.upper().compareTo(previous.upper()) < 0) unique.put(normalized.terms(), normalized);
        }
        var rows = List.copyOf(unique.values());
        if (!rows.equals(original.rows)) {
            views.add(new View("normalized", rows, original.lower, original.upper, shape(rows, original.lower, original.upper, budget), null, Semantics.EQUIVALENT, null));
            budget.note("count_light_compile", "rows=" + original.rows.size() + "->" + rows.size() +
                    "; terms=" + original.shape.terms + "->" + views.get(views.size() - 1).shape.terms);
        } else {
            budget.release(bytes);
            memory -= bytes;
        }
        try (var compiler = new CountRowSparsifier(rows, budget)) {
            var sparse = compiler.compile();
            if (sparse == rows) return;
            long retained = 512L + 192L * sparse.size() + 192L * sparse.stream().mapToLong(row -> row.terms().size()).sum();
            if (!budget.tryReserve(retained)) return;
            memory += retained;
            views.add(new View("sparse_equalities", sparse, original.lower, original.upper,
                    shape(sparse, original.lower, original.upper, budget), null, Semantics.EQUIVALENT, null));
        }
    }

    private ExactLinearProgram.Constraint simplify(ExactLinearProgram.Constraint row) {
        Map<Integer, BigInteger> terms = new LinkedHashMap<>();
        BigInteger bound = row.upper(), maximum = BigInteger.ZERO;
        boolean finite = true;
        for (var term : row.terms().entrySet()) {
            budget.check();
            int id = term.getKey();
            BigInteger a = term.getValue();
            if (a.signum() == 0) continue;
            if (original.lower[id].equals(original.upper[id])) {
                bound = bound.subtract(a.multiply(original.lower[id]));
                continue;
            }
            terms.put(id, a);
            BigInteger endpoint = a.signum() > 0 ? original.upper[id] : original.lower[id];
            if (endpoint == null) finite = false;
            else maximum = maximum.add(a.multiply(endpoint));
        }
        if (finite) {
            BigInteger gap = maximum.subtract(bound);
            if (gap.signum() <= 0) return null;
            // In coordinates measured down from the maximizing endpoints the
            // row is sum |a_i| * distance_i >= gap. Integer distances permit
            // capping a coefficient at gap, preserving EVERY integer solution.
            // This is not an objective-based or tolerance-based reduction.
            for (var term : terms.entrySet()) {
                budget.check();
                BigInteger a = term.getValue();
                if (a.abs().compareTo(gap) <= 0) continue;
                int id = term.getKey();
                BigInteger next = a.signum() > 0 ? gap : gap.negate();
                BigInteger endpoint = a.signum() > 0 ? original.upper[id] : original.lower[id];
                bound = bound.add(next.subtract(a).multiply(endpoint));
                term.setValue(next);
            }
        }
        var normalized = CountReduction.normalize(new ExactLinearProgram.Constraint(terms, bound));
        return CountIntegerCoefficients.simplify(normalized, original.lower, original.upper, budget);
    }

    /** The owner retains the reduction until all searches using its inverse close. */
    void addReduced(CountReduction reduction) {
        // A correct inverse cannot justify a negative result from a different
        // request, trial face, inventory overlay or set of branch assumptions.
        if (!reduction.matchesScope(original.rows, original.lower, original.upper))
            throw new IllegalArgumentException("Count view belongs to another assumption scope");
        if (waitingView != reduction) register(reduction);
        resumeInitialBounds(0);
    }

    // Do not let an optional fact page displace the other view's metadata.
    private void defer(CountReduction reduction, long bytes, int variables, List<ExactLinearProgram.Constraint> rows) {
        // Estimate an inverse map, a Boolean domain scan and shape collection.
        // A deferred view must also fit a later continuation grant.
        if (rows.size() > budget.remainingWork()) return;
        budget.operations(PlanningBudget.Operation.SCAN, 0, rows.size());
        long cost = (long) original.lower.length + variables + rows.stream().mapToLong(r -> r.terms().size()).sum();
        registrationWork = waitingView == null ? cost : registrationWork + cost;
        registrationBytes = waitingView == null ? bytes : Math.min(registrationBytes, bytes);
        waitingView = reduction;
    }

    private void register(CountReduction reduction) {
        waitingView = null;
        var stride = reduction.stride();
        if (stride != null && views.stream().noneMatch(view -> view.name.equals("stride"))) {
            var rows = stride.rows();
            var low = stride.lower();
            var high = stride.upper();
            long bytes = 256L + 32L * low.length + 384L * original.lower.length;
            if (budget.tryReserve(bytes)) {
                memory += bytes;
                var view = new View("stride", rows, low, high, shape(rows, low, high, budget), stride::expand, Semantics.EQUIVALENT, stride.substitution());
                views.add(view);
                initialStride = new InitialBounds(view);
            } else defer(reduction, bytes, low.length, rows);
        }
        var rows = reduction.rows();
        var low = reduction.lower();
        var high = reduction.upper();
        reduced = views.stream().filter(v -> v.rows.equals(rows) && Arrays.equals(v.lower, low) && Arrays.equals(v.upper, high)).findFirst().orElse(null);
        if (reduced != null) return;
        long bytes = 256L + 32L * low.length + 384L * original.lower.length;
        if (!budget.tryReserve(bytes)) {
            defer(reduction, bytes, low.length, rows);
            return;
        }
        memory += bytes;
        var view = new View("reduced", rows, low, high, shape(rows, low, high, budget), reduction::expand, Semantics.EQUIVALENT, reduction.substitution());
        views.add(view);
        reduced = view;
        initialReduced = new InitialBounds(view);
    }

    /** Registration happens once. A temporary workspace or journal refusal
     * must not lose its fixed columns or keep rereading the accepted prefix. */
    void resumeInitialBounds(long allowance) {
        if (waitingView != null && registrationWork <= allowance && registrationBytes <= budget.availableBytes())
            register(waitingView);
        if (initialStride != null) initialStride = flush(initialStride);
        if (initialReduced != null) initialReduced = flush(initialReduced);
    }

    private InitialBounds flush(InitialBounds pending) {
        var view = pending.view;
        if (waitingBytes > budget.availableBytes() || !sharesBounds(view)) return pending;
        boolean done = publishBounds(view, view.lower, view.upper, null, 0, pending);
        // Work only decreases. A memory or journal gate may reopen.
        return done || waitingBytes == 0 ? null : pending;
    }

    boolean sharesBounds(View view) {
        // Only the affine proof format has a dimension cap. Ordinary
        // root deltas and guarded nogoods pay for their own work.
        return sharesCuts(view) && (budget.proofJournal() == null ||
                original.lower.length <= 1024 && view.lower.length <= 1024);
    }

    boolean sharesCuts(View view) {
        // Ownership and covering semantics apply to every fact stream.
        return view != null && view.semantics.transfersProof() &&
                (views.stream().anyMatch(value -> value == view) || auxiliaryViews.stream().anyMatch(value -> value == view));
    }

    /** Register the existing canonical LP engine for sharing, without starting another search arm. */
    View registerLp(CountReduction reduction, CountCanonicalModel canonical) {
        if (!reduction.matchesScope(original.rows, original.lower, original.upper) ||
                !canonical.projectedFrom(reduction)) return null;
        long bytes = 512L + 384L * original.lower.length + 64L * canonical.lower().length;
        if (bytes > budget.availableBytes() / 8 || !budget.tryReserve(bytes)) return null;
        memory += bytes;
        var mapping = reduction.substitution().then(canonical.substitution(), budget);
        var rows = canonical.rows();
        var lower = canonical.lower();
        var upper = canonical.upper();
        var view = new View("lp_canonical", rows, lower, upper, shape(rows, lower, upper, budget),
                values -> mapping.restore(values, budget), Semantics.EQUIVALENT, mapping);
        auxiliaryViews.add(view);
        return view;
    }

    void publishCuts(View view, List<CountLpLearning.Cut> learned, int from, Object origin) {
        publishCuts(view, learned, new CountFactCursor(from), origin);
    }

    void publishCuts(View view, List<CountLpLearning.Cut> learned, CountFactCursor cursor, Object origin) {
        if (!cursor.ready(learned.size(), budget) || !sharesCuts(view)) return;
        int from = cursor.next;
        if (cuts == null) cuts = CountViewCuts.create(budget, original);
        if (cuts == null) return;
        int before = cuts.version();
        cuts.publish(view, learned, cursor, origin);
        if (cuts.version() > before) budget.note("count_view_cuts", "origin=" + view.name() + "; certified=" + (cuts.version() - before) +
                "; version=" + cuts.version() + "; scope=owned_count_model");
        // Identity-coordinate views may cite normalized material rows. The cache
        // independently reconstructs each premise from the complete material row;
        // bound-dependent simplifications and unmapped affine rows are rejected.
        if (view.inverse == null && view.substitution == null && view.semantics == Semantics.EQUIVALENT &&
                templateModel != null && templateModel.rowTemplates != null)
            for (int i = from; i < cursor.next; i++)
                templateModel.rowTemplates.remember(templateModel, view.rows(), learned.get(i), budget);
    }

    int cutVersion() {
        return cuts == null ? 0 : cuts.version();
    }

    int importCuts(View view, int after, Object origin, CountLcg solver) {
        return importCuts(view, new CountFactCursor(after), origin, solver);
    }

    int importCuts(View view, CountFactCursor cursor, Object origin, CountLcg solver) {
        if (cuts == null || cursor.next >= cuts.version() || !sharesCuts(view)) return 0;
        return cuts.transfer(view, cursor, origin, item -> solver.learn(item, cursor));
    }

    /** Only proved level-zero domains from a registered, covering view enter this request-local pool. */
    boolean publishBounds(View view, BigInteger[] low, BigInteger[] high) {
        return publishBounds(view, low, high, null, 0);
    }

    boolean publishBounds(View view, BigInteger[] low, BigInteger[] high, CountLcg source, int after) {
        return publishBounds(view, low, high, source, after, null);
    }

    private boolean publishBounds(View view, BigInteger[] low, BigInteger[] high, CountLcg source, int after,
                                  InitialBounds pending) {
        if (!sharesBounds(view) || low.length != view.lower.length || high.length != low.length ||
                waitingBytes > budget.availableBytes()) return false;
        int n = original.lower.length;
        // A single reduced coordinate can determine several originals.
        // Keep all aliases and constants on the complete affine path.
        int count = source != null && view.substitution == null ? (int) source.rootVersion() - after : n;
        boolean delta = count < n;
        if (!delta) count = n;
        int first = pending == null ? 0 : pending.next;
        if (count - first > budget.remainingWork() / 8) return false;
        int changed = 0;
        for (int at = first; at < count; at++) {
            if (pending != null) pending.next = at;
            budget.check();
            int i = delta ? source.rootColumn(after + at) : at;
            BigInteger l, h;
            if (view.substitution == null) {
                l = low[i];
                h = high[i];
            } else {
                var expression = view.substitution.coordinates().get(i);
                if (expression.terms().isEmpty()) l = h = expression.constant();
                else {
                    // This first sharing layer intentionally handles only the
                    // exact single-coordinate affine maps used by our views.
                    if (expression.terms().size() != 1) continue;
                    var term = expression.terms().entrySet().iterator().next();
                    int id = term.getKey();
                    BigInteger a = term.getValue(), offset = expression.constant();
                    BigInteger left = a.signum() > 0 ? low[id] : high[id];
                    BigInteger right = a.signum() > 0 ? high[id] : low[id];
                    l = left == null ? null : a.multiply(left).add(offset);
                    h = right == null ? null : a.multiply(right).add(offset);
                }
            }
            if (l != null && l.bitLength() > 1024 || h != null && h.bitLength() > 1024) continue;
            BigInteger oldLow = sharedLower == null ? original.lower[i] : sharedLower[i];
            BigInteger oldHigh = sharedUpper == null ? original.upper[i] : sharedUpper[i];
            boolean tightenLow = l != null && l.compareTo(oldLow) > 0;
            boolean tightenHigh = h != null && (oldHigh == null || h.compareTo(oldHigh) < 0);
            if (!tightenLow && !tightenHigh) continue;
            int added = tightenLow && (boundSides == null || !boundSides.get(2 * i)) ? 1 : 0;
            if (tightenHigh && (boundSides == null || !boundSides.get(2 * i + 1))) added++;
            if (added > prepaidSides && !reserveSides(added - prepaidSides)) return false;
            // Readers hold immutable domain pairs. Clone a side only when
            // the first later write would alter a previously returned array.
            boolean copyLow = tightenLow && (sharedLower == original.lower ||
                    directSnapshot != null && sharedLower == directSnapshot.lower);
            boolean copyHigh = tightenHigh && (sharedUpper == original.upper ||
                    directSnapshot != null && sharedUpper == directSnapshot.upper);
            if (copyLow || copyHigh) {
                if (n > budget.remainingWork() / 4) return false;
                budget.operations(PlanningBudget.Operation.SCAN, 0, copyLow && copyHigh ? 2 * n : n);
                if (copyLow) sharedLower = sharedLower.clone();
                if (copyHigh) sharedUpper = sharedUpper.clone();
            }
            prepaidSides -= added;
            if (tightenLow) {
                sharedLower[i] = l;
                boundSides.set(2 * i);
            }
            if (tightenHigh) {
                sharedUpper[i] = h;
                boundSides.set(2 * i + 1);
            }
            if (!CountLpLearning.bounded(oldLow, oldHigh) && CountLpLearning.bounded(sharedLower[i], sharedUpper[i])) finiteGains++;
            if (sharedLower[i].equals(sharedUpper[i])) fixedColumns++;
            // A cutoff on the next coordinate must not hide published facts
            // from resumed consumers following this version.
            if (changed++ == 0) factVersion++;
            if (updated != null) {
                if (tightenLow) updated[2 * i] = factVersion;
                if (tightenHigh) updated[2 * i + 1] = factVersion;
            }
        }
        if (changed > 0) {
            budget.note("count_view_facts", "origin=" + view.name + "; root_bounds=" + changed + "; version=" + factVersion + "; scope=owned_count_model");
        }
        return true;
    }

    // A retained side can grow to 1024 bits. Pay once per distinct
    // side in bit-set words, down to a single side under pressure.
    private boolean reserveSides(int needed) {
        int n = original.lower.length;
        boolean first = sharedLower == null, record = first && budget.proofJournal() != null;
        long base = first ? 256L + (record ? 48L : 32L) * n + 8L * ((2 * n + 63) / 64) : 0;
        long room = budget.availableBytes() / 8;
        int batch = (int) Math.min(Math.min(Long.SIZE, 2L * n), (room - base) / 192);
        long bytes = base + 192L * batch;
        if (batch < needed || !budget.tryReserve(bytes)) {
            waitingBytes = 8 * (base + 192L * needed);
            return false;
        }
        memory += bytes;
        waitingBytes = 0;
        prepaidSides += batch;
        if (first) {
            sharedLower = original.lower;
            sharedUpper = original.upper;
            boundSides = new BitSet(2 * n);
            if (record) updated = new long[2 * n];
        }
        return true;
    }

    /** Import into a new engine only; retained engines keep their original trail and proof scope. */
    Domains domains(View view) {
        // Proof-mode engines must begin with the declared view's axioms. A
        // shared bound enters LCG as a checked consequence below, never as an
        // unexplained new root-domain assumption in its final certificate.
        if (sharedLower == null || budget.proofJournal() != null || !sharesBounds(view)) return new Domains(view.lower, view.upper, 0);
        if (view.substitution == null && view.lower == original.lower && view.upper == original.upper) {
            if (directSnapshot == null || directSnapshot.version != factVersion)
                directSnapshot = new Domains(sharedLower, sharedUpper, factVersion, original);
            return directSnapshot;
        }
        if (original.lower.length > budget.remainingWork() / 8) return new Domains(view.lower, view.upper, 0);
        BigInteger[] low = view.lower.clone(), high = view.upper.clone();
        for (int i = 0; i < original.lower.length; i++) {
            budget.check();
            if (view.substitution == null) {
                low[i] = low[i].max(sharedLower[i]);
                if (sharedUpper[i] != null) high[i] = high[i] == null ? sharedUpper[i] : high[i].min(sharedUpper[i]);
            } else {
                var expression = view.substitution.coordinates().get(i);
                if (expression.terms().size() != 1) continue;
                var term = expression.terms().entrySet().iterator().next();
                IntegerBounds.intersect(low, high, term.getKey(), term.getValue(), expression.constant(),
                        sharedLower[i], sharedUpper[i], budget);
            }
        }
        return new Domains(low, high, factVersion, view);
    }

    int nextBoundSide(int start) {
        if (boundSides == null) return -1;
        int side = boundSides.nextSetBit(start);
        int last = side < 0 ? boundSides.length() : side;
        int words = (last >>> 6) - (start >>> 6);
        if (words > 0) budget.operations(PlanningBudget.Operation.SCAN, 0, words);
        return side;
    }

    long boundVersion() {
        return factVersion;
    }

    /** Only stronger sides are published. Map a singleton exactly as for
     * fresh domains, even with negative scales or nonintegral quotients. */
    record Endpoint(int variable, boolean minimum, BigInteger value) {}
    Endpoint changedBound(View view, int side) {
        if (sharedLower == null) return null;
        int i = side / 2;
        boolean minimum = (side & 1) == 0;
        BigInteger value = minimum ? sharedLower[i] : sharedUpper[i];
        if (Objects.equals(value, minimum ? original.lower[i] : original.upper[i])) return null;
        if (view.substitution == null) return new Endpoint(i, minimum, value);
        var expression = view.substitution.coordinates().get(i);
        if (expression.terms().size() != 1) return null;
        var term = expression.terms().entrySet().iterator().next();
        var scale = term.getValue();
        if (scale.signum() == 0 || scale.bitLength() > 1024 || expression.constant().bitLength() > 1024) return null;
        if (scale.signum() < 0) minimum = !minimum;
        return new Endpoint(term.getKey(), minimum,
                IntegerBounds.preimage(value, scale, expression.constant(), minimum, budget));
    }

    // Versions describe publication, not delivery. A replay can stop
    // between the two sides of one column. Unfinished readers own both
    // their offset and the version they are currently acknowledging.
    static final class BoundCursor extends CountFactCursor {
        private long seen, reading;
    }

    /** Independently justify original and destination coordinates before importing a root bound. */
    int importProofBounds(View view, BoundCursor cursor, CountLcg solver) {
        var journal = budget.proofJournal();
        if (journal == null || sharedLower == null || !sharesBounds(view)) return 0;
        cursor.bind(this, view, solver, false);
        if (cursor.seen >= factVersion || !cursor.ready(2 * original.lower.length, budget) ||
                original.lower.length > 1024 || view.lower.length > 1024 || original.rows.size() > 2048 || view.rows.size() > 2048 ||
                Arrays.stream(original.lower).anyMatch(value -> value.signum() < 0) ||
                Arrays.stream(view.lower).anyMatch(value -> value.signum() < 0))
            return 0;
        if (cursor.reading == cursor.seen) cursor.reading = factVersion;
        long started = budget.threadTicks(), allowance = Math.min(32768, budget.remainingWork() / 32);
        long terms = original.shape.terms + view.shape.terms + original.rows.size() + view.rows.size() +
                2L * (original.lower.length + view.lower.length);
        if (view.substitution != null) {
            terms += view.substitution.coordinates().size();
            for (var expression : view.substitution.coordinates()) terms += expression.terms().size();
        }
        // Include certificate scratch even if the archive declines admission.
        // Large/expensive implications remain optional and leave the ordinary
        // solver and its unmodified domain available.
        long bytes = 1024L + 256L * terms;
        if (terms >= allowance || !cursor.reserve(budget, bytes, 8)) return 0;
        try {
            budget.charge(terms);
            var originalAxioms = List.copyOf(CountAffineProof.axioms(original));
            var targetAxioms = view == original ? originalAxioms : List.copyOf(CountAffineProof.axioms(view));
            var targetMapping = CountAffineProof.mapping(view);
            int imported = 0;
            int start = cursor.next;
            for (; cursor.next < 2 * original.lower.length; cursor.advance()) {
                long left = allowance - (budget.workSince(started));
                if (left <= 0 || imported == 16) return imported;
                budget.check();
                if (updated != null && (updated[cursor.next] <= cursor.seen || updated[cursor.next] > cursor.reading)) continue;
                int i = cursor.next / 2;
                boolean minimum = (cursor.next & 1) == 0;
                BigInteger value = minimum ? sharedLower[i] : sharedUpper[i];
                BigInteger baseline = minimum ? original.lower[i] : original.upper[i];
                if (value == null || baseline != null && (minimum ? value.compareTo(baseline) <= 0 : value.compareTo(baseline) >= 0)) continue;
                var row = new ExactLinearProgram.Constraint(Map.of(i, minimum ? BigInteger.ONE.negate() : BigInteger.ONE), minimum ? value.negate() : value);
                var target = view.substitution == null ? row : view.substitution.row(row, budget);
                target = CountReduction.normalize(target);
                if (target.terms().size() != 1) continue;
                var term = target.terms().entrySet().iterator().next();
                int id = term.getKey();
                boolean lowerBound = term.getValue().signum() < 0;
                BigInteger endpoint = lowerBound ? target.upper().negate() : target.upper();
                if (lowerBound ? endpoint.compareTo(view.lower[id]) <= 0 : view.upper[id] != null && endpoint.compareTo(view.upper[id]) >= 0) continue;
                // Without a per-coordinate version (journal attached late),
                // do not reuse a receipt across updates during this read.
                if (!cursor.recorded(journal) || updated == null && cursor.reading != factVersion) {
                    var originalClause = List.of(CountAffineProof.opposite(CountProof.row(row)));
                    var targetClause = view == original && target.equals(row) ? originalClause :
                            List.of(CountAffineProof.opposite(CountProof.row(target)));
                    var proof = new CountAffineConflictProof.Certificate(original.lower.length, originalAxioms,
                            CountAffineConflictProof.clause(original.lower.length, originalAxioms, originalClause), List.of(),
                            originalClause, view.lower.length, targetAxioms, targetMapping, targetClause);
                    left = allowance - (budget.workSince(started));
                    // One retry with a fresh allowance. An oversized proof
                    // must not starve all later columns in the stream.
                    var verdict = left > 0 ? CountAffineConflictProof.verify(proof, left, budget::charge) :
                            CountProof.Verdict.INCOMPLETE;
                    if (verdict == CountProof.Verdict.INCOMPLETE && cursor.next != start) return imported;
                    if (verdict != CountProof.Verdict.VERIFIED || !new CountProof.Export(journal, budget).add(proof)) continue;
                    cursor.recordedAt(journal);
                }
                if (solver.learn(target, cursor)) imported++;
                if (cursor.waiting()) {
                    cursor.includeScratch(bytes);
                    return imported;
                }
            }
            cursor.next = 0;
            cursor.seen = cursor.reading;
            return imported;
        } finally {
            budget.release(bytes);
        }
    }

    /** Conditional facts remain guarded by the exporting engine's initial domains. */
    void publishConflicts(View view, Domains scope, List<CountConflict> learned, int from, Object origin) {
        publishConflicts(view, scope, learned, new CountFactCursor(from), origin);
    }

    void publishConflicts(View view, Domains scope, List<CountConflict> learned, CountFactCursor cursor, Object origin) {
        if (!cursor.ready(learned.size(), budget) || !sharesBounds(view)) return;
        if ((scope.lower != view.lower || scope.upper != view.upper) && scope.lower.length > budget.remainingWork() / 8) return;
        if (conflicts == null) conflicts = CountViewConflicts.create(budget, original);
        if (conflicts != null) conflicts.publish(view, scope.lower, scope.upper, learned, cursor, origin);
    }

    int conflictVersion() {
        return conflicts == null ? 0 : conflicts.version();
    }

    int importConflicts(View view, CountFactCursor cursor, Object origin, CountLcg solver) {
        if (conflicts == null || cursor.next >= conflicts.version() || !sharesBounds(view)) return 0;
        return conflicts.transfer(view, cursor, origin, item -> solver.learn(item, cursor));
    }

    int importConflicts(View view, CountFactCursor cursor, Object origin, CountCdcl solver) {
        if (conflicts == null || cursor.next >= conflicts.version() || !sharesBounds(view)) return 0;
        return conflicts.transfer(view, cursor, origin, item -> solver.learn(item, cursor));
    }

    BigInteger[] restoreAndCheck(View view, BigInteger[] counts) {
        try (var costs = budget.trace(PlanningCostTrace.Stage.RESTORE)) {
            return restoreAndCheckMeasured(view, counts);
        }
    }

    private BigInteger[] restoreAndCheckMeasured(View view, BigInteger[] counts) {
        if (counts == null) return null;
        BigInteger[] result = view.restore(counts);
        if (result == null || result.length != original.lower.length) return invalidCandidate(view, "Unmapped count model");
        for (int i = 0; i < result.length; i++) {
            budget.check();
            if (result[i].compareTo(original.lower[i]) < 0 || original.upper[i] != null && result[i].compareTo(original.upper[i]) > 0)
                return invalidCandidate(view, "Restored counts violate original domain");
        }
        for (var row : original.rows) {
            BigInteger total = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.check();
                total = total.add(term.getValue().multiply(result[term.getKey()]));
            }
            if (total.compareTo(row.upper()) > 0) return invalidCandidate(view, "Restored counts violate original constraint");
        }
        return result;
    }

    private BigInteger[] invalidCandidate(View view, String reason) {
        if (view.semantics == Semantics.EQUIVALENT) throw new IllegalStateException(reason);
        return null;
    }

    private static Shape shape(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high, PlanningBudget budget) {
        long terms = 0, unitTerms = 0, demand = 0, supply = 0, unitDemand = 0, unitSupply = 0;
        int bits = 1, unfixed = 0, possibleGroups = 0;
        int index = 0, resourceRow = -1, widest = 0, unitRows = 0, weightedRows = 0;
        int weightedSizes = 0, violations = 0;
        boolean uniformRows = true, weightedPair = false, messageRows = true;
        for (var row : rows) {
            int signs = 0, freeTerms = 0;
            BigInteger first = null;
            boolean equal = true, unit = true;
            for (var term : row.terms().entrySet()) {
                budget.check();
                terms++;
                var coefficient = term.getValue();
                bits = Math.max(bits, coefficient.bitLength());
                if (coefficient.signum() != 0 && !low[term.getKey()].equals(high[term.getKey()])) {
                    signs |= coefficient.signum() > 0 ? 1 : 2;
                    freeTerms++;
                    if (unit) unit = coefficient.equals(BigInteger.ONE) || coefficient.equals(MINUS_ONE);
                    if (first == null) first = coefficient;
                    else equal &= first.equals(coefficient);
                }
            }
            // Opposite raw faces have equal arity and both include a
            // non-unit term. Fixed terms are still in the declared row.
            int size = row.terms().size();
            if (row.upper().signum() < 0) violations++;
            if (size >= 2 && size <= CountEqualitySupport.MAX_TERMS && (!unit || freeTerms != size)) {
                int bit = 1 << size;
                weightedPair |= (weightedSizes & bit) != 0;
                weightedSizes |= bit;
            }
            // The message compiler checks all rows, including singletons.
            messageRows &= size > 0 && size <= CountMessageSearch.MAX_TERMS;
            uniformRows &= signs != 3;
            if (freeTerms >= 2) {
                if (signs == 1) supply += freeTerms;
                if (signs == 2) demand += freeTerms;
            }
            if (signs == 1 && equal && freeTerms >= 2 && freeTerms <= 8) possibleGroups++;
            if (unit && freeTerms >= 2) {
                unitRows++;
                unitTerms += freeTerms;
                if (signs == 1) unitSupply += freeTerms;
                if (signs == 2) unitDemand += freeTerms;
            }
            if (!unit && freeTerms >= 2) weightedRows++;
            if (!equal && signs == 1 && freeTerms > widest) {
                resourceRow = index;
                widest = freeTerms;
            }
            index++;
        }
        for (int i = 0; i < low.length; i++) {
            if (!low[i].equals(high[i])) unfixed++;
            if (low[i].signum() != 0) violations = 0;
        }
        // Four disjoint capacity groups of at least two coordinates are needed.
        // Counting possible rows only rejects impossible shapes; overlap and
        // exact capacities remain the specialist's admission responsibility.
        // Price only a broad capacity backed by enough unit incidences
        // to cover its variables. A small unrelated incidence subgraph
        // gives a weak relaxation of a dense packing problem.
        boolean price = unitRows >= 2 && unitTerms >= widest && (long) widest * widest > terms;
        // A priority signal only. Prefer the flow engine on ordinary
        // unit networks. A table needs signed groups and a plausible
        // cover of the unfixed coordinates.
        boolean priced = demand != 0 && supply != 0 && demand + supply >= unfixed && weightedRows > 0;
        return new Shape(low.length, terms, bits, unfixed, uniformRows && possibleGroups >= 4 && unfixed >= 8,
                price ? resourceRow : -1, price && weightedRows == 1, weightedPair, messageRows, violations,
                priced, unfixed > 0 && unitSupply >= unfixed && unitDemand >= unfixed);
    }

    @Override
    public void close() {
        for (var structure : packingStructures.values()) structure.close();
        packingStructures.clear();
        if (cuts != null) cuts.close();
        cuts = null;
        if (conflicts != null) conflicts.close();
        conflicts = null;
        views.clear();
        auxiliaryViews.clear();
        sharedLower = sharedUpper = null;
        boundSides = null;
        directSnapshot = null;
        initialStride = initialReduced = null;
        waitingView = null;
        updated = null;
        budget.release(memory);
        memory = 0;
    }
}
