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
 * take output space needed by an earlier writer. Order writers until all
 * remaining production fits, and keep mixed read/use arcs in order. Ordinary
 * consumers can run together once their entire prefix is covered. Dispatch
 * still requires the actual inputs and output space.
 *
 * One entry per binding at a contested port, never one entry per firing.
 * The original word remains the recovery certificate. Removing each binding's
 * paid prefix leaves exactly the uncommitted witness, including partial grants.
 */
final class JitMaterialFrontier<K> {
    private static final class Port {
        final List<String> readers = new ArrayList<>(1), writers = new ArrayList<>(1);
        boolean consumes, configured;
    }

    // The number of distinct consumers never grows after compilation.
    // For short queues move references in place instead of replacing
    // tree entries on each paid run. Wide forks keep logarithmic updates.
    private static final class Ranks {
        // Above this size the linear shift costs more than a tree
        // update on wide, round-robin feedback workloads.
        private static final int INLINE = 8;
        private final Binding[] items;
        private final TreeMap<BigInteger, Binding> tree;
        private int size;

        Ranks(int width) {
            items = width <= INLINE ? new Binding[width] : null;
            tree = items == null ? new TreeMap<>() : null;
        }

        boolean isEmpty() { return items == null ? tree.isEmpty() : size == 0; }
        BigInteger firstKey() { return items == null ? tree.firstKey() : items[0].next; }
        Binding first() { return items == null ? tree.firstEntry().getValue() : items[0]; }

        BigInteger higherKey(BigInteger at) {
            if (items == null) return tree.higherKey(at);
            for (int i = 0; i < size; i++) if (items[i].next.compareTo(at) > 0) return items[i].next;
            return null;
        }

        void add(Binding binding) {
            if (items == null) {
                tree.put(binding.next, binding);
                return;
            }
            int i = size++;
            while (i > 0 && items[i - 1].next.compareTo(binding.next) > 0) {
                items[i] = items[i - 1];
                i--;
            }
            items[i] = binding;
        }

        void advance(Binding binding, BigInteger previous, boolean finished) {
            if (items == null) {
                tree.remove(previous);
                if (!finished) tree.put(binding.next, binding);
                return;
            }
            // A grant moves this binding to the right or removes it.
            int i = 0;
            while (items[i] != binding) i++;
            while (i + 1 < size && (finished || items[i + 1].next.compareTo(binding.next) < 0)) {
                items[i] = items[i + 1];
                i++;
            }
            if (finished) items[--size] = null;
            else items[i] = binding;
        }
    }

    private static final class Claim {
        final Ranks next;
        // Virtual reads may pass each other. Physical payments, including
        // tools returned later, must stay on their own side of each read.
        TreeMap<BigInteger, String> reads;
        JitRunPositions.Material material;
        JitRunPositions.Cursor supply;
        long initial;
        BigInteger unpaid;

        Claim(int width) { next = new Ranks(width); }

        // Every admitted out-of-order debit is within a prefix for which
        // the gross bill (including itself) has been met by initial stock
        // and confirmed production. Earlier consumers retain their shares
        // regardless of the dispatch order. Supply is cumulative, so this
        // prefix can only grow. An unconfirmed dispatch funds nothing.
        boolean covered(BigInteger at) {
            return material != null && (unpaid == null || at.compareTo(unpaid) < 0);
        }

        BigInteger stop(BigInteger at) {
            if (covered(at)) {
                if (unpaid == null) return null;
                if (!next.firstKey().equals(at)) return unpaid;
                // The head can also take its ordinary contiguous span.
                var competitor = next.higherKey(at);
                return competitor == null ? null : unpaid.max(competitor);
            }
            var competitor = next.higherKey(at);
            if (reads == null || reads.isEmpty()) return competitor;
            return competitor == null ? reads.firstKey() : competitor.min(reads.firstKey());
        }

        boolean readsFirst() {
            return reads != null && !reads.isEmpty() && (next.isEmpty() || reads.firstKey().compareTo(next.firstKey()) < 0);
        }
    }

    private static final class Binding {
        final String id;
        List<Claim> claims = List.of(), reads = List.of();
        List<Credit> credits = List.of();
        BigInteger next;
        JitRunPositions.Cursor paid;
        // The stop rank depends only on the witness and absolute offset.
        // For narrow ranks keep the unspent span, reduced at each grant.
        // For wider stops keep the absolute rank and subtract exactly.
        BigInteger cachedStop, wideEnd;
        long available;
        long largestGrant;
        boolean parked, feedsOther, sharedOutput, yielded;

        Binding(String id) { this.id = id; }

        boolean blocked() {
            for (int i = 0; i < claims.size(); i++) {
                var claim = claims.get(i);
                if (claim.covered(next)) continue;
                if (claim.readsFirst() || !claim.next.firstKey().equals(next)) return true;
            }
            for (int i = 0; i < reads.size(); i++) {
                var claim = reads.get(i);
                if (!claim.next.isEmpty() && claim.next.firstKey().compareTo(next) < 0) return true;
            }
            return false;
        }
    }

    private record Credit(Claim claim, long amount) {}

    // Only a parked binding can need an explicit wake. Still advance
    // all ranks and credit production when none is waiting.
    // The two ends of each branch share a single timing sample.
    private Map<K, JitPoolTiming.Leg<K>> deliveries = Map.of();
    private Map<K, JitPoolTiming.Fork> joins = Map.of();

    void trackDeliveries(JitPoolTiming<K> timing) {
        timing.deliveries(deliveries, joins);
    }

    private int waiters;
    private boolean hasPayments;
    private final PlanStep witness;
    private Map<K, Claim> writerOrder = Map.of();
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
        this(witness, counts, recipes, forecast, optimizer, Map.of());
    }

    JitMaterialFrontier(PlanStep witness, Map<String, BigInteger> counts, Map<String, GraphRecipe<K>> recipes,
                        ToLongFunction<K> forecast, JitOptimizer<K> optimizer,
                        Map<K, BigInteger> opening) {
        this.witness = witness;
        this.optimizer = optimizer;
        var ports = new HashMap<K, Port>();
        var credits = new HashMap<String, List<Credit>>();
        counts.forEach((id, n) -> {
            var recipe = recipes.get(id);
            recipe.inputs().forEach((key, amount) -> {
                var port = ports.computeIfAbsent(key, ignored -> new Port());
                port.readers.add(id);
                port.configured |= recipe.configurationInputs().containsKey(key);
                port.consumes |= amount > recipe.outputs().getOrDefault(key, 0L);
            });
            recipe.executionOutputs().forEach((key, amount) -> {
                var port = ports.computeIfAbsent(key, ignored -> new Port());
                port.writers.add(id);
            });
        });
        var charges = new HashMap<String, List<JitRunPositions.Debit>>();
        var meters = new ArrayList<Claim>();
        ports.forEach((key, port) -> {
            if (port.consumes && port.readers.size() > 1 &&
                    exceeds(key, port.readers, counts, recipes, false, forecast.applyAsLong(key))) {
                var claim = track(port.readers, id -> {
                    var recipe = recipes.get(id);
                    return recipe.inputs().get(key).equals(recipe.reusableInputs().get(key)) &&
                            !recipe.executionOutputs().containsKey(key);
                });
                // Only physical per-run withdrawals have an additive bill.
                // A reusable tool or a per-push configuration keeps its
                // existing read barrier and must not create fictitious funds.
                if (!port.configured && !port.writers.isEmpty()) {
                    if (port.writers.size() == 1) recordFork(key, port, ports, recipes, opening);
                    claim.material = new JitRunPositions.Material();
                    claim.initial = forecast.applyAsLong(key);
                    meters.add(claim);
                    for (var id : port.readers) {
                        var unit = BigInteger.valueOf(recipes.get(id).inputs().get(key));
                        charges.computeIfAbsent(id, k -> new ArrayList<>())
                                .add(new JitRunPositions.Debit(claim.material, unit));
                    }
                    for (var id : port.writers) {
                        long unit = recipes.get(id).executionOutputs().get(key);
                        credits.computeIfAbsent(id, k -> new ArrayList<>()).add(new Credit(claim, unit));
                    }
                }
            }
            if (port.writers.size() > 1 && exceeds(key, port.writers, counts, recipes,
                    true, Long.MAX_VALUE - forecast.applyAsLong(key))) {
                if (writerOrder.isEmpty()) writerOrder = new HashMap<>();
                writerOrder.put(key, track(port.writers, id -> false));
            }
        });
        positions = new JitRunPositions(witness, bindings.keySet(), charges);
        for (var claim : meters) {
            claim.supply = positions.cursor(claim.material);
            if (claim.initial != 0) claim.supply.credit(claim.initial, 1);
            claim.unpaid = claim.supply.next();
        }
        for (String id : counts.keySet()) {
            var binding = bindings.computeIfAbsent(id, Binding::new);
            for (var key : recipes.get(id).executionOutputs().keySet()) {
                var consumers = ports.get(key).readers;
                if (consumers.size() > 1 || !consumers.isEmpty() && !consumers.get(0).equals(id)) {
                    binding.feedsOther = true;
                    if (ports.get(key).writers.size() > 1) {
                        binding.sharedOutput = true;
                        break;
                    }
                }
            }
            binding.paid = positions.cursor(id);
            binding.credits = credits.getOrDefault(id, List.of());
            binding.next = binding.paid.next();
            for (var claim : binding.claims) claim.next.add(binding);
            for (var claim : binding.reads) claim.reads.put(binding.next, id);
        }
        var roots = witness instanceof PlanStep.Sequence s ? s.children() : List.of(witness);
        for (var step : roots) if (step instanceof PlanStep.Repeat r && r.times() > 1 &&
                r.body() instanceof PlanStep.Sequence body && body.children().size() > 1 &&
                !JitPeriodTemplate.supports(body, recipes)) {
            prepareWave(body, r.times(), counts, recipes, ports, forecast, optimizer);
        }
    }

    // Only contested ports need totals. All coefficients are positive,
    // so test each product against the remaining capacity before multiplying.
    // This also handles counts or totals larger than a signed long.
    private static <K> boolean exceeds(K key, List<String> ids, Map<String, BigInteger> counts,
                                       Map<String, GraphRecipe<K>> recipes, boolean output, long capacity) {
        for (String id : ids) {
            var n = counts.get(id);
            if (n.bitLength() > 63) return true;
            var recipe = recipes.get(id);
            long unit = (output ? recipe.executionOutputs() : recipe.inputs()).get(key);
            if (n.longValue() > capacity / unit) return true;
            capacity -= n.longValue() * unit;
        }
        return false;
    }

    // With one lot of startup stock, output of the join can release
    // several competing branches together. Follow private links to the
    // same join. A split or extra input ends the walk. Reusable tools
    // do not create another physical output or an ordering barrier.
    private void recordFork(K key, Port feed, Map<K, Port> ports,
                            Map<String, GraphRecipe<K>> recipes, Map<K, BigInteger> opening) {
        String join = feed.writers.get(0);
        var source = recipes.get(join);
        if (source.inputs().size() < 2 ||
                !BigInteger.valueOf(source.executionOutputs().get(key)).equals(opening.get(key))) return;
        var fork = new JitPoolTiming.Fork();
        for (String id : feed.readers) {
            var leg = recipes.get(id);
            K first = null;
            // A back edge would introduce a second producer, a second
            // ordinary input or the shared feed, all of which end the walk.
            while (leg != source && leg.executionOutputs().size() == 1 &&
                    leg.inputs().size() == leg.reusableInputs().size() + 1) {
                K output = leg.dispatch().outputs().get(0).key();
                Port next = ports.get(output);
                if (next.readers.size() != 1 || next.writers.size() != 1) break;
                leg = recipes.get(next.readers.get(0));
                if (leg.configurationInputs().containsKey(output)) break;
                if (first == null) first = output;
                if (leg != source) continue;
                if (deliveries.isEmpty()) deliveries = new HashMap<>();
                var route = new JitPoolTiming.Leg<>(first, fork);
                deliveries.put(first, route);
                deliveries.put(output, route);
                break;
            }
        }
        if (fork.width > 1) {
            if (joins.isEmpty()) joins = new HashMap<>();
            joins.put(key, fork);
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
                if (port.writers.size() != 1 || port.readers.size() != 1) return;
                String writer = port.writers.get(0);
                // Both recipes execute once per turn, so the common
                // repetition count cancels even for very large orders.
                if (!ids.contains(writer) || !e.getValue().equals(recipes.get(writer).executionOutputs().get(key))) return;
                long stock = forecast.applyAsLong(key) / e.getValue();
                if (stock > 0) width = Math.min(width, stock);
            }
            supplied.addAll(recipe.executionOutputs().keySet());
        }
        var wave = new Wave(optimizer.register(body, turns), turns, width, ids.size());
        for (String id : ids) waves.put(id, wave);
    }

    private Claim track(List<String> participants, Predicate<String> readOnly) {
        var claim = new Claim(participants.size());
        for (String id : participants) {
            var binding = bindings.computeIfAbsent(id, Binding::new);
            if (readOnly.test(id)) {
                if (claim.reads == null) claim.reads = new TreeMap<>();
                if (binding.reads.isEmpty()) binding.reads = new ArrayList<>(1);
                binding.reads.add(claim);
            } else {
                if (binding.claims.isEmpty()) binding.claims = new ArrayList<>(1);
                binding.claims.add(claim);
            }
        }
        return claim;
    }

    // Give each alternative writer a chance to start before another
    // source fills the shared route repeatedly. One grant is enough.
    boolean unstartedWriter(String id) {
        var binding = bindings.get(id);
        return binding.sharedOutput && binding.largestGrant == 0;
    }

    // Keep sinks and partially funded lots in the FIFO rotation. A
    // priority boost for an intermediate firing can unlock another job
    // stage, but dispatching it in fragments can cost multiple grants.
    boolean priorityLot(String id, long requested, long remaining) {
        var binding = bindings.get(id);
        if (!binding.feedsOther) return false;
        if (requested >= remaining || requested >= binding.largestGrant) return true;
        // Uncontested inputs can gather without delaying a sibling.
        // A paid head, however, can itself be blocking later claims.
        if (binding.next == null) return false;
        for (int i = 0; i < binding.claims.size(); i++) {
            var claim = binding.claims.get(i);
            if (claim.material != null && !binding.next.equals(claim.next.firstKey())) return false;
        }
        return true;
    }

    // When a pool actually opens, reconsider one ready producer before
    // a sink. A sink can yield at most once until it gets a real grant.
    boolean yieldToProducer(String sink, GraphRecipe<K> producer, long remaining, ToLongFunction<K> held) {
        var current = bindings.get(sink);
        var next = bindings.get(producer.id());
        if (current.yielded || current.feedsOther || !next.feedsOther) return false;
        long goal = Math.min(remaining, Math.max(1, next.largestGrant));
        var inputs = producer.dispatch().inputs();
        for (int i = 0; i < inputs.size(); i++) {
            var input = inputs.get(i);
            long stock = held.applyAsLong(input.key());
            if (stock < input.amount()) return false;
            long variable = input.amount() - input.fixed();
            if (variable > 0 && (stock - input.fixed()) / variable < goal) return false;
        }
        if (span(producer.id(), goal) < goal) return false;
        current.yielded = true;
        return true;
    }

    boolean ready(String id) {
        var binding = bindings.get(id);
        if (binding == null || binding.next == null) return true;
        boolean blocked = binding.blocked();
        if (blocked != binding.parked) {
            binding.parked = blocked;
            waiters += blocked ? 1 : -1;
        }
        return !blocked;
    }

    long limit(String id, long requested, ToLongFunction<K> forecast, long ceiling) {
        var wave = waves.get(id);
        if (wave != null) requested = Math.min(requested, wave.size(forecast, ceiling));
        return span(id, requested);
    }

    // Testing an alternate binding must not start its periodic wave.
    // Only the selected binding runs the wave and host preflight.
    private long span(String id, long requested) {
        var binding = bindings.get(id);
        if (binding == null || binding.next == null || requested < 2) return requested;
        BigInteger stop = null;
        for (int i = 0; i < binding.claims.size(); i++) {
            var claim = binding.claims.get(i);
            var next = claim.stop(binding.next);
            if (next != null && (stop == null || next.compareTo(stop) < 0)) stop = next;
        }
        for (int i = 0; i < binding.reads.size(); i++) {
            var claim = binding.reads.get(i);
            if (!claim.next.isEmpty()) stop = stop == null ? claim.next.firstKey() : stop.min(claim.next.firstKey());
        }
        if (stop == null) return requested;
        if (!stop.equals(binding.cachedStop)) {
            binding.cachedStop = stop;
            if (stop.bitLength() <= 63) binding.available = binding.paid.span(stop.longValue());
            else binding.wideEnd = positions.before(id, stop);
        }
        if (stop.bitLength() <= 63) return Math.min(requested, binding.available);
        var span = binding.wideEnd.subtract(binding.paid.exact());
        return span.bitLength() > 63 ? requested : Math.min(requested, span.longValue());
    }

    void accepted(String id, long runs, boolean finished, Consumer<String> wake) {
        if (finished) {
            var wave = waves.remove(id);
            if (wave != null && --wave.remaining == 0) optimizer.retire(wave.slot);
        }
        var binding = bindings.get(id);
        binding.paid.credit(runs, 1);
        hasPayments = true;
        binding.yielded = false;
        binding.largestGrant = Math.max(binding.largestGrant, runs);
        var outputs = binding.credits;
        for (int i = 0; i < outputs.size(); i++) supply(outputs.get(i), runs, wake);
        if (binding.next == null) return;
        binding.available = Math.max(0, binding.available - runs);
        var previous = binding.next;
        if (!finished) binding.next = binding.paid.next();
        for (int i = 0; i < binding.claims.size(); i++) {
            var claim = binding.claims.get(i);
            claim.next.advance(binding, previous, finished);
        }
        for (int i = 0; i < binding.reads.size(); i++) {
            var claim = binding.reads.get(i);
            claim.reads.remove(previous);
            if (!finished) claim.reads.put(binding.next, id);
        }
        if (waiters == 0) return;
        for (int i = 0; i < binding.claims.size(); i++) {
            var claim = binding.claims.get(i);
            if (claim.readsFirst()) {
                // Only a payment can expose another group of readers. A
                // partial read never rescans the other members of its group.
                var readers = claim.next.isEmpty() ? claim.reads : claim.reads.headMap(claim.next.firstKey());
                for (String reader : readers.values()) wakeIfReady(bindings.get(reader), wake);
            } else if (!claim.next.isEmpty()) wakeIfReady(claim.next.first(), wake);
        }
        for (int i = 0; i < binding.reads.size(); i++) {
            var claim = binding.reads.get(i);
            if (!claim.next.isEmpty() && !claim.readsFirst()) wakeIfReady(claim.next.first(), wake);
        }
    }

    boolean waitingForSpace() { return !writerOrder.isEmpty(); }

    void freeSpace(K key, Predicate<K> fits, Consumer<String> wake) {
        var claim = writerOrder.get(key);
        if (claim == null || !fits.test(key)) return;
        writerOrder.remove(key);
        // Nothing can increase the certified total: a dispatch replaces
        // unissued output with an equal liability, and a receipt replaces
        // that liability with stock. Drop only this writer-order constraint.
        var ranks = claim.next;
        if (ranks.items == null) {
            for (var binding : ranks.tree.values()) release(binding, claim, wake);
        } else {
            for (int i = 0; i < ranks.size; i++) release(ranks.items[i], claim, wake);
        }
    }

    private void release(Binding binding, Claim claim, Consumer<String> wake) {
        binding.claims.remove(claim);
        wakeIfReady(binding, wake);
    }

    private void supply(Credit credit, long count, Consumer<String> wake) {
        var claim = credit.claim;
        var previous = claim.unpaid;
        if (previous == null) return;
        claim.supply.credit(count, credit.amount);
        claim.unpaid = claim.supply.next();
        if (waiters == 0 || previous.equals(claim.unpaid) || claim.next.isEmpty()) return;
        // Visit only bindings whose next withdrawal just became covered.
        // Physical stock checks still subscribe to real receipts if needed.
        // Both representations visit newly covered bindings in ascending
        // witness order, regardless of their priority in the machine queue.
        var ranks = claim.next;
        if (ranks.items == null) {
            var released = claim.unpaid == null ? ranks.tree.tailMap(previous)
                    : ranks.tree.subMap(previous, claim.unpaid);
            for (var binding : released.values()) wakeIfReady(binding, wake);
        } else {
            for (int i = 0; i < ranks.size; i++) {
                var binding = ranks.items[i];
                if (!claim.covered(binding.next)) break;
                if (binding.next.compareTo(previous) >= 0) wakeIfReady(binding, wake);
            }
        }
    }

    private void wakeIfReady(Binding binding, Consumer<String> wake) {
        if (binding.parked && !binding.blocked()) {
            binding.parked = false;
            waiters--;
            wake.accept(binding.id);
        }
    }

    PlanStep snapshot() {
        if (!hasPayments) return witness;
        return JitResidualWord.remove(witness, bindings, binding -> binding.paid.exact());
    }
}
