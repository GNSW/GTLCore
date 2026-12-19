package org.gtlcore.gtlcore.integration.ae2.graph;

import org.cgse.core.GraphJobRuntime;

import java.lang.management.ManagementFactory;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/** Server-thread rotation. Each order gets a turn before a second region can be submitted. */
final class JitTemplateService {

    // A loaded crafting CPU may only receive one update every four server
    // ticks. Missing a heartbeat skips admission, it does not revoke its proof.
    private static final int HEARTBEAT_GRACE = 20;
    private static final long MAIN_NANOS = 500_000L;
    private static final boolean ADVANCED = supports(Executor.class, boolean.class);
    private static final boolean CONTINUATIONS = supports(Executor.class, boolean.class, Predicate.class);
    private final ArrayDeque<Order> orders = new ArrayDeque<>();
    private final ThreadPoolExecutor worker;
    private final AtomicBoolean canContinue = new AtomicBoolean();
    private long round;

    static int workerCount(int configured, int processors) {
        return Math.max(1, Math.min(configured, processors - 2));
    }

    JitTemplateService(int workers) {
        var serial = new AtomicInteger();
        worker = new ThreadPoolExecutor(workers, workers, 15, TimeUnit.SECONDS, new ArrayBlockingQueue<>(8, true), job -> {
            var thread = new Thread(job, "CGSE-JIT-Template-" + serial.incrementAndGet());
            thread.setDaemon(true);
            thread.setPriority(Thread.MIN_PRIORITY);
            return thread;
        });
        worker.allowCoreThreadTimeOut(true);
    }

    private static boolean supports(Class<?>... parameters) {
        try {
            GraphJobRuntime.class.getMethod("requestJitTemplate", parameters);
            return true;
        } catch (NoSuchMethodException | SecurityException olderEngine) {
            return false;
        }
    }

    // A disappeared CPU stops refreshing its ticket. Neither the queue nor a
    // worker callback can keep a dropped runtime, its host or its world alive.
    static final class Order extends WeakReference<GraphJobRuntime<?>> {

        private final Meter meter = new Meter();
        private final long[] tickBuckets = new long[64];
        private long seen, mainNanos, maxMainNanos, pressureStops;
        private long ticks, peakTick;
        private boolean queued, active, enabled, advanced, submitted;
        private int workers;

        Order(GraphJobRuntime<?> runtime) {
            super(runtime);
        }

        void recordTick(long nanos) {
            ticks++;
            peakTick = Math.max(peakTick, nanos);
            tickBuckets[Long.SIZE - Long.numberOfLeadingZeros(nanos)]++;
        }

        private long percentileUpperBound(int percent) {
            long target = (ticks * percent + 99) / 100;
            for (int i = 0; i < tickBuckets.length; i++) {
                target -= tickBuckets[i];
                if (target <= 0) return (1L << i) - 1;
            }
            return peakTick;
        }

        void pause() {
            var job = get();
            if (active && job != null) job.disableJitTemplates();
            active = false;
        }

        void close() {
            pause();
            clear();
        }

        @Override
        public String toString() {
            String mode = !enabled ? "sync" : advanced ? "advanced" : "short";
            return "mode=" + mode + " workers=" + workers + " ticks=" + ticks + " main_ns=" + mainNanos + " max_request_ns=" + maxMainNanos +
                    " worker_cpu_ns=" + meter.cpuNanos + " worker_elapsed_ns=" + meter.elapsedNanos + " pressure_stops=" + pressureStops +
                    " cpu_tick_p50_upper_ns=" + percentileUpperBound(50) + " cpu_tick_p95_upper_ns=" + percentileUpperBound(95) +
                    " cpu_tick_p99_upper_ns=" + percentileUpperBound(99) + " cpu_tick_peak_ns=" + peakTick;
        }
    }

    /** Only the counters cross the thread boundary. */
    private static final class Meter {

        private final AtomicLong cpuNanos = new AtomicLong();
        private final AtomicLong elapsedNanos = new AtomicLong();
        private final AtomicInteger outstanding = new AtomicInteger();

        void submit(Executor worker, Runnable task) {
            outstanding.incrementAndGet();
            try {
                worker.execute(measure(task));
            } catch (RuntimeException | Error failure) {
                outstanding.decrementAndGet();
                throw failure;
            }
        }

        // Detached from the order. Rejoin the shared FIFO behind other
        // regions and yield the cursor when the server needs the pool.
        Predicate<Runnable> continuation(ThreadPoolExecutor worker, AtomicBoolean allowed) {
            return task -> {
                if (!allowed.get() || worker.getQueue().remainingCapacity() == 0) return false;
                submit(worker, task);
                return true;
            };
        }

        Runnable measure(Runnable task) {
            return () -> {
                long start = System.nanoTime(), cpu = cpuTime();
                try {
                    task.run();
                } finally {
                    long end = cpuTime();
                    cpuNanos.updateAndGet(previous -> previous < 0 || cpu < 0 || end < cpu ? -1 : previous + (end - cpu));
                    elapsedNanos.addAndGet(System.nanoTime() - start);
                    outstanding.decrementAndGet();
                }
            };
        }

        private static long cpuTime() {
            try {
                return ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime();
            } catch (RuntimeException | LinkageError unavailable) {
                return -1;
            }
        }
    }

    void touch(Order order, boolean enabled, boolean advanced) {
        var job = order.get();
        if (job == null) return;
        advanced &= ADVANCED;
        order.workers = worker.getMaximumPoolSize();
        order.enabled = enabled;
        if (!enabled || job.suspended() || job.state() != GraphJobRuntime.State.RUNNING) {
            order.pause();
            return;
        }
        // An overloaded queue might not have reached an absent CPU during
        // the previous rotation. Revoke its old work before renewing the order.
        if (advanced != order.advanced || round - order.seen > HEARTBEAT_GRACE) order.pause();
        order.advanced = advanced;
        order.active = true;
        order.seen = round;
        if (!order.queued) {
            order.queued = true;
            orders.addLast(order);
        }
    }

    boolean idle() {
        return orders.isEmpty();
    }

    void drain(boolean lowMemory, boolean planning) {
        long start = System.nanoTime(), current = round++;
        // Yield to active planning and memory pressure. An idle worker can
        // keep rotating through the FIFO without waiting for a CPU tick.
        canContinue.set(!lowMemory && !planning);
        int workers = worker.getMaximumPoolSize();
        for (int pass = 0; pass < workers; pass++) {
            if (!rotate(start, current, lowMemory, planning, pass)) break;
        }
    }

    private boolean rotate(long start, long current, boolean lowMemory, boolean planning, int pass) {
        boolean repeat = false;
        for (int left = orders.size(); left > 0; left--) {
            if (System.nanoTime() - start >= MAIN_NANOS) return false;
            Order order = orders.getFirst();
            var job = order.get();
            if (job == null || !order.active || current - order.seen > HEARTBEAT_GRACE || lowMemory) {
                orders.removeFirst();
                order.queued = false;
                if (lowMemory && order.active) order.pressureStops++;
                order.pause();
                continue;
            }
            if (order.seen != current) {
                orders.addLast(orders.removeFirst());
                continue;
            }
            if (worker.getQueue().remainingCapacity() == 0) return false;
            orders.addLast(orders.removeFirst());
            if ((pass > 0 && !order.submitted) || order.meter.outstanding.get() >= order.workers) continue;
            long before = System.nanoTime();
            try {
                Executor background = task -> order.meter.submit(worker, task);
                if (CONTINUATIONS && order.advanced) {
                    order.submitted = job.requestJitTemplate(background, true, order.meter.continuation(worker, canContinue));
                } else {
                    order.submitted = ADVANCED ? job.requestJitTemplate(background, order.advanced) : job.requestJitTemplate(background);
                }
                if (planning && order.submitted) return false;
                repeat |= order.submitted && order.advanced;
            } finally {
                long elapsed = System.nanoTime() - before;
                order.mainNanos += elapsed;
                order.maxMainNanos = Math.max(order.maxMainNanos, elapsed);
            }
        }
        return repeat;
    }

    void stop() {
        canContinue.set(false);
        for (var order : orders) order.close();
        orders.clear();
        // Drain cancelled callbacks so their engine-side cleanup still runs.
        worker.shutdown();
    }
}
