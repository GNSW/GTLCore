package org.gtlcore.gtlcore.integration.ae2.graph;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.config.AECraftingEngine;
import org.gtlcore.gtlcore.config.AEGraphSeedPolicy;
import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.integration.ae2.crafting.ManualCraftingInventoryLock;

import net.minecraft.world.level.Level;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingSimulationRequester;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.me.service.CraftingService;
import org.cgse.core.*;
import org.cgse.core.PlanningInventory;
import org.cgse.core.RequestPlanningWork;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;

@Mod.EventBusSubscriber(modid = GTLCore.MOD_ID)
public final class CraftingEngineRouter {

    private CraftingEngineRouter() {}

    static <K> Map<K, Long> planningAvailability(Map<K, Long> network, Map<K, Long> forecast) {
        return PlanningInventory.availability(network, forecast);
    }

    private static PlanningScheduler scheduler;
    private static final PlanningMemory GLOBAL_MEMORY = new PlanningMemory(512L << 20);

    private record PlanLogKey(AEKey target, long amount, CalculationStrategy strategy, GraphPlan.Result result, long epoch, int missing) {}

    private static final class LogWindow {

        long last, skipped;

        LogWindow(long now) {
            last = now;
        }
    }

    private static final Map<IGrid, Map<PlanLogKey, LogWindow>> PLAN_LOGS = new WeakHashMap<>();

    /** Repeating requesters retain diagnostics without printing four lines every second. */
    private static long logAllowance(IGrid grid, PlanLogKey key) {
        synchronized (PLAN_LOGS) {
            Map<PlanLogKey, LogWindow> windows = PLAN_LOGS.computeIfAbsent(grid, unused -> new LinkedHashMap<>());
            long now = System.nanoTime();
            LogWindow window = windows.get(key);
            if (window == null) {
                if (windows.size() >= 256) windows.remove(windows.keySet().iterator().next());
                windows.put(key, new LogWindow(now));
                return 0;
            }
            if (now - window.last < 30_000_000_000L) {
                window.skipped++;
                return -1;
            }
            long skipped = window.skipped;
            window.last = now;
            window.skipped = 0;
            return skipped;
        }
    }

    private static final class Settings {

        static final AECraftingEngine ENGINE = ConfigHolder.INSTANCE.ae.ae2CraftingEngine;
    }

    public static boolean useGraph() {
        return Settings.ENGINE == AECraftingEngine.GRAPH;
    }

    private static JitTemplateService templates;

    static void prepareTemplate(JitTemplateService.Order order) {
        var options = ConfigHolder.INSTANCE.ae;
        if (templates == null) templates = new JitTemplateService(JitTemplateService.workerCount(
                options.ae2JitGraphWorkers, Runtime.getRuntime().availableProcessors()));
        templates.touch(order, options.ae2JitGraphTemplates, options.ae2JitGraphAdvanced);
    }

    @SubscribeEvent
    public static void optimize(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || templates == null || templates.idle()) return;
        var heap = Runtime.getRuntime();
        long headroom = heap.maxMemory() - heap.totalMemory() + heap.freeMemory();
        long reserve = Math.min(128L << 20, heap.maxMemory() / 8);
        long plannerReserve = Math.min(64L << 20, ConfigHolder.INSTANCE.ae.ae2GraphGlobalMemoryMiB * (1L << 18));
        templates.drain(headroom < reserve || GLOBAL_MEMORY.available() < plannerReserve,
                scheduler != null && scheduler.pendingRequests() > 0);
    }

    private static synchronized PlanningScheduler scheduler() {
        if (scheduler == null) scheduler = new PlanningScheduler(ConfigHolder.INSTANCE.ae.ae2GraphPlannerThreads,
                ConfigHolder.INSTANCE.ae.ae2GraphPlannerMaxRequests, ConfigHolder.INSTANCE.ae.ae2GraphSliceSteps,
                ConfigHolder.INSTANCE.ae.ae2GraphSliceMicros * 1000L);
        return scheduler;
    }

    static PlanningBudget planningBudget(int parallelism) {
        var options = ConfigHolder.INSTANCE.ae;
        GLOBAL_MEMORY.limit(options.ae2GraphGlobalMemoryMiB * (1L << 20));
        // Both configured bases fit in int. Use the admitting pool's actual
        // width even if Forge selected the older engine with a capped multiplier.
        if (parallelism <= 0) throw new IllegalArgumentException("Invalid planning width");
        long factor = options.ae2GraphPlannerParallelWorkBudget ? parallelism : 1L;
        long search = options.ae2GraphPlannerMaxSteps * factor;
        long compilation = options.ae2GraphCompilerMaxSteps == 0 ? search : options.ae2GraphCompilerMaxSteps * factor;
        long shared = (long) options.ae2GraphPlannerMemoryMiB << 20;
        var budget = new PlanningBudget(options.ae2GraphPlannerTimeoutMs, search, compilation,
                options.ae2GraphCachePreparationMaxSteps, shared, () -> false, System::nanoTime);
        if (options.ae2GraphPlannerParallelMemoryBudget) {
            long increment = (long) options.ae2GraphPlannerWorkerMemoryMiB << 20;
            try {
                budget.parallelMemory(parallelism, increment);
            } catch (NoSuchMethodError olderEngine) {
                // Forge can select a pre-upgrade 0.5.4 jar with the same version.
                // It has a single pool, so give it the combined ceiling.
                budget = new PlanningBudget(options.ae2GraphPlannerTimeoutMs, search, compilation,
                        options.ae2GraphCachePreparationMaxSteps, shared + parallelism * increment, () -> false, System::nanoTime);
            }
        }
        budget.enableMetrics();
        return budget.memory(GLOBAL_MEMORY)
                .acyclicUnitFlow(options.ae2CgseNextUnitFlow)
                .unitCompatibility(CraftingEngineRouter::sameTransferUnit);
    }

    private static boolean sameTransferUnit(Object left, Object right) {
        if (left instanceof AEItemKey a && right instanceof AEItemKey b) {
            return a.getTag() == null && b.getTag() == null &&
                    !a.getItem().canBeDepleted() && !b.getItem().canBeDepleted();
        }
        return left instanceof AEFluidKey a && right instanceof AEFluidKey b &&
                a.getTag() == null && b.getTag() == null;
    }

    static RequestPlanningWork.FallbackLimits fallbackLimits() {
        var options = ConfigHolder.INSTANCE.ae;
        return new RequestPlanningWork.FallbackLimits(options.ae2GraphFallbackTimeoutMs,
                options.ae2GraphFallbackMaxSteps, options.ae2GraphFallbackMemoryMiB * (1L << 20));
    }

    static CompletableFuture<GraphRingView> describe(GraphRingView.Builder work) {
        return scheduler().submit(work, new PlanningBudget(0, 1_000_000,
                ConfigHolder.INSTANCE.ae.ae2GraphPlannerMemoryMiB * (1L << 20), () -> false, System::nanoTime).memory(GLOBAL_MEMORY));
    }

    @SubscribeEvent
    public static synchronized void stop(ServerStoppedEvent event) {
        if (templates != null) templates.stop();
        templates = null;
        if (scheduler != null) scheduler.close();
        scheduler = null;
        synchronized (PLAN_LOGS) {
            PLAN_LOGS.clear();
        }
    }

    public static Future<ICraftingPlan> begin(GtlPatternCatalog catalog, IGrid grid, CraftingService service,
                                              Level level, ICraftingSimulationRequester requester,
                                              AEKey target, long amount, CalculationStrategy strategy) {
        return begin(catalog, grid, service, level, requester.getActionSource(), target, amount, strategy, null,
                ConfigHolder.INSTANCE.ae.ae2GraphSeedPolicy == AEGraphSeedPolicy.PRESERVE,
                requester instanceof SubmissionRefresh refresh ? refresh.candidate() : null,
                requester instanceof SubmissionRefresh refresh ? refresh.inventoryContext() :
                        requester instanceof ReservedCalculation reserved ? reserved.inventoryContext() :
                                ManualCraftingInventoryLock.captureAvailabilityContext());
    }

    /** An ORIGINAL-mode order owns its stock from snapshot collection onward. */
    public static ICraftingSimulationRequester reservedCalculation(IActionSource source,
                                                                   ManualCraftingInventoryLock.AvailabilityContext inventoryContext) {
        return new ReservedCalculation(source, java.util.Objects.requireNonNull(inventoryContext));
    }

    private record ReservedCalculation(IActionSource source, ManualCraftingInventoryLock.AvailabilityContext inventoryContext)
            implements ICraftingSimulationRequester {

        @Override
        public IActionSource getActionSource() {
            return source;
        }
    }

    /** A submitted preview lost stock; recheck extractable inventory instead of AE's delayed cache. */
    public static ICraftingSimulationRequester submissionRefresh(IActionSource source) {
        return submissionRefresh(source, null);
    }

    public static ICraftingSimulationRequester submissionRefresh(IActionSource source, AeGraphPlan previous) {
        return submissionRefresh(source, previous,
                ManualCraftingInventoryLock.captureAvailabilityContext());
    }

    public static ICraftingSimulationRequester submissionRefresh(IActionSource source, AeGraphPlan previous,
                                                                 ManualCraftingInventoryLock.AvailabilityContext inventoryContext) {
        return new SubmissionRefresh(source, previous == null ? null : previous.reuseCandidate(),
                inventoryContext == null ? ManualCraftingInventoryLock.captureAvailabilityContext() : inventoryContext);
    }

    private record SubmissionRefresh(IActionSource source,
                                     RequestPlanningWork.ReuseCandidate<AEKey> candidate,
                                     ManualCraftingInventoryLock.AvailabilityContext inventoryContext)
            implements ICraftingSimulationRequester {

        @Override
        public IActionSource getActionSource() {
            return source;
        }
    }

    public static GraphPlanningRequest replan(GtlPatternCatalog catalog, GraphCpuHost host, CraftingService service,
                                              GraphJobRuntime.ReplanCheckpoint<AEKey> checkpoint, boolean preserve) {
        return begin(catalog, host.grid(), service, host.level(), host.source(), checkpoint.target(), checkpoint.remaining(),
                CalculationStrategy.REPORT_MISSING_ITEMS, checkpoint, preserve, null,
                ManualCraftingInventoryLock.captureAvailabilityContext());
    }

    private static GraphPlanningRequest begin(GtlPatternCatalog catalog, IGrid grid, CraftingService service,
                                              Level level, IActionSource source, AEKey target, long amount, CalculationStrategy strategy,
                                              GraphJobRuntime.ReplanCheckpoint<AEKey> checkpoint, boolean preserve,
                                              RequestPlanningWork.ReuseCandidate<AEKey> reuseCandidate,
                                              ManualCraftingInventoryLock.AvailabilityContext inventoryContext) {
        if (amount <= 0) throw new IllegalArgumentException("Non-positive crafting request");
        PlanningScheduler planner = scheduler();
        PlanningBudget budget = planningBudget(planner.parallelism());
        GraphPlanningRequest result = new GraphPlanningRequest(budget);
        if (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging) budget.enableMetrics();
        CompletableFuture<GtlPatternCatalog.Snapshot> snapshot = new CompletableFuture<>();
        var work = new RequestWork(grid, snapshot, target, amount, strategy, budget, checkpoint, preserve, result, reuseCandidate);
        var server = level.getServer();
        if (server != null && checkpoint == null) {
            work.publicationCheck = (basis, selected, bindings, account, lastReview, review) -> server.execute(() -> {
                if (review.isDone() || result.isDone()) {
                    review.cancel(false);
                    return;
                }
                try {
                    long reviewStarted = System.nanoTime();
                    if (!basis.needsReview(grid, service)) {
                        work.recordSnapshot(reviewStarted, System.nanoTime() - reviewStarted, GraphSnapshots.Timing.EMPTY);
                        review.complete(basis);
                        return;
                    }
                    boolean stockOnly = (RequestWork.preview(selected) || work.previousPreview != null)
                            && !basis.sourcesNeedReview(grid, service);
                    if (stockOnly && lastReview && RequestWork.preview(selected)) {
                        // This bill belongs to a single captured inventory. Keep
                        // its original amounts, including the funded quantities.
                        // An improving producer may already have changed the
                        // optimum, so make no claim about today's shortage.
                        work.witnessOnly = true;
                        work.recordSnapshot(reviewStarted, System.nanoTime() - reviewStarted, GraphSnapshots.Timing.EMPTY);
                        review.complete(basis);
                        return;
                    }
                    // A fresh inventory is optional for an existing bill. A
                    // limit while collecting it must not erase that bill.
                    work.stockOnlyReview = stockOnly;
                    // Use the same owner and tick queue. Only a negative answer
                    // depends on the absence of alternative producers.
                    java.util.function.Supplier<GraphSnapshots.Task> refresh = () -> inventoryContext.callWithOwner(
                            () -> catalog.begin(grid, service, level, source, target, Set.of(), account, Set.of()));
                    GraphSnapshots.Task task;
                    if (selected != null && selected.feasible()) {
                        task = new GraphPublicationReview(grid, service, level, source, inventoryContext, account,
                                basis, selected, bindings, refresh);
                        // Published to the worker by the review future. The
                        // selected word is checked, its old global optimum isn't.
                        work.witnessOnly = true;
                    } else task = refresh.get();
                    long preparationNanos = System.nanoTime() - reviewStarted;
                    GraphSnapshots.enqueue(task, account, review, timing -> {
                        work.recordSnapshot(reviewStarted, preparationNanos, timing);
                        account.note("snapshot_publication", "review_ticks=" + timing.tickSlices() +
                                "; active_ns=" + timing.activeNanos());
                    });
                } catch (Throwable failure) {
                    review.completeExceptionally(failure);
                }
            });
        }
        // Admit before collecting world data; rejected/cancelled requests never collect a snapshot.
        var worker = planner.submit(work, budget);
        result.attach(worker);
        worker.whenComplete(work::deliver);
        result.whenComplete((plan, error) -> { if (error != null) snapshot.cancel(false); });
        Runnable capture = () -> {
            if (result.isDone()) return;
            long captureStarted = System.nanoTime();
            try {
                GtlPatternCatalog.Capture task;
                try (var timing = budget.work(PlanningBudget.Phase.SNAPSHOT)) {
                    budget.phase(PlanningBudget.Phase.SNAPSHOT);
                    int parallelism = 1;
                    for (var cpu : service.getCpus()) if (!cpu.isBusy())
                        parallelism = (int) Math.max(parallelism, Math.min(4096L, (long) cpu.getCoProcessors() + 1));
                    // Published by completion of the snapshot future; workers never inspect CPUs.
                    work.catalysts = new CatalystPolicy(parallelism, ConfigHolder.INSTANCE.ae.ae2GraphMaxExtraCatalystCopies);
                    // The owner belongs to the confirmed request, not the server
                    // thread. Capture it before subsequent tick slices resume.
                    task = inventoryContext.callWithOwner(() -> catalog.begin(grid, service, level, source, target,
                            checkpoint == null ? Set.of() : checkpoint.recoverySeeds().keySet(), budget,
                            checkpoint == null ? Set.of() : checkpoint.forecast().keySet()));
                }
                long preparationNanos = System.nanoTime() - captureStarted;
                GraphSnapshots.enqueue(task, budget, snapshot,
                        timing -> work.recordSnapshot(captureStarted, preparationNanos, timing));
            } catch (Throwable error) {
                snapshot.completeExceptionally(error);
            }
        };
        if (level.getServer() == null) snapshot.completeExceptionally(new IllegalStateException("Graph crafting requires server level"));
        else if (level.getServer().isSameThread()) capture.run();
        else level.getServer().execute(capture);
        return result;
    }

    private interface PublicationCheck {

        void start(GtlPatternCatalog.Snapshot basis, GraphPlan<AEKey> plan,
                   Map<String, IPatternDetails> bindings, PlanningBudget account, boolean lastReview,
                   CompletableFuture<GtlPatternCatalog.Snapshot> review);
    }

    private static final class RequestWork implements PlanningScheduler.Work<ICraftingPlan> {

        private final IGrid grid;

        private final CompletableFuture<GtlPatternCatalog.Snapshot> capture;
        private final AEKey target;
        private final long amount;
        private final CalculationStrategy strategy;
        private final PlanningBudget budget;
        private final GraphJobRuntime.ReplanCheckpoint<AEKey> checkpoint;
        private final boolean preserve;
        private final GraphPlanningRequest request;
        private final boolean fallbackEnabled;
        private final boolean useJit;
        private final RequestPlanningWork.FallbackLimits fallbackLimits;
        private RequestPlanningWork.ReuseCandidate<AEKey> reuseCandidate;
        private GtlPatternCatalog.Snapshot snapshot;
        private PublicationCheck publicationCheck;
        private CompletableFuture<GtlPatternCatalog.Snapshot> review;
        private int publicationRetries;
        private boolean allowRetry, witnessOnly, stockOnlyReview;
        private AeGraphPlan previousPreview;
        private PlanningFailure pendingProof;
        private CapturedPatternCatalog.Build preparing;
        private CapturedPatternCatalog.Prepared prepared;
        private GraphCompiler<AEKey> compiler;
        private RequestPlanningWork<AEKey> planning;
        private long snapshotNanos, snapshotElapsedNanos, catalogPreparationNanos;
        private long catalogPreparationStarted, catalogPreparationElapsed;
        private GraphSnapshots.Timing snapshotTiming = GraphSnapshots.Timing.EMPTY;
        private AeGraphPlan result;
        private CatalystPolicy catalysts = CatalystPolicy.MINIMAL;

        private RequestWork(IGrid grid, CompletableFuture<GtlPatternCatalog.Snapshot> capture, AEKey target, long amount,
                            CalculationStrategy strategy, PlanningBudget budget,
                            GraphJobRuntime.ReplanCheckpoint<AEKey> checkpoint, boolean preserve, GraphPlanningRequest request,
                            RequestPlanningWork.ReuseCandidate<AEKey> reuseCandidate) {
            this.grid = grid;
            this.capture = capture;
            this.target = target;
            this.amount = amount;
            this.strategy = strategy;
            this.budget = budget;
            this.checkpoint = checkpoint;
            this.preserve = preserve;
            this.request = request;
            this.fallbackEnabled = ConfigHolder.INSTANCE.ae.ae2GraphFallback;
            this.useJit = ConfigHolder.INSTANCE.ae.ae2JitGraph;
            this.fallbackLimits = CraftingEngineRouter.fallbackLimits();
            this.reuseCandidate = reuseCandidate;
        }

        @Override
        public boolean advance(PlanningScheduler.Slice slice) {
            if (!capture.isDone()) return false;
            if (review != null) return completeReview();
            if (snapshot == null) {
                snapshot = capture.join();
                preparing = snapshot.structure().catalog().build(budget);
                catalogPreparationStarted = System.nanoTime();
            }
            if (preparing != null) {
                long started = System.nanoTime();
                boolean ready = preparing.advance(slice);
                catalogPreparationNanos += System.nanoTime() - started;
                if (!ready) return false;
                prepared = preparing.result();
                catalogPreparationElapsed = System.nanoTime() - catalogPreparationStarted;
                compiler = prepared.compiler();
                preparing = null;
            }
            if (planning == null) {
                request.dependencies(snapshot.structure().resources());
                planning = new RequestPlanningWork<>(compiler, prepared.candidates(), target, amount, snapshot.stock(), snapshot.emitable(),
                        checkpoint, preserve, strategy == CalculationStrategy.CRAFT_LESS, strategy.toString(), catalysts,
                        fallbackEnabled, snapshot.structure().boundedAlternatives(), budget, request::isCancelled, report -> {
                            if (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging) GTLCore.LOGGER.info(
                                    "[Graph Crafting] fallback target={} amount={} trigger={} cycle_solving=false result={} work={} elapsed_ms={}",
                                    report.target(), report.amount(), report.trigger(), report.result(), report.nodes(), report.elapsedNanos() / 1_000_000.0);
                        }).fallbackLimits(fallbackLimits);
                planning.reuseCandidate(reuseCandidate);
                budget.note("catalog", "bindings=" + prepared.bindings().size() + "; symbolic=" + (compiler == null) +
                        "; stock_keys=" + planning.availability().size() + "; target_stock=" + planning.availability().getOrDefault(target, 0L) +
                        "; external=" + snapshot.emitable().size() + "; cache_hit=" + snapshot.cacheHit() +
                        "; input_alternatives_bounded=" + snapshot.structure().boundedAlternatives());
            }
            try {
                if (!planning.advance(slice)) return false;
            } catch (PlanningFailure failure) {
                if (previousPreview != null && switch (failure.result()) {
                    case SEARCH_LIMIT, MEMORY_LIMIT, TIMEOUT, GRAPH_LIMIT, UNKNOWN, INCOMPLETE_MODEL -> true;
                    default -> false;
                }) return restorePreview();
                if (publicationCheck == null || failure.result() != GraphPlan.Result.INFEASIBLE) throw failure;
                pendingProof = failure;
                return beginReview(null);
            }
            GraphPlan<AEKey> outcome = planning.result();
            if (publicationCheck != null && (outcome.feasible() ||
                    outcome.result() == GraphPlan.Result.INFEASIBLE || !outcome.missingExact().isEmpty()))
                return beginReview(outcome);
            return finish();
        }

        // Each capture publishes its timing before completing its future. Sum
        // the separate intervals so the intervening search is never snapshot wait.
        private void recordSnapshot(long started, long preparation, GraphSnapshots.Timing timing) {
            snapshotNanos += preparation + timing.activeNanos();
            snapshotElapsedNanos += System.nanoTime() - started;
            snapshotTiming = snapshotTiming.plus(timing);
        }

        private boolean beginReview(GraphPlan<AEKey> plan) {
            // Only a real conflict can start another search in this account.
            // Materialize the selected count index on the worker, never on the server.
            if (plan != null && plan.feasible()) plan.patternTimesExact();
            allowRetry = publicationRetries == 0 && !planning.fallbackMode() && planning.costs().fallback() == null;
            stockOnlyReview = false;
            review = new CompletableFuture<>();
            // Switching domains stopped the FULL workers. Continue on the same
            // account as the result, with its remaining work and cancellation.
            publicationCheck.start(snapshot, plan, prepared.bindings(), planning.activeBudget(), !allowRetry, review);
            return false;
        }

        private static boolean preview(GraphPlan<AEKey> plan) {
            return plan != null && (plan.conditionalPreview() ||
                    plan.result() == GraphPlan.Result.MISSING_INPUT || plan.result() == GraphPlan.Result.MISSING_SEED)
                    && !plan.missingExact().isEmpty();
        }

        private boolean completeReview() {
            if (!review.isDone()) return false;
            var updated = review.join();
            var selected = pendingProof == null ? planning.result() : null;
            boolean sameSources = snapshot == updated || snapshot.sameSources(updated);
            // A replacement for a positive answer exists only after an actual
            // binding or funding failure. Never reaccept the stale word by
            // merely comparing catalog signatures or saturated stock counts.
            boolean historical = !allowRetry && preview(selected);
            // The second solve can prove a shortage before it reaches
            // another physical bill. Keep the first checked word instead
            // of sending a proof about inventory which has already moved.
            if (sameSources && previousPreview != null &&
                    (pendingProof != null || selected.result() == GraphPlan.Result.INFEASIBLE)) return restorePreview();
            if (snapshot == updated || sameSources && (historical ||
                    (selected == null || !selected.feasible()) && !snapshot.affectsPreview(updated, selected))) {
                if (historical && snapshot != updated && !snapshot.sameStock(updated)) witnessOnly = true;
                if (historical && witnessOnly) budget.note("snapshot_publication", "historical_supply_preview");
                review = null;
                if (pendingProof != null) throw pendingProof;
                return finish();
            }
            if (!allowRetry) throw new GraphSnapshotChanged(sameSources ?
                    "GRAPH_STOCK_CHANGED_BEFORE_PUBLICATION" : "GRAPH_SOURCES_CHANGED_BEFORE_PUBLICATION");
            pendingProof = null;
            publicationRetries++;
            budget.note("snapshot_publication", "inputs_changed; replan=" + publicationRetries);
            if (sameSources && preview(selected)) {
                // Pin the selected word only. Do not retain the compiler, the
                // full catalog or its alternative bindings as a second order.
                try {
                    previousPreview = assemble(physicalWord(selected), null);
                } catch (GraphPlanningFailure precision) {
                    if (!GraphPlanningFailure.INVENTORY_PRECISION_LIMIT.equals(precision.detail())) throw precision;
                }
            }
            reuseCandidate = planning.reuseCandidate();
            if (previousPreview != null) {
                // Rebind and replay in the new request. Funding this particular
                // bill is a hint, never a permission to bypass verification.
                try {
                    reuseCandidate = planning.retryCandidate(updated.stock());
                } catch (NoSuchMethodError previousEngine) {
                    // Earlier external engines can still plan from the fresh snapshot.
                }
            }
            planning.close();
            planning = null;
            review = null;
            witnessOnly = false;
            if (snapshot.structure().catalog() != updated.structure().catalog()) {
                optional("catalog_retention", snapshot.structure().catalog()::refreshRetainedBytes);
                prepared = null;
                compiler = null;
                preparing = updated.structure().catalog().build(budget);
                catalogPreparationStarted = System.nanoTime();
            }
            snapshot = updated;
            return false;
        }

        private void deliver(ICraftingPlan plan, Throwable failure) {
            // Publication refers to the reviewed snapshot. A subsequent
            // cache eviction cannot retract it. Intake checks actual supply.
            if (failure == null) request.complete(plan);
            else if (request.completeExceptionally(failure)) {
                // The requester sees the original failure even if formatting it fails.
                var error = failure;
                optional("failure_diagnostics", () -> logFailure(error));
            }
        }

        // Stop at control signals even if an adapter attached a nested cause.
        private static Throwable diagnosticCause(Throwable error) {
            var seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Throwable, Boolean>());
            Throwable cause = error;
            while (seen.add(cause)) {
                if (cause instanceof java.util.concurrent.CancellationException ||
                        cause instanceof Error || cause instanceof GraphSnapshotChanged) break;
                Throwable next = cause.getCause();
                if (next == null) break;
                cause = next;
            }
            return cause;
        }

        private void logFailure(Throwable error) {
            Throwable cause = diagnosticCause(error);
            if (cause instanceof java.util.concurrent.CancellationException) return;
            if (cause instanceof GraphSnapshotChanged && !ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging)
                GTLCore.LOGGER.warn("[CGSE] snapshot rejected target={} amount={} reason={}", target, amount, cause.getMessage());
            if (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging) {
                var metrics = budget.nextMetrics();
                GTLCore.LOGGER.warn("[CGSE-NEXT] target={} last_limit={} pipeline={}", target, metrics.lastLimit(), metrics.pipeline());
            }
            if (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging) GTLCore.LOGGER.warn(
                    "[Graph Crafting] plan failed target={} amount={} phase={} nodes={} reserved_bytes={} elapsed_ms={} detail={} strategies={} error={}",
                    target, amount, budget.phase(), budget.nodes(), budget.peakBytes(), budget.elapsedNanos() / 1_000_000.0,
                    budget.failureDetail(), budget.diagnostics(), cause.toString(), error);
            if (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging) logProgress();
        }

        private void logProgress() {
            var costs = planning == null ? null : planning.costs();
            var fallback = costs == null ? null : costs.fallback();
            if (planning != null) {
                var attempts = planning.attempts();
                GTLCore.LOGGER.info("[CGSE-NEXT] primary={} acyclic_retry={} total_ms={} total_compile={} total_search={}",
                        attempts.primary(), attempts.fallback(), budget.elapsedNanos() / 1_000_000.0,
                        costs.totalCompilationWork(), costs.totalSearchWork());
            }
            GTLCore.LOGGER.info("[Graph Crafting] target={} amount={} elapsed_ms={} primary_compile={} primary_search={} primary_peak_bytes={} primary_first_accepted_ns={} fallback_compile={} fallback_search={} fallback_peak_bytes={}",
                    target, amount, budget.elapsedNanos() / 1_000_000.0, budget.compilationWork(), budget.searchWork(), budget.peakBytes(),
                    budget.candidates().firstVerifiedElapsedNanos(), fallback == null ? -1L : fallback.compilationWork(),
                    fallback == null ? -1L : fallback.searchWork(), fallback == null ? -1L : fallback.peakReservedBytes());
        }

        // Only optional observations may fail independently. Actual resource
        // releases, validation, plan assembly and cancellation remain mandatory.
        private void optional(String stage, Runnable observation) {
            try {
                observation.run();
            } catch (RuntimeException failure) {
                Throwable cause = diagnosticCause(failure);
                if (cause instanceof java.util.concurrent.CancellationException cancellation) throw cancellation;
                if (cause instanceof Error fatal) throw fatal;
                if (cause instanceof GraphSnapshotChanged changed) throw changed;
                budget.note(stage, "failure=" + failure.getClass().getName());
            }
        }

        private boolean finish() {
            GraphPlan<AEKey> selected = witnessOnly ? physicalWord(planning.result()) : planning.result();
            long assemblyStarted = System.nanoTime();
            result = assemble(selected, planning.reuseCandidate());
            previousPreview = null;
            long assemblyNanos = System.nanoTime() - assemblyStarted;
            optional("plan_diagnostics", () -> logPlan(selected, assemblyNanos));
            return true;
        }

        private AeGraphPlan assemble(GraphPlan<AEKey> selected, RequestPlanningWork.ReuseCandidate<AEKey> candidate) {
            return new AeGraphPlan(selected, prepared.bindings(), snapshot.emitable(), planning.availability(),
                    planning.fallbackMode(), candidate, snapshot.impreciseStock(), useJit, snapshot.providerEmitted());
        }

        private boolean restorePreview() {
            result = previousPreview;
            previousPreview = null;
            pendingProof = null;
            budget.note("snapshot_publication", "kept_verified_preview");
            return true;
        }

        private static GraphPlan<AEKey> physicalWord(GraphPlan<AEKey> plan) {
            try {
                return plan.witnessOnly();
            } catch (NoSuchMethodError previousEngine) {
                // An external 0.5.4 engine can take precedence over the embedded one.
                return new GraphPlan<>(plan.target(), plan.amount(), plan.preserveSeeds(), plan.steps(), plan.recipes(),
                        plan.initialExact(), plan.seeds(), plan.missingExact(), plan.feasible() ?
                                GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL : GraphPlan.Result.INCOMPLETE_MODEL,
                        plan.searchNodes(), plan.planningNanos());
            }
        }

        private void logPlan(GraphPlan<AEKey> selected, long assemblyNanos) {
            if (!ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging) return;
            long skipped = logAllowance(grid,
                    new PlanLogKey(target, amount, strategy, selected.result(), snapshot.epoch(), selected.missingExact().hashCode()));
            if (skipped >= 0) GTLCore.LOGGER.info(
                    "[Graph Crafting] plan target={} result={} amount={} snapshot_ms={} planner_ms={} queue_ms={} patterns={} nodes={} cache_hit={} bytes={} byte_cost_mode={} plan={} snapshot_elapsed_ms={} snapshot_wait_ms={} plan_assembly_ms={} catalog_prepare_ms={} snapshot_idle_ms={} snapshot_tick_slices={} snapshot_idle_slices={} snapshot_max_slice_ms={} catalog_elapsed_ms={} target_sources={} catalog_recipes={} missing={} suppressed_repeats={}",
                    target, selected.result(), selected.amount(), snapshotNanos / 1_000_000.0, selected.planningNanos() / 1_000_000.0,
                    budget.waitingNanos() / 1_000_000.0, selected.recipes().size(), budget.nodes(), snapshot.cacheHit(), result.bytes(), result.costMode(), result.id(),
                    snapshotElapsedNanos / 1_000_000.0, Math.max(0, snapshotElapsedNanos - snapshotNanos) / 1_000_000.0, assemblyNanos / 1_000_000.0,
                    catalogPreparationNanos / 1_000_000.0, snapshotTiming.idleNanos() / 1_000_000.0,
                    snapshotTiming.tickSlices(), snapshotTiming.idleSlices(), snapshotTiming.maxSliceNanos() / 1_000_000.0,
                    catalogPreparationElapsed / 1_000_000.0,
                    compiler == null ? "symbolic" : compiler.producers(target).size(),
                    compiler == null ? prepared.bindings().size() : compiler.catalog().size(), selected.missingExact().entrySet().stream().limit(4).toList(), skipped);
            if (skipped >= 0) logProgress();
            if (skipped >= 0) GTLCore.LOGGER.info(
                    "[CGSE-NEXT] plan={} jit={} metrics={}", result.id(), useJit, budget.nextMetrics());
            if (skipped >= 0) GTLCore.LOGGER.info("[Graph Crafting] phases={} wall_ms={} order_amount={}",
                    budget.metrics(), budget.runningWallNanos() / 1_000_000.0, selected.amount());
        }

        @Override
        public CompletableFuture<?> waitingFor() {
            if (!capture.isDone()) return capture;
            if (review != null) return review;
            return planning == null ? null : planning.waitingFor();
        }

        @Override
        public PlanningBudget activeBudget() {
            PlanningBudget account = planning == null ? budget : planning.activeBudget();
            request.showProgressFor(account);
            return account;
        }

        @Override
        public ICraftingPlan result() {
            return result;
        }

        @Override
        public void close() {
            try {
                if (planning != null) planning.close();
                if (preparing != null) preparing.close();
            } finally {
                if (!capture.isDone()) capture.cancel(false);
                if (review != null) review.cancel(false);
                if (snapshot != null) optional("catalog_retention", snapshot.structure().catalog()::refreshRetainedBytes);
            }
        }

        @Override
        public ICraftingPlan limited(PlanningBudget.Exhausted limit) {
            // A cancelled AE future has no consumer for another attempt.
            // Keep the scheduler's original limit at this synchronous boundary.
            if (request.isCancelled()) throw limit;
            if (result != null) return result;
            if (review != null) {
                if (!review.isDone() || !stockOnlyReview) throw limit;
                if (preview(planning.result()))
                    return assemble(physicalWord(planning.result()), null);
                if (previousPreview == null) throw limit;
                restorePreview();
                return result;
            }
            try {
                if (planning == null) throw limit;
                planning.limited(limit);
            } catch (PlanningFailure failure) {
                if (previousPreview == null || failure.result() != GraphPlan.Result.INFEASIBLE) throw failure;
                restorePreview();
                return result;
            } catch (PlanningBudget.Exhausted exhausted) {
                if (previousPreview == null) throw exhausted;
                restorePreview();
                return result;
            }
            // No server review can start after the worker has retired.
            witnessOnly = publicationCheck != null;
            finish();
            return result;
        }
    }
}
