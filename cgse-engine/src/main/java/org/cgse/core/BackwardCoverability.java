// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.BiPredicate;

/** Exact backward antichain; budgets return UNKNOWN, a checked fixpoint proves absence. */
final class BackwardCoverability<K> implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    enum Result {
        WITNESS,
        CLOSED,
        UNKNOWN
    }

    record Action<K>(PlanStep program, SequenceSummary<K> summary) {
        SummaryComputation<K> fold(PlanStep word, Action<K> other, Map<String, GraphRecipe<K>> recipes,
                                   PlanningBudget budget) {
            var known = new IdentityHashMap<PlanStep, SequenceSummary<K>>(2);
            known.put(program, summary);
            known.put(other.program, other.summary);
            return new SummaryComputation<>(word, recipes, budget, known);
        }
    }

    private record Node(List<BigInteger> required, Node next, PlanStep edge, int depth, int risk) {}

    private static final class NoMemory extends RuntimeException {

        @Override
        public synchronized Throwable fillInStackTrace() {
            return this;
        }
    }

    private final List<K> keys;
    private final List<GraphRecipe<K>> recipes;
    private final List<Action<K>> actions = new ArrayList<>();
    private final List<Node> basis = new ArrayList<>();
    private final Deque<Node> pending = new ArrayDeque<>();
    private final PlanningBudget budget;
    private final List<BigInteger> initial, goal;
    private final Map<K, Integer> positions = new HashMap<>();
    private final BitSet unbounded = new BitSet();
    private final boolean witnessOnly;
    // A priced coordinate is a witness-only query. Every predecessor
    // remains valid as its opening allowance shrinks. Only the initial
    // marking and the optional startup relaxation depend on that bound.
    private int priced = -1;
    private BigInteger floor;
    private Node reached, resumeNode;
    private long work, stepStarted;
    private Node active;
    private boolean retain, rejected, singlePending, promoted;
    private BiPredicate<? super K, BigInteger> restricted;
    private int currentRisk;
    private int cursor, verifyNode, verifyRecipe;
    private boolean verifying;
    private boolean startupDone, startupChanged, startupVerifying;
    private int startupCursor;
    private long memory, expanded;
    private Result result;
    private PlanStep witness;
    private enum Arm { BACKWARD, FORWARD, PDR, INDUCTION }
    private AnytimeQueue portfolio;
    private PdrCoverability<K> pdr;
    private ForwardCoverability<K> forward;
    private CountInduction<K> induction;
    private boolean childWitness, portfolioStarted;

    BackwardCoverability(List<GraphRecipe<K>> recipes, Map<K, BigInteger> stock, Map<K, BigInteger> goals,
                         Set<K> external, Collection<Action<K>> macros, PlanningBudget budget) {
        this(recipes, stock, goals, external, macros, budget, false);
    }

    BackwardCoverability(List<GraphRecipe<K>> recipes, Map<K, BigInteger> stock, Map<K, BigInteger> goals,
                         Set<K> external, Collection<Action<K>> macros, PlanningBudget budget, boolean witnessOnly) {
        this.recipes = List.copyOf(recipes);
        this.budget = budget;
        this.witnessOnly = witnessOnly;
        stepStarted = budget.threadTicks();
        Set<K> all = new LinkedHashSet<>(stock.keySet());
        all.addAll(goals.keySet());
        for (var recipe : recipes) {
            all.addAll(recipe.inputs().keySet());
            all.addAll(recipe.outputs().keySet());
        }
        all.removeAll(external);
        keys = List.copyOf(all);
        for (int i = 0; i < keys.size(); i++) positions.put(keys.get(i), i);
        initial = new ArrayList<>(keys.size());
        for (K key : keys) initial.add(stock.getOrDefault(key, BigInteger.ZERO));
        goal = keys.stream().map(key -> goals.getOrDefault(key, BigInteger.ZERO)).toList();
        if (recipes.stream().anyMatch(GraphRecipe::batchSensitiveInputs)) {
            result = Result.UNKNOWN;
            return;
        }
        actions.addAll(macros);
        for (var recipe : recipes) actions.add(new Action<>(new PlanStep.Batch(recipe.id(), 1), SequenceSummary.recipe(recipe)));
        try {
            remember(new Node(goal, null, null, 0, 0), false);
        } catch (NoMemory limit) {
            finish(Result.UNKNOWN);
        } catch (PlanningBudget.Exhausted | java.util.concurrent.CancellationException failure) {
            // Admission can fail after the first antichain node was reserved.
            // A throwing constructor cannot be closed by its caller.
            close(); throw failure;
        } finally {
            work += charges.add(budget, stepStarted);
        }
    }

    void priceOpening(K key, BigInteger held) {
        if (!witnessOnly || expanded != 0 || priced >= 0) throw new IllegalStateException("Invalid opening domain");
        priced = positions.get(key);
        if (held.signum() < 0 || held.compareTo(initial.get(priced)) > 0)
            throw new IllegalArgumentException("Opening below held inventory");
        floor = held;
        retain = true;
    }

    /** Resume only after the enclosing physical order accepted this bill.
     * A failed schedule never narrows the space of other schedules. */
    boolean improveOpening(BigInteger payment) {
        if (priced < 0 || result != Result.WITNESS || payment.signum() < 0)
            throw new IllegalStateException("Opening without witness");
        if (payment.signum() == 0) return false;
        var next = floor.add(payment).subtract(BigInteger.ONE);
        if (next.compareTo(initial.get(priced)) >= 0) return false;
        if (!resumeAfterRejection()) return false;
        initial.set(priced, next);
        resumeNode = reached;
        reached = null;
        unbounded.clear();
        startupDone = startupVerifying = startupChanged = false;
        startupCursor = 0;
        return true;
    }

    // A cover of a relaxed marking may fail a physical constraint.
    // Keep the original queue and debit meter until its owner responds.
    void retainFrontier() { retainFrontier((key, initial) -> initial.signum() > 0); }

    void retainFrontier(BiPredicate<? super K, BigInteger> restricted) {
        retain = true;
        this.restricted = restricted;
    }

    // A relaxed marking can hide a clean tool read behind a physical
    // self-return. Keep their suffixes distinct. Macros are opaque and
    // positions above 30 share a bit. Collisions may hide alternatives.
    // Only frontier diversity uses this mask. Never use it for closure
    // or to assert that a physical word satisfies a seed bound.
    private int suffixRisk() {
        if (restricted == null) return 0;
        budget.wordOperations(3, 1);
        int row = cursor - 1 - (actions.size() - recipes.size());
        if (row < 0 || active.risk() == -1) return -1;
        var recipe = recipes.get(row);
        int mask = active.risk();
        if (!recipe.hasInputReturns()) return mask;
        var consumed = recipe.inputs();
        var produced = recipe.executionOutputs();
        boolean scanInputs = consumed.size() < produced.size();
        var other = scanInputs ? produced : consumed;
        for (var key : (scanInputs ? consumed : produced).keySet()) {
            budget.wordOperations(1, 2);
            if (!other.containsKey(key)) continue;
            budget.wordOperations(3, 2);
            var pos = positions.get(key);
            if (pos != null && restricted.test(key, initial.get(pos)))
                mask |= 1 << Math.min(31, pos);
        }
        return mask;
    }

    private boolean subsumes(Node x, Node y) {
        if (!leq(x.required(), y.required())) return false;
        if (restricted == null) return true;
        charge();
        if ((x.risk() & ~y.risk()) == 0) return true;
        // Outside the startup box there is no executable prefix. Keep
        // ordinary dominance there. Closure always rechecks raw arcs.
        for (int k = 0; k < keys.size(); k++) {
            charge();
            if (!unbounded.get(k) && initial.get(k).compareTo(y.required().get(k)) < 0) return true;
        }
        return false;
    }

    boolean resumeAfterRejection() {
        if (!retain || result != Result.WITNESS || active == null && !childWitness) return false;
        // A relaxed witness failed an extra physical condition. Preserve the
        // backward alternatives but retire every source of closure claims.
        closePortfolio();
        childWitness = false;
        witness = null;
        result = null;
        rejected = true;
        return true;
    }

    boolean step() {
        stepStarted = budget.threadTicks();
        try {
            if (result != null) return true;
            // First perform the startup check and the immediate predecessors.
            // A rejected marking or a witness-only model never opens proof arms.
            if (!portfolioStarted && !witnessOnly && !rejected && active == null &&
                    expanded > 0 && !pending.isEmpty()) {
                portfolioStarted = true;
                portfolio = new AnytimeQueue(budget);
                portfolio.add(Arm.BACKWARD);
                portfolio.add(Arm.FORWARD);
                portfolio.add(Arm.PDR);
                portfolio.add(Arm.INDUCTION);
            }
            return portfolio == null ? advance() : visit();
        } finally {
            work += charges.add(budget, stepStarted);
        }
    }

    private long usedWork() {
        return work + charges.pending(budget, stepStarted);
    }

    private boolean visit() {
        var ticket = portfolio.select();
        try (var turn = ticket.begin()) {
            Result outcome;
            PlanStep path;
            switch ((Arm) ticket.key()) {
                case BACKWARD -> { return advance(); }
                case FORWARD -> {
                    if (forward == null) forward = new ForwardCoverability<>(recipes, keys, initial, goal, actions, budget);
                    if (!forward.step()) return false;
                    outcome = forward.result();
                    path = forward.witness();
                    forward.close();
                    forward = null;
                }
                case PDR -> {
                    if (pdr == null) pdr = new PdrCoverability<>(recipes, keys, initial, goal, actions, budget);
                    if (!pdr.step()) return false;
                    outcome = pdr.result();
                    path = pdr.witness();
                    pdr.close();
                    pdr = null;
                }
                case INDUCTION -> {
                    if (induction == null) induction = new CountInduction<>(recipes, keys, initial, goal, budget);
                    if (!induction.step()) return false;
                    outcome = induction.result();
                    path = induction.witness();
                    induction.close();
                    induction = null;
                }
                default -> throw new AssertionError();
            }
            ticket.finish();
            if (outcome == Result.UNKNOWN) return false;
            // Each arm validates and archives its own original-arc closure.
            // A child result cannot certify the unfinished backward antichain.
            witness = path;
            result = outcome;
            if (retain && outcome == Result.WITNESS) {
                childWitness = true;
                closePortfolio();
            } else close();
            return true;
        }
    }

    private boolean advance() {
        try {
            charge();
            if (!startupDone) {
                startupStep();
                return startupVerifying && startupCursor == recipes.size() && finish(Result.CLOSED);
            }
            if (verifying) return verifyStep();
            if (resumeNode != null) {
                Node node = resumeNode;
                resumeNode = null;
                remember(node, true);
                return result != null;
            }
            if (singlePending) {
                singlePending = false;
                return single(actions.get(cursor - 1));
            }
            if (active == null) {
                if (pending.isEmpty()) {
                    // Dominance compares markings, not the set of
                    // realizations. No closure proof after rejection.
                    if (rejected || witnessOnly) return finish(Result.UNKNOWN);
                    // Check the closure again with ORIGINAL input/output arcs.
                    // A missed predecessor, stale antichain label or unsafe
                    // macro cannot turn a search failure into an absence proof.
                    if (!covered(goal)) throw new IllegalStateException("Missing coverability goal");
                    verifying = true;
                    return false;
                }
                active = pending.removeFirst();
                if (!basis.contains(active)) {
                    active = null;
                    return false;
                }
                expanded++;
                promoted = false;
                cursor = 0;
            }
            if (cursor == actions.size()) {
                active = null;
                return false;
            }
            var action = actions.get(cursor++);
            currentRisk = suffixRisk();
            // Long demand is represented by a calculated repetition as well as
            // the original edge. The latter remains, so this shortcut cannot
            // remove an alternative start or interleaving.
            BigInteger times = BigInteger.ONE, ceiling = null;
            for (int k = 0; k < keys.size(); k++) {
                charge();
                BigInteger gain = action.summary().delta(keys.get(k));
                if (gain.signum() > 0) {
                    // Stop when a positive repeat reaches its startup floor.
                    // More runs cannot reduce that debit, and may consume
                    // feed needed for another arm or invent a return seed.
                    BigInteger baseline = k == priced ? floor.max(action.summary().required(keys.get(k))) : initial.get(k);
                    BigInteger want = active.required().get(k).subtract(baseline);
                    if (want.signum() > 0) times = times.max(CheckedAmounts.ceilDiv(want, gain));
                } else if (priced >= 0 && gain.signum() < 0 && !unbounded.get(k)) {
                    // Both the last start and the suffix must be funded.
                    // This limits the jump only. The unit edge stays live.
                    BigInteger bound = initial.get(k).subtract(active.required().get(k)).divide(gain.negate())
                            .min(initial.get(k).subtract(action.summary().required(keys.get(k)))
                                    .divide(gain.negate()).add(BigInteger.ONE));
                    ceiling = ceiling == null ? bound : ceiling.min(bound);
                }
            }
            if (ceiling != null) times = times.min(ceiling);
            if (times.compareTo(BigInteger.ONE) > 0) {
                var repeated = action.summary().repeat(times);
                predecessor(repeated, PlanStep.repeat(action.program(), times));
                if (result != null) {
                    singlePending = retain;
                    return true;
                }
            }
            return single(action);
        } catch (NoMemory limit) {
            return finish(Result.UNKNOWN);
        }
    }

    private boolean single(Action<K> action) {
        predecessor(action.summary(), action.program());
        return result != null;
    }

    private void startupStep() {
        if (startupCursor < recipes.size()) {
            var recipe = recipes.get(startupCursor++);
            for (var input : recipe.inputs().entrySet()) {
                charge();
                Integer key = positions.get(input.getKey());
                if (key != null && !unbounded.get(key) && initial.get(key).compareTo(BigInteger.valueOf(input.getValue())) < 0) return;
            }
            for (K output : recipe.outputs().keySet()) {
                charge();
                Integer key = positions.get(output);
                if (key != null && !unbounded.get(key)) {
                    if (startupVerifying) throw new IllegalStateException("Invalid startup invariant");
                    unbounded.set(key);
                    startupChanged = true;
                }
            }
            return;
        }
        startupCursor = 0;
        if (startupChanged) {
            startupChanged = false;
            return;
        }
        for (int k = 0; k < keys.size(); k++) if (!unbounded.get(k) && initial.get(k).compareTo(goal.get(k)) < 0) {
            // No reachable marking can exceed this finite component of the
            // optimistic box. Recheck every original transition before using it.
            startupVerifying = true;
            return;
        }
        startupDone = true;
    }

    private void predecessor(SequenceSummary<K> action, PlanStep edge) {
        var after = active.required();
        var before = new ArrayList<BigInteger>(keys.size());
        int fewer = 0;
        for (int k = 0; k < keys.size(); k++) {
            charge();
            K key = keys.get(k);
            var need = action.required(key).max(after.get(k).subtract(action.delta(key)));
            before.add(need);
            if (!promoted && !need.equals(after.get(k))) {
                if (after.get(k).compareTo(initial.get(k)) > 0) fewer++;
                if (need.compareTo(initial.get(k)) > 0) fewer--;
            }
        }
        remember(new Node(List.copyOf(before), active, edge, active.depth() + 1, currentRisk), fewer > 0);
    }

    private boolean verifyStep() {
        Node node = basis.get(verifyNode);
        if (verifyRecipe == 0 && leq(node.required(), initial)) throw new IllegalStateException("Invalid coverability exclusion");
        if (verifyRecipe < recipes.size()) {
            var recipe = recipes.get(verifyRecipe);
            var before = new ArrayList<BigInteger>();
            for (int k = 0; k < keys.size(); k++) {
                charge();
                K key = keys.get(k);
                BigInteger in = BigInteger.valueOf(recipe.inputs().getOrDefault(key, 0L));
                BigInteger out = BigInteger.valueOf(recipe.outputs().getOrDefault(key, 0L));
                before.add(in.add(node.required().get(k).subtract(out).max(BigInteger.ZERO)));
            }
            if (!covered(before)) {
                // A predecessor outside the optimistic startup box was never
                // put on the word queue. Add its excluded cone to the proof
                // frontier. The growing frontier is itself rechecked against
                // every original recipe before CLOSED can be returned.
                int k = outside(before);
                if (k < 0) throw new IllegalStateException("Invalid coverability fixpoint");
                reserveNode();
                var bound = new ArrayList<>(Collections.nCopies(keys.size(), BigInteger.ZERO));
                bound.set(k, initial.get(k).add(BigInteger.ONE));
                basis.add(new Node(List.copyOf(bound), null, null, 0, 0));
            }
            if (++verifyRecipe < recipes.size()) return false;
        }
        verifyRecipe = 0;
        return ++verifyNode == basis.size() && finish(Result.CLOSED);
    }

    private boolean covered(List<BigInteger> vector) {
        for (Node node : basis) if (leq(node.required(), vector)) return true;
        return false;
    }

    private int outside(List<BigInteger> vector) {
        for (int k = unbounded.nextClearBit(0); k < keys.size(); k = unbounded.nextClearBit(k + 1)) {
            charge();
            if (vector.get(k).compareTo(initial.get(k)) > 0) return k;
        }
        return -1;
    }

    private void reserveNode() {
        long bytes = 192L + keys.size() * 96L;
        if (!budget.tryReserveSpare(bytes)) {
            // The independent probes hold no premise of this predecessor.
            // Keep the original antichain, queue and retained suffixes.
            // Never restart a discarded probe at the next node.
            if (portfolio != null) closePortfolio();
            if (!budget.tryReserve(bytes)) throw new NoMemory();
        }
        memory += bytes;
    }

    private void remember(Node node, boolean nearer) {
        for (Node old : basis) if (subsumes(old, node)) return;
        // A terminal predecessor needs no new antichain entry or sibling.
        // The caller still checks bindings, stock and the full physical word.
        if (leq(node.required(), initial)) {
            var path = new ArrayList<PlanStep>(node.depth());
            for (Node n = node; n.next() != null; n = n.next()) path.add(n.edge());
            if (priced >= 0) reached = node;
            witness = new PlanStep.Sequence(path);
            finish(Result.WITNESS);
            return;
        }
        // No executable prefix can supply a coordinate that the original
        // startup closure kept finite above its initial marking.
        if (startupDone && outside(node.required()) >= 0) return;
        reserveNode();
        basis.removeIf(old -> subsumes(node, old));
        basis.add(node);
        // Independent deficits otherwise enumerate every subset before one
        // complete prefix. Follow the first strict decrease in missing
        // coordinates and retain every sibling in discovery order.
        if (nearer) {
            pending.addFirst(node);
            promoted = true;
        } else pending.addLast(node);
    }

    private boolean leq(List<BigInteger> left, List<BigInteger> right) {
        for (int i = 0; i < left.size(); i++) {
            charge();
            if (left.get(i).compareTo(right.get(i)) > 0) return false;
        }
        return true;
    }

    private void charge() {
        budget.check();
    }

    private boolean finish(Result value) {
        boolean completeDomain = !witnessOnly && !rejected;
        if (!completeDomain && value != Result.WITNESS) value = Result.UNKNOWN;
        if (value == Result.CLOSED) budget.exportProof(sink -> {
            long cells = (long) keys.size() * (2L * recipes.size() + 2 + basis.size());
            if (!sink.prepare(cells + recipes.size() + basis.size(), 96L * cells)) return;
            List<List<BigInteger>> inputs = new ArrayList<>(), outputs = new ArrayList<>();
            for (var recipe : recipes) {
                inputs.add(keys.stream().map(key -> BigInteger.valueOf(recipe.inputs().getOrDefault(key, 0L))).toList());
                outputs.add(keys.stream().map(key -> BigInteger.valueOf(recipe.outputs().getOrDefault(key, 0L))).toList());
            }
            sink.add(new ExecutionProof.Certificate("coverability:captured_stock_goals", startupVerifying ? ExecutionProof.Kind.STARTUP_BOX : ExecutionProof.Kind.BACKWARD_CLOSURE,
                    initial, goal, inputs, outputs, basis.stream().map(Node::required).toList(), startupVerifying ? unbounded.stream().boxed().collect(java.util.stream.Collectors.toSet()) : Set.of()));
        });
        result = value;
        budget.note("backward_cover", "result=" + value + "; antichain=" + basis.size() + "; expanded=" + expanded + "; work=" + usedWork());
        if (!retain || value != Result.WITNESS) close();
        else closePortfolio();
        return true;
    }

    Result result() {
        return result;
    }

    PlanStep witness() {
        return witness;
    }

    private void closePortfolio() {
        portfolio = null;
        if (induction != null) induction.close();
        induction = null;
        if (forward != null) forward.close();
        forward = null;
        if (pdr != null) pdr.close();
        pdr = null;
    }

    @Override
    public void close() {
        closePortfolio();
        restricted = null;
        basis.clear();
        pending.clear();
        active = reached = resumeNode = null;
        budget.release(memory);
        memory = 0;
    }
}
