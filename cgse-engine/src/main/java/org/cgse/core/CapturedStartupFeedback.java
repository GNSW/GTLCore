// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/**
 * Separates first-firing constraints on a captured stock-only count vector.
 * A funded vector can request a local rematch, never a separator.
 * All columns belong to the current flow model. No firing order, failed
 * binding, or negative conclusion from the scheduler is assumed here.
 */
final class CapturedStartupFeedback<K> {
    private final PlanningBudget budget;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final BigInteger[] point;
    private final Map<K, Map<Integer, BigInteger>> resources;
    private final List<Rule<K>> rules = new ArrayList<>();
    private final Map<Integer, Rule<K>> owners = new HashMap<>();
    private final Map<K, Pool<K>> pools = new LinkedHashMap<>();
    private final ArrayDeque<Rule<K>> ready = new ArrayDeque<>();

    // The caller stages rows and columns together. Abandoning a separation
    // for lack of space must leave the original count view intact.
    final List<ExactLinearProgram.Constraint> rows = new ArrayList<>();
    final List<CountConflict> guards = new ArrayList<>();
    final Map<K, Integer> arrivals = new HashMap<>();
    final Map<Integer, Long> firstCopies = new HashMap<>();
    final Map<Integer, BigInteger> increases = new LinkedHashMap<>();
    int columns;
    long retained;

    private static final class Rule<K> {
        final int column;
        final Map<K, Need> needs = new LinkedHashMap<>();
        final List<Gate<K>> gates = new ArrayList<>();
        final Map<K, BigInteger> gains = new LinkedHashMap<>();
        CapturedFiringMatch<K> match;
        CapturedFiringMatch.Cut<K> blocked;
        BigInteger shortfall;
        int waiting, layer;
        Rule<K> parent = this;
        int size = 1;
        Rule(int column) { this.column = column; }
        Rule<K> root() {
            var node = this;
            while (node != node.parent) {
                node.parent = node.parent.parent;
                node = node.parent;
            }
            return node;
        }
        void join(Rule<K> other) {
            var a = root();
            var b = other.root();
            if (a == b) return;
            if (a.size < b.size) { var swap = a; a = b; b = swap; }
            b.parent = a;
            a.size += b.size;
        }
    }

    private static final class Need {
        BigInteger amount = ZERO;
        final List<Integer> substitutes = new ArrayList<>();
    }

    // A gate is either a choice of individual stacks or one weighted
    // capacity test for a mixed slot. A rule needs all its gates.
    private static final class Gate<K> {
        final Map<K, BigInteger> costs = new LinkedHashMap<>();
        final List<Integer> substitutes = new ArrayList<>();
        Map<K, Part> parts;
        int slot;
        BigInteger copies, scale, missing;
        boolean reached;
    }

    private static final class Part {
        final List<Integer> columns = new ArrayList<>();
        BigInteger limit = ZERO;
        BigInteger weight, stock, available;
    }

    private record Wait<K>(Rule<K> rule, Gate<K> gate, BigInteger threshold) {}

    private static final class Pool<K> {
        BigInteger granted = ZERO;
        final PriorityQueue<Wait<K>> waiting = new PriorityQueue<>(Comparator.comparing(Wait::threshold));
        final List<Wait<K>> mixed = new ArrayList<>();
        final List<Rule<K>> joint = new ArrayList<>();
    }

    private record Funding<K>(Map<K, BigInteger> gains, Map<Integer, BigInteger> marginals) {}

    private static final class Block<K> {
        final Map<Funding<K>, BigInteger> deficits = new LinkedHashMap<>();
        final Set<Integer> substitutes = new LinkedHashSet<>();
    }

    CapturedStartupFeedback(Map<K, Long> stock, Set<K> external, BigInteger[] point,
                            Map<K, Map<Integer, BigInteger>> resources, PlanningBudget budget) {
        this.stock = stock;
        this.external = external;
        this.point = point;
        this.resources = resources;
        this.budget = budget;
        columns = point.length;
    }

    private Map<K, Integer> credit = Map.of();
    private Map<K, BigInteger> bill = Map.of();

    void funded(Map<K, Integer> supplies, Map<K, BigInteger> gaps) {
        credit = supplies;
        bill = gaps;
    }

    private BigInteger onHand(K key) {
        var held = PlanningInventory.exactAmount(stock, key);
        return bill.isEmpty() ? held : held.add(bill.getOrDefault(key, ZERO));
    }

    /** A first firing pays all forced inputs plus the selected copies of
     * each other slot. Any newly selected alternative escapes the
     * corresponding constraint. */
    void add(int column, CapturedRecipe<K> recipe, List<Map<Integer, Integer>> slots,
             Set<Integer> pooled) {
        var rule = new Rule<K>(column);
        owners.put(column, rule);
        rules.add(rule);
        var flexible = new ArrayList<Gate<K>>();
        for (int i = 0; i < slots.size(); i++) {
            budget.check();
            var choices = slots.get(i);
            if (choices.isEmpty() || pooled.contains(i)) continue;
            var input = recipe.inputs().get(i);
            var gate = new Gate<K>();
            boolean free = false;
            for (var edge : choices.entrySet()) {
                budget.check();
                int id = edge.getValue();
                owners.put(id, rule);
                if (point[id].signum() == 0) {
                    gate.substitutes.add(id);
                    continue;
                }
                var stack = input.candidates().get(edge.getKey()).stack();
                free |= external.contains(stack.what());
                gate.costs.merge(stack.what(), BigInteger.valueOf(stack.amount()), BigInteger::min);
            }
            if (free || gate.costs.isEmpty()) continue;
            gate.slot = i;
            if (choices.size() > 1) flexible.add(gate);
            else addGate(rule, recipe, choices, gate);
        }
        if (flexible.size() > 1) prepareMatch(rule, recipe, slots, flexible);
        if (rule.match == null) for (var gate : flexible)
            addGate(rule, recipe, slots.get(gate.slot), gate);
        for (var entry : rule.needs.entrySet()) {
            budget.check();
            var gate = new Gate<K>();
            gate.costs.put(entry.getKey(), ZERO);
            rule.gates.add(gate);
        }
        for (var gate : rule.gates) {
            if (gate.copies != null) {
                mixed(rule, gate);
                continue;
            }
            for (var entry : gate.costs.entrySet()) {
                budget.check();
                var key = entry.getKey();
                var forced = rule.needs.get(key);
                var gap = entry.getValue().add(forced == null ? ZERO : forced.amount)
                        .subtract(onHand(key));
                if (gap.signum() <= 0) { gate.reached = true; break; }
                entry.setValue(gap);
            }
            if (gate.reached) continue;
            for (var entry : gate.costs.entrySet()) {
                budget.check();
                pools.computeIfAbsent(entry.getKey(), k -> new Pool<>()).waiting
                        .add(new Wait<>(rule, gate, entry.getValue()));
            }
            rule.waiting++;
        }
        if (rule.waiting == 0) ready.addLast(rule);
    }

    private void addGate(Rule<K> rule, CapturedRecipe<K> recipe, Map<Integer, Integer> choices, Gate<K> gate) {
        var input = recipe.inputs().get(gate.slot);
        var copies = BigInteger.valueOf(input.multiplier());
        if (gate.costs.size() == 1) {
            var term = gate.costs.entrySet().iterator().next();
            var need = rule.needs.computeIfAbsent(term.getKey(), k -> new Need());
            need.amount = need.amount.add(term.getValue().multiply(copies));
            need.substitutes.addAll(gate.substitutes);
            return;
        }
        if (!recipe.mixed(input))
            gate.costs.replaceAll((k, v) -> { budget.check(); return v.multiply(copies); });
        else if (input.multiplier() > 1) {
            gate.copies = copies;
            gate.parts = new LinkedHashMap<>();
            for (var edge : choices.entrySet()) {
                budget.check();
                int id = edge.getValue();
                if (point[id].signum() == 0) continue;
                K key = input.candidates().get(edge.getKey()).stack().what();
                var part = gate.parts.computeIfAbsent(key, k -> new Part());
                part.limit = part.limit.add(point[id]);
                part.columns.add(id);
            }
        }
        rule.gates.add(gate);
    }

    private void prepareMatch(Rule<K> rule, CapturedRecipe<K> recipe, List<Map<Integer, Integer>> slots,
                              List<Gate<K>> flexible) {
        var keys = new LinkedHashSet<K>();
        boolean shared = false;
        for (var gate : flexible) for (K key : gate.costs.keySet()) {
            budget.check();
            if (!keys.add(key)) shared = true;
        }
        if (!shared) return;
        var match = rule.match = new CapturedFiringMatch<>(budget);
        for (var gate : flexible) {
            var input = recipe.inputs().get(gate.slot);
            var copies = BigInteger.valueOf(input.multiplier());
            boolean mixed = recipe.mixed(input);
            match.slot(mixed ? copies : ONE);
            for (var edge : slots.get(gate.slot).entrySet()) {
                budget.check();
                int id = edge.getValue();
                var stack = input.candidates().get(edge.getKey()).stack();
                keys.add(stack.what());
                var cost = BigInteger.valueOf(stack.amount());
                match.edge(stack.what(), mixed ? cost : cost.multiply(copies), id, point[id]);
            }
        }
        for (K key : keys) {
            budget.check();
            pools.computeIfAbsent(key, k -> new Pool<>()).joint.add(rule);
        }
    }

    private BigInteger freeStock(Rule<K> rule, K key) {
        var need = rule.needs.get(key);
        return onHand(key).subtract(need == null ? ZERO : need.amount);
    }

    // For cost c_i, each copy pays at least M in weights ceil(M/c_i).
    // Summing the weighted balances therefore gives a necessary condition
    // even when a slot is split. Equal costs give the exact aggregate bound.
    // Using max(cost) as M keeps weights small even for coprime stack sizes.
    private void mixed(Rule<K> rule, Gate<K> gate) {
        BigInteger scale = ONE;
        for (var cost : gate.costs.values()) { budget.check(); scale = scale.max(cost); }
        gate.scale = scale;
        var gap = scale.multiply(gate.copies);
        for (var term : gate.costs.entrySet()) {
            budget.check();
            var key = term.getKey();
            var part = gate.parts.get(key);
            part.weight = scale.subtract(ONE).divide(term.getValue()).add(ONE);
            var forced = rule.needs.get(key);
            part.stock = onHand(key).subtract(forced == null ? ZERO : forced.amount);
            part.available = part.stock;
            part.limit = part.limit.multiply(scale);
            gap = gap.subtract(part.weight.multiply(part.stock).min(part.limit));
        }
        if (gap.signum() <= 0) {
            gate.reached = true;
            firstBatch(rule, gate);
            return;
        }
        gate.missing = gap;
        for (var term : gate.costs.entrySet()) {
            budget.check();
            pools.computeIfAbsent(term.getKey(), k -> new Pool<>()).mixed
                    .add(new Wait<>(rule, gate, gate.parts.get(term.getKey()).weight));
        }
        rule.waiting++;
    }

    // A feasible split at first activation can be lost by turning the same
    // marginals into maximal homogeneous runs. Propose just one first group.
    private void firstBatch(Rule<K> rule, Gate<K> gate) {
        if (point[rule.column].equals(ONE)) return;
        var batch = new LinkedHashMap<Integer, Long>();
        var left = gate.copies;
        for (var term : gate.costs.entrySet()) {
            budget.check();
            var part = gate.parts.get(term.getKey());
            if (part.columns.size() != 1) return;
            int id = part.columns.get(0);
            var count = part.available.divide(term.getValue()).min(point[id]).min(left);
            if (count.signum() <= 0) continue;
            batch.put(id, count.longValueExact());
            left = left.subtract(count);
            if (left.signum() == 0) break;
        }
        if (left.signum() == 0 && batch.size() > 1) firstCopies.putAll(batch);
    }

    private void release(Wait<K> wait, int layer) {
        wait.gate().reached = true;
        var next = wait.rule();
        if (--next.waiting == 0) {
            next.layer = layer;
            ready.addLast(next);
        }
    }

    void separate() {
        // Release all positive net contributions at first activation. Each
        // column has a constant per-use delta. Ignoring every negative delta
        // is an upper bound even when returns are tied to individual choices.
        for (var row : resources.entrySet()) {
            budget.check();
            for (var term : row.getValue().entrySet()) {
                budget.check();
                int col = term.getKey();
                if (term.getValue().signum() >= 0 || point[col].signum() == 0) continue;
                var owner = owners.get(col);
                // Count each approved raw purchase once, in onHand(). A
                // relaxed supply column may exceed the actual debit.
                if (owner == null && col == credit.getOrDefault(row.getKey(), -1)) continue;
                if (owner == null) return; // Unaccounted gain, no separation.
                owner.gains.merge(row.getKey(), term.getValue().negate().multiply(point[col]), BigInteger::add);
            }
        }
        while (!ready.isEmpty()) {
            var rule = ready.removeFirst();
            budget.check();
            if (rule.match != null) {
                rule.blocked = rule.match.match(key -> freeStock(rule, key).add(pools.get(key).granted));
                if (rule.blocked != null) {
                    rule.shortfall = rule.blocked.shortfall();
                    rule.waiting = 1;
                    continue;
                }
                if (!point[rule.column].equals(ONE)) rule.match.writeBatch(firstCopies);
            }
            for (var gain : rule.gains.entrySet()) {
                budget.check();
                K key = gain.getKey();
                if (onHand(key).signum() == 0)
                    arrivals.putIfAbsent(key, rule.layer + 1);
                var pool = pools.get(key);
                if (pool == null) continue;
                pool.granted = pool.granted.add(gain.getValue());
                for (var other : pool.joint) {
                    budget.check();
                    if (other.blocked == null) continue;
                    var unit = other.blocked.units().get(key);
                    if (unit == null) continue;
                    // The old cut remains a bottleneck until enough whole
                    // copies arrive. Avoid walking the graph on every grant.
                    var after = freeStock(other, key).add(pool.granted);
                    var before = after.subtract(gain.getValue());
                    other.shortfall = other.shortfall.subtract(after.divide(unit).subtract(before.divide(unit)));
                    if (other.shortfall.signum() > 0) continue;
                    other.blocked = null;
                    other.waiting = 0;
                    other.layer = rule.layer + 1;
                    ready.addLast(other);
                }
                while (!pool.waiting.isEmpty() && pool.waiting.peek().threshold().compareTo(pool.granted) <= 0) {
                    budget.check();
                    var wait = pool.waiting.remove();
                    if (!wait.gate().reached) release(wait, rule.layer + 1);
                }
                for (var wait : pool.mixed) {
                    budget.check();
                    var gate = wait.gate();
                    if (gate.reached) continue;
                    var part = gate.parts.get(key);
                    var room = part.limit.subtract(part.available.multiply(part.weight));
                    part.available = part.available.add(gain.getValue());
                    if (room.signum() <= 0) continue;
                    gate.missing = gate.missing.subtract(gain.getValue().multiply(part.weight).min(room));
                    if (gate.missing.signum() <= 0) {
                        firstBatch(wait.rule(), gate);
                        release(wait, rule.layer + 1);
                    }
                }
            }
        }
        // Every remaining rule has at least one unmet requirement. Connect
        // it to the blocked suppliers of every option in one such gate.
        // Independent deadlocks then yield independent cuts in one solve.
        var reasons = new LinkedHashMap<Rule<K>, Gate<K>>();
        var first = new LinkedHashMap<K, Rule<K>>();
        for (var rule : rules) {
            budget.check();
            if (rule.waiting == 0) continue;
            Gate<K> reason = null;
            for (var gate : rule.gates) {
                budget.check();
                if (!gate.reached && (reason == null || gate.costs.size() < reason.costs.size())) reason = gate;
            }
            if (rule.blocked != null) {
                if (!rule.blocked.outside().isEmpty()) {
                    // Separate unavoidable upstream supply before learning
                    // about the current mix. A successful relaxation gives
                    // a reassignment proposal, never an activation.
                    var universal = rule.match.relax(external,
                            key -> freeStock(rule, key).add(pools.get(key).granted));
                    if (universal != null) rule.blocked = universal;
                }
                reason = new Gate<>();
                reason.costs.putAll(rule.blocked.units());
            }
            if (!credit.isEmpty()) continue; // only the local reassignment survives
            if (reason == null) return;
            reasons.put(rule, reason);
            for (K key : reason.costs.keySet()) {
                budget.check();
                var previous = first.putIfAbsent(key, rule);
                if (previous != null) rule.join(previous);
                else for (var term : resources.getOrDefault(key, Map.of()).entrySet()) {
                    budget.check();
                    var owner = owners.get(term.getKey());
                    if (term.getValue().signum() < 0 && owner != null && owner.waiting > 0 &&
                            point[term.getKey()].signum() > 0) rule.join(owner);
                }
            }
        }
        var blocks = new LinkedHashMap<Rule<K>, Block<K>>();
        for (var reason : reasons.entrySet()) {
            budget.check();
            var rule = reason.getKey();
            var block = blocks.computeIfAbsent(rule.root(), r -> new Block<>());
            var gate = reason.getValue();
            for (int id : gate.substitutes) { budget.check(); block.substitutes.add(id); }
            if (rule.blocked != null) jointDeficit(block, rule);
            else if (gate.copies != null) mixedDeficit(block, gate);
            for (var option : gate.costs.entrySet()) {
                budget.check();
                if (gate.copies == null && rule.blocked == null)
                    block.deficits.merge(new Funding<>(Map.of(option.getKey(), ONE), Map.of()), option.getValue(), BigInteger::min);
                var need = rule.needs.get(option.getKey());
                if (need != null) for (int id : need.substitutes) { budget.check(); block.substitutes.add(id); }
            }
        }
        for (var entry : blocks.entrySet()) {
            int before = rows.size();
            long bytes = retained;
            if (!separate(entry.getKey(), entry.getValue())) {
                columns -= rows.size() - before;
                rows.subList(before, rows.size()).clear();
                retained = bytes;
            }
        }
    }

    // Only a successful relaxation can warm start the next count vector.
    boolean rematch(BigInteger[] candidate) {
        boolean changed = false;
        for (var rule : rules) {
            budget.check();
            if (rule.blocked == null || rule.blocked.outside().isEmpty()) continue;
            changed |= rule.match.reassign(candidate);
        }
        return changed;
    }

    // Sum over the residual cut, counting the forced stock debit once per
    // key. A copy on an outgoing edge can contribute at most its marginal.
    private void jointDeficit(Block<K> block, Rule<K> rule) {
        var cut = rule.blocked;
        var scale = ONE;
        for (var unit : cut.units().values()) { budget.check(); scale = scale.max(unit); }
        var gap = scale.multiply(cut.demand());
        var granted = ZERO;
        var gains = new LinkedHashMap<K, BigInteger>();
        for (var term : cut.units().entrySet()) {
            budget.check();
            var weight = scale.subtract(ONE).divide(term.getValue()).add(ONE);
            gains.put(term.getKey(), weight);
            gap = gap.subtract(freeStock(rule, term.getKey()).multiply(weight));
            granted = granted.add(pools.get(term.getKey()).granted.multiply(weight));
        }
        var caps = new LinkedHashMap<Integer, BigInteger>();
        var assigned = ZERO;
        for (int id : cut.outside()) {
            budget.check();
            caps.merge(id, scale, BigInteger::add);
            assigned = assigned.add(point[id]);
        }
        if (gap.compareTo(granted.add(assigned.multiply(scale))) > 0) {
            block.deficits.merge(new Funding<>(gains, caps), gap, BigInteger::min);
            return;
        }
        // Fractions from different keys cannot pay for a whole copy. If
        // rounding hides the violation in the weighted sum, at least one
        // integral stock capacity or the total boundary flow must increase.
        for (var term : cut.units().entrySet()) {
            budget.check();
            var key = term.getKey();
            var initial = freeStock(rule, key);
            var paid = initial.add(pools.get(key).granted).divide(term.getValue());
            var threshold = paid.add(ONE).multiply(term.getValue()).subtract(initial);
            block.deficits.merge(new Funding<>(Map.of(key, ONE), Map.of()), threshold, BigInteger::min);
        }
        if (!caps.isEmpty())
            block.deficits.merge(new Funding<>(Map.of(), caps), assigned.add(ONE).multiply(scale), BigInteger::min);
    }

    // Each key supplies at most both the affordable copies and the assigned
    // copies. Select the smaller upper bound at this point. Each arm is valid
    // for all other count vectors, including a change of which arm is tight.
    private void mixedDeficit(Block<K> block, Gate<K> gate) {
        var gains = new LinkedHashMap<K, BigInteger>();
        var caps = new LinkedHashMap<Integer, BigInteger>();
        var gap = gate.scale.multiply(gate.copies);
        for (var term : gate.parts.entrySet()) {
            budget.check();
            var part = term.getValue();
            if (part.available.multiply(part.weight).compareTo(part.limit) > 0) {
                for (int id : part.columns) { budget.check(); caps.put(id, gate.scale); }
            } else {
                gap = gap.subtract(part.stock.multiply(part.weight));
                gains.put(term.getKey(), part.weight);
            }
        }
        block.deficits.merge(new Funding<>(gains, caps), gap, BigInteger::min);
    }

    /**
     * If the pivot fires, some member of its block must fire first. Before
     * that event no member's output is available. Either a different slot
     * choice is used or at least one outside supply reaches its threshold.
     * An integer u with d*u <= sum(gain*x) can be positive precisely when
     * the threshold d is met. This encoding needs no bound on batch counts.
     */
    private boolean separate(Rule<K> pivot, Block<K> block) {
        var openings = new LinkedHashMap<Integer, BigInteger>();
        int supplier = -1;
        BigInteger insufficient = null;
        for (int id : block.substitutes) { budget.check(); openings.put(id, ONE); }
        for (var item : block.deficits.entrySet()) {
            budget.check();
            var threshold = item.getValue();
            if (threshold.signum() <= 0) return false;
            var funding = new LinkedHashMap<>(item.getKey().marginals());
            for (var weight : item.getKey().gains().entrySet()) {
                budget.check();
                for (var term : resources.getOrDefault(weight.getKey(), Map.of()).entrySet()) {
                    budget.check();
                    int id = term.getKey();
                    if (term.getValue().signum() >= 0 || openings.containsKey(id)) continue;
                    var owner = owners.get(id);
                    if (owner != null && owner.root() == pivot) continue;
                    var gain = term.getValue().negate().multiply(weight.getValue());
                    if (funding.merge(id, gain, BigInteger::add).compareTo(threshold) >= 0) {
                        if (point[id].signum() > 0) return false;
                        openings.put(id, ONE);
                        funding.remove(id);
                    }
                }
            }
            // Check actual violation before allocating any new credit. A
            // redundant row must never restart the same integer search.
            var shortfall = threshold;
            for (var term : funding.entrySet()) {
                budget.check();
                shortfall = shortfall.subtract(term.getValue().multiply(point[term.getKey()]));
            }
            if (shortfall.signum() <= 0 || retained > budget.availableBytes()) return false;
            if (funding.size() == 1 && supplier < 0) {
                // A single supplier gives a direct bound on its firing count.
                // g*x < d iff x <= floor((d-1)/g). No new column is needed.
                var term = funding.entrySet().iterator().next();
                supplier = term.getKey();
                insufficient = threshold.subtract(ONE).divide(term.getValue());
            } else if (!funding.isEmpty()) openings.put(credit(funding, threshold), ONE);
        }
        var forbidden = new ArrayList<ExactLinearProgram.Constraint>();
        forbidden.add(new ExactLinearProgram.Constraint(Map.of(pivot.column, ONE.negate()), ONE.negate()));
        if (supplier >= 0 && !openings.containsKey(supplier)) {
            forbidden.add(new ExactLinearProgram.Constraint(Map.of(supplier, ONE), insufficient));
            increases.merge(supplier, insufficient.add(ONE), BigInteger::max);
        }
        if (!openings.isEmpty()) {
            int any = openings.size() == 1 ? openings.keySet().iterator().next() : credit(openings, ONE);
            forbidden.add(new ExactLinearProgram.Constraint(Map.of(any, ONE), ZERO));
        }
        guards.add(new CountConflict(forbidden));
        retained += 1024;
        return true;
    }

    private int credit(Map<Integer, BigInteger> gains, BigInteger threshold) {
        int id = columns++;
        gains.replaceAll((k, v) -> { budget.check(); return v.negate(); });
        gains.put(id, threshold);
        rows.add(new ExactLinearProgram.Constraint(gains, ZERO));
        retained += 384L + 160L * gains.size();
        return id;
    }
}
