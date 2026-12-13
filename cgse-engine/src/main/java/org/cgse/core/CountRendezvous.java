// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Construct a restricted 1-safe path between the stock and the suffix input.
 * Uniform feed costs bound the path length. On all other coordinates each
 * accepted transition preserves the number of tokens. Collisions are skipped,
 * so failure, including an empty frontier, has no negative proof value.
 */
final class CountRendezvous<K> implements CountShellCompilation.Proposal {
    private record Move(int id, BigInteger in, BigInteger out, BigInteger mask, BigInteger toggle) {}
    private record Node(BigInteger state, Node parent, int via) {}

    private static final class Side {
        final Map<BigInteger, Node> seen = new HashMap<>();
        final Deque<Node> pending = new ArrayDeque<>();

        Node push(BigInteger state, Node parent, int via) {
            Node node = new Node(state, parent, via);
            seen.put(state, node);
            pending.addLast(node);
            return node;
        }
    }

    private final RecipeCountModel<K> model;
    private final CountShellCompilation<K> shell;
    private final PlanningBudget budget;
    private final Map<K, Long> feeds = new LinkedHashMap<>();
    // A backward count closure can omit terminal byproducts from model.ids.
    // Keep the complete original exchange, including those destinations.
    private final Map<K, Integer> ids = new HashMap<>();
    private final List<K> keys = new ArrayList<>();
    private final List<Move> moves = new ArrayList<>();
    private final Side forward = new Side(), backward = new Side();
    private final Deque<PlanStep> program = new ArrayDeque<>();
    private BigInteger initial = BigInteger.ZERO, goal = BigInteger.ZERO;
    private BigInteger[] counts;
    private PlanStep witness;
    private Node current, left, right;
    private int scan, bit, compile, transition, layer;
    private boolean reversed, met;
    private final long stateBytes;
    private long depth, maximum = Long.MAX_VALUE, memory;

    static <K> CountRendezvous<K> create(RecipeCountModel<K> model, CountShellCompilation<K> shell) {
        if (!shell.possibleRendezvous() || !shell.targetPeeled() || model.graphMode != GraphMode.FULL ||
                !model.budget.nextEnabled() || model.budget.proofJournal() != null) return null;
        long words = (shell.entries() + 31L) / 32;
        // Four immutable masks per move. Each new state separately reserves
        // its parent link, queue and hash entry, and space for reconstruction.
        long bytes = 4096L + 320L * shell.entries() + (512L + 16L * words) * model.recipes.size();
        if (!model.budget.tryReserve(bytes)) return null;
        try {
            return new CountRendezvous<>(model, shell, bytes, 384L + 4L * words);
        } catch (RuntimeException | Error failure) {
            model.budget.release(bytes);
            throw failure;
        }
    }

    private CountRendezvous(RecipeCountModel<K> model, CountShellCompilation<K> shell, long bytes, long stateBytes) {
        this.model = model;
        this.shell = shell;
        this.budget = model.budget;
        this.memory = bytes;
        this.stateBytes = stateBytes;
        counts = new BigInteger[model.recipes.size()];
        Arrays.fill(counts, BigInteger.ZERO);
    }

    @Override
    public boolean step(long remainingWork) {
        if (remainingWork <= 0) return true;
        budget.check();
        if (scan < counts.length) return !inspect(scan++);
        if (bit < keys.size()) return !boundary(keys.get(bit++));
        if (compile < counts.length) return !encode(compile++);
        if (met) return assemble();
        if (forward.seen.isEmpty()) {
            if (moves.isEmpty() || initial.equals(goal) || initial.bitCount() != goal.bitCount()) return true;
            for (var entry : shell.remainingGoals().entrySet()) {
                budget.check();
                if (!ids.containsKey(entry.getKey()) &&
                        PlanningInventory.exactAmount(model.stock, entry.getKey()).compareTo(entry.getValue()) < 0)
                    return true;
            }
            forward.push(initial, null, -1);
            backward.push(goal, null, -1);
        }
        if (current == null) {
            if (layer == 0) {
                // Prior layers were disjoint. The next complete layer can
                // first meet at the sum of the two search radii plus one.
                int f = forward.pending.size(), b = backward.pending.size();
                if (f == 0 || b == 0 || depth >= maximum) return true;
                reversed = b < f || b == f && !reversed;
                layer = reversed ? b : f;
                depth++;
            }
            current = (reversed ? backward : forward).pending.remove();
            layer--;
            transition = 0;
        }
        Move move = moves.get(transition++);
        if (!expand(move)) return true;
        if (transition == moves.size()) current = null;
        return false;
    }

    private boolean inspect(int id) {
        if (shell.fixed(id) != null) return true;
        var recipe = model.recipes.get(id);
        if (!recipe.configurationInputs().isEmpty() || !recipe.reusableInputs().isEmpty()) return false;
        // An unproduced input paid at the same rate on every edge can be
        // replaced by an exact depth cap, including the reserved tail.
        boolean first = keys.isEmpty();
        for (var it = feeds.entrySet().iterator(); it.hasNext();) {
            budget.check();
            var e = it.next();
            if (!e.getValue().equals(recipe.inputs().get(e.getKey())) || recipe.outputs().containsKey(e.getKey()))
                it.remove();
        }
        for (var e : recipe.outputs().entrySet()) {
            budget.check();
            if (e.getValue() != 1) return false;
            register(e.getKey());
        }
        for (K key : recipe.inputs().keySet()) {
            budget.check();
            if (first && !recipe.outputs().containsKey(key)) feeds.put(key, recipe.inputs().get(key));
            register(key);
        }
        return true;
    }

    private void register(K key) {
        if (ids.putIfAbsent(key, keys.size()) == null) keys.add(key);
    }

    private boolean boundary(K key) {
        BigInteger stock = PlanningInventory.exactAmount(model.stock, key);
        BigInteger need = shell.remainingGoals().getOrDefault(key, BigInteger.ZERO);
        if (feeds.containsKey(key)) {
            if (stock.compareTo(need) < 0 || stock.bitLength() > CountShellCompilation.MAX_BITS) return false;
            budget.operation(PlanningBudget.Operation.INTEGER, stock.bitLength());
            BigInteger allowed = stock.subtract(need).divide(BigInteger.valueOf(feeds.get(key)));
            maximum = Math.min(maximum, ExactAmounts.capped(allowed));
        } else {
            if (stock.bitLength() > 1 || need.bitLength() > 1) return false;
            int index = ids.get(key);
            if (stock.signum() > 0) initial = initial.setBit(index);
            if (need.signum() > 0) goal = goal.setBit(index);
        }
        return true;
    }

    private boolean encode(int id) {
        if (shell.fixed(id) != null) return true;
        var recipe = model.recipes.get(id);
        if (recipe.inputs().size() - feeds.size() != recipe.outputs().size()) return false;
        BigInteger in = BigInteger.ZERO, out = BigInteger.ZERO;
        for (var e : recipe.inputs().entrySet()) {
            budget.check();
            if (feeds.containsKey(e.getKey())) continue;
            if (e.getValue() != 1) return false;
            in = in.setBit(ids.get(e.getKey()));
        }
        for (K key : recipe.outputs().keySet()) {
            budget.check();
            out = out.setBit(ids.get(key));
        }
        if (!in.equals(out)) moves.add(new Move(id, in, out, in.or(out), in.xor(out)));
        return true;
    }

    private boolean expand(Move move) {
        // S & (I | O) == I requires every input (including read arcs)
        // and empty destinations outside I. Exchanging I,O inverts the edge.
        budget.operation(PlanningBudget.Operation.INTEGER, Math.max(current.state().bitLength(), move.mask().bitLength()));
        if (!current.state().and(move.mask()).equals(reversed ? move.out() : move.in())) return true;
        BigInteger next = current.state().xor(move.toggle());
        Side own = reversed ? backward : forward;
        if (own.seen.containsKey(next)) return true;
        if (!budget.tryReserve(stateBytes)) return false;
        memory += stateBytes;
        Node node = own.push(next, current, move.id());
        Node match = (reversed ? forward : backward).seen.get(next);
        if (match != null) {
            met = true;
            left = reversed ? match : node;
            right = reversed ? node : match;
        }
        return true;
    }

    private boolean assemble() {
        if (left.parent() != null || right.parent() != null) {
            boolean prepend = left.parent() != null;
            Node node = prepend ? left : right;
            int id = node.via();
            counts[id] = counts[id].add(BigInteger.ONE);
            var step = new PlanStep.Batch(model.recipes.get(id).id(), 1);
            if (prepend) {
                program.addFirst(step);
                left = node.parent();
            } else {
                program.addLast(step);
                right = node.parent();
            }
            return false;
        }
        counts = shell.restorePrefixAndCheck(model, counts);
        if (counts != null) {
            witness = shell.lift(model, new PlanStep.Sequence(List.copyOf(program)));
            budget.note("count_rendezvous", "steps=" + program.size() + "; forward=" + forward.seen.size() +
                    "; backward=" + backward.seen.size());
        }
        return true;
    }

    @Override
    public BigInteger[] counts() { return counts; }

    @Override
    public PlanStep witness() { return witness; }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
    }
}
