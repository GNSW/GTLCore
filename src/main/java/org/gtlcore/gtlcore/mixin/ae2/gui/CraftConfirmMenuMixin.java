package org.gtlcore.gtlcore.mixin.ae2.gui;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.config.AEGraphInventoryLockBehavior;
import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.integration.ae2.common.CraftAmountReturnState;
import org.gtlcore.gtlcore.integration.ae2.common.IConfirmStartMenu;
import org.gtlcore.gtlcore.integration.ae2.common.ILongCraftAmountMenu;
import org.gtlcore.gtlcore.integration.ae2.common.ILongCraftConfirmMenu;
import org.gtlcore.gtlcore.integration.ae2.crafting.ManualCraftingInventoryLock;
import org.gtlcore.gtlcore.integration.ae2.crafting.transfinite.MissingCraftingPlan;
import org.gtlcore.gtlcore.integration.ae2.crafting.transfinite.TransfiniteCraftingCPU;
import org.gtlcore.gtlcore.integration.ae2.graph.AeGraphPlan;
import org.gtlcore.gtlcore.integration.ae2.graph.CraftingEngineRouter;
import org.gtlcore.gtlcore.integration.ae2.graph.GraphPlanMenu;
import org.gtlcore.gtlcore.integration.ae2.graph.GraphPlanSummaryView;
import org.gtlcore.gtlcore.integration.ae2.graph.GraphPlanningFailure;
import org.gtlcore.gtlcore.integration.ae2.graph.GraphPlanningRequest;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;

import appeng.api.config.Actionable;
import appeng.api.config.SortDir;
import appeng.api.config.SortOrder;
import appeng.api.config.TypeFilter;
import appeng.api.config.ViewItems;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.CraftingSubmitErrorCode;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.networking.crafting.ICraftingSubmitResult;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.ISubMenuHost;
import appeng.api.storage.MEStorage;
import appeng.client.gui.me.common.Repo;
import appeng.client.gui.widgets.ISortSource;
import appeng.core.sync.packets.MEInventoryUpdatePacket;
import appeng.crafting.execution.CraftingSubmitResult;
import appeng.helpers.IMenuCraftingPacket;
import appeng.menu.AEBaseMenu;
import appeng.menu.ISubMenu;
import appeng.menu.MenuOpener;
import appeng.menu.guisync.GuiSync;
import appeng.menu.me.common.IClientRepo;
import appeng.menu.me.common.IncrementalUpdateHelper;
import appeng.menu.me.crafting.CraftAmountMenu;
import appeng.menu.me.crafting.CraftConfirmMenu;
import appeng.menu.me.crafting.CraftingPlanSummary;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.cgse.core.EngineInfo;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Future;

@Mixin(CraftConfirmMenu.class)
public abstract class CraftConfirmMenuMixin extends AEBaseMenu implements IConfirmStartMenu, ILongCraftConfirmMenu, GraphPlanMenu {

    @Override
    public AeGraphPlan gtlcore$graphPlan() {
        return result instanceof AeGraphPlan graph ? graph : null;
    }

    @Unique
    @GuiSync(101)
    private String gtlcore$planningFailure = "";

    @Unique
    @GuiSync(104)
    private String gtlcore$planningStatus = "";

    @Unique
    @GuiSync(105)
    private String gtlcore$engineVersion = "";

    @Override
    public String gtlcore$engineVersion() {
        return gtlcore$engineVersion;
    }

    @Override
    public String gtlcore$planningStatus() {
        return gtlcore$planningStatus;
    }

    @Unique
    @GuiSync(103)
    private String gtlcore$providerWarning = "";
    @Unique
    private AeGraphPlan gtlcore$checkedProvidersPlan;
    @Unique
    private org.gtlcore.gtlcore.integration.ae2.graph.GraphProviderRequirements gtlcore$providerCheck;
    @Unique
    private int gtlcore$providerCheckCooldown;

    @Override
    public String gtlcore$providerWarning() {
        return gtlcore$providerWarning;
    }

    @Unique
    private void gtlcore$checkProviders() {
        if (!(result instanceof AeGraphPlan graph) || getGrid() == null) {
            gtlcore$providerWarning = "";
            gtlcore$checkedProvidersPlan = null;
            gtlcore$providerCheck = null;
            return;
        }
        if (graph != gtlcore$checkedProvidersPlan) {
            gtlcore$checkedProvidersPlan = graph;
            gtlcore$providerCheck = null;
            gtlcore$providerCheckCooldown = 0;
            gtlcore$providerWarning = Component.Serializer.toJson(Component.translatable("gtlcore.ae.graph.checking_providers"));
        }
        if (gtlcore$providerCheck == null) {
            if (gtlcore$providerCheckCooldown-- > 0) return;
            gtlcore$providerCheck = new org.gtlcore.gtlcore.integration.ae2.graph.GraphProviderRequirements(graph);
        }
        if (gtlcore$providerCheck.advance((appeng.me.service.CraftingService) getGrid().getCraftingService())) {
            gtlcore$providerWarning = gtlcore$providerCheck.message();
            gtlcore$providerCheck = null;
            gtlcore$providerCheckCooldown = 20;
        }
    }

    @Override
    public String gtlcore$planningFailure() {
        return gtlcore$planningFailure;
    }

    @Inject(method = "clearError", at = @At("HEAD"), remap = false)
    private void gtlcore$clearPlanningFailure(CallbackInfo ci) {
        gtlcore$planningFailure = "";
    }

    @Override
    public void gtlcore$retryPlanning() {
        if (isClientSide()) {
            clearError();
            sendClientAction("gtlcore_retry_graph_planning");
            return;
        }
        // A stale or duplicated retry cannot cancel a new calculation or submit
        // the absent plan. Retain the original long amount and missing strategy.
        if (gtlcore$planningFailure.isEmpty() || job != null || result != null) return;
        clearError();
        if (whatToCraft == null || !gtlcore$planLongAmountJob(whatToCraft,
                CraftAmountReturnState.displayAmount(gtlcore$longAmount, amount), gtlcore$calculationStrategy))
            gtlcore$returnToPreviousMenu();
    }

    protected CraftConfirmMenuMixin(MenuType<?> menuType, int id, Inventory playerInventory, Object host) {
        super(menuType, id, playerInventory, host);
    }

    @Shadow(remap = false)
    protected abstract IGrid getGrid();

    @Shadow(remap = false)
    private Future<ICraftingPlan> job;

    // A worker may fail after broadcast HEAD while AE is updating the CPU list.
    // Interpret the same completion that AE is about to consume. A recognized
    // planning failure keeps the menu open for an explicit retry.
    @ModifyExpressionValue(method = "broadcastChanges",
                           at = @At(value = "INVOKE", target = "Ljava/util/concurrent/Future;isDone()Z", remap = false))
    private boolean gtlcore$settledCalculation(boolean done) {
        if (!done || !(job instanceof GraphPlanningRequest request) ||
                !request.isCompletedExceptionally() || request.isCancelled())
            return done;
        // Unexpected errors still use AE's native failure path.
        gtlcore$releaseInventoryReservation();
        try {
            request.join();
        } catch (java.util.concurrent.CompletionException error) {
            String key = GraphPlanningFailure.messageKey(error);
            if (key != null) {
                gtlcore$planningFailure = key;
                gtlcore$planningStatus = "";
                job = null;
                result = null;
                plan = null;
                return false;
            }
        }
        return true;
    }

    @Inject(method = "broadcastChanges", at = @At("HEAD"))
    private void gtlcore$planningProgress(CallbackInfo ci) {
        if (!isClientSide()) gtlcore$checkProviders();
        if (!isClientSide()) gtlcore$validateInventoryReservation();
        if (isClientSide()) return;
        // Sync the loaded server engine even for a plan that finished before
        // the first menu tick. Keep the version visible after planning ends.
        gtlcore$engineVersion = job instanceof GraphPlanningRequest || result instanceof AeGraphPlan ? EngineInfo.version() : "";
        if (!(job instanceof GraphPlanningRequest request) || request.isDone()) {
            gtlcore$planningStatus = "";
            return;
        }
        var display = ConfigHolder.INSTANCE.interaction;
        if (request.noticeDue(0, display.ae2CgseNextProgressMs)) {
            long delay = display.ae2CgseNextRateDelayMs * 1_000_000L;
            var sample = request.sampleProgress(request.budget().elapsedNanos() >= delay);
            var phase = sample.phase().name().toLowerCase(java.util.Locale.ROOT);
            var status = Component.translatable("gtlcore.ae.graph.planning_rate",
                    sample.fallback() ? "ACYCLIC " : "", Component.translatable("gtlcore.ae.graph.phase." + phase),
                    sample.elapsedSeconds(), sample.compilationRate(), sample.searchRate(),
                    sample.usedMiB(), sample.limitMiB());
            gtlcore$planningStatus = Component.Serializer.toJson(status);
        }
    }

    @Shadow(remap = false)
    private ICraftingPlan result;

    @Shadow(remap = false)
    private ICraftingCPU selectedCpu;

    @Shadow(remap = false)
    private AEKey whatToCraft;

    @Shadow(remap = false)
    private int amount;

    @Shadow(remap = false)
    private CraftingPlanSummary plan;

    @Shadow(remap = false)
    @Final
    private ISubMenuHost host;

    @Shadow(remap = false)
    private List<IMenuCraftingPacket.AutoCraftEntry> autoCraftingQueue;

    @Shadow(remap = false)
    public abstract void clearError();

    @Unique
    private IClientRepo gtlcore$repo;

    @Unique
    private int gtlcore$storedSyncCooldown = 0;

    @Unique
    private @Nullable KeyCounter gtlcore$lastSentStored = null;

    @Unique
    private @Nullable CraftingPlanSummary gtlcore$storedPlan;

    @Unique
    private final IncrementalUpdateHelper gtlcore$updateHelper = new IncrementalUpdateHelper();

    @Unique
    private int gtlcore$liveVersion = 0;

    @Unique
    private int gtlcore$liveStoredVersion = -1;

    @Unique
    private @Nullable KeyCounter gtlcore$liveStoredCache;

    @Unique
    private int gtlcore$missingVersion = -1;

    @Unique
    private @Nullable CraftingPlanSummary gtlcore$missingPlan;

    @Unique
    private List<AEKey> gtlcore$missingCache = List.of();

    @Unique
    private long gtlcore$longAmount = CraftAmountReturnState.NO_LONG_AMOUNT;

    @Unique
    private @Nullable ManualCraftingInventoryLock.Reservation gtlcore$inventoryReservation;

    @Unique
    private @Nullable ICraftingPlan gtlcore$reservedPlan;

    @Unique
    private @Nullable IGrid gtlcore$reservedGrid;

    @Unique
    private @Nullable MEStorage gtlcore$reservedStorage;

    @Unique
    private @Nullable IActionSource gtlcore$reservationSource;

    @Unique
    private @Nullable ICraftingPlan gtlcore$reservationAttemptedPlan;

    @Unique
    private boolean gtlcore$reservationComplete;

    @Unique
    // Owns both the initial calculation and a later confirmed refresh.
    private @Nullable Future<ICraftingPlan> gtlcore$reservationRefreshJob;

    @Unique
    private boolean gtlcore$closed;

    @Unique
    private static final int GTLCORE$MAX_SUBMIT_REFRESHES = 2;

    @Unique
    @GuiSync(102)
    private boolean gtlcore$submitting;

    @Unique
    private boolean gtlcore$resumingSubmit;

    @Unique
    private @Nullable java.util.UUID gtlcore$claimedSubmit;

    @Unique
    private @Nullable ICraftingPlan gtlcore$providerSubmitPlan;

    @Unique
    private boolean gtlcore$refreshAfterSubmit;

    @Unique
    private int gtlcore$submitRefreshes;

    @Unique
    private CalculationStrategy gtlcore$calculationStrategy = CalculationStrategy.REPORT_MISSING_ITEMS;

    @Unique
    @GuiSync(IConfirmStartMenu.GUI_SYNC_MISSING_CRAFT_AVAILABLE)
    private boolean gtlcore$missingCraftAvailable;

    @Inject(method = "<init>", at = @At("RETURN"), remap = false)
    private void onConstructed(int id, Inventory ip, ISubMenuHost host, CallbackInfo ci) {
        registerClientAction("gtlcore_retry_graph_planning", this::gtlcore$retryPlanning);
        gtlcore$resetLiveStored();
    }

    @Unique
    private void gtlcore$resetLiveStored() {
        var repo = new Repo(() -> 0, new ISortSource() {

            @Override
            public SortOrder getSortBy() {
                return SortOrder.AMOUNT;
            }

            @Override
            public SortDir getSortDir() {
                return SortDir.ASCENDING;
            }

            @Override
            public ViewItems getSortDisplay() {
                return ViewItems.ALL;
            }

            @Override
            public TypeFilter getTypeFilter() {
                return TypeFilter.ALL;
            }
        });
        // repo 每次收到更新回调此监听器，客户端缓存按版本号惰性失效
        repo.setUpdateViewListener(() -> gtlcore$liveVersion++);
        this.gtlcore$repo = repo;
        gtlcore$liveVersion = 0;
        gtlcore$liveStoredVersion = gtlcore$missingVersion = -1;
        gtlcore$liveStoredCache = null;
        gtlcore$missingPlan = null;
        gtlcore$missingCache = List.of();
    }

    @Inject(method = "setPlan", at = @At("HEAD"), remap = false)
    private void gtlcore$replaceLiveSnapshot(CraftingPlanSummary incoming, CallbackInfo ci) {
        // A repeated summary during graph-page recovery keeps the same inventory
        // stream. A new plan receives a full snapshot with a fresh serial mapping.
        if (this.plan == incoming) return;
        if (this.plan instanceof GraphPlanSummaryView previous &&
                incoming instanceof GraphPlanSummaryView next &&
                previous.gtlcore$graphPlanId() != null && previous.gtlcore$graphPlanId().equals(next.gtlcore$graphPlanId()))
            return;
        gtlcore$resetLiveStored();
    }

    @Override
    public IClientRepo gtlcore$getClientRepo() {
        return gtlcore$repo;
    }

    @Override
    public @Nullable KeyCounter gtlcore$getLiveStored() {
        // Graph quantities and missing-item bookmarks belong to the captured
        // plan. Production elsewhere must not change this preview while browsing.
        // Submission still checks the real inventory before taking any material.
        if (this.plan instanceof GraphPlanSummaryView view && view.gtlcore$graphPlanId() != null) return null;
        // 首个同步包到达前 repo 是空的，不能拿来判定"库存已被消耗"
        if (gtlcore$liveVersion == 0) {
            return null;
        }
        if (gtlcore$liveStoredCache == null || gtlcore$liveStoredVersion != gtlcore$liveVersion) {
            var live = new KeyCounter();
            for (var entry : gtlcore$repo.getAllEntries()) {
                if (entry.getWhat() != null && entry.getStoredAmount() > 0) {
                    live.add(entry.getWhat(), entry.getStoredAmount());
                }
            }
            gtlcore$liveStoredCache = live;
            gtlcore$liveStoredVersion = gtlcore$liveVersion;
        }
        return gtlcore$liveStoredCache;
    }

    @Override
    public List<AEKey> gtlcore$getMissingNow() {
        var currentPlan = this.plan;
        if (currentPlan == null) {
            return List.of();
        }
        if (currentPlan != gtlcore$missingPlan || gtlcore$missingVersion != gtlcore$liveVersion) {
            // 计划里的缺失量是算料时的快照，用实时库存复核被其他产线消耗的部分
            var live = gtlcore$getLiveStored();
            var missing = new ArrayList<AEKey>();
            for (var entry : currentPlan.getEntries()) {
                if (entry.getMissingAmount() > 0 ||
                        (live != null && entry.getStoredAmount() > live.get(entry.getWhat()))) {
                    var exactKeys = ((org.gtlcore.gtlcore.integration.ae2.crafting.ICraftingPlanSummaryEntry) entry).gtlcore$getMissingKeys();
                    if (exactKeys.isEmpty()) missing.add(entry.getWhat());
                    else missing.addAll(exactKeys);
                }
            }
            gtlcore$missingCache = missing;
            gtlcore$missingPlan = currentPlan;
            gtlcore$missingVersion = gtlcore$liveVersion;
        }
        return gtlcore$missingCache;
    }

    @Override
    public boolean gtlcore$isMissingCraftAvailable() {
        return this.gtlcore$missingCraftAvailable;
    }

    @Override
    public boolean gtlcore$isSubmitting() {
        return gtlcore$submitting;
    }

    @Override
    public boolean gtlcore$planLongAmountJob(AEKey whatToCraft, long amount, CalculationStrategy strategy) {
        return gtlcore$planLongAmountJob(whatToCraft, amount, strategy, false);
    }

    @Unique
    private boolean gtlcore$planLongAmountJob(AEKey whatToCraft, long amount, CalculationStrategy strategy,
                                              boolean submissionRefresh) {
        if (gtlcore$closed) return false;
        gtlcore$validateInventoryReservation();
        var previous = submissionRefresh && this.result instanceof AeGraphPlan graph ? graph : null;
        boolean keepReservation = previous != null && gtlcore$inventoryReservation != null &&
                ConfigHolder.INSTANCE.ae.ae2GraphInventoryLockBehavior == AEGraphInventoryLockBehavior.ORIGINAL;
        if (!keepReservation) this.gtlcore$releaseInventoryReservation();
        this.gtlcore$reservationRefreshJob = null;
        this.gtlcore$submitting = false;
        this.gtlcore$providerSubmitPlan = null;
        this.gtlcore$refreshAfterSubmit = false;
        this.gtlcore$calculationStrategy = strategy;
        if (this.job != null) {
            this.job.cancel(true);
        }
        this.result = null;
        this.plan = null;
        this.clearError();
        this.whatToCraft = whatToCraft;
        this.amount = CraftAmountReturnState.legacyAmount(amount);
        this.gtlcore$longAmount = CraftAmountReturnState.rememberedAmount(amount);

        var grid = this.getGrid();
        if (grid == null) {
            this.gtlcore$releaseInventoryReservation();
            return false;
        }

        var source = getActionSource();
        if (gtlcore$inventoryReservation == null && CraftingEngineRouter.useGraph() &&
                ConfigHolder.INSTANCE.ae.ae2GraphInventoryLockBehavior == AEGraphInventoryLockBehavior.ORIGINAL) {
            // The request owns its dependency stock from the snapshot read,
            // before asynchronous planning can race other network consumers.
            gtlcore$reservedGrid = grid;
            gtlcore$reservedStorage = grid.getStorageService().getInventory();
            gtlcore$reservationSource = source;
            gtlcore$inventoryReservation = ManualCraftingInventoryLock.reserveAvailable(
                    gtlcore$reservedStorage, new KeyCounter(), source);
        }
        var availability = gtlcore$inventoryReservation == null ? null : gtlcore$inventoryReservation.availabilityContext();
        var player = this.getPlayer();
        try {
            if (submissionRefresh && ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging) GTLCore.LOGGER.info(
                    "[Graph Crafting] submission refresh plan={} attempt={} reservation={} complete={}",
                    previous == null ? null : previous.id(), gtlcore$submitRefreshes,
                    keepReservation ? "retained" : "none", keepReservation && gtlcore$reservationComplete);
            this.job = grid.getCraftingService().beginCraftingCalculation(
                    player.level(), submissionRefresh ? CraftingEngineRouter.submissionRefresh(source, previous, availability) :
                            availability != null ? CraftingEngineRouter.reservedCalculation(source, availability) : this::getActionSource,
                    whatToCraft, amount, strategy);
            if (gtlcore$inventoryReservation != null) this.gtlcore$reservationRefreshJob = this.job;
        } catch (RuntimeException | Error failure) {
            this.gtlcore$releaseInventoryReservation();
            throw failure;
        }
        return true;
    }

    @Inject(method = "broadcastChanges", at = @At("RETURN"))
    private void onBroadcastChanges(CallbackInfo ci) {
        if (this.isClientSide()) return;
        gtlcore$validateInventoryReservation();
        if (gtlcore$closed || this.plan == null) return;
        if (this.result instanceof AeGraphPlan graph) {
            // Dynamic inventory remains the default. Preview reservations are
            // opt-in and must never cause an unbounded replan/reacquire loop.
            if (ConfigHolder.INSTANCE.ae.ae2GraphInventoryLockBehavior == AEGraphInventoryLockBehavior.ORIGINAL && !graph.simulation() &&
                    graph != gtlcore$reservedPlan && graph != gtlcore$reservationAttemptedPlan) {
                boolean reserved = gtlcore$tryReserveInventory(graph);
                gtlcore$reservationAttemptedPlan = graph;
                if (!reserved) getPlayer().displayClientMessage(
                        Component.translatable("gtlcore.ae.graph.preview_reservation_failed"), true);
            }
            return;
        }
        if (!ConfigHolder.INSTANCE.ae.enableAe2ManualCraftingInventoryLock) {
            this.gtlcore$releaseInventoryReservation();
        } else if (this.result != null && this.result != this.gtlcore$reservedPlan &&
                !this.gtlcore$tryReserveInventory(this.result)) {
                    this.gtlcore$restartCalculationAfterReservationConflict();
                    return;
                }
        if (this.plan != gtlcore$storedPlan) {
            gtlcore$storedPlan = this.plan;
            gtlcore$lastSentStored = null;
            gtlcore$updateHelper.reset();
        }
        // 计划算完后库存仍可能被其他产线消耗，持续同步实时库存供客户端复核缺失
        if (gtlcore$lastSentStored != null && --gtlcore$storedSyncCooldown > 0) return;
        gtlcore$storedSyncCooldown = 10;
        KeyCounter current = gtlcore$getRelevantStoredAmounts();

        if (gtlcore$lastSentStored == null) {
            var builder = MEInventoryUpdatePacket.builder(containerId, true);
            builder.addFull(gtlcore$updateHelper, current, Set.of(), new KeyCounter());
            builder.buildAndSend(this::sendPacketToClient);
            gtlcore$updateHelper.commitChanges();
            gtlcore$lastSentStored = current;
            return;
        }

        // 增量同步：只发送数量变化的键（current 只含 >0 的量，归零的键走第二个循环）
        for (var entry : current) {
            if (gtlcore$lastSentStored.get(entry.getKey()) != entry.getLongValue()) {
                gtlcore$updateHelper.addChange(entry.getKey());
            }
        }
        for (var entry : gtlcore$lastSentStored) {
            if (current.get(entry.getKey()) == 0) {
                gtlcore$updateHelper.addChange(entry.getKey());
            }
        }
        if (!gtlcore$updateHelper.hasChanges()) return;

        var builder = MEInventoryUpdatePacket.builder(containerId, false);
        builder.addChanges(gtlcore$updateHelper, current, Set.of(), new KeyCounter());
        builder.buildAndSend(this::sendPacketToClient);
        gtlcore$updateHelper.commitChanges();
        gtlcore$lastSentStored = current;
    }

    @Inject(method = "broadcastChanges",
            at = @At(value = "INVOKE", target = "Lappeng/menu/AEBaseMenu;broadcastChanges()V"))
    private void gtlcore$syncMissingCraftAvailability(CallbackInfo ci) {
        this.gtlcore$missingCraftAvailable = ConfigHolder.INSTANCE.ae.enableAe2MissingCrafting &&
                gtlcore$findMissingCraftCpu(null) != null;
    }

    @Unique
    private KeyCounter gtlcore$getRelevantStoredAmounts() {
        KeyCounter relevantStored = new KeyCounter();
        var grid = getGrid();
        if (grid == null) {
            return relevantStored;
        }

        var cachedInventory = grid.getStorageService().getCachedInventory();
        for (var entry : this.plan.getEntries()) {
            long stored = cachedInventory.get(entry.getWhat());
            if (stored > 0) {
                relevantStored.add(entry.getWhat(), stored);
            }
        }
        return relevantStored;
    }

    @Inject(method = "planJob", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtlcore$prepareForPlan(AEKey whatToCraft, int amount, CalculationStrategy strategy,
                                        CallbackInfoReturnable<Boolean> cir) {
        if (!isClientSide() && CraftingEngineRouter.useGraph() &&
                ConfigHolder.INSTANCE.ae.ae2GraphInventoryLockBehavior == AEGraphInventoryLockBehavior.ORIGINAL) {
            cir.setReturnValue(gtlcore$planLongAmountJob(whatToCraft, amount, strategy));
            return;
        }
        this.gtlcore$releaseInventoryReservation();
        this.gtlcore$submitting = false;
        this.gtlcore$providerSubmitPlan = null;
        this.gtlcore$refreshAfterSubmit = false;
        this.plan = null;
        this.gtlcore$calculationStrategy = strategy;
    }

    @Inject(method = "startJob", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtlcore$guardPendingSubmission(CallbackInfo ci) {
        // Duplicate clicks belong to the pending confirmation, including a
        // provider check. They must not reset its inventory refresh allowance.
        if (gtlcore$closed || gtlcore$submitting ||
                result instanceof AeGraphPlan graph && graph.id().equals(gtlcore$claimedSubmit)) {
            ci.cancel();
            return;
        }
        if (!isClientSide()) {
            gtlcore$checkProviders();
            // AE calls startJob before clearing the completed future on auto-start.
            // If we defer it here, let the next broadcast publish the summary and
            // consume that future. Only the saved confirmation may resume.
            if (job != null && result instanceof AeGraphPlan && job.isDone() &&
                    (gtlcore$providerCheck != null || !gtlcore$providerWarning.isEmpty()))
                ((CraftConfirmMenu) (Object) this).setAutoStart(false);
        }
        if (gtlcore$providerCheck != null) {
            // Remember a real click that arrived during a periodic check too.
            // Completion will resume this same confirmation exactly once.
            if (!isClientSide()) {
                gtlcore$submitting = true;
                gtlcore$providerSubmitPlan = result;
                if (!gtlcore$resumingSubmit) gtlcore$submitRefreshes = 0;
            }
            ci.cancel();
            return;
        }
        if (!gtlcore$providerWarning.isEmpty()) {
            ci.cancel();
            return;
        }
        if (!isClientSide() && !gtlcore$resumingSubmit) gtlcore$submitRefreshes = 0;
    }

    @Redirect(
              method = "startJob",
              at = @At(
                       value = "INVOKE",
                       target = "Lappeng/api/networking/crafting/ICraftingService;submitJob(Lappeng/api/networking/crafting/ICraftingPlan;Lappeng/api/networking/crafting/ICraftingRequester;Lappeng/api/networking/crafting/ICraftingCPU;ZLappeng/api/networking/security/IActionSource;)Lappeng/api/networking/crafting/ICraftingSubmitResult;"),
              remap = false)
    private ICraftingSubmitResult gtlcore$submitWithReservedInventory(
                                                                      ICraftingService craftingService,
                                                                      ICraftingPlan plan,
                                                                      ICraftingRequester requester,
                                                                      ICraftingCPU target,
                                                                      boolean prioritizePower,
                                                                      IActionSource source) {
        if (!(plan instanceof AeGraphPlan graph))
            return gtlcore$submitPlan(craftingService, plan, requester, target, prioritizePower, source);
        // The CPU protects itself, but a storage callback can reenter a menu
        // with auto-assignment and select a second CPU for the same click.
        if (graph.id().equals(gtlcore$claimedSubmit)) return CraftingSubmitResult.INCOMPLETE_PLAN;
        gtlcore$claimedSubmit = graph.id();
        boolean accepted = false;
        try {
            var response = gtlcore$submitPlan(craftingService, plan, requester, target, prioritizePower, source);
            accepted = response.successful();
            return response;
        } finally {
            if (!accepted) gtlcore$claimedSubmit = null;
        }
    }

    @Unique
    private ICraftingSubmitResult gtlcore$submitPlan(ICraftingService craftingService, ICraftingPlan plan,
                                                     ICraftingRequester requester, ICraftingCPU target,
                                                     boolean prioritizePower, IActionSource source) {
        TransfiniteCraftingCPU missingCraftCpu = ConfigHolder.INSTANCE.ae.enableAe2MissingCrafting && plan.simulation() ?
                gtlcore$findMissingCraftCpu(plan) : null;
        ICraftingCPU submittedTarget = missingCraftCpu == null ? target : missingCraftCpu;
        ICraftingPlan submittedPlan = missingCraftCpu != null ?
                new MissingCraftingPlan(plan) : plan;
        gtlcore$validateInventoryReservation();
        boolean keepPreviewReservation = plan instanceof AeGraphPlan && !plan.simulation() &&
                ConfigHolder.INSTANCE.ae.ae2GraphInventoryLockBehavior == AEGraphInventoryLockBehavior.ORIGINAL;
        // Reuse the preview's ownership through submission. Releasing it and
        // reacquiring would expose the ingredients to competing extractions.
        // The old optional submission-only lock retains its original lifetime.
        if (plan instanceof AeGraphPlan && !plan.simulation() &&
                (keepPreviewReservation || ConfigHolder.INSTANCE.ae.enableAe2ManualCraftingInventoryLock))
            gtlcore$tryReserveInventory(plan);
        var reservation = plan == this.gtlcore$reservedPlan ? this.gtlcore$inventoryReservation : null;
        ICraftingSubmitResult submitResult;
        boolean returned = false;
        try {
            // A partial claim protects what remains during a bounded refresh;
            // it is not permission to start taking an unfunded plan's stock.
            submitResult = keepPreviewReservation && reservation != null && !gtlcore$reservationComplete ?
                    reservation.availabilityContext().callWithOwner(() -> gtlcore$checkReservedIngredients(plan, source)) : null;
            if (submitResult == null) submitResult = reservation == null ?
                    craftingService.submitJob(submittedPlan, requester, submittedTarget, prioritizePower, source) :
                    reservation.submit(() -> craftingService.submitJob(
                            submittedPlan, requester, submittedTarget, prioritizePower, source));
            returned = true;
        } finally {
            if (plan instanceof AeGraphPlan && (!keepPreviewReservation || !returned)) gtlcore$releaseInventoryReservation();
        }
        gtlcore$refreshAfterSubmit = plan instanceof AeGraphPlan && !plan.simulation() &&
                !submitResult.successful() && submitResult.errorCode() == CraftingSubmitErrorCode.MISSING_INGREDIENT &&
                gtlcore$submitRefreshes < GTLCORE$MAX_SUBMIT_REFRESHES;
        if (submitResult.successful()) {
            this.gtlcore$releaseInventoryReservation();
        } else if (plan instanceof AeGraphPlan graph) {
            if (submitResult.errorCode() == CraftingSubmitErrorCode.MISSING_INGREDIENT ||
                    submitResult.errorCode() == CraftingSubmitErrorCode.INCOMPLETE_PLAN) {
                if (!keepPreviewReservation || !gtlcore$refreshAfterSubmit) gtlcore$releaseInventoryReservation();
                // The rejected preview must not immediately reacquire on the
                // next broadcast. A new plan or explicit submit can try again.
                gtlcore$reservationAttemptedPlan = plan;
            }
            if (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging) GTLCore.LOGGER.warn(
                    "[Graph Crafting] confirmation rejected plan={} result={} simulation={} cpu={} error={} detail={}",
                    graph.id(), graph.graph().result(), submittedPlan.simulation(),
                    submittedTarget == null ? "auto" : submittedTarget.getClass().getName(), submitResult.errorCode(), submitResult.errorDetail());
        }
        return submitResult;
    }

    @Unique
    private @Nullable ICraftingSubmitResult gtlcore$checkReservedIngredients(ICraftingPlan craftingPlan, IActionSource source) {
        var storage = gtlcore$reservedStorage;
        if (storage == null) return CraftingSubmitResult.INCOMPLETE_PLAN;
        for (var entry : craftingPlan.usedItems()) {
            long available = storage.extract(entry.getKey(), entry.getLongValue(), Actionable.SIMULATE, source);
            if (available < entry.getLongValue()) return CraftingSubmitResult.missingIngredient(
                    new GenericStack(entry.getKey(), entry.getLongValue() - Math.max(0, available)));
        }
        return null;
    }

    @Inject(method = "startJob", at = @At("RETURN"), remap = false)
    private void gtlcore$refreshForConfirmedSubmission(CallbackInfo ci) {
        if (isClientSide() || !gtlcore$refreshAfterSubmit) return;
        gtlcore$refreshAfterSubmit = false;
        gtlcore$submitRefreshes++;
        // Keep the exact output the player confirmed, including CRAFT_LESS
        // previews. A refresh may not silently shrink it or submit missing work.
        var output = result.finalOutput();
        if (gtlcore$planLongAmountJob(output.what(), output.amount(), CalculationStrategy.REPORT_MISSING_ITEMS, true)) {
            gtlcore$submitting = true;
        } else gtlcore$returnToPreviousMenu();
    }

    @Inject(method = "broadcastChanges", at = @At("RETURN"))
    private void gtlcore$resumeConfirmedSubmission(CallbackInfo ci) {
        if (isClientSide() || gtlcore$closed || !gtlcore$submitting || job != null) return;
        // Native broadcastChanges has consumed the future and published its
        // summary. A newly incomplete plan needs explicit confirmation. Retain
        // a manual missing-craft click only for the exact plan that was clicked.
        if (result == null || result.simulation() && result != gtlcore$providerSubmitPlan) {
            gtlcore$submitting = false;
            gtlcore$providerSubmitPlan = null;
            return;
        }
        // The HEAD callback still saw the previous result. Start the new plan's
        // check here, and retain the confirmed submit while it spans tick slices.
        // Otherwise startJob's guard cancels the only automatic submit attempt.
        if (result != gtlcore$checkedProvidersPlan) gtlcore$checkProviders();
        if (gtlcore$providerCheck != null) return;
        if (!gtlcore$providerWarning.isEmpty()) {
            gtlcore$submitting = false;
            gtlcore$providerSubmitPlan = null;
            return;
        }
        gtlcore$submitting = false;
        gtlcore$providerSubmitPlan = null;
        gtlcore$resumingSubmit = true;
        try {
            ((CraftConfirmMenu) (Object) this).startJob();
        } finally {
            gtlcore$resumingSubmit = false;
        }
    }

    @Redirect(
              method = "startJob",
              at = @At(
                       value = "INVOKE",
                       target = "Lappeng/api/networking/crafting/ICraftingPlan;simulation()Z"),
              remap = false)
    private boolean gtlcore$allowMissingCraftOnTransfiniteCpu(ICraftingPlan plan) {
        return plan.simulation() && (!ConfigHolder.INSTANCE.ae.enableAe2MissingCrafting ||
                gtlcore$findMissingCraftCpu(plan) == null);
    }

    @Unique
    private @Nullable TransfiniteCraftingCPU gtlcore$findMissingCraftCpu(@Nullable ICraftingPlan plan) {
        if (this.selectedCpu instanceof TransfiniteCraftingCPU selected) {
            return gtlcore$isUsableMissingCraftCpu(selected, plan, false) ? selected : null;
        }
        if (this.selectedCpu != null) {
            return null;
        }

        var grid = getGrid();
        if (grid == null) {
            return null;
        }
        for (ICraftingCPU cpu : grid.getCraftingService().getCpus()) {
            if (cpu instanceof TransfiniteCraftingCPU candidate &&
                    gtlcore$isUsableMissingCraftCpu(candidate, plan, true)) {
                return candidate;
            }
        }
        return null;
    }

    @Unique
    private boolean gtlcore$isUsableMissingCraftCpu(TransfiniteCraftingCPU cpu, @Nullable ICraftingPlan plan,
                                                    boolean automaticSelection) {
        return cpu.isCapacityView() && cpu.isActive() &&
                (plan == null || cpu.getAvailableStorage() >= plan.bytes()) &&
                (!automaticSelection || cpu.getHost().canBeAutoSelectedFor(this.getActionSource()));
    }

    @Inject(method = "removed", at = @At("HEAD"))
    private void gtlcore$releaseInventoryOnClose(net.minecraft.world.entity.player.Player player, CallbackInfo ci) {
        gtlcore$closed = true;
        gtlcore$submitting = false;
        gtlcore$providerSubmitPlan = null;
        gtlcore$refreshAfterSubmit = false;
        this.gtlcore$releaseInventoryReservation();
    }

    @Unique
    private boolean gtlcore$tryReserveInventory(ICraftingPlan craftingPlan) {
        var grid = this.getGrid();
        var source = this.getActionSource();
        boolean sameOwner = gtlcore$inventoryReservation != null &&
                grid == gtlcore$reservedGrid && source == gtlcore$reservationSource &&
                grid != null && grid.getStorageService().getInventory() == gtlcore$reservedStorage;
        if (sameOwner && craftingPlan == gtlcore$reservedPlan && gtlcore$reservationComplete) return true;
        boolean originalGraph = craftingPlan instanceof AeGraphPlan && !craftingPlan.simulation() &&
                ConfigHolder.INSTANCE.ae.ae2GraphInventoryLockBehavior == AEGraphInventoryLockBehavior.ORIGINAL;
        if (sameOwner && originalGraph) {
            // Keep the owner's old claim if replacement cannot yet be funded.
            // A refresh can then use these ingredients without racing other jobs.
            gtlcore$reservationComplete = gtlcore$inventoryReservation.tryReplace(craftingPlan.usedItems(), source);
            gtlcore$reservedPlan = craftingPlan;
            gtlcore$reservationRefreshJob = null;
            if (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging) GTLCore.LOGGER.info(
                    "[Graph Crafting] preview reservation replacement plan={} complete={} refreshes={}",
                    ((AeGraphPlan) craftingPlan).id(), gtlcore$reservationComplete, gtlcore$submitRefreshes);
            return gtlcore$reservationComplete;
        }
        this.gtlcore$releaseInventoryReservation();
        if (grid == null) {
            return false;
        }

        var requested = craftingPlan.usedItems();
        var reservation = originalGraph ? ManualCraftingInventoryLock.reserveAvailable(
                grid.getStorageService().getInventory(), requested, source) :
                ManualCraftingInventoryLock.tryAcquire(
                        grid.getStorageService().getInventory(), requested, source);
        gtlcore$reservationComplete = reservation != null && reservation.covers(requested);
        if (reservation == null) {
            return false;
        }
        this.gtlcore$inventoryReservation = reservation;
        this.gtlcore$reservedPlan = craftingPlan;
        this.gtlcore$reservedGrid = grid;
        this.gtlcore$reservedStorage = grid.getStorageService().getInventory();
        this.gtlcore$reservationSource = source;
        if (originalGraph && !gtlcore$reservationComplete && ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging)
            GTLCore.LOGGER.info("[Graph Crafting] preview reservation partial plan={} keys={} refreshes={}",
                    ((AeGraphPlan) craftingPlan).id(), requested.size(), gtlcore$submitRefreshes);
        return gtlcore$reservationComplete;
    }

    @Unique
    private void gtlcore$validateInventoryReservation() {
        if (gtlcore$inventoryReservation == null) return;
        var grid = getGrid();
        boolean enabled = gtlcore$reservedPlan instanceof AeGraphPlan || gtlcore$reservationRefreshJob != null ?
                ConfigHolder.INSTANCE.ae.ae2GraphInventoryLockBehavior == AEGraphInventoryLockBehavior.ORIGINAL :
                ConfigHolder.INSTANCE.ae.enableAe2ManualCraftingInventoryLock;
        boolean refreshing = gtlcore$reservationRefreshJob != null && !gtlcore$reservationRefreshJob.isCancelled() &&
                (job == gtlcore$reservationRefreshJob && result == null ||
                        // During auto-start AE publishes result one broadcast before it clears job.
                        (job == null || job == gtlcore$reservationRefreshJob) && gtlcore$reservationRefreshJob.isDone() &&
                                result instanceof AeGraphPlan && !result.simulation());
        if (gtlcore$closed || !enabled || (!refreshing && (result != gtlcore$reservedPlan || plan == null)) ||
                grid == null || grid != gtlcore$reservedGrid || getActionSource() != gtlcore$reservationSource ||
                grid.getStorageService().getInventory() != gtlcore$reservedStorage)
            gtlcore$releaseInventoryReservation();
    }

    @Unique
    private void gtlcore$restartCalculationAfterReservationConflict() {
        this.result = null;
        this.plan = null;
        this.gtlcore$lastSentStored = null;
        if (this.whatToCraft == null || !this.gtlcore$planLongAmountJob(
                this.whatToCraft,
                CraftAmountReturnState.displayAmount(this.gtlcore$longAmount, this.amount),
                this.gtlcore$calculationStrategy)) {
            this.gtlcore$returnToPreviousMenu();
        }
    }

    @Unique
    private void gtlcore$releaseInventoryReservation() {
        if (this.gtlcore$inventoryReservation != null) {
            this.gtlcore$inventoryReservation.close();
            this.gtlcore$inventoryReservation = null;
        }
        this.gtlcore$reservedPlan = null;
        this.gtlcore$reservedGrid = null;
        this.gtlcore$reservedStorage = null;
        this.gtlcore$reservationSource = null;
        this.gtlcore$reservationAttemptedPlan = null;
        this.gtlcore$reservationComplete = false;
        this.gtlcore$reservationRefreshJob = null;
    }

    @Inject(method = "goBack", at = @At("HEAD"), cancellable = true, remap = false)
    private void goBackWithLongAmount(CallbackInfo ci) {
        if (this.isClientSide()) return;

        ci.cancel();
        this.clearError();
        this.gtlcore$releaseInventoryReservation();
        this.gtlcore$returnToPreviousMenu();
    }

    @Inject(method = "replan", at = @At("HEAD"), cancellable = true, remap = false)
    private void replanWithLongAmount(CallbackInfo ci) {
        if (this.isClientSide()) return;

        ci.cancel();
        this.clearError();
        if (this.whatToCraft == null || !this.gtlcore$planLongAmountJob(
                this.whatToCraft,
                CraftAmountReturnState.displayAmount(this.gtlcore$longAmount, this.amount),
                CalculationStrategy.CRAFT_LESS)) {
            this.gtlcore$returnToPreviousMenu();
        }
    }

    @Unique
    private void gtlcore$returnToPreviousMenu() {
        var player = this.getPlayer();
        if (!(player instanceof ServerPlayer serverPlayer)) return;

        if (this.autoCraftingQueue != null && !this.autoCraftingQueue.isEmpty()) {
            CraftConfirmMenu.openWithCraftingList(
                    this.getActionHost(), serverPlayer, this.getLocator(), this.autoCraftingQueue);
        } else if (this.whatToCraft != null) {
            this.gtlcore$openLongAmountMenu(
                    serverPlayer, CraftAmountReturnState.displayAmount(this.gtlcore$longAmount, this.amount));
        } else {
            this.host.returnToMainMenu(player, (ISubMenu) (Object) this);
        }
    }

    @Unique
    private void gtlcore$openLongAmountMenu(ServerPlayer player, long amount) {
        MenuOpener.open(CraftAmountMenu.TYPE, player, this.getLocator());
        if (player.containerMenu instanceof CraftAmountMenu amountMenu) {
            ((ILongCraftAmountMenu) amountMenu).gtlcore$setLongWhatToCraft(this.whatToCraft, amount);
            amountMenu.broadcastChanges();
        }
    }
}
