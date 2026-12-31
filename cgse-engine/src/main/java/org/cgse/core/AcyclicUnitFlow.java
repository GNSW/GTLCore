// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.ZERO;

/**
 * Orient a strongly connected block of reversible unit conversions for
 * one fixed delivery. An ear is a directed path with new interior vertices
 * and both ends in the earlier block. Removing ears backwards prices each
 * transfer once. At least one arc of every ear has zero flow, so only a DAG
 * is proposed. No production cycle or negative conclusion is exported.
 */
final class AcyclicUnitFlow<K> implements AutoCloseable {
    record Hint<K>(List<K> order, Map<K, BigInteger> missing,
                   PlanStep.Sequence witness, Map<String, GraphRecipe<K>> bindings) {}

    private static final class Vertex<K> {
        final K key;
        final List<Arc<K>> in = new ArrayList<>(), out = new ArrayList<>();
        Arc<K> back;
        BigInteger balance;
        int degree;
        boolean entered;

        Vertex(K key) { this.key = key; }
    }

    private static final class Arc<K> {
        final GraphRecipe<K> recipe;
        final Vertex<K> from, to;
        boolean first;
        BigInteger flow = ZERO;

        Arc(GraphRecipe<K> recipe, Vertex<K> from, Vertex<K> to) {
            this.recipe = recipe;
            this.from = from;
            this.to = to;
        }
    }

    private enum Phase { SCAN, BALANCE, SURPLUS, TREE, EXTEND, PRICE, APPLY, SOURCE, RANK, EMIT, DONE }

    private final PlanningBudget budget;
    private final Iterator<GraphRecipe<K>> recipes;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final K target;
    private final BigInteger amount;
    private final Map<K, Vertex<K>> vertices = new LinkedHashMap<>();
    private final Set<String> ids = new HashSet<>();
    private final List<Arc<K>> path = new ArrayList<>();
    private final Deque<Vertex<K>> queue = new ArrayDeque<>();
    private final Map<String, GraphRecipe<K>> bindings = new LinkedHashMap<>();
    private final List<PlanStep> batches = new ArrayList<>();
    private final List<K> order = new ArrayList<>();
    private GraphRecipe<K> terminal;
    private Iterator<Vertex<K>> scan;
    private Vertex<K> root, purchase;
    private Arc<K> next;
    private int cursor, entered, demanded;
    private long memory;
    private BigInteger total = ZERO, price = ZERO, offset = ZERO;
    private Phase phase = Phase.SCAN;
    private Hint<K> result;

    static <K> AcyclicUnitFlow<K> open(List<GraphRecipe<K>> recipes, Map<K, Long> stock, Set<K> external,
                                       Set<K> seeds, K target, long amount, boolean forceCraft, PlanningBudget budget) {
        if (!budget.acyclicUnitFlow() || recipes.size() < 3 || !seeds.isEmpty() || amount <= 0 ||
                external.contains(target) || !forceCraft && PlanningInventory.exactAmount(stock, target).signum() != 0)
            return null;
        // Only a true unit block allocates its ports. Charge the actual
        // number of distinct vertices and arcs as the scan encounters them.
        if (!budget.tryReserveSpare(1024L)) return null;
        try {
            var flow = new AcyclicUnitFlow<>(recipes.iterator(), stock, external, target, amount, budget);
            flow.memory = 1024L;
            return flow;
        } catch (RuntimeException | Error failure) {
            budget.release(1024L);
            throw failure;
        }
    }

    private AcyclicUnitFlow(Iterator<GraphRecipe<K>> recipes, Map<K, Long> stock, Set<K> external,
                            K target, long amount, PlanningBudget budget) {
        this.recipes = recipes;
        this.stock = stock;
        this.external = external;
        this.target = target;
        this.amount = BigInteger.valueOf(amount);
        this.budget = budget;
    }

    Hint<K> result() { return result; }

    /** One recipe, vertex or arc, with no recursion or retained time mark. */
    boolean step() {
        if (phase == Phase.DONE) return true;
        budget.check();
        switch (phase) {
            case SCAN -> read();
            case BALANCE -> balance();
            case SURPLUS -> surplus();
            case TREE -> reverse();
            case EXTEND -> extend();
            case PRICE -> price();
            case APPLY -> apply();
            case SOURCE -> source();
            case RANK -> rank();
            case EMIT -> emit();
            default -> throw new IllegalStateException();
        }
        return phase == Phase.DONE;
    }

    private void read() {
        if (!recipes.hasNext()) {
            if (terminal == null || root == null) { phase = Phase.DONE; return; }
            scan = vertices.values().iterator();
            phase = Phase.BALANCE;
            return;
        }
        var recipe = recipes.next();
        if (recipe.outputs().size() != 1 || !recipe.configurationInputs().isEmpty() || recipe.hasInputReturns()) {
            phase = Phase.DONE;
            return;
        }
        var product = recipe.outputs().entrySet().iterator().next();
        if (product.getValue() != 1L) { phase = Phase.DONE; return; }
        K to = product.getKey();
        if (target.equals(to)) {
            if (terminal != null || recipe.slots().isEmpty() || !ids.add(recipe.id())) phase = Phase.DONE;
            else terminal = recipe;
            return;
        }
        if (recipe.slots().size() != 1 || recipe.slots().get(0).amount() != 1L) { phase = Phase.DONE; return; }
        K from = recipe.slots().get(0).key();
        if (target.equals(from) || from.equals(to) || !budget.sameUnit(from, to)) { phase = Phase.DONE; return; }
        // Per-key adjacency, queue, exact balances and final ordering.
        long bytes = 480L +
                (vertices.containsKey(from) ? 0 : 768) + (vertices.containsKey(to) ? 0 : 768);
        if (!budget.tryReserveSpare(bytes)) { phase = Phase.DONE; return; }
        memory += bytes;
        if (!ids.add(recipe.id())) { phase = Phase.DONE; return; }
        var edge = new Arc<>(recipe, vertices.computeIfAbsent(from, Vertex::new), vertices.computeIfAbsent(to, Vertex::new));
        edge.from.out.add(edge);
        edge.to.in.add(edge);
        if (root == null) root = edge.from;
    }

    private void balance() {
        if (!scan.hasNext()) {
            if (terminal.inputs().size() != demanded) { phase = Phase.DONE; return; }
            scan = vertices.values().iterator();
            phase = Phase.SURPLUS;
            return;
        }
        var v = scan.next();
        if (external.contains(v.key) || !budget.sameUnit(root.key, v.key)) { phase = Phase.DONE; return; }
        var available = PlanningInventory.exactAmount(stock, v.key);
        if (available.signum() < 0) { phase = Phase.DONE; return; }
        var units = terminal.inputs().get(v.key);
        if (units != null) demanded++;
        v.balance = units == null ? available : available.subtract(amount.multiply(BigInteger.valueOf(units)));
        total = total.add(v.balance);
    }

    private void surplus() {
        // A unit transfer preserves the total. Leave any unnecessary
        // surplus in its original stack instead of transporting it.
        if (total.signum() > 0 && scan.hasNext()) {
            var v = scan.next();
            if (v.balance.signum() > 0) {
                var unused = v.balance.min(total);
                total = total.subtract(unused);
                v.balance = v.balance.subtract(unused);
            }
            return;
        }
        queue.add(root);
        phase = Phase.TREE;
    }

    // Reverse BFS gives each reachable vertex one arc closer to the root.
    private void reverse() {
        if (queue.isEmpty()) {
            root.entered = true;
            entered = 1;
            queue.add(root);
            phase = Phase.EXTEND;
            return;
        }
        var v = queue.getFirst();
        if (cursor == v.in.size()) { queue.removeFirst(); cursor = 0; return; }
        var arc = v.in.get(cursor++);
        if (arc.from != root && arc.from.back == null) {
            arc.from.back = arc;
            queue.add(arc.from);
        }
    }

    // Follow a boundary arc, then the return tree until the first re-entry.
    // A failed return or an untouched vertex is not one closed transfer block.
    private void extend() {
        if (next != null) {
            path.add(next);
            var v = next.to;
            if (v.entered) { next = null; return; }
            v.entered = true;
            entered++;
            queue.add(v);
            next = v.back;
            if (next == null) phase = Phase.DONE;
            return;
        }
        if (queue.isEmpty()) {
            if (entered != vertices.size()) { phase = Phase.DONE; return; }
            cursor = path.size();
            phase = Phase.PRICE;
            return;
        }
        var v = queue.getFirst();
        if (cursor == v.out.size()) { queue.removeFirst(); cursor = 0; return; }
        var arc = v.out.get(cursor++);
        if (!arc.to.entered) {
            arc.first = true;
            next = arc;
        }
    }

    // f(out) = f(in) + balance. Start with last flow zero and derive
    // all other flows backwards. Adding the same offset to every arc
    // preserves every interior equation and makes the minimum flow zero.
    private void price() {
        if (cursor == 0) {
            if (!root.balance.equals(total)) throw new IllegalStateException("Unit flow imbalance");
            if (total.signum() < 0) purchase = root;
            phase = Phase.SOURCE;
            return;
        }
        var arc = path.get(--cursor);
        arc.flow = price;
        offset = offset.max(price.negate());
        if (arc.first) {
            var last = path.get(path.size() - 1);
            arc.from.balance = arc.from.balance.subtract(price.add(offset));
            last.to.balance = last.to.balance.add(offset);
            phase = Phase.APPLY;
        } else price = price.subtract(arc.from.balance);
    }

    private void apply() {
        var arc = path.remove(path.size() - 1);
        arc.flow = arc.flow.add(offset);
        if (arc.flow.signum() > 0) {
            arc.to.degree++;
            arc.to.back = arc;
        }
        if (arc.first) {
            offset = price = ZERO;
            phase = Phase.PRICE;
        }
    }

    // Move a conditional purchase to the source of a positive path so
    // the projected recipe domain never charges a non-leaf shortfall.
    private void source() {
        if (purchase != null && purchase.degree > 0) {
            var arc = purchase.back;
            arc.flow = arc.flow.subtract(total);
            purchase = arc.from;
        } else {
            if (purchase != null) queue.add(purchase);
            scan = vertices.values().iterator();
            phase = Phase.RANK;
        }
    }

    private void rank() {
        if (scan.hasNext()) {
            var v = scan.next();
            if (v.degree == 0 && v != purchase) queue.add(v);
        } else phase = Phase.EMIT;
    }

    private void batch(GraphRecipe<K> recipe, BigInteger runs) {
        bindings.put(recipe.id(), recipe);
        batches.add(PlanStep.batch(recipe.id(), runs));
    }

    private void emit() {
        if (queue.isEmpty()) {
            if (order.size() != vertices.size()) throw new IllegalStateException("Cyclic transfer support");
            order.add(target);
            batch(terminal, amount);
            result = new Hint<>(Collections.unmodifiableList(order),
                    purchase == null ? Map.of() : Map.of(purchase.key, total.negate()),
                    FrozenPlanSteps.owned(batches), Collections.unmodifiableMap(bindings));
            budget.note("acyclic_unit_flow", "keys=" + vertices.size() + "; transfers=" + (bindings.size() - 1) +
                    "; gap=" + total.negate());
            phase = Phase.DONE;
            return;
        }
        var v = queue.getFirst();
        if (cursor == 0) order.add(v.key);
        if (cursor == v.out.size()) { queue.removeFirst(); cursor = 0; return; }
        var arc = v.out.get(cursor++);
        if (arc.flow.signum() == 0) return;
        batch(arc.recipe, arc.flow);
        if (--arc.to.degree == 0) queue.add(arc.to);
    }

    /** The immutable result is now owned by the compiled domain. */
    long transferReservation() {
        if (result == null) throw new IllegalStateException();
        long bytes = 512L + 320L * bindings.size() + 64L * (order.size() + (long) result.missing().size());
        if (bytes > memory) throw new IllegalStateException("Unfunded flow result");
        memory -= bytes;
        return bytes;
    }

    @Override public void close() {
        phase = Phase.DONE;
        budget.release(memory);
        memory = 0;
    }
}
