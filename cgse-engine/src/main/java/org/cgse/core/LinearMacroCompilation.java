// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Optional exact contraction of linear paths. All proposals expand to original recipes. */
final class LinearMacroCompilation<K> implements AutoCloseable {
    private enum Phase { INDEX, END, PREFIX, BODY, ORIGINALS, DONE }

    private static final class Junction<K> {
        GraphRecipe<K> source, sink;
        boolean boundary;
    }

    // Both inputs are borrowed from the owner and stable throughout compilation.
    private final Map<String, GraphRecipe<K>> original;
    private final PlanningBudget budget;
    private final K target;
    private final Set<K> seeds;
    private Map<K, Junction<K>> index = new HashMap<>();
    private final Map<String, Map<String, BigInteger>> bodies = new LinkedHashMap<>();
    private final Map<String, GraphRecipe<K>> combined = new LinkedHashMap<>();
    private Iterator<GraphRecipe<K>> iterator;
    private Phase phase = Phase.INDEX;
    private GraphRecipe<K> end, next;
    private K input, output;
    private BigInteger incoming, outgoing, amount;
    private Map<String, BigInteger> body;
    private long indexBytes, scratch, pending, memory, expandedBytes;

    LinearMacroCompilation(Map<String, GraphRecipe<K>> recipes, K target, Set<K> seeds, PlanningBudget budget) {
        original = recipes;
        this.budget = budget;
        this.target = target;
        this.seeds = seeds;
        iterator = recipes.values().iterator();
    }

    boolean step() {
        if (phase == Phase.DONE) return true;
        // Prefix and inverse steps perform word arithmetic. The other
        // phases only visit the iterator or index one recipe's ports.
        if (phase == Phase.PREFIX || phase == Phase.BODY) budget.check();
        else budget.operation(PlanningBudget.Operation.SCAN, 1);
        switch (phase) {
            case INDEX -> {
                if (!iterator.hasNext()) {
                    iterator = original.values().iterator();
                    phase = Phase.END;
                } else if (!index(iterator.next())) finishIndex();
            }
            case END -> {
                if (!iterator.hasNext()) finishIndex();
                else start(iterator.next());
            }
            case PREFIX -> prepend();
            case BODY -> append();
            case ORIGINALS -> {
                if (iterator.hasNext()) {
                    var recipe = iterator.next();
                    combined.put(recipe.id(), recipe);
                } else phase = Phase.DONE;
            }
            default -> throw new IllegalStateException();
        }
        return phase == Phase.DONE;
    }

    static boolean linear(GraphRecipe<?> recipe) {
        return recipe.configurationInputs().isEmpty() && recipe.inputs().size() == 1 && recipe.outputs().size() == 1;
    }

    private boolean index(GraphRecipe<K> recipe) {
        boolean linear = linear(recipe);
        for (K key : recipe.inputs().keySet()) {
            var node = junction(key);
            if (node == null) return false;
            if (!linear || node.sink != null) node.boundary = true;
            else node.sink = recipe;
        }
        for (K key : recipe.outputs().keySet()) {
            var node = junction(key);
            if (node == null) return false;
            if (!linear || node.source != null) node.boundary = true;
            else node.source = recipe;
        }
        return true;
    }

    private Junction<K> junction(K key) {
        budget.operation(PlanningBudget.Operation.SCAN, 1);
        var node = index.get(key);
        if (node == null) {
            if (!budget.tryReserveSpare(96)) return null;
            indexBytes += 96;
            node = new Junction<>();
            node.boundary = target.equals(key) || seeds.contains(key);
            index.put(key, node);
        }
        return node;
    }

    // Splitting at branches and goals prevents rescanning a common prefix
    // for each of its descendants. Disjoint paths visit each edge at most
    // once in each direction. A closed path cannot have a contracting end.
    private Junction<K> interior(K key) {
        var node = index.get(key);
        return node.boundary || node.source == null || node.sink == null ? null : node;
    }

    private void start(GraphRecipe<K> recipe) {
        if (!linear(recipe)) return;
        output = recipe.outputs().keySet().iterator().next();
        if (interior(output) != null) return;
        input = recipe.inputs().keySet().iterator().next();
        if (interior(input) == null) return;
        end = next = recipe;
        incoming = BigInteger.valueOf(recipe.inputs().get(input));
        outgoing = BigInteger.valueOf(recipe.outputs().get(output));
        phase = Phase.PREFIX;
    }

    /** If a suffix needs d and the preceding recipe makes p, the smallest
     * positive integer match uses d/gcd(d,p) firings and p/gcd(d,p) copies
     * of the suffix. Propagate only its two endpoints in the backward pass.
     * An intermediate quantity can exceed long and shrink again upstream. */
    private void prepend() {
        if (input.equals(output)) {
            clearPath();
            return;
        }
        var node = interior(input);
        if (node == null) {
            // Only the two public GraphRecipe rates have to fit in a long.
            if (incoming.bitLength() > Long.SIZE - 1 || !reserveBody(640)) {
                clearPath();
                return;
            }
            body = new LinkedHashMap<>();
            amount = incoming;
            phase = Phase.BODY;
            return;
        }
        // Keep temporary exact arithmetic proportional to the widest amount.
        if (!workspace(incoming)) {
            clearPath();
            return;
        }
        next = node.source;
        var made = BigInteger.valueOf(next.outputs().get(input));
        input = next.inputs().keySet().iterator().next();
        var consumed = BigInteger.valueOf(next.inputs().get(input));
        if (incoming.equals(made)) {
            incoming = consumed;
            return;
        }
        var common = incoming.gcd(made);
        outgoing = outgoing.multiply(made.divide(common));
        if (outgoing.bitLength() > Long.SIZE - 1) {
            // Every earlier edge can only multiply the final output.
            clearPath();
            return;
        }
        incoming = incoming.divide(common).multiply(consumed);
    }

    private boolean workspace(BigInteger value) {
        long words = (value.bitLength() + 63L) / 64;
        // The ordinary word is charged in step(), only wider arithmetic is extra.
        if (words > 1) budget.charge(words - 1);
        long need = 384 + (words + 1) * 64;
        if (need <= scratch) return true;
        if (!budget.tryReserveSpare(need - scratch)) return false;
        scratch = need;
        return true;
    }

    private boolean reserveBody(long bytes) {
        if (!budget.tryReserveSpare(bytes)) return false;
        pending += bytes;
        return true;
    }

    /** Reconstruct each multiplicity once, in physical order. */
    private void append() {
        if (!workspace(amount) || !reserveBody(128L + (amount.bitLength() + 7L) / 8)) {
            clearPath();
            return;
        }
        var used = BigInteger.valueOf(next.inputs().values().iterator().next());
        if (!BigInteger.ONE.equals(used)) {
            var division = amount.divideAndRemainder(used);
            if (division[1].signum() != 0) throw new IllegalStateException("Nonintegral macro count");
            amount = division[0];
        }
        body.put(next.id(), amount);
        var port = next.outputs().entrySet().iterator().next();
        if (port.getValue() != 1) amount = amount.multiply(BigInteger.valueOf(port.getValue()));
        if (next != end) {
            next = interior(port.getKey()).sink;
            return;
        }
        if (!amount.equals(outgoing)) throw new IllegalStateException("Macro balance mismatch");
        if (bodies.isEmpty() && !reserveBody(64L * original.size())) {
            clearPath();
            return;
        }
        String id = "@linear/" + bodies.size();
        while (original.containsKey(id)) {
            budget.check();
            id += "/";
        }
        var recipe = new GraphRecipe<>(id, id, List.of(new GraphRecipe.Slot<>(input, incoming.longValueExact())),
                Map.of(output, outgoing.longValueExact()));
        combined.put(id, recipe);
        bodies.put(id, Collections.unmodifiableMap(body));
        memory += pending;
        pending = 0;
        budget.note("linear_macro", "length=" + body.size() + "; input=" + incoming + "; output=" + outgoing);
        clearPath();
    }

    private void clearPath() {
        body = null;
        incoming = outgoing = amount = null;
        end = next = null;
        budget.release(scratch + pending);
        scratch = pending = 0;
        phase = Phase.END;
    }

    private void finishIndex() {
        index = null;
        budget.release(indexBytes);
        indexBytes = 0;
        if (bodies.isEmpty()) phase = Phase.DONE;
        else {
            phase = Phase.ORIGINALS;
            iterator = original.values().iterator();
        }
    }

    boolean hasMacros() { return !bodies.isEmpty(); }

    Map<String, GraphRecipe<K>> recipes() {
        return bodies.isEmpty() ? original : combined;
    }

    Map<String, BigInteger> counts(String id) {
        var counts = bodies.get(id);
        return counts != null ? counts : Map.of(id, BigInteger.ONE);
    }

    PlanStep expand(PlanStep step) {
        if (bodies.isEmpty()) return step;
        // The allocation owner has discarded the preceding candidate.
        budget.release(expandedBytes);
        expandedBytes = 0;
        long[] retained = { 0 };
        boolean complete = false;
        try {
            PlanStep result = PlanRewrite.batches(step, batch -> {
                var firings = bodies.get(batch.recipe());
                if (firings == null) return batch;
                long bytes = 64L + 64L * firings.size();
                budget.reserve(bytes);
                retained[0] += bytes;
                var children = new ArrayList<PlanStep>(firings.size());
                for (var entry : firings.entrySet()) {
                    budget.check();
                    var count = entry.getValue().multiply(BigInteger.valueOf(batch.runs()));
                    if (count.bitLength() > Long.SIZE - 1) {
                        // WideRepeat emits radix digits as ordinary long opcodes.
                        long words = (count.bitLength() + 62L) / 63;
                        budget.charge(words);
                        long extra = 256L * words;
                        budget.reserve(extra);
                        retained[0] += extra;
                    }
                    children.add(PlanStep.batch(entry.getKey(), count));
                }
                return new PlanStep.Sequence(children);
            }, budget, bytes -> retained[0] += bytes, true);
            expandedBytes = retained[0];
            complete = true;
            return result;
        } finally {
            if (!complete) budget.release(retained[0]);
        }
    }

    @Override
    public void close() {
        clearPath();
        budget.release(indexBytes + memory + expandedBytes);
        indexBytes = memory = expandedBytes = 0;
        index = null;
        iterator = null;
        bodies.clear();
        combined.clear();
        phase = Phase.DONE;
    }
}
