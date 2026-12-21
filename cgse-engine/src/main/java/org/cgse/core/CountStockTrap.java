// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;

/**
 * Separate candidate ending balances that cannot follow the last debit.
 * A seed starts above its proposed ending balance. Keep all negative
 * arcs but only those net receipts larger than the proposed balance of
 * their destination. Delete inputs of actions with no surviving receipt.
 * Within a closed set containing a seed, either that seed never decreases,
 * or the last debit of the set leaves a receipt that cannot be spent.
 * At least one ending balance must therefore increase. Empty balances
 * are the ordinary marked-trap case. Start there for smaller cuts.
 *
 * For a candidate support a debit may also return material to its own
 * place. A last such debit leaves the gross return, even on a net loss.
 * If the seed itself need not decrease, condition the cut on one of
 * those debits firing. A dormant debit entering the support can break
 * closure and must also be allowed as an escape.
 *
 * Keep just one return per outgoing arc, delete the resulting cut and
 * resume the closure to find disjoint cuts without another primal point.
 *
 * Synthetic choice places represent selecting an input before firing the
 * recipe. They can carry the marking between those two actions, but all
 * selected inputs must be used so they cannot hold it at the end.
 */
final class CountStockTrap implements AutoCloseable {
    record Cut(List<Integer> increases, int guard) {}

    private static final class Node {
        final List<Node> in = new ArrayList<>(), out = new ArrayList<>();
        final int surplus;
        final int priority;
        int returns, guard = -1;
        List<Integer> exits;
        boolean removed, selected;

        Node(int surplus, int priority) {
            this.surplus = surplus;
            this.priority = priority;
        }
    }

    private final PlanningBudget budget;
    private final Node[] actions;
    private final Deque<Node> empty = new ArrayDeque<>(1), reduced = new ArrayDeque<>(1);
    private final Deque<Node> queue = new ArrayDeque<>();
    private final List<Cut> cuts = new ArrayList<>();
    private final Deque<Node> selected = new ArrayDeque<>();
    private List<Integer> surplus;
    private int index, input, output, choice, guard;
    private Node place, action, next;
    private boolean closing, removing;
    private long memory;

    CountStockTrap(int columns, PlanningBudget budget) {
        this.budget = budget;
        actions = reserve(512L + 192L * columns) ? new Node[columns] : null;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }

    boolean begin(int id, boolean seed) { return begin(id, seed, true); }

    boolean begin(int id, boolean seed, boolean exhausted) {
        if (actions == null || !reserve(seed ? 400 : 304)) return false;
        place = new Node(id, (exhausted ? 2 : 0) + (seed ? 1 : 0));
        if (seed) (exhausted ? empty : reduced).addLast(place);
        return true;
    }

    boolean debit(int column, boolean active, boolean returnsHere) {
        if (!active) {
            if (!reserve(128)) return false;
            if (place.exits == null) place.exits = new ArrayList<>();
            place.exits.add(column);
            return true;
        }
        if (returnsHere && (place.priority & 1) == 0 && place.guard < 0) {
            if (!reserve(96)) return false;
            place.guard = column;
            reduced.addLast(place);
        }
        return arc(column, -1) && (!returnsHere || arc(column, 1));
    }

    boolean arc(int column, int sign) {
        if (sign == 0) return true;
        if (!reserve(80)) return false;
        var a = actions[column];
        if (a == null) actions[column] = a = new Node(-1, 0);
        if (sign < 0) {
            place.out.add(a);
            a.in.add(place);
        } else {
            place.in.add(a);
            a.out.add(place);
            a.returns++;
        }
        return true;
    }

    boolean step() {
        for (int i = 0; i < 32; i++) {
            budget.check();
            if (actions == null || !closing && empty.isEmpty() && reduced.isEmpty()) return true;
            if (closing) {
                if (extend()) {
                    cuts.add(new Cut(surplus, guard));
                    closing = false;
                    if (empty.isEmpty() && reduced.isEmpty()) return true;
                    removing = true;
                }
            } else if (removing) {
                var erased = selected.pollFirst();
                if (erased == null) removing = false;
                else {
                    erased.selected = false;
                    erased.removed = true;
                    queue.addLast(erased);
                }
            } else if (action != null) {
                if (input == action.in.size()) { action = null; continue; }
                var erased = action.in.get(input++);
                if (!erased.removed) {
                    erased.removed = true;
                    queue.addLast(erased);
                }
            } else if (!queue.isEmpty()) {
                var erased = queue.getFirst();
                if (output == erased.in.size()) {
                    queue.removeFirst();
                    output = 0;
                } else {
                    var a = erased.in.get(output++);
                    // Every action used to close the preceding cut had at
                    // least one output in it. Revisit such an action if it
                    // later needs a different return in a disjoint cut.
                    a.selected = false;
                    if (--a.returns == 0) { action = a; input = 0; }
                }
            } else if (index < actions.length) {
                var a = actions[index++];
                if (a != null && a.returns == 0) { action = a; input = 0; }
            } else {
                var live = (empty.isEmpty() ? reduced : empty).removeFirst();
                if (live.removed) continue;
                surplus = new ArrayList<>();
                guard = live.guard;
                select(live);
                closing = true;
                output = 0;
            }
        }
        return false;
    }

    private void select(Node p) {
        p.selected = true;
        selected.addLast(p);
        if (p.surplus >= 0) surplus.add(p.surplus);
        queue.addLast(p);
    }

    private boolean extend() {
        if (action != null) {
            if (choice == action.out.size()) {
                if (next == null) throw new IllegalStateException("Lost return");
                if (!next.selected) select(next);
                action = next = null;
            } else {
                var n = action.out.get(choice++);
                if (!n.removed && (next == null || n.selected || n.priority > next.priority)) next = n;
                if (n.selected) choice = action.out.size();
            }
        } else {
            if (queue.isEmpty()) return true;
            var current = queue.getFirst();
            if (output < current.out.size()) {
                var a = current.out.get(output++);
                if (!a.selected) {
                    action = a;
                    action.selected = true;
                    choice = 0;
                }
            } else if (current.exits != null && output - current.out.size() < current.exits.size()) {
                surplus.add(current.exits.get(output++ - current.out.size()));
            } else {
                queue.removeFirst();
                output = 0;
            }
        }
        return false;
    }

    List<Cut> cuts() { return cuts; }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
