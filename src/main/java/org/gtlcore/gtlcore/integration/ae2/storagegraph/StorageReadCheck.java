package org.gtlcore.gtlcore.integration.ae2.storagegraph;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;

import java.util.Set;

/** Immutable part of a published inventory that needs a server-side extraction probe. */
public record StorageReadCheck(boolean incomplete, Set<AEKey> keys) {

    public static final StorageReadCheck NONE = new StorageReadCheck(false, Set.of());
    private static final StorageReadCheck ALL = new StorageReadCheck(true, Set.of());
    private static final ThreadLocal<Sample> ACTIVE = new ThreadLocal<>();

    public StorageReadCheck {
        keys = Set.copyOf(keys);
    }

    public boolean required(AEKey key) {
        return incomplete || keys.contains(key);
    }

    public boolean any() {
        return incomplete || !keys.isEmpty();
    }

    private static final class Sample {

        final KeyCounter target;
        StorageReadCheck check = ALL;

        Sample(KeyCounter target) {
            this.target = target;
        }
    }

    /** Scope metadata to AE2's actual output, not to unrelated reads performed by callbacks. */
    public static StorageReadCheck capture(KeyCounter target, Runnable refresh) {
        Sample outer = ACTIVE.get();
        Sample sample = new Sample(target);
        ACTIVE.set(sample);
        try {
            refresh.run();
            return sample.check;
        } finally {
            if (outer == null) ACTIVE.remove();
            else ACTIVE.set(outer);
        }
    }

    static void record(KeyCounter out, boolean incomplete, KeyCounter opaque) {
        Sample sample = ACTIVE.get();
        if (sample == null || sample.target != out) return;
        sample.check = incomplete ? ALL : opaque == null ? NONE : new StorageReadCheck(false, opaque.keySet());
    }
}
