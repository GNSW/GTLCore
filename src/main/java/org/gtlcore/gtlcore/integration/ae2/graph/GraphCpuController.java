package org.gtlcore.gtlcore.integration.ae2.graph;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyRefundEscrowData;
import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.integration.ae2.InventorySnapshot;
import org.gtlcore.gtlcore.integration.ae2.InventorySnapshotVersion;
import org.gtlcore.gtlcore.integration.ae2.crafting.CraftingDispatchReason;
import org.gtlcore.gtlcore.integration.ae2.crafting.transfinite.MissingCraftingPlan;
import org.gtlcore.gtlcore.mixin.ae2.logic.ElapsedTimeTrackerAccessor;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraftforge.server.ServerLifecycleHooks;

import appeng.api.config.Actionable;
import appeng.api.features.IPlayerRegistry;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.*;
import appeng.api.networking.energy.IEnergyService;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.storage.IStorageService;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.core.sync.network.NetworkHandler;
import appeng.core.sync.packets.CraftingJobStatusPacket;
import appeng.crafting.CraftingLink;
import appeng.crafting.execution.CraftingCpuHelper;
import appeng.crafting.execution.CraftingSubmitResult;
import appeng.crafting.execution.ElapsedTimeTracker;
import appeng.hooks.ticking.TickHandler;
import appeng.me.service.CraftingService;
import org.cgse.core.*;
import org.cgse.core.PlanningInventory;
import org.cgse.core.ReplanCoordinator;
import org.jetbrains.annotations.Nullable;

import java.math.BigInteger;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/** AE CPU compatibility shell; it never hands an executing graph task to legacy logic. */
public final class GraphCpuController {

    private static final int MAX_DEFERRED_VIRTUAL_RETURNS = 1_024;
    private static final int MAX_RETIRED_VIRTUAL_RETURN_TICKETS = 1_024;

    private static final String TAG_DEFERRED_VIRTUAL_RETURNS = "deferredVirtualReturns";
    private static final String TAG_RETIRED_VIRTUAL_RETURN_TICKETS = "retiredVirtualReturnTickets";
    private static final String TAG_TICKET_ID = "ticketId";
    private static final String TAG_JOB_ID = "jobId";
    private static final String TAG_KEY = "key";
    private static final String TAG_AMOUNT = "amount";

    private static final class DeferredVirtualReturn {

        final UUID ticketId;
        final UUID jobId;
        final AEKey key;
        long remaining;

        DeferredVirtualReturn(UUID ticketId, UUID jobId, AEKey key, long remaining) {
            this.ticketId = ticketId;
            this.jobId = jobId;
            this.key = key;
            this.remaining = remaining;
        }
    }

    private final GraphCpuHost host;
    private final long[] usedOps = new long[3];
    private GraphJobRuntime<AEKey> runtime;
    private JitTemplateService.Order optimization;
    private CraftingLink link;
    private GtlExecutionAdapter adapter;
    private ElapsedTimeTracker tracker = new ElapsedTimeTracker();
    private CompoundTag unreadable;
    private Integer playerId;
    private final Set<AEKey> indexed = new LinkedHashSet<>();
    private GraphRequestTracker publishedReceiver;
    private boolean dispatching, publishing, finishAfterPublish;
    private BiConsumer<AEKey, Long> deferredBreak;
    private boolean indexedChoices;
    private long observedVersion = -1;
    private long modifiedTick;
    private long tickNanos;
    private long tickCalls;
    private String lastDiagnostic = "";
    private long progressDispatches = -1, progressNanos, waitingLogNanos;
    private GtlPatternCatalog replanCatalog = new GtlPatternCatalog();
    private final ReplanCoordinator<AEKey, ICraftingPlan> replanning = new ReplanCoordinator<>();
    private ReplanHost replanHost;
    private GraphRecipe<AEKey> blockedRecipe;
    private CraftingService jobService;

    // One initial replan backoff for providers to register on a new grid.
    // This delays planning only. A live binding can dispatch immediately.
    private static final int REGISTRATION_TICKS = 40;
    private long registrationTick;
    private boolean restoring;
    private String replanOrigin = "";
    private GraphPlan<AEKey> supplyPlan;
    private List<AEKey> supplyInputs = List.of();
    private int supplyCursor;
    private final Map<UUID, DeferredVirtualReturn> deferredVirtualReturns = new LinkedHashMap<>();
    private final LinkedHashSet<UUID> retiredVirtualReturnTickets = new LinkedHashSet<>();
    private boolean mirrorReclaimPending;
    /** Gate for cross-dimension escrow mirror scans so jobs that never used the bridge stay O(1). */
    private boolean virtualReturnMirrorMayExist;

    public GraphCpuController(GraphCpuHost host) {
        this.host = host;
    }

    public static boolean isGraphPlan(ICraftingPlan plan) {
        return plan instanceof AeGraphPlan || plan instanceof MissingCraftingPlan missing && missing.delegate() instanceof AeGraphPlan;
    }

    public boolean ownsTask() {
        return runtime != null || unreadable != null || acquiring != null;
    }

    // Storage providers may synchronously call back into the same CPU.
    // Reserve it before the first lookup. A failed attempt owns only the
    // amounts actually extracted, even if the CPU broke inside extract().
    private static final class Intake {

        final Map<AEKey, Long> taken = new LinkedHashMap<>();
        boolean cancelled;
        BiConsumer<AEKey, Long> destroyed;
    }

    private Intake acquiring;

    public ICraftingSubmitResult submit(IGrid grid, ICraftingPlan supplied, IActionSource source, ICraftingRequester requester) {
        if (ownsTask()) return CraftingSubmitResult.CPU_BUSY;
        var intake = acquiring = new Intake();
        try {
            return acquire(grid, supplied, source, requester, intake);
        } finally {
            if (acquiring == intake) {
                try {
                    if (intake.destroyed != null) intake.taken.forEach(intake.destroyed);
                    else if (!intake.taken.isEmpty()) {
                        intake.taken.forEach((key, count) -> host.orphanInventory().insert(key, count, Actionable.MODULATE));
                        host.dirty();
                    }
                } finally {
                    acquiring = null;
                }
            }
        }
    }

    private boolean validateSubmission(AeGraphPlan view, GtlExecutionAdapter preparedAdapter, CraftingService service) {
        var tracker = (GraphRequestTracker) service;
        var plan = view.graph();
        for (String recipe : plan.patternTimesExact().keySet()) {
            var selected = plan.recipes().get(recipe);
            var captured = view.bindings().get(selected.binding());
            if (!preparedAdapter.bindForSubmission(selected, captured)) {
                // Do not let Retry reproduce a catalog that execution has just rejected.
                tracker.gtlcore$invalidateGraphBinding(selected.binding());
                if (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging) GTLCore.LOGGER.warn(
                        "[Graph Crafting] submit rejected plan={} target={} amount={} recipe={} binding={} reason={} detail={} provider_revision={} captured_current={} selected_slots={} selected_outputs={} catalog_invalidated=true",
                        view.id(), plan.target(), plan.amount(), recipe, selected.binding(), preparedAdapter.bindingFailure(), preparedAdapter.bindingDetail(),
                        tracker.gtlcore$graphProviderGeneration(),
                        captured == null ? "absent" : PatternFingerprint.of(captured), selected.slots(), selected.executionOutputs());
                return false;
            }
        }
        return true;
    }

    private static @Nullable ICraftingSubmitResult checkStock(MEStorage storage, IActionSource source, Intake intake,
                                                              Map<AEKey, java.math.BigInteger> initial,
                                                              Map<AEKey, java.math.BigInteger> partial) {
        PlanningBudget budget = null;
        try {
            for (var entry : initial.entrySet()) {
                if (intake.cancelled) return CraftingSubmitResult.INCOMPLETE_PLAN;
                var key = entry.getKey();
                var required = partial.getOrDefault(key, entry.getValue());
                long window = ExactAmounts.capped(required);
                if (window == 0) continue;
                long available = storage.extract(key, window, Actionable.SIMULATE, source);
                if (available < window)
                    return CraftingSubmitResult.missingIngredient(new GenericStack(key, window - Math.max(0, available)));
                if (required.compareTo(ExactAmounts.LONG_MAX) <= 0) continue;

                // The physical CPU takes one window, but accepting a wide
                // order also commits its suffix. MAX alone cannot prove it.
                if (budget == null) budget = CraftingEngineRouter.planningBudget(1);
                try (var exact = new ExactInventoryRead(storage, key, source, budget)) {
                    while (!exact.step()) if (intake.cancelled) return CraftingSubmitResult.INCOMPLETE_PLAN;
                    if (exact.unlimited() || exact.amount().compareTo(required) >= 0) continue;
                    if (!exact.exact()) return CraftingSubmitResult.INCOMPLETE_PLAN;
                    return CraftingSubmitResult.missingIngredient(new GenericStack(key,
                            ExactAmounts.capped(required.subtract(exact.amount()))));
                }
            }
            return null;
        } catch (PlanningBudget.Exhausted unavailable) {
            return CraftingSubmitResult.INCOMPLETE_PLAN;
        } finally {
            if (budget != null) budget.closeMemory();
        }
    }

    private ICraftingSubmitResult acquire(IGrid grid, ICraftingPlan supplied, IActionSource source, ICraftingRequester requester, Intake intake) {
        if (!host.orphanInventory().list.isEmpty()) return CraftingSubmitResult.CPU_BUSY;
        if (!host.active()) return CraftingSubmitResult.CPU_OFFLINE;
        AeGraphPlan view = (AeGraphPlan) (supplied instanceof MissingCraftingPlan missing ? missing.delegate() : supplied);
        // Wrapping an ordinary preview must never turn stale inventory into
        // consent to start an underfunded order.
        boolean allowMissing = supplied instanceof MissingCraftingPlan && view.simulation() && !view.graph().missingExact().isEmpty();
        if (!view.fitsStorage(host.cpu().getAvailableStorage(), host.unboundedJobStorage()))
            return CraftingSubmitResult.CPU_TOO_SMALL;
        GraphPlan<AEKey> plan = view.graph();
        if (!plan.feasible()) {
            if (!allowMissing || (plan.result() != GraphPlan.Result.MISSING_INPUT && plan.result() != GraphPlan.Result.MISSING_SEED &&
                    !plan.conditionalPreview()))
                return CraftingSubmitResult.INCOMPLETE_PLAN;
            plan = new GraphPlan<>(plan.target(), plan.amount(), plan.preserveSeeds(), plan.steps(), plan.recipes(),
                    plan.initialExact(), plan.seeds(), Map.of(), GraphPlan.Result.FEASIBLE, plan.searchNodes(), plan.planningNanos());
        }
        PlanVerifier.verify(plan);
        UUID id = UUID.randomUUID();
        CraftingLink cpuLink = new CraftingLink(CraftingCpuHelper.generateLinkData(id, requester == null, false), host.cpu());
        GtlExecutionAdapter preparedAdapter = new GtlExecutionAdapter(this, host, cpuLink);
        var original = (CraftingService) grid.getCraftingService();
        long generation = ((GraphRequestTracker) original).gtlcore$graphProviderGeneration();
        preparedAdapter.services(original, grid.getEnergyService());
        if (!validateSubmission(view, preparedAdapter, original)) return CraftingSubmitResult.INCOMPLETE_PLAN;
        Map<AEKey, Long> taken = intake.taken, waiting = new LinkedHashMap<>();
        Map<AEKey, java.math.BigInteger> deferred = new LinkedHashMap<>();
        var storage = grid.getStorageService().getInventory();
        // A retired emitter can be replaced by real stock. Freeze the
        // remaining physical charge once for both simulation and intake.
        var emissions = view.providerEmissions();
        Map<AEKey, BigInteger> consent = allowMissing ? new LinkedHashMap<>() : Map.of();
        Map<AEKey, java.math.BigInteger> partial = emissions.isEmpty() ? Map.of() : new LinkedHashMap<>();
        for (var entry : emissions.entrySet()) {
            var key = entry.getKey();
            var initial = plan.initialExact().get(key);
            var required = GraphSubmitCheck.requiredStockExact(original, key, initial, entry.getValue());
            if (required.compareTo(initial) < 0) partial.put(key, required);
        }
        if (!allowMissing) {
            var refusal = checkStock(storage, source, intake, plan.initialExact(), partial);
            if (refusal != null) return refusal;
        }
        if (!host.active() || host.grid() != grid) return CraftingSubmitResult.CPU_OFFLINE;
        if (intake.cancelled || grid.getStorageService().getInventory() != storage) return CraftingSubmitResult.INCOMPLETE_PLAN;
        for (var entry : plan.initialExact().entrySet()) {
            long requested = ExactAmounts.capped(partial.getOrDefault(entry.getKey(), entry.getValue()));
            long extracted = requested == 0 ? 0 : storage.extract(entry.getKey(), requested, Actionable.MODULATE, source);
            if (extracted < 0 || extracted > requested) throw new IllegalStateException("Invalid initial extraction");
            if (extracted > 0) taken.put(entry.getKey(), extracted);
            if (intake.cancelled) return CraftingSubmitResult.INCOMPLETE_PLAN;
            if (!allowMissing && extracted < requested)
                return CraftingSubmitResult.missingIngredient(new GenericStack(entry.getKey(), requested - extracted));
            // Only a bounded window is reserved in the physical CPU. Keep
            // the rest as exact, unreceived supply, never as owned stock.
            java.math.BigInteger owed = entry.getValue().subtract(java.math.BigInteger.valueOf(extracted));
            long window = Math.min(Long.MAX_VALUE - extracted, ExactAmounts.capped(owed));
            if (window > 0) waiting.put(entry.getKey(), window);
            java.math.BigInteger later = owed.subtract(java.math.BigInteger.valueOf(window));
            if (later.signum() > 0) deferred.put(entry.getKey(), later);
            if (allowMissing) {
                var unpaid = partial.getOrDefault(entry.getKey(), entry.getValue()).subtract(BigInteger.valueOf(extracted));
                if (unpaid.signum() > 0) consent.put(entry.getKey(), unpaid);
            }
        }
        if (!host.active() || host.grid() != grid) return CraftingSubmitResult.CPU_OFFLINE;
        if (intake.cancelled) return CraftingSubmitResult.INCOMPLETE_PLAN;
        // World callbacks may have remounted providers during extraction.
        // A changed generation is a reason to inspect selected contracts,
        // never a reason to reject an otherwise funded plan.
        var service = (CraftingService) grid.getCraftingService();
        if (original != service || generation != ((GraphRequestTracker) service).gtlcore$graphProviderGeneration()) {
            preparedAdapter.services(service, grid.getEnergyService());
            if (!validateSubmission(view, preparedAdapter, service)) return CraftingSubmitResult.INCOMPLETE_PLAN;
        }
        for (var key : partial.keySet())
            if (!service.canEmitFor(key)) return CraftingSubmitResult.INCOMPLETE_PLAN;
        if (!host.active() || host.grid() != grid) return CraftingSubmitResult.CPU_OFFLINE;
        if (intake.cancelled) return CraftingSubmitResult.INCOMPLETE_PLAN;
        var backend = view.useJit() ? GraphJobRuntime.Backend.JIT_GRAPH : GraphJobRuntime.Backend.GRAPH;
        try {
            runtime = new GraphJobRuntime<>(plan, taken, waiting, deferred, backend, consent);
        } catch (NoSuchMethodError olderEngine) {
            runtime = new GraphJobRuntime<>(plan, taken, waiting, deferred, backend);
        }
        acquiring = null;
        link = cpuLink;
        adapter = preparedAdapter;
        deferredVirtualReturns.clear();
        retiredVirtualReturnTickets.clear();
        mirrorReclaimPending = false;
        virtualReturnMirrorMayExist = false;
        // A CPU is reused across jobs; diagnostics and dispatch windows belong to
        // this order rather than to the lifetime of the physical CPU.
        tickNanos = 0;
        tickCalls = 0;
        Arrays.fill(usedOps, 0);
        lastDiagnostic = "";
        progressDispatches = -1;
        jobService = null;
        restoring = false;
        observedVersion = -1;
        playerId = source.player().map(player -> player instanceof ServerPlayer serverPlayer ? IPlayerRegistry.getPlayerId(serverPlayer) : null).orElse(null);
        tracker = new ElapsedTimeTracker();
        var time = (ElapsedTimeTrackerAccessor) tracker;
        waiting.forEach((key, count) -> time.invokeAddMaxItems(count, key.getType()));
        plan.patternTimesExact().forEach((recipe, count) -> runtime.plan().recipes().get(recipe).executionOutputs().forEach((key, amount) -> time.invokeAddMaxItems(ExactAmounts.capped(count.multiply(java.math.BigInteger.valueOf(amount))), key.getType())));
        publish(true);
        // A first output or change listener can synchronously cancel or break
        // the CPU before a requester link exists. Leave the refund with its
        // current owner and let the menu release this attempt's reservation.
        if (link != cpuLink || runtime == null || cpuLink.isCanceled()) return CraftingSubmitResult.INCOMPLETE_PLAN;
        notifyOwner(CraftingJobStatusPacket.Status.STARTED);
        if (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging) GTLCore.LOGGER.info(
                "[Graph Crafting] submit accepted plan={} job={} cpu={} target={} amount={} executor={}",
                view.id(), id, host.cpu().getClass().getName(), plan.target(), plan.amount(), runtime.backend());
        if (runtime.backend() == GraphJobRuntime.Backend.JIT_GRAPH) {
            optimization = new JitTemplateService.Order(runtime);
            CraftingEngineRouter.prepareTemplate(optimization);
        }
        if (requester == null) return CraftingSubmitResult.successful(null);
        CraftingLink requesterLink = new CraftingLink(CraftingCpuHelper.generateLinkData(id, false, true), requester);
        service.addLink(cpuLink);
        service.addLink(requesterLink);
        return CraftingSubmitResult.successful(requesterLink);
    }

    public void tick(IEnergyService energy, CraftingService service) {
        if (dispatching || publishing) return;
        if (runtime == null || !host.active()) {
            if (optimization != null) optimization.pause();
            return;
        }
        var job = runtime;
        long start = System.nanoTime();
        int dispatched;
        // Storage withdrawal, virtual delivery and provider push can all
        // reenter this CPU. Finish the current transfer before handing the
        // remaining inventory to a removed cluster.
        dispatching = true;
        try {
            job.intelligentScheduling(ConfigHolder.INSTANCE.ae.ae2GraphIntelligentScheduling);
            if (link.isCanceled()) job.cancel();
            pumpDeferredVirtualReturns();
            if (deferredBreak != null) return;
            adapter.services(service, energy, job.intelligentScheduling());
            updateReplan(service);
            if (deferredBreak != null) return;
            long remaining = Math.max(0, host.dispatchCapacity() - usedOps[0] - usedOps[1] - usedOps[2]);
            // A work budget limits calls, not material quantity. Batch size remains long.
            int budget = (int) Math.min(4096, remaining);
            if (runtime.state() == GraphJobRuntime.State.SETTLING || runtime.state() == GraphJobRuntime.State.CANCELLING) budget = 64;
            long tick = TickHandler.instance().getCurrentTick();
            if (optimization != null) CraftingEngineRouter.prepareTemplate(optimization);
            dispatched = job.tick(adapter, tick, budget);
            if (deferredBreak != null) return;
            // Let runnable branches progress while a different binding is missing.
            if (dispatched > 0) adapter.takeUnavailable();
            pullDeferredStock();
        } finally {
            dispatching = false;
            var receiver = deferredBreak;
            deferredBreak = null;
            if (receiver != null && runtime == job) {
                // pushPattern / transfer has now settled or recorded uncertain
                // ownership. Only the still-owned balances may leave the CPU.
                job.cancel();
                // The adapter subscribed fixed and alternate outputs before
                // entering the provider. This CPU has no next publish pass.
                indexed.addAll(job.drainChangedKeys());
                handoffCancelledInventory(receiver);
            }
        }
        if (runtime != job) return;
        // Match the existing GTL named-book completion convention without
        // inventing the marker as physical output or dropping other returns.
        if (runtime.plan().target() instanceof AEItemKey item && item.getItem() == Items.WRITTEN_BOOK &&
                item.hasTag() && item.getTag().contains("display"))
            runtime.completePlaceholder();
        usedOps[2] = usedOps[1];
        usedOps[1] = usedOps[0];
        usedOps[0] = dispatched;
        long elapsed = System.nanoTime() - start;
        tickNanos += elapsed;
        if (optimization != null) optimization.recordTick(elapsed);
        tickCalls++;
        if (runtime.state() == GraphJobRuntime.State.NEEDS_ATTENTION && !runtime.reason().equals(lastDiagnostic)) {
            lastDiagnostic = runtime.reason();
            GTLCore.LOGGER.error("[Graph Crafting] job={} paused: {}; no automatic redispatch or input refund", link.getCraftingID(), lastDiagnostic);
        }
        logWaiting();
        publish(false);
        if (runtime != null && runtime.finished()) finish();
    }

    /**
     * A wide initial requirement is received in physical long-sized windows.
     * Already stored material does not generate AE's future-insertion event.
     */
    private void pullDeferredStock() {
        if (runtime.state() != GraphJobRuntime.State.RUNNING || runtime.suspended()) return;
        if (supplyPlan != runtime.plan()) {
            supplyPlan = runtime.plan();
            var keys = new LinkedHashSet<AEKey>();
            supplyPlan.initialExact().forEach((key, amount) -> {
                if (amount.compareTo(ExactAmounts.LONG_MAX) > 0) keys.add(key);
            });
            // A stock arrival between capture and subscription is not an AE
            // insertion event. Pull only inputs the owner agreed to wait for.
            try {
                keys.addAll(runtime.supplyKeys());
            } catch (NoSuchMethodError olderEngine) {
                // No consent metadata in early 0.5 jobs.
            }
            supplyInputs = List.copyOf(keys);
            supplyCursor = 0;
        }
        if (supplyInputs.isEmpty()) return;
        var grid = host.grid();
        if (grid == null) return;
        var storage = grid.getStorageService().getInventory();
        long deadline = System.nanoTime() + 1_000_000;
        for (int i = 0; i < Math.min(8, supplyInputs.size()); i++) {
            if (deferredBreak != null || runtime.state() != GraphJobRuntime.State.RUNNING || runtime.suspended()) break;
            if (i > 0 && System.nanoTime() - deadline >= 0) break;
            AEKey key = supplyInputs.get(supplyCursor++ % supplyInputs.size());
            if (supplyCursor == supplyInputs.size()) supplyCursor = 0;
            long wanted = Math.min(runtime.externalWaiting(key), runtime.receivable(key));
            if (wanted <= 0) continue;
            long extracted = storage.extract(key, wanted, Actionable.MODULATE, host.source());
            if (extracted < 0 || extracted > wanted) throw new IllegalStateException("Invalid deferred extraction");
            if (extracted == 0) continue;
            long accepted = insert(key, extracted, Actionable.MODULATE);
            if (accepted < extracted) {
                if (deferredBreak != null) deferredBreak.accept(key, extracted - accepted);
                else {
                    host.orphanInventory().insert(key, extracted - accepted, Actionable.MODULATE);
                    host.dirty();
                }
            }
        }
    }

    private void logWaiting() {
        if (!ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging) return;
        long now = System.nanoTime();
        // Bookkeeping, failed probes and replans change version, but
        // only accepted batches and physical returns advance production.
        if (progressDispatches != runtime.dispatches()) {
            progressDispatches = runtime.dispatches();
            progressNanos = waitingLogNanos = now;
            return;
        }
        if (runtime.finished() || runtime.suspended() ||
                now - progressNanos < 30_000_000_000L || now - waitingLogNanos < 30_000_000_000L)
            return;
        waitingLogNanos = now;
        try {
            var expected = runtime.expected();
            GTLCore.LOGGER.info("[Graph Crafting] job={} target={} waiting={} no_progress_s={} executor={} dispatches={} " +
                    "checks={} rejected={} replan={} pending_recipes={} expected={} capacity={} registered_providers={}",
                    link.getCraftingID(), runtime.plan().target(), runtime.reason(), (now - progressNanos) / 1_000_000_000L,
                    runtime.backend(), runtime.dispatches(), runtime.checks(), runtime.rejections(),
                    replanning.hasRequest() ? "solving" : replanning.waitingForDependency() ? "watching" : "idle",
                    runtime.pendingRuns().size(), expected.entrySet().stream().limit(4).toList(), adapter.blockedDetails(),
                    expected.isEmpty() ? "[]" : adapter.waitingDetails(runtime.plan(), expected));
        } catch (RuntimeException diagnosticFailure) {
            GTLCore.LOGGER.debug("Graph waiting diagnostic unavailable", diagnosticFailure);
        }
    }

    public long insert(AEKey key, long amount, Actionable mode) {
        var job = runtime;
        if (job == null) return 0;
        long accepted = job.accept(key, amount, mode == Actionable.SIMULATE);
        if (mode == Actionable.MODULATE && accepted > 0) received(job, key, accepted);
        return accepted;
    }

    private void received(GraphJobRuntime<AEKey> job, AEKey key, long accepted) {
        progressDispatches = -1;
        ((ElapsedTimeTrackerAccessor) tracker).invokeDecrementItems(accepted, key.getType());
        host.changed(key);
        // A synchronous break can already have transferred this receipt.
        if (runtime != job || deferredBreak != null) return;
        host.requesting(key, job.receivable(key) > 0);
        host.dirty();
        modifiedTick = TickHandler.instance().getCurrentTick();
    }

    public boolean canAcceptVirtualBridgeReturn(AEKey wrapperKey, long amount) {
        if (runtime == null || link == null || wrapperKey == null || amount <= 0L ||
                link.isCanceled() || runtime.state() == GraphJobRuntime.State.CANCELLING ||
                runtime.finished()) {
            return false;
        }
        return runtime.accept(wrapperKey, amount, true) >= amount ||
                deferredVirtualReturns.size() < MAX_DEFERRED_VIRTUAL_RETURNS;
    }

    public boolean acceptOrDeferVirtualBridgeReturn(@Nullable ServerLevel mirrorLevel, AEKey wrapperKey, long amount) {
        return acceptOrDeferVirtualBridgeReturnInternal(mirrorLevel, wrapperKey, amount, true);
    }

    /**
     * Post-seal safety fallback for callers that already mutated durable state and therefore must not receive a
     * rejection that would make the CPU restore its input escrow. Identical to
     * {@link #acceptOrDeferVirtualBridgeReturn} except the deferred-ticket queue cap is relaxed with a warning instead
     * of failing after sealing. Still returns {@code false} for cancelled/finished/invalid runtimes.
     */
    public boolean forceAcceptOrDeferVirtualBridgeReturn(@Nullable ServerLevel mirrorLevel, AEKey wrapperKey,
                                                         long amount) {
        return acceptOrDeferVirtualBridgeReturnInternal(mirrorLevel, wrapperKey, amount, false);
    }

    private boolean acceptOrDeferVirtualBridgeReturnInternal(@Nullable ServerLevel mirrorLevel, AEKey wrapperKey,
                                                             long amount, boolean enforceQueueCap) {
        if (runtime == null || link == null || wrapperKey == null || amount <= 0L ||
                link.isCanceled() || runtime.state() == GraphJobRuntime.State.CANCELLING ||
                runtime.finished()) {
            return false;
        }
        // A rejection must not have credited even a prefix of the transfer.
        var job = runtime;
        if (enforceQueueCap && deferredVirtualReturns.size() >= MAX_DEFERRED_VIRTUAL_RETURNS &&
                job.accept(wrapperKey, amount, true) < amount)
            return false;
        long accepted = job.accept(wrapperKey, amount, false);
        long rem = amount - accepted;
        if (rem > 0) {
            if (deferredVirtualReturns.size() >= MAX_DEFERRED_VIRTUAL_RETURNS) {
                GTLCore.LOGGER.warn("Deferred virtual bridge return queue exceeded soft cap ({} tickets) for job {}; " +
                        "admitting post-seal fallback ticket {}", deferredVirtualReturns.size(), link.getCraftingID(), wrapperKey);
            }
            UUID ticketId = UUID.randomUUID();
            UUID jobId = link.getCraftingID();
            deferredVirtualReturns.put(ticketId, new DeferredVirtualReturn(ticketId, jobId, wrapperKey, rem));
            if (mirrorLevel != null) {
                virtualReturnMirrorMayExist = true;
                VirtualSupplyRefundEscrowData.get(mirrorLevel).putDeferredVirtualReturn(ticketId, jobId, wrapperKey, rem);
            }
        }
        if (accepted > 0) received(job, wrapperKey, accepted);
        else host.dirty();
        return true;
    }

    private void pumpDeferredVirtualReturns() {
        if (runtime == null || link == null) return;
        UUID jobId = link.getCraftingID();
        if (link.isCanceled() || runtime.state() == GraphJobRuntime.State.CANCELLING) {
            if (!deferredVirtualReturns.isEmpty() || mirrorReclaimPending || virtualReturnMirrorMayExist) {
                deferredVirtualReturns.clear();
                mirrorReclaimPending = false;
                purgeJobFromLoadedMirrors(jobId);
                virtualReturnMirrorMayExist = false;
                host.dirty();
            }
            return;
        }
        boolean dirty = false;
        if (mirrorReclaimPending) {
            MinecraftServer server = resolveMinecraftServer();
            if (server != null) {
                mirrorReclaimPending = false;
                for (ServerLevel serverLevel : server.getAllLevels()) {
                    List<VirtualSupplyRefundEscrowData.DeferredReturnRecord> claimed = VirtualSupplyRefundEscrowData
                            .get(serverLevel).claimDeferredVirtualReturnsForJob(jobId);
                    if (!claimed.isEmpty()) {
                        virtualReturnMirrorMayExist = true;
                    }
                    for (VirtualSupplyRefundEscrowData.DeferredReturnRecord rec : claimed) {
                        if (retiredVirtualReturnTickets.contains(rec.ticketId()) ||
                                deferredVirtualReturns.containsKey(rec.ticketId())) {
                            continue;
                        }
                        AEKey key = AEKey.fromTagGeneric(rec.rawKeyTag());
                        if (key == null || rec.amount() <= 0L) {
                            continue;
                        }
                        if (deferredVirtualReturns.size() < MAX_DEFERRED_VIRTUAL_RETURNS) {
                            deferredVirtualReturns.put(rec.ticketId(),
                                    new DeferredVirtualReturn(rec.ticketId(), jobId, key, rec.amount()));
                            dirty = true;
                        } else {
                            VirtualSupplyRefundEscrowData.get(serverLevel).putDeferredVirtualReturn(
                                    rec.ticketId(), jobId, rec.rawKeyTag(), rec.amount(), rec.createdAtMillis());
                        }
                    }
                }
            }
        }
        if (!deferredVirtualReturns.isEmpty()) {
            // Retire each ticket together with its stock credit. A listener can
            // save, cancel, or append a ticket. Never call it mid-iteration.
            Map<AEKey, Long> receipts = null;
            var job = runtime;
            var it = deferredVirtualReturns.values().iterator();
            while (it.hasNext()) {
                var rec = it.next();
                long accepted = job.accept(rec.key, rec.remaining, false);
                if (accepted > 0) {
                    rec.remaining -= accepted;
                    if (receipts == null) receipts = new LinkedHashMap<>();
                    receipts.merge(rec.key, accepted, Math::addExact);
                    if (rec.remaining > 0) continue;
                } else if (job.receivable(rec.key) > 0) continue;
                it.remove();
                recordRetiredTicket(rec.ticketId);
                removeTicketFromLoadedMirrors(rec.ticketId);
                dirty = true;
            }
            if (receipts != null) {
                for (var entry : receipts.entrySet()) {
                    if (job != runtime || deferredBreak != null) return;
                    received(job, entry.getKey(), entry.getValue());
                }
                return;
            }
        }
        if (dirty) host.dirty();
    }

    private void recordRetiredTicket(UUID ticketId) {
        if (retiredVirtualReturnTickets.contains(ticketId)) {
            return;
        }
        while (retiredVirtualReturnTickets.size() >= MAX_RETIRED_VIRTUAL_RETURN_TICKETS) {
            Iterator<UUID> it = retiredVirtualReturnTickets.iterator();
            if (!it.hasNext()) break;
            it.next();
            it.remove();
        }
        retiredVirtualReturnTickets.add(ticketId);
    }

    private @Nullable MinecraftServer resolveMinecraftServer() {
        if (host.level() != null && host.level().getServer() != null) {
            return host.level().getServer();
        }
        return ServerLifecycleHooks.getCurrentServer();
    }

    private void removeTicketFromLoadedMirrors(UUID ticketId) {
        if (!virtualReturnMirrorMayExist) return;
        MinecraftServer server = resolveMinecraftServer();
        if (server == null) return;
        for (ServerLevel serverLevel : server.getAllLevels()) {
            VirtualSupplyRefundEscrowData.get(serverLevel).removeDeferredVirtualReturnTicket(ticketId);
        }
    }

    private void purgeJobFromLoadedMirrors(@Nullable UUID jobId) {
        if (jobId == null || !virtualReturnMirrorMayExist) return;
        MinecraftServer server = resolveMinecraftServer();
        if (server == null) return;
        for (ServerLevel serverLevel : server.getAllLevels()) {
            VirtualSupplyRefundEscrowData.get(serverLevel).purgeDeferredVirtualReturnsForJob(jobId);
        }
    }

    private void clearDeferredVirtualReturnsAndPurgeMirror(@Nullable UUID jobId) {
        deferredVirtualReturns.clear();
        retiredVirtualReturnTickets.clear();
        mirrorReclaimPending = false;
        purgeJobFromLoadedMirrors(jobId);
        virtualReturnMirrorMayExist = false;
    }

    public void cancel() {
        if (acquiring != null) acquiring.cancelled = true;
        if (runtime == null || runtime.finished()) return;
        UUID jobId = link != null ? link.getCraftingID() : null;
        if (optimization != null) optimization.pause();
        clearReplan();
        var job = runtime;
        job.cancel();
        clearDeferredVirtualReturnsAndPurgeMirror(jobId);
        link.cancel();
        if (runtime == job) publish(true);
    }

    /** Called by the native CPU's breakCluster after it cancels the task. */
    public void handoffCancelledInventory() {
        if (acquiring != null && acquiring.cancelled && acquiring.destroyed == null)
            acquiring.destroyed = host.captureBreakReceiver();
        if (runtime == null) return;
        if (dispatching) {
            // AE reads and clears its destruction inventory before the callback
            // returns. Remember how to deliver the residual after this tick's
            // physical handoff, without guessing whether the provider accepted.
            if (link.isCanceled() && deferredBreak == null) deferredBreak = host.captureBreakReceiver();
            return;
        }
        if (runtime.state() != GraphJobRuntime.State.CANCELLING) return;
        handoffCancelledInventory((key, amount) -> host.orphanInventory().insert(key, amount, Actionable.MODULATE));
    }

    private void handoffCancelledInventory(BiConsumer<AEKey, Long> receiver) {
        UUID jobId = link != null ? link.getCraftingID() : null;
        if (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging) GTLCore.LOGGER.info(
                "[Graph Crafting] job={} cancelled inventory handed to AE for CPU rebuild/break", link.getCraftingID());
        clearDeferredVirtualReturnsAndPurgeMirror(jobId);
        runtime.detachCancelledInventory().forEach(receiver);
        // Transfer stock immediately. Let the publisher clear provisional
        // subscriptions before notifying listeners of retirement.
        if (publishing) finishAfterPublish = true;
        else finish();
    }

    private void logJitProfile() {
        try {
            GTLCore.LOGGER.info("[CGSE-JIT] job={} optimization={} host={}", link.getCraftingID(),
                    runtime.jitOptimizationMetrics(), optimization);
        } catch (NoSuchMethodError | NoClassDefFoundError olderEngine) {
            GTLCore.LOGGER.debug("[CGSE-JIT] Optimization metrics unavailable for this engine");
        }
        try {
            var period = runtime.jitPeriodMetrics();
            var retry = runtime.jitRetryMetrics();
            GTLCore.LOGGER.info("[CGSE-JIT] job={} period={} groups={} first_width={} first_periods={} " +
                    "suffix_dispatches={} early_checks={} failed_early_checks={}",
                    link.getCraftingID(), period.reason(), period.groups(), period.firstWidth(), period.firstPeriods(),
                    period.dispatches(), retry.early(), retry.misses());
        } catch (NoSuchMethodError | NoClassDefFoundError olderEngine) {
            // A separately installed 0.5 engine may predate the optional counters.
            GTLCore.LOGGER.debug("[CGSE-JIT] Period metrics unavailable for this engine");
        }
    }

    private void finish() {
        UUID jobId = link != null ? link.getCraftingID() : null;
        clearReplan();
        clearDeferredVirtualReturnsAndPurgeMirror(jobId);
        boolean success = runtime.state() == GraphJobRuntime.State.COMPLETED;
        if (success) link.markDone();
        else link.cancel();
        notifyOwner(success ? CraftingJobStatusPacket.Status.FINISHED : CraftingJobStatusPacket.Status.CANCELLED);
        if (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging) GTLCore.LOGGER.info(
                "[Graph Crafting] job={} state={} dispatches={} rejects={} checks={} tick_calls={} tick_ms={}",
                link.getCraftingID(), runtime.state(), runtime.dispatches(), runtime.rejections(), runtime.checks(), tickCalls, tickNanos / 1_000_000.0);
        if (adapter != null) adapter.logBindingProfile();
        if (runtime.backend() == GraphJobRuntime.Backend.JIT_GRAPH &&
                (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging || Boolean.getBoolean("gtlcore.cgse.profileBindings"))) {
            logJitProfile();
            var metrics = runtime.jitTemplateMetrics();
            GTLCore.LOGGER.info("[CGSE-JIT] job={} submitted={} installed={} applied={} regrouped={} discarded={} rejected={} failed={}",
                    link.getCraftingID(), metrics.submitted(), metrics.installed(), metrics.applied(), metrics.regrouped(),
                    metrics.discarded(), metrics.rejected(), metrics.failed());
        }
        for (AEKey key : indexed) {
            host.requesting(key, false);
            host.changed(key);
        }
        indexed.clear();
        publishedReceiver = null;
        indexedChoices = false;
        if (optimization != null) optimization.close();
        optimization = null;
        runtime = null;
        supplyPlan = null;
        supplyInputs = List.of();
        supplyCursor = 0;
        adapter = null;
        jobService = null;
        link = null;
        host.output(null);
        host.dirty();
        modifiedTick = TickHandler.instance().getCurrentTick();
    }

    private void publish(boolean force) {
        if (runtime == null || publishing) return;
        // A provider may suspend or cancel while inputs are in escrow.
        // Never drain the notification set for that provisional handoff:
        // a refusal will roll back its expected outputs before tick returns.
        if (dispatching) {
            observedVersion = -1;
            return;
        }
        publishing = true;
        try {
            var job = runtime;
            publishSettled(force);
            // A change listener can cancel after its key was registered.
            // Remove subscriptions before the CPU can go offline. Cancellation
            // is terminal, so one follow-up pass suffices even for a listener
            // that calls cancel again on every notification.
            if (runtime == job && job.version() != observedVersion &&
                    (finishAfterPublish || job.state() == GraphJobRuntime.State.CANCELLING))
                publishSettled(true);
            if (finishAfterPublish && runtime == job) finish();
        } finally {
            finishAfterPublish = false;
            publishing = false;
        }
    }

    private void publishSettled(boolean force) {
        var job = runtime;
        var grid = host.grid();
        var receiver = grid == null ? null : (GraphRequestTracker) grid.getCraftingService();
        long version = runtime.version();
        boolean rebuild = force || observedVersion < 0 || receiver != publishedReceiver;
        if (!rebuild && version == observedVersion) return;

        // Changes cover fixed output keys. Resolving a state return also
        // retires its unchosen aliases, so reconcile both sides of that transition.
        boolean choices = runtime.pendingStateReturns();
        observedVersion = -1;
        Set<AEKey> changed = runtime.drainChangedKeys();
        if (rebuild || indexedChoices || choices) {
            var all = new LinkedHashSet<>(indexed);
            all.addAll(runtime.receivableKeys());
            all.addAll(changed);
            changed = all;
        }
        for (AEKey key : changed) {
            boolean waiting = runtime.receivable(key) > 0;
            boolean added = waiting && indexed.add(key);
            host.requesting(key, waiting);
            host.changed(key);
            if (runtime != job) return;
            if (waiting && receiver != null && (added || rebuild) && (version == job.version() || job.receivable(key) > 0))
                receiver.gtlcore$expectGraphOutput(key);
            if (!waiting) indexed.remove(key);
        }
        host.output(finalOutput());
        host.dirty();
        if (runtime != job) return;
        modifiedTick = TickHandler.instance().getCurrentTick();
        publishedReceiver = receiver;
        indexedChoices = choices;
        observedVersion = version;
    }

    public void read(CompoundTag parent) {
        clearReplan();
        if (optimization != null) optimization.close();
        optimization = null;
        tickNanos = tickCalls = 0;
        supplyPlan = null;
        supplyInputs = List.of();
        supplyCursor = 0;
        deferredVirtualReturns.clear();
        retiredVirtualReturnTickets.clear();
        mirrorReclaimPending = false;
        virtualReturnMirrorMayExist = false;
        CompoundTag tag = parent.getCompound(GraphJobCodec.NBT_KEY);
        try {
            runtime = new GraphJobRuntime<>(GraphJobCodec.read(tag));
            link = new CraftingLink(tag.getCompound("link"), host.cpu());
            adapter = new GtlExecutionAdapter(this, host, link);
            progressDispatches = -1;
            jobService = null;
            restoring = true;
            tracker = new ElapsedTimeTracker(tag.getCompound("time"));
            playerId = tag.contains("playerId") ? tag.getInt("playerId") : null;
            for (int i = 0; i < usedOps.length; i++) usedOps[i] = Math.max(0, Math.min(4096, tag.getLong("ops" + i)));
            UUID activeJobId = link.getCraftingID();
            if (tag.contains(TAG_RETIRED_VIRTUAL_RETURN_TICKETS, Tag.TAG_LIST)) {
                ListTag retiredList = tag.getList(TAG_RETIRED_VIRTUAL_RETURN_TICKETS, Tag.TAG_COMPOUND);
                for (int i = 0; i < retiredList.size() &&
                        retiredVirtualReturnTickets.size() < MAX_RETIRED_VIRTUAL_RETURN_TICKETS; i++) {
                    CompoundTag entry = retiredList.getCompound(i);
                    if (entry.hasUUID(TAG_TICKET_ID)) {
                        retiredVirtualReturnTickets.add(entry.getUUID(TAG_TICKET_ID));
                    }
                }
            }
            if (tag.contains(TAG_DEFERRED_VIRTUAL_RETURNS, Tag.TAG_LIST)) {
                ListTag deferredList = tag.getList(TAG_DEFERRED_VIRTUAL_RETURNS, Tag.TAG_COMPOUND);
                // The intake cap is soft after the machine seals the transfer.
                // Every persisted ticket has already been admitted.
                for (int i = 0; i < deferredList.size(); i++) {
                    try {
                        CompoundTag entry = deferredList.getCompound(i);
                        if (!entry.hasUUID(TAG_TICKET_ID)) continue;
                        UUID ticketId = entry.getUUID(TAG_TICKET_ID);
                        if (retiredVirtualReturnTickets.contains(ticketId) ||
                                deferredVirtualReturns.containsKey(ticketId)) {
                            continue;
                        }
                        UUID jobId = entry.hasUUID(TAG_JOB_ID) ? entry.getUUID(TAG_JOB_ID) : activeJobId;
                        if (!activeJobId.equals(jobId)) continue;
                        AEKey key = AEKey.fromTagGeneric(entry.getCompound(TAG_KEY));
                        long amount = entry.getLong(TAG_AMOUNT);
                        if (key != null && amount > 0L) {
                            deferredVirtualReturns.put(ticketId,
                                    new DeferredVirtualReturn(ticketId, jobId, key, amount));
                        }
                    } catch (RuntimeException badTicket) {
                        // A single malformed deferred ticket must never make the whole crafting job unreadable.
                        GTLCore.LOGGER.warn("Skipped malformed deferred virtual return {} for job {}",
                                i, activeJobId, badTicket);
                    }
                }
            }
            if (!deferredVirtualReturns.isEmpty() || !retiredVirtualReturnTickets.isEmpty()) {
                virtualReturnMirrorMayExist = true;
            }
            mirrorReclaimPending = true;
            // Chunk loading is not a live tick. Publishing output/dirty state
            // here can ask GT's holder to synchronously load the same chunk,
            // deadlocking its onLoad callback. Restore only the in-memory
            // return index now; the first live tick publishes the UI and save.
            Set<AEKey> next = runtime.receivableKeys();
            for (AEKey key : indexed) if (!next.contains(key)) host.requesting(key, false);
            for (AEKey key : next) host.requesting(key, true);
            indexed.clear();
            indexed.addAll(next);
            publishedReceiver = null;
            observedVersion = -1;
            unreadable = null;
            if (runtime.backend() == GraphJobRuntime.Backend.JIT_GRAPH) optimization = new JitTemplateService.Order(runtime);
        } catch (RuntimeException e) {
            runtime = null;
            deferredVirtualReturns.clear();
            retiredVirtualReturnTickets.clear();
            mirrorReclaimPending = false;
            virtualReturnMirrorMayExist = false;
            unreadable = tag.copy(); // preserve data verbatim rather than deleting unknown/corrupt task inventory
            GTLCore.LOGGER.error("Graph task could not be loaded; CPU paused and original NBT retained", e);
        }
    }

    public void write(CompoundTag parent) {
        if (unreadable != null) {
            parent.put(GraphJobCodec.NBT_KEY, unreadable.copy());
            return;
        }
        if (runtime == null) {
            parent.remove(GraphJobCodec.NBT_KEY);
            return;
        }
        CompoundTag tag = GraphJobCodec.write(runtime.snapshot());
        CompoundTag linkTag = new CompoundTag();
        link.writeToNBT(linkTag);
        tag.put("link", linkTag);
        tag.put("time", tracker.writeToNBT());
        if (playerId != null) tag.putInt("playerId", playerId);
        for (int i = 0; i < usedOps.length; i++) tag.putLong("ops" + i, usedOps[i]);
        if (!deferredVirtualReturns.isEmpty()) {
            ListTag deferredList = new ListTag();
            for (DeferredVirtualReturn rec : deferredVirtualReturns.values()) {
                if (rec.remaining <= 0L || rec.key == null) continue;
                CompoundTag entry = new CompoundTag();
                entry.putUUID(TAG_TICKET_ID, rec.ticketId);
                entry.putUUID(TAG_JOB_ID, rec.jobId);
                entry.put(TAG_KEY, rec.key.toTagGeneric());
                entry.putLong(TAG_AMOUNT, rec.remaining);
                deferredList.add(entry);
            }
            if (!deferredList.isEmpty()) {
                tag.put(TAG_DEFERRED_VIRTUAL_RETURNS, deferredList);
            }
        }
        if (!retiredVirtualReturnTickets.isEmpty()) {
            ListTag retiredList = new ListTag();
            for (UUID ticketId : retiredVirtualReturnTickets) {
                CompoundTag entry = new CompoundTag();
                entry.putUUID(TAG_TICKET_ID, ticketId);
                retiredList.add(entry);
            }
            tag.put(TAG_RETIRED_VIRTUAL_RETURN_TICKETS, retiredList);
        }
        parent.put(GraphJobCodec.NBT_KEY, tag);
        parent.remove("job");
    }

    public GenericStack finalOutput() {
        if (runtime == null || runtime.state() == GraphJobRuntime.State.CANCELLING || runtime.finished()) return null;
        return new GenericStack(runtime.plan().target(), runtime.remainingDelivery());
    }

    public CraftingLink link() {
        return link;
    }

    public ElapsedTimeTracker tracker() {
        return tracker;
    }

    public long modifiedTick() {
        return modifiedTick;
    }

    public long stored(AEKey key) {
        return runtime == null ? 0 : runtime.held(key);
    }

    public long waiting(AEKey key) {
        return runtime == null ? 0 : runtime.receivable(key);
    }

    public void waitingKeys(Set<AEKey> out) {
        // A provider can query us during push, after prepare but before the
        // runtime publishes a new version. Only use a settled projection.
        if (runtime != null)
            out.addAll(!dispatching && observedVersion == runtime.version() ? indexed : runtime.receivableKeys());
    }

    public boolean suspended() {
        return runtime != null && runtime.suspended();
    }

    public void suspend(boolean value) {
        if (runtime != null) {
            if (value && optimization != null) optimization.pause();
            runtime.suspend(value);
            publish(true);
        }
    }

    public boolean cantStore() {
        return runtime != null && (runtime.state() == GraphJobRuntime.State.SETTLING || runtime.state() == GraphJobRuntime.State.CANCELLING);
    }

    public long pending(AEKey key) {
        return runtime == null ? 0 : runtime.pendingOutput(key);
    }

    public void allItems(KeyCounter out) {
        if (runtime == null) return;
        Set<AEKey> keys = new LinkedHashSet<>(runtime.owned().keySet());
        keys.addAll(runtime.expected().keySet());
        keys.addAll(runtime.pendingKeys());
        for (AEKey key : keys) {
            // UI totals only; never used for transfer/accounting.
            long amount;
            try {
                amount = CheckedAmounts.add(CheckedAmounts.add(stored(key), runtime.waiting(key)), pending(key));
            } catch (ArithmeticException e) {
                amount = Long.MAX_VALUE;
            }
            if (amount > 0) out.add(key, amount);
        }
    }

    public int reasonMask(AEKey key) {
        if (unreadable != null) return CraftingDispatchReason.JOB_SUSPENDED.mask();
        if (runtime == null) return 0;
        if (runtime.state() == GraphJobRuntime.State.NEEDS_ATTENTION) return runtime.reason().contains("IN_DOUBT") ?
                CraftingDispatchReason.DISPATCH_IN_DOUBT.mask() : CraftingDispatchReason.PLAN_STALE.mask();
        if (runtime.suspended()) return CraftingDispatchReason.JOB_SUSPENDED.mask();
        if (!host.active()) return CraftingDispatchReason.CPU_INACTIVE.mask();
        if (runtime.reason().startsWith("REPLAN") || runtime.needsStateReplan()) return CraftingDispatchReason.PLAN_STALE.mask();
        int waiting = 0;
        if (runtime.externalWaiting(key) > 0) waiting |= CraftingDispatchReason.WAITING_FOR_EXTERNAL.mask();
        if (runtime.inFlight(key) > 0) waiting |= CraftingDispatchReason.WAITING_FOR_OUTPUTS.mask();
        var recovery = runtime.recovery();
        if (recovery.seeds().containsKey(key) && (recovery.status() == RecoveryObligation.Status.IN_FLIGHT ||
                recovery.status() == RecoveryObligation.Status.INTERMEDIATE))
            waiting |= CraftingDispatchReason.RECOVERY_PENDING.mask();
        if (waiting != 0) return waiting;
        if (runtime.reason().equals("WAIT_GROWTH_WINDOW")) return CraftingDispatchReason.WAITING_FOR_OUTPUTS.mask();
        if (runtime.reason().equals("WAIT_INPUT") || runtime.reason().equals("WAIT_PREFIX_RESERVATION"))
            return CraftingDispatchReason.WAITING_FOR_INPUTS.mask();
        if (runtime.reason().equals("WAIT_INVENTORY_CAPACITY")) return CraftingDispatchReason.WAITING_FOR_CAPACITY.mask();
        return switch (adapter == null ? "" : adapter.reason()) {
            case "WAIT_ENERGY" -> CraftingDispatchReason.INSUFFICIENT_POWER.mask();
            case "PROVIDER_OFFLINE" -> CraftingDispatchReason.NO_PROVIDER.mask();
            case "PLAN_STALE_OR_PROVIDER_OFFLINE" -> CraftingDispatchReason.PLAN_STALE.mask();
            case "PROVIDERS_BUSY" -> CraftingDispatchReason.PROVIDERS_BUSY.mask();
            case "PROVIDER_REJECTED" -> CraftingDispatchReason.PROVIDER_REJECTED.mask();
            case "MISSING_TOOL" -> CraftingDispatchReason.MISSING_TOOL.mask();
            default -> 0;
        };
    }

    private void notifyOwner(CraftingJobStatusPacket.Status status) {
        if (playerId == null || runtime == null) return;
        ServerPlayer player = IPlayerRegistry.getConnected(host.level().getServer(), playerId);
        if (player != null) NetworkHandler.instance().sendTo(new CraftingJobStatusPacket(link.getCraftingID(),
                runtime.plan().target(), runtime.plan().amount(), runtime.remainingDelivery(), status), player);
    }

    private void clearReplan() {
        clearReplan(true);
    }

    private void clearReplan(boolean resetFailures) {
        replanning.clear(resetFailures);
        if (replanHost != null && replanHost.watch != null) replanHost.watch.close();
        replanHost = null;
        if (resetFailures) {
            blockedRecipe = null;
            replanOrigin = "";
        }
    }

    /** Poll completed futures only; world access and ownership changes stay on this thread. */
    private void updateReplan(CraftingService service) {
        if (runtime.state() != GraphJobRuntime.State.RUNNING) {
            clearReplan();
            return;
        }
        long tick = TickHandler.instance().getCurrentTick();
        if (jobService != service || (replanHost != null && replanHost.storage != host.grid().getStorageService())) {
            if (replanHost != null) {
                runtime.abortReplan(replanning.checkpoint().epoch(), "");
                clearReplan();
            }
            if (jobService != null || restoring) {
                replanCatalog = new GtlPatternCatalog();
                restoring = true;
                registrationTick = tick;
            }
            jobService = service;
        }
        // A predicted tool state is not funded inventory until its physical
        // return has resolved. Keep accepting old flights before replanning.
        var miss = adapter.takeUnavailable();
        if (runtime.pendingStateReturns()) return;
        if (replanHost != null) {
            boolean changed = replanHost.observe();
            if (blockedRecipe != null && (runtime.needsStateReplan() ||
                    (changed && adapter.hasProvider(blockedRecipe)))) {
                // Do not dispatch a suffix invalidated by an actual return.
                runtime.abortReplan(replanning.checkpoint().epoch(), "");
                clearReplan();
            }
        }
        ReplanCoordinator.Update update = replanning.update(runtime, tick, replanHost);
        switch (update) {
            case INSTALLED -> {
                clearReplan();
                publish(true);
                return;
            }
            case STALE -> {
                clearReplan();
                return;
            }
            case RETRY -> {
                if (blockedRecipe != null && (!runtime.pendingRuns().containsKey(blockedRecipe.id()) ||
                        adapter.hasProvider(blockedRecipe))) {
                    clearReplan();
                    return;
                }
                clearReplan(false);
                startReplan(service);
                return;
            }
            case FAILED -> {
                // No unverified candidate may commit now. Retain the watch and
                // backoff but release the original, physically verified plan.
                // RETRY always takes a fresh checkpoint after any progress.
                if (blockedRecipe != null && !runtime.needsStateReplan())
                    runtime.abortReplan(replanning.checkpoint().epoch(), runtime.reason());
                return;
            }
            case WAITING -> {
                return;
            }
            case IDLE -> {}
        }
        if (restoring && (miss != null || runtime.stateReplanReady())) {
            if (tick - registrationTick < REGISTRATION_TICKS) return;
            var pathing = host.grid().getPathingService();
            if (pathing != null && pathing.isNetworkBooting()) return;
            restoring = false;
        }
        if (runtime.stateReplanReady()) {
            boolean local = runtime.backend() == GraphJobRuntime.Backend.JIT_GRAPH;
            if (local && runtime.suspended()) return;
            if (local && runtime.resumeStateChain(recipe -> adapter.resolve(recipe) != null)) {
                clearReplan();
                if (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging)
                    GTLCore.LOGGER.info("[Graph Crafting] job={} state_chain=continued remaining_recipes={}",
                            link.getCraftingID(), runtime.pendingRuns().size());
                return;
            }
            if (!runtime.stateReplanReady()) return;
            replanOrigin = "actual_return_state_changed";
            startReplan(service);
            return;
        }
        if (runtime.suspended() || miss == null || adapter.hasProvider(miss)) return;
        blockedRecipe = miss;
        replanOrigin = "recipe=" + miss.id() + " binding=" + miss.binding() +
                " reason=" + adapter.bindingFailure() + " detail=" + adapter.bindingDetail() +
                " provider_revision=" + ((GraphRequestTracker) service).gtlcore$graphProviderGeneration();
        GTLCore.LOGGER.warn("[Graph Crafting] job={} replan=required origin={} selected_slots={} selected_outputs={}",
                link.getCraftingID(), replanOrigin, miss.slots(), miss.executionOutputs());
        startReplan(service);
    }

    private final class ReplanHost implements ReplanCoordinator.Host<AEKey, ICraftingPlan> {

        private final CraftingService source;
        private final IStorageService storage;
        private InventorySnapshot before;
        private long generation;
        private GraphStorageWatch.Subscription watch;
        private Map<AEKey, List<String>> failedBindings = Map.of();
        private Set<AEKey> missing = Set.of();

        private ReplanHost(CraftingService source) {
            this.source = source;
            storage = host.grid().getStorageService();
            generation = ((GraphRequestTracker) source).gtlcore$graphProviderGeneration();
            if (storage instanceof InventorySnapshotVersion version) before = version.gtlcore$inventorySnapshot();
        }

        private boolean observe() {
            long current = ((GraphRequestTracker) source).gtlcore$graphProviderGeneration();
            if (current == generation) return false;
            generation = current;
            if (watch == null || !bindingSignatures(source, failedBindings.keySet()).equals(failedBindings))
                replanning.dependencyChanged();
            return true;
        }

        @Override
        public String install(ICraftingPlan plan) {
            AeGraphPlan selected = (AeGraphPlan) plan;
            if (!selected.graph().feasible()) {
                missing = selected.graph().missingExact().keySet();
                return "REPLAN_" + selected.graph().result();
            }
            if (!selected.fitsStorage(host.cpu().getAvailableStorage(), host.unboundedJobStorage())) return "REPLAN_CPU_TOO_SMALL";
            if (!installReplan(selected)) return "REPLAN_RESOURCES_OR_PROVIDER_CHANGED";
            if (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging)
                GTLCore.LOGGER.info("[Graph Crafting] job={} replan=installed committed_recipes={} remaining_recipes={}",
                        link.getCraftingID(), runtime.committedRuns().size(), runtime.pendingRuns().size());
            return null;
        }

        @Override
        public void watch(Set<AEKey> dependencies, Runnable changed) {
            var keys = new LinkedHashSet<>(dependencies);
            keys.addAll(missing);
            if (blockedRecipe != null) keys.addAll(blockedRecipe.inputs().keySet());
            watch = ((GraphStorageWatch) storage).gtlcore$watchGraphResources(keys, changed);
            failedBindings = bindingSignatures(source, keys);
            // Subscribe before validating the interval that began at capture.
            if (before == null || ((InventorySnapshotVersion) storage).gtlcore$inventorySnapshot()
                    .mayHaveChangesSince(before, keys::contains))
                changed.run();
            before = null;
        }

        @Override
        public void failed(String diagnostic, ReplanCoordinator.Failure failure) {
            if (failure.shouldLog()) GTLCore.LOGGER.info(
                    "[Graph Crafting] job={} {}; failures={} retry_after_ticks={} watched_keys={} origin={}",
                    link.getCraftingID(), diagnostic, failure.attempts(), failure.delay(), failedBindings.size(), replanOrigin);
        }
    }

    private void startReplan(CraftingService service) {
        replanHost = new ReplanHost(service);
        if (!replanning.begin(runtime, checkpoint -> {
            try {
                return CraftingEngineRouter.replan(replanCatalog, host, service, checkpoint, runtime.plan().preserveSeeds());
            } catch (RuntimeException failure) {
                // A synchronous capture failure follows the same bounded
                // retry path as a failed asynchronous request.
                var request = new GraphPlanningRequest(CraftingEngineRouter.planningBudget(1));
                request.completeExceptionally(failure);
                return request;
            }
        })) clearReplan();
    }

    private record SuffixPayment(Map<AEKey, Long> wanted, Map<AEKey, BigInteger> required,
                                 Predicate<Map<AEKey, Long>> commit) {}

    private static SuffixPayment payment(GraphJobRuntime<AEKey> job, long epoch, GraphPlan<AEKey> replacement,
                                         Map<AEKey, BigInteger> emissions) {
        try {
            var quote = job.quoteSuffix(epoch, replacement, emissions);
            return new SuffixPayment(quote.wanted(), quote.minimumExact(), taken -> job.replaceSuffix(quote, taken));
        } catch (NoSuchMethodError | NoClassDefFoundError olderEngine) {
            // A separately selected older engine has a bounded, single-window API.
            PlanVerifier.verifyRuntimeInventory(replacement);
            var payment = PlanningInventory.requirements(replacement.initial(), job.forecastInventory(),
                    ExactAmounts.longView(emissions));
            return new SuffixPayment(payment.needed(), ExactAmounts.copy(payment.needed()),
                    taken -> job.replaceSuffix(epoch, replacement, taken, payment.emitted()));
        }
    }

    private boolean installReplan(AeGraphPlan selected) {
        var job = runtime;
        var grid = host.grid();
        if (grid == null || !host.active()) return false;
        var service = (CraftingService) grid.getCraftingService();
        if (!validateSubmission(selected, adapter, service)) return false;
        var replacement = selected.graph();
        Map<AEKey, BigInteger> emissions = new LinkedHashMap<>();
        selected.providerEmissions().forEach((key, amount) -> {
            if (service.canEmitFor(key)) emissions.put(key, amount);
        });
        SuffixPayment funding;
        try {
            PlanVerifier.verify(replacement);
            funding = payment(job, replanning.checkpoint().epoch(), replacement, emissions);
        } catch (ArithmeticException unrepresentable) {
            return false;
        }
        var storage = grid.getStorageService().getInventory();
        if (checkStock(storage, host.source(), new Intake(), funding.required(), Map.of()) != null) return false;
        Map<AEKey, Long> taken = new LinkedHashMap<>();
        boolean committed = false;
        try {
            for (var entry : funding.wanted().entrySet()) {
                if (runtime != job || host.grid() != grid || deferredBreak != null) return false;
                long actual = storage.extract(entry.getKey(), entry.getValue(), Actionable.MODULATE, host.source());
                if (actual < 0 || actual > entry.getValue()) throw new IllegalStateException("Invalid replan extraction");
                if (actual > 0) taken.put(entry.getKey(), actual);
            }
            // Storage extraction may deliver a receipt, remount a provider or dismantle the CPU.
            if (runtime != job || host.grid() != grid || !host.active() || deferredBreak != null ||
                    grid.getStorageService().getInventory() != storage || grid.getCraftingService() != service ||
                    !validateSubmission(selected, adapter, service))
                return false;
            for (var key : emissions.keySet()) if (!service.canEmitFor(key)) return false;
            committed = funding.commit().test(taken);
            if (committed) {
                supplyPlan = null;
                tracker = new ElapsedTimeTracker();
                var time = (ElapsedTimeTrackerAccessor) tracker;
                job.expected().forEach((key, amount) -> time.invokeAddMaxItems(amount, key.getType()));
                job.pendingKeys().forEach(key -> time.invokeAddMaxItems(job.pendingOutput(key), key.getType()));
            }
            return committed;
        } finally {
            if (!committed) {
                taken.forEach((key, amount) -> {
                    if (deferredBreak != null) deferredBreak.accept(key, amount);
                    else host.orphanInventory().insert(key, amount, Actionable.MODULATE);
                });
                host.dirty();
            }
        }
    }

    private static Map<AEKey, List<String>> bindingSignatures(CraftingService service, Set<AEKey> keys) {
        Map<AEKey, List<String>> result = new LinkedHashMap<>();
        for (AEKey key : keys) {
            List<String> values = new ArrayList<>();
            for (var pattern : service.getCraftingFor(key)) {
                int priority = Integer.MIN_VALUE;
                for (var provider : service.getProviders(pattern)) priority = Math.max(priority, provider.getPatternPriority());
                values.add(PatternFingerprint.of(pattern) + ':' + priority);
            }
            result.put(key, List.copyOf(values));
        }
        return Map.copyOf(result);
    }
}
