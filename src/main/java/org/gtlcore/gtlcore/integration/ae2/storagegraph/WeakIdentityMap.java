package org.gtlcore.gtlcore.integration.ae2.storagegraph;

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/** Narrow weak identity registry: values must not strongly reference their keys. */
public final class WeakIdentityMap<K, V> {

    private final ReferenceQueue<K> queue = new ReferenceQueue<>();
    private final HashMap<IdentityRef<K>, V> entries = new HashMap<>();

    private static final class IdentityRef<K> extends WeakReference<K> {

        private final int hash;

        private IdentityRef(K key, ReferenceQueue<K> queue) {
            super(Objects.requireNonNull(key), queue);
            this.hash = System.identityHashCode(key);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof IdentityRef<?> other)) {
                return false;
            }
            K referent = get();
            return referent != null && referent == other.get();
        }
    }

    private void drain() {
        for (Reference<? extends K> ref; (ref = queue.poll()) != null;) {
            entries.remove(ref);
        }
    }

    public synchronized V get(K key) {
        drain();
        if (key == null) {
            return null;
        }
        try {
            return entries.get(new IdentityRef<>(key, null));
        } finally {
            Reference.reachabilityFence(key);
        }
    }

    public synchronized V getOrDefault(K key, V fallback) {
        V value = get(key);
        return value == null ? fallback : value;
    }

    public synchronized boolean containsKey(K key) {
        return get(key) != null;
    }

    public synchronized V put(K key, V value) {
        drain();
        try {
            return entries.put(new IdentityRef<>(key, queue), Objects.requireNonNull(value));
        } finally {
            Reference.reachabilityFence(key);
        }
    }

    public synchronized V remove(K key) {
        drain();
        if (key == null) {
            return null;
        }
        try {
            return entries.remove(new IdentityRef<>(key, null));
        } finally {
            Reference.reachabilityFence(key);
        }
    }

    public synchronized List<V> values() {
        drain();
        List<V> live = new ArrayList<>();
        entries.forEach((key, value) -> {
            if (key.get() != null) {
                live.add(value);
            }
        });
        return live;
    }

    public synchronized int size() {
        drain();
        entries.keySet().removeIf(key -> key.get() == null);
        return entries.size();
    }

    public synchronized void clear() {
        entries.clear();
        drain();
    }
}
