package org.gtlcore.gtlcore.integration.ae2.storagegraph;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntUnaryOperator;

/** Slot IDs are scoped to a proven physical container, not a face or a facade. */
public final class PhysicalItemSlotAccounting {

    private PhysicalItemSlotAccounting() {}

    public record SlotId(long domain, int index) {

        public SlotId {
            if (domain == 0 || index < 0) throw new IllegalArgumentException("Invalid physical slot");
        }
    }

    private record Entry<K>(K key, int amount) {}

    /** Only visible slots are offered. Duplicate observations must agree; never sum aliases. */
    public static final class Union<K> {

        private final Map<SlotId, Entry<K>> slots = new HashMap<>();

        public boolean observe(SlotId slot, K key, int count) {
            if (count <= 0) throw new IllegalArgumentException("Non-positive observation");
            Entry<K> next = new Entry<>(Objects.requireNonNull(key), count);
            Entry<K> previous = slots.putIfAbsent(slot, next);
            return previous == null || previous.equals(next);
        }

        public Map<K, Long> amounts() {
            Map<K, Long> result = new HashMap<>();
            for (Entry<K> entry : slots.values()) {
                result.merge(entry.key(), (long) entry.amount(), Math::addExact);
            }
            return result;
        }
    }

    /** One SIMULATE operation. Insert and extract retain independent budgets, like the existing AE ledger. */
    public static final class Ledger<K> {

        private final Map<SlotId, Entry<K>> extracted = new HashMap<>();
        private final Map<SlotId, Entry<K>> inserted = new HashMap<>();

        /**
         * Native probe returns the accepted count for the given request, against unchanged physical state.
         * Supported only for proven vanilla slots with monotonic amount-limited capacity and stable mapping.
         * Never use for arbitrary modded handlers, voiding or stateful/rate-limited simulation.
         */
        public int apply(SlotId slot, K key, int requested, boolean insert, IntUnaryOperator nativeProbe) {
            if (requested <= 0) return 0;
            Objects.requireNonNull(key);
            Map<SlotId, Entry<K>> table = insert ? inserted : extracted;
            Entry<K> previous = table.get(slot);
            // An empty physical slot virtually claimed by X cannot also accept Y.
            // A changed extraction key inside one simulation is likewise not a proven stable slot.
            if (previous != null && !previous.key().equals(key)) return 0;
            int used = previous == null ? 0 : previous.amount();
            int probe = (int) Math.min(Integer.MAX_VALUE, (long) requested + used);
            int available = nativeProbe.applyAsInt(probe);
            // Standard vanilla wrappers obey this contract. Fail closed if it changes.
            if (available < 0 || available > probe) return 0;
            int got = Math.max(0, Math.min(requested, available - used));
            if (got > 0) table.put(slot, new Entry<>(key, used + got));
            return got;
        }
    }
}
