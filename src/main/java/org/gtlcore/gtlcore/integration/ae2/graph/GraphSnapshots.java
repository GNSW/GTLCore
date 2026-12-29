package org.gtlcore.gtlcore.integration.ae2.graph;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.config.ConfigHolder;

import net.minecraft.Util;
import net.minecraftforge.event.OnDatapackSyncEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import org.cgse.core.PlanningBudget;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Only world snapshot work uses a tick budget. Ready solver work never waits for a tick. */
@Mod.EventBusSubscriber(modid = GTLCore.MOD_ID)
public final class GraphSnapshots {

    private static final Deque<Request> pending = new ArrayDeque<>();
    private static long spentNanos;
    private static boolean draining;
    private static int cacheTicks;

    private GraphSnapshots() {}

    interface Task {

        boolean step(long deadline);

        GtlPatternCatalog.Snapshot result();

        String progress();

        default void close() {}
    }

    public static void enqueue(GtlPatternCatalog.Capture capture, PlanningBudget budget,
                               CompletableFuture<GtlPatternCatalog.Snapshot> future, Consumer<Timing> timing) {
        enqueue((Task) capture, budget, future, timing);
    }

    static void enqueue(Task capture, PlanningBudget budget,
                        CompletableFuture<GtlPatternCatalog.Snapshot> future, Consumer<Timing> timing) {
        pending.addLast(new Request(capture, budget, future, timing));
        drain();
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        drain();
        if (++cacheTicks >= 20) {
            cacheTicks = 0;
            GtlPatternCatalog.trimRetainedCaches();
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void start(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.START) spentNanos = 0;
    }

    /** Share the tick allowance with immediate captures; do not impose a second tick wait on tiny orders. */
    private static void drain() {
        if (draining || pending.isEmpty()) return;
        long allowance = ConfigHolder.INSTANCE.ae.ae2GraphSnapshotMicros * 1000L;
        if (spentNanos >= allowance) return;
        long began = System.nanoTime(), deadline = began + allowance - spentNanos;
        try {
            drainUntil(deadline, false);
        } finally {
            spentNanos += System.nanoTime() - began;
        }
    }

    /**
     * MinecraftServer calls this only after polling its regular/chunk tasks in
     * waitUntilNextTick. This is still the server thread, not async world access.
     * Leave a millisecond before the real next-tick deadline; never use vanilla's
     * extendable delayed-task deadline. An overloaded server keeps the configured tick cap.
     */
    public static boolean idle(long nextTickMillis) {
        if (draining || pending.isEmpty()) return false;
        long remainingMillis = nextTickMillis - Util.getMillis();
        if (remainingMillis <= 1) return false;
        long allowance = Math.min(1_000_000L, ConfigHolder.INSTANCE.ae.ae2GraphSnapshotMicros * 1000L);
        return drainUntil(System.nanoTime() + Math.min(allowance, (remainingMillis - 1) * 1_000_000L), true);
    }

    private static boolean drainUntil(long deadline, boolean idle) {
        boolean worked = false;
        draining = true;
        try {
            while (!pending.isEmpty() && System.nanoTime() - deadline < 0) {
                Request request = pending.removeFirst();
                if (request.future.isDone()) {
                    request.capture.close();
                    continue;
                }
                worked = true;
                long start = System.nanoTime();
                try (var timing = request.budget.work(PlanningBudget.Phase.SNAPSHOT)) {
                    boolean complete = false;
                    // Amortize diagnostic clocks and queue operations across a
                    // bounded batch. Keep the same global deadline and check
                    // cancellation inside every capture step.
                    for (int step = 0; step < 128 && System.nanoTime() - deadline < 0; step++) {
                        request.steps++;
                        if (request.capture.step(deadline)) {
                            complete = true;
                            break;
                        }
                    }
                    long elapsed = System.nanoTime() - start;
                    request.nanos += elapsed;
                    request.maxSliceNanos = Math.max(request.maxSliceNanos, elapsed);
                    if (idle) {
                        request.idleNanos += elapsed;
                        request.idleSlices++;
                    } else request.tickSlices++;
                    if (complete) {
                        request.timing.accept(new Timing(request.nanos, request.idleNanos, request.tickSlices,
                                request.idleSlices, request.maxSliceNanos));
                        var snapshot = request.capture.result();
                        request.capture.close();
                        request.future.complete(snapshot);
                    } else {
                        long now = System.nanoTime();
                        if (ConfigHolder.INSTANCE.diagnostics.ae2GraphDiagnosticLogging && now - request.lastReport >= 10_000_000_000L) {
                            request.lastReport = now;
                            GTLCore.LOGGER.info("[Graph Crafting] snapshot progress {} elapsed_ms={} active_ms={} steps={} tick_slices={} idle_slices={} queued={}",
                                    request.capture.progress(), (now - request.started) / 1_000_000.0, request.nanos / 1_000_000.0,
                                    request.steps, request.tickSlices, request.idleSlices, pending.size());
                        }
                        pending.addLast(request);
                    }
                } catch (Throwable error) {
                    try {
                        request.capture.close();
                    } catch (Throwable cleanupFailure) {
                        if (cleanupFailure != error) error.addSuppressed(cleanupFailure);
                    }
                    try {
                        request.budget.note("snapshot_state", request.capture.progress());
                    } catch (Throwable diagnosticFailure) {
                        error.addSuppressed(diagnosticFailure);
                    }
                    request.future.completeExceptionally(error);
                }
            }
        } finally {
            draining = false;
        }
        return worked;
    }

    public record Timing(long activeNanos, long idleNanos, int tickSlices, int idleSlices, long maxSliceNanos) {

        static final Timing EMPTY = new Timing(0, 0, 0, 0, 0);

        Timing plus(Timing other) {
            return new Timing(activeNanos + other.activeNanos, idleNanos + other.idleNanos,
                    tickSlices + other.tickSlices, idleSlices + other.idleSlices, Math.max(maxSliceNanos, other.maxSliceNanos));
        }
    }

    @SubscribeEvent
    public static void reload(OnDatapackSyncEvent event) {
        if (event.getPlayer() == null) GtlPatternCatalog.dataReloaded();
    }

    @SubscribeEvent
    public static void stop(ServerStoppedEvent event) {
        while (!pending.isEmpty()) {
            var request = pending.removeFirst();
            request.capture.close();
            request.future.cancel(false);
        }
        spentNanos = 0;
    }

    private static final class Request {

        final Task capture;
        final PlanningBudget budget;
        final CompletableFuture<GtlPatternCatalog.Snapshot> future;
        final Consumer<Timing> timing;
        long nanos, idleNanos, maxSliceNanos;
        final long started = System.nanoTime();
        long lastReport = started, steps;
        int tickSlices, idleSlices;

        Request(Task capture, PlanningBudget budget, CompletableFuture<GtlPatternCatalog.Snapshot> future, Consumer<Timing> timing) {
            this.capture = capture;
            this.budget = budget;
            this.future = future;
            this.timing = timing;
        }
    }
}
