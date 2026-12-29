package org.gtlcore.gtlcore.integration.ae2.graph;

import org.gtlcore.gtlcore.integration.ae2.crafting.ManualCraftingInventoryLock;

import net.minecraft.world.level.Level;

import appeng.api.config.Actionable;
import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.me.service.CraftingService;
import org.cgse.core.ExactAmounts;
import org.cgse.core.GraphPlan;
import org.cgse.core.PlanningBudget;
import org.cgse.core.PlanningInventory;

import java.math.BigInteger;
import java.util.Iterator;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Server-thread read set for a checked execution. Additional sources, priorities,
 * and amounts above the funding floor do not change the physical word. The CPU
 * still checks and extracts transactionally when the user submits it.
 */
final class GraphPublicationReview implements GraphSnapshots.Task {

    private final IGrid grid;
    private final CraftingService service;
    private final Level level;
    private final IActionSource source;
    private final ManualCraftingInventoryLock.AvailabilityContext owner;
    private final PlanningBudget budget;
    private final GtlPatternCatalog.Snapshot basis;
    private final GraphPlan<AEKey> plan;
    private final Map<String, IPatternDetails> bindings;
    private final Supplier<GraphSnapshots.Task> refresh;
    private final Iterator<String> recipes;
    private final Iterator<Map.Entry<AEKey, BigInteger>> inputs;
    private GraphSnapshots.Task replacement;
    private ExactInventoryRead wide;
    private BigInteger required;

    GraphPublicationReview(IGrid grid, CraftingService service, Level level, IActionSource source,
                           ManualCraftingInventoryLock.AvailabilityContext owner, PlanningBudget budget,
                           GtlPatternCatalog.Snapshot basis, GraphPlan<AEKey> plan, Map<String, IPatternDetails> bindings,
                           Supplier<GraphSnapshots.Task> refresh) {
        this.grid = grid;
        this.service = service;
        this.level = level;
        this.source = source;
        this.owner = owner;
        this.budget = budget;
        this.basis = basis;
        this.plan = plan;
        this.bindings = bindings;
        this.refresh = refresh;
        recipes = plan.patternTimesExact().keySet().iterator();
        inputs = plan.initialExact().entrySet().iterator();
    }

    @Override
    public boolean step(long deadline) {
        if (replacement != null) return replacement.step(deadline);
        budget.checkpoint();
        if (grid.getCraftingService() != service)
            throw new GraphSnapshotChanged("GRAPH_NETWORK_CHANGED_BEFORE_PUBLICATION");
        if (recipes.hasNext()) {
            var recipe = plan.recipes().get(recipes.next());
            if (GraphSubmitCheck.resolve(service, level, recipe, bindings.get(recipe.binding())) == null) recapture();
            return false;
        }
        if (wide != null) {
            if (!owner.callWithOwner(wide::step)) return false;
            boolean covered = wide.unlimited() || wide.amount().compareTo(required) >= 0;
            wide.close();
            wide = null;
            if (!covered) recapture();
            return false;
        }
        if (source == null || !inputs.hasNext()) return true;
        var input = inputs.next();
        var key = input.getKey();
        var amount = input.getValue();
        var promise = basis.providerEmitted().contains(key)
                ? amount.subtract(PlanningInventory.exactAmount(basis.stock(), key)).max(BigInteger.ZERO)
                : BigInteger.ZERO;
        required = GraphSubmitCheck.requiredStockExact(service, key, amount, promise);
        if (required.signum() <= 0) return false;
        var inventory = grid.getStorageService().getInventory();
        long floor = ExactAmounts.capped(required);
        if (owner.call(() -> inventory.extract(key, floor, Actionable.SIMULATE, source)) < floor) recapture();
        else if (required.bitLength() > 63) wide = new ExactInventoryRead(inventory, key, source, budget);
        return false;
    }

    private void recapture() {
        replacement = refresh.get();
    }

    @Override
    public GtlPatternCatalog.Snapshot result() {
        return replacement == null ? basis : replacement.result();
    }

    @Override
    public String progress() {
        return replacement == null ? "publication=checking_selected_inputs" : replacement.progress();
    }

    @Override
    public void close() {
        if (wide != null) {
            wide.close();
            wide = null;
        }
        if (replacement != null) replacement.close();
    }
}
