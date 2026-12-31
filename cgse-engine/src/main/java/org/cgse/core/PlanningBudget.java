// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** One request's cumulative limits; a work slice never creates another budget. */
public final class PlanningBudget {

    // Sixteen ticks per existing work unit. Small literal inspections need not
    // cost as much as big-integer elimination. Integer ticks keep scheduling
    // reproducible; wall time, cancellation and memory remain independent caps.
    static final int WORK_SCALE = 16;

    enum Operation {

        SCAN(4),
        INTEGER(8),
        RATIONAL(64);

        final int ticks;

        Operation(int ticks) {
            this.ticks = ticks;
        }
    }

    public enum Limit {
        TIMEOUT,
        SEARCH_LIMIT,
        MEMORY_LIMIT,
        GRAPH_LIMIT,
        QUEUE_LIMIT
    }

    /** Identifies where admission failed without changing the resource limit. */
    public enum LimitSite { OTHER, CATALOG_VARIANTS, LOCAL_EXPANSION, GLOBAL_EXPANSION, GLOBAL_MEMORY }

    public enum Phase {
        QUEUED,
        SNAPSHOT,
        BUILD,
        ANALYSE,
        SOLVE,
        VERIFY,
        COMPLETE
    }

    /** Origin of an execution witness submitted to the outer plan validator. */
    public enum CandidateOrigin {
        SOURCE_GRAPH, BOOTSTRAP, STOCK_VIEW, SUPPORT_NEIGHBORHOOD, ALLOCATION, INTEGER_COUNTS, STOCK_WITNESS, PLAN_REUSE
    }

    public enum CandidateOutcome { ACCEPTED, REJECTED, INCONCLUSIVE, ABANDONED, INVALID }

    private final long timeoutNanos;
    private boolean acyclicUnitFlow = true;
    private java.util.function.BiPredicate<Object, Object> compatibleUnits =
            (left, right) -> left instanceof String && right instanceof String;
    private volatile boolean attemptStopped, retiring;
    // Independent ledgers for this request still have a single scheduler owner.
    private Object requestIdentity = new Object();
    private volatile Limit lastObservedLimit;
    private volatile LimitEvent lastLimit;
    private final long maxNodes;
    private final long maxCompilationNodes;
    private final long maxCachePreparationTicks;
    private final long maxBytes;
    private PlanningWorkspaces workspaces;
    private final BooleanSupplier cancelled;
    private final LongSupplier clock;
    private final long submitted;
    private final AtomicLong started = new AtomicLong(Long.MIN_VALUE);
    private final AtomicLong nodes = new AtomicLong();
    // Structural compilation and search have separate allowances. Both are
    // cumulative across every worker, share memory/time/cancellation, and feed
    // the same local work clock so compilation still yields fairly.
    private final AtomicLong compilationNodes = new AtomicLong();
    // The first rejecting CAS publishes the exact admitted prefix. Later
    // requests still contribute their full attempted cost to diagnostics.
    private long admittedSearchTicks, admittedCompilationTicks;
    // Optional retention has its own small request-wide account. It must never
    // consume search/compilation slices or abort an order when this cap is full.
    static final long CACHE_PREPARATION_WORK = 8192;
    private long cachePreparationTicks;
    private final AtomicLong refillVisits = new AtomicLong();
    // The common case is a slice running repeatedly on one worker. Workers
    // sharing a request have distinct clocks even when continuations migrate.
    // No idle scheduler thread retains a completed request.
    private volatile WorkerWork primaryWorker;
    private final Map<Thread, WorkerWork> workers = new ConcurrentHashMap<>();
    private volatile boolean countThreadWork;

    private static final class WorkerWork {
        final Thread thread;
        // Each component is bounded by its request ledger. Annotations contribute
        // to slice fairness only, never to a search or compilation allowance.
        long searchTicks, compilationTicks, annotations, auxiliaryTicks;

        void advance(long ticks, boolean compilation) {
            if (compilation) compilationTicks += ticks;
            else searchTicks += ticks;
        }

        WorkScope scope;
        AnytimeQueue.Turn turn;
        Visit visit;
        WorkerWork priorAccount;
        long visitStart;

        long serviceTicks() {
            return searchTicks + compilationTicks + annotations * WORK_SCALE + auxiliaryTicks;
        }

        boolean yielded(AnytimeQueue.Turn turn) {
            return turn != null && turn.spent(serviceTicks()) || visit != null && visit.spent();
        }

        Parked parked;
        Retained retained;
        int projections;
        final PlanningCostTrace.Stack trace = new PlanningCostTrace.Stack();

        WorkerWork(Thread thread) { this.thread = thread; }
    }

    private WorkerWork workerWork() {
        WorkerWork worker = primaryWorker;
        Thread thread = Thread.currentThread();
        if (worker != null && worker.thread == thread) return worker;
        return workerFor(thread);
    }

    private WorkerWork workerFor(Thread thread) {
        WorkerWork worker = workers.get(thread);
        if (worker == null) worker = workers.computeIfAbsent(thread, WorkerWork::new);
        if (primaryWorker == null) primaryWorker = worker;
        return worker;
    }

    private final AtomicLong reservedBytes = new AtomicLong();
    private PlanningMemory.Account memoryAccount;
    private boolean ownsMemoryAccount;
    private final AtomicLong peakBytes = new AtomicLong();
    private final AtomicBoolean cancelRequested = new AtomicBoolean();
    private volatile Runnable cancelListener;
    private volatile PlanningBudget sponsor;
    private final AtomicBoolean linkedFlowClaimed = new AtomicBoolean();
    private volatile Phase phase = Phase.QUEUED;
    private volatile String failureDetail = "";
    private final Deque<String> diagnostics = new ArrayDeque<>();
    private static final ThreadMXBean CPU_CLOCK = ManagementFactory.getThreadMXBean();
    private final AtomicLongArray phaseNanos = new AtomicLongArray(Phase.values().length);
    private final AtomicLongArray phaseCpuNanos = new AtomicLongArray(Phase.values().length);
    private final AtomicLong activeWorkers = new AtomicLong(), peakWorkers = new AtomicLong(), maxSlice = new AtomicLong();
    private volatile boolean measuring;
    private volatile PlanningCostTrace costTrace;
    private volatile CountProof.Journal proofJournal;
    private final Map<String, long[]> strategyTotals = new LinkedHashMap<>();
    private final Map<CandidateOrigin, long[]> candidateTotals = new EnumMap<>(CandidateOrigin.class);
    private long firstVerifiedSearch = -1, firstVerifiedCompilation = -1, firstVerifiedNanos = -1;

    /** Optional bounded certificate export; normal planning does not allocate proof archives. */
    public void proofJournal(CountProof.Journal journal) {
        proofJournal = journal;
    }

    CountProof.Journal proofJournal() {
        var journal = proofJournal;
        return journal != null && workerWork().projections == 0 ? journal : null;
    }

    /** Synchronous counterfactual evaluation. Share work, time and memory,
     * but neither export local proofs nor reclaim the parent's search state.
     * Re-enter on the executing worker for each visit. */
    static final class Projection implements AutoCloseable {
        private final WorkerWork worker;
        private final Parked parked;
        private final Retained retained;

        private Projection(WorkerWork worker) {
            this.worker = worker;
            parked = worker.parked;
            retained = worker.retained;
            worker.parked = null;
            worker.retained = null;
            worker.projections++;
        }

        @Override public void close() {
            worker.projections--;
            worker.parked = parked;
            worker.retained = retained;
        }
    }

    Projection projection() { return new Projection(workerWork()); }

    /** Optional export only. A single snapshot is both checked and written,
     * even when a caller replaces the journal while an arm is suspended.
     * Certificate validation and admission of shared cuts stay outside. */
    void exportProof(Consumer<CountProof.Export> append) {
        var sink = proofJournal();
        if (sink == null) return;
        try {
            if (!tryProofScans(1) || !sink.hasExportSpace()) {
                sink.markIncomplete();
                return;
            }
            append.accept(new CountProof.Export(sink, this));
        } catch (RuntimeException failure) {
            sink.markIncomplete();
            PlanRetention.secondaryFailure(this, "proof_export", failure);
        }
    }

    // A full replay archive can hold at most this many logical list slots.
    // Charge failed preparations too. Replacing an archive or changing workers
    // cannot reset the allowance. This work only affects scheduling fairness.
    private long proofScans;

    boolean tryProofScans(long count) {
        if (count < 0) throw new IllegalArgumentException("Negative proof scan count");
        checkpoint();
        synchronized (this) {
            if (count > CountProof.MAX_EXPORT_SCANS - proofScans) return false;
            proofScans += count;
            if (countThreadWork) workerWork().auxiliaryTicks += count * Operation.SCAN.ticks;
            return true;
        }
    }

    /** Do not repeat speculative lot linking when lowering a captured order to fixed recipes. */
    boolean claimLinkedFlow() { return linkedFlowClaimed.compareAndSet(false, true); }

    public PlanningBudget(long milliseconds, long maxNodes, BooleanSupplier cancelled) {
        this(milliseconds, maxNodes, 64L << 20, cancelled, System::nanoTime);
    }

    public PlanningBudget(long milliseconds, long maxNodes, long maxBytes, BooleanSupplier cancelled, LongSupplier clock) {
        this(milliseconds, maxNodes, maxNodes, CACHE_PREPARATION_WORK, maxBytes, cancelled, clock);
    }

    /** Independent cumulative search, compilation and optional retention allowances. Zero disables retention. */
    public PlanningBudget(long milliseconds, long maxNodes, long maxCompilationNodes, long maxCachePreparationWork,
                          long maxBytes, BooleanSupplier cancelled, LongSupplier clock) {
        if (milliseconds < 0 || maxNodes <= 0 || maxCompilationNodes <= 0 || maxCachePreparationWork < 0 || maxBytes <= 0)
            throw new IllegalArgumentException("Invalid planning limits");
        this.timeoutNanos = Math.multiplyExact(milliseconds, 1_000_000L);
        this.maxNodes = maxNodes;
        this.maxCompilationNodes = maxCompilationNodes;
        this.maxCachePreparationTicks = Math.min(maxCachePreparationWork, Long.MAX_VALUE / WORK_SCALE) * WORK_SCALE;
        this.maxBytes = maxBytes;
        this.cancelled = cancelled;
        this.clock = clock;
        this.submitted = clock.getAsLong();
    }

    /**
     * @deprecated The solver is selected by the model. Kept for hosts compiled
     * against the 0.5 constructor descriptor. Both arguments use the same pipeline.
     */
    @Deprecated
    public PlanningBudget(long milliseconds, long maxNodes, long maxCompilationNodes, long maxCachePreparationWork,
                          long maxBytes, BooleanSupplier cancelled, LongSupplier clock, boolean ignoredNext) {
        this(milliseconds, maxNodes, maxCompilationNodes, maxCachePreparationWork, maxBytes, cancelled, clock);
        // Older hosts use this descriptor to collect stage and candidate costs.
        enableMetrics();
    }

    /** Scale one allowance once, using the scheduler's admitted width. Every
     * branch continues to debit the same request-wide account at full cost. */
    public static long parallelWorkLimit(long base, int workers, boolean expanded) {
        if (base <= 0 || workers <= 0) throw new IllegalArgumentException("Invalid planning limits");
        if (!expanded || workers == 1) return base;
        return base > Long.MAX_VALUE / workers ? Long.MAX_VALUE : base * workers;
    }

    public void start() {
        if (started.get() == Long.MIN_VALUE) started.compareAndSet(Long.MIN_VALUE, clock.getAsLong());
    }

    public void phase(Phase next) {
        if (next != Phase.QUEUED) start();
        if (measuring) {
            WorkScope scope = workerWork().scope;
            if (scope != null && scope.current != next) {
                scope.flush();
                scope.current = next;
            }
        }
        phase = next;
    }

    public Phase phase() {
        return phase;
    }

    public void check() {
        chargeTicks(WORK_SCALE);
    }

    public void compilationCheck() {
        chargeTicks(WORK_SCALE, true);
    }

    int compilationScan() {
        chargeTicks(Operation.SCAN.ticks, true);
        return Operation.SCAN.ticks;
    }

    /** Optional cache preparation only; deduction, restoration and validation still use search work. */
    boolean tryCacheScan(int count) {
        return tryCacheOperations(Operation.SCAN, 0, count);
    }

    boolean tryCacheOperations(Operation operation, int bits, int count) {
        if (count < 0) throw new IllegalArgumentException("Negative operation count");
        int words = (int) Math.max(1, Math.min(32, (Math.max(0, bits) + 63L) / 64));
        long ticks = (long) count * operation.ticks * (operation == Operation.SCAN ? 1 : words);
        return tryCacheTicks(ticks);
    }

    /** Checking a saved copy for future use is retention, not a current-order deduction. */
    boolean tryCacheCharge(long units) {
        if (units < 0) throw new IllegalArgumentException("Negative work");
        return tryCacheTicks(units > Long.MAX_VALUE / WORK_SCALE ? Long.MAX_VALUE : units * WORK_SCALE);
    }

    /**
     * Optional cache preparation has an independent, refusal-only work cap.
     * A broken writer is a miss. A real stop still belongs to the caller:
     * an unfinished search must stop, an accepted witness can be delivered.
     */
    void prepareCache(String stage, Runnable write) {
        try {
            write.run();
        } catch (RuntimeException failure) {
            PlanRetention.checkSignal(failure);
            var limit = PlanRetention.exhaustion(failure);
            if (limit != null) throw limit;
            note(stage, "declined_cache_write; failure=" + failure.getClass().getName());
        }
    }

    private boolean tryCacheTicks(long ticks) {
        checkpoint();
        synchronized (this) {
            if (ticks > maxCachePreparationTicks - cachePreparationTicks) return false;
            cachePreparationTicks += ticks;
            if (countThreadWork) workerWork().auxiliaryTicks += ticks;
            return true;
        }
    }

    /** Independent retention work; excluded from search, compilation and continuation quotas. */
    public synchronized long cachePreparationWork() { return units(cachePreparationTicks); }

    /** Pay each source, edge or receipt visit once. The view is finite
     * and resumable. Its lifetime is bounded by its inputs, spare storage
     * and the normal deadline, not by an independent search grant. */
    void refillVisit() {
        checkpoint();
        refillVisits.incrementAndGet();
        if (countThreadWork) workerWork().annotations++;
    }

    /** Completed diagnostic visits, separate from search, compilation and cache preparation. */
    public long refillDiagnosticWork() { return refillVisits.get(); }

    /** Whole work units still admissible; fractional retention and all workers share this balance. */
    synchronized long remainingCachePreparationWork() {
        return (maxCachePreparationTicks - cachePreparationTicks) / WORK_SCALE;
    }

    void compilationCharge(long units) {
        chargeTicks(toTicks(units), true);
    }

    /** Account bounded independent checker work without a second per-unit loop. */
    void charge(long units) {
        chargeTicks(toTicks(units));
    }

    private static long toTicks(long units) {
        if (units < 0) throw new IllegalArgumentException("Negative work");
        return units > Long.MAX_VALUE / WORK_SCALE ? Long.MAX_VALUE : units * WORK_SCALE;
    }

    /** Returns charged ticks so a local continuation uses the same cost model. */
    int operation(Operation operation, int bits) {
        int words = (int) Math.max(1, Math.min(32, (Math.max(0, bits) + 63L) / 64));
        int ticks = operation.ticks * (operation == Operation.SCAN ? 1 : words);
        chargeTicks(ticks);
        return ticks;
    }

    /** Same exact ticks as individual operations, for a bounded primitive loop.
     * Call before mutating its state; callers keep cancellation boundaries small. */
    long operations(Operation operation, int bits, int count) {
        if (count < 0) throw new IllegalArgumentException("Negative operation count");
        int words = (int) Math.max(1, Math.min(32, (Math.max(0, bits) + 63L) / 64));
        long ticks = (long) count * operation.ticks * (operation == Operation.SCAN ? 1 : words);
        chargeTicks(ticks);
        return ticks;
    }

    /** A small mixed loop pays for both sorts of operations at one checkpoint. */
    void wordOperations(int integers, int scans) {
        if ((integers | scans) < 0) throw new IllegalArgumentException("Negative operation count");
        chargeTicks((long) integers * Operation.INTEGER.ticks + (long) scans * Operation.SCAN.ticks);
    }

    private void chargeTicks(long ticks) {
        chargeTicks(ticks, false);
    }

    private void chargeTicks(long ticks, boolean compilation) {
        checkpoint();
        AtomicLong account = compilation ? compilationNodes : nodes;
        long cap = tickLimit(compilation);
        long previous;
        do {
            previous = account.get();
            if (ticks > cap - previous) throw rejectCharge(account, ticks, cap, compilation);
        } while (!account.compareAndSet(previous, previous + ticks));
        accountCharge(ticks, compilation);
    }

    private long tickLimit(boolean compilation) {
        long units = compilation ? maxCompilationNodes : maxNodes;
        // Long.MAX_VALUE is reserved for sticky accounting overflow.
        return units > Long.MAX_VALUE / WORK_SCALE ? Long.MAX_VALUE - 1 : units * WORK_SCALE;
    }

    private Exhausted rejectCharge(AtomicLong account, long ticks, long cap, boolean compilation) {
        long previous, total;
        // Only rejected debits serialize. A smaller racing debit can still
        // commit until the first crossing, so take the prefix from the
        // successful CAS rather than the caller's failed observation.
        synchronized (account) {
            do {
                previous = account.get();
                total = previous + Math.min(ticks, Long.MAX_VALUE - previous);
                if (previous <= cap) {
                    if (compilation) admittedCompilationTicks = previous;
                    else admittedSearchTicks = previous;
                }
            } while (!account.compareAndSet(previous, total));
        }
        accountCharge(total - previous, compilation);
        return exhausted(Limit.SEARCH_LIMIT, rejectionDetail(total, compilation));
    }

    /** Prefix actually accepted, excluding rejected attempts in the diagnostic counters.
     * The crossing CAS publishes its prefix before any reader sees an over-limit total. */
    long admittedTicks(boolean compilation) {
        long total = (compilation ? compilationNodes : nodes).get();
        if (total <= tickLimit(compilation)) return total;
        return compilation ? admittedCompilationTicks : admittedSearchTicks;
    }

    private String rejectionDetail(long total, boolean compilation) {
        long admitted = admittedTicks(compilation);
        String reason = total == Long.MAX_VALUE ?
                (compilation ? "compilation_work_accounting_overflow" : "work_accounting_overflow") :
                (compilation ? "compilation_work=" : "search_work=") + units(total) + "/" +
                        (compilation ? maxCompilationNodes : maxNodes);
        return reason + "; admitted_ticks=" + admitted + "; refused_ticks=" + (total - admitted);
    }

    /** A queued partition has not started any work. Retire it before its
     * supplier mutates state on an already rejected ledger. Existing workers
     * still drain and their owner can harvest all completed conclusions. */
    void checkPartition(Phase phase) {
        checkpoint();
        if (phase != Phase.BUILD && phase != Phase.SOLVE) return;
        boolean compilation = phase == Phase.BUILD;
        long attempted = (compilation ? compilationNodes : nodes).get();
        if (attempted > tickLimit(compilation))
            throw new Exhausted(Limit.SEARCH_LIMIT, rejectionDetail(attempted, compilation));
    }

    // The sum of two nonnegative tick counters may need the unsigned high bit.
    private static long combinedUnits(long search, long compilation) {
        long ticks = search + compilation;
        return (ticks >>> Integer.numberOfTrailingZeros(WORK_SCALE)) + ((ticks & (WORK_SCALE - 1)) == 0 ? 0 : 1);
    }

    static long units(long ticks) {
        return ticks / WORK_SCALE + (ticks % WORK_SCALE == 0 ? 0 : 1);
    }

    private void accountCharge(long ticks, boolean compilation) {
        PlanningCostTrace trace = costTrace;
        if (countThreadWork) {
            WorkerWork counter = workerWork();
            counter.advance(ticks, compilation);
            if (trace != null) trace.charge(counter.trace, ticks, compilation);
        } else if (trace != null) trace.charge(ticks, compilation);
    }

    /**
     * Fractional costs belong to the state being resumed. Accumulate the
     * change in the rounded total across visits to the same state. A
     * positive visit can legitimately cost zero more units. Detect stalls
     * with the raw tick mark, never with the rounded delta.
     * Like Meter, mutated by the owner of the continuation only.
     */
    static final class Charges {
        private long ticks;

        void reset() { ticks = 0; }

        long pending(PlanningBudget budget, long start) {
            return pendingTicks(budget.threadTicks() - start);
        }

        long add(PlanningBudget budget, long start) {
            return addTicks(budget.threadTicks() - start);
        }

        long pendingSearch(PlanningBudget budget, long start) {
            return pendingTicks(budget.threadSearchTicks() - start);
        }

        long addSearch(PlanningBudget budget, long start) {
            return addTicks(budget.threadSearchTicks() - start);
        }

        private long pendingTicks(long additional) {
            return combinedUnits(ticks, additional) - combinedUnits(ticks, 0);
        }

        long addTicks(long additional) {
            long units = pendingTicks(additional);
            ticks += additional;
            return units;
        }
    }

    /**
     * Service of one retained computation. Only the current call has a worker
     * baseline. Accumulate fractional ticks before rounding, excluding both
     * concurrent siblings and other frontiers visited during a suspension.
     * The request ledger remains the authority for hard limits.
     */
    static final class Meter implements AutoCloseable {
        private WorkerWork worker;
        private long search, compilation;
        private long searchStart, compilationStart;

        Meter enter(PlanningBudget budget) {
            if (worker != null) throw new IllegalStateException("Meter already in use");
            worker = budget.measuredWorker();
            searchStart = worker.searchTicks;
            compilationStart = worker.compilationTicks;
            return this;
        }

        private long searchTicks() {
            return worker == null ? search : search + (worker.searchTicks - searchStart);
        }

        private long compilationTicks() {
            return worker == null ? compilation : compilation + (worker.compilationTicks - compilationStart);
        }

        // An enclosing owner may perform a separate check of this
        // proposal. The request has already been charged for that work.
        void includeSearchTicks(long ticks) {
            if (worker != null || ticks < 0) throw new IllegalStateException("Invalid external visit");
            search += Math.min(ticks, Long.MAX_VALUE - search);
        }

        long search() { return units(searchTicks()); }
        long compilation() { return units(compilationTicks()); }
        long work() { return combinedUnits(searchTicks(), compilationTicks()); }

        @Override public void close() {
            search = searchTicks();
            compilation = compilationTicks();
            worker = null;
        }
    }

    private WorkerWork measuredWorker() {
        if (!countThreadWork) countThreadWork = true;
        return workerWork();
    }

    // A mark is local to ONE synchronous invocation. Subtract before
    // rounding. A continuation spanning invocations must keep a Meter.
    long threadTicks() {
        WorkerWork worker = measuredWorker();
        return worker.searchTicks + worker.compilationTicks;
    }

    long workSince(long mark) { return combinedUnits(threadTicks() - mark, 0); }

    // A scheduling slice must yield even when it only prepares caches or
    // presents an incumbent. This clock never debits the solver.
    long serviceTicks() { return measuredWorker().serviceTicks(); }

    /**
     * One logical FIFO slice, possibly dispatched several times. Switching
     * accounts keeps service, never search work or resource limits. Only
     * integer service deltas survive a suspension, never a worker mark.
     */
    static final class Visit implements AutoCloseable {
        private final int limit;
        private final long nanos;
        private long deadline, carried;
        private WorkerWork accounts;
        private int steps, startSteps;

        Visit(int limit, long nanos) {
            this.limit = limit;
            this.nanos = nanos;
        }

        private boolean partition;

        Visit beginPartition(PlanningBudget account) {
            partition = true;
            return begin(account);
        }

        Visit begin(PlanningBudget initial) {
            if (accounts != null) throw new IllegalStateException("Overlapping worker visits");
            startSteps = steps;
            deadline = System.nanoTime() + nanos;
            link(initial.measuredWorker());
            return this;
        }

        void attach(PlanningBudget budget) {
            if (accounts == null || accounts.thread != Thread.currentThread())
                throw new IllegalStateException("Changing account outside a scheduler visit");
            link(budget.measuredWorker());
        }

        private void link(WorkerWork worker) {
            if (worker.visit == this) return;
            if (worker.visit != null) throw new IllegalStateException("Nested scheduler visit");
            worker.visit = this;
            worker.visitStart = worker.serviceTicks();
            worker.priorAccount = accounts;
            accounts = worker;
        }

        private boolean spent() {
            // Sum unrounded deltas before applying the existing ceil rule.
            long remaining = (limit - 1L) * WORK_SCALE - carried;
            for (var w = accounts; w != null; w = w.priorAccount) {
                long used = w.serviceTicks() - w.visitStart;
                if (Long.compareUnsigned(used, remaining) > 0) return true;
                remaining -= used;
            }
            return false;
        }

        boolean finished() {
            // Wall time gates outer dispatches, not the search trajectory
            // inside a ticket. Even the shortest visit gets a first dispatch.
            return steps >= limit || spent() || steps != startSteps && System.nanoTime() - deadline >= 0;
        }
        void admitted() { steps++; }

        @Override public void close() {
            // Only service paid by this request crosses a wall-clock preemption.
            // A fresh credit on each resume changes which peer is selected next.
            boolean complete = steps >= limit || spent();
            while (accounts != null) {
                var w = accounts;
                if (!complete) carried += w.serviceTicks() - w.visitStart;
                accounts = w.priorAccount;
                w.visitStart = 0;
                w.priorAccount = null;
                w.visit = null;
            }
            if (complete) {
                carried = 0;
                steps = 0;
            }
        }
    }

    long serviceSince(long mark) { return combinedUnits(serviceTicks() - mark, 0); }

    // A turn lives only on its executing worker. Continuations move between
    // workers with the ticket's measured service, never with a clock mark.
    AnytimeQueue.Route route() {
        var turn = workerWork().turn;
        return turn == null ? null : turn.route();
    }

    AnytimeQueue.Turn enterTurn(AnytimeQueue.Turn turn) {
        var worker = measuredWorker();
        var outer = worker.turn;
        worker.turn = turn;
        return outer;
    }

    void leaveTurn(AnytimeQueue.Turn turn, AnytimeQueue.Turn outer) {
        var worker = workerWork();
        if (worker.turn != turn) throw new IllegalStateException("Wrong owner of scheduling turn");
        worker.turn = outer;
    }

    /** Cooperative handoff at a safe cursor boundary. Never a stop condition. */
    boolean yieldRequested() {
        var worker = workerWork();
        return worker.yielded(worker.turn);
    }

    boolean yieldRequested(AnytimeQueue.Turn turn) {
        return workerWork().yielded(turn);
    }

    /** A standalone step has no owner to schedule its next operation. */
    boolean continueTurn() {
        var worker = workerWork();
        return (worker.turn != null || worker.visit != null && worker.visit.partition) && !worker.yielded(worker.turn);
    }

    /** Cumulative display units. Do not subtract two rounded readings. */
    long threadWork() {
        WorkerWork counter = measuredWorker();
        return combinedUnits(counter.searchTicks, counter.compilationTicks) + counter.annotations;
    }

    /** Search continuation quotas exclude structural cache misses as well. */
    long threadSearchWork() {
        return units(threadSearchTicks());
    }

    /** Raw marks for the same call only. A suspended search keeps the
     * difference in ticks, never the mark or the worker that issued it. */
    long threadSearchTicks() { return measuredWorker().searchTicks; }

    long searchSince(long tickMark) { return units(threadSearchTicks() - tickMark); }

    /** @deprecated Compatibility query for 0.5 hosts. There is only one planning engine. */
    @Deprecated
    public boolean nextEnabled() { return true; }

    /** Optional unit-transfer orientation during acyclic domain compilation. */
    public PlanningBudget acyclicUnitFlow(boolean enabled) {
        acyclicUnitFlow = enabled;
        return this;
    }

    public boolean acyclicUnitFlow() { return acyclicUnitFlow; }

    /** Configure before submitting. Physical keys require an explicit unit contract. */
    public PlanningBudget unitCompatibility(java.util.function.BiPredicate<Object, Object> compatible) {
        compatibleUnits = java.util.Objects.requireNonNull(compatible);
        return this;
    }

    boolean sameUnit(Object a, Object b) {
        return a != null && b != null && compatibleUnits.test(a, b);
    }

    public Exhausted exhausted(Limit limit, String detail) {
        return exhausted(limit, detail, LimitSite.OTHER);
    }

    Limit lastObservedLimit() { return lastObservedLimit; }

    public Exhausted exhausted(Limit limit, String detail, LimitSite site) {
        lastObservedLimit = limit;
        // Snapshot the worker before nested scheduling and validation scopes unwind.
        var current = workerPhase();
        var context = traceContext();
        if (context == null) context = PlanningCostTrace.unscoped(current);
        lastLimit = new LimitEvent(limit, current, context, detail);
        note("limit_stage", context.origin() + "/" + context.stage());
        failureDetail = detail;
        note("limit", limit + ": " + detail);
        return new Exhausted(limit, detail, site);
    }

    public void failureDetail(String detail) {
        failureDetail = detail;
    }

    public String failureDetail() {
        return failureDetail;
    }

    /** A bounded trace of strategy transitions, not a record for every search node. */
    public synchronized void note(String stage, String detail) {
        String entry = stage + "@" + nodes() + ": " + detail;
        diagnostics.addLast(entry.length() > 768 ? entry.substring(0, 768) + "..." : entry);
        while (diagnostics.size() > 32) diagnostics.removeFirst();
    }

    public synchronized String diagnostics() {
        return String.join(" | ", diagnostics);
    }

    /**
     * Bounded control work can end a service slice, never a mathematical
     * search. The operation selected by this dispatch owns its own price.
     * Use actual search or compilation charges for processing model data.
     */
    void dispatch() { dispatch(1); }

    void dispatch(long units) {
        checkpoint();
        if (units < 0) throw new IllegalArgumentException("Negative dispatch work");
        if (countThreadWork) workerWork().auxiliaryTicks += units * WORK_SCALE;
    }

    /** Cancellation/time check without charging another search state. */
    public void checkpoint() {
        checkCancellation();
        checkDeadline();
    }

    private static final class AttemptStopped extends CancellationException {
        private final transient PlanningBudget account;

        AttemptStopped(PlanningBudget account) {
            super("Planning attempt stopped");
            this.account = account;
        }
    }

    boolean stoppedHere(Throwable failure) {
        return failure instanceof AttemptStopped stop && stop.account == this;
    }

    boolean sameRequest(PlanningBudget other) { return requestIdentity == other.requestIdentity; }

    void checkCancellation() {
        var owner = sponsor;
        if (cancelledByCaller(owner)) throw new CancellationException("Graph planning cancelled");
        if (attemptStopped || owner != null && owner.retiring) throw new AttemptStopped(this);
    }

    private void checkDeadline() {
        start();
        if (timeoutNanos != 0 && clock.getAsLong() - started.get() >= timeoutNanos)
            throw exhausted(Limit.TIMEOUT, "active_wall_ms=" + runningWallNanos() / 1_000_000L + "/" + timeoutNanos / 1_000_000L);
    }

    /** Each attempt starts fresh clocks. Player cancellation and any live
     * allocations in the request's shared pools survive a hand-off. */
    PlanningBudget independentSolve(BooleanSupplier requestCancelled) {
        return newAttempt(new AttemptSignal(this, requestCancelled, false));
    }

    PlanningBudget reviewAttempt(BooleanSupplier caller) {
        return newAttempt(new AttemptSignal(this, caller, true));
    }

    // Standalone solves may follow a cancelled attempt. A live request's
    // review additionally observes the request stop, never the local stop.
    private record AttemptSignal(PlanningBudget parent, BooleanSupplier extra, boolean live)
            implements BooleanSupplier {
        public boolean getAsBoolean() {
            return parent.retiring || live && parent.cancelRequested.get() ||
                    extra != parent.cancelled && extra.getAsBoolean() || parent.cancelled.getAsBoolean();
        }
    }

    private PlanningBudget newAttempt(AttemptSignal signal) {
        var attempt = new PlanningBudget(timeoutNanos / 1_000_000L, maxNodes, maxCompilationNodes,
                maxCachePreparationTicks / WORK_SCALE, maxBytes, signal, clock).shareMemory(this);
        if (metricsEnabled()) attempt.enableMetrics();
        return attempt;
    }

    /** The constructor supplies the shared portion. Configure once, before
     * publication or capture, with the width of the admitting scheduler. */
    public PlanningBudget parallelMemory(int workers, long bytesPerWorker) {
        if (workspaces != null || started.get() != Long.MIN_VALUE || peakBytes.get() != 0 || reservedBytes.get() != 0)
            throw new IllegalStateException("Planning workspace already in use");
        workspaces = new PlanningWorkspaces(maxBytes, workers, bytesPerWorker);
        return this;
    }

    /** Shared portion plus any worker credits. The global pool has a separate limit. */
    public long memoryLimitBytes() {
        return workspaces == null ? maxBytes : workspaces.limit;
    }

    public void reserve(long bytes) {
        reserve(bytes, false);
    }

    void reserveExpansion(long bytes) {
        reserve(bytes, true);
    }

    private void reserve(long bytes, boolean expansion) {
        if (bytes < 0) throw new IllegalArgumentException("Negative memory reservation");
        var denied = admit(bytes);
        if (denied == null) return;
        if (!expansion && reclaim(bytes, Reclaim.REQUIRED)) {
            denied = admit(bytes);
            if (denied == null) return;
        }
        if (denied == LimitSite.GLOBAL_MEMORY)
            throw exhausted(Limit.MEMORY_LIMIT, "global_planning_memory; requested_bytes=" + bytes +
                    (expansion ? "; site=cartesian_expansion" : ""),
                    expansion ? LimitSite.GLOBAL_EXPANSION : LimitSite.GLOBAL_MEMORY);
        throw exhausted(Limit.MEMORY_LIMIT, "reserved_bytes=" + reservedBytes.get() + "; requested_bytes=" + bytes +
                "; limit_bytes=" + memoryLimitBytes() + (expansion ? "; site=cartesian_expansion" : ""),
                expansion ? LimitSite.LOCAL_EXPANSION : LimitSite.OTHER);
    }

    interface Parked { boolean releaseFor(long shortage); }

    enum Pressure { CACHE, CHECKPOINT, RETIRE }
    interface Reclaimable { void trim(long request, Pressure level); }

    /** A stack per worker, not per suspended operation. On every tier give the
     * nearest owner first refusal. A parent may have cheap cache space even
     * when its child's only remaining option is abandoning useful work. */
    final class Retained implements AutoCloseable {
        private Reclaimable[] owners = new Reclaimable[2];
        private int depth;
        private boolean trimming;

        private void enter(Reclaimable state) {
            if (depth == owners.length) owners = java.util.Arrays.copyOf(owners, depth * 2);
            owners[depth++] = state;
        }

        private void trim(long request, Pressure level) {
            for (int i = depth - 1; i >= 0 && shortage(request) > 0; i--)
                owners[i].trim(request, level);
        }

        @Override public void close() {
            if (depth == 0) throw new IllegalStateException("Unbalanced retained work");
            owners[--depth] = null;
        }
    }

    /** Scope is synchronous and must be closed before returning a slice. */
    Retained retained(Reclaimable state) {
        WorkerWork worker = workerWork();
        if (worker.retained == null) worker.retained = new Retained();
        worker.retained.enter(state);
        return worker.retained;
    }

    long shortage(long bytes) {
        long local = Math.max(0, bytes - localAvailable());
        return memoryAccount == null ? local : Math.max(local, memoryAccount.shortage(bytes));
    }

    private enum Reclaim { CACHE_ONLY, OPTIONAL, REQUIRED }

    private boolean reclaim(long bytes, Reclaim mode) {
        if (bytes > memoryLimitBytes() || bytes == 0) return false;
        WorkerWork worker = workers.get(Thread.currentThread());
        if (worker == null) return false;
        var current = worker.retained;
        if (current != null && current.trimming) return false;
        if (current != null && current.depth == 0) current = null;
        if (current == null && (mode != Reclaim.OPTIONAL || worker.parked == null)) return false;
        long need = shortage(bytes);
        if (need > reservedBytes.get()) return false;
        if (need > 0 && current != null) {
            checkpoint();
            current.trimming = true;
            try {
                current.trim(bytes, Pressure.CACHE);
                if (mode == Reclaim.REQUIRED) {
                    current.trim(bytes, Pressure.CHECKPOINT);
                    current.trim(bytes, Pressure.RETIRE);
                }
            } finally { current.trimming = false; }
            need = shortage(bytes);
        }
        if (need > 0 && (mode != Reclaim.OPTIONAL || worker.parked == null || !worker.parked.releaseFor(need))) return false;
        checkpoint();
        return true;
    }

    // Synchronous and worker-local. A different search must never dismantle
    // a suspended view, even when both share a planning account.
    Parked parked(Parked parked) {
        WorkerWork worker = workerWork();
        Parked previous = worker.parked;
        worker.parked = parked;
        return previous;
    }

    /** A speculative index or sample must never retire a parked frontier.
     * Testing availableBytes() before a reclaiming request is insufficient:
     * another worker can still consume that space between the two calls. */
    boolean tryReserveSpare(long bytes) {
        if (bytes < 0) throw new IllegalArgumentException("Negative memory reservation");
        checkpoint();
        return admit(bytes) == null;
    }

    /** Borrow only from reconstructible caches, never from a live search checkpoint. */
    boolean tryReserveAfterCache(long bytes) {
        return tryReserveSpare(bytes) || reclaim(bytes, Reclaim.CACHE_ONLY) && admit(bytes) == null;
    }

    /** Optional strategies may decline a workspace without exhausting the order. */
    boolean tryReserve(long bytes) {
        if (tryReserveSpare(bytes)) return true;
        return reclaim(bytes, Reclaim.OPTIONAL) && admit(bytes) == null;
    }

    // No callback inside a CAS loop or a shared account lock. Return the
    // actual limiting ledger; a denied request never changes its peak.
    private LimitSite admit(long bytes) {
        if (workspaces != null) {
            int worker = PlanningScheduler.workerIndex();
            if (!workspaces.acquire(worker, bytes)) return LimitSite.OTHER;
            if (memoryAccount != null && !memoryAccount.reserve(bytes)) {
                workspaces.release(worker, bytes);
                return LimitSite.GLOBAL_MEMORY;
            }
            peakBytes.accumulateAndGet(reservedBytes.addAndGet(bytes), Math::max);
            return null;
        }
        long previous;
        do {
            previous = reservedBytes.get();
            if (bytes > maxBytes - previous) return LimitSite.OTHER;
        } while (!reservedBytes.compareAndSet(previous, previous + bytes));
        if (memoryAccount != null && !memoryAccount.reserve(bytes)) {
            reservedBytes.addAndGet(-bytes);
            return LimitSite.GLOBAL_MEMORY;
        }
        peakBytes.accumulateAndGet(previous + bytes, Math::max);
        return null;
    }

    public void release(long bytes) {
        if (bytes < 0) throw new IllegalStateException("Unbalanced planning memory reservation");
        long previous;
        do {
            previous = reservedBytes.get();
            if (bytes > previous) throw new IllegalStateException("Unbalanced planning memory reservation");
        } while (!reservedBytes.compareAndSet(previous, previous - bytes));
        if (memoryAccount != null) memoryAccount.release(bytes);
        if (workspaces != null) workspaces.release(PlanningScheduler.workerIndex(), bytes);
    }

    /** Attach before publishing this budget to snapshot or worker threads. */
    public PlanningBudget memory(PlanningMemory memory) {
        if (memoryAccount != null || reservedBytes.get() != 0) throw new IllegalStateException("Planning memory already in use");
        memoryAccount = memory.account();
        ownsMemoryAccount = true;
        return this;
    }

    PlanningBudget shareMemory(PlanningBudget parent) {
        if (memoryAccount != null || reservedBytes.get() != 0) throw new IllegalStateException("Planning memory already in use");
        acyclicUnitFlow = parent.acyclicUnitFlow;
        compatibleUnits = parent.compatibleUnits;
        requestIdentity = parent.requestIdentity;
        memoryAccount = parent.memoryAccount;
        workspaces = parent.workspaces;
        return this;
    }

    /** Called after all request workers and temporary workspaces have been disposed. */
    public void closeMemory() {
        if (ownsMemoryAccount) memoryAccount.close();
    }

    /** Stop only sibling work of the outgoing mode. Public cancellation remains observable while switching. */
    void stopAttempt() { attemptStopped = true; }

    // A terminal planning failure can still have outstanding partitions on
    // either account. Stop both without relabeling the caller's request.
    void stopWorkers() { retiring = true; stopAttempt(); }

    boolean requestCancelled() { return cancelledByCaller(sponsor); }

    private boolean cancelledByCaller(PlanningBudget owner) {
        return Thread.currentThread().isInterrupted() || cancelRequested.get() ||
                owner != null && (owner.cancelRequested.get() ||
                        !observes(owner) && owner.cancelled.getAsBoolean()) ||
                cancelled.getAsBoolean();
    }

    private boolean observes(PlanningBudget owner) {
        return cancelled == owner.cancelled ||
                cancelled instanceof AttemptSignal signal && signal.parent == owner;
    }

    boolean requestCancelled(BooleanSupplier extra) {
        return requestCancelled() || extra != cancelled && extra.getAsBoolean();
    }

    // A borrowed ledger is independent again after its partitions drain.
    // Forward explicit stops, but never poison it on internal retirement.
    void bindStage(PlanningBudget owner) {
        sponsor = owner;
        bindCancellation(owner::cancel);
    }

    // At most one scheduler owns this request. Publish the listener before
    // reading the flag so a cancellation racing admission cannot be lost.
    void bindCancellation(Runnable listener) {
        cancelListener = listener;
        if (cancelRequested.get()) listener.run();
    }

    void unbindCancellation() {
        cancelListener = null;
        sponsor = null;
    }

    boolean explicitlyCancelled() { return cancelRequested.get(); }

    public void cancel() {
        if (cancelRequested.compareAndSet(false, true)) {
            var listener = cancelListener;
            if (listener != null) listener.run();
        }
    }

    public long nodes() {
        long search = nodes.get(), compilation = compilationNodes.get();
        return combinedUnits(search, compilation);
    }

    /** Request clock, including simultaneous branches. Never use for per-arm charging. */
    long searchTicks() { return nodes.get(); }

    public long searchWork() {
        return units(nodes.get());
    }

    public long compilationWork() {
        return units(compilationNodes.get());
    }

    // The last available unit may hold unspent fractional ticks. Only a
    // failed cumulative debit (including saturation) closes this request.
    boolean workRejected() {
        return nodes.get() > tickLimit(false) || compilationNodes.get() > tickLimit(true);
    }

    long remainingCompilationWork() {
        long ticks = compilationNodes.get();
        return ticks == Long.MAX_VALUE ? 0 : Math.max(0, maxCompilationNodes - units(ticks));
    }

    long remainingWork() {
        long ticks = nodes.get();
        return ticks == Long.MAX_VALUE ? 0 : Math.max(0, maxNodes - units(ticks));
    }

    /** A new integer search turn needs a positive whole-unit grant. Deny
     * admission without inventing an extra solver step or charging a probe. */
    long requireSearchRoom() {
        // Return the same positive snapshot that justified admission. A
        // second read could observe a sibling's debit and issue a zero
        // grant to a paused child. Each actual debit is checked as usual.
        long room = remainingWork();
        if (room > 0) return room;
        checkpoint();
        throw exhausted(Limit.SEARCH_LIMIT, "search_work=" + searchWork() + "/" + maxNodes);
    }

    private long localAvailable() {
        return workspaces == null ? maxBytes - reservedBytes.get() : workspaces.available();
    }

    long availableBytes() {
        long local = localAvailable();
        return memoryAccount == null ? local : Math.min(local, memoryAccount.available());
    }

    public long reservedBytes() {
        return reservedBytes.get();
    }

    public long peakBytes() {
        return peakBytes.get();
    }

    public long waitingNanos() {
        return (started.get() == Long.MIN_VALUE ? clock.getAsLong() : started.get()) - submitted;
    }

    public long elapsedNanos() {
        return clock.getAsLong() - submitted;
    }

    public long runningWallNanos() {
        return started.get() == Long.MIN_VALUE ? 0 : clock.getAsLong() - started.get();
    }

    private Phase workerPhase() {
        var scope = workerWork().scope;
        return scope == null ? phase : scope.current;
    }

    /** A limit may be recovered by another strategy. It is not a proof or a final outcome. */
    public record LimitEvent(Limit limit, Phase phase, PlanningCostTrace.Context context, String detail) {}

    /** Snapshot after a slice. First verified time is -1 until accepted, lastLimit is null until exhaustion. */
    public record NextMetrics(PlanningCostTrace.Snapshot pipeline, long firstVerifiedElapsedNanos,
                              long peakReservedBytes, LimitEvent lastLimit) {}

    public synchronized NextMetrics nextMetrics() {
        return new NextMetrics(pipelineMetrics(), firstVerifiedNanos, peakBytes(), lastLimit);
    }

    public synchronized void enableMetrics() {
        if (costTrace == null) costTrace = new PlanningCostTrace(this::workerPhase, () -> workerWork().trace);
        measuring = true;
    }

    /** Exclusive costs since metrics were enabled; outcomes remain available through candidates(). */
    public PlanningCostTrace.Snapshot pipelineMetrics() {
        PlanningCostTrace trace = costTrace;
        return trace == null ? new PlanningCostTrace.Snapshot(Map.of()) : trace.snapshot();
    }

    PlanningCostTrace.Scope trace(PlanningCostTrace.Origin origin, PlanningCostTrace.Stage stage) {
        PlanningCostTrace trace = costTrace;
        return trace == null ? null : trace.enter(origin, stage);
    }

    PlanningCostTrace.Scope trace(PlanningCostTrace.Stage stage) { return trace(null, stage); }

    PlanningCostTrace.Context traceContext() {
        PlanningCostTrace trace = costTrace;
        return trace == null ? null : trace.context();
    }

    PlanningCostTrace.Scope trace(PlanningCostTrace.Context context) {
        return context == null ? null : trace(context.origin(), context.stage());
    }

    boolean metricsEnabled() {
        return measuring;
    }

    /** Worker-local charged work, not changes to another concurrent branch's counter. */
    synchronized void strategyTicks(String name, long ticks, long nanos) {
        if (!measuring) return;
        long[] totals = strategyTotals.computeIfAbsent(name, ignored -> new long[3]);
        totals[0] += ticks;
        totals[1] += nanos;
        totals[2]++;
    }

    private synchronized Map<String, StrategyMetrics> strategies() {
        Map<String, StrategyMetrics> result = new LinkedHashMap<>();
        strategyTotals.forEach((name, totals) -> result.put(name, new StrategyMetrics(combinedUnits(totals[0], 0), totals[1], totals[2])));
        return Map.copyOf(result);
    }

    /** Hold the shared account until this worker exits, even without timing.
     * External snapshot owners use this scope across the actual provider call. */
    public WorkScope work(Phase initial) {
        var account = memoryAccount;
        if (!measuring) return account == null ? null : new WorkScope(null, initial, account);
        WorkerWork worker = workerWork();
        if (worker.scope != null) throw new IllegalStateException("Nested planning timing scope");
        WorkScope scope = new WorkScope(worker, initial, account);
        worker.scope = scope;
        long active = activeWorkers.incrementAndGet();
        // A server-thread snapshot may have warmed the account before
        // handing the search to a worker. Follow single-worker handoffs.
        if (active == 1 && primaryWorker != worker) primaryWorker = worker;
        peakWorkers.accumulateAndGet(active, Math::max);
        return scope;
    }

    /** Active wall sums across workers. CPU time excludes waiting and is -1 when unavailable. */
    public Metrics metrics() {
        var current = measuring ? workers.get(Thread.currentThread()) : null;
        WorkScope scope = current == null ? null : current.scope;
        if (scope != null) scope.flush();
        Map<Phase, Long> wall = new EnumMap<>(Phase.class), cpu = new EnumMap<>(Phase.class);
        boolean supported = CPU_CLOCK.isCurrentThreadCpuTimeSupported() && CPU_CLOCK.isThreadCpuTimeEnabled();
        for (Phase value : Phase.values()) {
            wall.put(value, phaseNanos.get(value.ordinal()));
            cpu.put(value, supported ? phaseCpuNanos.get(value.ordinal()) : -1L);
        }
        return new Metrics(Map.copyOf(wall), Map.copyOf(cpu), peakWorkers.get(), maxSlice.get(), peakBytes(), strategies(),
                searchWork(), compilationWork(), maxNodes);
    }

    public record StrategyMetrics(long chargedWork, long activeNanos, long steps) {}

    /** Bounded aggregates only: no plans, stock keys or per-candidate archives are retained. */
    public record CandidateCounts(long proposed, long accepted, long rejected, long inconclusive,
                                  long abandoned, long invalid, long validationWork, long validationNanos) {}

    public record CandidateMetrics(Map<CandidateOrigin, CandidateCounts> origins,
                                   long firstVerifiedSearchWork, long firstVerifiedCompilationWork,
                                   long firstVerifiedElapsedNanos) {}

    public synchronized CandidateMetrics candidates() {
        Map<CandidateOrigin, CandidateCounts> result = new EnumMap<>(CandidateOrigin.class);
        candidateTotals.forEach((origin, a) -> result.put(origin,
                new CandidateCounts(a[0], a[1], a[2], a[3], a[4], a[5], units(a[6]), a[7])));
        return new CandidateMetrics(Map.copyOf(result), firstVerifiedSearch, firstVerifiedCompilation, firstVerifiedNanos);
    }

    synchronized CandidateObservation observeCandidate(CandidateOrigin origin) {
        if (!measuring) return null;
        candidateTotals.computeIfAbsent(origin, ignored -> new long[8])[0]++;
        return new CandidateObservation(origin);
    }

    final class CandidateObservation {
        private final CandidateOrigin origin;
        private boolean finished;
        private long finishedTicks, finishedNanos;

        private CandidateObservation(CandidateOrigin origin) {
            this.origin = origin;
        }

        void visit(long beforeTicks, long beforeNanos) {
            synchronized (PlanningBudget.this) {
                long ticks = (finished ? finishedTicks : threadTicks()) - beforeTicks;
                long nanos = (finished ? finishedNanos : System.nanoTime()) - beforeNanos;
                long[] totals = candidateTotals.get(origin);
                totals[6] = saturatedAdd(totals[6], ticks);
                totals[7] = saturatedAdd(totals[7], nanos);
            }
        }

        void finish(CandidateOutcome outcome) {
            synchronized (PlanningBudget.this) {
                if (finished) return;
                finished = true;
                finishedTicks = threadTicks();
                finishedNanos = System.nanoTime();
                candidateTotals.get(origin)[1 + outcome.ordinal()]++;
                if (outcome == CandidateOutcome.ACCEPTED && firstVerifiedSearch < 0 && workerWork().projections == 0) {
                    firstVerifiedSearch = searchWork();
                    firstVerifiedCompilation = compilationWork();
                    firstVerifiedNanos = PlanRetention.reportedElapsed(PlanningBudget.this, PlanningBudget.this);
                }
            }
        }
    }

    private static long saturatedAdd(long a, long b) {
        return a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b;
    }

    public record Metrics(Map<Phase, Long> activeNanos, Map<Phase, Long> cpuNanos, long peakActiveWorkers,
                          long maxWorkSliceNanos, long peakReservedBytes, Map<String, StrategyMetrics> strategies,
                          long searchWork, long compilationWork, long workLimitPerAccount) {}

    public final class WorkScope implements AutoCloseable {

        private Phase current;
        private final long beginning;
        private long last, cpu;
        private boolean closed;
        private final Thread owner = Thread.currentThread();
        private final WorkerWork worker;
        private final PlanningMemory.Account account;

        private WorkScope(WorkerWork worker, Phase initial, PlanningMemory.Account account) {
            this.worker = worker;
            this.account = account;
            current = initial;
            last = beginning = worker == null ? 0 : System.nanoTime();
            cpu = worker == null ? -1 : cpuNow();
            if (account != null) account.enter();
        }

        private void flush() {
            long now = System.nanoTime(), cpuTime = cpuNow();
            phaseNanos.addAndGet(current.ordinal(), now - last);
            if (cpu >= 0 && cpuTime >= cpu) phaseCpuNanos.addAndGet(current.ordinal(), cpuTime - cpu);
            last = now;
            cpu = cpuTime;
        }

        @Override
        public void close() {
            if (closed) return;
            if (owner != Thread.currentThread()) throw new IllegalStateException("Foreign timing scope");
            closed = true;
            try {
                if (worker != null) {
                    worker.scope = null;
                    activeWorkers.decrementAndGet();
                    flush();
                    maxSlice.accumulateAndGet(System.nanoTime() - beginning, Math::max);
                }
            } finally {
                if (account != null) account.leave();
            }
        }
    }

    private static long cpuNow() {
        return CPU_CLOCK.isCurrentThreadCpuTimeSupported() && CPU_CLOCK.isThreadCpuTimeEnabled() ? CPU_CLOCK.getCurrentThreadCpuTime() : -1;
    }

    public static final class Exhausted extends RuntimeException {

        private final Limit limit;
        private final LimitSite site;

        public Exhausted() {
            this(Limit.SEARCH_LIMIT);
        }

        public Exhausted(Limit limit) {
            this(limit, "");
        }

        public Exhausted(Limit limit, String detail) {
            this(limit, detail, LimitSite.OTHER);
        }

        private Exhausted(Limit limit, String detail, LimitSite site) {
            super("GRAPH_" + limit + (detail.isEmpty() ? "" : " (" + detail + ")"));
            this.limit = limit;
            this.site = site;
        }

        public LimitSite site() {
            return site;
        }

        public Limit limit() {
            return limit;
        }
    }
}
