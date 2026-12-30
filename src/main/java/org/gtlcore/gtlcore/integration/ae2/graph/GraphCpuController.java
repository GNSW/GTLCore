package org.gtlcore.gtlcore.integration.ae2.graph;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualSupplyRefundEscrowData;
import org.gtlcore.gtlcore.config.ConfigHolder;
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
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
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

import java.util.*;

/** AE CPU compatibility shell; it never hands an executing graph task to legacy logic. */
public final class GraphCpuController {

    private static final long STALL_AUDIT_NANOS = 2_000_000_000L;
    private static final int MAX_STALL_REPLANS = 3;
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
    private Set<AEKey> indexed = Set.of();
    private long observedVersion = -1;
    private long modifiedTick;
    private long tickNanos;
    private long tickCalls;
    private String lastDiagnostic = "";
    private long progressVersion = -1, progressNanos, waitingLogNanos;
    private final GtlPatternCatalog replanCatalog = new GtlPatternCatalog();
    private final ReplanCoordinator<AEKey, ICraftingPlan> replanning = new ReplanCoordinator<>();
    private final ReplanHost replanHost = new ReplanHost();
    private GraphStorageWatch.Subscription dependencyWatch;
    private Map<AEKey, List<String>> failedBindings = Map.of();
    private long providerGeneration = Long.MIN_VALUE;
    private Iterator<String> bindingsToCheck;
    private long stallDispatches = -1, stallSinceNanos;
    private int stallReplans;
    private String replanOrigin = "";
    private GraphPlan<AEKey> supplyPlan;
    private List<AEKey> wideSupply = List.of();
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
        return runtime != null || unreadable != null;
    }

    <<<<<<<HEAD

    // Storage providers may synchronously call back into the same CPU.
    // Reserve it before the first lookup. A failed attempt owns only the
    // amounts actually extracted, even if the CPU broke inside extract().
    private static final class Intake {

        final Map<AEKey, Long> taken = new LinkedHashMap<>();
        boolean cancelled;
        BiConsumer<AEKey, Long> destroyed;
    }

    private Intake acquiring;

    =======>>>>>>>
    parent of 9d 463ac3 (Merge pull request #357 from autumn-2-net/feat/cgse-next-0.4)

    public ICraftingSubmitResult submit(IGrid grid, ICraftingPlan supplied, IActionSource source, ICraftingRequester requester) {
        if (ownsTask() || !host.orphanInventory().list.isEmpty()) return CraftingSubmitResult.CPU_BUSY;
        if (!host.active()) return CraftingSubmitResult.CPU_OFFLINE;
        boolean allowMissing = supplied instanceof MissingCraftingPlan;
        AeGraphPlan view = (AeGraphPlan) (allowMissing ? ((MissingCraftingPlan) supplied).delegate() : supplied);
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
        preparedAdapter.services((CraftingService) grid.getCraftingService(), grid.getEnergyService());
        for (String recipe : plan.patternTimes().keySet()) {
            var selected = plan.recipes().get(recipe);
            var captured = view.bindings().get(selected.binding());
            if (preparedAdapter.resolve(selected, captured) == null) {
                // Do not let Retry reproduce a catalog that execution has just rejected.
                // No inventory has been extracted yet; the current plan remains rejected.
                ((GraphRequestTracker) grid.getCraftingService()).gtlcore$invalidateGraphBinding(selected.binding());
                if (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging) GTLCore.LOGGER.warn(
                        "[Graph Crafting] submit rejected plan={} target={} amount={} recipe={} binding={} reason={} detail={} provider_revision={} captured_current={} selected_slots={} selected_outputs={} catalog_invalidated=true",
                        view.id(), plan.target(), plan.amount(), recipe, selected.binding(), preparedAdapter.bindingFailure(), preparedAdapter.bindingDetail(),
                        ((GraphRequestTracker) grid.getCraftingService()).gtlcore$graphProviderGeneration(),
                        captured == null ? "absent" : PatternFingerprint.of(captured), selected.slots(), selected.executionOutputs());
                return CraftingSubmitResult.INCOMPLETE_PLAN;
            }
        }
        Map<AEKey, Long> taken = new LinkedHashMap<>(), waiting = new LinkedHashMap<>();
        Map<AEKey, java.math.BigInteger> deferred = new LinkedHashMap<>();
        var storage = grid.getStorageService().getInventory();
        if (!allowMissing) {
            for (var entry : view.usedItems()) {
                long available = storage.extract(entry.getKey(), entry.getLongValue(), Actionable.SIMULATE, source);
                if (available < entry.getLongValue()) return CraftingSubmitResult.missingIngredient(new GenericStack(entry.getKey(), entry.getLongValue() - available));
            }
        }
        try {
            for (var entry : plan.initialExact().entrySet()) {
                long requested = ExactAmounts.capped(entry.getValue().subtract(
                        view.emittedExact().getOrDefault(entry.getKey(), java.math.BigInteger.ZERO)));
                long extracted = storage.extract(entry.getKey(), requested, Actionable.MODULATE, source);
                if (extracted < 0 || extracted > requested) throw new IllegalStateException("Invalid initial extraction");
                if (extracted > 0) taken.put(entry.getKey(), extracted);
                if (extracted < requested) {
                    if (!allowMissing) {
                        // A short actual extraction may follow successful simulation. Transfer
                        // every acquired item to AE's persistent idle/refund inventory.
                        taken.forEach((key, count) -> host.orphanInventory().insert(key, count, Actionable.MODULATE));
                        taken.clear();
                        host.dirty();
                        return CraftingSubmitResult.missingIngredient(new GenericStack(entry.getKey(), requested - extracted));
                    }
                }
                // Only a bounded window is reserved in the physical CPU. Keep
                // the rest as exact, unreceived supply, never as owned stock.
                java.math.BigInteger owed = entry.getValue().subtract(java.math.BigInteger.valueOf(extracted));
                long window = Math.min(Long.MAX_VALUE - extracted, ExactAmounts.capped(owed));
                if (window > 0) waiting.put(entry.getKey(), window);
                java.math.BigInteger later = owed.subtract(java.math.BigInteger.valueOf(window));
                if (later.signum() > 0) deferred.put(entry.getKey(), later);
            }
        } catch (RuntimeException e) {
            taken.forEach((key, count) -> host.orphanInventory().insert(key, count, Actionable.MODULATE));
            host.dirty();
            throw e;
        }
        try {
            runtime = new GraphJobRuntime<>(plan, taken, waiting, deferred,
                    view.useJit() ? GraphJobRuntime.Backend.JIT_GRAPH : GraphJobRuntime.Backend.GRAPH);
        } catch (RuntimeException e) {
            taken.forEach((key, count) -> host.orphanInventory().insert(key, count, Actionable.MODULATE));
            host.dirty();
            throw e;
        }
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
        progressVersion = -1;
        providerGeneration = Long.MIN_VALUE;
        observedVersion = -1;
        stallDispatches = -1;
        stallSinceNanos = 0;
        stallReplans = 0;
        playerId = source.player().map(player -> player instanceof ServerPlayer serverPlayer ? IPlayerRegistry.getPlayerId(serverPlayer) : null).orElse(null);
        tracker = new ElapsedTimeTracker();
        var time = (ElapsedTimeTrackerAccessor) tracker;
        waiting.forEach((key, count) -> time.invokeAddMaxItems(count, key.getType()));
        plan.patternTimesExact().forEach((recipe, count) -> runtime.plan().recipes().get(recipe).executionOutputs().forEach((key, amount) -> time.invokeAddMaxItems(ExactAmounts.capped(count.multiply(java.math.BigInteger.valueOf(amount))), key.getType())));
        publish(true);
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
        CraftingService service = (CraftingService) grid.getCraftingService();
        service.addLink(cpuLink);
        service.addLink(requesterLink);
        return CraftingSubmitResult.successful(requesterLink);
    }

    public void tick(IEnergyService energy, CraftingService service) {
        if (runtime == null || !host.active()) {
            if (optimization != null) optimization.pause();
            return;
        }
        runtime.intelligentScheduling(ConfigHolder.INSTANCE.ae.ae2GraphIntelligentScheduling);
        long start = System.nanoTime();
        if (link.isCanceled()) runtime.cancel();
        pumpDeferredVirtualReturns();
        adapter.services(service, energy);
        updateReplan(service);
        long remaining = Math.max(0, host.dispatchCapacity() - usedOps[0] - usedOps[1] - usedOps[2]);
        // A work budget limits calls, not material quantity. Batch size remains long.
        int budget = (int) Math.min(4096, remaining);
        if (runtime.state() == GraphJobRuntime.State.SETTLING || runtime.state() == GraphJobRuntime.State.CANCELLING) budget = 64;
        long tick = TickHandler.instance().getCurrentTick();
        if (optimization != null) CraftingEngineRouter.prepareTemplate(optimization);
        int dispatched = runtime.tick(adapter, tick, budget);
        pullDeferredStock();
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
        if (runtime.finished()) finish();
    }

    /**
     * A wide initial requirement is received in physical long-sized windows.
     * Already stored material does not generate AE's future-insertion event.
     */
    private void pullDeferredStock() {
        if (runtime.state() != GraphJobRuntime.State.RUNNING || runtime.suspended()) return;
        if (supplyPlan != runtime.plan()) {
            supplyPlan = runtime.plan();
            wideSupply = supplyPlan.initialExact().entrySet().stream()
                    .filter(entry -> entry.getValue().compareTo(ExactAmounts.LONG_MAX) > 0)
                    .map(Map.Entry::getKey).toList();
            supplyCursor = 0;
        }
        if (wideSupply.isEmpty()) return;
        var grid = host.grid();
        if (grid == null) return;
        var storage = grid.getStorageService().getInventory();
        long deadline = System.nanoTime() + 1_000_000;
        for (int i = 0; i < Math.min(8, wideSupply.size()); i++) {
            if (i > 0 && System.nanoTime() - deadline >= 0) break;
            AEKey key = wideSupply.get(supplyCursor++ % wideSupply.size());
            if (supplyCursor == wideSupply.size()) supplyCursor = 0;
            long wanted = Math.min(runtime.externalWaiting(key), runtime.receivable(key));
            if (wanted <= 0) continue;
            long extracted = storage.extract(key, wanted, Actionable.MODULATE, host.source());
            if (extracted < 0 || extracted > wanted) throw new IllegalStateException("Invalid deferred extraction");
            if (extracted == 0) continue;
            long accepted = insert(key, extracted, Actionable.MODULATE);
            if (accepted < extracted) {
                host.orphanInventory().insert(key, extracted - accepted, Actionable.MODULATE);
                host.dirty();
            }
        }
    }

    private void logWaiting() {
        if (!ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging) return;
        long now = System.nanoTime();
        if (progressVersion != runtime.version()) {
            progressVersion = runtime.version();
            progressNanos = waitingLogNanos = now;
            return;
        }
        if (runtime.finished() || runtime.suspended() ||
                now - progressNanos < 30_000_000_000L || now - waitingLogNanos < 30_000_000_000L)
            return;
        waitingLogNanos = now;
        try {
            GTLCore.LOGGER.info("[Graph Crafting] job={} target={} waiting={} no_progress_s={} expected={} registered_providers={}",
                    link.getCraftingID(), runtime.plan().target(), runtime.reason(), (now - progressNanos) / 1_000_000_000L,
                    runtime.expected().entrySet().stream().limit(4).toList(), runtime.expected().isEmpty() ?
                            adapter.blockedDetails() : adapter.waitingDetails(runtime.plan(), runtime.expected()));
        } catch (RuntimeException diagnosticFailure) {
            GTLCore.LOGGER.debug("Graph waiting diagnostic unavailable", diagnosticFailure);
        }
    }

    public long insert(AEKey key, long amount, Actionable mode) {
        if (runtime == null) return 0;
        long accepted = runtime.accept(key, amount, mode == Actionable.SIMULATE);
        if (mode == Actionable.MODULATE && accepted > 0) {
            ((ElapsedTimeTrackerAccessor) tracker).invokeDecrementItems(accepted, key.getType());
            host.changed(key);
            host.requesting(key, runtime.receivable(key) > 0);
            host.dirty();
            modifiedTick = TickHandler.instance().getCurrentTick();
        }
        return accepted;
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
<<<<<<< HEAD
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
=======
        long accepted = insert(wrapperKey, amount, Actionable.MODULATE);
        long rem = amount - Math.max(0L, Math.min(amount, accepted));
        if (rem <= 0L) {
            return true;
        }
        if (enforceQueueCap && deferredVirtualReturns.size() >= MAX_DEFERRED_VIRTUAL_RETURNS) {
            return false;
        }
        if (!enforceQueueCap && deferredVirtualReturns.size() >= MAX_DEFERRED_VIRTUAL_RETURNS) {
            GTLCore.LOGGER.warn("Deferred virtual bridge return queue exceeded soft cap ({} tickets) for job {}; " +
                    "admitting post-seal fallback ticket {}", deferredVirtualReturns.size(), link.getCraftingID(),
                    wrapperKey);
        }
        UUID ticketId = UUID.randomUUID();
        UUID jobId = link.getCraftingID();
        deferredVirtualReturns.put(ticketId, new DeferredVirtualReturn(ticketId, jobId, wrapperKey, rem));
        host.dirty();
        if (mirrorLevel != null) {
            virtualReturnMirrorMayExist = true;
            VirtualSupplyRefundEscrowData.get(mirrorLevel).putDeferredVirtualReturn(ticketId, jobId, wrapperKey, rem);
>>>>>>> parent of 9d463ac3 (Merge pull request #357 from autumn-2-net/feat/cgse-next-0.4)
        }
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
            Iterator<DeferredVirtualReturn> it = deferredVirtualReturns.values().iterator();
            while (it.hasNext()) {
                DeferredVirtualReturn rec = it.next();
                if (rec.remaining <= 0L || rec.key == null) {
                    it.remove();
                    recordRetiredTicket(rec.ticketId);
                    removeTicketFromLoadedMirrors(rec.ticketId);
                    dirty = true;
                    continue;
                }
                long accepted = insert(rec.key, rec.remaining, Actionable.MODULATE);
                if (accepted > 0L) {
                    rec.remaining -= Math.min(rec.remaining, accepted);
                    dirty = true;
                    if (rec.remaining <= 0L) {
                        it.remove();
                        recordRetiredTicket(rec.ticketId);
                        removeTicketFromLoadedMirrors(rec.ticketId);
                    }
                } else if (runtime.receivable(rec.key) <= 0L) {
                    it.remove();
                    recordRetiredTicket(rec.ticketId);
                    removeTicketFromLoadedMirrors(rec.ticketId);
                    dirty = true;
                }
            }
        }
        if (dirty) {
            host.dirty();
        }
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
        if (runtime == null) return;
        UUID jobId = link != null ? link.getCraftingID() : null;
        if (optimization != null) optimization.pause();
        clearReplan();
        link.cancel();
        runtime.cancel();
        clearDeferredVirtualReturnsAndPurgeMirror(jobId);
        publish(true);
    }

    /** Called by the native CPU's breakCluster after it cancels the task. */
    public void handoffCancelledInventory() {
        if (runtime == null || runtime.state() != GraphJobRuntime.State.CANCELLING) return;
        UUID jobId = link != null ? link.getCraftingID() : null;
        if (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging) GTLCore.LOGGER.info(
                "[Graph Crafting] job={} cancelled inventory handed to AE for CPU rebuild/break", link.getCraftingID());
        clearDeferredVirtualReturnsAndPurgeMirror(jobId);
        runtime.detachCancelledInventory().forEach((key, amount) -> host.orphanInventory().insert(key, amount, Actionable.MODULATE));
        finish();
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
        indexed = Set.of();
        if (optimization != null) optimization.close();
        optimization = null;
        runtime = null;
        supplyPlan = null;
        wideSupply = List.of();
        supplyCursor = 0;
        stallDispatches = -1;
        stallSinceNanos = 0;
        stallReplans = 0;
        adapter = null;
        link = null;
        host.output(null);
        host.dirty();
        modifiedTick = TickHandler.instance().getCurrentTick();
    }

    private void publish(boolean force) {
<<<<<<< HEAD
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
=======
        if (runtime == null || !force && runtime.version() == observedVersion) return;
        observedVersion = runtime.version();
        Set<AEKey> next = runtime.receivableKeys();
        Set<AEKey> changed = new HashSet<>(indexed);
        changed.addAll(next);
        changed.addAll(runtime.drainChangedKeys());
>>>>>>> parent of 9d463ac3 (Merge pull request #357 from autumn-2-net/feat/cgse-next-0.4)
        for (AEKey key : changed) {
            host.requesting(key, next.contains(key));
            host.changed(key);
        }
        if (host.grid() != null) for (AEKey key : next) ((GraphRequestTracker) host.grid().getCraftingService()).gtlcore$expectGraphOutput(key);
        indexed = next;
        host.output(finalOutput());
        host.dirty();
        modifiedTick = TickHandler.instance().getCurrentTick();
    }

    public void read(CompoundTag parent) {
        clearReplan();
        if (optimization != null) optimization.close();
        optimization = null;
        tickNanos = tickCalls = 0;
        supplyPlan = null;
        wideSupply = List.of();
        supplyCursor = 0;
        providerGeneration = Long.MIN_VALUE;
        stallDispatches = -1;
        stallSinceNanos = 0;
        stallReplans = 0;
        deferredVirtualReturns.clear();
        retiredVirtualReturnTickets.clear();
        mirrorReclaimPending = false;
        virtualReturnMirrorMayExist = false;
        CompoundTag tag = parent.getCompound(GraphJobCodec.NBT_KEY);
        try {
            runtime = new GraphJobRuntime<>(GraphJobCodec.read(tag));
            link = new CraftingLink(tag.getCompound("link"), host.cpu());
            adapter = new GtlExecutionAdapter(this, host, link);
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
                for (int i = 0; i < deferredList.size() &&
                        deferredVirtualReturns.size() < MAX_DEFERRED_VIRTUAL_RETURNS; i++) {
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
            indexed = next;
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
        if (runtime != null) out.addAll(runtime.receivableKeys());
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
        if (dependencyWatch != null) dependencyWatch.close();
        dependencyWatch = null;
        failedBindings = Map.of();
        bindingsToCheck = null;
        if (resetFailures) {
            replanOrigin = "";
        }
    }

    /** Poll completed futures only; world access and ownership changes stay on this thread. */
    private void updateReplan(CraftingService service) {
        if (runtime.state() != GraphJobRuntime.State.RUNNING) {
            clearReplan();
            return;
        }
        // A predicted tool state is not funded inventory until its physical
        // return has resolved. Keep accepting old flights before replanning.
        if (runtime.pendingStateReturns()) return;
        long generation = ((GraphRequestTracker) service).gtlcore$graphProviderGeneration();
        long tick = TickHandler.instance().getCurrentTick();
        if (generation != providerGeneration) {
            providerGeneration = generation;
            bindingsToCheck = runtime.pendingRuns().keySet().iterator();
            if (replanning.waitingForDependency() && !bindingSignatures(service, failedBindings.keySet()).equals(failedBindings))
                replanning.dependencyChanged();
        }
        replanHost.service = service;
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
                clearReplan(false);
                startReplan(service);
                return;
            }
            case WAITING, FAILED -> {
                return;
            }
            case IDLE -> {}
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
        if (runtime.suspended()) return;
        if (bindingsToCheck == null) {
            auditStalledBindings(service);
            return;
        }
        long deadline = System.nanoTime() + 1_000_000L;
        for (int checked = 0; checked < 32 && bindingsToCheck.hasNext(); checked++) {
            var recipe = runtime.plan().recipes().get(bindingsToCheck.next());
            if (recipe != null && adapter.resolve(recipe) == null) {
                replanOrigin = "recipe=" + recipe.id() + " binding=" + recipe.binding() +
                        " reason=" + adapter.bindingFailure() + " detail=" + adapter.bindingDetail() +
                        " provider_revision=" + generation;
                GTLCore.LOGGER.warn("[Graph Crafting] job={} replan=required origin={} selected_slots={} selected_outputs={}",
                        link.getCraftingID(), replanOrigin, recipe.slots(), recipe.executionOutputs());
                bindingsToCheck = null;
                startReplan(service);
                return;
            }
            if (System.nanoTime() - deadline >= 0) return;
        }
        if (!bindingsToCheck.hasNext()) bindingsToCheck = null;
    }

    /**
     * A dispatch that cannot be bound to a live provider (the plan's pattern no longer
     * resolves through AE's index, or no provider owns it) only ever returns a zero
     * capacity, so the job would poll it forever without a provider edit. Confirm the
     * failure and re-plan from a fresh snapshot instead of stalling silently.
     */
    private void auditStalledBindings(CraftingService service) {
        if (runtime.suspended() || replanning.hasRequest() || replanning.waitingForDependency()) return;
        if (stallReplans >= MAX_STALL_REPLANS) return;
        long now = System.nanoTime();
        long dispatches = runtime.dispatches();
        if (dispatches != stallDispatches) {
            stallDispatches = dispatches;
            stallSinceNanos = now;
            stallReplans = 0;
            return;
        }
        if (now - stallSinceNanos < STALL_AUDIT_NANOS) return;
        // Only a zero capacity caused by missing patterns can reach this state;
        // busy providers, energy and inputs report their own reasons.
        if (!runtime.reason().equals("WAIT_PROVIDER_OR_ENERGY")) return;
        String reason = adapter.reason();
        if (!reason.equals("PROVIDER_OFFLINE") && !reason.equals("PLAN_STALE_OR_PROVIDER_OFFLINE")) return;
        String culprit = null;
        var pending = runtime.pendingRuns().keySet().iterator();
        long deadline = now + 1_000_000L;
        for (int checked = 0; checked < 64 && pending.hasNext(); checked++) {
            String id = pending.next();
            var recipe = runtime.plan().recipes().get(id);
            if (recipe == null) continue;
            var pattern = adapter.resolve(recipe);
            if (pattern == null || !service.getProviders(pattern).iterator().hasNext()) {
                culprit = "recipe=" + id + " binding=" + recipe.binding() + " failure=" + adapter.bindingFailure() +
                        " detail=" + adapter.bindingDetail() + " provider_revision=" +
                        ((GraphRequestTracker) service).gtlcore$graphProviderGeneration();
                break;
            }
            if (System.nanoTime() - deadline >= 0) return;
        }
        if (culprit == null) return;
        stallReplans++;
        stallSinceNanos = now;
        replanOrigin = "stalled_binding " + culprit;
        GTLCore.LOGGER.warn("[Graph Crafting] job={} stuck dispatch, replan={}/{} origin={}",
                link.getCraftingID(), stallReplans, MAX_STALL_REPLANS, replanOrigin);
        startReplan(service);
    }

    private final class ReplanHost implements ReplanCoordinator.Host<AEKey, ICraftingPlan> {

        private CraftingService service;
        private int watchedKeys;

        @Override
        public String install(ICraftingPlan plan) {
            AeGraphPlan selected = (AeGraphPlan) plan;
            if (!selected.graph().feasible()) return "REPLAN_" + selected.graph().result();
            if (!selected.fitsStorage(host.cpu().getAvailableStorage(), host.unboundedJobStorage())) return "REPLAN_CPU_TOO_SMALL";
            if (!installReplan(selected)) return "REPLAN_RESOURCES_OR_PROVIDER_CHANGED";
            if (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging)
                GTLCore.LOGGER.info("[Graph Crafting] job={} replan=installed committed_recipes={} remaining_recipes={}",
                        link.getCraftingID(), runtime.committedRuns().size(), runtime.pendingRuns().size());
            return null;
        }

        @Override
        public void watch(Set<AEKey> dependencies, Runnable changed) {
<<<<<<< HEAD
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
=======
            watchedKeys = dependencies.size();
            failedBindings = bindingSignatures(service, dependencies);
            if (dependencyWatch != null) dependencyWatch.close();
            dependencyWatch = ((GraphStorageWatch) host.grid().getStorageService())
                    .gtlcore$watchGraphResources(dependencies, changed);
>>>>>>> parent of 9d463ac3 (Merge pull request #357 from autumn-2-net/feat/cgse-next-0.4)
        }

        @Override
        public void failed(String diagnostic, ReplanCoordinator.Failure failure) {
            if (failure.shouldLog()) GTLCore.LOGGER.info(
                    "[Graph Crafting] job={} {}; failures={} retry_after_ticks={} watched_keys={} origin={}; waiting for relevant storage/provider change",
                    link.getCraftingID(), diagnostic, failure.attempts(), failure.delay(), watchedKeys, replanOrigin);
        }
    }

    private void startReplan(CraftingService service) {
        replanning.begin(runtime, checkpoint -> CraftingEngineRouter.replan(replanCatalog, host, service, checkpoint, runtime.plan().preserveSeeds()));
    }

    private boolean installReplan(AeGraphPlan selected) {
        GraphPlan<AEKey> replacement = selected.graph();
        try {
            PlanVerifier.verifyRuntimeInventory(replacement);
        } catch (ArithmeticException e) {
            return false;
        }
        for (String id : replacement.patternTimes().keySet()) if (adapter.resolve(replacement.recipes().get(id)) == null) return false;
        var funding = PlanningInventory.requirements(replacement.initial(), runtime.forecastInventory(), selected.emitted());
        Map<AEKey, Long> needed = funding.needed(), emitted = funding.emitted();
        var storage = host.grid().getStorageService().getInventory();
        for (var entry : needed.entrySet())
            if (storage.extract(entry.getKey(), entry.getValue(), Actionable.SIMULATE, host.source()) < entry.getValue()) return false;
        Map<AEKey, Long> taken = new LinkedHashMap<>();
        boolean committed = false;
        try {
            for (var entry : needed.entrySet()) {
                long actual = storage.extract(entry.getKey(), entry.getValue(), Actionable.MODULATE, host.source());
                if (actual < 0 || actual > entry.getValue()) throw new IllegalStateException("Invalid replan extraction");
                if (actual > 0) taken.put(entry.getKey(), actual);
                if (actual != entry.getValue()) return false;
            }
            committed = runtime.replaceSuffix(replanning.checkpoint().epoch(), replacement, taken, emitted);
            if (committed) {
                tracker = new ElapsedTimeTracker();
                var time = (ElapsedTimeTrackerAccessor) tracker;
                runtime.expected().forEach((key, amount) -> time.invokeAddMaxItems(amount, key.getType()));
                runtime.pendingKeys().forEach(key -> time.invokeAddMaxItems(runtime.pendingOutput(key), key.getType()));
            }
            return committed;
        } finally {
            if (!committed) {
                taken.forEach((key, amount) -> host.orphanInventory().insert(key, amount, Actionable.MODULATE));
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
