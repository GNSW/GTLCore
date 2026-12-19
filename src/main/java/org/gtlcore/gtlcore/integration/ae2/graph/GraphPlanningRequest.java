package org.gtlcore.gtlcore.integration.ae2.graph;

import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.stacks.AEKey;
import org.cgse.core.PlanningBudget;
import org.cgse.core.PlanningRequest;

import java.util.Locale;

/** Keeps progress/cancellation attached to the exact future owned by the AE menu. */
public final class GraphPlanningRequest extends PlanningRequest<AEKey, ICraftingPlan> {

    // Scheduler publishes the current solve account. Only the menu samples it.
    private volatile PlanningBudget active;
    private PlanningBudget sampled;
    private long previousTime, previousCompilation, previousSearch;

    GraphPlanningRequest(PlanningBudget budget) {
        super(budget);
        active = budget;
    }

    void showProgressFor(PlanningBudget account) {
        if (active != account) active = account;
    }

    public record Progress(PlanningBudget.Phase phase, boolean fallback, long elapsedSeconds,
                           long compilationPerSecond, long searchPerSecond, long usedMiB, long limitMiB) {

        public String compilationRate() {
            return compact(compilationPerSecond);
        }

        public String searchRate() {
            return compact(searchPerSecond);
        }

        private static String compact(long value) {
            if (value < 0) return "\u2013";
            if (value >= 1_000_000) return String.format(Locale.ROOT, "%.1fM", value / 1_000_000.0);
            if (value >= 1_000) return String.format(Locale.ROOT, "%.1fk", value / 1_000.0);
            return Long.toString(value);
        }
    }

    /** Wall time includes queueing and stalls. Changing accounts resets only the two rate windows. */
    public Progress sampleProgress() {
        return sampleProgress(true);
    }

    public Progress sampleProgress(boolean measureRates) {
        PlanningBudget account = active;
        if (sampled != account) {
            sampled = account;
            previousTime = previousCompilation = previousSearch = 0;
        }
        long now = account.elapsedNanos();
        long delta = now - previousTime;
        long compilationRate = -1, searchRate = -1;
        if (measureRates && delta >= 100_000_000L) {
            long compilation = account.compilationWork();
            long search = account.searchWork();
            compilationRate = Math.round((compilation - previousCompilation) * 1.0e9 / delta);
            searchRate = Math.round((search - previousSearch) * 1.0e9 / delta);
            previousTime = now;
            previousCompilation = compilation;
            previousSearch = search;
        }
        return new Progress(account.phase(), account != budget(), budget().elapsedNanos() / 1_000_000_000L,
                compilationRate, searchRate, account.reservedBytes() >>> 20, account.memoryLimitBytes() >>> 20);
    }
}
