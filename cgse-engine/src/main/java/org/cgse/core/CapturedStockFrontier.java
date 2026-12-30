// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import java.util.function.ToLongFunction;

import static org.cgse.core.StockLanes.*;

/**
 * Find an executable prefix in a fixed or a symbolic flow. A state
 * fits the relevant inventory into a word. Compile each deterministic
 * debit and credit only once. For the remaining alternative inputs, merge
 * equal remainders after each slot, before crediting any outputs. Thus even
 * mutually substitutable slots do not require a catalog of binding tuples.
 * An unrepresentable transition, an empty frontier or a declined reservation
 * returns control to the other strategies without a negative conclusion.
 */
final class CapturedStockFrontier<K> implements AutoCloseable {
    // The physical predecessor never changes. Only after a state has
    // been polled may we enqueue it again at its next unvisited price.
    private static final class State implements Comparable<State> {
        final long stock, rank;
        final State parent;
        final int entry;
        final BigInteger ordinal;
        long price;
        boolean replay;

        State(long stock, State parent, int entry, BigInteger ordinal, long rank, long price) {
            this.stock = stock;
            this.parent = parent;
            this.entry = entry;
            this.ordinal = ordinal;
            this.rank = rank;
            this.price = price;
        }

        @Override public int compareTo(State other) {
            int c = Long.compare(price, other.price);
            if (c == 0) c = Boolean.compare(replay, other.replay);
            return c == 0 ? Long.compare(other.rank, rank) : c;
        }
    }

    private static final class Options {
        final long[] debits;
        long keys;

        Options(int size) { debits = new long[size]; }
    }

    private static final class Arc {
        final int entry;
        final List<Options> choices = new ArrayList<>();
        long cost, credit, radixBits;
        long terms, tuples = 1;
        long floor, minimum, pool;
        int independent;

        Arc(int entry) { this.entry = entry; }

        boolean wide() { return terms > 0 && tuples > terms; }

        // Each slot borrows only what even the entire initial stock cannot
        // pay for that slot. This underestimates a shared terminal deficit.
        static long bound(long a, long b) {
            return a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b;
        }
    }

    private final List<CapturedCatalog.Entry<K>> entries;
    private final int size;
    private final IntUnaryOperator entryAt;
    private final StockLanes<K> lanes;
    private final long high, allowance;

    // Null caps are stock-only. An empty map permits any representable
    // terminal debit. Otherwise each key is bounded by the count proposal.
    record Funding<K>(Set<K> produced, Map<K, BigInteger> caps, boolean early, boolean checkStock) {}

    private long focus, coverage, finalStock;
    private StockOpening opening;
    private long deferred = Long.MAX_VALUE;
    private boolean scout;
    private long seen, shared, individual, preferred;
    private long terminal, required, held, canMake, floor;
    // Indexed by each output field's high bit. A fixed (no choices)
    // search has no use for the input exchange and reservation index.
    private static final long FIELD_BYTES = 544; // header and 63 long fields
    private long[] payments, lower;
    private long mandatory;

    private long best, charge, rank;
    private int pick;
    private boolean early, checkStock, completeProjection, stockExhausted;
    boolean stockExhausted() { return stockExhausted; }

    private long spent, started;
    private final PlanningBudget budget;
    private PriorityQueue<State> queue;
    private Set<Long> visited = new HashSet<>();
    private final List<CapturedFlowAllocation.Variant> path = new ArrayList<>();
    private Map<Long, BigInteger> current = new LinkedHashMap<>(), next = new LinkedHashMap<>();
    private Iterator<Map.Entry<Long, BigInteger>> remaining;
    private Map.Entry<Long, BigInteger> source;
    private State state, winning, paidGoal;

    private List<Arc> program = new ArrayList<>();
    private final List<GraphRecipe<K>> fixed;
    private int built;
    private Arc arc;
    private CapturedRecipe<K> recipe;
    private int rule, slot, candidate, output, reversed;
    private long memory, scratch, ordinalBytes, pathBytes;
    private boolean done;

    static <K> CapturedStockFrontier<K> fixed(List<GraphRecipe<K>> recipes, Set<K> keys, ToLongFunction<K> units,
            K target, long amount, Map<K, Long> stock, Set<K> external, Map<K, Long> seeds,
            boolean force, PlanningBudget budget) {
        return begin(List.of(), recipes, recipes.size(), i -> i, keys, units, target, amount, stock,
                null, external, seeds, force, budget, budget.remainingWork());
    }

    PlanStep steps() {
        if (!done || path.isEmpty()) return null;
        var ordered = new ArrayList<PlanStep>(path.size());
        for (var step : path) {
            budget.check();
            ordered.add(new PlanStep.Batch(fixed.get(step.entry()).id(), 1));
        }
        return new PlanStep.Sequence(ordered);
    }

    static <K> CapturedStockFrontier<K> begin(List<CapturedCatalog.Entry<K>> entries, int size,
            IntUnaryOperator entryAt, Set<K> keys, Map<K, Long> units, K target, long amount, Map<K, Long> stock,
            Set<K> external, Map<K, Long> seeds, boolean force, PlanningBudget budget, long left) {
        return begin(entries, size, entryAt, keys, units, target, amount, stock, null, external, seeds, force, budget, left);
    }

    static <K> CapturedStockFrontier<K> begin(List<CapturedCatalog.Entry<K>> entries, int size,
            IntUnaryOperator entryAt, Set<K> keys, Map<K, Long> units, K target, long amount, Map<K, Long> stock,
            Funding<K> funding, Set<K> external, Map<K, Long> seeds, boolean force, PlanningBudget budget, long left) {
        return begin(entries, null, size, entryAt, keys, k -> units.getOrDefault(k, 1L),
                target, amount, stock, funding, external, seeds, force, budget, left);
    }

    private static <K> CapturedStockFrontier<K> begin(List<CapturedCatalog.Entry<K>> entries, List<GraphRecipe<K>> fixed,
            int size, IntUnaryOperator entryAt, Set<K> keys, ToLongFunction<K> units, K target, long amount, Map<K, Long> stock,
            Funding<K> funding, Set<K> external, Map<K, Long> seeds, boolean force, PlanningBudget budget, long left) {
        if (width(keys.size()) == 0) return null;
        long allowance = Math.min(left, budget.remainingWork() / 8);
        if (allowance <= keys.size()) return null;
        long bytes = workspace(keys.size(), funding != null && funding.caps != null)
                + (fixed == null ? FIELD_BYTES : StockOpening.BYTES);
        if (!budget.tryReserve(bytes)) return null;
        boolean accepted = false;
        try {
            var lanes = new StockLanes<>(stock, external, funding == null ? null : funding.produced, budget);
            if (!lanes.encode(keys, units, target, amount, force, seeds, funding == null ? null : funding.caps))
                return null;
            var result = new CapturedStockFrontier<>(entries, fixed, size, entryAt, lanes, budget, allowance, bytes);
            if (lanes.credit != 0) {
                result.early = funding.early;
                result.checkStock = funding.early || funding.checkStock;
                result.completeProjection = result.checkStock && size == entries.size() && seeds.isEmpty()
                        && (!force || PlanningInventory.exactAmount(stock, target).signum() == 0);
            }
            accepted = true;
            return result;
        } finally {
            if (!accepted) budget.release(bytes);
        }
    }

    private CapturedStockFrontier(List<CapturedCatalog.Entry<K>> entries, List<GraphRecipe<K>> fixed,
            int size, IntUnaryOperator entryAt, StockLanes<K> lanes, PlanningBudget budget, long allowance, long bytes) {
        this.entries = entries;
        this.fixed = fixed;
        this.payments = fixed == null ? new long[Long.SIZE - 1] : null;
        if (fixed != null) opening = new StockOpening(lanes, budget);
        this.size = size;
        this.entryAt = entryAt;
        this.lanes = lanes;
        high = lanes.high;
        shared = high ^ atLeast(0, lanes.goal, high);
        this.budget = budget;
        this.allowance = allowance;
        memory = bytes;

        queue = new PriorityQueue<>();
        visited.add(lanes.initial);
    }

    boolean assembling() { return winning != null; }

    boolean step() {
        started = budget.threadSearchWork();
        try { return advance(); }
        finally { spent += budget.threadSearchWork() - started; }
    }

    private boolean advance() {
        for (int i = 0; i < 32 && !done; i++) {
            if (winning == null && spent + budget.threadSearchWork() - started >= allowance) {
                if (paidGoal == null || early && !stockExhausted) return finish("yield");
                accept(paidGoal);
            }
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (winning != null) assemble();
            else if (built < size) compile();
            else if (state == null) open();
            else if (rule == program.size() && arc == null) poll();
            else if (arc == null) start(program.get(rule++));
            else if (source == null) nextPrefix();
            else debit();
        }
        return done;
    }

    private void assemble() {
        if (winning.parent != null) {
            path.add(new CapturedFlowAllocation.Variant(winning.entry, winning.ordinal, BigInteger.ONE));
            pathBytes += 160 + ordinalBytes;
            winning = winning.parent;
        } else if (reversed < path.size() / 2) {
            Collections.swap(path, reversed, path.size() - 1 - reversed);
            reversed++;
        } else finish("witness");
    }

    private void poll() {
        if (deferred != Long.MAX_VALUE && (paidGoal == null || deferred < paidGoal.price)) {
            state.replay = deferred == state.price;
            state.price = deferred;
            queue.add(state);
        }
        deferred = Long.MAX_VALUE;
        state = queue.poll();
        if (state == null && paidGoal == null) {
            finish("exhausted");
            return;
        }
        if (state == null || state.price > 0) {
            // A covered zero-price tier represents every stock execution
            // up to exchange of private inputs. Include deferred bindings
            // before allowing a refill to skip the ordinary stock recheck.
            if (completeProjection && program.size() == entries.size()) {
                // This includes an empty tier proved by the opening bound.
                stockExhausted = true;
                completeProjection = false;
                budget.note("flow_frontier", "stock_covered_before_credit; states=" + visited.size());
            }
            if (early && !stockExhausted) {
                finish("partial_stock");
                return;
            }
            if (paidGoal != null && (state == null || state.price >= paidGoal.price)) {
                accept(paidGoal);
                return;
            }
        }
        // Only one slot ever touches a private key. Its payment remains
        // possible whichever earlier options this firing has chosen.
        preferred = (atLeast(lanes.spendable(state.stock), individual, high) & seen & ~shared)
                | Long.MIN_VALUE;
        rule = 0;
    }

    private void start(Arc op) {
        if (state.replay && !op.wide()) return;
        long rest = difference(state.stock, op.cost, high);
        if (rest < 0) return;
        if (op.choices.isEmpty()) {
            arc = op;
            publish(rest, BigInteger.ZERO);
            arc = null;
            return;
        }
        held = op.wide() && lanes.target(op.credit) == 0 && lanes.target(state.stock) < lanes.target(lanes.goal)
                ? hold(op, state.stock) : 0;
        if (held != 0 && (rest = difference(rest, held, high)) < 0) return;
        if (checkStock && op.wide()) {
            long nextPrice = bound(op, rest, 0);
            if (nextPrice > state.price) {
                deferred = Math.min(deferred, nextPrice);
                return;
            }
        }
        arc = op;
        scout = !state.replay && op.wide();
        current.clear();
        next.clear();
        current.put(rest, BigInteger.ZERO);
        remaining = current.entrySet().iterator();
        source = null;
        slot = 0;
    }

    private long bound(Arc op, long left, long optimistic) {
        long live = optimistic | (high ^ atLeast(0, lanes.spendable(left), high));
        int shortfall = op.independent - Long.bitCount(op.pool & live);
        return Arc.bound(Math.max(op.floor, shortfall), debt(left));
    }

    // A missing fixed input needs at least one producer. Assume all
    // producible resources are abundant and charge only unavoidable raw
    // payments. Minimize over producers of the same material, then take
    // a maximum (one firing may cover several missing materials).
    private void open() {
        if (opening != null && opening.pending()) {
            if (rule < program.size()) {
                Arc op = program.get(rule++);
                opening.supplier(op.cost, op.credit);
            } else {
                memory += opening.closeIngredient();
                rule = 0;
            }
            return;
        }
        if (lower == null && payments != null) {
            terminal = expand(high ^ canMake, high);
            required = payments[lanes.targetBit()];
            if (completeProjection && program.size() == entries.size() && budget.tryReserve(FIELD_BYTES)) {
                memory += FIELD_BYTES;
                mandatory = (1L << lanes.targetBit()) | (canMake & ~atLeast(lanes.initial, required, high));
                lower = new long[Long.SIZE - 1];
                java.util.Arrays.fill(lower, Long.MAX_VALUE);
            }
        }
        if (lower != null) {
            if (rule < program.size()) {
                priceProducer(program.get(rule++));
                return;
            }
            for (long value : lower) if (value < Long.MAX_VALUE) floor = Math.max(floor, value);
            lower = null;
            budget.release(FIELD_BYTES);
            memory -= FIELD_BYTES;
        }
        queue.add(new State(lanes.initial, null, -1, BigInteger.ZERO, 0, floor));
        poll();
    }

    private void priceProducer(Arc op) {
        long covers = mandatory & ~atLeast(0, op.credit, high);
        if (covers == 0) return;
        long claim = lanes.target(op.credit) == 0 ? hold(op, lanes.initial) : 0;
        long left = difference(lanes.initial, op.cost & terminal, high);
        if (left < 0 || (left = difference(left, claim, high)) < 0) return;
        long price = bound(op, left, canMake);
        for (; covers != 0; covers &= covers - 1) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            int i = Long.numberOfTrailingZeros(covers);
            lower[i] = Math.min(lower[i], price);
        }
    }

    private void nextPrefix() {
        if (remaining.hasNext()) {
            source = remaining.next();
            candidate = 0;
            best = -1;
        } else if (next.isEmpty()) arc = null;
        else {
            var old = current;
            current = next;
            next = old;
            next.clear();
            remaining = current.entrySet().iterator();
            slot++;
        }
    }

    // If the target is still missing, some later target producer must
    // run. Intersect the deterministic payments of every such producer.
    // A missing intermediate must also be produced. Its own common
    // payment may overlap the first, so take the maximum, not the sum.
    private long hold(Arc op, long stock) {
        long need = required & terminal;
        long absent = (~atLeast(stock, required, high) & atLeast(0, op.credit, high)) & canMake;
        for (; absent != 0; absent &= absent - 1) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            need = lanes.maximum(need, payments[Long.numberOfTrailingZeros(absent)] & terminal);
        }
        return need;
    }

    private long cost() {
        var in = recipe.inputs().get(slot);
        var option = in.candidates().get(candidate);
        if (option.configuration() || option.reusable() || option.remaining() != null || option.family() != null ||
                in.multiplier() <= 0 || recipe.mixed(in) && in.multiplier() > 1 && in.candidates().size() > 1)
            return unsupported();
        var item = option.stack();
        if (item.amount() <= 0 || item.amount() > Long.MAX_VALUE / in.multiplier()) return unsupported();
        long amount = item.amount() * in.multiplier();
        long price = lanes.pack(item.what(), amount);
        if (price >= 0) {
            long mark = high ^ atLeast(0, price, high);
            individual |= price;
            shared |= seen & mark;
            seen |= mark;
        } else if (completeProjection && !lanes.unavailable(item.what(), amount)) return unsupported();
        return price;
    }

    private long unsupported() {
        completeProjection = false;
        return -1;
    }

    private void add(Arc op) {
        long makes = high ^ atLeast(0, op.credit, high);
        shared |= makes;
        if (payments != null) {
            for (long set = makes; set != 0; set &= set - 1) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                int i = Long.numberOfTrailingZeros(set);
                payments[i] = (canMake & (1L << i)) == 0 ? op.cost : lanes.minimum(payments[i], op.cost);
            }
            canMake |= makes;
        }
        program.add(op);
        ordinalBytes = Math.max(ordinalBytes, (op.radixBits + 7) / 8);
        coverage = lanes.maximum(op.cost, coverage);
        if (opening != null) opening.observe(op.cost, op.credit);
        if (lanes.target(op.credit) > 0) focus = lanes.maximum(op.cost, focus);
    }

    // On a prefix requiring a new debit, return to its parent when
    // lower-price alternatives have been tried. One continuation per
    // state suffices even for many incompatible alternative slots.
    private boolean defer(long stock) {
        if (!checkStock || !arc.wide()) return false;
        long cost = debt(stock);
        if (cost <= state.price) return false;
        deferred = Math.min(deferred, cost);
        return true;
    }

    private long debt(long stock) {
        return checkStock ? lanes.debt(stock) : 0;
    }

    // Compare output, then payable fixed inputs of final steps and
    // finally the rest of the graph. Exclude all unspent loan amounts.
    private long priority(long balance) {
        long real = lanes.spendable(balance);
        long base = lanes.size() + 1L;
        long ready = atLeast(real, focus, high);
        long score = lanes.target(real) * base + Long.bitCount(ready);
        // Competing slot bindings use other rows' inputs as tie breakers.
        // A fixed flow has no such decision. Rewarding idle intermediate
        // stock here can distract it from producing the requested item.
        if (fixed != null) return score;
        long partial = high & ~ready & ~atLeast(0, real, high);
        score = score * base + Long.bitCount(partial);
        return score * base + Long.bitCount(atLeast(real, coverage, high));
    }

    private void compile() {
        if (fixed != null) {
            if (!reserve(208)) return;
            var op = new Arc(built);
            var definition = fixed.get(built++);
            if (definition.batchSensitiveInputs()) return;
            op.cost = lanes.pack(definition.inputs());
            op.credit = lanes.pack(definition.outputs());
            if (op.cost >= 0 && op.credit >= 0) add(op);
            return;
        }
        if (arc == null) {
            if (!reserve(208)) return;
            arc = new Arc(entryAt.applyAsInt(built));
            recipe = entries.get(arc.entry).recipe();
            slot = candidate = output = 0;
        } else if (slot < recipe.inputs().size()) {
            int n = recipe.inputs().get(slot).candidates().size();
            if (n == 0) arc.cost = -1;
            else if (n == 1) {
                long price = cost();
                arc.cost = price < 0 ? -1 : sum(arc.cost, price, high);
                slot++;
            } else {
                if (candidate == 0) {
                    if (!reserve(64L + 8L * n)) return;
                    arc.choices.add(new Options(n));
                    arc.minimum = Long.MAX_VALUE;
                    arc.radixBits += Integer.SIZE - Integer.numberOfLeadingZeros(n - 1);
                    arc.terms += n;
                    arc.tuples = arc.tuples > Long.MAX_VALUE / n ? Long.MAX_VALUE : arc.tuples * n;
                }
                long option = cost();
                var options = arc.choices.get(arc.choices.size() - 1);
                options.debits[candidate] = option;
                if (option >= 0) options.keys |= marker(option);
                if (checkStock && arc.minimum > 0) {
                    long paid = option < 0 ? -1 : difference(lanes.initial, option, high);
                    arc.minimum = Math.min(arc.minimum, paid < 0 ? 0 : debt(paid));
                }
                if (++candidate == n) {
                    // A set of slots with pairwise disjoint payment keys.
                    // Each must use a different nonempty field or borrow
                    // at least one unit. Ignore slots with a free option.
                    if ((options.keys & (arc.pool | Long.MIN_VALUE)) == 0) {
                        arc.pool |= options.keys;
                        arc.independent++;
                    }
                    if (checkStock) arc.floor = Arc.bound(arc.floor, arc.minimum);
                    candidate = 0;
                    slot++;
                }
            }
        } else if (output < recipe.outputs().size()) {
            var item = recipe.outputs().get(output++);
            long amount = lanes.pack(item.what(), item.amount());
            arc.credit = amount < 0 ? -1 : sum(arc.credit, amount, high);
        } else {
            add(arc);
            arc = null;
        }
        if (arc == null || arc.cost < 0 || arc.credit < 0) {
            arc = null;
            built++;
        }
    }

    // The sign bit is outside the packed inventory. Here it denotes
    // an external input, always available without a physical debit.
    private long marker(long price) {
        return price == 0 ? Long.MIN_VALUE : high ^ atLeast(0, price, high);
    }

    private void debit() {
        var slotData = arc.choices.get(slot);
        long[] options = slotData.debits;
        int digit = candidate++;
        long price = options[digit];
        BigInteger ordinal = source.getValue();
        long after = price < 0 ? -1 : difference(source.getKey(), price, high);
        if (candidate == options.length) source = null;
        if ((slotData.keys & preferred) != 0) {
            // Pull a private terminal payment forward. If the suffix
            // used that copy, it can take the saved alternative instead.
            if (after < 0 || (marker(price) & preferred) == 0) return;
            source = null;
        } else if (scout) {
            if (after >= 0 && after != best) {
                if (best >= 0) deferred = state.price;
                long due = debt(after);
                long score = priority(after);
                if (best < 0 || due < charge || due == charge && score > rank) {
                    best = after;
                    pick = digit;
                    charge = due;
                    rank = score;
                }
            }
            if (source != null || best < 0) return;
            after = best;
            digit = pick;
        }
        if (after < 0 || slot + 1 < arc.choices.size() && defer(after)) return;
        // A compact stock does not imply a compact mixed-radix slot index.
        ordinal = ordinal.multiply(BigInteger.valueOf(options.length)).add(BigInteger.valueOf(digit));
        if (slot + 1 == arc.choices.size()) {
            publish(after + held, ordinal);
            return;
        }
        if (next.containsKey(after)) return;
        // Both remainder tables keep their high-water capacities.
        long needed = (next.size() + 1L) * (384 + 2 * ordinalBytes);
        if (needed > scratch) {
            if (!reserve(needed - scratch)) return;
            scratch = needed;
        }
        next.put(after, ordinal);
    }

    // Until the target is supplied we must still pay the common raw
    // inputs of a final firing. Count borrowed units after that payment.
    private long future(long balance) {
        if (!checkStock) return 0;
        if (lanes.target(balance) < lanes.target(lanes.goal)) {
            long after = difference(balance, required & terminal, high);
            if (after >= 0) balance = after;
        }
        return Math.max(floor, debt(balance));
    }

    private void publish(long rest, BigInteger ordinal) {
        long balance = sum(rest, arc.credit, high);
        if (balance < 0) {
            completeProjection = false;
            return;
        }
        if (!visited.contains(balance) && reserve(320L + ordinalBytes)) {
            visited.add(balance);
            long score = priority(balance);
            if (opening != null) score = opening.rank(score, state.stock, arc.cost, arc.credit, balance, coverage);
            var child = new State(balance, state, arc.entry, ordinal, score, future(balance));
            if (difference(balance, lanes.goal, high) >= 0) {
                if (child.price <= state.price) accept(child);
                else if (paidGoal == null || child.price < paidGoal.price) paidGoal = child;
            } else queue.add(child);
        }
    }

    private void accept(State goal) {
        winning = goal;
        finalStock = goal.stock;
    }

    Map<K, BigInteger> refill() { return lanes.refill(finalStock); }

    private static long workspace(int keys, boolean funding) {
        // Lane table and, when applicable, the exact BigInteger bill.
        return 2048L + (funding ? 448L : 256L) * keys;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) {
            finish("memory");
            return false;
        }
        memory += bytes;
        return true;
    }

    private boolean finish(String reason) {
        budget.note("flow_frontier", reason + "; states=" + visited.size() +
                "; work=" + (spent + budget.threadSearchWork() - started));
        // Keep only the immutable steps through assembly and physical replay.
        // In particular, a successful walk must not pin every discarded state.
        opening = null;
        payments = lower = null;
        program = null;
        arc = null;
        queue = null;
        visited = null;
        state = winning = paidGoal = null;
        current = next = null;
        source = null;
        remaining = null;
        long keep = workspace(lanes.size(), lanes.credit != 0) + pathBytes;
        budget.release(memory - keep);
        memory = keep;
        done = true;
        return true;
    }

    long work() { return spent; }

    List<CapturedFlowAllocation.Variant> path() { return done ? Collections.unmodifiableList(path) : List.of(); }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
