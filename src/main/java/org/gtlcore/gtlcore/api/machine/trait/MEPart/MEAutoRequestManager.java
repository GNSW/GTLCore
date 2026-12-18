package org.gtlcore.gtlcore.api.machine.trait.MEPart;

import org.gtlcore.gtlcore.GTLCore;

import net.minecraft.world.level.Level;

import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.networking.crafting.ICraftingSubmitResult;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongMaps;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

/**
 * Orders only the part of an input deficit that neither the network nor an already running job covers.
 * Submitted jobs use no requester so AE2 stores their output in the network instead of this part.
 */
public final class MEAutoRequestManager {

    private static final long RETRY_INTERVAL_TICKS = 200L;

    private final Object2ObjectOpenHashMap<AEKey, PendingPlan> plans = new Object2ObjectOpenHashMap<>();
    private final Object2LongOpenHashMap<AEKey> retryAt = new Object2LongOpenHashMap<>();

    @Nullable
    private IGrid grid;

    public void tick(Level level, IGrid targetGrid, IActionSource source, Object2LongMap<AEKey> missing) {
        if (level == null || level.isClientSide) return;
        if (this.grid != targetGrid) {
            cancelPending();
            this.grid = targetGrid;
        }

        ICraftingService crafting = targetGrid.getCraftingService();
        long now = level.getGameTime();
        var retryIterator = this.retryAt.object2LongEntrySet().iterator();
        while (retryIterator.hasNext()) {
            if (!missing.containsKey(retryIterator.next().getKey())) retryIterator.remove();
        }
        var iterator = this.plans.object2ObjectEntrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            AEKey key = entry.getKey();
            PendingPlan pending = entry.getValue();
            long outstanding = outstanding(missing.getLong(key), crafting.getRequestedAmount(key));
            if (outstanding <= 0 || outstanding < pending.amount()) {
                pending.future().cancel(false);
                iterator.remove();
                continue;
            }
            if (!pending.future().isDone()) continue;
            iterator.remove();

            ICraftingPlan plan;
            try {
                plan = pending.future().get();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                defer(key, now);
                continue;
            } catch (CancellationException | ExecutionException exception) {
                defer(key, now);
                continue;
            }

            if (plan.simulation()) {
                defer(key, now);
                continue;
            }
            GenericStack output = plan.finalOutput();
            if (output == null || !key.equals(output.what()) || output.amount() <= 0) {
                defer(key, now);
                continue;
            }
            // The plan was sized for its calculation start; never submit a stale, larger order.
            if (output.amount() > outstanding) continue;

            ICraftingSubmitResult result;
            try {
                result = crafting.submitJob(plan, null, null, false, source);
            } catch (RuntimeException exception) {
                GTLCore.LOGGER.warn("Failed to submit auto-crafting job for {}", key, exception);
                defer(key, now);
                continue;
            }
            if (!result.successful()) defer(key, now);
        }

        for (Object2LongMap.Entry<AEKey> entry : Object2LongMaps.fastIterable(missing)) {
            AEKey key = entry.getKey();
            long need = entry.getLongValue();
            if (need <= 0 || this.plans.containsKey(key) || now < this.retryAt.getLong(key)) continue;
            long outstanding = outstanding(need, crafting.getRequestedAmount(key));
            if (outstanding <= 0) continue;
            if (!crafting.isCraftable(key)) {
                defer(key, now);
                continue;
            }
            try {
                Future<ICraftingPlan> future = crafting.beginCraftingCalculation(
                        level, () -> source, key, outstanding, CalculationStrategy.CRAFT_LESS);
                this.plans.put(key, new PendingPlan(future, outstanding));
            } catch (RuntimeException exception) {
                GTLCore.LOGGER.warn("Failed to start auto-crafting calculation for {}", key, exception);
                defer(key, now);
            }
        }
    }

    private static long outstanding(long need, long alreadyRequested) {
        long requested = Math.max(0L, alreadyRequested);
        return need > requested ? need - requested : 0L;
    }

    private void defer(AEKey key, long now) {
        this.retryAt.put(key, now + RETRY_INTERVAL_TICKS);
    }

    public void cancelPending() {
        for (PendingPlan pending : this.plans.values()) {
            pending.future().cancel(false);
        }
        this.plans.clear();
        this.retryAt.clear();
        this.grid = null;
    }

    private record PendingPlan(Future<ICraftingPlan> future, long amount) {}
}
