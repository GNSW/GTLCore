// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Request-local ordering of the bipartite material / binding incidence graph.
 * The component partition is structural. It never searches a cyclic schedule
 * or infers seeds. Only the caller's strict physical port check admits a rule.
 */
final class AcyclicOrientation<K> implements AutoCloseable {
    private enum Stage { KEYS, EDGES, COMPONENTS, DEMAND, START, SEED, RANK, DONE }
    private static final int UNREACHED = Integer.MAX_VALUE;
    private final class Node {
        final K key;
        final GraphRecipe<K> rule;
        final List<Node> next = new ArrayList<>();
        Node producer;
        int sources, pending, incomingLevel;
        int number, low, edge, component = -1;
        int level = UNREACHED, structural, outputPosition;
        boolean offered, ranked;
        String name;
        BigInteger need = BigInteger.ZERO, stock = BigInteger.ZERO, slack = BigInteger.ZERO;
        Node(K key, GraphRecipe<K> rule) { this.key = key; this.rule = rule; }
    }

    private final Map<K, Integer> rank;
    private final List<GraphRecipe<K>> recipes;
    private final K target;
    private final long amount;
    private final Map<K, Long> stock, seeds;
    private final Set<K> external;
    private final boolean force;
    private final PlanningBudget budget;
    private final Iterator<Map.Entry<K, Integer>> keys;
    private final Map<K, Node> materials = new HashMap<>();
    private final List<Node> vertices = new ArrayList<>(), downstream = new ArrayList<>();
    private final Deque<Node> path = new ArrayDeque<>(), active = new ArrayDeque<>();
    private final NavigableSet<Node> ready = new TreeSet<>(this::compare);
    private final Deque<Node> enabled = new ArrayDeque<>();
    private Stage stage = Stage.KEYS;
    private int cursor, index, components, component, start, end, assigned;
    private boolean unit;
    private Node current, popping;
    private Iterator<K> inputs, outputs;
    private long memory;

    AcyclicOrientation(Map<K, Integer> rank, List<GraphRecipe<K>> recipes, K target, long amount,
                       Map<K, Long> stock, Set<K> external, Map<K, Long> seeds, boolean force, PlanningBudget budget) {
        this.rank = rank;
        this.recipes = recipes;
        this.target = target;
        this.amount = amount;
        this.stock = stock;
        this.seeds = seeds;
        this.external = external;
        this.force = force;
        this.budget = budget;
        keys = rank.entrySet().iterator();
    }

    private void reserve(long bytes) {
        budget.reserve(bytes);
        memory += bytes;
    }

    boolean step() {
        // One vertex or one port per transition. All calls charge compilation,
        // including optional topology work, independently of search counters.
        for (int i = 0; i < 32 && stage != Stage.DONE; i++) {
            budget.compilationCheck();
            switch (stage) {
                case KEYS -> key();
                case EDGES -> edge();
                case COMPONENTS -> partition();
                case DEMAND -> demand();
                case START -> start();
                case SEED -> seed();
                case RANK -> rank();
                default -> throw new IllegalStateException();
            }
        }
        return stage == Stage.DONE;
    }

    private void key() {
        if (!keys.hasNext()) { stage = Stage.EDGES; return; }
        var entry = keys.next();
        reserve(544);
        var node = new Node(entry.getKey(), null);
        node.structural = entry.getValue();
        node.stock = PlanningInventory.exactAmount(stock, node.key);
        node.need = PlanningInventory.exactAmount(seeds, node.key);
        if (target.equals(node.key)) {
            if (force) node.need = node.need.max(node.stock);
            node.need = node.need.add(BigInteger.valueOf(amount));
        }
        vertices.add(node);
        materials.put(node.key, node);
    }

    private void edge() {
        if (current == null) {
            if (cursor == recipes.size()) { cursor = 0; stage = Stage.COMPONENTS; return; }
            reserve(384);
            var recipe = recipes.get(cursor++);
            current = new Node(null, recipe);
            vertices.add(current);
            inputs = recipe.inputs().keySet().iterator();
            outputs = recipe.executionOutputs().keySet().iterator();
            current.pending = recipe.inputs().size();
        } else if (inputs.hasNext()) {
            reserve(32);
            materials.get(inputs.next()).next.add(current);
        } else if (outputs.hasNext()) {
            reserve(32);
            var to = materials.get(outputs.next());
            current.next.add(to);
            to.producer = current;
            to.sources++;
            if (to.name == null || current.rule.id().compareTo(to.name) < 0) {
                to.name = current.rule.id();
                to.outputPosition = current.next.size();
            }
        } else current = null;
    }

    private void visit(Node node) {
        node.low = node.number = ++index;
        path.push(node);
        active.push(node);
    }

    // Iterative low-link traversal. Popping sinks first also supplies the
    // reverse order for fixed demand propagation, without a second graph.
    private void partition() {
        if (popping != null) {
            var node = active.pop();
            node.component = components;
            downstream.add(node);
            if (node == popping) { popping = null; components++; }
        } else if (path.isEmpty()) {
            if (cursor == vertices.size()) { cursor = 0; stage = Stage.DEMAND; return; }
            var node = vertices.get(cursor++);
            if (node.number == 0) visit(node);
        } else {
            var node = path.peek();
            if (node.edge < node.next.size()) {
                var child = node.next.get(node.edge++);
                if (child.number == 0) visit(child);
                else if (child.component < 0) node.low = Math.min(node.low, child.number);
            } else {
                path.pop();
                if (node.number == node.low) popping = node;
                if (!path.isEmpty()) path.peek().low = Math.min(path.peek().low, node.low);
                node.edge = 0;
            }
        }
    }

    private boolean multiple(int position) {
        int id = downstream.get(position).component;
        return position > 0 && downstream.get(position - 1).component == id ||
                position + 1 < downstream.size() && downstream.get(position + 1).component == id;
    }

    private void demand() {
        if (current != null) {
            if (!inputs.hasNext()) { current = null; return; }
            var node = materials.get(inputs.next());
            // Configuration and reusable ports are read/dispatch constraints,
            // not a charge per ordinary run. Leave those to physical planning.
            if (current.rule.configurationInputs().containsKey(node.key)) return;
            var cost = current.need.multiply(BigInteger.valueOf(current.rule.inputs().get(node.key)));
            node.need = bounded(node.need.add(cost));
            return;
        }
        if (cursor == downstream.size()) { end = cursor; stage = Stage.START; return; }
        var node = downstream.get(cursor++);
        if (multiple(cursor - 1)) return;
        if (node.rule == null) {
            // Do not charge every alternative for a single unresolved choice.
            if (node.sources != 1 || external.contains(node.key)) return;
            var source = node.producer;
            var output = BigInteger.valueOf(source.rule.executionOutputs().get(node.key));
            var runs = CheckedAmounts.ceilDiv(node.need.subtract(node.stock), output);
            // Several coproduct goals may share the same firings.
            source.need = source.need.max(runs);
        } else if (node.need.signum() > 0) {
            current = node;
            inputs = node.rule.inputs().keySet().iterator();
        }
    }

    // Ordering is advisory. Limit only the size of propagated scores, never
    // quantities in the captured model or in the physical verifier.
    private static final BigInteger MAX_SCORE = BigInteger.ONE.shiftLeft(256);
    private static BigInteger bounded(BigInteger value) { return value.min(MAX_SCORE); }

    private void start() {
        if (end == 0) {
            if (assigned != rank.size()) throw new IllegalStateException("Incomplete orientation");
            budget.note("acyclic_orientation", "components=" + components + "; materials=" + assigned);
            stage = Stage.DONE;
            return;
        }
        start = cursor = end;
        component = downstream.get(end - 1).component;
        unit = true;
        stage = Stage.SEED;
    }

    private void seed() {
        if (start == 0 || downstream.get(start - 1).component != component) {
            cursor = start;
            stage = Stage.RANK;
            return;
        }
        var node = downstream.get(--start);
        if (node.rule != null) {
            var rule = node.rule;
            unit &= rule.inputs().size() == 1 && rule.executionOutputs().size() == 1 &&
                    rule.configurationInputs().isEmpty() && rule.inputs().values().iterator().next() == 1L &&
                    rule.executionOutputs().values().iterator().next() == 1L &&
                    budget.sameUnit(rule.inputs().keySet().iterator().next(), rule.executionOutputs().keySet().iterator().next());
        } else {
            node.slack = node.stock.subtract(node.need);
            if (external.contains(node.key) || node.slack.signum() > 0 || node.offered) node.level = 0;
        }
    }

    private String stable(Node node) {
        return node.key instanceof String value ? value : Objects.toString(node.name, "");
    }

    private int compare(Node a, Node b) {
        if (a == b) return 0;
        int c = Integer.compare(a.level, b.level);
        if (c == 0) c = Boolean.compare(external.contains(b.key), external.contains(a.key));
        if (c == 0) c = unit ? b.slack.compareTo(a.slack) : Integer.compare(b.slack.signum(), a.slack.signum());
        if (c == 0) c = Boolean.compare(b.stock.signum() > 0, a.stock.signum() > 0);
        if (c == 0) c = stable(a).compareTo(stable(b));
        // For opaque keys the producer ID plus its output position is stable
        // across registration order and input permutations, even on hash collisions.
        if (c == 0) c = Integer.compare(a.outputPosition, b.outputPosition);
        return c != 0 ? c : Integer.compare(a.structural, b.structural);
    }

    private void rank() {
        if (cursor < end) {
            var node = downstream.get(cursor++);
            if (node.rule == null) ready.add(node);
            else if (node.pending == 0) enabled.addLast(node);
        } else if (current != null) {
            if (current.edge == current.next.size()) { current = null; return; }
            var next = current.next.get(current.edge++);
            if (current.rule != null) {
                if (next.component != component) next.offered = true;
                else if (!next.ranked && next.level > current.incomingLevel + 1) {
                    ready.remove(next);
                    next.level = current.incomingLevel + 1;
                    ready.add(next);
                }
            } else {
                // A hyperedge can supply its outputs only after *every* input
                // was reached. A structural fallback rank alone is not supply.
                if (next.component == component) next.incomingLevel = Math.max(next.incomingLevel, current.level);
                if (--next.pending == 0 && next.component == component) enabled.addLast(next);
            }
        } else if (!enabled.isEmpty()) current = enabled.removeFirst();
        else if (!ready.isEmpty()) {
            var node = ready.pollFirst();
            node.ranked = true;
            rank.put(node.key, assigned++);
            // No surplus source: available stock may still provide a partial
            // start. Without any stock leave the remaining order structural.
            if (node.level == UNREACHED && node.stock.signum() > 0) node.level = 0;
            if (node.level != UNREACHED) current = node;
        } else {
            end = start;
            stage = Stage.START;
        }
    }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
