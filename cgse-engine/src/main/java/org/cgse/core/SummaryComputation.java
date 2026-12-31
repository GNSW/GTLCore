// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/** Explicit traversal/fold stack: yielding never recomputes a sequence prefix. */
public final class SummaryComputation<K> implements AutoCloseable {

    private final Map<String, GraphRecipe<K>> recipes;
    private final PlanningBudget budget;
    private final Map<PlanStep, SequenceSummary<K>> known;
    private Map<PlanStep, SequenceSummary<K>> shared;
    private long sharedBytes;
    private Deque<Frame> stack = new ArrayDeque<>();
    private SequenceSummary<K> result;
    private Map<String, BigInteger> flat;
    private PlanStep countedWord;
    private long ports, writes;
    private K last;
    private boolean path = true, adjacent;

    private boolean ordered = true;

    JitExecutionGraph.Shape executionShape() {
        return flat == null ? null : new JitExecutionGraph.Shape(ports, writes, ordered, ordered && path);
    }

    // Only the assembly fold collects counts. Every direct span of the
    // root sequence occurs once, including a split run larger than long.
    // A nested word or returned input needs the full assembly pass.
    SummaryComputation(PlanStep step, Map<String, GraphRecipe<K>> recipes, PlanningBudget budget,
                       boolean countBatches) {
        this(step, recipes, budget, Map.of());
        if (countBatches && step instanceof PlanStep.Sequence) {
            countedWord = step;
            flat = new LinkedHashMap<>();
        }
    }

    boolean indexes(PlanStep word, Map<String, GraphRecipe<K>> bindings) {
        return result != null && flat != null && countedWord == word && recipes == bindings;
    }

    Map<String, BigInteger> batchCounts() {
        if (result == null) throw new IllegalStateException("Summary incomplete");
        return flat == null ? null : Collections.unmodifiableMap(flat);
    }

    /** A suspended fold must see one binding for every debit and return. */
    public SummaryComputation(PlanStep step, Map<String, GraphRecipe<K>> recipes, PlanningBudget budget) {
        this(step, Map.copyOf(recipes), budget, Map.of());
    }

    /** The internal owner keeps these bindings stable until the fold closes. */
    static <K> SummaryComputation<K> borrowed(PlanStep step, Map<String, GraphRecipe<K>> recipes, PlanningBudget budget) {
        return new SummaryComputation<>(step, recipes, budget, Map.of());
    }

    /** Known summaries belong to these immutable recipes and this planning pass. */
    SummaryComputation(PlanStep step, Map<String, GraphRecipe<K>> recipes, PlanningBudget budget,
                       Map<PlanStep, SequenceSummary<K>> known) {
        this.recipes = recipes;
        this.budget = budget;
        this.known = known;
        stack.push(new Frame(step));
    }

    public boolean step() {
        if (result != null) { budget.checkCancellation(); return true; }
        if (stack.isEmpty()) throw new IllegalStateException("Summary computation retired");
        try {
            return advance();
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private boolean advance() {
        budget.check();
        Frame frame = stack.peek();
        if (frame.cached != null) {
            complete(frame.cached);
            return result != null;
        }
        // Identity wrappers preserve the complete prefix/delta/peak fold. Peel
        // one per charged continuation instead of copying all material vectors
        // on the way back up. The original node remains the memoization key.
        // Keep the existing direct batch fold: it is already cheaper
        // than a standalone batch frame and does not copy a child summary.
        PlanStep identity = frame.step instanceof PlanStep.Repeat r && r.times() == 1 ? r.body() :
                frame.step instanceof PlanStep.Sequence s && s.children().size() == 1 ? s.children().get(0) : null;
        if (identity != null && (frame.step instanceof PlanStep.Repeat || !directBatch(identity))) {
            flat = null;
            frame.step = identity;
            SequenceSummary<K> previous = shared == null ? null : shared.get(identity);
            frame.cached = previous == null ? known.get(identity) : previous;
            return false;
        }
        if (frame.spanRecipe != null) {
            int operations = 0;
            while (operations < 32) {
                if (frame.ports.hasNext()) {
                    budget.check(); operations++;
                    var entry = frame.ports.next();
                    K key = entry.getKey();
                    // The delta map retains even a zero net balance. Any
                    // earlier touch at a write rules out first-writer order.
                    if (flat != null && ordered) observePort(frame, key);
                    if (frame.returns) {
                        if (!frame.debiting) {
                            if (frame.spanRecipe.inputs().containsKey(key)) continue;
                        } else {
                            var out = frame.spanRecipe.outputs().get(key);
                            if (out != null) {
                                foldReturn(frame, key, entry.getValue(), out);
                                continue;
                            }
                        }
                    }
                    if (frame.narrow && foldOrdinaryLong(frame, key, entry.getValue())) continue;
                    BigInteger quantity = entry.getValue() == 1 ? frame.spanRuns :
                            BigInteger.valueOf(entry.getValue()).multiply(frame.spanRuns);
                    BigInteger change = frame.change.getOrDefault(key, BigInteger.ZERO);
                    if (frame.debiting) {
                        BigInteger after = change.subtract(quantity);
                        require(frame.need, key, after.negate());
                        frame.change.put(key, after);
                    } else {
                        BigInteger after = change.add(quantity);
                        require(frame.peak, key, after);
                        frame.change.put(key, after);
                    }
                    continue;
                }
                if (frame.debiting) {
                    frame.debiting = false;
                    frame.ports = frame.spanRecipe.outputs().entrySet().iterator();
                    continue;
                }
                frame.spanRecipe = null;
                // Fold adjacent batches in one bounded continuation.
                // Their ports still pay for every arithmetic operation, but
                // iterator hand-offs need no separate step/frame/fold maps.
                var sequence = (PlanStep.Sequence) frame.step;
                if (frame.child < sequence.children().size()) {
                    PlanStep next = sequence.children().get(frame.child);
                    if (!(next instanceof PlanStep.Batch) && operations > 29) return false;
                    if (startSpan(frame, next)) {
                        operations += frame.spanCost;
                        frame.child++;
                        continue;
                    }
                }
                break;
            }
            if (frame.spanRecipe != null) return false;
        }
        if (frame.pending != null) {
            if (frame.keys.hasNext()) {
                K key = frame.keys.next();
                long times = frame.step instanceof PlanStep.Repeat r ? r.times() : frame.copies;
                foldRepetitions(frame, key, times, frame.pending.required(key),
                        frame.pending.delta(key), frame.pending.peak(key));
                return false;
            }
            // A direct sibling can borrow this exact pending value at no
            // additional storage cost. Stop at the next child or opcode.
            if (frame.step instanceof PlanStep.Sequence sequence && frame.child < sequence.children().size() &&
                    frame.source == body(sequence.children().get(frame.child))) {
                frame.use(sequence.children().get(frame.child++), frame.source);
                frame.keys = frame.pending.delta().keySet().iterator();
                return false;
            }
            frame.pending = null;
            frame.keys = null;
        }
        if (frame.step instanceof PlanStep.Batch batch) {
            if (frame.entries == null && frame.phase == 0) {
                var recipe = recipes.get(batch.recipe());
                if (recipe == null) throw new IllegalArgumentException("Unknown recipe " + batch.recipe());
                frame.entries = recipe.inputs().entrySet().iterator();
            }
            if (frame.phase == 0) {
                if (frame.entries.hasNext()) {
                    var input = frame.entries.next();
                    frame.need.put(input.getKey(), BigInteger.valueOf(input.getValue()));
                    frame.change.put(input.getKey(), BigInteger.valueOf(input.getValue()).negate());
                    return false;
                }
                frame.entries = recipes.get(batch.recipe()).outputs().entrySet().iterator();
                frame.phase = 1;
            }
            if (frame.phase == 1) {
                if (frame.entries.hasNext()) {
                    var output = frame.entries.next();
                    frame.change.merge(output.getKey(), BigInteger.valueOf(output.getValue()), BigInteger::add);
                    return false;
                }
                frame.phase = 2;
            }
        } else if (frame.step instanceof PlanStep.Sequence sequence) {
            if (frame.child < sequence.children().size()) {
                PlanStep child = sequence.children().get(frame.child++);
                if (startSpan(frame, child)) return false;
                // A repeated child of a sequence can be composed directly
                // with the existing prefix. Keep the unscaled body shareable.
                flat = null;
                frame.use(child, body(child));
                stack.push(new Frame(frame.source));
                return false;
            }
        } else if (frame.child == 0) {
            frame.child++;
            flat = null;
            stack.push(new Frame(((PlanStep.Repeat) frame.step).body()));
            return false;
        }
        if (frame.step instanceof PlanStep.Batch batch) {
            if (frame.keys == null) frame.keys = frame.change.keySet().iterator();
            if (frame.keys.hasNext()) {
                K key = frame.keys.next();
                BigInteger delta = frame.change.get(key);
                foldRepetitions(frame, key, batch.runs(), frame.need.getOrDefault(key, BigInteger.ZERO),
                        delta, delta.max(BigInteger.ZERO));
                return false;
            }
        }
        // The completed frame relinquishes these vectors to the immutable summary.
        SequenceSummary<K> complete = SequenceSummary.owned(frame.need, frame.change, frame.peak);
        complete(complete);
        return result != null;
    }

    /** Fold a repeated child directly from its immutable summary into the
     * parent. A net loss shifts the lowest prefix to the last repetition,
     * a net gain shifts the peak there. No first-copy pass is necessary. */
    private void foldRepetitions(Frame frame, K key, long runs, BigInteger need, BigInteger delta, BigInteger peak) {
        if (runs == 0) {
            frame.need.put(key, BigInteger.ZERO);
            frame.change.put(key, BigInteger.ZERO);
            frame.peak.put(key, BigInteger.ZERO);
            return;
        }
        if (runs > 1 && delta.signum() != 0) {
            if (frame.repetitions == null) frame.repetitions = BigInteger.valueOf(runs);
            BigInteger total = delta.multiply(frame.repetitions);
            if (delta.signum() < 0) need = need.add(delta).subtract(total);
            else peak = peak.equals(delta) ? total : peak.subtract(delta).add(total);
            delta = total;
        }
        if (frame.step instanceof PlanStep.Sequence) {
            BigInteger change = frame.change.getOrDefault(key, BigInteger.ZERO);
            require(frame.need, key, need.subtract(change));
            require(frame.peak, key, change.add(peak));
            frame.change.put(key, change.add(delta));
            return;
        }
        if (need.signum() > 0) frame.need.put(key, need);
        frame.change.put(key, delta);
        if (peak.signum() > 0) frame.peak.put(key, peak);
    }

    // In first-writer order every written key has a positive peak forever.
    // Thus a debit with an earlier peak, other than the immediate predecessor,
    // certifies an extra edge. Repeated external inputs don't add such edges.
    private void observePort(Frame frame, K key) {
        if (frame.debiting) {
            if (!path || last == null) return;
            if (last.equals(key)) adjacent = true;
            else if (frame.peak.containsKey(key)) path = false;
        } else {
            ordered = !frame.change.containsKey(key);
            if (last != null && !adjacent) path = false;
            last = key;
            adjacent = false;
        }
    }

    private boolean startSpan(Frame frame, PlanStep child) {
        boolean direct = child instanceof PlanStep.Batch;
        var batch = direct ? (PlanStep.Batch) child : RepeatedBatch.first(child);
        if (batch == null || batch.runs() == 0) return false;
        var recipe = recipes.get(batch.recipe());
        if (recipe == null) throw new IllegalArgumentException("Unknown recipe " + batch.recipe());
        frame.returns = recipe.hasInputReturns();
        frame.spanRecipe = recipe;
        // This can include the same-recipe tail of a wide repeat.
        // Fold both sides of a returned key at its input port.
        frame.spanCost = direct ? 0 : child instanceof PlanStep.Sequence ? 3 : 1;
        for (int i = 0; i < frame.spanCost; i++) budget.check();
        frame.spanRuns = direct ? BigInteger.valueOf(batch.runs()) : RepeatedBatch.runs(child, batch);
        if (flat != null) {
            if (frame.returns) flat = null;
            else {
                int before = flat.size();
                flat.merge(batch.recipe(), frame.spanRuns, BigInteger::add);
                if (before != flat.size()) {
                    int outputs = recipe.executionOutputs().size();
                    path &= outputs == 1;
                    ports += recipe.inputs().size() + (long) outputs;
                    writes += outputs;
                }
            }
        }
        frame.narrow = direct || frame.spanRuns.bitLength() <= 63;
        frame.debiting = true;
        frame.ports = recipe.inputs().entrySet().iterator();
        return true;
    }

    /**
     * For n firings the pre-credit levels are start - debit + j * net
     * for 0 <= j < n. The lowest is start - debit for a gain and
     * end - credit for a loss. The prior endpoint already contributes
     * to the peak. A zero-net catalyst still belongs in the key set.
     */
    private void foldReturn(Frame frame, K key, long debit, long credit) {
        BigInteger start = frame.change.getOrDefault(key, BigInteger.ZERO);
        if (debit == credit) {
            frame.change.putIfAbsent(key, start);
            require(frame.need, key, BigInteger.valueOf(debit).subtract(start));
            return;
        }
        BigInteger net = BigInteger.valueOf(credit - debit);
        BigInteger end = start.add(frame.spanRuns.equals(BigInteger.ONE) ? net : net.multiply(frame.spanRuns));
        if (debit > credit) require(frame.need, key, BigInteger.valueOf(credit).subtract(end));
        else {
            require(frame.need, key, BigInteger.valueOf(debit).subtract(start));
            require(frame.peak, key, end);
        }
        frame.change.put(key, end);
    }

    private PlanStep body(PlanStep child) {
        if (child instanceof PlanStep.Repeat r && r.times() > 0 &&
                (shared == null || !shared.containsKey(child)) && !known.containsKey(child)) return r.body();
        return child;
    }

    private boolean directBatch(PlanStep step) {
        if (!(step instanceof PlanStep.Batch b) || b.runs() == 0) return false;
        var recipe = recipes.get(b.recipe());
        return recipe != null;
    }

    // Composite values are handed straight to the active parent. Charge
    // additional retention across siblings. If the table fills, prefer the
    // enclosing fold to its old subexpressions, reusing the paid capacity.
    private void remember(PlanStep step, SequenceSummary<K> value, long bytes) {
        if (!budget.tryReserve(bytes)) {
            if (shared == null || bytes > sharedBytes && !budget.tryReserve(bytes - sharedBytes)) return;
            if (bytes < sharedBytes) budget.release(sharedBytes - bytes);
            shared = null;
            sharedBytes = 0;
        }
        sharedBytes += bytes;
        if (shared == null) shared = new IdentityHashMap<>();
        shared.put(step, value);
    }

    private void complete(SequenceSummary<K> complete) {
        Frame finished = stack.pop();
        if (stack.isEmpty()) {
            result = complete;
            shared = null;
            budget.release(sharedBytes);
            sharedBytes = 0;
        } else {
            if (!(finished.original instanceof PlanStep.Batch) && (shared == null || !shared.containsKey(finished.original))) {
                long bytes = 128L + 128L * (complete.required().size() + complete.delta().size() + complete.peak().size());
                remember(finished.original, complete, bytes);
            }
            Frame parent = stack.peek();
            parent.pending = complete;
            parent.keys = complete.delta().keySet().iterator();
        }
    }

    private static <K> void require(Map<K, BigInteger> values, K key, BigInteger amount) {
        // A DAG can have thousands of intermediates but only a few initial
        // inputs. Zero requirements are implicit; keep all keys in the delta
        // vector so catalyst and transient-resource traversal stays complete.
        if (amount.signum() > 0) values.merge(key, amount, BigInteger::max);
    }

    /** Ordinary ports use exact machine arithmetic when both product and prefix fit. */
    private boolean foldOrdinaryLong(Frame frame, K key, long amount) {
        long runs = frame.spanRuns.longValue(), quantity = amount * runs;
        if (Math.multiplyHigh(amount, runs) != quantity >> 63) return false;
        BigInteger change = frame.change.getOrDefault(key, BigInteger.ZERO);
        if (change.bitLength() > 63) return false;
        long before = change.longValue();
        long after = frame.debiting ? before - quantity : before + quantity;
        if (frame.debiting) {
            if (((before ^ quantity) & (before ^ after)) < 0 || after == Long.MIN_VALUE) return false;
            require(frame.need, key, -after);
        } else if (((before ^ after) & (quantity ^ after)) < 0) return false;
        // The previous endpoint already belongs to the prefix extrema.
        // A debit can only lower the minimum, a credit only raise the peak.
        BigInteger end = BigInteger.valueOf(after);
        if (!frame.debiting) require(frame.peak, key, end);
        frame.change.put(key, end);
        return true;
    }

    private static <K> void require(Map<K, BigInteger> values, K key, long amount) {
        if (amount <= 0) return;
        BigInteger previous = values.get(key);
        // Requirements and peaks are nonnegative. A wide previous value is
        // already larger; avoid allocating a temporary just to compare it.
        if (previous == null || previous.bitLength() <= 63 && previous.longValue() < amount)
            values.put(key, BigInteger.valueOf(amount));
    }

    public SequenceSummary<K> result() {
        if (result == null) throw new IllegalStateException("Summary is incomplete");
        return result;
    }

    /** Release a suspended fold when its owning strategy is abandoned. */
    @Override
    public void close() {
        shared = null;
        if (!stack.isEmpty()) stack = new ArrayDeque<>();
        budget.release(sharedBytes);
        sharedBytes = 0;
    }

    private final class Frame {

        private final PlanStep original;
        private PlanStep step;
        private SequenceSummary<K> cached;
        private final Map<K, BigInteger> need, change, peak;
        private Iterator<Map.Entry<K, Long>> entries;
        private Iterator<K> keys;
        private SequenceSummary<K> pending;
        private GraphRecipe<K> spanRecipe;
        private Iterator<Map.Entry<K, Long>> ports;
        private int child, phase, spanCost;
        private boolean debiting, narrow, returns;
        private BigInteger spanRuns;
        private BigInteger repetitions;
        private long copies;
        private PlanStep source;

        private void use(PlanStep child, PlanStep body) {
            source = body;
            repetitions = null;
            copies = child == body ? 1 : ((PlanStep.Repeat) child).times();
        }

        private Frame(PlanStep step) {
            this.original = this.step = step;
            SequenceSummary<K> previous = shared == null ? null : shared.get(step);
            cached = previous == null ? known.get(step) : previous;
            // A flat sequence never shares a composite child. A cached frame
            // similarly needs no mutable fold vectors of its own.
            need = cached == null ? new LinkedHashMap<>() : null;
            change = cached == null ? new LinkedHashMap<>() : null;
            peak = cached == null ? new LinkedHashMap<>() : null;
        }
    }
}
