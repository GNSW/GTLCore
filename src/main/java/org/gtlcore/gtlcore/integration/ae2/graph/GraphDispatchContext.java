package org.gtlcore.gtlcore.integration.ae2.graph;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.stacks.AEKey;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.function.Supplier;

/** Carries graph's stricter production preflight and originating CPU controller through a pattern relay. */
public final class GraphDispatchContext {

    // A relay may activate checking before it selects an input batch.
    private static final Batch UNSELECTED = new Batch(null, Map.of(), 1);
    private static final ThreadLocal<Batch> BATCH = new ThreadLocal<>();

    private GraphDispatchContext() {}

    public static boolean allowed(ICraftingProvider provider, IPatternDetails pattern) {
        return !active() || !(provider instanceof GraphDispatchPreflight check) || check.gtlcore$canProduceGraphPattern(pattern);
    }

    public static boolean active() {
        return BATCH.get() != null;
    }

    public static @Nullable GraphCpuController controller() {
        Batch batch = BATCH.get();
        return batch == null ? null : batch.controller();
    }

    public static long operations() {
        Batch batch = BATCH.get();
        return batch == null ? 1 : batch.operations();
    }

    /** Exact selected quantities for one operation, also carried through relays. */
    public static @Nullable Map<AEKey, Long> selectedInputs() {
        Batch batch = BATCH.get();
        return batch == null || batch == UNSELECTED ? null : batch.inputs();
    }

    public static long capacity(ICraftingProvider provider, IPatternDetails pattern, long requested) {
        Batch batch = BATCH.get();
        if (batch == null || batch == UNSELECTED || !(provider instanceof GraphDispatchPreflight check)) return requested;
        return Math.max(0, Math.min(requested, check.gtlcore$graphCapacity(pattern, batch.inputs(), requested)));
    }

    public static <T> T call(Map<AEKey, Long> inputs, long operations, Supplier<T> action) {
        return call(controller(), inputs, operations, action);
    }

    public static <T> T call(@Nullable GraphCpuController controller, Map<AEKey, Long> inputs, long operations,
                             Supplier<T> action) {
        Batch previous = BATCH.get();
        BATCH.set(new Batch(controller, inputs, operations));
        try {
            return action.get();
        } finally {
            if (previous == null) BATCH.remove();
            else BATCH.set(previous);
        }
    }

    public static <T> T call(Supplier<T> action) {
        if (active()) return action.get();
        BATCH.set(UNSELECTED);
        try {
            return action.get();
        } finally {
            BATCH.remove();
        }
    }

    private record Batch(@Nullable GraphCpuController controller, Map<AEKey, Long> inputs, long operations) {}
}
