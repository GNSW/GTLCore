package org.gtlcore.gtlcore.utils;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Core-side replacement for the Lazy.of wrapper in GTLAdditions' GTFluidMixin.
 * Keeps only non-null results so a supplier that is not ready yet can be retried later.
 */
public final class MemoizedSupplier<T> implements Supplier<T> {

    private final Supplier<? extends T> delegate;
    private volatile T value;

    public MemoizedSupplier(Supplier<? extends T> delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public T get() {
        T cached = this.value;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            cached = this.value;
            if (cached != null) {
                return cached;
            }
            T resolved = this.delegate.get();
            if (resolved != null) {
                this.value = resolved;
            }
            return resolved;
        }
    }
}
