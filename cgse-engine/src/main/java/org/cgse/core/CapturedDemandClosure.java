// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.cgse.core.PlanningBudget.Operation.SCAN;

/**
 * A demand is the minimum initial inventory of one concrete suffix. Prefixing
 * a firing gives inputs + max(0, demand - outputs), component by component.
 * The map is monotone, so a smaller requirement subsumes every predecessor of
 * a larger one. Keep the chosen path, not a catalog of substituted recipes.
 *
 * Only ordinary material slots are admitted here. Failure to encode any
 * transition or to close the antichain transfers no negative conclusion.
 * Every word is restored from the original domains and replayed by the owner.
 */
final class CapturedDemandClosure<K> implements AutoCloseable, PlanningBudget.Parked, PlanningBudget.Reclaimable {
    static final class Action {
        int entry;
        long output, useful, fixed, inputs;
        long[] requires;
        final List<long[]> slots = new ArrayList<>();
    }

    private static final class Node {
        final long demand, ordinal;
        final int entry;
        final Node next;
        boolean retired;

        Node(long demand, int entry, long ordinal, Node next) {
            this.demand = demand;
            this.entry = entry;
            this.ordinal = ordinal;
            this.next = next;
        }
    }

    private final List<CapturedCatalog.Entry<K>> entries;
    private final Set<Integer> domain;
    private final Map<K, List<Integer>> producers;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final K target;
    private final long amount;
    private AnytimeQueue.Turn turn;
    private boolean attained, pressure;

    // The exchange and priced-route constructors return only after all
    // componentwise lower bounds are met. A positive bill there needs no
    // further local stock search. This is not a replayable capture proof.
    boolean attained() { return attained && inactive == null; }
    boolean pressured() { return pressure; }
    // A threshold scan can stop while retiring dominated suffixes. Resume
    // at the exact node and free position rather than dropping this offer.
    private Block scan, room;
    private Node suffix;
    private final PlanningBudget.Meter cost = new PlanningBudget.Meter();
    private final PlanningBudget budget;
    private final Map<K, Integer> lanes = new HashMap<>();
    private final List<K> keys = new ArrayList<>();
    private final List<Action> actions = new ArrayList<>();
    // A lane needs a payload bit and a carry guard. External inputs
    // have zero cost in this projection and never own a lane.
    static final int MAX_LANES = Long.SIZE / 2;
    private final long[] unit = new long[MAX_LANES], follows = new long[MAX_LANES];
    private final ArrayDeque<Node> pending = new ArrayDeque<>();
    private final ArrayDeque<Node> fundedNext = new ArrayDeque<>();
    private final List<CapturedFlowAllocation.Variant> path = new ArrayList<>();
    private final Map<K, BigInteger> loans = new LinkedHashMap<>();
    private Set<Integer> inactive;
    private Iterator<Integer> cursor;
    private int laneBits, phase, action, slot, option, source, count, used;
    private long guard, mask, ones, held, raw, cyclic, totalMemory, targetBit;
    private long reached, opening, previous, funded, inventory, before;
    private boolean terminalWinner, onlyFunded;
    private int scanning;
    private PricedRoutes routes;
    private CapturedExchangeCover<K> exchange;
    private boolean batchedOnly;

    private long[] costs, ordinals, nextCosts, nextOrdinals;
    private int countCosts, countNext;
    private Node current, winner, writing;
    private Action firing;
    private boolean done, overflow, sinkOnly;
    private long columns, terminalWork = Long.MAX_VALUE;
    private long stockUnits, ceiling = Long.MAX_VALUE;
    private boolean conserves = true;
    private Block head;
    private static final long SEEN_BYTES = 32L + 1024 * Long.BYTES;
    private long[] seen;

    CapturedDemandClosure(List<CapturedCatalog.Entry<K>> entries, Set<Integer> domain,
            Map<K, List<Integer>> producers, Map<K, Long> stock, Set<K> external, K target,
            long amount, PlanningBudget budget) {
        this.entries = entries;
        this.domain = domain;
        this.producers = producers;
        this.stock = stock;
        this.external = external;
        this.target = target;
        this.amount = amount;
        this.budget = budget;
        cursor = domain.iterator();
        if (!reserve(4096)) done = true;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) { pressure = true; return false; }
        totalMemory += bytes;
        return true;
    }

    private void release(long bytes) {
        budget.release(bytes);
        totalMemory -= bytes;
    }

    boolean parkable() { return !done && turn == null && path.isEmpty(); }

    // The bit-sliced antichain still resolves exact duplicates. The
    // direct-mapped hit cache has no bearing on reachable suffixes.
    private void dropCache() {
        seen = null;
        release(SEEN_BYTES);
    }

    @Override public void trim(long request, PlanningBudget.Pressure level) {
        if (level == PlanningBudget.Pressure.CACHE && seen != null) dropCache();
    }

    @Override public boolean releaseFor(long shortage) {
        if (!parkable() || shortage <= 0 || shortage > totalMemory) return false;
        if (seen != null && shortage <= SEEN_BYTES) {
            dropCache();
            return true;
        }
        long released = totalMemory;
        pressure = true;
        close();
        budget.note("demand_closure", "demand_evicted; shortage=" + shortage + "; released=" + released);
        return true;
    }

    boolean step() { return step(null); }

    boolean step(AnytimeQueue.Turn visit) {
        try (var active = cost.enter(budget); var live = budget.retained(this)) {
            turn = visit;
            return advance();
        } finally {
            turn = null;
        }
    }

    private boolean advance() {
        for (int i = 0; i < 32 && !done; i++) {
            if (i != 0 && turn != null && turn.yielded()) return false;
            if (phase < 2) {
                if (cursor.hasNext()) {
                    int entry = cursor.next();
                    if (phase != 0 && inactive != null && inactive.contains(entry)) {
                        budget.compilationCheck();
                        continue;
                    }
                    var r = entries.get(entry).recipe();
                    if (!(phase == 0 ? index(entry, r) : compile(entry, r))) return end("domain");
                } else if (phase++ == 0) {
                    if (!pack()) return end("capacity");
                    cursor = domain.iterator();
                } else if (!start()) return done || end("ineligible");
            } else if (phase == 2) {
                support();
            } else if (exchange != null) {
                if (exchange.step()) {
                    if (!exchange.path().isEmpty()) {
                        path.addAll(exchange.path());
                        loans.putAll(exchange.loans());
                    }
                    exchange.close();
                    exchange = null;
                    if (!path.isEmpty()) { attained = true; return end("exchange"); }
                    release(exchangeBytes());
                }
            } else if (routes != null) {
                if (routes.step()) {
                    routes = null;
                    if (path.isEmpty()) release(routeBytes());
                }
            } else if (suffix != null) insert(suffix.demand, suffix.entry, suffix.ordinal, scan, room);
            else if (batchedOnly) return end("batch_declined");
            else if (writing != null) {
                budget.check();
                if (writing.next == null) return end(loans.isEmpty() ? "funded" : "refill");
                path.add(new CapturedFlowAllocation.Variant(writing.entry, BigInteger.valueOf(writing.ordinal), BigInteger.ONE));
                writing = writing.next;
            } else {
                budget.operation(SCAN, 0);
                expand();
            }
        }
        return done;
    }

    private boolean index(int index, CapturedRecipe<K> r) {
        budget.compilationCheck();
        if (r.captureBounded()) return false;
        for (var input : r.inputs()) {
            if (input.multiplier() <= 0 || input.candidates().size() > 1 && input.multiplier() > 1 && r.mixed(input)) return false;
            for (var option : input.candidates()) {
                budget.compilationCheck();
                var item = option.stack();
                // A compulsory self-return with no stock and no other
                // source cannot be the first firing supplying that tool.
                // Retain all other actions in the funded-only probe.
                if (input.candidates().size() == 1 && !option.configuration() && option.family() == null &&
                        item.amount() > 0 && item.what().equals(option.remaining()) && !external.contains(item.what()) &&
                        PlanningInventory.exactAmount(stock, item.what()).signum() == 0) {
                    var sources = producers.get(item.what());
                    if ((sources == null || sources.size() == 1 && sources.get(0) == index) &&
                            reserve(inactive == null ? 256 : 96)) {
                        if (inactive == null) inactive = new java.util.HashSet<>();
                        inactive.add(index);
                        return true;
                    }
                }
                if (option.configuration() || option.reusable() || option.remaining() != null || option.family() != null ||
                        item.what().equals(target) || item.amount() <= 0 || item.amount() > Long.MAX_VALUE / input.multiplier())
                    return false;
                if (!observe(item.what(), item.amount() * input.multiplier())) return false;
            }
        }
        for (var item : r.outputs()) {
            budget.compilationCheck();
            if (item.amount() <= 0 || !observe(item.what(), item.amount())) return false;
        }
        return true;
    }

    private boolean observe(K key, long value) {
        if (external.contains(key)) return true;
        Integer lane = lanes.get(key);
        if (lane == null) {
            if (keys.size() == unit.length || !reserve(192)) return false;
            lanes.put(key, keys.size());
            unit[keys.size()] = value;
            keys.add(key);
        } else {
            long a = unit[lane];
            while (value != 0) { long t = a % value; a = value; value = t; }
            unit[lane] = a;
        }
        return true;
    }

    private boolean pack() {
        if (keys.size() < 2 || !lanes.containsKey(target)) return false;
        laneBits = Long.SIZE / keys.size();
        mask = (1L << (laneBits - 1)) - 1;
        for (int i = 0; i < keys.size(); i++) {
            budget.compilationCheck();
            int shift = laneBits * i;
            long bit = (mask + 1) << shift;
            guard |= bit;
            ones |= 1L << shift;
            K key = keys.get(i);
            if (key.equals(target)) { targetBit = bit; continue; }
            if (!producers.containsKey(key)) raw |= bit;
            var have = PlanningInventory.exactAmount(stock, key);
            if (have.signum() < 0) return false;
            var units = have.divide(BigInteger.valueOf(unit[i]));
            if (units.compareTo(BigInteger.valueOf(mask)) > 0) {
                // Only the positive support mask is used in this mode.
                // Batch reconstruction reads the exact inventory again.
                batchedOnly = true;
                held |= mask << shift;
                continue;
            }
            held |= units.longValue() << shift;
        }
        batchedOnly |= (amount - 1) / unit[lanes.get(target)] >= mask;
        return true;
    }

    private long quantity(K key, long value) {
        Integer lane = lanes.get(key);
        if (lane == null) return 0;
        long q = value / unit[lane];
        if (q > mask) overflow = true;
        return q << (lane * laneBits);
    }

    private boolean compile(int index, CapturedRecipe<K> r) {
        budget.compilationCheck();
        if (!reserve(192L + r.structuralSize() * 32L)) return false;
        var a = new Action();
        a.entry = index;
        long radix = 1;
        columns++;
        for (var item : r.outputs()) {
            budget.compilationCheck();
            a.output += quantity(item.what(), item.amount());
            if (overflow || (a.output & guard) != 0) return false;
        }
        long minimum = 0;
        for (var input : r.inputs()) {
            int n = input.candidates().size();
            if (n == 0 || radix > Long.MAX_VALUE / n) return false;
            radix *= n;
            long[] choices = n == 1 ? null : new long[n];
            long cheapest = Long.MAX_VALUE, options = 0;
            for (int j = 0; j < n; j++) {
                budget.compilationCheck();
                var item = input.candidates().get(j).stack();
                long cost = quantity(item.what(), item.amount() * input.multiplier());
                a.inputs |= nonzero(cost);
                if (choices == null) a.fixed += cost;
                else {
                    choices[j] = cost;
                    options |= covers(held, cost) ? guard : nonzero(cost);
                }
                if (overflow || (a.fixed & guard) != 0) return false;
                cheapest = Math.min(cheapest, cost == 0 ? 0 : item.amount() * input.multiplier() / unit[lanes.get(item.what())]);
            }
            minimum += cheapest;
            if (choices != null) {
                if (options != guard) {
                    if (a.requires == null) a.requires = new long[r.inputs().size()];
                    a.requires[a.slots.size()] = options;
                }
                a.slots.add(choices);
                columns += n;
            }
        }
        // No net-positive output on a demanded key implies a dominated predecessor.
        a.useful = nonzero(subtract(a.output, a.fixed));
        if ((a.useful & targetBit) != 0) {
            // A co-product can enable the next delivery. Keep these models
            // in the marginal allocator with activation-order feedback.
            if (nonzero(a.output) != targetBit) return false;
            long yield = a.output >>> (lanes.get(target) * laneBits);
            long each = 1L + r.inputs().size();
            long runs = 1 + ((amount - 1) / unit[lanes.get(target)]) / yield;
            if (runs <= Long.MAX_VALUE / each) terminalWork = Math.min(terminalWork, each * runs);
        } else {
            long produced = units(a.output);
            if (minimum < produced) {
                // A self-amplifier can be repeated in one physical batch after
                // activation. Its unit predecessors widen every raw antichain
                // while invalidating the conservative stock bound. Leave this
                // kernel to the batched count and period schedulers.
                if (a.slots.isEmpty() && Long.bitCount(a.inputs) == 1 && nonzero(a.output) == a.inputs)
                    return false;
                conserves = false;
            }
        }
        for (long bits = nonzero(a.output); bits != 0; bits &= bits - 1)
            follows[lane(bits)] |= a.inputs;
        if (a.useful != 0) actions.add(a);
        return true;
    }

    // One guard bit per digit prevents carries between materials. A subtraction
    // leaves that bit set exactly when the minuend covered the subtrahend.
    private long subtract(long x, long y) {
        long diff = (x | guard) - y, ok = diff & guard;
        return diff & (ok - (ok >>> (laneBits - 1)));
    }

    private long nonzero(long word) { return (word + (guard - ones)) & guard; }
    private int lane(long bits) { return Long.numberOfTrailingZeros(bits) / laneBits; }
    private boolean covers(long x, long y) { return (((x | guard) - y) & guard) == guard; }

    private long units(long packed) {
        long total = 0;
        while (packed != 0) {
            total += packed & mask;
            packed >>>= laneBits;
        }
        return total;
    }

    private boolean start() {
        // When even unrolling the sink would cost more than visiting the
        // count model's rows and columns, keep the batched formulation.
        batchedOnly |= terminalWork > columns + keys.size();
        stockUnits = units(held);
        inventory = held;
        previous = reached = raw;
        opening = held | (reached - (reached >>> (laneBits - 1)));
        if (batchedOnly) return raw != 0 && amount > unit[lanes.get(target)];
        for (int i = 0; i < keys.size(); i++) {
            long bit = (mask + 1) << (i * laneBits);
            budget.operations(SCAN, 0, keys.size());
            for (int j = 0; j < keys.size(); j++) if ((follows[j] & bit) != 0) follows[j] |= follows[i];
        }
        for (int i = 0; i < keys.size(); i++) cyclic |= follows[i] & ((mask + 1) << (i * laneBits));
        int t = lanes.get(target);
        long goal = (1 + (amount - 1) / unit[t]) << (t * laneBits);
        if (!scratch(8)) return false;
        if (budget.tryReserveSpare(SEEN_BYTES)) {
            totalMemory += SEEN_BYTES;
            seen = new long[1024];
        }
        var root = new Node(goal, -1, 0, null);
        if (!block()) return false;
        if (!head.put(root)) return false;
        pending.add(root);
        count = 1;
        return true;
    }

    private long routeBytes() { return 1024L + 512L * keys.size(); }
    private long exchangeBytes() { return 1024L + keys.size() * (384L + keys.size() * 64L); }

    // Optimistic production with all terminal supplies. Mark a lane only
    // if some action can increase it. Mandatory inputs share the opening
    // balance. Alternative slots may spend it independently, so a failure
    // to reach a lane is safe even when actions share inputs.
    private void support() {
        if (funded != guard && scanning < actions.size()) {
            budget.compilationCheck();
            Action a = actions.get(scanning++);
            if ((a.useful & ~funded) == 0 || !covers(opening, a.fixed)) return;
            boolean fundedAction = covers(inventory, a.fixed);
            if (a.requires != null) for (long any : a.requires) {
                budget.compilationCheck();
                if (any != 0 && (any & reached) == 0) return;
                if (any != 0 && (any & funded) == 0) fundedAction = false;
            }
            if (fundedAction) {
                funded |= a.useful;
                inventory = held | (funded - (funded >>> (laneBits - 1)));
            }
            reached |= a.useful;
            opening = held | (reached - (reached >>> (laneBits - 1)));
        } else if (reached == previous && funded == before || funded == guard) {
            budget.note("flow_support", "terminal_relaxation; sources=" + actions.size() +
                    "; funded=" + Long.bitCount(funded) + "; reached=" + Long.bitCount(reached) + "; negative_proofs=false");
            if (raw != 0 && amount > unit[lanes.get(target)] && reserve(routeBytes())) routes = new PricedRoutes();
            if (routes != null && reserve(exchangeBytes())) {
                exchange = new CapturedExchangeCover<>(actions, laneBits, mask, ones, guard,
                        raw, unit, keys, lane(targetBit), amount, stock, budget);
            }
            phase++;
        } else {
            previous = reached;
            before = funded;
            scanning = 0;
        }
    }

    // Each bit names one suffix. A threshold row means that this lane needs
    // at least k units. Above the last threshold use the exact packed comparison.
    private static final int LEVELS = 8;
    private final class Block {
        final Block next = head;
        final Node[] nodes = new Node[Long.SIZE];
        final long[] ge = new long[keys.size() * LEVELS];
        long active;

        boolean put(Node node) {
            int i = Long.numberOfTrailingZeros(~active);
            long bit = 1L << i;
            long old = nodes[i] == null ? 0 : nodes[i].demand;
            // Retired positions still have their old threshold bits.
            // Update only changed lanes, including transitions to zero.
            long touched = nonzero(old ^ node.demand);
            nodes[i] = node;
            active |= bit;
            int cost = 0;
            for (; touched != 0; touched &= touched - 1) {
                int j = lane(touched);
                int offset = j * LEVELS;
                cost++;
                int before = (int) Math.min(LEVELS, (old >>> (j * laneBits)) & mask);
                int after = (int) Math.min(LEVELS, (node.demand >>> (j * laneBits)) & mask);
                cost += Math.abs(before - after);
                for (int v = before; v < after; v++) ge[offset + v] |= bit;
                for (int v = after; v < before; v++) ge[offset + v] &= ~bit;
            }
            budget.operations(SCAN, 0, cost);
            return true;
        }

        boolean subsumed(long demand) {
            long lower = active, upper = active;
            int cost = 0;
            for (int j = 0; j < keys.size() && (lower | upper) != 0; j++) {
                long amount = (demand >>> (j * laneBits)) & mask;
                int offset = j * LEVELS;
                if (amount < LEVELS) lower &= ~ge[offset + (int) amount];
                if (amount != 0) upper &= ge[offset + (int) Math.min(amount, LEVELS) - 1];
                cost++;
            }
            budget.operations(SCAN, 0, cost + Long.bitCount(lower) + Long.bitCount(upper));
            for (; lower != 0; lower &= lower - 1)
                if (covers(demand, nodes[Long.numberOfTrailingZeros(lower)].demand)) return true;
            for (; upper != 0; upper &= upper - 1) {
                int index = Long.numberOfTrailingZeros(upper);
                if (covers(nodes[index].demand, demand)) {
                    nodes[index].retired = true;
                    active &= ~(1L << index);
                    count--;
                }
            }
            return false;
        }
    }

    private boolean block() {
        if (!reserve(640L + 8L * keys.size() * LEVELS)) return false;
        head = new Block();
        return true;
    }

    private boolean scratch(int n) {
        if (n <= 0 || !reserve(128L + 32L * n)) return false;
        if (costs == null) {
            costs = new long[n]; ordinals = new long[n];
            nextCosts = new long[n]; nextOrdinals = new long[n];
        } else {
            // While copying, both generations are charged. The old arrays
            // have no subscribers once the four references are replaced.
            long old = 128L + 32L * costs.length;
            costs = java.util.Arrays.copyOf(costs, n);
            ordinals = java.util.Arrays.copyOf(ordinals, n);
            nextCosts = java.util.Arrays.copyOf(nextCosts, n);
            nextOrdinals = java.util.Arrays.copyOf(nextOrdinals, n);
            release(old);
        }
        return true;
    }

    private void expand() {
        if (current == null || current.retired) {
            current = fundedNext.isEmpty() ? pending.pollFirst() : fundedNext.pollFirst();
            action = 0;
            firing = null;
            // Nothing consumes the target. If producing it has no coproducts,
            // all its firings can commute to the end of any feasible plan.
            sinkOnly = current != null && (nonzero(current.demand) & targetBit) != 0;
            if (!sinkOnly && current != null && aboveBound(current.demand)) {
                current = null;
                return;
            }
            if (current == null) {
                if (winner == null || overflow) end("unresolved");
                else {
                    for (long bits = nonzero(subtract(winner.demand, held)); bits != 0; bits &= bits - 1) {
                        int i = lane(bits);
                        long count = (winner.demand >>> (i * laneBits)) & mask;
                        var need = BigInteger.valueOf(count).multiply(BigInteger.valueOf(unit[i]));
                        K key = keys.get(i);
                        loans.put(key, need.subtract(PlanningInventory.exactAmount(stock, key)));
                    }
                    writing = winner;
                }
            }
            return;
        }
        if (firing == null) {
            if (action == actions.size()) { current = null; return; }
            var a = actions.get(action++);
            if ((a.useful & (sinkOnly ? targetBit : nonzero(current.demand))) == 0) return;
            long prefix = subtract(current.demand, a.output) + a.fixed;
            if ((prefix & guard) != 0) { overflow = true; return; }
            firing = a;
            if (a.slots.isEmpty()) {
                offer(prefix, 0);
                firing = null;
            } else {
                costs[0] = prefix;
                ordinals[0] = 0;
                slot = countNext = source = option = 0;
                countCosts = 1;
            }
            return;
        }
        var choices = firing.slots.get(slot);
        long candidate = costs[source] + choices[option];
        long ordinal = ordinals[source] * choices.length + option;
        if ((candidate & guard) != 0) overflow = true;
        else if (slot + 1 == firing.slots.size()) offer(candidate, ordinal);
        else if (!covers(candidate, current.demand)) partial(candidate, ordinal);
        if (++option != choices.length) return;
        option = 0;
        if (++source != countCosts) return;
        if (++slot == firing.slots.size() || countNext == 0) { firing = null; return; }
        source = 0;
        countCosts = countNext;
        countNext = 0;
        long[] swap = costs; costs = nextCosts; nextCosts = swap;
        swap = ordinals; ordinals = nextOrdinals; nextOrdinals = swap;
    }

    private void partial(long candidate, long ordinal) {
        for (int i = 0; i < countNext; i++) {
            budget.operation(SCAN, 0);
            if (covers(candidate, nextCosts[i])) return;
        }
        if (countNext == nextCosts.length && !scratch(countNext * 2)) { end("memory"); return; }
        nextCosts[countNext] = candidate;
        nextOrdinals[countNext++] = ordinal;
    }

    private void offer(long demand, long ordinal) {
        if (covers(demand, current.demand)) return;
        long gap = subtract(demand, held);
        if (gap == 0) {
            writing = new Node(demand, firing.entry, ordinal, current);
            return;
        }
        // Equality hits remain safe even if that state was later subsumed.
        // Collisions only evict entries. Never compare by hash alone.
        if (seen != null) {
            int bucket = (int) ((demand * 0x9e3779b97f4a7c15L) >>> 54);
            if (seen[bucket] == demand) return;
            seen[bucket] = demand;
        }
        if (aboveBound(demand)) return;
        long missing = nonzero(gap);
        // Only raw debt is left. No prefix can reduce any of those
        // components, and this suffix can already run with that bill.
        if ((missing & ~raw) == 0) {
            if (prefer(gap, missing)) {
                if (!reserve(96)) { end("memory"); return; }
                retain(new Node(demand, firing.entry, ordinal, current), gap, missing);
            }
            return;
        }
        insert(demand, firing.entry, ordinal, head, null);
    }

    private boolean oneUnit(long gap) {
        return Long.bitCount(gap) == 1 && (gap & ones) != 0;
    }

    private void insert(long demand, int entry, long ordinal, Block b, Block free) {
        var add = suffix;
        suffix = null;
        room = scan = null;
        while (b != null) {
            if (turn != null && turn.yielded()) {
                if (add == null && !reserve(96)) { end("memory"); return; }
                suffix = add == null ? new Node(demand, entry, ordinal, current) : add;
                scan = b;
                room = free;
                return;
            }
            if (b.subsumed(demand)) return;
            if (b.active != -1L) free = b;
            b = b.next;
        }
        if (free == null && !block() || add == null && !reserve(96)) { end("memory"); return; }
        if (free == null) free = head;
        if (add == null) add = new Node(demand, entry, ordinal, current);
        if (!free.put(add)) {
            suffix = add;
            room = free;
            return;
        }
        long gap = subtract(demand, held);
        long missing = nonzero(gap);
        count++;
        // Target-only producers can commute to the end. Try suffixes
        // fully covered except for the remaining target before branching.
        // At the first upstream handoff try one reachable, missing
        // normalized unit next. Reachability only orders the pending work.
        if (missing == targetBit) fundedNext.addFirst(add);
        else if (sinkOnly && (missing & funded) != 0 && oneUnit(gap)) fundedNext.addLast(add);
        else pending.addLast(add);
        used++;
        if ((missing & ~(raw | cyclic)) == 0 && prefer(gap, missing)) retain(add, gap, missing);
    }

    private void retain(Node add, long gap, long missing) {
        winner = add;
        terminalWinner = (missing & ~raw) == 0;
        // Strict improvement of a top-category one-key, one-quantum
        // bill requires a fully funded word. Incomparable one-key
        // replacements tie under prefer().
        onlyFunded = (terminalWinner || raw == 0) && oneUnit(gap);
        // The best category with just one missing key can only improve
        // by reducing that key (including to zero). For a conservative
        // suffix the required number of normalized inputs never drops.
        // Pure target firings have already been moved to the end.
        if (conserves && Long.bitCount(missing) == 1 && (raw == 0 || (missing & raw) != 0))
            ceiling = stockUnits + units(gap);
    }

    private boolean aboveBound(long demand) {
        // Once a terminal-only witness exists, a suffix that would
        // require credit on a non-terminal cannot improve that witness.
        if (onlyFunded && !covers(inventory, demand) ||
                terminalWinner && !covers(opening, demand)) return true;
        if (ceiling == Long.MAX_VALUE || (nonzero(demand) & targetBit) != 0) return false;
        budget.operations(SCAN, 0, keys.size());
        return units(demand) >= ceiling;
    }

    private boolean prefer(long gap, long missing) {
        if (winner == null) return true;
        long previous = subtract(winner.demand, held), old = nonzero(previous);
        if (covers(previous, gap)) return previous != gap;
        if (covers(gap, previous)) return false;
        if ((old & ~raw) == 0 != ((missing & ~raw) == 0)) return (missing & ~raw) == 0;
        return Long.bitCount(missing) < Long.bitCount(old);
    }

    /**
     * Find a cheap derivation by propagating unit costs through the
     * hypergraph. Each rank uses only lower ranks, so the physical word
     * can import all copies in one batch per material. Costs round up and
     * guide selection only. They are never used to reject an alternative.
     *
     * For each purchased raw material separately, give it unit value and
     * give every other stocked or raw input zero value. Remove prices from
     * products until every action is non-increasing in value, with each
     * slot paying the cheapest of ALL its options. Actions discarded by
     * compile() as nonproductive are non-increasing for every nonnegative
     * valuation. If the target still costs one, initial stock plus the
     * purchase must cover that many units. Require equality for each bill,
     * then submit the word for normal binding and physical verification.
     */
    private final class PricedRoutes {
        private final int n = keys.size(), sink = lane(targetBit);
        private final long[] cost = new long[n], pick = new long[n], demand = new long[n];
        private final int[] depth = new int[n];
        private final Action[] parent = new Action[n];
        private final ArrayDeque<CapturedFlowAllocation.Variant> sequence = new ArrayDeque<>();
        private final Map<K, BigInteger> bill = new LinkedHashMap<>();
        private long checking, currency, priced, usedLanes;
        private int index, level;
        private boolean changed, proving;

        private PricedRoutes() {
            for (int i = 0; i < n; i++) cost[i] = (bit(i) & raw) != 0 ? 1 : Long.MAX_VALUE;
        }

        private long available(int i) {
            if (!batchedOnly || i == sink) return qty(held, i);
            return PlanningInventory.exactAmount(stock, keys.get(i)).divide(BigInteger.valueOf(unit[i])).min(BigInteger.valueOf(Long.MAX_VALUE)).longValueExact();
        }

        private long bit(int i) { return (mask + 1) << (laneBits * i); }
        private long qty(long packed, int i) { return (packed >>> (laneBits * i)) & mask; }

        private long price(long word) {
            long total = 0;
            for (long bits = nonzero(word); bits != 0; bits &= bits - 1) {
                budget.operation(SCAN, 0);
                int i = lane(bits);
                long each = cost[i], copies = qty(word, i);
                if (each == Long.MAX_VALUE || each > (Long.MAX_VALUE - total) / copies) return Long.MAX_VALUE;
                total += each * copies;
            }
            return total;
        }

        private void relax(Action a) {
            if (Long.bitCount(nonzero(a.output)) != 1) return;
            int out = lane(nonzero(a.output));
            long total = price(a.fixed), ordinal = 0, inputs = nonzero(a.fixed);
            if (total == Long.MAX_VALUE) return;
            for (var options : a.slots) {
                long best = Long.MAX_VALUE;
                int j = -1;
                for (int i = 0; i < options.length; i++) {
                    budget.operation(SCAN, 0);
                    long p = price(options[i]);
                    if (p < best) { best = p; j = i; }
                }
                if (best >= Long.MAX_VALUE - total) return;
                total += best;
                ordinal = ordinal * options.length + j;
                inputs |= nonzero(options[j]);
            }
            long unitCost = total == 0 ? 0 : 1 + (total - 1) / qty(a.output, out);
            if (unitCost > cost[out]) return;
            int distance = 1;
            for (long b = inputs; b != 0; b &= b - 1)
                distance = Math.max(distance, depth[lane(b)] + 1);
            if (distance > n || unitCost == cost[out] && distance >= depth[out]) return;
            parent[out] = a;
            cost[out] = unitCost;
            depth[out] = distance;
            pick[out] = ordinal;
            changed = true;
        }

        private boolean add(long packed, long times) {
            for (long bits = nonzero(packed); bits != 0; bits &= bits - 1) {
                budget.operation(SCAN, 0);
                int i = lane(bits);
                long q = qty(packed, i);
                if (depth[i] >= level || q > (Long.MAX_VALUE - demand[i]) / times) return false;
                demand[i] += q * times;
            }
            return true;
        }

        private boolean bind(int i) {
            if (demand[i] <= available(i)) return true;
            var a = parent[i];
            if (a == null) return false;
            usedLanes |= bit(i);
            long times = 1 + (demand[i] - available(i) - 1) / qty(a.output, i);
            long ordinal = pick[i];
            if (!add(a.fixed, times)) return false;
            for (int j = a.slots.size() - 1; j >= 0; j--) {
                var opts = a.slots.get(j);
                if (!add(opts[(int) (ordinal % opts.length)], times)) return false;
                ordinal /= opts.length;
            }
            sequence.addFirst(new CapturedFlowAllocation.Variant(a.entry, BigInteger.valueOf(pick[i]), BigInteger.valueOf(times)));
            return true;
        }

        private long evaluate(long word) {
            long total = 0;
            for (long b = nonzero(word) & priced; b != 0; b &= b - 1) {
                budget.operation(SCAN, 0);
                total += qty(word, lane(b));
            }
            return total;
        }

        private void separate(Action a) {
            long outputs = evaluate(a.output);
            if (outputs == 0) return;
            long inputs = evaluate(a.fixed);
            if (outputs <= inputs) return;
            for (var options : a.slots) {
                long best = Long.MAX_VALUE;
                for (long w : options) {
                    budget.operation(SCAN, 0);
                    best = Math.min(best, evaluate(w));
                    if (best == 0) break;
                }
                inputs += best;
                if (outputs <= inputs) return;
            }
            long drop = a.useful & priced;
            // A violated row must increase at least one priced lane.
            // Retiring a co-product first often preserves a tighter price.
            if ((drop & ~usedLanes) != 0) drop &= ~usedLanes;
            priced &= ~(drop & -drop);
            changed = true;
        }

        private boolean step() {
            budget.operation(SCAN, 0);
            if (index < actions.size()) {
                Action a = actions.get(index++);
                if (proving) separate(a);
                else relax(a);
                return false;
            }
            if (changed) {
                index = 0;
                changed = false;
                return false;
            }
            if (!proving) {
                if (parent[sink] == null) return true;
                if (level == 0) {
                    demand[sink] = 1 + (amount - 1) / unit[sink];
                    level = depth[sink];
                }
                for (int i = 0; i < n; i++) if (depth[i] == level && !bind(i)) return true;
                if (--level > 0) return false;
                for (long b = raw; b != 0; b &= b - 1) {
                    int i = lane(b);
                    if (demand[i] > available(i)) checking |= bit(i);
                }
                proving = true;
            } else {
                int i = lane(currency);
                if ((priced & targetBit) == 0 || demand[i] != demand[sink]) return true;
                K key = keys.get(i);
                bill.put(key, BigInteger.valueOf(unit[i]).multiply(BigInteger.valueOf(demand[i])).subtract(PlanningInventory.exactAmount(stock, key)));
            }
            if (checking == 0) {
                loans.putAll(bill);
                path.addAll(sequence);
                attained = true;
                end("certified");
                return true;
            }
            currency = checking & -checking;
            checking ^= currency;
            // Lanes are normalized by exact recipe gcds. A partial stock
            // unit never pays an arc, so count only whole units here.
            priced = (guard & ~raw & ~nonzero(held)) | currency;
            index = 0;
            return false;
        }
    }

    private boolean end(String reason) {
        done = true;
        budget.note("demand_closure", reason + "; states=" + used + "; active=" + count + "; work=" +
                cost.search());
        return true;
    }

    // Hand the sequence and exact bill to binding verification. The
    // finished antichain has no resumable work. Keep its current charge
    // unchanged if it cannot cover the conservative transfer estimate.
    long detachCandidate() {
        if (!done || path().isEmpty()) throw new IllegalStateException("No complete demand path");
        long bytes = 256L + 128L * path.size() + 192L * loans.size();
        if (bytes > totalMemory) return 0;
        totalMemory -= bytes;
        close();
        return bytes;
    }

    // A cold source may become available under credit. Only a fully
    // funded witness may cross the restricted-domain boundary.
    List<CapturedFlowAllocation.Variant> path() { return inactive != null && !loans.isEmpty() ? List.of() : path; }
    Map<K, BigInteger> loans() { return loans; }

    @Override public void close() {
        if (exchange != null) exchange.close();
        exchange = null;
        done = true;
        budget.release(totalMemory);
        totalMemory = 0;
    }
}
