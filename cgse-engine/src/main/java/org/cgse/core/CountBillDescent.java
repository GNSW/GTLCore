// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.IntFunction;

import static java.math.BigInteger.ZERO;

/**
 * Restricted integer descent from a physically checked purchase plan.
 * First move only positive columns. A signed lot exchange need not
 * preserve balances on every input. Remove redundant supply first, then
 * close the unpaid rows from actual stock. The result remains a proposal
 * until the original physical word and purchase checks have passed.
 */
final class CountBillDescent<K> implements AutoCloseable {
    private record Arc(int row, BigInteger unit, Arc next) {}
    private record Offer(int recipe, BigInteger unit, Offer next) {}
    private final PlanningBudget budget;
    private final List<BalancedFlow.Material<K>> materials;
    private final Map<K, Long> stock;
    private final Map<K, Long> retained;
    private final BigInteger amount;
    private final IntFunction<String> pattern;
    private int sweep;
    private boolean tried;
    private CountTailOrder tail;

    private int supplier(int row) {
        var producers = suppliers[row];
        if (producers == null) return CountTailOrder.TERMINAL;
        return producers.next == null ? producers.recipe : CountTailOrder.SHARED;
    }
    private final BitSet pending = new BitSet();
    private final int size;
    private final Map<String, Integer> active = new HashMap<>();
    private int[] order;
    private int ordered;
    private Iterator<String> firstUse;
    private PlanCountComputation counting;
    private Map<String, BigInteger> times;
    private BigInteger[] count, limit, slack;
    private Arc[] inputs;
    private Offer[] suppliers;
    private Iterator<Map.Entry<Integer, BigInteger>> terms;
    private long memory, indexBytes;
    private int index, variable, other, moved, reductions, repairs;
    private BigInteger up, down, steps, delta;
    private Offer offer, wake;
    private Arc arc;
    private boolean shared, priceRaw;
    private int competingDebits, nonzero;
    private CountSplitRepair<K> split;

    void priceRawInputs() { priceRaw = true; }
    private final BitSet produces = new BitSet(), coproduct = new BitSet();
    private enum Phase {
        COUNTS, PLAN, ORDER, ROWS, PAIR, TEST, DISCOUNT, RAISE, LOWER,
        QUEUE, TRIM, REDUCE, REPAIR, FUND, APPEND, DONE, FAIL
    }
    private Phase phase = Phase.COUNTS;

    CountBillDescent(List<BalancedFlow.Material<K>> materials, Map<K, Long> stock, BigInteger amount,
                     int size, IntFunction<String> pattern, GraphPlan<K> plan, PlanningBudget budget) {
        this.materials = materials;
        this.stock = stock;
        retained = plan.seeds();
        this.amount = amount;
        this.size = size;
        this.pattern = pattern;
        this.budget = budget;
        if (size == 0 || materials.isEmpty()) { phase = Phase.FAIL; return; }
        if (!reserve(2048L + 768L * size + 432L * materials.size())) return;
        inputs = new Arc[size];
        suppliers = new Offer[materials.size()];
        count = new BigInteger[size];
        limit = new BigInteger[size];
        slack = new BigInteger[materials.size()];
        times = plan.knownPatternTimes();
        if (times == null) counting = new PlanCountComputation(plan.steps());
        else phase = Phase.PLAN;
    }

    int active() { return ordered; }
    int column(int position) { return order[position]; }
    BigInteger[] result() {
        // This operator proposes a change of counts. A failed exchange
        // leaves the original verified word in the archive. Alternate
        // orders of that word are considered independently.
        if (priceRaw && moved == 0 && reductions == 0 && repairs == 0 &&
                (split == null || !split.solved())) return null;
        return phase == Phase.DONE ? count : null;
    }

    boolean step() {
        if (phase == Phase.DONE || phase == Phase.FAIL) return true;
        if (split != null && phase != Phase.APPEND) {
            if (!split.step()) return false;
            if (!split.solved()) { phase = Phase.DONE; return true; }
            index = 0;
            phase = Phase.APPEND;
        }
        budget.checkpoint();
        do {
            budget.check();
            if (wake != null) {
                var candidate = wake;
                wake = wake.next;
                if (slack[arc.row].compareTo(candidate.unit) >= 0 && count[candidate.recipe].signum() > 0 &&
                        (tail == null || !tail.deferred(candidate.recipe)))
                    enqueue(candidate.recipe);
                if (wake == null) arc = arc.next;
                continue;
            }
            switch (phase) {
                case COUNTS -> {
                    long next = counting.nextIndexBytes();
                    if (next > indexBytes && !reserve(next - indexBytes)) return true;
                    indexBytes = Math.max(next, indexBytes);
                    if (counting.step(budget)) {
                        times = counting.result();
                        // The active-column reservation owns the completed map.
                        budget.release(indexBytes);
                        memory -= indexBytes;
                        counting = null;
                        phase = Phase.PLAN;
                    }
                    return false;
                }
                case PLAN -> {
                    var id = pattern.apply(index);
                    var x = times.getOrDefault(id, ZERO);
                    if (!reserve(CountViewFacts.words(x))) return true;
                    if (x.signum() > 0) active.put(id, index);
                    count[index] = limit[index] = x;
                    if (++index == size) {
                        // Changes are local to columns of this exact witness.
                        if (active.size() != times.size()) { phase = Phase.FAIL; return true; }
                        firstUse = times.keySet().iterator();
                        order = new int[size];
                        index = ordered = active.size();
                        phase = Phase.ORDER;
                    }
                }
                case ORDER -> {
                    if (index > 0) order[--index] = active.get(firstUse.next());
                    else phase = Phase.ROWS;
                }
                case ROWS -> load();
                case PAIR -> pair();
                case TEST, DISCOUNT -> test();
                case RAISE, LOWER, REDUCE, FUND -> adjust();
                case QUEUE -> {
                    if (count[index].signum() > 0) enqueue(index);
                    if (++index == size) { index = 0; phase = Phase.TRIM; variable = -1; }
                }
                case TRIM -> trim();
                case REPAIR -> {
                    repair();
                    if (split != null) return false;
                }
                case APPEND -> {
                    // Keep the original reverse first-use order, then append
                    // the newly active suppliers in one interruptible pass.
                    if (count[index].signum() > 0 && limit[index].signum() == 0) order[ordered++] = index;
                    if (++index == size) {
                        phase = Phase.DONE;
                        budget.note("stock_split", "reassigned=" + ordered);
                        return true;
                    }
                }
                case DONE, FAIL -> { return true; }
            }
        } while (budget.continueTurn());
        return false;
    }

    private void load() {
        var m = materials.get(index);
        if (terms == null) {
            // A nominal saving can consist entirely of spending a
            // circulating token. Charge its final balance before trading.
            slack[index] = index == 0 ? amount.negate() : m.available(stock);
            if (retained.containsKey(m.key)) {
                var held = index == 0 ? slack[index] : PlanningInventory.exactAmount(stock, m.key);
                slack[index] = held.subtract(BigInteger.valueOf(retained.get(m.key)));
            }
            terms = m.terms.entrySet().iterator();
            nonzero = 0;
        }
        if (terms.hasNext()) {
            var t = terms.next();
            int v = t.getKey();
            var n = count[v];
            var unit = t.getValue();
            if (priceRaw && unit.signum() != 0) nonzero++;
            if (n.signum() == 0 || unit.signum() == 0 || !reserve(112)) return;
            slack[index] = CountBounds.addProduct(slack[index], unit, n);
            inputs[v] = new Arc(index, unit, inputs[v]);
            if (unit.signum() > 0) {
                if (produces.get(v)) coproduct.set(v);
                else produces.set(v);
                suppliers[index] = new Offer(v, unit, suppliers[index]);
            }
        } else {
            terms = null;
            if (priceRaw && m.raw && nonzero == 2 && slack[index].signum() < 0) competingDebits++;
            if (++index == materials.size()) { index = 0; phase = Phase.PAIR; }
        }
    }

    // q_i * u = q_j * v. Pick the primitive positive integer move
    // (+u, -v), stopping at the first binding co-product or zero count.
    private void pair() {
        if (index == materials.size()) { index = 0; phase = Phase.QUEUE; return; }
        var a = suppliers[index++];
        if (a == null || a.next == null || a.next.next != null) return;
        var b = a.next;
        var gcd = a.unit.gcd(b.unit);
        up = b.unit.divide(gcd);
        down = a.unit.divide(gcd);
        variable = a.recipe;
        other = b.recipe;
        steps = count[other].divide(down);
        arc = inputs[variable];
        shared = false;
        phase = Phase.TEST;
        offer = b;
    }

    private void test() {
        // Two single-output lots exchange q/g runs for p/g without
        // changing the delivered amount. Stop at the first raw deficit
        // we can close. The existing repair and replay still have to
        // pay every additional upstream input at the new lot counts.
        if (phase == Phase.DISCOUNT && arc != null) {
            var m = materials.get(arc.row);
            if (m.raw && slack[arc.row].signum() < 0 && arc.unit.signum() < 0) {
                var saved = m.terms.getOrDefault(variable, ZERO).multiply(up).subtract(arc.unit.multiply(down));
                if (saved.signum() > 0) {
                    steps = steps.min(CheckedAmounts.ceilDiv(slack[arc.row].negate(), saved));
                    shared = true;
                    arc = null;
                    return;
                }
            }
            arc = arc.next;
        } else if (arc != null && steps.signum() > 0) {
            var m = materials.get(arc.row);
            if (arc.unit.signum() < 0) {
                var lost = m.terms.get(other);
                if (lost != null && lost.signum() > 0) {
                    var debit = lost.multiply(down).subtract(arc.unit.multiply(up));
                    steps = steps.min(slack[arc.row].divide(debit));
                    shared = true;
                }
            }
            arc = arc.next;
        } else if (shared && steps.signum() > 0) {
            moved++;
            var extra = steps.multiply(up);
            var ceiling = limit[variable].add(extra);
            long growth = CountViewFacts.words(ceiling);
            if (limit[variable] != count[variable]) growth -= CountViewFacts.words(limit[variable]);
            if (growth > 0 && !reserve(growth)) return;
            limit[variable] = ceiling;
            change(extra, Phase.RAISE);
        } else if (priceRaw && phase == Phase.TEST && steps.signum() > 0 &&
                !coproduct.get(variable) && !coproduct.get(other)) {
            arc = inputs[other];
            phase = Phase.DISCOUNT;
        } else if (offer != null) {
            phase = Phase.TEST;
            other = variable;
            variable = offer.recipe;
            offer = null;
            var temp = up; up = down; down = temp;
            steps = count[other].divide(down);
            arc = inputs[variable];
            shared = false;
        } else phase = Phase.PAIR;
    }

    // Only a positive output can block a decrease. Its slack can only
    // grow when a downstream consumer is reduced, so wake those producers.
    private void trim() {
        if (variable < 0) {
            if (tail != null && tail.preparing()) return;
            if (!tried && reductions >= ordered && !pending.isEmpty()) {
                tried = true;
                long bytes = CountTailOrder.bytes(size, materials.size());
                if (budget.tryReserve(bytes)) {
                    memory += bytes;
                    tail = new CountTailOrder(size, materials.size(), this::supplier,
                        i -> materials.get(i).terms.keySet());
                    return;
                }
            }
            if (!pending.isEmpty()) {
                int v = take();
                if (tail != null && tail.deferred(v)) return;
                variable = v;
            } else if (tail != null && tail.pending()) {
                int v = tail.nextColumn();
                if (count[v].signum() == 0) return;
                variable = v;
            } else {
                sweep = 0;
                phase = Phase.REPAIR;
                if (tail != null) tail.rewind();
                return;
            }
            arc = inputs[variable];
            steps = count[variable];
        } else if (arc == null) {
            reductions++;
            change(steps.negate(), Phase.REDUCE);
        } else if (arc.unit.signum() > 0 && slack[arc.row].compareTo(arc.unit) < 0) {
            variable = -1;
        } else {
            if (arc.unit.signum() > 0) steps = steps.min(CheckedAmounts.quotient(slack[arc.row], arc.unit));
            arc = arc.next;
        }
    }

    // Once reductions stop, use the columns that previously paid for
    // each input. Bound shared choices by their incumbent runs plus the
    // exchange. A sole supplier may grow to meet new upstream demand.
    private void repair() {
        if (variable < 0) {
            if (index < materials.size()) {
                if (slack[index].signum() < 0 && !materials.get(index).raw) request(index);
                index++;
                return;
            }
            if (pending.isEmpty()) {
                if (tail != null && tail.pending()) {
                    int r = tail.nextRow();
                    if (r >= 0 && slack[r].signum() < 0) enqueue(r);
                    return;
                }
                budget.note("stock_descent", "swaps=" + moved + "; releases=" + reductions + "; repairs=" + repairs);
                if (priceRaw && competingDebits > 0 && moved == 0 && repairs == 0 &&
                        (reductions == 0 || competingDebits == 1)) {
                    split = CountSplitRepair.open(materials, count, slack, budget);
                    if (split != null) {
                        if (reductions != 0) split.afterTrim();
                        return;
                    }
                }
                phase = Phase.DONE;
                return;
            }
            variable = take();
            if (slack[variable].signum() >= 0) { variable = -1; return; }
            other = variable;
            offer = suppliers[other];
        }
        if (offer == null) { phase = Phase.FAIL; return; }
        variable = offer.recipe;
        var n = offer.unit;
        steps = CheckedAmounts.ceilDiv(slack[other].negate(), n);
        if (suppliers[other].next != null) steps = steps.min(limit[variable].subtract(count[variable]));
        offer = offer.next;
        if (steps.signum() > 0) {
            repairs++;
            change(steps, Phase.FUND);
        }
    }

    private void change(BigInteger value, Phase next) {
        var n = count[variable].add(value);
        if (n.signum() < 0) { phase = Phase.FAIL; return; }
        long growth = CountViewFacts.words(n);
        if (limit[variable] != count[variable]) growth -= CountViewFacts.words(count[variable]);
        if (growth > 0 && !reserve(growth)) return;
        if (growth < 0) { budget.release(-growth); memory += growth; }
        count[variable] = n;
        delta = value;
        arc = inputs[variable];
        phase = next;
    }

    private void adjust() {
        if (arc != null) {
            int key = arc.row;
            slack[key] = CountBounds.addProduct(slack[key], arc.unit, delta);
            if (arc.unit.signum() < 0) {
                if (phase == Phase.REDUCE) wake = suppliers[key];
                if (phase == Phase.FUND && slack[key].signum() < 0 && !materials.get(key).raw) request(key);
            }
            if (wake == null) arc = arc.next;
            return;
        }
        switch (phase) {
            case RAISE -> { variable = other; change(steps.multiply(down).negate(), Phase.LOWER); }
            case LOWER -> phase = Phase.PAIR;
            case REDUCE -> { variable = -1; phase = Phase.TRIM; }
            case FUND -> { variable = slack[other].signum() >= 0 ? -1 : other; phase = Phase.REPAIR; }
            default -> throw new IllegalStateException("Unexpected phase " + phase);
        }
    }

    private void request(int key) {
        if (tail == null || !tail.deferred(supplier(key))) enqueue(key);
    }

    private void enqueue(int key) {
        pending.set(key);
    }

    private int take() {
        // Follow demand discovery order. A credit passed backwards
        // waits until the next sweep so adjacent changes coalesce.
        int n = pending.nextSetBit(sweep);
        if (n < 0) n = pending.nextSetBit(0);
        sweep = n + 1;
        pending.clear(n);
        return n;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) { phase = Phase.FAIL; return false; }
        memory += bytes;
        return true;
    }
    @Override public void close() {
        if (split != null) split.close();
        budget.release(memory);
        memory = 0;
    }
}
