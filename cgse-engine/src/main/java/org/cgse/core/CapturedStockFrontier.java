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
    private static class State implements Comparable<State> {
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

        long progress() { return 0; }
        long covered() { return 0; }

        @Override public int compareTo(State other) {
            int c = Long.compare(price, other.price);
            if (c == 0) c = Boolean.compare(replay, other.replay);
            // Spending a starter can be necessary to increase it.
            if (c == 0) c = Long.compare(other.progress(), progress());
            if (c == 0) c = Long.compare(other.covered(), covered());
            return c == 0 ? Long.compare(other.rank, rank) : c;
        }
    }

    /** Only the projected sink search retains a productive ancestor. */
    private static final class Delivery extends State {
        final Delivery crest;
        final long covered, repeats;

        Delivery(long stock, Delivery parent, int entry, BigInteger ordinal, long rank, long price,
                 long covered, long repeats) {
            super(stock, parent, entry, ordinal, rank, price);
            this.covered = covered;
            this.repeats = repeats;
            crest = parent != null && parent.progress() >= covered ? parent.crest : this;
        }

        @Override long progress() { return crest.covered; }
        @Override long covered() { return covered; }
    }

    private static final class Options {
        final long[] debits;
        // One payment per lane. A repeated key keeps the original width.
        long keys, thresholds;

        Options(int size) { debits = new long[size]; }
    }

    private static final class Arc {
        final int entry;
        final List<Options> choices = new ArrayList<>();
        long cost, credit, radixBits, uses;
        int arity, branching;
        long floor, minimum, pool;
        int independent;
        boolean nonexpanding;

        Arc(int entry) { this.entry = entry; }

        // For non-singleton slots the product of their widths exceeds
        // the sum exactly for three or more slots, or two with at least
        // one wider than binary. Track this without forming the product.
        static int extend(int width, int count) {
            return width > 2 ? width : width + (count == 2 ? 1 : 2);
        }

        boolean wide() { return arity > 2; }
        boolean manyChoices() { return branching > 2; }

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
    private final long high;

    // Null caps are stock-only. An empty map permits any representable
    // terminal debit. Otherwise each key is bounded by the count proposal.
    record Funding<K>(Set<K> produced, Map<K, BigInteger> caps, boolean early) {}

    private long focus, coverage, terminalOptions, finalStock;
    private StockOpening opening;
    private long deferred = Long.MAX_VALUE;
    private boolean scout;
    private int widthScore = -1;
    private long payableStock;
    private long seen, shared, individual, preferred;
    private long terminal, required, held, canMake, floor;
    private StockTransitions transitions;
    private long delivery, beforeDelivery, suppliers, maximum;
    private long bestYield, bestPrice = 1;
    private boolean postpone, stagePayments;
    private int untilStable;
    // Indexed by each output field's high bit. A fixed (no choices)
    // search has no use for the input exchange and reservation index.
    private static final long FIELD_BYTES = 544; // header and 63 long fields
    private long[] payments, lower;
    private long mandatory;

    private long best, charge, rank;
    private int pick, toolIndex = -1;
    private long toolCost;
    private boolean early, priceDebt, completeProjection, stockExhausted;
    boolean stockExhausted() { return stockExhausted; }
    boolean meteredExhausted() { return lanes.meter != 0 && stockExhausted; }

    // A separate stock proof is already published. This local priority
    // cannot certify stock, a specific invoice or its optimality.
    private boolean rankRefill;
    void afterStockProof() {
        rankRefill = true;
        // A sibling may finish the stock proof after this walk has
        // already opened. Tighten priorities for future payments only.
        if (built == size && payments != null) priceDeliveries();
    }

    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private final PlanningBudget budget;
    private PriorityQueue<State> queue;
    private Set<Long> visited = new HashSet<>();
    private final List<CapturedFlowAllocation.Variant> path = new ArrayList<>();
    private Map<Long, BigInteger> current = new LinkedHashMap<>(), next = new LinkedHashMap<>();
    private Iterator<Map.Entry<Long, BigInteger>> remaining;
    private Map.Entry<Long, BigInteger> source;
    private State state, winning, paidGoal, periodStart;
    private int periodEnd;
    private BigInteger copies;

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
                null, external, seeds, force, budget);
    }

    // Unproduced inputs taken in fixed proportions form one lot.
    // The normalized outstanding debt is monotone in lots consumed,
    // even when some keys are prepaid. A least-price settled goal
    // therefore minimizes each of these raw purchases separately.
    // Do not use incomplete coverage to certify a minimum.
    static <K> CapturedStockFrontier<K> priced(GraphCompiler<K> compiler, K target, long amount,
                                               Map<K, Long> stock, PlanningBudget budget) {
        int products = compiler.productCount();
        var recipes = compiler.catalog();
        if (width(products + 1) == 0 ||
                PlanningInventory.exactAmount(stock, target).signum() != 0) return null;
        long bytes = 512L + products * 256L;
        if (!budget.tryReserve(bytes)) return null;
        try {
            var units = new LinkedHashMap<K, Long>();
            var produced = new HashSet<K>();
            long terms = 0, delivery = Long.MAX_VALUE;
            for (var recipe : recipes) {
                budget.compilationCheck();
                if (recipe.batchSensitiveInputs() || recipe.inputs().containsKey(target)) return null;
                terms += (long) recipe.inputs().size() + recipe.outputs().size();
                delivery = Math.min(delivery, recipe.outputs().getOrDefault(target, Long.MAX_VALUE));
                for (var t : recipe.outputs().entrySet()) {
                    budget.compilationCheck();
                    produced.add(t.getKey());
                    if (produced.size() > products) return null;
                    units.merge(t.getKey(), t.getValue(), CheckedAmounts::commonUnit);
                }
            }
            // Leave large repeated production to the count model.
            if (!produced.contains(target) || (amount - 1) / delivery >= terms) return null;
            // Every nonempty raw row must be a multiple of one lot.
            // The column gcds so far are a multiple too, so the reduced
            // old:new ratio must agree across the entire support. This
            // needs neither a second input pass nor cross-products.
            for (var recipe : recipes) {
                int rawKeys = units.size() - produced.size(), seen = 0;
                long earlier = 0, incoming = 0;
                for (var t : recipe.inputs().entrySet()) {
                    budget.compilationCheck();
                    var key = t.getKey();
                    Long old = units.get(key);
                    long n = t.getValue();
                    if (old == null) {
                        if (rawKeys != 0 || units.size() == Long.SIZE - 1 || !budget.tryReserve(256)) return null;
                        bytes += 256;
                        units.put(key, n);
                    } else {
                        long gcd = CheckedAmounts.commonUnit(old, n);
                        if (!produced.contains(key)) {
                            if (++seen == 1) { earlier = old / gcd; incoming = n / gcd; }
                            else if (earlier != old / gcd || incoming != n / gcd) return null;
                        }
                        units.put(key, gcd);
                    }
                }
                if (seen != 0 && seen != rawKeys) return null;
            }
            if (units.size() == produced.size()) return null;
            return begin(List.of(), recipes, recipes.size(), i -> i, units.keySet(), units::get,
                    target, amount, stock, new Funding<>(produced, Map.of(), true),
                    Set.of(), Map.of(), true, budget);
        } finally {
            budget.release(bytes);
        }
    }

    /**
     * Stock-only search for a first delivery. Every action spends a common
     * finite input. Other raw debits can be unrelated, so the one-lot
     * pricing proof need not apply. Before the first receipt of the target
     * it cannot be consumed. For multiple deliveries use a proven
     * firing bound to represent every reachable intermediate stock.
     */
    static <K> CapturedStockFrontier<K> metered(GraphCompiler<K> compiler, K target, long amount,
                                                Map<K, Long> stock, PlanningBudget budget) {
        var recipes = compiler.catalog();
        int products = compiler.productCount();
        if (recipes.isEmpty() || recipes.size() > Long.SIZE || products >= Long.SIZE - 1 ||
                stock.isEmpty() || PlanningInventory.exactAmount(stock, target).signum() != 0) return null;
        long bytes = workspace(products, false) + StockTransitions.BYTES;
        if (!budget.tryReserveSpare(bytes)) return null;
        boolean accepted = false;
        try {
            // Only ordinary physical rows from this whole compiler can
            // certify exhaustion. Overflow in publish() invalidates it.
            boolean complete = compiler.mode() == GraphMode.FULL &&
                    compiler.catalog() == compiler.verificationCatalog();
            var spans = new LinkedHashMap<K, StockLanes.Demand>();
            int row = 0;
            boolean repeated = false;
            for (var recipe : recipes) {
                if (recipe.batchSensitiveInputs()) return null;
                repeated |= recipe.outputs().getOrDefault(target, Long.MAX_VALUE) < amount;
                complete &= recipe.configurationInputs().isEmpty() && recipe.reusableInputs().isEmpty();
                row++;
                boolean common = false;
                for (int side = 0; side < 2; side++) {
                    var ports = side == 0 ? recipe.inputs() : recipe.outputs();
                    for (var e : ports.entrySet()) {
                        budget.compilationCheck();
                        var key = e.getKey();
                        var span = spans.get(key);
                        if (span == null) {
                            if (spans.size() >= products) {
                                if (spans.size() == Long.SIZE - 1 || !budget.tryReserveSpare(256)) return null;
                                bytes += 256;
                            }
                            spans.put(key, span = new StockLanes.Demand());
                        }
                        span.observe(e.getValue(), side == 0);
                        if (side == 0) span.minDebit = Math.min(span.minDebit, e.getValue());
                        else span.maxGain = Math.max(span.maxGain, e.getValue() - recipe.inputs().getOrDefault(key, 0L));
                        if (side == 0 && span.payments == row && compiler.producers(key).isEmpty() &&
                                stock.getOrDefault(key, 0L) > 0) common = true;
                    }
                    if (!common) return null;
                }
            }
            var lanes = new StockLanes<>(stock, Set.of(), null, budget);
            BigInteger limit = null;
            if (repeated) {
                if (!complete) return null;
                for (var item : spans.entrySet()) {
                    budget.compilationCheck();
                    var span = item.getValue();
                    if (span.payments != row || span.produced) continue;
                    var max = PlanningInventory.exactAmount(stock, item.getKey())
                            .divide(BigInteger.valueOf(span.minDebit));
                    limit = limit == null ? max : limit.min(max);
                }
                if (limit == null) return null;
            }
            if (!lanes.encodeStock(spans, target, amount, row, limit)) return null;
            var result = new CapturedStockFrontier<>(List.of(), recipes, row, i -> i, lanes, budget, bytes);
            result.transitions = new StockTransitions(lanes.high, budget);
            result.completeProjection = complete;
            accepted = true;
            return result;
        } finally {
            if (!accepted) budget.release(bytes);
        }
    }

    PlanStep steps() {
        if (!done || path.isEmpty()) return null;
        var ordered = new ArrayList<PlanStep>(path.size());
        for (int i = 0; i < path.size();) {
            budget.check();
            int entry = path.get(i).entry();
            int first = i++;
            // Merge only on the original priced path. Preserve physical
            // unit firings for all stock-only searches.
            while (priceDebt && i < path.size() && path.get(i).entry() == entry) {
                budget.check();
                i++;
            }
            ordered.add(new PlanStep.Batch(fixed.get(entry).id(), i - first));
        }
        return priceDebt && ordered.size() == 1 ? ordered.get(0) : new PlanStep.Sequence(ordered);
    }

    static <K> CapturedStockFrontier<K> begin(List<CapturedCatalog.Entry<K>> entries, int size,
            IntUnaryOperator entryAt, Set<K> keys, Map<K, Long> units, K target, long amount, Map<K, Long> stock,
            Set<K> external, Map<K, Long> seeds, boolean force, PlanningBudget budget) {
        return begin(entries, size, entryAt, keys, units, target, amount, stock, null, external, seeds, force, budget);
    }

    static <K> CapturedStockFrontier<K> begin(List<CapturedCatalog.Entry<K>> entries, int size,
            IntUnaryOperator entryAt, Set<K> keys, Map<K, Long> units, K target, long amount, Map<K, Long> stock,
            Funding<K> funding, Set<K> external, Map<K, Long> seeds, boolean force, PlanningBudget budget) {
        return begin(entries, null, size, entryAt, keys, k -> units.getOrDefault(k, 1L),
                target, amount, stock, funding, external, seeds, force, budget);
    }

    private static <K> CapturedStockFrontier<K> begin(List<CapturedCatalog.Entry<K>> entries, List<GraphRecipe<K>> fixed,
            int size, IntUnaryOperator entryAt, Set<K> keys, ToLongFunction<K> units, K target, long amount, Map<K, Long> stock,
            Funding<K> funding, Set<K> external, Map<K, Long> seeds, boolean force, PlanningBudget budget) {
        if (width(keys.size()) == 0) return null;
        long bytes = workspace(keys.size(), funding != null && funding.caps != null)
                + (fixed == null ? FIELD_BYTES : StockOpening.BYTES);
        if (!budget.tryReserve(bytes)) return null;
        boolean accepted = false;
        try {
            var lanes = new StockLanes<>(stock, external, funding == null ? null : funding.produced, budget);
            if (!lanes.encode(keys, units, target, amount, force, seeds, funding == null ? null : funding.caps))
                return null;
            var result = new CapturedStockFrontier<>(entries, fixed, size, entryAt, lanes, budget, bytes);
            // Excluding the zero-payment tier does not make all paid
            // paths equivalent. Keep ranking by debt whenever credit exists.
            result.priceDebt = lanes.credit != 0;
            result.early = result.priceDebt && funding.early;
            // A fixed catalog also covers stock when all raw lanes are
            // full. In that case there is no higher price tier to enter.
            result.completeProjection = (fixed != null && funding != null || result.priceDebt && size == entries.size()) &&
                    seeds.isEmpty() && (!force || PlanningInventory.exactAmount(stock, target).signum() == 0);
            accepted = true;
            return result;
        } finally {
            if (!accepted) budget.release(bytes);
        }
    }

    private CapturedStockFrontier(List<CapturedCatalog.Entry<K>> entries, List<GraphRecipe<K>> fixed,
            int size, IntUnaryOperator entryAt, StockLanes<K> lanes, PlanningBudget budget, long bytes) {
        this.entries = entries;
        this.fixed = fixed;
        this.payments = fixed == null ? new long[Long.SIZE - 1] : null;
        if (fixed != null && lanes.meter == 0) opening = new StockOpening(lanes, budget);
        this.size = size;
        this.entryAt = entryAt;
        this.lanes = lanes;
        high = lanes.high;
        shared = high ^ atLeast(0, lanes.goal, high);
        this.budget = budget;
        memory = bytes;

        if (fixed != null && lanes.credit != 0 && size <= Long.SIZE && budget.tryReserve(StockTransitions.BYTES)) {
            memory += StockTransitions.BYTES;
            transitions = new StockTransitions(high, budget);
        }
        queue = new PriorityQueue<>();
        visited.add(lanes.initial);
    }

    boolean assembling() { return winning != null; }

    boolean step() {
        try (var visit = service.enter(budget)) { return advance(); }
    }

    private boolean advance() {
        for (int i = 0; i < 32 && !done; i++) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (winning != null) assemble();
            else if (built < size) compile();
            else if (state == null) open();
            else if (transitions != null) chooseTransition();
            else if (rule == program.size() && arc == null) poll();
            else if (arc == null) start(program.get(rule++));
            else if (widthScore >= 0) checkWidth();
            else if (source == null) nextPrefix();
            else debit();
        }
        return done;
    }

    private void assemble() {
        if (winning.parent != null) {
            // Trace backwards once, marking the head of a repeated word.
            if (winning instanceof Delivery step && step.repeats > 1) {
                periodStart = ((Delivery) step.parent).crest;
                periodEnd = path.size();
                copies = BigInteger.valueOf(step.repeats);
            }
            int width = winning.parent == periodStart ? path.size() - periodEnd + 1 : 0;
            path.add(new CapturedFlowAllocation.Variant(winning.entry, winning.ordinal,
                    periodStart == null ? BigInteger.ONE : copies, width));
            if (width > 0) periodStart = null;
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
        if (state == null || state.price > 0) {
            // A covered zero-price tier represents every stock execution
            // up to exchange of private inputs. Include deferred bindings
            // before allowing a refill to skip the ordinary stock recheck.
            if (completeProjection && program.size() == size &&
                    (fixed != null || state != null || paidGoal != null)) {
                // This includes an empty tier proved by the opening bound.
                stockExhausted = true;
                completeProjection = false;
                budget.note("flow_frontier", "stock_covered_before_credit; states=" + explored());
            }
            if (state == null && paidGoal == null) {
                finish("exhausted");
                return;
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
        postpone = beforeDelivery != 0 && lanes.target(state.stock) == lanes.target(lanes.initial) &&
                difference(state.stock, beforeDelivery, high) < 0;
        preferred = (atLeast(lanes.spendable(state.stock), individual, high) & seen & ~shared)
                | Long.MIN_VALUE;
        rule = 0;
        if (transitions != null) transitions.reset(lanes.targetBit());
    }

    private void chooseTransition() {
        int index = transitions.next();
        if (index < 0) { poll(); return; }
        var op = program.get(index);
        if (transitions.enabled(index, state.stock, op.cost, op.credit)) start(op);
    }

    private void start(Arc op) {
        if (state.replay && !op.wide()) return;
        if (postpone && (suppliers & ~atLeast(0, op.credit, high)) == 0) return;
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
        if (priceDebt && op.wide()) {
            long nextPrice = bound(op, rest, 0);
            if (nextPrice > state.price) {
                deferred = Math.min(deferred, nextPrice);
                return;
            }
        }
        arc = op;
        // Only skip the speculative pass on an independently budgeted
        // stock turn. Keep the paid search's first bill and replay order.
        boolean stockPass = !priceDebt || early && fixed == null && state.price == 0;
        scout = !state.replay && (stockPass ? op.manyChoices() : op.wide());
        if (scout && stockPass) {
            widthScore = 0;
            payableStock = lanes.spendable(rest);
        }
        current.clear();
        next.clear();
        current.put(rest, BigInteger.ZERO);
        remaining = current.entrySet().iterator();
        source = null;
        slot = 0;
    }

    // Only the same-tier alternatives compete for this prefix. The
    // ordinary debit path retains every original digit and paid replay.
    private void checkWidth() {
        var digit = arc.choices.get(slot++);
        if ((digit.keys & preferred) == 0) {
            int choices = digit.thresholds < 0 ? digit.debits.length :
                    Long.bitCount(digit.keys & atLeast(payableStock, digit.thresholds, high));
            if (choices > 1) widthScore = Arc.extend(widthScore, choices);
        }
        if (widthScore > 2 || slot == arc.choices.size()) {
            scout = widthScore > 2;
            widthScore = -1;
            slot = 0;
        }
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
        if (lower == null && payments != null && untilStable == 0) {
            terminal = expand(high ^ canMake, high);
            required = payments[lanes.targetBit()];
            long due = lanes.target(lanes.goal) - lanes.target(lanes.initial);
            if (rankRefill) priceDeliveries();
            if (delivery > 0 && due > delivery && required != 0 && (seen & (1L << lanes.targetBit())) == 0) {
                long bound = lanes.scale(required, 1 + (due - 1) / delivery);
                if (bound > 0 && difference(lanes.initial, bound, high) < 0) {
                    beforeDelivery = bound;
                    stagePayments |= required != focus;
                    suppliers = high ^ atLeast(0, required, high);
                    untilStable = program.size();
                }
            }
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
            rule = 0;
            budget.release(FIELD_BYTES);
            memory -= FIELD_BYTES;
        }
        // A pure sink commutes to the end. Close its mandatory inputs
        // backwards over every supplier and every slot alternative.
        // Outside actions cannot increase these stocks, inside suppliers
        // never consume outside stocks. Move the suppliers first until
        // the minimum fixed costs for all deliveries are present.
        if (untilStable > 0) {
            var op = program.get(rule++);
            if (rule == program.size()) rule = 0;
            if ((suppliers & ~atLeast(0, op.credit, high)) != 0) {
                // With a single fixed payment and no supplier able to
                // increase total packed units, no useful nonnegative
                // repeat is possible. Leave deliveries in the queue.
                if (!stagePayments && !op.nonexpanding) {
                    op.nonexpanding = lanes.units(op.credit) <= lanes.units(op.cost) + op.independent;
                    stagePayments = !op.nonexpanding;
                }
                if ((op.uses & ~suppliers) != 0) {
                    suppliers |= op.uses;
                    untilStable = program.size();
                }
            }
            if (--untilStable > 0) return;
            if (!stagePayments) beforeDelivery = 0;
        }
        if (transitions != null) transitions.seed(lanes.initial, lanes.meter);
        queue.add(beforeDelivery == 0 ? new State(lanes.initial, null, -1, BigInteger.ZERO, 0, floor) :
                new Delivery(lanes.initial, null, -1, BigInteger.ZERO, 0, floor,
                        lanes.covered(lanes.initial, beforeDelivery), 1));
        poll();
    }

    // Every target producer pays at least the common fixed inputs. A
    // short intermediate also needs at least ceil(short / max output)
    // supplier firings. Take minima over all suppliers and maxima over
    // obligations: a co-product may cover several at once. Variable
    // inputs and any key produced or returned in the walk are free.
    // Unrepresentable payments simply leave the old priority in place.
    private void priceDeliveries() {
        long deliveryDue = lanes.target(lanes.goal) - lanes.target(lanes.initial);
        if ((!completeProjection && !stockExhausted) || !priceDebt || required == 0 ||
                lanes.target(maximum) == 0 || deliveryDue <= lanes.target(maximum)) return;
        long count = 1 + (deliveryDue - 1) / lanes.target(maximum);
        long total = lanes.scale(required, count);
        if (total < 0) return;
        long demand = total & terminal;
        for (long set = canMake & ~atLeast(lanes.initial, total, high); set != 0; set &= set - 1) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            long end = Long.lowestOneBit(set);
            long raw = payments[Long.numberOfTrailingZeros(end)] & terminal;
            if (raw == 0) continue;
            long due = lanes.read(total, end) - lanes.read(lanes.initial, end);
            long bound = lanes.scale(raw, 1 + (due - 1) / lanes.read(maximum, end));
            if (bound > 0) demand = lanes.maximum(demand, bound);
        }
        long balance = difference(lanes.initial, demand, high);
        if (balance >= 0) floor = Math.max(floor, debt(balance));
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
        if (option.configuration() || option.reusable() || option.family() != null ||
                in.multiplier() <= 0 || recipe.mixed(in) && in.multiplier() > 1 && in.candidates().size() > 1)
            return unsupported();
        var item = option.stack();
        if (item.amount() <= 0 || item.amount() > Long.MAX_VALUE / in.multiplier()) return unsupported();
        long amount = item.amount() * in.multiplier();
        long price = lanes.pack(item.what(), amount);
        if (option.remaining() != null) {
            // Return options outside this projection may still enable other firings.
            // An exact self-return is a real input before it can be an output.
            completeProjection = false;
            if (price <= 0 || item.amount() != 1 || !item.what().equals(option.remaining())) return -1;
            if (in.candidates().size() > 1) {
                // In this partial projection prefer a tool covered by the
                // existing stock, including simultaneous earlier charges.
                // Other ingredients can still come from earlier firings.
                if (toolIndex < 0) {
                    budget.operations(PlanningBudget.Operation.INTEGER, Long.SIZE, 3);
                    long due = sum(arc.cost, price, high);
                    if (due >= 0 && (atLeast(lanes.initial - lanes.credit, due, high) & marker(price)) != 0) {
                        toolIndex = candidate;
                        toolCost = price;
                    }
                }
                return -1;
            }
            budget.operation(PlanningBudget.Operation.INTEGER, Long.SIZE);
            arc.credit = sum(arc.credit, price, high);
        }
        if (price >= 0) {
            long mark = high ^ atLeast(0, price, high);
            individual |= price;
            shared |= seen & mark;
            seen |= mark;
            arc.uses |= mark;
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
            if (priceDebt) maximum = lanes.maximum(maximum, op.credit);
            if (delivery >= 0 && lanes.target(op.credit) > 0) {
                stagePayments |= !op.choices.isEmpty();
                delivery = Long.bitCount(makes) == 1 ? Math.max(delivery, lanes.target(op.credit)) : -1;
            }
            for (long set = makes; set != 0; set &= set - 1) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                int i = Long.numberOfTrailingZeros(set);
                payments[i] = (canMake & (1L << i)) == 0 ? op.cost : lanes.minimum(payments[i], op.cost);
            }
            canMake |= makes;
        }
        if (transitions != null) transitions.index(program.size(), op.cost, op.credit, makes);
        if (lanes.meter != 0) {
            long gain = lanes.target(op.credit) - lanes.target(op.cost);
            long pay = lanes.read(op.cost, lanes.meter);
            if (gain * bestPrice > bestYield * pay) {
                bestYield = gain;
                bestPrice = pay;
            }
        }
        program.add(op);
        ordinalBytes = Math.max(ordinalBytes, (op.radixBits + 7) / 8);
        coverage = lanes.maximum(op.cost, coverage);
        if (opening != null) opening.observe(op.cost, op.credit);
        if (lanes.target(op.credit) > 0) {
            focus = lanes.maximum(op.cost, focus);
            terminalOptions |= op.uses;
        }
    }

    // On a prefix requiring a new debit, return to its parent when
    // lower-price alternatives have been tried. One continuation per
    // state suffices even for many incompatible alternative slots.
    private boolean defer(long stock) {
        if (!priceDebt || !arc.wide()) return false;
        long cost = debt(stock);
        if (cost <= state.price) return false;
        deferred = Math.min(deferred, cost);
        return true;
    }

    private long debt(long stock) {
        return priceDebt ? lanes.debt(stock) : 0;
    }

    // Compare output, then payable fixed inputs of final steps and
    // finally the rest of the graph. Exclude all unspent loan amounts.
    private long priority(long balance) {
        long real = lanes.spendable(balance);
        long base = lanes.size() + 1L;
        long ready = atLeast(real, focus, high);
        // Before a first delivery the target is absent. Break ties in
        // paid prerequisites by the remaining common input (at most 31 bits).
        if (lanes.meter != 0) return ((long) Long.bitCount(ready) << 31) + lanes.read(real, lanes.meter);
        long score = lanes.target(real) * base + Long.bitCount(ready);
        // Competing slot bindings use other rows' inputs as tie breakers.
        // A fixed flow has no such decision. Rewarding idle intermediate
        // stock here can distract it from producing the requested item.
        if (fixed != null) return score;
        // Without fixed terminal debits the partial score is always zero.
        // Keep distinct terminal alternatives available as a tie breaker.
        long partial = (focus == 0 ? terminalOptions : high & ~ready) & ~atLeast(0, real, high);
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
            int entry = entryAt.applyAsInt(built);
            // A stock-only projection can skip unavailable providers.
            if (entry < 0) {
                completeProjection = false;
                built++;
                return;
            }
            if (!reserve(208)) return;
            arc = new Arc(entry);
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
                    toolIndex = -1;
                    arc.minimum = Long.MAX_VALUE;
                    arc.radixBits += Integer.SIZE - Integer.numberOfLeadingZeros(n - 1);
                }
                long option = cost();
                var options = arc.choices.get(arc.choices.size() - 1);
                options.debits[candidate] = option;
                if (option >= 0) {
                    long name = marker(option);
                    if ((name & options.keys) != 0) options.thresholds = -1;
                    else options.thresholds |= option;
                    options.keys |= name;
                }
                if (priceDebt && arc.minimum > 0) {
                    long paid = option < 0 ? -1 : difference(lanes.initial, option, high);
                    arc.minimum = Math.min(arc.minimum, paid < 0 ? 0 : debt(paid));
                }
                if (++candidate == n) {
                    // Do not replace ordinary choices. If the slot would
                    // otherwise be empty, retain one stocked self-return with
                    // its original physical digit. Prepay with fixed inputs.
                    if (options.keys == 0 && toolIndex >= 0) {
                        budget.operations(PlanningBudget.Operation.INTEGER, Long.SIZE, 2);
                        arc.cost = sum(arc.cost, toolCost, high);
                        arc.credit = sum(arc.credit, toolCost, high);
                        options.debits[toolIndex] = 0;
                        options.keys = marker(0);
                        arc.uses |= marker(toolCost);
                    }
                    // A prepaid return or external option forces one
                    // successor in debit(). Keep the full digit for replay
                    // and debt filtering, but exclude it from scout width.
                    arc.arity = Arc.extend(arc.arity, n);
                    if ((options.keys & Long.MIN_VALUE) == 0)
                        arc.branching = Arc.extend(arc.branching, n);
                    // A set of slots with pairwise disjoint payment keys.
                    // Each must use a different nonempty field or borrow
                    // at least one unit. Ignore slots with a free option.
                    if ((options.keys & (arc.pool | Long.MIN_VALUE)) == 0) {
                        arc.pool |= options.keys;
                        arc.independent++;
                    }
                    if (priceDebt) arc.floor = Arc.bound(arc.floor, arc.minimum);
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
        if (!priceDebt) return 0;
        if (lanes.target(balance) < lanes.target(lanes.goal)) {
            long after = difference(balance, required & terminal, high);
            if (after >= 0) balance = after;
        }
        return Math.max(floor, debt(balance));
    }

    private int explored() { return transitions == null ? visited.size() : transitions.size(); }

    private boolean discover(long balance) {
        if (transitions != null) {
            if (transitions.dominated(balance) || !reserve(stateBytes() + 48)) return false;
            transitions.remember(balance);
        } else {
            if (visited.contains(balance) || !reserve(stateBytes())) return false;
            visited.add(balance);
        }
        return true;
    }

    private void publish(long rest, BigInteger ordinal) {
        long balance = sum(rest, arc.credit, high);
        if (balance < 0) {
            if (fixed != null && priceDebt) { finish("overflow"); return; }
            completeProjection = false;
            return;
        }
        // An interrupted count turn can only accept the stock tier on
        // a partial projection. Drop unreachable debit states after all
        // returns have been credited. Keep every state on a complete one.
        if (early && fixed == null && !stockExhausted && !completeProjection &&
                difference(balance, lanes.credit, high) < 0) return;
        // Every firing spends the same unproduced resource. Even at
        // the best net yield per unit, the suffix must buy the deficit.
        // Both factors are at most 31 bits for a metered lane.
        if (lanes.meter != 0 && (lanes.target(lanes.goal) - lanes.target(balance)) * bestPrice
                > lanes.read(balance, lanes.meter) * bestYield) return;
        if (discover(balance)) {
            long score = priority(balance);
            if (opening != null) score = opening.rank(score, state.stock, arc.cost, arc.credit, balance, coverage);
            State child;
            if (state instanceof Delivery previous) {
                long covered = lanes.target(balance) > lanes.target(lanes.initial) ?
                        Long.MAX_VALUE : lanes.covered(balance, beforeDelivery);
                var next = new Delivery(balance, previous, arc.entry, ordinal, score, future(balance), covered, 1);
                if (postpone && next.crest == next) repeatImprovement(previous, next);
                child = next;
            } else child = new State(balance, state, arc.entry, ordinal, score, future(balance));
            if (difference(balance, lanes.goal, high) >= 0) {
                if (child.price <= state.price) accept(child);
                else if (paidGoal == null || child.price < paidGoal.price) paidGoal = child;
            } else queue.add(child);
        }
    }

    private long stateBytes() { return (beforeDelivery == 0 ? 320L : 352L) + ordinalBytes; }

    // The path after the previous high point has already paid all
    // debits in order. If it leaves every stock no lower, induction
    // permits another copy. Keep the unit child as a separate option.
    private void repeatImprovement(Delivery previous, Delivery child) {
        long gain = difference(child.stock, previous.crest.stock, high);
        if (gain <= 0) return;
        long extra = lanes.extraCopies(child.stock, gain, beforeDelivery);
        if (extra == 0) return;
        long after = child.stock + gain * extra;
        if (visited.contains(after)) return;
        long bytes = stateBytes();
        if (!budget.tryReserve(bytes)) return;
        memory += bytes;
        visited.add(after);
        queue.add(new Delivery(after, previous, child.entry, child.ordinal, priority(after), future(after),
                lanes.covered(after, beforeDelivery), 1 + extra));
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
        boolean admitted = lanes.meter == 0 ? budget.tryReserve(bytes) : budget.tryReserveSpare(bytes);
        if (!admitted) {
            finish("memory");
            return false;
        }
        memory += bytes;
        return true;
    }

    private boolean finish(String reason) {
        budget.note("flow_frontier", reason + "; states=" + explored() +
                "; work=" + work());
        // Keep only the immutable steps through assembly and physical replay.
        // In particular, a successful walk must not pin every discarded state.
        opening = null;
        payments = lower = null;
        program = null;
        arc = null;
        queue = null;
        visited = null;
        transitions = null;
        state = winning = paidGoal = periodStart = null;
        current = next = null;
        source = null;
        remaining = null;
        long keep = workspace(lanes.size(), lanes.credit != 0) + pathBytes;
        budget.release(memory - keep);
        memory = keep;
        done = true;
        return true;
    }

    long work() { return service.search(); }

    List<CapturedFlowAllocation.Variant> path() { return done ? Collections.unmodifiableList(path) : List.of(); }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
