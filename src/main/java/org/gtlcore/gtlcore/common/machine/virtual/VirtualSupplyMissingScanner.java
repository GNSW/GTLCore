package org.gtlcore.gtlcore.common.machine.virtual;

import org.gtlcore.gtlcore.common.machine.VirtualIngredientSupplyMachine;
import org.gtlcore.gtlcore.integration.ae2.graph.GraphRequestTracker;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.ToLongFunction;

/**
 * Discovers unsealed virtual ingredients referenced by encoded AE2 patterns on an ME grid, so the elected supply
 * machine
 * can publish on-demand bridge patterns ({@code 1x item / 1000 mB fluid -> 1x sealed wrapper}).
 * <p>
 * Single-stage cache: the grid's pattern set is only re-walked when the ME grid reference, crafting-provider
 * generation,
 * or sealed-set stamp changes ({@link #needsStage1}). No inventory snapshot, stock probing, craftability query, or
 * per-candidate classification is performed here; those belong to optional UI / automation layers.
 */
public final class VirtualSupplyMissingScanner {

    public static final long SEALED_STAMP_SEED = 0x5EA1EDL;

    private WeakReference<IGrid> lastGrid = new WeakReference<>(null);
    private long lastProviderGen = Long.MIN_VALUE;
    private long lastSealedStamp = Long.MIN_VALUE;
    private Set<AEKey> bridgeablePayloads = Set.of();

    /** Current unsealed pattern-referenced payload keys that may be bridged. */
    public Set<AEKey> bridgeablePayloads() {
        return bridgeablePayloads;
    }

    public void invalidate() {
        lastProviderGen = Long.MIN_VALUE;
        lastSealedStamp = Long.MIN_VALUE;
    }

    public void clear() {
        invalidate();
        lastGrid = new WeakReference<>(null);
        bridgeablePayloads = Set.of();
    }

    /**
     * Refreshes the bridgeable payload set only when topology changes; otherwise returns the cached set in O(1).
     *
     * @param grid live ME grid
     * @return unmodifiable set of unsealed virtual payload keys referenced by encoded patterns
     */
    public Set<AEKey> refreshIfNeeded(IGrid grid) {
        ICraftingService craftingService = grid.getCraftingService();
        long providerGen = craftingService instanceof GraphRequestTracker tracker ?
                tracker.gtlcore$graphProviderGeneration() : -1L;
        long sealedStamp = computeGridSealedStamp(grid);
        boolean gridChanged = lastGrid.get() != grid;

        if (!needsStage1(false, gridChanged, providerGen, lastProviderGen, sealedStamp, lastSealedStamp)) {
            return bridgeablePayloads;
        }
        bridgeablePayloads = runDiscovery(grid, craftingService);
        lastGrid = new WeakReference<>(grid);
        lastProviderGen = providerGen;
        lastSealedStamp = sealedStamp;
        return bridgeablePayloads;
    }

    /** Pure-Java topology gate: any grid, provider generation, or sealed-set stamp change. */
    public static boolean needsStage1(boolean force, boolean gridChanged, long providerGen, long lastProviderGen,
                                      long sealedStamp, long lastSealedStamp) {
        return force || gridChanged || providerGen < 0L ||
                providerGen != lastProviderGen ||
                sealedStamp != lastSealedStamp;
    }

    /** Returns {@code true} if discovery must skip {@code pattern} (null or our own dynamic bridge pattern). */
    public static boolean shouldIgnorePatternInStage1(@Nullable IPatternDetails pattern) {
        return pattern == null || VirtualSupplyPatternHelper.isVirtualSupplyPattern(pattern);
    }

    /** Stafford variant-13 64-bit finalizer (SplitMix64) used for collision-resistant machine stamps. */
    public static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /**
     * Mixes one machine's block position, JVM identity, and two state words into a single 64-bit term so that
     * swapping machine M1 at {@code posA} for machine M2 at {@code posB} with equal revisions changes the stamp.
     */
    public static long machineStampTerm(long posLong, int identityHash, long stateA, long stateB) {
        long h = mix64(posLong ^ 0x9E3779B97F4A7C15L);
        h = mix64(h ^ (identityHash & 0xFFFFFFFFL));
        h = mix64(h ^ stateA);
        return mix64(h ^ stateB);
    }

    /**
     * Folds order-independent accumulators ({@code sum}, {@code xor} and {@code count} of {@link #machineStampTerm}
     * values) into a final stamp, so iteration order of the unordered {@code grid.getActiveMachines(...)} set is
     * irrelevant.
     */
    public static long finishUnorderedStamp(long seed, long sum, long xor, int count) {
        return mix64(mix64(seed ^ sum) ^ Long.rotateLeft(mix64(xor), 29) ^ mix64(count + 0x632BE59BD9B4E019L));
    }

    /**
     * Computes an order-independent, position- and identity-sensitive 64-bit stamp over an unordered machine set using
     * {@link #finishUnorderedStamp} ({@code sum + xor + count}).
     */
    public static <T> long computeUnorderedMachineStamp(long seed, Iterable<T> machines,
                                                        ToLongFunction<T> termFunction) {
        long sum = 0L;
        long xor = 0L;
        int count = 0;
        for (T machine : machines) {
            if (machine == null) continue;
            long term = termFunction.applyAsLong(machine);
            sum += term;
            xor ^= term;
            count++;
        }
        return finishUnorderedStamp(seed, sum, xor, count);
    }

    private Set<AEKey> runDiscovery(IGrid grid, ICraftingService craftingService) {
        Set<AEKey> sealedOnGrid = collectGridSealedKeys(grid);
        Set<AEKey> patternPayloads = new LinkedHashSet<>();
        Set<AEKey> rejected = new HashSet<>();
        Set<AEKey> seenWrapperKeys = new HashSet<>();
        for (IPatternDetails pattern : collectRegisteredPatterns(craftingService)) {
            if (shouldIgnorePatternInStage1(pattern)) continue;
            for (IPatternDetails.IInput input : pattern.getInputs()) {
                if (input == null) continue;
                for (GenericStack possible : input.getPossibleInputs()) {
                    if (possible == null) continue;
                    AEKey what = possible.what();
                    if (!VirtualIngredientRegistry.isVirtualWrapperKey(what) || !seenWrapperKeys.add(what)) continue;
                    AEKey payload = VirtualIngredientRegistry.unwrapVirtualToken(what);
                    if (payload == null || patternPayloads.contains(payload) || rejected.contains(payload)) continue;
                    // Unsealable keys (> 64 KiB NBT, recursive supply machines) can never be supplied.
                    if (sealedOnGrid.contains(payload) || !VirtualIngredientRegistry.isWithinEntryNbtCap(payload)) {
                        rejected.add(payload);
                        continue;
                    }
                    patternPayloads.add(payload);
                }
            }
        }
        return patternPayloads.isEmpty() ? Set.of() : Set.copyOf(patternPayloads);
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

    private static Set<AEKey> collectGridSealedKeys(IGrid grid) {
        Set<AEKey> sealed = new HashSet<>();
        for (VirtualIngredientSupplyMachine machine : grid.getActiveMachines(VirtualIngredientSupplyMachine.class)) {
            if (machine != null) {
                machine.copySealedPayloadsInto(sealed);
            }
        }
        return sealed;
    }

    private static long computeGridSealedStamp(IGrid grid) {
        return computeUnorderedMachineStamp(SEALED_STAMP_SEED,
                grid.getActiveMachines(VirtualIngredientSupplyMachine.class),
                machine -> machineStampTerm(machine.getPos().asLong(), System.identityHashCode(machine),
                        machine.getSealedRevision(), machine.isAutoBridgeEnabled() ? 1L : 0L));
    }
}
