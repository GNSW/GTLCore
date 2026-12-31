// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Snapshot of one frozen suffix. Accepted outputs belong to the job, but
 * can pay a physical dispatch only after receipt. Outstanding external
 * transfers are neither owned nor evidence of a currently live emitter.
 * Consent to wait is an upper bound per key, never extra network stock.
 */
public record ReplanInventory<K>(Map<K, Long> held, Map<K, Long> inFlight,
                                  Map<K, BigInteger> external, Map<K, BigInteger> consent) {

    public ReplanInventory {
        held = GraphRecipe.amounts(held);
        inFlight = GraphRecipe.amounts(inFlight);
        external = ExactAmounts.copy(external);
        consent = ExactAmounts.copy(consent);
        for (var entry : consent.entrySet())
            if (entry.getValue().compareTo(external.getOrDefault(entry.getKey(), BigInteger.ZERO)) > 0)
                throw new IllegalArgumentException("Unauthorized replacement supply");
    }

    private long paid(K key) {
        return CheckedAmounts.add(held.getOrDefault(key, 0L), inFlight.getOrDefault(key, 0L));
    }

    Map<K, Long> availability(Map<K, Long> network, K excluded) {
        var balances = new LinkedHashMap<>(PlanningInventory.exactAmounts(network));
        if (excluded != null) balances.remove(excluded);
        consent.forEach((key, count) -> balances.merge(key, count, BigInteger::max));
        held.forEach((key, count) -> balances.merge(key, BigInteger.valueOf(count), BigInteger::add));
        inFlight.forEach((key, count) -> balances.merge(key, BigInteger.valueOf(count), BigInteger::add));
        return PlanningInventory.exactSnapshot(balances);
    }

    /** Freeze the one-transfer physical window after checking live emitters. */
    Quote<K> quote(Object owner, long epoch, long revision, GraphPlan<K> plan, Map<K, BigInteger> liveEmissions) {
        var wanted = new LinkedHashMap<K, Long>();
        var minimum = new LinkedHashMap<K, BigInteger>();
        var unpaid = new LinkedHashMap<K, BigInteger>();
        var physical = new LinkedHashMap<K, BigInteger>();
        for (var entry : plan.initialExact().entrySet()) {
            K key = entry.getKey();
            long funded = paid(key);
            var gap = entry.getValue().subtract(BigInteger.valueOf(funded));
            if (gap.signum() <= 0) continue;
            unpaid.put(key, gap);
            var need = gap.subtract(ExactAmounts.of(liveEmissions.getOrDefault(key, BigInteger.ZERO)));
            if (need.signum() <= 0) continue;
            physical.put(key, need);
            long space = Long.MAX_VALUE - funded;
            long pull = Math.min(space, ExactAmounts.capped(need));
            if (pull > 0) wanted.put(key, pull);
            var bound = need.subtract(consent.getOrDefault(key, BigInteger.ZERO));
            if (bound.signum() > 0) minimum.put(key, bound);
        }
        return new Quote<>(owner, epoch, revision, plan, wanted, minimum, unpaid, physical, consent);
    }

    /**
     * An optimistic transaction. A receipt, dispatch or abort invalidates it.
     * Wide obligations beyond the current window stay unreceived.
     */
    public static final class Quote<K> {
        final Object owner;
        final long epoch, revision;
        final GraphPlan<K> replacement;
        private final Map<K, Long> wanted;
        private final Map<K, BigInteger> minimum, unpaid, physical, permitted;

        private Quote(Object owner, long epoch, long revision, GraphPlan<K> replacement, Map<K, Long> wanted,
                      Map<K, BigInteger> minimum, Map<K, BigInteger> unpaid, Map<K, BigInteger> physical,
                      Map<K, BigInteger> permitted) {
            this.owner = owner;
            this.epoch = epoch;
            this.revision = revision;
            this.replacement = replacement;
            this.wanted = PlanningInventory.orderedCopy(wanted);
            this.minimum = PlanningInventory.orderedCopy(minimum);
            this.unpaid = unpaid;
            this.physical = physical;
            this.permitted = permitted;
        }

        public Map<K, Long> wanted() { return wanted; }
        /** Exact commitment including later windows, for storage simulation. */
        public Map<K, BigInteger> minimumExact() { return minimum; }

        boolean accepts(Map<K, Long> taken) {
            for (var e : taken.entrySet())
                if (e.getValue() < 0 || e.getValue() > wanted.getOrDefault(e.getKey(), 0L)) return false;
            for (var e : minimum.entrySet())
                if (taken.getOrDefault(e.getKey(), 0L) <
                        Math.min(wanted.getOrDefault(e.getKey(), 0L), ExactAmounts.capped(e.getValue()))) return false;
            return true;
        }

        Map<K, BigInteger> waiting(Map<K, Long> taken) {
            return outstanding(unpaid, taken, false);
        }

        Map<K, BigInteger> consent(Map<K, Long> taken) {
            return outstanding(physical, taken, true);
        }

        private Map<K, BigInteger> outstanding(Map<K, BigInteger> required, Map<K, Long> taken, boolean limit) {
            var result = new LinkedHashMap<K, BigInteger>();
            required.forEach((key, amount) -> {
                var left = amount.subtract(BigInteger.valueOf(taken.getOrDefault(key, 0L)));
                if (limit) left = left.min(permitted.getOrDefault(key, BigInteger.ZERO));
                if (left.signum() > 0) result.put(key, left);
            });
            return result;
        }
    }
}
