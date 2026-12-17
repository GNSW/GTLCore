package org.gtlcore.gtlcore.common.machine.virtual;

import org.gtlcore.gtlcore.common.machine.VirtualIngredientSupplyMachine;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MERecipePatternBufferPartMachine;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.TwoStageScanGate;
import org.gtlcore.gtlcore.common.machine.virtual.VirtualIngredientRegistry.TwoStageScanGate.StagePlan;
import org.gtlcore.gtlcore.integration.ae2.InventorySnapshotVersion;
import org.gtlcore.gtlcore.integration.ae2.graph.GraphRequestTracker;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.networking.storage.IStorageService;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Discovers unsealed virtual ingredients required across an ME grid using a 2-stage cache:
 * <ol>
 * <li><b>Stage 1 (O(P) topology discovery)</b>: runs ONLY when the ME grid reference, crafting provider generation,
 * grid sealed-set revision, or same-grid {@link MERecipePatternBufferPartMachine} revision changes. Caches missing
 * pattern-referenced payloads and uncovered recipe-buffer catalyst groups.</li>
 * <li><b>Stage 2 (O(K) status classification)</b>: runs ONLY over the small cached candidate set {@code K} when
 * Stage 1 ran or (if {@code K > 0} and status matters) when ME inventory / local craft state changed.</li>
 * </ol>
 * Snapshot {@code stamp} advances strictly when {@code entries} or {@code bridgeablePayloads} actually change,
 * avoiding idle GUI snapshot churn on busy AE networks.
 */
public final class VirtualSupplyMissingScanner {

    public enum MissingStatus {
        IN_ME_STOCK,
        CRAFTABLE,
        UNAVAILABLE
    }

    public enum MissingSource {

        PATTERN,
        RECIPE_BUFFER,
        BOTH;

        public MissingSource merge(MissingSource other) {
            if (other == null || other == this) return this;
            return BOTH;
        }
    }

    public record MissingEntry(AEKey key, MissingStatus status, MissingSource source, boolean crafting) {}

    public record ScanSnapshot(List<MissingEntry> entries, Set<AEKey> bridgeablePayloads, long stamp) {

        public static final ScanSnapshot EMPTY = new ScanSnapshot(List.of(), Set.of(), 0L);
    }

    private final TwoStageScanGate gate = new TwoStageScanGate();
    private WeakReference<IGrid> lastGrid = new WeakReference<>(null);
    private Set<AEKey> cachedPatternPayloads = Set.of();
    private List<List<AEKey>> cachedRecipeBufferGroups = List.of();
    private ScanSnapshot cached = ScanSnapshot.EMPTY;

    public ScanSnapshot current() {
        return cached;
    }

    public void invalidate() {
        gate.invalidate();
    }

    public void clear() {
        gate.reset();
        lastGrid = new WeakReference<>(null);
        cachedPatternPayloads = Set.of();
        cachedRecipeBufferGroups = List.of();
        cached = ScanSnapshot.EMPTY;
    }

    /** Convenience overload that enables full Stage 2 status classification on stock change (e.g. GUI / passive). */
    public ScanSnapshot refreshIfNeeded(IGrid grid, Predicate<AEKey> isSealedOnGrid,
                                        Predicate<AEKey> isCraftingLocally, int activeCraftsSignature, boolean force) {
        return refreshIfNeeded(grid, isSealedOnGrid, isCraftingLocally, activeCraftsSignature, true, force);
    }

    /**
     * Re-scans the grid using the 2-stage cache.
     *
     * @param grid                  the live ME grid
     * @param isSealedOnGrid        checks the union of all online supply machines on the grid
     * @param isCraftingLocally     checks active {@code ICraftingRequester} jobs on the supply machine
     * @param activeCraftsSignature lightweight signature of active local craft jobs
     * @param classifyOnStockChange when {@code false} (bridge-only background tick), skips Stage 2 stock
     *                              re-classification if Stage 1 did not change and there are no recipe-buffer groups
     * @param force                 bypass revision short-circuit (e.g. explicit GUI refresh)
     * @return the latest immutable {@link ScanSnapshot}
     */
    public ScanSnapshot refreshIfNeeded(IGrid grid, Predicate<AEKey> isSealedOnGrid,
                                        Predicate<AEKey> isCraftingLocally, int activeCraftsSignature,
                                        boolean classifyOnStockChange, boolean force) {
        ICraftingService craftingService = grid.getCraftingService();
        IStorageService storageService = grid.getStorageService();

        long providerGen = craftingService instanceof GraphRequestTracker tracker ?
                tracker.gtlcore$graphProviderGeneration() : -1L;
        long storageVersion = storageService instanceof InventorySnapshotVersion version ?
                version.gtlcore$inventorySnapshotVersion() : -1L;
        long sealedStamp = computeGridSealedStamp(grid);
        long recipeBufferStamp = computeRecipeBufferStamp(grid);
        boolean gridChanged = lastGrid.get() != grid;
        boolean hasCandidates = !cachedPatternPayloads.isEmpty() || !cachedRecipeBufferGroups.isEmpty();

        StagePlan plan = gate.plan(gridChanged, providerGen, sealedStamp, recipeBufferStamp, storageVersion,
                activeCraftsSignature, hasCandidates, !cachedRecipeBufferGroups.isEmpty(),
                classifyOnStockChange, force);

        if (plan == StagePlan.SKIP_ALL) {
            return cached;
        }

        if (plan == StagePlan.STAGE1_AND_STAGE2) {
            runStage1Discovery(grid, craftingService, isSealedOnGrid);
            lastGrid = new WeakReference<>(grid);
            gate.commitStage1(providerGen, sealedStamp, recipeBufferStamp);
        }

        // Fast zero-candidate path: avoid touching storageService.getCachedInventory() when everything is sealed.
        if (cachedPatternPayloads.isEmpty() && cachedRecipeBufferGroups.isEmpty()) {
            gate.commitStage2(storageVersion, activeCraftsSignature);
            if (!cached.entries().isEmpty() || !cached.bridgeablePayloads().isEmpty()) {
                long nextStamp = gate.advanceStampIfChanged(true);
                cached = new ScanSnapshot(List.of(), Set.of(), nextStamp);
            }
            return cached;
        }

        // Stage 2: O(K) classification over ONLY the small cached candidate set.
        KeyCounter stock = storageService.getCachedInventory();
        Map<AEKey, MissingSource> sources = new LinkedHashMap<>();
        for (AEKey payload : cachedPatternPayloads) {
            if (!isSealedOnGrid.test(payload)) {
                sources.merge(payload, MissingSource.PATTERN, MissingSource::merge);
            }
        }
        for (List<AEKey> group : cachedRecipeBufferGroups) {
            boolean groupCovered = false;
            AEKey preferred = null;
            int preferredRank = Integer.MAX_VALUE;
            for (AEKey canonical : group) {
                if (isSealedOnGrid.test(canonical)) {
                    groupCovered = true;
                    break;
                }
                int rank = rankAlternative(canonical, stock, craftingService);
                if (rank < preferredRank) {
                    preferredRank = rank;
                    preferred = canonical;
                }
            }
            if (!groupCovered && preferred != null) {
                sources.merge(preferred, MissingSource.RECIPE_BUFFER, MissingSource::merge);
            }
        }

        List<MissingEntry> entries = new ArrayList<>(sources.size());
        Set<AEKey> bridgeable = new LinkedHashSet<>();

        for (Map.Entry<AEKey, MissingSource> entry : sources.entrySet()) {
            AEKey payload = entry.getKey();
            MissingSource source = entry.getValue();
            long needed = VirtualSupplyPatternHelper.requiredInputAmount(payload);
            long available = availableStock(stock, payload);
            boolean craftable = craftingService.isCraftable(payload);
            MissingStatus status;
            if (available >= needed) {
                status = MissingStatus.IN_ME_STOCK;
            } else if (craftable) {
                status = MissingStatus.CRAFTABLE;
            } else {
                status = MissingStatus.UNAVAILABLE;
            }
            boolean crafting = isCraftingLocally.test(payload) || craftingService.isRequesting(payload);
            entries.add(new MissingEntry(payload, status, source, crafting));

            // Bridge rule:
            // - Explicitly referenced by an encoded pattern (PATTERN / BOTH): always publish dynamic bridge pattern so
            // AE2/CGSE resolves the real material (or clearly reports the real material missing).
            // - Only from MERecipePatternBuffer (RECIPE_BUFFER): publish ONLY when obtainable (IN_ME_STOCK or
            // CRAFTABLE) so we never inject an uncraftable virtual token into a recipe pattern.
            if (source == MissingSource.PATTERN || source == MissingSource.BOTH ||
                    status != MissingStatus.UNAVAILABLE) {
                bridgeable.add(payload);
            }
        }

        entries.sort(Comparator
                .comparingInt((MissingEntry e) -> e.status().ordinal())
                .thenComparingInt(e -> e.source().ordinal()));

        List<MissingEntry> immutableEntries = List.copyOf(entries);
        Set<AEKey> immutableBridgeable = Set.copyOf(bridgeable);
        gate.commitStage2(storageVersion, activeCraftsSignature);

        boolean changed = !immutableEntries.equals(cached.entries()) ||
                !immutableBridgeable.equals(cached.bridgeablePayloads());
        if (changed) {
            long nextStamp = gate.advanceStampIfChanged(true);
            cached = new ScanSnapshot(immutableEntries, immutableBridgeable, nextStamp);
        }
        return cached;
    }

    private void runStage1Discovery(IGrid grid, ICraftingService craftingService, Predicate<AEKey> isSealedOnGrid) {
        Set<AEKey> patternPayloads = new LinkedHashSet<>();
        Iterable<IPatternDetails> patterns = collectRegisteredPatterns(craftingService);
        for (IPatternDetails pattern : patterns) {
            if (pattern == null || VirtualSupplyPatternHelper.isVirtualSupplyPattern(pattern)) continue;
            for (IPatternDetails.IInput input : pattern.getInputs()) {
                if (input == null) continue;
                for (GenericStack possible : input.getPossibleInputs()) {
                    if (possible == null) continue;
                    AEKey payload = VirtualIngredientRegistry.unwrapVirtualToken(possible.what());
                    if (payload == null || isSealedOnGrid.test(payload)) continue;
                    patternPayloads.add(payload);
                }
            }
        }

        List<List<AEKey>> recipeBufferGroups = new ArrayList<>();
        for (MERecipePatternBufferPartMachine buffer : grid.getActiveMachines(MERecipePatternBufferPartMachine.class)) {
            if (buffer == null) continue;
            for (List<AEKey> group : buffer.getUncoveredNonConsumedInputGroups()) {
                boolean covered = false;
                List<AEKey> canonicalGroup = new ArrayList<>(group.size());
                for (AEKey raw : group) {
                    AEKey canonical = VirtualIngredientRegistry.canonicalPayload(raw);
                    if (canonical == null) continue;
                    if (isSealedOnGrid.test(canonical)) {
                        covered = true;
                        break;
                    }
                    canonicalGroup.add(canonical);
                }
                if (!covered && !canonicalGroup.isEmpty()) {
                    recipeBufferGroups.add(List.copyOf(canonicalGroup));
                }
            }
        }

        cachedPatternPayloads = patternPayloads.isEmpty() ? Set.of() : Set.copyOf(patternPayloads);
        cachedRecipeBufferGroups = recipeBufferGroups.isEmpty() ? List.of() : List.copyOf(recipeBufferGroups);
    }

    private static int rankAlternative(AEKey key, KeyCounter stock, ICraftingService craftingService) {
        long needed = VirtualSupplyPatternHelper.requiredInputAmount(key);
        if (availableStock(stock, key) >= needed) return 0;
        if (craftingService.isCraftable(key)) return 1;
        return 2;
    }

    private static long availableStock(KeyCounter stock, AEKey payload) {
        return stock.get(payload);
    }

    private static Iterable<IPatternDetails> collectRegisteredPatterns(ICraftingService craftingService) {
        if (craftingService instanceof GraphRequestTracker tracker) {
            return tracker.gtlcore$registeredGraphPatterns();
        }
        Set<IPatternDetails> all = new LinkedHashSet<>();
        for (AEKey craftable : craftingService.getCraftables(k -> true)) {
            all.addAll(craftingService.getCraftingFor(craftable));
        }
        return all;
    }

    private static long computeGridSealedStamp(IGrid grid) {
        long h = 17L;
        int count = 0;
        for (VirtualIngredientSupplyMachine machine : grid.getActiveMachines(VirtualIngredientSupplyMachine.class)) {
            h = 31L * h + machine.getSealedRevision();
            h = 31L * h + (machine.isAutoBridgeEnabled() ? 1L : 0L);
            count++;
        }
        return 31L * h + count;
    }

    private static long computeRecipeBufferStamp(IGrid grid) {
        long h = 19L;
        int count = 0;
        for (MERecipePatternBufferPartMachine buffer : grid.getActiveMachines(MERecipePatternBufferPartMachine.class)) {
            h = 31L * h + buffer.getConfigurationRevision();
            h = 31L * h + buffer.getSharedCatalystRevision();
            count++;
        }
        return 31L * h + count;
    }
}
