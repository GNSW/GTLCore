// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Binary implication graph compilation (the SAT inprocessing technique used by
 * OR-Tools' BinaryImplicationGraph). Exact resource bounds justify each edge;
 * SCCs expose equivalent literals and reachability exposes failed literals.
 * Every original weighted constraint remains in the model.
 */
final class CountImplications implements AutoCloseable {

    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final List<ExactLinearProgram.Constraint> cuts = new ArrayList<>();
    private final Set<ExactLinearProgram.Constraint> distinct = new HashSet<>();
    private BitSet[] forward, reverse;
    private final BitSet visited = new BitSet();
    private final List<Integer> order = new ArrayList<>();
    private final Deque<Integer> stack = new ArrayDeque<>();
    private int[] next, component, first, index, columns;
    private record Literal(int id, BigInteger cost) {}
    private final List<Literal> literals = new ArrayList<>();
    private BigInteger slack;
    private int left, right;
    private long work, memory;
    private int phase, cursor, scan, group, origin, edges;
    private boolean complete, infeasible;

    CountImplications(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget) {
        this.rows = rows;
        this.lower = lower;
        this.upper = upper;
        this.budget = budget;
        int count = 0;
        for (int i = 0; i < lower.length; i++) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (lower[i].signum() == 0 && BigInteger.ONE.equals(upper[i])) count++;
        }
        if (count < 2 || count > Integer.MAX_VALUE / 2) {
            complete = true;
            return;
        }
        // Compress to free Boolean columns. In addition to the graph each
        // variable can produce one equality pair and two forbidden literals.
        int size = 2 * count;
        long bytes = 2048L + 4L * lower.length + 192L * rows.size() +
                960L * size + 16L * size * ((size + 63L) / 64);
        if (!budget.tryReserve(bytes)) {
            complete = true;
            return;
        }
        memory = bytes;
        index = new int[lower.length];
        Arrays.fill(index, -1);
        columns = new int[count];
        for (int i = 0, k = 0; i < lower.length; i++)
            if (lower[i].signum() == 0 && BigInteger.ONE.equals(upper[i])) {
                index[i] = k;
                columns[k++] = i;
            }
        forward = new BitSet[size];
        reverse = new BitSet[size];
        next = new int[size];
        component = new int[size];
        first = new int[size];
        Arrays.fill(component, -1);
        Arrays.fill(first, -1);
        for (int i = 0; i < size; i++) {
            forward[i] = new BitSet(size);
            reverse[i] = new BitSet(size);
        }
    }

    boolean infeasible() { return infeasible; }

    boolean step() {
        if (complete) return true;
        if (slack != null) {
            connectPairs();
            return false;
        }
        charge();
        if (phase == 0) {
            if (cursor < rows.size()) {
                extract(rows.get(cursor++));
                return false;
            }
            cursor = 0;
            phase = 1;
        }
        if (phase == 1) {
            if (stack.isEmpty()) {
                while (cursor < forward.length && visited.get(cursor)) cursor++;
                if (cursor == forward.length) {
                    cursor = order.size() - 1;
                    phase = 2;
                    return false;
                }
                visited.set(cursor);
                stack.push(cursor);
            }
            int v = stack.peek(), child = forward[v].nextSetBit(next[v]);
            if (child < 0) {
                stack.pop();
                order.add(v);
            } else {
                next[v] = child + 1;
                if (!visited.get(child)) {
                    visited.set(child);
                    stack.push(child);
                }
            }
            return false;
        }
        if (phase == 2) {
            if (stack.isEmpty()) {
                while (cursor >= 0 && component[order.get(cursor)] >= 0) cursor--;
                if (cursor < 0) {
                    phase = 3;
                    cursor = 0;
                    return false;
                }
                int v = order.get(cursor);
                component[v] = group++;
                stack.push(v);
            }
            int v = stack.pop();
            first[component[v]] = first[component[v]] < 0 ? v : Math.min(first[component[v]], v);
            for (int u = reverse[v].nextSetBit(0); u >= 0; u = reverse[v].nextSetBit(u + 1)) {
                charge();
                if (component[u] < 0) {
                    component[u] = component[v];
                    stack.push(u);
                }
            }
            return false;
        }
        if (phase == 3) {
            if (cursor == columns.length) {
                visited.clear();
                phase = 4;
                return false;
            }
            int literal = 2 * cursor + 1;
            int id = columns[cursor++];
            if (component[literal] == component[literal ^ 1]) {
                // Both truth assignments are impossible in this exact domain.
                infeasible = true;
                forbid(literal);
                forbid(literal ^ 1);
                return finish("contradictory_literals");
            }
            int representative = first[component[literal]];
            int other = columns[representative / 2];
            if (other != id) {
                BigInteger direction = (representative & 1) == 1 ? BigInteger.ONE.negate() : BigInteger.ONE;
                BigInteger rhs = (representative & 1) == 1 ? BigInteger.ZERO : BigInteger.ONE;
                add(new ExactLinearProgram.Constraint(Map.of(id, BigInteger.ONE, other, direction), rhs));
                add(new ExactLinearProgram.Constraint(Map.of(id, BigInteger.ONE.negate(), other, direction.negate()), rhs.negate()));
            }
            return false;
        }
        if (stack.isEmpty()) {
            // Kosaraju numbered the condensation graph in topological order.
            while (scan < forward.length && (component[scan] > component[scan ^ 1] || forward[scan].isEmpty())) scan++;
            if (scan == forward.length) return finish("complete");
            origin = scan++;
            visited.clear();
            visited.set(origin);
            stack.push(origin);
        }
        int v = stack.pop();
        for (int u = forward[v].nextSetBit(0); u >= 0; u = forward[v].nextSetBit(u + 1)) {
            charge();
            if (component[u] > component[origin ^ 1]) continue;
            if (component[u] == component[origin ^ 1]) {
                forbid(origin);
                stack.clear();
                return false;
            }
            if (!visited.get(u)) {
                visited.set(u);
                stack.push(u);
            }
        }
        return false;
    }

    private void extract(ExactLinearProgram.Constraint row) {
        if (!distinct.add(row)) return;
        BigInteger minimum = BigInteger.ZERO;
        BigInteger largest = BigInteger.ZERO, second = BigInteger.ZERO;
        literals.clear();
        for (var term : row.terms().entrySet()) {
            charge();
            int id = term.getKey();
            BigInteger bound = term.getValue().signum() < 0 ? upper[id] : lower[id];
            if (bound == null) return;
            minimum = minimum.add(term.getValue().multiply(bound));
            if (index[id] < 0 || term.getValue().signum() == 0) continue;
            var cost = term.getValue().abs();
            literals.add(new Literal(2 * index[id] + (term.getValue().signum() > 0 ? 1 : 0), cost));
            if (cost.compareTo(largest) > 0) {
                second = largest;
                largest = cost;
            } else second = second.max(cost);
        }
        var room = row.upper().subtract(minimum);
        if (literals.isEmpty() || largest.add(second).compareTo(room) <= 0) return;
        // Skip the compatible suffix instead of testing every remaining pair.
        literals.sort((a, b) -> {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            return b.cost().compareTo(a.cost());
        });
        slack = room;
        left = 0;
        right = 1;
    }

    private void connectPairs() {
        do {
            charge();
            Literal a = literals.get(left);
            if (right == left + 1 && a.cost().compareTo(slack) > 0) edge(a.id(), a.id() ^ 1);
            if (right < literals.size()) {
                Literal b = literals.get(right++);
                if (a.cost().add(b.cost()).compareTo(slack) > 0) {
                    edge(a.id(), b.id() ^ 1);
                    edge(b.id(), a.id() ^ 1);
                    continue;
                }
                // All later costs are <= b, so no new pair can start
                // here if even the next largest partner was compatible.
                if (right == left + 2) {
                    slack = null;
                    return;
                }
            }
            if (++left == literals.size()) {
                slack = null;
                return;
            }
            right = left + 1;
        } while (budget.continueTurn());
    }

    private void edge(int from, int to) {
        if (!forward[from].get(to)) {
            forward[from].set(to);
            reverse[to].set(from);
            edges++;
        }
    }

    private void forbid(int literal) {
        add(new ExactLinearProgram.Constraint(Map.of(columns[literal / 2], (literal & 1) == 1 ? BigInteger.ONE : BigInteger.ONE.negate()),
                (literal & 1) == 1 ? BigInteger.ZERO : BigInteger.ONE.negate()));
    }

    private void add(ExactLinearProgram.Constraint row) {
        if (!distinct.add(row)) return;
        cuts.add(row);
    }

    private void charge() {
        budget.check();
        work++;
    }

    private boolean finish(String detail) {
        complete = true;
        if (!cuts.isEmpty()) {
            CountProof.exportCuts(budget, "binary_implications", rows, lower, upper, cuts, java.util.Set.of());
            budget.note("count_implications", detail + "; edges=" + edges + "; necessary_rows=" + cuts.size() + "; work=" + work);
        }
        return true;
    }

    List<ExactLinearProgram.Constraint> cuts() {
        return List.copyOf(cuts);
    }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
    }
}
