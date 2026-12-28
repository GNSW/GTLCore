// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Minimum simultaneous debits before the first positive receipt of a
 * depleted key. This necessary condition applies only to the funded final
 * stock of one word. A small debit does not certify a restart.
 */
abstract class StartupDebit<K, R> implements AutoCloseable {
    private final PlanningBudget budget;
    private final Map<R, Node> nodes = new IdentityHashMap<>();
    private final ArrayDeque<Node> open = new ArrayDeque<>(), ready = new ArrayDeque<>();
    private final Map<K, BigInteger> charges = new HashMap<>();
    private Node visiting, closing, start, active;
    private Iterator<K> inputs;
    private BigInteger extra;
    private boolean first;
    private K root;
    private long held, scratch, peak;

    // A supplier must have stable identity across all of its coproducts.
    // Unresolved supplies are free. Balance is an upper bound per firing.
    abstract R option(K key, int n);
    abstract boolean single(R source);
    abstract int width(R source);
    abstract Iterator<K> inputs(R source);
    abstract BigInteger balance(R source, K key);
    // Iteration must also include compulsory returned and configuration ports.
    abstract BigInteger launch(R source, K key);
    // Fixed charge paid at least once before any batch can be received.
    abstract BigInteger once(R source, K key);
    abstract boolean returned(K key);
    abstract BigInteger stock(K key);

    private R supplier(K key) {
        R row = option(key, 0);
        return row == null || single(row) || option(key, 1) == null ? row : null;
    }

    // Alternative rows with only one product may be pooled. Each batch
    // gets the largest yield and pays only the debits common to ALL rows.
    // A second possible product makes this relaxation unsafe: one firing
    // might be charged twice. In that case drop the entire obligation.
    private final class Pool {
        final K key;
        final Map<K, BigInteger> net = new LinkedHashMap<>();
        R shortest;
        Iterator<K> testing;
        int n;
        K debit;
        BigInteger lower;

        Pool(K key) { this.key = key; }

        boolean step() {
            R row = option(key, n++);
            if (testing == null) {
                if (row == null) {
                    // Limit probes to the narrowest row for linear work.
                    testing = inputs(shortest);
                    n = 0;
                } else if (!single(row)) {
                    net.clear();
                    return true;
                } else {
                    net.merge(key, balance(row, key), BigInteger::max);
                    if (shortest == null || width(row) < width(shortest)) shortest = row;
                }
            } else if (debit == null) {
                if (!testing.hasNext()) return true;
                debit = testing.next();
                lower = null;
                n = 0;
            } else if (row == null) {
                keep(160);
                net.put(debit, lower);
                debit = null;
            } else {
                var delta = balance(row, debit);
                if (delta.signum() >= 0) debit = null;
                else if (lower == null || lower.compareTo(delta) < 0) lower = delta;
            }
            return false;
        }
    }

    private final class Node {
        final R recipe;
        final int rank = nodes.size();
        int low = rank;
        Node component, parent;
        Iterator<K> ports;
        int depth;
        BigInteger sent, required;

        Pool pool;

        BigInteger delta(K key) {
            return pool == null ? balance(recipe, key) : pool.net.get(key);
        }

        BigInteger debit(K key) {
            return pool == null ? launch(recipe, key) : delta(key).negate();
        }

        Iterator<K> keys() {
            return pool == null ? inputs(recipe) : pool.net.keySet().iterator();
        }

        Node(R recipe, Node parent, K key) {
            this.recipe = recipe;
            this.parent = parent;
            if (option(key, 1) == null) ports = inputs(recipe);
            else {
                keep(432);
                pool = new Pool(key);
            }
            nodes.put(recipe, this);
            open.push(this);
        }
    }

    StartupDebit(PlanningBudget budget) {
        this.budget = budget;
        keep(896);
    }

    // Only suppliers in the root's strongly connected component can
    // charge it. Visit each row once, lazily, even with many spent keys.
    private void discover() {
        if (closing != null) {
            var node = open.pop();
            node.component = closing;
            if (node == closing) closing = null;
        } else if (visiting.ports == null) {
            if (visiting.pool.step()) visiting.ports = visiting.keys();
        } else if (visiting.ports.hasNext()) {
            K key = visiting.ports.next();
            R recipe = supplier(key);
            // This row may later be the first receipt of another root.
            // A returned port still has to be funded before that firing.
            if (recipe == null || visiting.debit(key).signum() <= 0) return;
            var child = nodes.get(recipe);
            if (child == null) {
                keep(384);
                visiting = new Node(recipe, visiting, key);
            } else if (child.component == null) visiting.low = Math.min(visiting.low, child.rank);
        } else {
            Node child = visiting;
            visiting = child.parent;
            child.parent = null;
            child.ports = null;
            if (child.low == child.rank) closing = child;
            if (visiting != null) visiting.low = Math.min(visiting.low, child.low);
        }
    }

    private final Deque<Node> touched = new ArrayDeque<>();

    final void begin(K key, R source) {
        root = key;
        start = nodes.get(source);
        if (start == null) {
            keep(384);
            start = visiting = new Node(source, null, key);
        }
        scratch = 0;
        passive = false;
        byproducts = null;
        priced = false;
        charges.clear();
        request(start, BigInteger.ONE, 1);
    }

    private void request(Node node, BigInteger count, int depth) {
        // The same firing covers all of its coproduct requirements.
        // Sum consumption of each key, take the maximum of lot counts.
        if (node.required == null) {
            touched.add(node);
            node.sent = node.required = BigInteger.ZERO;
        } else {
            if (count.compareTo(node.required) <= 0) return;
            // A walk longer than the number of distinct rows revisits a
            // cycle. Dropping this increment only weakens the lower bound.
            if (depth > touched.size()) return;
        }
        if (node.required.equals(node.sent)) {
            node.depth = depth;
            ready.addLast(node);
        }
        node.required = count;
    }

    final BigInteger required() {
        return charges.getOrDefault(root, BigInteger.ZERO);
    }

    final boolean step() {
        if (visiting != null || closing != null) {
            discover();
            return false;
        }
        if (active == null) {
            if (ready.isEmpty()) {
                if (touched.isEmpty()) return finish();
                var done = touched.removeLast();
                done.sent = done.required = null;
                return false;
            }
            active = ready.removeFirst();
            inputs = active.keys();
            first = active.sent.signum() == 0;
            extra = active.required.subtract(active.sent);
            active.sent = active.required;
        }
        if (!inputs.hasNext()) {
            active = null;
            return false;
        }
        K key = inputs.next();
        boolean opening = root.equals(key);
        Node next = opening ? null : nodes.get(supplier(key));
        if (!opening && (next == null || next == start || next.component != start.component)) return false;
        // Only the first receipt has not credited its returns yet.
        // Earlier suppliers may batch, share outputs and reuse catalysts.
        var debit = active == start ? active.debit(key) : active.delta(key).negate();
        // A fixed fee can be amortized over all upstream runs, but at
        // least one push must pay it. With a positive per-run balance,
        // overproduction could cover the fee. Pooled sources might also
        // avoid it, so only charge a forced row with nonpositive balance.
        if (debit.signum() < 0) return false;
        var fee = first && active != start && active.pool == null ? once(active.recipe, key) : BigInteger.ZERO;
        if (debit.signum() == 0 && fee.signum() == 0) return false;
        budget.operation(PlanningBudget.Operation.INTEGER, extra.bitLength() + debit.bitLength() + fee.bitLength());
        var charge = extra.multiply(debit).add(fee);
        if (!charges.containsKey(key)) temporary(224);
        var total = charges.merge(key, charge, BigInteger::add);
        temporary(192L + (total.bitLength() >>> 1));
        // The first receipt cannot pay its own upstream inputs.
        if (opening) return false;

        var shortfall = total.subtract(stock(key));
        if (shortfall.signum() <= 0) return false;
        var gain = next.delta(key);
        if (gain.signum() > 0) request(next, CheckedAmounts.ceilDiv(shortfall, gain), active.depth + 1);
        return false;
    }

    private boolean finish() {
        if (!priced) {
            priced = true;
            if (required().compareTo(stock(root)) <= 0 || !claim(root, start)) return true;
            temporary(384);
            quote = new HashMap<>();
            quote.put(root, ExactRational.ONE);
            scan = new Price(root, start, null, null);
        }
        try {
            if (!price()) return false;
        } catch (ExactRational.PrecisionLimit unsupported) {
            // A partial valuation cannot exempt an opening.
        }
        quote = null;
        byproducts = null;
        scan = null;
        return true;
    }

    // A first lot can be unaffordable even in a purely passive conversion.
    // Value the root at one. Assign each predecessor a unit value using
    // compulsory debits divided by its maximum yield. Unknown and unfinished
    // values are zero. Charge each row for at most one priced product.
    //
    // With byproducts, require strict slack on the root. Other positive
    // values may then be decreased by arbitrarily small amounts in DFS
    // completion order so each row pays strictly more than its product.
    // Back edges were free. No priced circulation can then emit a byproduct.
    // A neutral return using a priced key could defeat this argument.
    private boolean claim(K key, Node node) {
        if (node == null || node.component != start.component || returned(key)) return false;
        if (node.pool != null) return key.equals(node.pool.key) && !node.pool.net.isEmpty();
        if (single(node.recipe)) return true;
        if (byproducts == null) {
            temporary(384);
            byproducts = new HashSet<>();
        }
        if (!byproducts.add(node)) return false;
        temporary(96);
        return true;
    }

    private final class Price {
        final K product;
        final Node row;
        final Iterator<K> ports;
        final Price parent;
        final BigInteger quantity;
        ExactRational spent = ExactRational.ZERO;

        Price(K key, Node row, Price parent, BigInteger quantity) {
            temporary(1408);
            this.product = key;
            this.row = row;
            this.parent = parent;
            this.quantity = quantity;
            this.ports = row.keys();
        }

        void pay(ExactRational unit, BigInteger count) {
            spent = spent.add(unit.multiply(ExactRational.of(count)));
        }
    }

    private boolean priced, passive;
    private Set<Node> byproducts;
    private Price scan;
    private Map<K, ExactRational> quote;

    final boolean dissipative() { return passive; }

    private boolean price() {
        if (scan.ports.hasNext()) {
            K key = scan.ports.next();
            var count = scan.row.delta(key).negate();
            if (count.signum() <= 0) return false;
            var unit = quote.get(key);
            if (unit != null) scan.pay(unit, count);
            else {
                var next = nodes.get(supplier(key));
                if (claim(key, next)) {
                    quote.put(key, ExactRational.ZERO);
                    scan = new Price(key, next, scan, count);
                }
            }
            return false;
        }
        var value = scan.spent.divide(ExactRational.of(scan.row.delta(scan.product)));
        if (scan.parent == null) {
            int margin = value.compareTo(ExactRational.ONE);
            passive = margin > 0 || margin == 0 && byproducts == null;
            return true;
        }
        quote.put(scan.product, value);
        scan.parent.pay(value, scan.quantity);
        scan = scan.parent;
        return false;
    }

    private void temporary(long bytes) {
        scratch += bytes;
        if (scratch > peak) {
            keep(scratch - peak);
            peak = scratch;
        }
    }

    private void keep(long bytes) {
        budget.reserve(bytes);
        held += bytes;
    }

    @Override public void close() {
        budget.release(held);
        held = 0;
    }
}
