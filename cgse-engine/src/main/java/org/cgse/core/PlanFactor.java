// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;

/**
 * Equality on the physical batch word. Intern child identities so neither
 * hashing nor equality expands a shared subprogram. Keep dispatch boundaries
 * even for repeated atoms (configuration inputs may be paid on every push).
 */
final class PlanFactor extends PlanTransform.Nodes {
    private static final PlanStep EMPTY = new PlanStep.Sequence(List.of());
    private final Map<PlanStep.Batch, PlanStep.Batch> atoms = new HashMap<>();
    private final Map<Edge, Integer> prefixes = new HashMap<>();
    private final Map<Integer, PlanStep> words = new HashMap<>();
    private final Map<Edge, PlanStep> powers = new HashMap<>();

    private record Edge(long number, PlanStep body) {
        @Override public boolean equals(Object obj) {
            return obj instanceof Edge other && other.number == number && other.body == body;
        }
        @Override public int hashCode() { return 31 * Long.hashCode(number) + System.identityHashCode(body); }
    }

    private List<PlanStep> flat;
    private record Pair(PlanStep.Batch previous, PlanStep.Batch current) {}
    private Set<Pair> pairs;
    private PlanStep.Batch previous;
    private int index;
    private Block block;
    private boolean reduced;

    PlanFactor(PlanStep program, PlanningBudget budget) {
        super(program, budget);
        var body = program instanceof PlanStep.Repeat r && r.times() > 1 ? r.body() : program;
        if (body instanceof PlanStep.Sequence s && s.children().size() > 1) flat = s.children();
    }

    @Override PlanStep advance() {
        // A repeated flat factor is either one atom doubled or repeats
        // its first ordered pair. A recurring recipe alone proves neither.
        if (flat != null) {
            budget.check();
            if (flat.get(index++) instanceof PlanStep.Batch atom) {
                if (previous == null) {
                    reserve(80);
                    pairs = new HashSet<>();
                    previous = atom;
                    return null;
                }
                reserve(96);
                if (!previous.equals(atom) && pairs.add(new Pair(previous, atom))) {
                    previous = atom;
                    return index == flat.size() ? original : null;
                }
                release(96);
            }
            if (pairs != null) release(80L + 96L * pairs.size());
            pairs = null;
            flat = null;
            return null;
        }
        var word = super.advance();
        return word == null || reduced ? word : original;
    }

    @Override public PlanStep rewrite(PlanStep step) {
        if (step instanceof PlanStep.Batch b) {
            var atom = atoms.get(b);
            if (atom != null) return atom;
            reserve(64);
            atoms.put(b, b);
            return b;
        }
        if (step instanceof PlanStep.Repeat r) {
            if (r.times() < 2 || r.body() == EMPTY) {
                reduced = true;
                return r.times() == 0 ? EMPTY : r.body();
            }
            if (r.body() instanceof PlanStep.Repeat b && b.times() <= Long.MAX_VALUE / r.times()) {
                reduced = true;
                return power(b.body(), r.times() * b.times());
            }
            return power(r.body(), r.times());
        }
        if (block == null) block = new Block(((PlanStep.Sequence) step).children());
        var result = block.step();
        if (result != null) {
            release(block.bytes);
            block = null;
        }
        return result;
    }

    private PlanStep power(PlanStep body, long times) {
        var edge = new Edge(times, body);
        var result = powers.get(edge);
        if (result == null) {
            reserve(96);
            output(48);
            result = new PlanStep.Repeat(body, times);
            powers.put(edge, result);
        }
        return result;
    }

    private int extend(int prefix, PlanStep child) {
        var edge = new Edge(prefix, child);
        var id = prefixes.get(edge);
        if (id == null) {
            reserve(112);
            id = prefixes.size() + 1;
            prefixes.put(edge, id);
        }
        return id;
    }

    private PlanStep word(int prefix, List<PlanStep> nodes) {
        if (nodes.isEmpty()) return EMPTY;
        if (nodes.size() == 1) return nodes.get(0);
        var prior = words.get(prefix);
        if (prior != null) return prior;
        reserve(80);
        output(112L + 8L * nodes.size());
        var value = FrozenPlanSteps.owned(nodes);
        words.put(prefix, value);
        return value;
    }

    // Every comparison and trie edge is a yield point. A failure link
    // discovers whole periods even if the first atom occurs inside one
    // period too. Next occurrences expose powers inside a longer sequence.
    private final class Block {
        final long bytes;
        final List<PlanStep> input;
        final ArrayList<PlanStep> items, packed;
        final IdentityHashMap<PlanStep, Integer> last = new IdentityHashMap<>();
        final int[] next, border;
        int read, matched, left, width, compared, bodyId, packedId;
        List<PlanStep> body;
        boolean indexed;

        Block(List<PlanStep> input) {
            this.input = input;
            bytes = 256L + 112L * input.size();
            reserve(bytes);
            items = new ArrayList<>(input.size());
            packed = new ArrayList<>();
            next = new int[input.size()];
            border = new int[input.size()];
        }

        PlanStep step() {
            if (read < input.size()) {
                var item = input.get(read);
                if (item == EMPTY) { read++; reduced = true; return null; }
                int n = items.size();
                if (matched > 0 && items.get(matched) != item) {
                    matched = border[matched - 1];
                    return null;
                }
                if (n > 0 && items.get(matched) == item) matched++;
                border[n] = matched;
                var previous = last.put(item, n);
                if (previous != null) next[previous] = n;
                items.add(item);
                read++;
                return null;
            }
            int n = items.size();
            if (!indexed) {
                indexed = true;
                if (n <= 1) {
                    reduced = true;
                    return n == 0 ? EMPTY : items.get(0);
                }
                if (matched > 0 && n % (n - matched) == 0) {
                    width = n - matched;
                    compared = n;
                }
            }
            if (left == n) return word(packedId, packed);
            if (width == 0) {
                width = next[left] - left;
                if (width <= 0 || width > (n - left) / 2) return literal();
                compared = width;
            }
            if (left + compared < n && items.get(left + compared) == items.get(left + compared % width)) {
                compared++;
                return null;
            }
            int copies = compared / width;
            if (copies < 2) return literal();
            if (body == null) body = new ArrayList<>(width);
            if (body.size() < width) {
                var child = items.get(left + body.size());
                bodyId = extend(bodyId, child);
                body.add(child);
                return null;
            }
            append(power(word(bodyId, body), copies));
            reduced = true;
            left += copies * width;
            width = bodyId = 0;
            body = null;
            return null;
        }

        private PlanStep literal() {
            append(items.get(left++));
            width = 0;
            return null;
        }

        private void append(PlanStep node) {
            packed.add(node);
            packedId = extend(packedId, node);
        }
    }
}
