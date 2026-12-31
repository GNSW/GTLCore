// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;
import static org.cgse.core.CapturedProof.*;
import static org.cgse.core.CapturedProof.Claim.*;

/**
 * An upward closed cover of all markings from which delivery is possible
 * inside a counterexample to a claimed bound. Every omitted preimage must
 * violate a checked forward invariant. Slots form separate steps with a
 * private control location between them. No tuple expansion is needed.
 */
final class CapturedEnvelope {
    private final Request order;
    private final Meter meter;
    private final List<Node> nodes = new ArrayList<>();
    private int width = 1;
    private boolean conserves = true;
    private final Set<Integer> movable = new HashSet<>();
    private BigInteger supply = ZERO;

    private record Arc(int from, Map<Integer, BigInteger> outputs, int key, BigInteger debit,
                       Set<Integer> returns) {}
    private static final class Node {
        BigInteger spent = ZERO;
        final List<Arc> arcs = new ArrayList<>();
        final Map<BigInteger, List<Demand>> basis = new LinkedHashMap<>();
        List<Demand> layer(BigInteger gross) {
            return basis.computeIfAbsent(gross, k -> new ArrayList<>());
        }
    }

    private static final class Meter {
        // The search charges cumulative scratch, including processed
        // queue entries and storage for flattening the final basis.
        private long retained;
        private final Guard guard;
        private final PlanningBudget account;
        Meter(PlanningBudget account, Guard guard) { this.account = account; this.guard = guard; }
        void work() {
            if (guard != null) guard.work();
            else account.check();
        }
        void scan() {
            if (guard != null) guard.work();
            else account.operation(PlanningBudget.Operation.SCAN, 0);
        }
        void keep(long bytes) {
            if (guard != null) guard.keep(bytes);
            else {
                if (!account.tryReserve(bytes)) throw new Full();
                retained += bytes;
            }
        }
        void wide(BigInteger number) {
            if (guard != null) guard.integer(number);
            else if (number.bitLength() > Long.SIZE) account.charge((number.bitLength() - 1L) / Long.SIZE);
        }
        void release() {
            if (retained > 0) account.release(retained);
            retained = 0;
        }
    }
    private static final class Full extends RuntimeException {
        Full() { super(null, null, false, false); }
    }

    CapturedEnvelope(Request order, PlanningBudget account, Guard guard) {
        this.order = order;
        meter = new Meter(account, guard);
        nodes.add(new Node());
    }

    // Compile one candidate, output or slot boundary per step. A disabled
    // family has no control locations at all. Both sides use the same
    // conservative transition semantics, with independent proof state.
    private final class Family {
        final CapturedBounds.Rule<Integer> rule;
        final Map<Integer, BigInteger> fixed = new HashMap<>();
        final Set<Integer> returns = new HashSet<>();
        int check, output, slot, choice, position;
        Node here;
        BigInteger granted = ZERO;
        BigInteger least;

        Family(Pattern pattern) {
            meter.keep(448);
            rule = new CapturedBounds.Rule<>(pattern.inputs(), pattern.outputs(), pattern.external());
        }

        void credit(int key, BigInteger amount) {
            meter.keep(224);
            granted = granted.add(amount);
            growing.add(key);
            fixed.merge(key, amount, BigInteger::add);
        }

        boolean step() {
            if (check < rule.inputs().size()) {
                meter.scan();
                return rule.inputs().get(check++).candidates().isEmpty();
            }
            meter.work();
            if (output < rule.outputs().size()) {
                var out = rule.outputs().get(output++);
                if (out.amount() > 0) credit(out.what(), valueOf(out.amount()));
                return false;
            }
            if (slot == rule.inputs().size()) {
                if (nodes.get(position).spent.compareTo(granted) < 0) conserves = false;
                nodes.get(0).arcs.add(new Arc(position, fixed, -1, ZERO, returns));
                return true;
            }
            var input = rule.inputs().get(slot);
            if (choice == 0) {
                meter.keep(320);
                here = new Node();
                least = null;
            }
            meter.keep(448);
            int n = input.candidates().size();
            var m = valueOf(input.multiplier());
            boolean mixed = rule.mixed(input) && n > 1 && input.multiplier() > 1;
            // One option occurs at least ceil(m/n) times in a mixed input.
            // Grant every possible return independently in that relaxation.
            var copies = mixed ? valueOf((input.multiplier() - 1) / n + 1) : m;
            var candidate = input.candidates().get(choice++);
            Integer refund = candidate.remaining();
            int key = candidate.stack().what();
            BigInteger debit = candidate.configuration() || order.external().contains(key) ? ZERO :
                    copies.multiply(valueOf(candidate.stack().amount()));
            Map<Integer, BigInteger> out = Map.of();
            BigInteger spent = debit;
            if (refund != null) {
                if (mixed) credit(refund, m);
                else {
                    out = Map.of(refund, m);
                    spent = spent.subtract(m);
                    if (refund != key || spent.signum() < 0) growing.add(refund);
                    returns.add(refund);
                }
            }
            if (debit.compareTo(out.getOrDefault(key, ZERO)) > 0 && movable.add(key)) {
                var quantity = PlanningInventory.exactAmount(order.stock(), key);
                meter.wide(quantity);
                supply = supply.add(quantity);
            }
            here.arcs.add(new Arc(position, out, key, debit, null));
            least = least == null ? spent : least.min(spent);
            if (choice == n) {
                here.spent = nodes.get(position).spent.add(least);
                position = nodes.size();
                nodes.add(here);
                width = (int) Math.min(Integer.MAX_VALUE, (long) width + n);
                slot++;
                choice = 0;
            }
            return false;
        }
    }

    private Demand goal() {
        var amounts = new HashMap<Integer, BigInteger>();
        meter.keep(768L + 192L * order.requiredSeeds().size());
        for (var e : order.requiredSeeds().entrySet()) {
            meter.work();
            if (!order.external().contains(e.getKey())) amounts.put(e.getKey(), valueOf(e.getValue()));
        }
        var q = valueOf(order.amount());
        if (!order.external().contains(order.target())) amounts.merge(order.target(), q, BigInteger::add);
        return new Demand(0, amounts, order.forceCraft() ? q : ZERO);
    }

    // Every atomic firing has a run along this path. Allowing an earlier
    // slot to return a tool before a later slot is optimistic, hence safe.
    private Demand predecessor(Demand d, Arc arc) {
        meter.work();
        var amounts = d.amounts();
        if (arc.returns != null) {
            boolean useful = false;
            for (int k : arc.outputs.keySet()) {
                meter.scan();
                if (amounts.containsKey(k) || k == order.target() && d.gross().signum() > 0) { useful = true; break; }
            }
            if (!useful) for (int k : arc.returns) {
                meter.scan();
                if (amounts.containsKey(k) || k == order.target() && d.gross().signum() > 0) { useful = true; break; }
            }
            if (!useful) return null; // The whole firing can only increase this requirement.
        }
        meter.keep(768L + 176L * amounts.size());
        var next = new HashMap<Integer, BigInteger>();
        for (var e : amounts.entrySet()) {
            meter.scan();
            if (e.getValue().bitLength() > Long.SIZE) meter.wide(e.getValue());
            var value = e.getValue().subtract(arc.outputs.getOrDefault(e.getKey(), ZERO));
            if (value.signum() > 0) next.put(e.getKey(), value);
        }
        if (arc.debit.signum() != 0) next.merge(arc.key, arc.debit, BigInteger::add);
        var gross = d.gross().subtract(arc.outputs.getOrDefault(order.target(), ZERO)).max(ZERO);
        return new Demand(arc.from, next, gross);
    }

    private boolean le(Demand left, Demand right) {
        meter.scan();
        if (left.amounts().size() > right.amounts().size() || left.gross().compareTo(right.gross()) > 0) return false;
        for (var e : left.amounts().entrySet()) {
            meter.scan();
            var value = right.amounts().get(e.getKey());
            if (value == null || value.compareTo(e.getValue()) < 0) return false;
        }
        return true;
    }

    private boolean contains(Demand d) {
        var layers = nodes.get(d.stage()).basis;
        var layer = layers.get(d.gross());
        if (layer != null) for (var earlier : layer) if (le(earlier, d)) return true;
        // A relaxed zero-production cone remains valid when a more
        // specific layer is added later. Always consider both.
        if (d.gross().signum() > 0) {
            var relaxed = layers.get(ZERO);
            if (relaxed != null) for (var earlier : relaxed) if (le(earlier, d)) return true;
        }
        return false;
    }

    private void insert(Demand d, Queue<Demand> todo, Questions questions) {
        if (d == null || contains(d) || !questions.intersects(d, Probe.CANDIDATE)) return;
        var point = nodes.get(d.stage());
        // Key phases by the amount of outstanding production. Widen the
        // gross dimension too, so very large counts or powers-of-two
        // candidate credits cannot create a product of symbolic choices.
        if (point.basis.size() >= width && !point.basis.containsKey(d.gross()) && d.gross().signum() > 0) {
            d = new Demand(d.stage(), d.amounts(), ZERO);
            if (contains(d)) return;
        }
        var layer = point.layer(d.gross());
        for (var it = layer.iterator(); it.hasNext();) if (le(d, it.next())) it.remove();
        if (layer.size() >= width) {
            meter.keep(288L + 128L * d.amounts().size());
            // Keep a linear number of disjuncts per symbolic position.
            // A lower hull only enlarges the cover. It cannot justify a
            // false exclusion. Never truncate a set of alternatives.
            var other = layer.remove(layer.size() - 1);
            var common = new HashMap<Integer, BigInteger>();
            for (var e : d.amounts().entrySet()) {
                meter.scan();
                var q = other.amounts().get(e.getKey());
                if (q != null) common.put(e.getKey(), e.getValue().min(q));
            }
            d = new Demand(d.stage(), common, d.gross().min(other.gross()));
            if (contains(d)) return;
        }
        if (d.stage() == 0) questions.intersects(d, Probe.START);
        layer.add(d);
        todo.add(d);
    }

    // Is this a possible starting stock, a candidate for the queue,
    // or an absent cone that must be discharged during replay?
    private enum Probe { START, CANDIDATE, OMITTED }

    // A target loan is a valid conditional word but has no refill
    // objective. Keep the invoice intact and derive the questions from
    // its mathematical scope in both the continuation and the checker.
    private static EnumSet<Claim> objectives(Certificate current, boolean seeds) {
        var result = EnumSet.noneOf(Claim.class);
        if (current.witness() == null) result.add(ORIGINAL_INFEASIBLE);
        if (!CapturedProof.refillBill(current.evidence().bill(), current.request().target()).isEmpty()) {
            result.add(REFILL_TYPES);
            result.add(REFILL_PARETO);
        }
        if (seeds) {
            result.add(SEED_TYPES);
            result.add(SEED_PARETO);
        }
        return result;
    }

    static boolean outstanding(Certificate current, boolean seeds) {
        return !current.evidence().claims().containsAll(objectives(current, seeds));
    }

    // For an outstanding claim ask what a counterexample could start
    // with. Inside a word a key which never grows still has that bound.
    // Unmeasured keys are granted for free. A skipped cone is checked
    // with this same theorem on replay, independently of search choices.
    private final Set<Integer> growing = new HashSet<>();
    private final class Questions {
        final Map<Integer, BigInteger> bill;
        final Map<Integer, Long> seeds;
        final Set<Integer> protectedKeys;
        // Search keeps only live objectives. Replay starts from every
        // legal question and checks each requested conclusion afterwards.
        final Set<Claim> open;
        int surplus;
        BigInteger allowance = ONE.negate();

        Questions(Certificate current, Set<Integer> protectedKeys, boolean search) {
            var e = current.evidence();
            this.protectedKeys = protectedKeys;
            bill = CapturedProof.refillBill(e.bill(), order.target());
            var word = current.witness() != null ? current.witness() : e.conditional();
            seeds = word == null ? Map.of() : word.seeds();
            open = objectives(current, protectedKeys != null);
            if (protectedKeys != null) {
                for (var entry : seeds.entrySet()) {
                    meter.scan();
                    if (entry.getValue() > order.requiredSeeds().getOrDefault(entry.getKey(), 0L)) surplus++;
                }
            }
            if (search) open.removeAll(e.claims());
            for (var q : bill.values()) {
                meter.work();
                meter.wide(q);
                allowance = allowance.add(q);
            }
        }

        // If every complete firing conserves or loses units, the prefix
        // has spent at least node.spent. Initial units that could never
        // have been consumed still occupy their original coordinates.
        // Thus even the sum of all movable stock and all purchases must
        // cover the remaining deficit. A strict invoice reduction saves
        // at least one unit. No mass restriction is used on seed supply.
        boolean intersects(Demand d, Probe probe) {
            boolean initial = probe == Probe.START, discharge = probe != Probe.CANDIDATE;
            if (initial && d.gross().signum() > 0) return false;
            BigInteger deficitFloor = nodes.get(d.stage()).spent.subtract(supply);
            int distinct = 0, extra = 0, equal = 0, matchedSeeds = 0;
            boolean target = false, affordable = true, available = true;
            for (var e : d.amounts().entrySet()) {
                meter.scan();
                int key = e.getKey();
                var stock = PlanningInventory.exactAmount(order.stock(), key);
                if (stock.bitLength() > Long.SIZE) meter.wide(stock);
                var deficit = e.getValue().subtract(stock);
                if (!initial) {
                    if (conserves) deficitFloor = deficitFloor.add(movable.contains(key) ? e.getValue() : deficit.max(ZERO));
                    if (growing.contains(key)) continue;
                }
                if (deficit.signum() > 0) {
                    distinct++;
                    if (key == order.target()) target = true;
                    int c = deficit.compareTo(bill.getOrDefault(key, ZERO));
                    if (c > 0) affordable = false;
                    if (c == 0) equal++;
                }
                if (protectedKeys != null && protectedKeys.contains(key)) {
                    long required = order.requiredSeeds().getOrDefault(key, 0L);
                    if (required == 0) extra++;
                    long seed = seeds.getOrDefault(key, 0L);
                    int c = e.getValue().compareTo(valueOf(seed));
                    if (c > 0) available = false;
                    if (c == 0 && seed > required) matchedSeeds++;
                }
            }
            boolean hit = false;
            if (!target) {
                boolean reachable = initial || !conserves || deficitFloor.signum() <= 0;
                if (reachable && distinct == 0) hit |= hit(ORIGINAL_INFEASIBLE, discharge);
                if ((bill.size() > 1 || reachable) && distinct < bill.size()) hit |= hit(REFILL_TYPES, discharge);
                if (affordable && equal < bill.size() && (initial || !conserves || deficitFloor.compareTo(allowance) <= 0)) hit |= hit(REFILL_PARETO, discharge);
            }
            if (order.requiredSeeds().size() + extra < seeds.size()) hit |= hit(SEED_TYPES, discharge);
            if (available && matchedSeeds < surplus) hit |= hit(SEED_PARETO, discharge);
            return hit;
        }

        private boolean hit(Claim claim, boolean discharge) {
            return discharge ? open.remove(claim) : open.contains(claim);
        }
    }

    static final class Search implements AutoCloseable {
        private final CapturedEnvelope model;
        private final Certificate current;
        private final Questions questions;
        private final Queue<Demand> todo = new ArrayDeque<>();
        private int next = -1;
        private Family family;
        private Demand at;
        private int index;
        private Certificate result;
        Search(Certificate proof, PlanningBudget account, Set<Integer> protectedKeys) {
            current = proof;
            model = new CapturedEnvelope(proof.request(), account, null);
            questions = model.new Questions(proof, protectedKeys, true);
        }
        Certificate result() { return result; }
        boolean step() {
            try {
                if (questions.open.isEmpty()) return true;
                if (next < 0) {
                    model.meter.keep(1024L + (questions.protectedKeys == null ? 0L : 64L * questions.protectedKeys.size()));
                    next = 0;
                }
                var patterns = current.snapshot().patterns();
                if (next < patterns.size()) {
                    if (family == null) family = model.new Family(patterns.get(next));
                    if (family.step()) { family = null; next++; }
                    return false;
                }
                if (next == patterns.size()) {
                    model.insert(model.goal(), todo, questions);
                    next++;
                }
                if (at == null && !todo.isEmpty()) {
                    var candidate = todo.remove();
                    for (var d : model.nodes.get(candidate.stage()).layer(candidate.gross())) {
                        model.meter.scan();
                        if (candidate == d) { at = candidate; index = 0; break; }
                    }
                    if (at != null || !todo.isEmpty()) return false;
                }
                if (at != null) {
                    var edges = model.nodes.get(at.stage()).arcs;
                    if (index < edges.size()) model.insert(model.predecessor(at, edges.get(index++)), todo, questions);
                    if (index == edges.size()) at = null;
                    if (at != null || !todo.isEmpty()) return false;
                }
                var e = current.evidence();
                if (!questions.open.isEmpty()) {
                    var basis = new ArrayList<Demand>();
                    // Each retained demand paid for the reference in its
                    // final certificate on admission to the basis.
                    for (var node : model.nodes)
                        for (var group : node.basis.values()) basis.addAll(group);
                    var closed = new ArrayList<>(e.envelopes());
                    closed.add(new Envelope(questions.open, basis));
                    var joined = EnumSet.copyOf(questions.open);
                    joined.addAll(e.claims());
                    result = new Certificate(current.snapshot(), current.request(), current.coverage(), current.witness(),
                            new Evidence(GraphMode.FULL, e.conditional(), e.bill(), joined, e.valuations(), e.projections(), closed));
                }
                return true;
            } catch (Full declined) {
                return true;
            }
        }
        @Override public void close() { model.meter.release(); }
    }

    // No queue, dominance pruning, widening or stopping decisions are
    // replayed. Check inclusion of the goal and every one-step preimage.
    static Set<Claim> verify(Certificate proof, List<Demand> basis, Set<Integer> protectedKeys, Guard guard) {
        var model = new CapturedEnvelope(proof.request(), null, guard);
        for (var rule : proof.snapshot().patterns()) {
            var family = model.new Family(rule);
            while (!family.step()) { /* one checked incidence */ }
        }
        for (var d : basis) {
            guard.work(); guard.keep(384);
            require(d.stage() >= 0 && d.stage() < model.nodes.size() && d.gross().signum() >= 0);
            guard.integer(d.gross());
            require(d.gross().compareTo(valueOf(proof.request().forceCraft() ? proof.request().amount() : 0L)) <= 0);
            for (var e : d.amounts().entrySet()) {
                guard.work(); guard.integer(e.getValue());
                require(e.getKey() >= 0 && e.getKey() < proof.snapshot().resources() &&
                        !proof.request().external().contains(e.getKey()) && e.getValue().signum() > 0);
            }
            model.nodes.get(d.stage()).layer(d.gross()).add(d);
        }
        var questions = model.new Questions(proof, protectedKeys, false);
        var goal = model.goal();
        if (!model.contains(goal)) questions.intersects(goal, Probe.OMITTED);
        for (var d : basis) {
            guard.work();
            if (d.stage() == 0) questions.intersects(d, Probe.START);
            for (var arc : model.nodes.get(d.stage()).arcs) {
                var v = model.predecessor(d, arc);
                if (v != null && !model.contains(v)) questions.intersects(v, Probe.OMITTED);
            }
        }
        return questions.open;
    }
}
