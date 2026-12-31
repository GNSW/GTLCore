// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Bounded explicit coverability with persistent sets, visibility and the DFS cycle proviso. */
final class ForwardCoverability<K> implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private static final class Stop extends RuntimeException {
        Stop() {
            super(null, null, false, false);
        }
    }

    private static final class Frame {

        final List<BigInteger> stock;
        final PlanStep edge;
        final Frame parent;
        BitSet todo;
        BitSet enabled = new BitSet();
        int action, coordinate;
        int goalCoordinate;
        boolean belowGoal;
        List<BigInteger> next;
        List<BigInteger> nextGroup;
        int groupCoordinate;

        Frame(List<BigInteger> stock, PlanStep edge, Frame parent) {
            this.stock = stock;
            this.edge = edge;
            this.parent = parent;
        }
    }

    private final List<K> keys;
    private final List<GraphRecipe<K>> recipes;
    private List<BackwardCoverability.Action<K>> actions;
    private final List<BigInteger> initial, goal;
    private final Deque<Frame> stack = new ArrayDeque<>();
    private final Set<List<BigInteger>> visited = new LinkedHashSet<>(), active = new HashSet<>();
    private final PlanningBudget budget;
    private final boolean reduce;
    private PartialOrder<K> order;
    private PartialOrder<K>.Closure closure;
    private BitSet proposed;
    private int inspecting;
    private BitSet[] requiredCoordinates;
    private int indexedAction, indexedCoordinate;
    private final Map<K, Integer> positions = new HashMap<>();
    private final BitSet changing = new BitSet();
    private Iterator<Map.Entry<K, BigInteger>> entries;
    private boolean effects;
    private final BitSet increasing = new BitSet(), decreasing = new BitSet();
    private int dominanceCoordinate = -1;
    private final Map<List<BigInteger>, BigInteger> covered = new HashMap<>();
    private final List<BigInteger> initialGroup = new ArrayList<>();
    private int initialCoordinate;
    private boolean indexed;
    private long dominated;
    private long work, memory, omitted, cycleExpansions;
    private CoverabilityBoundary<K> checking;
    private BackwardCoverability.Result result;
    private PlanStep witness;

    ForwardCoverability(List<GraphRecipe<K>> recipes, List<K> keys, List<BigInteger> initial, List<BigInteger> goal,
                        List<BackwardCoverability.Action<K>> actions, PlanningBudget budget) {
        this(recipes, keys, initial, goal, actions, budget, true);
    }

    ForwardCoverability(List<GraphRecipe<K>> recipes, List<K> keys, List<BigInteger> initial, List<BigInteger> goal,
                        List<BackwardCoverability.Action<K>> actions, PlanningBudget budget, boolean reduce) {
        this.recipes = recipes;
        this.keys = keys;
        this.initial = initial;
        this.goal = goal;
        this.reduce = reduce;
        this.budget = budget;
        if (recipes.stream().anyMatch(GraphRecipe::batchSensitiveInputs)) {
            result = BackwardCoverability.Result.UNKNOWN;
            return;
        }
        try {
            long bytes = indexBytes(keys.size(), actions.size());
            if (!budget.tryReserveSpare(bytes)) throw new Stop();
            memory += bytes;
            this.actions = List.copyOf(actions);
            requiredCoordinates = new BitSet[actions.size()];
            push(initial, -1);
        } catch (Stop stopped) {
            result = BackwardCoverability.Result.UNKNOWN;
        } catch (RuntimeException | Error failure) {
            // push() can be cancelled after the coordinate index was reserved.
            close();
            throw failure;
        }
    }

    boolean step() {
        if (result != null) return true;
        long before = budget.threadTicks();
        try {
            if (checking != null) return closeReachability();
            budget.checkpoint();
            if (!indexed && !indexRequirements()) return false;
            indexInitial();
            if (stack.isEmpty()) return closeReachability();
            Frame frame = stack.peek();
            while (!frame.belowGoal && frame.goalCoordinate < keys.size()) {
                charge();
                if (frame.stock.get(frame.goalCoordinate).compareTo(goal.get(frame.goalCoordinate)) < 0) frame.belowGoal = true;
                frame.goalCoordinate++;
                if (budget.yieldRequested()) return false;
            }
            if (!frame.belowGoal) {
                var path = new ArrayList<PlanStep>();
                for (Frame next = frame; next != null; next = next.parent)
                    if (next.edge != null) path.add(next.edge);
                Collections.reverse(path);
                witness = new PlanStep.Sequence(path);
                return finish(BackwardCoverability.Result.WITNESS);
            }
            if (frame.todo == null) {
                if (frame.action >= 0 && !enabled(frame)) return false;
                frame.todo = !reduce || frame.enabled.cardinality() < 2 ? frame.enabled : persistent(frame);
                if (frame.todo == null) return false;
                proposed = null;
                frame.next = null;
            }
            int id = frame.todo.nextSetBit(0);
            if (id < 0) {
                stack.pop();
                active.remove(frame.stock);
                return false;
            }
            if (frame.next == null) frame.next = new ArrayList<>(keys.size());
            while (frame.next.size() < keys.size()) {
                charge();
                int k = frame.next.size();
                var delta = actions.get(id).summary().delta(keys.get(k));
                var held = frame.stock.get(k);
                frame.next.add(delta.signum() == 0 ? held : held.add(delta));
                if (budget.yieldRequested()) return false;
            }
            var next = List.copyOf(frame.next);
            if (!visited.contains(next)) {
                if (dominanceCoordinate < 0) push(next, id);
                else {
                    if (frame.nextGroup == null) frame.nextGroup = new ArrayList<>(keys.size() - 1);
                    while (frame.groupCoordinate < keys.size()) {
                        charge();
                        int k = frame.groupCoordinate++;
                        if (k != dominanceCoordinate) frame.nextGroup.add(next.get(k));
                    }
                    charge();
                    var maximum = covered.get(frame.nextGroup);
                    var value = next.get(dominanceCoordinate);
                    if (maximum != null && maximum.compareTo(value) >= 0) dominated++;
                    else {
                        push(next, id);
                        covered.put(List.copyOf(frame.nextGroup), value);
                    }
                }
            }
            // Do not consume an edge until its successor has been retained.
            frame.todo.clear(id);
            frame.next = null;
            frame.nextGroup = null;
            frame.groupCoordinate = 0;
            return false;
        } catch (Stop stopped) {
            return finish(BackwardCoverability.Result.UNKNOWN);
        } finally {
            work += charges.add(budget, before);
        }
    }

    private boolean indexRequirements() {
        while (indexedCoordinate < keys.size()) {
            charge();
            int k = indexedCoordinate++;
            if (positions.put(keys.get(k), k) != null) throw new IllegalArgumentException("Duplicate material");
            if (budget.yieldRequested()) return false;
        }
        while (indexedAction < actions.size()) {
            var summary = actions.get(indexedAction).summary();
            if (entries == null) {
                charge();
                requiredCoordinates[indexedAction] = new BitSet(keys.size());
                entries = summary.required().entrySet().iterator();
            }
            while (entries.hasNext()) {
                charge();
                var term = entries.next();
                Integer k = positions.get(term.getKey());
                int sign = term.getValue().signum();
                if (k != null && sign != 0) {
                    if (effects) {
                        changing.set(indexedAction);
                        if (sign > 0) increasing.set(k);
                        else decreasing.set(k);
                    } else if (sign > 0) requiredCoordinates[indexedAction].set(k);
                }
                if (budget.yieldRequested()) return false;
            }
            if (!effects) {
                effects = true;
                entries = summary.delta().entrySet().iterator();
            } else {
                effects = false;
                entries = null;
                indexedAction++;
                if (budget.yieldRequested()) return false;
            }
        }
        if (!reduce) positions.clear();
        // Equal control states with more of one consumable resource cover
        // states with less. Replay checks closure over all original actions.
        if (!reduce) {
            decreasing.andNot(increasing);
            dominanceCoordinate = decreasing.nextSetBit(0);
        }
        return indexed = true;
    }

    private void indexInitial() {
        if (dominanceCoordinate < 0 || initialCoordinate > keys.size()) return;
        while (initialCoordinate < keys.size()) {
            charge();
            int k = initialCoordinate++;
            if (k != dominanceCoordinate) initialGroup.add(initial.get(k));
        }
        charge();
        covered.put(List.copyOf(initialGroup), initial.get(dominanceCoordinate));
        initialCoordinate++;
    }

    private boolean enabled(Frame frame) {
        // A zero effect in all tracked coordinates cannot enable another
        // transition. The certificate still includes every original arc.
        while ((frame.action = changing.nextSetBit(frame.action)) >= 0) {
            int k = requiredCoordinates[frame.action].nextSetBit(frame.coordinate);
            charge();
            if (k < 0) {
                frame.enabled.set(frame.action++);
                frame.coordinate = 0;
            } else if (frame.stock.get(k).compareTo(actions.get(frame.action).summary().required(keys.get(k))) < 0) {
                frame.action++;
                frame.coordinate = 0;
            } else frame.coordinate = k + 1;
            if (budget.yieldRequested()) return false;
        }
        return true;
    }

    private BitSet persistent(Frame frame) {
        // Only the current frame is under consideration. No successor is
        // installed before the visibility and cycle checks have run to completion.
        if (proposed == null) {
            if (order == null) order = new PartialOrder<>(actions.size(), i -> actions.get(i).summary(), budget);
            if (closure == null) closure = order.new Closure(changing, frame.enabled, key -> {
                Integer k = positions.get(key);
                return k == null ? BigInteger.ZERO : frame.stock.get(k);
            }, Set.of());
            proposed = closure.step();
            if (proposed == null) return null;
            closure = null;
            if (proposed.isEmpty() || proposed.equals(frame.enabled)) return frame.enabled;
            inspecting = proposed.nextSetBit(0);
        }
        while (inspecting >= 0) {
            if (frame.next == null) frame.next = new ArrayList<>(keys.size());
            var action = actions.get(inspecting).summary();
            while (frame.next.size() < keys.size()) {
                charge();
                int k = frame.next.size();
                var change = action.delta(keys.get(k));
                if (goal.get(k).signum() > 0 && change.signum() != 0) return frame.enabled;
                frame.next.add(frame.stock.get(k).add(change));
                if (budget.yieldRequested()) return null;
            }
            if (active.contains(frame.next)) {
                cycleExpansions++;
                return frame.enabled;
            }
            frame.next = null;
            inspecting = proposed.nextSetBit(inspecting + 1);
        }
        omitted += frame.enabled.cardinality() - proposed.cardinality();
        return proposed;
    }

    private static long bitBytes(int size) {
        return 8L * ((size + 63L) / 64);
    }

    static long indexBytes(int dimensions, int actions) {
        return 384L + 96L * dimensions + 4 * bitBytes(dimensions) + actions * (64L + bitBytes(dimensions));
    }

    static long frameBytes(int dimensions, int actions, boolean reduced, int changed) {
        // Unchanged coordinates share the immutable parent values. Every
        // marking retains its own references and the changed magnitudes.
        return 384L + 16L * dimensions + 112L * changed + 4 * bitBytes(actions) +
                (reduced ? 0 : 256L + dimensions * 32L);
    }

    private void push(List<BigInteger> stock, int index) {
        var action = index < 0 ? null : actions.get(index);
        int changed = action == null ? 0 : Math.min(keys.size(), action.summary().delta().size());
        long bytes = frameBytes(keys.size(), actions.size(), reduce, changed);
        if (!budget.tryReserveSpare(bytes)) {
            // Pairwise commutation is only a cache. It must never displace
            // a concrete successor. Previously selected edges stay valid.
            if (order == null) throw new Stop();
            order.close();
            if (!budget.tryReserveSpare(bytes)) throw new Stop();
        }
        memory += bytes;
        visited.add(stock);
        active.add(stock);
        var frame = new Frame(stock, action == null ? null : action.program(), stack.peek());
        // Short prefixes tend to preserve more consumable stock. In the common
        // unit-fuel case, breadth-first discovery reaches each control state
        // with its maximum fuel first, avoiding a ladder of improved revisits.
        if (dominanceCoordinate >= 0) stack.addLast(frame);
        else stack.push(frame);
    }

    private boolean closeReachability() {
        if (checking == null)
            checking = new CoverabilityBoundary<>(budget,
                    order == null ? "forward_original_closure" : "forward_por_original_closure",
                    dominanceCoordinate < 0 ? ExecutionProof.Kind.FORWARD_BOUNDARY : ExecutionProof.Kind.FORWARD_DOMINANCE,
                    keys, initial, goal, recipes, visited);
        // A reduced traversal alone is never an absence certificate.
        if (!checking.step()) return false;
        if (!checking.verified()) return finish(BackwardCoverability.Result.UNKNOWN);
        return finish(BackwardCoverability.Result.CLOSED);
    }

    private void charge() {
        budget.check();
    }

    private boolean finish(BackwardCoverability.Result value) {
        result = value;
        budget.note(order == null ? "forward_original" : "forward_por", "result=" + value + "; states=" + visited.size() + "; dominated=" + dominated + "; omitted=" + omitted + "; cycle_expansions=" + cycleExpansions + "; work=" + work + "; checking=" + (checking != null));
        return true;
    }

    BackwardCoverability.Result result() {
        return result;
    }

    PlanStep witness() {
        return witness;
    }

    @Override
    public void close() {
        if (checking != null) checking.close();
        if (order != null) order.close();
        order = null;
        closure = null;
        proposed = null;
        checking = null;
        actions = null;
        requiredCoordinates = null;
        positions.clear();
        entries = null;
        covered.clear();
        initialGroup.clear();
        stack.clear();
        visited.clear();
        active.clear();
        budget.release(memory);
        memory = 0;
    }
}
