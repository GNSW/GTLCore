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
    private final boolean nextEnabled;
    private boolean acyclicUnitFlow;
    private java.util.function.BiPredicate<Object, Object> compatibleUnits =
            (left, right) -> left instanceof String && right instanceof String;
    private volatile boolean attemptStopped;
    private volatile Limit lastObservedLimit;
    private volatile LimitEvent lastLimit;
    private final long maxNodes;
    private final long maxCompilationNodes;
    private final long maxCachePreparationTicks;
    private final long maxBytes;
    private final BooleanSupplier cancelled;
    private final LongSupplier clock;
    private final long submitted;
    private final AtomicLong started = new AtomicLong(Long.MIN_VALUE);
    private final AtomicLong nodes = new AtomicLong();
    // Structural compilation and search have separate allowances. Both are
    // cumulative across every worker, share memory/time/cancellation, and feed
    // the same local work clock so compilation still yields fairly.
    private final AtomicLong compilationNodes = new AtomicLong();
    // Optional retention has its own small request-wide account. It must never
    // consume search/compilation slices or abort an order when this cap is full.
    static final long CACHE_PREPARATION_WORK = 8192;
    private long cachePreparationTicks;
    private final RefillAllowance refillAllowance = new RefillAllowance();
    private final AtomicLong refillVisits = new AtomicLong();
    // The common case is a slice running repeatedly on one worker. Workers
    // sharing a request have distinct clocks even when continuations migrate.
    // No idle scheduler thread retains a completed request.
    private volatile WorkerWork primaryWorker;
    private final Map<Thread, WorkerWork> workers = new ConcurrentHashMap<>();
    private volatile boolean countThreadWork;

    private static final class WorkerWork {
        final Thread thread;
        long total, fraction, search, searchFraction;

        // Each call contributes fewer than 2^63 ticks and the carry is
        // below WORK_SCALE. Their sum fits in one unsigned word.
        private static final int SHIFT = Integer.numberOfTrailingZeros(WORK_SCALE);
        private static final int MASK = WORK_SCALE - 1;

        void advance(long ticks, boolean compilation) {
            long all = fraction + ticks;
            total += all >>> SHIFT;
            fraction = all & MASK;
            if (!compilation) {
                long counted = searchFraction + ticks;
                search += counted >>> SHIFT;
                searchFraction = counted & MASK;
            }
        }
        WorkScope scope;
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
    private final AtomicBoolean lpProximityClaimed = new AtomicBoolean();
    private final AtomicBoolean lpCoreClaimed = new AtomicBoolean();
    private final AtomicBoolean terminalProjectionClaimed = new AtomicBoolean();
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
        return proofJournal;
    }

    /** One optional root neighborhood per request, shared by views, branches and workers. */
    boolean claimLpProximity() { return lpProximityClaimed.compareAndSet(false, true); }

    /** One bounded conflict-learning core across all representations and workers. */
    boolean claimLpCore() { return lpCoreClaimed.compareAndSet(false, true); }

    /** One structural terminal-boundary tail across all views of this order. */
    boolean claimTerminalProjection() { return terminalProjectionClaimed.compareAndSet(false, true); }

    public PlanningBudget(long milliseconds, long maxNodes, BooleanSupplier cancelled) {
        this(milliseconds, maxNodes, 64L << 20, cancelled, System::nanoTime);
    }

    public PlanningBudget(long milliseconds, long maxNodes, long maxBytes, BooleanSupplier cancelled, LongSupplier clock) {
        this(milliseconds, maxNodes, maxNodes, CACHE_PREPARATION_WORK, maxBytes, cancelled, clock);
    }

    /** Independent cumulative search, compilation and optional retention allowances. Zero disables retention. */
    public PlanningBudget(long milliseconds, long maxNodes, long maxCompilationNodes, long maxCachePreparationWork,
                          long maxBytes, BooleanSupplier cancelled, LongSupplier clock) {
        this(milliseconds, maxNodes, maxCompilationNodes, maxCachePreparationWork, maxBytes, cancelled, clock, false);
    }

    /** Select the engine once for the entire order, including independent attempts. */
    public PlanningBudget(long milliseconds, long maxNodes, long maxCompilationNodes, long maxCachePreparationWork,
                          long maxBytes, BooleanSupplier cancelled, LongSupplier clock, boolean nextEnabled) {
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
        this.nextEnabled = nextEnabled;
        this.acyclicUnitFlow = nextEnabled;
        if (nextEnabled) enableMetrics();
    }

    /** Expand one configured allowance; workers share the resulting cap. */
    public static long parallelWorkLimit(long base, int workers, boolean expanded) {
        if (base <= 0 || workers <= 0) throw new IllegalArgumentException("Invalid planning limits");
        if (!expanded || workers == 1) return base;
        // Two workers get 1.5x, three 1.75x, and four or more at most 2x.
        // Extra work is an explicit policy choice, not a discount in accounting.
        int quarters = Math.min(4, workers);
        long bonus = base / 4 * quarters + base % 4 * quarters / 4;
        return base > Long.MAX_VALUE - bonus ? Long.MAX_VALUE : base + bonus;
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

    private boolean tryCacheTicks(long ticks) {
        checkpoint();
        synchronized (this) {
            if (ticks > maxCachePreparationTicks - cachePreparationTicks) return false;
            cachePreparationTicks += ticks;
            return true;
        }
    }

    /** Independent retention work; excluded from search, compilation and continuation quotas. */
    public synchronized long cachePreparationWork() { return units(cachePreparationTicks); }

    /** A selected bill gets a fresh view allowance. Retain the request's
     * cancellation, memory, deadline and cumulative accounting across views. */
    final class RefillAllowance {
        private final AtomicLong boundaries = new AtomicLong(), paths = new AtomicLong();

        boolean boundary() { return tryRefillAnnotation(boundaries, 2048); }
        boolean path() { return tryRefillAnnotation(paths, 16_384); }
    }

    RefillAllowance refillAllowance() { return refillAllowance; }
    boolean tryRefillDiagnostic() { return refillAllowance.boundary(); }
    boolean tryRefillCycleView() { return refillAllowance.path(); }

    private boolean tryRefillAnnotation(AtomicLong counter, long limit) {
        checkpoint();
        long previous;
        do {
            previous = counter.get();
            if (previous >= limit) return false;
        } while (!counter.compareAndSet(previous, previous + 1));
        refillVisits.incrementAndGet();
        // Yield to queued requests without spending solver, compiler or cache
        // preparation quotas. Metadata cannot displace a later solving view.
        if (countThreadWork) workerWork().total++;
        return true;
    }

    /** Completed diagnostic visits, separate from search, compilation and cache preparation. */
    public long refillDiagnosticWork() { return refillVisits.get(); }

    /** Whole work units still admissible; fractional retention and all workers share this balance. */
    synchronized long remainingCachePreparationWork() {
        return (maxCachePreparationTicks - cachePreparationTicks) / WORK_SCALE;
    }

    void compilationCharge(long units) {
        if (units < 0) throw new IllegalArgumentException("Negative work");
        if (units > Long.MAX_VALUE / WORK_SCALE) {
            checkpoint();
            traceCharge(Long.MAX_VALUE - compilationNodes.getAndSet(Long.MAX_VALUE), true);
            throw exhausted(Limit.SEARCH_LIMIT, "compilation_work_accounting_overflow");
        }
        chargeTicks(units * WORK_SCALE, true);
    }

    /** Account bounded independent checker work without a second per-unit loop. */
    void charge(long units) {
        if (units < 0) throw new IllegalArgumentException("Negative work");
        if (units > Long.MAX_VALUE / WORK_SCALE) {
            checkpoint();
            traceCharge(Long.MAX_VALUE - nodes.getAndSet(Long.MAX_VALUE), false);
            throw exhausted(Limit.SEARCH_LIMIT, "work_accounting_overflow");
        }
        chargeTicks(units * WORK_SCALE);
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

    private void chargeTicks(long ticks) {
        chargeTicks(ticks, false);
    }

    private void chargeTicks(long ticks, boolean compilation) {
        checkpoint();
        AtomicLong account = compilation ? compilationNodes : nodes;
        long previous, total;
        while (true) {
            previous = account.get();
            // Reserve one terminal value. Overflow must not publish a negative
            // count or allow a later addition to reopen the exhausted request.
            if (previous == Long.MAX_VALUE || ticks >= Long.MAX_VALUE - previous) {
                if (previous != Long.MAX_VALUE && !account.compareAndSet(previous, Long.MAX_VALUE)) continue;
                traceCharge(Long.MAX_VALUE - previous, compilation);
                throw exhausted(Limit.SEARCH_LIMIT, compilation ? "compilation_work_accounting_overflow" : "work_accounting_overflow");
            }
            total = previous + ticks;
            if (account.compareAndSet(previous, total)) break;
        }
        PlanningCostTrace trace = costTrace;
        if (countThreadWork) {
            WorkerWork counter = workerWork();
            counter.advance(ticks, compilation);
            if (trace != null) trace.charge(counter.trace, ticks, compilation);
        } else if (trace != null) trace.charge(ticks, compilation);
        long limit = compilation ? maxCompilationNodes : maxNodes;
        if (units(total) > limit) throw exhausted(Limit.SEARCH_LIMIT,
                (compilation ? "compilation_work=" : "search_work=") + units(total) + "/" + limit);
    }

    static long units(long ticks) {
        return ticks / WORK_SCALE + (ticks % WORK_SCALE == 0 ? 0 : 1);
    }

    private void traceCharge(long ticks, boolean compilation) {
        PlanningCostTrace trace = costTrace;
        if (trace != null) trace.charge(ticks, compilation);
    }

    /** Per-thread accounting prevents concurrent branches charging one another's work. */
    long threadWork() {
        if (!countThreadWork) countThreadWork = true;
        WorkerWork counter = workerWork();
        return counter.total + (counter.fraction == 0 ? 0 : 1);
    }

    /** Search continuation quotas exclude structural cache misses as well. */
    long threadSearchWork() {
        if (!countThreadWork) countThreadWork = true;
        WorkerWork counter = workerWork();
        return counter.search + (counter.searchFraction == 0 ? 0 : 1);
    }

    public boolean nextEnabled() { return nextEnabled; }

    /** Optional orientation hint, enabled by default for NEXT requests. */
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
        if (nextEnabled) {
            // Snapshot the worker before nested scheduling and validation scopes unwind.
            var current = workerPhase();
            var context = traceContext();
            if (context == null) context = PlanningCostTrace.unscoped(current);
            lastLimit = new LimitEvent(limit, current, context, detail);
            note("limit_stage", context.origin() + "/" + context.stage());
        }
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

    /** Cancellation/time check without charging another search state. */
    public void checkpoint() {
        if (attemptStopped || requestCancelled())
            throw new CancellationException("Graph planning cancelled");
        checkDeadline();
    }

    private void checkDeadline() {
        start();
        if (timeoutNanos != 0 && clock.getAsLong() - started.get() >= timeoutNanos)
            throw exhausted(Limit.TIMEOUT, "active_wall_ms=" + runningWallNanos() / 1_000_000L + "/" + timeoutNanos / 1_000_000L);
    }

    /** A second independent solve uses the same configured limits. Only player
     * cancellation and the global memory account cross this boundary; spent
     * work, an expired phase deadline and internal sibling cancellation do not. */
    PlanningBudget independentSolve(BooleanSupplier requestCancelled) {
        var next = new PlanningBudget(timeoutNanos / 1_000_000L, maxNodes, maxCompilationNodes,
                maxCachePreparationTicks / WORK_SCALE, maxBytes,
                () -> requestCancelled.getAsBoolean() || cancelled.getAsBoolean(), clock, nextEnabled).shareMemory(this);
        if (!nextEnabled && metricsEnabled()) next.enableMetrics();
        return next;
    }

    /** Local reservation ceiling. The shared planning account has a separate limit. */
    public long memoryLimitBytes() {
        return maxBytes;
    }

    public void reserve(long bytes) {
        reserve(bytes, false);
    }

    void reserveExpansion(long bytes) {
        reserve(bytes, true);
    }

    private void reserve(long bytes, boolean expansion) {
        if (bytes < 0) throw new IllegalArgumentException("Negative memory reservation");
        long previous;
        do {
            previous = reservedBytes.get();
            // Failed admission must never publish a temporary overflow or an
            // over-limit balance to another worker sharing this request.
            if (bytes > maxBytes - previous)
                throw exhausted(Limit.MEMORY_LIMIT, "reserved_bytes=" + previous + "; requested_bytes=" + bytes +
                        "; limit_bytes=" + maxBytes + (expansion ? "; site=cartesian_expansion" : ""),
                        expansion ? LimitSite.LOCAL_EXPANSION : LimitSite.OTHER);
        } while (!reservedBytes.compareAndSet(previous, previous + bytes));
        if (memoryAccount != null && !memoryAccount.reserve(bytes)) {
            reservedBytes.addAndGet(-bytes);
            throw exhausted(Limit.MEMORY_LIMIT, "global_planning_memory; requested_bytes=" + bytes +
                    (expansion ? "; site=cartesian_expansion" : ""),
                    expansion ? LimitSite.GLOBAL_EXPANSION : LimitSite.GLOBAL_MEMORY);
        }
        peakBytes.accumulateAndGet(previous + bytes, Math::max);
    }

    /** Optional strategies may decline a workspace without exhausting the order. */
    boolean tryReserve(long bytes) {
        if (bytes < 0) throw new IllegalArgumentException("Negative memory reservation");
        checkpoint();
        long previous;
        do {
            previous = reservedBytes.get();
            if (bytes > maxBytes - previous) return false;
        } while (!reservedBytes.compareAndSet(previous, previous + bytes));
        if (memoryAccount != null && !memoryAccount.reserve(bytes)) {
            reservedBytes.addAndGet(-bytes);
            return false;
        }
        peakBytes.accumulateAndGet(previous + bytes, Math::max);
        return true;
    }

    public void release(long bytes) {
        if (bytes < 0) throw new IllegalStateException("Unbalanced planning memory reservation");
        long previous;
        do {
            previous = reservedBytes.get();
            if (bytes > previous) throw new IllegalStateException("Unbalanced planning memory reservation");
        } while (!reservedBytes.compareAndSet(previous, previous - bytes));
        if (memoryAccount != null) memoryAccount.release(bytes);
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
        memoryAccount = parent.memoryAccount;
        return this;
    }

    /** Called after all request workers and temporary workspaces have been disposed. */
    public void closeMemory() {
        if (ownsMemoryAccount) memoryAccount.close();
    }

    /** Stop only sibling work of the outgoing mode. Public cancellation remains observable while switching. */
    void stopAttempt() { attemptStopped = true; }

    boolean requestCancelled() {
        return Thread.currentThread().isInterrupted() || cancelRequested.get() || cancelled.getAsBoolean();
    }

    public void cancel() {
        cancelRequested.set(true);
    }

    public long nodes() {
        long search = nodes.get(), compilation = compilationNodes.get();
        return units(search > Long.MAX_VALUE - compilation ? Long.MAX_VALUE : search + compilation);
    }

    public long searchWork() {
        return units(nodes.get());
    }

    public long compilationWork() {
        return units(compilationNodes.get());
    }

    long remainingCompilationWork() {
        return Math.max(0, maxCompilationNodes - compilationWork());
    }

    long remainingWork() {
        long ticks = nodes.get();
        return ticks == Long.MAX_VALUE ? 0 : Math.max(0, maxNodes - units(ticks));
    }

    long availableBytes() {
        long local = Math.max(0, maxBytes - reservedBytes.get());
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
        if (costTrace == null) costTrace = new PlanningCostTrace(nextEnabled ? this::workerPhase : null, () -> workerWork().trace);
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
    synchronized void strategy(String name, long work, long nanos) {
        if (!measuring) return;
        long[] totals = strategyTotals.computeIfAbsent(name, ignored -> new long[3]);
        totals[0] += work;
        totals[1] += nanos;
        totals[2]++;
    }

    private synchronized Map<String, StrategyMetrics> strategies() {
        Map<String, StrategyMetrics> result = new LinkedHashMap<>();
        strategyTotals.forEach((name, totals) -> result.put(name, new StrategyMetrics(totals[0], totals[1], totals[2])));
        return Map.copyOf(result);
    }

    public WorkScope work(Phase initial) {
        if (!measuring) return null;
        WorkerWork worker = workerWork();
        if (worker.scope != null) throw new IllegalStateException("Nested planning timing scope");
        WorkScope scope = new WorkScope(initial);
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
        WorkScope scope = measuring ? workerWork().scope : null;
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
                new CandidateCounts(a[0], a[1], a[2], a[3], a[4], a[5], a[6], a[7])));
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
        private long finishedWork, finishedNanos;

        private CandidateObservation(CandidateOrigin origin) {
            this.origin = origin;
        }

        void step(long beforeWork, long beforeNanos) {
            synchronized (PlanningBudget.this) {
                long work = (finished ? finishedWork : threadWork()) - beforeWork;
                long nanos = (finished ? finishedNanos : System.nanoTime()) - beforeNanos;
                long[] totals = candidateTotals.get(origin);
                totals[6] = saturatedAdd(totals[6], work);
                totals[7] = saturatedAdd(totals[7], nanos);
            }
        }

        void finish(CandidateOutcome outcome) {
            synchronized (PlanningBudget.this) {
                if (finished) return;
                finished = true;
                finishedWork = threadWork();
                finishedNanos = System.nanoTime();
                candidateTotals.get(origin)[1 + outcome.ordinal()]++;
                if (outcome == CandidateOutcome.ACCEPTED && firstVerifiedSearch < 0) {
                    firstVerifiedSearch = searchWork();
                    firstVerifiedCompilation = compilationWork();
                    firstVerifiedNanos = elapsedNanos();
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
        private final long beginning = System.nanoTime();
        private long last = beginning, cpu = cpuNow();
        private boolean closed;

        private WorkScope(Phase initial) {
            current = initial;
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
            flush();
            maxSlice.accumulateAndGet(System.nanoTime() - beginning, Math::max);
            workerWork().scope = null;
            activeWorkers.decrementAndGet();
            closed = true;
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
