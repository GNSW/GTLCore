// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.LongConsumer;
import java.util.function.LongPredicate;

import static java.math.BigInteger.*;

/**
 * Necessary integer conditions over a complete finite capture. For f
 * firings, a choice slot contributes sum(x) = f (whole stacks) or
 * sum(x) = multiplier * f (mixed). Each x occurs in the slot equation,
 * its material balance and any return. Correlations across slots are
 * relaxed. Every executable word maps to these rows, never conversely.
 *
 * No search state or ordering of instantiated recipes is an axiom. A
 * replay reconstructs the rows from the anchored pattern list and repeats
 * the integer implications. Only a contradiction can discharge a claim.
 */
final class CapturedCountProjection<K> {
    private record Row<K>(Map<Integer, BigInteger> terms, BigInteger upper, K key) {}

    private final CapturedBounds.Order<K> order;
    private final LongConsumer meter;
    private final List<Row<K>> rows = new ArrayList<>();
    private final Map<K, Map<Integer, BigInteger>> materials = new LinkedHashMap<>();
    private final Map<Integer, BigInteger> gross = new LinkedHashMap<>();
    // Equal choice sets have the same per-decision material vector.
    // Sum their slot equations, with the multiplier on the count side
    // for mixed slots and on the material side for indivisible stacks.
    // A physical assignment always maps to its pooled counts. Never
    // infer a binding or feasibility from the reverse direction.
    private record Choices<K>(long unit, Set<CapturedRecipe.Candidate<K>> candidates) {}
    private record Equation(Map<Integer, BigInteger> sum, Map<Integer, BigInteger> opposite) {
        void require(int count, BigInteger weight) {
            sum.merge(count, weight.negate(), BigInteger::add);
            opposite.merge(count, weight, BigInteger::add);
        }
    }
    private final Map<Choices<K>, Equation> pools;
    private final LongPredicate reserve;
    private int scratch;
    private boolean pooled;
    private int columns;
    private int[] first, following, owner;
    private int[] orderByRank, rankByRow;
    private boolean attemptedOrder;
    private long reorderCost;

    CapturedCountProjection(CapturedBounds.Order<K> order, LongConsumer meter) {
        this(order, meter, bytes -> true, true);
    }

    CapturedCountProjection(CapturedBounds.Order<K> order, LongConsumer meter, LongPredicate reserve, boolean group) {
        this.order = order;
        this.meter = meter;
        this.reserve = reserve;
        pools = group ? new HashMap<>() : null;
    }

    boolean pooled() { return pooled; }

    private void debit(K key, int index, BigInteger amount) {
        if (!order.external().contains(key))
            materials.computeIfAbsent(key, ignored -> new LinkedHashMap<>()).merge(index, amount, BigInteger::add);
    }

    private void credit(K key, int index, BigInteger amount) {
        debit(key, index, amount.negate());
        if (order.force() && order.target().equals(key)) gross.merge(index, amount.negate(), BigInteger::add);
    }

    private void use(CapturedRecipe.Candidate<K> c, int index, BigInteger copies) {
        var key = c.stack().what();
        // A configuration charge may cover a whole push. Omitting that
        // debit is safe. A reusable setting is not physical gross output.
        if (!c.configuration()) debit(key, index, copies.multiply(valueOf(c.stack().amount())));
        if (c.remaining() != null) credit(c.remaining(), index, copies);
    }

    boolean add(CapturedBounds.Rule<K> rule) {
        meter.accept(1L + rule.inputs().size() + rule.outputs().size());
        for (var slot : rule.inputs()) if (slot.candidates().isEmpty()) return true;
        // Account for the actual sparse rows and their endpoint index.
        // A repeated slot pays for its count incidence, not all columns again.
        if (!reserve.test(768L + 512L * rule.inputs().size() + 448L * rule.outputs().size())) return false;
        int count = columns++;
        for (var product : rule.outputs()) credit(product.what(), count, valueOf(product.amount()));
        for (var slot : rule.inputs()) {
            var copies = valueOf(slot.multiplier());
            meter.accept(slot.candidates().size());
            if (slot.candidates().size() == 1) {
                use(slot.candidates().get(0), count, copies);
                continue;
            }
            boolean split = rule.mixed(slot);
            var weight = split ? copies : ONE;
            var unit = split ? ONE : copies;
            int width = slot.candidates().size();
            Choices<K> key = null;
            if (pools != null) {
                if (width > scratch) {
                    if (!reserve.test(128L * (width - scratch))) return false;
                    scratch = width;
                }
                key = new Choices<>(unit.longValueExact(), new HashSet<>(slot.candidates()));
                var prior = pools.get(key);
                if (prior != null) {
                    prior.require(count, weight);
                    pooled = true;
                    continue;
                }
            }
            if (!reserve.test(768L + 1280L * width)) return false;
            var sum = new LinkedHashMap<Integer, BigInteger>();
            var opposite = new LinkedHashMap<Integer, BigInteger>();
            var equation = new Equation(sum, opposite);
            equation.require(count, weight);
            if (pools != null) pools.put(key, equation);
            for (var c : slot.candidates()) {
                use(c, columns, unit);
                sum.put(columns, ONE);
                opposite.put(columns++, ONE.negate());
            }
            rows.add(new Row<>(sum, ZERO, null));
            rows.add(new Row<>(opposite, ZERO, null));
        }
        return true;
    }

    void seal() {
        meter.accept(1L);
        if (pools != null) pools.clear();
        if (order.force()) rows.add(new Row<>(gross, valueOf(-order.amount()), null));
        materials.putIfAbsent(order.target(), Map.of());
        // Row IDs follow the immutable pattern/slot order, never the
        // iteration order of a request map. A terminal key with no physical
        // incidence is checked by closure; omitting its constant row here
        // can only weaken this necessary condition.
        meter.accept(materials.size());
        for (var entry : materials.entrySet()) {
            var key = entry.getKey();
            if (!order.external().contains(key))
                rows.add(new Row<>(entry.getValue(), order.demand(key).negate(), key));
        }
        materials.clear();
    }

    // Only a change to a row's minimum can yield a new implication.
    // A lower bound feeds positive terms, an upper bound negative terms.
    // The replay checker does not build or trust this index.
    void index() {
        int links = 1;
        for (var row : rows) links = Math.addExact(links, row.terms.size());
        meter.accept((long) rows.size() + links);
        reorderCost = 4L * (rows.size() + (long) columns) + 3L * links;
        first = new int[2 * columns];
        following = new int[links];
        owner = new int[links];
        int edge = 0;
        for (int i = 0; i < rows.size(); i++) {
            for (var t : rows.get(i).terms.entrySet()) {
                if (t.getValue().signum() == 0) continue;
                int endpoint = 2 * t.getKey() + (t.getValue().signum() > 0 ? 0 : 1);
                owner[++edge] = i;
                following[edge] = first[endpoint];
                first[endpoint] = edge;
            }
        }
    }

    // A negative term can raise its column's lower bound, which changes
    // the minimum of every row containing a positive term in that column.
    // Traverse this bipartite relation without expanding all source pairs.
    // Reverse postorder gives a topological order on acyclic dependencies.
    // Rank affects scheduling only. Proof steps keep the original row IDs.
    private void prepareOrder() {
        attemptedOrder = true;
        int n = rows.size();
        if (columns > Integer.MAX_VALUE - n) return;
        int bound = n + columns;
        // Include both order maps, DFS scratch and a worklist for upper-only wakeups.
        if (!reserve.test(512L + 24L * bound + 8L * following.length)) return;
        meter.accept(reorderCost);
        int[] head = new int[bound];
        int[] link = new int[following.length];
        int[] node = new int[following.length];
        boolean[] seen = new boolean[bound];
        int[] stack = new int[bound];
        for (int c = 0; c < columns; c++) {
            for (int part = 0; part < 2; part++) {
                for (int a = first[2 * c + part]; a != 0; a = following[a]) {
                    int from = part == 0 ? n + c : owner[a];
                    node[a] = part == 0 ? owner[a] : n + c;
                    link[a] = head[from];
                    head[from] = a;
                }
            }
        }
        int[] positions = new int[n], ids = new int[n];
        int rank = n;
        for (int start = 0; start < n; start++) {
            if (seen[start]) continue;
            int top = 0;
            stack[0] = start;
            seen[start] = true;
            while (top >= 0) {
                int x = stack[top], a = head[x];
                if (a == 0) {
                    if (x < n) {
                        positions[x] = --rank;
                        ids[rank] = x;
                    }
                    top--;
                    continue;
                }
                head[x] = link[a];
                int to = node[a];
                if (!seen[to]) {
                    stack[++top] = to;
                    seen[to] = true;
                }
            }
        }
        rankByRow = positions;
        orderByRank = ids;
    }

    /** Reuse the incidence matrix but never a bound from a different stock question. */
    final class Check {
        private final Map<K, BigInteger> bill;
        private final K less, only;
        private final CountProof.Box box;
        private int at;
        private long rounds, visits;
        private BitSet dirty, deferred;
        boolean blocked;
        boolean tightening;
        int rowIndex;

        Check(Map<K, BigInteger> bill, K less, K only) {
            this.bill = bill;
            this.less = less;
            this.only = only;
            meter.accept(1L + columns);
            box = new CountProof.Box(columns, meter);
            if (first != null) {
                dirty = new BitSet(rows.size());
                dirty.set(0, rows.size());
                if (less != null && orderByRank != null) deferred = new BitSet(rows.size());
                box.updates = this::wake;
            }
        }

        private void wake(int column, boolean lower) {
            int edge = first[column * 2 + (lower ? 0 : 1)];
            while (edge != 0) {
                meter.accept(1);
                int id = owner[edge];
                if (deferred == null) dirty.set(id);
                else (lower ? dirty : deferred).set(rankByRow[id]);
                edge = following[edge];
            }
        }

        boolean step() {
            tightening = false;
            rowIndex = dirty.nextSetBit(at);
            if (rowIndex < 0) {
                // Each column has two endpoints. Stop after a simple path
                // through the endpoint graph. Further cyclic increments
                // could continue forever. Stopping proves nothing.
                if (++rounds >= 2L * columns) return true;
                // Spend nothing on stock or support checks. Only pay for
                // reordering during the first half of a quantity check, once
                // excess scans alone could cover preprocessing.
                if (!attemptedOrder && less != null && rounds < columns && visits >= reorderCost && !dirty.isEmpty()) {
                    prepareOrder();
                    if (orderByRank != null) {
                        BitSet pending = new BitSet(rows.size());
                        for (int i = dirty.nextSetBit(0); i >= 0; i = dirty.nextSetBit(i + 1))
                            pending.set(rankByRow[i]);
                        dirty.clear();
                        deferred = dirty;
                        dirty = pending;
                        visits = 0;
                    }
                }
                // Promote upper-only notifications at a sweep boundary.
                // Even an endless feedback loop must service both directions.
                if (deferred != null && !deferred.isEmpty() &&
                        (dirty.isEmpty() || visits >= reorderCost || rounds >= columns)) {
                    meter.accept(1L + rows.size() / Long.SIZE);
                    dirty.or(deferred);
                    deferred.clear();
                    visits = 0;
                }
                if ((rowIndex = dirty.nextSetBit(0)) < 0) return true;
            }
            dirty.clear(rowIndex);
            if (deferred != null) deferred.clear(rowIndex);
            at = rowIndex + 1;
            if (deferred != null) rowIndex = orderByRank[rowIndex];
            int degree = rows.get(rowIndex).terms.size();
            if (deferred != null) visits += 1L + 2L * degree;
            // The first visit and a binary transfer are unavoidable.
            // Count only extra incidences on subsequent passes.
            else if (rounds > 0 && degree > 2) visits += degree - 2;
            blocked = apply(rowIndex);
            return blocked;
        }

        // Replay only the supplied implications. No search-order decisions
        // or number of solver passes are trusted or repeated.
        boolean verifies(List<Integer> derivation) {
            if (derivation.isEmpty()) return false;
            for (int i = 0; i < derivation.size(); i++) {
                int id = derivation.get(i);
                if (id < 0 || id >= rows.size()) return false;
                tightening = false;
                if (apply(id)) return i == derivation.size() - 1;
                if (!tightening) return false;
            }
            return false;
        }

        private boolean apply(int id) {
            var row = rows.get(id);
            var rhs = row.upper;
            var key = row.key;
            if (key != null) {
                if (only != null && !key.equals(only) && !key.equals(order.target())) {
                    meter.accept(1);
                    return false;
                }
                rhs = rhs.add(bill.getOrDefault(key, ZERO));
                if (key.equals(less)) rhs = rhs.subtract(ONE);
            }
            if (box.rejects(row.terms, rhs)) return true;
            tightening = box.changed;
            return false;
        }
    }
}
