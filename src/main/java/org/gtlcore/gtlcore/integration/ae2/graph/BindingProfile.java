package org.gtlcore.gtlcore.integration.ae2.graph;

import java.lang.management.ManagementFactory;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Opt in with -Dgtlcore.cgse.profileBindings=true. One server-thread adapter lifetime,
 * including all capacity probes and the subset that led to an accepted push.
 * Only resolve() is timed. Cache invalidations also cover out-of-band revalidation.
 */
final class BindingProfile {

    private final LongSupplier allocated = allocationCounter();
    private final Map<String, Long> invalidations = new LinkedHashMap<>();
    private final Totals probes = new Totals();
    private final Totals successes = new Totals();
    long evicted;
    long fingerprints;
    private long startBytes, startNs;
    private long lastFingerprints, lastBytes, lastNs;

    void begin() {
        fingerprints = 0;
        startBytes = bytes();
        startNs = System.nanoTime();
    }

    void end() {
        lastNs = System.nanoTime() - startNs;
        long endBytes = bytes();
        lastBytes = startBytes < 0 || endBytes < startBytes ? -1 : endBytes - startBytes;
        lastFingerprints = fingerprints;
        probes.add(lastFingerprints, lastNs, lastBytes);
    }

    void accepted() {
        successes.add(lastFingerprints, lastNs, lastBytes);
    }

    void invalidate(String reason) {
        invalidations.merge(reason, 1L, Long::sum);
    }

    // Never enable VM-wide allocation accounting for a diagnostic.
    private static LongSupplier allocationCounter() {
        try {
            if (ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean bean &&
                    bean.isThreadAllocatedMemorySupported() && bean.isThreadAllocatedMemoryEnabled())
                return bean::getCurrentThreadAllocatedBytes;
        } catch (RuntimeException | LinkageError unavailable) {
            // A stripped runtime or a restricted management interface still permits timing.
        }
        return null;
    }

    private long bytes() {
        try {
            return allocated == null ? -1 : allocated.getAsLong();
        } catch (RuntimeException | LinkageError unavailable) {
            return -1;
        }
    }

    @Override
    public String toString() {
        return "probes=" + probes + " accepted=" + successes + " per_accepted=" + successes.average() +
                " generation_evictions=" + evicted + " invalidations=" + invalidations;
    }

    private static final class Totals {

        private long count, fingerprints, nanos, bytes;

        void add(long calls, long time, long allocation) {
            count++;
            fingerprints += calls;
            nanos += time;
            bytes = bytes < 0 || allocation < 0 ? -1 : bytes + allocation;
        }

        String average() {
            if (count == 0) return "unavailable";
            return "{fingerprints=" + (double) fingerprints / count + ", resolve_ns=" + (double) nanos / count +
                    ", resolve_bytes=" + (bytes < 0 ? "unavailable" : (double) bytes / count) + "}";
        }

        @Override
        public String toString() {
            return "{count=" + count + ", fingerprints=" + fingerprints + ", resolve_ns=" + nanos +
                    ", resolve_bytes=" + (bytes < 0 ? "unavailable" : bytes) + "}";
        }
    }
}
