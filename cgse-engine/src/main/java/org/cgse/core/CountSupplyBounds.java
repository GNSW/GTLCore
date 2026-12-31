// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.ZERO;

/**
 * Mandatory integer demand along single-source arcs of a sparse relaxation.
 * Columns identical in ALL rows (including production conditions) are represented
 * by the sum of their counts. Thus several interchangeable recipes may still
 * give a single supply arc. No binding choice or execution order is inferred.
 *
 * For a row with one producer j, a[j] < 0, raise its count floor to
 * ceil((sum(a[i] L[i], a[i] > 0) - b) / -a[j]). A positive residual on a row
 * without a producer is a conflict. Every intermediate floor follows from
 * an exact inequality, even if a feedback component never reaches a fixpoint.
 */
final class CountSupplyBounds implements AutoCloseable {
    private record Prefix(int previous, BigInteger term) {}
    private record Edge(int row, BigInteger term, Edge next, Edge nextOutput) {}
    private enum Phase { PREFIX, GROUP, ORDER, PROPAGATE, ROUTE, PRICE, DONE }

    private final List<ExactLinearProgram.Constraint> rows;
    private final PlanningBudget budget;
    private final BitSet represented = new BitSet(), aliases = new BitSet();
    private final BitSet queued = new BitSet(), pairs = new BitSet(), alternatives = new BitSet();
    private PairClosure closure;
    private Routing routing;
    private boolean routed;
    private long scratchBytes, incidenceBytes;
    private BigInteger[] pairShortage;
    private CountSupplyEnvelope exchange;
    private Tariffs tariffs;
    private final BitSet raw = new BitSet();
    private final Deque<Integer> queue = new ArrayDeque<>();
    private Map<Prefix, Integer> classes;
    private BigInteger firstTerm;
    private int firstPrefix, firstId;
    private Iterator<Map.Entry<Integer, BigInteger>> terms;
    private int[] identity, producer;
    private Edge[] columns, outputsOf;
    private BigInteger[] yield, demand, lower;
    private BigInteger increment;
    private Edge edge;
    private int row, nextClass, variable = -1;
    private Phase phase = Phase.PREFIX;
    private long memory;
    private boolean indexed, blocked, production, mayRequireConfiguration;
    private int outputs, stocked, choices;
    private BigInteger minimumUse;
    // Input/row IDs use one-based indices so zero means no recorded cause.
    private int advancing, serial, activeColumns;
    private int[] lastInput, origin, changed;
    private int start, current = -1, later;
    private BigInteger proposed;
    private CountSupplyPath.Link route;
    private DemandOrder order;
    private boolean multipleSources, repeating, circulating;

    CountSupplyBounds(int variables, List<ExactLinearProgram.Constraint> rows, PlanningBudget budget) {
        this.rows = rows;
        this.budget = budget;
        long bytes = 1024L + 368L * variables + 328L * rows.size();
        if (!reserve(bytes)) { phase = Phase.DONE; return; }
        identity = new int[variables];
        columns = new Edge[variables];
        outputsOf = new Edge[variables];
        lower = new BigInteger[variables];
        demand = new BigInteger[rows.size()];
        lastInput = new int[rows.size()];
        origin = new int[variables];
        changed = new int[variables];
        producer = new int[rows.size()];
        yield = new BigInteger[rows.size()];
    }

    private RecipeCountModel<?> physical;
    // One-based sole consumer, 0 absent, -1 shared. A standalone integer
    // model has no notion of intermediate inventory or physical receipts.
    private int[] drain;

    CountSupplyBounds(RecipeCountModel<?> model, PlanningBudget budget) {
        this(model.recipes.size(), model.constraints, budget);
        if (phase != Phase.DONE && reserve(64L + 4L * model.rowKeys.size())) {
            physical = model;
            drain = new int[model.rowKeys.size()];
        }
    }

    private boolean dedicated(int row, int recipe) {
        return drain != null && row < drain.length && drain[row] == recipe + 1 &&
                !physical.goals.containsKey(physical.rowKeys.get(row));
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }

    boolean step() {
        if (phase == Phase.DONE) return true;
        try {
            for (int i = 0; i < 64; i++) {
                if (i > 0 && budget.yieldRequested()) return false;
                budget.check();
                switch (phase) {
                    case PREFIX -> classify();
                    case GROUP -> supply();
                    case ORDER -> order.step();
                    case PROPAGATE -> propagate();
                    case ROUTE -> routing.step();
                    case PRICE -> tariffs.step();
                    default -> throw new IllegalStateException();
                }
                if (phase == Phase.DONE) return true;
            }
            return false;
        } finally {
            // The relaxed saving bound can already exclude current stock.
            // Integer correction can strengthen it or recover a bill later.
            // Publish only the monotone deficit, never an unfinished exchange.
            if (tariffs != null) blocked |= tariffs.envelope.blocked();
            if (phase == Phase.DONE && scratchBytes != 0 && !hasMix()) {
                // Of the pair workspace only terminal shortages remain live.
                // Their lease belongs to the parent along with the floors.
                order = null;
                closure = null;
                routing = null;
                tariffs = null;
                terms = null;
                budget.release(scratchBytes);
                memory -= scratchBytes;
                scratchBytes = 0;
            }
        }
    }

    private void classify() {
        if (row == rows.size()) { phase = Phase.GROUP; return; }
        if (terms == null) {
            var source = rows.get(row);
            long bytes = 168L * source.terms().size();
            if (!reserve(bytes)) { finish(); return; }
            incidenceBytes += bytes;
            terms = source.terms().entrySet().iterator();
            demand[row] = source.upper().negate();
            if (!account(ZERO, demand[row])) { finish(); return; }
            if (demand[row].signum() > 0) enqueue(row);
            producer[row] = -1;
            firstTerm = null;
            production = false;
            minimumUse = null;
        }
        if (terms.hasNext()) {
            var term = terms.next();
            if (term.getValue().signum() != 0) record(term);
            if (terms.hasNext()) return;
        }
        if (production) {
            outputs++;
            if (minimumUse != null && rows.get(row).upper().compareTo(minimumUse) > 0) stocked++;
        } else raw.set(row);
        terms = null;
        classes = null;
        row++;
    }

    private void record(Map.Entry<Integer, BigInteger> e) {
        if (e.getValue().signum() < 0) production = true;
        else if (minimumUse == null || minimumUse.compareTo(e.getValue()) > 0) minimumUse = e.getValue();
        // A fresh class id also identifies this row. Absent terms keep the
        // previous prefix, so a zero port cannot alias a nonzero one.
        int v = e.getKey();
        if (e.getValue().signum() > 0 && drain != null && row < drain.length)
            drain[row] = drain[row] == 0 ? v + 1 : -1;
        identity[v] = extend(identity[v], e.getValue());
        columns[v] = new Edge(row, e.getValue(), columns[v], outputsOf[v]);
        if (e.getValue().signum() < 0) outputsOf[v] = columns[v];
    }

    // The first distinct prefix in a row needs no map. All other
    // prefixes still use full equality, never a hash as proof of identity.
    private int extend(int prefix, BigInteger term) {
        if (firstTerm == null) {
            firstTerm = term;
            firstPrefix = prefix;
            firstId = ++nextClass;
            return firstId;
        }
        if (firstPrefix == prefix && firstTerm.equals(term)) return firstId;
        if (classes == null) classes = new HashMap<>(4);
        return classes.computeIfAbsent(new Prefix(prefix, term), unused -> ++nextClass);
    }

    // Two distinct raw-only sources cannot constrain one another
    // through a feedback path. Leave that choice to the shared flow.
    private int simpleSource(int v) {
        var source = columns[v];
        if (source.next() == null) return -2;
        if (source.next().next() != null) return -1;
        if (source.term().signum() < 0) source = source.next();
        if (source.term().signum() < 0) return -2;
        return raw.get(source.row()) ? source.row() : -1;
    }

    private boolean competing(int a, int b) {
        int x = simpleSource(a);
        if (x == -1) return true;
        int y = simpleSource(b);
        return y == -1 || x == y && x != -2;
    }

    private void supply() {
        if (edge == null) {
            if (++variable == columns.length) {
                indexed = true;
                phase = Phase.PROPAGATE;
                return;
            }
            int group = identity[variable];
            if (represented.get(group)) {
                aliases.set(group);
                return;
            }
            represented.set(group);
            lower[variable] = ZERO;
            edge = outputsOf[variable];
        }
        if (edge != null) {
            int r = edge.row();
            multipleSources |= producer[r] >= 0;
            if (producer[r] >= 0 && demand[r].signum() > 0) choices++;
            if (producer[r] >= 0) alternatives.set(r);
            pairs.set(r, producer[r] >= 0 && (competing(producer[r], variable) ||
                    !yield[r].equals(edge.term().negate())));
            producer[r] = producer[r] == -1 ? variable : -2;
            yield[r] = edge.term().negate();
            edge = edge.nextOutput();
        }
    }

    private void enqueue(int r) {
        if (queued.get(r)) return;
        queued.set(r);
        if (order == null) queue.addLast(r);
        else order.add(r);
    }

    private void propagate() {
        if (current >= 0) {
            trace();
            return;
        }
        if (edge != null) {
            int r = edge.row();
            boolean mixed = producer[r] == -2;
            if (mixed || edge.term().signum() > 0) {
                var old = demand[r];
                var next = CountBounds.addProduct(old, edge.term(), increment);
                if (!account(old, next)) { finish(); return; }
                demand[r] = next;
                if (mixed) {
                    if (old.signum() <= 0 && next.signum() > 0) choices++;
                    if (old.signum() > 0 && next.signum() <= 0) choices--;
                } else {
                    lastInput[r] = advancing + 1;
                    if (next.signum() > 0) enqueue(r);
                }
            }
            edge = edge.next();
            return;
        }
        // A second visit to a mandatory supplier can replay its entire
        // input chain. Coalesce demands even if unrelated rows still have
        // alternatives. Those rows remain choices in the projection.
        if (order == null && repeating && !queue.isEmpty()) {
            long bytes = 1024L + 192L * rows.size() + 8L * columns.length;
            if (!reserveScratch(bytes)) { finish(); return; }
            phase = Phase.ORDER;
            order = new DemandOrder();
            return;
        }
        int r = order != null ? order.pop() : queue.isEmpty() ? -1 : queue.removeFirst();
        if (r < 0) {
            if (phase == Phase.DONE) return;
            if (closure == null) {
                if (pairs.isEmpty()) { route(); return; }
                long bytes = 4096L + 720L * columns.length;
                if (!reserve(bytes + 112L * rows.size())) { finish(); return; }
                scratchBytes += bytes;
                pairShortage = new BigInteger[rows.size()];
                closure = new PairClosure();
            }
            closure.step();
            return;
        }
        queued.clear(r);
        int v = producer[r];
        // Continue through independent branches. Their floors can certify
        // the rest of the bill or identify dispensable purchases.
        if (v == -1) { blocked = true; return; }
        if (v == -2) return;
        var next = CheckedAmounts.ceilDiv(demand[r], yield[r]);
        if (next.compareTo(lower[v]) <= 0) return;
        int prev = lastInput[r] - 1;
        repeating |= changed[v] != 0;
        origin[v] = r + 1;
        // A backward dependency in this order is enough to try closing
        // a cycle. Walking every updated path is quadratic even on a chain.
        if (order != null && changed[v] != 0 && prev >= 0 && changed[prev] > changed[v] &&
                origin[prev] != 0 && order.rank[origin[prev] - 1] > order.rank[r]) {
            start = current = v;
            proposed = next;
            later = serial + 1;
        } else raise(v, next);
    }

    private void raise(int v, BigInteger next) {
        if (next.compareTo(lower[v]) <= 0) return;
        if (!account(lower[v], next)) { finish(); return; }
        increment = next.subtract(lower[v]);
        if (lower[v].signum() == 0) {
            activeColumns++;
            if (!aliases.get(identity[v]) && (physical == null ||
                    !physical.recipes.get(v).configurationInputs().isEmpty())) mayRequireConfiguration = true;
        }
        advancing = v;
        changed[v] = ++serial;
        lower[v] = next;
        edge = columns[v];
    }

    // In a fanout behind a feedback loop, FIFO can visit a whole
    // production chain for every small increase in the same few counts.
    // Visit consumers before their inputs, so most increases coalesce.
    // Cycles affect only the order, not the monotone update or its proof.
    private final class DemandOrder {
        private final BitSet ready = new BitSet(rows.size() + 1), seen = new BitSet(columns.length);
        private final int[] rank = new int[rows.size()], byRank = new int[rows.size() + 1];
        private final Deque<Visit> stack = new ArrayDeque<>();
        private int next, settled, first, support = -1;
        private boolean accelerated;

        private final class Visit {
            final int row;
            final Iterator<Map.Entry<Integer, BigInteger>> consumers;
            Edge ports;

            Visit(int row) {
                this.row = row;
                rank[row] = -1;
                consumers = rows.get(row).terms().entrySet().iterator();
            }
        }

        void step() {
            var current = stack.peekLast();
            if (current == null) {
                if (next < rows.size()) {
                    if (rank[next] == 0) stack.addLast(new Visit(next));
                    next++;
                } else if (!queue.isEmpty()) add(queue.removeFirst());
                else phase = Phase.PROPAGATE;
            } else if (current.ports != null) {
                Edge out = current.ports;
                current.ports = out.nextOutput();
                if (producer[out.row()] >= 0 && rank[out.row()] == 0)
                    stack.addLast(new Visit(out.row()));
            } else if (current.consumers.hasNext()) {
                var e = current.consumers.next();
                int v = e.getKey();
                if (e.getValue().signum() > 0 && lower[v] != null && !seen.get(v)) {
                    seen.set(v);
                    current.ports = outputsOf[v];
                }
            } else {
                stack.removeLast();
                rank[current.row] = ++settled;
                byRank[settled] = current.row;
            }
        }

        void add(int r) { ready.set(rank[r]); }

        int pop() {
            int i = ready.nextSetBit(first);
            if (i < 0) {
                i = ready.nextSetBit(0);
                if (i < 0) {
                    // A later pair projection can open a different part of
                    // the graph. It gets a fresh sweep over its new debts.
                    first = 0;
                    support = -1;
                    accelerated = circulating = false;
                    return -1;
                }
                // A back edge waits for the next sweep so feedback cannot
                // starve a raw row. Give a stalled support to the independent
                // projection. A repeated stall retires only this relaxation.
                boolean stalled = support == activeColumns && !accelerated;
                if (circulating && stalled) { finish(); return -1; }
                circulating = stalled;
                support = activeColumns;
                accelerated = false;
            }
            ready.clear(i);
            first = i + 1;
            return byRank[i];
        }
    }

    /**
     * First follow strictly decreasing update stamps between two raises
     * of the same column. Then compose the actual row inequalities, one
     * per visit. The queue is paused, so every non-pivot term still has
     * its full lower-bound contribution in demand. For the only producer
     * v of r and a consumer u we have
     * yield[r] x[v] >= cost x[u] + demand[r] - cost lower[u].
     * A closed path with positive net yield gives a new integer floor.
     * A nonpositive margin can instead contradict an established floor.
     * An open or too costly path keeps the ordinary raise.
     */
    private void trace() {
        int r = origin[current] - 1;
        int prev = r < 0 ? -1 : lastInput[r] - 1;
        if (prev < 0 || prev != start && (changed[prev] <= changed[start] || changed[prev] >= later)) {
            endTrace();
            return;
        }
        if (route == null) {
            later = changed[prev];
            current = prev;
            if (current == start) {
                route = new CountSupplyPath.Link(BigInteger.ONE, BigInteger.ONE, ZERO);
                later = serial + 1;
            }
            return;
        }
        BigInteger cost = rows.get(r).terms().get(prev);
        var credit = lower[prev].multiply(cost).subtract(demand[r]);
        route = new CountSupplyPath.Link(cost, yield[r], credit).then(route.rate(), route.denominator(), route.paid());
        int bits = Math.max(route.rate().bitLength(), Math.max(route.denominator().bitLength(), route.paid().bitLength()));
        if (bits > 256) budget.charge((bits - 1L) >>> 6);
        // Same arithmetic envelope as signed projection in CountLowerCycle.
        if (bits > 2048) {
            endTrace();
            return;
        }
        later = changed[prev];
        current = prev;
        if (prev != start) return;
        var margin = route.denominator().subtract(route.rate());
        if (margin.signum() > 0) {
            if (route.paid().signum() < 0) {
                var lift = CheckedAmounts.ceilDiv(route.paid().negate(), margin);
                if (lift.compareTo(proposed) > 0) {
                    order.accelerated = true;
                    proposed = lift;
                }
            }
        } else if (margin.multiply(lower[start]).add(route.paid()).signum() < 0) {
            // margin * x + paid >= 0 is necessary for the closed path.
            // With a nonpositive margin its left side can only decrease
            // above the already proved floor, so no further raise can work.
            blocked = true;
            finish();
            return;
        }
        endTrace();
    }

    private void endTrace() {
        current = -1;
        route = null;
        raise(start, proposed);
        proposed = null;
    }

    /**
     * At a fixed point let z be the nonnegative increments above the
     * grouped floors. For a two-source row with residual D > 0, the only
     * gains are g*z[a] and h*z[b]. Trace one supply route for a at a time.
     *
     * Each reached v satisfies d*z[v] >= m*z[a] - paid. If v consumes
     * c on a row with slack s and sole producer w of yield y, then
     * y*z[w] >= c*z[v] - s. Substitute to get
     * d*y*z[w] >= c*m*z[a] - (c*paid + d*s). Divide by gcd(d*y,c*m)
     * and round the credit down, since both counts are integers.
     *
     * If w consumes at least g per starting lot on the original row,
     * any net gain from a is limited by that credit. The rest MUST
     * come from b. Never add separate paths' costs: they can share the
     * same producer. Even a partial search yields only necessary bounds.
     */
    private final class PairClosure {
        private final int[] seen = new int[columns.length], pending = new int[columns.length];
        private final CountSupplyPath[] paths = new CountSupplyPath[columns.length];
        private CountSupplyPath.Feedback firstLoop, secondLoop;
        private int epoch, head, tail, cursor, source, first, second;
        private final BigInteger[] hint = new BigInteger[columns.length];
        private final int[] advised = new int[columns.length];
        private final BitSet chain = new BitSet(columns.length);
        private final BitSet conversions = new BitSet();
        private final int[] claimed = new int[columns.length], charges = new int[rows.size()];
        private final Price[] prices = new Price[rows.size()];
        private int pass = 1, priceCount, previousSupport;
        private final BitSet raised = new BitSet(columns.length);
        private boolean newSource;
        private boolean disjoint;
        private Edge arc, shared;
        private int covered;
        private final BitSet assigned = new BitSet();
        private Edge secondInputs;
        private BigInteger firstCap, secondCap;
        private boolean pricedMix;
        private BigInteger deficit = ZERO, gain;
        private boolean changed, consumed, reverse;

        void step() {
            // Keep simple chains on the forward walk. Build the reverse
            // index when branching starts filling the pending queue.
            if (marking) traceBack();
            else if (!unfiltered && relevant == null && head < tail &&
                    (tail - head > 2 || keysBack[cursor % pathsBack.length] == cursor)) mark();
            else if (arc != null) {
                var input = arc;
                arc = arc.next();
                if (input.term().signum() > 0) follow(pending[head - 1], input);
            } else if (head < tail) {
                int variable = pending[head++];
                if (relevant == null || relevant.get(variable)) arc = columns[variable];
            } else if (reverse) {
                reverse = false;
                start(second);
            } else if (shared != null) {
                var input = shared;
                shared = shared.next();
                price(input);
                if (!conversions.get(cursor - 1) && !uniformPair()) firstCap = cap(firstCap, input);
                if (shared == null && firstCap != null && firstCap.signum() > 0 && !changed)
                    secondInputs = columns[second];
            } else if (secondInputs != null) {
                secondCap = cap(secondCap, secondInputs);
                secondInputs = secondInputs.next();
                if (secondInputs == null && secondCap != null) offerStock();
            } else if (terms != null) {
                if (terms.hasNext()) accumulate(terms.next());
                else {
                    terms = null;
                    if (!changed) {
                        shared = columns[first];
                        firstCap = secondCap = null;
                        disjoint = claimed[first] != pass && claimed[second] != pass;
                    }
                    if (consumed) {
                        reverse = true;
                        start(first);
                    }
                }
            } else {
                int next = pairs.nextSetBit(cursor);
                if (next < 0) {
                    if (priceCount != 0) { apply(charges[--priceCount]); return; }
                    if (!changed) { route(); return; }
                    // A supply pair may lift a supplier that was already
                    // active for a different reason. Keep propagating each
                    // newly involved supplier. Repeated lifts of exactly
                    // the same support can diverge. Retire the projection,
                    // retaining only the proved floors, never a partial split.
                    if (!newSource && previousSupport == activeColumns) { finish(); return; }
                    previousSupport = activeColumns;
                    newSource = false;
                    changed = false;
                    pass++;
                    next = pairs.nextSetBit(0);
                }
                cursor = next + 1;
                var root = rows.get(next);
                deficit = demand[next];
                if (deficit.signum() <= 0) return;
                terms = root.terms().entrySet().iterator();
                first = -1;
                relevant = null;
                firstLoop = secondLoop = null;
                consumed = false;
            }
        }

        private void accumulate(Map.Entry<Integer, BigInteger> term) {
            int v = term.getKey();
            if (lower[v] == null) return;
            var c = term.getValue();
            if (c.signum() < 0) {
                if (first == -1) first = v;
                else second = v;
            } else if (c.signum() > 0) consumed = true;
        }

        // Mark, backwards, the only columns capable of consuming the
        // original material along a chain of unique supply inequalities.
        // This relation depends on the normalized columns, not their floors.
        // A fixed number of cached masks keeps space linear. A collision
        // discards only the index; the next visit rebuilds it from the rows.
        private final BitSet[] pathsBack = new BitSet[Long.SIZE];
        private final int[] keysBack = new int[Long.SIZE];
        private int[] todo;
        private int backHead, backTail;
        private BitSet relevant;
        private Iterator<Map.Entry<Integer, BigInteger>> consumers;
        private Edge output;
        private boolean marking, unfiltered;

        private void mark() {
            int slot = cursor % pathsBack.length;
            relevant = pathsBack[slot];
            if (keysBack[slot] == cursor) return;
            if (relevant == null) {
                long bytes = (todo == null ? 4L * columns.length + 64 : 0) + 128L + (columns.length + 7L) / 8;
                if (!reserve(bytes)) { unfiltered = true; return; }
                if (todo == null) todo = new int[columns.length];
                relevant = pathsBack[slot] = new BitSet(columns.length);
            } else relevant.clear();
            keysBack[slot] = cursor;
            backHead = backTail = 0;
            marking = true;
            consumers = rows.get(cursor - 1).terms().entrySet().iterator();
        }

        private void traceBack() {
            if (consumers != null) {
                if (!consumers.hasNext()) { consumers = null; return; }
                var entry = consumers.next();
                int v = entry.getKey();
                if (entry.getValue().signum() > 0 && lower[v] != null && !relevant.get(v)) {
                    relevant.set(v);
                    todo[backTail++] = v;
                }
            } else if (output != null) {
                int row = output.row();
                if (producer[row] == todo[backHead - 1])
                    consumers = rows.get(row).terms().entrySet().iterator();
                output = output.next();
            } else if (backHead < backTail) output = columns[todo[backHead++]];
            else marking = false;
        }

        private void start(int v) {
            head = tail = 0;
            source = v;
            gain = rows.get(cursor - 1).terms().get(v).negate();
            epoch++;
            chain.set(v, drain != null);
            visit(v, CountSupplyPath.START);
        }

        private boolean retain(CountSupplyPath.Link old, CountSupplyPath.Link next) {
            return next == null || next == old ||
                    account(old == null ? ZERO : old.rate(), next.rate()) &&
                    account(old == null ? ZERO : old.denominator(), next.denominator()) &&
                    account(old == null ? ZERO : old.paid(), next.paid());
        }

        private void visit(int v, CountSupplyPath path) {
            var old = paths[v];
            if (!retain(old == null ? null : old.prefix(), path.prefix()) ||
                    !retain(old == null ? null : old.suffix(), path.suffix())) { finish(); return; }
            seen[v] = epoch;
            paths[v] = path;
            pending[tail++] = v;
        }

        private void follow(int v, Edge input) {
            int r = input.row(), w = producer[r];
            if (w < 0 || seen[w] == epoch || relevant != null && !relevant.get(w)) return;
            var slack = yield[r].multiply(lower[w]).subtract(demand[r]);
            var path = paths[v].then(input.term(), yield[r], slack);
            var root = rows.get(cursor - 1).terms();
            var cost = root.get(w);
            var loop = cost == null || cost.signum() <= 0 ? null : path.feedback(gain, cost);
            // With an integral path and a divisible credit none of the
            // eliminations has rounded off a positive ending inventory.
            boolean closed = chain.get(v) && dedicated(r, v) && path.prefix() == null &&
                    (yield[r].equals(BigInteger.ONE) || slack.mod(yield[r]).signum() == 0);
            if (loop == null) {
                chain.set(w, closed);
                visit(w, path);
                return;
            }
            var used = loop.capacity().bound();
            // All debits of these places deposit on the next place. D>0
            // forces an activity and the last such deposit cannot vanish.
            // For z extra return firings, a cheap / b fresh, the chain
            // gives m*a <= paid+z and g*a+h*b >= D+c*z. Equality in
            // m*(D-h*b) <= g*paid (mc >= g) requires every stock empty.
            // Exclude only that exact endpoint of the integer projection.
            if (closed && dedicated(cursor - 1, w) && used.signum() > 0 &&
                    used.multiply(loop.total().rate()).equals(gain.multiply(loop.total().paid()))) {
                used = used.subtract(BigInteger.ONE);
            }
            if (used.compareTo(deficit) < 0) {
                int other = source == first ? second : first;
                var amount = CheckedAmounts.ceilDiv(deficit.subtract(used), root.get(other).negate());
                if (used.signum() > 0) conversions.set(cursor - 1);
                advance(other, lower[other].add(amount));
            } else if (shared != null) {
                var old = source == first ? firstLoop : secondLoop;
                if (old != null && old.capacity().bound().compareTo(used) <= 0) return;
                if (!retain(null, path.prefix()) || !retain(null, path.suffix()) || !retain(null, loop.total()) ||
                        !account(ZERO, used) || !account(ZERO, loop.capacity().runs()) ||
                        !account(ZERO, loop.capacity().returned())) { finish(); return; }
                if (source == first) firstLoop = loop;
                else secondLoop = loop;
            }
        }

        private static final class Price {
            BigInteger total, obligation;
        }

        /** Each amount above the current floors holds at this fixed point.
         * Add costs only for pairs on disjoint columns, so a co-product
         * cannot be billed twice. Keep the strongest single price as well.
         * Defer lifts until the end of the pass. A lift changes the reference
         * point, but the absolute obligations already computed still hold. */
        private boolean collect(int row, BigInteger estimate) {
            var price = prices[row];
            if (price == null) {
                if (!reserve(256)) return false;
                prices[row] = price = new Price();
            }
            if (price.obligation == null) {
                charges[priceCount++] = row;
                price.total = ZERO;
                price.obligation = ZERO;
            }
            if (disjoint) {
                claimed[first] = claimed[second] = pass;
                var total = price.total.add(estimate);
                if (!account(price.total, total)) return false;
                price.total = total;
                estimate = total;
            }
            // Zero here means all held units are required. Keep that
            // price even when no additional stock must be purchased.
            var value = demand[row].add(estimate);
            if (value.signum() >= 0 && producer[row] == -1 && pairShortage[row] == null)
                pairShortage[row] = ZERO;
            var next = price.obligation.max(value);
            if (!account(price.obligation, next)) return false;
            price.obligation = next;
            return true;
        }

        private void apply(int row) {
            var price = prices[row];
            var needed = price.obligation;
            price.total = price.obligation = null;
            if (needed.signum() == 0) return;
            int v = producer[row];
            if (v == -1) {
                var old = pairShortage[row];
                if (old == null || needed.compareTo(old) > 0) {
                    if (!account(old == null ? ZERO : old, needed)) { finish(); return; }
                    pairShortage[row] = needed;
                    blocked = true;
                }
            } else {
                var next = CheckedAmounts.ceilDiv(needed, yield[row]);
                if (next.compareTo(lower[v]) > 0) advance(v, next);
            }
        }

        /** Both sources consume q. Price the residual demand at the
         * cheaper unit cost and round up to a whole cost lot. */
        private void price(Edge e) {
            int row = e.row(), v = producer[row];
            var a = e.term();
            if (v == -2 || a.signum() <= 0) return;
            var b = rows.get(row).terms().get(second);
            if (b == null || b.signum() <= 0) return;
            var root = rows.get(cursor - 1).terms();
            var ga = root.get(first).negate().min(deficit);
            var gb = root.get(second).negate().min(deficit);
            boolean cheap = a.multiply(gb).compareTo(b.multiply(ga)) <= 0;
            var cost = cheap ? a : b;
            var units = cheap ? ga : gb;
            var lot = a.gcd(b);
            var estimate = lot.multiply(CheckedAmounts.ceilDiv(cost.divide(lot).multiply(deficit), units));
            // gx + hy >= D + Cw implies
            // h(ax + by) >= bD - ((bg-ha)x - bCw). Price the greatest
            // possible savings of the cheap route, including its returns.
            var loop = cheap ? firstLoop : secondLoop;
            int x = cheap ? first : second, y = cheap ? second : first;
            var g = root.get(x).negate();
            var h = root.get(y).negate();
            var other = cheap ? b : a;
            var profit = other.multiply(g).subtract(cost.multiply(h));
            var runs = CheckedAmounts.ceilDiv(deficit, units);
            var direct = ZERO;
            if (loop != null && profit.signum() > 0) {
                var savings = loop.savings(profit, other);
                var bill = other.multiply(deficit).subtract(savings.bound());
                if (bill.signum() > 0)
                    estimate = estimate.max(lot.multiply(CheckedAmounts.ceilDiv(bill, h.multiply(lot))));
                var owed = deficit.add(loop.cost().multiply(savings.returned()));
                runs = savings.runs().min(CheckedAmounts.ceilDiv(owed, g));
                var rest = owed.subtract(g.multiply(runs));
                if (rest.signum() > 0) direct = CheckedAmounts.ceilDiv(rest, h);
            }
            if (!collect(row, estimate)) { finish(); return; }
            // Only the bill above is a bound. The split is a disposable
            // starting point for primal repair and physical verification.
            if (changed || !conversions.get(cursor - 1)) return;
            var alternative = CheckedAmounts.ceilDiv(deficit, h).multiply(other);
            // A tie gives no preference, except when the return cost
            // rules out any saving and the direct source attains the bound.
            if (cost.multiply(runs).add(other.multiply(direct)).compareTo(alternative) >= 0 &&
                    (runs.signum() > 0 || alternative.compareTo(estimate) > 0)) return;
            // Both counts belong to one split. Another shared input may
            // price this same pair in the other direction.
            if (!advise(x, runs) || !advise(y, direct)) { finish(); return; }
            markAssigned();
            pricedMix = true;
        }

        private void markAssigned() {
            if (!assigned.get(cursor - 1)) {
                assigned.set(cursor - 1);
                covered++;
            }
        }

        private boolean uniformPair() {
            var root = rows.get(cursor - 1).terms();
            return root.get(first).equals(root.get(second)) && singleInput(first) && singleInput(second);
        }

        private boolean singleInput(int v) {
            Edge next = columns[v].next();
            return next == null || next.next() == null;
        }

        // Extend a priced feedback proposal across independent choices
        // with stock on both sides. These caps describe the current stock,
        // not the feasible domain of a refill with additional purchases.
        private BigInteger cap(BigInteger previous, Edge input) {
            if (input.term().signum() <= 0 || producer[input.row()] != -1) return previous;
            var limit = demand[input.row()].negate().max(ZERO).divide(input.term());
            return previous == null ? limit : previous.min(limit);
        }

        private void offerStock() {
            var root = rows.get(cursor - 1).terms();
            var g = root.get(first).negate();
            var remaining = deficit.subtract(g.multiply(firstCap));
            if (remaining.signum() <= 0) return;
            var b = CheckedAmounts.ceilDiv(remaining, root.get(second).negate());
            if (b.compareTo(secondCap) > 0) return;
            if (!advise(first, firstCap) || !advise(second, b)) { finish(); return; }
            markAssigned();
        }

        private boolean advise(int chosen, BigInteger runs) {
            var suggestion = lower[chosen].add(runs);
            if (!account(hint[chosen] == null ? ZERO : hint[chosen], suggestion)) return false;
            hint[chosen] = suggestion;
            advised[chosen] = pass;
            return true;
        }

        private void advance(int variable, BigInteger next) {
            if (!raised.get(variable)) {
                raised.set(variable);
                newSource = true;
            }
            raise(variable, next);
            // Propagate new floors on every incident row before reusing slack.
            changed = true;
            reverse = false;
            arc = shared = null;
            head = tail = 0;
            covered = 0;
            assigned.clear();
            pricedMix = false;
        }
    }

    private boolean reserveScratch(long bytes) {
        if (!reserve(bytes)) return false;
        scratchBytes += bytes;
        return true;
    }

    private void route() {
        if (physical == null || (closure == null ? 0 : closure.covered) >= choices ||
                !reserveScratch(2048L + 288L * columns.length + 672L * rows.size())) {
            finish();
            return;
        }
        phase = Phase.ROUTE;
        routing = new Routing();
    }

    /**
     * Form the residual network by following ALL suppliers of unpaid
     * alternatives backwards. Ignore other consumers only above their
     * proved floors. A supply column must be a single transfer, with
     * one scale per row. An unsupported column abandons this proposal.
     *
     * An assigned split is a heuristic. In its presence use the flow
     * only to extend a positive witness, never to certify a shortage.
     * Otherwise sum the floor-divided residual rows of a closed cut.
     * Every internal transfer cancels. All omitted increments are
     * nonnegative there, so a negative sum excludes the stock. Contracting a
     * private converter just credits its maximum whole extra runs.
     */
    private final class Routing {
        private final BitSet visited = new BitSet();
        private final ArrayDeque<Integer> pending = new ArrayDeque<>();
        private final CountStockFlow flow = new CountStockFlow(rows.size(), columns.length);
        private final boolean certify = closure == null || closure.covered == 0;
        private int next, at;
        private boolean gathered;
        private long extraWords;

        // The ordinary reservation covers 256-bit balances. Explicitly
        // account larger snapshots, products and propagated counts before
        // duplicating them in the residual, the cut or a circuit scan.
        private boolean width(long bits) {
            if (bits <= 256) return true;
            long words = (bits - 193) >>> 6;
            budget.charge(words);
            if (words <= extraWords) return true;
            long bytes = 8L * (words - extraWords) * (2L * columns.length + 10L * rows.size());
            if (!reserveScratch(bytes)) { finish(); return false; }
            extraWords = words;
            return true;
        }

        void step() {
            if (!gathered) {
                gather();
            } else {
                if (extraWords > 0) budget.charge(extraWords);
                if (!flow.step()) return;
                routed = !flow.failed();
                if (routed && certify && flow.purchased()) blocked = true;
                finish();
            }
        }

        private void gather() {
            if (terms != null) {
                if (terms.hasNext()) add(terms.next());
                else terms = null;
            } else if (!pending.isEmpty()) {
                at = pending.removeFirst();
                // Headroom for totals over all rows and residual movement.
                if (!width(64L + rows.get(at).upper().bitLength())) return;
                flow.include(at, rows.get(at).upper());
                if (certify && producer[at] == -1 && at < physical.rowKeys.size())
                    flow.terminal(at, at, BigInteger.ONE, demand[at]);
                terms = rows.get(at).terms().entrySet().iterator();
            } else {
                int r = alternatives.nextSetBit(next);
                if (r < 0) { gathered = true; return; }
                next = r + 1;
                if (!assigned(r) && demand[r].signum() > 0) include(r);
            }
        }

        private boolean assigned(int r) { return closure != null && closure.assigned.get(r); }

        private void add(Map.Entry<Integer, BigInteger> term) {
            int v = term.getKey();
            if (lower[v] == null) return;
            var coefficient = term.getValue();
            boolean fixed = advised(v);
            var current = fixed ? closure.hint[v] : lower[v];
            if (!width(64L + coefficient.bitLength() + current.bitLength())) return;
            if (current.signum() != 0) flow.debit(at, coefficient, current);
            if (coefficient.signum() >= 0 || fixed) return;
            Edge input = columns[v];
            if (input.next() != null && input.next().next() != null) { priceAlternatives(); return; }
            if (input.row() == at) input = input.next();
            if (input == null) {
                if (!flow.link(at, coefficient.negate(), v, rows.size(), null)) finish();
                return;
            }
            int r = input.row();
            if (input.term().signum() < 0 || assigned(r)) { finish(); return; }
            if (producer[at] == v && producer[r] == -1 && dedicated(r, v)) {
                BigInteger lots = demand[r].negate().max(ZERO).divide(input.term());
                if (!width(64L + lots.bitLength() + coefficient.bitLength())) return;
                flow.deposit(at, v, coefficient.negate(), lots);
                if (certify) flow.terminal(at, r, input.term(), demand[r]);
                return;
            }
            if (!flow.link(at, coefficient.negate(), v, r, input.term())) { priceAlternatives(); return; }
            include(r);
        }

        private void include(int r) {
            if (visited.get(r)) return;
            visited.set(r);
            pending.addLast(r);
        }
    }

    /**
     * If the transfer scales conflict, derive per-run costs instead. Work in
     * increments above proved column floors, ignoring all unneeded consumers.
     * Every priced column has one net output. An internal material must have
     * one producer and zero residual credit. Its extra production must then
     * pay for the SUM of all its additional consumers, so even shared chains
     * can be substituted without double counting. An alternative may not
     * feed another priced choice, directly or through a cycle.
     */
    private final class Tariffs {
        private final CountSupplyEnvelope envelope = new CountSupplyEnvelope(columns.length, budget, CountSupplyBounds.this::reserveScratch);
        private final BigInteger[] a = new BigInteger[columns.length], b = new BigInteger[columns.length];
        private final Edge[] incoming = new Edge[columns.length];
        private final BitSet complete = new BitSet(), active = new BitSet();
        private final int[] stack = new int[columns.length];
        private final ArrayDeque<Integer> groups = new ArrayDeque<>();
        private int first = -1, second = -1, depth, next, at, offersA, offersB;
        private BigInteger unitA, unitB;
        private boolean gather = true, building, swap;
        private Iterator<Map.Entry<Integer, BigInteger>> cursor;

        void step() {
            if (depth > 0) extend();
            else if (gather) collect();
            else if (building) {
                if (envelope.build()) {
                    if (envelope.failed()) finish();
                    building = false;
                }
            } else if (!groups.isEmpty()) {
                int v = groups.removeFirst();
                if (v < 0) {
                    int r = ~v;
                    envelope.group(CheckedAmounts.ceilDiv(demand[r], yield[r]));
                } else {
                    envelope.add(v, swap ? b[v] : a[v], swap ? a[v] : b[v]);
                    building = groups.isEmpty() || groups.getFirst() < 0;
                }
            } else if (envelope.step()) {
                exchange = envelope;
                finish();
            }
        }

        private void collect() {
            if (cursor != null) {
                if (!cursor.hasNext()) { cursor = null; return; }
                var e = cursor.next();
                int v = e.getKey();
                if (lower[v] == null || e.getValue().signum() >= 0) return;
                if (!e.getValue().negate().equals(yield[at])) { finish(); return; }
                groups.addLast(v);
                push(v);
                return;
            }
            int r = alternatives.nextSetBit(next);
            if (r < 0) {
                if (first < 0) { finish(); return; }
                // Prefer a common lot size as the limited currency: the
                // last segment can then be paid in whole lots.
                swap = second >= 0 && (unitA != null && unitA.signum() > 0 &&
                        (unitB == null || unitB.signum() == 0) ||
                        (unitA.signum() == 0) == (unitB.signum() == 0) && offersA < offersB);
                var reserve = second < 0 ? ZERO : demand[second];
                if (swap) envelope.price(second, first, reserve, demand[first]);
                else envelope.price(first, second, demand[first], reserve);
                gather = false;
                return;
            }
            next = r + 1;
            if (demand[r].signum() <= 0) return;
            at = r;
            groups.addLast(~r);
            cursor = rows.get(r).terms().entrySet().iterator();
        }

        private void push(int v) {
            if (active.get(v) || outputsOf[v].nextOutput() != null) { finish(); return; }
            active.set(v);
            stack[depth++] = v;
            incoming[v] = input(columns[v]);
            a[v] = b[v] = ZERO;
        }

        // The sole output can occur anywhere in the incidence list.
        private Edge input(Edge e) {
            return e != null && e.term().signum() < 0 ? e.next() : e;
        }

        private BigInteger unit(BigInteger previous, BigInteger value) {
            return previous == null || previous.equals(value) ? value : ZERO;
        }

        private void extend() {
            int v = stack[depth - 1];
            Edge e = incoming[v];
            if (e == null) {
                active.clear(v);
                complete.set(v);
                if (--depth == 0) {
                    if (a[v].signum() > 0) { unitA = unit(unitA, a[v]); offersA++; }
                    if (b[v].signum() > 0) { unitB = unit(unitB, b[v]); offersB++; }
                }
                return;
            }
            int r = e.row(), w = producer[r];
            if (w == -1 && r < physical.rowKeys.size()) {
                if (r == first || first == -1) {
                    first = r;
                    a[v] = a[v].add(e.term());
                } else if (r == second || second == -1) {
                    second = r;
                    b[v] = b[v].add(e.term());
                } else { finish(); return; }
            } else {
                if (w < 0 || !yield[r].multiply(lower[w]).equals(demand[r])) { finish(); return; }
                if (!complete.get(w)) { push(w); return; }
                var x = a[w].multiply(e.term()).divideAndRemainder(yield[r]);
                var y = b[w].multiply(e.term()).divideAndRemainder(yield[r]);
                if (x[1].signum() != 0 || y[1].signum() != 0) { finish(); return; }
                a[v] = a[v].add(x[0]);
                b[v] = b[v].add(y[0]);
            }
            if (!routing.width(128L + Math.max(a[v].bitLength(), b[v].bitLength()) + demand[at].bitLength())) return;
            incoming[v] = input(e.next());
        }
    }

    private void priceAlternatives() {
        if (!reserveScratch(4096L + 832L * columns.length + 128L * rows.size())) { finish(); return; }
        phase = Phase.PRICE;
        tariffs = new Tariffs();
    }

    private boolean account(BigInteger old, BigInteger next) {
        if (next.bitLength() <= 256) return true;
        budget.charge((next.bitLength() - 1L) >>> 6);
        long extra = ((next.bitLength() + 7L) >>> 3) - ((Math.max(256, old.bitLength()) + 7L) >>> 3);
        return extra <= 0 || reserve(extra);
    }

    private boolean finish() { phase = Phase.DONE; return true; }

    /** A scheduling hint. Count intermediates with more than a single
     * consumer lot in reserve, not unrelated keys or traces of stock. */
    boolean stockDominated() { return indexed && stocked > outputs / 2; }

    /**
     * A separator often needs only rows downstream of a proposed import.
     * Reuse the original incidence index, including every alternative output
     * and the target conditions. Ignoring the other inequalities is a
     * relaxation. All columns and their coefficients on kept rows stay intact,
     * so a checked separator extends to the full program by zero weights.
     */
    Support support() {
        if (!indexed || columns == null) return null;
        return reserve(768L + rows.size() * 16L + columns.length / 8L) ? new Support() : null;
    }

    final class Support {
        private final BitSet seen = new BitSet(columns.length);
        private final BitSet included = new BitSet(rows.size());
        private final int[] pending = new int[rows.size()];
        private final List<ExactLinearProgram.Constraint> kept = new ArrayList<>(rows.size());
        private int cursor, tail, scan;
        private boolean needed;
        private Edge next;
        private Iterator<Map.Entry<Integer, BigInteger>> inputs;

        void include(int r) {
            if (included.get(r)) return;
            included.set(r);
            pending[tail++] = r;
            needed |= rows.get(r).upper().signum() < 0;
        }

        boolean step() {
            for (int i = 0; i < 64; i++) {
                budget.check();
                if (next != null) {
                    if (next.term().signum() < 0) include(next.row());
                    next = next.next();
                } else if (inputs != null) {
                    if (!inputs.hasNext()) { inputs = null; continue; }
                    var input = inputs.next();
                    int v = input.getKey();
                    if (input.getValue().signum() > 0 && !seen.get(v)) {
                        seen.set(v);
                        next = columns[v];
                    }
                } else if (cursor < tail) {
                    inputs = rows.get(pending[cursor++]).terms().entrySet().iterator();
                } else {
                    // Reuse the drained queue as an original -> kept row map.
                    // Preserve input order for deterministic pivot ties.
                    if (!needed || tail == rows.size() || kept.size() == tail) return true;
                    scan = included.nextSetBit(scan);
                    if (scan < 0) return true;
                    pending[scan] = kept.size();
                    kept.add(rows.get(scan++));
                }
            }
            return false;
        }

        List<ExactLinearProgram.Constraint> rows() { return kept; }

        int position(int original) { return included.get(original) ? pending[original] : -1; }
    }

    // A later call to step() continues the same queue.
    boolean circulating() {
        return phase == Phase.PROPAGATE && !blocked && circulating && !stockDominated();
    }

    // A count floor applies to a column sum. Equal material coefficients
    // can hide different physical configurations, so a single member may
    // only inherit the floor if its class has no other members.
    // Borrowed while propagation is suspended. Null marks an exact duplicate
    // of a representative across every row, including production constraints.
    BigInteger[] groupedFloors() { return indexed ? lower : null; }

    boolean mayRequireConfiguration() { return mayRequireConfiguration; }

    boolean required(int recipe) {
        return indexed && lower[recipe] != null && lower[recipe].signum() > 0 && !aliases.get(identity[recipe]);
    }

    /** One possible split of the aggregate floors. The representative
     * receives all runs, its equivalent columns start at zero. Useful as
     * a scheduling hint only, since their physical bindings may differ. */
    BigInteger start(int variable) {
        if (!indexed) throw new IllegalStateException("Unindexed count bounds");
        var value = lower[variable];
        return value == null ? ZERO : value;
    }

    /** Favor a proposed split only when it addresses every remaining
     * multi-source deficit. Partial advice can otherwise displace a
     * funded direct balance on a different material. */
    boolean hasMix() {
        return exchange != null || routed || choices > 0 && closure != null && closure.pricedMix && closure.covered == choices;
    }

    private boolean advised(int v) { return closure != null && closure.advised[v] == closure.pass; }

    BigInteger proposal(int variable) {
        if (exchange == null && hasMix() && advised(variable)) return closure.hint[variable];
        var extra = exchange != null ? exchange.assigned(variable) : routed ? routing.flow.assigned(variable) : null;
        return extra == null ? start(variable) : start(variable).add(extra);
    }

    int tightPurchases() { return exchange != null ? exchange.tightPurchases() : routed ? routing.flow.tightPurchases() : 0; }

    BigInteger purchased(int row) { return exchange != null ? exchange.purchased(row) : routed ? routing.flow.purchased(row) : ZERO; }

    /**
     * The terminal view drops precisely the purchased material rows. Reuse
     * the parent's frozen incidence rather than rebuilding a projection just
     * to propagate debits from a proposed split. This is a candidate only.
     * A second lift (feedback or a late demand) returns the original seed
     * to the general repair.
     */
    Completion complete(RecipeCountModel<?> source, BigInteger[] seed, Set<?> ports) {
        if (physical == null || source != physical || !hasMix() ||
                !reserve(512L + 176L * rows.size() + 160L * columns.length)) return null;
        return new Completion(seed, ports);
    }

    final class Completion {
        private final BigInteger[] seed, point, debts = new BigInteger[rows.size()];
        private final BitSet lifted = new BitSet(columns.length);
        private final Deque<Integer> pending = new ArrayDeque<>();
        private final Set<?> ports;
        private Iterator<Map.Entry<Integer, BigInteger>> cursor;
        private int at;
        private BigInteger value, runs;
        private Edge update;
        private boolean balanced;

        private Completion(BigInteger[] seed, Set<?> ports) {
            this.seed = seed;
            this.point = seed.clone();
            this.ports = ports;
        }

        BigInteger[] result() { return balanced ? point : null; }
        BigInteger[] seed() { return seed; }

        boolean step() {
            for (int i = 0; i < 64; i++) {
                if (i > 0 && budget.yieldRequested()) return false;
                budget.check();
                if (at < rows.size()) {
                    if (!evaluate()) return true;
                } else if (update != null) {
                    int r = update.row();
                    if (debts[r] != null) {
                        var next = CountBounds.addProduct(debts[r], update.term(), runs);
                        if (!account(debts[r], next)) return true;
                        if (next.signum() > 0 && debts[r].signum() <= 0) pending.addLast(r);
                        debts[r] = next;
                    }
                    update = update.next();
                } else if (pending.isEmpty()) {
                    balanced = true;
                    return true;
                } else {
                    int r = pending.removeFirst();
                    if (debts[r].signum() <= 0) continue;
                    int v = producer[r];
                    if (v < 0 || lifted.get(v)) return true;
                    lifted.set(v);
                    runs = CheckedAmounts.ceilDiv(debts[r], yield[r]);
                    var next = point[v].add(runs);
                    if (!account(point[v], next)) return true;
                    point[v] = next;
                    update = columns[v];
                }
            }
            return false;
        }

        private boolean evaluate() {
            if (cursor == null) {
                if (at < physical.rowKeys.size() && ports.contains(physical.rowKeys.get(at))) {
                    at++;
                    return true;
                }
                var constraint = rows.get(at);
                value = constraint.upper().negate();
                if (!account(ZERO, value)) return false;
                cursor = constraint.terms().entrySet().iterator();
            }
            if (cursor.hasNext()) {
                var term = cursor.next();
                var next = CountBounds.addProduct(value, term.getValue(), seed[term.getKey()]);
                if (!account(value, next)) return false;
                value = next;
            } else {
                debts[at] = value;
                if (value.signum() > 0) pending.addLast(at);
                cursor = null;
                at++;
            }
            return true;
        }
    }

    boolean competingSources() { return multipleSources; }

    boolean blocked() { return blocked; }

    // With no positive net supplier, reducing the right hand side of
    // this row cannot weaken the propagated count floors. Even an
    // interrupted pass may establish that every supplied unit is needed.
    boolean usedUp(int row) {
        return indexed && producer[row] == -1 &&
                (demand[row].signum() >= 0 || pairShortage != null && pairShortage[row] != null);
    }

    /** Independent of any other producer-free row's stock. */
    BigInteger shortage(int r) {
        if (!indexed || producer[r] != -1) return ZERO;
        var bound = pairShortage == null ? null : pairShortage[r];
        return demand[r].max(bound == null ? ZERO : bound);
    }

    // Called by the owner before any Support or Completion can borrow
    // the edges. After a proved stock deficit, or on readmission
    // under pressure, retire only the optional dual support separator.
    // support() then directs new proofs to the original rows.
    void discardSupport() {
        if (blocked) retireSeparator();
    }

    void retireSeparator() {
        if (phase != Phase.DONE || hasMix() || incidenceBytes == 0) return;
        edge = null;
        outputsOf = columns = null;
        classes = null;
        terms = null;
        memory -= incidenceBytes;
        budget.release(incidenceBytes);
        incidenceBytes = 0;
    }

    long retainedBytes() { return memory; }

    @Override public void close() {
        budget.release(memory); memory = 0;
    }
}
