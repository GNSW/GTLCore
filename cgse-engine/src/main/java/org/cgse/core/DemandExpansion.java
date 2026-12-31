// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Builds an executable prefix before repeating it. Failed orderings
 * produce no exclusion. A returned word still needs physical verification.
 */
final class DemandExpansion<K> implements AutoCloseable {

    private final Map<String, GraphRecipe<K>> recipes;
    private final Map<K, List<GraphRecipe<K>>> producers = new HashMap<>();
    private final Map<K, BigInteger> held;
    private Map<K, BigInteger> goals;
    private final PlanningBudget budget;
    private final Iterator<GraphRecipe<K>> indexing;
    private final Deque<Frame> frames = new ArrayDeque<>();
    private final Map<K, Frame> active = new HashMap<>();
    private final List<Change<K>> undo = new ArrayList<>();
    private final List<PlanStep> path = new ArrayList<>();
    private final Map<PlanStep, SequenceSummary<K>> summaries = new IdentityHashMap<>();
    private final Map<K, Object> observed = new HashMap<>();
    private final Revisit roots = new Revisit();
    private long memory;
    private int phase;
    private boolean failed;
    private boolean protectFinalGoals;
    private final Set<K> external;
    private PlanStep result;
    private Frame satisfiedAncestor;

    DemandExpansion(Map<String, GraphRecipe<K>> recipes, Map<K, BigInteger> held, Map<K, BigInteger> goals, PlanningBudget budget) {
        this(recipes, held, goals, Set.of(), budget);
    }

    /** The owner supplies external ports. Keep their exact prefix requirements in the program. */
    DemandExpansion(Map<String, GraphRecipe<K>> recipes, Map<K, BigInteger> held, Map<K, BigInteger> goals,
                    Set<K> supplied, PlanningBudget budget) {
        this.recipes = recipes;
        this.held = new HashMap<>(held);
        this.goals = goals;
        this.budget = budget;
        indexing = recipes.values().iterator();
        // The prefix and external ports become one lease, including on admission failure.
        external = Set.copyOf(supplied);
        reserve(256L + 96L * (held.size() + (long) goals.size()) + (external.isEmpty() ? 0 : 64L + 48L * external.size()));
    }

    /** Optional executable ordering: reserve other final goals at each root
     * delivery, while internal production may still borrow and return them. */
    DemandExpansion<K> protectFinalGoals() { protectFinalGoals = true; return this; }

    boolean step() {
        budget.check();
        if (failed || result != null) return true;
        if (phase == 0) {
            if (indexing.hasNext()) {
                GraphRecipe<K> recipe = indexing.next();
                for (K key : recipe.inputs().keySet()) observe(key);
                for (K key : recipe.executionOutputs().keySet()) {
                    budget.check();
                    producers.computeIfAbsent(key, ignored -> new ArrayList<>()).add(recipe);
                    reserve(96);
                }
                return false;
            }
            for (K key : goals.keySet()) observe(key);
            phase = 1;
        }
        if (satisfiedAncestor != null) {
            Frame satisfied = satisfiedAncestor;
            satisfiedAncestor = null;
            // Making a selected input may already supply an ancestor's actual
            // goal as a coproduct. Keep this executable prefix and discard the
            // now-unnecessary intermediate request, not its produced material.
            if (active.get(satisfied.key) == satisfied && amount(satisfied.key).compareTo(satisfied.wanted) >= 0) {
                while (frames.peek() != satisfied) {
                    budget.check();
                    pop(true);
                }
            }
        }
        if (frames.isEmpty()) {
            for (var goal : goals.entrySet()) {
                budget.check();
                if (!external.contains(goal.getKey()) && amount(goal.getKey()).compareTo(goal.getValue()) < 0) {
                    if (roots.stalled(goal.getKey())) return failed = true;
                    push(goal.getKey(), goal.getValue());
                    return false;
                }
            }
            result = new PlanStep.Sequence(path);
            return true;
        }
        Frame frame = frames.peek();
        if (frame.summary != null) {
            if (!frame.summary.step()) return false;
            SequenceSummary<K> summary = frame.summary.result();
            frame.summary = null;
            if (summaries.putIfAbsent(frame.body, summary) == null)
                reserve(128L + 96L * (summary.required().size() + summary.delta().size() + summary.peak().size()));
            BigInteger gain = summary.delta(frame.key);
            if (gain.signum() <= 0) {
                if (frame.prefixSummary || frame.reentry || frame.peeledPrefix != null) {
                    frame.prefixSummary = false;
                    frame.reentry = false;
                    frame.peeledPrefix = null;
                    frame.body = null;
                    frame.unitStarted = false;
                } else reject(frame);
                return false;
            }
            BigInteger gap = frame.wanted.subtract(amount(frame.key));
            BigInteger repeats = gap.signum() <= 0 ? BigInteger.ZERO : CheckedAmounts.ceilDiv(gap, gain);
            for (K key : summary.delta().keySet()) {
                budget.check();
                if (external.contains(key)) continue;
                BigInteger current = amount(key), need = summary.required(key), change = summary.delta(key);
                if (current.compareTo(need) < 0) {
                    repeats = BigInteger.ZERO;
                    break;
                }
                if (change.signum() < 0) {
                    repeats = repeats.min(current.subtract(need).divide(change.negate()).add(BigInteger.ONE));
                    if (protectFinalGoals && frames.size() == 1 && !key.equals(frame.key))
                        repeats = repeats.min(current.subtract(goals.getOrDefault(key, BigInteger.ZERO))
                                .max(BigInteger.ZERO).divide(change.negate()));
                }
                Frame ancestor = active.get(key);
                if (change.signum() > 0 && ancestor != null && ancestor != frame) {
                    // Stop at the first useful coproduct breakpoint. Fully
                    // expanding the selected intermediate can manufacture far
                    // more than needed, or consume another branch's seed.
                    BigInteger ancestorGap = ancestor.wanted.subtract(current);
                    if (ancestorGap.signum() > 0)
                        repeats = repeats.min(CheckedAmounts.ceilDiv(ancestorGap, change));
                }
            }
            // One iteration has already run. Replace its trace by a compressed
            // body, avoiding duplicate subtrees at every nesting level.
            BigInteger extra = repeats;
            if (extra.signum() > 0) {
                for (var change : summary.delta().entrySet()) {
                    budget.check();
                    if (external.contains(change.getKey())) continue;
                    set(change.getKey(), amount(change.getKey()).add(change.getValue().multiply(extra)));
                }
                if (frame.reentry) append(PlanStep.repeat(frame.body, extra));
                else {
                    truncate(frame.prefixSummary ? frame.originalPath : frame.unitPath);
                    if (frame.peeledPrefix != null) frame.peeledPrefix.forEach(this::append);
                    if (frame.body instanceof PlanStep.Batch batch)
                        append(PlanStep.batch(batch.recipe(), BigInteger.valueOf(batch.runs()).multiply(extra.add(BigInteger.ONE))));
                    else append(PlanStep.repeat(frame.body, extra.add(BigInteger.ONE)));
                }
            }
            if (extra.signum() == 0 && !frame.prefixSummary && !frame.reentry &&
                    amount(frame.key).compareTo(frame.wanted) < 0 && frame.body instanceof PlanStep.Sequence sequence &&
                    sequence.children().size() > 1 && sequence.children().get(0) instanceof PlanStep.Batch setup &&
                    !touches(setup, frame.key)) {
                // Factor one-time seed setup out of an otherwise repeatable
                // inner process. The suffix has already run once; its complete
                // prefix requirements must be funded before adding any repeats.
                if (frame.peeledPrefix == null) frame.peeledPrefix = new ArrayList<>();
                int offset = firstPossibleSuffix(sequence.children(), frame.key, summary);
                if (offset > 0) {
                    frame.peeledPrefix.addAll(sequence.children().subList(0, offset));
                    List<PlanStep> suffix = sequence.children().subList(offset, sequence.children().size());
                    frame.body = suffix.size() == 1 ? suffix.get(0) : new PlanStep.Sequence(suffix);
                    reserve(80L + 8L * suffix.size());
                    frame.summary = new SummaryComputation<>(frame.body, recipes, budget, summaries);
                    return false;
                }
            }
            if (!frame.prefixSummary && !frame.reentry && amount(frame.key).compareTo(frame.wanted) < 0 &&
                    frame.peeledPrefix == null &&
                    frame.unitPath > 0 && path.get(frame.unitPath - 1) instanceof PlanStep.Batch loan && loan.runs() == 1 &&
                    reopens(loan, summary)) {
                // A parent may already have lent a catalyst before this demand
                // starts. Its first body returns that catalyst, so the body alone
                // cannot repeat. Match loan + body as a new cycle, independently
                // summarize it, and append only its future executions.
                frame.reentry = true;
                frame.body = new PlanStep.Sequence(List.of(loan, frame.body));
                reserve(80);
                frame.summary = new SummaryComputation<>(frame.body, recipes, budget, summaries);
                return false;
            }
            frame.reentry = false;
            frame.peeledPrefix = null;
            frame.body = null;
            frame.unitStarted = false;
            if (!frame.prefixSummary && frames.size() == 1 && frame.unitPath > frame.originalPath &&
                    amount(frame.key).compareTo(frame.wanted) < 0) {
                // A shared cycle may alternate several different input routes:
                // each individual iteration drains a finite intermediate, while
                // their composition restores it. Compile that actual prefix as
                // one macro and apply the same exact requirement/delta check.
                // Never extrapolate from net target output alone.
                frame.prefixSummary = true;
                List<PlanStep> prefix = path.subList(frame.originalPath, path.size());
                frame.body = new PlanStep.Sequence(prefix);
                reserve(64L + 8L * prefix.size());
                frame.summary = new SummaryComputation<>(frame.body, recipes, budget, summaries);
            } else frame.prefixSummary = false;
            return false;
        }
        if (amount(frame.key).compareTo(frame.wanted) >= 0) {
            pop(true);
            return false;
        }
        if (frame.recipe == null) {
            if (frame.producer >= frame.alternatives.size()) {
                pop(false);
                return false;
            }
            frame.recipe = frame.alternatives.get(frame.producer++);
        }
        if (!frame.unitStarted) {
            frame.children.reset();
            frame.unitStarted = true;
            frame.unitUndo = undo.size();
            frame.unitPath = path.size();
        }
        // Recheck all inputs after a child completes: producing a later input
        // may temporarily consume and return an earlier catalyst.
        for (var input : frame.recipe.inputs().entrySet()) {
            budget.check();
            if (external.contains(input.getKey())) continue;
            BigInteger wanted = BigInteger.valueOf(input.getValue());
            if (protectFinalGoals && frames.size() == 1 && !input.getKey().equals(frame.key))
                wanted = wanted.add(goals.getOrDefault(input.getKey(), BigInteger.ZERO)
                        .subtract(BigInteger.valueOf(frame.recipe.outputs().getOrDefault(input.getKey(), 0L))).max(BigInteger.ZERO));
            if (amount(input.getKey()).compareTo(wanted) >= 0) continue;
            if (active.containsKey(input.getKey()) || frame.children.stalled(input.getKey())) reject(frame);
            else push(input.getKey(), wanted);
            return false;
        }
        for (var input : frame.recipe.inputs().entrySet()) {
            budget.check();
            if (external.contains(input.getKey())) continue;
            set(input.getKey(), amount(input.getKey()).subtract(BigInteger.valueOf(input.getValue())));
        }
        for (var output : frame.recipe.outputs().entrySet()) {
            budget.check();
            if (external.contains(output.getKey())) continue;
            set(output.getKey(), amount(output.getKey()).add(BigInteger.valueOf(output.getValue())));
        }
        append(new PlanStep.Batch(frame.recipe.id(), 1));
        // This payable firing already met the current goal. The summary
        // is needed only to justify a repetition. Preserve the concrete
        // prefix for its parent and let the normal completion check pop it.
        if (amount(frame.key).compareTo(frame.wanted) >= 0) return false;
        List<PlanStep> unit = path.subList(frame.unitPath, path.size());
        frame.body = unit.size() == 1 ? unit.get(0) : new PlanStep.Sequence(unit);
        reserve(64L + 8L * unit.size());
        frame.summary = new SummaryComputation<>(frame.body, recipes, budget, summaries);
        return false;
    }

    private void observe(K key) {
        budget.operation(PlanningBudget.Operation.SCAN, 0);
        if (!external.contains(key) && observed.putIfAbsent(key, this) == null) reserve(64);
    }

    // Only inputs and final balances influence demand expansion. Check the
    // first old value of every such coordinate touched since the checkpoint.
    // The identity tag deduplicates the undo log without copying inventory.
    private boolean unchanged(int mark) {
        Object visit = new Object();
        for (int i = mark; i < undo.size(); i++) {
            budget.check();
            var change = undo.get(i);
            Object tag = observed.replace(change.key(), visit);
            if (tag != null && tag != visit && !amount(change.key()).equals(change.previous())) return false;
        }
        return true;
    }

    // Brent cycle detection needs one checkpoint per active producer.
    // Repeating a demand with the same spendable stock retires only this
    // ordering. A different producer or changed allocation starts afresh.
    private final class Revisit {
        private K requested;
        private String loan;
        private int mark = -1;
        private long period, distance;

        boolean stalled(K next) {
            // A one-run predecessor can be reopened with the next demand.
            String tail = !path.isEmpty() && path.get(path.size() - 1) instanceof PlanStep.Batch batch &&
                    batch.runs() == 1 ? batch.recipe() : null;
            if (mark >= 0 && Objects.equals(next, requested) && Objects.equals(loan, tail) && unchanged(mark)) return true;
            if (mark < 0 || ++distance == period) {
                period = mark < 0 ? 1 : period * 2;
                requested = next;
                loan = tail;
                mark = undo.size();
                distance = 0;
            }
            return false;
        }

        void reset() { mark = -1; }
    }

    private BigInteger amount(K key) {
        return held.getOrDefault(key, BigInteger.ZERO);
    }

    private boolean reopens(PlanStep.Batch loan, SequenceSummary<K> summary) {
        GraphRecipe<K> recipe = recipes.get(loan.recipe());
        for (var input : summary.required().entrySet()) {
            budget.check();
            K key = input.getKey();
            if (!external.contains(key) && amount(key).compareTo(input.getValue()) < 0 &&
                    recipe.outputs().getOrDefault(key, 0L) > recipe.inputs().getOrDefault(key, 0L))
                return true;
        }
        return false;
    }

    private boolean touches(PlanStep.Batch batch, K key) {
        var recipe = recipes.get(batch.recipe());
        return recipe.inputs().containsKey(key) || recipe.outputs().containsKey(key);
    }

    /**
     * For an executable suffix S from the current stock H, prepending P can
     * require at most H + grossInputs(P). Even throwing every output of P
     * away and reserving the inputs of every firing before it starts would
     * suffice. Hence a deficit in PS has to be covered by removed inputs.
     * This test only rules out prefixes. Always check the actual suffix.
     */
    private int firstPossibleSuffix(List<PlanStep> steps, K target, SequenceSummary<K> summary) {
        long bytes = 96L + 144L * summary.required().size();
        if (!budget.tryReserve(bytes)) return 1;
        try {
            Map<K, BigInteger> deficits = new HashMap<>();
            for (var entry : summary.required().entrySet()) {
                budget.check();
                K key = entry.getKey();
                if (!external.contains(key) && amount(key).compareTo(entry.getValue()) < 0)
                    deficits.put(key, entry.getValue().subtract(amount(key)));
            }
            int offset = 0;
            while (offset + 1 < steps.size() && steps.get(offset) instanceof PlanStep.Batch next && !touches(next, target)) {
                budget.check();
                if (offset > 0 && deficits.isEmpty() && enabled(next)) break;
                for (var input : recipes.get(next.recipe()).inputs().entrySet()) {
                    budget.check();
                    BigInteger deficit = deficits.get(input.getKey());
                    if (deficit == null) continue;
                    BigInteger spent = BigInteger.valueOf(input.getValue()).multiply(BigInteger.valueOf(next.runs()));
                    if (spent.compareTo(deficit) >= 0) deficits.remove(input.getKey());
                    else deficits.put(input.getKey(), deficit.subtract(spent));
                }
                offset++;
            }
            return deficits.isEmpty() ? offset : -1;
        } finally {
            budget.release(bytes);
        }
    }

    private boolean enabled(PlanStep.Batch batch) {
        for (var input : recipes.get(batch.recipe()).inputs().entrySet()) {
            budget.check();
            if (!external.contains(input.getKey()) && amount(input.getKey()).compareTo(BigInteger.valueOf(input.getValue())) < 0) return false;
        }
        return true;
    }

    private void push(K key, BigInteger wanted) {
        reserve(256);
        Frame frame = new Frame(key, wanted);
        frames.push(frame);
        active.put(key, frame);
    }

    private void pop(boolean success) {
        Frame frame = frames.pop();
        active.remove(frame.key);
        release(256);
        if (!success) {
            rollback(frame.originalUndo);
            truncate(frame.originalPath);
            if (frames.isEmpty()) failed = true;
            else reject(frames.peek());
        }
    }

    private void reject(Frame frame) {
        rollback(frame.unitUndo);
        truncate(frame.unitPath);
        frame.recipe = null;
        frame.unitStarted = false;
        frame.summary = null;
        frame.body = null;
        frame.prefixSummary = false;
        frame.reentry = false;
        frame.peeledPrefix = null;
    }

    private void set(K key, BigInteger value) {
        if (value.signum() < 0) throw new IllegalStateException("Unfunded demand expansion");
        BigInteger previous = amount(key);
        if (previous.equals(value)) return;
        reserve(128);
        undo.add(new Change<>(key, previous));
        if (value.signum() == 0) held.remove(key);
        else held.put(key, value);
        Frame ancestor = active.get(key);
        if (ancestor != null && ancestor != frames.peek() && value.compareTo(ancestor.wanted) >= 0)
            satisfiedAncestor = ancestor;
    }

    private void rollback(int mark) {
        while (undo.size() > mark) {
            budget.check();
            Change<K> change = undo.remove(undo.size() - 1);
            if (change.previous().signum() == 0) held.remove(change.key());
            else held.put(change.key(), change.previous());
            release(128);
        }
    }

    private void append(PlanStep step) {
        reserve(64);
        path.add(step);
    }

    private void truncate(int mark) {
        // Removed nodes may still be referenced by a Repeat body. Keep their
        // conservative reservation until this whole speculative pass is closed.
        while (path.size() > mark) {
            budget.check();
            path.remove(path.size() - 1);
        }
    }

    PlanStep result() {
        return result;
    }

    /** A delivered word may have spent part of the circulating stock.
     * Continue from its actual marking for a tighter final requirement.
     * The earlier immutable word stays valid under its own contract.
     */
    boolean replenish(K key, BigInteger retained) {
        if (result == null || external.contains(key) || retained.compareTo(amount(key)) <= 0 ||
                retained.compareTo(goals.getOrDefault(key, BigInteger.ZERO)) <= 0 ||
                !producers.containsKey(key)) return false;
        reserve(160L + 64L * goals.size());
        goals = new LinkedHashMap<>(goals);
        goals.put(key, retained);
        roots.reset();
        observe(key);
        result = null;
        return true;
    }

    @Override public void close() {
        for (Frame frame : frames) if (frame.summary != null) frame.summary.close();
        budget.release(memory);
        memory = 0;
    }

    private void reserve(long bytes) {
        budget.reserve(bytes);
        memory += bytes;
    }

    private void release(long bytes) {
        budget.release(bytes);
        memory -= bytes;
    }

    private record Change<K>(K key, BigInteger previous) {}

    private record Producer<K>(GraphRecipe<K> recipe, int blocked, int missing) {}

    private final class Frame {

        final K key;
        final BigInteger wanted;
        final List<GraphRecipe<K>> alternatives;
        final int originalUndo = undo.size(), originalPath = path.size();
        final Revisit children = new Revisit();
        int producer, unitUndo, unitPath;
        boolean unitStarted, prefixSummary, reentry;
        GraphRecipe<K> recipe;
        PlanStep body;
        List<PlanStep> peeledPrefix;
        SummaryComputation<K> summary;

        Frame(K key, BigInteger wanted) {
            this.key = key;
            this.wanted = wanted;
            List<GraphRecipe<K>> candidates = producers.getOrDefault(key, List.of());
            if (candidates.size() <= 1) {
                alternatives = candidates;
            } else {
                // Discovery order is not a startup strategy. A catalyst's return
                // recipe may be indexed before the route that lends it in the
                // first place. Prefer funded inputs and avoid active demands;
                // keep every alternative, including partially funded sources.
                reserve(64L + 48L * candidates.size());
                List<Producer<K>> ranked = new ArrayList<>(candidates.size());
                for (GraphRecipe<K> recipe : candidates) {
                    int blocked = 0, missing = 0;
                    for (var input : recipe.inputs().entrySet()) {
                        budget.check();
                        if (external.contains(input.getKey())) continue;
                        if (amount(input.getKey()).compareTo(BigInteger.valueOf(input.getValue())) >= 0) continue;
                        missing++;
                        if (input.getKey().equals(key) || active.containsKey(input.getKey())) blocked++;
                    }
                    ranked.add(new Producer<>(recipe, blocked, missing));
                }
                Comparator<Producer<K>> ordering = Comparator.comparingInt(Producer<K>::blocked).thenComparingInt(Producer<K>::missing);
                ranked.sort(ordering);
                alternatives = ranked.stream().map(Producer::recipe).toList();
            }
        }
    }
}
