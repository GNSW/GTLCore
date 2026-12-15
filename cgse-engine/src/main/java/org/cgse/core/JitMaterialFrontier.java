// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;

/**
 * Dispatch from a compressed witness by material, independent of its loop syntax.
 * Moving a funded run earlier can hurt an earlier reader of the same input, or
 * take output space needed by an earlier writer. Maintain the original order
 * on just those contested resources. Pay at most up to the next competing
 * occurrence. All other runs commute subject to actual stock and headroom.
 *
 * One entry per binding at a contested port, never one entry per firing.
 * The original word remains the recovery certificate. Removing each binding's
 * paid prefix leaves exactly the uncommitted witness, including partial grants.
 */
final class JitMaterialFrontier<K> {
    private static final BigInteger MAX = BigInteger.valueOf(Long.MAX_VALUE);
    private static final class Port {
        final List<String> readers = new ArrayList<>(), writers = new ArrayList<>();
        BigInteger need = BigInteger.ZERO, made = BigInteger.ZERO;
        boolean consumes;
    }

    private static final class Claim {
        final TreeMap<BigInteger, String> next = new TreeMap<>();
        // Virtual reads may pass each other. Physical payments, including
        // tools returned later, must stay on their own side of each read.
        TreeMap<BigInteger, String> reads;

        boolean readsFirst() {
            return reads != null && !reads.isEmpty() && (next.isEmpty() || reads.firstKey().compareTo(next.firstKey()) < 0);
        }
    }

    private final class Binding {
        final String id;
        final List<Claim> claims = new ArrayList<>();
        final List<Claim> reads = new ArrayList<>();
        BigInteger next, paid = BigInteger.ZERO;
        boolean parked;

        Binding(String id) { this.id = id; }

        boolean blocked() {
            for (var claim : claims) if (claim.readsFirst() || !claim.next.firstKey().equals(next)) return true;
            for (var claim : reads) if (!claim.next.isEmpty() && claim.next.firstKey().compareTo(next) < 0) return true;
            return false;
        }
    }

    private final PlanStep witness;
    private final Map<String, BigInteger> paid = new HashMap<>();
    private final Map<String, Binding> bindings = new HashMap<>();
    private final JitRunPositions positions;
    private final Map<String, Wave> waves = new HashMap<>();
    private final JitOptimizer<K> optimizer;

    // Templates may improve the transfer size of a regular subprogram.
    // They do not own a cursor or impose an execution order. A short grant
    // leaves every other binding independently eligible.
    private final class Wave {
        final JitOptimizer.Slot<K> slot;
        final long turns;
        int remaining;
        long suggested;
        boolean started;

        Wave(JitOptimizer.Slot<K> slot, long turns, long suggested, int remaining) {
            this.slot = slot;
            this.turns = turns;
            this.suggested = suggested;
            this.remaining = remaining;
        }

        long size(ToLongFunction<K> forecast, long ceiling) {
            if (!started) {
                if (slot.proof != null) suggested = slot.proof.limit(turns, forecast, ceiling);
                started = true;
            }
            return suggested;
        }
    }

    JitMaterialFrontier(PlanStep witness, Map<String, BigInteger> counts, Map<String, GraphRecipe<K>> recipes,
                        ToLongFunction<K> forecast, JitOptimizer<K> optimizer) {
        this.witness = witness;
        this.optimizer = optimizer;
        var ports = new HashMap<K, Port>();
        counts.forEach((id, n) -> {
            var recipe = recipes.get(id);
            recipe.inputs().forEach((key, amount) -> {
                var port = ports.computeIfAbsent(key, ignored -> new Port());
                port.readers.add(id);
                port.need = port.need.add(n.multiply(BigInteger.valueOf(amount)));
                port.consumes |= amount > recipe.outputs().getOrDefault(key, 0L);
            });
            recipe.executionOutputs().forEach((key, amount) -> {
                var port = ports.computeIfAbsent(key, ignored -> new Port());
                port.writers.add(id);
                port.made = port.made.add(n.multiply(BigInteger.valueOf(amount)));
            });
        });
        ports.forEach((key, port) -> {
            if (port.consumes && port.readers.size() > 1 &&
                    port.need.compareTo(BigInteger.valueOf(forecast.applyAsLong(key))) > 0)
                track(port.readers, id -> {
                    var recipe = recipes.get(id);
                    return recipe.inputs().get(key).equals(recipe.reusableInputs().get(key)) &&
                            !recipe.executionOutputs().containsKey(key);
                });
            if (port.writers.size() > 1 && port.made.compareTo(MAX.subtract(
                    BigInteger.valueOf(forecast.applyAsLong(key)))) > 0)
                track(port.writers, id -> false);
        });
        positions = bindings.isEmpty() ? null : new JitRunPositions(witness, bindings.keySet());
        bindings.forEach((id, binding) -> {
            binding.next = positions.position(id, BigInteger.ZERO);
            for (var claim : binding.claims) claim.next.put(binding.next, id);
            for (var claim : binding.reads) claim.reads.put(binding.next, id);
        });
        var roots = witness instanceof PlanStep.Sequence s ? s.children() : List.of(witness);
        for (var step : roots) if (step instanceof PlanStep.Repeat r && r.times() > 1 &&
                r.body() instanceof PlanStep.Sequence body && body.children().size() > 1 &&
                !JitPeriodTemplate.supports(body, recipes)) {
            prepareWave(body, r.times(), counts, recipes, ports, forecast, optimizer);
        }
    }

    private void prepareWave(PlanStep.Sequence body, long turns, Map<String, BigInteger> counts,
                             Map<String, GraphRecipe<K>> recipes, Map<K, Port> ports,
                             ToLongFunction<K> forecast, JitOptimizer<K> optimizer) {
        var ids = new java.util.HashSet<String>();
        for (var child : body.children()) {
            if (!(child instanceof PlanStep.Batch batch) || batch.runs() != 1 ||
                    !BigInteger.valueOf(turns).equals(counts.get(batch.recipe())) || !ids.add(batch.recipe())) return;
        }
        var supplied = new java.util.HashSet<K>();
        long width = turns;
        for (var child : body.children()) {
            var batch = (PlanStep.Batch) child;
            var recipe = recipes.get(batch.recipe());
            if (!recipe.configurationInputs().isEmpty()) return;
            for (var e : recipe.inputs().entrySet()) {
                var key = e.getKey();
                var port = ports.get(key);
                if (supplied.contains(key) || port.writers.isEmpty()) continue;
                // Only private, conserved feedback has a stable wave width.
                // Allow growth and outside supply to fill every new grant
                // from live stock instead of fixing the first turn's size.
                if (!port.made.equals(port.need) || port.writers.size() != 1 ||
                        port.readers.size() != 1 || !ids.contains(port.writers.get(0))) return;
                long stock = forecast.applyAsLong(key) / e.getValue();
                if (stock > 0) width = Math.min(width, stock);
            }
            supplied.addAll(recipe.executionOutputs().keySet());
        }
        var wave = new Wave(optimizer.register(body, turns), turns, width, ids.size());
        for (String id : ids) waves.put(id, wave);
    }

    private void track(List<String> participants, Predicate<String> readOnly) {
        var claim = new Claim();
        for (String id : participants) {
            var binding = bindings.computeIfAbsent(id, Binding::new);
            if (readOnly.test(id)) {
                if (claim.reads == null) claim.reads = new TreeMap<>();
                binding.reads.add(claim);
            } else binding.claims.add(claim);
        }
    }

    boolean ready(String id) {
        var binding = bindings.get(id);
        if (binding == null) return true;
        binding.parked = binding.blocked();
        return !binding.parked;
    }

    long limit(String id, long requested, ToLongFunction<K> forecast, long ceiling) {
        var wave = waves.get(id);
        if (wave != null) requested = Math.min(requested, wave.size(forecast, ceiling));
        var binding = bindings.get(id);
        if (binding == null || requested < 2) return requested;
        BigInteger stop = null;
        for (var claim : binding.claims) {
            var next = claim.next.higherKey(binding.next);
            if (next != null && (stop == null || next.compareTo(stop) < 0)) stop = next;
            if (claim.reads != null && !claim.reads.isEmpty())
                stop = stop == null ? claim.reads.firstKey() : stop.min(claim.reads.firstKey());
        }
        for (var claim : binding.reads) if (!claim.next.isEmpty())
            stop = stop == null ? claim.next.firstKey() : stop.min(claim.next.firstKey());
        if (stop == null) return requested;
        long lo = 1, hi = requested;
        // Often only one run is ahead of the other binding in a repeated word.
        if (positions.position(id, binding.paid.add(BigInteger.ONE)).compareTo(stop) >= 0) return 1;
        if (positions.position(id, binding.paid.add(BigInteger.valueOf(hi - 1))).compareTo(stop) < 0) return hi;
        while (hi - lo > 1) {
            long mid = lo + (hi - lo) / 2;
            if (positions.position(id, binding.paid.add(BigInteger.valueOf(mid - 1))).compareTo(stop) < 0)
                lo = mid;
            else hi = mid;
        }
        return lo;
    }

    void accepted(String id, long runs, boolean finished, Consumer<String> wake) {
        if (finished) {
            var wave = waves.remove(id);
            if (wave != null && --wave.remaining == 0) optimizer.retire(wave.slot);
        }
        var n = paid.merge(id, BigInteger.valueOf(runs), BigInteger::add);
        var binding = bindings.get(id);
        if (binding == null) return;
        binding.paid = n;
        var previous = binding.next;
        if (!finished) binding.next = positions.position(id, n);
        for (var claim : binding.claims) {
            claim.next.remove(previous);
            if (!finished) claim.next.put(binding.next, id);
        }
        for (var claim : binding.reads) {
            claim.reads.remove(previous);
            if (!finished) claim.reads.put(binding.next, id);
        }
        for (var claim : binding.claims) {
            if (claim.readsFirst()) {
                // Only a payment can expose another group of readers. A
                // partial read never rescans the other members of its group.
                var readers = claim.next.isEmpty() ? claim.reads : claim.reads.headMap(claim.next.firstKey());
                for (String reader : readers.values()) wakeIfReady(reader, wake);
            } else if (!claim.next.isEmpty()) wakeIfReady(claim.next.firstEntry().getValue(), wake);
        }
        for (var claim : binding.reads) if (!claim.next.isEmpty() && !claim.readsFirst())
            wakeIfReady(claim.next.firstEntry().getValue(), wake);
    }

    private void wakeIfReady(String id, Consumer<String> wake) {
        var binding = bindings.get(id);
        if (binding.parked && !binding.blocked()) {
            binding.parked = false;
            wake.accept(id);
        }
    }

    PlanStep snapshot() { return JitResidualWord.remove(witness, paid); }
}
